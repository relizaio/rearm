/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelKey;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;

/**
 * i12 (SAFE-4 architecture 3.10.4, REQ-419): the import's statements are the statements of
 * {@link SafetyContextDocumentStatements#walk}. Every fixture document of the existing import tests,
 * plus a conflicting asset whose purl is not in the inventory, is imported on a fresh org and
 * release with AUTO_ACCEPT and with STAGE: the (level key, assertion hash) set of the proposals
 * written equals the walk's statements over the same bytes (one target), and the summary counters
 * and ordered messages equal what the existing tests assert. Split from
 * {@code SafetyContextImportIntegrationTest} by topic (board rule: integration classes over 500 lines).
 */
class SafetyContextImportExtractionIntegrationTest extends SafetyContextImportTestBase {

	private static final String UNKNOWN = "pkg:npm/unknown@1.0.0";

	/**
	 * The summary of a fresh AUTO_ACCEPT import, copied from the existing tests' asserts (the
	 * counters they leave out are the values the summary invariant then forces). STAGE stages
	 * what AUTO_ACCEPT accepts: created + autoAccepted proposals, the rest unchanged.
	 */
	private record Expected(int created, int autoAccepted, int unmatched, int errored, int total, List<String> messages) {
		Expected forMode(ImportMode mode) {
			return mode == ImportMode.STAGE ? new Expected(created + autoAccepted, 0, unmatched, errored, total, messages) : this;
		}
	}

	/** A fixture document; {@code expected} null when no existing test asserts a fresh import of it. */
	private record Fixture(String name, String json, Expected expected, boolean reconcilePending) {}

	private static Expected accepted(int n) {
		return new Expected(0, n, 0, 0, n, List.of());
	}

	private static Expected refusedWith(String message) {
		return new Expected(0, 0, 0, 1, 1, List.of(message));
	}

