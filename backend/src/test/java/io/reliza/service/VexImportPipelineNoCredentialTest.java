/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.OrganizationData;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * SAFE-1 design architecture-2 section 4.2 item 15 (REQ-110): {@code importPipeline(input, wu)}, the
 * supplier importer's entry, keeps its contract and applies no credential check. A VENDOR EXPLOITABLE
 * statement with no conflict and no severity change auto-accepts with no authority, recorded as an import
 * accepted with credential NONE. The existing {@code VexImportServiceTest} cases stay unchanged.
 */
class VexImportPipelineNoCredentialTest {

	@Test
	void aVendorExploitableAutoAcceptsWithNoAuthority() throws Exception {
		UUID org = UUID.randomUUID();
		UUID release = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		String purl = "pkg:npm/safe5-pipeline@1.0.0";
		WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();

		VexImportService svc = new VexImportService();
		svc.getOrganizationService = mock(GetOrganizationService.class);
		CdxVexParser parser = mock(CdxVexParser.class);
		CdxVexStatement stmt = new CdxVexStatement("CVE-2099-0000115", List.of(), List.of(purl),
				AnalysisState.EXPLOITABLE, null, null, null, null, List.of(), VulnerabilitySeverity.HIGH, "{}");
		when(parser.parse(any())).thenReturn(new VexParseResult(
				List.of(new VexParseEntry(stmt, List.of())), null, 0, List.of()));
		svc.cdxVexParser = parser;

		PurlReleaseResolver purlResolver = mock(PurlReleaseResolver.class);
		when(purlResolver.resolve(org, purl)).thenReturn(Set.of(release));
		SharedReleaseService srs = mock(SharedReleaseService.class);
		ReleaseData rd = mock(ReleaseData.class);
		when(rd.getComponent()).thenReturn(component);
		when(srs.getReleaseDataLight(release, org)).thenReturn(Optional.of(rd));
		PurlScopeMatcher matcher = new PurlScopeMatcher();
		matcher.purlReleaseResolver = purlResolver;
		matcher.scopeTargetResolver = new ScopeTargetResolver();
		matcher.scopeTargetResolver.sharedReleaseService = srs;
		svc.matcher = matcher;

		// no existing analysis and no canonical record: no conflict, no baseline, so no severity change
		svc.vulnAnalysisService = mock(VulnAnalysisService.class);
		svc.proposalRepository = mock(VexStatementProposalRepository.class);
		VulnerabilityRecordService records = mock(VulnerabilityRecordService.class);
		when(records.getByAlias(any(), any())).thenReturn(Optional.empty());
		svc.vulnerabilityRecordService = records;
		svc.verdictResolver = new ImportVerdictResolver();
		VexStatementProposalService proposals = mock(VexStatementProposalService.class);
		ArgumentCaptor<VexStatementProposalData> created = ArgumentCaptor.forClass(VexStatementProposalData.class);
		when(proposals.createProposal(created.capture(), any())).thenAnswer(inv -> inv.getArgument(0));
		when(proposals.accept(any(), isNull(), any(), any(), any())).thenAnswer(inv -> new VexStatementProposalData());
		svc.proposalService = proposals;

		VexImportInput input = new VexImportInput();
		input.setOrg(org);
		input.setSourceArtifact(UUID.randomUUID());
		input.setContent("{}");
		input.setFormat(SourceFormat.CDX_VEX);
		input.setIssuerClass(IssuerClass.VENDOR);
		input.setRestrictToRelease(release);
		input.setVexScope(AnalysisScope.COMPONENT);
		input.setVexImportMode(ImportMode.AUTO_ACCEPT);

		VexImportResult result = svc.importPipeline(input, wu);

		assertEquals(1, result.getProposalsAutoAccepted());
		assertEquals(0, result.getProposalsCreated(), "nothing staged");
		assertEquals(0, result.getProposalsDemoted());
		assertEquals(ImportOverrideOutcome.NONE, result.getOverrideOutcome());
		VexStatementProposalData candidate = created.getValue();
		assertEquals(IssuerClass.VENDOR, candidate.getIssuerClass());
		assertEquals(AnalysisScope.COMPONENT, candidate.getScope());
		assertEquals(component, candidate.getScopeUuid());
		assertNull(candidate.getDemotionReason(), "no NO_FINDING_ANALYSIS_WRITE without a credential check");
		verify(proposals).accept(eq(candidate.getUuid()), isNull(), eq(VexProposalAcceptedVia.IMPORT),
				eq(ImportCredential.NONE), eq(wu));
	}

	/** The supplier rig of {@link #aVendorExploitableAutoAcceptsWithNoAuthority}, for the FDAW-232 cases. */
	static final class SupplierRig {
		final UUID org = UUID.randomUUID();
		final UUID release = UUID.randomUUID();
		final UUID component = UUID.randomUUID();
		final String purl = "pkg:npm/fdaw232-pipeline@1.0.0";
		final WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();
		final VexImportService svc = new VexImportService();
		final VexStatementProposalService proposals = mock(VexStatementProposalService.class);
		final ArgumentCaptor<VexStatementProposalData> created = ArgumentCaptor.forClass(VexStatementProposalData.class);
		final GetOrganizationService orgs = mock(GetOrganizationService.class);

