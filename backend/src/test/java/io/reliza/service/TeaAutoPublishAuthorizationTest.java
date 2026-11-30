/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublish;
import io.reliza.model.TeaProfileData.TeaAutoPublishStamp;
import io.reliza.model.TeaProfileData.TeaAutoPublishState;
import io.reliza.model.TeaProfileData.TeaComponentProfileMode;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaTei;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.TeaAutoPublishAuthorization.TeaAutoPublishBlock;
import io.reliza.service.TeaAutoPublishAuthorization.TeaAutoPublishBlockReason;
import io.reliza.service.TeaAutoPublishAuthorization.TeaAutoPublishStale;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;

/**
 * Task FDAW-36 (FDAW-25 row 31, REQ-5): the stamp of publish at shipped and the one predicate,
 * with no Spring. {@code parentLookup} is a map from a row's scope to its parent resolution:
 * COMPONENT under the perspective row, PERSPECTIVE under the organization row, ORGANIZATION under
 * the built-in defaults.
 */
class TeaAutoPublishAuthorizationTest {

	private final UUID org = UUID.randomUUID();
	private final UUID perspective = UUID.randomUUID();
	private final UUID component = UUID.randomUUID();
	private final UUID holder = UUID.randomUUID();
	private final Map<TeaProfileScope, TeaResolvedProfile> parents = new EnumMap<>(TeaProfileScope.class);
	private final Function<TeaProfileData, TeaResolvedProfile> lookup = r -> parents.get(r.getScope());

	@BeforeEach
	void defaults() {
		parents.put(TeaProfileScope.ORGANIZATION, new TeaResolvedProfile(TeaResolutionStatus.RESOLVED,
				TeaProfileSource.DEFAULT, null, TeaProfileData.builtInDefault(org), List.of()));
	}

