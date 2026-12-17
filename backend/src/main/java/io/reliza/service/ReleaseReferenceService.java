/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.lang3.EnumUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.Utils;
import io.reliza.common.VersRanges;
import io.reliza.common.VersRanges.ReleaseRange;
import io.reliza.common.VersRanges.ReleaseRange.Membership;
import io.reliza.common.VersRanges.ReleaseScheme;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.ComponentData;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceData;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceRangeExtent;
import io.reliza.model.ReleaseReferenceSourceKind;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceSupersession;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.model.dto.ReleaseReferencePage;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.BranchRepository;
import io.reliza.repositories.BranchRepository.BranchMark;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.repositories.ReleaseReferenceRepository.LiveCounts;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import lombok.extern.slf4j.Slf4j;

/**
 * Release references (TPF-306): links between releases that change neither release. A link says that a source
 * release DESCRIBES a target, or was DERIVED_FROM it; the target is one release (a pin) or a vers range over the
 * release versions of a target component, stored as written and evaluated on read. A DESCRIBES link may instead start
 * at a branch or feature set (TPF-352): it then stands for the newest release of that branch that has reached its
 * {@code minLifecycle}, resolved on read and stored nowhere.
 *
 * <p>The write path (design 3.6): {@link #create} and {@link #archive} are called after the fetcher authorized the
 * caller for write on both components; both compare, inside their own transaction, the row they write with the
 * components the fetcher authorized, because the duplicate-component repair can move a release in between
 * ({@link #componentFolded}). Every refusal of a rule is a {@link ReleaseReferenceRefusedException}, unchecked, so
 * the transaction rolls back. Creating or archiving a link writes nothing to either release (design 3.10).
 *
 * <p>The read path (design 3.7): {@link #ofSource}, {@link #toRelease} and {@link #toComponent} are called after the
 * fetcher authorized read on the entry object, with the caller's {@link ComponentReadFilter}. A link is served only
 * when the caller reads both of its components; where a limit could cut the rows before that filter, the filter is
 * in the statement. No answer counts links, and the number of statements does not grow with the number of links.
 */
@Slf4j
@Service
public class ReleaseReferenceService {

	/** The longest note, after trimming. */
	public static final int MAX_NOTE_LENGTH = 1000;
	/** Live links per source release, and per source branch apart from the links of its releases. */
	public static final int MAX_LIVE_PER_SOURCE = 200;
	/** Live range links per source release, and per source branch. */
	public static final int MAX_LIVE_RANGES_PER_SOURCE = 10;
	/** Live range links per target component and type. */
	public static final int MAX_LIVE_RANGES_PER_TARGET_COMPONENT = 500;
	/** Live pins per target release, every type. */
	public static final int MAX_LIVE_PINS_PER_TARGET_RELEASE = 500;

	/** The releases of a target component the scope of a range is tested over, newest first. */
	public static final int SCAN_LIMIT = 10_000;
	/** The releases a scope lists, newest first. */
	public static final int LIST_LIMIT = 200;
	/** The rows of one status a source release's list reads, above the live limit per source release. */
	public static final int SOURCE_READ_LIMIT = 400;
	/** The rows of each kind the list of one release reads, above the live limits per target. */
	public static final int TO_RELEASE_READ_LIMIT = 1000;
	/** The bounds of a page of a component's links. */
	public static final int PAGE_LIMIT_MIN = 1;
	public static final int PAGE_LIMIT_DEFAULT = 50;
	public static final int PAGE_LIMIT_MAX = 200;
	public static final int PAGE_OFFSET_MAX = 10_000;

	/** The unique indexes of V112 and V114 whose violation is answered DUPLICATE. */
	static final String LIVE_PIN_INDEX = "release_references_live_pin_key";
	static final String LIVE_RANGE_INDEX = "release_references_live_range_key";
	static final String LIVE_BRANCH_PIN_INDEX = "release_references_live_branch_pin_key";
	static final String LIVE_BRANCH_RANGE_INDEX = "release_references_live_branch_range_key";

	/** The identifier types that make a component the source of a DESCRIBES link. */
	private static final Set<RearmIdentifierType> DOCUMENT_IDENTIFIER_TYPES =
			Set.of(RearmIdentifierType.SPECIFICATION, RearmIdentifierType.COMPLIANCE_DOCUMENT);

	/** Newest first by creation, then uuid: the order of the statements, for two lists merged. */
	private static final Comparator<ReleaseReference> NEWEST_LINK_FIRST = Comparator
			.comparing(ReleaseReference::getCreatedDate, Comparator.nullsLast(Comparator.<ZonedDateTime>reverseOrder()))
			.thenComparing(r -> String.valueOf(r.getUuid()));

	@Autowired private ReleaseReferenceRepository repository;
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private BranchRepository branchRepository;
	@Autowired private GetComponentService getComponentService;
	@Autowired private AuditService auditService;

	@PersistenceContext
	private EntityManager entityManager;

	/** The scan limit; production never changes it, a test lowers it and restores {@link #SCAN_LIMIT}. */
	private int scanLimit = SCAN_LIMIT;

	/** For tests only: the number of releases a scope tests, so that PARTIAL is reached without 10,001 releases. */
	void setScanLimitForTests(int limit) {
		this.scanLimit = limit;
	}

	/** The stored link, for the fetcher's authorization of an archive. */
	public Optional<ReleaseReferenceData> getReleaseReferenceData(UUID uuid) {
		if (null == uuid) return Optional.empty();
		return repository.findById(uuid).map(ReleaseReferenceData::dataFromRecord);
	}

