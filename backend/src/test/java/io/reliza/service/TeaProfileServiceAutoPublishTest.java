/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.oss.LicensingConstants;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.TeaProfile;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublish;
import io.reliza.model.TeaProfileData.TeaAutoPublishStamp;
import io.reliza.model.TeaProfileData.TeaAutoPublishState;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaTei;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.TeaProfileInputDto;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService.TeaCaller;

/**
 * Task FDAW-36 (FDAW-25 row 9 (a) to (e), REQ-5): the save rule of publish at shipped over every
 * save, on the in-memory repository of the base. The parent of the component's row is what the mocked
 * resolver's {@code parentOfScope} answers: the built-in defaults unless a case stores and points at a
 * firing organization row. Also {@code fires} and {@code autoPublishState} (row 31's agreement).
 */
class TeaProfileServiceAutoPublishTest extends TeaProfileServiceTestBase {

	private static final String REFUSAL = "Turning on \"publish at shipped\", or changing what it publishes, needs the "
			+ "Publish Externally (TEA) permission on this %s; set autoPublish to DISABLED to save the other fields";

	private final UUID holder = UUID.randomUUID();
	private final UUID otherHolder = UUID.randomUUID();
	private final WhoUpdated byHolder = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, holder, null);
	private final WhoUpdated byOther = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, otherHolder, null);
	private final WhoUpdated byAdmin = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), null);

	private final Function<TeaProfileData, TeaResolvedProfile> lookup =
			r -> resolver.parentOfScope(r.getOrg(), r.getScope(), r.getObject());

	private static TeaProfileInputDto.TeaProfileInputDtoBuilder firing(TeaProfileInputDto in) {
		return in.toBuilder().publishing(TeaPublishing.ENABLED).autoPublish(TeaAutoPublish.AT_SHIPPED);
	}

	/** The parent a narrowing child is measured against: PUBLIC, NON_BOM, ASSEMBLED, PUBLISH_WITH_PRODUCT. */
	private TeaProfileInputDto.TeaProfileInputDtoBuilder wideOrg() {
		return firing(full()).visibility(TeaVisibility.PUBLIC).rawArtifacts(TeaRawArtifacts.NON_BOM)
				.profiles(names("default", "fda-premarket"));
	}

	/** The names as the edition stores them: ReARM CE keeps only {@code default}. */
	private static List<String> names(String... names) {
		return LicensingConstants.isOssEdition() ? List.of("default") : List.of(names);
	}

	/** Every narrowing of {@link #wideOrg} at once. */
	private TeaProfileInputDto.TeaProfileInputDtoBuilder narrowChild() {
		return firing(override()).visibility(TeaVisibility.PRIVATE).rawArtifacts(TeaRawArtifacts.NONE)
				.minimumLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY)
				.productComponents(TeaProductComponents.PRODUCT_ONLY).profiles(names("fda-premarket"));
	}

	/** Saves the organization row as an org admin and makes it the component's parent resolution. */
	private TeaProfileData parentOrg(TeaProfileInputDto in) throws RelizaException {
		TeaProfileData o = service.saveProfile(org, TeaProfileScope.ORGANIZATION, null, in, TeaCaller.ORG_ADMIN, byHolder);
		pointParentAt(o);
		return o;
	}

	private void pointParentAt(TeaProfileData o) {
		when(resolver.parentOfScope(org, TeaProfileScope.COMPONENT, cd.getUuid()))
				.thenAnswer(inv -> new TeaResolvedProfile(TeaResolutionStatus.RESOLVED, TeaProfileSource.ORGANIZATION, null,
						service.getProfile(org, TeaProfileScope.ORGANIZATION, null).orElse(o), List.of()));
	}

	private TeaProfileData component() {
		return service.getProfile(org, TeaProfileScope.COMPONENT, cd.getUuid()).orElse(null);
	}

	private void refusedWithTheText(String scopeWord, TeaProfileScope scope, UUID object, TeaProfileInputDto in,
			TeaCaller caller) {
		List<String> before = recordsNow();
		assertEquals(String.format(REFUSAL, scopeWord), refused(scope, object, in, caller).getMessage());
		assertEquals(before, recordsNow(), "nothing written");
	}

	private List<String> recordsNow() {
		List<String> out = new ArrayList<>();
		for (TeaProfile p : stored) out.add(p.getRevision() + ":" + p.getRecordData());
		return out;
	}

	private static void ownStamp(TeaProfileData d, UUID by, TeaGrantBasis basis) {
		TeaAutoPublishStamp s = d.getAutoPublishStamp();
		assertNotNull(s);
		assertEquals(TeaAutoPublishAuthorization.hashOf(d), s.hash());
		assertEquals(by, s.by());
		assertEquals(basis, s.basis());
		assertNotNull(s.at());
		assertNull(s.carriedFrom());
	}

	// ---- (a) ----

	@Test
	void theFirstOrganizationRowByAnOrgAdminIsStamped() throws RelizaException {
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.ORGANIZATION, null, firing(full()).build(),
				TeaCaller.ORG_ADMIN, byHolder);
		ownStamp(saved, holder, TeaGrantBasis.ORG_ADMIN);
		assertEquals(saved.getAutoPublishStamp(),
				service.getProfile(org, TeaProfileScope.ORGANIZATION, null).orElseThrow().getAutoPublishStamp(),
				"stored in the record");
		assertEquals(TeaAutoPublishState.ARMED, service.autoPublishState(saved));
	}

	@Test
	void theFirstOrganizationRowWithPublishingDisabledIsNotStamped() throws RelizaException {
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.ORGANIZATION, null,
				full().toBuilder().autoPublish(TeaAutoPublish.AT_SHIPPED).build(), TeaCaller.ORG_ADMIN, byHolder);
		assertNull(saved.getAutoPublishStamp());
		assertEquals(TeaAutoPublish.AT_SHIPPED, saved.getAutoPublish());
		assertEquals(TeaAutoPublishState.OFF, service.autoPublishState(saved));
	}

	@Test
	void anInputWithoutAutoPublishStoresDisabled() throws RelizaException {
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.ORGANIZATION, null,
				full().toBuilder().publishing(TeaPublishing.ENABLED).build(), TeaCaller.ORG_ADMIN, byHolder);
		assertEquals(TeaAutoPublish.DISABLED, saved.getAutoPublish());
		assertNull(saved.getAutoPublishStamp());
	}

	// ---- (b) ----

	@Test
	void aComponentRowByAHolderIsStampedPublishExternally() throws RelizaException {
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), firing(override()).build(),
				TeaCaller.SCOPE_PUBLISHER, byHolder);
		ownStamp(saved, holder, TeaGrantBasis.PUBLISH_EXTERNALLY);
	}

	@Test
	void aHoldersEditReStampsAndAHoldersResendKeepsTheStampVerbatim() throws RelizaException {
		UUID c = cd.getUuid();
		TeaProfileData first = service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).build(),
				TeaCaller.SCOPE_PUBLISHER, byHolder);

		TeaProfileData resent = service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).build(),
				TeaCaller.SCOPE_PUBLISHER, byOther);
		assertEquals(first.getAutoPublishStamp(), resent.getAutoPublishStamp(), "by and at unchanged on a re-send");
		resent = service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).build(), TeaCaller.SCOPE_ADMIN,
				byOther);
		assertEquals(first.getAutoPublishStamp(), resent.getAutoPublishStamp(), "rule (a) needs no grant");

		TeaProfileData edited = service.saveProfile(org, TeaProfileScope.COMPONENT, c,
				firing(override()).rawArtifacts(TeaRawArtifacts.NON_BOM).build(), TeaCaller.SCOPE_PUBLISHER, byOther);
		ownStamp(edited, otherHolder, TeaGrantBasis.PUBLISH_EXTERNALLY);
		assertNotEquals(first.getAutoPublishStamp().hash(), edited.getAutoPublishStamp().hash());
	}

	// ---- (c) ----

	@Test
	void aNarrowingOverrideByAScopeAdminCarriesTheParentsStamp() throws RelizaException {
		TeaProfileData o = parentOrg(wideOrg().build());
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), narrowChild().build(),
				TeaCaller.SCOPE_ADMIN, byOther);
		TeaAutoPublishStamp s = saved.getAutoPublishStamp();
		TeaAutoPublishStamp ps = o.getAutoPublishStamp();
		assertEquals(new TeaAutoPublishStamp(TeaAutoPublishAuthorization.hashOf(saved), ps.by(), ps.basis(), ps.at(),
				o.getUuid()), s);
		assertEquals(TeaAutoPublishState.ARMED, service.autoPublishState(component()));
	}

	@Test
	void aCarriedStampNamesTheParentsPublishExternallyBasis() throws RelizaException {
		// mutation (FDAW-55): the carried stamp keeps the parent's basis, not a fixed one
		// PRIVATE: a holder is a non-admin to the PUBLIC gate
		TeaProfileData o = service.saveProfile(org, TeaProfileScope.ORGANIZATION, null,
				wideOrg().visibility(TeaVisibility.PRIVATE).build(), TeaCaller.SCOPE_PUBLISHER, byHolder);
		pointParentAt(o);
		ownStamp(o, holder, TeaGrantBasis.PUBLISH_EXTERNALLY);
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), narrowChild().build(),
				TeaCaller.SCOPE_ADMIN, byOther);
		TeaAutoPublishStamp s = saved.getAutoPublishStamp();
		assertEquals(TeaGrantBasis.PUBLISH_EXTERNALLY, s.basis());
		assertEquals(holder, s.by());
		assertEquals(o.getUuid(), s.carriedFrom());
	}

	@Test
	void eachNarrowingAloneCarriesTheParentsStamp() throws RelizaException {
		TeaProfileData o = parentOrg(wideOrg().build());
		List<TeaProfileInputDto> each = new ArrayList<>(List.of(
				firing(override()).visibility(TeaVisibility.PRIVATE).rawArtifacts(TeaRawArtifacts.NON_BOM)
						.profiles(names("default", "fda-premarket")).build(),
				firing(override()).rawArtifacts(TeaRawArtifacts.NONE).profiles(names("default", "fda-premarket")).build(),
				firing(override()).rawArtifacts(TeaRawArtifacts.NON_BOM).minimumLifecycle(ReleaseLifecycle.GENERAL_AVAILABILITY)
						.profiles(names("default", "fda-premarket")).build(),
				firing(override()).rawArtifacts(TeaRawArtifacts.NON_BOM).productComponents(TeaProductComponents.PRODUCT_ONLY)
						.profiles(names("default", "fda-premarket")).build()));
		for (TeaProfileInputDto in : each) {
			stored.removeIf(p -> TeaProfileScope.COMPONENT == p.getScope());
			TeaProfileData saved = service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), in,
					TeaCaller.SCOPE_ADMIN, byOther);
			assertEquals(o.getUuid(), saved.getAutoPublishStamp().carriedFrom(), in.toString());
		}
	}

	@Test
	void aSubsetOfTheNamesCarriesAndANameTheParentDoesNotListIsRefused() throws RelizaException {
		assumeFalse(LicensingConstants.isOssEdition(), "ReARM CE stores every SBOM profile as default");
		TeaProfileData o = parentOrg(wideOrg().build());
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(),
				narrowChild().profiles(List.of("default")).build(), TeaCaller.SCOPE_ADMIN, byOther);
		assertEquals(o.getUuid(), saved.getAutoPublishStamp().carriedFrom());
		refusedWithTheText("component", TeaProfileScope.COMPONENT, cd.getUuid(),
				narrowChild().profiles(List.of("default", "other")).build(), TeaCaller.SCOPE_ADMIN);
	}

	@Test
	void aWideningOverrideByAScopeAdminIsRefused() throws RelizaException {
		parentOrg(wideOrg().rawArtifacts(TeaRawArtifacts.NONE).visibility(TeaVisibility.PRIVATE).build());
		UUID c = cd.getUuid();
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
				narrowChild().rawArtifacts(TeaRawArtifacts.ALL).build(), TeaCaller.SCOPE_ADMIN);
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
				narrowChild().rawArtifacts(TeaRawArtifacts.NON_BOM).build(), TeaCaller.SCOPE_ADMIN);
	}

	@Test
	void aLowerLifecycleOrAnotherTeiDomainIsRefused() throws RelizaException {
		parentOrg(wideOrg().minimumLifecycle(ReleaseLifecycle.READY_TO_SHIP).tei(TeaTei.UUID)
				.teiDomain("products.example.com").build());
		UUID c = cd.getUuid();
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
				narrowChild().minimumLifecycle(ReleaseLifecycle.ASSEMBLED).tei(TeaTei.UUID)
						.teiDomain("products.example.com").build(), TeaCaller.SCOPE_ADMIN);
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
				narrowChild().tei(TeaTei.UUID).teiDomain("other.example.com").build(), TeaCaller.SCOPE_ADMIN);
		TeaProfileData ok = service.saveProfile(org, TeaProfileScope.COMPONENT, c,
				narrowChild().tei(TeaTei.UUID).teiDomain("products.example.com").build(), TeaCaller.SCOPE_ADMIN, byOther);
		assertNotNull(ok.getAutoPublishStamp());
	}

	@Test
	void publicUnderPrivateMeetsTheTea9GateFirst() throws RelizaException {
		parentOrg(wideOrg().visibility(TeaVisibility.PRIVATE).build());
		String message = refused(TeaProfileScope.COMPONENT, cd.getUuid(),
				narrowChild().visibility(TeaVisibility.PUBLIC).build(), TeaCaller.SCOPE_ADMIN).getMessage();
		assertTrue(message.contains("PUBLIC"), message);
		assertTrue(!message.contains("publish at shipped"), message);
	}

	@Test
	void aNarrowingOverrideUnderANonFiringParentIsRefused() throws RelizaException {
		UUID c = cd.getUuid();
		// no organization row: the built-in defaults
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c, narrowChild().build(), TeaCaller.SCOPE_ADMIN);
		// autoPublish DISABLED
		parentOrg(wideOrg().autoPublish(TeaAutoPublish.DISABLED).build());
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c, narrowChild().build(), TeaCaller.SCOPE_ADMIN);
		// publishing DISABLED
		parentOrg(wideOrg().publishing(TeaPublishing.DISABLED).build());
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c, narrowChild().build(), TeaCaller.SCOPE_ADMIN);
		// a stale organization row: its record edited around the service
		parentOrg(wideOrg().build());
		TeaProfile e = stored.stream().filter(p -> TeaProfileScope.ORGANIZATION == p.getScope()).findFirst().orElseThrow();
		e.getRecordData().put("rawArtifacts", TeaRawArtifacts.ALL.name());
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c, narrowChild().build(), TeaCaller.SCOPE_ADMIN);
	}

	// ---- (d) ----

	@Test
	void aScopeAdminCannotWidenAFiringRowWithNoFiringParent() throws RelizaException {
		UUID c = cd.getUuid();
		TeaProfileInputDto.TeaProfileInputDtoBuilder storedRow = firing(override())
				.minimumLifecycle(ReleaseLifecycle.READY_TO_SHIP).profiles(names("default"));
		service.saveProfile(org, TeaProfileScope.COMPONENT, c, storedRow.build(), TeaCaller.SCOPE_PUBLISHER, byHolder);
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
				storedRow.build().toBuilder().rawArtifacts(TeaRawArtifacts.ALL).build(), TeaCaller.SCOPE_ADMIN);
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
				storedRow.build().toBuilder().minimumLifecycle(ReleaseLifecycle.ASSEMBLED).build(), TeaCaller.SCOPE_ADMIN);
		if (!LicensingConstants.isOssEdition()) {
			refusedWithTheText("component", TeaProfileScope.COMPONENT, c,
					storedRow.build().toBuilder().profiles(List.of("default", "more")).build(), TeaCaller.SCOPE_ADMIN);
		}
	}

	@Test
	void aScopeAdminNarrowingAFiringRowUnderAFiringParentIsCarried() throws RelizaException {
		TeaProfileData o = parentOrg(wideOrg().build());
		UUID c = cd.getUuid();
		service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).visibility(TeaVisibility.PUBLIC)
				.rawArtifacts(TeaRawArtifacts.NON_BOM).profiles(names("default", "fda-premarket")).build(),
				TeaCaller.ORG_ADMIN, byAdmin);
		TeaProfileData saved = service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override())
				.visibility(TeaVisibility.PRIVATE).rawArtifacts(TeaRawArtifacts.NON_BOM)
				.profiles(names("default", "fda-premarket")).build(), TeaCaller.SCOPE_ADMIN, byOther);
		assertEquals(o.getUuid(), saved.getAutoPublishStamp().carriedFrom());
		assertEquals(holder, saved.getAutoPublishStamp().by(), "the holder whose confirmation covers it");
	}

	@Test
	void reEnablingAfterADisableNeedsAGrantAgain() throws RelizaException {
		UUID c = cd.getUuid();
		service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).build(), TeaCaller.SCOPE_PUBLISHER,
				byHolder);
		TeaProfileData off = service.saveProfile(org, TeaProfileScope.COMPONENT, c,
				firing(override()).publishing(TeaPublishing.DISABLED).build(), TeaCaller.SCOPE_ADMIN, byOther);
		assertNull(off.getAutoPublishStamp());
		refusedWithTheText("component", TeaProfileScope.COMPONENT, c, firing(override()).build(), TeaCaller.SCOPE_ADMIN);
	}

	@Test
	void theRefusalNamesTheScope() throws RelizaException {
		refusedWithTheText("organization", TeaProfileScope.ORGANIZATION, null, firing(full()).build(),
				TeaCaller.SCOPE_ADMIN);
		refusedWithTheText("perspective", TeaProfileScope.PERSPECTIVE, alpha.uuid(), firing(full()).build(),
				TeaCaller.SCOPE_ADMIN);
		refusedWithTheText("component", TeaProfileScope.COMPONENT, cd.getUuid(), firing(override()).build(),
				TeaCaller.SYSTEM);
	}

	// ---- (e) ----

	@ParameterizedTest
	@EnumSource(TeaCaller.class)
	void aSaveThatDoesNotFireStoresNoStamp(TeaCaller caller) throws RelizaException {
		UUID c = cd.getUuid();
		service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).build(), TeaCaller.ORG_ADMIN, byHolder);
		assertNotNull(component().getAutoPublishStamp());
		TeaProfileData off = service.saveProfile(org, TeaProfileScope.COMPONENT, c,
				firing(override()).autoPublish(TeaAutoPublish.DISABLED).build(), caller, byOther);
		assertNull(off.getAutoPublishStamp());
		assertNull(component().getAutoPublishStamp());

		service.saveProfile(org, TeaProfileScope.COMPONENT, c, firing(override()).build(), TeaCaller.ORG_ADMIN, byHolder);
		off = service.saveProfile(org, TeaProfileScope.COMPONENT, c,
				firing(override()).publishing(TeaPublishing.DISABLED).build(), caller, byOther);
		assertNull(off.getAutoPublishStamp());
		assertNull(component().getAutoPublishStamp());

		off = service.saveProfile(org, TeaProfileScope.COMPONENT, c, override(), caller, byOther);
		assertNull(off.getAutoPublishStamp(), "an input without autoPublish");
	}

	// ---- fires, autoPublishState ----

	@Test
	void firesAgreesWithTheProfileHalfOfTheOnePredicate() throws RelizaException {
		TeaProfileData o = parentOrg(wideOrg().build());
		TeaProfileData stale = o.copy();
		stale.setRawArtifacts(TeaRawArtifacts.ALL);
		TeaProfileData off = o.copy();
		off.setAutoPublish(TeaAutoPublish.DISABLED);
		List<TeaResolvedProfile> resolutions = new ArrayList<>(List.of(
				TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, o),
				TeaResolvedProfile.resolved(TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha.uuid(), o),
				TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, stale),
				TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, off),
				TeaResolvedProfile.resolved(TeaProfileSource.DEFAULT, null, o),
				TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, null),
				conflict(), defaults()));
		resolutions.add(null);
		for (TeaResolvedProfile r : resolutions) {
			assertEquals(TeaAutoPublishAuthorization.profileBlockOf(r, lookup).isEmpty(), service.fires(r), String.valueOf(r));
		}
		assertTrue(service.fires(resolutions.get(0)));
		assertTrue(service.fires(resolutions.get(1)), "a followed perspective's row fires as that row");
	}

	@Test
	void autoPublishStateReadsTheCarriedParentNow() throws RelizaException {
		parentOrg(wideOrg().build());
		service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), narrowChild().build(), TeaCaller.SCOPE_ADMIN,
				byOther);
		assertEquals(TeaAutoPublishState.ARMED, service.autoPublishState(component()));
		service.saveProfile(org, TeaProfileScope.ORGANIZATION, null, wideOrg().autoPublish(TeaAutoPublish.DISABLED).build(),
				TeaCaller.ORG_ADMIN, byHolder);
		assertEquals(TeaAutoPublishState.NEEDS_CONFIRMATION, service.autoPublishState(component()),
				"the parent stopped: PARENT_NOT_FIRING");
	}
}
