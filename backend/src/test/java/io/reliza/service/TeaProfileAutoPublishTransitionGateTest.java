/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.PerspectiveType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublish;
import io.reliza.model.TeaProfileData.TeaAutoPublishStamp;
import io.reliza.model.TeaProfileData.TeaComponentProfileMode;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.dto.TeaProfileInputDto;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService.TeaCaller;
import io.reliza.service.TeaProfileService.TeaEffectiveVisibility;
import io.reliza.service.TeaProfileService.TeaExposureChange;
import io.reliza.service.TeaProfileService.TeaPublicPath;
import io.reliza.service.TeaProfileService.TeaWidenedComponent;
import io.reliza.service.oss.OssPerspectiveService.TeaPerspectiveRef;

/**
 * Task FDAW-57 (FDAW-36c; FDAW-25 row 32 at service level and row 9 (g), REQ-16): the three
 * assessments compute {@code autoPublishStarts} and {@code autoPublishStartsFor}, and the three
 * transition gates and the FOLLOW_PERSPECTIVE save refuse a start of publish at shipped to a caller
 * without the right (SCOPE_ADMIN and SYSTEM), while ORG_ADMIN and SCOPE_PUBLISHER pass. A board
 * document is never eligible. The resolver is mocked per case; a firing row is ENABLED, AT_SHIPPED
 * and stamped with the hash of its own content.
 */
class TeaProfileAutoPublishTransitionGateTest extends TeaProfileServiceTestBase {

	private final TeaPerspectiveRef gamma = new TeaPerspectiveRef(UUID.randomUUID(), "Gamma", PerspectiveType.PERSPECTIVE);

	/** A stored row of {@code scope} that fires: ENABLED, AT_SHIPPED, PRIVATE, its stamp over its content. */
	private TeaProfileData firingRow(TeaProfileScope scope, UUID object) {
		TeaProfileData p = TeaProfileData.builtInDefault(org);
		p.setUuid(UUID.randomUUID());
		p.setScope(scope);
		p.setObject(object);
		p.setVisibility(TeaVisibility.PRIVATE);
		p.setPublishing(TeaPublishing.ENABLED);
		p.setAutoPublish(TeaAutoPublish.AT_SHIPPED);
		p.setAutoPublishStamp(new TeaAutoPublishStamp(TeaAutoPublishAuthorization.hashOf(p), UUID.randomUUID(),
				TeaGrantBasis.ORG_ADMIN, Instant.now().toString(), null));
		return p;
	}

