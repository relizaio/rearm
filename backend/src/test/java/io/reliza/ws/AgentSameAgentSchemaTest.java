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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import graphql.language.AstPrinter;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.language.ObjectTypeExtensionDefinition;
import graphql.parser.ParserOptions;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * The GraphQL shapes of the same-agent rule (task TPF-390, built by TPF-391), read from the schema files as a client
 * reads them: which fields exist, which are never null, which enum values there are, and the signatures of the
 * barred-notice read and of the two allow verbs. No Spring; the schema is parsed alone.
 */
class AgentSameAgentSchemaTest {

	private static TypeDefinitionRegistry registry;
	private static Throwable parseFailure;

	@BeforeAll
	static void parse() {
		try {
			parseAll();
		} catch (Throwable e) {
			parseFailure = e;
		}
	}

	@Test
	void everySchemaFileParses() {
		assertEquals(null, parseFailure == null ? null : String.valueOf(parseFailure).substring(0, Math.min(300, String.valueOf(parseFailure).length())));
	}

	private static void parseAll() throws IOException {
		ParserOptions options = ParserOptions.newParserOptions().maxTokens(Integer.MAX_VALUE)
				.maxWhitespaceTokens(Integer.MAX_VALUE).maxCharacters(Integer.MAX_VALUE).build();
		Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:schema/**/*.graphqls");
		registry = new TypeDefinitionRegistry();
		for (Resource file : files) {
			if (file.getURL().toString().contains("/test-classes/")) continue;
			try (Reader reader = new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8)) {
				registry.merge(new SchemaParser().parse(reader, options));
			}
		}
	}

	/** The fields of a type, every declaration and extension of it together, as name to printed type. */
	private static Map<String, String> fields(String type) {
		List<FieldDefinition> all = new ArrayList<>();
		registry.getTypes(ObjectTypeDefinition.class).stream().filter(d -> type.equals(d.getName()))
				.forEach(d -> all.addAll(d.getFieldDefinitions()));
		registry.objectTypeExtensions().getOrDefault(type, List.of()).forEach(d -> all.addAll(d.getFieldDefinitions()));
		Map<String, String> out = new LinkedHashMap<>();
		for (FieldDefinition f : all) out.put(f.getName(), AstPrinter.printAstCompact(f.getType()));
		return out;
	}

	private static FieldDefinition field(String type, String name) {
		List<FieldDefinition> all = new ArrayList<>();
		registry.getTypes(ObjectTypeDefinition.class).stream().filter(d -> type.equals(d.getName()))
				.forEach(d -> all.addAll(d.getFieldDefinitions()));
		for (ObjectTypeExtensionDefinition x : registry.objectTypeExtensions().getOrDefault(type, List.of()))
			all.addAll(x.getFieldDefinitions());
		return all.stream().filter(f -> name.equals(f.getName())).findFirst()
				.orElseThrow(() -> new AssertionError(type + " has no field " + name));
	}

	private static Map<String, String> args(String type, String name) {
		Map<String, String> out = new LinkedHashMap<>();
		field(type, name).getInputValueDefinitions().forEach(a -> out.put(a.getName(), AstPrinter.printAstCompact(a.getType())));
		return out;
	}

	private static List<String> enumValues(String name) {
		EnumTypeDefinition def = registry.getTypes(EnumTypeDefinition.class).stream().filter(d -> name.equals(d.getName()))
				.findFirst().orElseThrow(() -> new AssertionError("no enum " + name));
		return def.getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList();
	}

	@Test
	void theNotTakenReadHasItsFieldsAndWhichOfThemAreNeverNull() {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("reason", "AgentTaskNotTakenReason!");
		expected.put("role", "String!");
		expected.put("queuedSince", "DateTime");
		expected.put("barStands", "Boolean!");
		expected.put("lastSignOffRole", "String");
		expected.put("lastSignOffAt", "DateTime");
		expected.put("alertedAt", "DateTime");
		expected.put("message", "String!");
		assertEquals(expected, fields("AgentTaskNotTaken"));
		assertEquals(List.of("SAME_AGENT_BARRED", "NO_ACTIVE_SEAT"), enumValues("AgentTaskNotTakenReason"));
	}

	@Test
	void theBarredNoticeHasItsFieldsAndWhichOfThemAreNeverNull() {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("task", "ID!");
		expected.put("key", "String");
		expected.put("board", "ID!");
		expected.put("role", "String!");
		expected.put("roleUuid", "ID");
		expected.put("reason", "AgentTaskBarReason!");
		expected.put("lastSignOffRole", "String");
		expected.put("lastSignOffAt", "DateTime");
		expected.put("queuedSince", "DateTime");
		expected.put("message", "String!");
		assertEquals(expected, fields("AgentTaskBarredNotice"));
		assertEquals(List.of("SAME_AGENT_AS_LAST_SIGNOFF"), enumValues("AgentTaskBarReason"));
	}

	@Test
	void theAllowanceHasItsFields() {
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("role", "String");
		expected.put("roleUuid", "ID");
		expected.put("agent", "ID");
		expected.put("againstSignedOffAt", "DateTime");
		expected.put("grantedBy", "AgentActor");
		expected.put("grantedAt", "DateTime");
		expected.put("reason", "String");
		assertEquals(expected, fields("AgentTaskSameAgentAllowance"));
	}

	@Test
	void theTaskAndItsSignOffCarryTheNewFieldsAsMayBeNull() {
		assertEquals("AgentTaskNotTaken", fields("AgentTask").get("notTaken"), "a null for a task that is not queued");
		assertEquals("AgentTaskSameAgentAllowance", fields("AgentTask").get("sameAgentAllowance"), "null when none stands");
		assertEquals("AgentTaskSameAgentAllowance", fields("AgentTaskSignOff").get("sameAgentAllowance"),
				"null for a hop made under none and for a blind reader");
	}

	@Test
	void theAllowanceIsAStatusTrigger() {
		assertTrue(enumValues("AgentStatusTrigger").contains("ALLOW_SAME_AGENT"), "the history row of an allowance");
	}

	@Test
	void theBarredNoticeReadAndTheTwoAllowVerbsHaveTheirSignatures() {
		Map<String, String> read = new LinkedHashMap<>();
		read.put("sessionUuid", "ID!");
		read.put("boardUuid", "ID");
		read.put("roles", "[String!]");
		assertEquals(read, args("Query", "agentTasksBarredProgrammatic"));
		assertEquals("[AgentTaskBarredNotice!]!", fields("Query").get("agentTasksBarredProgrammatic"),
				"a list, never null, of notices, never null");

		Map<String, String> bySeat = new LinkedHashMap<>();
		bySeat.put("taskUuid", "ID!");
		bySeat.put("sessionUuid", "ID!");
		bySeat.put("reason", "String!");
		assertEquals(bySeat, args("Mutation", "agentTaskAllowSameAgentProgrammatic"));
		assertEquals("AgentTask!", fields("Mutation").get("agentTaskAllowSameAgentProgrammatic"));

		Map<String, String> byPerson = new LinkedHashMap<>();
		byPerson.put("taskUuid", "ID!");
		byPerson.put("reason", "String!");
		assertEquals(byPerson, args("Mutation", "agentTaskAllowSameAgent"));
		assertEquals("AgentTask!", fields("Mutation").get("agentTaskAllowSameAgent"));
	}
}
