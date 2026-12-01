/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.TeaProfile;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaComponentProfileMode;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.dto.TeaProfileInputDto;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService.TeaCaller;
import io.reliza.service.TeaProfileService.TeaExposureChange;
import io.reliza.service.TeaProfileService.TeaPublicPath;
import io.reliza.service.TeaPublicationService.PublishedCounts;
import io.reliza.service.TeaPublicationService.TeaPublicationState;

/**
 * Task FDAW-96, architecture rows 20 to 23. A component's CONFLICT is read as the serving side reads it: a
 * row a direct publication of it recorded (not hidden, not a cascade child's) is the conflict's fallback, so an
 * act through which a published release becomes readable is an organization admin's (3.3 point 5); and a save or
 * a removal of a component's own row decides under the component's row lock, from the row as committed (3.2a).
 */
class TeaProfileRecordedRowAndLockGateTest extends TeaProfileServiceTestBase {

	private TeaPublicationService publications;
	/** Beta's row uuid, and another row uuid. */
	private final UUID uB = UUID.randomUUID();
	private final UUID uO = UUID.randomUUID();
	private final Map<UUID, List<TeaPublicationData>> published = new HashMap<>();

	@BeforeEach
	void wirePublications() {
		publications = mock(TeaPublicationService.class);
		when(publications.listPublicationsOfComponent(eq(org), any()))
				.thenAnswer(inv -> published.getOrDefault(inv.getArgument(1), List.of()));
		when(publications.countPublishedResolvingTo(any(), any(), any())).thenReturn(PublishedCounts.NONE);
		ReflectionTestUtils.setField(service, "teaPublicationService", publications);
	}

	private TeaPublicationData publication(TeaPublicationState state, UUID profile, UUID cascadeOf) {
		TeaPublicationData p = new TeaPublicationData();
		p.setUuid(UUID.randomUUID());
		p.setOrg(org);
		p.setState(state);
		p.setProfile(profile);
		p.setCascadeOf(cascadeOf);
		return p;
	}

	private void publications(ComponentData c, TeaPublicationData... ps) {
		published.put(c.getUuid(), List.of(ps));
	}

	private TeaPublicationData recorded(UUID row) {
		return publication(TeaPublicationState.PUBLISHED, row, null);
	}

