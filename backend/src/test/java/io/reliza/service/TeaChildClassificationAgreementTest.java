/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPreviewChild;
import io.reliza.service.TeaPublicationService.TeaPreviewChildOutcome;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaReleaseWithoutSbom;

/**
 * FDAW-200 row 4.4 (REQ-370, architecture 3.4.3): after the merge of TPF-257 into the FDA branch the TEA act, the
 * preview's {@code previewChildren} (FDAW-38) and the no-SBOM walk {@code releasesWithoutSbom} (TPF-257) decide a
 * product's component releases through the one implementation of cascade steps e to g ({@code classifyChild},
 * reached by the act and the walk through {@code planChild}). One fixture per gate outcome; the three callers agree
 * on every child, and a child whose owner let go is taken over by the act with one INFO line.
 */
class TeaChildClassificationAgreementTest extends TeaPublicationServiceTestBase {

	private static final String TAKEOVER = "taken over from publication";

	/** The releases the walk's SBOM probe answers false for; every other release has an SBOM. */
	private final Set<UUID> bare = new HashSet<>();

	private CapturingAppender capture;
	private Level levelBefore;

	@BeforeEach
	void probe() {
		when(releaseService.hasSbomForPublication(any(ReleaseData.class), any(PublicationMergeRequest.class)))
				.thenAnswer(inv -> !bare.contains(((ReleaseData) inv.getArgument(0)).getUuid()));
	}

