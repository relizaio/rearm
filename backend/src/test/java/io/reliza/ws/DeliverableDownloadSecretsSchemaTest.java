/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.language.ObjectTypeExtensionDefinition;
import graphql.language.Type;
import graphql.language.TypeName;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * T-4080 (TPF-369, D20): the registry host is a field of the answer of
 * {@code deliverableDownloadSecrets} only. The answer has a type of its own, declared in
 * {@code programmatic.graphqls}; the shared {@code ComponentAuthentication} and its input keep their
 * three fields, so a component's page and its stored credentials gain nothing.
 */
class DeliverableDownloadSecretsSchemaTest {

	private static TypeDefinitionRegistry parse(String name) throws Exception {
		Path schema = Path.of("src/main/resources/schema/" + name);
		assertTrue(Files.exists(schema), name + " not found at " + schema.toAbsolutePath());
		return new SchemaParser().parse(Files.readString(schema));
	}

	/** The name of a nullable named type; fails for a non-null or a list type. */
	private static String nullableName(Type<?> type, String what) {
		assertTrue(type instanceof TypeName, what + " must be a nullable named type, is " + type);
		return ((TypeName) type).getName();
	}

	private static List<String> fieldNames(ObjectTypeDefinition type) {
		return type.getFieldDefinitions().stream().map(FieldDefinition::getName).toList();
	}

	@Test
	void t4080TheAnswerHasItsOwnTypeAndTheSharedTypeIsUntouched() throws Exception {
		TypeDefinitionRegistry shared = parse("schema.graphqls");
		TypeDefinitionRegistry user = parse("user.graphqls");
		TypeDefinitionRegistry programmatic = parse("programmatic.graphqls");

		ObjectTypeDefinition answer = (ObjectTypeDefinition) programmatic.getType("DeliverableDownloadSecrets")
				.orElse(null);
		assertNotNull(answer, "DeliverableDownloadSecrets must be declared in programmatic.graphqls");
		assertFalse(shared.getType("DeliverableDownloadSecrets").isPresent(), "not in schema.graphqls");
		assertFalse(user.getType("DeliverableDownloadSecrets").isPresent(), "not in user.graphqls");
		assertEquals(List.of("login", "password", "type", "registryHost"), fieldNames(answer));
		for (FieldDefinition f : answer.getFieldDefinitions()) {
			assertEquals("String", nullableName(f.getType(), "DeliverableDownloadSecrets." + f.getName()));
		}

		FieldDefinition root = programmatic.objectTypeExtensions().getOrDefault("Query", List.of()).stream()
				.map(ObjectTypeExtensionDefinition::getFieldDefinitions).flatMap(List::stream)
				.filter(f -> "deliverableDownloadSecrets".equals(f.getName())).findFirst().orElse(null);
		assertNotNull(root, "deliverableDownloadSecrets must be a programmatic root field");
		assertEquals("DeliverableDownloadSecrets", nullableName(root.getType(), "deliverableDownloadSecrets"));

		ObjectTypeDefinition componentAuth = (ObjectTypeDefinition) shared.getType("ComponentAuthentication")
				.orElseThrow();
		assertEquals(List.of("login", "password", "type"), fieldNames(componentAuth));
		InputObjectTypeDefinition componentAuthInput = (InputObjectTypeDefinition) user
				.getType("ComponentAuthenticationInput").orElseThrow();
		assertEquals(List.of("login", "password", "type"), componentAuthInput.getInputValueDefinitions().stream()
				.map(InputValueDefinition::getName).toList());
	}
}
