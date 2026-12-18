/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.netflix.graphql.dgs.DgsQueryExecutor;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * TPF-307 as a client meets it: the kind on create, the kind rule on update, the forced reconcile of a
 * document release, and the specification value SYSTEM_MODEL at the identifier check of the API
 * (TPF-313), which accepts it and still refuses an unknown value. The user and executor rig of
 * {@link DocumentReleaseMetricsGraphqlIntegrationTest}.
 */
@SpringBootTest(classes = {App.class})
public class DocumentKindGraphqlIntegrationTest {

	private static final String CREATE = "mutation m($c: CreateComponentInput!) { createComponent(component: $c) {"
			+ " uuid kind identifiers { idType idValue } } }";
	private static final String UPDATE = "mutation m($c: UpdateComponentInput!) { updateComponent(component: $c) { uuid } }";
	private static final String RECONCILE = "mutation m($r: ID!) { reconcileReleaseSbomComponents(releaseUuid: $r) }";
	private static final String REFUSAL_LITERAL = "THREAT_MODEL, SYSTEM_MODEL, BOARD_REVIEW_ITEMS";

	@MockitoSpyBean private UserService userService;
	@Autowired private DgsQueryExecutor dgsQueryExecutor;
	@Autowired private TestInitializer testInitializer;
	@Autowired private DocumentKindFixtures fx;
	@Autowired private ComponentService componentService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private LicenseStatus licenseStatus;

	private boolean wasSealed;
	private boolean wasLicensed;

	@BeforeEach
	void operational() {
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
	}

	@AfterEach
	void restore() {
		SecurityContextHolder.clearContext();
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	private UserData user(UUID org, boolean admin) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Tpf307 " + tag, "tpf307-" + tag + "@docs.io", true, List.of(org),
				"tpf307-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, DocumentKindFixtures.WU);
		if (admin) {
			userService.setUserPermission(u.getUuid(), org, PermissionScope.ORGANIZATION, org,
					PermissionType.ADMIN, List.of(), null, DocumentKindFixtures.WU);
		}
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private ExecutionResult as(UserData user, String query, Map<String, Object> vars) {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("tpf-307-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
		return dgsQueryExecutor.execute(query, vars);
	}

	private static Map<String, Object> map(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private static Map<String, Object> spec(String value) {
		return map("idType", "SPECIFICATION", "idValue", value);
	}

	private static Map<String, Object> createInput(UUID org, String name, String type, String kind, String specValue) {
		Map<String, Object> c = map("org", org.toString(), "name", name, "type", type, "versionSchema", "semver",
				"featureBranchVersioning", "Branch.Micro", "identifiers", List.of(spec(specValue)));
		if (null != kind) c.put("kind", kind);
		return c;
	}

	private static String refusal(String value) {
		return "component.identifiers[0].idValue: unknown SPECIFICATION identifier value '" + value + "'; expected one of "
				+ Arrays.stream(RearmSpecificationType.values()).map(RearmSpecificationType::name).collect(Collectors.joining(", "));
	}

	private static GraphQLError onlyError(ExecutionResult r) {
		assertEquals(1, r.getErrors().size(), String.valueOf(r.getErrors()));
		return r.getErrors().get(0);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> created(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), String.valueOf(r.getErrors()));
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get("createComponent");
	}

	private boolean exists(UUID org, String name, ComponentType type) {
		return componentService.findComponentDataByOrgNameType(org, name, type).isPresent();
	}

	private static String name() {
		return "tpf307-gql-" + DocumentKindFixtures.suffix();
	}

	// T-2123
	@Test
	public void systemModelIsAcceptedAndAnUnknownSpecificationIsStillRefused() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UserData admin = user(org, true);
		UUID c = fx.documentComponent(org, new RearmIdentifier(RearmIdentifierType.SPECIFICATION, "THREAT_MODEL"));
		String cName = getComponentService.getComponentData(c).orElseThrow().getName();

		ExecutionResult accepted = as(admin, UPDATE, map("c", map("uuid", c.toString(), "name", cName,
				"identifiers", List.of(spec("SYSTEM_MODEL")))));
		assertTrue(accepted.getErrors().isEmpty(), String.valueOf(accepted.getErrors()));
		List<RearmIdentifier> systemModel = List.of(new RearmIdentifier(RearmIdentifierType.SPECIFICATION, "SYSTEM_MODEL"));
		assertEquals(systemModel, getComponentService.getComponentData(c).orElseThrow().getIdentifiers());
		int revision = fx.componentRevision(c);

		ExecutionResult refused = as(admin, UPDATE, map("c", map("uuid", c.toString(), "name", cName,
				"identifiers", List.of(spec("NOT_A_MODEL")))));
		GraphQLError err = onlyError(refused);
		assertEquals(refusal("NOT_A_MODEL"), err.getMessage());
		assertTrue(err.getMessage().contains(REFUSAL_LITERAL), err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
		assertEquals(systemModel, getComponentService.getComponentData(c).orElseThrow().getIdentifiers());
		assertEquals(revision, fx.componentRevision(c), "refused before any write");

		String n = name();
		ExecutionResult onCreate = as(admin, CREATE, map("c", createInput(org, n, "COMPONENT", "DOCUMENT", "NOT_A_MODEL")));
		GraphQLError createErr = onlyError(onCreate);
		assertEquals(refusal("NOT_A_MODEL"), createErr.getMessage());
		assertTrue(createErr.getMessage().contains(REFUSAL_LITERAL));
		assertEquals("BAD_REQUEST", String.valueOf(createErr.getErrorType()));
		assertFalse(exists(org, n, ComponentType.COMPONENT), "nothing is created");
	}

	// T-2130
	@Test
	@SuppressWarnings("unchecked")
	public void theKindIsChosenOnCreate() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UserData admin = user(org, true);
		Map<String, Object> doc = created(as(admin, CREATE, map("c", createInput(org, name(), "COMPONENT", "DOCUMENT", "SYSTEM_MODEL"))));
		assertEquals("DOCUMENT", doc.get("kind"));
		assertEquals(List.of(map("idType", "SPECIFICATION", "idValue", "SYSTEM_MODEL")),
				(List<Map<String, Object>>) doc.get("identifiers"));
		assertEquals("DOCUMENT", fx.storedKind(UUID.fromString((String) doc.get("uuid"))));

		assertEquals("GENERIC", created(as(admin, CREATE, map("c", createInput(org, name(), "COMPONENT", null, "SYSTEM_MODEL")))).get("kind"));
		assertEquals("HELM", created(as(admin, CREATE, map("c", createInput(org, name(), "COMPONENT", "HELM", "SYSTEM_MODEL")))).get("kind"));

		String boardName = name();
		GraphQLError board = onlyError(as(admin, CREATE, map("c", createInput(org, boardName, "COMPONENT", "BOARD_DOCUMENT", "SYSTEM_MODEL"))));
		assertTrue(board.getMessage().startsWith("Boards set the BOARD_DOCUMENT kind"), board.getMessage());
		assertFalse(exists(org, boardName, ComponentType.COMPONENT));

		Map<String, Object> product = created(as(admin, CREATE, map("c", createInput(org, name(), "PRODUCT", "DOCUMENT", "SYSTEM_MODEL"))));
		assertEquals("DOCUMENT", product.get("kind"));
		ComponentData stored = getComponentService.getComponentData(UUID.fromString((String) product.get("uuid"))).orElseThrow();
		assertEquals(ComponentType.PRODUCT, stored.getType());
		assertEquals(ComponentKind.DOCUMENT, stored.getKind());
	}

	// T-2131
	@Test
	public void theKindOpensNoWayAroundTheCreateAuthorization() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UserData noGrant = user(org, false);
		String n = name();
		GraphQLError err = onlyError(as(noGrant, CREATE, map("c", createInput(org, n, "COMPONENT", "DOCUMENT", "SYSTEM_MODEL"))));
		assertEquals("Not authorized", err.getMessage());
		assertFalse(exists(org, n, ComponentType.COMPONENT));
	}

