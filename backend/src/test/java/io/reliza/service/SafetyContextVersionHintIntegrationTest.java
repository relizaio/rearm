/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextVersionRejectionRow;
import io.reliza.service.SafetyContextVersionHints.RejectedVersionHint;
import io.reliza.service.SafetyContextVersionHints.ReleaseLookup;

/**
 * SAFE-72 architecture 4.2, i1-i5 (the task's acceptance, through the real import): a reviewer's
 * rejection of class-c for the pump at 3.2.0 leaves the 3.3.0 upload decided exactly as before, and
 * the hint names 3.2.0 only for the same level and only while the rejection still holds; the
 * package-base read on real SQL.
 */
class SafetyContextVersionHintIntegrationTest extends SafetyContextRejectedLevelTestBase {

	@Autowired SafetyContextVersionHints versionHints;
	@Autowired SafetyContextProposalRepository proposalRepository;

	/** A release memo over the light reads, as the data fetcher keeps one per response. */
	private ReleaseLookup lookup() {
		Map<UUID, Optional<ReleaseData>> memo = new HashMap<>();
		return new ReleaseLookup() {
			@Override
			public void preload(UUID o, Set<UUID> releases) {
				for (UUID u : releases) memo.computeIfAbsent(u, x -> sharedReleaseService.getReleaseDataLight(x, o));
			}

			@Override
			public Optional<ReleaseData> release(UUID o, UUID r) {
				return memo.computeIfAbsent(r, x -> sharedReleaseService.getReleaseDataLight(x, o));
			}
		};
	}

	private RejectedVersionHint hintOf(SafetyContextProposalData p) {
		return versionHints.hintsFor(org, List.of(p), lookup(), r -> true).get(p.getUuid());
	}

