/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
 * TPF-403 T-6023: the contract of the auto-integrate inclusion setting of a dependency entry, which the
 * UI task is written against. The enum has exactly two values; the two output fields are never null; the
 * input field is optional; every field the three types had before stays with its type.
 */
public class AutoIntegrateInclusionSchemaTest {

	private TypeDefinitionRegistry registry(String path) throws Exception {
		try (Reader r = new InputStreamReader(getClass().getResourceAsStream(path), StandardCharsets.UTF_8)) {
			return new SchemaParser().parse(r);
		}
	}

	private static Map<String, String> fieldsOf(ObjectTypeDefinition t) {
		return t.getFieldDefinitions().stream().collect(Collectors.toMap(FieldDefinition::getName,
				f -> AstPrinter.printAst(f.getType()), (a, b) -> a, LinkedHashMap::new));
	}

	private static Map<String, String> fieldsOf(InputObjectTypeDefinition t) {
		return t.getInputValueDefinitions().stream().collect(Collectors.toMap(InputValueDefinition::getName,
				f -> AstPrinter.printAst(f.getType()), (a, b) -> a, LinkedHashMap::new));
	}

	private static <T extends graphql.language.TypeDefinition<?>> T type(TypeDefinitionRegistry reg, Class<T> kind, String name) {
		return reg.getTypes(kind).stream().filter(t -> t.getName().equals(name)).findFirst()
				.orElseThrow(() -> new AssertionError("no type " + name));
	}

	@Test
	public void theEnumHasExactlyEnabledAndDisabled() throws Exception {
		EnumTypeDefinition e = type(registry("/schema/schema.graphqls"), EnumTypeDefinition.class, "AutoIntegrateInclusion");
		assertEquals(List.of("ENABLED", "DISABLED"),
				e.getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList());
	}

	@Test
	public void childComponentAnswersANonNullSettingAndKeepsItsFields() throws Exception {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("uuid", "ID");
		expected.put("status", "Status");
		expected.put("branch", "ID");
		expected.put("release", "ID");
		expected.put("componentDetails", "Component");
		expected.put("branchDetails", "Branch");
		expected.put("releaseDetails", "Release");
		expected.put("isFollowVersion", "Boolean");
		expected.put("autoIntegrateInclusion", "AutoIntegrateInclusion!");
		assertEquals(expected, fieldsOf(type(registry("/schema/schema.graphqls"), ObjectTypeDefinition.class, "ChildComponent")));
	}

	@Test
	public void effectiveDependencyAnswersANonNullSettingAndKeepsItsFields() throws Exception {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("component", "Component!");
		expected.put("branch", "Branch!");
		expected.put("status", "Status!");
		expected.put("source", "DependencySource!");
		expected.put("sourcePattern", "DependencyPattern");
		expected.put("release", "ID");
		expected.put("releaseDetails", "Release");
		expected.put("isFollowVersion", "Boolean");
		expected.put("autoIntegrateInclusion", "AutoIntegrateInclusion!");
		assertEquals(expected, fieldsOf(type(registry("/schema/schema.graphqls"), ObjectTypeDefinition.class, "EffectiveDependency")));
	}

	@Test
	public void theInputTakesAnOptionalSettingAndKeepsItsFields() throws Exception {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("uuid", "ID");
		expected.put("status", "Status");
		expected.put("branch", "ID");
		expected.put("release", "ID");
		expected.put("isFollowVersion", "Boolean");
		expected.put("autoIntegrateInclusion", "AutoIntegrateInclusion");
		assertEquals(expected, fieldsOf(type(registry("/schema/user.graphqls"), InputObjectTypeDefinition.class, "ChildComponentInput")));
	}
}
