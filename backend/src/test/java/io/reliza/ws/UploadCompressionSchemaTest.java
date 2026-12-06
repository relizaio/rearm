/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import graphql.language.Document;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.TypeName;
import graphql.parser.Parser;
import graphql.parser.ParserEnvironment;
import graphql.parser.ParserOptions;

/**
 * TPF-282 mutation round: the contract between the children of the compressed upload (architecture 3.2 and 3.11), read
 * from {@code schema.graphqls} without a Spring context: the field {@code ArtifactInput.fileCompression}, its type, the
 * enum {@code UploadCompression} with exactly NONE and GZIP, and the words of both descriptions. A schema without the
 * field or the enum stops the whole context, which names nothing; this names it. Plain JUnit.
 */
class UploadCompressionSchemaTest {

	private static final String FIELD_DESCRIPTION = "# How the multipart part bound to `file` was packed for transfer. GZIP: the part is the file as one gzip stream (RFC 1952, one member); the server unpacks it before anything reads the file, and stores the original. Absent, null or NONE: the part is the file itself. Must be sent in the variables of the request. Does not apply to fileSce.";
	private static final String ENUM_DESCRIPTION = "# How an uploaded file was packed for transfer (ArtifactInput.fileCompression). NONE: as it is. GZIP: one gzip member, unpacked by the server before anything reads it.";

	private static String schema() throws IOException {
		try (InputStream in = UploadCompressionSchemaTest.class.getResourceAsStream("/schema/schema.graphqls")) {
			assertNotNull(in, "schema.graphqls is on the classpath");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static Document parse(String sdl) {
		ParserOptions options = ParserOptions.newParserOptions().maxTokens(1_000_000).maxCharacters(Integer.MAX_VALUE).build();
		return new Parser().parseDocument(ParserEnvironment.newParserEnvironment().document(sdl).parserOptions(options).build());
	}

	@Test
	void theFieldIsAnOptionalEnumOfArtifactInputWithItsDescription() throws Exception {
		String sdl = schema();
		assertTrue(sdl.contains("\tfile: Upload\n\tfileSce: Upload\n" + FIELD_DESCRIPTION + "\n\tfileCompression: UploadCompression\n\tstripBom: StripBomEnum\n"),
				"the field sits after the two uploads, under its description, before stripBom");
		InputObjectTypeDefinition input = parse(sdl).getDefinitionsOfType(InputObjectTypeDefinition.class).stream()
				.filter(d -> "ArtifactInput".equals(d.getName())).findFirst().orElseThrow();
		List<InputValueDefinition> fields = input.getInputValueDefinitions().stream()
				.filter(f -> "fileCompression".equals(f.getName())).toList();
		assertEquals(1, fields.size(), "one field named fileCompression");
		TypeName type = assertInstanceOf(TypeName.class, fields.get(0).getType(), "nullable, not a list");
		assertEquals("UploadCompression", type.getName());
		assertEquals(null, fields.get(0).getDefaultValue(), "no default: absent means NONE by meaning, not by schema");
		assertEquals(1, input.getInputValueDefinitions().stream().filter(f -> "file".equals(f.getName())).count());
		assertEquals(0, parse(sdl).getDefinitionsOfType(InputObjectTypeDefinition.class).stream()
				.filter(d -> !"ArtifactInput".equals(d.getName()))
				.flatMap(d -> d.getInputValueDefinitions().stream()).filter(f -> "fileCompression".equals(f.getName())).count(),
				"no other input takes the field");
	}

	@Test
	void theEnumHasExactlyNoneAndGzipUnderItsDescription() throws Exception {
		String sdl = schema();
		assertTrue(sdl.contains(ENUM_DESCRIPTION + "\nenum UploadCompression {\n\tNONE\n\tGZIP\n}\n"),
				"the enum under its description");
		List<EnumTypeDefinition> enums = parse(sdl).getDefinitionsOfType(EnumTypeDefinition.class).stream()
				.filter(d -> "UploadCompression".equals(d.getName())).toList();
		assertEquals(1, enums.size(), "one enum");
		assertEquals(List.of("NONE", "GZIP"), enums.get(0).getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList());
		assertEquals(0, parse(sdl).getDefinitionsOfType(graphql.language.ObjectTypeDefinition.class).stream()
				.flatMap(d -> d.getFieldDefinitions().stream()).map(FieldDefinition::getName)
				.filter("fileCompression"::equals).count(), "no output type carries the field");
	}
}