	/** The upload of {@code level} for the pump at 3.3.0 on a release listing it, under {@code mode}. */
	private Upload next(String level, ImportMode mode) throws Exception {
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		return uploadIn(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, level), ArtifactBelongsTo.RELEASE, null, mode,
			uploader);
	}

	private SafetyContextProposalData nextRowOf(Upload u) {
		List<SafetyContextProposalData> rows = rowsOf(u).stream().filter(p -> PUMP_NEXT.equals(p.getComponentPurl())).toList();
		assertEquals(1, rows.size(), "one 3.3.0 pump row");
		return rows.get(0);
	}

	/** i1: 3.3.0 at the rejected level is accepted automatically exactly as today, and carries the hint. */
	@Test
	void i1_sameLevelIsAcceptedAsTodayAndHinted() throws Exception {
		SafetyContextProposalData rejected = rejectionAtComponent();
		Upload u = next(LEVEL, ImportMode.AUTO_ACCEPT);
		assertEquals(1, u.summary().getProposalsAutoAccepted());
		assertEquals(0, u.summary().getProposalsCreated());
		SafetyContextProposalData row = nextRowOf(u);
		assertEquals(ProposalStatus.ACCEPTED, row.getStatus());
		assertEquals(GateRule.SELF_AUTO, row.getGateRule());
		assertNotEquals(GateRule.PREVIOUSLY_REJECTED, row.getGateRule());
		SafetyContextRecordData record = service.findActiveAtIdentity(row).orElseThrow();
		assertEquals(AcceptedVia.AUTO_SELF, record.getAcceptedVia());
		assertEquals(row.getUuid(), record.getProposalUuid());
		assertEquals(new RejectedVersionHint("3.2.0",
			SafetyContextTrustPolicy.label(rejected.getLevelNormalized(), rejected.getLevelRaw()), 0), hintOf(row));
	}

	/** i2: under Stage all, 3.3.0 stages with today's rule plus USER_MODE_STAGE, and carries the hint. */
	@Test
	void i2_stageAllIsUnchangedAndHinted() throws Exception {
		rejectionAtComponent();
		Upload u = next(LEVEL, ImportMode.STAGE);
		assertEquals(1, u.summary().getProposalsCreated());
		assertEquals(0, u.summary().getProposalsAutoAccepted());
		SafetyContextProposalData row = nextRowOf(u);
		assertEquals(ProposalStatus.PENDING, row.getStatus());
		assertEquals(GateRule.SELF_AUTO, row.getGateRule());
		assertTrue(row.getNotes().contains(Note.USER_MODE_STAGE));
		assertEquals("3.2.0", hintOf(row).version());
	}

	/** i3: 3.3.0 at another level is decided as today and has no hint. */
	@Test
	void i3_anotherLevelHasNoHint() throws Exception {
		rejectionAtComponent();
		Upload u = next("class-b", ImportMode.AUTO_ACCEPT);
		assertEquals(1, u.summary().getProposalsAutoAccepted());
		SafetyContextProposalData row = nextRowOf(u);
		assertEquals(ProposalStatus.ACCEPTED, row.getStatus());
		assertEquals(GateRule.SELF_AUTO, row.getGateRule());
		assertNull(hintOf(row));
	}

	/** i4: a reviewer's later acceptance of class-c for 3.2.0 at the org ends the rejection: no hint. */
	@Test
	void i4_aClearedRejectionHasNoHint() throws Exception {
		rejectionAtComponent();
		manualAcceptanceAt(rd, AnalysisScope.ORG, d2());
		Upload u = next(LEVEL, ImportMode.STAGE);
		assertNull(hintOf(nextRowOf(u)));
	}

	private void rejectedRow(UUID inOrg, String purl) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(inOrg);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(component);
		d.setComponentPurl(purl);
		d.setSchemeKey(SCHEME);
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId("asset-pump");
		d.setLevelRaw(LEVEL);
		d.setLevelNormalized("Class C");
		d.setLevelRank(2);
		d.setLevelNote(LevelNote.OK);
		d.setSourceAssertionJson("{}");
		d.setSourceAssertionHash(UUID.randomUUID().toString());
		d.setLineageKey("lineage-" + UUID.randomUUID());
		d.setStatus(ProposalStatus.REJECTED);
		d.setRejectKind(RejectKind.REVIEWED);
		d.setActedBy(reviewer.getLastUpdatedBy());
		d.setActedAt(Instant.now());
		service.saveProposal(d, reviewer);
	}

	/** i5: the package-base read on real SQL: every version, qualifier set and subpath of the base, in the org only. */
	@Test
	void i5_packageBaseReadOnRealSql() throws Exception {
		rejectedRow(org, "pkg:generic/acme/pump@3.2.0");
		rejectedRow(org, "pkg:generic/acme/pump@3.1.0");
		rejectedRow(org, "pkg:generic/acme/pump@3.0.0?arch=x86#sub");
		rejectedRow(org, "pkg:generic/acme/tls@3.2.0");
		rejectedRow(UUID.randomUUID(), "pkg:generic/acme/pump@3.2.0");
		List<SafetyContextVersionRejectionRow> rows = proposalRepository.findRejectionsForPackageBases(org.toString(),
			Utils.OM.writeValueAsString(List.of("pkg:generic/acme/pump")), RejectKind.UPLOAD_UNDONE.name());
		assertEquals(Set.of("pkg:generic/acme/pump@3.2.0", "pkg:generic/acme/pump@3.1.0",
			"pkg:generic/acme/pump@3.0.0?arch=x86#sub"),
			Set.copyOf(rows.stream().map(SafetyContextVersionRejectionRow::getComponentPurl).toList()));
		assertEquals(3, rows.size());
		assertTrue(rows.stream().allMatch(r -> r.getHasActor() && "REVIEWED".equals(r.getRejectKind())
			&& "Class C".equals(r.getLevelNormalized()) && r.getDecidedAt() != null), rows.toString());
		assertFalse(proposalRepository.findRejectionsForPackageBases(org.toString(),
			Utils.OM.writeValueAsString(List.of("pkg:generic/acme/other")), RejectKind.UPLOAD_UNDONE.name()).iterator()
			.hasNext());
	}
}
