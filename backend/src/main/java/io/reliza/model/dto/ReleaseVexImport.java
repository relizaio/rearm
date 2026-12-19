/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.List;
import java.util.UUID;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentGap;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskLevel;
import io.reliza.model.SourceFormat;
import io.reliza.model.TrustAction;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * The GraphQL shapes of the release VEX import (FDAW-211 / FDAW-175 3.1): the preview of
 * {@code previewReleaseVexImport} and the result of {@code applyReleaseVexImport}. Every value that comes from the
 * uploaded document is data for the client to show as text.
 */
public final class ReleaseVexImport {

	private ReleaseVexImport() {}

	/** Where a row's severity came from (3.2 step 7). */
	public enum ReleaseVexImportSeveritySource { STATEMENT, ANALYSIS, FINDING, RECORD, NONE }

	/** Where a row's discovery method came from (3.3). */
	public enum ReleaseVexImportMethodSource { STATEMENT, IMPORT, NONE }

	/** The row against the record at the target scope (3.2 step 7). */
	public enum ReleaseVexImportChange { NEW, CHANGES, SAME }

	/** Why a statement gave no row (3.2 steps 2 and 5). */
	public enum ReleaseVexImportUnmatchedReason { INVALID_STATEMENT, NO_ANALYSIS, NO_REFERENCE_MATCHED }

	/** What one reference of a statement that gave no row came to (3.2 step 4). */
	public enum ReleaseVexImportRefReason {
		NO_REFERENCE, NO_PRODUCT_PURL, BOM_LINK, RELEASE_ITSELF, OTHER_RELEASE, PRODUCT_WITHOUT_VERSION,
		NO_MATCHING_FINDING
	}

	/** Why apply did not write a requested row (3.5 step 2). */
	public enum ReleaseVexImportSkipReason { CHANGED_SINCE_PREVIEW, REFUSED }

	/** One row the person asks apply to write: the statement's position and the finding key. */
	public record ReleaseVexImportRowRef(int statementIndex, String findingKey) {}

	public record ReleaseVexImportPreview(String documentDigest, SourceFormat format, int statementsTotal,
			boolean boundExceeded, List<String> errorMessages, List<ReleaseVexImportRow> rows,
			List<ReleaseVexImportUnmatched> unmatched) {}

	public record ReleaseVexImportRow(int statementIndex, String statementHash, String findingKey, String findingId,
			String findingPurl, String statementFindingId, String productRef, String topProduct,
			VulnerabilitySeverity findingSeverity, boolean knownExploited, ReleaseVexImportCurrent current,
			AnalysisState state, AnalysisJustification justification, String details, boolean detailsTruncated,
			boolean detailsSuffixRemoved, VulnerabilitySeverity severity, ReleaseVexImportSeveritySource severityFrom,
			List<AnalysisResponse> responses, String recommendation, String workaround,
			DiscoveryMethod discoveryMethod, ReleaseVexImportMethodSource discoveryMethodFrom, RiskLevel riskLevel,
			List<RiskControl> controls, AnalysisScope targetScope, TrustAction verdict, String demotionReason,
			boolean needsAttestation, String refusal, Integer supersededBy, AnalysisScope shadowedBy,
			List<AssessmentGap> gaps, ReleaseVexImportChange change, List<String> translationNotes) {}

	public record ReleaseVexImportCurrent(UUID analysis, AnalysisScope scope, AnalysisState state,
			AnalysisJustification justification, DiscoveryMethod discoveryMethod) {}

	public record ReleaseVexImportUnmatched(int statementIndex, String findingId,
			ReleaseVexImportUnmatchedReason reason, String message, List<ReleaseVexImportUnmatchedRef> references) {}

	public record ReleaseVexImportUnmatchedRef(String productRef, String topProduct, ReleaseVexImportRefReason reason,
			boolean packageHasOtherFindings) {}

	public record ReleaseVexImportResult(UUID artifact, int applied, int staged, int attestationsDeferred,
			int errored, List<ReleaseVexImportSkip> skipped, List<String> errorMessages) {}

	public record ReleaseVexImportSkip(int statementIndex, String findingKey, ReleaseVexImportSkipReason reason,
			String message) {}
}
