/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.model.Audit;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;

/** FDAW-20 row 5 (REQ-3): the rule verbs: versioned, audited, capped, the field fixed, never deleted. */
class SbomOverlayRuleServiceIntegrationTest extends SbomOverlayRuleTestBase {

	private static final ZonedDateTime PAST = ZonedDateTime.of(2020, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

	@Autowired AuditService auditService;

	private SbomOverlayRule rule(String name) {
		return supplierRule(name, 0, typeMatcher("npm"), "Acme");
	}

	private List<Audit> auditsOf(SbomOverlayRule rule) {
		return auditService.getAuditForEntity(rule.getUuid(), TableName.SBOM_OVERLAY_RULE, 100, 0);
	}

	private static String refusal(Runnable verb) {
		return assertThrows(IllegalArgumentException.class, verb::run).getMessage();
	}

	private SbomOverlayRule update(SbomOverlayRule r, String name, int priority, String type, String supplier) {
		return ruleService.update(r.getUuid(), r.getVersion(), name, OverlayRuleField.SUPPLIER, priority,
				typeMatcher(type), new OverlayRuleValue(supplier), random());
	}

	@Test
	void aCreatedRuleIsActiveAtVersionOneAndPending() {
		UUID actor = random();
		SbomOverlayRule r = reloaded(ruleService.create(org.getUuid(), " first ", OverlayRuleField.SUPPLIER, null,
				typeMatcher("npm"), new OverlayRuleValue("Acme"), actor));
		assertEquals("first", r.getName());
		assertEquals(1, r.getVersion());
		assertEquals(0, r.getAppliedVersion());
		assertEquals(OverlayRuleStatus.ACTIVE, r.getStatus());
		assertEquals(actor, r.getCreatedBy());
		assertEquals(0, r.getPriority());
		assertEquals(List.of(), auditsOf(r));
	}

	@Test
	void aDuplicateNameIsRefusedWithItsText() {
		rule("dup");
		assertEquals("a rule with this name exists in this organization", refusal(() -> rule("dup")));
		SbomOverlayRule other = rule("other");
		assertEquals("a rule with this name exists in this organization",
				refusal(() -> update(other, "dup", 0, "npm", "Acme")));
	}

	@Test
	void aRuleNameOverTheBoundIsRefused() {
		assertEquals("rule name is longer than 128 characters", refusal(() -> rule("n".repeat(129))));
		assertEquals("rule name is required", refusal(() -> rule("  ")));
	}

	@Test
	void theActiveCapCountsCreatesAndReEnables() {
		for (int i = 0; i < SbomOverlayRuleService.MAX_ACTIVE_RULES; i++) rule("cap-" + i);
		assertEquals("an organization holds at most 100 active rules", refusal(() -> rule("cap-over")));
		SbomOverlayRule first = reloaded(ruleRepository.findByOrgAndName(org.getUuid(), "cap-0").orElseThrow());
		SbomOverlayRule disabled = ruleService.setStatus(first.getUuid(), first.getVersion(), OverlayRuleStatus.DISABLED,
				random());
		SbomOverlayRule hundredFirst = rule("cap-after-disable");
		assertEquals(OverlayRuleStatus.ACTIVE, hundredFirst.getStatus());
		assertEquals("an organization holds at most 100 active rules", refusal(() -> ruleService.setStatus(
				disabled.getUuid(), disabled.getVersion(), OverlayRuleStatus.ACTIVE, random())));
		assertEquals(OverlayRuleStatus.DISABLED, reloaded(disabled).getStatus());
	}

	@Test
	void anUpdateAtTheStoredVersionMovesItAndAuditsThePreviousState() {
		SbomOverlayRule r = rule("audited");
		Instant beforeUpdate = Instant.now().truncatedTo(ChronoUnit.MICROS);
		SbomOverlayRule updated = update(r, "audited-renamed", 0, "pypi", "Acme");
		assertEquals(2, reloaded(updated).getVersion());
		assertEquals("audited-renamed", reloaded(r).getName());
		assertFalse(reloaded(r).getLastUpdatedDate().toInstant().isBefore(beforeUpdate), "the save moves lastUpdatedDate");
		assertNotEquals(r.getLastUpdatedBy(), reloaded(r).getLastUpdatedBy(), "the save records its actor");
		Map<String, Object> previous = auditsOf(r).get(0).getRevisionRecordData();
		assertEquals("audited", previous.get("name"));
		assertEquals(1, previous.get("version"));
		assertEquals(0, previous.get("priority"));
		assertEquals("Acme", ((Map<?, ?>) previous.get("valueSpec")).get("supplier"));
		List<Audit> audits = auditsOf(r);
		assertEquals(1, audits.size());
		assertEquals(1, audits.get(0).getRevision());
		assertEquals("npm", ((Map<?, ?>) audits.get(0).getRevisionRecordData().get("matcher")).get("type"));
		assertEquals("pypi", reloaded(r).getMatcher().type());
	}

	@Test
	void anUpdateWithoutAPriorityKeepsTheStoredOne() {
		SbomOverlayRule r = supplierRule("prioritised", 5, typeMatcher("npm"), "Acme");
		ruleService.update(r.getUuid(), r.getVersion(), "renamed", OverlayRuleField.SUPPLIER, null, typeMatcher("npm"),
				new OverlayRuleValue("Acme"), random());
		assertEquals(5, reloaded(r).getPriority());
		SbomOverlayRule moved = update(reloaded(r), "renamed", 2, "npm", "Acme");
		assertEquals(2, reloaded(moved).getPriority());
	}

	@Test
	void aStaleVersionIsRefusedAndWritesNothing() {
		SbomOverlayRule r = rule("stale");
		update(r, "stale", 0, "pypi", "Acme");
		assertEquals("the rule changed since it was read; reload it", refusal(() -> update(r, "stale", 5, "deb", "Other")));
		assertEquals("the rule changed since it was read; reload it", refusal(() -> ruleService.setStatus(r.getUuid(), 1,
				OverlayRuleStatus.DISABLED, random())));
		SbomOverlayRule stored = reloaded(r);
		assertEquals(2, stored.getVersion());
		assertEquals("pypi", stored.getMatcher().type());
		assertEquals(OverlayRuleStatus.ACTIVE, stored.getStatus());
		assertEquals(1, auditsOf(r).size());
	}

	@Test
	void theFieldIsFixedAtCreateAndAnUnknownRuleIsNotFound() {
		SbomOverlayRule r = rule("fixed");
		assertEquals("a rule's field cannot change; create another rule", refusal(() -> ruleService.update(r.getUuid(), 1,
				"fixed", null, 0, typeMatcher("npm"), new OverlayRuleValue("Acme"), random())));
		assertEquals("rule not found", refusal(() -> ruleService.update(random(), 1, "x", OverlayRuleField.SUPPLIER, 0,
				typeMatcher("npm"), new OverlayRuleValue("Acme"), random())));
		assertEquals("rule not found", refusal(() -> ruleService.setStatus(random(), 1, OverlayRuleStatus.DISABLED,
				random())));
		assertEquals(1, reloaded(r).getVersion());
	}

	@Test
	void theStoredStatusWritesNothingAndAChangeMovesTheVersionAndAudits() {
		SbomOverlayRule r = rule("status");
		ruleService.setStatus(r.getUuid(), 1, OverlayRuleStatus.ACTIVE, random());
		assertEquals(1, reloaded(r).getVersion());
		assertEquals(List.of(), auditsOf(r));
		ruleService.setStatus(r.getUuid(), 1, OverlayRuleStatus.DISABLED, random());
		SbomOverlayRule stored = reloaded(r);
		assertEquals(2, stored.getVersion());
		assertEquals(OverlayRuleStatus.DISABLED, stored.getStatus());
		assertEquals(1, auditsOf(r).size());
		assertEquals("ACTIVE", auditsOf(r).get(0).getRevisionRecordData().get("status"));
	}

	@Test
	void aMissingMatcherOrValueIsRefusedWithItsTextAndWritesNothing() {
		assertEquals("rule matcher: a matcher is required", refusal(() -> ruleService.create(org.getUuid(), "no-matcher",
				OverlayRuleField.SUPPLIER, 0, null, new OverlayRuleValue("Acme"), random())));
		assertEquals("a rule value is required", refusal(() -> ruleService.create(org.getUuid(), "no-value",
				OverlayRuleField.SUPPLIER, 0, typeMatcher("npm"), null, random())));
		assertFalse(ruleRepository.findByOrgAndName(org.getUuid(), "no-matcher").isPresent());
		assertFalse(ruleRepository.findByOrgAndName(org.getUuid(), "no-value").isPresent());
		SbomOverlayRule r = rule("kept");
		assertEquals("rule matcher: a matcher is required", refusal(() -> ruleService.update(r.getUuid(), 1, "kept",
				OverlayRuleField.SUPPLIER, 0, null, new OverlayRuleValue("Acme"), random())));
		assertEquals("a rule value is required", refusal(() -> ruleService.update(r.getUuid(), 1, "kept",
				OverlayRuleField.SUPPLIER, 0, typeMatcher("npm"), null, random())));
		assertEquals(1, reloaded(r).getVersion());
	}

	@Test
	void aMissingStatusIsRefusedAndWritesNothing() {
		SbomOverlayRule r = rule("no-status");
		assertEquals("status is required", refusal(() -> ruleService.setStatus(r.getUuid(), 1, null, random())));
		assertEquals(1, reloaded(r).getVersion());
		assertEquals(List.of(), auditsOf(r));
	}

	@Test
	void noVerbDeletesARule() {
		assertFalse(Arrays.stream(SbomOverlayRuleService.class.getDeclaredMethods())
				.filter(m -> Modifier.isPublic(m.getModifiers())).map(Method::getName)
				.anyMatch(n -> n.toLowerCase().contains("delete") || n.toLowerCase().contains("remove")));
	}

	@Test
	void createSetsTheValueChangedDateToTheCreatedDate() {
		Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
		SbomOverlayRule created = rule("dated");
		Instant after = Instant.now();
		SbomOverlayRule r = reloaded(created);
		assertNotNull(r.getValueChangedDate());
		assertEquals(r.getCreatedDate().toInstant(), r.getValueChangedDate().toInstant());
		assertFalse(r.getValueChangedDate().toInstant().isBefore(before), r.getValueChangedDate() + " before " + before);
		assertFalse(r.getValueChangedDate().toInstant().isAfter(after), r.getValueChangedDate() + " after " + after);
	}

	/** Sets the date to {@link #PAST}, runs the edit, and answers the reloaded date. */
	private Instant afterEdit(SbomOverlayRule r, Consumer<SbomOverlayRule> edit) {
		SbomOverlayRule stored = reloaded(r);
		stored.setValueChangedDate(PAST);
		ruleRepository.save(stored);
		edit.accept(reloaded(r));
		return reloaded(r).getValueChangedDate().toInstant();
	}

	@Test
	void theValueChangedDateMovesOnlyWithTheValue() {
		SbomOverlayRule r = rule("value-date");
		Instant past = PAST.toInstant();
		assertEquals(past, afterEdit(r, s -> update(s, "value-date-renamed", 0, "npm", "Acme")), "rename");
		assertEquals(past, afterEdit(r, s -> update(s, s.getName(), 7, "npm", "Acme")), "priority");
		assertEquals(past, afterEdit(r, s -> update(s, s.getName(), 7, "pypi", "Acme")), "matcher");
		assertEquals(past, afterEdit(r, s -> update(s, s.getName(), 7, "pypi", " Acme ")), "the stored value again");
		assertEquals(past, afterEdit(r, s -> ruleService.setStatus(s.getUuid(), s.getVersion(), OverlayRuleStatus.DISABLED,
				random())), "disable");
		assertEquals(past, afterEdit(r, s -> ruleService.setStatus(s.getUuid(), s.getVersion(), OverlayRuleStatus.ACTIVE,
				random())), "enable");
		Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Instant moved = afterEdit(r, s -> update(s, s.getName(), 7, "pypi", "Other"));
		assertNotEquals(past, moved, "a supplier change");
		assertTrue(!moved.isBefore(before), moved + " before " + before);
	}
}