	private TeaResolvedProfile alphaD() {
		return resolution(TeaProfileSource.PERSPECTIVE, alpha.uuid(), TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
	}

	private TeaResolvedProfile alphaE() {
		return resolution(TeaProfileSource.PERSPECTIVE, alpha.uuid(), TeaVisibility.PUBLIC, TeaPublishing.ENABLED);
	}

	private TeaResolvedProfile betaE() {
		return resolution(TeaProfileSource.PERSPECTIVE, beta.uuid(), TeaVisibility.PUBLIC, TeaPublishing.ENABLED);
	}

	private TeaResolvedProfile betaD() {
		return resolution(TeaProfileSource.PERSPECTIVE, beta.uuid(), TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
	}

	private TeaResolvedProfile orgN1() {
		return resolution(TeaProfileSource.ORGANIZATION, null, TeaVisibility.PRIVATE, TeaPublishing.DISABLED);
	}

	private TeaResolvedProfile orgE() {
		return resolution(TeaProfileSource.ORGANIZATION, null, TeaVisibility.PUBLIC, TeaPublishing.ENABLED);
	}

	private TeaResolvedProfile ownD(ComponentData c) {
		return resolution(TeaProfileSource.COMPONENT, c.getUuid(), TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
	}

	/** A reading: {@code plain}, and per recorded row the reading taken with it; an unmapped row reads plain. */
	private record Reading(TeaResolvedProfile plain, Map<UUID, TeaResolvedProfile> with) {
		TeaResolvedProfile with(UUID u) {
			return with.getOrDefault(u, plain);
		}
	}

	private static Reading plain(TeaResolvedProfile r) {
		return new Reading(r, Map.of());
	}

	private Reading conflictWith(UUID u, TeaResolvedProfile r) {
		return new Reading(conflict(), Map.of(u, r));
	}

	private void stored(ComponentData c, Reading before) {
		when(resolver.resolveForComponent(c)).thenReturn(before.plain());
		when(resolver.resolveForComponent(same(c), any(UUID.class))).thenAnswer(inv -> before.with(inv.getArgument(1)));
	}

	private void joined(ComponentData c, Reading after) {
		when(resolver.resolveForComponentWithPerspectives(same(c), any())).thenReturn(after.plain());
		when(resolver.resolveForComponentWithPerspectives(same(c), any(), any(UUID.class)))
				.thenAnswer(inv -> after.with(inv.getArgument(2)));
	}

	/** Without the component's row ({@code null}) and with a follow: {@code without}; with an OVERRIDE row: that row. */
	private void ownRow(ComponentData c, Reading without) {
		when(resolver.resolveForComponentWithRow(same(c), any())).thenAnswer(inv -> rowReading(c, inv.getArgument(1),
				without).plain());
		when(resolver.resolveForComponentWithRow(same(c), any(), any(UUID.class)))
				.thenAnswer(inv -> rowReading(c, inv.getArgument(1), without).with(inv.getArgument(2)));
	}

	private Reading rowReading(ComponentData c, TeaProfileData row, Reading without) {
		if (null == row || TeaComponentProfileMode.FOLLOW_PERSPECTIVE == row.getMode()) return without;
		return plain(resolution(TeaProfileSource.COMPONENT, c.getUuid(), row.getVisibility(), row.getPublishing()));
	}

	private static String line(String label, TeaExposureChange x) {
		return label + ": " + x.before() + " " + x.after() + " " + x.path() + " " + x.afterSource() + " "
				+ x.afterSourceObject();
	}

	private String membershipLine(String label, Reading before, Reading after, TeaPublicationData... ps)
			throws RelizaException {
		stored(cd, before);
		joined(cd, after);
		publications(cd, ps);
		return line(label, service.assessMembership(cd, List.of(alpha.uuid(), beta.uuid())));
	}

	private TeaProfileInputDto followAlpha() {
		return TeaProfileInputDto.builder().mode(TeaComponentProfileMode.FOLLOW_PERSPECTIVE)
				.followedPerspective(alpha.uuid()).build();
	}

	private static TeaProfileInputDto overrideRow(TeaVisibility visibility, TeaPublishing publishing) {
		return override().toBuilder().visibility(visibility).publishing(publishing).build();
	}

	@Test
	void aMembershipChangeIntoAConflictThatServesARecordedRowIsAnAdminsAct() throws RelizaException {
		Reading servesB = conflictWith(uB, betaE());
		List<String> lines = new ArrayList<>();
		lines.add(membershipLine("recorded E", plain(alphaD()), servesB, recorded(uB)));
		lines.add(membershipLine("second of two rows", plain(alphaD()), servesB, recorded(uO), recorded(uO), recorded(uB)));
		lines.add(membershipLine("hidden publication", plain(alphaD()), servesB,
				publication(TeaPublicationState.HIDDEN, uB, null)));
		lines.add(membershipLine("nothing recorded", plain(alphaD()), servesB));
		lines.add(membershipLine("another row recorded", plain(alphaD()), servesB, recorded(uO), recorded(null)));
		lines.add(membershipLine("recorded by a cascade child", plain(alphaD()), servesB,
				publication(TeaPublicationState.PUBLISHED, uB, UUID.randomUUID())));
		lines.add(membershipLine("recorded D", plain(alphaD()), conflictWith(uB, betaD()), recorded(uB)));
		lines.add(membershipLine("already served through it", servesB, servesB, recorded(uB)));
		lines.add(membershipLine("out of a conflict that serves, to N1", servesB, plain(orgN1()), recorded(uB)));
		lines.add(membershipLine("out of a conflict that serves, to D", servesB, plain(alphaD()), recorded(uB)));
		lines.add(membershipLine("from E, still served", plain(betaE()), servesB, recorded(uB)));
		lines.add(membershipLine("out of a conflict that serves, to E", servesB, plain(betaE()), recorded(uB)));
		lines.add(membershipLine("another publication becomes readable",
				new Reading(conflict(), Map.of(uB, betaE(), uO, conflict())),
				new Reading(conflict(), Map.of(uB, betaE(), uO, alphaE())), recorded(uB), recorded(uO)));
		lines.add(membershipLine("from N1", plain(orgN1()), servesB, recorded(uB)));
		lines.add(membershipLine("not a conflict", plain(alphaD()), plain(alphaD()), recorded(uB)));
		lines.add(membershipLine("from a conflict that serves nothing", plain(conflict()), servesB, recorded(uB)));
		lines.add(membershipLine("out of a conflict that serves, to a conflict that serves nothing", servesB,
				plain(conflict()), recorded(uB)));
		String b = "PERSPECTIVE " + beta.uuid();
		String a = "PERSPECTIVE " + alpha.uuid();
		assertEquals(List.of("recorded E: PRIVATE PUBLIC MEMBERSHIP_RESOLVES_PUBLIC " + b,
				"second of two rows: PRIVATE PUBLIC MEMBERSHIP_RESOLVES_PUBLIC " + b,
				"hidden publication: PRIVATE UNRESOLVED NONE null null",
				"nothing recorded: PRIVATE UNRESOLVED NONE null null",
				"another row recorded: PRIVATE UNRESOLVED NONE null null",
				"recorded by a cascade child: PRIVATE UNRESOLVED NONE null null",
				"recorded D: PRIVATE UNRESOLVED NONE null null",
				"already served through it: PUBLIC PUBLIC NONE " + b,
				"out of a conflict that serves, to N1: PUBLIC PRIVATE NONE ORGANIZATION null",
				"out of a conflict that serves, to D: PUBLIC PRIVATE MEMBERSHIP_RESOLVES_PUBLIC " + a,
				"from E, still served: PUBLIC PUBLIC NONE " + b,
				"out of a conflict that serves, to E: UNRESOLVED PUBLIC MEMBERSHIP_RESOLVES_PUBLIC " + b,
				"another publication becomes readable: UNRESOLVED PUBLIC MEMBERSHIP_RESOLVES_PUBLIC " + a,
				"from N1: PRIVATE PUBLIC MEMBERSHIP_RESOLVES_PUBLIC " + b,
				"not a conflict: PRIVATE PRIVATE NONE " + a,
				"from a conflict that serves nothing: UNRESOLVED PUBLIC MEMBERSHIP_RESOLVES_PUBLIC " + b,
				"out of a conflict that serves, to a conflict that serves nothing: PUBLIC UNRESOLVED NONE null null"),
				lines);

		// the act in the state of (1), with no assessment before it
		stored(cd, plain(alphaD()));
		joined(cd, servesB);
		publications(cd, recorded(uB));
		for (TeaCaller caller : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SCOPE_PUBLISHER)) {
			assertEquals("Only an organization admin can change the perspectives of component widget: with them, it "
					+ "resolves to the PUBLIC TEA profile of perspective Beta", assertThrows(RelizaException.class,
							() -> service.requireMembershipAllowed(cd, List.of(alpha.uuid(), beta.uuid()), caller))
							.getMessage(), caller.name());
		}
		for (TeaCaller caller : List.of(TeaCaller.ORG_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC,
					service.requireMembershipAllowed(cd, List.of(alpha.uuid(), beta.uuid()), caller).path(), caller.name());
		}
		publications(cd);
		assertEquals(TeaPublicPath.NONE,
				service.requireMembershipAllowed(cd, List.of(alpha.uuid(), beta.uuid()), TeaCaller.SCOPE_ADMIN).path());
	}

	@Test
	void aRemovalOrAFollowIntoAConflictThatServesARecordedRowIsAnAdminsAct() throws RelizaException {
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PUBLIC,
				TeaPublishing.DISABLED);
		stored(cd, plain(ownD(cd)));
		ownRow(cd, conflictWith(uB, betaE()));
		List<String> lines = new ArrayList<>();
		publications(cd);
		lines.add(line("removal, nothing recorded", service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid())));
		lines.add(line("follow, nothing recorded", service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(),
				followAlpha())));
		publications(cd, publication(TeaPublicationState.HIDDEN, uB, null));
		lines.add(line("removal, hidden publication",
				service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid())));
		lines.add(line("follow, hidden publication", service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(),
				followAlpha())));
		publications(cd, recorded(uB));
		lines.add(line("removal", service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid())));
		lines.add(line("follow", service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha())));
		String b = "PERSPECTIVE " + beta.uuid();
		assertEquals(List.of("removal, nothing recorded: PRIVATE UNRESOLVED NONE null null",
				"follow, nothing recorded: PRIVATE UNRESOLVED NONE null null",
				"removal, hidden publication: PRIVATE UNRESOLVED NONE null null",
				"follow, hidden publication: PRIVATE UNRESOLVED NONE null null",
				"removal: PRIVATE PUBLIC REMOVAL_RESOLVES_PUBLIC " + b,
				"follow: PRIVATE PUBLIC FOLLOW_RESOLVES_PUBLIC " + b), lines);

		for (TeaCaller caller : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SCOPE_PUBLISHER, TeaCaller.SYSTEM)) {
			assertEquals("Only an organization admin can remove the TEA profile of component widget: without it, it "
					+ "resolves to the PUBLIC TEA profile of perspective Beta", assertThrows(RelizaException.class,
							() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), caller, WU))
							.getMessage(), caller.name());
		}
		assertEquals("Only an organization admin can make component widget follow perspective Alpha: it resolves to the "
				+ "PUBLIC TEA profile of perspective Beta", refused(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(),
						TeaCaller.SCOPE_ADMIN).getMessage());
		assertEquals(1, stored.size());
		verify(repository, never()).delete(any());
		verify(repository, never()).save(any());
		verify(auditService, never()).createAndSaveAuditRecord(eq(TableName.TEA_PROFILE), any());
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.ORG_ADMIN, WU));
		assertTrue(stored.isEmpty());

		// saves and a removal over a component whose stored state is a conflict that serves through uB
		Reading servesB = conflictWith(uB, betaE());
		stored(cd, servesB);
		ownRow(cd, servesB);
		String w = "COMPONENT " + cd.getUuid();
		assertEquals("override from a conflict that serves: PUBLIC PRIVATE NONE " + w, line(
				"override from a conflict that serves", service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(),
						overrideRow(TeaVisibility.PRIVATE, TeaPublishing.DISABLED))));
		assertEquals("override E from a conflict that serves: UNRESOLVED PUBLIC ROW_PUBLIC " + w, line(
				"override E from a conflict that serves", service.assessSave(org, TeaProfileScope.COMPONENT,
						cd.getUuid(), overrideRow(TeaVisibility.PUBLIC, TeaPublishing.ENABLED))));
		assertEquals("override D from a conflict that serves: PUBLIC PRIVATE ROW_PUBLIC " + w, line(
				"override D from a conflict that serves", service.assessSave(org, TeaProfileScope.COMPONENT,
						cd.getUuid(), overrideRow(TeaVisibility.PUBLIC, TeaPublishing.DISABLED))));
		ownRow(cd, plain(alphaE()));
		assertEquals("follow out of a conflict that serves, to E: UNRESOLVED PUBLIC FOLLOW_RESOLVES_PUBLIC PERSPECTIVE "
				+ alpha.uuid(), line("follow out of a conflict that serves, to E",
						service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha())));
		ownRow(cd, plain(orgE()));
		assertEquals("removal out of a conflict that serves, to E: UNRESOLVED PUBLIC REMOVAL_RESOLVES_PUBLIC ORGANIZATION "
				+ "null", line("removal out of a conflict that serves, to E",
						service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid())));
		publications(cd);
		assertEquals("override from a conflict that serves nothing: UNRESOLVED PRIVATE NONE " + w, line(
				"override from a conflict that serves nothing", service.assessSave(org, TeaProfileScope.COMPONENT,
						cd.getUuid(), overrideRow(TeaVisibility.PRIVATE, TeaPublishing.DISABLED))));
		publications(cd, recorded(uB));
		ownRow(cd, servesB);
		assertEquals("removal from a conflict that serves: PUBLIC PUBLIC NONE PERSPECTIVE " + beta.uuid(), line(
				"removal from a conflict that serves", service.assessRemoval(org, TeaProfileScope.COMPONENT,
						cd.getUuid())));
	}

	// ---- row 22: the member loops ----

	private ComponentData member(String name) {
		ComponentData m = new ComponentData();
		m.setUuid(UUID.randomUUID());
		m.setOrg(org);
		m.setName(name);
		m.setPerspectives(new LinkedHashSet<>(List.of(alpha.uuid(), beta.uuid())));
		return m;
	}

	/** {@code m} resolves to {@code before} now and to {@code after} without Beta, as a row removal and as a deletion. */
	private void withoutBeta(ComponentData m, Reading before, Reading after) {
		stored(m, before);
		joined(m, after);
		when(resolver.resolveForComponentWithoutPerspectiveRow(m, beta.uuid())).thenReturn(after.plain());
		when(resolver.resolveForComponentWithoutPerspectiveRow(same(m), eq(beta.uuid()), any(UUID.class)))
				.thenAnswer(inv -> after.with(inv.getArgument(2)));
	}

	@Test
	void theMemberLoopsListAMemberServedThroughARecordedRow() throws RelizaException {
		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
		when(resolver.effectiveOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid())).thenReturn(betaD());
		when(resolver.parentOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid())).thenReturn(
				resolution(TeaProfileSource.ORGANIZATION, null, TeaVisibility.PUBLIC, TeaPublishing.DISABLED));
		Reading servesA = conflictWith(uB, alphaE());
		ComponentData k1 = member("k1");
		ComponentData k2 = member("k2");
		ComponentData k3 = member("k3");
		ComponentData k4 = member("k4");
		ComponentData k5 = member("k5");
		withoutBeta(k1, plain(ownD(k1)), servesA);
		publications(k1, recorded(uB));
		withoutBeta(k2, plain(ownD(k2)), servesA);
		withoutBeta(k3, servesA, servesA);
		publications(k3, recorded(uB));
		withoutBeta(k4, plain(ownD(k4)), plain(orgE()));
		withoutBeta(k5, plain(ownD(k5)), servesA);
		publications(k5, publication(TeaPublicationState.HIDDEN, uB, null));
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(k4, k3, k5, k1, k2));

		List<String> lines = new ArrayList<>();
		for (TeaExposureChange x : List.of(service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid()),
				service.assessPerspectiveDeletion(org, beta.uuid()))) {
			lines.add(x.before() + " " + x.after() + " " + x.path());
			x.widened().forEach(m -> lines.add(m.name() + " " + m.afterSource() + " " + m.afterSourceObject() + " "
					+ m.component()));
		}
		List<String> one = List.of("PRIVATE PRIVATE REMOVAL_RESOLVES_PUBLIC",
				"k1 PERSPECTIVE " + alpha.uuid() + " " + k1.getUuid(), "k4 ORGANIZATION null " + k4.getUuid());
		List<String> expected = new ArrayList<>(one);
		expected.addAll(one);
		assertEquals(expected, lines);

		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(k3, k2, k1));
		assertEquals("Only an organization admin can remove the TEA profile of perspective Beta: without it, 1 component(s) "
				+ "resolve to a PUBLIC TEA profile, for instance component k1 to the PUBLIC TEA profile of perspective Alpha",
				assertThrows(RelizaException.class, () -> service.deleteProfile(org, TeaProfileScope.PERSPECTIVE,
						beta.uuid(), TeaCaller.SCOPE_ADMIN, WU)).getMessage());
		assertEquals("Only an organization admin can delete perspective Beta: without it, component k1 resolves to the "
				+ "PUBLIC TEA profile of perspective Alpha", assertThrows(RelizaException.class,
						() -> service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.SCOPE_ADMIN))
						.getMessage());
		assertEquals(1, stored.size());

		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of(k3, k5, k2));
		TeaExposureChange none = service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.SCOPE_ADMIN);
		assertEquals(TeaPublicPath.NONE, none.path());
		assertTrue(none.widened().isEmpty());
		assertTrue(service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), TeaCaller.SCOPE_ADMIN, WU));
	}

	// ---- row 23: the component's row lock ----

	/** The component as committed after a concurrent membership change: in Alpha. */
	private ComponentData lockedInAlpha() {
		ComponentData locked = new ComponentData();
		locked.setUuid(cd.getUuid());
		locked.setOrg(org);
		locked.setName(cd.getName());
		locked.setPerspectives(new LinkedHashSet<>(List.of(alpha.uuid())));
		return locked;
	}

	@Test
	void aComponentRowWriteDecidesUnderTheComponentLock() throws RelizaException {
		TeaProfile row = storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE,
				TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
		ComponentData locked = lockedInAlpha();
		when(componentService.getComponentDataWriteLocked(cd.getUuid())).thenReturn(locked);
		stored(cd, plain(ownD(cd)));
		ownRow(cd, plain(resolution(TeaProfileSource.ORGANIZATION, null, TeaVisibility.PUBLIC, TeaPublishing.DISABLED)));
		joined(cd, plain(ownD(cd)));
		stored(locked, plain(ownD(locked)));
		when(resolver.resolveForComponentWithRow(same(locked), any())).thenReturn(alphaE());

		assertEquals(TeaPublicPath.NONE, service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid()).path());
		assertEquals(TeaPublicPath.NONE,
				service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha()).path());
		assertEquals(TeaPublicPath.NONE, service.assessMembership(cd, List.of(alpha.uuid())).path());
		verify(componentService, never()).getComponentDataWriteLocked(any());
		verify(entityManager, never()).refresh(any());

		clearInvocations(resolver);
		assertEquals("Only an organization admin can remove the TEA profile of component widget: without it, it resolves "
				+ "to the PUBLIC TEA profile of perspective Alpha", assertThrows(RelizaException.class,
						() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN,
								WU)).getMessage());
		InOrder removal = inOrder(componentService, entityManager, resolver);
		removal.verify(componentService).getComponentDataWriteLocked(cd.getUuid());
		removal.verify(entityManager).refresh(row);
		removal.verify(resolver).resolveForComponent(same(locked));
		removal.verify(resolver).resolveForComponentWithRow(same(locked), isNull());

		clearInvocations(componentService, entityManager, resolver);
		assertEquals("Only an organization admin can make component widget follow perspective Alpha: it resolves to the "
				+ "PUBLIC TEA profile of perspective Alpha", refused(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(),
						TeaCaller.SCOPE_ADMIN).getMessage());
		InOrder follow = inOrder(componentService, entityManager, resolver);
		follow.verify(componentService).getComponentDataWriteLocked(cd.getUuid());
		follow.verify(entityManager).refresh(row);
		follow.verify(resolver).resolveForComponent(same(locked));
		assertEquals(1, stored.size());
		verify(repository, never()).delete(any());
		verify(repository, never()).save(any());

		clearInvocations(componentService, entityManager, resolver);
		service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.ORG_ADMIN);
		InOrder membership = inOrder(entityManager, resolver);
		membership.verify(entityManager).refresh(row);
		membership.verify(resolver).resolveForComponent(cd);
		verify(componentService, never()).getComponentDataWriteLocked(any());

		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PRIVATE, TeaPublishing.DISABLED);
		assertTrue(service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), TeaCaller.SCOPE_ADMIN, WU));
		save(TeaProfileScope.ORGANIZATION, null, full(), TeaCaller.SCOPE_ADMIN);
		verify(componentService, never()).getComponentDataWriteLocked(any());
	}

	@Test
	void aRowRemovedWhileTheRemovalWaitedIsNotRemovedAgain() throws RelizaException {
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.DISABLED);
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN, WU));
		verify(repository, times(1)).delete(any());

		clearInvocations(repository, auditService);
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.DISABLED);
		when(componentService.getComponentDataWriteLocked(cd.getUuid())).thenAnswer(inv -> {
			stored.clear();
			return cd;
		});
		assertFalse(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN, WU));
		verify(repository, never()).delete(any());
		verify(auditService, never()).createAndSaveAuditRecord(eq(TableName.TEA_PROFILE), any());
	}

	@Test
	void aLockThatIsNotGrantedStopsTheActAndWritesNothing() throws RelizaException {
		TeaProfileInputDto n1 = overrideRow(TeaVisibility.PRIVATE, TeaPublishing.DISABLED);
		save(TeaProfileScope.COMPONENT, cd.getUuid(), n1, TeaCaller.SCOPE_ADMIN);
		save(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), TeaCaller.SCOPE_ADMIN);
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN, WU));
		verify(repository, times(2)).save(any());
		verify(repository, times(1)).delete(any());

		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.DISABLED);
		CannotAcquireLockException busy = new CannotAcquireLockException("lock timeout");
		when(componentService.getComponentDataWriteLocked(cd.getUuid())).thenThrow(busy);
		clearInvocations(repository, auditService, entityManager, resolver);
		for (TeaCaller caller : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.ORG_ADMIN)) {
			List<Executable> acts = List.of(
					() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), caller, WU),
					() -> service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), n1, caller, WU),
					() -> service.saveProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), caller, WU));
			for (Executable act : acts) {
				assertSame(busy, assertThrows(CannotAcquireLockException.class, act), caller.name());
			}
		}
		assertEquals(1, stored.size());
		verify(repository, never()).delete(any());
		verify(repository, never()).save(any());
		verify(auditService, never()).createAndSaveAuditRecord(eq(TableName.TEA_PROFILE), any());
		verify(entityManager, never()).refresh(any());
		verify(resolver, never()).resolveForComponent(any());
		verify(resolver, never()).resolveForComponentWithRow(any(), any());
	}
}
