/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ImportSummary;
import io.reliza.ws.ProgrammaticAuthenticationFilter;
import io.reliza.ws.ProgrammaticGraphQlConfig;
import io.reliza.ws.ReleaseDatafetcher;

/**
 * SAFE-1 4.2 item 16 (SAFETY_CONTEXT import authority, REQ-100 to REQ-102) and item 17 (the issuer
 * override, REQ-103), with real principals: the authority comes from {@link ImportAuthorityService}
 * as the upload entry points build it, and the import's target is the real release's own component,
 * branch or organization. The two upload mutations are driven once each with a credential without
 * Finding Analysis write.
 */
class SafetyContextImportAuthorityIntegrationTest extends SafetyContextImportAuthorityTestBase {

	@Autowired private ReleaseDatafetcher releaseDatafetcher;
	@Autowired private ApplicationContext applicationContext;

	// ---------- item 16: no Finding Analysis write at the target ----------

	/**
	 * Acceptance 1: a release writer and a component writer without FAW, the component's legacy
	 * COMPONENT key, a USER key with an FAW-less ceiling and an org-admin owner, and a FREEFORM key
	 * with component READ_WRITE without FAW stage every level at COMPONENT, BRANCH and ORG.
	 */
	@Test
	void credentialsWithoutFindingAnalysisWriteStageEveryLevelAtEveryWideScope() throws Exception {
		UUID org = newOrg();
		List<Principal> principals = new ArrayList<>();
		List<World> worlds = new ArrayList<>();

		World releaseWriterWorld = world(org);
		principals.add(principal("release writer", releaseWriterWorld, user(org, PermissionScope.RELEASE,
				releaseWriterWorld.release(), PermissionType.READ_WRITE, PermissionFunction.RESOURCE)));
		worlds.add(releaseWriterWorld);

		World componentWriterWorld = world(org);
		principals.add(principal("component writer", componentWriterWorld, componentWriter(componentWriterWorld)));
		worlds.add(componentWriterWorld);

		World componentKeyWorld = world(org);
		principals.add(principal("COMPONENT key", componentKeyWorld, componentKey(componentKeyWorld)));
		worlds.add(componentKeyWorld);

		World userKeyWorld = world(org);
		UserData orgAdmin = user(org, PermissionScope.ORGANIZATION, org, PermissionType.ADMIN, PermissionFunction.RESOURCE);
		principals.add(principal("USER key", userKeyWorld,
				userKey(userKeyWorld, orgAdmin, componentGrant(userKeyWorld, PermissionFunction.RESOURCE))));
		worlds.add(userKeyWorld);

		World freeformWorld = world(org);
		principals.add(principal("FREEFORM key", freeformWorld,
				freeformKey(freeformWorld, componentGrant(freeformWorld, PermissionFunction.RESOURCE))));
		worlds.add(freeformWorld);

		for (int i = 0; i < principals.size(); i++) {
			Principal p = principals.get(i);
			World w = worlds.get(i);
			for (AnalysisScope scope : wideScopes()) {
				ImportSummary s = dispatch(w, scope, p);
				assertStagedForAuthority(s, w, scope, p.name());
				assertEquals(ImportOverrideOutcome.NONE, s.getOverrideOutcome(), p.name() + " at " + scope);
				assertTrue(s.getErrorMessages().stream().anyMatch(m -> m.contains("Finding Analysis write at the "
						+ scope + " scope")), p.name() + " at " + scope + ": " + s.getErrorMessages());
			}
		}
	}

	// ---------- item 16: Finding Analysis write at the target ----------

