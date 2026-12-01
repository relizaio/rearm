/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-1 design architecture-2 section 4.2 items 10 and 11: the issuer override (REQ-103: raising trust
 * needs Finding Analysis write at the target, lowering is always honoured) and the deliverable binding
 * (REQ-104: an inbound deliverable is VENDOR, an outbound deliverable of a variant SELF), through
 * addArtifactManual and, for the deliverable lane, addArtifactProgrammatic.
 */
class VexImportOverrideAndBindingIntegrationTest extends VexImportAuthorityTestBase {

	private static final String IGNORED_MESSAGE = "Issuer override SELF ignored: raising trust needs Finding Analysis"
			+ " write at the COMPONENT scope; the upload's own class VENDOR was used";

	private static boolean carriesIgnoredMessage(ImportSummary s) {
		return null != s.getErrorMessages() && s.getErrorMessages().contains(IGNORED_MESSAGE);
	}

	// ---- item 10: the override ------------------------------------------------------------------

	@Test
	void raisingAnInboundDeliverableToSelfWithoutFawIsIgnored() throws Exception {
		World w = world();
		UserData writer = componentWriter(w);
		String na = cve();
		UUID art = manualUpload(writer, w, vex(w.purl(), notAffected(na)), AnalysisScope.COMPONENT, IssuerClass.SELF,
				ArtifactBelongsTo.DELIVERABLE, w.inbound());
		ImportSummary s = summary(art);
		assertEquals(ImportOverrideOutcome.IGNORED, s.getOverrideOutcome());
		assertTrue(carriesIgnoredMessage(s), "the summary says why: " + s.getErrorMessages());
		VexStatementProposalData p = proposal(art, na);
		assertEquals(IssuerClass.VENDOR, p.getIssuerClass(), "the binding's own class");
		assertEquals(ProposalStatus.PENDING, p.getStatus(), "a VENDOR NOT_AFFECTED stages");
		assertNull(p.getTargetVulnAnalysis());
	}

	@Test
	void raisingAnInboundDeliverableToSelfWithFawAtTheComponentIsHonoured() throws Exception {
		World w = world();
		UserData componentFaw = componentFawUser(w);
		String na = cve();
		UUID art = manualUpload(componentFaw, w, vex(w.purl(), notAffected(na)), AnalysisScope.COMPONENT,
				IssuerClass.SELF, ArtifactBelongsTo.DELIVERABLE, w.inbound());
		ImportSummary s = summary(art);
		assertEquals(ImportOverrideOutcome.RAISED, s.getOverrideOutcome());
		assertTrue(!carriesIgnoredMessage(s), String.valueOf(s.getErrorMessages()));
		VexStatementProposalData p = proposal(art, na);
		assertEquals(IssuerClass.SELF, p.getIssuerClass());
		assertAutoAccepted(p, "RAISED by a COMPONENT-FAW user");
	}

	@Test
	void programmaticRaisingOnAnInboundDeliverableFollowsTheKeysFaw() throws Exception {
		World w = world();
		ApiKey writerKey = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(), PermissionFunction.RESOURCE));
		ApiKey fawKey = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));

		String ignored = cve();
		UUID art = progUpload(writerKey, w, vex(w.purl(), notAffected(ignored)), AnalysisScope.COMPONENT,
				IssuerClass.SELF, w.inbound());
		assertEquals(ImportOverrideOutcome.IGNORED, summary(art).getOverrideOutcome());
		assertTrue(carriesIgnoredMessage(summary(art)), String.valueOf(summary(art).getErrorMessages()));
		assertEquals(IssuerClass.VENDOR, proposal(art, ignored).getIssuerClass());
		assertEquals(ProposalStatus.PENDING, proposal(art, ignored).getStatus());

		String raised = cve();
		art = progUpload(fawKey, w, vex(w.purl(), notAffected(raised)), AnalysisScope.COMPONENT, IssuerClass.SELF,
				w.inbound());
		assertEquals(ImportOverrideOutcome.RAISED, summary(art).getOverrideOutcome());
		assertEquals(IssuerClass.SELF, proposal(art, raised).getIssuerClass());
		assertAutoAccepted(proposal(art, raised), "RAISED by a COMPONENT-FAW key");
	}

	@Test
	void loweringAReleaseBoundUploadToThirdPartyIsHonouredAndStagesBoth() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String na = cve();
		String ex = cve();
		UUID art = manualUpload(orgFaw, w, vex(w.purl(), notAffected(na), exploitable(ex)), AnalysisScope.COMPONENT,
				IssuerClass.THIRD_PARTY);
		ImportSummary s = summary(art);
		assertEquals(ImportOverrideOutcome.LOWERED, s.getOverrideOutcome());
		assertEquals(2, s.getProposalsCreated());
		assertEquals(0, s.getProposalsAutoAccepted());
		for (String c : List.of(na, ex)) {
			VexStatementProposalData p = proposal(art, c);
			assertEquals(IssuerClass.THIRD_PARTY, p.getIssuerClass(), c);
			assertEquals(ProposalStatus.PENDING, p.getStatus(), c + ": THIRD_PARTY stages");
		}
	}

	@Test
	void loweringIsHonouredForAnUploaderWithoutFaw() throws Exception {
		World w = world();
		UserData writer = componentWriter(w);
		String ex = cve();
		UUID art = manualUpload(writer, w, vex(w.purl(), exploitable(ex)), AnalysisScope.COMPONENT, IssuerClass.VENDOR);
		assertEquals(ImportOverrideOutcome.LOWERED, summary(art).getOverrideOutcome());
		VexStatementProposalData p = proposal(art, ex);
		assertEquals(IssuerClass.VENDOR, p.getIssuerClass());
		assertStagedForPermission(p, "a VENDOR EXPLOITABLE by a component writer");
	}

	// ---- item 11: the deliverable binding --------------------------------------------------------

	@Test
	void anInboundDeliverableIsVendorAndAnOutboundDeliverableOfAVariantIsSelf() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);

		String inboundCve = cve();
		UUID inbound = manualUpload(orgFaw, w, vex(w.purl(), notAffected(inboundCve)), AnalysisScope.COMPONENT, null,
				ArtifactBelongsTo.DELIVERABLE, w.inbound());
		VexStatementProposalData vendor = proposal(inbound, inboundCve);
		assertEquals(IssuerClass.VENDOR, vendor.getIssuerClass());
		assertEquals(ProposalStatus.PENDING, vendor.getStatus());
		assertEquals(ImportOverrideOutcome.NONE, summary(inbound).getOverrideOutcome());

		String outboundCve = cve();
		UUID outbound = manualUpload(orgFaw, w, vex(w.purl(), notAffected(outboundCve)), AnalysisScope.COMPONENT, null,
				ArtifactBelongsTo.DELIVERABLE, w.outbound());
		VexStatementProposalData self = proposal(outbound, outboundCve);
		assertEquals(IssuerClass.SELF, self.getIssuerClass());
		assertAutoAccepted(self, "an outbound deliverable's own VEX");
	}
}