	/** A firing-shaped row at the scope, wide enough that every narrowing has room. */
	private TeaProfileData row(TeaProfileScope scope) {
		TeaProfileData d = new TeaProfileData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org);
		d.setScope(scope);
		if (TeaProfileScope.PERSPECTIVE == scope) d.setObject(perspective);
		if (TeaProfileScope.COMPONENT == scope) {
			d.setObject(component);
			d.setMode(TeaComponentProfileMode.OVERRIDE);
		}
		d.setPublishing(TeaPublishing.ENABLED);
		d.setAutoPublish(TeaAutoPublish.AT_SHIPPED);
		d.setVisibility(TeaVisibility.PUBLIC);
		d.setRawArtifacts(TeaRawArtifacts.NON_BOM);
		d.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT);
		d.setMinimumLifecycle(ReleaseLifecycle.ASSEMBLED);
		d.setTei(TeaTei.UUID);
		d.setTeiDomain("products.example.com");
		d.setProfiles(List.of("default", "fda-premarket"));
		return d;
	}

	/** A holder's own stamp over the row as it is now. */
	private TeaProfileData stamped(TeaProfileData d) {
		d.setAutoPublishStamp(new TeaAutoPublishStamp(TeaAutoPublishAuthorization.hashOf(d), holder,
				TeaGrantBasis.ORG_ADMIN, "2026-11-10T00:00:00Z", null));
		return d;
	}

	/** The parent's stamp carried onto the child, naming the parent row. */
	private TeaProfileData carried(TeaProfileData child, TeaProfileData parent) {
		TeaAutoPublishStamp ps = parent.getAutoPublishStamp();
		child.setAutoPublishStamp(new TeaAutoPublishStamp(TeaAutoPublishAuthorization.hashOf(child), ps.by(),
				ps.basis(), ps.at(), parent.getUuid()));
		return child;
	}

	private void parentOf(TeaProfileScope scope, TeaProfileData parent, TeaProfileSource source) {
		parents.put(scope, new TeaResolvedProfile(TeaResolutionStatus.RESOLVED, source, parent.getObject(), parent,
				List.of()));
	}

	private TeaResolvedProfile resolved(TeaProfileSource source, TeaProfileData p) {
		return new TeaResolvedProfile(TeaResolutionStatus.RESOLVED, source, p.getObject(), p, List.of());
	}

	private static String hash(TeaProfileData d) {
		return TeaAutoPublishAuthorization.hashOf(d);
	}

	// ---- hashOf ----

	@Test
	void equalContentHashesEqualOnEveryCallAndOnACopy() {
		TeaProfileData a = row(TeaProfileScope.COMPONENT);
		TeaProfileData b = row(TeaProfileScope.COMPONENT);
		b.setRevision(7);
		assertEquals(hash(a), hash(b), "the uuid and the revision are not content");
		assertEquals(hash(a), hash(a));
		assertEquals(hash(a), hash(a.copy()));
		stamped(a);
		assertEquals(hash(a), hash(a.copy()), "the stamp is not hashed");
	}

	@Test
	void anAbsentAutoPublishHashesAsDisabled() {
		TeaProfileData a = row(TeaProfileScope.ORGANIZATION);
		TeaProfileData b = row(TeaProfileScope.ORGANIZATION);
		a.setAutoPublish(null);
		b.setAutoPublish(TeaAutoPublish.DISABLED);
		assertEquals(hash(a), hash(b));
	}

	@Test
	void eachContentFieldAndTheOwnerMoveTheHash() {
		List<Consumer<TeaProfileData>> changes = new ArrayList<>(List.of(
				d -> d.setPublishing(TeaPublishing.DISABLED),
				d -> d.setAutoPublish(TeaAutoPublish.DISABLED),
				d -> d.setVisibility(TeaVisibility.PRIVATE),
				d -> d.setRawArtifacts(TeaRawArtifacts.ALL),
				d -> d.setProductComponents(TeaProductComponents.PRODUCT_ONLY),
				d -> d.setMinimumLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY),
				d -> d.setTei(TeaTei.DISABLED),
				d -> d.setTeiDomain("other.example.com"),
				d -> d.setProfiles(List.of("default", "fda-premarket", "more")),
				d -> d.setProfiles(List.of("default")),
				d -> d.setProfiles(List.of("fda-premarket", "default")),
				d -> d.setMode(TeaComponentProfileMode.FOLLOW_PERSPECTIVE),
				d -> d.setFollowedPerspective(perspective),
				d -> d.setOrg(UUID.randomUUID()),
				d -> d.setScope(TeaProfileScope.PERSPECTIVE),
				d -> d.setObject(UUID.randomUUID())));
		String base = hash(row(TeaProfileScope.COMPONENT));
		for (int i = 0; i < changes.size(); i++) {
			TeaProfileData d = row(TeaProfileScope.COMPONENT);
			changes.get(i).accept(d);
			assertNotEquals(base, hash(d), "change " + i + " must move the hash");
		}
	}

	// ---- matches ----

	@Test
	void matchesNeedsAStampWithABasisAndTheRowsHash() {
		TeaProfileData d = row(TeaProfileScope.ORGANIZATION);
		String h = hash(d);
		assertFalse(TeaAutoPublishAuthorization.matches(null, d));
		assertFalse(TeaAutoPublishAuthorization.matches(new TeaAutoPublishStamp(h, holder, null, "t", null), d));
		assertFalse(TeaAutoPublishAuthorization.matches(
				new TeaAutoPublishStamp(null, holder, TeaGrantBasis.ORG_ADMIN, "t", null), d));
		TeaProfileData other = row(TeaProfileScope.PERSPECTIVE);
		assertFalse(TeaAutoPublishAuthorization.matches(
				new TeaAutoPublishStamp(hash(other), holder, TeaGrantBasis.ORG_ADMIN, "t", null), d));
		assertTrue(TeaAutoPublishAuthorization.matches(
				new TeaAutoPublishStamp(h, holder, TeaGrantBasis.PUBLISH_EXTERNALLY, "t", null), d));
	}

	// ---- narrows ----

	private List<Consumer<TeaProfileData>> narrowings() {
		return List.of(
				d -> d.setVisibility(TeaVisibility.PRIVATE),
				d -> d.setRawArtifacts(TeaRawArtifacts.NONE),
				d -> d.setMinimumLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY),
				d -> d.setProductComponents(TeaProductComponents.PRODUCT_ONLY),
				d -> d.setProfiles(List.of("fda-premarket")),
				d -> d.setProfiles(List.of("fda-premarket", "default")));
	}

	@Test
	void eachAllowedDifferenceNarrowsAloneAndAllTogether() {
		TeaProfileData parent = row(TeaProfileScope.ORGANIZATION);
		assertTrue(TeaAutoPublishAuthorization.narrows(row(TeaProfileScope.COMPONENT), parent), "equal narrows");
		TeaProfileData all = row(TeaProfileScope.COMPONENT);
		List<Consumer<TeaProfileData>> ns = narrowings();
		for (int i = 0; i < ns.size(); i++) {
			TeaProfileData child = row(TeaProfileScope.COMPONENT);
			ns.get(i).accept(child);
			assertTrue(TeaAutoPublishAuthorization.narrows(child, parent), "narrowing " + i);
			if (i < 4) ns.get(i).accept(all);
		}
		all.setProfiles(List.of("default"));
		assertTrue(TeaAutoPublishAuthorization.narrows(all, parent));
	}

	@Test
	void eachReverseDifferenceDoesNotNarrow() {
		// the parent at the narrow end of every field, so each child widens one
		TeaProfileData parent = row(TeaProfileScope.ORGANIZATION);
		parent.setVisibility(TeaVisibility.PRIVATE);
		parent.setRawArtifacts(TeaRawArtifacts.NONE);
		parent.setMinimumLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY);
		parent.setProductComponents(TeaProductComponents.PRODUCT_ONLY);
		List<Consumer<TeaProfileData>> widenings = List.of(
				d -> d.setVisibility(TeaVisibility.PUBLIC),
				d -> d.setRawArtifacts(TeaRawArtifacts.NON_BOM),
				d -> d.setRawArtifacts(TeaRawArtifacts.ALL),
				d -> d.setMinimumLifecycle(ReleaseLifecycle.READY_TO_SHIP),
				d -> d.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT),
				d -> d.setProfiles(List.of("default", "fda-premarket", "other")),
				d -> d.setTei(TeaTei.DISABLED),
				d -> d.setTeiDomain("other.example.com"));
		for (int i = 0; i < widenings.size(); i++) {
			TeaProfileData child = row(TeaProfileScope.COMPONENT);
			child.setVisibility(TeaVisibility.PRIVATE);
			child.setRawArtifacts(TeaRawArtifacts.NONE);
			child.setMinimumLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY);
			child.setProductComponents(TeaProductComponents.PRODUCT_ONLY);
			assertTrue(TeaAutoPublishAuthorization.narrows(child, parent), "the baseline of case " + i);
			widenings.get(i).accept(child);
			assertFalse(TeaAutoPublishAuthorization.narrows(child, parent), "widening " + i);
		}
	}

	@Test
	void underAnAllParentBothLowerRawArtifactsNarrow() {
		// mutation (FDAW-55): the rank of ALL is above NON_BOM and NONE, not only NON_BOM above NONE
		TeaProfileData parent = row(TeaProfileScope.ORGANIZATION);
		parent.setRawArtifacts(TeaRawArtifacts.ALL);
		for (TeaRawArtifacts lower : List.of(TeaRawArtifacts.NON_BOM, TeaRawArtifacts.NONE)) {
			TeaProfileData child = row(TeaProfileScope.COMPONENT);
			child.setRawArtifacts(lower);
			assertTrue(TeaAutoPublishAuthorization.narrows(child, parent), lower + " under ALL");
		}
	}

	@Test
	void aRowThatIsNotFiringShapedNeverNarrowsNorIsNarrowed() {
		TeaProfileData parent = row(TeaProfileScope.ORGANIZATION);
		TeaProfileData child = row(TeaProfileScope.COMPONENT);
		child.setAutoPublish(TeaAutoPublish.DISABLED);
		assertFalse(TeaAutoPublishAuthorization.narrows(child, parent));
		child = row(TeaProfileScope.COMPONENT);
		child.setPublishing(TeaPublishing.DISABLED);
		assertFalse(TeaAutoPublishAuthorization.narrows(child, parent));
		parent.setAutoPublish(TeaAutoPublish.DISABLED);
		assertFalse(TeaAutoPublishAuthorization.narrows(row(TeaProfileScope.COMPONENT), parent));
		parent = row(TeaProfileScope.ORGANIZATION);
		parent.setPublishing(TeaPublishing.DISABLED);
		assertFalse(TeaAutoPublishAuthorization.narrows(row(TeaProfileScope.COMPONENT), parent));
	}

	// ---- staleReason, valid ----

	@Test
	void anOwnStampThatMatchesIsValid() {
		TeaProfileData d = stamped(row(TeaProfileScope.ORGANIZATION));
		assertEquals(Optional.empty(), TeaAutoPublishAuthorization.staleReason(d, lookup));
		assertTrue(TeaAutoPublishAuthorization.valid(d, lookup));
		assertTrue(TeaAutoPublishAuthorization.fires(d, lookup));
	}

	@Test
	void noStampIsAbsentAndAnEditIsChanged() {
		TeaProfileData d = row(TeaProfileScope.ORGANIZATION);
		assertEquals(Optional.of(TeaAutoPublishStale.ABSENT), TeaAutoPublishAuthorization.staleReason(d, lookup));
		stamped(d);
		d.setRawArtifacts(TeaRawArtifacts.ALL);
		assertEquals(Optional.of(TeaAutoPublishStale.CHANGED), TeaAutoPublishAuthorization.staleReason(d, lookup));
		assertFalse(TeaAutoPublishAuthorization.fires(d, lookup));
	}

	@Test
	void aStampCopiedToAnotherOwnerIsChanged() {
		TeaProfileData source = stamped(row(TeaProfileScope.COMPONENT));
		TeaProfileData other = row(TeaProfileScope.COMPONENT);
		other.setObject(UUID.randomUUID());
		other.setAutoPublishStamp(source.getAutoPublishStamp());
		assertEquals(Optional.of(TeaAutoPublishStale.CHANGED), TeaAutoPublishAuthorization.staleReason(other, lookup));
	}

	@Test
	void aCarriedStampFollowsTwoHops() {
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		parentOf(TeaProfileScope.PERSPECTIVE, o, TeaProfileSource.ORGANIZATION);
		TeaProfileData p = row(TeaProfileScope.PERSPECTIVE);
		p.setVisibility(TeaVisibility.PRIVATE);
		carried(p, o);
		parentOf(TeaProfileScope.COMPONENT, p, TeaProfileSource.PERSPECTIVE);
		TeaProfileData c = row(TeaProfileScope.COMPONENT);
		c.setVisibility(TeaVisibility.PRIVATE);
		c.setRawArtifacts(TeaRawArtifacts.NONE);
		carried(c, p);
		assertTrue(TeaAutoPublishAuthorization.valid(p, lookup));
		assertTrue(TeaAutoPublishAuthorization.valid(c, lookup));

		o.setAutoPublish(TeaAutoPublish.DISABLED);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(p, lookup));
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(c, lookup), "two hops: the component goes stale too");
	}

	@Test
	void aParentThatIsNoLongerTheResolutionIsGone() {
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		TeaProfileData c = carried(row(TeaProfileScope.COMPONENT), o);
		parentOf(TeaProfileScope.COMPONENT, o, TeaProfileSource.ORGANIZATION);
		assertTrue(TeaAutoPublishAuthorization.valid(c, lookup));

		TeaProfileData p = stamped(row(TeaProfileScope.PERSPECTIVE));
		parentOf(TeaProfileScope.COMPONENT, p, TeaProfileSource.PERSPECTIVE);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_GONE), TeaAutoPublishAuthorization.staleReason(c, lookup),
				"the component's perspectives moved");
		parents.put(TeaProfileScope.COMPONENT, parents.get(TeaProfileScope.ORGANIZATION));
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_GONE), TeaAutoPublishAuthorization.staleReason(c, lookup),
				"the parent row was deleted: the defaults resolve");
		parents.put(TeaProfileScope.COMPONENT, new TeaResolvedProfile(TeaResolutionStatus.CONFLICT,
				TeaProfileSource.PERSPECTIVE, null, null, List.of()));
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_GONE), TeaAutoPublishAuthorization.staleReason(c, lookup));
		parents.remove(TeaProfileScope.COMPONENT);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_GONE), TeaAutoPublishAuthorization.staleReason(c, lookup));
	}

	@Test
	void aParentThatIsStaleOrDisabledIsNotFiring() {
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		TeaProfileData c = carried(row(TeaProfileScope.COMPONENT), o);
		parentOf(TeaProfileScope.COMPONENT, o, TeaProfileSource.ORGANIZATION);
		o.setPublishing(TeaPublishing.DISABLED);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(c, lookup));
		o.setPublishing(TeaPublishing.ENABLED);
		o.setRawArtifacts(TeaRawArtifacts.ALL);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(c, lookup), "a hand edit of the parent makes it CHANGED");
	}

	@Test
	void aRowStampedOverItsDisabledContentDoesNotFire() {
		// mutation (FDAW-55): a parent whose stamp matches but which is not ENABLED and AT_SHIPPED does not fire
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		TeaProfileData c = carried(row(TeaProfileScope.COMPONENT), o);
		parentOf(TeaProfileScope.COMPONENT, o, TeaProfileSource.ORGANIZATION);
		o.setAutoPublish(TeaAutoPublish.DISABLED);
		stamped(o);
		assertEquals(Optional.empty(), TeaAutoPublishAuthorization.staleReason(o, lookup), "the parent's own stamp matches");
		assertFalse(TeaAutoPublishAuthorization.fires(o, lookup), "a matching stamp alone does not fire");
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(c, lookup));
	}

	@Test
	void aParentRestampedWithANameAddedKeepsASubsetChildAndDropsAWiderOne() {
		// F-22: the parent re-stamped by a holder, with a name added
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		parentOf(TeaProfileScope.PERSPECTIVE, o, TeaProfileSource.ORGANIZATION);
		TeaProfileData subset = carried(row(TeaProfileScope.PERSPECTIVE), o);
		o.setProfiles(List.of("default", "fda-premarket", "third"));
		stamped(o);
		assertTrue(TeaAutoPublishAuthorization.valid(subset, lookup), "a subset of the names stays valid");

		o.setProfiles(List.of("default", "third"));
		stamped(o);
		assertEquals(Optional.of(TeaAutoPublishStale.NOT_NARROWER),
				TeaAutoPublishAuthorization.staleReason(subset, lookup), "fda-premarket is no longer the parent's");

		o.setProfiles(List.of("default", "fda-premarket", "third"));
		stamped(o);
		o.setAutoPublish(TeaAutoPublish.DISABLED);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(subset, lookup));
	}

	@Test
	void aThirdCarriedHopIsNotFollowed() {
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		TeaProfileData p = carried(row(TeaProfileScope.PERSPECTIVE), o);
		TeaProfileData c = carried(row(TeaProfileScope.COMPONENT), p);
		parentOf(TeaProfileScope.COMPONENT, p, TeaProfileSource.PERSPECTIVE);
		parentOf(TeaProfileScope.PERSPECTIVE, o, TeaProfileSource.ORGANIZATION);
		// an organization row that claims to be carried has nowhere to come from
		TeaProfileData ghost = stamped(row(TeaProfileScope.ORGANIZATION));
		o.setAutoPublishStamp(new TeaAutoPublishStamp(hash(o), holder, TeaGrantBasis.ORG_ADMIN, "t", ghost.getUuid()));
		parentOf(TeaProfileScope.ORGANIZATION, ghost, TeaProfileSource.ORGANIZATION);
		assertEquals(Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING),
				TeaAutoPublishAuthorization.staleReason(c, lookup));
	}

	// ---- stateOf ----

	@Test
	void stateOfMapsOffArmedAndNeedsConfirmation() {
		TeaProfileData d = row(TeaProfileScope.ORGANIZATION);
		d.setAutoPublish(TeaAutoPublish.DISABLED);
		assertEquals(TeaAutoPublishState.OFF, TeaAutoPublishAuthorization.stateOf(d, lookup));
		assertEquals(TeaAutoPublishState.OFF,
				TeaAutoPublishAuthorization.stateOf(TeaProfileData.builtInDefault(org), lookup), "the defaults");
		d.setAutoPublish(TeaAutoPublish.AT_SHIPPED);
		assertEquals(TeaAutoPublishState.NEEDS_CONFIRMATION, TeaAutoPublishAuthorization.stateOf(d, lookup));
		stamped(d);
		assertEquals(TeaAutoPublishState.ARMED, TeaAutoPublishAuthorization.stateOf(d, lookup));
		d.setPublishing(TeaPublishing.DISABLED);
		assertEquals(TeaAutoPublishState.OFF, TeaAutoPublishAuthorization.stateOf(d, lookup));
	}

	@Test
	void aBlockCarriesAStaleWordExactlyWhenItIsStale() {
		assertThrows(IllegalArgumentException.class,
				() -> new TeaAutoPublishBlock(TeaAutoPublishBlockReason.CONFLICT, TeaAutoPublishStale.CHANGED));
		assertThrows(IllegalArgumentException.class,
				() -> new TeaAutoPublishBlock(TeaAutoPublishBlockReason.STALE, null));
		assertEquals("CHANGED",
				new TeaAutoPublishBlock(TeaAutoPublishBlockReason.STALE, TeaAutoPublishStale.CHANGED).word());
	}

	@Test
	void eligibleRefusesOnlyABoardDocument() {
		ComponentData cd = new ComponentData();
		for (ComponentKind k : ComponentKind.values()) {
			cd.setKind(k);
			assertEquals(ComponentKind.BOARD_DOCUMENT != k, TeaAutoPublishAuthorization.eligible(cd), k.name());
		}
	}

	// ---- blockOf ----

	private ReleaseData shipped() {
		ReleaseData rd = new ReleaseData();
		rd.setLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY);
		return rd;
	}

	private ComponentData generic() {
		ComponentData cd = new ComponentData();
		cd.setUuid(component);
		cd.setOrg(org);
		return cd;
	}

	private TeaResolvedProfile firing() {
		return resolved(TeaProfileSource.ORGANIZATION, stamped(row(TeaProfileScope.ORGANIZATION)));
	}

	private Optional<TeaAutoPublishBlock> blockOf(ReleaseData rd, ComponentData cd, TeaResolvedProfile r) {
		return TeaAutoPublishAuthorization.blockOf(rd, cd, r, lookup);
	}

	private void blocks(TeaAutoPublishBlockReason reason, Optional<TeaAutoPublishBlock> b) {
		assertTrue(b.isPresent(), "expected " + reason);
		assertEquals(reason, b.get().reason());
		assertEquals(null, b.get().stale());
		assertEquals(reason.name(), b.get().word());
	}

	@Test
	void theReleaseHalfComesFirstInItsOrder() {
		ReleaseData rd = shipped();
		rd.setLifecycle(ReleaseLifecycle.READY_TO_SHIP);
		blocks(TeaAutoPublishBlockReason.BELOW_SHIPPED, blockOf(rd, generic(), firing()));

		rd = shipped();
		rd.setStatus(ReleaseStatus.ARCHIVED);
		blocks(TeaAutoPublishBlockReason.ARCHIVED, blockOf(rd, generic(), firing()));

		ComponentData cd = generic();
		cd.setStatus(StatusEnum.ARCHIVED);
		blocks(TeaAutoPublishBlockReason.ARCHIVED, blockOf(shipped(), cd, firing()));

		cd = generic();
		cd.setKind(ComponentKind.BOARD_DOCUMENT);
		blocks(TeaAutoPublishBlockReason.INELIGIBLE, blockOf(shipped(), cd, firing()));
	}

	@Test
	void theProfileHalfInItsOrder() {
		blocks(TeaAutoPublishBlockReason.CONFLICT, blockOf(shipped(), generic(),
				new TeaResolvedProfile(TeaResolutionStatus.CONFLICT, TeaProfileSource.PERSPECTIVE, null, null, List.of())));
		blocks(TeaAutoPublishBlockReason.CONFLICT, blockOf(shipped(), generic(),
				new TeaResolvedProfile(TeaResolutionStatus.RESOLVED, TeaProfileSource.ORGANIZATION, null, null, List.of())));
		blocks(TeaAutoPublishBlockReason.CONFLICT, blockOf(shipped(), generic(), null));
		// the defaults never fire, even made firing-shaped and stamped by hand
		blocks(TeaAutoPublishBlockReason.DEFAULT, blockOf(shipped(), generic(),
				resolved(TeaProfileSource.DEFAULT, stamped(row(TeaProfileScope.ORGANIZATION)))));

		TeaProfileData d = stamped(row(TeaProfileScope.ORGANIZATION));
		d.setPublishing(TeaPublishing.DISABLED);
		blocks(TeaAutoPublishBlockReason.PUBLISHING_DISABLED,
				blockOf(shipped(), generic(), resolved(TeaProfileSource.ORGANIZATION, d)));
		d = stamped(row(TeaProfileScope.ORGANIZATION));
		d.setAutoPublish(TeaAutoPublish.DISABLED);
		blocks(TeaAutoPublishBlockReason.AUTO_PUBLISH_DISABLED,
				blockOf(shipped(), generic(), resolved(TeaProfileSource.ORGANIZATION, d)));
		d.setAutoPublish(null);
		blocks(TeaAutoPublishBlockReason.AUTO_PUBLISH_DISABLED,
				blockOf(shipped(), generic(), resolved(TeaProfileSource.ORGANIZATION, d)));
	}

	@ParameterizedTest
	@EnumSource(TeaAutoPublishStale.class)
	void eachStaleWordBlocksAsStale(TeaAutoPublishStale word) {
		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		parentOf(TeaProfileScope.COMPONENT, o, TeaProfileSource.ORGANIZATION);
		TeaProfileData c = carried(row(TeaProfileScope.COMPONENT), o);
		switch (word) {
			case ABSENT -> c.setAutoPublishStamp(null);
			case CHANGED -> c.setRawArtifacts(TeaRawArtifacts.NONE);
			case PARENT_GONE -> parents.put(TeaProfileScope.COMPONENT, parents.get(TeaProfileScope.ORGANIZATION));
			case PARENT_NOT_FIRING -> o.setAutoPublish(TeaAutoPublish.DISABLED);
			case NOT_NARROWER -> {
				o.setRawArtifacts(TeaRawArtifacts.NONE);
				stamped(o);
			}
		}
		Optional<TeaAutoPublishBlock> b = blockOf(shipped(), generic(), resolved(TeaProfileSource.COMPONENT, c));
		assertTrue(b.isPresent());
		assertEquals(TeaAutoPublishBlockReason.STALE, b.get().reason());
		assertEquals(word, b.get().stale());
		assertEquals(word.name(), b.get().word());
	}

	@Test
	void aValidStampOnAShippedReleasePublishes() {
		assertEquals(Optional.empty(), blockOf(shipped(), generic(), firing()));
		ReleaseData eos = shipped();
		eos.setLifecycle(ReleaseLifecycle.END_OF_SUPPORT);
		assertEquals(Optional.empty(), blockOf(eos, generic(), firing()));
		// a followed perspective's row is judged as that row
		assertEquals(Optional.empty(), blockOf(shipped(), generic(),
				resolved(TeaProfileSource.FOLLOWED_PERSPECTIVE, stamped(row(TeaProfileScope.PERSPECTIVE)))));
	}

	@Test
	void theResolverFormReadsNothingWhenTheReleaseHalfBlocks() {
		TeaProfileResolver resolver = mock(TeaProfileResolver.class);
		ReleaseData rd = shipped();
		rd.setLifecycle(ReleaseLifecycle.ASSEMBLED);
		blocks(TeaAutoPublishBlockReason.BELOW_SHIPPED, TeaAutoPublishAuthorization.blockOf(rd, generic(), resolver));
		verify(resolver, never()).resolveForComponent(any());

		TeaProfileData o = stamped(row(TeaProfileScope.ORGANIZATION));
		TeaProfileData c = carried(row(TeaProfileScope.COMPONENT), o);
		ComponentData cd = generic();
		when(resolver.resolveForComponent(cd)).thenReturn(resolved(TeaProfileSource.COMPONENT, c));
		when(resolver.parentOfScope(org, TeaProfileScope.COMPONENT, component))
				.thenReturn(resolved(TeaProfileSource.ORGANIZATION, o));
		assertEquals(Optional.empty(), TeaAutoPublishAuthorization.blockOf(shipped(), cd, resolver));
		o.setAutoPublish(TeaAutoPublish.DISABLED);
		assertEquals(TeaAutoPublishStale.PARENT_NOT_FIRING,
				TeaAutoPublishAuthorization.blockOf(shipped(), cd, resolver).orElseThrow().stale());
	}
}
