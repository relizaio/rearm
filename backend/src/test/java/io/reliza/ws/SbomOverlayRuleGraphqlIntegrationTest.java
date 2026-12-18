/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.service.AuthorizationService;
import io.reliza.service.SbomOverlayRuleService;

/**
 * FDAW-20 row 14 (REQ-8): the rule verbs gate ORGANIZATION WRITE on the loaded rule's organization and the list
 * ORGANIZATION READ, over the real schema; {@code SbomComponent.overlay} is the MANUAL row and {@code ruleOverlay}
 * the RULE row on the mutation answer and in the release graph alike. FDAW-20 row 25 (FDAW-59, REQ-9): a
 * CLASSIFICATION rule over the same verbs and gate.
 */
class SbomOverlayRuleGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final String CREATE = "mutation($org: ID!, $r: SbomOverlayRuleInput!) {"
			+ " createSbomOverlayRule(orgUuid: $org, rule: $r) { uuid name version appliedVersion status supplier"
			+ " matcher { form type namespace name } lastUpdatedBy lastUpdatedByName } }";
	private static final String UPDATE = "mutation($u: ID!, $v: Int!, $r: SbomOverlayRuleInput!) {"
			+ " updateSbomOverlayRule(ruleUuid: $u, version: $v, rule: $r) { uuid version supplier } }";
	private static final String STATUS = "mutation($u: ID!, $v: Int!, $s: OverlayRuleStatus!) {"
			+ " setSbomOverlayRuleStatus(ruleUuid: $u, version: $v, status: $s) { uuid version status } }";
	private static final String LIST = "query($org: ID!) { sbomOverlayRules(orgUuid: $org) { uuid name status } }";
	private static final String OVERLAYS = " overlay { provenance supplier rules { name version } }"
			+ " ruleOverlay { provenance supplier rules { field rule name version } }";
	private static final String SET = "mutation($c: ID!) { setSbomComponentOverlay(sbomComponentUuid: $c,"
			+ " overlay: { supplier: \"Manual\" }) {" + OVERLAYS + " } }";
	private static final String GRAPH = "query($r: ID!, $c: ID!) { getReleaseSbomComponentGraph(releaseUuid: $r,"
			+ " sbomComponentUuid: $c) { component {" + OVERLAYS + " } } }";
	private static final String[] GATE = {"Not authorized"};

	@MockitoSpyBean private AuthorizationService authorizationService;
	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private ReleaseArtifactIndexRepository releaseArtifactIndexRepository;
	@Autowired private ArtifactSbomComponentRepository artifactSbomComponentRepository;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private SbomOverlayRuleService ruleService;

	private record Users(Fixture f, UserData writer, UserData reader, UserData componentWrite, UserData outsider,
			Organization other) {}

	private UserData userWith(Organization org, PermissionScope scope, UUID object, PermissionType type) throws Exception {
		UserData u = user(org, PermissionScope.ORGANIZATION, org.getUuid(), List.of());
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
				PermissionType.NONE, List.of(), null, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, type,
				List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private Users users() throws Exception {
		Fixture f = fixture();
		Organization org = f.org();
		Organization other = testInitializer.obtainOrganization();
		return new Users(f, userWith(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_WRITE),
				userWith(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_ONLY),
				userWith(org, PermissionScope.COMPONENT, f.component().getUuid(), PermissionType.READ_WRITE),
				userWith(other, PermissionScope.ORGANIZATION, other.getUuid(), PermissionType.READ_WRITE), other);
	}

	private static Map<String, Object> vars(Object... pairs) {
		Map<String, Object> vars = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) vars.put((String) pairs[i], pairs[i + 1]);
		return vars;
	}

	private static Map<String, Object> rule(String name, String supplier) {
		return vars("name", name, "field", "SUPPLIER", "matcher", vars("form", "TYPE", "type", "deb"), "supplier", supplier);
	}

	private static void refused(ExecutionResult r, String... anyOf) {
		assertFalse(r.getErrors().isEmpty(), "passed: " + r.toSpecification());
		String message = r.getErrors().get(0).getMessage();
		assertTrue(List.of(anyOf).contains(message), message);
	}

	private static void passed(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
	}

	private long rules(UUID org) {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.sbom_overlay_rules WHERE org = ?", Long.class, org);
	}

	private Map<?, ?> created(UserData u, UUID org, String name) {
		ExecutionResult r = as(u, CREATE, vars("org", org.toString(), "r", rule(name, "RuleCo")));
		passed(r);
		return (Map<?, ?>) fieldOf(r, "createSbomOverlayRule");
	}

	@Test
	void theOrganizationWriterPassesEveryVerbAndTheListAnswersAReader() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		Map<?, ?> rule = created(u.writer(), org, "debian");
		assertEquals(1, rule.get("version"));
		assertEquals(0, rule.get("appliedVersion"));
		assertEquals("ACTIVE", rule.get("status"));
		assertEquals("RuleCo", rule.get("supplier"));
		assertEquals(vars("form", "TYPE", "type", "deb", "namespace", null, "name", null), rule.get("matcher"));
		assertEquals(u.writer().getUuid().toString(), rule.get("lastUpdatedBy"));
		assertEquals(u.writer().getName(), rule.get("lastUpdatedByName"));
		String id = (String) rule.get("uuid");
		passed(as(u.writer(), UPDATE, vars("u", id, "v", 1, "r", rule("debian", "RuleCo2"))));
		ExecutionResult status = as(u.writer(), STATUS, vars("u", id, "v", 2, "s", "DISABLED"));
		passed(status);
		assertEquals("DISABLED", ((Map<?, ?>) fieldOf(status, "setSbomOverlayRuleStatus")).get("status"));
		ExecutionResult listed = as(u.reader(), LIST, vars("org", org.toString()));
		passed(listed);
		assertEquals(List.of(id), ((List<?>) fieldOf(listed, "sbomOverlayRules")).stream()
				.map(o -> ((Map<?, ?>) o).get("uuid")).toList());
		refused(as(u.outsider(), LIST, vars("org", org.toString())), GATE);
	}

	@Test
	void theVerbsAreRefusedBelowOrganizationWriteAndWriteNothing() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		String id = (String) created(u.writer(), org, "kept").get("uuid");
		for (UserData user : List.of(u.reader(), u.componentWrite())) {
			refused(as(user, CREATE, vars("org", org.toString(), "r", rule("other", "RuleCo"))), GATE);
			refused(as(user, UPDATE, vars("u", id, "v", 1, "r", rule("kept", "Changed"))), GATE);
			refused(as(user, STATUS, vars("u", id, "v", 1, "s", "DISABLED")), GATE);
			refused(as(user, CREATE, vars("org", org.toString(), "r", classificationRule("dev", "DEV"))), GATE);
		}
		assertEquals(1, rules(org));
		assertEquals(1, ruleService.find(UUID.fromString(id)).orElseThrow().getVersion());
	}

	@Test
	void aRuleOfAnotherOrganizationIsGatedOnThatOrganization() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		String id = (String) created(u.writer(), org, "theirs").get("uuid");
		clearInvocations(authorizationService);
		refused(as(u.outsider(), UPDATE, vars("u", id, "v", 1, "r", rule("theirs", "Changed"))), GATE);
		refused(as(u.outsider(), STATUS, vars("u", id, "v", 1, "s", "DISABLED")), GATE);
		verify(authorizationService, atLeastOnce()).isUserAuthorizedForObjectGraphQL(eq(u.outsider()),
				eq(PermissionFunction.RESOURCE), eq(PermissionScope.ORGANIZATION), eq(org), any(), eq(CallType.WRITE));
		verify(authorizationService, never()).isUserAuthorizedForObjectGraphQL(any(), any(),
				eq(PermissionScope.ORGANIZATION), eq(u.other().getUuid()), any(), any());
		assertEquals(1, ruleService.find(UUID.fromString(id)).orElseThrow().getVersion());
	}

	@Test
	void anUnknownRuleIsNotFoundBeforeAnyGate() throws Exception {
		Users u = users();
		refused(as(u.outsider(), UPDATE, vars("u", UUID.randomUUID().toString(), "v", 1, "r", rule("x", "RuleCo"))),
				"rule not found");
		refused(as(u.reader(), STATUS, vars("u", UUID.randomUUID().toString(), "v", 1, "s", "DISABLED")), "rule not found");
	}

	private static final String CLASSIFY = "mutation($org: ID!, $r: SbomOverlayRuleInput!) {"
			+ " createSbomOverlayRule(orgUuid: $org, rule: $r) { uuid version field classification supplier } }";
	private static final String RECLASSIFY = "mutation($u: ID!, $v: Int!, $r: SbomOverlayRuleInput!) {"
			+ " updateSbomOverlayRule(ruleUuid: $u, version: $v, rule: $r) { uuid version classification } }";

	private static Map<String, Object> classificationRule(String name, String classification) {
		Map<String, Object> r = vars("name", name, "field", "CLASSIFICATION", "matcher", vars("form", "TYPE", "type", "npm"));
		if (null != classification) r.put("classification", classification);
		return r;
	}

	@Test
	void aClassificationRuleReadsBackAndAValueChangeMovesItsValueDate() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		ExecutionResult r = as(u.writer(), CLASSIFY, vars("org", org.toString(), "r", classificationRule("dev-tools", "DEV")));
		passed(r);
		Map<?, ?> rule = (Map<?, ?>) fieldOf(r, "createSbomOverlayRule");
		assertEquals("CLASSIFICATION", rule.get("field"));
		assertEquals("DEV", rule.get("classification"));
		assertNull(rule.get("supplier"));
		UUID id = UUID.fromString((String) rule.get("uuid"));
		Instant created = ruleService.find(id).orElseThrow().getValueChangedDate().toInstant();

		passed(as(u.writer(), RECLASSIFY, vars("u", id.toString(), "v", 1, "r", classificationRule("dev-renamed", "DEV"))));
		SbomOverlayRule renamed = ruleService.find(id).orElseThrow();
		assertEquals(2, renamed.getVersion());
		assertEquals(created, renamed.getValueChangedDate().toInstant(), "a rename alone moves the version only");

		ExecutionResult changed = as(u.writer(), RECLASSIFY, vars("u", id.toString(), "v", 2, "r",
				classificationRule("dev-renamed", "RUNTIME")));
		passed(changed);
		assertEquals("RUNTIME", ((Map<?, ?>) fieldOf(changed, "updateSbomOverlayRule")).get("classification"));
		SbomOverlayRule reclassified = ruleService.find(id).orElseThrow();
		assertEquals(3, reclassified.getVersion());
		assertTrue(reclassified.getValueChangedDate().toInstant().isAfter(created), "DEV to RUNTIME moves the value date");
	}

	@Test
	void aClassificationRuleWithoutAClassificationIsRefusedAndCreatesNothing() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		refused(as(u.writer(), CLASSIFY, vars("org", org.toString(), "r", classificationRule("none", null))),
				"a CLASSIFICATION rule needs a classification");
		Map<String, Object> withSupplier = classificationRule("both", "DEV");
		withSupplier.put("supplier", "Acme");
		refused(as(u.writer(), CLASSIFY, vars("org", org.toString(), "r", withSupplier)),
				"a CLASSIFICATION rule sets classification and nothing else");
		assertEquals(0, rules(org));
	}

	@Test
	void aSupplierHoldingAUrlCredentialIsRefusedAndCreatesNothing() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		refused(as(u.writer(), CREATE, vars("org", org.toString(), "r", rule("cred", "Acme https://u:p@h"))),
				"supplier holds an e-mail address or a URL credential");
		assertEquals(0, rules(org));
	}

	@Test
	void aRuleReadAndSentBackWithoutAPriorityKeepsItsPriorityAndItsNamespace() throws Exception {
		Users u = users();
		UUID org = u.f().org().getUuid();
		passed(as(u.writer(), CREATE, vars("org", org.toString(), "r", vars("name", "scoped", "field", "SUPPLIER",
				"priority", 5, "matcher", vars("form", "NAMESPACE", "type", "npm", "namespace", "@acme"), "supplier",
				"RuleCo"))));
		passed(as(u.writer(), CREATE, vars("org", org.toString(), "r", vars("name", "named", "field", "SUPPLIER",
				"matcher", vars("form", "NAME", "type", "npm", "namespace", "@acme", "name", "x"), "supplier", "RuleCo"))));
		ExecutionResult listed = as(u.reader(), "query($org: ID!) { sbomOverlayRules(orgUuid: $org) { uuid version"
				+ " priority name supplier lastUpdatedDate matcher { form type namespace name } } }",
				vars("org", org.toString()));
		passed(listed);
		List<?> rules = (List<?>) fieldOf(listed, "sbomOverlayRules");
		Map<?, ?> named = (Map<?, ?>) rules.get(0);
		assertEquals("named", named.get("name"), "the list is by name");
		assertEquals(vars("form", "NAME", "type", "npm", "namespace", "@acme", "name", "x"), named.get("matcher"));
		assertEquals(0, named.get("priority"));
		Map<?, ?> read = (Map<?, ?>) rules.get(1);
		assertEquals(5, read.get("priority"));
		assertTrue(Instant.parse((String) read.get("lastUpdatedDate")).isAfter(Instant.now().minusSeconds(600)),
				read.toString());
		Map<?, ?> matcher = (Map<?, ?>) read.get("matcher");
		assertEquals("@acme", matcher.get("namespace"), "served decoded, as typed");
		passed(as(u.writer(), UPDATE, vars("u", read.get("uuid"), "v", read.get("version"), "r", vars("name",
				read.get("name"), "field", "SUPPLIER", "matcher", vars("form", matcher.get("form"), "type", matcher.get("type"),
						"namespace", matcher.get("namespace")), "supplier", "RuleCo2"))));
		SbomOverlayRule stored = ruleService.find(UUID.fromString((String) read.get("uuid"))).orElseThrow();
		assertEquals(5, stored.getPriority(), "an update without a priority keeps the stored one");
		assertEquals("%40acme", stored.getMatcher().namespace(), "the namespace sent back is not encoded twice");
		assertEquals("RuleCo2", stored.getValueSpec().supplier());
	}

	/** A component row of the fixture's release, mapped in one transaction as the justification base maps it. */
	private SbomComponent mapped(Fixture f, String purl) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			UUID canonicalArtifact = UUID.randomUUID();
			ReleaseArtifactIndex idx = new ReleaseArtifactIndex();
			idx.setOrg(f.org().getUuid());
			idx.setReleaseUuid(f.release());
			idx.setCanonicalArtifactUuid(canonicalArtifact);
			releaseArtifactIndexRepository.save(idx);
			SbomComponent sc = new SbomComponent();
			sc.setOrg(f.org().getUuid());
			sc.setCanonicalPurl(purl);
			Map<String, Object> rd = new HashMap<>();
			rd.put("name", purl);
			sc.setRecordData(rd);
			sc = sbomComponentRepository.save(sc);
			ArtifactSbomComponent asc = new ArtifactSbomComponent();
			asc.setOrg(f.org().getUuid());
			asc.setCanonicalArtifactUuid(canonicalArtifact);
			asc.setSbomComponentUuid(sc.getUuid());
			asc.setExactPurl(purl);
			asc.setParents(new ArrayList<>());
			artifactSbomComponentRepository.save(asc);
			return sc;
		});
	}

	private static void readsBoth(Map<?, ?> component, String manualSupplier, Map<?, ?> rule) {
		Map<?, ?> overlay = (Map<?, ?>) component.get("overlay");
		if (null == manualSupplier) {
			assertNull(overlay, component.toString());
		} else {
			assertEquals("MANUAL", overlay.get("provenance"));
			assertEquals(manualSupplier, overlay.get("supplier"));
			assertNull(overlay.get("rules"));
		}
		Map<?, ?> ruleOverlay = (Map<?, ?>) component.get("ruleOverlay");
		assertEquals("RULE", ruleOverlay.get("provenance"));
		assertEquals("RuleCo", ruleOverlay.get("supplier"));
		assertEquals(List.of(vars("field", "SUPPLIER", "rule", rule.get("uuid"), "name", rule.get("name"), "version", 1)),
				ruleOverlay.get("rules"));
	}

	@Test
	void overlayIsTheManualRowAndRuleOverlayTheRuleRowOnEveryPath() throws Exception {
		Users u = users();
		Fixture f = u.f();
		UUID org = f.org().getUuid();
		String salt = UUID.randomUUID().toString().substring(0, 8);
		SbomComponent both = mapped(f, "pkg:deb/debian/both-" + salt + "@1");
		SbomComponent ruleOnly = mapped(f, "pkg:deb/debian/rule-only-" + salt + "@1");
		Map<?, ?> rule = created(u.writer(), org, "R");
		ruleService.applyToKeys(org, List.of(both.getCanonicalPurl(), ruleOnly.getCanonicalPurl()));

		ExecutionResult set = as(u.writer(), SET, vars("c", both.getUuid().toString()));
		passed(set);
		readsBoth((Map<?, ?>) fieldOf(set, "setSbomComponentOverlay"), "Manual", rule);

		for (SbomComponent c : List.of(both, ruleOnly)) {
			ExecutionResult graph = as(u.writer(), GRAPH, vars("r", f.release().toString(), "c", c.getUuid().toString()));
			passed(graph);
			Map<?, ?> component = (Map<?, ?>) ((Map<?, ?>) fieldOf(graph, "getReleaseSbomComponentGraph")).get("component");
			readsBoth(component, c == both ? "Manual" : null, rule);
		}
	}
}
