/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaComponentProfileMode;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.dto.TeaProfileInputDto;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService.TeaCaller;
import io.reliza.service.TeaProfileService.TeaExposureChange;
import io.reliza.service.TeaProfileService.TeaPublicPath;
import io.reliza.service.TeaProfileService.TeaWidenedComponent;

/**
 * Task FDAW-96, architecture rows 1 to 9b: the TEA dry-runs report what anyone can read (publishing ENABLED and
 * visibility PUBLIC, {@link TeaAuthorizationService#servesAnyone}), and the organization-admin gate is the base's
 * rule (a PUBLIC profile anew, whatever its publishing) or a resolution that becomes readable by anyone. The five
 * states: N1 PRIVATE/DISABLED, N2 PRIVATE/ENABLED, D PUBLIC/DISABLED, E PUBLIC/ENABLED, X a CONFLICT.
 */
class TeaProfileEffectivelyPublicGateTest extends TeaProfileServiceTestBase {

	private enum St { N1, N2, D, E, X }

	/** The pairs on which an act that changes a resolution has its path (table A, rows A1, A2, A3, A5, A6). */
	private static final List<String> GATED_PAIRS = List.of("N1>D", "N1>E", "N2>D", "N2>E", "D>E", "X>D", "X>E");

	private static final String ROW_TEXT =
			"Only an organization admin can save a PUBLIC TEA profile; an admin can make it PRIVATE first";

	@FunctionalInterface
	private interface Assessment {
		TeaExposureChange of(St before, St after) throws RelizaException;
	}

