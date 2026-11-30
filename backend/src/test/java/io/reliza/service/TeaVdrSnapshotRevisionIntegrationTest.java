/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongOutcome;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;
import io.reliza.service.tea.TeaArtifactSurfaceService.TeaWithdrawnRevision;

/**
 * FDAW-80 rows 6, 7 and 12 (REQ-118, REQ-119, REQ-122): the identity is the published revision's and not the
 * live row's, the system tag cannot be forged through the product in either direction, and the publisher's list
 * is exactly the endpoints' judgement. Rows 1, 4 and 5 are in TeaVdrSnapshotWithdrawnIntegrationTest.
 */
public class TeaVdrSnapshotRevisionIntegrationTest extends TeaVdrSnapshotWithdrawnIntegrationTestBase {

	private static final String D = TeaPublicationService.VDR_SNAPSHOT_SKIP_DETAIL;
	private static final TagRecord SNAPSHOT_TAG = new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "DATE", Removable.NO);

	/** Rows 4 to 7, step 1: a snapshot row published untagged at revision 1, as before the change. */
	private record Published(UUID row, UUID tea, String mediaType, byte[] bytes, String etag) {}

	private Published publishUntagged() throws Exception {
		byte[] bS = fullDoc();
		UUID snap = upload(snapName(), bS);
		attach(snap);
		publish(w.release(), TeaPublishMode.PUBLISH_OR_REPUBLISH);
		TeaPublishedEntry e = entry(snap).orElseThrow();
		assertEquals(1, e.revision());
		Resp first = download(e.teaUuid(), "1", e.mediaType(), null);
		assertEquals(200, first.status(), first.body());
		assertArrayEquals(bS, first.body().getBytes(StandardCharsets.UTF_8));
		return new Published(snap, e.teaUuid(), e.mediaType(), bS, first.header("ETag"));
	}

	private byte[] uploadOverBytes(String n2) {
		return ("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":[],\"note\":\"" + n2 + "\"}")
				.getBytes(StandardCharsets.UTF_8);
	}

	// 6
	@Test
	void theIdentityIsTheRevisionsNotTheLiveRows() throws Exception {
		rel(TeaVisibility.PUBLIC, TeaRawArtifacts.ALL);
		Published p = publishUntagged();
		asSnapshot(p.row());
		String n2 = "fdaw80-upload-" + UUID.randomUUID();
		byte[] b2 = uploadOverBytes(n2);
		replaceWithUpload(p.row(), b2);

		assertTrue(artifactService.getArtifactDataByVersion(p.row(), 1).orElseThrow().getTags().contains(SNAPSHOT_TAG));
		assertTrue(artifactService.getArtifactData(p.row()).orElseThrow().getTags().stream()
				.noneMatch(t -> CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY.equals(t.key())));
		assertEquals(Utils.bytesToHexSha256(p.bytes()),
				retainedSha256(artifactService.getArtifactDataByVersion(p.row(), 1).orElseThrow()).orElseThrow());

		TeaPublishResult r = publish(w.release(), TeaPublishMode.REPUBLISH);
		assertEquals(List.of(new TeaRideAlongOutcome(p.row(), TeaRideAlongStatus.PUBLISHED, null)), own(r, p.row()));
		TeaPublishedEntry e2 = entry(p.row()).orElseThrow();
		assertEquals(2, e2.revision());

		UUID t = p.tea();
		List<Resp> rs = new ArrayList<>();
		rs.add(of("object latest", getBytes(artifactUrl(t, "latest", "", null), null, null)));
		rs.add(object(t, "2", null));
		rs.add(of("download latest", getBytes(artifactUrl(t, "latest", "/download", e2.mediaType()), null, null)));
		rs.add(download(t, "2", e2.mediaType(), null));
		rs.add(object(t, "1", null));
		rs.add(download(t, "1", p.mediaType(), null));
		rs.add(of("conditional 1", getBytes(artifactUrl(t, "1", "/download", p.mediaType()), null,
				Map.of("If-None-Match", p.etag()))));
		assertEquals(List.of(new Labelled("object latest", 200), new Labelled("object 2", 200),
				new Labelled("download latest", 200), new Labelled("download 2", 200), new Labelled("object 1", 410),
				new Labelled("download 1", 410), new Labelled("conditional 1", 410)), statuses(rs));
		assertEquals(2, Utils.OM.readTree(rs.get(0).body()).get("version").asInt());
		for (Resp ok : List.of(rs.get(2), rs.get(3))) {
			assertArrayEquals(b2, ok.body().getBytes(StandardCharsets.UTF_8), ok.label());
			assertTrue(ok.body().contains(n2), ok.label());
			noText(ok.body());
		}
		for (Resp gone : rs.subList(4, 7)) withdrawn(gone, p.bytes());
	}

	// 7
	@Test
	void theTagCannotBeForgedThroughTheProductInEitherDirection() throws Exception {
		rel(TeaVisibility.PUBLIC, TeaRawArtifacts.ALL);
		// (a) stripping
		Published p = publishUntagged();
		asSnapshot(p.row());
		artifactService.updateArtifactTags(p.row(), List.of(), WU);
		assertEquals(List.of(SNAPSHOT_TAG), artifactService.getArtifactData(p.row()).orElseThrow().getTags());
		withdrawn(download(p.tea(), "1", p.mediaType(), null), p.bytes());
		assertEquals(List.of(new TeaRideAlongOutcome(p.row(), TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D)),
				own(publish(w.release(), TeaPublishMode.REPUBLISH), p.row()));

		// (b) overwriting
		RelizaException refused = assertThrows(RelizaException.class, () -> artifactService.updateArtifactTags(p.row(),
				List.of(new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "x")), WU));
		assertEquals("Tag key 'VDR_SNAPSHOT_TYPE' is reserved for system use and cannot be set by users", refused.getMessage());
		assertEquals(List.of(SNAPSHOT_TAG), artifactService.getArtifactData(p.row()).orElseThrow().getTags());
		withdrawn(download(p.tea(), "1", p.mediaType(), null), p.bytes());

		// (c) dressing an upload as a snapshot
		byte[] bU = fullDoc();
		UUID mine = upload(snapName(), bU);
		attach(mine);
		publish(w.release(), TeaPublishMode.REPUBLISH);
		TeaPublishedEntry me = entry(mine).orElseThrow();
		assertEquals(1, me.revision());
		Resp before = download(me.teaUuid(), "1", me.mediaType(), null);
		assertEquals(200, before.status(), before.body());
		assertArrayEquals(bU, before.body().getBytes(StandardCharsets.UTF_8));
		List<TagRecord> dressed = new ArrayList<>();
		for (TagRecord t : artifactService.getArtifactData(mine).orElseThrow().getTags()) {
			dressed.add(new TagRecord(t.key(), t.value()));
		}
		dressed.add(new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "DATE"));
		dressed.add(new TagRecord(CommonVariables.VDR_SNAPSHOT_KEY_TAG_KEY, "lifecycle:ASSEMBLED:" + UUID.randomUUID()));
		artifactService.updateArtifactTags(mine, dressed, WU);
		ArtifactData mineRow = artifactService.getArtifactData(mine).orElseThrow();
		for (String k : List.of(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, CommonVariables.VDR_SNAPSHOT_KEY_TAG_KEY)) {
			assertTrue(mineRow.getTags().stream().anyMatch(t -> k.equals(t.key()) && Removable.YES == t.removable()), k);
		}
		Resp after = download(me.teaUuid(), "1", me.mediaType(), null);
		assertEquals(200, after.status(), after.body());
		assertArrayEquals(bU, after.body().getBytes(StandardCharsets.UTF_8));
		assertEquals(List.of(new TeaRideAlongOutcome(mine, TeaRideAlongStatus.PUBLISHED, null)),
				own(publish(w.release(), TeaPublishMode.REPUBLISH), mine));
	}

	/** Row 12: per entry of every stored version, in order, whether the endpoint answers 410 equals whether wd() names it. */
	private void eq() throws Exception {
		List<TeaWithdrawnRevision> list = wd();
		List<Boolean> a = new ArrayList<>();
		List<Boolean> b = new ArrayList<>();
		for (TeaPublishedCollectionData c : teaPublicationService.preview(w.release()).collections()) {
			for (TeaPublishedEntry e : c.getEntries()) {
				int status = object(e.teaUuid(), String.valueOf(e.revision()), null).status();
				assertTrue(200 == status || 410 == status, e.teaUuid() + "/" + e.revision() + ": " + status);
				a.add(410 == status);
				b.add(list.stream().anyMatch(x -> x.teaUuid().equals(e.teaUuid()) && x.revision() == e.revision()));
			}
		}
		assertEquals(a, b);
		assertTrue(a.contains(true) && a.contains(false), String.valueOf(a));
	}

	// 12
	@Test
	void thePublishersListIsTheEndpointsJudgement() throws Exception {
		rel(TeaVisibility.PUBLIC, TeaRawArtifacts.ALL);
		byte[] bL = ("fdaw80 license " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
		UUID lic = seedFile(org, "fdaw80-" + tag() + "-LICENSE.txt", bL, ArtifactType.LICENSE, LIC_MEDIA_TYPE,
				Set.of(DigestAlgorithm.SHA_256));
		attach(lic);
		// step 1
		Published p = publishUntagged();
		UUID t = p.tea();
		assertEquals(List.of(), wd());
		// step 2
		asSnapshot(p.row());
		assertEquals(List.of(wr(t, 1)), wd());
		eq();
		// step 3
		replaceWithUpload(p.row(), uploadOverBytes("fdaw80-upload-" + UUID.randomUUID()));
		publish(w.release(), TeaPublishMode.REPUBLISH);
		assertEquals(2, entry(p.row()).orElseThrow().revision());
		assertEquals(List.of(wr(t, 1)), wd());
		eq();
		// step 4
		teaPublicationService.hide(w.release(), null, WU);
		assertEquals(List.of(wr(t, 1)), wd());
	}
}
