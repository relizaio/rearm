/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.UnExecutableSchemaGenerator;
import io.reliza.exceptions.IdentifierValueRefusedException;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;

/**
 * The walk of the identifier vocabulary check over a schema built here (task TPF-310, architecture 3.4; tests T-2203
 * to T-2210): by declared type, through lists and nested input objects, naming the value's own path; both shapes of
 * the coerced enum; the echo bounded and printable; the carrier fixpoint and which fields are wrapped.
 */
class IdentifierVocabularyInstrumentationTest {

	/** TEA 1.0.0's compliance-document-type values, written out here so the message is checked against the text. */
	static final String COMPLIANCE_VALUES = "SOC_2_TYPE_I, SOC_2_TYPE_II, SOC_3, ISO_27001, ISO_27017, ISO_27018, "
			+ "ISO_27701, ISO_42001, PCI_DSS, HIPAA, FEDRAMP, GDPR, CSA_STAR, NIST_800_53, NIST_800_171, CMMC, HITRUST, "
			+ "TISAX, CYBER_ESSENTIALS, CYBER_ESSENTIALS_PLUS, EU_DECLARATION_OF_CONFORMITY";

	/** The full refusal text for FedRAMP at {@code path} (the design's FED). */
	static String fed(String path) {
		return path + ": unknown COMPLIANCE_DOCUMENT identifier value 'FedRAMP'; expected one of " + COMPLIANCE_VALUES;
	}

	private static final String SDL = """
			type Query { q: String }
			enum IdentifierType { PURL CPE TEI COMPLIANCE_DOCUMENT SPECIFICATION }
			input IdentifierInput { idType: IdentifierType, idValue: String }
			input CreateComponentInput { name: String, identifiers: [IdentifierInput] }
			input ReleaseIn { identifiers: [IdentifierInput], outboundDeliverables: [DeliverableIn] }
			input DeliverableIn { identifiers: [IdentifierInput] }
			enum OtherType { COMPLIANCE_DOCUMENT }
			input LookupInput { idType: OtherType!, idValue: String! }
			scalar Object
			input A { b: B }
			input B { a: A, ids: [IdentifierInput!] }
			input C { x: String }
			type Mutation {
			  createComponent(component: CreateComponentInput!): String
			  addReleases(releases: [ReleaseIn!]!): String
			  lookup(lookup: LookupInput, meta: Object): String
			  onlyC(c: C): String
			  withA(a: A): String
			}
			""";

	private static final GraphQLSchema SCHEMA = UnExecutableSchemaGenerator.makeUnExecutableSchema(new SchemaParser().parse(SDL));
	private static final Set<String> CARRIERS = IdentifierVocabularyInstrumentation.carriers(SCHEMA);

	private static GraphQLFieldDefinition mutation(String name) {
		return SCHEMA.getMutationType().getFieldDefinition(name);
	}

