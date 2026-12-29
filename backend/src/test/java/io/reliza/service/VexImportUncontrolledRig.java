/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.reliza.model.SourceFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.mockito.ArgumentCaptor;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * FDAW-227 T-24 / T-25: a {@link VexImportService} built by hand, as {@code VexImportServiceCheckOrderTest} builds it
 * (a real {@link ImportVerdictResolver}, mocked analysis service, matcher and proposal service), driven through the
 * supplier pipeline ({@link VexImportService#importPipeline}: no credential check) with SELF statements at COMPONENT
 * in AUTO_ACCEPT mode, a severity on each statement, so steps 1 to 5 let an {@code in_triage} through.
 */
final class VexImportUncontrolledRig {

	final UUID org = UUID.randomUUID();
	final UUID component = UUID.randomUUID();
	final UUID otherComponent = UUID.randomUUID();
	final String purl = "pkg:npm/fdaw227-gate@1.0.0";
	final WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();
	final VexImportService svc = new VexImportService();
	final CdxVexParser parser = mock(CdxVexParser.class);
	final PurlScopeMatcher matcher = mock(PurlScopeMatcher.class);
	final VulnAnalysisService vulnAnalysisService = mock(VulnAnalysisService.class);
	final VexStatementProposalService proposals = mock(VexStatementProposalService.class);
	final ArgumentCaptor<VexStatementProposalData> created = ArgumentCaptor.forClass(VexStatementProposalData.class);

	VexImportUncontrolledRig() throws Exception {
		svc.cdxVexParser = parser;
		svc.matcher = matcher;
		when(matcher.match(any(), any(), any(), any())).thenReturn(List.of(new MatchCandidate(AnalysisScope.COMPONENT,
				component)));
		svc.vulnAnalysisService = vulnAnalysisService;
		svc.proposalRepository = mock(VexStatementProposalRepository.class);
		VulnerabilityRecordService records = mock(VulnerabilityRecordService.class);
		when(records.getByAlias(any(), any())).thenReturn(Optional.empty());
		svc.vulnerabilityRecordService = records;
		svc.verdictResolver = new ImportVerdictResolver();
		when(proposals.createProposal(created.capture(), any())).thenAnswer(inv -> inv.getArgument(0));
		when(proposals.accept(any(), any(), any(), any(), any())).thenAnswer(inv -> new VexStatementProposalData());
		svc.proposalService = proposals;
		svc.getOrganizationService = mock(GetOrganizationService.class);
	}

	/** Every key's rows. */
	void rows(List<VulnAnalysisData> rows) {
		when(vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(any(), any(), any(), any())).thenReturn(rows);
	}

	/** A row of {@code org} at (scope, scopeUuid), with the residual risk conclusion given. */
	VulnAnalysisData row(UUID rowOrg, AnalysisScope scope, UUID scopeUuid, AnalysisState state,
			ResidualRiskAcceptability acceptability) {
		VulnAnalysisData r = VulnAnalysisData.createVulnAnalysisData(rowOrg, Utils.minimizePurl(purl), null,
				LocationType.PURL, "CVE-2099-0227001", null, FindingType.VULNERABILITY, scope, scopeUuid, null, null, null,
				state, null, null, null);
		r.setResidualRiskAcceptability(acceptability);
		return r;
	}

	/** An ORG row of the org, EXPLOITABLE with NOT_ACCEPTABLE. */
	VulnAnalysisData uncontrolledOrgRow() {
		return row(org, AnalysisScope.ORG, org, AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
	}

	CdxVexStatement statement(String cve, AnalysisState state, String details) {
		return new CdxVexStatement(cve, List.of(), List.of(purl), state, null, details, null, null, List.of(),
				VulnerabilitySeverity.HIGH, "{\"id\":\"" + cve + "\",\"detail\":\"" + details + "\"}");
	}

	/** Runs one document of {@code statements} through the supplier pipeline. */
	VexImportResult run(List<CdxVexStatement> statements) throws Exception {
		List<VexParseEntry> entries = new ArrayList<>();
		for (CdxVexStatement s : statements) entries.add(new VexParseEntry(s, List.of()));
		when(parser.parse(any())).thenReturn(new VexParseResult(entries, null, 0, List.of()));
		VexImportInput input = new VexImportInput();
		input.setOrg(org);
		input.setSourceArtifact(UUID.randomUUID());
		input.setContent("{}");
		input.setFormat(SourceFormat.CDX_VEX);
		input.setIssuerClass(IssuerClass.SELF);
		input.setVexScope(AnalysisScope.COMPONENT);
		input.setVexImportMode(ImportMode.AUTO_ACCEPT);
		return svc.importPipeline(input, wu);
	}

	List<VexStatementProposalData> proposals() {
		return created.getAllValues();
	}
}
