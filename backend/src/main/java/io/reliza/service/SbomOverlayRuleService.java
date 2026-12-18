/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleMatcherForm;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportTextBounds;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentRepository.CanonicalPurlRow;
import io.reliza.repositories.SbomComponentRepository.ComponentUuidByPurl;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.repositories.SbomComponentSupportRepository.SupportRowByKey;
import io.reliza.repositories.SbomOverlayRuleRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;

/**
 * Overlay rules (FDAW-20 3.4, 3.5): the verbs, which never apply a rule, and the rule pass, which makes each
 * component key's RULE overlay row equal to what the organization's ACTIVE rules say. Every verb leaves the
 * rule pending ({@code applied_version < version}); the drain ({@link #drain}, scheduled by
 * {@code SchedulingService.drainOverlayRules}) and the reconcile hook ({@code SbomComponentService}) apply.
 * The pass is idempotent: it recomputes from the rules as they are, under the per-key lock every overlay
 * writer takes, so two passes over one key end in the same row.
 *
 * <p>A SUPPORT rule (3.9) never touches the overlay row: its winner goes to the component's support row,
 * in the same page transaction under the same per-key lock, after the key's overlay RULE row, and only
 * when that row is rule-owned ({@link SupportData#ruleOwned}); see {@link SupportRulePlan}.
 */
@Slf4j
@Service
public class SbomOverlayRuleService {

	public static final int MAX_ACTIVE_RULES = 100;
	public static final int MAX_RULE_NAME_LENGTH = 128;
	public static final int RULE_PASS_PAGE = 500;
	/** The organizations one drain tick takes (3.5). */
	static final int DRAIN_ORGS = 10;

	public static final String RULE_NOT_FOUND = "rule not found";
	static final String DUPLICATE_NAME = "a rule with this name exists in this organization";
	static final String RULE_STALE = "the rule changed since it was read; reload it";
	static final String ACTIVE_CAP = "an organization holds at most " + MAX_ACTIVE_RULES + " active rules";
	static final String FIELD_FIXED = "a rule's field cannot change; create another rule";
	static final String NAME_REQUIRED = "rule name is required";
	public static final String MATCHER_REQUIRED = "rule matcher: a matcher is required";
	static final String VALUE_REQUIRED = "a rule value is required";
	static final String WRITE_REASON_PREFIX = "rule pass: ";
	private static final String NO_UUID = "00000000-0000-0000-0000-000000000000";

	/** The winner order of 3.5 item 2: priority descending, then specificity descending, then uuid ascending. */
	static final Comparator<SbomOverlayRule> WINNER_ORDER = Comparator
			.comparingInt(SbomOverlayRule::getPriority).reversed()
			.thenComparing(Comparator.comparingInt((SbomOverlayRule r) -> r.getMatcher().specificity()).reversed())
			.thenComparing(r -> r.getUuid().toString());

	@Autowired private SbomOverlayRuleRepository ruleRepository;
	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private SbomComponentOverlayRepository overlayRepository;
	@Autowired private SbomComponentOverlayService overlayService;
	@Autowired private SbomComponentSupportRepository supportRepository;
	@Autowired private AuditService auditService;

	/** @Lazy: SbomComponentService calls the pass after a reconcile; the pass writes support rows through it. */
	@Autowired @Lazy private SbomComponentService sbomComponentService;

	/** So {@link #applyToKeys} reaches {@link #applyPage} through the proxy and picks up its REQUIRES_NEW. */
	@Autowired @Lazy private SbomOverlayRuleService self;

	@PersistenceContext
	private EntityManager entityManager;

