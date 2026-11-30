/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LevelOfSupport;
import io.reliza.model.Organization;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-20 row 21 (REQ-12, threat 9), the organization bound of the rule pass's support read (3.9): the page's
 * support rows are the organization's own, so another organization's rule-owned row of the same canonical purl is
 * neither written by this organization's rule nor taken for this organization's absent row.
 */
class SupportRuleOrgScopeIntegrationTest extends SupportRuleTestBase {

	@Test
	void anotherOrganizationsRuleOwnedRowOfTheSameKeyIsNeitherWrittenNorReadAsOurs() {
		String k = key("npm");
		Organization other = testInitializer.obtainOrganization();
		UUID theirs = components(other, null, List.of(k), false).get(0).getUuid();
		SbomComponentSupport row = new SbomComponentSupport();
		row.setSbomComponentUuid(theirs);
		row.setOrg(other.getUuid());
		row.setCanonicalPurl(k);
		row.setSupportData(new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null,
				SupportSource.RULE, AT, null, null, Map.of()));
		supportRowRepository.save(row);
		Snapshot before = snapshot(theirs);
		UUID ours = component(k);

		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.NO_LONGER_MAINTAINED,
				"upstream stopped"));
		drainUntilApplied(s);

		SupportData sd = supportOf(ours);
		assertNotNull(sd, "our absent row is created");
		assertEquals(LevelOfSupport.NO_LONGER_MAINTAINED, sd.levelOfSupport(), "our absent row is created");
		assertEquals(s.getUuid(), sd.rule().rule());
		assertEquals(before, snapshot(theirs), "the other organization's row is untouched");
		assertNull(supportOf(theirs).rule());
	}
}
