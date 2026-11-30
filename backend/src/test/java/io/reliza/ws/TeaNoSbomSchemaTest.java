/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import graphql.language.AstPrinter;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * Task TPF-257 (design 3.4 to 3.6), mutation round for TPF-258: the shape and the words of the noSbom surface in the
 * schema files, which the UI is written against: the enum with exactly its two values, the optional argument of the
 * four publish mutations, the required list of names on both results, the preview's required list of rows and the
 * row type with its nullability. (A field or argument taken out of the schema cannot be seen by a running test, since
 * the application does not start without a field its fetcher is named for, so only a test that reads the schema
 * files fails by an assertion.)
 */
class TeaNoSbomSchemaTest {

	private static TypeDefinitionRegistry registry(String file) throws Exception {
		try (Reader r = new InputStreamReader(TeaNoSbomSchemaTest.class.getResourceAsStream("/schema/" + file),
				StandardCharsets.UTF_8)) {
			return new SchemaParser().parse(r);
		}
	}

	private static ObjectTypeDefinition type(String file, String name) throws Exception {
		return registry(file).getTypes(ObjectTypeDefinition.class).stream().filter(t -> t.getName().equals(name))
				.findFirst().orElseThrow(() -> new AssertionError("no type " + name + " in " + file));
	}

	private static FieldDefinition field(ObjectTypeDefinition t, String name) {
		return t.getFieldDefinitions().stream().filter(f -> f.getName().equals(name)).findFirst()
				.orElseThrow(() -> new AssertionError("no field " + name + " on " + t.getName()));
	}

	private static List<String> fieldNames(ObjectTypeDefinition t) {
		return t.getFieldDefinitions().stream().map(FieldDefinition::getName).toList();
	}

	/** The fields of the Mutation type of a schema file, whether it declares the type or extends it. */
	private static List<FieldDefinition> mutations(String file) throws Exception {
		TypeDefinitionRegistry reg = registry(file);
		List<FieldDefinition> out = new ArrayList<>();
		reg.getType("Mutation", ObjectTypeDefinition.class).ifPresent(t -> out.addAll(t.getFieldDefinitions()));
		reg.objectTypeExtensions().getOrDefault("Mutation", List.of()).forEach(e -> out.addAll(e.getFieldDefinitions()));
		return out;
	}

	private static FieldDefinition mutation(String file, String name) throws Exception {
		return mutations(file).stream().filter(f -> f.getName().equals(name)).findFirst()
				.orElseThrow(() -> new AssertionError("no mutation " + name + " in " + file));
	}

	// ---------------------------------------------------------------- the enum

	@Test
	void theEnumHasExactlyTheTwoValuesAndTheDesignsWordsAndNoDirective() throws Exception {
		EnumTypeDefinition e = registry("schema.graphqls").getTypes(EnumTypeDefinition.class).stream()
				.filter(x -> x.getName().equals("TeaNoSbomPolicy")).findFirst().orElseThrow();
		assertEquals(List.of("REFUSE", "PUBLISH_WITHOUT_AGGREGATE"),
				e.getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList());
		assertEquals("What a publish does with a release that has no SBOM for an SBOM profile name of its TEA profile "
				+ "(task TPF-257): REFUSE, the default, refuses it with NO_SBOM_ARTIFACTS; PUBLISH_WITHOUT_AGGREGATE "
				+ "publishes it without an aggregate for that name.", e.getDescription().getContent());
		assertTrue(e.getDirectives().isEmpty());
		assertTrue(e.getEnumValueDefinitions().stream().allMatch(v -> v.getDirectives().isEmpty()));
	}

	// ---------------------------------------------------------------- the argument of the four mutations

	private static void assertOptionalPolicyArgument(FieldDefinition m) {
		List<InputValueDefinition> args = m.getInputValueDefinitions();
		assertEquals(List.of("release", "comment", "noSbom"), args.stream().map(InputValueDefinition::getName).toList(),
				m.getName());
		InputValueDefinition noSbom = args.get(2);
		assertEquals("TeaNoSbomPolicy", AstPrinter.printAst(noSbom.getType()), m.getName() + ": optional");
		assertNull(noSbom.getDefaultValue(), m.getName() + ": an absent argument is read as REFUSE by the service");
		assertTrue(noSbom.getDirectives().isEmpty());
		assertEquals("ID!", AstPrinter.printAst(args.get(0).getType()));
		assertEquals("String", AstPrinter.printAst(args.get(1).getType()));
		assertEquals("TeaPublishResult!", AstPrinter.printAst(m.getType()));
	}

	@Test
	void theUserSurfaceTakesTheOptionalPolicyOnPublishAndRepublish() throws Exception {
		assertOptionalPolicyArgument(mutation("user.graphqls", "publishReleaseOnTea"));
		assertOptionalPolicyArgument(mutation("user.graphqls", "republishReleaseOnTea"));
		assertEquals("Publish the release on TEA (PUBLISH_EXTERNALLY); refused when it is already published: use "
				+ "republishReleaseOnTea. noSbom PUBLISH_WITHOUT_AGGREGATE publishes a release that has no SBOM with no "
				+ "aggregate; absent, it is refused NO_SBOM_ARTIFACTS",
				mutation("user.graphqls", "publishReleaseOnTea").getDescription().getContent());
		assertEquals("Regenerate and, when anything changed, append a collection version; a hidden publication becomes "
				+ "published again. noSbom as for publishReleaseOnTea",
				mutation("user.graphqls", "republishReleaseOnTea").getDescription().getContent());
	}

