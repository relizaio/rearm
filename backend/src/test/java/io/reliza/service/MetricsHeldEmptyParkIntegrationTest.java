/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import io.reliza.common.VcsType;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DependencyTrackIntegration;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Component;
import io.reliza.model.Deliverable;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceCodeEntry;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.SceDto;
import io.reliza.repositories.DeliverableRepository;
import io.reliza.repositories.MetricsVulnerabilityTestBase;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.SourceCodeEntryRepository;
import io.reliza.ws.App;
import io.reliza.ws.SchedulingConfig;

/**
 * The RELEASE-LEVEL HOLD with NOTHING gathered parks the release instead of fencing it for hourly
 * retries (ReleaseRepository.recordMetricsHeldEmpty): a retry gathers nothing again, and every change
 * that could make the gather non-empty re-queues the release by itself. These cases pin both halves:
 * the park keeps the release out of the finders, and each recovery path brings it back.
 *
 * <ul>
 *   <li>a release save (an artifact attached to the release, a repoint to another SCE) moves
 *       last_updated_date past the value the park recorded;</li>
 *   <li>an artifact attached to the release's SCE or to a deliverable of its variants, and new outbound
 *       deliverables on a variant, run an attach-time touch;</li>
 *   <li>a scan landing on an artifact the release carries (directly, via its SCE or via a deliverable)
 *       runs a scan touch; the product push and the child nudge run touchForMetricsRecompute.</li>
 * </ul>
 *
 * <p>The touches are the trap: their no-op guard skipped a dirty, unfenced row, which is exactly what a
 * parked row is, so each guard now lets a parked row through and strips the park. The gathered>=1 shape
 * (the swap: an unscanned BOM) still fences and reaches [METRICS-STALLED]; that is pinned in
 * MetricsStalledReasonIntegrationTest and ReleaseScanSelfHealTest, and here once more after a park.
 *
 * <p>Every release, component, SCE and deliverable is the test's own, so the shared database's other
 * rows do not matter; eligibility is asked per release (isEligibleForMetricsComputeByUpdate). Scheduling
 * is off (the context of MetricsStalledReasonIntegrationTest), so no metrics tick computes a woken
 * release behind the test.
 */
@SpringBootTest(classes = {App.class})
@TestPropertySource(properties = SchedulingConfig.SCHEDULING_ENABLED_PROPERTY + "=false")
class MetricsHeldEmptyParkIntegrationTest extends MetricsVulnerabilityTestBase {

	private static final String HELD_EMPTY = "[METRICS-HELD-EMPTY]";

	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private ReleaseMetricsComputeService releaseMetricsComputeService;
	@Autowired private ReleaseMetricsTouchService releaseMetricsTouchService;
	@Autowired private ReleaseService releaseService;
	@Autowired private SourceCodeEntryService sourceCodeEntryService;
	@Autowired private SourceCodeEntryRepository sourceCodeEntryRepository;
	@Autowired private DeliverableService deliverableService;
	@Autowired private DeliverableRepository deliverableRepository;
	@Autowired private VariantService variantService;
	@Autowired private VcsRepositoryService vcsRepositoryService;

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private CapturingAppender computeLog;

	@BeforeEach
	void captureComputeLog() {
		computeLog = new CapturingAppender();
		computeLog.start();
		computeLogger().addAppender(computeLog);
	}

	@AfterEach
	void releaseComputeLog() {
		computeLogger().removeAppender(computeLog);
		computeLog.stop();
	}

	// ---- the park ----

	@Test
	void nothingGathered_parks_keepsTheFindings_andLeavesTheFinders() throws Exception {
		Fixture f = fixture();
		UUID r = f.release();
		assertTrue(eligible(r), "sanity: dirty and unfenced, so eligible before the compute");

		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(r), "the hold writes nothing");

