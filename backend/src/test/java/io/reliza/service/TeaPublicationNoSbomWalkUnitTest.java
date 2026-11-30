/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SbomProfileData.SbomDependencyDepth;
import io.reliza.model.SbomProfileData.SbomInternalMetadata;
import io.reliza.model.SbomProfileData.SbomComponentScope;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublicationData;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaReleaseWithoutSbom;

/**
 * Task TPF-257 (design 3.6), the preview's walk over mocked collaborators, gate by gate (mutation round for TPF-258):
 * the owner a child's head is compared with, PRODUCT_ONLY, what a skipped child's children do, the organization
 * boundary, the depth limit at, one below and one above, the recipes each child is asked with and the order and
 * names of the rows. The SBOM probe is a stub over the release uuid, so a case chooses which releases are bare.
 */
class TeaPublicationNoSbomWalkUnitTest extends TeaPublicationServiceTestBase {

	private static final UUID OTHER_ORG = UUID.randomUUID();

	/** The releases the probe answers true for; every other release is bare. */
	private final Set<UUID> hasSbom = new HashSet<>();
	/** Every request the probe was asked, per release, in order. */
	private final Map<UUID, List<PublicationMergeRequest>> asked = new HashMap<>();
	/** The probe answers by (tldOnly, ignoreDev) of the request for a release in {@code byRequest}. */
	private final Map<UUID, Set<String>> lacking = new HashMap<>();

	@BeforeEach
	void probe() {
		when(releaseService.hasSbomForPublication(any(ReleaseData.class), any(PublicationMergeRequest.class)))
				.thenAnswer(inv -> {
					ReleaseData rd = inv.getArgument(0);
					PublicationMergeRequest req = inv.getArgument(1);
					asked.computeIfAbsent(rd.getUuid(), k -> new ArrayList<>()).add(req);
					if (lacking.containsKey(rd.getUuid())) return !lacking.get(rd.getUuid()).contains(shape(req));
					return hasSbom.contains(rd.getUuid());
				});
	}

	private static String shape(PublicationMergeRequest r) {
		return (r.tldOnly() ? "T" : "t") + (r.ignoreDev() ? "D" : "d");
	}

	private static TeaProfileData with(TeaProfileData p, TeaProductComponents mode) {
		p.setProductComponents(mode);
		return p;
	}

	private static TeaResolvedProfile publishWith() {
		return resolvedFromOrg(with(profile(TeaVisibility.PRIVATE), TeaProductComponents.PUBLISH_WITH_PRODUCT));
	}

	private ComponentData cdOf(ReleaseData rd) {
		return components.get(rd.getComponent());
	}

	/** A bare component release. */
	private ReleaseData bare(String name) {
		ComponentData cd = component(name, ComponentType.COMPONENT);
		resolutions.put(cd.getUuid(), resolvedFromOrg(profile));
		return release(cd, ReleaseLifecycle.ASSEMBLED, List.of());
	}

	/** A product release publishing its children with it, with an SBOM of its own (so it is never listed). */
	private ReleaseData product(String name, UUID... children) {
		ReleaseData p = productOver(name, publishWith(), List.of(children));
		hasSbom.add(p.getUuid());
		return p;
	}

	private List<UUID> walk(ReleaseData rd) {
		List<TeaReleaseWithoutSbom> rows = assertDoesNotThrow(() -> service.releasesWithoutSbom(rd.getUuid()));
		return rows.stream().map(TeaReleaseWithoutSbom::release).toList();
	}

	private static List<UUID> ids(ReleaseData... rds) {
		return Arrays.stream(rds).map(ReleaseData::getUuid).toList();
	}

	// ---------------------------------------------------------------- the owner of a child

	@Test
	void aChildPublishedWithThisProductIsListedAgain() {
		ReleaseData c = bare("c");
		ReleaseData p = product("p", c.getUuid());
		UUID hp = seedHead(cdOf(p), p.getUuid(), null, TeaPublicationState.PUBLISHED);
		seedHead(cdOf(c), c.getUuid(), hp, TeaPublicationState.PUBLISHED);

		assertEquals(ids(c), walk(p));
	}

	@Test
	void aNestedProductsChildrenAreComparedWithTheNestedProductsOwnPublication() {
		ReleaseData c = bare("c");
		ReleaseData n = product("n", c.getUuid());
		ReleaseData p = product("p", n.getUuid());
		UUID hp = seedHead(cdOf(p), p.getUuid(), null, TeaPublicationState.PUBLISHED);
		UUID hn = seedHead(cdOf(n), n.getUuid(), hp, TeaPublicationState.PUBLISHED);
		seedHead(cdOf(c), c.getUuid(), hn, TeaPublicationState.PUBLISHED);

		assertEquals(ids(c), walk(p));
	}

	@Test
	void aChildHeldByAnotherPublishedProductIsNotListedEvenWhenThisProductHasNoPublicationYet() {
		ReleaseData c = bare("c");
		ReleaseData q = product("q", c.getUuid());
		UUID hq = seedHead(cdOf(q), q.getUuid(), null, TeaPublicationState.PUBLISHED);
		seedHead(cdOf(c), c.getUuid(), hq, TeaPublicationState.PUBLISHED);
		ReleaseData p = product("p", c.getUuid());

		assertEquals(List.of(), walk(p));
	}

