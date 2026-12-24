/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.common.LogSafe;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.BranchData;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.UncontrolledRisks;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.service.kev.KevCatalogStateService;
import lombok.extern.slf4j.Slf4j;

/**
 * One resolver decides which analysis record answers for each finding of a release (FDAW-17 / FDAW-73 3.3),
 * for the VDR, the VEX and every other assessment reader, so a gate and a document cannot pick different
 * records. Rules, numbered as in the design:
 * <ol start="0">
 *   <li>KEV membership is read live from the organisation's KEV assertions, never from the stored stamp.</li>
 *   <li>A finding is split into one line per distinct source analysis state.</li>
 *   <li>A finding without a purl or an id has no key and no record.</li>
 *   <li>Only records whose scope is really the release's (its own RELEASE, BRANCH, COMPONENT record, or the
 *       organisation's ORG record) are candidates.</li>
 *   <li>Precedence: the release's narrow record, then each kept source release's narrow record in uuid string
 *       order, then the ORG record; a source release of another organisation is never read.</li>
 *   <li>The entry is the record's latest history entry at or before the cut-off.</li>
 *   <li>The effective state is the state the VDR prints.</li>
 *   <li>A fixed order: id, purl, group state.</li>
 *   <li>One reading, and no swallowed failure: every read failure throws to the caller.</li>
 * </ol>
 */
@Slf4j
@Service
public class FindingAssessmentResolver {

	/** The records of ONE release for one analysis key: the narrowest of its own RELEASE, BRANCH and COMPONENT records, and the ORG record. */
	public record Candidates(VulnAnalysisData narrow, VulnAnalysisData org) {}

	/** Rule 7's group order: EXPLOITABLE, IN_TRIAGE, FALSE_POSITIVE, NOT_AFFECTED, RESOLVED (enum order), null last. */
	private static final Comparator<AnalysisState> GROUP_ORDER = Comparator.nullsLast(Comparator.naturalOrder());

	private static final Comparator<ResolvedFinding> LINE_ORDER = Comparator
			.comparing((ResolvedFinding l) -> l.finding().vulnId(), Comparator.nullsFirst(Comparator.<String>naturalOrder()))
			.thenComparing(l -> l.finding().purl(), Comparator.nullsFirst(Comparator.<String>naturalOrder()))
			.thenComparing(ResolvedFinding::groupState, GROUP_ORDER);

	/** Of two records of one slot, the later createdDate wins, then the larger uuid string. */
	private static final Comparator<VulnAnalysisData> LEGACY_PAIR_ORDER = Comparator
			.comparing(VulnAnalysisData::getCreatedDate, Comparator.nullsFirst(Comparator.<ZonedDateTime>naturalOrder()))
			.thenComparing(v -> v.getUuid().toString());

	@Autowired
	private VulnAnalysisService vulnAnalysisService;

	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private BranchService branchService;

	@Autowired
	private ReleaseMetricsComputeService releaseMetricsComputeService;

	@Autowired
	private KevCatalogStateService kevCatalogStateService;

	/** The release's stored findings with knownExploited replaced by the live catalog answer; empty for null metrics. Never writes. */
	public List<VulnerabilityDto> liveFindings(ReleaseData rd) {
		ReleaseMetricsDto metrics = rd.getMetrics();
		if (null == metrics) return List.of();
		return releaseMetricsComputeService.knownExploitedStampedCopy(rd.getOrg(), metrics).getVulnerabilityDetails();
	}

