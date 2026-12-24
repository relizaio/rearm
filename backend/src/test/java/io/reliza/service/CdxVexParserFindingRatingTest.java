/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.reliza.common.Utils;
import org.junit.jupiter.api.Test;

import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * FDAW-166 T-6 (3.8, F-1): a statement that carries ReARM's own finding rating (method other and one of the four
 * finding justifications) imports with that rating's severity, wherever it sits among the ratings, so a ReARM VEX
 * imported again keeps the severity it was exported with. Any other statement keeps highest-wins.
 */
class CdxVexParserFindingRatingTest {

	private final CdxVexParser p = new CdxVexParser();

	private static String json(String s) {
		return Utils.OM.writeValueAsString(s);
	}

	private VulnerabilitySeverity severityOf(String ratings) {
		String doc = """
				{
				  "bomFormat": "CycloneDX",
				  "specVersion": "1.6",
				  "vulnerabilities": [
				    {"id": "CVE-2099-16601",
				     "ratings": %s,
				     "affects": [{"ref": "pkg:npm/a@1"}],
				     "analysis": {"state": "exploitable"}}
				  ]
				}
				""".formatted(ratings);
		CdxVexParseResult r = p.parseRaw(doc);
		assertNull(r.docError());
		return r.statements().get(0).severity();
	}

	private static final String CVSS_HIGH = "{\"severity\": \"high\", \"method\": \"CVSSv31\", \"score\": 7.5}";

	/** (a) The finding rating wins over a higher CVSS band, first or second. */
	@Test
	void theFindingRatingWins() {
		assertEquals(VulnerabilitySeverity.LOW, severityOf("[{\"severity\": \"low\", \"method\": \"other\", "
				+ "\"justification\": " + json(VulnerabilityRatings.JUSTIFICATION_ASSESSED) + "}, " + CVSS_HIGH + "]"));
		assertEquals(VulnerabilitySeverity.MEDIUM, severityOf("[{\"severity\": \"medium\", \"method\": \"other\", "
				+ "\"justification\": " + json(VulnerabilityRatings.JUSTIFICATION_REPORTED
						+ VulnerabilityRatings.JUSTIFICATION_NO_CVSS) + "}, " + CVSS_HIGH + "]"));
		assertEquals(VulnerabilitySeverity.LOW, severityOf("[" + CVSS_HIGH + ", {\"severity\": \"low\", "
				+ "\"method\": \"other\", \"justification\": " + json(VulnerabilityRatings.JUSTIFICATION_REPORTED)
				+ "}]"));
	}

	/** (a) The literal texts: the importer reads exactly what the exporter writes. */
	@Test
	void theLiteralJustificationIsRecognised() {
		assertEquals(VulnerabilitySeverity.LOW, severityOf("[{\"severity\": \"low\", \"method\": \"other\", "
				+ "\"justification\": \"Severity set in this organization's assessment of the finding; not a CVSS "
				+ "rating. No CVSS score is available in ReARM for this vulnerability.\"}, " + CVSS_HIGH + "]"));
	}

	/** (b) Method other without a justification, or with another text: highest-wins, unchanged. */
	@Test
	void otherwiseHighestWins() {
		assertEquals(VulnerabilitySeverity.HIGH, severityOf("[{\"severity\": \"medium\", \"method\": \"other\"}, "
				+ "{\"severity\": \"high\", \"method\": \"CVSSv2\", \"score\": 7.5}]"));
		assertEquals(VulnerabilitySeverity.HIGH, severityOf("[{\"severity\": \"medium\", \"method\": \"other\", "
				+ "\"justification\": \"vendor triage\"}, " + CVSS_HIGH + "]"));
		assertEquals(VulnerabilitySeverity.HIGH, severityOf("[{\"severity\": \"low\", \"method\": \"CVSSv31\", "
				+ "\"justification\": " + json(VulnerabilityRatings.JUSTIFICATION_ASSESSED) + "}, " + CVSS_HIGH + "]"));
	}

	/** A finding rating without a severity does not count; highest-wins runs. */
	@Test
	void aFindingRatingWithoutASeverityFallsBack() {
		assertEquals(VulnerabilitySeverity.HIGH, severityOf("[{\"method\": \"other\", \"justification\": "
				+ json(VulnerabilityRatings.JUSTIFICATION_ASSESSED) + "}, " + CVSS_HIGH + "]"));
	}
}
