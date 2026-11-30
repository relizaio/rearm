/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OrganizationData;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.dto.ExportMetadataOptions;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-20 row 21 (REQ-15), the export cell (F-11, 3.9 item 10), through {@code applyExportMetadata} of an
 * organization with support injection ENABLED: a rule-written level carries
 * {@code reliza:support:source:levelOfSupport} = {@code RULE} and is dated with the rule's
 * {@code valueChangedDate}; a person's level carries no source; an uploaded copy on a node with no row is
 * stripped.
 */
class SupportInjectionRuleSupportIntegrationTest extends SupportRuleTestBase {

	private static final String LEVEL = "reliza:support:levelOfSupport";
	private static final String ASSESSED = "reliza:support:assessedAt";
	private static final String SOURCE = "reliza:support:source:levelOfSupport";

	private static Map<String, String> propMap(JsonNode component) {
		Map<String, String> out = new HashMap<>();
		JsonNode props = component.get("properties");
		if (null != props) props.forEach(p -> out.put(p.get("name").asText(), p.get("value").asText()));
		return out;
	}

	@Test
	void aRuleWrittenLevelIsExportedWithItsSourceAndThePersonsDate() throws Exception {
		OrganizationData.Settings enable = new OrganizationData.Settings();
		enable.setSupportInjection(SupportInjectionSetting.ENABLED);
		organizationService.updateSettings(org.getUuid(), enable, WU);
		String salt = UUID.randomUUID().toString().substring(0, 8);
		String ruled = "pkg:npm/ruled-" + salt + "@1";
		String person = "pkg:pypi/person-" + salt + "@1";
		String nobody = "pkg:cargo/nobody-" + salt + "@1";
		components(org, null, List.of(ruled), false);
		UUID personC = components(org, null, List.of(person), false).get(0).getUuid();
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		valueChangedAt(s, AT);
		drainUntilApplied(s);
		sbomComponentService.setSbomComponentSupport(personC, new SupportAttestationRequest(
				LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null, null, null, null), random());

		JsonNode served = releaseService.applyExportMetadata(Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6","components":[
			  {"type":"library","name":"ruled","version":"1","purl":"%s"},
			  {"type":"library","name":"person","version":"1","purl":"%s"},
			  {"type":"library","name":"nobody","version":"1","purl":"%s",
			   "properties":[{"name":"reliza:support:source:levelOfSupport","value":"RULE"}]}
			]}""".formatted(ruled, person, nobody)), org.getUuid(), UUID.randomUUID(),
				ExportMetadataOptions.callerSilent(), null);

		JsonNode c = served.get("components");
		Map<String, String> r = propMap(c.get(0));
		assertEquals("actively maintained", r.get(LEVEL), served.toString());
		assertEquals(AT, r.get(ASSESSED), "dated when a person last stated the rule's value");
		assertEquals("RULE", r.get(SOURCE));
		Map<String, String> p = propMap(c.get(1));
		assertEquals("actively maintained", p.get(LEVEL), served.toString());
		assertEquals(supportOf(personC).assessedAt(), p.get(ASSESSED));
		assertNull(p.get(SOURCE), "a person's level carries no source");
		assertNull(propMap(c.get(2)).get(SOURCE), "an uploaded copy is stripped");
	}
}
