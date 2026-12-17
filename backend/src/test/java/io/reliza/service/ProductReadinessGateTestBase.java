/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.FlowControl;
import io.reliza.model.MetricsAudit.MetricsEntityType;
import io.reliza.model.Release;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.repositories.MetricsAuditRepository;
import io.reliza.testsupport.CapturedLoggerLevel;

/**
 * TPF-271 fixtures for {@link ProductReadinessGateIntegrationTest} (the readiness gate of a product
 * over children without firstScanned) and {@link IncompleteComputeLastScannedTest} (no incomplete
 * compute persists a lastScanned other than the stored one). Rows are written straight through the
 * repository, as in {@link ReleaseScanSelfHealTestBase}. Every fixture where the change must prevent a
 * write seeds stored metrics that differ from what the compute derives, so that the code before the
 * change would write. Scheduling is off so no tick computes a fixture behind a test's back; the
 * counters live on the shared bean, so cases assert deltas.
 */
abstract class ProductReadinessGateTestBase extends ReleaseScanSelfHealTestBase {

	protected static final String NUDGE = "[METRICS-NUDGE]";

	@Autowired protected JdbcTemplate jdbc;
	@Autowired protected MetricsAuditRepository metricsAuditRepository;

	/** Minimal in-memory appender, as in ProductChildNudgeIntegrationTest: only level and message matter. */
	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private CapturingAppender computeLog;
	private Level computeLevelBefore;

	@BeforeEach
	public void attachAppender() {
		computeLog = new CapturingAppender();
		computeLog.start();
		computeLogger().addAppender(computeLog);
		computeLevelBefore = CapturedLoggerLevel.atLeast(ReleaseMetricsComputeService.class, Level.INFO);
	}

	@AfterEach
	public void detachAppender() {
		computeLogger().removeAppender(computeLog);
		CapturedLoggerLevel.restore(ReleaseMetricsComputeService.class, computeLevelBefore);
		computeLog.stop();
	}

	private static Logger computeLogger() {
		return (Logger) LogManager.getLogger(ReleaseMetricsComputeService.class);
	}

	// ---- rows ----

