/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleMatcherForm;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomComponentOverlayAudit;
import io.reliza.model.SbomOverlayRule;
import io.reliza.repositories.SbomOverlayRuleRepository;

/** FDAW-20 fixtures: overlay rules of the test's organization over the FDAW-15 overlay base. */
abstract class SbomOverlayRuleTestBase extends SbomComponentOverlayTestBase {

	/** How many drain ticks a test waits for its own rule: other tests' organizations may be older. */
	static final int MAX_DRAINS = 200;

	@Autowired SbomOverlayRuleService ruleService;
	@Autowired SbomOverlayRuleRepository ruleRepository;
	@Autowired SchedulingService schedulingService;

	static OverlayRuleMatcher typeMatcher(String type) {
		return OverlayRuleMatcher.validated(OverlayRuleMatcherForm.TYPE, type, null, null);
	}

	static OverlayRuleMatcher namespaceMatcher(String type, String namespace) {
		return OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAMESPACE, type, namespace, null);
	}

	static OverlayRuleMatcher nameMatcher(String type, String namespace, String name) {
		return OverlayRuleMatcher.validated(OverlayRuleMatcherForm.NAME, type, namespace, name);
	}

	/** An ACTIVE SUPPLIER rule of the test's organization, created through the verb. */
	SbomOverlayRule supplierRule(String name, int priority, OverlayRuleMatcher matcher, String supplier) {
		return ruleService.create(org.getUuid(), name, OverlayRuleField.SUPPLIER, priority, matcher,
				new OverlayRuleValue(supplier), random());
	}

	SbomOverlayRule reloaded(SbomOverlayRule rule) {
		return ruleRepository.findById(rule.getUuid()).orElseThrow();
	}

	/** The pass over the keys, as the drain and the reconcile run it. */
	void pass(String... keys) {
		ruleService.applyToKeys(org.getUuid(), List.of(keys));
	}

	/** Scheduled drain ticks until the rule's current version is applied. */
	void drainUntilApplied(SbomOverlayRule rule) {
		for (int i = 0; i < MAX_DRAINS; i++) {
			SbomOverlayRule r = reloaded(rule);
			if (r.getAppliedVersion() >= r.getVersion()) return;
			schedulingService.drainOverlayRules();
		}
		throw new AssertionError("rule " + rule.getUuid() + " still pending after " + MAX_DRAINS + " drains");
	}

	/** A fresh purl key of {@code type}/{@code namespace} with a random name. */
	static String key(String typeAndNamespace) {
		return "pkg:" + typeAndNamespace + "/c" + random().toString().substring(0, 12) + "@1";
	}

	long auditCount(String key, OverlayProvenance provenance) {
		return auditOf(key).stream().filter(a -> provenance == a.getProvenance()).count();
	}

	SbomComponentOverlayAudit lastAudit(String key) {
		List<SbomComponentOverlayAudit> a = auditOf(key);
		return a.get(a.size() - 1);
	}

	static UUID rid() {
		return UUID.randomUUID();
	}
}
