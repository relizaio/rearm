/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.LinkedList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.common.Utils;
import io.reliza.exceptions.TeaPublishRefusedException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ScopedResolutionStatus;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.SbomProfileResolver.SbomProfileResolution;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaPreviewChild;
import io.reliza.service.TeaPublicationService.TeaPreviewChildOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * FDAW-38 row 13 (REQ-8, FDAW-25 3.7): {@code previewChildren} classifies each direct component release of a
 * product as the cascade would, without writing or locking, and agrees with the act's {@code children} line by
 * line on fixtures where nothing changes between the read and the click.
 */
class TeaPublicationPreviewChildrenTest extends TeaPublicationServiceTestBase {

	private static final UUID ORG_B = UUID.randomUUID();

	// ---------------------------------------------------------------- helpers

	/** A component release of a new COMPONENT resolving to the organization's profile, publishable. */
	private ReleaseData child(String name) {
		ComponentData cd = component(name, ComponentType.COMPONENT);
		resolutions.put(cd.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData rd = release(cd, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		documents.put(rd.getUuid(), bom("pkg:generic/" + name + "@1"));
		return rd;
	}

	private ComponentData componentOf(ReleaseData rd) {
		return components.get(rd.getComponent());
	}

	private ReleaseData product(List<UUID> children) {
		return productOver("platform", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), children);
	}

	private static TeaResolvedProfile fromComponent(ComponentData cd, TeaProfileData p) {
		return new TeaResolvedProfile(TeaResolutionStatus.RESOLVED, TeaProfileSource.COMPONENT, cd.getUuid(), p,
				List.of());
	}

	private static TeaProfileData disabled() {
		TeaProfileData p = profile(TeaVisibility.PRIVATE);
		p.setPublishing(TeaPublishing.DISABLED);
		return p;
	}

	/** The preview of {@code product}, asserting it wrote nothing, took no lease and minted no TEA id. */
	private List<TeaPreviewChild> preview(UUID product) throws Exception {
		clearInvocations(synthetic, publications, collections, oss, hook, teaPublishLock, componentService);
		int leasesBefore = leases.size();
		List<TeaPreviewChild> out = service.previewChildren(product);
		assertNothingWritten();
		verify(teaPublishLock, never()).acquire(any(UUID.class), any(Duration.class));
		verify(componentService, never()).ensureTeaUuid(any(), any());
		assertEquals(leasesBefore, leases.size(), "no lease taken");
		return out;
	}

	private static TeaPreviewChild only(List<TeaPreviewChild> lines) {
		assertEquals(1, lines.size(), String.valueOf(lines));
		return lines.get(0);
	}

	private static TeaPreviewChildOutcome mapped(TeaChildOutcome o) {
		return switch (o) {
			case PUBLISHED, REPUBLISHED, UNCHANGED -> TeaPreviewChildOutcome.WILL_PUBLISH;
			case SKIPPED_DIRECT -> TeaPreviewChildOutcome.SKIPPED_DIRECT;
			case SKIPPED_HIDDEN -> TeaPreviewChildOutcome.SKIPPED_HIDDEN;
			case SKIPPED_OTHER_PRODUCT -> TeaPreviewChildOutcome.SKIPPED_OTHER_PRODUCT;
			case REFUSED -> TeaPreviewChildOutcome.REFUSED;
		};
	}

	/** Row 13's agreement: the same length, and per line the same release, mapped outcome, refusal and detail. */
	private static void assertAgrees(List<TeaPreviewChild> preview, TeaPublishResult act) {
		List<TeaChildPublishResult> lines = act.children();
		assertEquals(lines.size(), preview.size(), "preview " + preview + " act " + lines);
		for (int i = 0; i < preview.size(); i++) {
			TeaPreviewChild p = preview.get(i);
			TeaChildPublishResult a = lines.get(i);
			assertEquals(a.release(), p.release(), "line " + i);
			assertEquals(mapped(a.outcome()), p.outcome(), "line " + i);
			if (TeaPreviewChildOutcome.WILL_PUBLISH != p.outcome()) {
				assertEquals(a.refusal(), p.refusal(), "line " + i);
				assertEquals(a.detail(), p.detail(), "line " + i);
			}
		}
	}

	/** Preview first, then the product's publish in {@code mode}; the two agree. Answers the preview. */
	private List<TeaPreviewChild> previewThenPublish(ReleaseData product, TeaPublishMode mode) throws Exception {
		List<TeaPreviewChild> p = preview(product.getUuid());
		assertAgrees(p, publishRelease(product.getUuid(), mode));
		return p;
	}

	private List<TeaPreviewChild> previewThenPublish(ReleaseData product) throws Exception {
		return previewThenPublish(product, TeaPublishMode.PUBLISH);
	}

	/** A release of {@code cd} under a given uuid, ASSEMBLED, publishable. */
	private ReleaseData releaseWithUuid(UUID uuid, ComponentData cd) {
		ReleaseData rd = release(cd, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		Release r = releaseRows.remove(rd.getUuid());
		ReleaseData d = ReleaseData.dataFromRecord(r);
		ReflectionTestUtils.setField(d, "uuid", uuid);
		r.setUuid(uuid);
		r.setRecordData(Utils.dataToRecord(d));
		releaseRows.put(uuid, r);
		documents.put(uuid, bom("pkg:generic/" + cd.getName() + "@1"));
		return ReleaseData.dataFromRecord(r);
	}

	// ---------------------------------------------------------------- one child per fixture

	@Test
	void aPublishableChildWillPublish() throws Exception {
		ReleaseData c = child("valve");
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(new TeaPreviewChild(c.getUuid(), "valve", "1.2.3", TeaPreviewChildOutcome.WILL_PUBLISH, null,
				null, null), line);
	}

	@Test
	void aChildWhoseOwnComponentRowIsDisabledNamesThatRow() throws Exception {
		ReleaseData c = child("valve");
		TeaProfileData row = disabled();
		resolutions.put(c.getComponent(), fromComponent(componentOf(c), row));
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.PUBLISHING_DISABLED, line.refusal());
		assertEquals(row.getUuid(), line.ownRow());
		assertTrue(line.detail().contains("DISABLED by the component"), line.detail());
	}

	static Stream<Arguments> inheritedDisabled() {
		UUID perspective = UUID.randomUUID();
		return Stream.of(
				Arguments.of("organization", new TeaResolvedProfile(TeaResolutionStatus.RESOLVED,
						TeaProfileSource.ORGANIZATION, null, disabled(), List.of())),
				Arguments.of("perspective", new TeaResolvedProfile(TeaResolutionStatus.RESOLVED,
						TeaProfileSource.PERSPECTIVE, perspective, disabled(), List.of())));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("inheritedDisabled")
	void aChildDisabledThroughAnInheritedRowNamesNoOwnRow(String label, TeaResolvedProfile own) throws Exception {
		ReleaseData c = child("valve");
		resolutions.put(c.getComponent(), own);
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.PUBLISHING_DISABLED, line.refusal());
		assertNull(line.ownRow());
	}

	@Test
	void aChildWithItsOwnEnabledRowWillPublishAndNamesNoRow() throws Exception {
		ReleaseData c = child("valve");
		resolutions.put(c.getComponent(), fromComponent(componentOf(c), profile(TeaVisibility.PRIVATE)));
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.WILL_PUBLISH, line.outcome());
		assertNull(line.ownRow());
	}

