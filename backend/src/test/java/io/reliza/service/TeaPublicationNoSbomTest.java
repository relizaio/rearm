/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.MergedSbomUnavailableException.ChildBomOutcome;
import io.reliza.exceptions.MergedSbomUnavailableException.ChildBomStatus;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Link;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SbomProfileData.SbomDependencyDepth;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaTei;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * Task TPF-257 (design 3.2, 3.7, 3.8; tests T-870 to T-875): a direct publish of a release without an SBOM. The
 * default and REFUSE keep today's refusal with nothing written; PUBLISH_WITHOUT_AGGREGATE leaves exactly the names
 * whose merge found no SBOM out of the act, refuses every other merge failure as before, and says so in the result
 * and the collection comment.
 */
class TeaPublicationNoSbomTest extends TeaPublicationServiceTestBase {

	private static final String NO_SBOM_PART = "no aggregate SBOM for default: the release has no SBOM";

	private MergedSbomUnavailableException noSbom() {
		return MergedSbomUnavailableException.noSbomArtifacts(release, component,
				new RebomOptions(null, false, false, null), List.of(), List.of());
	}

	private void mergeFindsNoSbom() throws Exception {
		when(releaseService.generateMergedBomForPublication(any(), any(), any())).thenThrow(noSbom());
	}

	private TeaPublishResult publish(TeaPublishMode mode, TeaNoSbomPolicy policy) throws RelizaException {
		return service.publish(new TeaPublishRequest(release.getUuid(), mode, null, WU, TeaActLane.INTERACTIVE, null,
				policy));
	}

	private TeaPublishedCollectionData latest() {
		return service.getLatestCollection(head().getUuid()).orElseThrow();
	}

	/** {@code default} and {@code top} (top-level only, so the mocked merge can tell the two requests apart). */
	private void names(String... names) {
		profiles(profile, names);
		for (String n : names) {
			if (SbomProfileData.DEFAULT_NAME.equals(n)) continue;
			SbomProfileData r = recipe(component.getUuid(), n);
			if ("top".equals(n)) r.setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
		}
	}

	private static PublicationMergeRequest topRequest() {
		return argThat((PublicationMergeRequest m) -> null != m && m.tldOnly());
	}

	private static PublicationMergeRequest defaultRequest() {
		return argThat((PublicationMergeRequest m) -> null != m && !m.tldOnly());
	}

	// ---------------------------------------------------------------- T-870

