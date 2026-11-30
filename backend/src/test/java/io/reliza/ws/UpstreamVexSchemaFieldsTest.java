/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import graphql.language.AstPrinter;
import graphql.language.FieldDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * TPF-184 child 2 (TPF-203), mutation round: the shape of the two read fields of design 3.6 in the schema, which the UI
 * is written against: {@code UpstreamVexImport} with the fields and nullability the design gives, the field on the
 * artifact, and {@code ingested} on the proposal's web type. The two enums are pinned by GraphQlSchemaEnumSyncTest.
 * (A field taken out of the schema cannot be seen by a running test: the application does not start without a field its
 * fetcher is named for, so only a test that reads the schema file fails by an assertion.)
 */
public class UpstreamVexSchemaFieldsTest {

	private TypeDefinitionRegistry registry(String file) throws Exception {
		try (Reader r = new InputStreamReader(getClass().getResourceAsStream("/schema/" + file), StandardCharsets.UTF_8)) {
			return new SchemaParser().parse(r);
		}
	}

	private static Map<String, String> fieldsOf(TypeDefinitionRegistry reg, String name) {
		ObjectTypeDefinition t = reg.getTypes(ObjectTypeDefinition.class).stream().filter(x -> x.getName().equals(name))
				.findFirst().orElseThrow(() -> new AssertionError("no type " + name));
		return t.getFieldDefinitions().stream().collect(Collectors.toMap(FieldDefinition::getName,
				f -> AstPrinter.printAst(f.getType()), (a, b) -> a, LinkedHashMap::new));
	}

	@Test
	public void theImportHasItsStateItsReasonItsModeTwoDatesAndTheFiveCounts() throws Exception {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("state", "UpstreamVexImportState!");
		expected.put("reason", "UpstreamVexImportReason");
		expected.put("modeUsed", "ImportMode");
		expected.put("storedDate", "DateTime!");
		expected.put("finishedDate", "DateTime");
		expected.put("statementsTotal", "Int");
		expected.put("proposalsStaged", "Int");
		expected.put("proposalsAccepted", "Int");
		expected.put("statementsUnmatched", "Int");
		expected.put("statementsErrored", "Int");
		assertEquals(expected, fieldsOf(registry("schema.graphqls"), "UpstreamVexImport"));
	}

	@Test
	public void theArtifactCarriesTheImportAsAnOptionalField() throws Exception {
		assertEquals("UpstreamVexImport", fieldsOf(registry("schema.graphqls"), "Artifact").get("vexImport"));
		assertEquals("UpstreamArtifactOrigin", fieldsOf(registry("schema.graphqls"), "Artifact").get("ingested"));
	}

	@Test
	public void theProposalsWebTypeCarriesTheOriginOfItsSourceArtifactAsAnOptionalField() throws Exception {
		assertEquals("UpstreamArtifactOrigin",
				fieldsOf(registry("user.graphqls"), "VexStatementProposalWebDto").get("ingested"));
	}
}
