/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import graphql.language.Definition;
import graphql.language.Document;
import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.InterfaceTypeDefinition;
import graphql.language.ListType;
import graphql.language.NonNullType;
import graphql.language.ObjectTypeDefinition;
import graphql.language.Type;
import graphql.language.TypeDefinition;
import graphql.language.TypeName;

/**
 * FDAW-356: an instant on the wire is {@code DateTime}. Every field, input field and field argument of the three schema
 * files that is named like a timestamp and typed {@code String} must be in the frozen list below, with the reason it is
 * not a {@code DateTime}; a listed key that no longer exists, or is no longer a {@code String}, must leave the list.
 * Plain JUnit, no Spring context.
 */
class GraphQlTimestampTypesTest {

	private static final List<String> FILES = List.of("schema/schema.graphqls", "schema/user.graphqls",
			"schema/programmatic.graphqls");

	private static final Pattern TIMESTAMP_NAME = Pattern.compile(".*(At|Date|Time|Timestamp)|at|date|since|until");

	private enum Reason {
		/** A day, not an instant. */
		CALENDAR_DAY,
		/** Sent back unchanged and compared exactly; DateTime keeps milliseconds only. */
		ROUND_TRIP_TOKEN,
		/** Text a person reads, not ISO-8601. */
		DISPLAY_TEXT,
		/** A position the server handed out. */
		CURSOR,
		/** A record that is both the GraphQL answer and a downloadable JSON file; the types arrive with main (#1433). */
		REPORT_JSON,
		/** Older than this rule (or the twin of a field that is); retype it in a task of its own. */
		OLDER_THAN_FDAW_356
	}

	private static final Map<String, Reason> ALLOWED = allowed();

	private static Map<String, Reason> allowed() {
		Map<String, Reason> m = new LinkedHashMap<>();
		allow(m, Reason.ROUND_TRIP_TOKEN, "OrgAssessmentConfirmationInput.entryAt", "OrgAssessmentToConfirm.entryAt");
		allow(m, Reason.DISPLAY_TEXT, "OrgAssessmentToConfirm.assessedAt");
		allow(m, Reason.CURSOR, "AgentSessionInboxInput.since");
		allow(m, Reason.CALENDAR_DAY, "Mutation.addTimelineEntry(entryDate)", "Mutation.computeAnalyticsMetricsForDate(date)",
				"Mutation.recordSubmissionSent(sentDate)", "Mutation.updateVulnAnalysisAwareness(date)",
				"Mutation.withdrawSubmission(withdrawnDate)", "Query.findingsPerDay(date)",
				"Query.findingsPerDayByPerspective(date)", "Query.findingsPerDayForBranch(date)",
				"Query.findingsPerDayForComponent(date)");
		allow(m, Reason.REPORT_JSON, "SafetyImpactBaselineRelease.createdAt", "SafetyImpactDecision.awarenessAt",
				"SafetyImpactDecision.concludedAt", "SafetyImpactManufacturerClass.declaredAt",
				"SafetyImpactReleaseRef.createdAt", "SafetyImpactReport.generatedAt");
		allow(m, Reason.OLDER_THAN_FDAW_356, "DeclaredSafetyClass.declaredAt", "DeviceSupportWindow.assessedAt",
				"DeviceSupportWindowInput.assessedAt", "ExternalBom.date", "ExternalBomInput.date",
				"HardwareMetadata.manufactureDate", "HardwareMetadataInput.manufactureDate",
				"JustifiedUnknown.assertedAt", "KevSourceAssertion.dueDate", "KevSourceAssertion.revokedDate",
				"ModelFacts.deprecatedAt", "ModelFacts.releaseDate", "Mutation.bulkSetSbomComponentSupport(assessedAt)",
				"Mutation.bulkSetSbomComponentSupport(endOfGuaranteedSupportDate)",
				"Mutation.bulkSetSbomComponentSupport(endOfLifeDate)",
				"Mutation.bulkSetSbomComponentSupport(endOfSupportDate)",
				"Mutation.bulkSetSbomComponentSupportBySelector(assessedAt)",
				"Mutation.bulkSetSbomComponentSupportBySelector(endOfGuaranteedSupportDate)",
				"Mutation.bulkSetSbomComponentSupportBySelector(endOfLifeDate)",
				"Mutation.bulkSetSbomComponentSupportBySelector(endOfSupportDate)",
				"Mutation.setSbomComponentSupport(assessedAt)",
				"Mutation.setSbomComponentSupport(endOfGuaranteedSupportDate)",
				"Mutation.setSbomComponentSupport(endOfLifeDate)", "Mutation.setSbomComponentSupport(endOfSupportDate)",
				"Mutation.setVendoredComponentSupport(assessedAt)",
				"Mutation.setVendoredComponentSupport(endOfGuaranteedSupportDate)",
				"Mutation.setVendoredComponentSupport(endOfLifeDate)",
				"Mutation.setVendoredComponentSupport(endOfSupportDate)", "NotificationChannelGroupResult.createdDate",
				"NotificationChannelGroupResult.lastUpdatedDate", "NotificationDeliveryResult.createdDate",
				"NotificationDeliveryResult.nextAttemptAt", "NotificationDeliveryResult.sentAt",
				"NotificationInboxItem.createdDate", "NotificationInboxItem.nextAttemptAt",
				"NotificationInboxItem.readAt", "NotificationInboxItem.sentAt",
				"NotificationOutboxEventResult.occurredAt", "ReleaseSbomHashJustification.assertedAt",
				"SafetyContextEntry.acceptedAt", "SafetyContextEntry.actedAt",
				"SafetyContextReleaseView.releaseCreatedAt", "SbomComponent.assessedAt",
				"SbomComponent.endOfGuaranteedSupportDate", "SbomComponent.endOfLifeDate",
				"SbomComponent.endOfSupportDate", "SbomComponentOverlay.assertedAt", "SbomOverlayRule.lastUpdatedDate",
				"ShipProductInput.expiryDate", "ShipProductInput.manufactureDate", "ShipProductInput.shipDate",
				"ShippedProduct.expiryDate", "ShippedProduct.manufactureDate", "ShippedProduct.shipDate",
				"SubmissionAct.declaredDate", "SubmissionVersionState.sentDate", "SubmissionVersionState.withdrawnDate",
				"SupportBulkAct.assertedDate", "SupportGapBulkActRef.assertedDate", "SupportMilestone.date",
				"TrackingInput.dispositionDate", "TrackingInput.receivedDate", "TrackingRecord.dispositionDate",
				"TrackingRecord.receivedDate", "VegaDateValue.date");
		return Collections.unmodifiableMap(m);
	}

