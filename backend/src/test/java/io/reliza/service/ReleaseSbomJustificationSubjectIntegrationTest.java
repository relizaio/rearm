/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ReleaseSbomJustificationService.HashlessKeys;
import io.reliza.service.ReleaseSbomJustificationService.Overwrite;
import io.reliza.service.ReleaseSbomJustificationService.WriteResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-396 (design 4 BE-2): the release itself ({@code metadata.component}) is not a component without a hash.
 * The Component hash check does not count it, so the hash half neither lists it, sweeps it nor accepts it; a key
 * that is also a component of the document stays listed; a justification of it stored earlier is kept, still
 * read for the injector, and can be cleared.
 */
class ReleaseSbomJustificationSubjectIntegrationTest extends ReleaseSbomJustificationTestBase {

	static final String DEB_A = "pkg:deb/debian/fdaw396-a@1";
	static final String DEB_HASHED = "pkg:deb/debian/fdaw396-h@1";
	static final String DEB_B = "pkg:deb/debian/fdaw396-b@1";
	static final String ROOT = "pkg:generic/acme/device@1.0.0";

	/** The 3.2 item 5 refusal for {@code key} at {@code version}. */
	static String releaseItself(String key, int version) {
		return "component " + key + " is the release itself in release SBOM version " + version
				+ "; the Component hash check does not count it, so it is not justified here";
	}

	/** Item 1 document: two hashless components, one hashed, and ROOT's purl on {@code metadata.component} only. */
	static JsonNode subjectOnlyDoc() {
		JsonNode d = docOf(List.of(hashless(DEB_A), hashed(DEB_HASHED), hashless(DEB_B)));
		((ObjectNode) d.get("metadata").get("component")).put("purl", ROOT);
		return d;
	}

	/** Item 4 document: as item 1, ROOT's purl also on a hashless top-level component. */
	static JsonNode subjectAlsoComponentDoc() {
		JsonNode d = docOf(List.of(hashless(DEB_A), hashed(DEB_HASHED), hashless(DEB_B), hashless(ROOT)));
		((ObjectNode) d.get("metadata").get("component")).put("purl", ROOT);
		return d;
	}

	private record Fix(UUID release, UUID head, UserData writer) {}

	private Fix fixture(JsonNode version1) throws Exception {
		World w = componentRelease(null);
		UUID head;
		try (TeaPublishLock.Lease lease = teaPublishLock.acquire(w.release(), Duration.ofSeconds(10))) {
			head = releaseSbomService.ensureVersion(stored(w.release()), PROFILE, version1, lease,
					ReleaseSbomWriter.pkg(null), WU).pin().serial();
		}
		return new Fix(w.release(), head, userOf(org, PermissionScope.COMPONENT, w.component(), PermissionType.READ_WRITE));
	}

	@Test
	void theReleaseIsNotAHashlessKey() throws Exception {
		Fix f = fixture(subjectOnlyDoc());
		HashlessKeys keys = justificationService.hashlessKeys(head(f.head()).head());
		assertTrue(keys.allKeys().contains(keyOf(ROOT)), "fixture guard: the stored version keeps the root's purl");
		assertEquals(List.of(keyOf(DEB_A), keyOf(DEB_B)), List.copyOf(keys.hashless().keySet()));
		assertEquals(List.of(keyOf(ROOT)), List.copyOf(keys.subjectKeys()));
	}

	@Test
	void justifyingTheReleaseIsRefusedWithItsOwnSentence() throws Exception {
		Fix f = fixture(subjectOnlyDoc());
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> justificationService.set(
				head(f.head()), List.of(keyOf(ROOT)), JustifiedUnknownReason.DISTRIBUTION_PUBLISHES_NO_HASH, null, null,
				f.writer().getUuid(), null, Overwrite.REPLACE));
		assertEquals(releaseItself(keyOf(ROOT), 1), e.getMessage());
		assertEquals(0, count("release_sbom_justification_audit", "release_sbom = ?", f.head()));
	}

	@Test
	void aSweepOverTheReleasesTypeWritesNothing() throws Exception {
		Fix f = fixture(subjectOnlyDoc());
		WriteResult r = justificationService.setBySelector(head(f.head()),
				SupportBulkSelector.validated(SupportBulkSelectorForm.TYPE, "generic", null),
				JustifiedUnknownReason.DISTRIBUTION_PUBLISHES_NO_HASH, null, null, f.writer().getUuid());
		assertEquals(List.of(), r.setKeys());
		assertEquals(0, count("release_sbom_justification_audit", "release_sbom = ?", f.head()));
	}

	@Test
	void aKeyThatIsAlsoAComponentStaysListedAndIsAccepted() throws Exception {
		Fix f = fixture(subjectAlsoComponentDoc());
		HashlessKeys keys = justificationService.hashlessKeys(head(f.head()).head());
		assertTrue(keys.hashless().containsKey(keyOf(ROOT)));
		assertTrue(!keys.subjectKeys().contains(keyOf(ROOT)));
		WriteResult r = justificationService.set(head(f.head()), List.of(keyOf(ROOT)),
				JustifiedUnknownReason.DISTRIBUTION_PUBLISHES_NO_HASH, null, null, f.writer().getUuid(), null,
				Overwrite.REPLACE);
		assertEquals(List.of(keyOf(ROOT)), r.setKeys());
	}

	@Test
	void aReleaseJustificationStoredEarlierIsKeptReadAndClearable() throws Exception {
		Fix f = fixture(subjectAlsoComponentDoc());
		justificationService.set(head(f.head()), List.of(keyOf(ROOT)), JustifiedUnknownReason.DISTRIBUTION_PUBLISHES_NO_HASH,
				null, null, f.writer().getUuid(), null, Overwrite.REPLACE);
		ensure(f.release(), subjectOnlyDoc(), ReleaseSbomWriter.pkg(null));
		HashlessKeys keys = justificationService.hashlessKeys(head(f.head()).head());
		assertEquals(2, keys.version(), "fixture guard: version 2 is the item 1 document");
		assertEquals(List.of(keyOf(ROOT)), List.copyOf(keys.subjectKeys()));

		assertTrue(justificationService.hashCodesFor(f.release(), PROFILE).containsKey(keyOf(ROOT)),
				"the injector still reads the stored justification");
		int before = justificationService.current(head(f.head())).getRevision();
		WriteResult cleared = justificationService.clear(head(f.head()), List.of(keyOf(ROOT)), "gone",
				f.writer().getUuid());
		assertEquals(List.of(keyOf(ROOT)), cleared.setKeys());
		assertTrue(cleared.row().getRevision() > before, "the revision moves");
		assertTrue(!justificationService.hashCodesFor(f.release(), PROFILE).containsKey(keyOf(ROOT)));
	}
}