	// ---- create ---------------------------------------------------------------------------------------------------

	/**
	 * Rule 0 (TPF-352, design 3.3): exactly one of a source release and a source branch. The fetcher runs it before
	 * it loads anything, and {@link #create} again as its first statement, so the service holds the rule for any
	 * caller. The refusal tells the caller only the shape of their own input.
	 */
	public static void requireOneSource(ReleaseReferenceInput in) {
		if ((null == in.sourceRelease()) == (null == in.sourceBranch())) {
			throw new ReleaseReferenceRefusedException(Reason.SOURCE_REQUIRED,
					"Give exactly one of a source release and a source branch or feature set.");
		}
	}

	/**
	 * Creates a link, and with {@code replaces} archives the link it replaces in the same transaction. Called once
	 * the fetcher authorized write on the source component {@code authorizedSourceComponent} (the source release's,
	 * or the source branch's) and on the input's target component, all of organization {@code org}. The rules run in
	 * the order of design 3.6 with those of TPF-352 design 3.3 between them; the first that fails refuses and nothing
	 * is written. Answers the new link without scope.
	 */
	@Transactional
	public ReleaseReferenceView create(UUID org, ReleaseReferenceInput in, UUID authorizedSourceComponent,
			WhoUpdated wu) {
		requireOneSource(in);
		ReleaseReferenceSourceKind kind = null != in.sourceBranch() ? ReleaseReferenceSourceKind.BRANCH
				: ReleaseReferenceSourceKind.RELEASE;
		boolean branchSource = ReleaseReferenceSourceKind.BRANCH == kind;
		// the committed row, not the persistence context: under open-in-view the fetcher's read of this release or
		// branch is still cached here, and a fold committed since must be seen (design 3.6 row W1)
		BranchMark sourceBranch = null;
		if (branchSource) {
			sourceBranch = committedBranch(in.sourceBranch())
					.filter(b -> org.toString().equals(b.getOrg())
							&& authorizedSourceComponent.toString().equals(b.getComponent()))
					.orElseThrow(() -> new AccessDeniedException(
							"release reference: the source branch is gone, of another organization or component"));
		} else {
			committedRelease(in.sourceRelease())
					.filter(r -> org.toString().equals(r.getOrg())
							&& authorizedSourceComponent.toString().equals(r.getComponent()))
					.orElseThrow(() -> new AccessDeniedException(
							"release reference: the source release is gone, of another organization or moved"));
		}
		UUID sourceComponentUuid = authorizedSourceComponent;
		ComponentData sourceComponent = componentOfOrg(sourceComponentUuid, org);
		ComponentData targetComponent = componentOfOrg(in.targetComponent(), org);

		boolean pin = null != in.targetRelease();
		boolean range = StringUtils.isNotBlank(in.targetRange());
		if (pin == range) {
			throw new ReleaseReferenceRefusedException(Reason.TARGET_REQUIRED,
					"Give exactly one of a target release and a target range.");
		}
		if (range && ReleaseReferenceType.DERIVED_FROM == in.type()) {
			throw new ReleaseReferenceRefusedException(Reason.RANGE_NOT_ALLOWED,
					"A DERIVED_FROM link names one release; a range is for DESCRIBES links only.");
		}
		if (branchSource && ReleaseReferenceType.DERIVED_FROM == in.type()) {
			throw new ReleaseReferenceRefusedException(Reason.BRANCH_SOURCE_NOT_ALLOWED,
					"A DERIVED_FROM link starts at one release; a source branch or feature set is for DESCRIBES links only.");
		}
		if (!branchSource && null != in.minLifecycle()) {
			throw new ReleaseReferenceRefusedException(Reason.LIFECYCLE_NOT_ALLOWED,
					"A lifecycle is chosen only for a link that starts at a branch or feature set.");
		}
		ReleaseReferenceMinLifecycle minLifecycle = !branchSource ? null
				: null != in.minLifecycle() ? in.minLifecycle() : ReleaseReferenceMinLifecycle.DEFAULT;
		String note = StringUtils.trimToNull(in.note());
		if (null != note && note.length() > MAX_NOTE_LENGTH) {
			throw new ReleaseReferenceRefusedException(Reason.NOTE_TOO_LONG,
					"The note is longer than " + MAX_NOTE_LENGTH + " characters.");
		}
		if (StatusEnum.ARCHIVED == sourceComponent.getStatus() || StatusEnum.ARCHIVED == targetComponent.getStatus()) {
			throw new ReleaseReferenceRefusedException(Reason.COMPONENT_ARCHIVED,
					"A link cannot be made to or from an archived component.");
		}
		if (branchSource && StatusEnum.ARCHIVED.name().equals(sourceBranch.getStatus())) {
			throw new ReleaseReferenceRefusedException(Reason.BRANCH_ARCHIVED,
					"A link cannot be made from an archived branch or feature set.");
		}
		if (ReleaseReferenceType.DESCRIBES == in.type() && !isDocument(sourceComponent)) {
			throw new ReleaseReferenceRefusedException(Reason.SOURCE_NOT_A_DOCUMENT,
					"A DESCRIBES link starts at a component that carries a SPECIFICATION or COMPLIANCE_DOCUMENT identifier.");
		}
		if (ReleaseReferenceType.DESCRIBES == in.type() && sourceComponent.getUuid().equals(targetComponent.getUuid())) {
			throw new ReleaseReferenceRefusedException(Reason.SAME_COMPONENT,
					"A DESCRIBES link cannot target the component of its own source release.");
		}
		if (pin) {
			boolean ofComponent = committedRelease(in.targetRelease())
					.filter(r -> org.toString().equals(r.getOrg())
							&& targetComponent.getUuid().toString().equals(r.getComponent()))
					.isPresent();
			if (!ofComponent) {
				throw new ReleaseReferenceRefusedException(Reason.TARGET_RELEASE_NOT_OF_COMPONENT,
						"The target release is not a release of the target component.");
			}
			if (!branchSource && in.targetRelease().equals(in.sourceRelease())) {
				throw new ReleaseReferenceRefusedException(Reason.SAME_RELEASE,
						"A link cannot pin its own source release.");
			}
		}
		String targetRange = range ? in.targetRange() : null;
		if (range) {
			ReleaseRange read = VersRanges.releaseRange(ReleaseScheme.ofVersionSchema(targetComponent.getVersionSchema()),
					targetRange);
			if (!read.readable()) {
				throw new ReleaseReferenceRefusedException(Reason.RANGE_INVALID,
						"The range cannot be read for the target component: write one canonical vers range that starts with "
								+ read.expectedPrefix() + " and has no != constraint.",
						read.reading().name());
			}
		}

		// Rule 10: the replaced row is taken under its lock here and read nowhere else (design 3.6, D18).
		ReleaseReference replacedRow = null;
		ReleaseReferenceData replaced = null;
		if (null != in.replaces()) {
			replacedRow = repository.findByIdWriteLocked(in.replaces()).orElse(null);
			if (null != replacedRow) {
				entityManager.refresh(replacedRow);
				replaced = ReleaseReferenceData.dataFromRecord(replacedRow);
			}
			if (null == replaced || !replaced.isActive() || !org.equals(replaced.getOrg())
					|| kind != replaced.sourceKind() || !sameSource(in, replaced) || in.type() != replaced.getType()
					|| !targetComponent.getUuid().equals(replaced.getTargetComponent())
					|| !authorizedSourceComponent.equals(replaced.getSourceComponent())) {
				throw new ReleaseReferenceRefusedException(Reason.REPLACES_MISMATCH, branchSource
						? "The link to replace is not a live link of this source branch or feature set, type and target component."
						: "The link to replace is not a live link of this source release, type and target component.");
			}
		}
		UUID replacedUuid = null == replaced ? null : replaced.getUuid();

		String source = branchSource ? in.sourceBranch().toString() : in.sourceRelease().toString();
		Optional<ReleaseReference> sameKey;
		if (branchSource) {
			sameKey = pin ? repository.findLiveBranchPin(source, in.type().name(), in.targetRelease().toString())
					: repository.findLiveBranchRange(source, in.type().name(), targetComponent.getUuid().toString());
		} else {
			sameKey = pin ? repository.findLivePin(source, in.type().name(), in.targetRelease().toString())
					: repository.findLiveRange(source, in.type().name(), targetComponent.getUuid().toString());
		}
		if (sameKey.isPresent() && !sameKey.get().getUuid().equals(replacedUuid)) {
			throw duplicate(kind);
		}

		boolean replacesRange = null != replaced && replaced.isRange();
		LiveCounts counts = branchSource ? repository.countLiveOfSourceBranch(source)
				: repository.countLiveOfSource(source);
		long liveOfSource = counts.getTotal() - (null == replaced ? 0 : 1);
		long rangesOfSource = counts.getRanges() - (replacesRange ? 1 : 0);
		boolean limitReached = liveOfSource >= MAX_LIVE_PER_SOURCE
				|| (range && rangesOfSource >= MAX_LIVE_RANGES_PER_SOURCE);
		if (!limitReached && range) {
			long rangesOfTarget = repository.countLiveRangesOfTargetComponent(targetComponent.getUuid().toString(),
					in.type().name()) - (replacesRange ? 1 : 0);
			limitReached = rangesOfTarget >= MAX_LIVE_RANGES_PER_TARGET_COMPONENT;
		}
		if (!limitReached && pin) {
			boolean replacesThisPin = null != replaced && !replaced.isRange()
					&& in.targetRelease().equals(replaced.getTargetRelease());
			long pinsOfTarget = repository.countLivePinsOfTarget(in.targetRelease().toString()) - (replacesThisPin ? 1 : 0);
			limitReached = pinsOfTarget >= MAX_LIVE_PINS_PER_TARGET_RELEASE;
		}
		if (limitReached) {
			throw new ReleaseReferenceRefusedException(Reason.LIMIT_REACHED, "A limit of live links is reached.");
		}

		if (null != replaced) {
			// flushed by the funnel before the insert: Hibernate orders inserts before updates within one flush,
			// and the insert would meet the old live row in the unique index
			markArchived(replaced, wu);
			save(replacedRow, replaced, wu, true);
		}
		ReleaseReferenceData d = new ReleaseReferenceData();
		d.setOrg(org);
		d.setType(in.type());
		d.setStatus(ReleaseReferenceStatus.ACTIVE);
		d.setSourceRelease(branchSource ? null : in.sourceRelease());
		d.setSourceBranch(branchSource ? in.sourceBranch() : null);
		d.setMinLifecycle(minLifecycle);
		d.setSourceComponent(sourceComponentUuid);
		d.setTargetComponent(targetComponent.getUuid());
		d.setTargetRelease(pin ? in.targetRelease() : null);
		d.setTargetRange(targetRange);
		d.setNote(note);
		d.setCreatedBy(wu.getLastUpdatedBy());
		ReleaseReference row = new ReleaseReference();
		save(row, d, wu, false);
		return view(row);
	}

