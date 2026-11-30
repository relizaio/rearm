/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.DownloadLogData;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongOutcome;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;
import io.reliza.service.tea.VdrSnapshotIdentity;

/**
 * FDAW-80 rows 1, 4 and 5 (REQ-117, REQ-118, REQ-120): a stored VDR snapshot is never published, a revision
 * published before the change is withdrawn on every artifact operation after the access decision, and the next
 * publish drops it. Rows 6, 7 and 12 are in TeaVdrSnapshotRevisionIntegrationTest.
 */
public class TeaVdrSnapshotWithdrawnIntegrationTest extends TeaVdrSnapshotWithdrawnIntegrationTestBase {

	private static final String D = TeaPublicationService.VDR_SNAPSHOT_SKIP_DETAIL;

	// 1
	@ParameterizedTest
	@EnumSource(value = TeaRawArtifacts.class, names = { "NON_BOM", "ALL" })
	void aStoredSnapshotIsNotPublishedAndEverythingElseIs(TeaRawArtifacts raw) throws Exception {
		rel(TeaVisibility.PUBLIC, raw);
		byte[] bM = markersDoc();
		byte[] bF = fullDoc();
		byte[] bU = fullDoc();
		byte[] bL = ("fdaw80 license " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
		UUID snapM = asSnapshot(upload(snapName(), bM));
		UUID snapF = asSnapshot(upload(snapName(), bF));
		String mineName = snapName();
		UUID mine = upload(mineName, bU);
		for (String k : List.of("VDR_SNAPSHOT_TYPE", "VDR_SNAPSHOT_VALUE", "VDR_SNAPSHOT_TRIGGER", "VDR_SNAPSHOT_KEY")) {
			assertTrue(VdrSnapshotIdentity.TAG_KEYS.contains(k));
			tagRow(mine, new TagRecord(k, "DATE", Removable.YES));
		}
		String licName = "fdaw80-" + tag() + "-LICENSE.txt";
		UUID lic = seedFile(org, licName, bL, ArtifactType.LICENSE, LIC_MEDIA_TYPE, Set.of(DigestAlgorithm.SHA_256));
		attach(snapM, snapF, mine, lic);

		TeaPublishResult r = publish(w.release(), TeaPublishMode.PUBLISH);

		// (a)
		assertEquals(List.of(new TeaRideAlongOutcome(snapM, TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D),
				new TeaRideAlongOutcome(snapF, TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D),
				new TeaRideAlongOutcome(mine, TeaRideAlongStatus.PUBLISHED, null),
				new TeaRideAlongOutcome(lic, TeaRideAlongStatus.PUBLISHED, null)), own(r, snapM, snapF, mine, lic));
		// (b)
		List<UUID> four = List.of(snapM, snapF, mine, lic);
		assertEquals(List.of(mine, lic), r.collection().getEntries().stream().map(TeaPublishedEntry::artifact)
				.filter(four::contains).toList());
		assertNull(artifactService.getArtifactData(snapM).orElseThrow().getTeaUuid());
		assertNull(artifactService.getArtifactData(snapF).orElseThrow().getTeaUuid());
		assertNotNull(artifactService.getArtifactData(mine).orElseThrow().getTeaUuid());
		// (c)
		HttpResponse<String> c = get(base + "/componentRelease/" + headOf() + "/collection/latest", null);
		assertEquals(200, c.statusCode(), c.body());
		List<String> fourNames = new ArrayList<>();
		for (UUID row : four) fourNames.add(artifactService.getArtifactData(row).orElseThrow().getDisplayIdentifier());
		assertEquals(List.of(mineName, licName), names(c.body()).stream().filter(fourNames::contains).toList());
		noText(c.body());
		// (d) the control of the text checks and of the channel
		TeaPublishedEntry mineEntry = entry(mine).orElseThrow();
		Resp mineDownload = download(mineEntry.teaUuid(), "1", mineEntry.mediaType(), null);
		assertEquals(200, mineDownload.status(), mineDownload.body());
		byte[] mineBody = mineDownload.body().getBytes(StandardCharsets.UTF_8);
		assertArrayEquals(bU, mineBody);
		holdsText(mineBody);
		assertTrue(mineDownload.body().contains(mc));
		TeaPublishedEntry licEntry = entry(lic).orElseThrow();
		HttpResponse<byte[]> licDownload = getBytes(artifactUrl(licEntry.teaUuid(), "1", "/download", licEntry.mediaType()), null, null);
		assertEquals(200, licDownload.statusCode());
		assertArrayEquals(bL, licDownload.body());
		// (e) the snapshot is still stored and still the organisation's
		List<UUID> inventory = stored(w.release()).getArtifacts();
		assertTrue(inventory.contains(snapM) && inventory.contains(snapF), String.valueOf(inventory));
		byte[] internal = sharedArtifactService.downloadRawArtifact(artifactService.getArtifactData(snapF).orElseThrow())
				.block().getBody();
		assertArrayEquals(bF, internal);
		holdsText(internal);
		assertTrue(new String(internal, StandardCharsets.UTF_8).contains(mc));
	}

	// 4
	@Test
	void anAlreadyPublishedSnapshotRevisionIsWithdrawnOnEveryOperationAndTheNextPublishDropsIt() throws Exception {
		rel(TeaVisibility.PUBLIC, TeaRawArtifacts.ALL);
		// step 1: published untagged, as before the change
		String nameS = snapName();
		byte[] bS = fullDoc();
		UUID snap = upload(nameS, bS);
		byte[] bL = ("fdaw80 license " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
		UUID lic = seedFile(org, "fdaw80-" + tag() + "-LICENSE.txt", bL, ArtifactType.LICENSE, LIC_MEDIA_TYPE,
				Set.of(DigestAlgorithm.SHA_256));
		attach(snap, lic);
		publish(w.release(), TeaPublishMode.PUBLISH);
		TeaPublishedEntry e = entry(snap).orElseThrow();
		UUID t = e.teaUuid();
		assertEquals(1, e.revision());
		String c1 = get(base + "/componentRelease/" + headOf() + "/collection/1", null).body();

		// step 2: the positive control, which is also the defect as it stands
		Resp first = download(t, "1", e.mediaType(), null);
		String etag = first.header("ETag");
		List<Resp> before = seven(t, 1, e.mediaType(), etag);
		assertEquals(List.of(new Labelled("object 1", 200), new Labelled("object latest", 200), new Labelled("download 1", 200),
				new Labelled("download latest", 200), new Labelled("head 1", 200), new Labelled("conditional 1", 304),
				new Labelled("signature 1", 404)), statuses(before));
		byte[] body = before.get(2).body().getBytes(StandardCharsets.UTF_8);
		assertArrayEquals(bS, body);
		holdsText(body);
		assertTrue(before.get(2).body().contains(mc));
		assertEquals("public, max-age=86400, immutable", before.get(2).header("Cache-Control"));

		// step 3: the row is now what a trigger snapshot is; its entry was frozen before the gate
		asSnapshot(snap);
		ZonedDateTime since = ZonedDateTime.now();

		// step 4
		List<Resp> after = seven(t, 1, e.mediaType(), etag);
		assertEquals(List.of(new Labelled("object 1", 410), new Labelled("object latest", 410), new Labelled("download 1", 410),
				new Labelled("download latest", 410), new Labelled("head 1", 410), new Labelled("conditional 1", 410),
				new Labelled("signature 1", 410)), statuses(after));
		for (Resp r : after) withdrawn(r, bS);

		// step 5: the per-artifact control
		TeaPublishedEntry licEntry = entry(lic).orElseThrow();
		assertEquals(200, object(licEntry.teaUuid(), "1", null).status());
		Resp licDownload = download(licEntry.teaUuid(), "1", licEntry.mediaType(), null);
		assertEquals(200, licDownload.status());
		assertArrayEquals(bL, licDownload.body().getBytes(StandardCharsets.UTF_8));

		// step 6: no download row for a refusal
		List<DownloadLogData> rows = awaitTeaDownloads(since, 1);
		assertEquals(1, rows.size(), String.valueOf(rows));
		assertEquals(licEntry.teaUuid(), rows.get(0).getDownloadConfig().getTeaArtifactUuid());

		// step 7: the stored version is not rewritten
		assertEquals(c1, get(base + "/componentRelease/" + headOf() + "/collection/1", null).body());
		assertTrue(c1.contains("\"uuid\":\"" + t + "\""), c1);

		// step 8: the next publish drops it
		TeaPublishResult r2 = publish(w.release(), TeaPublishMode.REPUBLISH);
		assertEquals(TeaPublishOutcome.REPUBLISHED, r2.outcome());
		assertEquals(2, r2.collection().getVersion());
		assertEquals(List.of(new TeaRideAlongOutcome(snap, TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D),
				new TeaRideAlongOutcome(lic, TeaRideAlongStatus.PUBLISHED, null)), own(r2, snap, lic));
		List<String> removed = Arrays.stream(r2.collection().getUpdateReasonComment().split("; "))
				.filter(p -> p.startsWith("removed: ")).toList();
		assertEquals(List.of("removed: " + nameS + " (" + t + ")"), removed);
		List<String> latestNames = names(get(base + "/componentRelease/" + headOf() + "/collection/latest", null).body());
		assertTrue(latestNames.contains(artifactService.getArtifactData(lic).orElseThrow().getDisplayIdentifier()), String.valueOf(latestNames));
		assertFalse(latestNames.contains(nameS), String.valueOf(latestNames));
		assertEquals(c1, get(base + "/componentRelease/" + headOf() + "/collection/1", null).body());
		withdrawn(object(t, "1", null), bS);
		withdrawn(download(t, "1", e.mediaType(), null), bS);

		// step 9: a skip is not a change
		assertEquals(TeaPublishOutcome.UNCHANGED, publish(w.release(), TeaPublishMode.REPUBLISH).outcome());
		assertEquals(2, teaPublicationService.getLatestCollection(headOf()).orElseThrow().getVersion());

		// step 10: the gate is not read from the current profile
		saveComponentProfile(w.component(), TeaPublishing.ENABLED, TeaVisibility.PUBLIC, TeaRawArtifacts.NONE);
		withdrawn(download(t, "1", e.mediaType(), null), bS);
	}

	// 5
	@Test
	void authorisationIsUnchangedAndDecidedFirst() throws Exception {
		rel(TeaVisibility.PRIVATE, TeaRawArtifacts.ALL);
		byte[] bS = fullDoc();
		UUID snap = upload(snapName(), bS);
		attach(snap);
		publish(w.release(), TeaPublishMode.PUBLISH);
		TeaPublishedEntry e = entry(snap).orElseThrow();
		UUID t = e.teaUuid();
		String cover = keyToken(true);
		String other = keyToken(false);
		List<String> bearers = Arrays.asList(null, BAD, other, cover);
		List<String> ops = List.of(artifactUrl(t, "1", "", null), artifactUrl(t, "1", "/download", e.mediaType()));

		List<HttpResponse<String>> before = new ArrayList<>();
		for (String op : ops) {
			List<HttpResponse<String>> rs = new ArrayList<>();
			for (String b : bearers) rs.add(get(op, b));
			assertEquals(List.of(401, 401, 404, 200), rs.stream().map(HttpResponse::statusCode).toList(), op);
			assertNoStore401(rs.get(0), false, op + " anonymous");
			assertNoStore401(rs.get(1), true, op + " bad");
			assertObjectUnknown(rs.get(2), op + " other");
			before.addAll(rs);
		}
		byte[] coverBody = before.get(7).body().getBytes(StandardCharsets.UTF_8);
		assertArrayEquals(bS, coverBody);
		holdsText(coverBody);

		asSnapshot(snap);

		for (int i = 0; i < ops.size(); i++) {
			String op = ops.get(i);
			List<HttpResponse<byte[]>> rs = new ArrayList<>();
			for (String b : bearers) rs.add(getBytes(op, b, null));
			assertEquals(List.of(401, 401, 404, 410), rs.stream().map(HttpResponse::statusCode).toList(), op);
			for (int k = 0; k < 3; k++) {
				HttpResponse<String> was = before.get(i * 4 + k);
				HttpResponse<byte[]> now = rs.get(k);
				assertEquals(was.statusCode(), now.statusCode(), op + " caller " + k);
				assertEquals(was.body(), new String(now.body(), StandardCharsets.UTF_8), op + " caller " + k);
				assertEquals(was.headers().firstValue("WWW-Authenticate"), now.headers().firstValue("WWW-Authenticate"),
						op + " caller " + k);
			}
			withdrawn(of((i == 0 ? "object 1" : "download 1") + " cover", rs.get(3)), bS);
		}

		assertObjectUnknown(get(base + "/artifact/" + t + "/2", cover), "an unknown revision");
		assertObjectUnknown(get(base + "/artifact/" + UUID.randomUUID() + "/1", cover), "an unknown id");
		teaPublicationService.hide(w.release(), null, WU);
		for (String op : ops) assertObjectUnknown(get(op, cover), op + " hidden");
	}
}
