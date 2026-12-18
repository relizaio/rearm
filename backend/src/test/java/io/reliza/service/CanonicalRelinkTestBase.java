/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.HeapPressureGuard;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SupportData;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactCanonicalMapRepository.PendingCanonicalForm;
import io.reliza.repositories.SbomComponentRelinkRepository;

/**
 * FDAW-275 fixtures (FDAW-266 architecture round 6, 3.1 items 3 to 6): component rows, artifact mappings, a
 * person's support written as stored rows, the repoint, the relink rows and the WARN lines of the re-link.
 */
abstract class CanonicalRelinkTestBase extends SupportRuleTestBase {

	/** A case-only pair: rebom's lower-cased canonical and the spelling as uploaded. */
	static final String LOWER = "pkg:npm/jsonstream@1.3.5";
	static final String UPPER = "pkg:npm/JSONStream@1.3.5";
	static final String MIXED = "pkg:npm/JsonStream@1.3.5";
	/** A qualifier change: the stripped-era row and the qualifier-bearing canonical of its upload. */
	static final String STRIPPED = "pkg:apk/alpine/musl@1.2.4";
	static final String DISTRO_EXACT = "pkg:apk/alpine/musl@1.2.4?distro=alpine-3.18&arch=x86_64";
	static final String DISTRO = "pkg:apk/alpine/musl@1.2.4?distro=alpine-3.18";

	@Autowired CanonicalRelinkService relinkService;
	@Autowired SbomComponentRelinkRepository relinkRepository;
	@Autowired ArtifactCanonicalMapRepository artifactCanonicalMapRepository;

	private Capture capture;

	@BeforeEach
	void attachRelinkCapture() {
		capture = new Capture();
		capture.start();
		loggers().forEach(l -> l.addAppender(capture));
	}

	@AfterEach
	void detachRelinkCapture() {
		loggers().forEach(l -> l.removeAppender(capture));
		capture.stop();
	}

	private static List<Logger> loggers() {
		return List.of((Logger) LogManager.getLogger(CanonicalRelinkService.class),
				(Logger) LogManager.getLogger(SbomComponentService.class));
	}

	/** The WARN lines of the re-link and the support copy write that contain every one of {@code parts}. */
	List<String> warns(String... parts) {
		synchronized (capture.events) {
			return capture.events.stream().filter(e -> Level.WARN == e.getLevel())
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(m -> List.of(parts).stream().allMatch(m::contains)).toList();
		}
	}

	/** A component row of {@code org}, unmapped, its record name the purl's name in lower case. */
	SbomComponent row(UUID org, String canonical) {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(org);
		sc.setCanonicalPurl(canonical);
		Map<String, Object> rd = new HashMap<>();
		String nameAndVersion = canonical.substring(canonical.lastIndexOf('/') + 1);
		int q = nameAndVersion.indexOf('?');
		if (q >= 0) nameAndVersion = nameAndVersion.substring(0, q);
		int at = nameAndVersion.indexOf('@');
		rd.put("name", (at >= 0 ? nameAndVersion.substring(0, at) : nameAndVersion).toLowerCase());
		if (at >= 0) rd.put("version", nameAndVersion.substring(at + 1));
		rd.put("type", "library");
		sc.setRecordData(rd);
		return sbomComponentRepository.save(sc);
	}

	/** One mapping of a canonical artifact of {@code org} onto {@code component}, as uploaded {@code exact}. */
	ArtifactSbomComponent map(UUID org, UUID canonicalArtifact, UUID component, String exact) {
		ArtifactSbomComponent asc = new ArtifactSbomComponent();
		asc.setOrg(org);
		asc.setCanonicalArtifactUuid(canonicalArtifact);
		asc.setSbomComponentUuid(component);
		asc.setExactPurl(exact);
		asc.setParents(new ArrayList<>());
		return artifactSbomComponentRepository.save(asc);
	}

