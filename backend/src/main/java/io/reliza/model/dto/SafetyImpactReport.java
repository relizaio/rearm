/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AwarenessSource;
import io.reliza.model.ConcluderKind;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import io.reliza.service.SafetyContextViewPolicy.LevelSummary;

/**
 * The Safety impact report of a release (SAFE-73 architecture 3.3, SAFE-78 3.7): what the release declares
 * about safety levels (section 1, the device picture), what changed since its baseline (section 2), the
 * findings on parts with a declared level (section 3) and the decisions recorded on them (section 4). One
 * record is both the GraphQL type of the page and the JSON download, so the two cannot drift. It is
 * computed on read for one caller and never stored. Every timestamp is a UTC instant string
 * (ISO_INSTANT, ending in Z), never a date-time object, so the JSON holds strings as GraphQL does.
 * Absent values are written as JSON null, so readers see a fixed key set.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@JsonPropertyOrder({"release", "generatedAt", "recordNote", "devicePicture", "changes", "findings", "decisions"})
public record SafetyImpactReport(ReleaseRef release, String generatedAt, String recordNote,
		DevicePicture devicePicture, Changes changes, Findings findings, Decisions decisions) {

	/** Which baseline was picked (3.2.1). */
	public enum SafetyImpactBaselineKind {
		/** The latest earlier release with a finalized FDA premarket package version. */
		FDA_PACKAGE,
		/** The previous release on the same branch. */
		PREVIOUS_RELEASE,
		/** No baseline. */
		NONE
	}

	/** Whether the caller may read the baseline release (3.4 step 5). */
	public enum SafetyImpactBaselineVisibility { VISIBLE, NOT_VISIBLE, NONE }

	/** Why there is no baseline. */
	public enum SafetyImpactNoBaselineReason {
		/** No earlier non-cancelled release on the branch and no qualifying package. */
		NO_EARLIER_RELEASE,
		/** The release is cancelled, so it has no previous release on its branch, and no qualifying package. */
		RELEASE_CANCELLED
	}

	/** Where the baseline instant comes from (3.2.1). */
	public enum SafetyImpactBaselineInstantSource {
		/** The finalize time of the package version. */
		PACKAGE_FINALIZED,
		/** The creation time of the baseline release. */
		RELEASE_CREATED
	}

	/** The change of one compared key (3.2.2), declared in the order change rows are grouped. */
	public enum SafetyImpactChange {
		REMOVED, LOWERED, LEVEL_CHANGED, DECIDED_AFTER_BASELINE, RAISED, ADDED, DECLARER_CHANGED,
		PACKAGE_VERSION_CHANGED
	}

	/** Who declared a level, from the record's effective issuer class (3.2). */
	public enum SafetyImpactDeclarer { SELF_DECLARED, SUPPLIER_DECLARED }

	/**
	 * How a finding row is grouped and sorted (SAFE-78 3.2), declared in the order the groups are listed. A
	 * sort only, never a conclusion.
	 */
	public enum SafetyImpactFindingGroup { NEEDS_SAFETY_IMPACT_REVIEW, INVESTIGATE_FIRST, CONTEXT }

	/** Whether the findings of the release could be read (SAFE-78 3.2, failure). */
	public enum SafetyImpactReadStatus { READ, NOT_READ }

	/** What a decision row records (SAFE-78 3.3). */
	public enum SafetyImpactDecisionStatus { NO_CONCLUSION, RECONFIRMATION_NEEDED, CONCLUDED }

	/** The release the report is about. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"uuid", "version", "componentName", "productView", "createdAt"})
	public record ReleaseRef(UUID uuid, String version, String componentName, boolean productView,
			String createdAt) {}

	/** Section 1: the levels the release declares, with the completeness of the device view. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"manufacturerClassVisible", "manufacturerClasses", "summary", "parts", "partsTotal",
		"partsTruncated", "pendingLevelCount", "complete", "incompleteReasons", "constituentReleaseCount",
		"evaluatedReleaseCount", "hiddenReleaseCount", "hiddenLevelCount", "inventoryComponentCount",
		"undeclaredComponentCount", "selfComponentCount", "selfUndeclaredComponentCount"})
	public record DevicePicture(boolean manufacturerClassVisible, List<ManufacturerClass> manufacturerClasses,
			List<LevelSummary> summary, List<Part> parts, int partsTotal, boolean partsTruncated,
			int pendingLevelCount, boolean complete, List<SafetyViewIncompleteReason> incompleteReasons,
			int constituentReleaseCount, int evaluatedReleaseCount, int hiddenReleaseCount, int hiddenLevelCount,
			Integer inventoryComponentCount, Integer undeclaredComponentCount, Integer selfComponentCount,
			Integer selfUndeclaredComponentCount) {}

	/** The current manufacturer class of one scheme; reason and risk file reference are never copied. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"scheme", "level", "declaredAt"})
	public record ManufacturerClass(String scheme, String level, String declaredAt) {}

	/** One shown level of the device view. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"packageKey", "purl", "schemeKey", "blueprintRefId", "assetRefId", "level", "levelRank",
		"carried", "declarer", "declarerText", "release"})
	public record Part(String packageKey, String purl, String schemeKey, String blueprintRefId, String assetRefId,
			String level, Integer levelRank, boolean carried, SafetyImpactDeclarer declarer, String declarerText,
			PartRelease release) {}

	/** The constituent release a part is shown on. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"uuid", "version", "componentName"})
	public record PartRelease(UUID uuid, String version, String componentName) {}

	/**
	 * Section 2. Every field but {@code baselineVisibility} is null when the baseline is NOT_VISIBLE;
	 * for NONE every field but {@code baselineKind}, {@code baselineVisibility} and
	 * {@code noBaselineReason} is null. {@code rows} is empty unless VISIBLE.
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"baselineKind", "baselineVisibility", "noBaselineReason", "baselineRelease",
		"baselinePackageVersion", "baselineInstant", "baselineInstantSource", "baselineComplete",
		"baselineIncompleteReasons", "changesComplete", "comparedComponentCount", "notComparedComponentCount",
		"notComparedReasons", "rows", "rowsTotal", "rowsTruncated", "unchangedCount"})
	public record Changes(SafetyImpactBaselineKind baselineKind, SafetyImpactBaselineVisibility baselineVisibility,
			SafetyImpactNoBaselineReason noBaselineReason, BaselineRelease baselineRelease,
			Integer baselinePackageVersion, String baselineInstant,
			SafetyImpactBaselineInstantSource baselineInstantSource, Boolean baselineComplete,
			List<SafetyViewIncompleteReason> baselineIncompleteReasons, Boolean changesComplete,
			Integer comparedComponentCount, Integer notComparedComponentCount,
			List<SafetyViewIncompleteReason> notComparedReasons, List<ChangeRow> rows, Integer rowsTotal,
			Boolean rowsTruncated, Integer unchangedCount) {}

	/** The baseline release, named only to a caller who may read it. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"uuid", "version", "createdAt"})
	public record BaselineRelease(UUID uuid, String version, String createdAt) {}

	/** One changed key: the component, package line, change and both sides. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"componentName", "packageKey", "schemeKey", "blueprintRefId", "assetRefId", "change",
		"changeText", "decidedAfterBaseline", "before", "after"})
	public record ChangeRow(String componentName, String packageKey, String schemeKey, String blueprintRefId,
			String assetRefId, SafetyImpactChange change, String changeText, boolean decidedAfterBaseline, Side before,
			Side after) {}

	/** One side of a change row: its entries in evidence order, cut at the entry cap. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"entries", "entriesTotal", "entriesTruncated"})
	public record Side(List<Entry> entries, int entriesTotal, boolean entriesTruncated) {}

	/** One shown level of a side. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"purl", "level", "levelRank", "declarer", "declarerText"})
	public record Entry(String purl, String level, Integer levelRank, SafetyImpactDeclarer declarer,
			String declarerText) {}

	/**
	 * Section 3: the finding lines of the release on parts with a shown level. When NOT_READ, rows is empty
	 * and the counts are null.
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"status", "rows", "rowsTotal", "rowsTruncated", "hiddenFindingCount"})
	public record Findings(SafetyImpactReadStatus status, List<Finding> rows, Integer rowsTotal, Boolean rowsTruncated,
			Integer hiddenFindingCount) {}

	/** One finding line on parts with a shown level; the analysis values are the line's. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"vulnId", "purl", "severity", "severityAssessed", "knownExploited", "analysisState",
		"sourceState", "justification", "group", "groupText", "levels", "levelsTotal", "levelsTruncated",
		"supplierDeclaredOnly"})
	public record Finding(String vulnId, String purl, VulnerabilitySeverity severity, Boolean severityAssessed,
			boolean knownExploited, AnalysisState analysisState, AnalysisState sourceState,
			AnalysisJustification justification, SafetyImpactFindingGroup group, String groupText,
			List<FindingLevel> levels, int levelsTotal, boolean levelsTruncated, boolean supplierDeclaredOnly) {}

	/** One distinct level of the shown parts a finding line joins. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"schemeKey", "level", "levelRank", "declarer", "declarerText"})
	public record FindingLevel(String schemeKey, String level, Integer levelRank, SafetyImpactDeclarer declarer,
			String declarerText) {}

	/**
	 * Section 4: one decision row per finding row, open decisions first, and the levels uploaded on the release
	 * that wait for review. When NOT_READ, rows is empty and its counts are null; the pending levels are listed.
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"status", "rows", "rowsTotal", "rowsTruncated", "pendingLevels", "pendingLevelsTotal",
		"pendingLevelsTruncated"})
	public record Decisions(SafetyImpactReadStatus status, List<Decision> rows, Integer rowsTotal,
			Boolean rowsTruncated, List<PendingLevel> pendingLevels, int pendingLevelsTotal,
			boolean pendingLevelsTruncated) {}

	/**
	 * The decision recorded on one finding line: the residual risk conclusion and its update plan, who recorded
	 * it (the name stored with the conclusion, never looked up) and when, and the awareness date. No free text.
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"vulnId", "purl", "analysisState", "sourceState", "group", "status", "statusText",
		"conclusion", "conclusionText", "updatePlan", "updatePlanText", "concludedByKind", "concludedByName",
		"concludedByText", "concludedAt", "conclusionDerived", "reconfirmationNeeded", "awarenessAt",
		"awarenessSource", "recordScope"})
	public record Decision(String vulnId, String purl, AnalysisState analysisState, AnalysisState sourceState,
			SafetyImpactFindingGroup group, SafetyImpactDecisionStatus status, String statusText,
			ResidualRiskAcceptability conclusion, String conclusionText, PatchDisposition updatePlan,
			String updatePlanText, ConcluderKind concludedByKind, String concludedByName, String concludedByText,
			String concludedAt, Boolean conclusionDerived, boolean reconfirmationNeeded, String awarenessAt,
			AwarenessSource awarenessSource, AnalysisScope recordScope) {}

	/** One level uploaded on the release that waits for review: kept fields only. */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@JsonPropertyOrder({"purl", "schemeKey", "blueprintRefId", "assetRefId", "level", "levelRank", "declarer",
		"declarerText", "levelChange"})
	public record PendingLevel(String purl, String schemeKey, String blueprintRefId, String assetRefId, String level,
			Integer levelRank, SafetyImpactDeclarer declarer, String declarerText, LevelChange levelChange) {}
}