	/**
	 * A new ACTIVE rule at version 1, applied version 0, its {@code valueChangedDate} the entity's own
	 * {@code createdDate} (one instant). Refused over the active cap and on a duplicate name.
	 */
	@Transactional(rollbackFor = Exception.class)
	public SbomOverlayRule create(UUID org, String unboundedName, OverlayRuleField field, Integer priority,
			OverlayRuleMatcher matcher, OverlayRuleValue value, UUID actor) {
		String name = boundedName(unboundedName);
		OverlayRuleValue validValue = validatedValue(field, value);
		requireMatcher(matcher);
		lockOrg(org);
		if (ruleRepository.countByOrgAndStatus(org, OverlayRuleStatus.ACTIVE) >= MAX_ACTIVE_RULES) {
			throw new IllegalArgumentException(ACTIVE_CAP);
		}
		if (nameTaken(org, name, null)) throw new IllegalArgumentException(DUPLICATE_NAME);
		SbomOverlayRule rule = new SbomOverlayRule();
		rule.setOrg(org);
		rule.setName(name);
		rule.setField(field);
		rule.setStatus(OverlayRuleStatus.ACTIVE);
		rule.setVersion(1);
		rule.setAppliedVersion(0);
		if (null != priority) rule.setPriority(priority);
		rule.setMatcher(matcher);
		rule.setValueSpec(validValue);
		rule.setLastUpdatedDate(rule.getCreatedDate());
		rule.setValueChangedDate(rule.getCreatedDate());
		rule.setCreatedBy(actor);
		rule.setLastUpdatedBy(actor);
		return ruleRepository.save(rule);
	}

	/**
	 * The rule's name, priority, matcher and value, at {@code expectedVersion}; the field is fixed at create.
	 * Audits the previous state and moves the version; {@code valueChangedDate} moves only when the value
	 * changes (record equality), so a rename, a priority or a matcher edit keeps it. A null priority keeps the
	 * stored one (the input's priority is optional; only create defaults it to 0).
	 */
	@Transactional(rollbackFor = Exception.class)
	public SbomOverlayRule update(UUID ruleUuid, int expectedVersion, String unboundedName, OverlayRuleField field,
			Integer priority, OverlayRuleMatcher matcher, OverlayRuleValue value, UUID actor) {
		String name = boundedName(unboundedName);
		requireMatcher(matcher);
		SbomOverlayRule rule = lockedRule(ruleUuid);
		if (rule.getVersion() != expectedVersion) throw new IllegalArgumentException(RULE_STALE);
		if (rule.getField() != field) throw new IllegalArgumentException(FIELD_FIXED);
		OverlayRuleValue validValue = validatedValue(field, value);
		if (nameTaken(rule.getOrg(), name, rule.getUuid())) throw new IllegalArgumentException(DUPLICATE_NAME);
		auditService.createAndSaveAuditRecord(TableName.SBOM_OVERLAY_RULE, rule);
		ZonedDateTime now = ZonedDateTime.now();
		if (!validValue.equals(rule.getValueSpec())) rule.setValueChangedDate(now);
		rule.setName(name);
		if (null != priority) rule.setPriority(priority);
		rule.setMatcher(matcher);
		rule.setValueSpec(validValue);
		return saved(rule, now, actor);
	}

	/**
	 * ACTIVE or DISABLED at {@code expectedVersion}. The stored status writes nothing; ACTIVE from DISABLED
	 * counts against the active cap; a change audits the previous state, moves the version and keeps
	 * {@code valueChangedDate}.
	 */
	@Transactional(rollbackFor = Exception.class)
	public SbomOverlayRule setStatus(UUID ruleUuid, int expectedVersion, OverlayRuleStatus status, UUID actor) {
		if (null == status) throw new IllegalArgumentException("status is required");
		SbomOverlayRule rule = lockedRule(ruleUuid);
		if (rule.getVersion() != expectedVersion) throw new IllegalArgumentException(RULE_STALE);
		if (rule.getStatus() == status) return rule;
		if (OverlayRuleStatus.ACTIVE == status
				&& ruleRepository.countByOrgAndStatus(rule.getOrg(), OverlayRuleStatus.ACTIVE) >= MAX_ACTIVE_RULES) {
			throw new IllegalArgumentException(ACTIVE_CAP);
		}
		auditService.createAndSaveAuditRecord(TableName.SBOM_OVERLAY_RULE, rule);
		rule.setStatus(status);
		return saved(rule, ZonedDateTime.now(), actor);
	}

	/** Every rule of the organization, ACTIVE and DISABLED, by name. */
	public List<SbomOverlayRule> list(UUID org) {
		return ruleRepository.findByOrgOrderByNameAsc(org);
	}

	/** The rule, or empty; the fetcher reads its organization from it before any gate. */
	public Optional<SbomOverlayRule> find(UUID ruleUuid) {
		return ruleRepository.findById(ruleUuid);
	}

