/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.SpdxLicenseExpressions;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentData;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayAudit;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportBulkOutcome;
import io.reliza.model.SupportBulkResult;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportTextBounds;
import io.reliza.repositories.SbomComponentOverlayAuditRepository;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomOverlayRuleRepository;
import io.reliza.service.SbomComponentService.SupportBulkRun;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * The manual overlays of an organization (FDAW-15 3.3, 3.8): the third-party supplier and licence of an
 * identified component, the description of a keyless vendored node, the supplier sweep, the vendored support
 * save, and the fingerprint readers. Every write runs after the fetcher's gate, re-bounds its inputs as its
 * first statement (the invariant of what is stored), and takes the per-key advisory lock before it reads or
 * creates, so a second writer of a key waits for the first commit and finds the row: no unique-violation path
 * exists and none is caught. A current-state change commits only with its audit row. Every verb here reads and
 * writes the key's MANUAL row only; the rule pass writes the RULE row through {@link #writeRuleRow} (FDAW-20
 * 3.5), and the readers that resolve both are {@link #effectiveOverlaysFor} and {@link #fingerprintLines}.
 */
@Slf4j
@Service
public class SbomComponentOverlayService {

	static final String NOT_FOUND = "sbom component not found";
	static final String ROOT_REFUSED = "a root component's supplier and licence are declared on the component, not overlaid";
	static final String VENDORED_ONLY = "description and origin are for vendored components; this component is"
			+ " identified by its uploaded SBOM";
	static final String SAY_SOMETHING = "a description must say something: supply an origin, a supplier, a licence"
			+ " or a description";
	static final String DESCRIPTION_NOT_FOUND = "vendored description not found";
	static final String DESCRIBE_FIRST = "describe the component before attesting its support";
	static final String REASON_REQUIRED = "removing a description needs a reason";
	static final String COMPONENT_NOT_IN_ORG = "component not found in this organization";
	static final String CLASSIFICATION_INVALID = "classification must be DEV or RUNTIME";
	static final String ROOT_NOT_CLASSIFIED = "a root component is the release itself and is never classified";
	static final String VENDORED_NOT_CLASSIFIED = "vendored code is shipped code and is never classified";
	/** The audit reason of a RULE row the rule pass removes (FDAW-20 3.12). */
	public static final String RULE_REMOVAL_REASON = "rule pass: no active rule applies";
	private static final String FAILED_ROW = "could not be written; see server logs for this component";

	@Autowired private SbomComponentOverlayRepository overlayRepository;
	@Autowired private SbomComponentOverlayAuditRepository auditRepository;
	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private SupportBulkActService supportBulkActService;
	@Autowired private SbomOverlayRuleRepository ruleRepository;

	/** So the sweep reaches {@link #applySupplierIsolated} through the proxy and picks up its REQUIRES_NEW. */
	@Autowired @Lazy private SbomComponentOverlayService self;

	@PersistenceContext
	private EntityManager entityManager;

	/**
	 * The supplier and licence of an identified component, field by field, or all four on a row already
	 * described as vendored, and its classification (FDAW-20 3.8), never on a root, a VENDORED row or one of the
	 * organization's minted keys. Answers the row, null when no row exists and the patch changed nothing.
	 */
	@Transactional(rollbackFor = Exception.class)
	public SbomComponentOverlay setComponentOverlay(UUID sbomComponentUuid, SbomComponentOverlayPatch unbounded,
			String unboundedReason, UUID assertedBy) {
		SbomComponentOverlayPatch patch = SupportTextBounds.boundedOverlay(unbounded);
		String reason = boundedReason(unboundedReason);
		SbomComponent sc = sbomComponentRepository.findById(sbomComponentUuid)
				.orElseThrow(() -> new IllegalArgumentException(NOT_FOUND));
		if (SbomComponentData.dataFromRecord(sc).root()) {
			throw new IllegalArgumentException(null != patch.classification() ? ROOT_NOT_CLASSIFIED : ROOT_REFUSED);
		}
		UUID org = sc.getOrg();
		String key = sc.getCanonicalPurl();
		lock(org, key);
		SbomComponentOverlay row = manualRow(org, key).orElse(null);
		// vendored code is shipped code: a VENDORED row, or a minted key with only a born component row (FDAW-59 F-2,
		// the rule pass's own eligibility test), never takes a classification
		if (null != patch.classification() && ((null != row && OverlayKind.VENDORED == row.getKind())
				|| !mintedKeysOf(org, List.of(key)).isEmpty())) {
			throw new IllegalArgumentException(VENDORED_NOT_CLASSIFIED);
		}
		if ((null != patch.description() || null != patch.origin())
				&& (null == row || OverlayKind.VENDORED != row.getKind())) {
			throw new IllegalArgumentException(VENDORED_ONLY);
		}
		return write(row, org, key, OverlayKind.COMPONENT, null, null, canonicalLicence(patch), reason, assertedBy);
	}

	/**
	 * The sweep (3.3 item 2): resolved by the B2 selector, refused over the cap before any row is loaded, the
	 * act minted here, each row decided and written in its own transaction under the per-key lock, one
	 * receipt. Skips a component that has a supplier, entered or from a rule: the ACTIVE rules as saved decide,
	 * applied or not, and no RULE row is read or written. The rules are read once before the loop as a first
	 * filter and again for each row under its lock, so a rule created or activated during the sweep stops the
	 * rows after it, and so does a rule edited during the sweep: each read sees the rules as committed, not a
	 * copy the request's shared persistence context (open-in-view) holds. A row the first read skipped is not
	 * checked again, so a rule disabled or narrowed during the sweep still skips its rows (the safe direction:
	 * no supplier is written). Rule create, activate and edit take no
	 * per-key lock: this narrows the race to the one row being written when the rule commits, it does not close
	 * it. Touches neither {@code sbom_component_support} nor its audit.
	 */
	public SupportBulkRun bulkSetSupplierBySelector(UUID org, SupportBulkSelector selector, UUID releaseUuid,
			Collection<UUID> releaseComponents, String supplier, String reason, UUID assertedBy) {
		return bulkSetSupplierBySelector(org, selector, releaseUuid, releaseComponents, supplier, reason, assertedBy,
				() -> {});
	}

	/** As above; {@code afterResolution} runs between the selector's resolution and the loop, for a test. */
	SupportBulkRun bulkSetSupplierBySelector(UUID org, SupportBulkSelector selector, UUID releaseUuid,
			Collection<UUID> releaseComponents, String supplier, String reason, UUID assertedBy,
			Runnable afterResolution) {
		return bulkSetSupplierBySelector(org, selector, releaseUuid, releaseComponents, supplier, reason, assertedBy,
				afterResolution, uuid -> {});
	}

	/**
	 * As above; {@code afterRow} runs, with the row's id, after each row that reached
	 * {@link #applySupplierIsolated} (not after a row outside the organization or one the first rule read
	 * skipped), for a test.
	 */
	SupportBulkRun bulkSetSupplierBySelector(UUID org, SupportBulkSelector selector, UUID releaseUuid,
			Collection<UUID> releaseComponents, String unboundedSupplier, String unboundedReason, UUID assertedBy,
			Runnable afterResolution, Consumer<UUID> afterRow) {
		String supplier = SupportTextBounds.boundedRequiredSupplier(unboundedSupplier);
		String reason = boundedReason(unboundedReason);
		List<UUID> ids = sbomComponentService.resolveSupportSelector(org, selector, releaseComponents);
		if (ids.size() > SbomComponentService.BULK_SUPPORT_MAX_IDS) {
			throw new IllegalArgumentException(SbomComponentService.supplierSelectorOverCap(selector, null != releaseUuid));
		}
		afterResolution.run();
		// open-in-view: a rule the request loaded earlier would otherwise answer its old state below
		entityManager.clear();
		UUID act = UUID.randomUUID();
		Map<UUID, SbomComponent> rows = new LinkedHashMap<>();
		sbomComponentRepository.findAllById(ids).forEach(sc -> rows.put(sc.getUuid(), sc));
		Set<String> ruleSupplied = ruleSuppliedKeys(org, rows.values().stream().filter(sc -> org.equals(sc.getOrg()))
				.map(SbomComponent::getCanonicalPurl).toList());
		List<SupportBulkResult> results = new ArrayList<>(ids.size());
		for (UUID uuid : ids) {
			SbomComponent sc = rows.get(uuid);
			if (null == sc || !org.equals(sc.getOrg())) {
				results.add(SupportBulkResult.failed(uuid, COMPONENT_NOT_IN_ORG));
				continue;
			}
			if (ruleSupplied.contains(sc.getCanonicalPurl())) {
				results.add(SupportBulkResult.skipped(uuid, SupportBulkOutcome.SKIPPED_HAS_SUPPLIER));
				continue;
			}
			try {
				SupportBulkOutcome outcome = self.applySupplierIsolated(sc.getCanonicalPurl(), org, supplier, act,
						assertedBy, reason);
				results.add(SupportBulkOutcome.APPLIED == outcome ? SupportBulkResult.applied(uuid)
						: SupportBulkResult.skipped(uuid, outcome));
			} catch (IllegalArgumentException e) {
				results.add(SupportBulkResult.failed(uuid, e.getMessage()));
			} catch (RuntimeException e) {
				log.error("Bulk supplier write failed for sbom component {}: {}", uuid, e.getMessage(), e);
				results.add(SupportBulkResult.failed(uuid, FAILED_ROW));
				// The bulk support loop's reason: a failed flush poisons the request's shared context.
				entityManager.clear();
			}
			afterRow.accept(uuid);
		}
		int applied = (int) results.stream().filter(r -> SupportBulkOutcome.APPLIED == r.outcome()).count();
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("supplier", supplier);
		values.put("reason", reason);
		supportBulkActService.record(new SupportBulkActService.Receipt(act, org, SupportBulkActKind.SUPPLIER, releaseUuid,
				null, selector.receipt(releaseUuid), ids.stream().map(UUID::toString).toList(), applied, assertedBy, values));
		return new SupportBulkRun(act, ids.size(), results);
	}

	/**
	 * The keys of {@code keys} an ACTIVE supplier rule supplies, from the rules as saved; nothing is written.
	 * At most {@link SbomOverlayRuleService#MAX_ACTIVE_RULES} rules are read. They are detached afterwards: under
	 * open-in-view the sweep's row transactions share the request's persistence context, where a managed rule
	 * would answer the next read with its old state; the sweep clears that context once before the loop, and the
	 * detach keeps each later read from meeting the copies an earlier read left.
	 */
	private Set<String> ruleSuppliedKeys(UUID org, List<String> keys) {
		List<SbomOverlayRule> read = ruleRepository.findByOrgAndStatus(org, OverlayRuleStatus.ACTIVE);
		read.forEach(entityManager::detach);
		List<SbomOverlayRule> rules = read.stream().sorted(SbomOverlayRuleService.WINNER_ORDER).toList();
		Set<String> minted = mintedKeysOf(org, keys);
		return keys.stream().filter(k -> !minted.contains(k)).filter(k -> {
			SbomComponentOverlayData d = SbomOverlayRuleService.desiredRow(rules, k);
			return null != d && null != d.supplier();
		}).collect(Collectors.toSet());
	}

	/**
	 * One row of a sweep. The skips are decided here, under the lock: an entered supplier written since the
	 * selector was resolved is kept, and the ACTIVE rules are read again, so a rule saved since the sweep's first
	 * read still skips the row. Queries per row: the lock, the MANUAL row, the rules (at most
	 * {@link SbomOverlayRuleService#MAX_ACTIVE_RULES} rows), and the minted-key lookup only for a key of the
	 * minted form; then the writes of an applied row.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
	public SupportBulkOutcome applySupplierIsolated(String key, UUID org, String supplier, UUID act, UUID assertedBy,
			String reason) {
		lock(org, key);
		SbomComponentOverlay row = manualRow(org, key).orElse(null);
		if (null != row && null != row.getRecordData().supplier() && !row.getRecordData().supplier().isBlank()) {
			return SupportBulkOutcome.SKIPPED_HAS_SUPPLIER;
		}
		if (!ruleSuppliedKeys(org, List.of(key)).isEmpty()) return SupportBulkOutcome.SKIPPED_HAS_SUPPLIER;
		if (null == row) row = newRow(org, key, OverlayKind.COMPONENT, null, null);
		SbomComponentOverlayData d = row.getRecordData();
		store(row, new SbomComponentOverlayData(supplier, d.licence(), d.description(), d.origin(), d.name(), d.version(),
				assertedBy, now(), act, null, null, d.classification()), reason, assertedBy, act);
		return SupportBulkOutcome.APPLIED;
	}

	/**
	 * Describes a keyless node (3.3 item 3): the key is minted from the name and version, the row is created
	 * with kind {@code VENDORED} or patched. No {@code sbom_components} row is born here, and whether a document
	 * holds the node is not verified: a description of a node no document carries is inert.
	 */
	@Transactional(rollbackFor = Exception.class)
	public SbomComponentOverlay describeVendored(ReleaseData rd, String unboundedName, String unboundedVersion,
			SbomComponentOverlayPatch unbounded, String unboundedReason, UUID assertedBy) {
		if (null != unbounded.classification()) throw new IllegalArgumentException(VENDORED_NOT_CLASSIFIED);
		String name = SupportTextBounds.boundedRequiredName(unboundedName);
		String version = SupportTextBounds.boundedNodeVersion(unboundedVersion);
		SbomComponentOverlayPatch patch = SupportTextBounds.boundedOverlay(unbounded);
		String reason = boundedReason(unboundedReason);
		UUID org = rd.getOrg();
		String key = VendoredIdentifier.mint(org, name, version);
		lock(org, key);
		SbomComponentOverlay row = manualRow(org, key).orElse(null);
		if (!saysSomethingAfter(row, patch)) throw new IllegalArgumentException(SAY_SOMETHING);
		if (null != row && OverlayKind.COMPONENT == row.getKind()) row = promoted(row, name, version, reason, assertedBy);
		SbomComponentOverlay written = write(row, org, key, OverlayKind.VENDORED, name, version, canonicalLicence(patch),
				reason, assertedBy);
		// the key is now minted (3.2a (a)): a RULE row written on it before leaves at the verb, not at the next upload
		sbomComponentService.applyOverlayRulesAfterCommit(org, List.of(key));
		return written;
	}

	/** Whether the row, with the patch applied, still holds one non-blank field: an empty description asserts nothing. */
	private static boolean saysSomethingAfter(SbomComponentOverlay row, SbomComponentOverlayPatch patch) {
		SbomComponentOverlayData d = null == row ? SbomComponentOverlayData.empty() : row.getRecordData();
		return Stream.of(patched(d.supplier(), patch.supplier()), patched(d.licence(), patch.licence()),
				patched(d.description(), patch.description()), patched(d.origin(), patch.origin()))
				.anyMatch(v -> null != v && !v.isBlank());
	}

	/**
	 * A {@code COMPONENT} row on a minted key becomes the description: a born row outlives a removal, and a supplier
	 * written on it in between would otherwise leave a key no verb can describe, attest or remove again. A
	 * classification is not carried (FDAW-59 F-2): no verb could clear it on the VENDORED row.
	 */
	private SbomComponentOverlay promoted(SbomComponentOverlay row, String name, String version, String reason,
			UUID assertedBy) {
		SbomComponentOverlayData d = row.getRecordData();
		row.setKind(OverlayKind.VENDORED);
		return store(row, new SbomComponentOverlayData(d.supplier(), d.licence(), d.description(), d.origin(), name, version,
				assertedBy, now(), d.supplierBulkAct()), reason, assertedBy, null);
	}

	/**
	 * Removes a description (3.3 item 4): the audit row goes first, with the last after-image and the next
	 * revision, and the next create of the key continues from it. A born component row and its support row stay.
	 */
	@Transactional(rollbackFor = Exception.class)
	public void removeVendoredDescription(ReleaseData rd, String unboundedName, String unboundedVersion,
			String unboundedReason, UUID assertedBy) {
		String name = SupportTextBounds.boundedRequiredName(unboundedName);
		String version = SupportTextBounds.boundedNodeVersion(unboundedVersion);
		String reason = requiredRemovalReason(unboundedReason);
		UUID org = rd.getOrg();
		String key = VendoredIdentifier.mint(org, name, version);
		lock(org, key);
		SbomComponentOverlay row = manualRow(org, key)
				.filter(o -> OverlayKind.VENDORED == o.getKind())
				.orElseThrow(() -> new IllegalArgumentException(DESCRIPTION_NOT_FOUND));
		audit(row, row.getRevision() + 1, row.getRecordData(), reason, assertedBy, null, true);
		overlayRepository.delete(row);
		// an uploaded node no longer described returns to the rules at the verb (3.2a, round 3)
		sbomComponentService.applyOverlayRulesAfterCommit(org, List.of(key));
	}

	/** The reason of a removal: bounded, and required. */
	public static String requiredRemovalReason(String reason) {
		String bounded = boundedReason(reason);
		if (null == bounded) throw new IllegalArgumentException(REASON_REQUIRED);
		return bounded;
	}

	/**
	 * The first attestation of a described vendored component and every later one (3.3 item 5): the
	 * {@code sbom_components} row is born here, with its support row, in this one transaction, so a refused
	 * request rolls the row back. Not the retrying write: the retry discards the persistence context, which an
	 * enclosing transaction cannot afford. Answers the row's uuid.
	 */
	@Transactional(rollbackFor = Exception.class)
	public UUID saveVendoredSupport(ReleaseData rd, String unboundedName, String unboundedVersion,
			SupportAttestationRequest request, UUID assertedBy) {
		String name = SupportTextBounds.boundedRequiredName(unboundedName);
		String version = SupportTextBounds.boundedNodeVersion(unboundedVersion);
		UUID org = rd.getOrg();
		String key = VendoredIdentifier.mint(org, name, version);
		lock(org, key);
		manualRow(org, key).filter(o -> OverlayKind.VENDORED == o.getKind())
				.orElseThrow(() -> new IllegalArgumentException(DESCRIBE_FIRST));
		UUID uuid = sbomComponentService.ensureVendoredComponent(org, key, name, version);
		sbomComponentService.setSbomComponentSupport(uuid, request, assertedBy);
		return uuid;
	}

	/**
	 * The MANUAL overlays of {@code keys}, by key: the vendored descriptions and the person's values, which
	 * its readers ({@code FdaSupportDataCollector}, {@code releaseUnidentifiedComponents}) mean (FDAW-20 3.6).
	 */
	public Map<String, SbomComponentOverlay> overlaysFor(UUID org, Collection<String> keys) {
		if (keys.isEmpty()) return Map.of();
		return overlayRepository.findByOrgAndCanonicalPurlInAndProvenance(org, keys, OverlayProvenance.MANUAL).stream()
				.collect(Collectors.toMap(SbomComponentOverlay::getCanonicalPurl, o -> o));
	}

	/** The effective overlays of {@code keys}, manual outranking rule field by field (FDAW-20 3.6), by key. */
	public Map<String, SbomComponentOverlay> effectiveOverlaysFor(UUID org, Collection<String> keys) {
		if (keys.isEmpty()) return Map.of();
		return OverlayResolution.effectiveByKey(overlayRepository.findByOrgAndCanonicalPurlIn(org, keys));
	}

	public Optional<SbomComponentOverlay> vendoredOverlay(UUID org, String key) {
		return manualRow(org, key).filter(o -> OverlayKind.VENDORED == o.getKind());
	}

	/** The organization's vendored descriptions of a stored name; the caller gates ORGANIZATION WRITE. */
	public List<SbomComponentOverlay> vendoredDescriptionsByName(UUID org, String name) {
		return overlayRepository.findVendoredByOrgAndName(org, name);
	}

	/**
	 * {@code overlay:<key>=<m>} per recorded key, named by the key, with the revision {@code m} of the chosen
	 * row's MANUAL overlay (FDAW-15 3.8, F-1), 0 when none, and {@code ;rule=<r>} appended when the row key
	 * holds a RULE overlay at revision {@code r} (FDAW-20 3.7). Both rows are taken by their provenance from one
	 * read, so a write to either moves the line, and a manual-only key reads as before rules existed.
	 * {@code facts} is the map the caller already computed.
	 */
	public List<String> fingerprintLines(UUID org, Collection<String> keys, Map<String, ComponentSupportFacts> facts) {
		Function<String, String> rowKeyOf = OverlayBomInjector.rowKeyOf(facts);
		Set<String> rowKeys = keys.stream().map(rowKeyOf).collect(Collectors.toSet());
		Map<String, Integer> manual = new HashMap<>();
		Map<String, Integer> rule = new HashMap<>();
		if (!rowKeys.isEmpty()) {
			for (SbomComponentOverlay o : overlayRepository.findByOrgAndCanonicalPurlIn(org, rowKeys)) {
				(OverlayProvenance.RULE == o.getProvenance() ? rule : manual).put(o.getCanonicalPurl(), o.getRevision());
			}
		}
		return keys.stream().map(key -> {
			String rowKey = rowKeyOf.apply(key);
			Integer r = rule.get(rowKey);
			return "overlay:" + key + "=" + manual.getOrDefault(rowKey, 0) + (null == r ? "" : ";rule=" + r);
		}).toList();
	}

	/** A row key's MANUAL and RULE overlay rows, each null when the key has none (FDAW-21 3.3). */
	public record Rows(SbomComponentOverlay manual, SbomComponentOverlay rule) {}

	/**
	 * The MANUAL and RULE rows of {@code rowKeys} in {@code org}, by row key (FDAW-21 3.3): the org-bound read of
	 * {@link #fingerprintLines}, grouped by provenance, never by position. A key with no row is absent.
	 */
	public Map<String, Rows> rowsByKey(UUID org, Collection<String> rowKeys) {
		Map<String, SbomComponentOverlay> manual = new HashMap<>();
		Map<String, SbomComponentOverlay> rule = new HashMap<>();
		if (null != rowKeys && !rowKeys.isEmpty()) {
			for (SbomComponentOverlay o : overlayRepository.findByOrgAndCanonicalPurlIn(org, Set.copyOf(rowKeys))) {
				(OverlayProvenance.RULE == o.getProvenance() ? rule : manual).put(o.getCanonicalPurl(), o);
			}
		}
		Map<String, Rows> out = new HashMap<>();
		for (String k : manual.keySet()) out.put(k, new Rows(manual.get(k), rule.get(k)));
		for (String k : rule.keySet()) out.putIfAbsent(k, new Rows(null, rule.get(k)));
		return out;
	}

	/** The minted keys of the document's still-keyless describable nodes, so a later description is caught. */
	public List<String> vendoredKeysOf(UUID org, JsonNode pinnedDocument) {
		Set<String> keys = new LinkedHashSet<>();
		OverlayBomInjector.overlayNodes(pinnedDocument).forEach(node -> VendoredIdentifier.ofNode(org, node)
				.map(VendoredIdentifier.Vendored::key).filter(Objects::nonNull).ifPresent(keys::add));
		return List.copyOf(keys);
	}

	/** The overlay audit rows of the keys' chosen rows after {@code builtAt}; removals carry a row too. */
	public long countAuditSince(UUID org, Collection<String> keys, Map<String, ComponentSupportFacts> facts,
			ZonedDateTime builtAt) {
		if (keys.isEmpty()) return 0;
		Set<String> rowKeys = keys.stream().map(OverlayBomInjector.rowKeyOf(facts)).collect(Collectors.toSet());
		return auditRepository.countByOrgAndCanonicalPurlInAndAssertedDateAfter(org, rowKeys, builtAt);
	}

	/**
	 * The key's RULE row made equal to {@code desired} (FDAW-20 3.5 item 4), inside the caller's transaction,
	 * which holds the key's lock ({@link #lockKeys}). {@code desired} null is "no winner": a stored row gets its
	 * removal audit row and is deleted. Otherwise a missing row is created at the audit's largest revision of
	 * the key (both provenances) and stored, a row equal on every member but {@code assertedAt} is left alone,
	 * and a different one is stored. The MANUAL row of the key is never read or written. Answers whether a
	 * row was written or removed.
	 */
	public boolean writeRuleRow(UUID org, String key, SbomComponentOverlayData desired, String writeReason) {
		SbomComponentOverlay row = overlayRepository.findByOrgAndCanonicalPurlAndProvenance(org, key,
				OverlayProvenance.RULE).orElse(null);
		if (null == desired) {
			if (null == row) return false;
			audit(row, row.getRevision() + 1, row.getRecordData(), RULE_REMOVAL_REASON, null, null, true);
			overlayRepository.delete(row);
			return true;
		}
		if (null != row && withoutAssertedAt(row.getRecordData()).equals(withoutAssertedAt(desired))) return false;
		if (null == row) {
			row = newRow(org, key, OverlayKind.COMPONENT, null, null);
			row.setProvenance(OverlayProvenance.RULE);
		}
		store(row, desired, writeReason, null, null);
		return true;
	}

	private static SbomComponentOverlayData withoutAssertedAt(SbomComponentOverlayData d) {
		return new SbomComponentOverlayData(d.supplier(), d.licence(), d.description(), d.origin(), d.name(), d.version(),
				d.assertedBy(), null, d.supplierBulkAct(), d.rules(), d.ruleUuids(), d.classification());
	}

	/**
	 * The keys of {@code keys} that are this organization's own vendored keys (FDAW-151 3.2a): the minted form,
	 * and a live {@code VENDORED} overlay row of the org (a) or a component row of the org no artifact references
	 * (b, a born row). Keys without the form are dropped first; an empty remainder answers without a query.
	 */
	public Set<String> mintedKeysOf(UUID org, Collection<String> keys) {
		List<String> formed = keys.stream().filter(VendoredIdentifier::hasMintedForm).distinct().toList();
		if (formed.isEmpty()) return Set.of();
		return Set.copyOf(overlayRepository.findMintedKeys(org, formed));
	}

	/** Takes the per-key lock of every key, in the order given (the caller sorts), in the caller's transaction. */
	public void lockKeys(UUID org, List<String> sortedKeys) {
		for (String key : sortedKeys) lock(org, key);
	}

	private Optional<SbomComponentOverlay> manualRow(UUID org, String key) {
		return overlayRepository.findByOrgAndCanonicalPurlAndProvenance(org, key, OverlayProvenance.MANUAL);
	}

	/** What {@link #copyManualForRelink} did. */
	public enum RelinkCopyResult { COPIED, TARGET_CHANGED, NO_SOURCE }

	/**
	 * The answer of {@link #copyManualForRelink}: the result, the old key's MANUAL revision it read (null: no row)
	 * and the new key's revision after the copy (null: nothing written).
	 */
	public record RelinkOverlayCopy(RelinkCopyResult result, Integer sourceRevision, Integer targetRevision) {}

	/** The revision of the org's MANUAL COMPONENT overlay of the key, null when it has none (FDAW-266 3.1 item 4a). */
	public Integer manualComponentRevision(UUID org, String key) {
		return manualRow(org, key).filter(r -> OverlayKind.COMPONENT == r.getKind())
				.map(SbomComponentOverlay::getRevision).orElse(null);
	}

	/** Whether the org holds a MANUAL overlay of the key, of any kind (FDAW-266 3.1 item 5, the detector). */
	public boolean hasManualRow(UUID org, String key) {
		return manualRow(org, key).isPresent();
	}

	/**
	 * The overlay copy write of a canonical re-link (FDAW-266 3.1 item 4, built as FDAW-275): server-only, reached
	 * from {@code CanonicalRelinkService} inside the repoint's transaction and from no GraphQL path. {@code org} is
	 * the relink row's organisation; both keys are read, locked and written only under it.
	 *
	 * <p>Takes the per-key lock of both keys in sorted order, reads the old key's MANUAL row (only kind COMPONENT
	 * is copied), requires the new key's MANUAL row to be absent ({@code expectedTargetRevision} null) or at that
	 * revision, and stores the old row's {@link SbomComponentOverlayData} unchanged on the new key's row: asserter,
	 * assertion time and supplier bulk act are the old row's. The row is created with {@link #newRow} (its revision
	 * starts at the new key's audit maximum) or is the existing one, and goes through {@link #store}: revision plus
	 * one and one audit row, with the audit's {@code assertedBy} and {@code bulkAct} null, as the rule pass stores.
	 * It skips the patch path's validation: the stored row was valid when written.
	 */
	@Transactional(rollbackFor = Exception.class)
	public RelinkOverlayCopy copyManualForRelink(UUID org, String oldKey, String newKey, Integer expectedTargetRevision,
			String reason) {
		lockKeys(org, Stream.of(oldKey, newKey).distinct().sorted().toList());
		Optional<SbomComponentOverlay> source = manualRow(org, oldKey).filter(r -> OverlayKind.COMPONENT == r.getKind());
		if (source.isEmpty()) return new RelinkOverlayCopy(RelinkCopyResult.NO_SOURCE, null, null);
		int sourceRevision = source.get().getRevision();
		Optional<SbomComponentOverlay> target = manualRow(org, newKey);
		boolean asExpected = null == expectedTargetRevision ? target.isEmpty()
				: target.isPresent() && target.get().getRevision() == expectedTargetRevision;
		if (!asExpected) return new RelinkOverlayCopy(RelinkCopyResult.TARGET_CHANGED, sourceRevision, null);
		SbomComponentOverlay row = target.orElseGet(() -> newRow(org, newKey, OverlayKind.COMPONENT, null, null));
		SbomComponentOverlay saved = store(row, source.get().getRecordData(), reason, null, null);
		return new RelinkOverlayCopy(RelinkCopyResult.COPIED, sourceRevision, saved.getRevision());
	}

	private void lock(UUID org, String key) {
		overlayRepository.lockKey(AdvisoryLockKey.SBOM_COMPONENT_KEY_WRITE.getQueryVal(), org + "|" + key);
	}

	private static String boundedReason(String reason) {
		return SupportTextBounds.bounded(reason, "reason", SupportTextBounds.MAX_REASON_LENGTH);
	}

	/** The patch with a non-blank licence in canonical form, or refused. */
	private static SbomComponentOverlayPatch canonicalLicence(SbomComponentOverlayPatch p) {
		if (null == p.licence() || p.licence().isEmpty()) return p;
		try {
			return new SbomComponentOverlayPatch(p.supplier(), SpdxLicenseExpressions.canonical(p.licence()),
					p.description(), p.origin(), p.classification());
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("licence invalid: " + e.getMessage());
		}
	}

	/** Null leaves the stored value, an empty string clears it, a value sets it. */
	private static String patched(String stored, String patch) {
		if (null == patch) return stored;
		return patch.isEmpty() ? null : patch;
	}

	/**
	 * The classification patch rule (FDAW-20 3.8): null leaves the stored value, an empty string clears it, {@code DEV}
	 * or {@code RUNTIME} sets it; anything else, another case included, is refused.
	 */
	private static ComponentClassification patchedClassification(ComponentClassification stored, String patch) {
		if (null == patch) return stored;
		if (patch.isEmpty()) return null;
		for (ComponentClassification c : ComponentClassification.values()) {
			if (c.name().equals(patch)) return c;
		}
		throw new IllegalArgumentException(CLASSIFICATION_INVALID);
	}

	/** A patch that changes no stored field writes nothing: no row, no revision, no audit. */
	private SbomComponentOverlay write(SbomComponentOverlay existing, UUID org, String key, OverlayKind kindOfNewRow,
			String name, String version, SbomComponentOverlayPatch patch, String reason, UUID assertedBy) {
		SbomComponentOverlayData d = null == existing ? SbomComponentOverlayData.empty() : existing.getRecordData();
		String supplier = patched(d.supplier(), patch.supplier());
		String licence = patched(d.licence(), patch.licence());
		String description = patched(d.description(), patch.description());
		String origin = patched(d.origin(), patch.origin());
		ComponentClassification classification = patchedClassification(d.classification(), patch.classification());
		boolean supplierChanged = !Objects.equals(supplier, d.supplier());
		if (!supplierChanged && Objects.equals(licence, d.licence()) && Objects.equals(description, d.description())
				&& Objects.equals(origin, d.origin()) && classification == d.classification()) {
			return existing;
		}
		SbomComponentOverlay row = null == existing ? newRow(org, key, kindOfNewRow, name, version) : existing;
		SbomComponentOverlayData stored = row.getRecordData();
		return store(row, new SbomComponentOverlayData(supplier, licence, description, origin, stored.name(), stored.version(),
				assertedBy, now(), supplierChanged ? null : d.supplierBulkAct(), null, null, classification), reason,
				assertedBy, null);
	}

	/** A created row starts at the audit's largest revision for the key, so a removed key never repeats one (F-3). */
	private SbomComponentOverlay newRow(UUID org, String key, OverlayKind kind, String name, String version) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(org);
		row.setCanonicalPurl(key);
		row.setKind(kind);
		row.setRevision(auditRepository.maxRevision(org, key));
		row.setRecordData(new SbomComponentOverlayData(null, null, null, null, name, version, null, null, null));
		return row;
	}

	private SbomComponentOverlay store(SbomComponentOverlay row, SbomComponentOverlayData data, String reason,
			UUID assertedBy, UUID bulkAct) {
		row.setRevision(row.getRevision() + 1);
		row.setRecordData(data);
		row.setLastUpdatedDate(ZonedDateTime.now());
		SbomComponentOverlay saved = overlayRepository.save(row);
		audit(saved, saved.getRevision(), data, reason, assertedBy, bulkAct, false);
		return saved;
	}

	private void audit(SbomComponentOverlay row, int revision, SbomComponentOverlayData data, String reason,
			UUID assertedBy, UUID bulkAct, boolean removed) {
		SbomComponentOverlayAudit audit = new SbomComponentOverlayAudit();
		audit.setOverlay(row.getUuid());
		audit.setOrg(row.getOrg());
		audit.setCanonicalPurl(row.getCanonicalPurl());
		audit.setKind(row.getKind());
		audit.setProvenance(row.getProvenance());
		audit.setRevision(revision);
		audit.setRecordData(data);
		audit.setAssertedBy(assertedBy);
		audit.setReason(reason);
		audit.setBulkAct(bulkAct);
		audit.setRemoved(removed);
		auditRepository.save(audit);
	}

	private static String now() {
		return Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
	}
}