	private TeaResolvedProfile firingOrg() {
		return TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null,
				firingRow(TeaProfileScope.ORGANIZATION, null));
	}

	private TeaResolvedProfile firingPerspective(TeaProfileSource source, TeaPerspectiveRef p) {
		return TeaResolvedProfile.resolved(source, p.uuid(), firingRow(TeaProfileScope.PERSPECTIVE, p.uuid()));
	}

	/** The firing organization row with autoPublish DISABLED: ENABLED but not publishing at shipped. */
	private TeaResolvedProfile autoPublishOffOrg() {
		TeaProfileData p = firingRow(TeaProfileScope.ORGANIZATION, null);
		p.setAutoPublish(TeaAutoPublish.DISABLED);
		return TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, p);
	}

	/** The firing organization row edited after its stamp: stale CHANGED, so it does not fire. */
	private TeaResolvedProfile staleOrg() {
		TeaProfileData p = firingRow(TeaProfileScope.ORGANIZATION, null);
		p.setRawArtifacts(TeaRawArtifacts.ALL);
		return TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, p);
	}

	/** The firing organization row with publishing DISABLED. */
	private TeaResolvedProfile publishingOffOrg() {
		TeaProfileData p = firingRow(TeaProfileScope.ORGANIZATION, null);
		p.setPublishing(TeaPublishing.DISABLED);
		return TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, p);
	}

	/** A non-firing row of {@code source}: ENABLED, PRIVATE, autoPublish DISABLED. */
	private TeaResolvedProfile notFiring(TeaProfileSource source, UUID sourceObject) {
		TeaProfileData p = TeaProfileData.builtInDefault(org);
		p.setPublishing(TeaPublishing.ENABLED);
		p.setAutoPublish(TeaAutoPublish.DISABLED);
		return TeaResolvedProfile.resolved(source, sourceObject, p);
	}

	private ComponentData member(String name, ComponentKind kind, TeaPerspectiveRef... in) {
		ComponentData m = new ComponentData();
		m.setUuid(UUID.randomUUID());
		m.setOrg(org);
		m.setName(name);
		m.setKind(kind);
		m.setPerspectives(new LinkedHashSet<>(Arrays.stream(in).map(TeaPerspectiveRef::uuid).toList()));
		return m;
	}

	/** {@code c} resolves to {@code before} now and, per prospective set, to the mapped resolution. */
	private void membership(ComponentData c, TeaResolvedProfile before, Map<Set<UUID>, TeaResolvedProfile> after) {
		when(resolver.resolveForComponent(c)).thenReturn(before);
		when(resolver.resolveForComponentWithPerspectives(eq(c), any())).thenAnswer(inv -> {
			Collection<UUID> next = inv.getArgument(1);
			TeaResolvedProfile r = after.get(Set.copyOf(next));
			return null == r ? defaults() : r;
		});
	}

	private static List<String> names(List<TeaWidenedComponent> l) {
		return l.stream().map(TeaWidenedComponent::name).toList();
	}

	private void nothingWritten() {
		verify(repository, never()).save(any());
		verify(repository, never()).delete(any());
	}

	// ---- the record ----

	@Test
	void theSevenArgumentShapeStartsNothing() {
		TeaExposureChange x = new TeaExposureChange(TeaEffectiveVisibility.PRIVATE, TeaEffectiveVisibility.PRIVATE,
				TeaPublicPath.NONE, TeaProfileSource.ORGANIZATION, null, 0, List.of());
		assertFalse(x.autoPublishStarts());
		assertEquals(List.of(), x.autoPublishStartsFor());
		assertFalse(x.startsAutoPublish());
		TeaWidenedComponent w = new TeaWidenedComponent(UUID.randomUUID(), "m", TeaProfileSource.ORGANIZATION, null);
		assertTrue(new TeaExposureChange(TeaEffectiveVisibility.PRIVATE, TeaEffectiveVisibility.PRIVATE,
				TeaPublicPath.NONE, null, null, 0, List.of(), false, List.of(w)).startsAutoPublish());
		assertTrue(new TeaExposureChange(TeaEffectiveVisibility.PRIVATE, TeaEffectiveVisibility.PRIVATE,
				TeaPublicPath.NONE, null, null, 0, List.of(), true, List.of()).startsAutoPublish());
	}

	@Test
	void onlyAStandingWithARightMayStart() {
		// mutation (FDAW-57): every standing without a right is refused, a missing one included (notes-1 departure 3)
		assertTrue(TeaProfileService.refusesStart(null));
		assertTrue(TeaProfileService.refusesStart(TeaCaller.SCOPE_ADMIN));
		assertTrue(TeaProfileService.refusesStart(TeaCaller.SYSTEM));
		assertFalse(TeaProfileService.refusesStart(TeaCaller.SCOPE_PUBLISHER));
		assertFalse(TeaProfileService.refusesStart(TeaCaller.ORG_ADMIN));
	}

	// ---- removal of a COMPONENT row ----

	@Test
	void aComponentRowRemovalThatStartsPublishAtShippedNeedsTheRight() throws RelizaException {
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.ENABLED);
		when(resolver.resolveForComponent(cd)).thenReturn(notFiring(TeaProfileSource.COMPONENT, cd.getUuid()));
		when(resolver.resolveForComponentWithRow(cd, null)).thenReturn(firingOrg());

		TeaExposureChange x = service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid());
		assertTrue(x.autoPublishStarts());
		assertTrue(x.autoPublishStartsFor().isEmpty());
		assertEquals(TeaProfileSource.ORGANIZATION, x.afterSource());
		assertEquals(TeaPublicPath.NONE, x.path(), "the PUBLIC path is not involved");

		String text = "Removing the TEA profile of component widget needs the Publish Externally (TEA) permission or an "
				+ "organization admin: without it, its releases publish at shipped through the TEA profile of the organization";
		for (TeaCaller c : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(text, assertThrows(RelizaException.class,
					() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), c, WU)).getMessage(), c.name());
		}
		assertEquals(1, stored.size(), "the row is kept");
		verify(auditService, never()).createAndSaveAuditRecord(any(), any());

		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_PUBLISHER, WU));
		assertTrue(stored.isEmpty());
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.ENABLED);
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.ORG_ADMIN, WU));
		assertTrue(stored.isEmpty());
	}

	@Test
	void aComponentRowRemovalStartsNothingOnABoardDocument() throws RelizaException {
		cd.setKind(ComponentKind.BOARD_DOCUMENT);
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.ENABLED);
		when(resolver.resolveForComponent(cd)).thenReturn(notFiring(TeaProfileSource.COMPONENT, cd.getUuid()));
		when(resolver.resolveForComponentWithRow(cd, null)).thenReturn(firingOrg());
		assertFalse(service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid()).autoPublishStarts());
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN, WU));
	}

	// ---- removal of a PERSPECTIVE row ----

	/** Members of beta: two eligible ones that start without its row, a board document and an override. */
	private List<ComponentData> membersOfBetaStartingByRowRemoval() {
		ComponentData bravo = member("Bravo", ComponentKind.GENERIC, beta);
		ComponentData able = member("Able", ComponentKind.GENERIC, beta);
		ComponentData doc = member("Aaron-docs", ComponentKind.BOARD_DOCUMENT, beta);
		ComponentData own = member("Own", ComponentKind.GENERIC, beta);
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(bravo, own, doc, able));
		for (ComponentData m : List.of(bravo, able, doc)) {
			when(resolver.resolveForComponent(m)).thenReturn(notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()));
			when(resolver.resolveForComponentWithoutPerspectiveRow(m, beta.uuid())).thenReturn(firingOrg());
		}
		when(resolver.resolveForComponent(own)).thenReturn(notFiring(TeaProfileSource.COMPONENT, own.getUuid()));
		when(resolver.resolveForComponentWithoutPerspectiveRow(own, beta.uuid()))
				.thenReturn(notFiring(TeaProfileSource.COMPONENT, own.getUuid()));
		return List.of(able, bravo);
	}

	@Test
	void aPerspectiveRowRemovalListsTheEligibleMembersThatStartAndNeedsTheRight() throws RelizaException {
		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PRIVATE, TeaPublishing.ENABLED);
		when(resolver.effectiveOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid()))
				.thenReturn(notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()));
		List<ComponentData> starting = membersOfBetaStartingByRowRemoval();

		TeaExposureChange x = service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid());
		assertFalse(x.autoPublishStarts(), "the perspective's own step resolves to the built-in defaults");
		assertEquals(List.of("Able", "Bravo"), names(x.autoPublishStartsFor()), "name order, no board document");
		assertEquals(starting.get(0).getUuid(), x.autoPublishStartsFor().get(0).component());
		assertEquals(TeaProfileSource.ORGANIZATION, x.autoPublishStartsFor().get(0).afterSource());
		assertEquals(TeaPublicPath.NONE, x.path());

		String text = "Removing the TEA profile of perspective Beta needs the Publish Externally (TEA) permission or an "
				+ "organization admin: without it, Able publish at shipped through the TEA profile of the organization";
		for (TeaCaller c : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(text, assertThrows(RelizaException.class,
					() -> service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), c, WU)).getMessage());
		}
		assertEquals(1, stored.size());
		assertTrue(service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), TeaCaller.ORG_ADMIN, WU));
		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PRIVATE, TeaPublishing.ENABLED);
		assertTrue(service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), TeaCaller.SCOPE_PUBLISHER, WU));
	}

	@Test
	void aPerspectiveRowRemovalWhoseOwnStepStartsNeedsTheRight() throws RelizaException {
		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PRIVATE, TeaPublishing.ENABLED);
		when(resolver.effectiveOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid()))
				.thenReturn(notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()));
		when(resolver.parentOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid())).thenReturn(firingOrg());
		TeaExposureChange x = service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid());
		assertTrue(x.autoPublishStarts());
		assertTrue(x.autoPublishStartsFor().isEmpty());
		assertEquals("Removing the TEA profile of perspective Beta needs the Publish Externally (TEA) permission or an "
				+ "organization admin: without it, its releases publish at shipped through the TEA profile of the organization",
				assertThrows(RelizaException.class, () -> service.deleteProfile(org, TeaProfileScope.PERSPECTIVE,
						beta.uuid(), TeaCaller.SCOPE_ADMIN, WU)).getMessage());
		assertEquals(1, stored.size());
	}

	// ---- membership ----

	@Test
	void aMembershipMoveOntoAFiringPerspectiveNeedsTheRight() throws RelizaException {
		membership(cd, notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()),
				Map.of(Set.of(alpha.uuid()), firingPerspective(TeaProfileSource.PERSPECTIVE, alpha)));
		TeaExposureChange x = service.assessMembership(cd, List.of(alpha.uuid()));
		assertTrue(x.autoPublishStarts());
		assertTrue(x.autoPublishStartsFor().isEmpty());
		assertEquals(TeaPublicPath.NONE, x.path());

		String text = "Only a holder of Publish Externally (TEA) on component widget or an organization admin can change "
				+ "its perspectives: with them, it publishes at shipped through the TEA profile of perspective Alpha";
		for (TeaCaller c : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(text, assertThrows(RelizaException.class,
					() -> service.requireMembershipAllowed(cd, List.of(alpha.uuid()), c)).getMessage(), c.name());
		}
		assertTrue(service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.SCOPE_PUBLISHER).autoPublishStarts());
		assertTrue(service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.ORG_ADMIN).autoPublishStarts());
		nothingWritten();
	}

	@Test
	void aBoardDocumentJoiningAFiringPerspectiveStartsNothing() throws RelizaException {
		cd.setKind(ComponentKind.BOARD_DOCUMENT);
		TeaResolvedProfile publicFiring = firingPerspective(TeaProfileSource.PERSPECTIVE, alpha);
		publicFiring.profile().setVisibility(TeaVisibility.PUBLIC);
		publicFiring.profile().setAutoPublishStamp(new TeaAutoPublishStamp(
				TeaAutoPublishAuthorization.hashOf(publicFiring.profile()), UUID.randomUUID(), TeaGrantBasis.ORG_ADMIN,
				Instant.now().toString(), null));
		membership(cd, defaults(), Map.of(Set.of(alpha.uuid()), publicFiring));
		TeaExposureChange x = service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.SYSTEM);
		assertFalse(x.autoPublishStarts());
		assertEquals(TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC, x.path(), "SYSTEM keeps passing the PUBLIC gate");
	}

	@Test
	void aTransitionWhoseResultDoesNotFireSetsNoField() throws RelizaException {
		for (TeaResolvedProfile after : List.of(autoPublishOffOrg(), staleOrg(), publishingOffOrg(), defaults(),
				conflict())) {
			membership(cd, notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()), Map.of(Set.of(), after));
			TeaExposureChange x = service.requireMembershipAllowed(cd, List.of(), TeaCaller.SCOPE_ADMIN);
			assertFalse(x.autoPublishStarts());
		}
		// already firing before: not a start either
		membership(cd, firingPerspective(TeaProfileSource.PERSPECTIVE, beta),
				Map.of(Set.of(alpha.uuid()), firingPerspective(TeaProfileSource.PERSPECTIVE, alpha)));
		assertFalse(service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.SCOPE_ADMIN).autoPublishStarts());

		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.ENABLED);
		when(resolver.resolveForComponent(cd)).thenReturn(notFiring(TeaProfileSource.COMPONENT, cd.getUuid()));
		when(resolver.resolveForComponentWithRow(cd, null)).thenReturn(staleOrg());
		assertFalse(service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid()).startsAutoPublish());
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN, WU));
	}

	@Test
	void thePublicGateStillRefusesAScopePublisher() throws RelizaException {
		membership(cd, defaults(), Map.of(Set.of(alpha.uuid()),
				resolution(TeaProfileSource.PERSPECTIVE, alpha.uuid(), TeaVisibility.PUBLIC, TeaPublishing.DISABLED)));
		assertEquals("Only an organization admin can change the perspectives of component widget: with them, it resolves "
				+ "to the PUBLIC TEA profile of perspective Alpha", assertThrows(RelizaException.class,
						() -> service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.SCOPE_PUBLISHER))
						.getMessage());

		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.DISABLED);
		when(resolver.resolveForComponent(cd)).thenReturn(resolution(TeaProfileSource.COMPONENT, cd.getUuid(),
				TeaVisibility.PRIVATE, TeaPublishing.DISABLED));
		when(resolver.resolveForComponentWithRow(cd, null)).thenReturn(resolution(TeaProfileSource.ORGANIZATION, null,
				TeaVisibility.PUBLIC, TeaPublishing.DISABLED));
		assertEquals("Only an organization admin can remove the TEA profile of component widget: without it, it resolves "
				+ "to the PUBLIC TEA profile of the organization", assertThrows(RelizaException.class,
						() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_PUBLISHER,
								WU)).getMessage());
		assertEquals(1, stored.size());
	}

	// ---- mutation (FDAW-57 M-1): a write that both resolves PUBLIC and starts gets the PUBLIC text ----

	/** {@code firingPerspective}, PUBLIC, its stamp over its PUBLIC content: it fires and resolves PUBLIC. */
	private TeaResolvedProfile publicFiring(TeaProfileSource source, TeaPerspectiveRef p) {
		TeaResolvedProfile r = firingPerspective(source, p);
		publicStamped(r.profile());
		return r;
	}

	private TeaResolvedProfile publicFiringOrg() {
		TeaResolvedProfile r = firingOrg();
		publicStamped(r.profile());
		return r;
	}

	private static void publicStamped(TeaProfileData p) {
		p.setVisibility(TeaVisibility.PUBLIC);
		p.setAutoPublishStamp(new TeaAutoPublishStamp(TeaAutoPublishAuthorization.hashOf(p), UUID.randomUUID(),
				TeaGrantBasis.ORG_ADMIN, Instant.now().toString(), null));
	}

	private static final List<TeaCaller> NOT_ORG_ADMIN = List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SCOPE_PUBLISHER);

	@Test
	void aMembershipThatResolvesPublicAndStartsIsRefusedByThePublicGateFirst() throws RelizaException {
		membership(cd, defaults(), Map.of(Set.of(alpha.uuid()), publicFiring(TeaProfileSource.PERSPECTIVE, alpha)));
		TeaExposureChange x = service.assessMembership(cd, List.of(alpha.uuid()));
		assertEquals(TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC, x.path());
		assertTrue(x.autoPublishStarts(), "the fixture starts too");
		for (TeaCaller c : NOT_ORG_ADMIN) {
			assertEquals("Only an organization admin can change the perspectives of component widget: with them, it "
					+ "resolves to the PUBLIC TEA profile of perspective Alpha", assertThrows(RelizaException.class,
							() -> service.requireMembershipAllowed(cd, List.of(alpha.uuid()), c)).getMessage(), c.name());
		}
		nothingWritten();
	}

	@Test
	void aRowRemovalThatResolvesPublicAndStartsIsRefusedByThePublicGateFirst() throws RelizaException {
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.ENABLED);
		when(resolver.resolveForComponent(cd)).thenReturn(notFiring(TeaProfileSource.COMPONENT, cd.getUuid()));
		when(resolver.resolveForComponentWithRow(cd, null)).thenReturn(publicFiringOrg());
		TeaExposureChange x = service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid());
		assertEquals(TeaPublicPath.REMOVAL_RESOLVES_PUBLIC, x.path());
		assertTrue(x.autoPublishStarts(), "the fixture starts too");
		for (TeaCaller c : NOT_ORG_ADMIN) {
			assertEquals("Only an organization admin can remove the TEA profile of component widget: without it, it "
					+ "resolves to the PUBLIC TEA profile of the organization", assertThrows(RelizaException.class,
							() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), c, WU)).getMessage(),
					c.name());
		}
		assertEquals(1, stored.size(), "the row is kept");
		verify(auditService, never()).createAndSaveAuditRecord(any(), any());
	}

	@Test
	void aPerspectiveDeletionThatResolvesPublicAndStartsIsRefusedByThePublicGateFirst() throws RelizaException {
		ComponentData c1 = member("C1", ComponentKind.GENERIC, alpha, beta);
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(c1));
		membership(c1, notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()),
				Map.of(Set.of(alpha.uuid()), publicFiring(TeaProfileSource.PERSPECTIVE, alpha)));
		TeaExposureChange x = service.assessPerspectiveDeletion(org, beta.uuid());
		assertEquals(List.of("C1"), names(x.widened()));
		assertEquals(List.of("C1"), names(x.autoPublishStartsFor()), "the fixture starts too");
		for (TeaCaller c : NOT_ORG_ADMIN) {
			assertEquals("Only an organization admin can delete perspective Beta: without it, component C1 resolves to "
					+ "the PUBLIC TEA profile of perspective Alpha", assertThrows(RelizaException.class,
							() -> service.requirePerspectiveDeletionAllowed(org, beta.uuid(), c)).getMessage(), c.name());
		}
		nothingWritten();
	}

	// ---- perspective deletion ----

	@Test
	void aPerspectiveDeletionListsTheEligibleMembersAndNeedsTheRight() throws RelizaException {
		ComponentData eligible = member("C1", ComponentKind.GENERIC, alpha, beta);
		ComponentData doc = member("A-doc", ComponentKind.BOARD_DOCUMENT, alpha, beta);
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(doc, eligible));
		for (ComponentData m : List.of(eligible, doc)) {
			membership(m, notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()),
					Map.of(Set.of(alpha.uuid()), firingPerspective(TeaProfileSource.PERSPECTIVE, alpha)));
		}
		TeaExposureChange x = service.assessPerspectiveDeletion(org, beta.uuid());
		assertFalse(x.autoPublishStarts());
		assertEquals(List.of("C1"), names(x.autoPublishStartsFor()));
		assertEquals(alpha.uuid(), x.autoPublishStartsFor().get(0).afterSourceObject());

		String text = "Only a holder of Publish Externally (TEA) or an organization admin can delete perspective Beta: "
				+ "without it, component C1 publishes at shipped through the TEA profile of perspective Alpha";
		for (TeaCaller c : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(text, assertThrows(RelizaException.class,
					() -> service.requirePerspectiveDeletionAllowed(org, beta.uuid(), c)).getMessage(), c.name());
		}
		assertEquals(1, service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.ORG_ADMIN)
				.autoPublishStartsFor().size());
		assertEquals(1, service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.SCOPE_PUBLISHER)
				.autoPublishStartsFor().size());

		// the same members over a removal of beta's row: the eligible one only
		when(resolver.resolveForComponentWithoutPerspectiveRow(eligible, beta.uuid()))
				.thenReturn(firingPerspective(TeaProfileSource.PERSPECTIVE, alpha));
		when(resolver.resolveForComponentWithoutPerspectiveRow(doc, beta.uuid()))
				.thenReturn(firingPerspective(TeaProfileSource.PERSPECTIVE, alpha));
		assertEquals(List.of("C1"),
				names(service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid()).autoPublishStartsFor()));
		nothingWritten();
	}

	@Test
	void aPerspectiveDeletionListsItsStartingMembersInNameOrderAndNamesTheFirst() throws RelizaException {
		// mutation (FDAW-57): the members come from the repository out of name order
		ComponentData zulu = member("Zulu", ComponentKind.GENERIC, alpha, beta);
		ComponentData mike = member("Mike", ComponentKind.GENERIC, alpha, beta);
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(zulu, mike));
		for (ComponentData m : List.of(zulu, mike)) {
			membership(m, notFiring(TeaProfileSource.PERSPECTIVE, beta.uuid()),
					Map.of(Set.of(alpha.uuid()), firingPerspective(TeaProfileSource.PERSPECTIVE, alpha)));
		}
		assertEquals(List.of("Mike", "Zulu"), names(service.assessPerspectiveDeletion(org, beta.uuid())
				.autoPublishStartsFor()));
		assertEquals("Only a holder of Publish Externally (TEA) or an organization admin can delete perspective Beta: "
				+ "without it, component Mike publishes at shipped through the TEA profile of perspective Alpha",
				assertThrows(RelizaException.class,
						() -> service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.SCOPE_ADMIN))
						.getMessage());
		nothingWritten();
	}

	@Test
	void aPerspectiveDeletionWhoseOwnStepStartsNeedsTheRight() throws RelizaException {
		when(components.listDirectComponentsOfPerspective(gamma.uuid())).thenReturn(List.of());
		when(perspectives.teaPerspectiveRef(gamma.uuid())).thenReturn(java.util.Optional.of(gamma));
		when(resolver.effectiveOfScope(org, TeaProfileScope.PERSPECTIVE, gamma.uuid()))
				.thenReturn(notFiring(TeaProfileSource.PERSPECTIVE, gamma.uuid()));
		when(resolver.parentOfScope(org, TeaProfileScope.PERSPECTIVE, gamma.uuid())).thenReturn(firingOrg());
		assertTrue(service.assessPerspectiveDeletion(org, gamma.uuid()).autoPublishStarts());
		assertEquals("Only a holder of Publish Externally (TEA) or an organization admin can delete perspective Gamma: "
				+ "without it, its releases publish at shipped through the TEA profile of the organization",
				assertThrows(RelizaException.class,
						() -> service.requirePerspectiveDeletionAllowed(org, gamma.uuid(), TeaCaller.SCOPE_ADMIN))
						.getMessage());
		when(resolver.parentOfScope(org, TeaProfileScope.PERSPECTIVE, gamma.uuid())).thenReturn(staleOrg());
		assertFalse(service.requirePerspectiveDeletionAllowed(org, gamma.uuid(), TeaCaller.SCOPE_ADMIN)
				.startsAutoPublish());
	}

	// ---- row 9 (g): the FOLLOW_PERSPECTIVE save ----

	private TeaProfileInputDto followAlpha() {
		return TeaProfileInputDto.builder().mode(TeaComponentProfileMode.FOLLOW_PERSPECTIVE)
				.followedPerspective(alpha.uuid()).build();
	}

	private void follow(TeaResolvedProfile before, TeaResolvedProfile followed) {
		when(resolver.resolveForComponent(cd)).thenReturn(before);
		when(resolver.resolveForComponentWithRow(eq(cd), any())).thenAnswer(inv -> {
			TeaProfileData row = inv.getArgument(1);
			if (null != row && TeaComponentProfileMode.FOLLOW_PERSPECTIVE == row.getMode()) return followed;
			return notFiring(TeaProfileSource.COMPONENT, cd.getUuid());
		});
	}

	@Test
	void aFollowOntoAFiringPerspectiveNeedsTheRight() throws RelizaException {
		follow(notFiring(TeaProfileSource.ORGANIZATION, null),
				firingPerspective(TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha));
		TeaExposureChange x = service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha());
		assertTrue(x.autoPublishStarts());
		assertEquals(TeaPublicPath.NONE, x.path());

		String text = "Only a holder of Publish Externally (TEA) on component widget or an organization admin can change "
				+ "its perspectives: with them, it publishes at shipped through the TEA profile of perspective Alpha";
		for (TeaCaller c : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(text, refused(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), c).getMessage(), c.name());
		}
		nothingWritten();
		TeaProfileData saved = save(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), TeaCaller.SCOPE_PUBLISHER);
		assertEquals(alpha.uuid(), saved.getFollowedPerspective());
		assertEquals(null, saved.getAutoPublishStamp(), "a FOLLOW row stores no stamp");
	}

	@Test
	void aFollowThatResolvesPublicAndStartsIsRefusedByThePublicGateFirst() throws RelizaException {
		// mutation (FDAW-57 M-1): the PUBLIC gate runs before the start gate
		follow(notFiring(TeaProfileSource.ORGANIZATION, null),
				publicFiring(TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha));
		TeaExposureChange x = service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha());
		assertEquals(TeaPublicPath.FOLLOW_RESOLVES_PUBLIC, x.path());
		assertTrue(x.autoPublishStarts(), "the fixture starts too");
		for (TeaCaller c : NOT_ORG_ADMIN) {
			assertEquals("Only an organization admin can make component widget follow perspective Alpha: it resolves "
					+ "to the PUBLIC TEA profile of perspective Alpha",
					refused(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), c).getMessage(), c.name());
		}
		nothingWritten();
	}

	@Test
	void aFollowThatStartsNothingIsNotGated() throws RelizaException {
		// already firing through the organization: following a firing perspective starts nothing
		follow(firingOrg(), firingPerspective(TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha));
		assertFalse(service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha()).autoPublishStarts());
		save(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), TeaCaller.SCOPE_ADMIN);

		// a board document following a firing perspective: ineligible
		stored.clear();
		cd.setKind(ComponentKind.BOARD_DOCUMENT);
		follow(defaults(), firingPerspective(TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha));
		assertFalse(service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha()).autoPublishStarts());
	}

	@Test
	void anOverrideSaveIsTheSaveRulesNotTheTransitionGates() throws RelizaException {
		cd.setKind(ComponentKind.GENERIC);
		follow(notFiring(TeaProfileSource.ORGANIZATION, null), firingPerspective(TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha));
		when(resolver.resolveForComponentWithRow(eq(cd), any())).thenReturn(firingOrg());
		assertFalse(service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), override()).autoPublishStarts());
		assertFalse(service.assessSave(org, TeaProfileScope.ORGANIZATION, null, full()).autoPublishStarts());
	}
}
