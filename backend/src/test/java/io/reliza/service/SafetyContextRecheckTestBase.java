/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.repositories.AuditRepository;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextRecordRepository;

/**
 * Shared rig of the SAFE-3 recheck integration tests (architecture-5 4.2, 4.4): SAFE-5's rig of real
 * organizations, components, branches, releases, users and keys, so that the authority recorded at
 * upload and the stored credential's answer at recheck (REQ-307, REQ-322) come from real principals.
 * The release inventory ({@link SbomComponentService}) is the only mock: each test sets per release
 * whether the reconcile is pending and which purls the settled inventory holds, then calls the
 * recheck entry points itself (the drain that calls them in production is mocked away). Extending
 * the SAFE-5 rig without new bean overrides keeps one Spring context for both.
 */
abstract class SafetyContextRecheckTestBase extends SafetyContextImportAuthorityTestBase {

	protected static final String PUMP_NEXT = "pkg:generic/acme/acme-pump-firmware@3.3.0";
	protected static final String NOT_YET = "pkg:npm/not-yet@1.0.0";
	protected static final String IEC_62304 = "IEC-62304";
	protected static final String IEC_61508 = "IEC-61508";
	protected static final String WAITING = "Waiting for the release's SBOM to finish processing";
	protected static final String NOT_IN_SBOM = "Component not in the release SBOM";
	protected static final String NOT_IN_SBOM_AFTER = "Component not in the release SBOM after its last processing";
	protected static final String RELEASE_GONE = "The release no longer exists";
	protected static final String IDENTICAL = "Identical to the level already accepted";
	protected static final UUID AUTO_USER = WhoUpdated.getAutoWhoUpdated().getLastUpdatedBy();

	@Autowired protected SafetyContextRecheckService recheck;
	@Autowired protected SafetyContextProposalRepository proposalRepository;
	@Autowired protected SafetyContextRecordRepository recordRepository;
	@Autowired protected AuditRepository auditRepository;
	@Autowired protected JdbcTemplate jdbc;
	@Autowired protected TransactionTemplate transactionTemplate;

	/** Inventory component uuids per release and purl, stable across inventory changes. */
	private final Map<UUID, Map<String, UUID>> components = new ConcurrentHashMap<>();