	/** Every finding of {@link #liveFindings}, resolved and in rule 7's order; cutOffDate null = now. */
	public List<ResolvedFinding> resolve(ReleaseData rd, ZonedDateTime cutOffDate) throws RelizaException {
		List<VulnerabilityDto> findings = liveFindings(rd);
		if (findings.isEmpty()) return List.of();
		Map<String, Candidates> self = candidatesByKey(rd);
		Set<UUID> sourceReleases = new LinkedHashSet<>();
		for (VulnerabilityDto f : findings) {
			if (null == f.sources()) continue;
			for (FindingSourceDto s : f.sources()) sourceReleases.add(s.release());
		}
		Map<UUID, Map<String, Candidates>> bySource = sourceCandidates(rd, sourceReleases);
		List<ResolvedFinding> out = new ArrayList<>();
		for (VulnerabilityDto f : findings) {
			out.addAll(resolveOne(f, rd.getUuid(), self, bySource, cutOffDate));
		}
		out.sort(LINE_ORDER);
		return out;
	}

	/** {@link #resolve} at now and the catalog's state, read once, one after the other (rule 8). */
	public AssessmentSnapshot snapshot(ReleaseData rd) throws RelizaException {
		return new AssessmentSnapshot(rd.getUuid(), resolve(rd, null), kevCatalogStateService.forOrg(rd.getOrg()));
	}

	/** The eligible records of the documented release by analysis key (rule 3). A failed read throws (rule 8). */
	public Map<String, Candidates> candidatesByKey(ReleaseData self) throws RelizaException {
		return candidatesAt(placeOf(self));
	}

	/** The release's place (FDAW-227 3.8): its org, uuid, branch and the branch's component. A failed read throws. */
	private Place placeOf(ReleaseData self) throws RelizaException {
		BranchData branch = branchService.getBranchData(self.getBranch()).orElseThrow(
				() -> new RelizaException("Branch not found for release: " + self.getBranch()));
		return new Place(self.getOrg(), self.getUuid(), self.getBranch(), branch.getComponent());
	}

	private Map<String, Candidates> candidatesAt(Place place) throws RelizaException {
		List<VulnAnalysisData> rows = vulnAnalysisService.findAllVulnAnalysisAffectingRelease(place.release());
		return candidatesOf(rows, place.org(), place.release(), place.branch(), place.component());
	}

	/**
	 * The eligible records of the source releases of self's findings, by release (rules 3 and 4). A release
	 * that is not a release of self's organisation has no entry and none of its records is read; null and
	 * self's own uuid are ignored. A failed read throws.
	 */
	public Map<UUID, Map<String, Candidates>> sourceCandidates(ReleaseData self, Collection<UUID> sourceReleases)
			throws RelizaException {
		Map<UUID, Map<String, Candidates>> out = new HashMap<>();
		readSources(self, sourceReleases, out, new HashMap<>());
		return out;
	}

	/** {@link #sourceCandidates}, also filling each kept source's place (FDAW-227 3.8 6b). */
	private void readSources(ReleaseData self, Collection<UUID> sourceReleases, Map<UUID, Map<String, Candidates>> out,
			Map<UUID, Place> places) throws RelizaException {
		for (UUID s : new LinkedHashSet<>(sourceReleases)) {
			if (null == s || s.equals(self.getUuid())) continue;
			Optional<ReleaseData> source = sharedReleaseService.getReleaseData(s, self.getOrg());
			if (source.isEmpty() || !SharedReleaseService.isReferenceableFromOrg(source.get().getOrg(), self.getOrg())) {
				log.warn("Finding source release {} of release {} is not a release of its organization; its analysis records are not read",
						s, self.getUuid());
				continue;
			}
			Place place = placeOf(source.get());
			places.put(s, place);
			out.put(s, candidatesAt(place));
		}
	}

	/** Per key, narrow when present, else org: the one record that answers for this release alone. */
	public Map<String, VulnAnalysisData> analysisByKey(ReleaseData self) throws RelizaException {
		Map<String, VulnAnalysisData> out = new HashMap<>();
		for (Map.Entry<String, Candidates> e : candidatesByKey(self).entrySet()) {
			Candidates c = e.getValue();
			out.put(e.getKey(), null != c.narrow() ? c.narrow() : c.org());
		}
		return out;
	}

