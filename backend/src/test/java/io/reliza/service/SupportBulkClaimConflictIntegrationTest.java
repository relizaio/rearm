/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponent;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkOutcome;
import io.reliza.model.SupportBulkResult;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.SupportClaimConflict;
import io.reliza.model.SupportData;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.SbomComponentService.SupportBulkRun;

/**
 * FDAW-161 3.4 items 1 to 3, architecture test 6: a person's single write of actively maintained with the
 * end-of-support reason community project is saved; a bulk request that carries the pair is refused whole, writing
 * no row and recording no act, in both forms; an end-of-support sweep with community project fails the row a person
 * marked actively maintained and applies the row without a level, in both forms.
 */
class SupportBulkClaimConflictIntegrationTest extends ReleaseSbomJustificationTestBase {

	@Autowired SbomComponentSupportRepository supportRepository;

	private SupportData support(UUID component) {
		return supportRepository.findBySbomComponentUuid(component).map(r -> r.getSupportData()).orElse(null);
	}

	static JustifiedUnknownInput community() {
		return new JustifiedUnknownInput(JustifiedUnknownReason.COMMUNITY_PROJECT, null);
	}

	static SupportAttestationRequest pair() {
		return new SupportAttestationRequest(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null,
				null, Set.of(), null, community(), false);
	}

	static SupportAttestationRequest level() {
		return new SupportAttestationRequest(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null,
				null, Set.of(), null);
	}

	static SupportAttestationRequest communityOnly() {
		return new SupportAttestationRequest(null, null, null, null, null, null, null, null, null, Set.of(), null,
				community(), false);
	}

	private long acts() {
		return count("support_bulk_acts", "org = ?", org.getUuid());
	}

	@Test
	void aSingleWriteOfThePairIsSaved() throws Exception {
		SbomComponent c = components(org, null, List.of("pkg:npm/fdaw161-single@1"), false).get(0);
		sbomComponentService.setSbomComponentSupport(c.getUuid(), pair(), admin().getUuid());
		SupportData sd = support(c.getUuid());
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, sd.levelOfSupport());
		assertEquals(JustifiedUnknownReason.COMMUNITY_PROJECT, sd.endOfSupportUnknown().code());
		assertTrue(SupportClaimConflict.contradicts(sd), "saved, and flagged by readiness");
	}

	@Test
	void aBulkRequestWithThePairIsRefusedWhole() throws Exception {
		List<SbomComponent> rows = components(org, null, List.of("pkg:npm/fdaw161-a@1", "pkg:npm/fdaw161-b@1"), false);
		long actsBefore = acts();
		UUID attester = admin().getUuid();
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> sbomComponentService.bulkSetSbomComponentSupportRun(org.getUuid(),
						rows.stream().map(SbomComponent::getUuid).toList(), pair(), attester, UUID.randomUUID()));
		assertEquals(SupportClaimConflict.BULK_REQUEST_REFUSED, e.getMessage());
		IllegalArgumentException s = assertThrows(IllegalArgumentException.class,
				() -> sbomComponentService.bulkSetSbomComponentSupportBySelector(org.getUuid(),
						SupportBulkSelector.validated(SupportBulkSelectorForm.TYPE, "npm", null), null, null, pair(),
						attester));
		assertEquals(SupportClaimConflict.BULK_REQUEST_REFUSED, s.getMessage());
		for (SbomComponent c : rows) assertNull(support(c.getUuid()), "no support row");
		assertEquals(actsBefore, acts(), "no bulk act recorded");
	}

	@Test
	void anEndOfSupportSweepFailsTheRowThatWouldHoldThePair() throws Exception {
		List<SbomComponent> rows = components(org, null, List.of("pkg:npm/fdaw161-maintained@1",
				"pkg:npm/fdaw161-nolevel@1"), false);
		UUID maintained = rows.get(0).getUuid();
		UUID noLevel = rows.get(1).getUuid();
		sbomComponentService.setSbomComponentSupport(maintained, level(), admin().getUuid());
		SupportData before = support(maintained);
		List<SupportBulkResult> r = sbomComponentService.bulkSetSbomComponentSupport(org.getUuid(),
				List.of(maintained, noLevel), communityOnly(), admin().getUuid(), null);
		Map<UUID, SupportBulkResult> byId = new HashMap<>();
		r.forEach(x -> byId.put(x.sbomComponentUuid(), x));
		assertEquals(SupportBulkOutcome.FAILED, byId.get(maintained).outcome());
		assertEquals(SupportClaimConflict.BULK_ROW_REFUSED, byId.get(maintained).message());
		assertEquals(SupportBulkOutcome.APPLIED, byId.get(noLevel).outcome());
		assertEquals(before, support(maintained), "the refused row is unchanged");
		assertEquals(JustifiedUnknownReason.COMMUNITY_PROJECT, support(noLevel).endOfSupportUnknown().code());
	}

	@Test
	void theSelectorSweepBehavesTheSame() throws Exception {
		List<SbomComponent> rows = components(org, null, List.of("pkg:deb/fdaw161/maintained@1",
				"pkg:deb/fdaw161/nolevel@1"), false);
		UUID maintained = rows.get(0).getUuid();
		UUID noLevel = rows.get(1).getUuid();
		sbomComponentService.setSbomComponentSupport(maintained, level(), admin().getUuid());
		SupportBulkRun run = sbomComponentService.bulkSetSbomComponentSupportBySelector(org.getUuid(),
				SupportBulkSelector.validated(SupportBulkSelectorForm.NAMESPACE, "deb", "fdaw161"), null, null,
				communityOnly(), admin().getUuid());
		Map<UUID, SupportBulkResult> byId = new HashMap<>();
		run.results().forEach(x -> byId.put(x.sbomComponentUuid(), x));
		assertEquals(SupportBulkOutcome.FAILED, byId.get(maintained).outcome());
		assertEquals(SupportClaimConflict.BULK_ROW_REFUSED, byId.get(maintained).message());
		assertEquals(SupportBulkOutcome.APPLIED, byId.get(noLevel).outcome());
		assertNull(support(maintained).endOfSupportUnknown());
	}
}
