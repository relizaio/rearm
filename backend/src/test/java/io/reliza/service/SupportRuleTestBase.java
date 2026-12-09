/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomComponentSupportAudit;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;

/**
 * FDAW-20 C2c fixtures (3.9): SUPPORT rules of the test's organization and the support rows the rule pass writes,
 * read with {@code findBySbomComponentUuid}, their audit rows by component, people as random uuids.
 */
abstract class SupportRuleTestBase extends SbomOverlayRuleTestBase {

	static final String AT = "2026-01-02T03:04:05Z";

	@Autowired SbomComponentSupportRepository supportRowRepository;
	@Autowired SbomComponentSupportAuditRepository supportAuditRepository;

	static OverlayRuleValue level(LevelOfSupport level, String justification) {
		return OverlayRuleValue.support(level, justification, null, null);
	}

	static OverlayRuleValue withUnknown(LevelOfSupport level, JustifiedUnknownReason code, String text) {
		return OverlayRuleValue.support(level, null, code, text);
	}

	/** An ACTIVE SUPPORT rule of the test's organization, created through the verb. */
	SbomOverlayRule supportRule(String name, OverlayRuleMatcher matcher, OverlayRuleValue value) {
		return ruleService.create(org.getUuid(), name, OverlayRuleField.SUPPORT, 0, matcher, value, random());
	}

	/** The rule's value replaced at its current version, name, priority and matcher kept. */
	SbomOverlayRule edit(SbomOverlayRule rule, OverlayRuleValue value) {
		SbomOverlayRule r = reloaded(rule);
		return ruleService.update(r.getUuid(), r.getVersion(), r.getName(), OverlayRuleField.SUPPORT, r.getPriority(),
				r.getMatcher(), value, random());
	}

	SbomOverlayRule rename(SbomOverlayRule rule, String name) {
		SbomOverlayRule r = reloaded(rule);
		return ruleService.update(r.getUuid(), r.getVersion(), name, OverlayRuleField.SUPPORT, r.getPriority(),
				r.getMatcher(), r.getValueSpec(), random());
	}

	SbomOverlayRule disable(SbomOverlayRule rule) {
		return ruleService.setStatus(rule.getUuid(), reloaded(rule).getVersion(), OverlayRuleStatus.DISABLED, random());
	}

	SbomOverlayRule enable(SbomOverlayRule rule) {
		return ruleService.setStatus(rule.getUuid(), reloaded(rule).getVersion(), OverlayRuleStatus.ACTIVE, random());
	}

	/** The rule's {@code valueChangedDate} set through the repository (a plain column, no JPA version). */
	void valueChangedAt(SbomOverlayRule rule, String instant) {
		SbomOverlayRule r = reloaded(rule);
		r.setValueChangedDate(ZonedDateTime.parse(instant));
		ruleRepository.save(r);
	}

	/** One non-root component row of the test's organization. */
	UUID component(String key) {
		return components(org, null, List.of(key), false).get(0).getUuid();
	}

	SbomComponentSupport supportRow(UUID component) {
		return supportRowRepository.findBySbomComponentUuid(component).orElse(null);
	}

	SupportData supportOf(UUID component) {
		SbomComponentSupport row = supportRow(component);
		return null == row ? null : row.getSupportData();
	}

	/** The component's support audit rows, oldest first. */
	List<SbomComponentSupportAudit> supportAudit(UUID component) {
		return supportAuditRepository.findBySbomComponentUuidOrderByAssertedDateDesc(component).stream()
				.sorted(Comparator.comparingInt(SbomComponentSupportAudit::getSupportRevision)).toList();
	}

	SbomComponentSupportAudit lastSupportAudit(UUID component) {
		List<SbomComponentSupportAudit> a = supportAudit(component);
		return a.get(a.size() - 1);
	}

	/** The stored payload, as text. */
	String payload(UUID component) {
		return jdbc.queryForObject("SELECT support_data::text FROM rearm.sbom_component_support"
				+ " WHERE sbom_component_uuid = ?", String.class, component);
	}

	/** What "the pass left the row alone" compares: the row version, the payload and the audit count. */
	record Snapshot(int revision, String payload, int audits) {}

	Snapshot snapshot(UUID component) {
		return new Snapshot(supportRow(component).getRevision(), payload(component), supportAudit(component).size());
	}
}