	@AfterEach
	void stopCapture() {
		if (null == capture) return;
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(TeaPublicationService.class))
				.removeAppender(capture);
		Configurator.setLevel(TeaPublicationService.class.getName(), levelBefore);
		capture.stop();
	}

	private void captureInfo() {
		capture = new CapturingAppender();
		capture.start();
		org.apache.logging.log4j.core.Logger logger =
				(org.apache.logging.log4j.core.Logger) LogManager.getLogger(TeaPublicationService.class);
		levelBefore = logger.getLevel();
		Configurator.setLevel(TeaPublicationService.class.getName(), Level.INFO);
		logger.addAppender(capture);
	}

	private List<String> infoLines(String part) {
		synchronized (capture.events) {
			return capture.events.stream().filter(e -> Level.INFO == e.getLevel())
					.map(e -> e.getMessage().getFormattedMessage()).filter(m -> m.contains(part)).toList();
		}
	}

	// ---------------------------------------------------------------- fixtures

	private static TeaProfileData publishWithProduct() {
		TeaProfileData p = profile(TeaVisibility.PRIVATE);
		p.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT);
		return p;
	}

	/** A publishable component release of a new COMPONENT resolving to the organization's profile, with an SBOM. */
	private ReleaseData child(String name) {
		ComponentData cd = component(name, ComponentType.COMPONENT);
		resolutions.put(cd.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData rd = release(cd, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		documents.put(rd.getUuid(), bom("pkg:generic/" + name + "@1"));
		return rd;
	}

	/** A component release whose merge finds no SBOM, for the act and for the walk's probe. */
	private ReleaseData bareChild(String name) throws Exception {
		ComponentData cd = component(name, ComponentType.COMPONENT);
		resolutions.put(cd.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData rd = release(cd, ReleaseLifecycle.ASSEMBLED, List.of());
		doThrow(MergedSbomUnavailableException.noSbomArtifacts(rd, cd, new RebomOptions(null, false, false, null),
				List.of(), List.of())).when(releaseService).generateMergedBomForPublication(
						argThat(r -> null != r && rd.getUuid().equals(r.getUuid())), any(), any());
		bare.add(rd.getUuid());
		return rd;
	}

	private ComponentData componentOf(ReleaseData rd) {
		return components.get(rd.getComponent());
	}

	private ReleaseData product(String name, List<UUID> children) {
		return productOver(name, resolvedFromOrg(publishWithProduct()), children);
	}

	private List<TeaPreviewChildOutcome> preview(ReleaseData product) {
		return service.previewChildren(product.getUuid()).stream().map(TeaPreviewChild::outcome).toList();
	}

	private List<UUID> walk(ReleaseData product) {
		return service.releasesWithoutSbom(product.getUuid()).stream().map(TeaReleaseWithoutSbom::release).toList();
	}

	private TeaPublishResult publishWithoutAggregate(ReleaseData product) throws RelizaException {
		return service.publish(new TeaPublishRequest(product.getUuid(), TeaPublishMode.PUBLISH, null, WU,
				TeaActLane.INTERACTIVE, null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE));
	}

	private static TeaChildPublishResult childOf(TeaPublishResult r, ReleaseData rd) {
		return r.children().stream().filter(c -> rd.getUuid().equals(c.release())).findFirst().orElseThrow();
	}

	// ---------------------------------------------------------------- one child per gate outcome

	@Test
	void thePreviewTheWalkAndTheActAgreeOnEveryGateOutcome() throws Exception {
		// hidden from TEA
		ReleaseData hidden = child("hidden");
		seedHead(componentOf(hidden), hidden.getUuid(), null, TeaPublicationState.HIDDEN);
		// published directly under its own profile
		ReleaseData direct = child("direct");
		seedHead(componentOf(direct), direct.getUuid(), null, TeaPublicationState.PUBLISHED);
		// held by another published product that still lists it
		ReleaseData held = child("held");
		ComponentData ownerCd = component("owner", ComponentType.PRODUCT);
		ReleaseData owner = release(ownerCd, ReleaseLifecycle.ASSEMBLED, List.of());
		setParents(owner, List.of(held.getUuid()));
		UUID ownerHead = seedHead(ownerCd, owner.getUuid(), null, TeaPublicationState.PUBLISHED);
		seedHead(componentOf(held), held.getUuid(), ownerHead, TeaPublicationState.PUBLISHED);
		// refused by its own DISABLED profile
		ReleaseData disabled = child("disabled");
		TeaProfileData row = profile(TeaVisibility.PRIVATE);
		row.setPublishing(TeaPublishing.DISABLED);
		resolutions.put(disabled.getComponent(), new TeaResolvedProfile(TeaResolutionStatus.RESOLVED,
				TeaProfileSource.COMPONENT, disabled.getComponent(), row, List.of()));
		// passes every gate, but has no SBOM for the product's profile name
		ReleaseData noSbom = bareChild("nosbom");
		ReleaseData p = product("platform",
				List.of(hidden.getUuid(), direct.getUuid(), held.getUuid(), disabled.getUuid(), noSbom.getUuid()));

		assertEquals(List.of(TeaPreviewChildOutcome.SKIPPED_HIDDEN, TeaPreviewChildOutcome.SKIPPED_DIRECT,
				TeaPreviewChildOutcome.SKIPPED_OTHER_PRODUCT, TeaPreviewChildOutcome.REFUSED,
				TeaPreviewChildOutcome.WILL_PUBLISH), preview(p));
		assertEquals(TeaPublishRefusal.PUBLISHING_DISABLED, service.previewChildren(p.getUuid()).get(3).refusal());

		// the product has an SBOM of its own, so only the fifth child is listed
		assertEquals(List.of(noSbom.getUuid()), walk(p));
		TeaReleaseWithoutSbom only = service.releasesWithoutSbom(p.getUuid()).get(0);
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), only.profiles());
		// a product without an SBOM of its own is listed first
		bare.add(p.getUuid());
		assertEquals(List.of(p.getUuid(), noSbom.getUuid()), walk(p));
		bare.remove(p.getUuid());

		TeaPublishResult r = publishWithoutAggregate(p);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(TeaChildOutcome.SKIPPED_HIDDEN, TeaChildOutcome.SKIPPED_DIRECT,
				TeaChildOutcome.SKIPPED_OTHER_PRODUCT, TeaChildOutcome.REFUSED, TeaChildOutcome.PUBLISHED),
				r.children().stream().map(TeaChildPublishResult::outcome).toList());
		assertEquals(TeaPublishRefusal.PUBLISHING_DISABLED, childOf(r, disabled).refusal());
		TeaChildPublishResult fifth = childOf(r, noSbom);
		assertNull(fifth.refusal());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), fifth.withoutAggregate());
		for (ReleaseData rd : List.of(hidden, direct, held, disabled)) {
			assertEquals(List.of(), childOf(r, rd).withoutAggregate(), rd.getUuid().toString());
		}
		assertEquals(r.publication().getUuid(),
				service.getPublicationOfRelease(noSbom.getUuid()).orElseThrow().getCascadeOf());
	}

	// ---------------------------------------------------------------- a child whose owner let go

	@Test
	void aChildWhoseOwnerLetGoWillPublishIsListedAndIsTakenOverWithOneInfoLine() throws Exception {
		ReleaseData orphan = bareChild("orphan");
		// a first product publishes the child with it, then stops listing it: its owner let go
		ReleaseData former = product("former", List.of(orphan.getUuid()));
		UUID formerHead = publishWithoutAggregate(former).publication().getUuid();
		assertEquals(formerHead, service.getPublicationOfRelease(orphan.getUuid()).orElseThrow().getCascadeOf());
		setParents(former, List.of());
		ReleaseData p = product("platform", List.of(orphan.getUuid()));
		captureInfo();

		assertEquals(List.of(TeaPreviewChildOutcome.WILL_PUBLISH), preview(p));
		assertEquals(List.of(orphan.getUuid()), walk(p));
		assertEquals(List.of(), infoLines(TAKEOVER), "neither the preview nor the walk logs the takeover at INFO");

		TeaPublishResult r = publishWithoutAggregate(p);

		TeaChildPublishResult c = childOf(r, orphan);
		assertTrue(Set.of(TeaChildOutcome.PUBLISHED, TeaChildOutcome.REPUBLISHED, TeaChildOutcome.UNCHANGED)
				.contains(c.outcome()), c.toString());
		assertNull(c.refusal());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), c.withoutAggregate());
		assertEquals(r.publication().getUuid(),
				service.getPublicationOfRelease(orphan.getUuid()).orElseThrow().getCascadeOf());
		List<String> takeover = infoLines(TAKEOVER);
		assertEquals(1, takeover.size(), takeover.toString());
		assertTrue(takeover.get(0).contains(orphan.getUuid().toString()) && takeover.get(0).contains(formerHead.toString()),
				takeover.get(0));
	}
}