		SupplierRig(CdxVexStatement... statements) throws Exception {
			svc.getOrganizationService = orgs;
			CdxVexParser parser = mock(CdxVexParser.class);
			List<VexParseEntry> entries = new ArrayList<>();
			for (CdxVexStatement s : statements) entries.add(new VexParseEntry(s, List.of()));
			when(parser.parse(any())).thenReturn(new VexParseResult(entries, null, 0, List.of()));
			svc.cdxVexParser = parser;
			PurlReleaseResolver purlResolver = mock(PurlReleaseResolver.class);
			when(purlResolver.resolve(org, purl)).thenReturn(Set.of(release));
			SharedReleaseService srs = mock(SharedReleaseService.class);
			ReleaseData rd = mock(ReleaseData.class);
			when(rd.getComponent()).thenReturn(component);
			when(srs.getReleaseDataLight(release, org)).thenReturn(Optional.of(rd));
			PurlScopeMatcher matcher = new PurlScopeMatcher();
			matcher.purlReleaseResolver = purlResolver;
			matcher.scopeTargetResolver = new ScopeTargetResolver();
			matcher.scopeTargetResolver.sharedReleaseService = srs;
			svc.matcher = matcher;
			svc.vulnAnalysisService = mock(VulnAnalysisService.class);
			svc.proposalRepository = mock(VexStatementProposalRepository.class);
			VulnerabilityRecordService records = mock(VulnerabilityRecordService.class);
			when(records.getByAlias(any(), any())).thenReturn(Optional.empty());
			svc.vulnerabilityRecordService = records;
			svc.verdictResolver = new ImportVerdictResolver();
			when(proposals.createProposal(created.capture(), any())).thenAnswer(inv -> inv.getArgument(0));
			when(proposals.accept(any(), isNull(), any(), any(), any())).thenAnswer(inv -> new VexStatementProposalData());
			svc.proposalService = proposals;
		}

		void justificationMandatory() {
			OrganizationData od = mock(OrganizationData.class);
			OrganizationData.Settings settings = new OrganizationData.Settings();
			settings.setJustificationMandatory(true);
			when(od.getSettingsWithDefaults()).thenReturn(settings);
			when(orgs.getOrganizationData(org)).thenReturn(Optional.of(od));
		}

		VexImportResult run(IssuerClass issuer, ImportMode mode) throws Exception {
			VexImportInput input = new VexImportInput();
			input.setOrg(org);
			input.setSourceArtifact(UUID.randomUUID());
			input.setContent("{}");
			input.setFormat(SourceFormat.CDX_VEX);
			input.setIssuerClass(issuer);
			input.setRestrictToRelease(release);
			input.setVexScope(AnalysisScope.COMPONENT);
			input.setVexImportMode(mode);
			return svc.importPipeline(input, wu);
		}
	}

	/** FDAW-232 T-6: a supplier statement whose details break the free-text rule is errored, never proposed. */
	@Test
	void aSupplierStatementWithTooLongDetailsIsErrored() throws Exception {
		String purl = "pkg:npm/fdaw232-pipeline@1.0.0";
		CdxVexStatement bad = new CdxVexStatement("CVE-2099-0232001", List.of(), List.of(purl),
				AnalysisState.EXPLOITABLE, null, "d".repeat(20_001), null, null, List.of(), VulnerabilitySeverity.HIGH,
				"{\"n\":1}");
		SupplierRig rig = new SupplierRig(bad);

		VexImportResult result = rig.run(IssuerClass.VENDOR, ImportMode.AUTO_ACCEPT);

		assertEquals(1, result.getStatementsErrored());
		assertEquals(List.of("CVE-2099-0232001: The VEX details is longer than 20000 characters"),
				result.getErrorMessages());
		verify(rig.proposals, never()).createProposal(any(), any());
		verify(rig.proposals, never()).accept(any(), any(), any(), any(), any());
	}

	/** FDAW-232 T-6: with the setting on, a NOT_AFFECTED statement without justification stages, never accepted. */
	@Test
	void aSupplierNotAffectedWithoutJustificationStages() throws Exception {
		String purl = "pkg:npm/fdaw232-pipeline@1.0.0";
		CdxVexStatement na = new CdxVexStatement("CVE-2099-0232002", List.of(), List.of(purl),
				AnalysisState.NOT_AFFECTED, null, "not reachable", null, null, List.of(), VulnerabilitySeverity.HIGH,
				"{\"n\":2}");
		SupplierRig rig = new SupplierRig(na);
		rig.justificationMandatory();

		VexImportResult result = rig.run(IssuerClass.SELF, ImportMode.AUTO_ACCEPT);

		assertEquals(0, result.getProposalsAutoAccepted());
		assertEquals(1, result.getProposalsCreated());
		assertEquals("JUSTIFICATION_REQUIRED", rig.created.getValue().getDemotionReason());
		verify(rig.proposals, never()).accept(any(), any(), any(), any(), any());
	}
}