	/**
	 * An ASSEMBLED release (no artifacts) whose stored metrics carry {@code findings} findings of
	 * {@code severity} with ids {@code <prefix>-<n>}, counts derived, and lastScanned now;
	 * firstScanned {@code firstScanned} (null: not ready). {@code parents} makes it a product.
	 */
	protected UUID releaseWithFindings(UUID org, List<Map<String, Object>> parents, int findings, String prefix,
			VulnerabilitySeverity severity, ZonedDateTime firstScanned) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setVulnerabilityDetails(vulns(findings, prefix, severity));
		m.computeMetricsFromFacts();
		m.setFirstScanned(firstScanned);
		m.setLastScanned(ZonedDateTime.now());
		return saveRelease(org, "ASSEMBLED", parents, m, ZonedDateTime.now());
	}

	/**
	 * A release whose stored metrics have no findings, no firstScanned and lastScanned an hour ago,
	 * last touched two minutes ago, unfenced: dirty, so in the BY_UPDATE pool.
	 */
	protected UUID dirtyRelease(UUID org, String lifecycle, List<Map<String, Object>> parents) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setLastScanned(ZonedDateTime.now().minusHours(1));
		return saveRelease(org, lifecycle, parents, m, ZonedDateTime.now().minusMinutes(2));
	}

	/** Writes the release row; a null {@code metrics} leaves the metrics map empty. */
	protected UUID saveRelease(UUID org, String lifecycle, List<Map<String, Object>> parents,
			ReleaseMetricsDto metrics, ZonedDateTime lastUpdated) {
		Release r = new Release();
		r.setUuid(UUID.randomUUID());
		r.setCreatedDate(ZonedDateTime.now().minusHours(2));
		r.setLastUpdatedDate(lastUpdated);
		r.setSchemaVersion(0);
		Map<String, Object> recordData = new HashMap<>();
		recordData.put("org", org.toString());
		recordData.put("lifecycle", lifecycle);
		recordData.put("artifacts", new ArrayList<String>());
		recordData.put("parentReleases", null == parents ? new ArrayList<>() : parents);
		r.setRecordData(recordData);
		r.setMetrics(null == metrics ? new HashMap<>() : metricsMap(metrics));
		return releaseRepository.save(r).getUuid();
	}

	/** An ASSEMBLED product over {@code children}, settled (lastScanned = last_updated_date = now()). */
	protected UUID settledProductOver(UUID org, UUID... children) {
		UUID q = saveScanPendingRelease(org, parentsOf(children)).getUuid();
		releaseRepository.touchLastScanned(q);
		return q;
	}

	protected static List<Map<String, Object>> parentsOf(UUID... children) {
		List<Map<String, Object>> parents = new ArrayList<>();
		for (UUID child : children) {
			Map<String, Object> entry = new HashMap<>();
			entry.put("release", child.toString());
			entry.put("deliverables", new ArrayList<>());
			parents.add(entry);
		}
		return parents;
	}

	protected static LinkedList<VulnerabilityDto> vulns(int findings, String prefix, VulnerabilitySeverity severity) {
		LinkedList<VulnerabilityDto> vulns = new LinkedList<>();
		for (int i = 0; i < findings; i++) {
			vulns.add(new VulnerabilityDto("pkg:maven/org.example/" + prefix.toLowerCase() + i + "@1.0.0",
					prefix + "-" + i, severity, Set.of(), Set.of(), Set.of(),
					null, null, ZonedDateTime.now().minusHours(3), null, null, null, null, null, false));
		}
		return vulns;
	}

	@SuppressWarnings("unchecked")
	protected static Map<String, Object> metricsMap(ReleaseMetricsDto m) {
		return Utils.OM.convertValue(m, LinkedHashMap.class);
	}

	/** Overwrites the stored metrics through the repository statement a compute's save uses (it bumps metrics_revision). */
	protected void writeMetrics(UUID release, ReleaseMetricsDto m) throws Exception {
		releaseRepository.updateMetrics(release, Utils.OM.writeValueAsString(m));
	}

	protected void setMetricsColumnNull(UUID release) {
		jdbc.update("UPDATE rearm.releases SET metrics = NULL WHERE uuid = ?", release);
	}

	protected void backdateLastUpdated(UUID release, int minutes) {
		jdbc.update("UPDATE rearm.releases SET last_updated_date = now() - make_interval(mins => ?) WHERE uuid = ?",
				minutes, release);
	}

	/** {@code failures} incomplete attempts recorded and the last fence just lapsed. */
	protected void seedLapsedFence(UUID release, int failures) {
		Release r = reload(release);
		String lapsed = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1).format(PG_TIMESTAMPTZ);
		r.setFlowControl(new FlowControl(null, null, null, null, null, null, null, null, null, null, lapsed, failures,
				null, null, null, null, null, null, null, null, null, null, null));
		releaseRepository.save(r);
	}

	// ---- reads ----

	protected Release reload(UUID release) {
		return releaseRepository.findById(release).orElseThrow();
	}

	protected ReleaseMetricsDto metricsOf(UUID release) {
		Map<String, Object> raw = reload(release).getMetrics();
		return null == raw ? null : Utils.OM.convertValue(raw, ReleaseMetricsDto.class);
	}

	protected String metricsText(UUID release) {
		return jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	protected String flowControlText(UUID release) {
		return jdbc.queryForObject("SELECT flow_control::text FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	protected int revision(UUID release) {
		return jdbc.queryForObject("SELECT metrics_revision FROM rearm.releases WHERE uuid = ?", Integer.class, release);
	}

	protected int auditMax(UUID release) {
		return metricsAuditRepository.findMaxRevision(MetricsEntityType.RELEASE.name(), release);
	}

	protected Instant lastUpdated(UUID release) {
		return jdbc.queryForObject("SELECT last_updated_date FROM rearm.releases WHERE uuid = ?",
				OffsetDateTime.class, release).toInstant();
	}

	/** The stored lastScanned as an instant, null when the key is absent or null. */
	protected Instant storedLastScanned(UUID release) {
		ReleaseMetricsDto m = metricsOf(release);
		return null == m || null == m.getLastScanned() ? null : m.getLastScanned().toInstant();
	}

	protected Integer failureCount(UUID release) {
		FlowControl fc = reload(release).getFlowControl();
		return null == fc ? null : fc.metricsComputeFailureCount();
	}

	protected boolean fenced(UUID release) {
		FlowControl fc = reload(release).getFlowControl();
		return null != fc && null != fc.metricsComputeSkipUntil();
	}

	protected boolean unfenced(UUID release) {
		FlowControl fc = reload(release).getFlowControl();
		return null == fc || (null == fc.metricsComputeSkipUntil() && null == fc.metricsComputeFailureCount());
	}

	protected List<String> findingIds(UUID release) {
		ReleaseMetricsDto m = metricsOf(release);
		if (null == m || null == m.getVulnerabilityDetails()) return List.of();
		return m.getVulnerabilityDetails().stream().map(VulnerabilityDto::vulnId).sorted().collect(Collectors.toList());
	}

	protected long childNudges() {
		return ((AtomicLong) ReflectionTestUtils.getField(releaseMetricsComputeService, "childNudges")).get();
	}

	protected List<String> nudgeLines(UUID product) {
		synchronized (computeLog.events) {
			return computeLog.events.stream()
					.filter(e -> e.getLevel() == Level.INFO)
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(msg -> msg.contains(NUDGE) && msg.contains(product.toString()))
					.collect(Collectors.toList());
		}
	}

	/** Postgres timestamptz text, the shape recordMetricsComputeIncomplete stores (e.g. 2026-10-22 03:00:00.12+00). */
	private static final DateTimeFormatter PG_TIMESTAMPTZ = new DateTimeFormatterBuilder()
			.appendPattern("yyyy-MM-dd HH:mm:ss")
			.optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
			.appendOffset("+HH:mm", "Z")
			.toFormatter();
}