	private static List<Fixture> fixtures() {
		List<Fixture> f = new ArrayList<>();
		// SafetyContextImportIntegrationTest
		f.add(new Fixture("twoAssets class-c", twoAssets("class-c"), accepted(2), false));
		f.add(new Fixture("twoAssets class-b", twoAssets("class-b"), accepted(2), false));
		f.add(new Fixture("twoAssets class-c-ish", twoAssets("class-c-ish"), null, false));
		f.add(new Fixture("different assets on one component", doc(List.of(
			new Asset("asset-high", "comp-pump", PUMP, "IEC-62304", "C"),
			new Asset("asset-low", "comp-pump", PUMP, "IEC-62304", "A"))), accepted(2), false));
		f.add(new Fixture("different assets reversed", doc(List.of(
			new Asset("asset-low", "comp-pump", PUMP, "IEC-62304", "A"),
			new Asset("asset-high", "comp-pump", PUMP, "IEC-62304", "C"))), accepted(2), false));
		f.add(new Fixture("unmatched", doc(List.of(new Asset("asset-x", "comp-x", UNKNOWN, "IEC-62304", "C"))),
			new Expected(1, 0, 1, 0, 1, List.of()), false));
		f.add(new Fixture("same scheme twice in one asset", """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-pump","type":"firmware","name":"p","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[{"refId":"a","name":"a",
			 "componentRef":"comp-pump","classification":{"safetyIntegrityLevels":[
			 {"scheme":"IEC-62304","level":"C"},{"scheme":"IEC-62304","level":"A"}]}}]}]}""".formatted(PUMP),
			new Expected(1, 0, 0, 0, 1, List.of()), false));
		f.add(new Fixture("custom scheme and missing component", doc(List.of(
			new Asset("asset-tier", "comp-tls", TLS, "custom:acme-hazard-tier", "tier-2"),
			new Asset("asset-orphan", null, null, "IEC-62304", "C"))),
			new Expected(0, 1, 0, 1, 2,
				List.of("Asset asset-orphan does not reference exactly one component in the document; ignored")), false));
		f.add(new Fixture("EN-50128 SIL 4", doc(List.of(new Asset("asset-z", "comp-tls", TLS, "EN-50128", "SIL 4"))),
			accepted(1), false));
		f.add(new Fixture("too deep", "{\"a\":".repeat(70) + "1" + "}".repeat(70),
			refusedWith("SAFETY_CONTEXT document is not readable JSON or exceeds the import limits"), false));
		List<String> nine = new ArrayList<>();
		for (int i = 0; i < 9; i++) nine.add("{\"scheme\":\"IEC-62304\",\"level\":\"C\"}");
		f.add(new Fixture("too many levels", """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-pump","type":"firmware","name":"p","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[{"refId":"a","name":"a",
			 "componentRef":"comp-pump","classification":{"safetyIntegrityLevels":[%s]}}]}]}"""
			.formatted(PUMP, String.join(",", nine)),
			refusedWith("Asset a has more than 8 safety integrity levels"), false));
		f.add(new Fixture("empty document", doc(List.of()),
			new Expected(0, 0, 0, 0, 0, List.of("The document declares no safety integrity levels; nothing was imported")), false));
		f.add(new Fixture("concurrent backward", doc(List.of(new Asset("asset-tls", "comp-tls", TLS, "IEC-61508", "SIL 3"),
			new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", "class-c"))), accepted(2), false));
		f.add(new Fixture("oversized asset", doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", "C")))
			.replace("\"name\":\"asset-pump\"", "\"name\":\"" + "x".repeat(SafetyContextImportService.MAX_ASSET_JSON_CHARS) + "\""),
			refusedWith("Asset asset-pump is larger than 64 KB"), false));
		f.add(new Fixture("pending reconcile", doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", "C"),
			new Asset("asset-new", "comp-new", "pkg:npm/not-yet@1.0.0", "IEC-62304", "B"))),
			new Expected(2, 0, 0, 0, 2, List.of(waiting(2))), true));
		// SAFE-3 REQ-300 with i12: a conflicting asset while the reconcile is pending keeps its conflict rule and reason
		f.add(new Fixture("conflicting asset while pending", conflicting(PUMP),
			new Expected(1, 0, 0, 0, 1, List.of(waiting(1))), true));
		// SafetyContextDowngradeGateIntegrationTest, SafetyContextAuthorityDowngradeIntegrationTest,
		// SafetyContextHeadReadsIntegrationTest (on this release, PUMP_NEXT is not in the inventory)
		f.add(new Fixture("pump class-c", pump(PUMP, "class-c"), accepted(1), false));
		f.add(new Fixture("pump next class-b", pump(PUMP_NEXT, "class-b"), new Expected(1, 0, 1, 0, 1, List.of()), false));
		// i12's own: a conflicting asset (two levels, one scheme) whose purl is not in the inventory
		f.add(new Fixture("conflicting unmatched asset", conflictingUnmatched(), new Expected(1, 0, 1, 0, 1, List.of()), false));
		return f;
	}

	/** SAFE-3 REQ-313: the summary message for levels waiting on the release's SBOM reconcile. */
	private static String waiting(int n) {
		return n + " levels are waiting for the release's SBOM to finish processing; "
			+ "they are re-checked automatically when it completes";
	}

	private static String conflictingUnmatched() {
		return conflicting(UNKNOWN);
	}

	private static String conflicting(String purl) {
		return """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-x","type":"firmware","name":"x","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[{"refId":"asset-x","name":"x",
			 "componentRef":"comp-x","classification":{"safetyIntegrityLevels":[
			 {"scheme":"IEC-62304","level":"Class A"},{"scheme":"IEC-62304","level":"Class C"}]}}]}]}""".formatted(purl);
	}

	static Stream<Arguments> runs() {
		return fixtures().stream().flatMap(f -> Stream.of(
			Arguments.of(f.name(), ImportMode.AUTO_ACCEPT, f), Arguments.of(f.name(), ImportMode.STAGE, f)));
	}

	/** The walk's statements over {@code bytes} as (level key, assertion hash); none when parse or walk refuses. */
	private static Set<Map.Entry<LevelKey, String>> walkStatements(byte[] bytes, int[] errorLevels, String[] refusal) {
		SafetyContextDocumentStatements.Parsed parsed = SafetyContextDocumentStatements.parse(bytes);
		if (parsed.refusal() != null) {
			refusal[0] = parsed.refusal();
			return Set.of();
		}
		SafetyContextDocumentStatements.Walk walk = SafetyContextDocumentStatements.walk(parsed.doc(), parsed.root());
		if (walk.refusal() != null) {
			refusal[0] = walk.refusal();
			return Set.of();
		}
		errorLevels[0] = walk.entries().stream().filter(SafetyContextDocumentStatements.Entry::isError)
			.mapToInt(SafetyContextDocumentStatements.Entry::levels).sum();
		return walk.entries().stream().filter(e -> !e.isError())
			.map(e -> Map.entry(e.levelKey(), e.proto().getSourceAssertionHash())).collect(Collectors.toSet());
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("runs")
	void importedStatementsAreTheWalksStatements(String name, ImportMode mode, Fixture fixture) throws Exception {
		if (fixture.reconcilePending()) {
			Map<UUID, String> purls = new LinkedHashMap<>();
			purls.put(pumpComponent, PUMP);
			when(sbomComponentService.resolveReleaseComponentPurls(release))
				.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, purls, Map.of(), true, 0));
		}
		byte[] bytes = fixture.json().getBytes(StandardCharsets.UTF_8);
		UUID artifact = UUID.randomUUID();
		ImportSummary s = handler.dispatch(artifact, ArtifactDto.builder().importMode(mode).build(), rd,
			origin(ArtifactBelongsTo.RELEASE), bytes, HOLDS_FAW, uploader);
		List<String> messages = s.getErrorMessages() == null ? List.of() : s.getErrorMessages();

		int[] errorLevels = {0};
		String[] refusal = {null};
		Set<Map.Entry<LevelKey, String>> expected = walkStatements(bytes, errorLevels, refusal);

		List<SafetyContextProposalData> written = service.listProposalsForArtifact(org, artifact, 100, 0);
		Set<Map.Entry<LevelKey, String>> actual = written.stream()
			.map(p -> Map.entry(p.levelKey(), p.getSourceAssertionHash())).collect(Collectors.toSet());
		assertEquals(expected, actual, "the proposals written are the walk's statements");
		assertEquals(expected.size(), written.size(), "one proposal per statement (one target)");

		// Fresh state: every statement is created, accepted or rejected, none unchanged.
		assertEquals(0, s.getStatementsUnchanged());
		assertEquals(0, s.getProposalsAutoRejected());
		assertEquals(expected.size(), s.getProposalsCreated() + s.getProposalsAutoAccepted());
		if (refusal[0] != null) {
			assertEquals(1, s.getStatementsErrored());
			assertEquals(1, s.getStatementsTotal());
			assertEquals(List.of(refusal[0]), messages, "the refusal is the parse's or the walk's");
		} else {
			assertEquals(errorLevels[0], s.getStatementsErrored(), "each walk error counts its levels once per target");
		}
		assertEquals(s.getStatementsTotal(), s.getProposalsCreated() + s.getProposalsAutoAccepted()
			+ s.getProposalsAutoRejected() + s.getStatementsUnchanged() + s.getStatementsErrored(), "summary invariant");

		if (fixture.expected() != null) {
			Expected e = fixture.expected().forMode(mode);
			assertEquals(e.created(), s.getProposalsCreated(), "proposalsCreated");
			assertEquals(e.autoAccepted(), s.getProposalsAutoAccepted(), "proposalsAutoAccepted");
			assertEquals(e.unmatched(), s.getStatementsUnmatched(), "statementsUnmatched");
			assertEquals(e.errored(), s.getStatementsErrored(), "statementsErrored");
			assertEquals(e.total(), s.getStatementsTotal(), "statementsTotal");
			assertEquals(e.messages(), messages, "errorMessages, in order");
		}

		for (SafetyContextProposalData p : written) {
			if (mode == ImportMode.STAGE) {
				assertEquals(ProposalStatus.PENDING, p.getStatus(), "STAGE writes no record");
			} else if (p.getStatus() == ProposalStatus.ACCEPTED) {
				SafetyContextRecordData record = service.getRecord(p.getAcceptedRecordUuid()).orElseThrow();
				assertEquals(RecordStatus.ACTIVE, record.getStatus());
				assertEquals(p.levelKey(), record.levelKey());
				assertEquals(p.getSourceAssertionHash(), record.getSourceAssertionHash());
			} else {
				assertEquals(ProposalStatus.PENDING, p.getStatus());
			}
		}

		if (fixture.name().equals("conflicting unmatched asset")) {
			assertEquals(1, written.size());
			SafetyContextProposalData p = written.get(0);
			assertEquals(GateRule.INTRA_ASSET_CONFLICT, p.getGateRule(), "the conflict rule stands over UNMATCHED");
			assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
			assertEquals("Class A | Class C", p.getLevelRaw());
			assertEquals(ProposalStatus.PENDING, p.getStatus());
		}
		if (fixture.name().equals("same scheme twice in one asset")) {
			SafetyContextProposalData p = written.get(0);
			assertEquals(GateRule.INTRA_ASSET_CONFLICT, p.getGateRule());
			assertEquals(MatchStatus.MATCHED, p.getMatchStatus());
			assertEquals("C | A", p.getLevelRaw());
			assertNull(p.getLevelRank());
		}
		if (fixture.name().equals("conflicting asset while pending")) {
			assertEquals(1, written.size());
			SafetyContextProposalData p = written.get(0);
			assertEquals(MatchStatus.SBOM_PENDING, p.getMatchStatus());
			assertEquals(GateRule.INTRA_ASSET_CONFLICT, p.getGateRule(), "the conflict rule stands over SBOM_PENDING");
			assertEquals(SafetyContextDocumentStatements.INTRA_ASSET_CONFLICT_REASON, p.getStatusReason(),
				"the conflict reason stands over the waiting reason");
			assertEquals(ProposalStatus.PENDING, p.getStatus());
		} else if (fixture.reconcilePending()) {
			// SAFE-3 REQ-300: while the reconcile is pending every level waits, found in the previous inventory or not.
			assertTrue(written.stream().allMatch(p -> p.getMatchStatus() == MatchStatus.SBOM_PENDING
				&& p.getGateRule() == GateRule.SBOM_PENDING
				&& SafetyContextImportService.SBOM_PENDING_REASON.equals(p.getStatusReason())), "every level waits on the reconcile");
		}
	}
}
