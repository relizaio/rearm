/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.SbomComponent;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.ReleaseSbomJustificationService.Overwrite;

/**
 * FDAW-159 test 19: the hash justification's explanation is printed in the FDA package, so every hash write bounds
 * it as exported text (no URL credential, {@code SupportTextBounds.boundedHashText}); the reader the composer uses
 * returns the head's stored map; the end-of-support attestation path keeps its bound and accepts a URL userinfo.
 */
class ReleaseSbomJustificationHashTextIntegrationTest extends ReleaseSbomJustificationTestBase {

	/** {@code SupportTextBounds.HASH_TEXT_REFUSED_AT_WRITE}, package-private there and pinned by its unit test. */
	static final String REFUSED = "justified unknown: the text is longer than 512 characters, holds a control"
			+ " character or holds a URL credential";
	static final String CREDENTIAL = "see https://user@host/x";
	static final String NPM_A = "pkg:npm/fdaw159-a@1";
	static final String NPM_B = "pkg:npm/fdaw159-b@1";
	static final String TEXT = "Integrity hashes are published by the npm registry; the build tool did not record them in"
			+ " the SBOM.";

	@Autowired SbomComponentService sbomComponentService;
	@Autowired SbomComponentSupportRepository supportRepository;

	private record Fix(UUID head, UserData writer) {}

	private Fix fixture() throws Exception {
		World w = componentRelease(null);
		UUID head = headOf(w.release(), PROFILE, List.of(hashless(NPM_A), hashless(NPM_B), hashed("pkg:npm/fdaw159-h@1")));
		return new Fix(head, userOf(org, PermissionScope.COMPONENT, w.component(), PermissionType.READ_WRITE));
	}

	@Test
	void theReaderReturnsTheStoredMapAndEmptyWithoutARow() throws Exception {
		Fix f = fixture();
		assertEquals(Map.of(), justificationService.hashJustificationsOf(f.head()));
		assertEquals(Map.of(), justificationService.hashJustificationsOf(UUID.randomUUID()));
		assertEquals(Map.of(), justificationService.hashJustificationsOf(null));

		UUID caller = f.writer().getUuid();
		justificationService.set(head(f.head()), List.of(keyOf(NPM_A)), JustifiedUnknownReason.PUBLISHED_HASH_NOT_CAPTURED,
				"  " + TEXT + "\n", "registry has it", caller, null, Overwrite.REPLACE);
		justificationService.set(head(f.head()), List.of(keyOf(NPM_B)), JustifiedUnknownReason.OTHER, "mirror", null,
				caller, null, Overwrite.REPLACE);
		Map<String, JustifiedUnknown> stored = justificationService.hashJustificationsOf(f.head());
		assertEquals(Set.of(keyOf(NPM_A), keyOf(NPM_B)), stored.keySet());
		assertEquals(JustifiedUnknownReason.PUBLISHED_HASH_NOT_CAPTURED, stored.get(keyOf(NPM_A)).code());
		assertEquals(TEXT, stored.get(keyOf(NPM_A)).text(), "stored stripped");
		assertEquals(JustifiedUnknownReason.OTHER, stored.get(keyOf(NPM_B)).code());
		assertEquals("mirror", stored.get(keyOf(NPM_B)).text());
	}

	@Test
	void otherWithABlankTextIsRefused() throws Exception {
		Fix f = fixture();
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> justificationService.set(
				head(f.head()), List.of(keyOf(NPM_A)), JustifiedUnknownReason.OTHER, "  ", null, f.writer().getUuid(), null,
				Overwrite.REPLACE));
		assertEquals("justified unknown: the code OTHER needs a text", e.getMessage());
	}

	@Test
	void aUrlCredentialIsRefusedThroughEveryHashWrite() throws Exception {
		Fix f = fixture();
		UUID caller = f.writer().getUuid();
		IllegalArgumentException set = assertThrows(IllegalArgumentException.class, () -> justificationService.set(
				head(f.head()), List.of(keyOf(NPM_A)), JustifiedUnknownReason.PUBLISHED_HASH_NOT_CAPTURED, CREDENTIAL, null,
				caller, null, Overwrite.REPLACE));
		assertEquals(REFUSED, set.getMessage());
		SupportBulkSelector npm = SupportBulkSelector.validated(SupportBulkSelectorForm.TYPE, "npm", null);
		IllegalArgumentException sweep = assertThrows(IllegalArgumentException.class, () -> justificationService
				.setBySelector(head(f.head()), npm, JustifiedUnknownReason.OTHER, "see https://u:p@host/x", "r", caller));
		assertEquals(REFUSED, sweep.getMessage());

		ExecutionResult r = asUser(f.writer(), ReleaseSbomJustificationGraphqlIntegrationTest.SET,
				vars("h", f.head().toString(), "k", List.of(keyOf(NPM_A)), "c", "PUBLISHED_HASH_NOT_CAPTURED", "t",
						CREDENTIAL));
		assertFalse(r.getErrors().isEmpty(), "the mutation refuses");
		assertEquals(REFUSED, r.getErrors().get(0).getMessage());
		ExecutionResult s = asUser(f.writer(), ReleaseSbomJustificationGraphqlIntegrationTest.SWEEP,
				vars("h", f.head().toString(), "s", Map.of("form", "TYPE", "type", "npm"), "c", "OTHER", "t", CREDENTIAL));
		assertFalse(s.getErrors().isEmpty(), "the selector mutation refuses");
		assertEquals(REFUSED, s.getErrors().get(0).getMessage());

		assertEquals(Map.of(), justificationService.hashJustificationsOf(f.head()));
		assertEquals(0, count("release_sbom_justification_audit", "release_sbom = ?", f.head()));
	}

	@Test
	void theNewCodeWithATextIsWrittenThroughTheMutation() throws Exception {
		Fix f = fixture();
		ExecutionResult r = asUser(f.writer(), ReleaseSbomJustificationGraphqlIntegrationTest.SET,
				vars("h", f.head().toString(), "k", List.of(keyOf(NPM_A)), "c", "PUBLISHED_HASH_NOT_CAPTURED", "t", TEXT));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<String, Object> ok = data(r, "setReleaseSbomHashJustification");
		@SuppressWarnings("unchecked")
		Map<String, Object> h = ((List<Map<String, Object>>) ok.get("hashes")).get(0);
		assertEquals("PUBLISHED_HASH_NOT_CAPTURED", h.get("code"));
		assertEquals(TEXT, h.get("text"));
		assertEquals("see https://example.com/advisory", justificationService.set(head(f.head()), List.of(keyOf(NPM_B)),
				JustifiedUnknownReason.OTHER, "see https://example.com/advisory", null, f.writer().getUuid(), null,
				Overwrite.REPLACE).row().getRecordData().hashes().get(keyOf(NPM_B)).text(), "a URL without userinfo passes");
	}

	@Test
	void anEndOfSupportAttestationKeepsItsBoundAndAcceptsAUrlUserinfo() {
		SbomComponent sc = components(org, null, List.of("pkg:npm/fdaw159-eos-" + UUID.randomUUID() + "@1"), false).get(0);
		sbomComponentService.setSbomComponentSupport(sc.getUuid(), new SupportAttestationRequest(null, null, null, null,
				null, null, null, null, null, Set.of(), null,
				new JustifiedUnknownInput(JustifiedUnknownReason.OTHER, CREDENTIAL), false), UUID.randomUUID());
		assertEquals(CREDENTIAL, supportRepository.findBySbomComponentUuid(sc.getUuid()).orElseThrow().getSupportData()
				.endOfSupportUnknown().text());
	}
}
