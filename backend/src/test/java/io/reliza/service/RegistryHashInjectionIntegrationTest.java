/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.ArtifactData;
import io.reliza.model.OrganizationData;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.repositories.RegistryHashRepository;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-168 T-9 (built as FDAW-208; architecture 3.6, threat model 4): over the support injection seam every egress
 * passes, an organization with the setting on gets the FOUND node's registry hash and marks and nothing on its MISMATCH
 * and PENDING nodes; with the setting off, nothing; a failing cache read takes the strip-and-mark fallback. A release
 * SBOM pinned from the seam's output (what a TEA publication and a draft build pin: the injected document) and
 * downloaded through {@code SharedArtifactService.downloadArtifact} carries the hash with its marks while both
 * settings stand, and neither the hash nor a mark once the organization turns the setting off, or support metadata off.
 */
class RegistryHashInjectionIntegrationTest extends RegistryHashIntegrationTestBase {

	static final String HASH_ORIGIN = "reliza:support:hashOrigin";
	static final String SHA256 = "e5".repeat(32);
	static final String SHA512 = "f6".repeat(64);
	static final String FETCHED = "2026-11-30T09:00:00Z";

	@Autowired SupportInjectionService injection;
	@Autowired RegistryHashRepository registryHashRepository;

	@BeforeEach
	void supportMetadataOn() throws Exception {
		supportInjection(SupportInjectionSetting.ENABLED);
	}

	void supportInjection(SupportInjectionSetting s) throws Exception {
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setSupportInjection(s);
		organizationService.updateSettings(org.getUuid(), patch, WU);
	}

	/** A cache row of {@link #npm}{@code (suffix)} in {@code state}, not due. */
	void row(String suffix, String state, String data) {
		jdbc.update("INSERT INTO rearm.registry_hashes (uuid, lookup_key, ecosystem, state, attempts, next_attempt_at,"
				+ " record_data, created_date, last_updated_date) VALUES (?, ?, 'npm', ?, 1, now() + interval '1 day',"
				+ " ?::jsonb, now(), now())", UUID.randomUUID(), lookupKey(suffix), state, data);
	}

	String file(String suffix) {
		return run + "-" + suffix + "-1.0.0.tgz";
	}

	String foundData(String suffix) {
		return "{\"hashes\":[{\"alg\":\"SHA-256\",\"content\":\"" + SHA256 + "\"},{\"alg\":\"SHA-512\",\"content\":\""
				+ SHA512 + "\"}],\"registry\":\"npm\",\"mirror\":false,\"file\":\"" + file(suffix) + "\",\"fetchedAt\":\""
				+ FETCHED + "\"}";
	}

	/** Three hashless npm nodes: FOUND, MISMATCH and PENDING in the cache. */
	JsonNode document() {
		return docOf(List.of(hashless(npm("found")), hashless(npm("mismatch")), hashless(npm("pending"))));
	}

	void cache() {
		row("found", "FOUND", foundData("found"));
		row("mismatch", "MISMATCH", "{}");
		row("pending", "PENDING", "{}");
	}

	static JsonNode node(JsonNode bom, String purl) {
		for (JsonNode c : bom.path("components")) if (purl.equals(c.path("purl").asString(null))) return c;
		throw new AssertionError(purl + " not in " + bom);
	}

	static List<String> hashMarks(JsonNode node) {
		List<String> out = new ArrayList<>();
		node.path("properties").forEach(p -> {
			String n = p.path("name").asString("");
			if (n.startsWith("reliza:support:hash")) out.add(n + "=" + p.path("value").asString(""));
		});
		return out;
	}

	JsonNode serve(JsonNode doc) {
		return injection.injectIfEnabledElseStrip(doc, org.getUuid(), null, ExportMetadataOptions.callerSilent(), null,
				null);
	}

