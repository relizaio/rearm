/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.TrustAction;
import io.reliza.model.UncontrolledRisks;
import io.reliza.model.VexTrustGate;
import io.reliza.model.VulnAnalysisData;

/**
 * Resolves the per-statement verdict (AUTO_ACCEPT / STAGE / REJECT) for an inbound import by composing the
 * trust-gate default with the user's per-upload import mode and broader-scope conflict guard.
 *
 * Precedence chain (full design in ai-plans/vex_imports/09_scope_and_conflict.md §3.B):
 * <pre>
 *   1. policy   = VexTrustGate.defaultAction(issuerClass, state)
 *   2. user     = userImportMode  (defaults to AUTO_ACCEPT when null)
 *   3. combined = leastPermissive(policy, user)   // monotonic narrowing
 *   4. if combined == AUTO_ACCEPT and a strictly-broader-scope VulnAnalysis exists with
 *      different suppression class for (org, location, findingId, findingType):
 *           combined = STAGE
 *           demotionReason = BROADER_SCOPE_CONFLICT
 *   5. if combined == AUTO_ACCEPT and a VulnAnalysis exists at the same scope and the same
 *      scopeUuid with different suppression class (either direction):
 *           combined = STAGE
 *           demotionReason = SAME_SCOPE_CONFLICT      (SAFE-1 REQ-106)
 *   6. FDAW-227 3.8: if combined == AUTO_ACCEPT:
 *      6a. only for a state that is not EXPLOITABLE: a VulnAnalysis at the same scope and scopeUuid
 *          is an uncontrolled risk (EXPLOITABLE, conclusion NOT_ACCEPTABLE):
 *           combined = STAGE
 *           demotionReason = UNCONTROLLED_RISK_CONFLICT
 *      6b. for every state (FDAW-250 round 1, T-2): the caller's check says the written record
 *          would answer instead of an uncontrolled risk for a release that lists the finding (or
 *          could not tell within its bounds):
 *           combined = STAGE
 *           demotionReason = PERSON_DECISION_REQUIRED
 * </pre>
 *
 * Steps 4 to 6 are data rules: they hold on every pipeline path, credential-less system importers
 * included, so an import never silently moves a person's same-scope triage to the other class.
 *
 * Shared by inbound artifact imports. VEX is the first user, with {@link VexTrustGate}
 * as its gate; other import types supply their own gate result. Formerly VexVerdictResolver.
 *
 * The resolver is pure: existing-VulnAnalysis lookup happens in the caller and the
 * (possibly empty) candidate row + its scope is passed into {@link #resolveWithConflictCheck}.
 */
@Service
public class ImportVerdictResolver {

    /** {@link ImportDemotionReason#BROADER_SCOPE_CONFLICT}'s name; kept for callers on other branches. */
    public static final String DEMOTION_REASON_BROADER_SCOPE = ImportDemotionReason.BROADER_SCOPE_CONFLICT.name();
    /** {@link ImportDemotionReason#SEVERITY_MISSING}'s name; kept for callers on other branches. */
    public static final String DEMOTION_REASON_SEVERITY_MISSING = ImportDemotionReason.SEVERITY_MISSING.name();

    /**
     * Steps 2-3 for any import type: the type's own trust-gate default combined with the user's
     * import mode, least permissive wins. A null mode counts as AUTO_ACCEPT, so the gate decides;
     * the gate result is required, since a missing one must never read as AUTO_ACCEPT.
     */
    public Verdict resolve(TrustAction gateDefault, ImportMode userMode) {
        Objects.requireNonNull(gateDefault, "gateDefault");
        return new Verdict(leastPermissive(gateDefault, toAction(userMode)), null);
    }

    /** Steps 1-3 for VEX: {@link VexTrustGate} default x user mode, no conflict check. */
    public Verdict resolve(IssuerClass issuerClass, AnalysisState state, ImportMode userMode) {
        return resolve(VexTrustGate.defaultAction(issuerClass, state), userMode);
    }

    /** FDAW-227 3.8 step 6b, computed by the caller (the resolver stays pure); called at most once, only when needed. */
    @FunctionalInterface
    public interface UncontrolledRiskCheck {
        boolean wouldHide();
    }

