/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.service.ReleaseVexService.StrippedVex;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-462 architecture-2 4.1, the {@code ReleaseVexServiceTest} overload case (threat model T-8): on the credentialed
 * BOM-Link fixture of {@code ReleaseVexServiceTest}, the one-argument strip (the TEA VEX) drops the link as before, and
 * the two-argument strip with that link kept leaves it in place, every other count equal. A class of its own beside
 * {@code ReleaseVexServiceTest}, which is not appended to.
 */
class ReleaseVexServiceKeptLinksTest {

	private static final UUID SBOM_SERIAL = UUID.randomUUID();
	private static final String CREDENTIAL_PURL = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Fuser%3Atok%40reg.example%2Fx.tgz";
	private static final String CLEAN_STRIPPED_PURL = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Freg.example%2Fx.tgz";

	private static JsonNode doc(String components, String vulnerabilities) {
		return Utils.OM.readTree("{\"metadata\":{\"component\":{\"bom-ref\":\"release-ref\",\"name\":\"pump\"}},\"components\":["
				+ components + "],\"vulnerabilities\":[" + vulnerabilities + "]}");
	}

	private static String quoted(String s) {
		return "\"" + s + "\"";
	}

	private static String vuln(String... refs) {
		List<String> out = new ArrayList<>();
		for (String r : refs) out.add("{\"ref\":" + quoted(r) + "}");
		return "{\"id\":\"CVE-1\",\"affects\":[" + String.join(",", out) + "]}";
	}

	private static List<String> refs(JsonNode vulnerability) {
		List<String> out = new ArrayList<>();
		vulnerability.get("affects").forEach(a -> out.add(a.get("ref").asString()));
		return out;
	}

	@Test
	void theTeaStripDropsACredentialedBomLinkAndTheKeptLinkOverloadKeepsIt() {
		String bomLink = BomLinkIndex.elementLink(SBOM_SERIAL, 3, CREDENTIAL_PURL + "&package-id=abc");
		assertTrue(bomLink.contains("user%253Atok%2540"), bomLink);
		JsonNode vex = doc("{\"name\":\"x\",\"purl\":" + quoted(CREDENTIAL_PURL) + ",\"bom-ref\":" + quoted(CREDENTIAL_PURL)
				+ "}", vuln(CREDENTIAL_PURL, bomLink));

		StrippedVex tea = ReleaseVexService.stripCredentials(vex);
		StrippedVex kept = ReleaseVexService.stripCredentials(vex, Set.of(bomLink));

		assertEquals(1, tea.bomLinksDropped());
		assertEquals(List.of(CLEAN_STRIPPED_PURL), refs(tea.document().get("vulnerabilities").get(0)));
		assertFalse(Utils.OM.writeValueAsString(tea.document()).contains("tok"));

		assertEquals(0, kept.bomLinksDropped());
		assertEquals(tea.credentials(), kept.credentials());
		assertEquals(List.of(CLEAN_STRIPPED_PURL, bomLink), refs(kept.document().get("vulnerabilities").get(0)));
		assertEquals(CLEAN_STRIPPED_PURL, kept.document().get("components").get(0).get("bom-ref").asString());
	}

	@Test
	void anEmptyKeptSetIsTheTeaStripExactly() {
		String bomLink = BomLinkIndex.elementLink(SBOM_SERIAL, 3, CREDENTIAL_PURL);
		JsonNode vex = doc("", vuln("pkg:npm/x@1.0.0", bomLink));
		StrippedVex tea = ReleaseVexService.stripCredentials(vex);
		StrippedVex none = ReleaseVexService.stripCredentials(vex, Set.of());
		assertEquals(tea.credentials(), none.credentials());
		assertEquals(tea.document(), none.document());
		assertEquals(1, none.bomLinksDropped());
	}

	@Test
	void aKeptLinkIsNotEditedByTheThirdPassWhereverItStands() {
		String raw = BomLinkIndex.elementLink(SBOM_SERIAL, 3, "pkg:oci/dev@1.0?repository_url=https://user:s3cret@reg.example/ns");
		assertTrue(raw.contains("https://user:s3cret@"), raw);
		JsonNode vex = Utils.OM.readTree("{\"statements\":[{\"products\":[{\"@id\":" + quoted(raw) + "}],\"aliases\":["
				+ quoted(raw) + "]}]}");
		StrippedVex kept = ReleaseVexService.stripCredentials(vex, Set.of(raw));
		assertEquals(0, kept.credentials());
		assertEquals(vex, kept.document());
		StrippedVex tea = ReleaseVexService.stripCredentials(vex);
		assertEquals(2, tea.credentials());
	}
}
