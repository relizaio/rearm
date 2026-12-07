/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-68 architecture section 4, k1-k3 (REQ-803, REQ-807): the SBOM recheck applies the
 * rejected-level hold to a row it would accept automatically, and its own import-mode rejection never
 * holds a level.
 */
class SafetyContextRejectedLevelRecheckIntegrationTest extends SafetyContextRecheckTestBase {

	static final WhoUpdated REVIEWER = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");

	/** {@code json} with a blueprint assumption of {@code text} naming the pump asset. */
	static String withAssumption(String json, String text) {
		int end = json.lastIndexOf("]}]}");
		return json.substring(0, end) + "],\"assumptions\":[{\"refId\":\"as-1\",\"description\":\"" + text
			+ "\",\"relatedAssets\":[\"asset-pump\"]}]}]}" + json.substring(end + 4);
	}

	/** D1 or D2 of the pump at class-c: the assumption text {@code text}. */
	static String pumpDoc(String text) {
		return withAssumption(doc(pumpAt("class-c")), text);
	}

	/** The setup rejection: a SELF D1 staged under mode STAGE on the settled release, rejected by a reviewer. */
	private void reviewerRejection(World w, Principal p) throws Exception {
		settle(w, PUMP);
		ImportSummary staged = upload(w, p, pumpDoc("dedicated core"), AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE,
			ImportMode.STAGE, UUID.randomUUID());
		assertEquals(1, staged.getProposalsCreated());
		safetyContextService.reject(rowOf(w, PUMP).getUuid(), "not this level", REVIEWER);
	}

	/** A SELF upload of D2 while the release's SBOM is pending; returns its waiting row. */
	private SafetyContextProposalData waitingD2(World w, Principal p) throws Exception {
		pending(w, PUMP);
		upload(w, p, pumpDoc("shared core"));
		List<SafetyContextProposalData> waiting = rows(w).stream()
			.filter(r -> r.getStatus() == ProposalStatus.PENDING && PUMP.equals(r.getComponentPurl())).toList();
		assertEquals(1, waiting.size());
		assertWaiting(waiting.get(0));
		return waiting.get(0);
	}

	/** k1: after the reviewer's rejection the rematched row stays PENDING as PREVIOUSLY_REJECTED. */
	@Test
	void k1_theRecheckHoldsARejectedLevel() throws Exception {
		World w = world(newOrg());
		Principal p = fawUser(w);
		reviewerRejection(w, p);
		SafetyContextProposalData row = waitingD2(w, p);

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData after = reread(row);
		assertEquals(ProposalStatus.PENDING, after.getStatus());
		assertEquals(GateRule.PREVIOUSLY_REJECTED, after.getGateRule());
		assertTrue(activeAt(after).isEmpty(), "no record written");
	}

	/** k2: without the rejection the same row is accepted, as before. */
	@Test
	void k2_withoutARejectionTheRecheckAccepts() throws Exception {
		World w = world(newOrg());
		Principal p = fawUser(w);
		SafetyContextProposalData row = waitingD2(w, p);

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		assertEquals(ProposalStatus.ACCEPTED, reread(row).getStatus());
	}

	/**
	 * k3: the recheck's import-mode rejection (no kind, no actor) does not hold: a later SELF upload of
	 * the level at that identity is accepted automatically.
	 */
	@Test
	void k3_theRechecksImportModeRejectionDoesNotHold() throws Exception {
		World w = world(newOrg());
		Principal p = fawUser(w);
		SafetyContextProposalData seeded = seededWaitingRow(w.org(), w.release(), w.component().getUuid(), "asset-pump",
			GateRule.SBOM_PENDING);
		seeded.setImportMode(ImportMode.REJECT);
		safetyContextService.saveProposal(seeded, WU);

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData rejected = reread(seeded);
		assertEquals(ProposalStatus.REJECTED, rejected.getStatus());
		assertNull(rejected.getRejectKind());
		assertNull(rejected.getActedBy());

		ImportSummary s = upload(w, p, pumpDoc("shared core"));
		assertEquals(1, s.getProposalsAutoAccepted());
		SafetyContextProposalData accepted = rows(w).stream()
			.filter(r -> r.getStatus() == ProposalStatus.ACCEPTED && PUMP.equals(r.getComponentPurl()))
			.findFirst().orElseThrow();
		assertNotEquals(GateRule.PREVIOUSLY_REJECTED, accepted.getGateRule());
	}
}