	/** Any release the test did not set reads as settled and empty (rows other tests left behind). */
	@BeforeEach
	void settledEmptyInventoryByDefault() {
		when(sbomComponentService.resolveReleaseComponentPurls(any()))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(null, Map.of(), Map.of(), false, 0));
	}

	// ---------- inventories ----------

	/** The inventory component of {@code purl} on {@code release}. */
	protected UUID componentOf(UUID release, String purl) {
		return components.computeIfAbsent(release, k -> new ConcurrentHashMap<>()).computeIfAbsent(purl, k -> UUID.randomUUID());
	}

	protected UUID componentOf(World w, String purl) {
		return componentOf(w.release(), purl);
	}

	/** The release's inventory: {@code purls}, its reconcile queued when {@code pending}. */
	protected void inventory(UUID org, UUID release, boolean pending, String... purls) {
		inventory(org, release, pending, 0, purls);
	}

	/** {@link #inventory(UUID, UUID, boolean, String...)} with {@code notAnalysable} BOM documents left unread (SAFE-36). */
	protected void inventory(UUID org, UUID release, boolean pending, int notAnalysable, String... purls) {
		Map<UUID, String> byComponent = new LinkedHashMap<>();
		for (String purl : purls) byComponent.put(componentOf(release, purl), purl);
		when(sbomComponentService.resolveReleaseComponentPurls(eq(release)))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, byComponent, Map.of(), pending, notAnalysable));
	}

	protected void pending(World w, String... purls) {
		inventory(w.org(), w.release(), true, purls);
	}

	protected void settle(World w, String... purls) {
		inventory(w.org(), w.release(), false, purls);
	}

	/** SAFE-36: a settled inventory of {@code purls} beside {@code count} BOM documents ReARM could not analyse. */
	protected void settleNotAnalysable(World w, int count, String... purls) {
		inventory(w.org(), w.release(), false, count, purls);
	}

	/** A settled inventory that lists {@code purl} under two components. */
	protected void settleAmbiguous(World w, String purl) {
		Map<UUID, String> byComponent = new LinkedHashMap<>();
		byComponent.put(UUID.randomUUID(), purl);
		byComponent.put(UUID.randomUUID(), purl);
		when(sbomComponentService.resolveReleaseComponentPurls(eq(w.release())))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(w.org(), byComponent, Map.of(), false, 0));
	}

	/** A new world of {@code org} whose release's reconcile is queued, its previous inventory {@code purls}. */
	protected World pendingWorld(UUID org, String... purls) throws RelizaException {
		World w = world(org);
		pending(w, purls);
		return w;
	}

	// ---------- principals ----------

	protected Principal fawUser(World w) throws RelizaException {
		return principal("org FAW user", w, orgFawUser(w.org()));
	}

	/** A user holding component READ_WRITE with Finding Analysis write on the world's component only. */
	protected UserData componentFawUser(World w) throws RelizaException {
		return user(w.org(), PermissionScope.COMPONENT, w.component().getUuid(), PermissionType.READ_WRITE,
			PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE);
	}

	protected static PermissionDto componentFaw(World w) {
		return componentGrant(w, PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE);
	}

	/** A FREEFORM key with {@code perms} and one usable secret, so it can authenticate (REQ-322). */
	protected ApiKey usableFreeformKey(World w, PermissionDto... perms) throws RelizaException {
		ApiKey k = freeformKey(w, perms);
		apiKeyService.addApiKeySecret(k.getUuid(), null, WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	/** Replaces the key's grants with {@code perms}. */
	protected void grant(ApiKey k, PermissionDto... perms) throws RelizaException {
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), null, List.of(perms), WU);
	}

	// ---------- documents ----------

	/** One level of one asset: asset refId, component purl, scheme, level. */
	protected record Level(String asset, String purl, String scheme, String level) {}

	protected static Level pumpAt(String level) {
		return new Level("asset-pump", PUMP, IEC_62304, level);
	}

	protected static Level tlsAt(String level) {
		return new Level("asset-tls", TLS, IEC_61508, level);
	}

	/** A CycloneDX 2.0 safety document of {@code levels} with a fresh serial number (a new document hash). */
	protected static String doc(Level... levels) {
		return doc(UUID.randomUUID().toString(), List.of(levels));
	}

	/** {@link #doc(Level...)} with a given serial: the same serial and levels give the same document hash. */
	protected static String doc(String serial, List<Level> levels) {
		Map<String, String> refs = new LinkedHashMap<>();
		for (Level l : levels) refs.computeIfAbsent(l.purl(), p -> "comp-" + refs.size());
		String comps = refs.entrySet().stream().map(e -> """
			{"refId":"%s","type":"firmware","name":"%s","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}"""
			.formatted(e.getValue(), e.getValue(), e.getKey())).collect(Collectors.joining(","));
		String assets = levels.stream().map(l -> """
			{"refId":"%s","name":"%s","componentRef":"%s","classification":{"safetyIntegrityLevels":[{"scheme":"%s","level":"%s"}]}}"""
			.formatted(l.asset(), l.asset(), refs.get(l.purl()), l.scheme(), l.level())).collect(Collectors.joining(","));
		return """
			{"specFormat":"CycloneDX","specVersion":"2.0","serialNumber":"urn:uuid:%s","version":1,
			 "definitions":{"components":[%s]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[%s]}]}"""
			.formatted(serial, comps, assets);
	}

	// ---------- uploads ----------

	/** A SELF upload (release binding) at COMPONENT scope in AUTO_ACCEPT mode, as its own artifact. */
	protected ImportSummary upload(World w, Principal p, String json) throws RelizaException {
		return upload(w, p, json, AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, UUID.randomUUID());
	}

	/**
	 * {@link SafetyContextImportService#dispatch} as the upload paths call it: the origin from
	 * {@link ReleaseService#importOrigin} ({@code belongsTo} null reads THIRD_PARTY) and a real
	 * principal's authority. A second call with the same {@code artifact} models an in-place
	 * replacement (SAFE-5 {@code ReleaseDatafetcher.addArtifactManual}, {@code artifactUuid} kept).
	 */
	protected ImportSummary upload(World w, Principal p, String json, AnalysisScope scope, ArtifactBelongsTo belongsTo,
			ImportMode mode, UUID artifact) throws RelizaException {
		ArtifactDto dto = ArtifactDto.builder().type(ArtifactType.SAFETY_CONTEXT).importScope(scope).importMode(mode).build();
		ImportSummary s = handler.dispatch(artifact, dto, w.rd(), releaseService.importOrigin(belongsTo, w.rd(), null),
			json.getBytes(StandardCharsets.UTF_8), p.authority(), p.wu());
		assertEquals(0, s.getStatementsErrored(), p.name() + ": " + s.getErrorMessages());
		return s;
	}

	// ---------- reads ----------

	/** Every proposal uploaded on the world's release, any scope and status. */
	protected List<SafetyContextProposalData> rows(World w) {
		return safetyContextService.listProposalsForRelease(w.org(), w.release(), SafetyContextService.MAX_PAGE, 0);
	}

	/** The one proposal on the world's release for {@code purl}. */
	protected SafetyContextProposalData rowOf(World w, String purl) {
		List<SafetyContextProposalData> found = rows(w).stream().filter(p -> purl.equals(p.getComponentPurl())).toList();
		assertEquals(1, found.size(), "one proposal for " + purl);
		return found.get(0);
	}

	/** The proposals on the world's release uploaded by {@code uploader}. */
	protected List<SafetyContextProposalData> rowsBy(World w, UUID uploader) {
		return rows(w).stream().filter(p -> uploader.equals(p.getUploadedBy())).toList();
	}

	protected SafetyContextProposalData reread(SafetyContextProposalData p) {
		return safetyContextService.getProposal(p.getUuid()).orElseThrow();
	}

	protected SafetyContextRecordData record(UUID uuid) {
		return safetyContextService.getRecord(uuid).orElseThrow();
	}

	protected Optional<SafetyContextRecordData> activeAt(SafetyContextProposalData p) {
		return safetyContextService.findActiveAtIdentity(p);
	}

	protected int revision(SafetyContextProposalData p) {
		return proposalRepository.findById(p.getUuid()).orElseThrow().getRevision();
	}

	protected int recordRevision(UUID record) {
		return recordRepository.findById(record).orElseThrow().getRevision();
	}

	protected int proposalAudits(UUID proposal) {
		return auditRepository.retrieveAuditRecordsForEntity(TableName.SAFETY_CONTEXT_PROPOSAL.toString(),
			proposal.toString(), "1000", "0").size();
	}

	protected int recordAudits(UUID record) {
		return auditRepository.retrieveAuditRecordsForEntity(TableName.SAFETY_CONTEXT_RECORD.toString(),
			record.toString(), "1000", "0").size();
	}

	/** Revision and audit-row count of each proposal, for "nothing was written" asserts. */
	protected Map<UUID, List<Integer>> writeState(Collection<SafetyContextProposalData> proposals) {
		Map<UUID, List<Integer>> state = new HashMap<>();
		for (SafetyContextProposalData p : proposals) state.put(p.getUuid(), List.of(revision(p), proposalAudits(p.getUuid())));
		return state;
	}

	/** Revision, audit-row count and stamp of each record. */
	protected Map<UUID, List<Object>> recordState(Collection<UUID> records) {
		Map<UUID, List<Object>> state = new HashMap<>();
		for (UUID r : records) {
			List<Object> s = new ArrayList<>(List.of(recordRevision(r), recordAudits(r)));
			s.add(String.valueOf(record(r).getUploadReleaseInventory()));
			state.put(r, s);
		}
		return state;
	}

	// ---------- seeded rows ----------

	/**
	 * A PENDING SBOM_PENDING proposal saved directly (no import): COMPONENT scope on {@code component},
	 * for {@code release} of {@code org}, without REQ-308's credential fields unless the caller sets them.
	 */
	protected SafetyContextProposalData seededWaitingRow(UUID org, UUID release, UUID component, String asset,
			GateRule rule) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org);
		d.setStatus(ProposalStatus.PENDING);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(component);
		d.setComponentPurl(PUMP);
		d.setSchemeKey(IEC_62304);
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId(asset);
		d.setLevelRaw("class-c");
		d.setLevelNormalized("Class C");
		d.setLevelRank(2);
		d.setLevelNote(LevelNote.OK);
		d.setIssuerClassEffective(IssuerClass.SELF);
		d.setReleaseUuid(release);
		d.setReleaseComponent(component);
		d.setSourceArtifact(UUID.randomUUID());
		d.setSourceDocumentHash("doc-" + UUID.randomUUID());
		d.setSourceAssertionHash("assertion-" + UUID.randomUUID());
		d.setLineageKey("lineage-" + UUID.randomUUID());
		d.setMatchStatus(MatchStatus.SBOM_PENDING);
		d.setGateRule(rule);
		d.setStatusReason(rule == GateRule.INTRA_ASSET_CONFLICT ? "The asset declares more than one level for this scheme"
			: WAITING);
		return safetyContextService.saveProposal(d, WU);
	}

	/** Moves the rows' {@code created_date} {@code seconds} into the past (the sweep's 2-minute age). */
	protected void age(Collection<UUID> proposals, int seconds) {
		for (UUID p : proposals) {
			jdbc.update("UPDATE rearm.safety_context_proposals SET created_date = now() - make_interval(secs => ?) "
				+ "WHERE uuid = ?", seconds, p);
		}
	}

	// ---------- asserts ----------

	/** Staged at upload while the reconcile was queued (REQ-300). */
	protected static void assertWaiting(SafetyContextProposalData p) {
		assertEquals(ProposalStatus.PENDING, p.getStatus(), "status");
		assertEquals(MatchStatus.SBOM_PENDING, p.getMatchStatus(), "match status");
		assertEquals(GateRule.SBOM_PENDING, p.getGateRule(), "gate rule");
		assertEquals(WAITING, p.getStatusReason(), "status reason");
		assertNull(p.getSbomComponentUuid(), "no component while waiting");
		assertFalse(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), "not rechecked yet");
	}

	/** Auto-accepted by the recheck (O1/O2/O6): returns the record it created. */
	protected SafetyContextRecordData assertAcceptedByRecheck(SafetyContextProposalData stored, AcceptedVia via,
			UUID sbomComponent) {
		return assertAcceptedByRecheck(stored, via, sbomComponent, RecordStatus.ACTIVE);
	}

	/** {@link #assertAcceptedByRecheck(SafetyContextProposalData, AcceptedVia, UUID)} whose record is now {@code recordStatus}. */
	protected SafetyContextRecordData assertAcceptedByRecheck(SafetyContextProposalData stored, AcceptedVia via,
			UUID sbomComponent, RecordStatus recordStatus) {
		SafetyContextProposalData p = reread(stored);
		assertEquals(ProposalStatus.ACCEPTED, p.getStatus(), "status: " + p.getGateRule() + " " + p.getStatusReason());
		assertEquals(MatchStatus.MATCHED, p.getMatchStatus(), "match status");
		assertEquals(sbomComponent, p.getSbomComponentUuid(), "matched component");
		assertNull(p.getStatusReason(), "the waiting text is replaced");
		assertTrue(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), "note on the proposal");
		assertEquals(p.getUploadedBy(), p.getActedBy(), "acted by the uploader, as at import");
		assertNotNull(p.getActedAt());
		assertNotNull(p.getAcceptedRecordUuid(), "accepted record");
		SafetyContextRecordData r = record(p.getAcceptedRecordUuid());
		assertEquals(recordStatus, r.getStatus());
		assertEquals(via, r.getAcceptedVia());
		assertEquals(p.getUploadedBy(), r.getAcceptedBy(), "acceptedBy is the uploader (REQ-309)");
		assertTrue(r.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), "the record copies the note");
		assertEquals(sbomComponent, r.getSbomComponentUuid());
		return r;
	}

	/** Rematched and kept staged for want of authority (O8-O10): MATCHED, NO_FINDING_ANALYSIS_WRITE, nothing ACTIVE. */
	protected void assertStagedForAuthorityByRecheck(SafetyContextProposalData stored, String why) {
		SafetyContextProposalData p = reread(stored);
		assertEquals(ProposalStatus.PENDING, p.getStatus(), why + ": status");
		assertEquals(MatchStatus.MATCHED, p.getMatchStatus(), why + ": match status");
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, p.getGateRule(), why + ": gate rule");
		assertTrue(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), why + ": note");
		assertTrue(activeAt(p).isEmpty(), why + ": no ACTIVE record at the identity");
	}

	/**
	 * {@link #assertStagedForAuthorityByRecheck} where another row of the same identity may have been
	 * accepted: only a record made from this row is ruled out.
	 */
	protected void assertStagedForAuthorityBesideAnAccept(SafetyContextProposalData stored, String why) {
		SafetyContextProposalData p = reread(stored);
		assertEquals(ProposalStatus.PENDING, p.getStatus(), why + ": status");
		assertEquals(MatchStatus.MATCHED, p.getMatchStatus(), why + ": match status");
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, p.getGateRule(), why + ": gate rule");
		assertTrue(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), why + ": note");
		assertFalse(activeAt(p).map(r -> p.getUuid().equals(r.getProposalUuid())).orElse(false),
			why + ": no ACTIVE record from this row");
	}

	/** O17's outcome (REQ-304 (1)) on a plain row and on an INTRA_ASSET_CONFLICT row. */
	protected void assertReleaseGone(SafetyContextProposalData plainStored, SafetyContextProposalData conflictStored) {
		SafetyContextProposalData plain = reread(plainStored);
		SafetyContextProposalData conflict = reread(conflictStored);
		for (SafetyContextProposalData p : List.of(plain, conflict)) {
			assertEquals(ProposalStatus.PENDING, p.getStatus(), "status");
			assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus(), "match status");
			assertTrue(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), "note");
			assertNull(p.getSbomComponentUuid());
		}
		assertEquals(GateRule.UNMATCHED, plain.getGateRule());
		assertEquals(RELEASE_GONE, plain.getStatusReason());
		assertEquals(GateRule.INTRA_ASSET_CONFLICT, conflict.getGateRule(), "the asset still declares two levels");
	}
}