	/** Rule 3, pure: no service, no clock. */
	static Map<String, Candidates> candidatesOf(List<VulnAnalysisData> records, UUID org, UUID release, UUID branch,
			UUID component) {
		Map<String, VulnAnalysisData> narrow = new HashMap<>();
		Map<String, Integer> narrowRank = new HashMap<>();
		Map<String, VulnAnalysisData> orgRecords = new HashMap<>();
		for (VulnAnalysisData r : records) {
			if (FindingType.VULNERABILITY != r.getFindingType() || null == org || !org.equals(r.getOrg())) continue;
			String key = ReleaseService.computeAnalysisKey(r.getLocation(), r.getFindingId());
			if (AnalysisScope.ORG == r.getScope()) {
				orgRecords.merge(key, r, FindingAssessmentResolver::later);
				continue;
			}
			int rank = rankOf(r, release, branch, component);
			if (rank == 0) continue;
			Integer held = narrowRank.get(key);
			if (null == held || rank < held) {
				narrow.put(key, r);
				narrowRank.put(key, rank);
			} else if (rank == held) {
				narrow.put(key, later(narrow.get(key), r));
			}
		}
		Set<String> keys = new LinkedHashSet<>(narrow.keySet());
		keys.addAll(orgRecords.keySet());
		Map<String, Candidates> out = new HashMap<>();
		for (String k : keys) out.put(k, new Candidates(narrow.get(k), orgRecords.get(k)));
		return out;
	}

	/** 1 RELEASE, 2 BRANCH, 3 COMPONENT when the record's scopeUuid is this release's; 0 when not eligible. */
	static int rankOf(VulnAnalysisData r, UUID release, UUID branch, UUID component) {
		if (null == r.getScope() || null == r.getScopeUuid()) return 0;
		return switch (r.getScope()) {
			case RELEASE -> r.getScopeUuid().equals(release) ? 1 : 0;
			case BRANCH -> r.getScopeUuid().equals(branch) ? 2 : 0;
			case COMPONENT -> r.getScopeUuid().equals(component) ? 3 : 0;
			case ORG, RESOURCE_GROUP -> 0;
		};
	}

	private static VulnAnalysisData later(VulnAnalysisData a, VulnAnalysisData b) {
		return LEGACY_PAIR_ORDER.compare(a, b) >= 0 ? a : b;
	}

	/** Rules 1, 2, 4, 5, 6 and the group order of rule 7 for one finding, pure. */
	static List<ResolvedFinding> resolveOne(VulnerabilityDto finding, UUID self, Map<String, Candidates> selfCandidates,
			Map<UUID, Map<String, Candidates>> bySourceRelease, ZonedDateTime cutOffDate) {
		Map<AnalysisState, List<FindingSourceDto>> groups = new LinkedHashMap<>();
		if (null != finding.sources() && !finding.sources().isEmpty()) {
			for (FindingSourceDto s : finding.sources()) {
				groups.computeIfAbsent(s.analysisState(), k -> new ArrayList<>()).add(s);
			}
		} else {
			groups.put(finding.analysisState(), new ArrayList<>());
		}
		List<AnalysisState> order = new ArrayList<>(groups.keySet());
		order.sort(GROUP_ORDER);
		List<ResolvedFinding> out = new ArrayList<>(order.size());
		for (AnalysisState groupState : order) {
			List<FindingSourceDto> sources = List.copyOf(groups.get(groupState));
			VulnAnalysisData record = recordOf(finding, self, sources, selfCandidates, bySourceRelease);
			VulnAnalysisData.AnalysisHistory entry = null == record ? null
					: ReleaseService.latestAnalysisHistoryAtOrBefore(record.getAnalysisHistory(), cutOffDate);
			out.add(new ResolvedFinding(finding, groupState, sources, record, entry,
					effectiveStateOf(groupState, record, entry, cutOffDate)));
		}
		return out;
	}

