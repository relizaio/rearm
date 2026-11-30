/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SbomProfileData;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublication;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * Task TPF-257 (design 3.3; tests T-876 to T-878): the cascade under the noSbom policy. The policy reaches a child
 * only in step i: a child without an SBOM is published without an aggregate under PUBLISH_WITHOUT_AGGREGATE and
 * refused NO_SBOM_ARTIFACTS without it, with the product standing either way; a child merge failure refuses that
 * child under either policy; a foreign, hidden, directly published or otherwise owned child never reaches the merge;
 * PRODUCT_ONLY publishes no child.
 */
class TeaPublicationNoSbomCascadeTest extends TeaPublicationServiceTestBase {

	private static final UUID ORG_B = UUID.randomUUID();

	private static TeaProfileData withProductComponents(TeaProfileData p, TeaProductComponents mode) {
		p.setProductComponents(mode);
		return p;
	}

	private static TeaChildPublishResult childOf(TeaPublishResult r, UUID release) {
		return r.children().stream().filter(c -> release.equals(c.release())).findFirst().orElseThrow();
	}

	private TeaPublishResult publish(UUID release, TeaNoSbomPolicy policy) throws RelizaException {
		return service.publish(new TeaPublishRequest(release, TeaPublishMode.PUBLISH, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	/** The merge of {@code rd} finds no SBOM. */
	private void noSbomFor(ReleaseData rd, ComponentData cd) throws Exception {
		doThrow(MergedSbomUnavailableException.noSbomArtifacts(rd, cd, new RebomOptions(null, false, false, null),
				List.of(), List.of())).when(releaseService).generateMergedBomForPublication(
						argThat(r -> null != r && rd.getUuid().equals(r.getUuid())), any(), any());
	}

	private void verifyNeverMerged(UUID release) throws Exception {
		verify(releaseService, never()).generateMergedBomForPublication(
				argThat(r -> null != r && release.equals(r.getUuid())), any(), any());
	}

	private TeaPublicationData headOf(UUID release) {
		return service.getPublicationOfRelease(release).orElseThrow();
	}

	private record Rig(ReleaseData a, ReleaseData b, ComponentData bComponent, ReleaseData product) {}

	/** A product publishing its children with it, over A (the baseline release, with an SBOM) and a bare B. */
	private Rig productOfAAndBare() throws Exception {
		ComponentData bc = component("bare", ComponentType.COMPONENT);
		resolutions.put(bc.getUuid(), resolvedFromOrg(profile));
		ReleaseData b = release(bc, ReleaseLifecycle.ASSEMBLED, List.of());
		noSbomFor(b, bc);
		ReleaseData product = productOver("platform", resolvedFromOrg(withProductComponents(profile(TeaVisibility.PRIVATE),
				TeaProductComponents.PUBLISH_WITH_PRODUCT)), List.of(release.getUuid(), b.getUuid()));
		return new Rig(release, b, bc, product);
	}

	// ---------------------------------------------------------------- T-876

	@Test
	void underThePolicyTheBareChildIsPublishedWithoutAnAggregate() throws Exception {
		Rig rig = productOfAAndBare();

		TeaPublishResult r = publish(rig.product().getUuid(), TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertTrue(r.withoutAggregate().isEmpty(), "the product had its aggregate: " + r.withoutAggregate());
		TeaChildPublishResult a = childOf(r, rig.a().getUuid());
		TeaChildPublishResult b = childOf(r, rig.b().getUuid());
		assertEquals(TeaChildOutcome.PUBLISHED, a.outcome());
		assertEquals(List.of(), a.withoutAggregate());
		assertEquals(TeaChildOutcome.PUBLISHED, b.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), b.withoutAggregate());
		assertNull(b.refusal());
		TeaPublicationData bHead = headOf(rig.b().getUuid());
		assertEquals(b.publication(), bHead.getUuid());
		assertEquals(r.publication().getUuid(), bHead.getCascadeOf());
		assertEquals(1, bHead.getLatestVersion());
		assertTrue(bHead.getAggregateArtifacts().isEmpty());
		TeaPublishedCollectionData v1 = service.getLatestCollection(bHead.getUuid()).orElseThrow();
		assertEquals(TeaCollectionUpdateReasonType.INITIAL_RELEASE, v1.getUpdateReasonType());
		assertTrue(v1.getEntries().isEmpty(), v1.getEntries().toString());
	}

	@Test
	void withoutThePolicyTheBareChildIsRefusedAndTheProductStands() throws Exception {
		Rig rig = productOfAAndBare();

		TeaPublishResult r = publish(rig.product().getUuid(), TeaNoSbomPolicy.REFUSE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, rig.a().getUuid()).outcome());
		TeaChildPublishResult b = childOf(r, rig.b().getUuid());
		assertEquals(TeaChildOutcome.REFUSED, b.outcome());
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, b.refusal());
		assertEquals(List.of(), b.withoutAggregate());
		assertTrue(service.getPublicationOfRelease(rig.b().getUuid()).isEmpty(), "B has no publication");
		assertTrue(r.children().stream().allMatch(c -> c.withoutAggregate().isEmpty()));
	}

	@Test
	void underThePolicyAChildMergeFailureStillRefusesThatChildAndTheRestStands() throws Exception {
		Rig rig = productOfAAndBare();
		doThrow(MergedSbomUnavailableException.childMergeFailed(rig.b(), rig.bComponent(), List.of()))
				.when(releaseService).generateMergedBomForPublication(
						argThat(rd -> null != rd && rig.b().getUuid().equals(rd.getUuid())), any(), any());

		TeaPublishResult r = publish(rig.product().getUuid(), TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, rig.a().getUuid()).outcome());
		TeaChildPublishResult b = childOf(r, rig.b().getUuid());
		assertEquals(TeaChildOutcome.REFUSED, b.outcome());
		assertEquals(TeaPublishRefusal.CHILD_MERGE_FAILED, b.refusal());
		assertEquals(List.of(), b.withoutAggregate());
		assertTrue(service.getPublicationOfRelease(rig.b().getUuid()).isEmpty());
	}