	/**
	 * The rule pass over {@code keys} (3.5): sorted and distinct, in pages of {@link #RULE_PASS_PAGE}, each page
	 * in its own transaction. Answers the count of RULE rows written or removed.
	 */
	public int applyToKeys(UUID org, Collection<String> keys) {
		List<String> sorted = new ArrayList<>(new TreeSet<>(keys));
		int changed = 0;
		for (int from = 0; from < sorted.size(); from += RULE_PASS_PAGE) {
			changed += self.applyPage(org, sorted.subList(from, Math.min(sorted.size(), from + RULE_PASS_PAGE)));
		}
		return changed;
	}

	/**
	 * One page: the per-key locks in sorted order, then the org's ACTIVE rules read once (after the locks, so
	 * the read sees every rule committed before the page started writing), then each key's RULE row made
	 * equal to its winners, then its support row made equal to its SUPPORT winner when the row is rule-owned
	 * (3.9). A key with no component row of the org, a root, or a minted vendored key has no winner, SUPPORT
	 * included. Answers the count of overlay RULE rows written or removed. Public for the proxy only.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
	public int applyPage(UUID org, List<String> sortedKeys) {
		overlayService.lockKeys(org, sortedKeys);
		List<SbomOverlayRule> rules = ruleRepository.findByOrgAndStatus(org, OverlayRuleStatus.ACTIVE).stream()
				.sorted(WINNER_ORDER).toList();
		Map<String, UUID> eligible = new HashMap<>();
		for (ComponentUuidByPurl c : sbomComponentRepository.findNonRootComponentsIn(org.toString(), sortedKeys)) {
			eligible.put(c.getCanonicalPurl(), c.getUuid());
		}
		Map<String, SupportRowByKey> supportRows = new HashMap<>();
		if (!sortedKeys.isEmpty()) {
			supportRepository.findRowsByOrgAndCanonicalPurlIn(org, sortedKeys)
					.forEach(r -> supportRows.put(r.getCanonicalPurl(), r));
		}
		Set<String> minted = overlayService.mintedKeysOf(org, sortedKeys);
		int changed = 0;
		Map<UUID, Integer> leftForConflict = new TreeMap<>();
		for (String key : sortedKeys) {
			boolean hasWinners = eligible.containsKey(key) && !minted.contains(key);
			SbomComponentOverlayData desired = hasWinners ? desiredRow(rules, key) : null;
			if (overlayService.writeRuleRow(org, key, desired, null == desired ? null : writeReason(desired))) changed++;
			SbomOverlayRule winner = hasWinners ? supportWinner(rules, key) : null;
			if (applySupportRule(key, winner, eligible.get(key), supportRows.get(key))) {
				leftForConflict.merge(winner.getUuid(), 1, Integer::sum);
			}
		}
		if (!leftForConflict.isEmpty()) log.warn(conflictWarning(leftForConflict));
		return changed;
	}

	/**
	 * FDAW-161 3.4 item 4: the one warning of a page whose SUPPORT winners set actively maintained with the
	 * end-of-support reason community project on some keys, which the pass left as they are; {@code left} counts
	 * the keys per rule uuid.
	 */
	static String conflictWarning(Map<UUID, Integer> left) {
		int n = left.values().stream().mapToInt(Integer::intValue).sum();
		return "Support rule pass left " + n + " key(s) as they are: rule "
				+ left.keySet().stream().map(UUID::toString).collect(Collectors.joining(", "))
				+ " sets actively maintained with community project, no support commitment; edit the rule";
	}

	/**
	 * The key's support row made equal to its SUPPORT winner (3.9 items 3 to 6), through the audited support
	 * write. An unreadable stored row is left as it is (a newer build may read it) and logged. Answers true when the
	 * key's row was left as it is because its winner contradicts itself (FDAW-161 3.4 item 4) and the row was the
	 * rule's to write.
	 */
	private boolean applySupportRule(String key, SbomOverlayRule winner, UUID eligibleComponent, SupportRowByKey row) {
		SupportData stored = null;
		UUID component = eligibleComponent;
		if (null != row) {
			component = row.getComponentUuid();
			try {
				stored = SupportData.parse(row.getPayload());
			} catch (IllegalStateException e) {
				log.warn("Support rule pass skips the unreadable support row of component {}", component, e);
				return false;
			}
		}
		if (null == component) return false;
		SupportRulePlan.Step step = SupportRulePlan.plan(stored, winner);
		if (null == step) {
			return null != winner && SupportData.ruleOwned(stored) && SupportRulePlan.contradicts(winner);
		}
		sbomComponentService.setSbomComponentSupportByRule(component, step.request(), step.rule());
		return false;
	}