	/** The canonical artifact's repoint, through the service proxy and so in its own transaction. */
	int repoint(UUID org, UUID canonicalArtifact) {
		return sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);
	}

	/** The sweep body over one canonical, with the heap guard pinned to no pressure (as the sweep test does). */
	void verify(UUID org, UUID canonicalArtifact) {
		try (MockedStatic<HeapPressureGuard> guard = mockStatic(HeapPressureGuard.class)) {
			sbomComponentService.verifyCanonicalForms(List.of(new PendingCanonicalForm() {
				@Override public UUID getOrg() { return org; }
				@Override public UUID getCanonicalArtifactUuid() { return canonicalArtifact; }
			}));
		}
	}

	ArtifactCanonicalMap canonicalMap(UUID org, UUID canonicalArtifact) {
		ArtifactCanonicalMap m = new ArtifactCanonicalMap();
		m.setOrg(org);
		m.setArtifactUuid(UUID.randomUUID());
		m.setCanonicalArtifactUuid(canonicalArtifact);
		return artifactCanonicalMapRepository.save(m);
	}

	String flowControl(UUID canonicalArtifact, String key) {
		return jdbc.queryForObject("SELECT flow_control->>? FROM rearm.artifact_canonical_map"
				+ " WHERE canonical_artifact_uuid = ?", String.class, key, canonicalArtifact);
	}

	UUID mappedTo(ArtifactSbomComponent mapping) {
		return artifactSbomComponentRepository.findById(mapping.getUuid()).orElseThrow().getSbomComponentUuid();
	}

	SbomComponent rowOf(UUID org, String canonical) {
		return sbomComponentRepository.findByOrgAndCanonicalPurl(org, canonical).orElseThrow();
	}

	/** A person's assessment, as {@code applySupport} would have stored it. */
	static SupportData personData(String justification) {
		return new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, SupportParty.THIRD_PARTY,
				SupportSource.MANUAL, AT, UUID.randomUUID(), justification, Map.of());
	}

	/** A support row stored for {@code component}, stamped {@code rowOrg} (the schema allows any org). */
	SbomComponentSupport storeSupport(UUID component, UUID rowOrg, String canonical, SupportData data) {
		SbomComponentSupport s = new SbomComponentSupport();
		s.setSbomComponentUuid(component);
		s.setOrg(rowOrg);
		s.setCanonicalPurl(canonical);
		s.setSupportData(data);
		return supportRowRepository.save(s);
	}

	/** A person's support on {@code row}, stamped with the row's org. */
	SbomComponentSupport personSupport(SbomComponent row) {
		return storeSupport(row.getUuid(), row.getOrg(), row.getCanonicalPurl(), personData("assessed"));
	}

	/** A person edits the stored row: its justification changes, its revision moves. */
	SbomComponentSupport editSupport(UUID component, String justification) {
		SbomComponentSupport s = supportRowRepository.findBySbomComponentUuid(component).orElseThrow();
		SupportData d = s.getSupportData();
		s.setSupportData(new SupportData(d.levelOfSupport(), d.state(), d.party(), d.assessmentSource(),
				d.assessedAt(), d.assertedBy(), justification, d.milestones(), d.unknowns(), d.bulkAct(), d.rule()));
		return supportRowRepository.save(s);
	}

	/** A person's MANUAL supplier on the component's key, through the verb. */
	void setSupplier(UUID component, String supplier) {
		overlayService.setComponentOverlay(component, supplier(supplier), "assessed", UUID.randomUUID());
	}

	SbomComponentRelink relink(UUID org, UUID oldRow, UUID newRow) {
		return relinkRepository.findByOrgAndOldComponentUuidAndNewComponentUuid(org, oldRow, newRow).orElse(null);
	}

	int relinkCount(UUID org, UUID oldRow) {
		return relinkRepository.findByOrgAndOldComponentUuid(org, oldRow).size();
	}

	/** Support audit rows of the component, any org. */
	int supportAudits(UUID component) {
		return supportAudit(component).size();
	}

	/** Overlay audit rows of the key in {@code o}. */
	int overlayAudits(UUID o, String key) {
		return overlayAuditRepository.findByOrgAndCanonicalPurlOrderByRevisionAsc(o, key).size();
	}

	int relinkRowsOf(UUID o) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.sbom_component_relinks WHERE org = ?", Integer.class, o);
	}

	private static class Capture extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		Capture() { super("relink-capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}
}
