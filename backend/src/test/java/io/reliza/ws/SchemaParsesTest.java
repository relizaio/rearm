/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import graphql.language.Document;
import graphql.language.EnumTypeDefinition;
import graphql.language.FieldDefinition;
import graphql.language.ListType;
import graphql.language.Node;
import graphql.language.NonNullType;
import graphql.language.ObjectTypeDefinition;
import graphql.language.Type;
import graphql.language.TypeDefinition;
import graphql.language.TypeName;
import graphql.parser.Parser;
import graphql.parser.ParserEnvironment;
import graphql.parser.ParserOptions;

/**
 * schema.graphqls is valid GraphQL SYNTAX.
 *
 * <p>The gap is not obvious. The enum-sync tests used to read the schema as TEXT (a regex
 * per enum block), so a file that no longer parsed passed every one of them.
 * {@code GraphQlSchemaEnumSyncTest} now parses it with graphql-java, but a syntax error there
 * is a setup exception about enums, not this named failure. The Java compiler never reads it
 * either, and {@code validate-graphql} in the UI validates DOCUMENTS against a schema it
 * assumes is well-formed.
 *
 * <p>So the only thing that noticed a broken schema was starting a Spring context, where the
 * parser failure propagates through {@code executionGraphQlService} into every
 * {@code @SpringBootTest} in the suite as "ApplicationContext failure threshold exceeded".
 * That is 479 errors, twelve minutes into a full run, none of which name the schema.
 *
 * <p>This test exists to turn that into one named failure in milliseconds. It is deliberately
 * a PLAIN JUnit test with no Spring context: a syntax break must be reportable without
 * starting the thing the syntax break prevents from starting.
 *
 * <p>It checks SYNTAX ONLY. Type-level validity -- an unknown type in a field, a field on a
 * type that does not exist -- is a different failure that the context still catches; this is
 * the cheap gate that catches the stupid one, which is the one that actually happened: an
 * enum relocated into the middle of a neighbouring docstring, truncating it and leaving a
 * dangling triple quote.
 */
class SchemaParsesTest {

	/**
	 * The parser's DoS ceiling, raised for this check only.
	 *
	 * <p>graphql-java caps a parse at 15,000 grammar tokens by default, which is a defence
	 * against hostile INPUT. This schema is our own, it is far larger than that, and the
	 * production path raises the ceiling for the same reason -- so parsing it with the default
	 * fails on the limit rather than on anything wrong with the file. Left unraised, this test
	 * would fail permanently and be deleted by whoever hit it next, which is worse than not
	 * having it.
	 */
	private static final int MAX_TOKENS = 1_000_000;

	@Test
	void schemaGraphqlsIsSyntacticallyValid() {
		String schema = readSchema();
		ParserOptions options = ParserOptions.newParserOptions()
				.maxTokens(MAX_TOKENS)
				.maxCharacters(Integer.MAX_VALUE)
				.build();
		try {
			assertNotNull(new Parser().parseDocument(ParserEnvironment.newParserEnvironment()
							.document(schema).parserOptions(options).build()),
					"parseDocument returned null for schema.graphqls");
		} catch (Exception e) {
			// The parser's message carries the line and the offending token, which is the
			// whole point of failing here rather than in a context load.
			fail("schema.graphqls is not valid GraphQL: " + e.getMessage()
					+ "\n\nThis breaks EVERY @SpringBootTest in the suite via"
					+ " executionGraphQlService, reported only as 'ApplicationContext failure"
					+ " threshold exceeded' with no mention of the schema.");
		}
	}

