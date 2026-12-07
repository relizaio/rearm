/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;

/**
 * Shared fixture of the SAFE-68 rejected-level integration tests (architecture section 4, i1-i30):
 * the SAFE-54 assumption documents D0-D4 of the pump asset, uploads at any scope target with any
 * issuer override and import mode, the reviewer's rejection of the setup, and the "held" assert.
 */
abstract class SafetyContextRejectedLevelTestBase extends SafetyContextImportTestBase {

	protected static final String LEVEL = "class-c";
	protected static final String SCHEME = "IEC-62304";

	/** One upload: its summary and the artifact its rows came from. */
	protected record Upload(ImportSummary summary, UUID artifact) {}

	protected static String assumption(String text) {
		return "{\"refId\":\"as-1\",\"description\":\"" + text + "\",\"relatedAssets\":[\"asset-pump\"]}";
	}

	protected static List<Asset> pumpAsset(String level) {
		return List.of(new Asset("asset-pump", "comp-pump", PUMP, SCHEME, level));
	}

	/** D0: the pump document without assumptions. */
	protected static String d0() {
		return doc(pumpAsset(LEVEL));
	}

	/** D1: one assumption naming the pump asset. */
	protected static String d1() {
		return doc(pumpAsset(LEVEL), List.of(assumption("The pump controller runs on a dedicated core")));
	}

	/** D2: D1 with that assumption's description changed (an assumption-only change). */
	protected static String d2() {
		return d2(LEVEL);
	}

	/** D2 with another level text. */
	protected static String d2(String level) {
		return doc(pumpAsset(level), List.of(assumption("The pump controller runs on a shared core")));
	}

	/** D3: a third assumption text. */
	protected static String d3() {
		return doc(pumpAsset(LEVEL), List.of(assumption("The pump controller runs on a spare core")));
	}

	/** D4: a fourth assumption text. */
	protected static String d4() {
		return doc(pumpAsset(LEVEL), List.of(assumption("The pump controller runs on a watchdog core")));
	}

	/**
	 * Uploads {@code json} on {@code on} at {@code scope} (the release's own target of that scope), with
	 * a credential holding Finding Analysis write, as the upload paths dispatch it.
	 */
	protected Upload uploadIn(ReleaseData on, AnalysisScope scope, String json, ArtifactBelongsTo belongsTo,
			IssuerClass override, ImportMode mode, WhoUpdated wu) throws RelizaException {
		UUID target = switch (scope) {
			case RELEASE -> on.getUuid();
			case BRANCH -> on.getBranch();
			case COMPONENT -> on.getComponent();
			case ORG -> on.getOrg();
			default -> throw new IllegalArgumentException(scope.name());
		};
		when(scopeTargetResolver.targets(eq(on.getOrg()), eq(scope), any(), eq(on.getUuid())))
			.thenReturn(List.of(new MatchCandidate(scope, target)));
		ArtifactDto dto = ArtifactDto.builder().importScope(scope).importMode(mode).userIssuerClassOverride(override)
			.build();
		UUID artifact = UUID.randomUUID();
		ImportSummary s = handler.dispatch(artifact, dto, on, ImportOrigin.of(belongsTo, on, null, Set.of()),
			json.getBytes(StandardCharsets.UTF_8), HOLDS_FAW, wu);
		assertEquals(0, s.getStatementsErrored(), String.valueOf(s.getErrorMessages()));
		return new Upload(s, artifact);
	}

	/** A SELF upload (release binding) at COMPONENT scope on the default release, under {@code mode}. */
	protected Upload self(String json, ImportMode mode) throws RelizaException {
		return uploadIn(rd, AnalysisScope.COMPONENT, json, ArtifactBelongsTo.RELEASE, null, mode, uploader);
	}

	/** A SELF upload at COMPONENT scope that the trust rules would accept automatically. */
	protected Upload wouldAutoAccept(String json) throws RelizaException {
		return self(json, ImportMode.AUTO_ACCEPT);
	}

	/** {@link #wouldAutoAccept(String)} at {@code scope} on {@code on}. */
	protected Upload wouldAutoAcceptAt(ReleaseData on, AnalysisScope scope, String json) throws RelizaException {
		return uploadIn(on, scope, json, ArtifactBelongsTo.RELEASE, null, ImportMode.AUTO_ACCEPT, uploader);
	}

