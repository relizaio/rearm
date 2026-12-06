/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.VcsRepositoryData;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.repositories.ComponentRepository;
import io.reliza.service.ComponentService.ComponentResolution;
import io.reliza.service.ComponentService.ComponentResolution.ResolvedBy;
import io.reliza.service.ComponentService.ComponentResolutionStatus;

/**
 * TPF-275 3.1, D1 and D12, mutation round for TPF-276: the pieces the by-name resolution is made of,
 * each called directly so that the layer above it cannot answer for it: the name selection and its
 * texts, the reference rule, the two refusals before a name lookup, the strict repository rule, the
 * resolution's marker of what produced it and the exception a failing call throws, and the name
 * branch of {@code resolveComponentResolutionFromInput}. Collaborators are mocks; no database.
 */
public class ComponentNameResolutionUnitTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final String BLANK = "Component name must not be empty";

	private ComponentService service;
	private VcsRepositoryService vcsRepositoryService;
	private GetComponentService getComponentService;

	@BeforeEach
	void wire() {
		service = spy(new ComponentService(mock(ComponentRepository.class), "http://localhost"));
		vcsRepositoryService = mock(VcsRepositoryService.class);
		getComponentService = mock(GetComponentService.class);
		ReflectionTestUtils.setField(service, "vcsRepositoryService", vcsRepositoryService);
		ReflectionTestUtils.setField(service, "getComponentService", getComponentService);
	}

	private static ComponentData comp(String name, StatusEnum status, UUID vcs) {
		ComponentData cd = new ComponentData();
		cd.setUuid(UUID.randomUUID());
		cd.setName(name);
		cd.setStatus(status);
		cd.setOrg(ORG);
		cd.setVcs(vcs);
		return cd;
	}

	private static AuthHeaderParse key(ApiTypeEnum type) {
		return AuthHeaderParse.builder().type(type).build();
	}

	private void organizationHolds(ComponentData... components) {
		doReturn(List.of(components)).when(service).listComponentDataByOrganization(ORG, ComponentType.COMPONENT,
				ComponentType.PRODUCT);
	}

	private void repositoryNamedBy(String uri, UUID vcs) {
		VcsRepositoryData data = new VcsRepositoryData();
		data.setUuid(vcs);
		when(vcsRepositoryService.getVcsRepositoryDataByUri(ORG, uri)).thenReturn(Optional.of(data));
	}

	// ---------------------------------------------------------------- the selection and its texts

	@Test
	void aBlankNameIsRefusedBeforeAnyCandidateIsLookedAt() {
		List<ComponentData> candidates = List.of(comp("", StatusEnum.ACTIVE, null), comp("  ", StatusEnum.ACTIVE, null));
		for (String blank : new String[] { null, "", " ", "   \t" }) {
			assertEquals(BLANK, assertThrows(RelizaException.class, () -> ComponentService.selectByName(candidates, blank)).getMessage(),
					"selectByName of '" + blank + "'");
			assertEquals(BLANK, assertThrows(RelizaException.class, () -> ComponentService.pickUniqueByName(candidates, blank)).getMessage(),
					"pickUniqueByName of '" + blank + "'");
		}
	}

	@Test
	void theSelectionReturnsEveryActiveCarrierAndThrowsForNoCount() throws RelizaException {
		ComponentData a = comp("Svc-Api", StatusEnum.ACTIVE, null);
		ComponentData b = comp("  svc-api ", StatusEnum.ACTIVE, null);
		ComponentData archived = comp("svc-api", StatusEnum.ARCHIVED, null);
		ComponentData other = comp("svc-api-2", StatusEnum.ACTIVE, null);
		ComponentData partial = comp("svc", StatusEnum.ACTIVE, null);
		ComponentData unnamed = comp(null, StatusEnum.ACTIVE, null);
		List<ComponentData> all = List.of(a, archived, other, b, partial, unnamed);
		assertEquals(List.of(a, b), assertDoesNotThrow(() -> ComponentService.selectByName(all, " SVC-API ")));
		assertEquals(List.of(), ComponentService.selectByName(all, "nobody"));
		assertEquals(List.of(other), ComponentService.selectByName(all, "svc-api-2"));
		assertEquals(List.of(), ComponentService.selectByName(List.of(archived), "svc-api"));
	}

	@Test
	void theTextsOfTheTwoRefusalsAreExact() {
		ComponentData d1 = comp("dup", StatusEnum.ACTIVE, null);
		ComponentData d2 = comp("Dup", StatusEnum.ACTIVE, null);
		ComponentData d3 = comp("DUP ", StatusEnum.ACTIVE, null);
		List<ComponentData> all = List.of(d1, d2, d3, comp("single", StatusEnum.ACTIVE, null));
		assertEquals("No active component or product named 'missing' in this organization",
				assertThrows(RelizaException.class, () -> ComponentService.pickUniqueByName(all, "  missing ")).getMessage());
		assertEquals("Component name 'dup' is ambiguous: 3 active components or products carry it ("
				+ d1.getUuid() + ", " + d2.getUuid() + ", " + d3.getUuid() + "); use the uuid",
				assertThrows(RelizaException.class, () -> ComponentService.pickUniqueByName(all, " dup ")).getMessage());
		List<ComponentData> two = List.of(d1, d2);
		assertEquals("Component name 'dup' is ambiguous: 2 active components or products carry it ("
				+ d1.getUuid() + ", " + d2.getUuid() + "); use the uuid",
				assertThrows(RelizaException.class, () -> ComponentService.pickUniqueByName(two, "dup")).getMessage());
		assertSame(all.get(3), assertDoesNotThrow(() -> ComponentService.pickUniqueByName(all, "SINGLE")));
	}

	// ---------------------------------------------------------------- the reference rule

	@Test
	void aNameReferenceIsNotEmptyAndNotAUuid() {
		assertFalse(assertDoesNotThrow(() -> ComponentService.isNameReference(null)));
		assertFalse(ComponentService.isNameReference(""));
		assertTrue(ComponentService.isNameReference(" "), "spaces only is a name (refused as a blank one)");
		assertTrue(ComponentService.isNameReference("   "));
		assertTrue(ComponentService.isNameReference("svc"));
		assertTrue(ComponentService.isNameReference("svc-api"));
		UUID u = UUID.randomUUID();
		assertFalse(ComponentService.isNameReference(u.toString()));
		assertFalse(ComponentService.isNameReference(" " + u + " "), "a uuid with spaces is still the uuid");
		assertTrue(ComponentService.isNameReference(u + "-x"));
	}

	@Test
	void aNameReferenceRefusesAComponentKeyAndAMissingOrganizationBeforeAnyLookup() throws RelizaException {
		String componentKeyRefusal = "A component name cannot be used with a component-scoped API key; pass the uuid or omit it";
		assertEquals(componentKeyRefusal, assertThrows(RelizaException.class,
				() -> service.resolveComponentReference("svc", key(ApiTypeEnum.COMPONENT), ORG)).getMessage());
		assertEquals(componentKeyRefusal, assertThrows(RelizaException.class,
				() -> service.resolveComponentReference("svc", null, ORG)).getMessage());
		assertEquals("Component name lookup requires an organization-scoped API key", assertThrows(RelizaException.class,
				() -> service.resolveComponentReference("svc", key(ApiTypeEnum.ORGANIZATION_RW), null)).getMessage());
		verify(service, never()).listComponentDataByOrganization(any(), any(ComponentType[].class));

		ComponentData svc = comp("svc", StatusEnum.ACTIVE, null);
		organizationHolds(svc, comp("other", StatusEnum.ACTIVE, null));
		assertEquals(svc.getUuid(), service.resolveComponentReference(" SVC ", key(ApiTypeEnum.ORGANIZATION_RW), ORG));
		assertEquals("No active component or product named 'nope' in this organization", assertThrows(RelizaException.class,
				() -> service.resolveComponentReference("nope", key(ApiTypeEnum.ORGANIZATION_RW), ORG)).getMessage());
		assertEquals(BLANK, assertThrows(RelizaException.class,
				() -> service.resolveComponentReference("   ", key(ApiTypeEnum.ORGANIZATION_RW), ORG)).getMessage());
		UUID u = UUID.randomUUID();
		assertEquals(u, service.resolveComponentReference(u.toString(), key(ApiTypeEnum.ORGANIZATION_RW), ORG),
				"a uuid is never looked up by name");
		assertNull(service.resolveComponentReference(null, key(ApiTypeEnum.ORGANIZATION_RW), ORG));
	}

	// ---------------------------------------------------------------- the strict repository rule (D12)

	@Test
	void theRepositoryRuleRefusesEachMismatchOnItsOwn() throws RelizaException {
		String mismatch = "VCS URI does not match component's VCS repository";
		UUID vcs = UUID.randomUUID();
		ComponentData onVcs = comp("a", StatusEnum.ACTIVE, vcs);
		ComponentData bare = comp("b", StatusEnum.ACTIVE, null);

		// no repository on the component: refused without asking which repository the uri names
		assertEquals(mismatch, assertThrows(RelizaException.class, () -> service.requireVcsUriOfComponent(bare, "github.com/o/r")).getMessage());
		verify(vcsRepositoryService, never()).getVcsRepositoryDataByUri(any(), anyString());

		// the uri names no registered repository of the component's organization
		when(vcsRepositoryService.getVcsRepositoryDataByUri(ORG, "github.com/o/unknown")).thenReturn(Optional.empty());
		assertEquals(mismatch, assertThrows(RelizaException.class, () -> service.requireVcsUriOfComponent(onVcs, "github.com/o/unknown")).getMessage());

		// it names another repository
		repositoryNamedBy("github.com/o/other", UUID.randomUUID());
		assertEquals(mismatch, assertThrows(RelizaException.class, () -> service.requireVcsUriOfComponent(onVcs, "github.com/o/other")).getMessage());

		// it names the component's repository: accepted
		repositoryNamedBy("github.com/o/r", vcs);
		assertDoesNotThrow(() -> service.requireVcsUriOfComponent(onVcs, "github.com/o/r"));
	}

	// ---------------------------------------------------------------- what produced a resolution, and what a failing call throws

	@Test
	void everyFactoryMarksWhatProducedTheResolution() {
		UUID id = UUID.randomUUID();
		assertEquals(ResolvedBy.OTHER, ComponentResolution.found(id).resolvedBy());
		assertEquals(ResolvedBy.NAME, ComponentResolution.foundByName(id).resolvedBy());
		assertEquals(ResolvedBy.VCS_PATH, ComponentResolution.foundByVcsPath(id).resolvedBy());
		assertEquals(ResolvedBy.OTHER, ComponentResolution.notFound("d").resolvedBy());
		assertEquals(ResolvedBy.NAME, ComponentResolution.notFoundByName("d").resolvedBy());
		assertEquals(ResolvedBy.VCS_PATH, ComponentResolution.notFoundByVcsPath("d").resolvedBy());
		assertEquals(ResolvedBy.OTHER, ComponentResolution.ambiguous("d").resolvedBy());
		assertEquals(ResolvedBy.VCS_PATH, ComponentResolution.ambiguousByVcsPath("d").resolvedBy());
		assertEquals(ComponentResolutionStatus.FOUND, ComponentResolution.foundByName(id).status());
		assertEquals(id, ComponentResolution.foundByName(id).componentId());
		assertEquals(ComponentResolutionStatus.NOT_FOUND, ComponentResolution.notFoundByName("d").status());
		assertEquals(ComponentResolutionStatus.AMBIGUOUS, ComponentResolution.ambiguousByVcsPath("d").status());
		ComponentResolution.VcsLookup lookup = new ComponentResolution.VcsLookup(ORG, "github.com/o/r", ".", null);
		for (ComponentResolution r : List.of(ComponentResolution.notFoundByVcsPath("d"), ComponentResolution.notFoundByName("d"),
				ComponentResolution.notFound("d"), ComponentResolution.ambiguousByVcsPath("d"), ComponentResolution.foundByName(id))) {
			ComponentResolution with = r.withLookup(lookup);
			assertEquals(r.resolvedBy(), with.resolvedBy(), "withLookup keeps what produced it");
			assertEquals(r.status(), with.status());
			assertEquals(r.componentId(), with.componentId());
			assertEquals(r.detail(), with.detail());
			assertSame(lookup, with.lookup());
		}
	}

	@Test
	void onlyANotFoundByNameIsAnsweredWithoutThePrefix() {
		for (ResolvedBy by : ResolvedBy.values()) {
			String unprefixed = ComponentService.resolutionRefusal(new ComponentResolution(ComponentResolutionStatus.NOT_FOUND, null, "detail", null, by)).getMessage();
			assertEquals(by == ResolvedBy.NAME ? "detail" : "Component cannot be resolved: detail", unprefixed, "not found by " + by);
			assertEquals("Component cannot be resolved: detail", ComponentService.resolutionRefusal(
					new ComponentResolution(ComponentResolutionStatus.AMBIGUOUS, null, "detail", null, by)).getMessage(), "ambiguous by " + by);
			assertEquals("Component cannot be resolved: detail", ComponentService.resolutionRefusal(
					new ComponentResolution(ComponentResolutionStatus.FOUND, UUID.randomUUID(), "detail", null, by)).getMessage(), "found by " + by);
		}
	}

	// ---------------------------------------------------------------- the name branch of the resolution

	private static Map<String, Object> input(String reference, String vcsUri) {
		Map<String, Object> in = new HashMap<>();
		if (null != reference) in.put(CommonVariables.COMPONENT_FIELD, reference);
		if (null != vcsUri) in.put("vcsUri", vcsUri);
		return in;
	}

	private ProgrammaticAuthContext ctx(ApiTypeEnum type, UUID org) {
		return new ProgrammaticAuthContext(key(type), org);
	}

	@Test
	void aNameResolvesAmongComponentsAndProductsAndMarksItselfAsAName() throws RelizaException {
		ComponentData svc = comp("Svc", StatusEnum.ACTIVE, UUID.randomUUID());
		organizationHolds(svc, comp("other", StatusEnum.ACTIVE, null));
		ComponentResolution found = service.resolveComponentResolutionFromInput(input(" svc ", null), ctx(ApiTypeEnum.ORGANIZATION_RW, ORG));
		assertEquals(ComponentResolutionStatus.FOUND, found.status());
		assertEquals(svc.getUuid(), found.componentId());
		assertEquals(ResolvedBy.NAME, found.resolvedBy());
		assertNull(found.lookup(), "no repository lookup was made");
		verify(service).listComponentDataByOrganization(ORG, ComponentType.COMPONENT, ComponentType.PRODUCT);
		verify(vcsRepositoryService, never()).getVcsRepositoryDataByUri(any(), anyString());
	}

	@Test
	void anUnknownNameIsANotFoundByNameWithTheUnknownNameText() throws RelizaException {
		organizationHolds(comp("other", StatusEnum.ACTIVE, null), comp("gone", StatusEnum.ARCHIVED, null));
		for (String name : new String[] { "  svc ", "gone" }) {
			ComponentResolution r = service.resolveComponentResolutionFromInput(input(name, "github.com/o/r"), ctx(ApiTypeEnum.ORGANIZATION_RW, ORG));
			assertEquals(ComponentResolutionStatus.NOT_FOUND, r.status(), name);
			assertEquals("No active component or product named '" + name.trim() + "' in this organization", r.detail(), name);
			assertEquals(ResolvedBy.NAME, r.resolvedBy(), name);
			assertNull(r.componentId(), name);
		}
		verify(vcsRepositoryService, never()).getVcsRepositoryDataByUri(any(), anyString());
	}

	@Test
	void anAmbiguousNameAndABlankOneThrowAndAreNeverANotFound() {
		ComponentData a = comp("dup", StatusEnum.ACTIVE, null);
		ComponentData b = comp("DUP", StatusEnum.ACTIVE, null);
		organizationHolds(a, b);
		RelizaException ambiguous = assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input("dup", null), ctx(ApiTypeEnum.ORGANIZATION_RW, ORG)));
		assertEquals("Component name 'dup' is ambiguous: 2 active components or products carry it (" + a.getUuid() + ", "
				+ b.getUuid() + "); use the uuid", ambiguous.getMessage());
		assertEquals(BLANK, assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input("   ", "github.com/o/r"), ctx(ApiTypeEnum.ORGANIZATION_RW, ORG))).getMessage());
	}

	@Test
	void aNameWithVcsUriMustBeOnThatRepositoryAndAnUnnormalizedUriIsNormalizedFirst() throws RelizaException {
		UUID vcs = UUID.randomUUID();
		ComponentData onVcs = comp("svc", StatusEnum.ACTIVE, vcs);
		ComponentData bare = comp("bare", StatusEnum.ACTIVE, null);
		ComponentData product = comp("prod", StatusEnum.ACTIVE, null);
		organizationHolds(onVcs, bare, product);
		repositoryNamedBy("github.com/o/r", vcs);
		ProgrammaticAuthContext org = ctx(ApiTypeEnum.ORGANIZATION_RW, ORG);
		String mismatch = "VCS URI does not match component's VCS repository";

		assertEquals(onVcs.getUuid(), service.resolveComponentResolutionFromInput(input("svc", "github.com/o/r"), org).componentId());
		assertEquals(onVcs.getUuid(), service.resolveComponentResolutionFromInput(input("svc", "https://user@github.com/o/r"), org).componentId(),
				"the uri is normalized the way every resolution does it");
		assertEquals(mismatch, assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input("bare", "github.com/o/r"), org)).getMessage());
		assertEquals(mismatch, assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input("prod", "github.com/o/r"), org)).getMessage());
		assertEquals(mismatch, assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input("svc", "github.com/o/else"), org)).getMessage());
		// without vcsUri a component with no repository is found, as today
		assertEquals(bare.getUuid(), service.resolveComponentResolutionFromInput(input("bare", null), org).componentId());
	}

	@Test
	void aNameResolutionRefusesAComponentKeyAndNoOrganizationBeforeListing() {
		String componentKeyRefusal = "A component name cannot be used with a component-scoped API key; pass the uuid or omit it";
		assertEquals(componentKeyRefusal, assertThrows(RelizaException.class, () -> service.resolveComponentResolutionFromInput(
				input("svc", null), ctx(ApiTypeEnum.COMPONENT, ORG))).getMessage());
		assertEquals(componentKeyRefusal, assertThrows(RelizaException.class, () -> service.resolveComponentResolutionFromInput(
				input("svc", null), new ProgrammaticAuthContext(null, ORG))).getMessage());
		assertEquals("Component name lookup requires an organization-scoped API key", assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input("svc", null), ctx(ApiTypeEnum.ORGANIZATION_RW, null))).getMessage());
		verify(service, never()).listComponentDataByOrganization(any(), any(ComponentType[].class));
	}

	@Test
	void aUuidWithVcsUriIsCheckedOnlyForAComponentThatHasARepository() throws RelizaException {
		UUID vcs = UUID.randomUUID();
		ComponentData onVcs = comp("svc", StatusEnum.ACTIVE, vcs);
		ComponentData bare = comp("bare", StatusEnum.ACTIVE, null);
		when(getComponentService.getComponentData(onVcs.getUuid())).thenReturn(Optional.of(onVcs));
		when(getComponentService.getComponentData(bare.getUuid())).thenReturn(Optional.of(bare));
		repositoryNamedBy("github.com/o/r", vcs);
		ProgrammaticAuthContext org = ctx(ApiTypeEnum.ORGANIZATION_RW, ORG);

		ComponentResolution ok = service.resolveComponentResolutionFromInput(input(onVcs.getUuid().toString(), "github.com/o/r"), org);
		assertEquals(onVcs.getUuid(), ok.componentId());
		assertEquals(ResolvedBy.OTHER, ok.resolvedBy());
		assertEquals("VCS URI does not match component's VCS repository", assertThrows(RelizaException.class,
				() -> service.resolveComponentResolutionFromInput(input(onVcs.getUuid().toString(), "github.com/o/else"), org)).getMessage());
		// a uuid cannot be given to something else: no repository on the component, any vcsUri
		ComponentResolution bareFound = assertDoesNotThrow(() -> service.resolveComponentResolutionFromInput(input(bare.getUuid().toString(), "github.com/o/r"), org),
				"a uuid of a component with no repository takes any vcsUri");
		assertEquals(bare.getUuid(), bareFound.componentId());
		assertEquals(ComponentResolutionStatus.FOUND, bareFound.status());
		// a uuid of nothing the store knows is found as it is (the caller's authorization refuses it later)
		UUID unknown = UUID.randomUUID();
		when(getComponentService.getComponentData(unknown)).thenReturn(Optional.empty());
		assertEquals(unknown, assertDoesNotThrow(() -> service.resolveComponentResolutionFromInput(input(unknown.toString(), "github.com/o/r"), org)).componentId());
	}
}