	/** Acceptance 2, the CI case: a FREEFORM key with COMPONENT READ_WRITE and FAW auto-accepts SELF at COMPONENT. */
	@Test
	void aComponentFawKeyAutoAcceptsSelfAtComponent() throws Exception {
		World w = world(newOrg());
		ApiKey key = freeformKey(w, componentGrant(w, PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		ImportSummary s = dispatch(w, AnalysisScope.COMPONENT, principal("component FAW key", w, key));
		assertSelfAutoAccepted(s, w, AnalysisScope.COMPONENT, "component FAW key");
		assertEquals(ImportOverrideOutcome.NONE, s.getOverrideOutcome());
	}

	/** Acceptance 2: an org-FAW user auto-accepts SELF at BRANCH and at ORG (each on an organization of its own). */
	@Test
	void anOrgFawUserAutoAcceptsSelfAtBranchAndOrg() throws Exception {
		for (AnalysisScope scope : List.of(AnalysisScope.BRANCH, AnalysisScope.ORG)) {
			World w = world(newOrg());
			ImportSummary s = dispatch(w, scope, principal("org FAW user", w, orgFawUser(w.org())));
			assertSelfAutoAccepted(s, w, scope, "org FAW user");
		}
	}

	/**
	 * REQ-101 (A4): a RELEASE-scope READ_WRITE + FAW grantee auto-accepts at RELEASE; the same
	 * grantee's upload at COMPONENT stages, its FAW being on the release only.
	 */
	@Test
	void aReleaseFawGranteeAutoAcceptsAtReleaseAndStagesAtComponent() throws Exception {
		World w = world(newOrg());
		UserData grantee = user(w.org(), PermissionScope.RELEASE, w.release(), PermissionType.READ_WRITE,
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE);
		Principal p = principal("release FAW grantee", w, grantee);

		ImportSummary atComponent = dispatch(w, AnalysisScope.COMPONENT, p);
		assertStagedForAuthority(atComponent, w, AnalysisScope.COMPONENT, p.name());

		ImportSummary atRelease = dispatch(w, AnalysisScope.RELEASE, p);
		assertSelfAutoAccepted(atRelease, w, AnalysisScope.RELEASE, p.name());
	}

	// ---------- item 17: the issuer override without Finding Analysis write ----------

	/**
	 * REQ-103: a lowering (SELF binding, override VENDOR) by a component writer without FAW is
	 * honoured, not an elevation, with no OVERRIDE_IGNORED note; the levels then stage for want of
	 * FAW.
	 */
	@Test
	void aLoweringWithoutFindingAnalysisWriteIsHonouredAndStages() throws Exception {
		World w = world(newOrg());
		Principal p = principal("component writer", w, componentWriter(w));
		ImportSummary s = dispatch(w, AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, IssuerClass.VENDOR, p);

		assertStagedForAuthority(s, w, AnalysisScope.COMPONENT, p.name());
		assertEquals(ImportOverrideOutcome.LOWERED, s.getOverrideOutcome());
		assertFalse(s.getErrorMessages().stream().anyMatch(m -> m.contains("ignored")), s.getErrorMessages().toString());
		for (SafetyContextProposalData prop : proposals(w, AnalysisScope.COMPONENT)) {
			assertEquals(IssuerClass.SELF, prop.getIssuerClassDerived());
			assertEquals(IssuerClass.VENDOR, prop.getIssuerOverride());
			assertEquals(IssuerClass.VENDOR, prop.getIssuerClassEffective());
			assertTrue(prop.isOverrideHonoured(), "a lowering is honoured without FAW");
			assertFalse(prop.isElevatedByOverride(), "a lowering is not an elevation");
			assertFalse(prop.getNotes().contains(Note.OVERRIDE_IGNORED));
			assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, prop.getGateRule());
		}
	}

	/**
	 * REQ-103: a raising over a THIRD_PARTY binding (no belongsTo, and another belongsTo value) to
	 * SELF or VENDOR by the same kind of principal is ignored: OVERRIDE_IGNORED, the binding's class
	 * used, summary outcome IGNORED.
	 */
	@Test
	void aRaisingWithoutFindingAnalysisWriteIsIgnored() throws Exception {
		World base = world(newOrg());
		UserData writer = componentWriter(base);
		List<ArtifactBelongsTo> thirdPartyBindings = new ArrayList<>();
		thirdPartyBindings.add(null);
		thirdPartyBindings.add(ArtifactBelongsTo.AGENT_SESSION);
		for (ArtifactBelongsTo binding : thirdPartyBindings) {
			for (IssuerClass override : List.of(IssuerClass.SELF, IssuerClass.VENDOR)) {
				World w = anotherRelease(base);
				String at = binding + " -> " + override;
				ImportSummary s = dispatch(w, AnalysisScope.COMPONENT, binding, override, principal("component writer", w, writer));

				assertStagedForAuthority(s, w, AnalysisScope.COMPONENT, at);
				assertEquals(ImportOverrideOutcome.IGNORED, s.getOverrideOutcome(), at);
				assertTrue(s.getErrorMessages().stream().anyMatch(m -> m.contains("Issuer override " + override + " ignored")),
						at + ": " + s.getErrorMessages());
				for (SafetyContextProposalData prop : proposals(w, AnalysisScope.COMPONENT)) {
					assertEquals(IssuerClass.THIRD_PARTY, prop.getIssuerClassEffective(), at);
					assertEquals(override, prop.getIssuerOverride(), at);
					assertFalse(prop.isOverrideHonoured(), at);
					assertFalse(prop.isElevatedByOverride(), at);
					assertTrue(prop.getNotes().contains(Note.OVERRIDE_IGNORED), at);
				}
			}
		}
	}

	// ---------- item 16: one case per upload path through the mutations ----------

	/** A SAFETY_CONTEXT file entry of an upload. */
	private static Map<String, Object> safetyEntry() {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", ArtifactType.SAFETY_CONTEXT.name());
		a.put("displayIdentifier", "safe1-sc-" + UUID.randomUUID());
		a.put("importScope", AnalysisScope.COMPONENT.name());
		a.put("file", new MockMultipartFile("file", "safety.json", "application/json",
				twoLevels().getBytes(StandardCharsets.UTF_8)));
		return a;
	}

	/** The upload itself (the file push) stops here, handing back a stored SAFETY_CONTEXT row. */
	private UUID stopUploadAt(World w) throws Exception {
		UUID row = safetyArtifactRow(w);
		// addArtifactManual calls the overload with replacingOn (FDAW-5, C4a) since the main merge (SAFE-48)
		doReturn(row).when(artifactService).uploadArtifact(any(), any(), any(), any(), any(), any());
		return row;
	}

	/** The import summary the registry stamped on the artifact. */
	private ImportSummary stampedSummary(UUID artifact) {
		ImportSummary s = artifactService.getArtifactData(artifact).orElseThrow().getImportSummary();
		assertNotNull(s, "the import ran and its summary was stamped on the artifact");
		return s;
	}

	/** addArtifactManual by a signed-in component writer without FAW: the levels stage. */
	@Test
	void theManualUploadOfAWriterWithoutFindingAnalysisWriteStages() throws Exception {
		World w = world(newOrg());
		UserData writer = componentWriter(w);
		UUID row = stopUploadAt(w);
		doReturn(Optional.of(writer)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe1-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);

		Map<String, Object> input = new LinkedHashMap<>();
		input.put("release", w.release().toString());
		input.put("belongsTo", ArtifactBelongsTo.RELEASE.name());
		input.put("artifact", safetyEntry());
		DgsDataFetchingEnvironment dfe = Mockito.mock(DgsDataFetchingEnvironment.class);
		Mockito.when(dfe.getArgument("artifactInput")).thenReturn(input);
		releaseDatafetcher.addArtifactManual(dfe, null);

		assertStagedForAuthority(stampedSummary(row), w, AnalysisScope.COMPONENT, "manual component writer");
	}

	/** addArtifactProgrammatic by a FREEFORM key with component READ_WRITE without FAW: the levels stage. */
	@Test
	void theProgrammaticUploadOfAKeyWithoutFindingAnalysisWriteStages() throws Exception {
		World w = world(newOrg());
		ApiKey key = freeformKey(w, componentGrant(w, PermissionFunction.RESOURCE));
		UUID row = stopUploadAt(w);
		Map<String, Object> input = new HashMap<>();
		input.put(CommonVariables.RELEASE_FIELD, w.release().toString());
		input.put("releaseArtifacts", new ArrayList<>(List.of(safetyEntry())));
		releaseDatafetcher.addArtifactProg(programmaticEnv(key, input));
		assertStagedForAuthority(stampedSummary(row), w, AnalysisScope.COMPONENT, "programmatic FREEFORM key");
	}

	/** A resolver environment carrying the principal the programmatic filter leaves for {@code key}. */
	private DgsDataFetchingEnvironment programmaticEnv(ApiKey key, Map<String, Object> artifactInput) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, AuthHeaderParse.fromVerifiedKey(key, 1, IP));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put("artifactInput", artifactInput);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}
}