	/** The key's SUPPORT winner: the first ACTIVE SUPPORT rule in winner order that matches it, or null. */
	static SbomOverlayRule supportWinner(List<SbomOverlayRule> rulesInWinnerOrder, String key) {
		for (SbomOverlayRule r : rulesInWinnerOrder) {
			if (OverlayRuleField.SUPPORT == r.getField() && r.getMatcher().matchesKey(key)) return r;
		}
		return null;
	}

	/**
	 * The RULE row the winners of the overlay fields give the key, null when no field has a winner (3.5 item 3):
	 * the SUPPLIER winner and the CLASSIFICATION winner (3.8 item 3) are each the first ACTIVE rule of that field
	 * in winner order that matches the key; one record carries both, its refs in the order SUPPLIER,
	 * CLASSIFICATION.
	 */
	static SbomComponentOverlayData desiredRow(List<SbomOverlayRule> rulesInWinnerOrder, String key) {
		SbomOverlayRule supplier = winner(rulesInWinnerOrder, OverlayRuleField.SUPPLIER, key);
		SbomOverlayRule classification = winner(rulesInWinnerOrder, OverlayRuleField.CLASSIFICATION, key);
		if (null == supplier && null == classification) return null;
		List<OverlayRuleRef> refs = new ArrayList<>(2);
		for (SbomOverlayRule r : new SbomOverlayRule[] { supplier, classification }) {
			if (null != r) refs.add(new OverlayRuleRef(r.getField(), r.getUuid(), r.getVersion(), r.getName()));
		}
		return new SbomComponentOverlayData(null == supplier ? null : supplier.getValueSpec().supplier(), null, null,
				null, null, null, null, Instant.now().truncatedTo(ChronoUnit.MILLIS).toString(), null, List.copyOf(refs),
				refs.stream().map(OverlayRuleRef::rule).toList(),
				null == classification ? null : classification.getValueSpec().classification());
	}

	/** The first ACTIVE rule of {@code field} in winner order that matches the key, or null. */
	private static SbomOverlayRule winner(List<SbomOverlayRule> rulesInWinnerOrder, OverlayRuleField field,
			String key) {
		for (SbomOverlayRule r : rulesInWinnerOrder) {
			if (field == r.getField() && r.getMatcher().matchesKey(key)) return r;
		}
		return null;
	}

	/** {@code rule pass: <FIELD> <name> v<version>[, ...]} (3.12). */
	static String writeReason(SbomComponentOverlayData desired) {
		return WRITE_REASON_PREFIX + desired.rules().stream()
				.map(r -> r.field().name() + " " + r.name() + " v" + r.version()).collect(Collectors.joining(", "));
	}

	/**
	 * One drain pass (3.5): for at most {@link #DRAIN_ORGS} organizations holding a pending rule, each pending
	 * rule's keys, the components its current matcher matches when ACTIVE plus the keys of the RULE rows that
	 * name it (for a SUPPORT rule, the keys of the support rows whose {@code rule} names it, 3.9 item 8), are
	 * passed, and the version read at the start is marked applied. A save during the pass
	 * leaves the rule pending for the next drain; a failure leaves it pending and is logged.
	 */
	public void drain() {
		drain(rule -> {});
	}

