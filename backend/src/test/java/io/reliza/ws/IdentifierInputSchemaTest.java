/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import graphql.parser.ParserOptions;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import graphql.schema.idl.UnExecutableSchemaGenerator;

/**
 * T-2215 (task TPF-310, architecture 3.2 and 3.3): the identifier vocabulary check is complete only while every
 * identifier a client sends is an {@code IdentifierInput}. This reads the application's schema files itself, without
 * the instrumentation, and pins (a) that {@code IdentifierInput} is the only input type with a field of the enum
 * {@code IdentifierType}, (b) the 17 root fields that can carry one and (c) their 21 argument positions. A new
 * mutation or position fails here; give it a row in {@code IdentifierVocabularyGraphQlTest} and add it below.
 */
class IdentifierInputSchemaTest {

	private static final String SCHEMA_PATTERN = "classpath*:schema/**/*.graphqls";
	private static final String TEST_CLASSES_DIR = "/test-classes/";
	private static final int MAX_TOKENS = 1_000_000;
	private static final String IDENTIFIER_INPUT = "IdentifierInput";

	private static final Set<String> FIELDS = Set.of(
			"Mutation.createComponent", "Mutation.createComponentProgrammatic", "Mutation.createComponentInPerspective",
			"Mutation.createComponentInPerspectiveProgrammatic", "Mutation.updateComponent",
			"Mutation.applyCatalogProgrammatic", "Mutation.addReleaseManual", "Mutation.updateRelease",
			"Mutation.updateReleaseTagsMeta", "Mutation.addReleaseProgrammatic", "Mutation.addReleasesProgrammatic",
			"Mutation.addOutboundDeliverablesManual", "Mutation.addOutboundDeliverablesProgrammatic",
			"Mutation.upsertDevice", "Mutation.addDeviceEvent", "Mutation.shipProduct", "Mutation.updateShippedProduct");

	private static final Set<String> POSITIONS = Set.of(
			"Mutation.createComponent: component.identifiers",
			"Mutation.createComponentProgrammatic: component.identifiers",
			"Mutation.createComponentInPerspective: component.identifiers",
			"Mutation.createComponentInPerspectiveProgrammatic: component.identifiers",
			"Mutation.updateComponent: component.identifiers",
			"Mutation.applyCatalogProgrammatic: spec.components.identifiers",
			"Mutation.addReleaseManual: release.identifiers",
			"Mutation.updateRelease: release.identifiers",
			"Mutation.updateReleaseTagsMeta: release.identifiers",
			"Mutation.addReleaseProgrammatic: release.identifiers",
			"Mutation.addReleaseProgrammatic: release.inboundDeliverables.identifiers",
			"Mutation.addReleaseProgrammatic: release.outboundDeliverables.identifiers",
			"Mutation.addReleasesProgrammatic: releases.identifiers",
			"Mutation.addReleasesProgrammatic: releases.inboundDeliverables.identifiers",
			"Mutation.addReleasesProgrammatic: releases.outboundDeliverables.identifiers",
			"Mutation.addOutboundDeliverablesManual: deliverables.deliverables.identifiers",
			"Mutation.addOutboundDeliverablesProgrammatic: deliverables.deliverables.identifiers",
			"Mutation.upsertDevice: input.identifiers",
			"Mutation.addDeviceEvent: input.replacement.identifiers",
			"Mutation.shipProduct: input.identifiers",
			"Mutation.updateShippedProduct: input.identifiers");

	private static GraphQLSchema schema;

	@BeforeAll
	static void readSchema() throws IOException {
		ParserOptions options = ParserOptions.newParserOptions().maxTokens(MAX_TOKENS)
				.maxWhitespaceTokens(Integer.MAX_VALUE).maxCharacters(Integer.MAX_VALUE).build();
		Resource[] files = new PathMatchingResourcePatternResolver().getResources(SCHEMA_PATTERN);
		assertTrue(files.length > 0, "no schema files matched " + SCHEMA_PATTERN);
		TypeDefinitionRegistry merged = new TypeDefinitionRegistry();
		for (Resource file : files) {
			if (file.getURL().toString().contains(TEST_CLASSES_DIR)) continue; // the application's own schema only
			try (Reader reader = new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8)) {
				merged.merge(new SchemaParser().parse(reader, options));
			}
		}
		schema = UnExecutableSchemaGenerator.makeUnExecutableSchema(merged);
	}

	private static String nameOf(GraphQLType type) {
		return GraphQLTypeUtil.unwrapAll(type) instanceof GraphQLNamedType n ? n.getName() : null;
	}

	private static List<GraphQLObjectType> roots() {
		List<GraphQLObjectType> roots = new ArrayList<>();
		for (GraphQLObjectType t : new GraphQLObjectType[] {schema.getQueryType(), schema.getMutationType(),
				schema.getSubscriptionType()}) {
			if (null != t) roots.add(t);
		}
		return roots;
	}

	/** Every path from an input type down to a field whose type is IdentifierInput, without revisiting a type. */
	private static void positions(GraphQLType type, String path, Set<String> onPath, Set<String> into) {
		if (!(GraphQLTypeUtil.unwrapAll(type) instanceof GraphQLInputObjectType object)) return;
		if (IDENTIFIER_INPUT.equals(object.getName())) {
			into.add(path);
			return;
		}
		if (!onPath.add(object.getName())) return;
		for (GraphQLInputObjectField f : object.getFields()) {
			positions(f.getType(), path + "." + f.getName(), onPath, into);
		}
		onPath.remove(object.getName());
	}

	@Test
	void identifierInputIsTheOnlyInputWithAnIdentifierTypeField() {
		List<String> holders = new ArrayList<>();
		for (GraphQLNamedType t : schema.getAllTypesAsList()) {
			if (t instanceof GraphQLInputObjectType in
					&& in.getFields().stream().anyMatch(f -> "IdentifierType".equals(nameOf(f.getType())))) {
				holders.add(in.getName());
			}
		}
		assertEquals(List.of(IDENTIFIER_INPUT), holders);
		GraphQLInputObjectType identifierInput = (GraphQLInputObjectType) schema.getType(IDENTIFIER_INPUT);
		List<String> fields = identifierInput.getFields().stream()
				.map(f -> f.getName() + ": " + GraphQLTypeUtil.simplePrint(f.getType())).sorted().toList();
		assertEquals(List.of("idType: IdentifierType", "idValue: String"), fields);
	}

	@Test
	void theRootFieldsAndPositionsThatCarryAnIdentifierArePinned() {
		Set<String> fields = new TreeSet<>();
		Set<String> positions = new TreeSet<>();
		for (GraphQLObjectType root : roots()) {
			for (GraphQLFieldDefinition field : root.getFieldDefinitions()) {
				Set<String> found = new TreeSet<>();
				for (GraphQLArgument a : field.getArguments()) {
					positions(a.getType(), root.getName() + "." + field.getName() + ": " + a.getName(), new HashSet<>(), found);
				}
				if (!found.isEmpty()) fields.add(root.getName() + "." + field.getName());
				positions.addAll(found);
			}
		}
		assertEquals(new TreeSet<>(FIELDS), fields);
		assertEquals(17, fields.size());
		assertEquals(new TreeSet<>(POSITIONS), positions);
		assertEquals(21, positions.size());
	}
}
