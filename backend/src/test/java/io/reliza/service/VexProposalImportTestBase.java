/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponent;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.MetricsVulnerabilityTestBase;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * Real-database fixtures for the VEX import rows of the proposal dedupe and the import's bound: an
 * organization of the test's own with one component and one release, the release's inventory
 * written as the inventory lookup reads it (sbom component, artifact component, release index),
 * CycloneDX and OpenVEX documents, the two entries (the pipeline and the upload's dispatch), and
 * readers of the proposals and analyses an artifact left. The three limits of the import are
 * fields of the shared service bean: a row sets them through {@link #limit} and every one is put
 * back after each test.
 */
public abstract class VexProposalImportTestBase extends MetricsVulnerabilityTestBase {

	protected static final String MAX_PROPOSALS = "maxProposals";
	protected static final String MAX_PROPOSAL_CHARS = "maxProposalChars";
	protected static final String MAX_DEDUPE_READ_CHARS = "maxDedupeReadChars";
	private static final List<String> LIMITS = List.of(MAX_PROPOSALS, MAX_PROPOSAL_CHARS, MAX_DEDUPE_READ_CHARS);

	@Autowired protected VexImportService vexImportService;
	@Autowired protected VexStatementProposalService proposalService;
	@Autowired protected VexStatementProposalRepository proposalRepository;
	@Autowired protected CdxVexParser cdxVexParser;
	@Autowired protected OpenVexParser openVexParser;
	@Autowired protected SbomComponentRepository sbomComponentRepository;
	@Autowired protected SbomComponentService sbomComponentService;
	@Autowired protected ArtifactSbomComponentRepository artifactSbomComponentRepository;
	@Autowired protected ReleaseArtifactIndexRepository releaseArtifactIndexRepository;

	private Map<String, Object> savedLimits;

	/** An organization of the test's own, its component and one release of it. */
	protected record Fixture(UUID org, UUID component, UUID release) {}

	@BeforeEach
	void saveLimits() {
		Object target = AopTestUtils.getTargetObject(vexImportService);
		savedLimits = LIMITS.stream().collect(Collectors.toMap(n -> n, n -> ReflectionTestUtils.getField(target, n)));
	}

	@AfterEach
	void restoreLimits() {
		resetLimits();
	}

	/** Puts the three limits back to what they were before the test. */
	protected void resetLimits() {
		Object target = AopTestUtils.getTargetObject(vexImportService);
		savedLimits.forEach((n, v) -> ReflectionTestUtils.setField(target, n, v));
	}

	/** Sets one limit of the shared import bean; {@link #restoreLimits} puts it back. */
	protected void limit(String name, long value) {
		Object target = AopTestUtils.getTargetObject(vexImportService);
		ReflectionTestUtils.setField(target, name, value);
	}

	/** All three limits at 0. */
	protected void limitsAtZero() {
		LIMITS.forEach(n -> limit(n, 0L));
	}

	/** A new organization with one component and one release, and the release's inventory. */
	protected Fixture fixture(String... inventoryPurls) throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		ComponentAndBranch cb = component(org, ComponentType.COMPONENT);
		UUID release = release(org, cb, List.of(), List.of());
		Fixture f = new Fixture(org, cb.component().getUuid(), release);
		inventory(f, inventoryPurls);
		return f;
	}

	/**
	 * Writes the release's inventory: one sbom component per purl, referenced by a canonical BOM
	 * that the release indexes. With no purl the release still gets an index row, so the upload's
	 * precondition (the release has an inventory) holds.
	 */
	protected void inventory(Fixture f, String... purls) {
		UUID canonical = UUID.randomUUID();
		for (String purl : purls) {
			UUID component = sbomComponentService.searchSbomComponentByPurl(purl, f.org());
			if (component == null) {
				SbomComponent sc = new SbomComponent();
				sc.setOrg(f.org());
				sc.setCanonicalPurl(Utils.canonicalizePurl(purl));
				component = sbomComponentRepository.save(sc).getUuid();
			}
			ArtifactSbomComponent asc = new ArtifactSbomComponent();
			asc.setOrg(f.org());
			asc.setCanonicalArtifactUuid(canonical);
			asc.setSbomComponentUuid(component);
			asc.setExactPurl(purl);
			asc.setParents(new ArrayList<>());
			artifactSbomComponentRepository.save(asc);
		}
		ReleaseArtifactIndex rai = new ReleaseArtifactIndex();
		rai.setOrg(f.org());
		rai.setReleaseUuid(f.release());
		rai.setCanonicalArtifactUuid(canonical);
		releaseArtifactIndexRepository.save(rai);
	}

	protected static String purl(String name) {
		return "pkg:npm/vex-dedupe-" + name + "@1.0.0";
	}

	protected static List<String> purls(String prefix, int count) {
		List<String> out = new ArrayList<>(count);
		for (int i = 0; i < count; i++) out.add(purl(prefix + i));
		return out;
	}

	/**
	 * One CycloneDX vulnerability entry: {@code analysis} is the JSON of its analysis block,
	 * {@code extra} more members of the entry (each with a trailing comma), and the entry names
	 * {@code purls} in its affects list. It carries a HIGH rating.
	 */
	protected static String cdxEntry(String vulnId, String analysis, String extra, List<String> purls) {
		String affects = purls.stream().map(p -> "{\"ref\":\"" + p + "\"}").collect(Collectors.joining(","));
		return "{\"id\":\"" + vulnId + "\",\"ratings\":[{\"severity\":\"high\"}]," + extra
				+ "\"analysis\":" + analysis + ",\"affects\":[" + affects + "]}";
	}

	/** A NOT_AFFECTED entry with a rating and no justification. */
	protected static String notAffected(String vulnId, List<String> purls) {
		return cdxEntry(vulnId, "{\"state\":\"not_affected\"}", "", purls);
	}

	/** A CycloneDX VEX document of the given vulnerability entries. */
	protected static String cdx(String... entries) {
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":["
				+ String.join(",", entries) + "]}";
	}

	/** s: the length of the first statement's text as the CycloneDX parser bean gives it. */
	protected int cdxTextLength(String document) {
		return cdxVexParser.parse(document).entries().get(0).statement().rawJson().length();
	}

	/** A pipeline input for the release of {@code f}, restricted to that release. */
	protected static VexImportInput pipelineInput(Fixture f, UUID artifact, String document, AnalysisScope scope,
			ImportMode mode, IssuerClass issuer) {
		VexImportInput input = new VexImportInput();
		input.setOrg(f.org());
		input.setSourceArtifact(artifact);
		input.setContent(document);
		input.setFormat(SourceFormat.CDX_VEX);
		input.setIssuerClass(issuer);
		input.setRestrictToRelease(f.release());
		input.setVexScope(scope);
		input.setVexImportMode(mode);
		return input;
	}

	protected VexImportResult pipeline(VexImportInput input) throws RelizaException {
		return vexImportService.importPipeline(input, WU);
	}

	/** The upload's entry: {@code document} uploaded to the release of {@code f} as {@code artifact}. */
	protected ImportSummary upload(Fixture f, UUID artifact, BomFormat format, AnalysisScope scope, ImportMode mode,
			String document) throws RelizaException {
		ArtifactDto dto = ArtifactDto.builder().bomFormat(format).importScope(scope).importMode(mode).build();
		ReleaseData rd = sharedReleaseService.getReleaseData(f.release(), f.org()).orElseThrow();
		return vexImportService.dispatch(artifact, dto, rd, ImportOrigin.of(ArtifactBelongsTo.RELEASE, rd, null, Set.of()),
				document.getBytes(StandardCharsets.UTF_8), SafetyContextImportTestBase.HOLDS_FAW, WU);
	}

	protected ImportSummary uploadCdx(Fixture f, UUID artifact, AnalysisScope scope, String document)
			throws RelizaException {
		return upload(f, artifact, BomFormat.CYCLONEDX, scope, ImportMode.STAGE, document);
	}

	/** The proposals of an artifact, read through the repository. */
	protected List<VexStatementProposalData> proposalsOf(UUID artifact) {
		return proposalRepository.findBySourceArtifact(artifact.toString()).stream()
				.map(VexStatementProposalData::dataFromRecord).toList();
	}

	protected static List<VexStatementProposalData> withStatus(Collection<VexStatementProposalData> rows,
			ProposalStatus status) {
		return rows.stream().filter(p -> p.getStatus() == status).toList();
	}

	protected static Set<String> locationsOf(Collection<VexStatementProposalData> rows) {
		return rows.stream().map(VexStatementProposalData::getLocation).collect(Collectors.toCollection(TreeSet::new));
	}

	/** The location a proposal stores for a purl. */
	protected static String location(String purl) {
		return Utils.minimizePurl(purl);
	}

	protected static Set<String> minimized(Collection<String> purls) {
		return purls.stream().map(Utils::minimizePurl).collect(Collectors.toCollection(TreeSet::new));
	}

	/** The proposal uuids of an artifact with their status, to compare before and after an import. */
	protected Map<UUID, ProposalStatus> statesOf(UUID artifact) {
		return proposalsOf(artifact).stream()
				.collect(Collectors.toMap(VexStatementProposalData::getUuid, VexStatementProposalData::getStatus));
	}

	/** How many analyses the organization holds, by native SQL. */
	protected long analysesOf(UUID org) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.vuln_analysis WHERE record_data->>'org' = ?",
				Long.class, org.toString());
	}

	/** What the organization and an artifact held before an import, to check a refusal wrote nothing. */
	protected record Before(Map<UUID, ProposalStatus> proposals, long analyses) {}

	protected Before before(Fixture f, UUID artifact) {
		return new Before(statesOf(artifact), analysesOf(f.org()));
	}

	/**
	 * A refusal: the upload returned, every count of its summary is 0, its messages are exactly the
	 * constant, and the artifact and the organization hold what they held before.
	 */
	protected void assertRefused(ImportSummary s, Fixture f, UUID artifact, Before before) {
		assertEquals(0, s.getStatementsTotal(), "statementsTotal");
		assertEquals(0, s.getProposalsCreated(), "proposalsCreated");
		assertEquals(0, s.getProposalsAutoAccepted(), "proposalsAutoAccepted");
		assertEquals(0, s.getProposalsAutoRejected(), "proposalsAutoRejected");
		assertEquals(0, s.getAttestationsDeferred(), "attestationsDeferred");
		assertEquals(0, s.getStatementsUnmatched(), "statementsUnmatched");
		assertEquals(0, s.getStatementsErrored(), "statementsErrored");
		assertEquals(List.of(VexImportService.BOUND_EXCEEDED_MESSAGE), s.getErrorMessages(), "errorMessages");
		assertEquals(before.proposals(), statesOf(artifact), "the artifact's proposals");
		assertEquals(before.analyses(), analysesOf(f.org()), "the organization's analyses");
	}

	/** An import the bound let through: the constant is not among its messages. */
	protected static void assertNotRefused(ImportSummary s) {
		if (s.getErrorMessages() == null) return;
		assertNull(s.getErrorMessages().stream().filter(VexImportService.BOUND_EXCEEDED_MESSAGE::equals)
				.findFirst().orElse(null), "not refused");
	}
}
