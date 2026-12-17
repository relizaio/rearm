/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.SbomProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * Task TPF-257 (design 3.4 to 3.6; test T-887, the GraphQL half) through the executed schema: documents written
 * before the task (no noSbom, none of the new fields) execute as before and a bare release is still refused; the
 * noSbom argument reaches the act on both surfaces; the preview's walk runs only when withoutSbom is selected and
 * never for a caller the preview refuses.
 */
public class TeaPublicationNoSbomGraphqlIntegrationTest extends TeaPublicationIntegrationTestBase {

	private static final String PUBLISH_NO_SBOM = "mutation($r: ID!, $p: TeaNoSbomPolicy) { publishReleaseOnTea("
			+ "release: $r, noSbom: $p) { outcome withoutAggregate publication { uuid latestVersion } "
			+ "children { release outcome withoutAggregate } } }";
	private static final String REPUBLISH_NO_SBOM = "mutation($r: ID!, $p: TeaNoSbomPolicy) { republishReleaseOnTea("
			+ "release: $r, noSbom: $p) { outcome withoutAggregate } }";
	private static final String PUBLISH_PROG_NO_SBOM = "mutation($r: ID!, $p: TeaNoSbomPolicy) { "
			+ "publishReleaseOnTeaProgrammatic(release: $r, noSbom: $p) { outcome withoutAggregate } }";
	private static final String VIEW_WITHOUT_SBOM = "query($r: ID!) { releaseTeaPublicationView(release: $r) { release "
			+ "canPublish withoutSbom { release componentName version profiles } } }";
	private static final String WALK_LINE = "TEA preview of release";
	private static final String VIEW_LEFT_OUT = "query($r: ID!) { releaseTeaPublicationView(release: $r) { release "
			+ "canPublish leftOutOfAggregate { release componentName version artifact displayIdentifier specVersion "
			+ "reason profiles rawFile } } }";
	private static final String VIEW_LEFT_OUT_PROG = "query($r: ID!) { releaseTeaPublicationViewProgrammatic(release: $r) "
			+ "{ release canPublish leftOutOfAggregate { release componentName version artifact displayIdentifier "
			+ "specVersion reason profiles rawFile } } }";
	private static final String LEFT_OUT_LINE_END = "BOM files left out of the aggregate";

