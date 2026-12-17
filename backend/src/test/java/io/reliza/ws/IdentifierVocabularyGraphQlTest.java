/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.IdentifierVocabularyInstrumentationTest.fed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.service.DeclarativeConfigService;
import io.reliza.service.DeclarativeConfigService.CatalogComponentDto;
import io.reliza.service.DeclarativeConfigService.CatalogSpecDto;
import io.reliza.service.GetComponentService;

/**
 * The identifier vocabulary check through the engine (task TPF-310, architecture 3.4; tests T-2220 to T-2227): one
 * refusal per argument position that carries an {@code IdentifierInput}, on the lane each mutation is served on, the
 * production carrier set over the served schema, acceptance of every allowed value, SPECIFICATION on the create path,
 * the treatment of a stored value outside the list, the catalog apply and its export, and a release.
 */
public class IdentifierVocabularyGraphQlTest extends InputConversionGraphQlTestBase {

	@Autowired private GraphQlSource graphQlSource;
	@Autowired private GetComponentService getComponentService;
	@Autowired private DeclarativeConfigService declarativeConfigService;

	private static final String CREATE = "mutation m($c: CreateComponentInput!) { createComponent(component: $c) { uuid } }";
	private static final String UPDATE = "mutation m($c: UpdateComponentInput!) { updateComponent(component: $c) { uuid } }";
	private static final String UPDATE_RELEASE = "mutation m($r: ReleaseInput!) { updateRelease(release: $r) { uuid } }";
	private static final String APPLY_CATALOG =
			"mutation m($s: CatalogSpecInput!, $d: Boolean) { applyCatalogProgrammatic(spec: $s, dryRun: $d) { __typename } }";

	private static String uuid() {
		return UUID.randomUUID().toString();
	}

	private static Map<String, Object> id(String type, String value) {
		return map("idType", type, "idValue", value);
	}

	private static Map<String, Object> newComponent(List<?> identifiers) {
		return map("name", "t2220-" + uuid(), "type", "COMPONENT", "identifiers", identifiers);
	}

	/**
	 * One argument position of architecture 3.3: the mutation's document, whether it is served on the programmatic
	 * lane, its variables with the given identifier list at the position (index 0 of every outer list), and the path.
	 */
	record Position(String name, String document, boolean programmatic, Function<List<?>, Map<String, Object>> variables,
			String path) {
		@Override
		public String toString() {
			return name;
		}
	}

