/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import io.reliza.model.ArtifactData.ArtifactType;

/**
 * SAFE-11 (built in SAFE-13), REQ-1110 and test r8: the set of ArtifactType names is pinned, so adding a value
 * fails here and points at the upgrade-notes ledger. The backend build context cannot read ai-agents/, so the
 * list lives in this test.
 */
class ArtifactTypeLedgerTest {

	private static final List<String> LEDGERED_NAMES = List.of("BOM", "ATTESTATION", "VDR", "BOV", "VEX",
			"SAFETY_CONTEXT", "USER_DOCUMENT", "DEVELOPMENT_DOCUMENT", "PROJECT_DOCUMENT", "MARKETING_DOCUMENT",
			"TEST_REPORT", "CODE_SCANNING_RESULT", "SARIF", "BUILD_META", "CERTIFICATION", "FORMULATION", "LICENSE",
			"RELEASE_NOTES", "SECURITY_TXT", "THREAT_MODEL", "SIGNATURE", "SIGNED_PAYLOAD", "PUBLIC_KEY",
			"CERTIFICATE_X_509", "CERTIFICATE_PGP", "RISK_ASSESSMENT", "AGENTIC_REPORT", "REGULATORY_DOCUMENT", "OTHER",
			"UNKNOWN");

	@Test
	void r8ArtifactTypeNamesMatchTheLedger() {
		Set<String> actual = new TreeSet<>(Arrays.stream(ArtifactType.values()).map(Enum::name).toList());
		assertEquals(new TreeSet<>(LEDGERED_NAMES), actual,
				"ArtifactType changed. Add a ledger row in ai-agents/upgrade-notes-template.md with the rule an older "
						+ "build cannot apply (none or the rule), name the release's minimum rollback version in its "
						+ "upgrade note, then add the name here.");
	}
}