	// T-2132
	@Test
	public void aKindChangeIsRefusedThroughTheMutation() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UserData admin = user(org, true);
		var generic = fx.component(org, ComponentKind.GENERIC, ComponentType.COMPONENT);
		GraphQLError err = onlyError(as(admin, UPDATE, map("c", map("uuid", generic.getUuid().toString(),
				"name", getComponentService.getComponentData(generic.getUuid()).orElseThrow().getName(), "kind", "DOCUMENT"))));
		assertTrue(err.getMessage().startsWith("The DOCUMENT kind is set when a component is created"), err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
		assertEquals("GENERIC", fx.storedKind(generic.getUuid()));
	}

	// T-2133
	@Test
	@SuppressWarnings("unchecked")
	public void aForcedReconcileOfADocumentReleaseAnswersTrueAndMapsNothing() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UserData admin = user(org, true);
		UUID d = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID a = fx.bomArtifact(org);
		fx.attach(d, a);
		UUID p = fx.release(org, fx.softwareComponent(org, ComponentType.PRODUCT), ReleaseLifecycle.ASSEMBLED, d);
		for (UUID release : List.of(d, p)) {
			ExecutionResult r = as(admin, RECONCILE, map("r", release.toString()));
			assertTrue(r.getErrors().isEmpty(), String.valueOf(r.getErrors()));
			assertEquals(Boolean.TRUE, ((Map<String, Object>) r.getData()).get("reconcileReleaseSbomComponents"));
			assertFalse(fx.mapped(a), "nothing is mapped after reconciling " + release);
		}
		fx.map(org, a);
	}
}