	static Stream<Position> positions() {
		String createProg = "mutation m($c: CreateComponentInput!) { createComponentProgrammatic(component: $c) { uuid } }";
		String inPerspective = "mutation m($c: CreateComponentInput!, $p: ID!) "
				+ "{ createComponentInPerspective(component: $c, perspectiveUuid: $p) { uuid } }";
		String inPerspectiveProg = "mutation m($c: CreateComponentInput!, $p: ID!) "
				+ "{ createComponentInPerspectiveProgrammatic(component: $c, perspectiveUuid: $p) { uuid } }";
		String addManual = "mutation m($r: ReleaseInput!) { addReleaseManual(release: $r) { uuid } }";
		String tagsMeta = "mutation m($r: ReleaseInput!) { updateReleaseTagsMeta(release: $r) { uuid } }";
		String addProg = "mutation m($r: ReleaseInputProg!) { addReleaseProgrammatic(release: $r) { uuid } }";
		String addMany = "mutation m($r: [ReleaseInputProg!]!) { addReleasesProgrammatic(releases: $r) { uuid } }";
		String odelManual = "mutation m($d: AddDeliverableInput!) { addOutboundDeliverablesManual(deliverables: $d) }";
		String odelProg = "mutation m($d: AddODeliverableInput!) { addOutboundDeliverablesProgrammatic(deliverables: $d) { uuid } }";
		String upsertDevice = "mutation m($i: DeviceInput!) { upsertDevice(input: $i) { __typename } }";
		String deviceEvent = "mutation m($i: DeviceEventInput!) { addDeviceEvent(input: $i) { __typename } }";
		String ship = "mutation m($i: ShipProductInput!) { shipProduct(input: $i) { __typename } }";
		String updateShipped = "mutation m($u: ID!, $i: ShipProductInput!) { updateShippedProduct(uuid: $u, input: $i) { __typename } }";
		return Stream.of(
				new Position("W1 createComponent", CREATE, false,
						ids -> map("c", newComponent(ids)), "component.identifiers[0]"),
				new Position("W2 createComponentProgrammatic", createProg, true,
						ids -> map("c", newComponent(ids)), "component.identifiers[0]"),
				new Position("W3 createComponentInPerspective", inPerspective, false,
						ids -> map("c", newComponent(ids), "p", uuid()), "component.identifiers[0]"),
				new Position("W4 createComponentInPerspectiveProgrammatic", inPerspectiveProg, true,
						ids -> map("c", newComponent(ids), "p", uuid()), "component.identifiers[0]"),
				new Position("W5 updateComponent", UPDATE, false,
						ids -> map("c", map("uuid", uuid(), "name", "t2220-" + uuid(), "identifiers", ids)),
						"component.identifiers[0]"),
				new Position("W6 applyCatalogProgrammatic", APPLY_CATALOG, true,
						ids -> map("s", map("kind", "CATALOG", "version", 1, "components", List.of(newComponent(ids))),
								"d", true), "spec.components[0].identifiers[0]"),
				new Position("W7 addReleaseManual", addManual, false,
						ids -> map("r", map("org", uuid(), "identifiers", ids)), "release.identifiers[0]"),
				new Position("W8 updateRelease", UPDATE_RELEASE, false,
						ids -> map("r", map("uuid", uuid(), "org", uuid(), "identifiers", ids)), "release.identifiers[0]"),
				new Position("W9 updateReleaseTagsMeta", tagsMeta, false,
						ids -> map("r", map("uuid", uuid(), "org", uuid(), "identifiers", ids)), "release.identifiers[0]"),
				new Position("W10 addReleaseProgrammatic identifiers", addProg, true,
						ids -> map("r", map("version", "1.0.0", "identifiers", ids)), "release.identifiers[0]"),
				new Position("W10 addReleaseProgrammatic inboundDeliverables", addProg, true,
						ids -> map("r", map("version", "1.0.0", "inboundDeliverables", List.of(map("identifiers", ids)))),
						"release.inboundDeliverables[0].identifiers[0]"),
				new Position("W10 addReleaseProgrammatic outboundDeliverables", addProg, true,
						ids -> map("r", map("version", "1.0.0", "outboundDeliverables", List.of(map("identifiers", ids)))),
						"release.outboundDeliverables[0].identifiers[0]"),
				new Position("W11 addReleasesProgrammatic identifiers", addMany, true,
						ids -> map("r", List.of(map("version", "1.0.0", "identifiers", ids))), "releases[0].identifiers[0]"),
				new Position("W11 addReleasesProgrammatic inboundDeliverables", addMany, true,
						ids -> map("r", List.of(map("version", "1.0.0", "inboundDeliverables", List.of(map("identifiers", ids))))),
						"releases[0].inboundDeliverables[0].identifiers[0]"),
				new Position("W11 addReleasesProgrammatic outboundDeliverables", addMany, true,
						ids -> map("r", List.of(map("version", "1.0.0", "outboundDeliverables", List.of(map("identifiers", ids))))),
						"releases[0].outboundDeliverables[0].identifiers[0]"),
				new Position("W12 addOutboundDeliverablesManual", odelManual, false,
						ids -> map("d", map("release", uuid(), "deliverables", List.of(map("identifiers", ids)))),
						"deliverables.deliverables[0].identifiers[0]"),
				new Position("W13 addOutboundDeliverablesProgrammatic", odelProg, true,
						ids -> map("d", map("release", uuid(), "deliverables", List.of(map("identifiers", ids)))),
						"deliverables.deliverables[0].identifiers[0]"),
				new Position("W14 upsertDevice", upsertDevice, false,
						ids -> map("i", map("org", uuid(), "shippedProduct", uuid(), "identifiers", ids)), "input.identifiers[0]"),
				new Position("W15 addDeviceEvent", deviceEvent, false,
						ids -> map("i", map("device", uuid(), "eventType", "REPLACEMENT", "replacement", map("identifiers", ids))),
						"input.replacement.identifiers[0]"),
				new Position("W16 shipProduct", ship, false,
						ids -> map("i", shipInput(ids)), "input.identifiers[0]"),
				new Position("W17 updateShippedProduct", updateShipped, false,
						ids -> map("u", uuid(), "i", shipInput(ids)), "input.identifiers[0]"));
	}