	/** Rules 2 and 4: the first record present in the walk, or null. */
	static VulnAnalysisData recordOf(VulnerabilityDto finding, UUID self, List<FindingSourceDto> sources,
			Map<String, Candidates> selfCandidates, Map<UUID, Map<String, Candidates>> bySourceRelease) {
		if (StringUtils.isBlank(finding.purl())
				|| StringUtils.isBlank(finding.vulnId())) {
			return null;
		}
		String key = ReleaseService.computeAnalysisKey(finding.purl(), finding.vulnId());
		Candidates own = selfCandidates.get(key);
		if (null != own && null != own.narrow()) return own.narrow();
		Set<String> sourceOrder = new TreeSet<>();
		Map<String, UUID> byString = new HashMap<>();
		for (FindingSourceDto s : sources) {
			if (null == s.release() || s.release().equals(self)) continue;
			sourceOrder.add(s.release().toString());
			byString.put(s.release().toString(), s.release());
		}
		for (String s : sourceOrder) {
			Map<String, Candidates> map = bySourceRelease.get(byString.get(s));
			Candidates c = null == map ? null : map.get(key);
			if (null != c && null != c.narrow()) return c.narrow();
		}
		return null == own ? null : own.org();
	}

	/**
	 * The record that will answer for a line once {@code target} is written at its own scope (FDAW-211 / FDAW-175
	 * 3.2 step 7, F-7): rule 4's walk ({@link #recordOf}) over {@link #withTarget} of the release's candidates
	 * (FDAW-227 3.8 moved the slot rule there). The release VEX import's preview reads it to tell whether a narrower
	 * record keeps answering. {@code target} must carry the finding's key, scope and scope uuid.
	 */
	static VulnAnalysisData answeringRecordAfter(VulnerabilityDto finding, Place self, List<FindingSourceDto> sources,
			Map<String, Candidates> selfCandidates, Map<UUID, Map<String, Candidates>> bySourceRelease,
			VulnAnalysisData target) {
		String key = ReleaseService.computeAnalysisKey(finding.purl(), finding.vulnId());
		return recordOf(finding, self.release(), sources, withTarget(selfCandidates, key, target, self),
				bySourceRelease);
	}

	/** A release's place: what {@link #rankOf} needs (FDAW-227 3.8). */
	public record Place(UUID org, UUID release, UUID branch, UUID component) {}

	/** At most this many releases a 6b target covers (its branch's or component's releases); past it, 6b answers true. */
	public static final int MAX_SHADOW_COVERED = 500;

	/** At most this many releases 6b checks (covered releases listing the finding, and their products); past it, true. */
	public static final int MAX_SHADOW_PROBES = 200;

	/**
	 * The candidates with {@code target} written at its slot for {@code place} (FDAW-227 3.8, pure): an ORG target of
	 * place's org takes the ORG slot; a narrow target eligible for place ({@link #rankOf} above 0) takes the narrow
	 * slot when it is narrower than, or at the slot of, the held narrow record; otherwise the map is returned
	 * unchanged. A copy; the argument is not changed.
	 */
	static Map<String, Candidates> withTarget(Map<String, Candidates> candidates, String key, VulnAnalysisData target,
			Place place) {
		Map<String, Candidates> out = new HashMap<>(candidates);
		Candidates own = candidates.get(key);
		VulnAnalysisData narrow = null == own ? null : own.narrow();
		VulnAnalysisData org = null == own ? null : own.org();
		if (AnalysisScope.ORG == target.getScope()) {
			if (null == place.org() || !place.org().equals(target.getOrg())) return out;
			org = target;
		} else {
			if (0 == rankOf(target, place.release(), place.branch(), place.component())) return out;
			if (null != narrow && scopeRank(target.getScope()) > scopeRank(narrow.getScope())) return out;
			narrow = target;
		}
		out.put(key, new Candidates(narrow, org));
		return out;
	}