	private TeaResolvedProfile st(St s, TeaProfileSource source, UUID object) {
		return switch (s) {
			case N1 -> resolution(source, object, TeaVisibility.PRIVATE, TeaPublishing.DISABLED);
			case N2 -> resolution(source, object, TeaVisibility.PRIVATE, TeaPublishing.ENABLED);
			case D -> resolution(source, object, TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
			case E -> resolution(source, object, TeaVisibility.PUBLIC, TeaPublishing.ENABLED);
			case X -> conflict();
		};
	}

	private static String value(St s) {
		return St.E == s ? "PUBLIC" : St.X == s ? "UNRESOLVED" : "PRIVATE";
	}

	/** The 25 expected lines: PUBLIC only for E, UNRESOLVED only for X, {@code path} on the seven gated pairs. */
	private static List<String> expectedMatrix(TeaPublicPath path) {
		List<String> out = new ArrayList<>();
		for (St b : St.values()) {
			for (St a : St.values()) {
				String pair = b + ">" + a;
				out.add(pair + ": " + value(b) + " " + value(a) + " "
						+ (GATED_PAIRS.contains(pair) ? path : TeaPublicPath.NONE));
			}
		}
		return out;
	}

	private static List<String> matrix(Assessment assessment) throws RelizaException {
		List<String> out = new ArrayList<>();
		for (St b : St.values()) {
			for (St a : St.values()) {
				TeaExposureChange x = assessment.of(b, a);
				out.add(b + ">" + a + ": " + x.before() + " " + x.after() + " " + x.path());
			}
		}
		return out;
	}

	private TeaProfileInputDto followAlpha() {
		return TeaProfileInputDto.builder().mode(TeaComponentProfileMode.FOLLOW_PERSPECTIVE)
				.followedPerspective(alpha.uuid()).build();
	}

	private static TeaProfileInputDto row(St s) {
		TeaProfileInputDto in = full();
		return switch (s) {
			case N1 -> in;
			case N2 -> in.toBuilder().publishing(TeaPublishing.ENABLED).build();
			case D -> in.toBuilder().visibility(TeaVisibility.PUBLIC).build();
			case E -> in.toBuilder().visibility(TeaVisibility.PUBLIC).publishing(TeaPublishing.ENABLED).build();
			case X -> throw new IllegalArgumentException("no row is a conflict");
		};
	}

	/** The component resolves to {@code before} now, with its follow of Alpha to {@code followed}, without its row to {@code parent}. */
	private void component(TeaResolvedProfile before, TeaResolvedProfile followed, TeaResolvedProfile parent) {
		when(resolver.resolveForComponent(cd)).thenReturn(before);
		when(resolver.resolveForComponentWithRow(eq(cd), any())).thenAnswer(inv -> {
			TeaProfileData r = inv.getArgument(1);
			if (null == r) return parent;
			if (TeaComponentProfileMode.FOLLOW_PERSPECTIVE == r.getMode()) return followed;
			return resolution(TeaProfileSource.COMPONENT, cd.getUuid(), r.getVisibility(), r.getPublishing());
		});
	}

	private void membership(ComponentData c, TeaResolvedProfile before, TeaResolvedProfile after) {
		when(resolver.resolveForComponent(c)).thenReturn(before);
		when(resolver.resolveForComponentWithPerspectives(eq(c), any())).thenReturn(after);
	}

	private ComponentData member(String name) {
		ComponentData m = new ComponentData();
		m.setUuid(UUID.randomUUID());
		m.setOrg(org);
		m.setName(name);
		m.setPerspectives(new LinkedHashSet<>(List.of(alpha.uuid(), beta.uuid())));
		return m;
	}

	@Test
	void thePredicateIsWhatAnAnonymousCallerIsServed() {
		TeaAuthorizationService authorization = new TeaAuthorizationService();
		TeaResolvedProfile e = st(St.E, TeaProfileSource.ORGANIZATION, null);
		Map<String, TeaResolvedProfile> rs = new LinkedHashMap<>();
		for (St s : St.values()) rs.put(s.name(), st(s, TeaProfileSource.ORGANIZATION, null));
		rs.put("XE", new TeaResolvedProfile(TeaResolutionStatus.CONFLICT, TeaProfileSource.PERSPECTIVE, null, e.profile(),
				List.of(alpha, beta)));
		rs.put("NP", TeaResolvedProfile.resolved(TeaProfileSource.DEFAULT, null, null));
		rs.put("null", null);
		List<String> lines = new ArrayList<>();
		for (Map.Entry<String, TeaResolvedProfile> en : rs.entrySet()) {
			TeaResolvedProfile r = en.getValue();
			TeaProfileData p = null == r ? null : r.profile();
			lines.add(en.getKey() + ": "
					+ authorization.accessToComponent(TeaAuthorizationService.TeaCaller.anonymous(), org, cd, r) + " "
					+ TeaAuthorizationService.servesAnyone(r) + " " + TeaProfileService.visibilityOf(r) + " "
					+ TeaAuthorizationService.servesAnyone(p));
		}
		assertEquals(List.of("N1: CONCEAL false PRIVATE false", "N2: UNAUTHENTICATED false PRIVATE false",
				"D: CONCEAL false PRIVATE false", "E: SERVE true PUBLIC true", "X: CONCEAL false UNRESOLVED false",
				"XE: CONCEAL false UNRESOLVED true", "NP: CONCEAL false UNRESOLVED false",
				"null: CONCEAL false UNRESOLVED false"), lines);
	}

	@Test
	void aRemovalIsAPathOntoANewPublicProfileOrOneThatBecomesReadable() throws RelizaException {
		assertEquals(expectedMatrix(TeaPublicPath.REMOVAL_RESOLVES_PUBLIC), matrix((b, a) -> {
			component(st(b, TeaProfileSource.COMPONENT, cd.getUuid()), null, st(a, TeaProfileSource.ORGANIZATION, null));
			return service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid());
		}));
	}