	/** Runs {@code act} with the service's DEBUG lines captured; answers the walk's lines it logged. */
	private List<String> walkLines(Callable<?> act) throws Exception {
		List<LogEvent> logged = Collections.synchronizedList(new ArrayList<>());
		Logger serviceLog = (Logger) LogManager.getLogger(TeaPublicationService.class);
		AbstractAppender capture = new AbstractAppender("tpf-257-walk-" + UUID.randomUUID(), null, null, true,
				Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				logged.add(event.toImmutable());
			}
		};
		capture.start();
		serviceLog.addAppender(capture);
		Level previous = serviceLog.getLevel();
		Configurator.setLevel(TeaPublicationService.class.getName(), Level.DEBUG);
		try {
			act.call();
		} finally {
			Configurator.setLevel(TeaPublicationService.class.getName(), previous);
			serviceLog.removeAppender(capture);
			capture.stop();
		}
		synchronized (logged) {
			return logged.stream().map(e -> e.getMessage().getFormattedMessage()).filter(m -> m.startsWith(WALK_LINE))
					.toList();
		}
	}

	@Test
	void documentsWrittenBeforeTheTaskExecuteUnchangedAndABareReleaseIsStillRefused() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World full = componentRelease("pkg:generic/full@1.0.0");
		World bare = componentRelease(null);
		UserData admin = admin();

		List<String> lines = walkLines(() -> {
			Map<String, Object> view = data(asUser(admin, VIEW, vars("r", bare.release().toString())),
					"releaseTeaPublicationView");
			assertEquals(Boolean.TRUE, view.get("canPublish"));
			return null;
		});
		assertEquals(List.of(), lines, "a query that does not select withoutSbom runs no walk");

		Map<String, Object> published = data(asUser(admin, PUBLISH, vars("r", full.release().toString())),
				"publishReleaseOnTea");
		assertEquals("PUBLISHED", published.get("outcome"));
		ExecutionResult refused = asUser(admin, PUBLISH, vars("r", bare.release().toString()));
		assertFalse(refused.getErrors().isEmpty(), "a bare release without the argument is refused as before");
		assertTrue(refused.getErrors().get(0).getMessage().contains("No SBOMs found"), refused.getErrors().toString());
		assertTrue(publicationRepository.findByRelease(bare.release()).isEmpty());
	}

	@Test
	void theArgumentReachesTheActOnTheUserSurface() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World bare = componentRelease(null);
		UserData admin = admin();

		ExecutionResult refused = asUser(admin, PUBLISH_NO_SBOM, vars("r", bare.release().toString(), "p", "REFUSE"));
		assertFalse(refused.getErrors().isEmpty(), "REFUSE refuses as an absent argument does");
		assertTrue(publicationRepository.findByRelease(bare.release()).isEmpty());

		Map<String, Object> r = data(asUser(admin, PUBLISH_NO_SBOM, vars("r", bare.release().toString(), "p",
				"PUBLISH_WITHOUT_AGGREGATE")), "publishReleaseOnTea");
		assertEquals("PUBLISHED", r.get("outcome"));
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), r.get("withoutAggregate"));
		assertEquals(List.of(), r.get("children"));

		Map<String, Object> again = data(asUser(admin, REPUBLISH_NO_SBOM, vars("r", bare.release().toString(), "p",
				"PUBLISH_WITHOUT_AGGREGATE")), "republishReleaseOnTea");
		assertEquals("UNCHANGED", again.get("outcome"));
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), again.get("withoutAggregate"));
	}

	@Test
	void theArgumentReachesTheActOnTheKeySurfaceAndAKeyWithoutTheFunctionIsRefused() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World bare = componentRelease(null);
		ApiKey key = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "tpf-257", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.COMPONENT, bare.component(), PermissionType.READ_WRITE, Set.of(), null)), WU);
		Map<String, Object> policy = vars("r", bare.release().toString(), "p", "PUBLISH_WITHOUT_AGGREGATE");

		ExecutionResult denied = asKey(key, PUBLISH_PROG_NO_SBOM, policy);
		assertFalse(denied.getErrors().isEmpty(), "the argument is no way around PUBLISH_EXTERNALLY");
		assertTrue(publicationRepository.findByRelease(bare.release()).isEmpty());

		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.COMPONENT, bare.component(), PermissionType.READ_WRITE,
				Set.of(PermissionFunction.PUBLISH_EXTERNALLY), null)), WU);
		Map<String, Object> r = data(asKey(key, PUBLISH_PROG_NO_SBOM, policy), "publishReleaseOnTeaProgrammatic");
		assertEquals("PUBLISHED", r.get("outcome"));
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), r.get("withoutAggregate"));
	}

	@Test
	void theWalkRunsWhenWithoutSbomIsSelectedAndNeverForACallerThePreviewRefuses() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World bare = componentRelease(null);
		UserData admin = admin();
		UserData outsider = member(PermissionType.NONE);

		List<String> refusedLines = walkLines(() -> {
			ExecutionResult r = asUser(outsider, VIEW_WITHOUT_SBOM, vars("r", bare.release().toString()));
			assertFalse(r.getErrors().isEmpty(), "a caller who may not read the release is refused");
			return null;
		});
		assertEquals(List.of(), refusedLines, "the preview refused the caller before any walk");

		List<Map<String, Object>> rows = new ArrayList<>();
		List<String> lines = walkLines(() -> {
			Map<String, Object> view = data(asUser(admin, VIEW_WITHOUT_SBOM, vars("r", bare.release().toString())),
					"releaseTeaPublicationView");
			@SuppressWarnings("unchecked")
			List<Map<String, Object>> without = (List<Map<String, Object>>) view.get("withoutSbom");
			rows.addAll(without);
			return null;
		});
		assertEquals(1, lines.size(), lines.toString());
		assertEquals(1, rows.size(), rows.toString());
		assertEquals(bare.release().toString(), rows.get(0).get("release"));
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), rows.get(0).get("profiles"));
		assertEquals(stored(bare.release()).getVersion(), rows.get(0).get("version"));
	}

	/**
	 * T-2826 (task TPF-322, design 3.7): the preview's leftOutOfAggregate on the user and the key surface, one row for
	 * a release holding a 1.6 SBOM and a 2.0 file under a profile that publishes raw files ALL, and computed only when
	 * a query selects it (the preview's own DEBUG line, as the TPF-257 walk test reads it).
	 */
	@Test
	void thePreviewFieldIsServedAndComputedOnlyWhenSelected() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World w = componentRelease(null);
		UUID oneSix = seedBom(org, "tpf322-one-six-" + UUID.randomUUID() + ".cdx.json", SpecVersion.CYCLONEDX_1_6);
		String twoZeroName = "tpf322-two-zero-" + UUID.randomUUID() + ".cdx.json";
		UUID twoZero = seedBom(org, twoZeroName, SpecVersion.CYCLONEDX_2_0);
		releaseService.addArtifact(oneSix, w.release(), WU);
		releaseService.addArtifact(twoZero, w.release(), WU);
		mergedPurls.put(w.release(), new ArrayList<>(List.of("pkg:generic/tpf322@1.0.0")));
		// a merge handed the 2.0 file throws, so a missing filter is a failure and never a pass
		UUID twoZeroId = artifactService.getArtifactData(twoZero).orElseThrow().getInternalBom().id();
		doAnswer(inv -> {
			List<UUID> ids = inv.getArgument(0);
			if (ids.contains(twoZeroId)) throw new RelizaException("the merge was handed a CycloneDX 2.0 file: " + ids);
			return mergeAnswer.answer(inv);
		}).when(rebomService).mergeAndStoreBoms(anyList(), any(), any());

		UserData admin = admin();
		ApiKey key = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "tpf-322", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.COMPONENT, w.component(), PermissionType.READ_ONLY, Set.of(), null)), WU);
		String componentName = getComponentService.getComponentData(w.component()).orElseThrow().getName();
		Map<String, Object> vars = vars("r", w.release().toString());

		List<Map<String, Object>> userRows = new ArrayList<>();
		List<String> userLines = walkLines(() -> {
			userRows.addAll(rowsOf(asUser(admin, VIEW_LEFT_OUT, vars), "releaseTeaPublicationView"));
			return null;
		});
		List<Map<String, Object>> keyRows = new ArrayList<>();
		List<String> keyLines = walkLines(() -> {
			keyRows.addAll(rowsOf(asKey(key, VIEW_LEFT_OUT_PROG, vars), "releaseTeaPublicationViewProgrammatic"));
			return null;
		});

		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("release", w.release().toString());
		expected.put("componentName", componentName);
		expected.put("version", stored(w.release()).getVersion());
		expected.put("artifact", twoZero.toString());
		expected.put("displayIdentifier", twoZeroName);
		expected.put("specVersion", "CYCLONEDX_2_0");
		expected.put("reason", "SPEC_VERSION_NOT_MERGED");
		expected.put("profiles", List.of(SbomProfileData.DEFAULT_NAME));
		expected.put("rawFile", "RAW_FILE");
		assertEquals(List.of(expected), userRows, "the user surface: one row, the 2.0 file");
		assertEquals(List.of(expected), keyRows, "the key surface: the same row");
		assertEquals(1, userLines.stream().filter(l -> l.endsWith(LEFT_OUT_LINE_END)).count(), userLines.toString());
		assertEquals(1, keyLines.stream().filter(l -> l.endsWith(LEFT_OUT_LINE_END)).count(), keyLines.toString());
		assertEquals(0, mergeInputs.size(), "a preview merges nothing");

		// a query that does not select the field leaves aggregateLeftOut uncalled, on both surfaces
		List<String> unselected = walkLines(() -> {
			Map<String, Object> view = data(asUser(admin, VIEW, vars), "releaseTeaPublicationView");
			assertEquals(w.release().toString(), view.get("release"));
			Map<String, Object> keyView = data(asKey(key, "query($r: ID!) { releaseTeaPublicationViewProgrammatic("
					+ "release: $r) { release canPublish } }", vars), "releaseTeaPublicationViewProgrammatic");
			assertEquals(w.release().toString(), keyView.get("release"));
			return null;
		});
		assertEquals(List.of(), unselected.stream().filter(l -> l.contains("left out") || l.contains("left-out"))
				.toList(), "aggregateLeftOut ran for a query that does not select it: " + unselected);
		assertEquals(List.of(), unselected, "no preview walk of any kind ran for a query selecting neither field");
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> rowsOf(ExecutionResult r, String field) {
		Map<String, Object> view = data(r, field);
		return (List<Map<String, Object>>) view.get("leftOutOfAggregate");
	}
}
