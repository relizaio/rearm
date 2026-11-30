/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseVexRef;
import io.reliza.model.ReleaseVexVersionData;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaPublication;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublicationData.TeaVexArtifact;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.tea.TeaArtifactType;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.service.ReleaseVexService.EnsureOutcome;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentKind;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentOutcome;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentStatus;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * FDAW-34 row 3: the VEX step of {@code publishCore} on the hand-built rig, with the identity service
 * answering the outcome each case needs. Every line is read from the result the real publish returns, so
 * the path through {@code commitPublication}, {@code Act.withDocuments} and the result is what is tested.
 */
class TeaPublicationVexTest extends TeaPublicationServiceTestBase {

	private static final UUID VEX_SERIAL = UUID.randomUUID();

	private static final ZonedDateTime VERSION_ONE_DATE = ZonedDateTime.parse("2026-11-01T10:00:00Z");

	private static final String DD = TeaPublicationService.DOCUMENT_FAULT_DETAIL;

	private ReleaseVexService vex;
	private UUID vexRow;
	/** The recorded versions of the serial, by version. */
	private final Map<Integer, ReleaseVexVersionData> versionRows = new HashMap<>();

	@BeforeEach
	void wireVex() {
		vex = mock(ReleaseVexService.class);
		ReflectionTestUtils.setField(service, "releaseVexService", vex);
		vexRow = artifact(ArtifactType.VEX, "pump-default-tea-vex.cdx.json", "1", StoredIn.REARM, false, null);
		artifacts.get(vexRow).getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "CD44", DigestScope.ORIGINAL_FILE));
		when(vex.versionOf(eq(VEX_SERIAL), anyInt())).thenAnswer(inv -> Optional.ofNullable(versionRows.get(inv.<Integer>getArgument(1))));
	}

	private void recordVersion(int version) {
		ReleaseVexVersionData v = new ReleaseVexVersionData();
		v.setUuid(VEX_SERIAL);
		v.setVersion(version);
		v.setArtifact(vexRow);
		v.setSha256("cd44");
		v.setCreatedDate(VERSION_ONE_DATE.plusDays(version - 1));
		versionRows.put(version, v);
	}

	/** The identity answers version {@code version} of the row, created or reused, for whatever pin it is given. */
	private void vexAnswers(int version, boolean created) throws RelizaException {
		when(vex.ensureVersion(any(ReleaseData.class), anyString(), any(ReleaseSbomRef.class), any(UUID.class), any(), any()))
				.thenAnswer(inv -> {
					ReleaseSbomRef pin = inv.getArgument(2);
					artifacts.get(vexRow).setVersion(String.valueOf(version));
					recordVersion(version);
					return new EnsureOutcome(new ReleaseVexRef(VEX_SERIAL, version, "cd44", vexRow, pin.serial(), pin.version()),
							created);
				});
	}

	private void vexSkips(String detail) throws RelizaException {
		when(vex.ensureVersion(any(ReleaseData.class), anyString(), any(ReleaseSbomRef.class), any(UUID.class), any(), any()))
				.thenThrow(new RelizaException(detail));
	}

	private static TeaGeneratedDocumentOutcome vexLine(TeaGeneratedDocumentStatus status, String detail) {
		return new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.VEX, "default", status, detail);
	}

	private static TeaPublishedEntry vexEntryOf(TeaPublishResult r) {
		return r.collection().getEntries().stream().filter(e -> TeaArtifactType.VULNERABILITIES == e.teaType()).findFirst()
				.orElseThrow();
	}

	@Test
	void theEntryFollowsTheAggregatesAndPrecedesTheRideAlongs() throws Exception {
		vexAnswers(1, true);
		profile.setRawArtifacts(TeaRawArtifacts.ALL);
		artifacts.get(inventoryBom).getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "AA11", DigestScope.ORIGINAL_FILE));
		artifacts.get(inventoryBom).getTags().add(new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, "application/json", Removable.NO));

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		List<TeaArtifactType> order = r.collection().getEntries().stream().map(TeaPublishedEntry::teaType).toList();
		assertEquals(TeaArtifactType.BOM, order.get(0));
		assertEquals(TeaArtifactType.VULNERABILITIES, order.get(1));
		assertTrue(order.size() > 2, order.toString());
		assertEquals(TeaArtifactOrigin.REAL, r.collection().getEntries().get(2).origin());
	}

	@Test
	void theEntryCarriesTheVersionTheFileDigestAndTheProfile() throws Exception {
		vexAnswers(1, true);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		TeaPublishedEntry e = vexEntryOf(r);
		assertEquals(1, e.revision());
		assertEquals("cd44", e.checksums().get(0).algValue());
		assertEquals("default", e.sbomProfileName());
		assertEquals("default VEX", e.name());
		assertEquals(TeaArtifactOrigin.SYNTHETIC, e.origin());
		assertEquals(vexRow, e.artifact());
		assertEquals("default VEX", e.frozen().name());
		assertEquals(TeaArtifactType.VULNERABILITIES, e.frozen().type());
		ReleaseSbomRef pin = sbomPin(r);
		assertEquals(List.of(new TeaVexArtifact("default", vexRow, VEX_SERIAL, 1, pin.serial(), pin.version())),
				head().getVexArtifacts());
		assertEquals(r.publication().getVexArtifacts(), head().getVexArtifacts());
		assertTrue(ReleaseData.dataFromRecord(releaseRows.get(release.getUuid())).getSyntheticArtifacts().contains(vexRow));
	}

	private ReleaseSbomRef sbomPin(TeaPublishResult r) {
		var a = r.publication().getAggregateArtifacts().getFirst();
		return new ReleaseSbomRef(a.serial(), a.version(), null, a.artifact());
	}

	@Test
	void aPublishedThenAnIdenticalRepublishReportsPublishedThenUnchanged() throws Exception {
		vexAnswers(1, true);
		TeaPublishResult first = publish(TeaPublishMode.PUBLISH);
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.PUBLISHED, null)), first.documents());
		int versions = collectionRows.size();

		vexAnswers(1, false);
		TeaPublishResult second = publish(TeaPublishMode.REPUBLISH);

		assertEquals(TeaPublishOutcome.UNCHANGED, second.outcome());
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.UNCHANGED, null)), second.documents());
		assertEquals(versions, collectionRows.size());
	}

	@Test
	void aBumpedVexAloneIsVexUpdatedInANewVersion() throws Exception {
		vexAnswers(1, true);
		publish(TeaPublishMode.PUBLISH);
		vexAnswers(2, true);

		TeaPublishResult r = publish(TeaPublishMode.REPUBLISH);

		assertEquals(TeaPublishOutcome.REPUBLISHED, r.outcome());
		assertEquals(TeaCollectionUpdateReasonType.VEX_UPDATED, r.collection().getUpdateReasonType());
		assertEquals("VEX default revised: revision 1 -> 2", r.collection().getUpdateReasonComment());
		assertEquals(2, vexEntryOf(r).revision());
		assertEquals(2, head().getVexArtifacts().getFirst().version());
	}

	@Test
	void aHeadStoredWithoutTheKeyDriftsOnce() throws Exception {
		vexAnswers(1, true);
		publish(TeaPublishMode.PUBLISH);
		vexAnswers(1, false);
		TeaPublication stored = heads.values().iterator().next();
		stored.getRecordData().remove("vexArtifacts");
		assertTrue(head().getVexArtifacts().isEmpty());
		int versions = collectionRows.size();
		clearInvocations(publications);

		TeaPublishResult drifted = publish(TeaPublishMode.REPUBLISH);

		assertEquals(TeaPublishOutcome.UNCHANGED, drifted.outcome());
		verify(publications, times(1)).save(any(TeaPublication.class));
		assertEquals(versions, collectionRows.size());
		assertEquals(1, head().getVexArtifacts().size());

		clearInvocations(publications);
		publish(TeaPublishMode.REPUBLISH);
		verify(publications, never()).save(any(TeaPublication.class));
	}

	@Test
	void aSkipWithNoPinPublishesTheSbomAloneAndSaysSo() throws Exception {
		vexSkips("the scan is pending");
		captureServiceWarnings();

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(TeaArtifactType.BOM), r.collection().getEntries().stream().map(TeaPublishedEntry::teaType).toList());
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.SKIPPED, "the scan is pending")), r.documents());
		assertTrue(head().getVexArtifacts().isEmpty());
		assertTrue(capturedWarnings().stream().anyMatch(l -> l.contains("VEX for profile default not generated: the scan is pending")),
				capturedWarnings().toString());
	}

	@Test
	void aSkipOutcomeIsTreatedAsAThrownOne() throws Exception {
		when(vex.ensureVersion(any(ReleaseData.class), anyString(), any(ReleaseSbomRef.class), any(UUID.class), any(), any()))
				.thenReturn(EnsureOutcome.skip("no metrics"));
		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.SKIPPED, "no metrics")), r.documents());
	}

	@Test
	void aRuntimeFailureNeverRefusesThePublish() throws Exception {
		when(vex.ensureVersion(any(ReleaseData.class), anyString(), any(ReleaseSbomRef.class), any(UUID.class), any(), any()))
				.thenThrow(new IllegalStateException("no database"));
		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);
		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(TeaGeneratedDocumentStatus.SKIPPED, r.documents().getFirst().status());
	}

	// ---------------------------------------------------------------- FDAW-72 row 7: site V2, a fault is not served

	private void vexFails(Exception f) throws RelizaException {
		when(vex.ensureVersion(any(ReleaseData.class), anyString(), any(ReleaseSbomRef.class), any(UUID.class), any(), any()))
				.thenThrow(f);
	}

	private static List<String> levelsAndMessages(List<LogEvent> events) {
		return events.stream().map(e -> e.getLevel() + " " + e.getMessage().getFormattedMessage()).toList();
	}

	@Test
	void aFaultInTheVexStepServesTheConstantAndIsLoggedOnceAtError() throws Exception {
		String mf = FaultLogCapture.marker();
		IllegalStateException f = new IllegalStateException(mf);
		vexFails(f);
		TeaPublishResult r;
		List<LogEvent> hits;
		List<LogEvent> constant;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class, ReleaseVexService.class)) {
			r = publish(TeaPublishMode.PUBLISH);
			hits = capture.hits(mf);
			constant = capture.hits(DD);
		}
		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.SKIPPED, DD)), r.documents());
		String served = FaultLogCapture.served(r);
		assertFalse(served.contains(mf), served);
		assertTrue(served.contains(DD), served);
		assertEquals(1, hits.size(), levelsAndMessages(hits).toString());
		assertEquals(Level.ERROR, hits.get(0).getLevel());
		assertSame(f, hits.get(0).getThrown());
		String message = hits.get(0).getMessage().getFormattedMessage();
		assertTrue(message.contains(release.getUuid().toString()), message);
		assertFalse(message.contains(mf), message);
		assertEquals(List.of("WARN TEA publication of release " + component.getName() + " 1.2.3 (" + release.getUuid()
				+ "): VEX for profile default not generated: " + DD), levelsAndMessages(constant));
	}

	@Test
	void aBusinessReasonInTheVexStepIsServedAndLoggedOnceAtWarn() throws Exception {
		String mg = FaultLogCapture.marker();
		vexSkips("business " + mg);
		TeaPublishResult r;
		List<LogEvent> hits;
		List<LogEvent> events;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class, ReleaseVexService.class)) {
			r = publish(TeaPublishMode.PUBLISH);
			hits = capture.hits(mg);
			events = capture.events();
		}
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.SKIPPED, "business " + mg)), r.documents());
		assertFalse(FaultLogCapture.served(r).contains(DD));
		assertEquals(1, hits.size(), levelsAndMessages(hits).toString());
		assertEquals(Level.WARN, hits.get(0).getLevel());
		assertNull(hits.get(0).getThrown());
		assertTrue(events.stream().noneMatch(e -> Level.ERROR == e.getLevel()), levelsAndMessages(events).toString());
	}

	@Test
	void aFaultInTheVexStepOnAPinnedHeadKeepsTheEntryAndServesTheConstant() throws Exception {
		vexAnswers(1, true);
		TeaPublishResult first = publish(TeaPublishMode.PUBLISH);
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.PUBLISHED, null)), first.documents());
		reset(vex);
		when(vex.versionOf(eq(VEX_SERIAL), anyInt())).thenAnswer(inv -> Optional.ofNullable(versionRows.get(inv.<Integer>getArgument(1))));
		String mf = FaultLogCapture.marker();
		vexFails(new RuntimeException(mf));

		TeaPublishResult r = publish(TeaPublishMode.REPUBLISH);

		assertEquals(TeaPublishOutcome.UNCHANGED, r.outcome());
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.KEPT, DD)), r.documents());
		assertEquals(vexEntryOf(first), vexEntryOf(r));
		assertFalse(FaultLogCapture.served(r).contains(mf));
	}

	@Test
	void aBusinessExceptionWithABlankMessageIsAFault() throws Exception {
		RelizaException blank = new RelizaException(" ");
		vexFails(blank);
		TeaPublishResult r;
		List<LogEvent> thrown;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class, ReleaseVexService.class)) {
			r = publish(TeaPublishMode.PUBLISH);
			thrown = capture.events().stream().filter(e -> null != e.getThrown()).toList();
		}
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.SKIPPED, DD)), r.documents());
		assertEquals(1, thrown.size(), levelsAndMessages(thrown).toString());
		assertEquals(Level.ERROR, thrown.get(0).getLevel());
		assertSame(blank, thrown.get(0).getThrown());
	}

	@Test
	void theVexStepFaultLineWritesAHostileNameSafely() throws Exception {
		component.setName(FaultLogCapture.HOSTILE);
		String mf = FaultLogCapture.marker();
		vexFails(new IllegalStateException(mf));
		List<LogEvent> hits;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class, ReleaseVexService.class)) {
			publish(TeaPublishMode.PUBLISH);
			hits = capture.hits(mf);
		}
		assertEquals(1, hits.size(), levelsAndMessages(hits).toString());
		assertEquals("TEA publication of release " + FaultLogCapture.SAFE + " 1.2.3 (" + release.getUuid()
				+ "): the VEX step of profile default failed", hits.get(0).getMessage().getFormattedMessage());
	}

	@Test
	void aSkipOnAPinnedHeadKeepsTheEntryAndChangesNothing() throws Exception {
		vexAnswers(1, true);
		publish(TeaPublishMode.PUBLISH);
		vexAnswers(2, true);
		TeaPublishResult second = publish(TeaPublishMode.REPUBLISH);
		TeaPublishedEntry before = vexEntryOf(second);
		List<TeaVexArtifact> pinned = new ArrayList<>(head().getVexArtifacts());
		assertEquals(2, pinned.getFirst().version());
		int versions = collectionRows.size();
		vexSkips("the scan is pending");
		clearInvocations(synthetic);

		TeaPublishResult r = publish(TeaPublishMode.REPUBLISH);

		assertEquals(TeaPublishOutcome.UNCHANGED, r.outcome());
		assertEquals(versions, collectionRows.size());
		assertEquals(before, vexEntryOf(r));
		assertEquals(2, vexEntryOf(r).revision());
		assertEquals(List.of(vexLine(TeaGeneratedDocumentStatus.KEPT, "the scan is pending")), r.documents());
		assertEquals(pinned, head().getVexArtifacts());
		// the commit stages the pin again and the bind finds it bound: no second bind, no release event
		verify(synthetic).stageBind(any(ReleaseData.class), eq(vexRow), any());
		assertEquals(1, ReleaseData.dataFromRecord(releaseRows.get(release.getUuid())).getSyntheticArtifacts().stream()
				.filter(vexRow::equals).count());
	}

	/** The row one ahead of the pin, as a failed attempt leaves it: its digest and date name an upload never recorded. */
	@Test
	void aKeptEntryStatesThePinnedVersionNotTheRowAheadOfIt() throws Exception {
		vexAnswers(1, true);
		publish(TeaPublishMode.PUBLISH);
		vexSkips("the scan is pending");
		ArtifactData ahead = artifacts.get(vexRow);
		ahead.setVersion("2");
		ahead.getDigestRecords().clear();
		ahead.getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "EE55", DigestScope.ORIGINAL_FILE));

		TeaPublishResult r = publish(TeaPublishMode.REPUBLISH);

		assertEquals(TeaPublishOutcome.UNCHANGED, r.outcome());
		assertEquals(TeaGeneratedDocumentStatus.KEPT, r.documents().getFirst().status());
		TeaPublishedEntry e = vexEntryOf(r);
		assertEquals(1, e.revision());
		assertEquals("cd44", e.checksums().get(0).algValue());
		assertEquals(VERSION_ONE_DATE.toInstant().toString(), e.frozen().createdDate());
	}

	@Test
	void anEntryIsDatedByItsVersionRow() throws Exception {
		vexAnswers(1, true);
		artifacts.get(vexRow).setVersion("1");
		assertEquals(VERSION_ONE_DATE.toInstant().toString(), vexEntryOf(publish(TeaPublishMode.PUBLISH)).frozen().createdDate());
	}

	/** The refusal of 3.16: the act stops before the commit, and everything published stays as it was. */
	private void assertTheKeptPinRefusesTheAct() throws Exception {
		TeaPublicationData before = head();
		int versions = collectionRows.size();
		TeaPublicationService proxy = spy(service);
		ReflectionTestUtils.setField(service, "self", proxy);

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class, () -> publish(TeaPublishMode.REPUBLISH));

		assertEquals(TeaPublishRefusal.GENERATION_FAILED, e.reason());
		assertEquals("Release pump " + release.getVersion() + " (" + release.getUuid() + "): the TEA VEX kept for profile default (artifact " + vexRow
				+ ", version 1) cannot be read back", e.getMessage());
		verify(proxy, never()).commitPublication(any(), any(), any());
		assertEquals(versions, collectionRows.size());
		assertEquals(before.getVexArtifacts(), head().getVexArtifacts());
		assertEquals(before.getLatestVersion(), head().getLatestVersion());
		verify(artifactService, never()).archiveArtifact(eq(vexRow), any());
	}

	private void aPublishedVexWhoseNextGenerationFails() throws Exception {
		vexAnswers(1, true);
		publish(TeaPublishMode.PUBLISH);
		vexSkips("the scan is pending");
	}

	@Test
	void aKeptPinWhoseRowIsGoneRefusesTheAct() throws Exception {
		aPublishedVexWhoseNextGenerationFails();
		versionRows.clear();
		assertTheKeptPinRefusesTheAct();
	}

	@Test
	void aKeptPinWhoseArtifactRowIsGoneRefusesTheAct() throws Exception {
		aPublishedVexWhoseNextGenerationFails();
		artifacts.remove(vexRow);
		assertTheKeptPinRefusesTheAct();
	}

	@Test
	void aKeptPinWhoseArtifactReadThrowsRefusesTheActWithNoExceptionText() throws Exception {
		aPublishedVexWhoseNextGenerationFails();
		when(artifactService.getArtifactData(vexRow)).thenThrow(new IllegalStateException("jdbc:postgresql://db.internal"));
		assertTheKeptPinRefusesTheAct();
	}

	@Test
	void withNoServiceThereIsNoStepAtAll() throws Exception {
		ReflectionTestUtils.setField(service, "releaseVexService", null);
		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);
		assertTrue(r.documents().isEmpty());
		assertEquals(1, r.collection().getEntries().size());
		TeaPublicationData h = head();
		assertTrue(h.getVexArtifacts().isEmpty());
		assertFalse(h.getAggregateArtifacts().isEmpty());
	}
}