	/** As above; {@code beforeMarkApplied} runs between a rule's pass and its {@code markApplied}, for a test. */
	void drain(Consumer<SbomOverlayRule> beforeMarkApplied) {
		for (UUID org : ruleRepository.findPendingOrgs(DRAIN_ORGS)) {
			for (SbomOverlayRule rule : ruleRepository.findPendingByOrg(org)) {
				try {
					int version = rule.getVersion();
					Set<String> keys = new HashSet<>(OverlayRuleField.SUPPORT == rule.getField()
							? supportRepository.findKeysWrittenByRule(org, rule.getUuid().toString())
							: overlayRepository.findRuleRowKeysNaming(org, "[\"" + rule.getUuid() + "\"]"));
					if (OverlayRuleStatus.ACTIVE == rule.getStatus()) keys.addAll(matchingKeys(org, rule.getMatcher()));
					applyToKeys(org, keys);
					beforeMarkApplied.accept(rule);
					ruleRepository.markApplied(rule.getUuid(), version);
				} catch (RuntimeException e) {
					log.error("Overlay rule pass failed for rule {} of org {}; the rule stays pending", rule.getUuid(),
							org, e);
				}
			}
		}
	}

	/** The non-root component keys of the org the matcher matches, in keyset pages of {@link #RULE_PASS_PAGE}. */
	public List<String> matchingKeys(UUID org, OverlayRuleMatcher matcher) {
		return matchingKeys(org, matcher, RULE_PASS_PAGE);
	}

	/** As above with a page size, for a test of the keyset paging. */
	List<String> matchingKeys(UUID org, OverlayRuleMatcher matcher, int pageSize) {
		String namespace = OverlayRuleMatcherForm.NAMESPACE == matcher.form() ? matcher.namespace() : null;
		String versionless = OverlayRuleMatcherForm.NAME == matcher.form() ? matcher.versionless() : null;
		List<String> keys = new ArrayList<>();
		String after = NO_UUID;
		while (true) {
			List<CanonicalPurlRow> page = sbomComponentRepository.findRuleMatchPage(org.toString(), matcher.type(),
					namespace, versionless, after, pageSize);
			page.forEach(r -> keys.add(r.getCanonicalPurl()));
			if (page.size() < pageSize) return keys;
			after = page.get(page.size() - 1).getUuid().toString();
		}
	}

	/** Whether the organization holds an ACTIVE rule: the reconcile hook runs only then. */
	public boolean hasActiveRules(UUID org) {
		return ruleRepository.countByOrgAndStatus(org, OverlayRuleStatus.ACTIVE) > 0;
	}

	private SbomOverlayRule saved(SbomOverlayRule rule, ZonedDateTime now, UUID actor) {
		rule.setVersion(rule.getVersion() + 1);
		rule.setLastUpdatedDate(now);
		rule.setLastUpdatedBy(actor);
		return ruleRepository.save(rule);
	}

	/** The rule under its organization's rule-write lock, re-read so the version check sees the last commit. */
	private SbomOverlayRule lockedRule(UUID ruleUuid) {
		SbomOverlayRule rule = ruleRepository.findById(ruleUuid)
				.orElseThrow(() -> new IllegalArgumentException(RULE_NOT_FOUND));
		lockOrg(rule.getOrg());
		entityManager.refresh(rule);
		return rule;
	}

	/**
	 * Serialises the rule writes of one organization, so the active cap and the name check hold under
	 * concurrent saves: the transaction lock of the per-key namespace on {@code <org>|rules}, which no
	 * component key spells (every key starts {@code pkg:}).
	 */
	private void lockOrg(UUID org) {
		overlayRepository.lockKey(AdvisoryLockKey.SBOM_COMPONENT_KEY_WRITE.getQueryVal(), org + "|rules");
	}

	private boolean nameTaken(UUID org, String name, UUID except) {
		return ruleRepository.findByOrgAndName(org, name).filter(r -> !Objects.equals(r.getUuid(), except)).isPresent();
	}

	private static String boundedName(String name) {
		String s = SupportTextBounds.bounded(name, "rule name", MAX_RULE_NAME_LENGTH);
		if (null == s) throw new IllegalArgumentException(NAME_REQUIRED);
		return s;
	}

	private static void requireMatcher(OverlayRuleMatcher matcher) {
		if (null == matcher) throw new IllegalArgumentException(MATCHER_REQUIRED);
	}

	private static OverlayRuleValue validatedValue(OverlayRuleField field, OverlayRuleValue value) {
		if (null == value) throw new IllegalArgumentException(VALUE_REQUIRED);
		return value.validatedFor(field);
	}
}