	private static String readSchema() {
		try (InputStream in = SchemaParsesTest.class.getResourceAsStream("/schema/schema.graphqls")) {
			if (in == null) throw new IllegalStateException("schema.graphqls not on test classpath");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * The three schema files together contain no UNREACHABLE type: every type defined is
	 * reachable from Query, Mutation or Subscription by following field, argument, union
	 * and interface references.
	 *
	 * <p>An unreachable type is not a style complaint. GraphQL has no way to query one, so a
	 * type that nothing points at is a feature with no read path -- the backend stores the
	 * data, the client cannot ask for it, and nothing fails. That is exactly what happened
	 * here: {@code DocumentRef} was defined in full, with docstrings, while {@code Release}
	 * never got the {@code document} field that returns it. The Java compiled, the schema
	 * parsed, the suite was green, and the UI query that read {@code release.document} was
	 * rejected by the server at runtime.
	 *
	 * <p>Checked as TEXT across all three files rather than against the runtime schema,
	 * because the runtime schema is assembled by a Spring context this test deliberately
	 * does not start (see the class docs).
	 */
	@Test
	void everyDefinedTypeIsReachable() {
		Map<String,String> defined = new LinkedHashMap<>();
		Set<String> referenced = new LinkedHashSet<>();
		for (String file : SCHEMA_FILES) {
			Document doc = parse(readResource("/schema/" + file), file);
			for (var def : doc.getDefinitions()) {
				if (def instanceof TypeDefinition<?> td) defined.put(td.getName(), file);
				collectTypeNames(def, referenced);
			}
		}
		Set<String> unreachable = new TreeSet<>(defined.keySet());
		unreachable.removeAll(referenced);
		unreachable.removeAll(ROOTS);
		unreachable.removeAll(KNOWN_DEAD);
		if (!unreachable.isEmpty()) {
			StringBuilder sb = new StringBuilder("Type(s) defined but reachable from nothing:\n");
			unreachable.forEach(n -> sb.append("  ").append(n).append("  (").append(defined.get(n)).append(")\n"));
			fail(sb + "\nNo client can query these. Either give them a field on a reachable type"
					+ " -- which is usually the whole point of having defined them -- or delete them."
					+ " If a type is genuinely dead and staying, add it to KNOWN_DEAD with a reason.");
		}
	}

	/** FDAW-29 row 8: the draft surface, on the user schema only, the existing ComponentRef beside its namesake. */
	@Test
	void theDraftTypesAndVerbsAreOnTheUserSchemaOnly() {
		Document shared = parse(readResource("/schema/schema.graphqls"), "schema.graphqls");
		Document programmatic = parse(readResource("/schema/programmatic.graphqls"), "programmatic.graphqls");

		assertEquals(Map.of("key", "String!", "supportRow", "ID", "supportRevision", "Int"), fieldsOf(shared, "DraftComponentRef"));
		assertEquals("[DraftComponentRef!]!", fieldsOf(shared, "DraftBuild").get("componentRefs"));
		assertEquals(Set.of("uuid", "name", "type", "status", "org", "vcs"), fieldsOf(shared, "ComponentRef").keySet());

		Map<String, String> result = fieldsOf(shared, "SubmissionActResult");
		assertFalse(result.containsKey("refusal"));
		assertEquals("Submission", result.get("submission"));
		assertEquals("SubmissionAct", result.get("act"));
		assertEquals("SubmissionDraft", result.get("draft"));

		assertEquals("[SubmissionDraft!]!", fieldsOf(shared, "Release").get("drafts"));
		assertFalse(fieldsOf(shared, "SubmissionDraft").containsKey("fingerprintLines"));
		assertFalse(fieldsOf(shared, "DraftBuild").containsKey("fingerprintLines"));

		for (var def : programmatic.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && Set.of("Query", "Mutation").contains(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					assertFalse(Set.of("startDraft", "discardDraft", "confirmDraft", "returnDraftToEditing",
							"cancelSubmission", "draft").contains(f.getName()), f.getName() + " on the key schema");
				}
			}
		}
	}

	/** FDAW-30 row 19: the change read of a draft is two computed fields of the shared draft type. */
	@Test
	void theChangesSinceABuildAreTwoFieldsOfTheDraft() {
		Document shared = parse(readResource("/schema/schema.graphqls"), "schema.graphqls");
		Map<String, String> draft = fieldsOf(shared, "SubmissionDraft");
		assertEquals("ChangesSinceBuild!", draft.get("changesSinceBuild"));
		assertEquals("Boolean!", draft.get("inputsUnchanged"));
		assertEquals(Map.of("count", "Int!", "fingerprintEqual", "Boolean!", "movedLines", "[String!]!"),
				fieldsOf(shared, "ChangesSinceBuild"));
	}

	/** FDAW-30 row 19 (FDAW-54): a build's diff is a nullable field of the shared build type, and its five row types. */
	@Test
	void theBuildsDiffAndItsRowTypesAreOnTheSharedSchema() {
		Document shared = parse(readResource("/schema/schema.graphqls"), "schema.graphqls");
		assertEquals("DraftDiff", fieldsOf(shared, "DraftBuild").get("diff"));
		assertEquals(Map.ofEntries(Map.entry("baseline", "DraftDiffBaseline!"),
				Map.entry("added", "[DraftDiffComponent!]!"), Map.entry("addedCount", "Int!"),
				Map.entry("removed", "[DraftDiffComponent!]!"), Map.entry("removedCount", "Int!"),
				Map.entry("changed", "[DraftDiffVersionChange!]!"), Map.entry("changedCount", "Int!"),
				Map.entry("supportChanged", "[DraftDiffSupportChange!]!"), Map.entry("supportChangedCount", "Int!"),
				Map.entry("findingsCompared", "Boolean!"), Map.entry("findingsAdded", "[DraftDiffFinding!]!"),
				Map.entry("findingsAddedCount", "Int!"), Map.entry("findingsRemoved", "[DraftDiffFinding!]!"),
				Map.entry("findingsRemovedCount", "Int!"), Map.entry("valuesCompared", "Boolean!"),
				Map.entry("valuesChanged", "[DraftDiffValueChange!]!"), Map.entry("valuesChangedCount", "Int!"),
				Map.entry("summaryValuesChangedCount", "Int")),
				fieldsOf(shared, "DraftDiff"));
		// FDAW-21: the value change rows
		assertEquals(Map.of("key", "String!", "field", "String!", "before", "String", "after", "String"),
				fieldsOf(shared, "DraftDiffValueChange"));
		assertEquals(Map.of("submission", "ID!", "version", "Int!"), fieldsOf(shared, "DraftDiffBaseline"));
		assertEquals(Map.of("identity", "String!", "name", "String", "version", "String!"),
				fieldsOf(shared, "DraftDiffComponent"));
		assertEquals(Map.of("identity", "String!", "name", "String", "fromVersion", "String!", "toVersion", "String!"),
				fieldsOf(shared, "DraftDiffVersionChange"));
		assertEquals(Map.of("key", "String!", "property", "String!", "before", "String", "after", "String"),
				fieldsOf(shared, "DraftDiffSupportChange"));
		assertEquals(Map.of("vulnerabilityId", "String!", "affectedRef", "String"), fieldsOf(shared, "DraftDiffFinding"));
	}

	/** FDAW-30 row 19 (FDAW-53): the Rebuild request is a user-schema mutation only; a key's schema has none. */
	@Test
	void theRebuildRequestIsOnTheUserSchemaOnly() {
		Document user = parse(readResource("/schema/user.graphqls"), "user.graphqls");
		Document programmatic = parse(readResource("/schema/programmatic.graphqls"), "programmatic.graphqls");
		assertEquals("SubmissionActResult!", fieldsOf(user, "Mutation").get("rebuildDraft"));
		for (var def : programmatic.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && Set.of("Query", "Mutation").contains(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					assertFalse("rebuildDraft".equals(f.getName()), "rebuildDraft on the key schema");
				}
			}
		}
	}