	// ---- archive --------------------------------------------------------------------------------------------------

	/**
	 * Archives a link. Called once the fetcher authorized write on {@code authorizedSourceComponent} and
	 * {@code authorizedTargetComponent}, which it read from the stored link in an earlier transaction. The row is
	 * read again under its lock; when its components are no longer those two (the repair re-pointed it in between),
	 * nothing is written and the caller is refused, before the already-archived answer. An archived link is answered
	 * as it is, with no revision and no audit row.
	 */
	@Transactional
	public ReleaseReferenceView archive(UUID uuid, UUID authorizedSourceComponent, UUID authorizedTargetComponent,
			WhoUpdated wu) {
		ReleaseReference row = repository.findByIdWriteLocked(uuid)
				.orElseThrow(() -> new AccessDeniedException("release reference: the link is gone"));
		entityManager.refresh(row);
		ReleaseReferenceData d = ReleaseReferenceData.dataFromRecord(row);
		if (!Objects.equals(authorizedSourceComponent, d.getSourceComponent())
				|| !Objects.equals(authorizedTargetComponent, d.getTargetComponent())) {
			throw new AccessDeniedException("release reference " + uuid + ": its components moved since the check");
		}
		if (!d.isActive()) return view(row);
		markArchived(d, wu);
		save(row, d, wu, true);
		return view(row);
	}

