/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.BuildCheck;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.EngineCheck;
import io.reliza.model.FindingType;
import io.reliza.model.KevSource;
import io.reliza.model.LocationType;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskLevel;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.service.kev.KevCatalogStateService.KevCatalogState;
import io.reliza.service.readiness.rules.CoverSummaryRule;
import io.reliza.service.readiness.rules.DeviceDatesRule;
import io.reliza.service.readiness.rules.EngineCheckRules;
import io.reliza.service.readiness.rules.FindingUnassessedRule;
import io.reliza.service.readiness.rules.KevAffectsDeviceRule;
import io.reliza.service.readiness.rules.KevUnassessedRule;
import io.reliza.service.readiness.rules.OptionalPartsOffRule;
import io.reliza.service.readiness.rules.OrgScopedAssessmentRule;
import io.reliza.service.readiness.rules.SupportClaimConflictRule;
import io.reliza.service.readiness.rules.UncontrolledRiskRule;
import io.reliza.service.readiness.rules.VendoredUndescribedRule;
import io.reliza.service.readiness.rules.VulnSbomNotAnalysedRule;

/**
 * FDAW-16 4.3: the readiness fixtures the unit and integration bases share. {@link #passingCheck} is the check a
 * fixture build carries: the ten engine checks PASS (passed 1, total 1), no component without an identifier,
 * verdict READY, and the given pin, which may be null for a seeded build without one.
 */
public final class ReadinessFixtures {

	public static final String CHECKER = "rearm-cli 26.10.15";
	/** The organization, the documented release, a branch and a component of the fixture records (FDAW-165 T-0). */
	public static final UUID ORG = new UUID(0L, 1L);
	public static final UUID RELEASE = new UUID(0L, 3L);
	public static final UUID BRANCH = new UUID(0L, 4L);
	public static final UUID COMPONENT = new UUID(0L, 5L);
	public static final ZonedDateTime RAN_AT = ZonedDateTime.of(2026, 11, 14, 9, 0, 0, 0, ZoneOffset.UTC);

	/**
	 * A literal engine report whose FDA scoring profile, under its older key {@code fda} (which CheckReportReader
	 * still reads beside {@code fda-premarket}), passes all ten REQUIRED checks and carries the INFO check, in the
	 * shape rebom's scoreBomProbe answers; what the integration bases' scoreBom stub answers by default.
	 */
	public static final String PASSING_REPORT = report("READY", 100, null);

	/**
	 * The FDA_PREMARKET kind's check profile as the readiness tests read with it (FDAW-264 T-2): fda-premarket, formerly
	 * fda. A literal here, so the readiness tests do not import the saas catalog (D-1); {@code PackageKindCatalogTest}
	 * pins that the catalog's equals it.
	 */
	public static final CheckReportReader.CheckProfile FDA_CHECK =
			new CheckReportReader.CheckProfile("fda-premarket", List.of("fda"));

	private ReadinessFixtures() {}

	/**
	 * The fourteen rules of FDAW-16 3.5, the three of FDAW-17 3.5, the support claim rule of FDAW-161 3.5 and the
	 * organization-wide assessment rule of FDAW-165 3.2, the SBOM analysis rule of FDAW-224 3.4 and the uncontrolled
	 * risk rule of FDAW-227 3.2, as the application declares them.
	 */
	public static List<ReadinessRule> rules() {
		List<ReadinessRule> rules = new ArrayList<>(EngineCheckRules.TABLE);
		rules.add(new VendoredUndescribedRule());
		rules.add(new CoverSummaryRule());
		rules.add(new DeviceDatesRule());
		rules.add(new OptionalPartsOffRule());
		rules.add(new KevUnassessedRule());
		rules.add(new FindingUnassessedRule());
		rules.add(new KevAffectsDeviceRule());
		rules.add(new SupportClaimConflictRule());
		rules.add(new OrgScopedAssessmentRule());
		rules.add(new VulnSbomNotAnalysedRule());
		rules.add(new UncontrolledRiskRule());
		return rules;
	}

