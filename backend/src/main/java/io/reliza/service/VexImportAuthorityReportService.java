/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ApiKey;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.UserData;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.repositories.VexStatementProposalRepository.AnalysisStateRow;
import io.reliza.repositories.VexStatementProposalRepository.VexAuthorityReportRow;
import lombok.extern.slf4j.Slf4j;

/**
 * The import authority report (SAFE-1 REQ-111): accepted VEX statements at ORG or BRANCH scope, or
 * with a suppressing state, whose accepting credential cannot be shown to hold Finding Analysis write
 * at the statement's target now. Read-only: it writes nothing and reverts nothing. The caller gates
 * it (org admins).
 *
 * <p>Rows accepted from SAFE-1 on carry the accepting credential (REQ-115) and are judged on it: a
 * user on the user's grants, a USER or FREEFORM key on what the stored key holds now (a USER key: its
 * ceiling intersected with its owner), legacy COMPONENT and ORGANIZATION_RW keys NO (REQ-109),
 * anything else UNKNOWN. Rows accepted before carry only the attribution {@code saveProposal}
 * stamped at their last write ({@code createdType}, {@code lastUpdatedBy}) and {@code actedBy}, and
 * are classified H0 to H4 (design 3.9): they never read YES for a USER key's import, since which key
 * acted is not recorded.
 */
@Slf4j
@Service
public class VexImportAuthorityReportService {

	/** Rows returned at most; one more is read to learn whether the list was truncated. */
	public static final int MAX_ROWS = 5000;

	private final VexStatementProposalRepository repository;
	private final ImportAuthorityService importAuthorityService;
	private final UserService userService;
	private final ApiKeyService apiKeyService;

	public VexImportAuthorityReportService(VexStatementProposalRepository repository,
			ImportAuthorityService importAuthorityService,
			UserService userService, ApiKeyService apiKeyService) {
		this.repository = repository;
		this.importAuthorityService = importAuthorityService;
		this.userService = userService;
		this.apiKeyService = apiKeyService;
	}

	public record VexImportAuthorityReport(List<VexImportAuthorityRow> rows, boolean truncated) {}

	public record VexImportAuthorityRow(UUID proposal, UUID sourceArtifact, AnalysisScope scope, UUID scopeUuid,
			String location, String findingId, AnalysisState analysisState, UUID targetVulnAnalysis,
			UUID mitigationAttestation, ZonedDateTime acceptedAt, VexProposalAcceptedVia acceptedVia,
			UUID acceptedBy, ImportPrincipal acceptedByKind, UUID actedBy,
			ImportAuthorityCheck holdsFindingAnalysisWriteNow, Boolean analysisStillAsAccepted) {}

	/** Who accepted, as far as the row shows it, and the check on that credential. */
	private record Classification(VexProposalAcceptedVia via, ImportPrincipal kind, UUID acceptedBy,
			ImportAuthorityCheck check) {}

	public VexImportAuthorityReport report(UUID org, boolean includeHeld) {
		List<VexAuthorityReportRow> raw = repository.findAuthorityReportRows(org.toString(), MAX_ROWS + 1);
		boolean truncated = raw.size() > MAX_ROWS;
		if (truncated) raw = raw.subList(0, MAX_ROWS);

		Map<UUID, AnalysisState> analysisStates = analysisStates(org, raw);
		Judge judge = new Judge(org);
		List<VexImportAuthorityRow> rows = new ArrayList<>();
		for (VexAuthorityReportRow r : raw) {
			UUID sourceArtifact = uuidOrNull(r.getSourceArtifact());
			AnalysisScope scope = enumOrNull(AnalysisScope.class, r.getScope());
			UUID scopeUuid = uuidOrNull(r.getScopeUuid());
			AnalysisState state = enumOrNull(AnalysisState.class, r.getAnalysisState());
			if (sourceArtifact == null || scope == null || scopeUuid == null || state == null
					|| r.getLocation() == null || r.getFindingId() == null) {
				log.warn("VEX import authority report: proposal {} lacks a required key or carries an unknown value; skipped",
					r.getUuid());
				continue;
			}
			ImportTarget target = new ImportTarget(scope, scopeUuid);
			Classification c = classify(r, target, judge);
			if (!includeHeld && c.check() == ImportAuthorityCheck.YES) continue;
			UUID targetAnalysis = uuidOrNull(r.getTargetVulnAnalysis());
			Boolean stillAsAccepted = targetAnalysis == null ? null : state == analysisStates.get(targetAnalysis);
			rows.add(new VexImportAuthorityRow(r.getUuid(), sourceArtifact, scope, scopeUuid, r.getLocation(),
				r.getFindingId(), state, targetAnalysis, uuidOrNull(r.getMitigationAttestation()),
				acceptedAt(r), c.via(), c.acceptedBy(), c.kind(), uuidOrNull(r.getActedBy()), c.check(),
				stillAsAccepted));
		}
		return new VexImportAuthorityReport(rows, truncated);
	}