	/**
	 * FDAW-31 row 24 (REQ-97): the records a Finalize writes, on the shared schema with the types of 3.2, and the verb on
	 * the user schema only.
	 */
	@Test
	void theFinalizeRecordsAreSharedAndTheVerbIsOnTheUserSchemaOnly() {
		Document shared = parse(readResource("/schema/schema.graphqls"), "schema.graphqls");
		Document user = parse(readResource("/schema/user.graphqls"), "user.graphqls");
		Document programmatic = parse(readResource("/schema/programmatic.graphqls"), "programmatic.graphqls");
		// FDAW-93 row 46 (FDAW-31 row 46): control first, the lookup finds the two verbs that stay
		Map<String, String> userMutation = fieldsOf(user, "Mutation");
		assertEquals("SubmissionActResult!", userMutation.get("finalizeDraft"));
		assertEquals("SubmissionActResult!", userMutation.get("cancelSubmission"));
		// then the retired surface is gone from every file
		for (Document doc : List.of(shared, user, programmatic)) {
			for (var def : doc.getDefinitions()) {
				if (!(def instanceof TypeDefinition<?> t)) continue;
				assertFalse("SubmissionActOutcome".equals(t.getName()), "no type SubmissionActOutcome");
				if (!(def instanceof ObjectTypeDefinition o)) continue;
				for (FieldDefinition f : o.getFieldDefinitions()) {
					// FDAW-10: withdrawSubmission is served again, for a Sent version, with a required withdrawnDate
					assertFalse(Set.of("createSubmission", "resubmitSubmission").contains(f.getName()),
							o.getName() + "." + f.getName() + " is retired");
				}
			}
		}
		assertFalse(fieldsOf(shared, "Submission").containsKey("lastActKind"), "Submission.lastActKind is retired");
		assertFalse(fieldsOf(shared, "SubmissionActResult").containsKey("outcome"), "SubmissionActResult.outcome is retired");
		Map<String, String> version = fieldsOf(shared, "SubmissionVersion");
		assertEquals("[VersionConfirmation!]!", version.get("confirmations"));
		assertEquals("VersionBuild", version.get("build"));
		assertEquals("NewVersionReason", version.get("newVersionReason"));
		assertEquals("ReplacesRef", version.get("replaces"));
		assertEquals("DiffSummary", version.get("diffSummary"));
		assertEquals("SubmissionActRef", fieldsOf(shared, "Submission").get("lastAct"));
		assertEquals(Map.of("actor", "ID!", "actorName", "String", "actorEmail", "String", "capacity",
				"ConfirmationCapacity!", "statementId", "String!", "statementVersion", "Int!", "confirmedAt", "DateTime!"),
				fieldsOf(shared, "VersionConfirmation"));
		assertEquals(Map.of("inputsFingerprint", "String!", "builtAt", "DateTime", "closure", "[ID!]!", "requestedBy",
				"ID", "requestedByName", "String"), fieldsOf(shared, "VersionBuild"));
		assertEquals(Map.of("added", "Int!", "removed", "Int!", "changed", "Int!", "supportChanged", "Int!",
				"findingsChanged", "Int!", "valuesChanged", "Int"), fieldsOf(shared, "DiffSummary"));
		assertEquals(Map.of("kind", "SubmissionActKind!", "actedAt", "DateTime", "actorName", "String"),
				fieldsOf(shared, "SubmissionActRef"));
		assertEquals("SubmissionActResult!", fieldsOf(user, "Mutation").get("finalizeDraft"));
		for (var def : programmatic.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && Set.of("Query", "Mutation").contains(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					assertFalse("finalizeDraft".equals(f.getName()), "finalizeDraft on the key schema");
				}
			}
		}
	}

	/**
	 * FDAW-10 row 13 (REQ-199): the four verbs on the user schema only, with the argument types of 3.2; the records'
	 * fields and enums of 3.1 on the shared schema; {@code SubmissionReplacedBy} with exactly its two fields (security
	 * F-16); and the descriptions 3.1 rewrites, compared whole.
	 */
	@Test
	void theActsOnASentVersionAreOnTheUserSchemaOnlyAndTheRecordsCarryTheirFields() {
		Document shared = parse(readResource("/schema/schema.graphqls"), "schema.graphqls");
		Document user = parse(readResource("/schema/user.graphqls"), "user.graphqls");
		Document programmatic = parse(readResource("/schema/programmatic.graphqls"), "programmatic.graphqls");
		Map<String, String> userMutation = fieldsOf(user, "Mutation");
		Map<String, Map<String, String>> verbs = Map.of(
				"recordSubmissionSent", Map.of("submission", "ID!", "version", "Int!", "sentDate", "String!",
						"submissionType", "FdaSubmissionType!", "fdaNumber", "String"),
				"addFdaNumber", Map.of("submission", "ID!", "fdaNumber", "String!", "reason", "String"),
				"addTimelineEntry", Map.of("submission", "ID!", "entryKind", "TimelineEntryKind!", "entryDate", "String!",
						"decision", "FdaDecision", "note", "String"),
				"withdrawSubmission", Map.of("submission", "ID!", "withdrawnDate", "String!", "reason", "String!"));
		for (Map.Entry<String, Map<String, String>> v : verbs.entrySet()) {
			assertEquals("SubmissionActResult!", userMutation.get(v.getKey()), v.getKey());
			assertEquals(v.getValue(), argumentsOf(user, "Mutation", v.getKey()), v.getKey());
		}
		for (var def : programmatic.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && ROOTS.contains(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					assertFalse(verbs.containsKey(f.getName()), f.getName() + " on the key schema");
				}
			}
		}
		for (var def : shared.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && ROOTS.contains(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					assertFalse(verbs.containsKey(f.getName()), f.getName() + " on the shared schema");
				}
			}
		}
		Map<String, String> act = fieldsOf(shared, "SubmissionAct");
		assertEquals(Map.of("declaredDate", "String", "submissionType", "FdaSubmissionType", "fdaNumber", "String",
				"previousFdaNumber", "String", "entryKind", "TimelineEntryKind", "decision", "FdaDecision", "byVersion",
				"Int", "replacedBy", "SubmissionReplacedBy"), subset(act, "declaredDate", "submissionType", "fdaNumber",
						"previousFdaNumber", "entryKind", "decision", "byVersion", "replacedBy"));
		assertEquals(Map.of("version", "Int!", "state", "SubmissionState!", "byVersion", "Int", "sentDate", "String",
				"withdrawnDate", "String", "replacedBy", "SubmissionReplacedBy"),
				fieldsOf(shared, "SubmissionVersionState"));
		assertEquals("String", fieldsOf(shared, "Submission").get("fdaNumber"));
		assertEquals("FdaSubmissionType", fieldsOf(shared, "Submission").get("fdaSubmissionType"));
		assertEquals(Map.of("releaseVersion", "String", "version", "Int!"), fieldsOf(shared, "SubmissionReplacedBy"));
		for (Document doc : List.of(user, programmatic)) {
			for (var def : doc.getDefinitions()) {
				assertFalse(def instanceof TypeDefinition<?> t && "SubmissionReplacedBy".equals(t.getName()),
						"SubmissionReplacedBy is defined once, on the shared schema both endpoints serve");
			}
		}
		assertEquals(List.of("K510_TRADITIONAL", "K510_SPECIAL", "K510_ABBREVIATED", "DE_NOVO", "PMA", "PMA_SUPPLEMENT",
				"PDP", "HDE", "PRE_SUBMISSION"), enumValues(shared, "FdaSubmissionType"));
		assertEquals(List.of("AI_REQUEST_RECEIVED", "RESPONSE_SENT", "DECISION"), enumValues(shared, "TimelineEntryKind"));
		assertEquals(List.of("CLEARED", "NOT_CLEARED"), enumValues(shared, "FdaDecision"));
		List<String> refusals = enumValues(shared, "SubmissionRefusal");
		// FDAW-164 appends FDA_PREMARKET_OFF after FDAW-10's five
		assertEquals(List.of("NOT_SENT", "FDA_NUMBER_INVALID", "DATE_INVALID", "DECISION_INVALID", "ORGANIZATION_ARCHIVED",
				"FDA_PREMARKET_OFF"), refusals.subList(refusals.size() - 6, refusals.size()), "appended in this order");
		// F-3 and F-11: the descriptions this child makes true
		assertEquals("The last act a person took on this head: FINALIZE, CANCEL, RECORD_SENT, FDA_NUMBER_ADDED, "
				+ "TIMELINE_ENTRY or WITHDRAW, with the actor's name; a SYSTEM act (AMENDED, SUPERSEDED) does not move it; "
				+ "null on a head stored before Finalize existed.", fieldDescription(shared, "Submission", "lastAct"));
		assertEquals("Legacy, read-only: the withdrawal of a head from before the FINAL/CANCELLED migration; written by "
				+ "no act. A withdrawal at FDA is on the version's SubmissionVersionState.withdrawnDate.",
				fieldDescription(shared, "Submission", "withdrawnDate"));
		assertEquals("Legacy, read-only: the user in withdrawnBy, resolved as createdByName is; null for a withdrawal "
				+ "at FDA, whose person is the actor of the WITHDRAW act.",
				fieldDescription(shared, "Submission", "withdrawnByName"));
		assertEquals("What a submission act did: the head as the act left it (null while a draft has no version yet), "
				+ "the version it wrote (Finalize only; null for every other act), the act row and the draft as "
				+ "committed. A refusal is an error, never data.", typeDescription(shared, "SubmissionActResult"));
		assertEquals("One version's state. byVersion is the later version of the same head that amended or "
				+ "superseded it; replacedBy is the version of another head whose send superseded it, and byVersion is "
				+ "then null; sentDate and withdrawnDate are the days declared when the version was recorded as sent "
				+ "and withdrawn at FDA. Each is null otherwise.", typeDescription(shared, "SubmissionVersionState"));
		assertEquals("The release version label and the version of another head of the same component whose send "
				+ "superseded this version, as snapshotted at the act.", typeDescription(shared, "SubmissionReplacedBy"));
	}

	private static Map<String, String> subset(Map<String, String> fields, String... names) {
		Map<String, String> out = new LinkedHashMap<>();
		for (String n : names) out.put(n, fields.get(n));
		return out;
	}

	/** A field's arguments as written: name to type. */
	private static Map<String, String> argumentsOf(Document doc, String type, String field) {
		for (var def : doc.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && type.equals(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					if (!field.equals(f.getName())) continue;
					Map<String, String> out = new LinkedHashMap<>();
					for (var a : f.getInputValueDefinitions()) out.put(a.getName(), typeText(a.getType()));
					return out;
				}
			}
		}
		return fail(type + "." + field + " is not defined");
	}

	private static List<String> enumValues(Document doc, String type) {
		for (var def : doc.getDefinitions()) {
			if (def instanceof EnumTypeDefinition e && type.equals(e.getName())) {
				return e.getEnumValueDefinitions().stream().map(v -> v.getName()).toList();
			}
		}
		return fail(type + " is not defined");
	}

	private static String fieldDescription(Document doc, String type, String field) {
		for (var def : doc.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && type.equals(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) {
					if (field.equals(f.getName())) return null == f.getDescription() ? null : f.getDescription().getContent();
				}
			}
		}
		return fail(type + "." + field + " is not defined");
	}

	private static String typeDescription(Document doc, String type) {
		for (var def : doc.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && type.equals(o.getName())) {
				return null == o.getDescription() ? null : o.getDescription().getContent();
			}
		}
		return fail(type + " is not defined");
	}

	/** A type's fields as written: name to type. */
	private static Map<String, String> fieldsOf(Document doc, String type) {
		for (var def : doc.getDefinitions()) {
			if (def instanceof ObjectTypeDefinition o && type.equals(o.getName())) {
				Map<String, String> out = new LinkedHashMap<>();
				for (FieldDefinition f : o.getFieldDefinitions()) out.put(f.getName(), typeText(f.getType()));
				return out;
			}
		}
		return fail(type + " is not defined");
	}

	private static String typeText(Type<?> t) {
		if (t instanceof NonNullType n) return typeText(n.getType()) + "!";
		if (t instanceof ListType l) return "[" + typeText(l.getType()) + "]";
		return ((TypeName) t).getName();
	}

	/**
	 * Types reachable from nothing BEFORE this check existed. Listed rather than deleted: each
	 * is unqueryable today whether it is in the schema or not, so removing them is a separate,
	 * unrelated change. Nothing may be added here to make a new failure go away -- a newly
	 * unreachable type is a missing field, which is the defect this test exists to name.
	 */
	private static final Set<String> KNOWN_DEAD = Set.of(
			"ApprovalEntryState", "ExternalBom", "ExternalBomInput",
			"ReleaseSbomExportInput", "ReleaseStatus");

	private static final Set<String> ROOTS = Set.of("Query", "Mutation", "Subscription");

	private static final List<String> SCHEMA_FILES =
			List.of("schema.graphqls", "user.graphqls", "programmatic.graphqls");

	/** Every TypeName anywhere under this node: field types, argument types, union members, implements. */
	private static void collectTypeNames(Node<?> root, Set<String> into) {
		Deque<Node<?>> stack = new ArrayDeque<>();
		stack.push(root);
		while (!stack.isEmpty()) {
			Node<?> n = stack.pop();
			if (n instanceof TypeName tn) into.add(tn.getName());
			for (Node<?> child : n.getChildren()) stack.push(child);
		}
	}

	private static Document parse(String sdl, String name) {
		ParserOptions options = ParserOptions.newParserOptions()
				.maxTokens(MAX_TOKENS)
				.maxCharacters(Integer.MAX_VALUE)
				.build();
		try {
			return new Parser().parseDocument(ParserEnvironment.newParserEnvironment()
					.document(sdl).parserOptions(options).build());
		} catch (Exception e) {
			throw new IllegalStateException(name + " is not valid GraphQL: " + e.getMessage(), e);
		}
	}

	private static String readResource(String path) {
		try (InputStream in = SchemaParsesTest.class.getResourceAsStream(path)) {
			if (in == null) throw new IllegalStateException(path + " not on test classpath");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * Every type a field refers to is defined somewhere in the three files.
	 *
	 * <p>The reachability check above looks the other way -- a type nothing points at -- and a
	 * syntax check sees neither. A field whose type does not exist parses cleanly and then fails
	 * the Spring context at startup, twelve minutes into a suite, reported as
	 * "ApplicationContext failure threshold exceeded" with no mention of the schema. This is the
	 * same defect the file-level parse test exists to name, one level up.
	 *
	 * <p>It caught {@code questionStack: [AgentQuestionFrame]} pointing at a type a silent
	 * find-and-replace had failed to insert.
	 */
	@Test
	void everyReferencedTypeIsDefined() {
		Set<String> defined = new TreeSet<>(BUILT_IN_SCALARS);
		Set<String> referenced = new LinkedHashSet<>();
		for (String file : SCHEMA_FILES) {
			Document doc = parse(readResource("/schema/" + file), file);
			for (var def : doc.getDefinitions()) {
				if (def instanceof TypeDefinition<?> td) defined.add(td.getName());
				collectTypeNames(def, referenced);
			}
		}
		Set<String> undefined = new TreeSet<>(referenced);
		undefined.removeAll(defined);
		if (!undefined.isEmpty()) {
			fail("Field(s) refer to type(s) nothing defines: " + undefined
					+ "\n\nThis parses and then fails the Spring context at startup, where the"
					+ " message names neither the type nor the schema.");
		}
	}

	/** Defined by the GraphQL spec rather than by these files. */
	private static final Set<String> BUILT_IN_SCALARS =
			Set.of("String", "Int", "Float", "Boolean", "ID");
}
