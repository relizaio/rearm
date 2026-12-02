/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.AnalysisScope;
import io.reliza.model.Branch;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;

/**
 * SAFE-8 release summary and entry source fields (architecture-5 section 4.2, i24, i25): the
 * badge's counts behind the release tab's own read check, never refused; and the component name
 * and state of an entry's source release, shown only to a caller who may read that release.
 */
class SafetyContextReleaseSummaryIntegrationTest extends SafetyContextDecisionContextTestBase {

	private static final String SUMMARY = """
		query($o: ID!, $r: ID!) { getSafetyContextReleaseSummary(org: $o, release: $r) {
		  canRead pending pendingDowngrade pendingUncomparable pendingAwaitingSbom } }""";

	private static final String INBOX = """
		query($o: ID!) { getSafetyContextProposals(org: $o, status: PENDING) {
		  uuid sourceComponentName sourceReleaseVersion sourceReleaseState""" + " " + SIGNAL + " } }";

	private static final String RELEASE_VIEW = """
		query($o: ID!, $r: ID!) { getSafetyContextRecordsByRelease(org: $o, release: $r) {
		  uuid scope componentPurl releaseUuid sourceComponentName sourceReleaseState""" + " " + SIGNAL + " } }";

	/**
	 * i24 (REQ-810): five PENDING proposals uploaded on R (two DOWNGRADE, one UNCOMPARABLE, one
	 * SBOM_PENDING), one ACCEPTED and one REJECTED there, two PENDING on another release: a caller
	 * with read on R gets 5/2/1/1; a caller without read, an unknown release and another org's
	 * release get canRead false and null counts, with no error.
	 */
	@Test
	void i24Summary() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		ReleaseData other = w.release("1.0.1", PUMP);
		UUID rel = r.getUuid();
		stored(w, rel, LevelChange.DOWNGRADE, null, ProposalStatus.PENDING);
		stored(w, rel, LevelChange.DOWNGRADE, null, ProposalStatus.PENDING);
		stored(w, rel, LevelChange.UNCOMPARABLE, null, ProposalStatus.PENDING);
		stored(w, rel, LevelChange.NEW, MatchStatus.SBOM_PENDING, ProposalStatus.PENDING);
		stored(w, rel, LevelChange.NEW, MatchStatus.MATCHED, ProposalStatus.PENDING);
		stored(w, rel, LevelChange.DOWNGRADE, MatchStatus.SBOM_PENDING, ProposalStatus.ACCEPTED);
		stored(w, rel, LevelChange.UNCOMPARABLE, MatchStatus.SBOM_PENDING, ProposalStatus.REJECTED);
		stored(w, other.getUuid(), LevelChange.DOWNGRADE, MatchStatus.SBOM_PENDING, ProposalStatus.PENDING);
		stored(w, other.getUuid(), LevelChange.UNCOMPARABLE, null, ProposalStatus.PENDING);

		UserData reader = w.user(PermissionScope.RELEASE, rel, READ);
		Map<String, Object> s = summary(reader, w.orgUuid, rel);
		assertEquals(Boolean.TRUE, s.get("canRead"));
		assertEquals(List.of(5, 2, 1, 1), List.of(s.get("pending"), s.get("pendingDowngrade"),
			s.get("pendingUncomparable"), s.get("pendingAwaitingSbom")));

