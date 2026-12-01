/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import graphql.ExecutionResult;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.SafetyContextEntryWebDto;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;
import io.reliza.model.dto.SafetyContextRedaction;
import io.reliza.ws.SafetyContextDataFetcher;

/**
 * Shared setup of the SAFE-8 decision context and source-release tests (architecture-5 section
 * 4.2, i8 to i15, i24, i25): levels of one package line (blueprint bp-1, asset "pump") staged by
 * real uploads with no Finding Analysis write, accepted through {@link SafetyContextService#accept},
 * and the GraphQL queries the dialog and the release tab make.
 */
abstract class SafetyContextDecisionContextTestBase extends SafetyContextReviewTestBase {

	static final String NOT_FOUND = "Safety context entry not found";

	/**
	 * i26 (SAFE-8 3.9 with SAFE-4 merged): the fields of the one-signal check, every SC7 source field
	 * (SAFE-8's sourceComponentName, rejectBatch and rejectKind among them) and sourceRedacted. A field
	 * selected twice in one query is merged by GraphQL.
	 */
	static final String SIGNAL = String.join(" ", SafetyContextRedaction.SOURCE_FIELDS) + " sourceRedacted";

	/** Every SafetyContextEntry field these tests assert on. */
	static final String ENTRY = "uuid kind org scope scopeUuid componentPurl schemeKey releaseUuid levelRaw levelNormalized "
		+ "levelRank recordStatus proposalStatus acceptedVia acceptedBy acceptedByName acceptedAt acceptComment "
		+ "sourceComponentName sourceReleaseVersion sourceReleaseState "
		+ SIGNAL;

	static final String CONTEXT = "query($u: ID!) { getSafetyContextDecisionContext(uuid: $u) { proposal { " + ENTRY
		+ " } levelChange comparedWith baselineDetail baselineToken baseline { " + ENTRY + " } } }";

	static final String ACCEPT = """
		mutation($u: ID!, $c: String, $t: String) {
		  acceptSafetyContextProposal(uuid: $u, comment: $c, expectedBaseline: $t) {
		    uuid proposalStatus levelChange comparedWith comparedRecordUuid } }""";

	@Autowired SafetyContextDataFetcher fetcher;
	@Autowired GetComponentService getComponentService;

	/** A staged proposal and the ACTIVE record its decision baseline is, in one world. */
	record Line(World world, ReleaseData proposalRelease, ReleaseData baselineRelease, SafetyContextRecordData baseline,
			SafetyContextProposalData proposal, UserData acceptor) {}

