/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.SbomComponent;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository.RootCandidateRow;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.ws.App;

/**
 * SAFE-69 q1 to q7 (architecture 4.2, REQ-6901): the root query
 * {@link ArtifactSbomComponentRepository#findRootCandidatesByOrgAndCanonicalArtifactUuidIn} against the
 * test database. Every row is seeded directly with random org, canonical artifact and component uuids, so
 * the test owns its data.
 */
@SpringBootTest(classes = {App.class})
class ArtifactSbomComponentRootQueryTest {

	@Autowired SbomComponentRepository sbomComponentRepository;
	@Autowired ArtifactSbomComponentRepository artifactSbomComponentRepository;

	private final UUID org = UUID.randomUUID();

	private SbomComponent component(UUID inOrg, Boolean isRoot) {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(inOrg);
		sc.setCanonicalPurl("pkg:generic/safe69/c-" + UUID.randomUUID() + "@1.0.0");
		if (isRoot != null) {
			Map<String, Object> rd = new HashMap<>();
			rd.put("name", "c");
			rd.put("isRoot", isRoot);
			sc.setRecordData(rd);
		}
		return sbomComponentRepository.save(sc);
	}

	private ArtifactSbomComponent row(UUID inOrg, UUID canonical, SbomComponent sc, List<Map<String, Object>> parents) {
		ArtifactSbomComponent r = new ArtifactSbomComponent();
		r.setOrg(inOrg);
		r.setCanonicalArtifactUuid(canonical);
		r.setSbomComponentUuid(sc.getUuid());
		r.setExactPurl(sc.getCanonicalPurl());
		r.setParents(parents);
		return artifactSbomComponentRepository.save(r);
	}

	private static Map<String, Object> edgeFrom(UUID source) {
		Map<String, Object> edge = new LinkedHashMap<>();
		edge.put("sourceSbomComponentUuid", source.toString());
		edge.put("relationshipType", "DEPENDS_ON");
		return edge;
	}

	@SafeVarargs
	private static List<Map<String, Object>> parents(Map<String, Object>... edges) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map<String, Object> e : edges) out.add(e);
		return out;
	}

	/** canonical artifact -> purls the root query returns for it, over {@code canonicals} of {@code org}. */
	private Map<UUID, List<String>> query(UUID inOrg, Set<UUID> canonicals) {
		List<RootCandidateRow> rows = artifactSbomComponentRepository.findRootCandidatesByOrgAndCanonicalArtifactUuidIn(
			inOrg.toString(), SbomComponentService.joinUuids(canonicals));
		return rows.stream().collect(Collectors.groupingBy(RootCandidateRow::getCanonicalArtifactUuid,
			Collectors.mapping(RootCandidateRow::getCanonicalPurl, Collectors.toList())));
	}

	@Test
	void q1RootWithNoParentsIsReturned() {
		UUID c = UUID.randomUUID();
		SbomComponent root = component(org, true);
		row(org, c, root, new ArrayList<>());
		assertEquals(Map.of(c, List.of(root.getCanonicalPurl())), query(org, Set.of(c)));
	}

	@Test
	void q2RootWithAnInEdgeFromAnotherComponentIsNotReturned() {
		UUID c = UUID.randomUUID();
		SbomComponent root = component(org, true);
		SbomComponent app = component(org, null);
		row(org, c, root, parents(edgeFrom(app.getUuid())));
		row(org, c, app, new ArrayList<>());
		assertEquals(Map.of(), query(org, Set.of(c)));
	}

	@Test
	void q3SelfLoopIsNoInEdge() {
		UUID c = UUID.randomUUID();
		SbomComponent root = component(org, true);
		row(org, c, root, parents(edgeFrom(root.getUuid())));
		assertEquals(Map.of(c, List.of(root.getCanonicalPurl())), query(org, Set.of(c)));
	}

	@Test
	void q4RowsNotFlaggedRootAreNotReturned() {
		UUID c = UUID.randomUUID();
		row(org, c, component(org, null), new ArrayList<>());
		row(org, c, component(org, false), new ArrayList<>());
		assertEquals(Map.of(), query(org, Set.of(c)));
	}

	@Test
	void q5AnotherOrgsRowWithTheSameCanonicalArtifactIsNotReturned() {
		UUID c = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		SbomComponent mine = component(org, true);
		row(org, c, mine, new ArrayList<>());
		row(other, c, component(other, true), new ArrayList<>());
		assertEquals(Map.of(c, List.of(mine.getCanonicalPurl())), query(org, Set.of(c)));
	}

	@Test
	void q6ParityWithHasInEdgeFromOther() {
		SbomComponent other = component(org, null);
		List<String> names = List.of("none", "other", "self", "null entry", "no source", "self and other");
		Map<String, UUID> canonicalOf = new LinkedHashMap<>();
		Map<String, ArtifactSbomComponent> rowOf = new LinkedHashMap<>();
		for (String name : names) {
			UUID c = UUID.randomUUID();
			SbomComponent root = component(org, true);
			List<Map<String, Object>> ps = switch (name) {
				case "none" -> new ArrayList<>();
				case "other" -> parents(edgeFrom(other.getUuid()));
				case "self" -> parents(edgeFrom(root.getUuid()));
				case "null entry" -> {
					List<Map<String, Object>> l = new ArrayList<>();
					l.add(null);
					yield l;
				}
				case "no source" -> parents(new LinkedHashMap<>(Map.of("relationshipType", "DEPENDS_ON")));
				default -> parents(edgeFrom(root.getUuid()), edgeFrom(other.getUuid()));
			};
			canonicalOf.put(name, c);
			rowOf.put(name, row(org, c, root, ps));
		}
		Map<UUID, List<String>> returned = query(org, Set.copyOf(canonicalOf.values()));
		for (String name : names) {
			boolean inEdge = SbomComponentService.hasInEdgeFromOther(rowOf.get(name));
			assertEquals(!inEdge, returned.containsKey(canonicalOf.get(name)),
				name + ": returned exactly when hasInEdgeFromOther is false");
		}
		assertTrue(returned.containsKey(canonicalOf.get("none")), "precondition: the parity is not vacuous");
	}

	@Test
	void q7ACanonicalArtifactNotAskedForIsNotReturned() {
		UUID asked = UUID.randomUUID();
		UUID notAsked = UUID.randomUUID();
		row(org, notAsked, component(org, true), new ArrayList<>());
		assertEquals(Map.of(), query(org, Set.of(asked)));
	}
}