	@Test
	void theHeadlineRemovalIsRefusedWithoutAnAdminAndDoneWithOne() throws RelizaException {
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PUBLIC,
				TeaPublishing.DISABLED);
		component(st(St.D, TeaProfileSource.COMPONENT, cd.getUuid()), null, st(St.E, TeaProfileSource.ORGANIZATION, null));
		for (TeaCaller caller : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SCOPE_PUBLISHER, TeaCaller.SYSTEM)) {
			assertEquals("Only an organization admin can remove the TEA profile of component widget: without it, it "
					+ "resolves to the PUBLIC TEA profile of the organization", assertThrows(RelizaException.class,
							() -> service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), caller, WU))
							.getMessage(), caller.name());
		}
		assertEquals(1, stored.size());
		verify(repository, never()).delete(any());
		verify(auditService, never()).createAndSaveAuditRecord(eq(TableName.TEA_PROFILE), any());

		component(st(St.D, TeaProfileSource.COMPONENT, cd.getUuid()), null, st(St.D, TeaProfileSource.ORGANIZATION, null));
		assertEquals(TeaPublicPath.NONE, service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid()).path());

		component(st(St.D, TeaProfileSource.COMPONENT, cd.getUuid()), null, st(St.E, TeaProfileSource.ORGANIZATION, null));
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.ORG_ADMIN, WU));
		assertTrue(stored.isEmpty());
	}

	@Test
	void aFollowIsAPathOntoANewPublicProfileOrOneThatBecomesReadable() throws RelizaException {
		assertEquals(expectedMatrix(TeaPublicPath.FOLLOW_RESOLVES_PUBLIC), matrix((b, a) -> {
			component(st(b, TeaProfileSource.COMPONENT, cd.getUuid()),
					st(a, TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha.uuid()), defaults());
			return service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha());
		}));

		component(st(St.D, TeaProfileSource.COMPONENT, cd.getUuid()),
				st(St.E, TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha.uuid()), defaults());
		assertEquals("Only an organization admin can make component widget follow perspective Alpha: it resolves to the "
				+ "PUBLIC TEA profile of perspective Alpha", refused(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(),
						TeaCaller.SCOPE_ADMIN).getMessage());
		verify(repository, never()).save(any());
		TeaProfileData saved = save(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), TeaCaller.ORG_ADMIN);
		assertEquals(alpha.uuid(), saved.getFollowedPerspective());
		assertEquals(1, stored.size());
	}

	@Test
	void aMembershipChangeIsAPathOntoANewPublicProfileOrOneThatBecomesReadable() throws RelizaException {
		assertEquals(expectedMatrix(TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC), matrix((b, a) -> {
			membership(cd, st(b, TeaProfileSource.ORGANIZATION, null), st(a, TeaProfileSource.PERSPECTIVE, alpha.uuid()));
			return service.assessMembership(cd, List.of(alpha.uuid()));
		}));

		membership(cd, st(St.D, TeaProfileSource.ORGANIZATION, null), st(St.E, TeaProfileSource.PERSPECTIVE, alpha.uuid()));
		for (TeaCaller caller : List.of(TeaCaller.SCOPE_ADMIN, TeaCaller.SCOPE_PUBLISHER)) {
			assertEquals("Only an organization admin can change the perspectives of component widget: with them, it "
					+ "resolves to the PUBLIC TEA profile of perspective Alpha", assertThrows(RelizaException.class,
							() -> service.requireMembershipAllowed(cd, List.of(alpha.uuid()), caller)).getMessage(),
					caller.name());
		}
		for (TeaCaller caller : List.of(TeaCaller.ORG_ADMIN, TeaCaller.SYSTEM)) {
			assertEquals(TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC,
					service.requireMembershipAllowed(cd, List.of(alpha.uuid()), caller).path(), caller.name());
		}
	}

	@Test
	void aRowSaveReportsWhatIsReadableAndKeepsTheRowRule() throws RelizaException {
		List<St> saved = List.of(St.N1, St.N2, St.D, St.E);
		Map<TeaProfileScope, List<String>> expected = new LinkedHashMap<>();
		Map<TeaProfileScope, List<String>> actual = new LinkedHashMap<>();
		for (TeaProfileScope scope : List.of(TeaProfileScope.COMPONENT, TeaProfileScope.PERSPECTIVE,
				TeaProfileScope.ORGANIZATION)) {
			UUID object = switch (scope) {
				case COMPONENT -> cd.getUuid();
				case PERSPECTIVE -> alpha.uuid();
				case ORGANIZATION -> null;
			};
			List<String> exp = new ArrayList<>();
			List<String> act = new ArrayList<>();
			for (St b : St.values()) {
				TeaResolvedProfile before = st(b, TeaProfileSource.ORGANIZATION, null);
				component(before, null, defaults());
				when(resolver.effectiveOfScope(org, scope, object)).thenReturn(before);
				for (St s : saved) {
					TeaProfileInputDto in = TeaProfileScope.COMPONENT == scope
							? row(s).toBuilder().mode(TeaComponentProfileMode.OVERRIDE).build() : row(s);
					TeaExposureChange x = service.assessSave(org, scope, object, in);
					act.add(b + ">" + s + ": " + x.before() + " " + x.after() + " " + x.path());
					exp.add(b + ">" + s + ": " + value(b) + " " + (St.E == s ? "PUBLIC" : "PRIVATE") + " "
							+ (St.D == s || St.E == s ? TeaPublicPath.ROW_PUBLIC : TeaPublicPath.NONE));
				}
			}
			expected.put(scope, exp);
			actual.put(scope, act);
		}
		assertEquals(expected, actual);
	}

	@Test
	void aPublicRowWithPublishingOffIsStillAnAdminsSave() throws RelizaException {
		TeaProfileInputDto d = row(St.D);
		assertEquals(ROW_TEXT, refused(TeaProfileScope.COMPONENT, cd.getUuid(),
				d.toBuilder().mode(TeaComponentProfileMode.OVERRIDE).build(), TeaCaller.SCOPE_ADMIN).getMessage());
		assertEquals(ROW_TEXT, refused(TeaProfileScope.PERSPECTIVE, alpha.uuid(), d, TeaCaller.SCOPE_ADMIN).getMessage());
		assertEquals(ROW_TEXT, refused(TeaProfileScope.ORGANIZATION, null, d, TeaCaller.SCOPE_ADMIN).getMessage());
		verify(repository, never()).save(any());
		assertTrue(stored.isEmpty());

		TeaProfileData n2 = save(TeaProfileScope.COMPONENT, cd.getUuid(),
				row(St.N2).toBuilder().mode(TeaComponentProfileMode.OVERRIDE).build(), TeaCaller.SCOPE_ADMIN);
		assertEquals(TeaPublishing.ENABLED, n2.getPublishing());
		assertEquals(1, stored.size());
	}

	// ---- rows 8 and 9: the member loops ----

	/** The nine direct members of Beta, handed over out of order; each as {@code name -> before > after}. */
	private List<ComponentData> nineMembers(boolean deletion, String... names) {
		Map<String, St[]> pairs = Map.of("m1", new St[] { St.N1, St.E }, "m2", new St[] { St.D, St.D },
				"m3", new St[] { St.E, St.E }, "m4", new St[] { St.X, St.E }, "m5", new St[] { St.N1, St.D },
				"m6", new St[] { St.E, St.D }, "m7", new St[] { St.D, St.E }, "m8", new St[] { St.X, St.D },
				"m9", new St[] { St.E, St.X });
		List<ComponentData> out = new ArrayList<>();
		for (String name : names) {
			ComponentData m = member(name);
			St[] p = pairs.get(name);
			TeaResolvedProfile after = st(p[1], TeaProfileSource.PERSPECTIVE, alpha.uuid());
			when(resolver.resolveForComponent(m)).thenReturn(st(p[0], TeaProfileSource.PERSPECTIVE, beta.uuid()));
			if (deletion) {
				when(resolver.resolveForComponentWithPerspectives(eq(m), any())).thenReturn(after);
			} else {
				when(resolver.resolveForComponentWithoutPerspectiveRow(m, beta.uuid())).thenReturn(after);
			}
			out.add(m);
		}
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(out);
		return out;
	}

	private void betaOwnStep(St before, St parent) {
		when(resolver.effectiveOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid()))
				.thenReturn(st(before, TeaProfileSource.PERSPECTIVE, beta.uuid()));
		when(resolver.parentOfScope(org, TeaProfileScope.PERSPECTIVE, beta.uuid()))
				.thenReturn(st(parent, TeaProfileSource.ORGANIZATION, null));
	}

	/** {@code widened} as lines: name, source, source object, component uuid. */
	private static List<String> widenedLines(List<TeaWidenedComponent> widened) {
		return widened.stream().map(w -> w.name() + " " + w.afterSource() + " " + w.afterSourceObject() + " "
				+ w.component()).toList();
	}

	private List<String> expectedWidened(List<ComponentData> ms, String... names) {
		List<String> out = new ArrayList<>();
		for (String n : names) {
			ComponentData m = ms.stream().filter(c -> n.equals(c.getName())).findFirst().orElseThrow();
			out.add(n + " PERSPECTIVE " + alpha.uuid() + " " + m.getUuid());
		}
		return out;
	}

	private static final String[] ALL_NINE = { "m7", "m3", "m9", "m1", "m5", "m2", "m8", "m6", "m4" };

	@Test
	void aPerspectiveRowRemovalListsTheMembersItGates() throws RelizaException {
		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PUBLIC, TeaPublishing.DISABLED);
		betaOwnStep(St.D, St.D);
		List<ComponentData> ms = nineMembers(false, ALL_NINE);
		TeaExposureChange x = service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid());
		assertEquals("PRIVATE PRIVATE REMOVAL_RESOLVES_PUBLIC", x.before() + " " + x.after() + " " + x.path());
		assertEquals(expectedWidened(ms, "m1", "m4", "m5", "m7", "m8"), widenedLines(x.widened()));
		assertEquals("Only an organization admin can remove the TEA profile of perspective Beta: without it, 5 component(s) "
				+ "resolve to a PUBLIC TEA profile, for instance component m1 to the PUBLIC TEA profile of perspective Alpha",
				removalRefusal());
		for (String gating : List.of("m5", "m7")) {
			nineMembers(false, "m2", gating);
			assertEquals("Only an organization admin can remove the TEA profile of perspective Beta: without it, "
					+ "1 component(s) resolve to a PUBLIC TEA profile, for instance component " + gating
					+ " to the PUBLIC TEA profile of perspective Alpha", removalRefusal());
		}
		assertEquals(1, stored.size());

		nineMembers(false, "m9", "m6", "m3", "m2");
		TeaExposureChange none = service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid());
		assertEquals(TeaPublicPath.NONE, none.path());
		assertTrue(none.widened().isEmpty());
		assertTrue(service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), TeaCaller.SCOPE_ADMIN, WU));
		assertTrue(stored.isEmpty());
	}

	private String removalRefusal() {
		return assertThrows(RelizaException.class,
				() -> service.deleteProfile(org, TeaProfileScope.PERSPECTIVE, beta.uuid(), TeaCaller.SCOPE_ADMIN, WU))
				.getMessage();
	}

	private String deletionRefusal() {
		return assertThrows(RelizaException.class,
				() -> service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.SCOPE_ADMIN)).getMessage();
	}

	@Test
	void aPerspectiveDeletionListsTheMembersItGates() throws RelizaException {
		betaOwnStep(St.D, St.D);
		List<ComponentData> ms = nineMembers(true, ALL_NINE);
		TeaExposureChange x = service.assessPerspectiveDeletion(org, beta.uuid());
		assertEquals(expectedWidened(ms, "m1", "m4", "m5", "m7", "m8"), widenedLines(x.widened()));
		assertEquals("Only an organization admin can delete perspective Beta: without it, component m1 resolves to the "
				+ "PUBLIC TEA profile of perspective Alpha", deletionRefusal());
		assertEquals(5, service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.ORG_ADMIN).widened().size());
		for (String gating : List.of("m5", "m7")) {
			nineMembers(true, "m2", gating);
			assertEquals("Only an organization admin can delete perspective Beta: without it, component " + gating
					+ " resolves to the PUBLIC TEA profile of perspective Alpha", deletionRefusal());
		}
		nineMembers(true, "m2");
		betaOwnStep(St.D, St.E);
		assertEquals("Only an organization admin can delete perspective Beta: it deletes its TEA profile, without which it "
				+ "resolves to the PUBLIC TEA profile of the organization", deletionRefusal());
		betaOwnStep(St.D, St.D);
		assertEquals(TeaPublicPath.NONE,
				service.requirePerspectiveDeletionAllowed(org, beta.uuid(), TeaCaller.SCOPE_ADMIN).path());
	}

	@Test
	void comingUnderAPublicProfileWithPublishingOffStaysAnAdminsAct() throws RelizaException {
		storedRow(TeaProfileScope.COMPONENT, cd.getUuid(), TeaComponentProfileMode.OVERRIDE, TeaVisibility.PRIVATE,
				TeaPublishing.DISABLED);
		List<String> lines = new ArrayList<>();
		for (St b : List.of(St.N1, St.N2, St.X)) {
			TeaResolvedProfile before = st(b, TeaProfileSource.COMPONENT, cd.getUuid());
			component(before, st(St.D, TeaProfileSource.FOLLOWED_PERSPECTIVE, alpha.uuid()),
					st(St.D, TeaProfileSource.ORGANIZATION, null));
			when(resolver.resolveForComponentWithPerspectives(eq(cd), any()))
					.thenReturn(st(St.D, TeaProfileSource.PERSPECTIVE, alpha.uuid()));
			TeaExposureChange removal = service.assessRemoval(org, TeaProfileScope.COMPONENT, cd.getUuid());
			String removalRefusal = assertThrows(RelizaException.class, () -> service.deleteProfile(org,
					TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.SCOPE_ADMIN, WU)).getMessage();
			lines.add(b + " removal: " + b + ">D: " + removal.before() + " " + removal.after() + " " + removal.path()
					+ " / " + removalRefusal + " / stored " + stored.size());
			TeaExposureChange follow = service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha());
			lines.add(b + " follow: " + b + ">D: " + follow.before() + " " + follow.after() + " " + follow.path() + " / "
					+ refused(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), TeaCaller.SCOPE_ADMIN).getMessage());
			TeaExposureChange join = service.assessMembership(cd, List.of(alpha.uuid()));
			lines.add(b + " membership: " + b + ">D: " + join.before() + " " + join.after() + " " + join.path() + " / "
					+ assertThrows(RelizaException.class, () -> service.requireMembershipAllowed(cd, List.of(alpha.uuid()),
							TeaCaller.SCOPE_ADMIN)).getMessage());
		}
		List<String> expected = new ArrayList<>();
		for (St b : List.of(St.N1, St.N2, St.X)) {
			String before = St.X == b ? "UNRESOLVED" : "PRIVATE";
			expected.add(b + " removal: " + b + ">D: " + before + " PRIVATE REMOVAL_RESOLVES_PUBLIC / Only an organization "
					+ "admin can remove the TEA profile of component widget: without it, it resolves to the PUBLIC TEA "
					+ "profile of the organization / stored 1");
			expected.add(b + " follow: " + b + ">D: " + before + " PRIVATE FOLLOW_RESOLVES_PUBLIC / Only an organization "
					+ "admin can make component widget follow perspective Alpha: it resolves to the PUBLIC TEA profile of "
					+ "perspective Alpha");
			expected.add(b + " membership: " + b + ">D: " + before + " PRIVATE MEMBERSHIP_RESOLVES_PUBLIC / Only an "
					+ "organization admin can change the perspectives of component widget: with them, it resolves to the "
					+ "PUBLIC TEA profile of perspective Alpha");
		}
		assertEquals(expected, lines);
		verify(repository, never()).save(any());
		verify(repository, never()).delete(any());

		assertEquals(TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC,
				service.requireMembershipAllowed(cd, List.of(alpha.uuid()), TeaCaller.ORG_ADMIN).path());
		assertTrue(service.deleteProfile(org, TeaProfileScope.COMPONENT, cd.getUuid(), TeaCaller.ORG_ADMIN, WU));
		assertEquals(alpha.uuid(),
				save(TeaProfileScope.COMPONENT, cd.getUuid(), followAlpha(), TeaCaller.ORG_ADMIN).getFollowedPerspective());
		assertEquals(1, stored.size());
	}

	@Test
	void aPerspectivesOwnStepFollowsTheSameMatrix() throws RelizaException {
		storedRow(TeaProfileScope.PERSPECTIVE, beta.uuid(), null, TeaVisibility.PRIVATE, TeaPublishing.DISABLED);
		when(components.listDirectComponentsOfPerspective(beta.uuid())).thenReturn(List.of());
		Map<String, List<String>> actual = new LinkedHashMap<>();
		actual.put("removal", matrix((b, a) -> {
			betaOwnStep(b, a);
			return service.assessRemoval(org, TeaProfileScope.PERSPECTIVE, beta.uuid());
		}));
		actual.put("deletion", matrix((b, a) -> {
			betaOwnStep(b, a);
			return service.assessPerspectiveDeletion(org, beta.uuid());
		}));
		Map<String, List<String>> expected = new LinkedHashMap<>();
		expected.put("removal", expectedMatrix(TeaPublicPath.REMOVAL_RESOLVES_PUBLIC));
		expected.put("deletion", expectedMatrix(TeaPublicPath.REMOVAL_RESOLVES_PUBLIC));
		assertEquals(expected, actual);
	}
}