	@Test
	void theKeySurfaceTakesTheOptionalPolicyOnPublishAndRepublish() throws Exception {
		assertOptionalPolicyArgument(mutation("programmatic.graphqls", "publishReleaseOnTeaProgrammatic"));
		assertOptionalPolicyArgument(mutation("programmatic.graphqls", "republishReleaseOnTeaProgrammatic"));
		assertEquals("Publish the release on TEA: PUBLISH_EXTERNALLY on the release's component, on a FREEFORM or USER "
				+ "key. Refused when already published. noSbom PUBLISH_WITHOUT_AGGREGATE publishes a release that has no "
				+ "SBOM with no aggregate; absent, it is refused NO_SBOM_ARTIFACTS.",
				mutation("programmatic.graphqls", "publishReleaseOnTeaProgrammatic").getDescription().getContent());
		assertEquals("Re-publish the release on TEA (PUBLISH_EXTERNALLY on a FREEFORM or USER key): a new collection "
				+ "version only when anything changed; a hidden publication becomes published again. noSbom as for "
				+ "publishReleaseOnTeaProgrammatic.",
				mutation("programmatic.graphqls", "republishReleaseOnTeaProgrammatic").getDescription().getContent());
	}

	@Test
	void noOtherTeaMutationTakesThePolicy() throws Exception {
		for (String file : List.of("user.graphqls", "programmatic.graphqls")) {
			for (FieldDefinition m : mutations(file)) {
				boolean publishAct = List.of("publishReleaseOnTea", "republishReleaseOnTea",
						"publishReleaseOnTeaProgrammatic", "republishReleaseOnTeaProgrammatic").contains(m.getName());
				boolean takes = m.getInputValueDefinitions().stream().anyMatch(a -> a.getName().equals("noSbom"));
				assertEquals(publishAct, takes, file + " " + m.getName());
			}
		}
	}

	// ---------------------------------------------------------------- the results and the preview

	@Test
	void bothResultsCarryTheRequiredListOfNamesAsTheLastFieldWithTheDesignsWords() throws Exception {
		ObjectTypeDefinition child = type("schema.graphqls", "TeaChildPublishResult");
		ObjectTypeDefinition result = type("schema.graphqls", "TeaPublishResult");
		assertEquals("withoutAggregate", fieldNames(child).get(fieldNames(child).size() - 1));
		assertEquals("withoutAggregate", fieldNames(result).get(fieldNames(result).size() - 1));
		FieldDefinition c = field(child, "withoutAggregate");
		FieldDefinition r = field(result, "withoutAggregate");
		assertEquals("[String!]!", AstPrinter.printAst(c.getType()));
		assertEquals("[String!]!", AstPrinter.printAst(r.getType()));
		assertEquals("The SBOM profile names this child was published without an aggregate for, in profile order; empty "
				+ "when it has every aggregate or was not published (task TPF-257)", c.getDescription().getContent());
		assertEquals("The SBOM profile names the release was published without an aggregate for, in profile order; "
				+ "always empty under REFUSE (task TPF-257)", r.getDescription().getContent());
		assertTrue(c.getInputValueDefinitions().isEmpty());
		assertTrue(r.getInputValueDefinitions().isEmpty());
	}

	@Test
	void thePreviewCarriesTheRequiredListOfRowsAsItsLastFieldWithTheDesignsWords() throws Exception {
		ObjectTypeDefinition preview = type("schema.graphqls", "TeaPublishPreview");
		assertEquals("withoutSbom", fieldNames(preview).get(fieldNames(preview).size() - 1));
		FieldDefinition f = field(preview, "withoutSbom");
		assertEquals("[TeaReleaseWithoutSbom!]!", AstPrinter.printAst(f.getType()));
		assertEquals("The releases a publish would publish that have no SBOM for some SBOM profile names: the release "
				+ "first, then the cascade's children in cascade order; computed only when selected (task TPF-257)",
				f.getDescription().getContent());
		assertTrue(f.getInputValueDefinitions().isEmpty(), "the walk takes no argument");
	}

	@Test
	void theRowTypeHasExactlyItsFourFieldsWithTheirNullability() throws Exception {
		ObjectTypeDefinition row = type("schema.graphqls", "TeaReleaseWithoutSbom");
		assertEquals("A release a publish of this release would publish that has no SBOM for some SBOM profile names "
				+ "(task TPF-257).", row.getDescription().getContent());
		assertEquals(List.of("release", "componentName", "version", "profiles"), fieldNames(row));
		assertEquals("ID!", AstPrinter.printAst(field(row, "release").getType()));
		assertEquals("String", AstPrinter.printAst(field(row, "componentName").getType()));
		assertEquals("String", AstPrinter.printAst(field(row, "version").getType()));
		assertEquals("[String!]!", AstPrinter.printAst(field(row, "profiles").getType()));
		assertEquals("The SBOM profile names it has no SBOM for, in profile order",
				field(row, "profiles").getDescription().getContent());
		assertTrue(row.getFieldDefinitions().stream().allMatch(f -> f.getDirectives().isEmpty()));
	}
}