	void assertCarriesTheFoundHash(JsonNode bom) {
		JsonNode found = node(bom, npm("found"));
		assertEquals("[{\"alg\":\"SHA-256\",\"content\":\"" + SHA256 + "\"},{\"alg\":\"SHA-512\",\"content\":\"" + SHA512
				+ "\"}]", Utils.OM.writeValueAsString(found.get("hashes")), found.toString());
		assertEquals(List.of(HASH_ORIGIN + "=PACKAGE_REGISTRY", "reliza:support:hashRegistry=npm",
				"reliza:support:hashFile=" + file("found"), "reliza:support:hashFetchedAt=" + FETCHED), hashMarks(found));
	}

	void assertNoRegistryHash(JsonNode bom, String why) {
		for (String s : List.of("found", "mismatch", "pending")) {
			JsonNode n = node(bom, npm(s));
			assertFalse(n.has("hashes"), why + ": " + n);
			assertEquals(List.of(), hashMarks(n), why + ": " + n);
		}
	}

	@Test
	void theSeamWritesTheFoundNodesHashOnlyAndNothingWithTheSettingOff() throws Exception {
		cache();
		orgSetting(true, List.of());
		JsonNode served = serve(document());
		assertCarriesTheFoundHash(served);
		for (String s : List.of("mismatch", "pending")) {
			JsonNode n = node(served, npm(s));
			assertFalse(n.has("hashes"), n.toString());
			assertEquals(List.of(), hashMarks(n), n.toString());
		}
		assertTrue(served.toString().contains("derived-non-attested-current-state"), served.toString());

		orgSetting(false, List.of());
		assertNoRegistryHash(serve(document()), "organization setting off");
		orgSetting(true, List.of());
		relizaConfigProps.getRegistryHashes().setEnabled(false);
		assertNoRegistryHash(serve(document()), "instance switch off");
	}

	@Test
	void aFailingCacheReadTakesTheStripAndMarkFallback() throws Exception {
		cache();
		orgSetting(true, List.of());
		Object target = AopTestUtils.getUltimateTargetObject(registryHashService);
		RegistryHashRepository failing = mock(RegistryHashRepository.class);
		when(failing.findByLookupKeyInAndState(any(), any())).thenThrow(new IllegalStateException("cache read failed"));
		ReflectionTestUtils.setField(target, "registryHashRepository", failing);
		try {
			JsonNode served = serve(document());
			assertNoRegistryHash(served, "fallback");
			assertTrue(served.toString().contains("provenance-stripped-no-disclosure"), served.toString());
			assertFalse(served.toString().contains("derived-non-attested-current-state"), served.toString());
		} finally {
			ReflectionTestUtils.setField(target, "registryHashRepository", registryHashRepository);
		}
	}

	JsonNode download(ReleaseSbomRef pin) throws Exception {
		ArtifactData ad = artifactService.getArtifactData(pin.artifact()).orElseThrow();
		ResponseEntity<byte[]> r = sharedArtifactService.downloadArtifact(ad).block();
		assertNotNull(r);
		return Utils.OM.readTree(new String(r.getBody(), StandardCharsets.UTF_8));
	}

	@Test
	void aPinnedReleaseSbomIsReServedWithTheHashAndItsMarksAndWithNeitherOnceASettingIsOff() throws Exception {
		cache();
		orgSetting(true, List.of());
		World w = componentRelease(null);
		// the pin is the injected document, as the publication and the draft build pin it
		JsonNode injected = serve(document());
		assertCarriesTheFoundHash(injected);
		ReleaseSbomRef pin = ensure(w.release(), injected, ReleaseSbomWriter.pkg(null)).pin();
		assertNotNull(pin);

		JsonNode first = download(pin);
		assertCarriesTheFoundHash(first);
		assertEquals(Utils.OM.writeValueAsString(node(first, npm("found"))),
				Utils.OM.writeValueAsString(node(download(pin), npm("found"))), "re-serving is idempotent");

		orgSetting(false, List.of());
		assertNoRegistryHash(download(pin), "organization setting off");

		orgSetting(true, List.of());
		assertCarriesTheFoundHash(download(pin));
		supportInjection(SupportInjectionSetting.DISABLED);
		JsonNode stripped = download(pin);
		assertNoRegistryHash(stripped, "support metadata off");
		assertTrue(stripped.toString().contains("provenance-stripped-no-disclosure"), stripped.toString());
	}
}