	/**
	 * FDAW-227 3.8 6b for one finding of one release, pure: true when a line of the finding is an uncontrolled risk
	 * now ({@link UncontrolledRisks#isUncontrolled} over {@link #resolveOne}'s line) and {@code target} would answer
	 * that line once written at its slot ({@link #recordOf} over {@link #withTarget} of the release's candidates and
	 * of each kept source's). False for a target that {@link UncontrolledRisks#isUncontrolledRecord} holds for (it
	 * would keep the line an uncontrolled risk). FDAW-250 round 1 (T-2): the state alone no longer decides; an
	 * EXPLOITABLE target without NOT_ACCEPTABLE is checked like any other.
	 */
	static boolean hidesUncontrolled(VulnerabilityDto finding, Place self, Map<String, Candidates> selfCandidates,
			Map<UUID, Place> sourcePlaces, Map<UUID, Map<String, Candidates>> bySourceRelease, VulnAnalysisData target) {
		if (UncontrolledRisks.isUncontrolledRecord(target)) return false;
		if (StringUtils.isBlank(finding.purl()) || StringUtils.isBlank(finding.vulnId())) return false;
		String key = ReleaseService.computeAnalysisKey(finding.purl(), finding.vulnId());
		Map<String, Candidates> selfWith = withTarget(selfCandidates, key, target, self);
		Map<UUID, Map<String, Candidates>> bySourceWith = new HashMap<>();
		for (Map.Entry<UUID, Map<String, Candidates>> e : bySourceRelease.entrySet()) {
			Place p = null == sourcePlaces ? null : sourcePlaces.get(e.getKey());
			bySourceWith.put(e.getKey(), null == p ? e.getValue() : withTarget(e.getValue(), key, target, p));
		}
		for (ResolvedFinding line : resolveOne(finding, self.release(), selfCandidates, bySourceRelease, null)) {
			if (!UncontrolledRisks.isUncontrolled(line)) continue;
			if (target == recordOf(finding, self.release(), line.sources(), selfWith, bySourceWith)) return true;
		}
		return false;
	}

