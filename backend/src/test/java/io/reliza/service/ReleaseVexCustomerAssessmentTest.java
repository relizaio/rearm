/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-17 / FDAW-73 row 24, unit cells (REQ-344): the customer-facing living VEX keeps the KEV and suppressed
 * markers and drops the assessment's content properties, by exact name, from every vulnerability. A new class
 * beside ReleaseVexServiceTest, which is a shared class of over a thousand lines.
 */
class ReleaseVexCustomerAssessmentTest {

	private static final String KEV = "{\"name\":\"reliza:assessment:knownExploited\",\"value\":\"true\"}";
	private static final String SUPPRESSED = "{\"name\":\"reliza:assessment:suppressed\",\"value\":\"true\"}";
	private static final String DISCOVERY = "{\"name\":\"reliza:assessment:discoveryMethod\",\"value\":\"SBOM_ANALYSIS\"}";
	private static final String RISK_MEDIUM = "{\"name\":\"reliza:assessment:riskLevel\",\"value\":\"MEDIUM\"}";
	private static final String RISK_HIGH = "{\"name\":\"reliza:assessment:riskLevel\",\"value\":\"HIGH\"}";
	private static final String SEGMENTATION = "{\"name\":\"reliza:assessment:control\",\"value\":\"COMPENSATING: Network segmentation\"}";
	private static final String LABELING = "{\"name\":\"reliza:assessment:control\",\"value\":\"LABELING: Stated in the instructions for use\"}";

	private static String vuln(String id, String... properties) {
		String props = properties.length == 0 ? "" : ",\"properties\":[" + String.join(",", properties) + "]";
		return "{\"id\":\"" + id + "\",\"analysis\":{\"state\":\"exploitable\",\"response\":[\"update\"]}" + props + "}";
	}

	private static JsonNode doc(String... vulns) {
		return Utils.OM.readTree("{\"bomFormat\":\"CycloneDX\",\"vulnerabilities\":[" + String.join(",", vulns) + "]}");
	}

	private static List<String> pairs(JsonNode vulnerability) {
		List<String> out = new ArrayList<>();
		for (JsonNode p : vulnerability.path("properties")) out.add(p.get("name").asString() + "=" + p.get("value").asString());
		return out;
	}

	private static JsonNode customer(JsonNode document) {
		return ReleaseVexService.forCustomers(document).document();
	}

	@Test
	void theMarkersStayAndEveryContentPropertyGoes() {
		// (a)
		JsonNode out = customer(doc(vuln("CVE-A", KEV, SUPPRESSED, DISCOVERY, RISK_MEDIUM, SEGMENTATION, LABELING)));
		assertEquals(List.of("reliza:assessment:knownExploited=true", "reliza:assessment:suppressed=true"),
				pairs(out.get("vulnerabilities").get(0)));
	}

	@Test
	void aPropertiesKeyLeftEmptyIsRemoved() {
		// (b)
		JsonNode out = customer(doc(vuln("CVE-A", RISK_MEDIUM, SEGMENTATION)));
		assertFalse(out.get("vulnerabilities").get(0).has("properties"));
	}

	@Test
	void namesAreMatchedExactlyNotByPrefix() {
		// (c)
		String plane = "{\"name\":\"reliza:assessment:controlPlane\",\"value\":\"x\"}";
		String other = "{\"name\":\"other:riskLevel\",\"value\":\"x\"}";
		JsonNode out = customer(doc(vuln("CVE-A", plane, other)));
		assertEquals(List.of("reliza:assessment:controlPlane=x", "other:riskLevel=x"), pairs(out.get("vulnerabilities").get(0)));
	}

	@Test
	void aVulnerabilityWithoutPropertiesGetsNoKey() {
		// (d)
		JsonNode out = customer(doc(vuln("CVE-A")));
		assertFalse(out.get("vulnerabilities").get(0).has("properties"));
	}

	@Test
	void everyVulnerabilityIsFilteredAndTheInputIsNotMutated() {
		// (e), (f)
		JsonNode input = doc(vuln("CVE-B", RISK_MEDIUM, SEGMENTATION),
				vuln("CVE-A", KEV, SUPPRESSED, DISCOVERY, RISK_MEDIUM, SEGMENTATION, LABELING));
		JsonNode out = customer(input);
		assertFalse(out.get("vulnerabilities").get(0).has("properties"));
		assertEquals(List.of("reliza:assessment:knownExploited=true", "reliza:assessment:suppressed=true"),
				pairs(out.get("vulnerabilities").get(1)));
		assertEquals(2, input.get("vulnerabilities").get(0).get("properties").size());
		assertEquals(6, input.get("vulnerabilities").get(1).get("properties").size());
	}

	@Test
	void theDigestMovesOnTheMarkersOnly() {
		// (g)
		String otherControl = "{\"name\":\"reliza:assessment:control\",\"value\":\"DESIGN: Another control\"}";
		assertEquals(ReleaseVexService.vexContentDigest(customer(doc(vuln("CVE-A", KEV, RISK_MEDIUM, SEGMENTATION)))),
				ReleaseVexService.vexContentDigest(customer(doc(vuln("CVE-A", KEV, RISK_HIGH, otherControl)))));
		assertNotEquals(ReleaseVexService.vexContentDigest(customer(doc(vuln("CVE-A", KEV, RISK_MEDIUM)))),
				ReleaseVexService.vexContentDigest(customer(doc(vuln("CVE-A", RISK_MEDIUM)))));
	}
}