	// ---- the duplicate-component repair (design 3.9, D15) ------------------------------------------------------------

	/**
	 * The repair folded every release of {@code member} under {@code leader}: every release link of {@code org} whose
	 * {@code sourceComponent} is the member, and every pin whose {@code targetComponent} is the member, now name the
	 * leader. A range stays on the component it was written for, and a branch link on the branch it was written for
	 * (TPF-352, D13): the fold moves releases, not branches, and the count of branch links left behind is logged. In
	 * place, in the repair's transaction: no revision, no audit row. Called by the repair only, after its flush and
	 * for a folded member only.
	 */
	@Transactional
	public void componentFolded(UUID org, UUID member, UUID leader) {
		int sources = repository.repointSourceComponent(org.toString(), member.toString(), leader.toString());
		int pins = repository.repointPinnedTargetComponent(org.toString(), member.toString(), leader.toString());
		if (sources + pins > 0) {
			log.info("Release references of folded component {} re-pointed to {} in organization {}: {} source, {} pinned target",
					member, leader, org, sources, pins);
		}
		long branchLinks = repository.countBranchLinksOfSourceComponent(org.toString(), member.toString());
		if (branchLinks > 0) {
			log.info("Release references of folded component {} in organization {}: {} branch links stay on its branches",
					member, org, branchLinks);
		}
	}

	// ---- reads (design 3.7) ---------------------------------------------------------------------------------------

	/**
	 * Read (a): the links of {@code sourceRelease} with {@code status}, newest first, at most
	 * {@link #SOURCE_READ_LIMIT} of the links the caller may see, a live one with its scope. Called once the fetcher
	 * authorized read on the release, of {@code org}, held in {@code sourceComponent} and in {@code sourceBranch}.
	 * With status ACTIVE the list also holds the live links of the release's branch (TPF-352, design 3.6 (a)), each
	 * with its supersession for this release; the archived links of a branch are read by {@link #ofSourceBranch}.
	 * When the caller cannot read that component, the answer is empty and nothing is read.
	 */
	@Transactional(readOnly = true)
	public List<ReleaseReferenceView> ofSource(UUID org, UUID sourceRelease, UUID sourceBranch, UUID sourceComponent,
			ReleaseReferenceStatus status, ComponentReadFilter filter) {
		if (!filter.covers(sourceComponent)) return List.of();
		List<ReleaseReference> rows = filter.isAll()
				? repository.findBySource(org.toString(), sourceRelease.toString(), status.name(), SOURCE_READ_LIMIT)
				: repository.findBySourceAmongTargets(org.toString(), sourceRelease.toString(), status.name(),
						filter.readableTexts(), SOURCE_READ_LIMIT);
		if (ReleaseReferenceStatus.ACTIVE == status && null != sourceBranch) {
			List<ReleaseReference> ofBranch = branchLinks(org, sourceBranch, status, filter);
			if (!ofBranch.isEmpty()) {
				List<ReleaseReference> merged = new ArrayList<>(rows);
				merged.addAll(ofBranch);
				merged.sort(NEWEST_LINK_FIRST);
				rows = merged.size() > SOURCE_READ_LIMIT ? merged.subList(0, SOURCE_READ_LIMIT) : merged;
			}
		}
		return views(rows, filter, ScopeRead.WITH_SCOPE, sourceRelease);
	}

	/**
	 * Read (d), TPF-352: the links of {@code branch} with {@code status}, newest first, at most
	 * {@link #SOURCE_READ_LIMIT} of the links the caller may see, a live one with its scope, its resolved release and
	 * its supersession. The branch's own links only, not the release links of its releases. Called once the fetcher
	 * authorized read on the branch, of {@code org} and held in {@code sourceComponent}. When the caller cannot read
	 * that component, the answer is empty and nothing is read.
	 */
	@Transactional(readOnly = true)
	public List<ReleaseReferenceView> ofSourceBranch(UUID org, UUID branch, UUID sourceComponent,
			ReleaseReferenceStatus status, ComponentReadFilter filter) {
		if (!filter.covers(sourceComponent)) return List.of();
		return views(branchLinks(org, branch, status, filter), filter, ScopeRead.WITH_SCOPE, null);
	}