	private static void allow(Map<String, Reason> m, Reason reason, String... keys) {
		for (String key : keys) {
			if (null != m.put(key, reason)) throw new IllegalStateException("listed twice: " + key);
		}
	}

	private static Document parse(String file) throws Exception {
		try (InputStream in = GraphQlTimestampTypesTest.class.getClassLoader().getResourceAsStream(file)) {
			assertNotNull(in, file + " is not on the classpath");
			return ProgrammaticSchemaRegistry.parseSdl(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static List<Document> schemas() throws Exception {
		List<Document> docs = new ArrayList<>();
		for (String file : FILES) docs.add(parse(file));
		return docs;
	}

	/** The named type under any list and non-null wrappers. */
	private static String named(Type<?> type) {
		Type<?> t = type;
		while (!(t instanceof TypeName)) {
			t = t instanceof NonNullType n ? n.getType() : ((ListType) t).getType();
		}
		return ((TypeName) t).getName();
	}

	private static boolean isStringTimestamp(String name, Type<?> type) {
		return TIMESTAMP_NAME.matcher(name).matches() && "String".equals(named(type));
	}

	/** {@code Type.field} and {@code Type.field(arg)} of every String named like a timestamp, extensions included. */
	private static Set<String> stringTimestamps(Document doc) {
		Set<String> out = new TreeSet<>();
		for (Definition<?> d : doc.getDefinitions()) {
			// an extension definition is a subclass of its type's definition
			if (d instanceof InputObjectTypeDefinition input) {
				for (InputValueDefinition f : input.getInputValueDefinitions()) {
					if (isStringTimestamp(f.getName(), f.getType())) out.add(input.getName() + "." + f.getName());
				}
				continue;
			}
			List<FieldDefinition> fields = d instanceof ObjectTypeDefinition o ? o.getFieldDefinitions()
					: d instanceof InterfaceTypeDefinition i ? i.getFieldDefinitions() : List.of();
			for (FieldDefinition f : fields) {
				String key = ((TypeDefinition<?>) d).getName() + "." + f.getName();
				if (isStringTimestamp(f.getName(), f.getType())) out.add(key);
				for (InputValueDefinition a : f.getInputValueDefinitions()) {
					if (isStringTimestamp(a.getName(), a.getType())) out.add(key + "(" + a.getName() + ")");
				}
			}
		}
		return out;
	}

	private static Set<String> stringTimestamps() throws Exception {
		Set<String> out = new TreeSet<>();
		for (Document doc : schemas()) out.addAll(stringTimestamps(doc));
		return out;
	}

	// (i)

	@Test
	void noUnlistedTimestampIsAString() throws Exception {
		Set<String> unlisted = stringTimestamps();
		assertTrue(unlisted.size() > 50, "the walk found only " + unlisted);
		unlisted.removeAll(ALLOWED.keySet());
		assertEquals(Set.of(), unlisted, "String timestamps that are not listed: a new instant on the wire is DateTime"
				+ " (OffsetDateTime in Java); add an entry here only with a reason");
	}

	// (ii)

	@Test
	void noListedKeyIsStale() throws Exception {
		Set<String> found = stringTimestamps();
		Set<String> types = new TreeSet<>();
		for (Document doc : schemas()) {
			for (Definition<?> d : doc.getDefinitions()) {
				if (d instanceof TypeDefinition<?> t) types.add(t.getName());
			}
		}
		Set<String> stale = new TreeSet<>();
		ALLOWED.forEach((key, reason) -> {
			if (found.contains(key)) return;
			// the report types reach this branch with main; once a type is here its entries are checked like any other
			if (Reason.REPORT_JSON == reason && !types.contains(key.substring(0, key.indexOf('.')))) return;
			stale.add(key);
		});
		assertEquals(Set.of(), stale, "listed, but the field is gone or no longer a String: remove the entry");
	}

	// (iii)

	@Test
	void theWalkCatchesAFieldAndAnArgument() {
		assertEquals(Set.of("X.fooAt", "X.bar(sinceDate)"), stringTimestamps(ProgrammaticSchemaRegistry.parseSdl(
				"type X { fooAt: String bar(sinceDate: String): Int }")));
		assertEquals(Set.of(), stringTimestamps(ProgrammaticSchemaRegistry.parseSdl(
				"type X { fooAt: DateTime format: String }")));
	}

	@Test
	void theWalkReadsExtensionsInterfacesInputsAndWrappedTypes() {
		assertEquals(Set.of("Query.q(until)", "I.at", "In.dueDate", "In.since"),
				stringTimestamps(ProgrammaticSchemaRegistry.parseSdl("extend type Query { q(until: String!): Int }"
						+ " interface I { at: String! } input In { dueDate: [String!]! }"
						+ " extend input In { since: String }")));
	}

	// (iv)

	private static Type<?> typeOf(Document doc, String type, String field) {
		for (Definition<?> d : doc.getDefinitions()) {
			if (d instanceof ObjectTypeDefinition o && type.equals(o.getName())) {
				for (FieldDefinition f : o.getFieldDefinitions()) if (field.equals(f.getName())) return f.getType();
			}
			if (d instanceof InputObjectTypeDefinition i && type.equals(i.getName())) {
				for (InputValueDefinition f : i.getInputValueDefinitions()) {
					if (field.equals(f.getName())) return f.getType();
				}
			}
		}
		throw new AssertionError("no " + type + "." + field + " in user.graphqls");
	}

	private static void assertType(Document doc, String key, String name, boolean nonNull) {
		String[] k = key.split("\\.");
		Type<?> t = typeOf(doc, k[0], k[1]);
		if (nonNull) t = assertInstanceOf(NonNullType.class, t, key + " is nullable").getType();
		assertEquals(name, assertInstanceOf(TypeName.class, t, key).getName(), key);
	}

	@Test
	void theFdaInstantsAreDateTimeAndTheFourKeptFieldsAreStrings() throws Exception {
		Document user = parse("schema/user.graphqls");
		for (String key : List.of("AwarenessRecord.at", "ConclusionRecord.concludedAt")) {
			assertType(user, key, "DateTime", true);
		}
		for (String key : List.of("AnalysisHistoryWebDto.concludedAt", "AnalysisHistoryWebDto.awarenessAt",
				"CorrectionReferenceRecord.setAt", "AwarenessRecord.firstSeenAt", "UncontrolledRisk.awarenessAt",
				"RegistryHashLookup.fetchedAt")) {
			assertType(user, key, "DateTime", false);
		}
		for (String key : List.of("OrgAssessmentToConfirm.entryAt", "OrgAssessmentConfirmationInput.entryAt",
				"OrgAssessmentToConfirm.assessedAt")) {
			assertType(user, key, "String", true);
		}
		assertType(user, "SupportGapBulkActRef.assertedDate", "String", false);
	}
}