	private static Map<String, Object> map(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private static Map<String, Object> id(Object type, String value) {
		return map("idType", type, "idValue", value);
	}

	private static void refuse(String mutation, Map<String, Object> arguments) {
		IdentifierVocabularyInstrumentation.refuse(mutation(mutation), arguments, CARRIERS);
	}

	private static IdentifierValueRefusedException refused(String mutation, Map<String, Object> arguments) {
		return assertThrows(IdentifierValueRefusedException.class, () -> refuse(mutation, arguments));
	}

	private static Map<String, Object> component(Object identifiers) {
		return map("component", map("name", "c", "identifiers", identifiers));
	}

	// T-2203
	@Test
	void anIdentifierInAListInsideAnInputObjectIsRefusedByItsIndex() {
		IdentifierValueRefusedException e = refused("createComponent",
				component(List.of(id("PURL", "pkg:x"), id("COMPLIANCE_DOCUMENT", "FedRAMP"))));
		assertEquals(fed("component.identifiers[1].idValue"), e.getMessage());
		assertNull(e.getCause());
		assertDoesNotThrow(() -> refuse("createComponent",
				component(List.of(id("PURL", "pkg:x"), id("COMPLIANCE_DOCUMENT", "FEDRAMP")))));
	}

	// T-2204
	@Test
	void nestedListsOfInputObjectsNameTheValuesOwnPath() {
		Map<String, Object> ok = id("COMPLIANCE_DOCUMENT", "SOC_3");
		Map<String, Object> bad = id("COMPLIANCE_DOCUMENT", "FedRAMP");
		Map<String, Object> first = map("identifiers", List.of(ok), "outboundDeliverables", List.of(
				map("identifiers", List.of(ok)), map("identifiers", List.of()), map("identifiers", List.of(ok, ok))));
		Map<String, Object> second = map("identifiers", List.of(bad), "outboundDeliverables", List.of());
		assertEquals(fed("releases[1].identifiers[0].idValue"),
				refused("addReleases", map("releases", List.of(first, second))).getMessage());

		Map<String, Object> deep = map("identifiers", List.of(ok), "outboundDeliverables", List.of(
				map("identifiers", List.of(ok)), map("identifiers", List.of()), map("identifiers", List.of(ok, bad))));
		Map<String, Object> clean = map("identifiers", List.of(ok));
		assertEquals(fed("releases[0].outboundDeliverables[2].identifiers[1].idValue"),
				refused("addReleases", map("releases", List.of(deep, clean))).getMessage());
	}

	// T-2205
	@Test
	void bothShapesOfTheCoercedEnumAreReadAndAConstrainedTypeNeedsAValue() {
		assertEquals(fed("component.identifiers[0].idValue"),
				refused("createComponent", component(List.of(id("COMPLIANCE_DOCUMENT", "FedRAMP")))).getMessage());
		assertEquals(fed("component.identifiers[0].idValue"), refused("createComponent",
				component(List.of(id(RearmIdentifierType.COMPLIANCE_DOCUMENT, "FedRAMP")))).getMessage());

		assertDoesNotThrow(() -> refuse("createComponent", component(List.of(id(null, "FedRAMP")))));
		assertDoesNotThrow(() -> refuse("createComponent", component(List.of(map("idValue", "FedRAMP")))));

		String noValue = "component.identifiers[0].idValue: unknown COMPLIANCE_DOCUMENT identifier value '-'; expected one of "
				+ COMPLIANCE_VALUES;
		assertEquals(noValue, refused("createComponent",
				component(List.of(id("COMPLIANCE_DOCUMENT", null)))).getMessage());
		assertEquals(noValue, refused("createComponent",
				component(List.of(map("idType", "COMPLIANCE_DOCUMENT")))).getMessage());
	}

	// T-2206
	@Test
	void theWalkGoesByDeclaredTypeNotByShape() {
		assertDoesNotThrow(() -> refuse("lookup", map(
				"lookup", map("idType", "COMPLIANCE_DOCUMENT", "idValue", "FedRAMP"),
				"meta", map("idType", "COMPLIANCE_DOCUMENT", "idValue", "FedRAMP"))));
	}

	// T-2207
	@Test
	void aSingleValueStandingForAListIsChecked() {
		assertEquals(fed("component.identifiers.idValue"),
				refused("createComponent", component(id("COMPLIANCE_DOCUMENT", "FedRAMP"))).getMessage());
	}

	// T-2208
	@Test
	void theEchoedValueIsBoundedAndPrintable() {
		StringBuilder v = new StringBuilder("line\nbreak\ttab\u202Eoverride\u00e9letter");
		while (v.length() < 5000) v.append('x');
		String m = refused("createComponent", component(List.of(id("COMPLIANCE_DOCUMENT", v.toString())))).getMessage();
		for (char c : m.toCharArray()) {
			assertTrue(c >= 0x20 && c <= 0x7E, "unprintable unit " + (int) c);
		}
		int open = m.indexOf('\'');
		int close = m.indexOf('\'', open + 1);
		String echoed = m.substring(open + 1, close);
		assertTrue(echoed.endsWith("..."), echoed);
		assertTrue(echoed.length() - 3 <= 256, String.valueOf(echoed.length()));
	}

	// T-2209
	@Test
	void specificationGoesThroughTheSameWalk() {
		String names = Arrays.stream(RearmSpecificationType.values()).map(RearmSpecificationType::name)
				.collect(Collectors.joining(", "));
		assertEquals("component.identifiers[0].idValue: unknown SPECIFICATION identifier value 'NOT_A_MODEL'; expected one of "
				+ names, refused("createComponent", component(List.of(id("SPECIFICATION", "NOT_A_MODEL")))).getMessage());
		assertDoesNotThrow(() -> refuse("createComponent", component(List.of(id("SPECIFICATION", "REQUIREMENTS")))));
	}

	// T-2210
	@Test
	void theCarrierFixpointHandlesACycleAndOnlyCarryingFieldsAreWrapped() {
		assertTrue(CARRIERS.containsAll(Set.of("IdentifierInput", "A", "B", "CreateComponentInput")), CARRIERS.toString());
		assertFalse(CARRIERS.contains("C"));
		assertFalse(CARRIERS.contains("LookupInput"));

		IdentifierVocabularyInstrumentation instrumentation = new IdentifierVocabularyInstrumentation();
		DataFetcher<?> fetcher = env -> "fetched";
		assertSame(fetcher, instrumentation.instrumentDataFetcher(fetcher, parametersFor("onlyC"), null));
		assertNotSame(fetcher, instrumentation.instrumentDataFetcher(fetcher, parametersFor("withA"), null));
	}

	private static InstrumentationFieldFetchParameters parametersFor(String mutation) {
		DataFetchingEnvironment env = mock(DataFetchingEnvironment.class);
		when(env.getFieldDefinition()).thenReturn(mutation(mutation));
		when(env.getGraphQLSchema()).thenReturn(SCHEMA);
		InstrumentationFieldFetchParameters p = mock(InstrumentationFieldFetchParameters.class);
		when(p.getEnvironment()).thenReturn(env);
		return p;
	}
}