	/** The links of a source branch with a status, the hidden targets left out by the statement. */
	private List<ReleaseReference> branchLinks(UUID org, UUID branch, ReleaseReferenceStatus status,
			ComponentReadFilter filter) {
		return filter.isAll()
				? repository.findBySourceBranch(org.toString(), branch.toString(), status.name(), SOURCE_READ_LIMIT)
				: repository.findBySourceBranchAmongTargets(org.toString(), branch.toString(), status.name(),
						filter.readableTexts(), SOURCE_READ_LIMIT);
	}

	/**
	 * Read (b): the live links of {@code type} that reach {@code release} of {@code component} (of {@code org}): the
	 * pins on it and, for DESCRIBES, the range links of the component whose range holds the release's version under
	 * the component's scheme. Without scope. The caller's filter runs before any range is read (D19). Called once the
	 * fetcher authorized read on the release.
	 */
	@Transactional(readOnly = true)
	public List<ReleaseReferenceView> toRelease(UUID org, UUID release, String releaseVersion, ComponentData component,
			ReleaseReferenceType type, ComponentReadFilter filter) {
		if (!filter.covers(component.getUuid())) return List.of();
		List<ReleaseReference> pins = repository.findLivePinsOfTarget(org.toString(), release.toString(), type.name(),
				TO_RELEASE_READ_LIMIT);
		warnAtReadLimit(pins, "pins of release", release);
		List<ReleaseReference> ranges = List.of();
		if (ReleaseReferenceType.DESCRIBES == type) {
			ranges = repository.findLiveRangesOfTargetComponent(org.toString(), component.getUuid().toString(),
					type.name(), TO_RELEASE_READ_LIMIT);
			warnAtReadLimit(ranges, "range links of component", component.getUuid());
		}
		List<ReleaseReference> rows = new ArrayList<>(visible(pins, filter));
		ReleaseScheme scheme = ReleaseScheme.ofVersionSchema(component.getVersionSchema());
		Map<String, ReleaseRange> read = new HashMap<>();
		for (ReleaseReference row : visible(ranges, filter)) {
			String text = ReleaseReferenceData.dataFromRecord(row).getTargetRange();
			ReleaseRange range = read.computeIfAbsent(text, t -> VersRanges.releaseRange(scheme, t));
			if (Membership.INSIDE == range.test(releaseVersion)) rows.add(row);
		}
		return views(rows, filter, ScopeRead.WITHOUT_SCOPE);
	}

	/**
	 * Read (c): one page of the live links of {@code type} that target {@code component} (of {@code org}), newest
	 * first, each with its scope. Hidden sources are left out by the statement, so a page is never short because of
	 * them and {@code hasMore} counts visible links only; there is no total. {@code limit} and {@code offset} are
	 * checked by the fetcher. When the caller cannot read the component, the page is empty and nothing is read.
	 */
	@Transactional(readOnly = true)
	public ReleaseReferencePage toComponent(UUID org, UUID component, ReleaseReferenceType type, int limit, int offset,
			ComponentReadFilter filter) {
		if (!filter.covers(component)) return new ReleaseReferencePage(List.of(), false);
		List<ReleaseReference> rows = filter.isAll()
				? repository.findLiveOfTargetComponent(org.toString(), component.toString(), type.name(), limit + 1,
						offset)
				: repository.findLiveOfTargetComponentAmongSources(org.toString(), component.toString(), type.name(),
						filter.readableTexts(), limit + 1, offset);
		boolean hasMore = rows.size() > limit;
		List<ReleaseReference> page = hasMore ? rows.subList(0, limit) : rows;
		return new ReleaseReferencePage(views(page, filter, ScopeRead.WITH_SCOPE), hasMore);
	}

	/** The rows whose two components the caller may read (design 3.5), in their order. */
	private static List<ReleaseReference> visible(List<ReleaseReference> rows, ComponentReadFilter filter) {
		List<ReleaseReference> out = new ArrayList<>();
		for (ReleaseReference row : rows) {
			ReleaseReferenceData l = ReleaseReferenceData.dataFromRecord(row);
			if (filter.covers(l.getSourceComponent()) && filter.covers(l.getTargetComponent())) out.add(row);
		}
		return out;
	}

	private static void warnAtReadLimit(List<ReleaseReference> rows, String what, UUID of) {
		if (rows.size() >= TO_RELEASE_READ_LIMIT) {
			log.warn("Release references: the live {} {} reached the read limit of {}; older ones are not read", what,
					of, TO_RELEASE_READ_LIMIT);
		}
	}

	// ---- the funnel ---------------------------------------------------------------------------------------------

	private static void markArchived(ReleaseReferenceData d, WhoUpdated wu) {
		d.setStatus(ReleaseReferenceStatus.ARCHIVED);
		d.setArchivedBy(wu.getLastUpdatedBy());
		d.setArchivedDate(ZonedDateTime.now(ZoneOffset.UTC));
	}

	/**
	 * The one writer of {@code record_data}: an existing row is copied to the audit table first, then revision plus
	 * one. Flushed inside a try, so a violation of a live-link index is answered DUPLICATE; anything else is
	 * rethrown.
	 */
	private void save(ReleaseReference row, ReleaseReferenceData d, WhoUpdated wu, boolean existing) {
		if (existing) {
			auditService.createAndSaveAuditRecord(TableName.RELEASE_REFERENCES, row);
			row.setRevision(row.getRevision() + 1);
			row.setLastUpdatedDate(ZonedDateTime.now(ZoneOffset.UTC));
		}
		row.setRecordData(Utils.dataToRecord(d));
		WhoUpdated.injectWhoUpdatedData(row, wu);
		try {
			repository.save(row);
			entityManager.flush();
		} catch (DataIntegrityViolationException e) {
			throw translate(e, d.sourceKind());
		} catch (PersistenceException e) {
			throw translate(e, d.sourceKind());
		}
	}

