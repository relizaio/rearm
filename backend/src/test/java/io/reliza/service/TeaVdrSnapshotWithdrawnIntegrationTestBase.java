/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.model.ApiKey;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongOutcome;
import io.reliza.service.tea.TeaArtifactSurfaceService;
import io.reliza.service.tea.TeaArtifactSurfaceService.TeaWithdrawnReason;
import io.reliza.service.tea.TeaArtifactSurfaceService.TeaWithdrawnRevision;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-80 (ARCHITECTURE r2, section 4, the rig of rows 1, 4 to 7 and 12): one component release under a
 * component profile, VDR rows with planted analyst text, a stand-in for the snapshot action's system tag, and the
 * seven artifact requests with the withdrawn answer they must give.
 */
abstract class TeaVdrSnapshotWithdrawnIntegrationTestBase extends TeaSurfaceArtifactIntegrationTestBase {

	/** The withdrawn body (REQ-118). */
	static final String W = "{\"error\":\"OBJECT_UNKNOWN\",\"message\":\"This artifact revision has been withdrawn by its publisher.\"}";

	@Autowired TeaArtifactSurfaceService teaArtifactSurfaceService;

	/** The planted analyst text of this method: detail, recommendation, workaround, and the full kind's control. */
	String md, mr, mw, mc;
	private final AtomicInteger snapCounter = new AtomicInteger();

	/** The world of one test: the release, its TEA base. */
	World w;
	String base;

	@BeforeEach
	void markers() {
		md = "fdaw80-detail-" + UUID.randomUUID();
		mr = "fdaw80-recommendation-" + UUID.randomUUID();
		mw = "fdaw80-workaround-" + UUID.randomUUID();
		mc = "fdaw80-control-" + UUID.randomUUID();
	}

	// ---------------------------------------------------------------- documents and text checks

	/** What 17a's trigger stores: the three free-text fields and one marker property, a new serial each call. */
	byte[] markersDoc() {
		return ("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"serialNumber\":\"urn:uuid:" + UUID.randomUUID()
				+ "\",\"version\":1,\"vulnerabilities\":[{\"id\":\"CVE-2026-0080\",\"properties\":[{\"name\":"
				+ "\"reliza:assessment:knownExploited\",\"value\":\"true\"}],\"analysis\":{\"state\":\"exploitable\",\"detail\":\""
				+ md + "\",\"response\":[\"update\"]},\"recommendation\":\"" + mr + "\",\"workaround\":\"" + mw + "\"}]}")
				.getBytes(StandardCharsets.UTF_8);
	}

	/** The full kind: the typed assessment properties and the risk level line in the detail. */
	byte[] fullDoc() {
		return ("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"serialNumber\":\"urn:uuid:" + UUID.randomUUID()
				+ "\",\"version\":1,\"vulnerabilities\":[{\"id\":\"CVE-2026-0080\",\"properties\":[{\"name\":"
				+ "\"reliza:assessment:riskLevel\",\"value\":\"MEDIUM\"},{\"name\":\"reliza:assessment:control\",\"value\":"
				+ "\"COMPENSATING: " + mc + "\"}],\"analysis\":{\"state\":\"exploitable\",\"detail\":\"" + md
				+ "\\n\\nRisk level: Medium\",\"response\":[\"update\"]},\"recommendation\":\"" + mr + "\",\"workaround\":\""
				+ mw + "\"}]}").getBytes(StandardCharsets.UTF_8);
	}

	void holdsText(byte[] bytes) {
		String s = new String(bytes, StandardCharsets.UTF_8);
		assertTrue(s.contains(md), "the detail");
		assertTrue(s.contains(mr), "the recommendation");
		assertTrue(s.contains(mw), "the workaround");
	}

	void noText(String s) {
		assertFalse(s.contains(md), "no detail: " + s);
		assertFalse(s.contains(mr), "no recommendation: " + s);
		assertFalse(s.contains(mw), "no workaround: " + s);
		assertFalse(s.contains(mc), "no control: " + s);
	}

	// ---------------------------------------------------------------- rows

