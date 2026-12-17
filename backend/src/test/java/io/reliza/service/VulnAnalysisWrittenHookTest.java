/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;

/**
 * TPF-293 T-2336 (child 2, TPF-316): the analysis-written hook of {@link VulnAnalysisUpdateService} is optional and
 * contained. Without one the hand-off is processed as before; one that throws does not stop the recompute; the hook
 * is told first. The service is built by hand with mocks injected by reflection, as
 * {@code VulnAnalysisUpdateServiceBatchTest} does. No Spring context and no Pro class.
 */
class VulnAnalysisWrittenHookTest {

	private static final String PURL = "pkg:npm/tpf316-hook@1.0.0";

	private ArtifactService artifactService;
	private SharedReleaseService sharedReleaseService;
	private ReleaseService releaseService;
	private VulnAnalysisUpdateService service;

	private final UUID org = UUID.randomUUID();
	private final UUID release = UUID.randomUUID();

	@BeforeEach
	void wireMocks() throws Exception {
		artifactService = mock(ArtifactService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		releaseService = mock(ReleaseService.class);
		service = new VulnAnalysisUpdateService();
		inject("artifactService", artifactService);
		inject("sharedReleaseService", sharedReleaseService);
		inject("releaseService", releaseService);
	}

	private void inject(String field, Object value) throws Exception {
		Field f = VulnAnalysisUpdateService.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(service, value);
	}

	/** A RELEASE scoped analysis of the release: its hand-off recomputes that release. */
	private List<VulnAnalysisData> handOff() {
		return List.of(VulnAnalysisData.createVulnAnalysisData(org, PURL, PURL, LocationType.PURL, "CVE-2099-316", List.of(),
				FindingType.VULNERABILITY, AnalysisScope.RELEASE, release, release, null, null, AnalysisState.EXPLOITABLE,
				null, "tpf316", WhoUpdated.getTestWhoUpdated()));
	}

	@Test
	void withoutAHookTheHandOffIsProcessedAsBefore() throws Exception {
		inject("vulnAnalysisWrittenHook", null);
		service.processVulnAnalysisUpdates(handOff());
		verify(releaseService, times(1)).computeReleaseMetrics(release, false);
		verify(releaseService, times(1)).computeReleaseMetrics(any(), anyBoolean());
	}

	@Test
	void aHookThatThrowsLeavesTheRecompute() throws Exception {
		VulnAnalysisWrittenHook hook = mock(VulnAnalysisWrittenHook.class);
		List<VulnAnalysisData> handOff = handOff();
		doThrow(new IllegalStateException("tpf316 hook")).when(hook).onAnalysesWritten(handOff);
		inject("vulnAnalysisWrittenHook", hook);

		service.processVulnAnalysisUpdates(handOff);

		InOrder order = inOrder(hook, releaseService);
		order.verify(hook).onAnalysesWritten(handOff);
		order.verify(releaseService).computeReleaseMetrics(release, false);
	}

	@Test
	void theHookIsToldOfTheHandOffBeforeTheRecompute() throws Exception {
		VulnAnalysisWrittenHook hook = mock(VulnAnalysisWrittenHook.class);
		List<VulnAnalysisData> handOff = handOff();
		inject("vulnAnalysisWrittenHook", hook);

		service.processVulnAnalysisUpdates(handOff);

		InOrder order = inOrder(hook, releaseService);
		order.verify(hook).onAnalysesWritten(handOff);
		order.verify(releaseService).computeReleaseMetrics(release, false);
	}

	/** CE has no bean for the field, so it must stay optional. */
	@Test
	void theHookFieldIsAnOptionalAutowire() throws Exception {
		Field field = VulnAnalysisUpdateService.class.getDeclaredField("vulnAnalysisWrittenHook");
		Autowired autowired = field.getAnnotation(Autowired.class);
		assertNotNull(autowired, "the field is autowired");
		assertFalse(autowired.required(), "no bean is needed: CE has none");
		assertEquals(VulnAnalysisWrittenHook.class, field.getType());
	}

	/** The interface and the update service are shared code: they import and name nothing of a saas package. */
	@Test
	void theSharedFilesNameNothingOfASaasPackage() throws Exception {
		for (String file : List.of("src/main/java/io/reliza/service/VulnAnalysisWrittenHook.java",
				"src/main/java/io/reliza/service/VulnAnalysisUpdateService.java")) {
			String source = Files.readString(Path.of(file));
			assertTrue(source.contains("package io.reliza.service;"), "sanity: " + file + " was read");
			assertFalse(source.contains("saas"), file + " names nothing of a saas package");
		}
	}
}
