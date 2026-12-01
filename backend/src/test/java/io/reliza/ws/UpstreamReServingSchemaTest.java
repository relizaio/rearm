/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import graphql.language.AstPrinter;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * TPF-184 design 3.5 b and e (TPF-205), mutation round: the shape and the words of the re-serve setting in the schema,
 * which the UI is written against: the enum with exactly its two values, the setting on the source's type as a required
 * field and optional on both inputs, each with the design's description (which keeps out the words the design keeps out
 * of every description) and no directive on any of them. (A field taken out of the schema cannot be seen by a
 * running test, since the application does not start without a field its fetcher is named for, so only a test that
 * reads the schema file fails by an assertion.)
 */
class UpstreamReServingSchemaTest {

	private static final String FIELD_WORDS = "Whether this supplier's documents other than analysed SBOMs ride along in this"
			+ " organization's own TEA publications. The organization's choice; WITHHELD when unset (ReARM Pro)";
	private static final String ENUM_WORDS = "Whether a source's documents other than analysed SBOMs ride along in the"
			+ " organization's own TEA publications (ReARM Pro)";

	private TypeDefinitionRegistry registry() throws Exception {
		try (Reader r = new InputStreamReader(getClass().getResourceAsStream("/schema/schema.graphqls"),
				StandardCharsets.UTF_8)) {
			return new SchemaParser().parse(r);
		}
	}

	private static FieldDefinition field(TypeDefinitionRegistry reg, String type) {
		ObjectTypeDefinition t = reg.getTypes(ObjectTypeDefinition.class).stream().filter(x -> x.getName().equals(type))
				.findFirst().orElseThrow(() -> new AssertionError("no type " + type));
		return t.getFieldDefinitions().stream().filter(f -> f.getName().equals("documentReServing")).findFirst()
				.orElseThrow(() -> new AssertionError("no documentReServing on " + type));
	}

	private static InputValueDefinition inputField(TypeDefinitionRegistry reg, String input) {
		InputObjectTypeDefinition t = reg.getTypes(InputObjectTypeDefinition.class).stream()
				.filter(x -> x.getName().equals(input)).findFirst().orElseThrow(() -> new AssertionError("no input " + input));
		return t.getInputValueDefinitions().stream().filter(f -> f.getName().equals("documentReServing")).findFirst()
				.orElseThrow(() -> new AssertionError("no documentReServing on " + input));
	}

	@Test
	void theEnumHasExactlyTheTwoValuesAndTheDesignsDescriptionAndNoDirective() throws Exception {
		EnumTypeDefinition e = registry().getTypes(EnumTypeDefinition.class).stream()
				.filter(x -> x.getName().equals("UpstreamDocumentReServing")).findFirst().orElseThrow();
		assertEquals(List.of("WITHHELD", "RE_SERVED"), e.getEnumValueDefinitions().stream()
				.map(EnumValueDefinition::getName).toList());
		assertEquals(ENUM_WORDS, e.getDescription().getContent());
		assertTrue(e.getDirectives().isEmpty());
		assertTrue(e.getEnumValueDefinitions().stream().allMatch(v -> v.getDirectives().isEmpty()));
	}

	@Test
	void theSourceCarriesTheSettingAsARequiredFieldWithTheDesignsWordsAndNoDirective() throws Exception {
		FieldDefinition f = field(registry(), "ConfiguredUpstreamSource");
		assertEquals("UpstreamDocumentReServing!", AstPrinter.printAst(f.getType()));
		assertEquals(FIELD_WORDS, f.getDescription().getContent());
		assertTrue(f.getDirectives().isEmpty());
		assertTrue(f.getInputValueDefinitions().isEmpty(), "no arguments");
	}

	@Test
	void bothInputsCarryTheSettingAsAnOptionalFieldWithTheDesignsWordsAndNoDefault() throws Exception {
		for (String input : List.of("UpstreamSourceInput", "UpstreamSourceUpdateInput")) {
			InputValueDefinition f = inputField(registry(), input);
			assertEquals("UpstreamDocumentReServing", AstPrinter.printAst(f.getType()), input);
			assertEquals(FIELD_WORDS, f.getDescription().getContent(), input);
			assertTrue(f.getDirectives().isEmpty(), input);
			assertEquals(null, f.getDefaultValue(), input + ": an absent field stays absent, the service decides");
		}
	}
}
