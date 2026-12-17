/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import graphql.language.AstPrinter;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.service.TeaPublicationService.TeaAggregateLeftOutReason;
import io.reliza.service.TeaPublicationService.TeaLeftOutRawFile;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;

/**
 * Task TPF-322, design 3.7 and D9, test T-2827: the schema adds one field ({@code TeaPublishPreview.leftOutOfAggregate}),
 * one type ({@code TeaAggregateLeftOut}) and two enums, and changes neither {@code TeaRideAlongStatus} nor
 * {@code TeaRawArtifacts}, whose values the UI pins. The field's position is held by TeaNoSbomSchemaTest, which keeps
 * {@code withoutSbom} the type's last field.
 */
class TeaUnreadableSpecSchemaTest {

	private static TypeDefinitionRegistry registry() throws Exception {
		try (Reader r = new InputStreamReader(TeaUnreadableSpecSchemaTest.class.getResourceAsStream(
				"/schema/schema.graphqls"), StandardCharsets.UTF_8)) {
			return new SchemaParser().parse(r);
		}
	}

	private static ObjectTypeDefinition type(TypeDefinitionRegistry reg, String name) {
		return reg.getTypes(ObjectTypeDefinition.class).stream().filter(t -> t.getName().equals(name)).findFirst()
				.orElseThrow(() -> new AssertionError("no type " + name));
	}

	private static List<String> enumValues(TypeDefinitionRegistry reg, String name) {
		EnumTypeDefinition e = reg.getTypes(EnumTypeDefinition.class).stream().filter(x -> x.getName().equals(name))
				.findFirst().orElseThrow(() -> new AssertionError("no enum " + name));
		return e.getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList();
	}

	private static List<String> javaValues(Class<? extends Enum<?>> e) {
		return Arrays.stream(e.getEnumConstants()).map(Enum::name).toList();
	}

	@Test
	void theSchemaAddsOneFieldOneTypeAndTwoEnums() throws Exception {
		TypeDefinitionRegistry reg = registry();

		// the type, its fields and their types, in order
		Map<String, String> fields = new LinkedHashMap<>();
		type(reg, "TeaAggregateLeftOut").getFieldDefinitions()
				.forEach(f -> fields.put(f.getName(), AstPrinter.printAst(f.getType())));
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("release", "ID!");
		expected.put("componentName", "String");
		expected.put("version", "String");
		expected.put("artifact", "ID!");
		expected.put("displayIdentifier", "String");
		expected.put("specVersion", "SpecVersion");
		expected.put("reason", "TeaAggregateLeftOutReason!");
		expected.put("profiles", "[String!]!");
		expected.put("rawFile", "TeaLeftOutRawFile!");
		assertEquals(expected, fields);

		// the two enums, exactly, and their Java twins
		assertEquals(List.of("SPEC_VERSION_NOT_MERGED"), enumValues(reg, "TeaAggregateLeftOutReason"));
		assertEquals(List.of("RAW_FILE", "NOT_PUBLISHED", "RELEASE_NOT_IN_THIS_PUBLISH"),
				enumValues(reg, "TeaLeftOutRawFile"));
		assertEquals(enumValues(reg, "TeaAggregateLeftOutReason"), javaValues(TeaAggregateLeftOutReason.class));
		assertEquals(enumValues(reg, "TeaLeftOutRawFile"), javaValues(TeaLeftOutRawFile.class));

		// the field on the preview: required list of required rows, no argument
		FieldDefinition f = type(reg, "TeaPublishPreview").getFieldDefinitions().stream()
				.filter(x -> x.getName().equals("leftOutOfAggregate")).findFirst()
				.orElseThrow(() -> new AssertionError("no field leftOutOfAggregate"));
		assertEquals("[TeaAggregateLeftOut!]!", AstPrinter.printAst(f.getType()));
		assertTrue(f.getInputValueDefinitions().isEmpty(), "the field takes no argument");

		// D9: no value added to the ride-along status, and the raw-file setting unchanged. The last three
		// values came with other changes (SKIPPED_UNKNOWN_TYPE, SAFE-4, FDAW-80), not with this one.
		List<String> rideAlong = List.of("PUBLISHED", "SKIPPED_NO_RAW_BYTES", "SKIPPED_NO_CHECKSUM",
				"SKIPPED_VERSION_NOT_INTEGER", "SKIPPED_SIGNATURE_TYPE", "SKIPPED_NO_DOWNLOAD_LINK",
				"SKIPPED_LINK_NOT_HTTP_URL", "SKIPPED_UNKNOWN_TYPE", "SKIPPED_SAFETY_NOT_ACCEPTED", "SKIPPED_VDR_SNAPSHOT");
		assertEquals(rideAlong, enumValues(reg, "TeaRideAlongStatus"));
		assertEquals(rideAlong, javaValues(TeaRideAlongStatus.class));
		assertEquals(List.of("NONE", "NON_BOM", "ALL"), enumValues(reg, "TeaRawArtifacts"));
		assertEquals(List.of("NONE", "NON_BOM", "ALL"), javaValues(TeaRawArtifacts.class));
	}
}