	/** A violation of one of the four live-link indexes is DUPLICATE, its sentence of the kind of the saved row. */
	private static RuntimeException translate(RuntimeException e, ReleaseReferenceSourceKind kind) {
		String text = causeText(e);
		if (text.contains(LIVE_PIN_INDEX) || text.contains(LIVE_RANGE_INDEX) || text.contains(LIVE_BRANCH_PIN_INDEX)
				|| text.contains(LIVE_BRANCH_RANGE_INDEX)) {
			return duplicate(kind);
		}
		return e;
	}

	/** The sentence follows the kind of the input, never the state of a row. */
	private static ReleaseReferenceRefusedException duplicate(ReleaseReferenceSourceKind kind) {
		return new ReleaseReferenceRefusedException(Reason.DUPLICATE, ReleaseReferenceSourceKind.BRANCH == kind
				? "A live link of this source branch or feature set, type and target already exists."
				: "A live link of this source release, type and target already exists.");
	}

	/** Whether the replaced link starts at the input's own source, of either kind. */
	private static boolean sameSource(ReleaseReferenceInput in, ReleaseReferenceData replaced) {
		return null != in.sourceBranch() ? in.sourceBranch().equals(replaced.getSourceBranch())
				: in.sourceRelease().equals(replaced.getSourceRelease());
	}

	/** The messages of the cause chain, where the database names the violated index. */
	private static String causeText(Throwable e) {
		StringBuilder b = new StringBuilder();
		for (Throwable c = e; null != c; c = c.getCause()) {
			if (null != c.getMessage()) b.append(c.getMessage()).append('\n');
			if (c.getCause() == c) break;
		}
		return b.toString();
	}

	// ---- reading ------------------------------------------------------------------------------------------------

	/**
	 * The release's committed {@code org} and {@code component}, read by a native projection that bypasses the
	 * persistence context: an entity read here can be the one the fetcher loaded earlier in the request.
	 */
	private Optional<ReleaseMark> committedRelease(UUID release) {
		if (null == release) return Optional.empty();
		return releaseRepository.findReleaseMarks(release.toString()).stream().map(m -> (ReleaseMark) m).findFirst();
	}

	/** The branch's committed {@code org}, {@code component} and {@code status}, past the persistence context. */
	private Optional<BranchMark> committedBranch(UUID branch) {
		return branchRepository.findBranchMarks(branch.toString()).stream().findFirst();
	}

	private ComponentData componentOfOrg(UUID component, UUID org) {
		return getComponentService.getComponentData(component).filter(c -> org.equals(c.getOrg()))
				.orElseThrow(() -> new AccessDeniedException(
						"release reference: a component is gone or of another organization"));
	}

	private static boolean isDocument(ComponentData c) {
		return null != c.getIdentifiers()
				&& c.getIdentifiers().stream().anyMatch(i -> null != i && DOCUMENT_IDENTIFIER_TYPES.contains(i.getIdType()));
	}

	/** The answer for one row, or null when it is not served (see {@link #views}). */
	private ReleaseReferenceView view(ReleaseReference row) {
		List<ReleaseReferenceView> v = views(List.of(row));
		return v.isEmpty() ? null : v.get(0);
	}

	/** Whether the answers carry the scope of their live links. */
	enum ScopeRead { WITH_SCOPE, WITHOUT_SCOPE }

	/** The answers of a mutation: its writer was checked on both ends, and a mutation answers no scope. */
	List<ReleaseReferenceView> views(List<ReleaseReference> rows) {
		return views(rows, ComponentReadFilter.all(), ScopeRead.WITHOUT_SCOPE);
	}

	/**
	 * The answers for these rows (design 3.7 steps 1 to 5). (1) A row whose two components the caller does not both
	 * read is left out, before anything of its ends is loaded. (2, 3) One read of the components and one of the
	 * release marks, whatever the number of rows. (5) A row is not served, with one warning that names its uuid only,
	 * when its source release, its pinned release or either component did not come back, came back of another
	 * organization, or holds the release in another component than the link's copy says (D16); a branch link
	 * (TPF-352, design 3.6 steps 2a and 5) when its branch did not come back, is of another organization or of
	 * another component than the link's copy, from one read of the branches whatever the number of rows. It is
	 * served with its kind, branch and lifecycle and, when a release of the branch reaches its threshold, the newest
	 * such release as its source (TPF-352, design 3.5 and 3.6); no source release when none does. (4) With scope, each
	 * live link that is served gets its scope: a pin its release, a range the releases of its target component it
	 * holds, from one scan per distinct target component with a readable range; a range is read once per text.
	 */
	List<ReleaseReferenceView> views(List<ReleaseReference> rows, ComponentReadFilter filter, ScopeRead scopeRead) {
		return views(rows, filter, scopeRead, null);
	}

