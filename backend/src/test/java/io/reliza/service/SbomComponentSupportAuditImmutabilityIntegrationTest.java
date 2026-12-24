/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

import io.reliza.repositories.SbomComponentSupportAuditRepository;

/**
 * FDAW-8 T-2 (FDAW-1 F-8 item 1): the repository of rearm.sbom_component_support_audit offers the
 * insert and the three reads only.
 * Shared: the CE mirror runs it too.
 */
class SbomComponentSupportAuditImmutabilityIntegrationTest {

	@Test
	void theRepositoryOffersTheInsertAndTheFourReadsOnly() {
		assertTrue(Repository.class.isAssignableFrom(SbomComponentSupportAuditRepository.class));
		assertFalse(CrudRepository.class.isAssignableFrom(SbomComponentSupportAuditRepository.class));
		// FDAW-399: countBetween, a read of the draft activity count
		assertEquals(List.of("countBetween", "countSince", "findByBatchIdAndOrgOrderByAssertedDateAsc",
				"findBySbomComponentUuidOrderByAssertedDateDesc", "save"), Arrays.stream(SbomComponentSupportAuditRepository.class.getMethods()).map(Method::getName)
						.sorted().toList());
	}
}