	/**
	 * FDAW-227 3.8 6b for an import: whether writing a record in {@code state} at ({@code scope}, {@code scopeUuid})
	 * for the key would hide an uncontrolled risk of any release of {@code org} that lists the finding now. Steps 1
	 * and 2 are {@link UncontrolledRisks#uncontrolledElsewhere} (no read when it answers false). Fails closed (true)
	 * on a read failure or past {@link #MAX_SHADOW_COVERED} / {@link #MAX_SHADOW_PROBES}.
	 */
	public boolean wouldHideUncontrolledRisk(UUID org, String location, String findingId, AnalysisScope scope,
			UUID scopeUuid, AnalysisState state, List<VulnAnalysisData> keyRows) {
		if (!UncontrolledRisks.uncontrolledElsewhere(org, scope, scopeUuid, state, keyRows)) return false;
		String key = ReleaseService.computeAnalysisKey(location, findingId);
		UUID reading = scopeUuid;
		try {
			List<ReleaseData> covered;
			switch (scope) {
				case RELEASE -> {
					Optional<ReleaseData> rd = sharedReleaseService.getReleaseData(scopeUuid);
					if (rd.isEmpty()) return true;
					covered = List.of(rd.get());
				}
				case BRANCH -> covered = sharedReleaseService.listReleaseDataOfBranch(scopeUuid, MAX_SHADOW_COVERED + 1,
						false);
				case COMPONENT -> covered = sharedReleaseService.listReleaseDatasOfComponent(scopeUuid,
						MAX_SHADOW_COVERED + 1, 0);
				default -> {
					return false;
				}
			}
			if (covered.size() > MAX_SHADOW_COVERED) return true;
			Map<UUID, ReleaseData> toCheck = new LinkedHashMap<>();
			for (ReleaseData rd : covered) {
				if (org.equals(rd.getOrg()) && listsKey(rd, key)) toCheck.put(rd.getUuid(), rd);
			}
			if (toCheck.size() > MAX_SHADOW_PROBES) return true;
			Set<UUID> visited = new HashSet<>();
			for (ReleaseData rd : List.copyOf(toCheck.values())) {
				reading = rd.getUuid();
				for (ReleaseData product : sharedReleaseService.locateAllProductsOfRelease(rd, visited, org)) {
					if (org.equals(product.getOrg()) && listsKey(product, key)) {
						toCheck.putIfAbsent(product.getUuid(), product);
						if (toCheck.size() > MAX_SHADOW_PROBES) return true;
					}
				}
			}
			VulnAnalysisData target = VulnAnalysisData.createVulnAnalysisData(org, location, null, LocationType.PURL,
					findingId, null, FindingType.VULNERABILITY, scope, scopeUuid, null, null, null, state, null, null,
					null);
			// FDAW-250 round 1 (T-2): the conclusion the write would leave on the record (kept, or none on a create)
			target.setResidualRiskAcceptability(UncontrolledRisks.conclusionAt(org, scope, scopeUuid, keyRows));
			for (ReleaseData rd : toCheck.values()) {
				reading = rd.getUuid();
				List<VulnerabilityDto> findings = rd.getMetrics().getVulnerabilityDetails().stream()
						.filter(f -> keyOf(f).equals(key)).toList();
				Set<UUID> sources = new LinkedHashSet<>();
				for (VulnerabilityDto f : findings) {
					if (null != f.sources()) f.sources().forEach(src -> sources.add(src.release()));
				}
				Place self = placeOf(rd);
				Map<String, Candidates> selfCandidates = candidatesAt(self);
				Map<UUID, Map<String, Candidates>> bySource = new HashMap<>();
				Map<UUID, Place> places = new HashMap<>();
				readSources(rd, sources, bySource, places);
				for (VulnerabilityDto f : findings) {
					if (hidesUncontrolled(f, self, selfCandidates, places, bySource, target)) return true;
				}
			}
			return false;
		} catch (RelizaException | RuntimeException e) {
			// FDAW-250 round 2 (security F-2): document values only through LogSafe.text, never a throwable
			log.warn("Uncontrolled risk check of {} could not read release {}; the statement is staged: {}",
					LogSafe.text(key), reading, LogSafe.text(e.getMessage()));
			return true;
		}
	}

	/** Whether the release's stored findings hold the key. */
	private static boolean listsKey(ReleaseData rd, String key) {
		ReleaseMetricsDto metrics = rd.getMetrics();
		if (null == metrics || null == metrics.getVulnerabilityDetails()) return false;
		return metrics.getVulnerabilityDetails().stream().anyMatch(f -> keyOf(f).equals(key));
	}

	/** The analysis key of a finding, or "" for one without a purl or an id (rule 2). */
	private static String keyOf(VulnerabilityDto f) {
		if (null == f || StringUtils.isBlank(f.purl()) || StringUtils.isBlank(f.vulnId())) return "";
		return ReleaseService.computeAnalysisKey(f.purl(), f.vulnId());
	}

	/** RELEASE 1, BRANCH 2, COMPONENT 3, anything else after them. */
	private static int scopeRank(AnalysisScope scope) {
		if (null == scope) return 4;
		return switch (scope) {
			case RELEASE -> 1;
			case BRANCH -> 2;
			case COMPONENT -> 3;
			case ORG, RESOURCE_GROUP -> 4;
		};
	}

	/** Rule 6: the state the VDR prints in analysis.state, or null when it prints no state. */
	private static AnalysisState effectiveStateOf(AnalysisState groupState, VulnAnalysisData record,
			VulnAnalysisData.AnalysisHistory entry, ZonedDateTime cutOffDate) {
		if (null != entry) return null != entry.getState() ? entry.getState() : groupState;
		if (null != record && null != record.getAnalysisState() && (null == cutOffDate
				|| null == record.getCreatedDate() || !record.getCreatedDate().isAfter(cutOffDate))) {
			return record.getAnalysisState();
		}
		return groupState;
	}
}