	/** A synchronized CISA KEV catalog (FDAW-17 3.5 item 4): the state a usable catalog reads as. */
	public static final KevCatalogState USABLE_CATALOG = new KevCatalogState(KevSource.CISA,
			Instant.parse("2026-11-04T00:00:00Z"), Instant.parse("2026-11-05T06:00:00Z"));

	/** An assessment reading of no finding with a usable catalog: every assessment row passes on it. */
	public static AssessmentSnapshot noFindings(UUID release) {
		return new AssessmentSnapshot(release, List.of(), Optional.of(USABLE_CATALOG));
	}

	/**
	 * A history entry as FDAW-17 3.5 item 4 writes one: {@code (state, justification, details, responses,
	 * recommendation, workaround, discovery, risk, controls)}; null responses or controls are none. An exploitable
	 * entry also carries the residual risk conclusion (FDAW-162: ACCEPTABLE and {@link #RESIDUAL}) and, since
	 * FDAW-223, the update plan REGULAR_CYCLE, so the cases written before them keep their decisions; a case about the
	 * conclusion or the plan sets it on the entry.
	 */
	public static VulnAnalysisData.AnalysisHistory entry(AnalysisState state, AnalysisJustification justification,
			String details, List<AnalysisResponse> responses, String recommendation, String workaround,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory();
		e.setState(state);
		e.setJustification(justification);
		e.setDetails(details);
		e.setResponses(new ArrayList<>(null == responses ? List.of() : responses));
		e.setRecommendation(recommendation);
		e.setWorkaround(workaround);
		e.setDiscoveryMethod(discovery);
		e.setRiskLevel(risk);
		e.setControls(new ArrayList<>(null == controls ? List.of() : controls));
		if (AnalysisState.EXPLOITABLE == state) {
			e.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
			e.setResidualRiskRationale(RESIDUAL);
			// FDAW-223: an Acceptable conclusion needs an update plan (UPDATE_PLAN)
			e.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
		}
		return e;
	}

	/** The residual risk rationale of an exploitable fixture entry (FDAW-162). */
	public static final String RESIDUAL = "Reachable only on the service port, which the device closes.";

	/**
	 * One resolved line as FDAW-17 3.5 item 4 builds it: the finding's {@code knownExploited} is {@code kev}, the
	 * live answer (rule 0); the effective state is the entry's, or {@code groupState} without an entry; the record
	 * is a literal holding {@code entry} as its only history entry, or null without one, recorded for the fixture
	 * release ({@link #RELEASE}, FDAW-165 T-0). No source.
	 */
	public static ResolvedFinding line(String vulnId, String purl, AnalysisState groupState,
			VulnAnalysisData.AnalysisHistory entry, Boolean kev) {
		return line(vulnId, purl, groupState, entry, kev, AnalysisScope.RELEASE);
	}