	private Classification classify(VexAuthorityReportRow r, ImportTarget target, Judge judge) {
		VexProposalAcceptedVia via = enumOrNull(VexProposalAcceptedVia.class, r.getAcceptedVia());
		UUID actedBy = uuidOrNull(r.getActedBy());
		if (via != null) {
			// Accepted from SAFE-1 on: the recorded credential (REQ-115)
			ImportPrincipal kind = enumOrNull(ImportPrincipal.class, r.getAcceptedByKind());
			UUID credential = uuidOrNull(r.getAcceptedByCredential());
			return new Classification(via, kind != null ? kind : ImportPrincipal.NONE, credential,
				judge.check(kind, credential, target));
		}
		// H0: the deferred attestation's save replaced the accept's stamp
		if (r.getMitigationAttestation() != null && r.getTargetVulnAnalysis() != null) {
			ImportPrincipal kind = actedBy == null ? ImportPrincipal.NONE
				: judge.key(actedBy).map(k -> ImportAuthorityService.principalOf(k.getObjectType()))
					.orElse(ImportPrincipal.USER);
			return new Classification(null, kind, null, ImportAuthorityCheck.UNKNOWN);
		}
		ProgrammaticType createdType = enumOrNull(ProgrammaticType.class, r.getCreatedType());
		if (actedBy != null && createdType == ProgrammaticType.MANUAL) {
			// H1: a signed-in user with their own session (a manual accept, or their own UI upload)
			return new Classification(null, ImportPrincipal.USER, actedBy,
				judge.check(ImportPrincipal.USER, actedBy, target));
		}
		if (actedBy != null && createdType == ProgrammaticType.API) {
			Optional<ApiKey> key = judge.key(actedBy);
			if (key.isPresent()) {
				// H2: keys cannot accept by hand, so this is an import's auto-accept by that key
				ImportPrincipal kind = ImportAuthorityService.principalOf(key.get().getObjectType());
				return new Classification(VexProposalAcceptedVia.IMPORT, kind, actedBy,
					judge.check(kind, actedBy, target));
			}
			if (judge.user(actedBy).isPresent()) {
				// H3: a USER key of this owner (or a CLI session on one) accepted; which key is not recorded.
				// The key cannot hold more than its owner, so an owner without FAW answers NO.
				ImportAuthorityCheck ownerCheck = judge.check(ImportPrincipal.USER, actedBy, target);
				return new Classification(VexProposalAcceptedVia.IMPORT, ImportPrincipal.USER_KEY, null,
					ownerCheck == ImportAuthorityCheck.NO ? ImportAuthorityCheck.NO : ImportAuthorityCheck.UNKNOWN);
			}
		}
		// H4: nothing on the row shows who accepted
		return new Classification(null, ImportPrincipal.NONE, null, ImportAuthorityCheck.UNKNOWN);
	}

	/**
	 * The checks of one report call, memoised per (credential kind, credential, target), with the
	 * users and keys the classification reads. Each check is {@link ImportAuthorityService#checkStoredCredential}
	 * (SAFE-3 REQ-317), never the recheck's wrapper.
	 */
	private final class Judge {
		private final UUID org;
		private final Map<String, ImportAuthorityCheck> checks = new HashMap<>();
		private final Map<UUID, Optional<UserData>> users = new HashMap<>();
		private final Map<UUID, Optional<ApiKey>> keys = new HashMap<>();

		private Judge(UUID org) {
			this.org = org;
		}

		Optional<UserData> user(UUID uuid) {
			return users.computeIfAbsent(uuid, userService::getUserData);
		}

		Optional<ApiKey> key(UUID uuid) {
			return keys.computeIfAbsent(uuid, apiKeyService::getApiKey);
		}

		ImportAuthorityCheck check(ImportPrincipal kind, UUID credential, ImportTarget target) {
			String memoKey = kind + "|" + credential + "|" + target.scope() + "|" + target.scopeUuid();
			ImportAuthorityCheck known = checks.get(memoKey);
			if (known != null) return known;
			ImportAuthorityCheck answer = importAuthorityService.checkStoredCredential(
				new ImportCredential(kind, credential), org, target);
			checks.put(memoKey, answer);
			return answer;
		}
	}

	private Map<UUID, AnalysisState> analysisStates(UUID org, List<VexAuthorityReportRow> rows) {
		Set<UUID> targets = new LinkedHashSet<>();
		for (VexAuthorityReportRow r : rows) {
			UUID t = uuidOrNull(r.getTargetVulnAnalysis());
			if (t != null) targets.add(t);
		}
		Map<UUID, AnalysisState> out = new HashMap<>();
		if (targets.isEmpty()) return out;
		for (AnalysisStateRow s : repository.findAnalysisStates(org.toString(), targets)) {
			out.put(s.getUuid(), enumOrNull(AnalysisState.class, s.getAnalysisState()));
		}
		return out;
	}

	/** The stored actedAt, read with the mapper that wrote it; null when absent or unreadable. */
	private static ZonedDateTime acceptedAt(VexAuthorityReportRow r) {
		String json = r.getActedAtJson();
		if (json == null || json.isBlank() || "null".equals(json)) return null;
		try {
			return Utils.OM.readValue(json, ZonedDateTime.class);
		} catch (RuntimeException e) {
			log.warn("VEX import authority report: unreadable actedAt on proposal {}", r.getUuid());
			return null;
		}
	}

	private static UUID uuidOrNull(String raw) {
		return raw == null ? null : Utils.parseUuid(raw).orElse(null);
	}

	/** The enum named by {@code raw}, or null for null or an unknown name (a row from a newer build). */
	private static <E extends Enum<E>> E enumOrNull(Class<E> type, String raw) {
		if (raw == null) return null;
		try {
			return Enum.valueOf(type, raw);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