	/** The rows the upload stored. */
	protected List<SafetyContextProposalData> rowsOf(Upload u) {
		return service.listProposalsForArtifact(org, u.artifact(), 100, 0);
	}

	/** The one row of the upload for the pump purl. */
	protected SafetyContextProposalData pumpRowOf(Upload u) {
		List<SafetyContextProposalData> rows = rowsOf(u).stream().filter(p -> PUMP.equals(p.getComponentPurl())).toList();
		assertEquals(1, rows.size(), "one pump row");
		return rows.get(0);
	}

	/** A reviewer rejects the upload's one PENDING pump row; returns it. */
	protected SafetyContextProposalData rejectPumpRowOf(Upload u) throws RelizaException {
		SafetyContextProposalData p = pumpRowOf(u);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		return service.reject(p.getUuid(), "not this level", reviewer);
	}

	/** A reviewer accepts the upload's one PENDING pump row (a MANUAL record at its target); returns it. */
	protected SafetyContextProposalData acceptPumpRowOf(Upload u) throws RelizaException {
		SafetyContextProposalData p = pumpRowOf(u);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		SafetyContextProposalData accepted = service.accept(p.getUuid(), null, null, reviewer);
		assertNotNull(accepted.getAcceptedRecordUuid());
		return accepted;
	}

	/**
	 * A MANUAL acceptance of class-c at {@code scope} on {@code on}: a THIRD_PARTY upload of
	 * {@code json} stages it, and a reviewer accepts it.
	 */
	protected SafetyContextProposalData manualAcceptanceAt(ReleaseData on, AnalysisScope scope, String json)
			throws RelizaException {
		Upload u = uploadIn(on, scope, json, null, null, ImportMode.AUTO_ACCEPT, uploader);
		assertEquals(1, u.summary().getProposalsCreated(), "a THIRD_PARTY level stages");
		return acceptPumpRowOf(u);
	}

	/**
	 * The setup of every row: a SELF upload of D1 under mode STAGE at the default (Component) target,
	 * rejected by a reviewer.
	 */
	protected SafetyContextProposalData rejectionAtComponent() throws RelizaException {
		Upload staged = self(d1(), ImportMode.STAGE);
		assertEquals(1, staged.summary().getProposalsCreated());
		return rejectPumpRowOf(staged);
	}

	/** {@link #rejectionAtComponent()} uploaded at {@code scope} on {@code on}. */
	protected SafetyContextProposalData rejectionAt(ReleaseData on, AnalysisScope scope, String json)
			throws RelizaException {
		Upload staged = uploadIn(on, scope, json, ArtifactBelongsTo.RELEASE, null, ImportMode.STAGE, uploader);
		assertEquals(1, staged.summary().getProposalsCreated());
		return rejectPumpRowOf(staged);
	}

	/**
	 * Held: one level staged, none accepted; the PENDING pump row has gate rule PREVIOUSLY_REJECTED
	 * without USER_MODE_STAGE, and no ACTIVE record was written from it. Returns the row.
	 */
	protected SafetyContextProposalData assertHeld(Upload u) {
		assertEquals(1, u.summary().getProposalsCreated(), "staged");
		assertEquals(0, u.summary().getProposalsAutoAccepted(), "not accepted automatically");
		SafetyContextProposalData row = pumpRowOf(u);
		assertEquals(ProposalStatus.PENDING, row.getStatus());
		assertEquals(GateRule.PREVIOUSLY_REJECTED, row.getGateRule());
		assertFalse(row.getNotes() != null && row.getNotes().contains(Note.USER_MODE_STAGE), "no USER_MODE_STAGE");
		assertFalse(service.findActiveAtIdentity(row).map(r -> row.getUuid().equals(r.getProposalUuid())).orElse(false),
			"no ACTIVE record from the held row");
		return row;
	}

	/** Accepted automatically, one level. Returns the pump row. */
	protected SafetyContextProposalData assertAutoAccepted(Upload u) {
		assertEquals(1, u.summary().getProposalsAutoAccepted(), "accepted automatically");
		assertEquals(0, u.summary().getProposalsCreated(), "nothing staged");
		SafetyContextProposalData row = pumpRowOf(u);
		assertEquals(ProposalStatus.ACCEPTED, row.getStatus());
		return row;
	}
}