	/**
	 * i8's world: Class C at COMPONENT scope of K uploaded on R and accepted MANUAL by user A with
	 * comment "c"; then Class B at RELEASE scope of R, same package version, staged as DOWNGRADE.
	 */
	Line componentOverRelease() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		UserData a = reload(w.member());
		SafetyContextProposalData c = stage(w, r, AnalysisScope.COMPONENT, w.component, PUMP, "class-c");
		SafetyContextRecordData record = accepted(a, c.getUuid(), "c");
		SafetyContextProposalData p = stage(w, r, AnalysisScope.RELEASE, r.getUuid(), PUMP, "class-b");
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange(), "setup: staged as DOWNGRADE");
		return new Line(w, r, r, record, p, a);
	}

	/**
	 * i9's world (SAFE-2 REQ-210, next version): Class C at RELEASE scope of R1 on the pump 3.2.0,
	 * accepted; then Class B at RELEASE scope of R2 (same component and branch) on the pump 3.3.0.
	 */
	Line nextVersion() throws Exception {
		World w = new World();
		ReleaseData r1 = w.release("1.0.0", PUMP);
		ReleaseData r2 = w.release("1.0.1", PUMP_NEXT);
		UserData a = reload(w.member());
		SafetyContextProposalData c = stage(w, r1, AnalysisScope.RELEASE, r1.getUuid(), PUMP, "class-c");
		SafetyContextRecordData record = accepted(a, c.getUuid(), "c");
		SafetyContextProposalData p = stage(w, r2, AnalysisScope.RELEASE, r2.getUuid(), PUMP_NEXT, "class-b");
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange(), "setup: staged as DOWNGRADE");
		return new Line(w, r2, r1, record, p, a);
	}

	/**
	 * Uploads one level of the pump line on {@code on} at (scope, target) by a fresh uploader with no
	 * Finding Analysis write, so it stages; returns the one proposal it added.
	 */
	SafetyContextProposalData stage(World w, ReleaseData on, AnalysisScope scope, UUID target, String purl, String level)
			throws Exception {
		Set<UUID> before = new HashSet<>();
		for (SafetyContextProposalData d : proposalsOn(w.orgUuid, on.getUuid())) before.add(d.getUuid());
		ImportSummary s = w.upload(on, doc(List.of(asset("pump", purl, level))), ImportAuthority.NONE, uploader(),
			new MatchCandidate(scope, target));
		assertEquals(1, s.getProposalsCreated(), "setup: one level staged " + s);
		List<SafetyContextProposalData> added = proposalsOn(w.orgUuid, on.getUuid()).stream()
			.filter(d -> !before.contains(d.getUuid())).toList();
		assertEquals(1, added.size(), added.toString());
		SafetyContextProposalData p = added.get(0);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(scope, p.getScope());
		return p;
	}

	/** Accepts {@code proposal} by hand as {@code user}; returns the ACTIVE record it became. */
	SafetyContextRecordData accepted(UserData user, UUID proposal, String comment) throws RelizaException {
		SafetyContextProposalData d = service.accept(proposal, null, comment, WhoUpdated.getWhoUpdated(user));
		return service.getRecord(d.getAcceptedRecordUuid()).orElseThrow();
	}

	String componentName(UUID component) {
		return getComponentService.getComponentData(component).map(ComponentData::getName).orElseThrow();
	}

	ExecutionResult context(UserData user, UUID proposal) {
		return as(user, CONTEXT, Map.of("u", proposal.toString()));
	}

	/** The decision context of a successful call. */
	@SuppressWarnings("unchecked")
	static Map<String, Object> contextOf(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<String, Object> ctx = (Map<String, Object>) ((Map<String, Object>) r.getData())
			.get("getSafetyContextDecisionContext");
		assertTrue(ctx != null, "context returned");
		return ctx;
	}

	/**
	 * i26 (SAFE-8 3.9 item 2, SAFE-4 SC7): one signal. {@code sourceRedacted} is set, and
	 * {@code sourceReleaseState} is NOT_VISIBLE exactly when it is true; a redacted entry has every
	 * SC7 source field null (sourceComponentName, rejectBatch and rejectKind among them).
	 */
	static void assertOneSignal(Map<String, Object> entry, String what) {
		Object redacted = entry.get("sourceRedacted");
		assertNotNull(redacted, what + ": sourceRedacted is set on every entry");
		assertEquals(Boolean.TRUE.equals(redacted), SourceReleaseState.NOT_VISIBLE.name().equals(entry.get("sourceReleaseState")),
			what + ": NOT_VISIBLE exactly when sourceRedacted (" + entry + ")");
		if (Boolean.TRUE.equals(redacted)) {
			for (String f : SafetyContextRedaction.SOURCE_FIELDS) {
				assertTrue(entry.containsKey(f), what + ": the query selects " + f);
				assertNull(entry.get(f), what + ": " + f + " is withheld");
			}
		}
	}

	/** {@link #assertOneSignal(Map, String)} over the Java DTO a resolver returns. */
	static void assertOneSignal(SafetyContextEntryWebDto entry, String what) {
		assertNotNull(entry.getSourceRedacted(), what + ": sourceRedacted is set on every entry");
		assertEquals(entry.getSourceRedacted(), entry.getSourceReleaseState() == SourceReleaseState.NOT_VISIBLE,
			what + ": NOT_VISIBLE exactly when sourceRedacted");
		if (entry.getSourceRedacted()) {
			assertNull(entry.getSourceComponentName(), what + ": sourceComponentName");
			assertNull(entry.getRejectBatch(), what + ": rejectBatch");
			assertNull(entry.getRejectKind(), what + ": rejectKind");
			assertNull(entry.getReleaseUuid(), what + ": releaseUuid");
			assertNull(entry.getSourceReleaseVersion(), what + ": sourceReleaseVersion");
		}
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> baselineOf(Map<String, Object> ctx) {
		return (Map<String, Object>) ctx.get("baseline");
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> proposalOf(Map<String, Object> ctx) {
		return (Map<String, Object>) ctx.get("proposal");
	}

	/** The only error of a refused call, which returned no data for {@code field}. */
	@SuppressWarnings("unchecked")
	static String refusal(ExecutionResult r, String field) {
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		Map<String, Object> data = (Map<String, Object>) r.getData();
		assertNull(data == null ? null : data.get(field), "no data for " + field);
		return r.getErrors().get(0).getMessage();
	}

	/** acceptSafetyContextProposal as {@code user} with a comment and an expected baseline token (either may be null). */
	ExecutionResult acceptAs(UserData user, UUID proposal, String comment, String token) {
		Map<String, Object> vars = new HashMap<>();
		vars.put("u", proposal.toString());
		vars.put("c", comment);
		vars.put("t", token);
		return as(user, ACCEPT, vars);
	}

	/**
	 * Installs {@code user} as the signed-in caller on an empty SecurityContext, as {@link #as} does,
	 * for a direct call of a {@link SafetyContextDataFetcher} method.
	 */
	void signIn(UserData user) {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe8-safety-context").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
	}
}