	@Test
	void aComponentReleaseWithoutAnSbomIsPublishedWithAnEmptyFirstVersionUnderThePolicy() throws Exception {
		mergeFindsNoSbom();
		profile.setTei(TeaTei.UUID);
		profile.setTeiDomain("tea.example.com");

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), r.withoutAggregate());
		assertEquals(1, collectionRows.size(), collectionRows.keySet().toString());
		TeaPublishedCollectionData v1 = latest();
		assertEquals(1, v1.getVersion());
		assertEquals(TeaCollectionUpdateReasonType.INITIAL_RELEASE, v1.getUpdateReasonType());
		assertTrue(v1.getEntries().isEmpty(), v1.getEntries().toString());
		assertEquals("initial publication: 0 artifacts; " + NO_SBOM_PART, v1.getUpdateReasonComment());
		verify(synthetic, never()).upload(any(), any(), any(), any(), any());
		assertTrue(head().getAggregateArtifacts().isEmpty(), head().getAggregateArtifacts().toString());
		String tei = "tei://tea.example.com/uuid/" + head().getUuid();
		assertEquals(tei, head().getTei());
		assertTrue(ReleaseData.dataFromRecord(releaseRows.get(release.getUuid())).getIdentifiers().stream()
				.anyMatch(i -> RearmIdentifierType.TEI == i.getIdType() && tei.equals(i.getIdValue())),
				"the TEI is stamped on the release as for a release with an aggregate");
		assertTrue(ReleaseData.dataFromRecord(releaseRows.get(release.getUuid())).getSyntheticArtifacts().isEmpty());
	}

	// ---------------------------------------------------------------- T-871

	/** The three ways a request says nothing about a missing SBOM: the four-argument form, REFUSE, a null policy. */
	enum Unconfirmed { FOUR_ARGUMENTS, REFUSE, NULL_POLICY }

	@ParameterizedTest
	@EnumSource(Unconfirmed.class)
	void withoutThePolicyTheReleaseIsRefusedWithTheMergeMessageAndNothingWritten(Unconfirmed how) throws Exception {
		MergedSbomUnavailableException cause = noSbom();
		when(releaseService.generateMergedBomForPublication(any(), any(), any())).thenThrow(cause);
		TeaPublishRequest request = switch (how) {
			case FOUR_ARGUMENTS -> new TeaPublishRequest(release.getUuid(), TeaPublishMode.PUBLISH, null, WU);
			case REFUSE -> new TeaPublishRequest(release.getUuid(), TeaPublishMode.PUBLISH, null, WU,
					TeaActLane.INTERACTIVE, null, TeaNoSbomPolicy.REFUSE);
			case NULL_POLICY -> new TeaPublishRequest(release.getUuid(), TeaPublishMode.PUBLISH, null, WU,
					TeaActLane.INTERACTIVE, null, null);
		};
		assertEquals(TeaNoSbomPolicy.REFUSE, request.noSbom());

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class, () -> service.publish(request));

		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, e.reason());
		assertEquals(cause.getMessage(), e.getMessage());
		assertNothingWritten();
	}

	// ---------------------------------------------------------------- T-872

	@Test
	void underThePolicyAChildMergeFailureStillRefusesTheActWithItsChildren() throws Exception {
		List<ChildBomOutcome> children = List.of(new ChildBomOutcome(UUID.randomUUID(), "c", "1",
				ChildBomStatus.FAILED, null, "boom"));
		when(releaseService.generateMergedBomForPublication(any(), any(), any()))
				.thenThrow(MergedSbomUnavailableException.childMergeFailed(release, component, children));

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));

		assertEquals(TeaPublishRefusal.CHILD_MERGE_FAILED, e.reason());
		assertEquals(children, e.children());
		assertNothingWritten();
	}

	@Test
	void underThePolicyAnyOtherGenerationFailureStillRefusesTheAct() throws Exception {
		when(releaseService.generateMergedBomForPublication(any(), any(), any()))
				.thenThrow(new RelizaException("rebom down"));

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));

		assertEquals(TeaPublishRefusal.GENERATION_FAILED, e.reason());
		assertTrue(e.getMessage().contains("rebom down"), e.getMessage());
		assertNothingWritten();
	}

	@Test
	void underThePolicyAChildMergeFailureAfterAToleratedNameRefusesWithNothingUploaded() throws Exception {
		names("default", "top");
		doThrow(noSbom()).when(releaseService).generateMergedBomForPublication(any(ReleaseData.class),
				defaultRequest(), any());
		doThrow(MergedSbomUnavailableException.childMergeFailed(release, component, List.of()))
				.when(releaseService).generateMergedBomForPublication(any(ReleaseData.class), topRequest(), any());

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));

		assertEquals(TeaPublishRefusal.CHILD_MERGE_FAILED, e.reason());
		verify(releaseService, times(2)).generateMergedBomForPublication(any(), any(), any());
		assertNothingWritten();
	}

	// ---------------------------------------------------------------- T-873

	@Test
	void underThePolicyOnlyTheNameWithoutAnSbomIsLeftOut() throws Exception {
		names("default", "top");
		doThrow(noSbom()).when(releaseService).generateMergedBomForPublication(any(ReleaseData.class), topRequest(),
				any());

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of("top"), r.withoutAggregate());
		verify(synthetic, times(1)).upload(any(), any(), any(), any(), any());
		assertEquals(1, writtenDtos.size());
		assertTrue(writtenDtos.get(0).getTags().contains(new TagRecord(CommonVariables.TEA_PROFILE_NAME_TAG_KEY,
				SbomProfileData.DEFAULT_NAME, Removable.NO)), writtenDtos.get(0).getTags().toString());
		List<TeaPublishedEntry> synthetic = latest().getEntries().stream()
				.filter(e -> TeaArtifactOrigin.SYNTHETIC == e.origin()).toList();
		assertEquals(1, synthetic.size(), latest().getEntries().toString());
		assertEquals(SbomProfileData.DEFAULT_NAME, synthetic.get(0).name());
		assertEquals(1, head().getAggregateArtifacts().size());
		assertEquals(SbomProfileData.DEFAULT_NAME, head().getAggregateArtifacts().get(0).profileName());
		assertTrue(latest().getUpdateReasonComment().endsWith("; no aggregate SBOM for top: the release has no SBOM"),
				latest().getUpdateReasonComment());
	}

	@Test
	void withoutThePolicyTheSameTwoNamesAreRefusedAsBefore() throws Exception {
		names("default", "top");
		doThrow(noSbom()).when(releaseService).generateMergedBomForPublication(any(ReleaseData.class), topRequest(),
				any());

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE));

		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, e.reason());
		assertNothingWritten();
	}

	// ---------------------------------------------------------------- T-874

	@Test
	void underThePolicyTheRideAlongsArePublishedWithoutAnAggregate() throws Exception {
		mergeFindsNoSbom();
		UUID pdf = artifact(ArtifactType.USER_DOCUMENT, "manual.pdf", "2", StoredIn.REARM, false, null);
		artifacts.get(pdf).getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "BB22",
				DigestScope.ORIGINAL_FILE));
		UUID notes = artifact(ArtifactType.RELEASE_NOTES, "notes.html", "1", StoredIn.EXTERNALLY, false, null);
		Link link = new Link();
		link.setUri("https://example.com/notes.html");
		artifacts.get(notes).setDownloadLinks(new ArrayList<>(List.of(link)));
		artifacts.get(notes).getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "cc33",
				DigestScope.ORIGINAL_FILE));
		setInventory(release, List.of(pdf, notes));
		profile.setRawArtifacts(TeaRawArtifacts.NON_BOM);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		List<TeaPublishedEntry> entries = latest().getEntries();
		assertEquals(List.of(pdf, notes), entries.stream().map(TeaPublishedEntry::artifact).toList());
		assertTrue(entries.stream().allMatch(e -> TeaArtifactOrigin.REAL == e.origin()), entries.toString());
		assertTrue(latest().getUpdateReasonComment().startsWith("initial publication: 2 artifacts; " + NO_SBOM_PART),
				latest().getUpdateReasonComment());
	}

	// ---------------------------------------------------------------- T-875

	@Test
	void aConfirmedRepublishOfAReleaseStillWithoutAnSbomIsUnchangedAndAnUnconfirmedOneRefused() throws Exception {
		mergeFindsNoSbom();
		publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(1, collectionRows.size());
		clearInvocations(collections);

		TeaPublishResult again = publish(TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.UNCHANGED, again.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), again.withoutAggregate());
		assertEquals(1, collectionRows.size(), "still one stored version");
		verify(collections, never()).save(any());
		assertEquals(1, head().getLatestVersion());

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE));
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, e.reason());
		assertEquals(1, collectionRows.size());
	}

	// ---------------------------------------------------------------- the gate, both parts (mutation seam)

	@ParameterizedTest
	@EnumSource(TeaPublishRefusal.class)
	void onlyThePolicyTogetherWithNoSbomArtifactsLeavesANameOut(TeaPublishRefusal reason) {
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS == reason,
				TeaPublicationService.publishesWithoutAggregate(TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE, reason));
		assertFalse(TeaPublicationService.publishesWithoutAggregate(TeaNoSbomPolicy.REFUSE, reason));
		assertFalse(TeaPublicationService.publishesWithoutAggregate(null, reason));
	}

	@Test
	void theResultOfAnActWithEveryAggregateNamesNoName() throws Exception {
		TeaPublishResult r = publish(TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertTrue(r.withoutAggregate().isEmpty(), r.withoutAggregate().toString());
		assertEquals(1, head().getAggregateArtifacts().size());
		assertEquals("initial publication: 1 artifact", latest().getUpdateReasonComment());
	}
}
