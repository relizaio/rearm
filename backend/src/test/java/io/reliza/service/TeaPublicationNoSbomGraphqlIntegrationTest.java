/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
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
}
