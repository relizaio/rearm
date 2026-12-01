/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SbomProfileData;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * Task TPF-257 (design 3.3), mutation round for TPF-258: the policy reaches a product nested in a product exactly as
 * it reaches the top product's own children, in both directions (the nested product's bare child is refused under
 * REFUSE and published without an aggregate under PUBLISH_WITHOUT_AGGREGATE, and the nested product itself, which has
 * its aggregate, is published whole either way), and a child whose own resolution is missing is refused as a conflict
 * rather than failing the act.
 */
class TeaPublicationNoSbomNestedCascadeTest extends TeaPublicationServiceTestBase {

	private TeaPublishResult publish(UUID release, TeaNoSbomPolicy policy) throws RelizaException {
		return service.publish(new TeaPublishRequest(release, TeaPublishMode.PUBLISH, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private static TeaChildPublishResult childOf(TeaPublishResult r, UUID release) {
		return r.children().stream().filter(c -> release.equals(c.release())).findFirst().orElseThrow();
	}

	private record Rig(ReleaseData bare, ComponentData bareComponent, ReleaseData nested, ReleaseData product) {}

	/** A product over a nested product over one bare component release. */
	private Rig rig() throws Exception {
		TeaProfileData pp = profile(TeaVisibility.PRIVATE);
		pp.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT);
		ComponentData bc = component("bare", ComponentType.COMPONENT);
		resolutions.put(bc.getUuid(), resolvedFromOrg(profile));
		ReleaseData bare = release(bc, ReleaseLifecycle.ASSEMBLED, List.of());
		doThrow(MergedSbomUnavailableException.noSbomArtifacts(bare, bc, new RebomOptions(null, false, false, null),
				List.of(), List.of())).when(releaseService).generateMergedBomForPublication(
						argThat(r -> null != r && bare.getUuid().equals(r.getUuid())), any(), any());
		ReleaseData nested = productOver("nested", resolvedFromOrg(pp), List.of(bare.getUuid()));
		ReleaseData product = productOver("platform", resolvedFromOrg(pp), List.of(nested.getUuid()));
		return new Rig(bare, bc, nested, product);
	}

	@Test
	void underRefuseTheNestedProductsBareChildIsRefusedAndTheNestedProductStands() throws Exception {
		Rig rig = rig();

		TeaPublishResult r = publish(rig.product().getUuid(), TeaNoSbomPolicy.REFUSE);

		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, rig.nested().getUuid()).outcome());
		TeaChildPublishResult bare = childOf(r, rig.bare().getUuid());
		assertEquals(TeaChildOutcome.REFUSED, bare.outcome());
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, bare.refusal());
		assertEquals(List.of(), bare.withoutAggregate());
		assertEquals(List.of(), r.withoutAggregate());
	}

	@Test
	void underThePolicyTheNestedProductsBareChildIsPublishedWithoutAnAggregate() throws Exception {
		Rig rig = rig();

		TeaPublishResult r = publish(rig.product().getUuid(), TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(List.of(), childOf(r, rig.nested().getUuid()).withoutAggregate());
		TeaChildPublishResult bare = childOf(r, rig.bare().getUuid());
		assertEquals(TeaChildOutcome.PUBLISHED, bare.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), bare.withoutAggregate());
	}

	@Test
	void aChildWhoseOwnResolutionIsMissingIsRefusedAsAConflictAndTheProductStands() throws Exception {
		Rig rig = rig();
		resolutions.remove(rig.bareComponent().getUuid());

		TeaPublishResult r = assertDoesNotThrow(() -> publish(rig.product().getUuid(),
				TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));

		TeaChildPublishResult bare = childOf(r, rig.bare().getUuid());
		assertEquals(TeaChildOutcome.REFUSED, bare.outcome());
		assertEquals(TeaPublishRefusal.PROFILE_CONFLICT, bare.refusal());
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, rig.nested().getUuid()).outcome());
	}
}
