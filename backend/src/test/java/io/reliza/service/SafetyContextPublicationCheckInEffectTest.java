/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;

/**
 * SAFE-54 architecture 4.1 u15 (3.5 r7): the TEA review-state rule reads a statement with an
 * applicable blueprint assumption as in effect only when the ACTIVE record carries the new-form
 * hash. No Spring.
 */
class SafetyContextPublicationCheckInEffectTest {

	private static AppliedLevel activeWith(SafetyContextProposalData statement, String hash) {
		SafetyContextRecordData record = new SafetyContextRecordData();
		record.setComponentPurl(statement.getComponentPurl());
		record.setSchemeKey(statement.getSchemeKey());
		record.setBlueprintRefId(statement.getBlueprintRefId());
		record.setAssetRefId(statement.getAssetRefId());
		record.setStatus(RecordStatus.ACTIVE);
		record.setSourceAssertionHash(hash);
		return new AppliedLevel(record, null, false, statement.getComponentPurl());
	}

	@Test
	void u15_oldFormHashIsNotInEffectNewFormIs() {
		SafetyContextProposalData statement = SafetyContextAssumptionsHashTest
			.single(SafetyContextAssumptionsHashTest.walk(SafetyContextAssumptionsHashTest.f(SafetyContextAssumptionsHashTest.A1)))
			.proto();
		assertEquals(SafetyContextAssumptionsHashTest.G1, statement.getSourceAssertionHash());
		assertEquals(statement.levelKey(), activeWith(statement, SafetyContextAssumptionsHashTest.G0).record().levelKey());
		assertFalse(SafetyContextPublicationCheck.inEffect(statement,
			List.of(activeWith(statement, SafetyContextAssumptionsHashTest.G0))), "old-form hash G0");
		assertTrue(SafetyContextPublicationCheck.inEffect(statement,
			List.of(activeWith(statement, SafetyContextAssumptionsHashTest.G1))), "new-form hash G1");
	}
}