	private static Map<String, Object> shipInput(List<?> ids) {
		return map("org", uuid(), "site", uuid(), "featureSet", uuid(), "release", uuid(), "identifiers", ids);
	}

	private ApiKey resourceKey(UUID org) throws RelizaException {
		ApiKey key = apiKeyService.createObjectApiKey(org, ApiTypeEnum.FREEFORM, org, UUID.randomUUID().toString(),
				"t2220 freeform key", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org,
				PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, Set.of(PermissionFunction.RESOURCE), null)), WU);
		return key;
	}

	/** The programmatic lane through the engine: the key as the filter verified it (NulInputGraphQlTest's rig). */
	private ExecutionResult asKey(ApiKey key, String query, Map<String, Object> variables) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE,
				AuthHeaderParse.fromVerifiedKey(key, 1, "198.51.100.10"));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		return dgsQueryExecutor.execute(query, variables, Map.of(), headers, null, new ServletWebRequest(request));
	}

	private ExecutionResult run(Position p, List<?> identifiers) throws RelizaException {
		Map<String, Object> variables = p.variables().apply(identifiers);
		if (!p.programmatic()) return dgsQueryExecutor.execute(p.document(), variables);
		return asKey(resourceKey(testInitializer.obtainOrganization().getUuid()), p.document(), variables);
	}

	// T-2220
	@ParameterizedTest(name = "{0}")
	@MethodSource("positions")
	void anOffListValueIsRefusedAtEveryPosition(Position p) throws RelizaException {
		ExecutionResult r = run(p, List.of(id("COMPLIANCE_DOCUMENT", "FedRAMP")));
		refused(r, fed(p.path() + ".idValue"), "BAD_REQUEST", null, null);

		ExecutionResult allowed = run(p, List.of(id("COMPLIANCE_DOCUMENT", "FEDRAMP")));
		for (GraphQLError e : allowed.getErrors()) {
			assertFalse(String.valueOf(e.getMessage()).contains("identifier value '"), e.getMessage());
		}
	}

	// T-2221
	@Test
	void theCarrierSetOfTheServedSchema() {
		assertEquals(Set.of("IdentifierInput", "CreateComponentInput", "UpdateComponentInput", "CatalogComponentInput",
				"CatalogSpecInput", "ReleaseInput", "ReleaseInputProg", "DeliverableInput", "AddDeliverableInput",
				"AddODeliverableInput", "DeviceInput", "DeviceEventInput", "ReplacementPartInput", "ShipProductInput"),
				IdentifierVocabularyInstrumentation.carriers(graphQlSource.schema()));
	}

	@SuppressWarnings("unchecked")
	private static UUID created(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), "no errors: " + r.getErrors());
		return UUID.fromString((String) ((Map<String, Object>) ((Map<String, Object>) r.getData()).get("createComponent")).get("uuid"));
	}

	private Map<String, Object> componentIn(UUID org, List<?> identifiers) {
		Map<String, Object> c = map("org", org.toString(), "name", "t2222-" + uuid(), "type", "COMPONENT",
				"versionSchema", "semver", "featureBranchVersioning", "Branch.Micro");
		c.put("identifiers", identifiers);
		return c;
	}

	private int componentsOf(UUID org) {
		return componentService.listComponentDataByOrganization(org, ComponentType.COMPONENT).size();
	}

	private List<RearmIdentifier> storedIdentifiers(UUID component) {
		return getComponentService.getComponentData(component).orElseThrow().getIdentifiers();
	}

	// T-2222
	@Test
	void everyAllowedValueIsAcceptedThroughTheWholeStack() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		List<Map<String, Object>> all = RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES.stream()
				.map(v -> id("COMPLIANCE_DOCUMENT", v)).toList();
		UUID component = created(dgsQueryExecutor.execute(CREATE, map("c", componentIn(org, all))));
		List<RearmIdentifier> stored = storedIdentifiers(component);
		assertTrue(stored.stream().allMatch(i -> RearmIdentifierType.COMPLIANCE_DOCUMENT == i.getIdType()), stored.toString());
		assertEquals(RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES, stored.stream().map(RearmIdentifier::getIdValue).toList());
	}

	// T-2223
	@Test
	void anUnknownSpecificationIsRefusedOnCreate() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		int before = componentsOf(org);
		String names = Arrays.stream(RearmSpecificationType.values()).map(RearmSpecificationType::name)
				.collect(Collectors.joining(", "));
		ExecutionResult r = dgsQueryExecutor.execute(CREATE, map("c", componentIn(org, List.of(id("SPECIFICATION", "anything")))));
		refused(r, "component.identifiers[0].idValue: unknown SPECIFICATION identifier value 'anything'; expected one of "
				+ names, "BAD_REQUEST", () -> componentsOf(org), before);

		UUID component = created(dgsQueryExecutor.execute(CREATE,
				map("c", componentIn(org, List.of(id("SPECIFICATION", "REQUIREMENTS"))))));
		assertEquals(List.of(new RearmIdentifier(RearmIdentifierType.SPECIFICATION, "REQUIREMENTS")), storedIdentifiers(component));
	}

	/** A component whose identifiers are stored through the service, which does not check them. */
	private ComponentData storedWith(UUID org, String name, List<RearmIdentifier> identifiers) throws RelizaException {
		UUID uuid = componentService.createComponent(CreateComponentDto.builder().organization(org).name(name)
				.type(ComponentType.COMPONENT).versionSchema("semver").featureBranchVersioning("Branch.Micro")
				.identifiers(new ArrayList<>(identifiers)).build(), WU).getUuid();
		return getComponentService.getComponentData(uuid).orElseThrow();
	}

	// T-2224
	@Test
	void aStoredOffListValueIsReadAsStoredAndRefusedOnlyWhenSentAgain() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		List<RearmIdentifier> fedramp = List.of(new RearmIdentifier(RearmIdentifierType.COMPLIANCE_DOCUMENT, "FedRAMP"));
		UUID component = storedWith(org, "t2224-" + uuid(), fedramp).getUuid();

		String renamed = "t2224-a-" + uuid();
		ExecutionResult a = dgsQueryExecutor.execute(UPDATE, map("c", map("uuid", component.toString(), "name", renamed)));
		assertTrue(a.getErrors().isEmpty(), "no errors: " + a.getErrors());
		ComponentData afterA = getComponentService.getComponentData(component).orElseThrow();
		assertEquals(renamed, afterA.getName());
		assertEquals(fedramp, afterA.getIdentifiers());

		ExecutionResult b = dgsQueryExecutor.execute(UPDATE, map("c", map("uuid", component.toString(),
				"name", "t2224-b-" + uuid(), "identifiers", List.of(id("COMPLIANCE_DOCUMENT", "FedRAMP")))));
		refused(b, fed("component.identifiers[0].idValue"), "BAD_REQUEST", () -> {
			ComponentData cd = getComponentService.getComponentData(component).orElseThrow();
			return List.of(cd.getName(), cd.getIdentifiers());
		}, List.of(renamed, fedramp));

		ExecutionResult c = dgsQueryExecutor.execute(UPDATE, map("c", map("uuid", component.toString(),
				"name", renamed, "identifiers", List.of(id("COMPLIANCE_DOCUMENT", "FEDRAMP")))));
		assertTrue(c.getErrors().isEmpty(), "no errors: " + c.getErrors());
		assertEquals(List.of(new RearmIdentifier(RearmIdentifierType.COMPLIANCE_DOCUMENT, "FEDRAMP")), storedIdentifiers(component));
	}

	// T-2225
	@Test
	void aCatalogApplyIsRefusedAsAWholeDryRunAndApplyAlike() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		ApiKey key = resourceKey(org);
		String first = "t2225-a-" + uuid();
		String second = "t2225-b-" + uuid();
		Map<String, Object> spec = map("kind", "CATALOG", "version", 1, "components", List.of(
				map("name", first, "type", "COMPONENT"),
				map("name", second, "type", "COMPONENT", "identifiers", List.of(id("COMPLIANCE_DOCUMENT", "FedRAMP")))));
		for (boolean dryRun : List.of(true, false)) {
			ExecutionResult r = asKey(key, APPLY_CATALOG, map("s", spec, "d", dryRun));
			refused(r, fed("spec.components[1].identifiers[0].idValue"), "BAD_REQUEST", null, null);
		}
		for (String name : List.of(first, second)) {
			assertTrue(componentService.findComponentDataByOrgNameType(org, name, ComponentType.COMPONENT).isEmpty(), name);
		}
	}

	// T-2226
	@Test
	void anExportGivesBackWhatIsStored() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String name = "t2226-" + uuid();
		List<RearmIdentifier> stored = List.of(new RearmIdentifier(RearmIdentifierType.SPECIFICATION, "legacy-spec"),
				new RearmIdentifier(RearmIdentifierType.COMPLIANCE_DOCUMENT, "FedRAMP"));
		storedWith(org, name, stored);
		CatalogSpecDto spec = declarativeConfigService.exportCatalog(org, List.of(name));
		List<CatalogComponentDto> exported = spec.getComponents().stream().filter(c -> name.equals(c.getName())).toList();
		assertEquals(1, exported.size());
		assertEquals(stored, exported.get(0).getIdentifiers());
	}

	// T-2227
	@Test
	void aReleaseAcceptsAnAllowedValueAndRefusesAnotherInTheSameList() throws RelizaException {
		UUID release = release();
		String org = sharedReleaseService.getReleaseData(release).orElseThrow().getOrg().toString();
		ExecutionResult ok = dgsQueryExecutor.execute(UPDATE_RELEASE, map("r", map("uuid", release.toString(), "org", org,
				"identifiers", List.of(id("COMPLIANCE_DOCUMENT", "SOC_2_TYPE_II")))));
		assertTrue(ok.getErrors().isEmpty(), "no errors: " + ok.getErrors());
		List<RearmIdentifier> one = List.of(new RearmIdentifier(RearmIdentifierType.COMPLIANCE_DOCUMENT, "SOC_2_TYPE_II"));
		assertEquals(one, sharedReleaseService.getReleaseData(release).orElseThrow().getIdentifiers());

		ExecutionResult r = dgsQueryExecutor.execute(UPDATE_RELEASE, map("r", map("uuid", release.toString(), "org", org,
				"identifiers", List.of(id("COMPLIANCE_DOCUMENT", "SOC_2_TYPE_II"), id("COMPLIANCE_DOCUMENT", "soc2")))));
		refused(r, "release.identifiers[1].idValue: unknown COMPLIANCE_DOCUMENT identifier value 'soc2'; expected one of "
				+ IdentifierVocabularyInstrumentationTest.COMPLIANCE_VALUES, "BAD_REQUEST",
				() -> sharedReleaseService.getReleaseData(release).orElseThrow().getIdentifiers(), one);
	}
}