		assertEquals(3, findings(r), "the findings are held, not collapsed to zero");
		assertParked(r);
		assertTrue(heldAtEqualsLastUpdated(r), "the park records the last_updated_date the compute read");
		assertFalse(eligible(r), "parked: the BY_UPDATE condition (finder, count, per-release check) skips it");
		assertFalse(releaseRepository.findReleasesForMetricsComputeRecent(24 * 60, 1_000_000).stream()
				.anyMatch(c -> r.equals(c.getUuid())), "and so does the RECENT lane");
		List<String> lines = heldEmptyLines(r);
		assertEquals(1, lines.size(), "one [METRICS-HELD-EMPTY] line per park: " + lines);
		assertEquals("[METRICS-HELD-EMPTY] release " + r + " had findings but gathers no artifacts; findings held, "
				+ "compute parked until the release changes", lines.get(0), "naming only the release");
	}

	@Test
	void aParkedReleaseThatIsTouchedButStillGathersNothing_reParks_withoutAFence() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		releaseRepository.touchForMetricsRecompute(r);
		assertTrue(eligible(r), "sanity: the touch woke it");

		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);

		assertEquals(3, findings(r));
		assertParked(r);
		assertTrue(heldAtEqualsLastUpdated(r), "re-parked at the touched last_updated_date");
		assertFalse(eligible(r));
		assertEquals(2, heldEmptyLines(r).size(), "one line per park");
	}

	// ---- recovery: a release save ----

	@Test
	void a_anArtifactAttachedToTheRelease_wakesIt_andTheComputeClearsThePark() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = scannedBom(f.org(), 2, "a");

		releaseService.addArtifact(bom, r, WU);

		assertTrue(eligible(r), "the release save moved last_updated_date past the park");
		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(r), "sanity: the metrics changed");
		assertEquals(2, findings(r), "the compute that gathers a scanned artifact writes its findings");
		assertNull(flowControlKey(r, "metricsHeldEmptyAt"), "and a complete compute clears the park");
		assertFalse(eligible(r), "settled");
	}

	@Test
	void b_aRepointToAnotherSce_wakesIt() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = scannedBom(f.org(), 1, "b");
		UUID otherSce = sce(f.org(), List.of(bom));

		ReleaseData rd = sharedReleaseService.getReleaseData(r).orElseThrow();
		rd.setSourceCodeEntry(otherSce);
		ossReleaseService.saveRelease(sharedReleaseService.getRelease(r).orElseThrow(), rd, WU);

		assertTrue(eligible(r), "the repoint is a release save");
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertEquals(1, findings(r));
		assertNull(flowControlKey(r, "metricsHeldEmptyAt"));
	}

	// ---- recovery: the release's SCE ----

	@Test
	void c_anArtifactAttachedToTheSce_wakesIt_atAttachTime() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = scannedBom(f.org(), 2, "c1");

		sourceCodeEntryService.addArtifact(f.sce(), new SCEArtifact(bom, f.component()), WU);

		assertWoken(r);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertEquals(2, findings(r));
	}

	@Test
	void c_aBuildMergingAnArtifactIntoTheSce_wakesIt_atAttachTime() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String uri = "github.com/example/park-" + suffix();
		UUID vcs = vcsRepositoryService.createVcsRepository("park-" + suffix(), org, uri, VcsType.GIT, WU).getUuid();
		Component c = componentService.createComponent("park-" + suffix(), org, ComponentType.COMPONENT, "semver",
				"Branch.Micro", vcs, WU);
		ComponentAndBranch cb = new ComponentAndBranch(c, branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow());
		String commit = UUID.randomUUID().toString().replace("-", "") + "44444444";
		UUID sce = buildSce(org, cb, uri, commit, List.of());
		UUID r = release(org, cb, List.of(vuln("pkg:npm/park-merge-" + suffix() + "@1.0.0", "CVE-2026-91010")), List.of());
		mergeReleaseRecord(r, "{\"sourceCodeEntry\": \"" + sce + "\"}");
		dirty(r);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertParked(r);
		UUID bom = scannedBom(org, 2, "c3");

		// The next build of the same commit carries the BOM: the build path merges it into the entry.
		assertEquals(sce, buildSce(org, cb, uri, commit, List.of(new SCEArtifact(bom, c.getUuid()))), "sanity: same entry");

		assertWoken(r);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertEquals(2, findings(r), "the BOM had scanned already: no scan push would have woken it");
	}

	@Test
	void c_anArtifactOnTheSce_wakesIt_whenItsScanLands() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = unscannedBom(f.org(), "c2");
		// Wired in place, so only the scan push below can wake the release.
		jdbc.update("UPDATE rearm.source_code_entries SET record_data = jsonb_set(record_data, '{artifacts}', "
				+ "jsonb_build_array(jsonb_build_object('artifactUuid', ?::text, 'componentUuid', ?::text))) WHERE uuid = ?",
				bom.toString(), f.component().toString(), f.sce());
		assertFalse(eligible(r), "sanity: still parked");

		scan(bom, 2);

		assertWoken(r);
	}

	// ---- recovery: a deliverable of the release's variants ----

	@Test
	void d_anArtifactAttachedToADeliverable_wakesIt_atAttachTime() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = scannedBom(f.org(), 2, "d1");

		deliverableService.addArtifact(f.deliverable(), bom, WU);

		assertWoken(r);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertEquals(2, findings(r));
	}

	@Test
	void d_anArtifactOnADeliverable_wakesIt_whenItsScanLands() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = unscannedBom(f.org(), "d2");
		jdbc.update("UPDATE rearm.deliverables SET record_data = jsonb_set(record_data, '{artifacts}', "
				+ "jsonb_build_array(?::text)) WHERE uuid = ?", bom.toString(), f.deliverable());
		assertFalse(eligible(r), "sanity: still parked");

		scan(bom, 2);

		assertWoken(r);
	}

	@Test
	void d_newOutboundDeliverablesOnTheVariant_wakeIt_whenTheirArtifactIsAlreadyScanned() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = scannedBom(f.org(), 4, "d3");
		UUID newDeliverable = deliverable(f.org(), List.of(bom));

		variantService.addOutboundDeliverables(List.of(newDeliverable), f.variant(), WU);

		assertWoken(r);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertEquals(4, findings(r), "nothing else would have woken it: the artifact never scans again");
	}

	// ---- the remaining touches ----

	@Test
	void theDirectScanTouch_wakesIt() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = unscannedBom(f.org(), "direct");
		mergeReleaseRecord(r, "{\"artifacts\": [\"" + bom + "\"]}");
		assertFalse(eligible(r), "sanity: an in-place write moves no last_updated_date");

		scan(bom, 1);

		assertWoken(r);
	}

	@Test
	void theProductPushAndNudgeTouch_wakesIt() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);

		releaseRepository.touchForMetricsRecompute(r);

		assertWoken(r);
	}

	// ---- the swap still fences ----

	@Test
	void aParkedReleaseThatGainsAnUnscannedBom_fences_ratherThanParks() throws Exception {
		Fixture f = fixture();
		UUID r = parked(f);
		UUID bom = unscannedBom(f.org(), "swap");

		releaseService.addArtifact(bom, r, WU);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);

		assertEquals(3, findings(r), "the swap holds the findings too");
		assertEquals("1", flowControlKey(r, "metricsComputeFailureCount"),
				"but it fences: the BOM's scan may never land, and the stall line is what catches that");
		assertTrue(null != flowControlKey(r, "metricsComputeSkipUntil"));
		assertEquals(1, heldEmptyLines(r).size(), "only the first compute parked");
	}

	// ---- fixtures ----

	/**
	 * An ASSEMBLED release of a fresh component carrying three findings, on an SCE with no artifacts and
	 * with a base variant listing one deliverable with no artifacts: it gathers nothing. Its row is
	 * dirty (last_updated_date past lastScanned) and unfenced, as a dereferencing save leaves it.
	 */
	private record Fixture(UUID org, UUID component, UUID release, UUID sce, UUID variant, UUID deliverable) {}

	private Fixture fixture() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		ComponentAndBranch cb = component(org, ComponentType.COMPONENT);
		String s = suffix();
		UUID r = release(org, cb, List.of(
				vuln("pkg:npm/park-" + s + "@1.0.0", "CVE-2026-91001"),
				vuln("pkg:npm/park-" + s + "@1.0.0", "CVE-2026-91002"),
				vuln("pkg:npm/park-" + s + "@1.0.0", "CVE-2026-91003")), List.of());
		UUID sce = sce(org, List.of());
		mergeReleaseRecord(r, "{\"sourceCodeEntry\": \"" + sce + "\"}");
		UUID del = deliverable(org, List.of());
		ReleaseData rd = sharedReleaseService.getReleaseData(r).orElseThrow();
		UUID variant = variantService.ensureBaseVariantForRelease(rd, WU).getUuid();
		jdbc.update("UPDATE rearm.variants SET record_data = jsonb_set(record_data, '{outboundDeliverables}', "
				+ "jsonb_build_array(?::text)) WHERE uuid = ?", del.toString(), variant);
		dirty(r);
		return new Fixture(org, cb.component().getUuid(), r, sce, variant, del);
	}

	/** The fixture's release, computed once: parked. */
	private UUID parked(Fixture f) {
		UUID r = f.release();
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);
		assertParked(r);
		assertFalse(eligible(r), "sanity: parked");
		return r;
	}

	/** Past its lastScanned (the dirty term of the BY_UPDATE condition), by a write that is not a touch. */
	private void dirty(UUID r) {
		jdbc.update("UPDATE rearm.releases SET last_updated_date = clock_timestamp() WHERE uuid = ?", r);
	}

	private void assertParked(UUID r) {
		assertTrue(null != flowControlKey(r, "metricsHeldEmptyAt"), "the park key is set");
		assertNull(flowControlKey(r, "metricsComputeSkipUntil"), "no fence");
		assertNull(flowControlKey(r, "metricsComputeFailureCount"), "and no failure count");
	}

	private void assertWoken(UUID r) {
		assertNull(flowControlKey(r, "metricsHeldEmptyAt"), "the touch stripped the park");
		assertTrue(eligible(r), "and re-queued the release");
	}

	private boolean eligible(UUID r) {
		return releaseRepository.isEligibleForMetricsComputeByUpdate(r);
	}

	private String flowControlKey(UUID r, String key) {
		return jdbc.queryForObject("SELECT flow_control->>? FROM rearm.releases WHERE uuid = ?", String.class, key, r);
	}

	private boolean heldAtEqualsLastUpdated(UUID r) {
		return Boolean.TRUE.equals(jdbc.queryForObject("SELECT (flow_control->>'metricsHeldEmptyAt')::timestamptz "
				+ "= last_updated_date FROM rearm.releases WHERE uuid = ?", Boolean.class, r));
	}

	private int findings(UUID r) {
		return ((List<?>) releaseRepository.findById(r).orElseThrow().getMetrics().get("vulnerabilityDetails")).size();
	}

	private UUID unscannedBom(UUID org, String tag) throws Exception {
		Artifact a = artifactService.createArtifact(ArtifactDto.builder().uuid(UUID.randomUUID()).org(org)
				.type(ArtifactType.BOM).displayIdentifier("park-" + tag + "-" + suffix()).build(), WU);
		return a.getUuid();
	}

	/** A BOM whose scan landed: firstScanned set, carrying {@code findings} findings. */
	private UUID scannedBom(UUID org, int findings, String tag) throws Exception {
		UUID bom = unscannedBom(org, tag);
		scan(bom, findings);
		return bom;
	}

	/** The scan landing: the artifact metrics write, which runs the three scan pushes. */
	private void scan(UUID bom, int findings) {
		String s = suffix();
		List<VulnerabilityDto> vulns = new LinkedList<>();
		for (int i = 0; i < findings; i++) vulns.add(vuln("pkg:npm/scan-" + s + "@1.0." + i, "CVE-2026-9200" + i));
		DependencyTrackIntegration m = artifactMetrics(vulns);
		m.setFirstScanned(ZonedDateTime.now());
		sharedArtifactService.saveArtifactMetrics(sharedArtifactService.getArtifact(bom).orElseThrow(), m);
	}

	/** The build path's entry write (populateSourceCodeEntryByVcsAndCommit): create, or merge into the entry. */
	private UUID buildSce(UUID org, ComponentAndBranch cb, String uri, String commit, List<SCEArtifact> artifacts) throws Exception {
		SceDto dto = SceDto.builder().branch(cb.branch().getUuid()).organizationUuid(org)
				.commit(commit).vcsBranch("main").uri(uri).type(VcsType.GIT).artifacts(new LinkedList<>(artifacts)).build();
		return sourceCodeEntryService.populateSourceCodeEntryByVcsAndCommit(dto, true, WU).orElseThrow().getUuid();
	}

	private UUID sce(UUID org, List<UUID> artifacts) {
		SourceCodeEntry sce = new SourceCodeEntry();
		sce.setUuid(UUID.randomUUID());
		sce.setCreatedDate(ZonedDateTime.now());
		sce.setLastUpdatedDate(ZonedDateTime.now());
		sce.setSchemaVersion(0);
		Map<String, Object> recordData = new HashMap<>();
		recordData.put("org", org.toString());
		recordData.put("commit", "park" + suffix());
		recordData.put("artifacts", artifacts.stream().map(a -> Map.of("artifactUuid", a.toString())).toList());
		sce.setRecordData(recordData);
		return sourceCodeEntryRepository.save(sce).getUuid();
	}

	private UUID deliverable(UUID org, List<UUID> artifacts) {
		Deliverable d = new Deliverable();
		d.setUuid(UUID.randomUUID());
		d.setCreatedDate(ZonedDateTime.now());
		d.setLastUpdatedDate(ZonedDateTime.now());
		d.setSchemaVersion(0);
		Map<String, Object> recordData = new HashMap<>();
		recordData.put("org", org.toString());
		recordData.put("artifacts", artifacts.stream().map(UUID::toString).collect(Collectors.toList()));
		d.setRecordData(recordData);
		return deliverableRepository.save(d).getUuid();
	}

	/** The [METRICS-HELD-EMPTY] lines naming this release, at ERROR. */
	private List<String> heldEmptyLines(UUID r) {
		synchronized (computeLog.events) {
			return computeLog.events.stream()
					.filter(e -> e.getLevel() == Level.ERROR)
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(msg -> msg.contains(HELD_EMPTY) && msg.contains(r.toString()))
					.collect(Collectors.toList());
		}
	}

	private static org.apache.logging.log4j.core.Logger computeLogger() {
		return (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseMetricsComputeService.class);
	}
}