	UUID upload(String name, byte[] bytes) throws Exception {
		return seedFile(org, name, bytes, ArtifactType.VDR, "application/json", Set.of(DigestAlgorithm.SHA_256));
	}

	/** Adds {@code tag} to the row's tags and saves it in place, with no version change. */
	void tagRow(UUID row, TagRecord tag) throws Exception {
		Artifact a = sharedArtifactService.getArtifact(row).orElseThrow();
		ArtifactData ad = ArtifactData.dataFromRecord(a);
		List<TagRecord> tags = new ArrayList<>(null == ad.getTags() ? List.of() : ad.getTags());
		tags.add(tag);
		ad.setTags(tags);
		sharedArtifactService.saveArtifact(a, ad, WU);
	}

	/** Stands in for the snapshot action, whose tags ReleaseTriggerVdrSnapshotIdentityTest pins. */
	UUID asSnapshot(UUID row) throws Exception {
		tagRow(row, new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "DATE", Removable.NO));
		return row;
	}

	String snapName() {
		return w.release() + "-vdr-snapshot-date-" + snapCounter.incrementAndGet() + ".json";
	}

	void attach(UUID... rows) throws Exception {
		for (UUID row : rows) releaseService.addArtifact(row, w.release(), WU);
	}

	/** Version 2 of the row as an upload over it leaves it: the download tags of a new file, no snapshot tag, bytes b2. */
	void replaceWithUpload(UUID row, byte[] b2) throws Exception {
		Artifact a = sharedArtifactService.getArtifact(row).orElseThrow();
		ArtifactData ad = ArtifactData.dataFromRecord(a);
		String name = "fdaw80-upload-" + tag() + ".json";
		ad.setVersion("2");
		ad.setTags(new ArrayList<>(List.of(new TagRecord(CommonVariables.DOWNLOADABLE_ARTIFACT, "true", Removable.YES),
				new TagRecord(CommonVariables.TAG_FIELD, name, Removable.YES),
				new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, "application/json", Removable.YES),
				new TagRecord(CommonVariables.FILE_NAME_FIELD, name, Removable.YES))));
		String sha = Utils.bytesToHexSha256(b2);
		ad.setDigestRecords(new LinkedHashSet<>(List.of(
				new DigestRecord(DigestAlgorithm.SHA_256, sha, DigestScope.ORIGINAL_FILE),
				new DigestRecord(DigestAlgorithm.SHA_256, sha, DigestScope.OCI_STORAGE))));
		retained.put(sha, b2);
		sharedArtifactService.saveArtifact(a, ad, WU);
	}

	// ---------------------------------------------------------------- the fixture

	void rel(TeaVisibility visibility, TeaRawArtifacts raw) throws Exception {
		saveOrgProfile(TeaVisibility.PRIVATE, raw, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		w = componentReleaseWithPurl(org, "pkg:generic/fdaw80-" + tag() + "@1.0.0", List.of());
		saveComponentProfile(w.component(), TeaPublishing.ENABLED, visibility, raw);
		base = root() + "/tea/" + getOrganizationService.getOrganizationData(org.getUuid()).orElseThrow().getTeaUuid()
				+ "/v1.0.0";
	}

	/** An EXTERNAL key granted TEA_READ on the world's component, or with no grant. */
	String keyToken(boolean covering) throws Exception {
		ApiKey key = externalApiKeyService.create(org.getUuid(), (covering ? "cover-" : "other-") + tag(), null, WU);
		if (covering) {
			externalApiKeyService.setGrants(key.getUuid(), List.of(new PermissionDto(org.getUuid(), PermissionScope.COMPONENT,
					w.component(), PermissionType.READ_ONLY, Set.of(PermissionFunction.TEA_READ), List.of())), WU);
		}
		return token(key);
	}

	// ---------------------------------------------------------------- reads

	UUID headOf() {
		return teaPublicationService.getPublicationOfRelease(w.release()).orElseThrow().getUuid();
	}

	Optional<TeaPublishedEntry> entry(UUID row) {
		return teaPublicationService.getLatestCollection(headOf()).orElseThrow().getEntries().stream()
				.filter(e -> row.equals(e.artifact())).findFirst();
	}

	static List<TeaRideAlongOutcome> own(TeaPublishResult r, UUID... rows) {
		List<UUID> wanted = List.of(rows);
		return r.artifacts().stream().filter(o -> wanted.contains(o.artifact())).toList();
	}

	static List<String> names(String json) {
		List<String> names = new ArrayList<>();
		for (JsonNode a : Utils.OM.readTree(json).get("artifacts")) names.add(a.get("name").asString());
		return names;
	}

	List<TeaWithdrawnRevision> wd() {
		return teaArtifactSurfaceService.withdrawnOf(teaPublicationService.preview(w.release()).collections());
	}

	static TeaWithdrawnRevision wr(UUID tea, int revision) {
		return new TeaWithdrawnRevision(tea, revision, TeaWithdrawnReason.VDR_SNAPSHOT);
	}

	// ---------------------------------------------------------------- the seven requests

	/** One answer, its body read as UTF-8. */
	record Resp(String label, int status, String body, HttpHeaders headers) {
		String header(String name) {
			return headers.firstValue(name).orElse(null);
		}
	}

	record Labelled(String label, int status) {}

	static Resp of(String label, HttpResponse<byte[]> r) {
		return new Resp(label, r.statusCode(), new String(r.body(), StandardCharsets.UTF_8), r.headers());
	}

	String artifactUrl(UUID tea, String revision, String suffix, String mediaType) {
		return base + "/artifact/" + tea + "/" + revision + suffix + ("".equals(suffix) ? "" : "?mediaType=" + enc(mediaType));
	}

	Resp object(UUID tea, String revision, String bearer) throws Exception {
		return of("object " + revision, getBytes(artifactUrl(tea, revision, "", null), bearer, null));
	}

	Resp download(UUID tea, String revision, String mediaType, String bearer) throws Exception {
		return of("download " + revision, getBytes(artifactUrl(tea, revision, "/download", mediaType), bearer, null));
	}

	/** The seven artifact requests of revision {@code n}, anonymous, in the design's order. */
	List<Resp> seven(UUID tea, int n, String mediaType, String etag) throws Exception {
		String rev = String.valueOf(n);
		List<Resp> out = new ArrayList<>();
		out.add(object(tea, rev, null));
		out.add(of("object latest", getBytes(artifactUrl(tea, "latest", "", null), null, null)));
		out.add(download(tea, rev, mediaType, null));
		out.add(of("download latest", getBytes(artifactUrl(tea, "latest", "/download", mediaType), null, null)));
		out.add(of("head " + rev, head(artifactUrl(tea, rev, "/download", mediaType), null, null)));
		out.add(of("conditional " + rev, getBytes(artifactUrl(tea, rev, "/download", mediaType), null,
				Map.of("If-None-Match", etag))));
		out.add(of("signature " + rev, getBytes(artifactUrl(tea, rev, "/signature/download", mediaType), null, null)));
		return out;
	}

	static List<Labelled> statuses(List<Resp> rs) {
		return rs.stream().map(r -> new Labelled(r.label(), r.status())).toList();
	}

	/** The withdrawn answer (REQ-118): 410, the fixed body, no-store, no validator, no location, no text, no digest. */
	void withdrawn(Resp r, byte[] b) {
		String what = r.label();
		assertEquals(410, r.status(), what + ": " + r.body());
		assertEquals(what.startsWith("head") ? "" : W, r.body(), what);
		if (!what.startsWith("head")) assertEquals("application/json", r.header("Content-Type"), what);
		assertEquals("no-store", r.header("Cache-Control"), what);
		for (String h : List.of("ETag", "Repr-Digest", "Content-Location", "Content-Disposition", "Location")) {
			assertNull(r.header(h), what + ": no " + h);
		}
		String all = r.body() + r.headers().map().toString();
		noText(all);
		assertFalse(all.contains(Utils.bytesToHexSha256(b)), what + ": no digest of the withdrawn bytes");
	}
}