	/**
	 * {@link #line(String, String, AnalysisState, VulnAnalysisData.AnalysisHistory, Boolean)} with the record at
	 * {@code scope}: ORG for the fixture organization, RELEASE for the fixture release, BRANCH and COMPONENT for
	 * {@link #BRANCH} and {@link #COMPONENT} (FDAW-165 T-0).
	 */
	public static ResolvedFinding line(String vulnId, String purl, AnalysisState groupState,
			VulnAnalysisData.AnalysisHistory entry, Boolean kev, AnalysisScope scope) {
		VulnerabilityDto finding = new VulnerabilityDto(purl, vulnId, null, Set.of(), Set.of(), Set.of(), groupState,
				null, null, null, null, null, null, null, kev);
		VulnAnalysisData record = null;
		if (null != entry) {
			UUID scopeUuid = switch (scope) {
				case ORG -> ORG;
				case RELEASE -> RELEASE;
				case BRANCH -> BRANCH;
				case COMPONENT -> COMPONENT;
				case RESOURCE_GROUP -> null;
			};
			record = VulnAnalysisData.createVulnAnalysisData(ORG, purl, null, LocationType.PURL, vulnId,
					List.of(), FindingType.VULNERABILITY, scope, scopeUuid, null, null, null, entry.getState(), null,
					null, null, null, null, WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, new UUID(0L, 2L), null));
			record.setAnalysisHistory(new ArrayList<>(List.of(entry)));
		}
		return new ResolvedFinding(finding, groupState, List.of(), record, entry,
				null == entry ? groupState : entry.getState());
	}

	public static ReadinessService service() {
		return new ReadinessService(rules());
	}

	public static BuildCheck passingCheck(ReleaseSbomRef pin) {
		List<EngineCheck> checks = EngineCheckRules.ENGINE_IDS.stream().map(id -> new EngineCheck(id, "PASS", 1, 1, 0))
				.toList();
		return new BuildCheck(CHECKER, "fda", RAN_AT, "READY", 100, checks, 0, 0, pin, 0);
	}

	/** {@link #passingCheck} with one engine check replaced by {@code failing}. */
	public static BuildCheck checkWith(ReleaseSbomRef pin, EngineCheck failing, String verdict) {
		List<EngineCheck> checks = EngineCheckRules.ENGINE_IDS.stream()
				.map(id -> id.equals(failing.id()) ? failing : new EngineCheck(id, "PASS", 1, 1, 0)).toList();
		return new BuildCheck(CHECKER, "fda", RAN_AT, verdict, 90, checks, 0, 0, pin, 0);
	}

	/** {@code c} with its count of dependency links ReARM inferred set to {@code links} (FDAW-160 3.4). */
	public static BuildCheck withInferredLinks(BuildCheck c, Integer links) {
		return new BuildCheck(c.checkerVersion(), c.profile(), c.ranAt(), c.verdict(), c.score(), c.checks(),
				c.unidentifiedComponents(), c.describableComponents(), c.releaseSbom(), links);
	}

	/**
	 * A CHECK_REPORT part as its generator writes it, without a pin: the run instant, no component without an
	 * identifier, and {@code engineReport} as the engine's report.
	 */
	public static byte[] part(String engineReport) {
		return ("{\"checkReportVersion\":1,\"ranAt\":\"2026-11-14T09:00:00Z\",\"rearmVersion\":\"test\","
				+ "\"releaseSbom\":null,\"unidentifiedComponents\":0,\"describableComponents\":0,\"engineReport\":"
				+ engineReport + "}").getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * An engine report with the ten REQUIRED checks PASS (passed 1, total 1) except {@code failingId}, which is FAIL
	 * 5 of 10 when set, and the INFO check NOT_ASSESSED.
	 */
	public static String report(String verdict, int score, String failingId) {
		StringBuilder checks = new StringBuilder();
		for (String id : EngineCheckRules.ENGINE_IDS) {
			boolean fails = id.equals(failingId);
			checks.append("{\"id\":\"").append(id).append("\",\"level\":\"REQUIRED\",\"status\":\"")
					.append(fails ? "FAIL" : "PASS").append("\",\"passed\":").append(fails ? 5 : 1).append(",\"total\":")
					.append(fails ? 10 : 1).append("},");
		}
		checks.append("{\"id\":\"fda.document.vulnerabilities\",\"level\":\"INFO\",\"status\":\"NOT_ASSESSED\",")
				.append("\"passed\":0,\"total\":0}");
		return "{\"reportVersion\":1,\"engine\":{\"name\":\"rearm-cli\",\"version\":\"26.10.15\"},\"profiles\":[{\"key\":"
				+ "\"fda\",\"verdict\":\"" + verdict + "\",\"score\":" + score + ",\"checks\":[" + checks + "]}]}";
	}
}