	/**
	 * As above, with the release {@code viewed} (TPF-352): the release of read (a), against which a branch link's
	 * supersession is judged, or null. A branch link is not served when the viewed release is not in the link's
	 * branch (it was moved since the fetcher read it) or did not come back. Steps 2a and 3a: one read of the
	 * branches and one batch for the newest releases per branch, component and lifecycle, whatever the number of links, and no
	 * statement when there is nothing to read.
	 */
	List<ReleaseReferenceView> views(List<ReleaseReference> rows, ComponentReadFilter filter, ScopeRead scopeRead,
			UUID viewed) {
		List<ReleaseReference> shown = new ArrayList<>();
		List<ReleaseReferenceData> links = new ArrayList<>();
		for (ReleaseReference row : rows) {
			ReleaseReferenceData l = ReleaseReferenceData.dataFromRecord(row);
			if (filter.covers(l.getSourceComponent()) && filter.covers(l.getTargetComponent())) {
				shown.add(row);
				links.add(l);
			}
		}
		Set<UUID> componentUuids = new LinkedHashSet<>();
		Set<UUID> releaseUuids = new LinkedHashSet<>();
		Set<UUID> branchUuids = new LinkedHashSet<>();
		for (ReleaseReferenceData l : links) {
			componentUuids.add(l.getSourceComponent());
			componentUuids.add(l.getTargetComponent());
			releaseUuids.add(l.getSourceRelease());
			branchUuids.add(l.getSourceBranch());
			if (null != l.getTargetRelease()) releaseUuids.add(l.getTargetRelease());
		}
		if (null != viewed && !links.isEmpty()) releaseUuids.add(viewed);
		componentUuids.remove(null);
		releaseUuids.remove(null);
		branchUuids.remove(null);
		Map<UUID, ComponentData> components = componentUuids.isEmpty() ? Map.of()
				: getComponentService.getListOfComponentData(componentUuids).stream()
						.collect(Collectors.toMap(ComponentData::getUuid, c -> c, (a, b) -> a));
		Map<UUID, BranchReleaseMark> marks = new HashMap<>();
		if (!releaseUuids.isEmpty()) {
			String csv = releaseUuids.stream().map(UUID::toString).collect(Collectors.joining(","));
			for (BranchReleaseMark m : releaseRepository.findReleaseMarks(csv)) marks.put(m.getUuid(), m);
		}
		Map<UUID, BranchMark> branches = new HashMap<>();
		if (!branchUuids.isEmpty()) {
			String csv = branchUuids.stream().map(UUID::toString).collect(Collectors.joining(","));
			for (BranchMark b : branchRepository.findBranchMarks(csv)) branches.put(b.getUuid(), b);
		}
		BranchReleaseMark viewedMark = null == viewed ? null : marks.get(viewed);
		Map<String, List<BranchReleaseMark>> newest = newestOfBranches(links, marks);
		Map<String, ReleaseRange> read = new HashMap<>();
		Map<UUID, List<ReleaseMark>> scanned = new HashMap<>();
		List<ReleaseReferenceView> out = new ArrayList<>();
		for (int i = 0; i < links.size(); i++) {
			ReleaseReferenceData l = links.get(i);
			ReleaseReference row = shown.get(i);
			boolean branchLink = ReleaseReferenceSourceKind.BRANCH == l.sourceKind();
			BranchReleaseMark source = branchLink ? null : marks.get(l.getSourceRelease());
			BranchMark branch = branchLink ? branches.get(l.getSourceBranch()) : null;
			ReleaseMark target = null == l.getTargetRelease() ? null : marks.get(l.getTargetRelease());
			ComponentData sourceComponent = components.get(l.getSourceComponent());
			ComponentData targetComponent = components.get(l.getTargetComponent());
			String org = String.valueOf(l.getOrg());
			String ownComponent = String.valueOf(l.getSourceComponent());
			boolean sourceServed = branchLink
					? null != branch && org.equals(branch.getOrg()) && ownComponent.equals(branch.getComponent())
							&& (null == viewed || (null != viewedMark
									&& String.valueOf(l.getSourceBranch()).equals(viewedMark.getBranch())))
					: null != source && org.equals(source.getOrg()) && ownComponent.equals(source.getComponent());
			boolean served = sourceServed && null != sourceComponent && null != targetComponent
					&& (null == l.getTargetRelease() || null != target)
					&& Objects.equals(l.getOrg(), sourceComponent.getOrg())
					&& Objects.equals(l.getOrg(), targetComponent.getOrg())
					&& (null == target || (org.equals(target.getOrg())
							&& String.valueOf(l.getTargetComponent()).equals(target.getComponent())));
			if (!served) {
				log.warn("Release reference {} is not served: an end is missing, of another organization or moved",
						l.getUuid());
				continue;
			}
			ReleaseRange range = null;
			if (l.isRange()) {
				ReleaseScheme scheme = ReleaseScheme.ofVersionSchema(targetComponent.getVersionSchema());
				range = read.computeIfAbsent(scheme.name() + " " + l.getTargetRange(),
						k -> VersRanges.releaseRange(scheme, l.getTargetRange()));
			}
			ReleaseReferenceView.Release targetRelease = null == target ? null : ReleaseReferenceScopes.release(target);
			ReleaseReferenceView.Scope scope = null;
			if (ScopeRead.WITH_SCOPE == scopeRead && l.isActive()) {
				if (null == range) {
					scope = ReleaseReferenceScopes.pin(targetRelease);
				} else {
					List<ReleaseMark> releases = !range.readable() ? List.of()
							: scanned.computeIfAbsent(l.getTargetComponent(), c -> releaseRepository
									.findReleaseMarksOfComponent(c.toString(), scanLimit + 1));
					scope = ReleaseReferenceScopes.evaluate(range, releases, scanLimit, LIST_LIMIT);
				}
			}
			ReleaseReferenceView.Release resolvedView = null;
			ReleaseReferenceSupersession supersession = null;
			ReleaseReferenceView.Release supersededBy = null;
			if (l.isActive() && branchLink) {
				Optional<BranchReleaseMark> resolved = ReleaseReferenceSupersessions.latest(
						candidates(newest, String.valueOf(l.getSourceBranch()), org, ownComponent),
						l.getMinLifecycle());
				supersession = ReleaseReferenceSupersessions.ofBranchLink(resolved, viewedMark);
				resolvedView = resolved.map(ReleaseReferenceScopes::release).orElse(null);
				if (ReleaseReferenceSupersession.SUPERSEDED == supersession) supersededBy = resolvedView;
			} else if (l.isActive() && ReleaseReferenceType.DESCRIBES == l.getType() && null != source.getBranch()) {
				Optional<BranchReleaseMark> latest = ReleaseReferenceSupersessions.latest(
						candidates(newest, source.getBranch(), org, ownComponent),
						ReleaseReferenceMinLifecycle.DEFAULT);
				supersession = ReleaseReferenceSupersessions.ofReleaseLink(source, latest);
				if (ReleaseReferenceSupersession.SUPERSEDED == supersession) {
					supersededBy = latest.map(ReleaseReferenceScopes::release).orElse(null);
				}
			} else if (l.isActive() && ReleaseReferenceType.DESCRIBES == l.getType()) {
				supersession = ReleaseReferenceSupersession.CURRENT;
			}
			out.add(new ReleaseReferenceView(l.getUuid(), l.getOrg(), l.getType(), l.getStatus(), l.getNote(),
					utc(row.getCreatedDate()), l.getCreatedBy(), utc(l.getArchivedDate()), l.getArchivedBy(),
					branchLink ? resolvedView : ReleaseReferenceScopes.release(source), l.sourceKind(), branchOf(branch),
					l.getMinLifecycle(), componentOf(sourceComponent), componentOf(targetComponent),
					l.targetMode(), targetRelease, l.getTargetRange(), extentOf(range), scope, supersession,
					supersededBy));
		}
		return out;
	}

