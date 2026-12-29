/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.ReleaseData;

/**
 * FDAW-228 4.1 item 4 (REQ-228-3, TM T1): the package readability covers every release of its organization and nothing
 * of another; it is refused without an organization.
 */
class ReleaseReadabilityWholeOrganizationTest {

	static ReleaseData release(UUID org) {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", org);
		ReflectionTestUtils.setField(rd, "component", UUID.randomUUID());
		return rd;
	}

	@Test
	void coversEveryReleaseOfTheOrganizationAndNoneOfAnother() {
		UUID org = UUID.randomUUID();
		ReleaseReadability r = ReleaseReadability.wholeOrganization(org);
		assertTrue(r.covers(release(org)));
		assertFalse(r.covers(release(UUID.randomUUID())));
		assertFalse(r.covers(release(null)));
		assertFalse(r.covers(null));
		assertTrue(r.orgWide());
		assertTrue(org.equals(r.org()));
	}

	@Test
	void aNullOrganizationIsRefused() {
		assertThrows(NullPointerException.class, () -> ReleaseReadability.wholeOrganization(null));
	}
}
