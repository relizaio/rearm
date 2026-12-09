/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.ParsedBom;
import io.reliza.model.Rebom.ParsedBomComponent;
import io.reliza.model.SbomOverlayRule;
import io.reliza.repositories.SbomOverlayRuleRepository;

/**
 * FDAW-20 row 9 (REQ-5): a reconcile gives its new components their RULE rows after it commits, only when the
 * organization holds an ACTIVE rule, and a failing pass never fails the reconcile.
 */
class SbomOverlayRuleReconcileIntegrationTest extends SbomOverlayRuleTestBase {

	@MockitoSpyBean SbomOverlayRuleRepository spiedRuleRepository;
	@MockitoSpyBean SbomOverlayRuleService spiedRuleService;

	/** In-memory appender on SbomComponentService's logger; only the level and the message matter. */
	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	@AfterEach
	void resetSpies() {
		reset(spiedRuleRepository, spiedRuleService);
	}

	private static ParsedBomComponent pc(String canonicalPurl) {
		return new ParsedBomComponent(canonicalPurl, canonicalPurl, "library", null, canonicalPurl, "1.0", false, null,
				null);
	}

	/** One reconcile of a BOM holding {@code keys}, through the bean, as the release reconcile calls it. */
	private void reconcile(List<String> keys) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setOrg(org.getUuid());
		ad.setType(ArtifactType.BOM);
		ad.setStoredIn(StoredIn.REARM);
		ad.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		when(rebomService.parseBom(ad.getInternalBom().id(), org.getUuid()))
				.thenReturn(new ParsedBom(keys.stream().map(SbomOverlayRuleReconcileIntegrationTest::pc).toList(), List.of()));
		assertTrue(sbomComponentService.parseAndUpsertArtifactSbomComponents(ad, UUID.randomUUID(), org.getUuid()));
	}

	@Test
	void aReconciledMatchingComponentGetsItsRuleRowAfterCommit() {
		SbomOverlayRule r = supplierRule("acme", 0, namespaceMatcher("npm", "@acme"), "Acme");
		String hit = "pkg:npm/%40acme/r" + random().toString().substring(0, 8) + "@1.0";
		String miss = "pkg:npm/r" + random().toString().substring(0, 8) + "@1.0";
		reconcile(List.of(hit, miss));
		assertNotNull(ruleRowOf(hit));
		assertEquals("Acme", ruleRowOf(hit).getRecordData().supplier());
		assertEquals(r.getUuid(), ruleRowOf(hit).getRecordData().ruleUuids().get(0));
		assertNull(ruleRowOf(miss));
	}

	@Test
	void withNoActiveRuleThePassNeverReadsTheRules() {
		SbomOverlayRule r = supplierRule("off", 0, typeMatcher("npm"), "Acme");
		ruleService.setStatus(r.getUuid(), 1, OverlayRuleStatus.DISABLED, random());
		clearInvocations(spiedRuleRepository);
		reconcile(List.of("pkg:npm/off-" + random() + "@1.0"));
		verify(spiedRuleRepository, never()).findByOrgAndStatus(eq(org.getUuid()), any());

		SbomOverlayRule on = reloaded(r);
		ruleService.setStatus(on.getUuid(), on.getVersion(), OverlayRuleStatus.ACTIVE, random());
		clearInvocations(spiedRuleRepository);
		reconcile(List.of("pkg:npm/on-" + random() + "@1.0"));
		verify(spiedRuleRepository, times(1)).findByOrgAndStatus(org.getUuid(), OverlayRuleStatus.ACTIVE);
	}

	@Test
	void aFailingPassLeavesTheReconcileCommittedAndIsLogged() {
		supplierRule("boom", 0, typeMatcher("npm"), "Acme");
		doThrow(new CannotAcquireLockException("pass failed: deadlock detected")).when(spiedRuleService).applyToKeys(eq(org.getUuid()),
				anyCollection());
		Logger logger = (Logger) LogManager.getLogger(SbomComponentService.class);
		CapturingAppender logs = new CapturingAppender();
		logs.start();
		logger.addAppender(logs);
		String key = "pkg:npm/boom-" + random() + "@1.0";
		try {
			reconcile(List.of(key));
		} finally {
			logger.removeAppender(logs);
			logs.stop();
		}
		assertTrue(sbomComponentRepository.findByOrgAndCanonicalPurl(org.getUuid(), key).isPresent());
		assertNull(ruleRowOf(key));
		assertTrue(logs.events.stream().anyMatch(e -> Level.ERROR == e.getLevel() && e.getMessage().getFormattedMessage()
				.contains("Overlay rule pass after reconcile failed for org " + org.getUuid())), logs.events.toString());
	}
}
