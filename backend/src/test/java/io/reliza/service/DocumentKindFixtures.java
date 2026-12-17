/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FlowControl;
import io.reliza.model.ParentRelease;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.oss.OssReleaseService;

/**
 * TPF-307 fixtures: components of a kind created the way a person creates them, releases that pin,
 * BOM artifact rows of the shape the upload leaves (type BOM, an internalBom id, no metrics), and
 * readers of the stored state the kind rules act on. A Spring component so that test classes with
 * different bases share it.
 */
// Written out because the import of io.reliza.model.Component (the type component(...) returns) takes the short name.
@org.springframework.stereotype.Component
public class DocumentKindFixtures {

	public static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final AtomicInteger VERSION = new AtomicInteger();

	@Autowired private ComponentService componentService;
	@Autowired private BranchService branchService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private ArtifactRepository artifactRepository;
	@Autowired private ArtifactCanonicalMapRepository artifactCanonicalMapRepository;
	@Autowired private JdbcTemplate jdbc;

	public static String suffix() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

	/** A component of {@code kind} through the create a person's request takes. */
	public Component component(UUID org, ComponentKind kind, ComponentType type, RearmIdentifier... identifiers)
			throws RelizaException {
		return componentService.createComponent(CreateComponentDto.builder()
				.name("tpf307-" + (null == kind ? "none" : kind.name().toLowerCase()) + "-" + suffix())
				.organization(org).type(type).kind(kind)
				.versionSchema("semver").featureBranchVersioning("Branch.Micro")
				.identifiers(identifiers.length == 0 ? null : List.of(identifiers))
				.build(), WU);
	}

	public UUID documentComponent(UUID org, RearmIdentifier... identifiers) throws RelizaException {
		return component(org, ComponentKind.DOCUMENT, ComponentType.COMPONENT, identifiers).getUuid();
	}

	public UUID documentProduct(UUID org) throws RelizaException {
		return component(org, ComponentKind.DOCUMENT, ComponentType.PRODUCT).getUuid();
	}

	public UUID softwareComponent(UUID org, ComponentType type) throws RelizaException {
		return componentService.createComponent("tpf307-sw-" + suffix(), org, type, "semver", "Branch.Micro", null, WU)
				.getUuid();
	}

	/** A release on the base branch of {@code component} that pins {@code pins}. */
	public UUID release(UUID org, UUID component, ReleaseLifecycle lifecycle, UUID... pins) throws RelizaException {
		var branch = branchService.getBaseBranchOfComponent(component).orElseThrow();
		List<ParentRelease> parents = Arrays.stream(pins)
				.map(p -> ParentRelease.minimalParentReleaseFactory(p, null)).toList();
		return ossReleaseService.createRelease(ReleaseDto.builder().component(component)
				.org(org).branch(branch.getUuid()).version("3.0." + VERSION.incrementAndGet() + "-" + suffix())
				.status(ReleaseStatus.ACTIVE).lifecycle(lifecycle)
				.parentReleases(parents).build(), WU).getUuid();
	}

	/** An unmapped BOM artifact row as the upload leaves it, created at {@code created}. */
	public UUID bomArtifact(UUID org, ZonedDateTime created) {
		Artifact a = new Artifact();
		a.setUuid(UUID.randomUUID());
		Map<String, Object> rd = new LinkedHashMap<>();
		rd.put("uuid", a.getUuid().toString());
		rd.put("org", org.toString());
		rd.put("type", "BOM");
		Map<String, Object> internalBom = new LinkedHashMap<>();
		internalBom.put("id", UUID.randomUUID().toString());
		internalBom.put("belongsTo", "RELEASE");
		rd.put("internalBom", internalBom);
		a.setRecordData(rd);
		a = artifactRepository.save(a);
		a.setCreatedDate(created);
		return artifactRepository.save(a).getUuid();
	}

	public UUID bomArtifact(UUID org) {
		return bomArtifact(org, ZonedDateTime.now());
	}

	/** Appends {@code artifact} to the release's own artifacts list (fixture wiring only). */
	public void attach(UUID release, UUID artifact) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{artifacts}',"
				+ " COALESCE(record_data->'artifacts', '[]'::jsonb) || jsonb_build_array(CAST(? AS text))) WHERE uuid = ?",
				artifact.toString(), release);
	}

	public void map(UUID org, UUID artifact) {
		ArtifactCanonicalMap m = new ArtifactCanonicalMap();
		m.setOrg(org);
		m.setArtifactUuid(artifact);
		m.setCanonicalArtifactUuid(artifact);
		artifactCanonicalMapRepository.save(m);
	}

	public boolean mapped(UUID artifact) {
		return artifactCanonicalMapRepository.findByArtifactUuid(artifact).isPresent();
	}

	/** record_data->>'kind' as stored. */
	public String storedKind(UUID component) {
		return jdbc.queryForObject("SELECT record_data->>'kind' FROM rearm.components WHERE uuid = ?", String.class,
				component);
	}

	public int componentRevision(UUID component) {
		return jdbc.queryForObject("SELECT revision FROM rearm.components WHERE uuid = ?", Integer.class, component);
	}

	public String reconcileMarker(UUID release) {
		FlowControl fc = releaseRepository.findById(release).orElseThrow().getFlowControl();
		return null == fc ? null : fc.sbomReconcileRequestedAt();
	}

	public int metricsRevision(UUID release) {
		return releaseRepository.findById(release).orElseThrow().getMetricsRevision();
	}

	public int auditRows(UUID release) {
		return jdbc.queryForObject(
				"SELECT count(*) FROM rearm.metrics_audit WHERE entity_type = 'RELEASE' AND entity_uuid = ?",
				Integer.class, release);
	}
}
