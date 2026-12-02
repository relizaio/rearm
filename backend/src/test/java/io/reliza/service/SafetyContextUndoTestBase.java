/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;

/**
 * Shared setup of the SAFE-8 undo tests (architecture-5 section 4.2, "Undo and re-upload (F-1)",
 * table 3.5.1): one real organization per test, an org-level Finding Analysis writer as the undo
 * caller, and lineages (one release, one uploader) whose uploads are tracked by the rows they add.
 */
abstract class SafetyContextUndoTestBase extends SafetyContextReviewTestBase {

	static final String PA = "pkg:generic/acme/undo-alpha@1.0.0";
	static final String PB = "pkg:generic/acme/undo-bravo@2.0.0";
	static final String PC = "pkg:generic/acme/undo-charlie@3.0.0";
	static final String PD = "pkg:generic/acme/undo-delta@4.0.0";
	static final String REASON = "wrong upload";

	private static final AtomicInteger VERSIONS = new AtomicInteger();

	World world;
	UserData caller;

	@BeforeEach
	void undoWorld() throws Exception {
		world = new World();
		caller = world.orgWriter();
	}

	/**
	 * A USER credential of a fresh uuid that holds Finding Analysis write at every target (SAFE-3
	 * REQ-308 records it on each row an upload stores).
	 */
	static ImportAuthority userCredentialWithFaw() {
		ImportCredential c = new ImportCredential(ImportPrincipal.USER, UUID.randomUUID());
		return new ImportAuthority() {
			@Override
			public boolean holdsFindingAnalysisWrite(ImportTarget target) {
				return true;
			}

			@Override
			public ImportCredential credential() {
				return c;
			}

			@Override
			public String describe() {
				return "TEST:USER_WITH_FAW";
			}
		};
	}

	/** One lineage L: a fresh release whose inventory holds PA..PD, and one uploader. */
	final class Lineage {
		final ReleaseData rd;
		final WhoUpdated wu = uploader();
		ImportSummary last;

		/** The credential every {@link #stage} uses; null: none (no Finding Analysis write). */
		final ImportAuthority credential;

		Lineage() throws Exception {
			this(null);
		}

		/**
		 * A lineage whose uploads carry {@code credential} (Finding Analysis write at every target) in
		 * import mode STAGE, so every level still stages while SAFE-3's recorded credential fields
		 * (uploadCredentialKind, uploadCredential, uploadFawAtTarget YES) are set on each row.
		 */
		Lineage(ImportAuthority credential) throws Exception {
			rd = world.release("1.0." + VERSIONS.incrementAndGet(), PA, PB, PC, PD);
			this.credential = credential;
		}

		/** Uploads {@code json} so that every level stages; the rows it added, by asset refId. */
		Map<String, SafetyContextProposalData> stage(String json) throws Exception {
			Set<UUID> before = uuids();
			last = credential == null ? world.stageUpload(rd, json, wu)
				: world.upload(rd, json, credential, ImportMode.STAGE, wu,
					new MatchCandidate(AnalysisScope.COMPONENT, rd.getComponent()));
			return added(before);
		}

		/** Uploads {@code json} with Finding Analysis write and a SELF binding (levels may auto-accept). */
		Map<String, SafetyContextProposalData> uploadWithAuthority(String json) throws Exception {
			Set<UUID> before = uuids();
			last = world.upload(rd, json, SafetyContextImportTestBase.HOLDS_FAW, wu,
				new MatchCandidate(AnalysisScope.COMPONENT, rd.getComponent()));
			return added(before);
		}

		long pending() {
			return pendingOn(world.orgUuid, rd.getUuid());
		}

		private Set<UUID> uuids() {
			Set<UUID> out = new HashSet<>();
			for (SafetyContextProposalData p : proposalsOn(world.orgUuid, rd.getUuid())) out.add(p.getUuid());
			return out;
		}

		private Map<String, SafetyContextProposalData> added(Set<UUID> before) {
			Map<String, SafetyContextProposalData> out = new HashMap<>();
			for (SafetyContextProposalData p : proposalsOn(world.orgUuid, rd.getUuid())) {
				if (!before.contains(p.getUuid())) {
					assertEquals(null, out.put(p.getAssetRefId(), p), "one new row per asset");
				}
			}
			return out;
		}
	}

	/** Document-mode bulk reject (the undo) of the upload that stored {@code row}, by the org writer. */
	Map<String, Object> undo(SafetyContextProposalData row) {
		return result(rejectDocument(caller, world.orgUuid, row.getSourceArtifact(), row.getSourceDocumentHash(), REASON));
	}

	static List<Integer> zeros() {
		return List.of(0, 0, 0, 0, 0);
	}

	static List<Integer> expect(int rejected, int restored) {
		return List.of(rejected, 0, 0, 0, restored);
	}
}
