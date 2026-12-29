/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.ReleaseData;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextService.ReleaseLevels;
import io.reliza.service.SbomComponentService.ReleaseComponentPurls;

/**
 * SAFE-69 r8 (architecture 4.1, REQ-6915): {@link SafetyContextService#appliedFor} carries the
 * inventory's org and canonical artifacts on, so the device view reads the release's own roots
 * without resolving them again. Mockito only.
 */
class SafetyContextServiceInventoryCarryTest {

	@Test
	void r8AppliedForCarriesTheInventoryOrgAndCanonicalArtifacts() {
		UUID org = UUID.randomUUID();
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		SbomComponentService sbom = mock(SbomComponentService.class);
		SafetyContextRecordRepository records = mock(SafetyContextRecordRepository.class);
		SafetyContextService service = new SafetyContextService();
		ReflectionTestUtils.setField(service, "sbomComponentService", sbom);
		ReflectionTestUtils.setField(service, "recordRepository", records);
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		when(sbom.resolveReleaseComponentPurls(rd.getUuid()))
			.thenReturn(new ReleaseComponentPurls(org, Map.of(), Map.of(), false, 0, Set.of(a, b)));

		ReleaseLevels levels = service.appliedFor(org, rd, false);
		assertEquals(org, levels.inventoryOrg());
		assertEquals(Set.of(a, b), levels.inventoryCanonicalArtifacts());
		verifyNoInteractions(records);

		ReleaseComponentPurls five = new ReleaseComponentPurls(org, Map.of(), Map.of(), false, 0);
		assertEquals(Set.of(), five.canonicalArtifacts(), "the five-argument constructor carries no artifacts");
		assertEquals(Set.of(), ReleaseComponentPurls.NONE.canonicalArtifacts());
		ReleaseLevels plain = new ReleaseLevels(List.of(), false, false, 0, Set.of(), null, Set.of());
		assertNull(plain.inventoryOrg());
		assertEquals(Set.of(), plain.inventoryCanonicalArtifacts());
	}
}
