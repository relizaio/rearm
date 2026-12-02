/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import io.reliza.common.Utils;
import io.reliza.model.ArtifactData;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.LevelKey;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.tea.TeaChecksumType;
import io.reliza.model.tea.publication.TeaChecksumDocument;
import io.reliza.service.SafetyContextService.ReleaseLevels;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import lombok.extern.slf4j.Slf4j;

/**
 * The TEA review state of a SAFETY_CONTEXT document (SAFE-4 architecture 3.10.2, d14): the document
 * rides along only when every level statement of its current content is in effect for the release,
 * that is, the release's own view has, for the statement's level key, a winning, non-carried, ACTIVE
 * row with the statement's assertion hash. The steps run in order and the first that fails decides
 * (fail closed). The decision is read from the content and what is in effect, never from this
 * artifact's rows or the summary's counts. The details name no record field, user or other release.
 */
@Slf4j
@Service
public class SafetyContextPublicationCheck {

	static final String NO_SUMMARY = "no import summary";
	static final String IMPORT_ERRORS = "the import reported errors";
	static final String CONTENT_UNREADABLE = "the document content could not be read";
	static final String CHECKSUM_MISMATCH = "the published checksum does not match the document content";
	static final String NOT_READABLE = "the document is not readable";
	static final String NOT_IMPORTABLE = "the document has levels ReARM could not import";
	static final String READ_CAP = "the release has too many levels to verify";

	@Autowired private SharedArtifactService sharedArtifactService;
	@Autowired private SafetyContextService safetyContextService;

	/**
	 * The review of one SAFETY_CONTEXT ride-along.
	 *
	 * @param publishable every statement is in effect (or there is none) and every earlier step passed
	 * @param statements the number of level statements of the content, when the walk was reached
	 * @param notInEffect how many of them are not in effect for the release
	 * @param detail the first failing step's detail, null when publishable
	 */
	public record DocumentReview(boolean publishable, int statements, int notInEffect, String detail) {
		static DocumentReview skipped(String detail) {
			return new DocumentReview(false, 0, 0, detail);
		}
	}

	/** The detail of step 8: how many of the document's statements are not in effect. */
	static String notInEffectDetail(int notInEffect, int statements) {
		return notInEffect + " of " + statements + " safety levels in the document are not in effect for this release; "
			+ "see its Safety Context tab";
	}

	/**
	 * Reviews {@code ad}, a SAFETY_CONTEXT artifact of {@code rd} that {@code rideAlong} did not skip.
	 *
	 * @param advertised the checksums TEA will advertise for the artifact (the ride-along's)
	 * @param levelsByRelease the release views read during this publish, so each release's own view
	 *        is read once however many SAFETY_CONTEXT artifacts it has
	 */
	public DocumentReview review(ReleaseData rd, ArtifactData ad, List<TeaChecksumDocument> advertised,
			Map<UUID, ReleaseLevels> levelsByRelease) {
		// 1-2: an import ran on the artifact and reported no error
		ImportSummary summary = ad.getImportSummary();
		if (summary == null) return DocumentReview.skipped(NO_SUMMARY);
		if (summary.getStatementsErrored() > 0) return DocumentReview.skipped(IMPORT_ERRORS);

		// 3: the current stored bytes
		byte[] content = content(ad);
		if (content == null || content.length > SafetyContextImportService.MAX_DOCUMENT_BYTES) {
			return DocumentReview.skipped(CONTENT_UNREADABLE);
		}

		// 4: those bytes are what TEA advertises
		if (!matchesAdvertised(content, advertised)) return DocumentReview.skipped(CHECKSUM_MISMATCH);

		// 5-6: the statements, read as the import reads them
		SafetyContextDocumentStatements.Parsed parsed = SafetyContextDocumentStatements.parse(content);
		if (parsed.refusal() != null) return DocumentReview.skipped(NOT_READABLE);
		SafetyContextDocumentStatements.Walk walk = SafetyContextDocumentStatements.walk(parsed.doc(), parsed.root());
		if (walk.refusal() != null) return DocumentReview.skipped(NOT_IMPORTABLE);
		Set<LevelKey> keys = new HashSet<>();
		for (SafetyContextDocumentStatements.Entry e : walk.entries()) {
			if (e.isError() || !keys.add(e.levelKey())) return DocumentReview.skipped(NOT_IMPORTABLE);
		}
		List<SafetyContextDocumentStatements.Entry> statements = walk.entries();

		// 7: the release's own view, once per release per publish
		ReleaseLevels levels = levelsByRelease.computeIfAbsent(rd.getUuid(),
			u -> safetyContextService.appliedFor(rd.getOrg(), rd, false));
		if (levels.readCapReached()) return new DocumentReview(false, statements.size(), 0, READ_CAP);

		// 8: every statement is the level the release's own tab shows for its key
		int notInEffect = 0;
		for (SafetyContextDocumentStatements.Entry s : statements) {
			if (!inEffect(s.proto(), levels.levels())) notInEffect++;
		}
		if (notInEffect > 0) {
			return new DocumentReview(false, statements.size(), notInEffect, notInEffectDetail(notInEffect, statements.size()));
		}
		// 9
		return new DocumentReview(true, statements.size(), 0, null);
	}

	private byte[] content(ArtifactData ad) {
		try {
			ResponseEntity<byte[]> response = sharedArtifactService.downloadArtifact(ad).block();
			return response == null ? null : response.getBody();
		} catch (Exception e) {
			log.warn("SAFETY_CONTEXT review: content of artifact {} could not be read", ad.getUuid(), e);
			return null;
		}
	}

	/** At least one SHA-256 is advertised and the content hashes to every one of them (case ignored). */
	static boolean matchesAdvertised(byte[] content, List<TeaChecksumDocument> advertised) {
		if (advertised == null) return false;
		List<String> sha256 = advertised.stream().filter(c -> c != null && TeaChecksumType.SHA_256 == c.algType())
			.map(TeaChecksumDocument::algValue).toList();
		if (sha256.isEmpty()) return false;
		String actual = Utils.bytesToHexSha256(content);
		return sha256.stream().allMatch(v -> actual.equalsIgnoreCase(v));
	}

	/**
	 * A winning, non-carried, ACTIVE row of the release's own view with the statement's level key
	 * and assertion hash.
	 */
	static boolean inEffect(SafetyContextProposalData statement, List<AppliedLevel> levels) {
		LevelKey key = statement.levelKey();
		for (AppliedLevel a : levels) {
			if (a.carried() || a.record() == null || RecordStatus.ACTIVE != a.record().getStatus()) continue;
			if (key.equals(a.record().levelKey())
					&& statement.getSourceAssertionHash().equals(a.record().getSourceAssertionHash())) {
				return true;
			}
		}
		return false;
	}
}