		assertHidden(summary(reload(w.member()), w.orgUuid, rel), "caller without read");
		UserData orgReader = w.user(PermissionScope.ORGANIZATION, w.orgUuid, READ);
		assertHidden(summary(orgReader, w.orgUuid, UUID.randomUUID()), "unknown release");
		World w2 = new World();
		ReleaseData foreign = w2.release("1.0.0", PUMP);
		w2.pending(AnalysisScope.RELEASE, foreign.getUuid(), foreign.getUuid());
		assertHidden(summary(orgReader, w.orgUuid, foreign.getUuid()), "another org's release");
	}

	/** A proposal uploaded on {@code release} with the stored levelChange, matchStatus and status. */
	private void stored(World w, UUID release, LevelChange change, MatchStatus match, ProposalStatus status) {
		SafetyContextProposalData d = w.pending(AnalysisScope.RELEASE, release, release);
		d.setLevelChange(change);
		d.setMatchStatus(match);
		d.setStatus(status);
		service.saveProposal(d, WU);
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> summary(UserData user, UUID org, UUID release) {
		ExecutionResult r = as(user, SUMMARY, Map.of("o", org.toString(), "r", release.toString()));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get("getSafetyContextReleaseSummary");
	}

	private static void assertHidden(Map<String, Object> s, String what) {
		assertEquals(Boolean.FALSE, s.get("canRead"), what);
		for (String count : Arrays.asList("pending", "pendingDowngrade", "pendingUncomparable", "pendingAwaitingSbom")) {
			assertNull(s.get(count), what + ": " + count);
		}
	}

	/**
	 * i25 (REQ-811, d15): the org inbox shows an org-wide reader the source component name and
	 * AVAILABLE, and ARCHIVED once the upload release is archived; the release view shows a caller
	 * with read on release R only an ORG-scope record uploaded on another component's release as
	 * NOT_VISIBLE with no component name. i26: with SAFE-4 merged that entry is redacted (no source
	 * release uuid), and every entry has NOT_VISIBLE exactly when sourceRedacted.
	 */
	@Test
	void i25EntrySourceFields() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		SafetyContextProposalData p = w.pending(AnalysisScope.RELEASE, r.getUuid(), r.getUuid());
		UserData orgReader = w.user(PermissionScope.ORGANIZATION, w.orgUuid, READ);

		Map<String, Object> row = inboxRow(orgReader, w.orgUuid, p.getUuid());
		assertEquals(componentName(w.component), row.get("sourceComponentName"));
		assertEquals(r.getVersion(), row.get("sourceReleaseVersion"));
		assertEquals(SourceReleaseState.AVAILABLE.name(), row.get("sourceReleaseState"));
		assertOneSignal(row, "i25 inbox, available");

		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{status}', '\"ARCHIVED\"') "
			+ "WHERE uuid = ?", r.getUuid());
		row = inboxRow(orgReader, w.orgUuid, p.getUuid());
		assertEquals(SourceReleaseState.ARCHIVED.name(), row.get("sourceReleaseState"));
		assertEquals(componentName(w.component), row.get("sourceComponentName"));
		assertOneSignal(row, "i25 inbox, archived");

		ReleaseData onK = w.release("1.0.1", PUMP);
		UUID k2 = w.component(w.orgUuid);
		Branch k2Main = w.mainOf(k2);
		ReleaseData onK2 = w.release(k2, k2Main, "2.0.0", PUMP);
		SafetyContextProposalData orgLevel = stage(w, onK2, AnalysisScope.ORG, w.orgUuid, PUMP, "class-c");
		SafetyContextRecordData record = accepted(w.orgWriter(), orgLevel.getUuid(), null);
		UserData releaseReader = w.user(PermissionScope.RELEASE, onK.getUuid(), READ);
		Map<String, Object> entry = byUuid(releaseView(releaseReader, w.orgUuid, onK.getUuid()), record.getUuid());
		assertEquals(AnalysisScope.ORG.name(), entry.get("scope"));
		// SC7 (SAFE-4) withholds the source release itself from a caller who may not read it.
		assertNull(entry.get("releaseUuid"));
		assertEquals(SourceReleaseState.NOT_VISIBLE.name(), entry.get("sourceReleaseState"));
		assertNull(entry.get("sourceComponentName"));
		assertEquals(Boolean.TRUE, entry.get("sourceRedacted"));
		for (Map<String, Object> e : releaseView(releaseReader, w.orgUuid, onK.getUuid())) {
			assertOneSignal(e, "i25 release view " + e.get("uuid"));
		}
	}

	private Map<String, Object> inboxRow(UserData user, UUID org, UUID proposal) {
		return byUuid(list(as(user, INBOX, Map.of("o", org.toString())), "getSafetyContextProposals"), proposal);
	}

	private List<Map<String, Object>> releaseView(UserData user, UUID org, UUID release) {
		return list(as(user, RELEASE_VIEW, Map.of("o", org.toString(), "r", release.toString())),
			"getSafetyContextRecordsByRelease");
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> list(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (List<Map<String, Object>>) ((Map<String, Object>) r.getData()).get(field);
	}

	private static Map<String, Object> byUuid(List<Map<String, Object>> rows, UUID uuid) {
		Map<String, Map<String, Object>> m = new HashMap<>();
		for (Map<String, Object> row : rows) m.put((String) row.get("uuid"), row);
		Map<String, Object> row = m.get(uuid.toString());
		assertTrue(row != null, "listed: " + uuid + " in " + rows);
		return row;
	}
}