	@Test
	void aDraftChildWithItsOwnEnabledRowIsTooLowAndNamesNoRow() throws Exception {
		ReleaseData c = child("valve");
		resolutions.put(c.getComponent(), fromComponent(componentOf(c), profile(TeaVisibility.PRIVATE)));
		setLifecycle(c, ReleaseLifecycle.DRAFT);
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.LIFECYCLE_TOO_LOW, line.refusal());
		assertNull(line.ownRow(), "ownRow needs the DISABLED refusal, not only the COMPONENT source");
	}

	@Test
	void aDraftChildResolvingFromTheOrganizationIsTooLow() throws Exception {
		ReleaseData c = child("valve");
		setLifecycle(c, ReleaseLifecycle.DRAFT);
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.LIFECYCLE_TOO_LOW, line.refusal());
		assertTrue(line.detail().contains("DRAFT"), line.detail());
		assertNull(line.ownRow());
	}

	@Test
	void aDirectlyPublishedChildIsSkippedDirect() throws Exception {
		ReleaseData c = child("valve");
		publishRelease(c.getUuid(), TeaPublishMode.PUBLISH);
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.SKIPPED_DIRECT, line.outcome());
		assertEquals("published directly under its own TEA profile", line.detail());
		assertNull(line.refusal());
	}

	/** A skipped child's own names are never resolved, as in the act: a name that no longer resolves is no refusal (P15b). */
	@Test
	void aSkippedChildWhoseOwnProfileNameNoLongerResolvesIsStillSkipped() throws Exception {
		ReleaseData c = child("valve");
		publishRelease(c.getUuid(), TeaPublishMode.PUBLISH);
		resolutions.put(c.getComponent(), resolvedFromOrg(profiles(profile(TeaVisibility.PRIVATE), "missing")));
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.SKIPPED_DIRECT, line.outcome());
		assertNull(line.refusal());
	}

	@Test
	void aHiddenChildIsSkippedHidden() throws Exception {
		ReleaseData c = child("valve");
		publishRelease(c.getUuid(), TeaPublishMode.PUBLISH);
		service.hide(c.getUuid(), null, WU);
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.SKIPPED_HIDDEN, line.outcome());
		assertEquals("hidden from TEA; re-publish it to lift the hide", line.detail());
	}

	@Test
	void aChildHeldByAnotherPublishedProductIsSkipped() throws Exception {
		ReleaseData c = child("valve");
		ReleaseData left = productOver("left", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), List.of(c.getUuid()));
		publishRelease(left.getUuid(), TeaPublishMode.PUBLISH);
		ReleaseData right = productOver("right", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), List.of(c.getUuid()));
		TeaPreviewChild line = only(previewThenPublish(right));
		assertEquals(TeaPreviewChildOutcome.SKIPPED_OTHER_PRODUCT, line.outcome());
		assertEquals("published with product left 1.2.3", line.detail());
	}

	@Test
	void aChildWhoseFormerOwnerNoLongerListsItIsTakenOver() throws Exception {
		ReleaseData c = child("valve");
		ReleaseData left = productOver("left", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), List.of(c.getUuid()));
		publishRelease(left.getUuid(), TeaPublishMode.PUBLISH);
		setParents(left, List.of(child("other").getUuid()));
		ReleaseData right = productOver("right", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), List.of(c.getUuid()));
		TeaPreviewChild line = only(previewThenPublish(right));
		assertEquals(TeaPreviewChildOutcome.WILL_PUBLISH, line.outcome());
		assertEquals(service.getPublicationOfRelease(right.getUuid()).orElseThrow().getUuid(),
				service.getPublicationOfRelease(c.getUuid()).orElseThrow().getCascadeOf(), "the act took it over");
	}

	@Test
	void aChildOfAnotherOrganizationIsNotFound() throws Exception {
		ComponentData foreign = component("secret", ComponentType.COMPONENT);
		foreign.setOrg(ORG_B);
		resolutions.put(foreign.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData fr = releaseIn(ORG_B, foreign, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		documents.put(fr.getUuid(), bom("pkg:generic/secret@1"));
		TeaPreviewChild line = only(previewThenPublish(product(List.of(fr.getUuid()))));
		assertEquals(new TeaPreviewChild(fr.getUuid(), null, null, TeaPreviewChildOutcome.REFUSED,
				TeaPublishRefusal.RELEASE_NOT_FOUND, "not found", null), line);
	}

	/**
	 * Step b checks each half on its own: a foreign release of this organization's component, this organization's
	 * release of a foreign component and a release whose component is gone are each "not found", as in the act
	 * (mutants P08a, P08b, P08c).
	 */
	@Test
	void aForeignReleaseAForeignComponentAndAMissingComponentAreEachNotFound() throws Exception {
		ComponentData ours = component("ours", ComponentType.COMPONENT);
		resolutions.put(ours.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData foreignRelease = releaseIn(ORG_B, ours, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		documents.put(foreignRelease.getUuid(), bom("pkg:generic/ours@1"));
		ComponentData theirs = component("theirs", ComponentType.COMPONENT);
		theirs.setOrg(ORG_B);
		resolutions.put(theirs.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData foreignComponent = release(theirs, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		documents.put(foreignComponent.getUuid(), bom("pkg:generic/theirs@1"));
		ReleaseData orphan = child("orphan");
		components.remove(orphan.getComponent());
		List<UUID> uuids = List.of(foreignRelease.getUuid(), foreignComponent.getUuid(), orphan.getUuid());

		List<TeaPreviewChild> lines = previewThenPublish(product(uuids));

		assertEquals(uuids.stream().map(u -> new TeaPreviewChild(u, null, null, TeaPreviewChildOutcome.REFUSED,
				TeaPublishRefusal.RELEASE_NOT_FOUND, "not found", null)).toList(), lines);
	}

	@Test
	void anArchivedChildIsRefusedAsArchived() throws Exception {
		ReleaseData c = child("valve");
		setStatus(c, ReleaseStatus.ARCHIVED);
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.RELEASE_ARCHIVED, line.refusal());
		assertEquals("valve", line.componentName());
	}

	@Test
	void aChildWhoseOwnProfileNameDoesNotResolveIsRefusedWithTheDirectPublishsText() throws Exception {
		ReleaseData c = child("valve");
		resolutions.put(c.getComponent(), resolvedFromOrg(profiles(profile(TeaVisibility.PRIVATE), "missing")));
		ReleaseData p = product(List.of(c.getUuid()));
		TeaPreviewChild line = only(preview(p.getUuid()));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.PROFILE_NOT_FOUND, line.refusal());
		assertEquals("valve", line.componentName(), "a refusal of the own names keeps the child's name (P18c)");
		assertEquals("1.2.3", line.version());
		TeaPublishRefusedException direct = assertThrows(TeaPublishRefusedException.class,
				() -> publishRelease(c.getUuid(), TeaPublishMode.PUBLISH));
		assertEquals(direct.getMessage(), line.detail());
		assertAgrees(List.of(line), publishRelease(p.getUuid(), TeaPublishMode.PUBLISH));
	}

	@Test
	void aChildWhoseOwnProfileNameIsAConflictIsRefusedAsAConflict() throws Exception {
		ReleaseData c = child("valve");
		resolutions.put(c.getComponent(), resolvedFromOrg(profiles(profile(TeaVisibility.PRIVATE), "split")));
		recipeResolutions.put(key(c.getComponent(), "split"), new SbomProfileResolution(ScopedResolutionStatus.CONFLICT,
				null, null, null, List.of()));
		ReleaseData p = product(List.of(c.getUuid()));
		TeaPreviewChild line = only(preview(p.getUuid()));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.PROFILE_CONFLICT, line.refusal());
		TeaPublishRefusedException direct = assertThrows(TeaPublishRefusedException.class,
				() -> publishRelease(c.getUuid(), TeaPublishMode.PUBLISH));
		assertEquals(direct.getMessage(), line.detail());
		assertAgrees(List.of(line), publishRelease(p.getUuid(), TeaPublishMode.PUBLISH));
	}

	/** A child whose own resolution is null is the act's CONFLICT_UNKNOWN refusal, not a fault (mutant C02). */
	@Test
	void aChildWithNoOwnResolutionIsRefusedAsAConflictNotAFault() throws Exception {
		ReleaseData c = child("valve");
		resolutions.remove(c.getComponent());
		TeaPreviewChild line = only(previewThenPublish(product(List.of(c.getUuid()))));
		assertEquals(TeaPreviewChildOutcome.REFUSED, line.outcome());
		assertEquals(TeaPublishRefusal.PROFILE_CONFLICT, line.refusal());
		assertEquals("valve", line.componentName());
		assertNull(line.ownRow());
	}

	// ---------------------------------------------------------------- empty

	@Test
	void aProductOnlyProductAComponentReleaseAndAnUnknownReleaseAnswerNoLine() throws Exception {
		ReleaseData c = child("valve");
		TeaProfileData productOnly = profile(TeaVisibility.PRIVATE);
		productOnly.setProductComponents(TeaProductComponents.PRODUCT_ONLY);
		ReleaseData p = productOver("platform", resolvedFromOrg(productOnly), List.of(c.getUuid()));
		assertTrue(preview(p.getUuid()).isEmpty());
		assertTrue(preview(c.getUuid()).isEmpty());
		assertTrue(preview(UUID.randomUUID()).isEmpty());
		assertTrue(service.previewChildren(null).isEmpty());
		verify(shared, never()).getReleaseData(null);
	}

	/**
	 * Only a PRODUCT release that resolves, to a profile, with PUBLISH_WITH_PRODUCT has lines: a component release
	 * that lists releases, a product with no resolution and a product whose resolution is a conflict answer none,
	 * and none of them is a fault (mutants P01, P02, P04, P04b).
	 */
	@Test
	void aListingComponentReleaseAnUnresolvedProductAndAConflictedProductAnswerNoLine() throws Exception {
		ReleaseData c = child("valve");
		ReleaseData listing = child("listing");
		setParents(listing, List.of(c.getUuid()));
		assertTrue(preview(listing.getUuid()).isEmpty(), "a component release has no line");

		ReleaseData unresolved = product(List.of(c.getUuid()));
		resolutions.remove(unresolved.getComponent());
		assertTrue(preview(unresolved.getUuid()).isEmpty(), "a product with no resolution has no line");

		ReleaseData conflicted = productOver("split", new TeaResolvedProfile(TeaResolutionStatus.CONFLICT, null, null,
				null, List.of()), List.of(c.getUuid()));
		assertTrue(preview(conflicted.getUuid()).isEmpty(), "a conflicted product has no line");
	}

	// ---------------------------------------------------------------- null entry and order

	@Test
	void aNullEntryHasNoLine() throws Exception {
		ReleaseData c = child("valve");
		ReleaseData p = product(List.of());
		Release r = releaseRows.get(p.getUuid());
		ReleaseData d = ReleaseData.dataFromRecord(r);
		d.setParentReleases(new LinkedList<>(List.of(ParentRelease.minimalParentReleaseFactory(null),
				ParentRelease.minimalParentReleaseFactory(c.getUuid()))));
		r.setRecordData(Utils.dataToRecord(d));
		TeaPreviewChild line = only(previewThenPublish(p));
		assertEquals(c.getUuid(), line.release());
		assertEquals(2, service.preview(p.getUuid()).cascadeChildren(), "cascadeChildren still counts the null entry");
	}

	@Test
	void linesFollowTheListOrderNeitherUuidNorNameOrder() throws Exception {
		UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID mid = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID high = UUID.fromString("00000000-0000-0000-0000-000000000003");
		ComponentData m = component("m", ComponentType.COMPONENT);
		ComponentData z = component("a", ComponentType.COMPONENT);
		ComponentData a = component("z", ComponentType.COMPONENT);
		for (ComponentData cd : List.of(m, z, a)) resolutions.put(cd.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		releaseWithUuid(mid, m);
		releaseWithUuid(high, z);
		releaseWithUuid(low, a);
		List<TeaPreviewChild> lines = previewThenPublish(product(List.of(mid, high, low)));
		assertEquals(List.of(mid, high, low), lines.stream().map(TeaPreviewChild::release).toList());
		assertEquals(List.of("m", "a", "z"), lines.stream().map(TeaPreviewChild::componentName).toList());
		assertTrue(lines.stream().allMatch(l -> TeaPreviewChildOutcome.WILL_PUBLISH == l.outcome()));
	}

	// ---------------------------------------------------------------- a fault

	@Test
	void aFaultOnOneChildIsThatChildsLineAndServesNoFaultText() throws Exception {
		ReleaseData first = child("valve");
		ReleaseData second = child("seal");
		UUID broken = first.getComponent();
		doThrow(new RuntimeException("boom")).when(resolver)
				.resolveForComponent(argThat((ComponentData cd) -> null != cd && broken.equals(cd.getUuid())));
		ReleaseData p = product(List.of(first.getUuid(), second.getUuid()));

		Logger logger = ((LoggerContext) LogManager.getContext(false)).getLogger(TeaPublicationService.class.getName());
		List<LogEvent> logged = new CopyOnWriteArrayList<>();
		AbstractAppender capture = new AbstractAppender("fdaw38-preview-fault", null, null, true, Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				logged.add(event.toImmutable());
			}
		};
		capture.start();
		logger.addAppender(capture);
		List<TeaPreviewChild> lines;
		try {
			lines = preview(p.getUuid());
		} finally {
			logger.removeAppender(capture);
			capture.stop();
		}

		List<LogEvent> errors = logged.stream().filter(e -> Level.ERROR == e.getLevel()).toList();
		assertEquals(1, errors.size(), "the fault is logged once at ERROR (threat model r2), mutant P21");
		String message = errors.get(0).getMessage().getFormattedMessage();
		assertTrue(message.contains(first.getUuid().toString()), message);
		assertEquals(2, lines.size());
		assertEquals(new TeaPreviewChild(first.getUuid(), "valve", "1.2.3", TeaPreviewChildOutcome.REFUSED,
				TeaPublishRefusal.GENERATION_FAILED, "could not be checked", null), lines.get(0));
		assertFalse(lines.toString().contains("boom"));
		assertEquals(TeaPreviewChildOutcome.WILL_PUBLISH, lines.get(1).outcome());
		assertEquals(second.getUuid(), lines.get(1).release());

		TeaPublishResult act = publishRelease(p.getUuid(), TeaPublishMode.PUBLISH);
		assertEquals(TeaChildOutcome.REFUSED, act.children().get(0).outcome());
		assertEquals(TeaPublishRefusal.GENERATION_FAILED, act.children().get(0).refusal());
		assertEquals(TeaPublicationService.PUBLISH_FAULT_DETAIL, act.children().get(0).detail(), "FDAW-72 row 5 (c)");
		assertEquals(TeaChildOutcome.PUBLISHED, act.children().get(1).outcome());
	}

	// ---------------------------------------------------------------- already published

	@Test
	void anAlreadyPublishedProductStillListsItsChildren() throws Exception {
		ReleaseData c = child("valve");
		ReleaseData p = product(List.of(c.getUuid()));
		publishRelease(p.getUuid(), TeaPublishMode.PUBLISH);
		assertEquals(TeaPublishRefusal.ALREADY_PUBLISHED, service.preview(p.getUuid()).refusal());
		UUID productPub = service.getPublicationOfRelease(p.getUuid()).orElseThrow().getUuid();
		assertEquals(productPub, service.getPublicationOfRelease(c.getUuid()).orElseThrow().getCascadeOf());

		TeaPreviewChild line = only(previewThenPublish(p, TeaPublishMode.REPUBLISH));
		assertEquals(TeaPreviewChildOutcome.WILL_PUBLISH, line.outcome(), "cascaded from this product's own head");
	}

	// ---------------------------------------------------------------- nested product, on its own

	@Test
	void aNestedProductIsOneLineAndItsChildrenAreItsOwn() throws Exception {
		ReleaseData g = child("gear");
		ReleaseData n = productOver("nested", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), List.of(g.getUuid()));
		ReleaseData p = productOver("top", resolvedFromOrg(profile(TeaVisibility.PRIVATE)), List.of(n.getUuid()));

		TeaPreviewChild top = only(preview(p.getUuid()));
		assertEquals(n.getUuid(), top.release());
		assertEquals(TeaPreviewChildOutcome.WILL_PUBLISH, top.outcome());
		TeaPreviewChild nested = only(preview(n.getUuid()));
		assertEquals(g.getUuid(), nested.release(), "G is in the preview of N, not of P");

		TeaPublishResult act = publishRelease(p.getUuid(), TeaPublishMode.PUBLISH);
		assertEquals(List.of(n.getUuid(), g.getUuid()), act.children().stream().map(TeaChildPublishResult::release).toList());
		assertEquals(List.of(TeaChildOutcome.PUBLISHED, TeaChildOutcome.PUBLISHED),
				act.children().stream().map(TeaChildPublishResult::outcome).toList());
		assertEquals(top.release(), act.children().get(0).release());
		assertEquals(top.outcome(), mapped(act.children().get(0).outcome()));
	}
}
