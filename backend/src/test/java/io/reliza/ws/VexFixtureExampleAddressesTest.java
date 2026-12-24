/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.cyclonedx.Version;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.model.Bom;
import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-357: the VEX import fixtures name only example (RFC 2606) or specification addresses and hosts, and the
 * fixture writer keeps ReARM's tool contacts example ones. No Spring context, no database.
 */
class VexFixtureExampleAddressesTest {

	private static final Pattern URL_HOST = Pattern.compile("[a-z][a-z0-9+.-]*://(?:[^@/\"\\s]*@)?([^/:\"\\s]+)");
	private static final Pattern EMAIL = Pattern
			.compile("[A-Za-z0-9._%+-]+@([A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,})");
	private static final Set<String> ALLOWED_HOSTS = Set.of("example.com", "example.org", "docs.example.org",
			"git.example.com", "nvd.nist.gov", "openvex.dev");

	private static List<String> notExample(String json) {
		List<String> bad = new ArrayList<>();
		Matcher u = URL_HOST.matcher(json);
		while (u.find()) {
			if (!ALLOWED_HOSTS.contains(u.group(1))) {
				bad.add("host " + u.group(1));
			}
		}
		Matcher e = EMAIL.matcher(json);
		while (e.find()) {
			String d = e.group(1);
			boolean ok = d.equals("example.com") || d.equals("example.org") || d.endsWith(".example.com")
					|| d.endsWith(".example.org");
			if (!ok) {
				bad.add("email domain " + d);
			}
		}
		return bad;
	}

	private static String read(String name) throws IOException {
		try (InputStream in = VexFixtureExampleAddressesTest.class.getResourceAsStream("/vex-release-import/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	void theCommittedVexImportFixturesNameOnlyExampleAddressesAndHosts() throws IOException {
		for (String name : List.of("rearm-full.cdx.json", "rearm.openvex.json", "vexctl-subcomponents.openvex.json")) {
			assertEquals(List.of(), notExample(read(name)), name);
		}
	}

	@Test
	void theWriterReplacesReArmsToolContactsWithExampleOnes() throws Exception {
		Bom bom = new Bom();
		Utils.setRearmBomMetadata(bom, null);
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, bom).toJsonString();
		assertFalse(notExample(json).isEmpty(), "the production metadata still names the vendor");
		JsonNode out = ReleaseVexImportFixtureWriterTest.withExampleVendorContacts(Utils.OM.readTree(json));
		assertEquals(List.of(), notExample(Utils.OM.writeValueAsString(out)));
		JsonNode comps = out.at("/metadata/tools/components");
		assertEquals(2, comps.size());
		assertEquals("ReARM", comps.get(0).path("name").asString());
		assertEquals("rearm-backend", comps.get(1).path("name").asString());
		List<String> types = new ArrayList<>();
		for (JsonNode r : comps.get(0).path("externalReferences")) {
			types.add(r.path("type").asString());
		}
		assertEquals(List.of("website", "vcs", "documentation"), types);
	}
}
