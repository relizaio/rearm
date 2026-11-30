/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.reliza.exceptions.MergedSbomUnavailableException;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SbomProfileData.SbomDependencyDepth;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * Task TPF-257 (design 3.2, 3.7, 3.8), mutation round for TPF-258: what a confirmed publish writes down about the
 * names it left out. The order of the names, the caller's comment after the no-SBOM part of the collection comment,
 * the one INFO line (its words, the release, the names, the outcome; none when nothing was left out) and the level
 * at which the cascade's gates and the preview's walk log the two lines they share (INFO for the act, DEBUG for the
 * walk).
 */
class TeaPublicationNoSbomLogTest extends TeaPublicationServiceTestBase {

	private CapturingAppender capture;
	private Level levelBefore;

	private void captureAt(Level level) {
		capture = new CapturingAppender();
		capture.start();
		org.apache.logging.log4j.core.Logger logger =
				(org.apache.logging.log4j.core.Logger) LogManager.getLogger(TeaPublicationService.class);
		levelBefore = logger.getLevel();
		Configurator.setLevel(TeaPublicationService.class.getName(), level);
		logger.addAppender(capture);
	}

	@AfterEach
	void stopCapture() {
		if (null == capture) return;
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(TeaPublicationService.class))
				.removeAppender(capture);
		Configurator.setLevel(TeaPublicationService.class.getName(), levelBefore);
		capture.stop();
	}

	/** The formatted lines captured at {@code level} that contain {@code part}. */
	private List<String> lines(Level level, String part) {
		synchronized (capture.events) {
			return capture.events.stream().filter(e -> level == e.getLevel())
					.map(e -> e.getMessage().getFormattedMessage()).filter(m -> m.contains(part)).toList();
		}
	}

	private MergedSbomUnavailableException noSbom(ReleaseData rd, ComponentData cd) {
		return MergedSbomUnavailableException.noSbomArtifacts(rd, cd, new RebomOptions(null, false, false, null),
				List.of(), List.of());
	}

	private void mergeFindsNoSbom(ReleaseData rd, ComponentData cd) throws Exception {
		doThrow(noSbom(rd, cd)).when(releaseService).generateMergedBomForPublication(
				argThat(r -> null != r && rd.getUuid().equals(r.getUuid())), any(), any());
	}

	private TeaPublishResult publish(UUID release, String comment, TeaNoSbomPolicy policy) throws RelizaException {
		return service.publish(new TeaPublishRequest(release, TeaPublishMode.PUBLISH, comment, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private TeaPublishResult republish(UUID release, TeaNoSbomPolicy policy) throws RelizaException {
		return service.publish(new TeaPublishRequest(release, TeaPublishMode.REPUBLISH, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private TeaPublishedCollectionData latest() {
		return service.getLatestCollection(head().getUuid()).orElseThrow();
	}

	private void names(String... names) {
		profiles(profile, names);
		for (String n : names) {
			if (SbomProfileData.DEFAULT_NAME.equals(n)) continue;
			SbomProfileData r = recipe(component.getUuid(), n);
			if ("top".equals(n)) r.setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
		}
	}

	// ---------------------------------------------------------------- the names and the comment

	@Test
	void twoNamesLeftOutAreNamedInProfileOrderInTheResultAndTheCommentAfterWhichTheCallersCommentFollows() throws Exception {
		names("default", "top");
		mergeFindsNoSbom(release, component);

		TeaPublishResult r = publish(release.getUuid(), "  first look ", TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(List.of("default", "top"), r.withoutAggregate());
		assertEquals("initial publication: 0 artifacts; no aggregate SBOM for default, top: the release has no SBOM; "
				+ "first look", latest().getUpdateReasonComment());
	}

	@Test
	void aSecondNameThatFindsAnSbomIsPublishedAndOnlyTheFirstIsNamed() throws Exception {
		names("default", "top");
		when(releaseService.generateMergedBomForPublication(any(ReleaseData.class),
				argThat(m -> null != m && !m.tldOnly()), any())).thenThrow(noSbom(release, component));
		tldOnlyDocuments.put(release.getUuid(), bom("pkg:generic/top@1"));

		TeaPublishResult r = publish(release.getUuid(), null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(List.of("default"), r.withoutAggregate());
		assertEquals(1, head().getAggregateArtifacts().size());
	}

	// ---------------------------------------------------------------- the INFO line

	@Test
	void oneInfoLineNamesTheReleaseTheNamesAndTheOutcomeAndNoneIsWrittenWhenNothingWasLeftOut() throws Exception {
		captureAt(Level.INFO);
		names("default", "top");
		mergeFindsNoSbom(release, component);

		publish(release.getUuid(), null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		republish(release.getUuid(), TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(List.of(
				"TEA publication of release pump 1.2.3 (" + release.getUuid() + "): published with no aggregate SBOM for "
						+ "[default, top]: the release has no SBOM and the publish accepted that (PUBLISHED)",
				"TEA publication of release pump 1.2.3 (" + release.getUuid() + "): published with no aggregate SBOM for "
						+ "[default, top]: the release has no SBOM and the publish accepted that (UNCHANGED)"),
				lines(Level.INFO, "published with no aggregate SBOM"));
	}

	@Test
	void aPublishThatLeftNothingOutWritesNoSuchLine() throws Exception {
		captureAt(Level.INFO);

		TeaPublishResult r = publish(release.getUuid(), null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(List.of(), r.withoutAggregate());
		assertEquals(List.of(), lines(Level.INFO, "no aggregate SBOM"));
		assertEquals(List.of(), lines(Level.DEBUG, "no aggregate SBOM"));
	}

	// ---------------------------------------------------------------- the two lines the act and the walk share

	/** A product publishing with its children over one child that another publication once owned, with a name that
	 * does not resolve at the child. */
	private ReleaseData takeoverProduct() {
		TeaProfileData pp = profile(TeaVisibility.PRIVATE);
		pp.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT);
		profiles(pp, "default", "top");
		ComponentData cc = component("child", ComponentType.COMPONENT);
		resolutions.put(cc.getUuid(), resolvedFromOrg(profile));
		ReleaseData child = release(cc, ReleaseLifecycle.ASSEMBLED, List.of());
		seedHead(cc, child.getUuid(), UUID.randomUUID(), TeaPublicationState.PUBLISHED);
		documents.put(child.getUuid(), bom("pkg:generic/child@1"));
		tldOnlyDocuments.put(child.getUuid(), bom("pkg:generic/child-top@1"));
		ReleaseData product = productOver("platform", resolvedFromOrg(pp), List.of(child.getUuid()));
		recipe(components.get(product.getComponent()).getUuid(), "top").setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
		tldOnlyDocuments.put(product.getUuid(), bom("pkg:generic/platform-top@1"));
		return product;
	}

	private static final String TAKEN_OVER = "which no longer holds it";
	private static final String FELL_BACK = "do not resolve at the component";

	@Test
	void theCascadeLogsTheTakeoverAndTheFallBackAtInfoAndTheWalkLogsThemAtDebug() throws Exception {
		ReleaseData product = takeoverProduct();
		when(releaseService.hasSbomForPublication(any(ReleaseData.class), any())).thenReturn(true);

		captureAt(Level.DEBUG);
		service.releasesWithoutSbom(product.getUuid());
		assertEquals(0, lines(Level.INFO, TAKEN_OVER).size() + lines(Level.INFO, FELL_BACK).size(),
				"the walk logs neither at INFO");
		assertEquals(1, lines(Level.DEBUG, TAKEN_OVER).size());
		assertEquals(1, lines(Level.DEBUG, FELL_BACK).size());

		capture.events.clear();
		publish(product.getUuid(), null, TeaNoSbomPolicy.REFUSE);
		assertEquals(1, lines(Level.INFO, TAKEN_OVER).size(), capture.events.toString());
		assertEquals(1, lines(Level.INFO, FELL_BACK).size());
		assertEquals(0, lines(Level.DEBUG, TAKEN_OVER).size() + lines(Level.DEBUG, FELL_BACK).size());
		String taken = lines(Level.INFO, TAKEN_OVER).get(0);
		assertTrue(taken.startsWith("TEA publication of product release platform 1.2.3 (" + product.getUuid()
				+ "): component release child 1.2.3 ("), taken);
		String fell = lines(Level.INFO, FELL_BACK).get(0);
		assertTrue(fell.startsWith("TEA publication of component release child 1.2.3 ("), fell);
		assertTrue(fell.contains("product profile names [top] do not resolve at the component"), fell);
	}

	@Test
	void theThreeArgumentCascadeRecipesStillLogsTheFallBackAtInfo() throws Exception {
		captureAt(Level.INFO);
		SbomProfileData local = SbomProfileData.builtInDefault(ORG);
		local.setName("local");
		TeaProfileData own = profiles(profile(TeaVisibility.PRIVATE), "default");

		service.cascadeRecipes(List.of(new TeaPublicationService.TeaNamedRecipe("local", local)),
				new TeaPublicationService.ReleaseContext(release, component), resolvedFromOrg(own));

		assertEquals(List.of("TEA publication of component release pump 1.2.3 (" + release.getUuid() + "): product "
				+ "profile names [local] do not resolve at the component; capped by its own TEA settings' names "
				+ "(internal metadata EXCLUDE)"), lines(Level.INFO, FELL_BACK));
	}
}