	// ---------------------------------------------------------------- T-877

	@Test
	void underThePolicyForeignHiddenDirectAndOtherwiseOwnedChildrenNeverReachTheMerge() throws Exception {
		// of another organization
		ComponentData foreignCd = component("secret", ComponentType.COMPONENT);
		foreignCd.setOrg(ORG_B);
		resolutions.put(foreignCd.getUuid(), resolvedFromOrg(profile));
		ReleaseData foreign = releaseIn(ORG_B, foreignCd, ReleaseLifecycle.ASSEMBLED, List.of());
		noSbomFor(foreign, foreignCd);
		// hidden
		ComponentData hiddenCd = component("hidden", ComponentType.COMPONENT);
		resolutions.put(hiddenCd.getUuid(), resolvedFromOrg(profile));
		ReleaseData hidden = release(hiddenCd, ReleaseLifecycle.ASSEMBLED, List.of());
		noSbomFor(hidden, hiddenCd);
		UUID hiddenHead = seedHead(hiddenCd, hidden.getUuid(), null, TeaPublicationState.HIDDEN);
		// published directly
		ComponentData directCd = component("direct", ComponentType.COMPONENT);
		resolutions.put(directCd.getUuid(), resolvedFromOrg(profile));
		ReleaseData direct = release(directCd, ReleaseLifecycle.ASSEMBLED, List.of());
		noSbomFor(direct, directCd);
		UUID directHead = seedHead(directCd, direct.getUuid(), null, TeaPublicationState.PUBLISHED);
		// held by another product that is published and still lists it
		ComponentData heldCd = component("held", ComponentType.COMPONENT);
		resolutions.put(heldCd.getUuid(), resolvedFromOrg(profile));
		ReleaseData held = release(heldCd, ReleaseLifecycle.ASSEMBLED, List.of());
		noSbomFor(held, heldCd);
		ComponentData ownerCd = component("owner", ComponentType.PRODUCT);
		ReleaseData owner = release(ownerCd, ReleaseLifecycle.ASSEMBLED, List.of());
		setParents(owner, List.of(held.getUuid()));
		UUID ownerHead = seedHead(ownerCd, owner.getUuid(), null, TeaPublicationState.PUBLISHED);
		UUID heldHead = seedHead(heldCd, held.getUuid(), ownerHead, TeaPublicationState.PUBLISHED);
		ReleaseData product = productOver("platform", resolvedFromOrg(withProductComponents(profile(TeaVisibility.PRIVATE),
				TeaProductComponents.PUBLISH_WITH_PRODUCT)),
				List.of(foreign.getUuid(), hidden.getUuid(), direct.getUuid(), held.getUuid()));
		clearInvocations(publications);

		TeaPublishResult r = publish(product.getUuid(), TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(4, r.children().size(), r.children().toString());
		TeaChildPublishResult f = childOf(r, foreign.getUuid());
		assertEquals(TeaChildOutcome.REFUSED, f.outcome());
		assertEquals(TeaPublishRefusal.RELEASE_NOT_FOUND, f.refusal());
		assertEquals("not found", f.detail());
		assertEquals(TeaChildOutcome.SKIPPED_HIDDEN, childOf(r, hidden.getUuid()).outcome());
		assertEquals(hiddenHead, childOf(r, hidden.getUuid()).publication());
		assertEquals(TeaChildOutcome.SKIPPED_DIRECT, childOf(r, direct.getUuid()).outcome());
		assertEquals(directHead, childOf(r, direct.getUuid()).publication());
		assertEquals(TeaChildOutcome.SKIPPED_OTHER_PRODUCT, childOf(r, held.getUuid()).outcome());
		assertEquals(heldHead, childOf(r, held.getUuid()).publication());
		assertTrue(r.children().stream().allMatch(c -> c.withoutAggregate().isEmpty()), r.children().toString());
		for (ReleaseData child : List.of(foreign, hidden, direct, held)) {
			verifyNeverMerged(child.getUuid());
			assertTrue(collectionRows.values().stream().noneMatch(c -> child.getUuid().equals(c.getRelease())),
					"no collection version for " + child.getUuid());
		}
		Set<UUID> notSaved = Set.of(hidden.getUuid(), direct.getUuid(), held.getUuid(), foreign.getUuid());
		verify(publications, never()).save(argThat((TeaPublication h) -> notSaved.contains(h.getRelease())));
		assertEquals(1, headOf(hidden.getUuid()).getLatestVersion());
		assertEquals(TeaPublicationState.HIDDEN, headOf(hidden.getUuid()).getState());
	}

	// ---------------------------------------------------------------- T-878

	@Test
	void underThePolicyAProductOnlyProductWithNoSbomAnywhereIsPublishedAloneWithoutAnAggregate() throws Exception {
		ComponentData bc = component("bare", ComponentType.COMPONENT);
		resolutions.put(bc.getUuid(), resolvedFromOrg(profile));
		ReleaseData b = release(bc, ReleaseLifecycle.ASSEMBLED, List.of());
		noSbomFor(b, bc);
		noSbomFor(release, component);
		ReleaseData product = productOver("platform", resolvedFromOrg(withProductComponents(profile(TeaVisibility.PRIVATE),
				TeaProductComponents.PRODUCT_ONLY)), List.of(release.getUuid(), b.getUuid()));
		ComponentData productCd = components.get(product.getComponent());
		noSbomFor(product, productCd);

		TeaPublishResult r = publish(product.getUuid(), TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), r.withoutAggregate());
		assertTrue(r.publication().getAggregateArtifacts().isEmpty());
		assertTrue(r.children().stream().allMatch(c -> null == c.publication()), r.children().toString());
		assertTrue(service.getPublicationOfRelease(release.getUuid()).isEmpty());
		assertTrue(service.getPublicationOfRelease(b.getUuid()).isEmpty());
		verify(releaseService, times(1)).generateMergedBomForPublication(any(), any(), any());
		verify(releaseService, times(1)).generateMergedBomForPublication(
				argThat(rd -> null != rd && product.getUuid().equals(rd.getUuid())), any(), any());
	}
}