    /**
     * Full precedence chain: steps 1-3, then the broader-scope guard (step 4), then the same-scope
     * guard (step 5, SAFE-1 REQ-106) on the candidate's own scope and object, then the uncontrolled
     * risk guard (step 6, FDAW-227 3.8: 6a on the candidate's own scope and object, 6b the caller's
     * {@code releaseCheck}). A null {@code releaseCheck} throws, so no caller can leave 6b out.
     */
    public Verdict resolveWithConflictCheck(
            IssuerClass issuerClass, AnalysisState state, ImportMode userMode,
            AnalysisScope candidateScope, UUID candidateScopeUuid, List<VulnAnalysisData> existingRows,
            UncontrolledRiskCheck releaseCheck) {
        Objects.requireNonNull(releaseCheck, "releaseCheck");
        Verdict initial = resolve(issuerClass, state, userMode);
        if (initial.action() != TrustAction.AUTO_ACCEPT) return initial;
        Optional<VulnAnalysisData> conflict = findBroaderConflict(existingRows, candidateScope, state);
        if (conflict.isPresent()) {
            return new Verdict(TrustAction.STAGE, ImportDemotionReason.BROADER_SCOPE_CONFLICT.name());
        }
        if (hasSameScopeConflict(existingRows, candidateScope, candidateScopeUuid, state)) {
            return new Verdict(TrustAction.STAGE, ImportDemotionReason.SAME_SCOPE_CONFLICT.name());
        }
        // 6. FDAW-227 3.8: an import never clears an uncontrolled risk on its own
        if (state != AnalysisState.EXPLOITABLE
                && hasUncontrolledRecordAtTarget(existingRows, candidateScope, candidateScopeUuid)) {   // 6a
            return new Verdict(TrustAction.STAGE, ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT.name());
        }
        if (releaseCheck.wouldHide()) {   // 6b, every state (FDAW-250 round 1, T-2)
            return new Verdict(TrustAction.STAGE, ImportDemotionReason.PERSON_DECISION_REQUIRED.name());
        }
        return initial;
    }

    /**
     * 6a: a row at the candidate's own scope and object that {@link UncontrolledRisks#isUncontrolledRecord}
     * holds for. Null rows, scope or object: false, as step 5.
     */
    private boolean hasUncontrolledRecordAtTarget(List<VulnAnalysisData> existingRows, AnalysisScope candidateScope,
            UUID candidateScopeUuid) {
        if (existingRows == null || existingRows.isEmpty() || candidateScope == null || candidateScopeUuid == null) {
            return false;
        }
        return existingRows.stream()
            .filter(r -> r.getScope() == candidateScope && candidateScopeUuid.equals(r.getScopeUuid()))
            .anyMatch(UncontrolledRisks::isUncontrolledRecord);
    }

    /**
     * A row of {@code existingRows} at the candidate's own scope and object whose state is in the
     * other suppression class. Same class with another state, or the same scope of another object,
     * is no conflict.
     */
    private boolean hasSameScopeConflict(List<VulnAnalysisData> existingRows, AnalysisScope candidateScope,
            UUID candidateScopeUuid, AnalysisState candidateState) {
        if (existingRows == null || existingRows.isEmpty() || candidateScope == null || candidateScopeUuid == null) {
            return false;
        }
        return existingRows.stream()
            .filter(r -> r.getScope() == candidateScope && candidateScopeUuid.equals(r.getScopeUuid()))
            .anyMatch(r -> isSuppressing(r.getAnalysisState()) != isSuppressing(candidateState));
    }

    /**
     * Among {@code existingRows}, find a row at strictly-broader scope than {@code candidateScope}
     * whose state is in a different suppression class than {@code candidateState}. Returns the
     * most-specific broader row (smallest scope-rank that's still broader), if any.
     */
    private Optional<VulnAnalysisData> findBroaderConflict(
            List<VulnAnalysisData> existingRows, AnalysisScope candidateScope, AnalysisState candidateState) {
        if (existingRows == null || existingRows.isEmpty()) return Optional.empty();
        int candidateRank = scopeRank(candidateScope);
        return existingRows.stream()
            .filter(r -> r.getScope() != null && scopeRank(r.getScope()) > candidateRank)
            .filter(r -> isSuppressing(r.getAnalysisState()) != isSuppressing(candidateState))
            .min((a, b) -> Integer.compare(scopeRank(a.getScope()), scopeRank(b.getScope())));
    }

    private TrustAction toAction(ImportMode mode) {
        if (mode == null) return TrustAction.AUTO_ACCEPT;
        return switch (mode) {
            case AUTO_ACCEPT -> TrustAction.AUTO_ACCEPT;
            case STAGE -> TrustAction.STAGE;
            case REJECT -> TrustAction.REJECT;
        };
    }

    private TrustAction leastPermissive(TrustAction a, TrustAction b) {
        if (a == TrustAction.REJECT || b == TrustAction.REJECT) return TrustAction.REJECT;
        if (a == TrustAction.STAGE  || b == TrustAction.STAGE)  return TrustAction.STAGE;
        return TrustAction.AUTO_ACCEPT;
    }

    private static int scopeRank(AnalysisScope s) {
        if (s == null) return 0;
        return switch (s) {
            case RELEASE -> 1;
            case BRANCH -> 2;
            case COMPONENT -> 3;
            case ORG -> 4;
            case RESOURCE_GROUP -> 5;
        };
    }

    /** NOT_AFFECTED, FALSE_POSITIVE and RESOLVED suppress a finding; every other state does not. */
    static boolean isSuppressing(AnalysisState state) {
        return state == AnalysisState.NOT_AFFECTED
            || state == AnalysisState.FALSE_POSITIVE
            || state == AnalysisState.RESOLVED;
    }

    /** Verdict + audit-only demotion reason (null if combined matches policy). */
    public record Verdict(TrustAction action, String demotionReason) {}
}