	/**
	 * Step 3a: the newest release per branch, component and lifecycle for every branch a live link needs, one statement per
	 * organization of the links (one in practice): the {@code sourceBranch} of every live branch link and the
	 * {@code branch} of the source release of every live DESCRIBES release link. Grouped by branch text; no
	 * statement when there is no such branch.
	 */
	private Map<String, List<BranchReleaseMark>> newestOfBranches(List<ReleaseReferenceData> links,
			Map<UUID, BranchReleaseMark> marks) {
		Map<UUID, Set<String>> branchesOfOrg = new HashMap<>();
		for (ReleaseReferenceData l : links) {
			if (!l.isActive() || null == l.getOrg()) continue;
			String branch = null;
			if (null != l.getSourceBranch()) {
				branch = l.getSourceBranch().toString();
			} else if (ReleaseReferenceType.DESCRIBES == l.getType() && null != marks.get(l.getSourceRelease())) {
				branch = marks.get(l.getSourceRelease()).getBranch();
			}
			if (null != branch) branchesOfOrg.computeIfAbsent(l.getOrg(), o -> new LinkedHashSet<>()).add(branch);
		}
		Map<String, List<BranchReleaseMark>> out = new HashMap<>();
		String lifecycles = String.join(",", ReleaseReferenceSupersessions.COUNTED_LIFECYCLES);
		for (Map.Entry<UUID, Set<String>> e : branchesOfOrg.entrySet()) {
			for (BranchReleaseMark m : releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(
					String.join(",", e.getValue()), lifecycles, e.getKey().toString())) {
				out.computeIfAbsent(m.getBranch(), b -> new ArrayList<>()).add(m);
			}
		}
		return out;
	}

	/** The rows of one branch that are of the link's organization and component; any other row is ignored. */
	private static List<BranchReleaseMark> candidates(Map<String, List<BranchReleaseMark>> newest, String branch,
			String org, String component) {
		return newest.getOrDefault(branch, List.of()).stream()
				.filter(m -> org.equals(m.getOrg()) && component.equals(m.getComponent())).toList();
	}

	/** The extent of a range read under the target component's current scheme; null for a pin or unreadable. */
	private static ReleaseReferenceRangeExtent extentOf(ReleaseRange range) {
		if (null == range || !range.readable()) return null;
		return ReleaseRange.Extent.STANDING == range.extent() ? ReleaseReferenceRangeExtent.STANDING
				: ReleaseReferenceRangeExtent.BOUNDED;
	}

	/** The branch of a branch link as the answer shows it; null for a release link. */
	private static ReleaseReferenceView.Branch branchOf(BranchMark b) {
		if (null == b) return null;
		return new ReleaseReferenceView.Branch(b.getUuid(), b.getName(), EnumUtils.getEnum(BranchType.class, b.getType()),
				EnumUtils.getEnum(StatusEnum.class, b.getStatus()));
	}

	private static ReleaseReferenceView.Component componentOf(ComponentData c) {
		List<RearmIdentifier> documents = null == c.getIdentifiers() ? List.of()
				: c.getIdentifiers().stream()
						.filter(i -> null != i && DOCUMENT_IDENTIFIER_TYPES.contains(i.getIdType())).toList();
		return new ReleaseReferenceView.Component(c.getUuid(), c.getName(), c.getType(), c.getStatus(), documents);
	}

	private static ZonedDateTime utc(ZonedDateTime t) {
		return null == t ? null : t.withZoneSameInstant(ZoneOffset.UTC);
	}
}