	@Test
	void aChildWhoseOwnerNoLongerListsItIsListed() {
		ReleaseData c = bare("c");
		ReleaseData q = product("q");
		UUID hq = seedHead(cdOf(q), q.getUuid(), null, TeaPublicationState.PUBLISHED);
		seedHead(cdOf(c), c.getUuid(), hq, TeaPublicationState.PUBLISHED);
		ReleaseData p = product("p", c.getUuid());

		assertEquals(ids(c), walk(p));
	}

	// ---------------------------------------------------------------- which releases are walked at all

	@Test
	void aProductOnlyProductListsItselfAndNoChild() {
		ReleaseData c = bare("c");
		ReleaseData p = productOver("p", resolvedFromOrg(with(profile(TeaVisibility.PRIVATE),
				TeaProductComponents.PRODUCT_ONLY)), List.of(c.getUuid()));

		assertEquals(ids(p), walk(p));
		hasSbom.add(p.getUuid());
		assertEquals(List.of(), walk(p));
	}

	@Test
	void aComponentReleaseWithParentReleasesIsNeverWalkedIntoThem() {
		ReleaseData c = bare("c");
		ReleaseData x = bare("x");
		resolutions.put(x.getComponent(), publishWith());
		setParents(x, List.of(c.getUuid()));

		assertEquals(ids(x), walk(x));
	}

	@Test
	void theWalkListsTheReleaseFirstThenTheChildrenInCascadeOrder() {
		ReleaseData c1 = bare("c1");
		ReleaseData c2 = bare("c2");
		ReleaseData p = productOver("p", publishWith(), List.of(c1.getUuid(), c2.getUuid()));
		assertEquals(ids(p, c1, c2), walk(p));
		TeaReleaseWithoutSbom row = service.releasesWithoutSbom(p.getUuid()).get(1);
		assertEquals(new TeaReleaseWithoutSbom(c1.getUuid(), "c1", "1.2.3", List.of(SbomProfileData.DEFAULT_NAME)), row);
	}

	@Test
	void aSkippedNestedProductIsNotWalkedIntoItsChildren() {
		ReleaseData c = bare("c");
		ReleaseData hidden = product("hidden", c.getUuid());
		seedHead(cdOf(hidden), hidden.getUuid(), UUID.randomUUID(), TeaPublicationState.HIDDEN);
		ReleaseData d = bare("d");
		ReleaseData direct = product("direct", d.getUuid());
		seedHead(cdOf(direct), direct.getUuid(), null, TeaPublicationState.PUBLISHED);
		ReleaseData p = product("p", hidden.getUuid(), direct.getUuid());

		assertEquals(List.of(), walk(p));
	}

	@Test
	void aReleaseWhoseResolutionIsMissingOrBelowItsMinimumLifecycleListsNothing() {
		ReleaseData a = bare("a");
		resolutions.remove(a.getComponent());
		assertEquals(List.of(), walk(a));
		ReleaseData b = bare("b");
		setLifecycle(b, ReleaseLifecycle.DRAFT);
		assertEquals(List.of(), walk(b));
	}

	// ---------------------------------------------------------------- the organization boundary

	@Test
	void aChildOfAnotherOrganizationOrWithoutAReadableRowIsNeverListed() {
		ReleaseData good = bare("good");
		ComponentData own = component("own", ComponentType.COMPONENT);
		resolutions.put(own.getUuid(), resolvedFromOrg(profile));
		ReleaseData foreignRelease = releaseIn(OTHER_ORG, own, ReleaseLifecycle.ASSEMBLED, List.of());
		ComponentData foreign = component("foreign", ComponentType.COMPONENT);
		foreign.setOrg(OTHER_ORG);
		resolutions.put(foreign.getUuid(), resolvedFromOrg(profile));
		ReleaseData foreignComponent = release(foreign, ReleaseLifecycle.ASSEMBLED, List.of());
		ComponentData gone = component("gone", ComponentType.COMPONENT);
		resolutions.put(gone.getUuid(), resolvedFromOrg(profile));
		ReleaseData noComponent = release(gone, ReleaseLifecycle.ASSEMBLED, List.of());
		components.remove(gone.getUuid());
		UUID unknown = UUID.randomUUID();
		ReleaseData p = product("p", foreignRelease.getUuid(), foreignComponent.getUuid(), noComponent.getUuid(), unknown,
				good.getUuid());

		assertEquals(ids(good), walk(p));
	}

	@Test
	void aParentEntryNamingNoReleaseIsSkippedWithoutALookup() {
		ReleaseData good = bare("good");
		ReleaseData p = product("p");
		Release row = releaseRows.get(p.getUuid());
		ReleaseData d = ReleaseData.dataFromRecord(row);
		d.setParentReleases(new java.util.LinkedList<>(Arrays.asList(ParentRelease.minimalParentReleaseFactory(null),
				ParentRelease.minimalParentReleaseFactory(good.getUuid()))));
		row.setRecordData(io.reliza.common.Utils.dataToRecord(d));
		when(shared.getReleaseData(isNull())).thenThrow(new IllegalStateException("a lookup of no release"));

		assertEquals(ids(good), walk(p));
	}

