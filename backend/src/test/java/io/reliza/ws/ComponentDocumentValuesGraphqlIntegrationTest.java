/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import graphql.ExecutionResult;
import io.reliza.common.Utils;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.service.AutoIntegrateQuiescence;
import io.reliza.service.SbomComponentOverlayService;

/**
 * FDAW-277 (FDAW-266 3.2.1), over the real schema: {@code ReleaseSbomComponent.documentValues} answers what the
 * release's own merged document states for the component's nodes before the overlay seam, both values of two nodes,
 * read once per request, to a release reader only, and null outside the release component queries or when the read
 * fails; {@code VendoredComponent.documentValues} answers the same for the nodes that fold to a keyless row from
 * {@code releaseUnidentifiedComponents}, and null in the {@code describeVendoredComponent} answer.
 */
class ComponentDocumentValuesGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final String VALUES = " documentValues { licences suppliers descriptions }";
	private static final String GRAPH = "query($r: ID!, $c: ID!) { getReleaseSbomComponentGraph(releaseUuid: $r,"
			+ " sbomComponentUuid: $c) { sbomComponentUuid" + VALUES + " } }";
	private static final String ROWS = "query($r: ID!) { getReleaseSbomComponents(releaseUuid: $r) { sbomComponentUuid"
			+ VALUES + " } }";
	private static final String UNIDENTIFIED = "query($r: ID!) { releaseUnidentifiedComponents(releaseUuid: $r)"
			+ " { name version" + VALUES + " } }";
	private static final String DESCRIBE = "mutation($r: ID!, $n: String!, $v: String, $o: SbomComponentOverlayInput!) {"
			+ " describeVendoredComponent(releaseUuid: $r, name: $n, version: $v, overlay: $o) { key" + VALUES + " } }";
	private static final String[] GATE_OR_NOT_FOUND = {"Not authorized", "release not found"};

	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private ReleaseArtifactIndexRepository releaseArtifactIndexRepository;
	@Autowired private ArtifactSbomComponentRepository artifactSbomComponentRepository;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private SbomComponentOverlayService overlayService;
	@Autowired private SbomComponentDataFetcher sbomComponentDataFetcher;
	/** FDAW-380: the pool of the after-commit auto-integrate hop the fixture's release queues. */
	@Autowired @Qualifier("autoIntegrateExecutor") TaskExecutor autoIntegratePool;

	private UserData userWith(Organization org, PermissionScope scope, UUID object, PermissionType type) throws Exception {
		UserData u = user(org, PermissionScope.ORGANIZATION, org.getUuid(), List.of());
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
				PermissionType.NONE, List.of(), null, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, type,
				List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** A component row of the fixture's release, mapped in one transaction as the justification base maps it. */
	private SbomComponent mapped(Fixture f, String purl) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			UUID canonicalArtifact = UUID.randomUUID();
			ReleaseArtifactIndex idx = new ReleaseArtifactIndex();
			idx.setOrg(f.org().getUuid());
			idx.setReleaseUuid(f.release());
			idx.setCanonicalArtifactUuid(canonicalArtifact);
			releaseArtifactIndexRepository.save(idx);
			SbomComponent sc = new SbomComponent();
			sc.setOrg(f.org().getUuid());
			sc.setCanonicalPurl(purl);
			Map<String, Object> rd = new HashMap<>();
			rd.put("name", purl);
			sc.setRecordData(rd);
			sc = sbomComponentRepository.save(sc);
			ArtifactSbomComponent asc = new ArtifactSbomComponent();
			asc.setOrg(f.org().getUuid());
			asc.setCanonicalArtifactUuid(canonicalArtifact);
			asc.setSbomComponentUuid(sc.getUuid());
			asc.setExactPurl(purl);
			asc.setParents(new ArrayList<>());
			artifactSbomComponentRepository.save(asc);
			return sc;
		});
	}

	private static Map<String, Object> vars(Object... pairs) {
		Map<String, Object> vars = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) vars.put((String) pairs[i], pairs[i + 1]);
		return vars;
	}

	private static Map<String, Object> values(List<String> licences, List<String> suppliers, List<String> descriptions) {
		return vars("licences", licences, "suppliers", suppliers, "descriptions", descriptions);
	}

	private static void passed(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
	}

	private static void refused(ExecutionResult r, String... anyOf) {
		assertFalse(r.getErrors().isEmpty(), "passed: " + r.toSpecification());
		String message = r.getErrors().get(0).getMessage();
		assertTrue(List.of(anyOf).contains(message), message);
	}

	private void document(String components) {
		when(rebomService.findBomByIdJson(any(), any())).thenAnswer(inv -> Utils.OM.readTree(
				"{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":[" + components + "]}"));
	}

	@Test
	void theComponentReadsItsNodesValuesBeforeTheSeamOnceAndOnlyForAReleaseReader() throws Exception {
		Fixture f = fixture();
		Organization org = f.org();
		String salt = UUID.randomUUID().toString().substring(0, 8);
		String key = "pkg:npm/dv-" + salt + "@1";
		SbomComponent row = mapped(f, key);
		SbomComponent bare = mapped(f, "pkg:npm/dv-bare-" + salt + "@1");
		SbomComponent absent = mapped(f, "pkg:npm/dv-absent-" + salt + "@1");
		// a person's values the export states instead; the read shows the document's own
		overlayService.setComponentOverlay(row.getUuid(), new SbomComponentOverlayPatch("Person Co", "MIT", null, null),
				null, UUID.randomUUID());
		document("""
			{"type":"library","name":"dv","version":"1","purl":"%1$s","description":"first",
			 "supplier":{"name":"Uploaded A"},"licenses":[{"license":{"id":"Apache-2.0"}}]},
			{"type":"library","name":"dv","version":"1","purl":"%1$s","description":"second",
			 "supplier":{"name":"Uploaded B"},"licenses":[{"expression":"GPL-2.0-only OR BSD-3-Clause"}]},
			{"type":"library","name":"dv-bare","version":"1","purl":"pkg:npm/dv-bare-%2$s@1"}""".formatted(key, salt));
		UserData reader = userWith(org, PermissionScope.COMPONENT, f.component().getUuid(), PermissionType.READ_ONLY);
		Organization other = testInitializer.obtainOrganization();
		UserData outsider = userWith(other, PermissionScope.ORGANIZATION, other.getUuid(), PermissionType.READ_WRITE);

		ExecutionResult graph = as(reader, GRAPH, vars("r", f.release().toString(), "c", row.getUuid().toString()));
		passed(graph);
		Map<?, ?> component = (Map<?, ?>) fieldOf(graph, "getReleaseSbomComponentGraph");
		assertEquals(values(List.of("Apache-2.0", "GPL-2.0-only OR BSD-3-Clause"), List.of("Uploaded A", "Uploaded B"),
				List.of("first", "second")), component.get("documentValues"));

		clearInvocations(releaseService);
		ExecutionResult rows = as(reader, ROWS, vars("r", f.release().toString()));
		passed(rows);
		Map<String, Object> byRow = new HashMap<>();
		for (Object o : (List<?>) fieldOf(rows, "getReleaseSbomComponents")) {
			byRow.put((String) ((Map<?, ?>) o).get("sbomComponentUuid"), ((Map<?, ?>) o).get("documentValues"));
		}
		Map<String, Object> none = values(List.of(), List.of(), List.of());
		assertEquals(none, byRow.get(bare.getUuid().toString()), "a node stating none");
		assertEquals(none, byRow.get(absent.getUuid().toString()), "no node of the row");
		verify(releaseService, times(1)).documentValuesOf(any(), any());

		refused(as(outsider, GRAPH, vars("r", f.release().toString(), "c", row.getUuid().toString())),
				GATE_OR_NOT_FOUND);
	}

	@Test
	void aFailedReadAnswersNullAndOutsideTheReleaseQueriesTheFieldIsNull() throws Exception {
		Fixture f = fixture();
		SbomComponent row = mapped(f, "pkg:npm/dv-fail-" + UUID.randomUUID().toString().substring(0, 8) + "@1");
		UserData reader = userWith(f.org(), PermissionScope.ORGANIZATION, f.org().getUuid(), PermissionType.READ_ONLY);
		// FDAW-380: the fixture's hop calls the releaseService spy on its own thread
		AutoIntegrateQuiescence.await(autoIntegratePool, Duration.ofSeconds(60), "fixture");
		doThrow(new RuntimeException("rebom down")).when(releaseService).documentValuesOf(any(), any());
		try {
			ExecutionResult graph = as(reader, GRAPH, vars("r", f.release().toString(), "c", row.getUuid().toString()));
			passed(graph);
			assertNull(((Map<?, ?>) fieldOf(graph, "getReleaseSbomComponentGraph")).get("documentValues"));
		} finally {
			reset(releaseService);
		}

		DgsDataFetchingEnvironment outside = mock(DgsDataFetchingEnvironment.class);
		when(outside.getSource()).thenReturn(Map.of("sbomComponentUuid", row.getUuid()));
		when(outside.getLocalContext()).thenReturn(null);
		assertNull(sbomComponentDataFetcher.getDocumentValues(outside));
	}

	@Test
	void theVendoredRowReadsTheValuesOfTheNodesThatFoldToItAndTheDescribeAnswerNone() throws Exception {
		Fixture f = fixture();
		Organization org = f.org();
		document("""
			{"type":"library","name":"libdv","version":"1","description":"first"},
			{"type":"library","name":" libdv","version":"1","description":"second","licenses":[{"license":{"id":"MIT"}}]},
			{"type":"library","name":"libplain","version":"1"}""");
		UserData writer = userWith(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_WRITE);
		Organization other = testInitializer.obtainOrganization();
		UserData outsider = userWith(other, PermissionScope.ORGANIZATION, other.getUuid(), PermissionType.READ_WRITE);

		ExecutionResult described = as(writer, DESCRIBE, vars("r", f.release().toString(), "n", "libplain", "v", "1",
				"o", vars("supplier", "Acme", "licence", "Apache-2.0", "description", "in-house")));
		passed(described);
		assertNull(((Map<?, ?>) fieldOf(described, "describeVendoredComponent")).get("documentValues"));

		ExecutionResult listed = as(writer, UNIDENTIFIED, vars("r", f.release().toString()));
		passed(listed);
		Map<String, Object> byName = new HashMap<>();
		for (Object o : (List<?>) fieldOf(listed, "releaseUnidentifiedComponents")) {
			byName.put((String) ((Map<?, ?>) o).get("name"), ((Map<?, ?>) o).get("documentValues"));
		}
		assertEquals(values(List.of("MIT"), List.of(), List.of("first", "second")), byName.get("libdv"));
		assertEquals(values(List.of(), List.of(), List.of()), byName.get("libplain"),
				"the description's values are the overlay's, not the document's");
		refused(as(outsider, UNIDENTIFIED, vars("r", f.release().toString())), GATE_OR_NOT_FOUND);
	}
}
