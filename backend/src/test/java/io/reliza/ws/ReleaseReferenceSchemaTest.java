/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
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
 * Release references, the schema of the signed-in endpoint (TPF-306, design 3.8; mutation round), read from
 * {@code user.graphqls} as it is: the two mutations with their required arguments, the enums with their values in
 * order, and every field of the types and of the input with its type and whether it may be null - which a query of
 * the fields cannot show, since a field that may be null answers as one that may not. TPF-352 (T-4515): the input
 * names a source release or a source branch and requires neither, the link's source may be null and its kind is
 * required, the two new enums in order, and the branch of a link requires its uuid only.
 */
class ReleaseReferenceSchemaTest {

	private static TypeDefinitionRegistry registry;

	@BeforeAll
	static void parse() throws IOException {
		try (InputStream in = ReleaseReferenceSchemaTest.class.getResourceAsStream("/schema/user.graphqls")) {
			assertNotNull(in, "user.graphqls is on the classpath");
			registry = new SchemaParser().parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static List<String> fieldsOf(String type) {
		ObjectTypeDefinition t = registry.getTypeOrNull(type, ObjectTypeDefinition.class);
		assertNotNull(t, type);
		List<String> out = new ArrayList<>();
		for (FieldDefinition f : t.getFieldDefinitions()) out.add(f.getName() + ": " + AstPrinter.printAst(f.getType()));
		return out;
	}

	private static List<String> valuesOf(String enumName) {
		EnumTypeDefinition t = registry.getTypeOrNull(enumName, EnumTypeDefinition.class);
		assertNotNull(t, enumName);
		return t.getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList();
	}

	@Test
	void theMutationsTakeTheirOneArgumentRequiredAndAnswerALinkThatMayBeNull() {
		ObjectTypeDefinition mutation = registry.getTypeOrNull("Mutation", ObjectTypeDefinition.class);
		assertNotNull(mutation);
		FieldDefinition create = mutation.getFieldDefinitions().stream()
				.filter(f -> "createReleaseReference".equals(f.getName())).findFirst().orElse(null);
		FieldDefinition archive = mutation.getFieldDefinitions().stream()
				.filter(f -> "archiveReleaseReference".equals(f.getName())).findFirst().orElse(null);
		assertNotNull(create, "createReleaseReference is a mutation");
		assertNotNull(archive, "archiveReleaseReference is a mutation");
		assertEquals(List.of("input: ReleaseReferenceInput!"), create.getInputValueDefinitions().stream()
				.map(a -> a.getName() + ": " + AstPrinter.printAst(a.getType())).toList());
		assertEquals("ReleaseReference", AstPrinter.printAst(create.getType()));
		assertEquals(List.of("uuid: ID!"), archive.getInputValueDefinitions().stream()
				.map(a -> a.getName() + ": " + AstPrinter.printAst(a.getType())).toList());
		assertEquals("ReleaseReference", AstPrinter.printAst(archive.getType()));
		assertEquals(1, mutation.getFieldDefinitions().stream().filter(f -> "createReleaseReference".equals(f.getName())).count());
		assertEquals(1, mutation.getFieldDefinitions().stream().filter(f -> "archiveReleaseReference".equals(f.getName())).count());
	}

	@Test
	void theEnumsHaveTheirValuesInOrder() {
		assertEquals(List.of("DESCRIBES", "DERIVED_FROM"), valuesOf("ReleaseReferenceType"));
		assertEquals(List.of("ACTIVE", "ARCHIVED"), valuesOf("ReleaseReferenceStatus"));
		assertEquals(List.of("PIN", "RANGE"), valuesOf("ReleaseReferenceTargetMode"));
		assertEquals(List.of("BOUNDED", "STANDING"), valuesOf("ReleaseReferenceRangeExtent"));
		assertEquals(List.of("RESOLVED", "PARTIAL", "SCHEME_CHANGED", "UNREADABLE"), valuesOf("ReleaseReferenceScopeState"));
		assertEquals(List.of("RELEASE", "BRANCH"), valuesOf("ReleaseReferenceSourceKind"));
		assertEquals(List.of("CURRENT", "SUPERSEDED", "NOT_IN_EFFECT"), valuesOf("ReleaseReferenceSupersession"));
		assertEquals(List.of("DRAFT", "ASSEMBLED", "READY_TO_SHIP", "GENERAL_AVAILABILITY"),
				valuesOf("ReleaseReferenceMinLifecycle"));
	}

	@Test
	void theBranchOfALinkRequiresItsUuidOnly() {
		assertEquals(List.of("uuid: ID!", "name: String", "type: BranchType", "status: Status"),
				fieldsOf("ReleaseReferenceBranch"));
	}

	@Test
	void theLightReleaseAndComponentCarryOnlyTheirFieldsWithTheUuidRequired() {
		assertEquals(List.of("uuid: ID!", "version: String", "lifecycle: ReleaseLifecycleEnum", "createdDate: DateTime"),
				fieldsOf("ReleaseReferenceRelease"));
		assertEquals(List.of("uuid: ID!", "name: String", "type: ComponentType", "status: Status",
				"documentIdentifiers: [Identifier!]!"), fieldsOf("ReleaseReferenceComponent"));
	}

	@Test
	void theScopeIsWhollyRequired() {
		assertEquals(List.of("state: ReleaseReferenceScopeState!", "tested: Int!", "total: Int!", "noOrder: Int!",
				"releases: [ReleaseReferenceRelease!]!"), fieldsOf("ReleaseReferenceScope"));
	}

	@Test
	void theLinkRequiresWhatEveryLinkHasAndNothingElse() {
		assertEquals(List.of("uuid: ID!", "org: ID!", "type: ReleaseReferenceType!", "status: ReleaseReferenceStatus!",
				"note: String", "createdDate: DateTime", "createdBy: ID", "archivedDate: DateTime", "archivedBy: ID",
				"source: ReleaseReferenceRelease", "sourceKind: ReleaseReferenceSourceKind!",
				"sourceBranch: ReleaseReferenceBranch", "minLifecycle: ReleaseReferenceMinLifecycle",
				"sourceComponent: ReleaseReferenceComponent!",
				"targetComponent: ReleaseReferenceComponent!", "targetMode: ReleaseReferenceTargetMode!",
				"targetRelease: ReleaseReferenceRelease", "targetRange: String", "rangeExtent: ReleaseReferenceRangeExtent",
				"scope: ReleaseReferenceScope", "supersession: ReleaseReferenceSupersession",
				"supersededBy: ReleaseReferenceRelease"), fieldsOf("ReleaseReference"));
	}

	@Test
	void theInputRequiresTheTypeAndTheTargetComponentAndNothingElse() {
		InputObjectTypeDefinition t = registry.getTypeOrNull("ReleaseReferenceInput", InputObjectTypeDefinition.class);
		assertNotNull(t);
		assertEquals(List.of("sourceRelease: ID", "sourceBranch: ID", "minLifecycle: ReleaseReferenceMinLifecycle",
				"type: ReleaseReferenceType!", "targetComponent: ID!",
				"targetRelease: ID", "targetRange: String", "note: String", "replaces: ID"),
				t.getInputValueDefinitions().stream().map((InputValueDefinition f) -> f.getName() + ": " + AstPrinter.printAst(f.getType())).toList());
	}

	private static String argumentOf(InputValueDefinition a) {
		return a.getName() + ": " + AstPrinter.printAst(a.getType())
				+ (null == a.getDefaultValue() ? "" : " = " + AstPrinter.printAst(a.getDefaultValue()));
	}

	@Test
	void theFourQueriesTakeTheirArgumentsWithTheirDefaultsAndAnswerWhatTheyShouldAndHaveADescription() {
		ObjectTypeDefinition query = registry.getTypeOrNull("Query", ObjectTypeDefinition.class);
		assertNotNull(query);
		String[][] expected = {
				{ "releaseReferencesOfSource", "releaseUuid: ID!|status: ReleaseReferenceStatus = ACTIVE",
						"[ReleaseReference!]" },
				{ "releaseReferencesToRelease", "releaseUuid: ID!|type: ReleaseReferenceType!", "[ReleaseReference!]" },
				{ "releaseReferencesToComponent",
						"componentUuid: ID!|type: ReleaseReferenceType!|limit: Int = 50|offset: Int = 0",
						"ReleaseReferencePage" },
				{ "releaseReferencesOfSourceBranch", "branchUuid: ID!|status: ReleaseReferenceStatus = ACTIVE",
						"[ReleaseReference!]" } };
		for (String[] e : expected) {
			List<FieldDefinition> found = query.getFieldDefinitions().stream().filter(f -> e[0].equals(f.getName())).toList();
			assertEquals(1, found.size(), e[0]);
			FieldDefinition f = found.get(0);
			assertEquals(List.of(e[1].split("\\|")), f.getInputValueDefinitions().stream().map(
					ReleaseReferenceSchemaTest::argumentOf).toList(), e[0]);
			assertEquals(e[2], AstPrinter.printAst(f.getType()), e[0]);
			assertNotNull(f.getDescription(), e[0] + " is described");
		}
	}

	@Test
	void thePageRequiresItsLinksAndItsFlag() {
		assertEquals(List.of("references: [ReleaseReference!]!", "hasMore: Boolean!"), fieldsOf("ReleaseReferencePage"));
	}
}