	// ---------------------------------------------------------------- the depth limit

	/** A chain of products P0 .. P{n}; {@code leafAt} products get one bare leaf each. Returns the chain. */
	private List<ReleaseData> chain(int n, Map<Integer, ReleaseData> leaves) {
		List<ReleaseData> products = new ArrayList<>();
		ReleaseData next = null;
		for (int i = n; i >= 0; i--) {
			List<UUID> kids = new ArrayList<>();
			if (null != next) kids.add(next.getUuid());
			if (leaves.containsKey(i)) kids.add(leaves.get(i).getUuid());
			next = product("p" + i, kids.toArray(new UUID[0]));
			products.add(0, next);
		}
		return products;
	}

	@Test
	void theWalkGoesToTheCascadesDepthLimitAndNoFurther() {
		ReleaseData atLimit = bare("atLimit");
		ReleaseData beyond = bare("beyond");
		// the top product's children are at depth 1: the children of P15 are at depth 16 (listed), those of P16 at 17
		List<ReleaseData> ps = chain(16, Map.of(15, atLimit, 16, beyond));

		assertEquals(ids(atLimit), walk(ps.get(0)));
		assertEquals(TeaPublicationService.MAX_CASCADE_DEPTH, 16);
	}

	// ---------------------------------------------------------------- the recipes a child is asked with

	@Test
	void aChildIsAskedWithItsCascadeRecipeCappedByItsOwnSettingsNotTheProductsOwn() {
		ReleaseData c = bare("c");
		ReleaseData p = product("p", c.getUuid());
		recipe(cdOf(p).getUuid()).setInternalMetadata(SbomInternalMetadata.INCLUDE);
		recipe(cdOf(c).getUuid()).setInternalMetadata(SbomInternalMetadata.EXCLUDE);

		assertEquals(ids(c), walk(p));
		PublicationMergeRequest expected = TeaPublicationService.mergeRequestOf(
				TeaPublicationService.cascadeRecipe(recipe(cdOf(p).getUuid()), SbomInternalMetadata.EXCLUDE));
		assertEquals(List.of(expected), asked.get(c.getUuid()));
		assertEquals(List.of(TeaPublicationService.mergeRequestOf(recipe(cdOf(p).getUuid()))), asked.get(p.getUuid()));
	}

	@Test
	void aNestedProductsChildrenAreAskedWithTheTopProductsRecipesNotTheNestedProductsCappedOnes() {
		ReleaseData c = bare("c");
		ReleaseData n = product("n", c.getUuid());
		ReleaseData p = product("p", n.getUuid());
		recipe(cdOf(p).getUuid()).setInternalMetadata(SbomInternalMetadata.INCLUDE);
		recipe(cdOf(n).getUuid()).setInternalMetadata(SbomInternalMetadata.EXCLUDE);
		recipe(cdOf(c).getUuid()).setInternalMetadata(SbomInternalMetadata.INCLUDE);

		assertEquals(ids(c), walk(p));
		PublicationMergeRequest expected = TeaPublicationService.mergeRequestOf(
				TeaPublicationService.cascadeRecipe(recipe(cdOf(p).getUuid()), SbomInternalMetadata.INCLUDE));
		assertEquals(List.of(expected), asked.get(c.getUuid()));
	}

	// ---------------------------------------------------------------- the names of a row

	@Test
	void aRowNamesExactlyTheNamesWithoutAnSbomInProfileOrder() {
		ReleaseData c = bare("c");
		ReleaseData p = product("p", c.getUuid());
		TeaProfileData product = resolutions.get(cdOf(p).getUuid()).profile();
		profiles(product, "default", "top", "third");
		SbomProfileData top = recipe(cdOf(p).getUuid(), "top");
		top.setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
		SbomProfileData third = recipe(cdOf(p).getUuid(), "third");
		third.setComponentScope(SbomComponentScope.RUNTIME_ONLY);
		for (UUID comp : List.of(cdOf(c).getUuid())) {
			recipe(comp, "top").setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
			recipe(comp, "third").setComponentScope(SbomComponentScope.RUNTIME_ONLY);
		}
		profiles(resolutions.get(cdOf(c).getUuid()).profile(), "default", "top", "third");
		lacking.put(c.getUuid(), Set.of("td", "tD"));

		List<TeaReleaseWithoutSbom> rows = service.releasesWithoutSbom(p.getUuid());

		assertEquals(1, rows.size(), rows.toString());
		assertEquals(new TeaReleaseWithoutSbom(c.getUuid(), "c", "1.2.3", List.of("default", "third")), rows.get(0));
	}

	@Test
	void aChildWhoseOwnResolutionIsMissingIsNotListedAndFailsNothing() {
		ReleaseData c = bare("c");
		ReleaseData good = bare("good");
		ReleaseData p = product("p", c.getUuid(), good.getUuid());
		resolutions.remove(c.getComponent());

		assertEquals(ids(good), walk(p));
	}
}
