/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.Branch;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * TPF-291 child 2, T-1649: the release metrics hook is optional. With no implementation the shared writer
 * stores the document as before, and the hook interface names nothing of a {@code saas} package.
 */
@SpringBootTest(classes = {App.class})
public class ReleaseMetricsChangeHookTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Autowired private TestInitializer testInitializer;
	@Autowired private ComponentService componentService;
	@Autowired private BranchService branchService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private PlatformTransactionManager txManager;

	private UUID createRelease() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		Component c = componentService.createComponent("tpf304-" + UUID.randomUUID(), org, ComponentType.COMPONENT, "semver",
				"Branch.Micro", null, WU);
		Branch b = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow();
		return ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid()).branch(b.getUuid()).org(org)
				.version("1.0.0").status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED).build(), WU).getUuid();
	}

	private static ReleaseMetricsDto newMetrics() {
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		metrics.setVulnerabilityDetails(new LinkedList<>(List.of(new VulnerabilityDto("pkg:npm/tpf304-" + UUID.randomUUID() + "@1.0.0",
				"CVE-2098-" + (100000 + Math.abs(UUID.randomUUID().getMostSignificantBits() % 900000)), VulnerabilitySeverity.HIGH,
				Set.of(), Set.of(), Set.of(), null, null, null, null, null, null, null, null, false))));
		metrics.setViolationDetails(new LinkedList<>());
		metrics.setWeaknessDetails(new LinkedList<>());
		metrics.computeMetricsFromFacts();
		return metrics;
	}

	private String storedMetrics(UUID release) {
		return jdbc.queryForObject("SELECT CAST(metrics AS text) FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	/** T-1649. */
	@Test
	public void withoutAnImplementationTheWriterStoresTheDocumentAsBefore() throws Exception {
		UUID release = createRelease();
		ReleaseMetricsDto metrics = newMetrics();

		Object target = AopTestUtils.getUltimateTargetObject(sharedReleaseService);
		Object hook = ReflectionTestUtils.getField(target, "releaseMetricsChangeHook");
		ReflectionTestUtils.setField(target, "releaseMetricsChangeHook", null);
		try {
			Release r = sharedReleaseService.getRelease(release).orElseThrow();
			assertDoesNotThrow(() -> sharedReleaseService.saveReleaseMetrics(r, metrics), "no hook: the call is skipped");
		} finally {
			ReflectionTestUtils.setField(target, "releaseMetricsChangeHook", hook);
		}
		assertEquals(Utils.OM.readTree(Utils.OM.writeValueAsString(metrics)), Utils.OM.readTree(storedMetrics(release)));
	}

	/** One recorded call of the hook: the release, whether a transaction was active, and the stored document it could read. */
	private record Call(UUID release, boolean inTransaction, String documentSeen) {}

	/** T-1640 and T-1641 at the call site (3.9): once per stored document, with the uuid, after the update, inside the transaction. */
	@Test
	public void theHookIsCalledOnceWithTheReleaseAfterTheDocumentIsStoredInsideTheTransaction() throws Exception {
		UUID release = createRelease();
		Object target = AopTestUtils.getUltimateTargetObject(sharedReleaseService);
		Object original = ReflectionTestUtils.getField(target, "releaseMetricsChangeHook");
		List<Call> calls = new ArrayList<>();
		ReflectionTestUtils.setField(target, "releaseMetricsChangeHook", (ReleaseMetricsChangeHook) uuid -> calls.add(
				new Call(uuid, TransactionSynchronizationManager.isActualTransactionActive(), storedMetrics(uuid))));
		try {
			// The first save of a release that has no document yet, then a save over a stored document.
			ReleaseMetricsDto first = newMetrics();
			Release r = sharedReleaseService.getRelease(release).orElseThrow();
			sharedReleaseService.saveReleaseMetrics(r, first);
			assertEquals(1, calls.size(), "one call for the first save");
			assertEquals(release, calls.get(0).release());
			assertTrue(calls.get(0).inTransaction(), "the call is inside the write's transaction");
			assertEquals(Utils.OM.readTree(Utils.OM.writeValueAsString(first)), Utils.OM.readTree(calls.get(0).documentSeen()),
					"the document is already updated when the hook is called");

			ReleaseMetricsDto second = newMetrics();
			Release stored = sharedReleaseService.getRelease(release).orElseThrow();
			new TransactionTemplate(txManager).executeWithoutResult(status -> sharedReleaseService.saveReleaseMetrics(stored, second));
			assertEquals(2, calls.size(), "one call for the save over a stored document");
			assertEquals(release, calls.get(1).release());
			assertTrue(calls.get(1).inTransaction());
			assertEquals(Utils.OM.readTree(Utils.OM.writeValueAsString(second)), Utils.OM.readTree(calls.get(1).documentSeen()));

			// A release object that holds no document at all (the first write ever) is told as well.
			Release empty = sharedReleaseService.getRelease(release).orElseThrow();
			empty.setMetrics(null);
			sharedReleaseService.saveReleaseMetrics(empty, newMetrics());
			assertEquals(3, calls.size(), "one call for a release without a stored document");
			assertEquals(release, calls.get(2).release());
		} finally {
			ReflectionTestUtils.setField(target, "releaseMetricsChangeHook", original);
		}
	}

	/** T-1649: CE has no bean for the field, so it must stay optional. */
	@Test
	public void theHookFieldIsAnOptionalAutowire() throws Exception {
		Field field = SharedReleaseService.class.getDeclaredField("releaseMetricsChangeHook");
		Autowired autowired = field.getAnnotation(Autowired.class);
		assertNotNull(autowired, "the field is autowired");
		assertFalse(autowired.required(), "no bean is needed: CE has none");
		assertEquals(ReleaseMetricsChangeHook.class, field.getType());
	}

	/** T-1649: the interface is shared code and imports nothing of Pro. */
	@Test
	public void theHookInterfaceImportsNothingOfASaasPackage() throws Exception {
		String source = Files.readString(Path.of("src/main/java/io/reliza/service/ReleaseMetricsChangeHook.java"));
		assertTrue(source.contains("public interface ReleaseMetricsChangeHook"), "sanity: the source was read");
		assertFalse(source.contains("saas"), "the interface names nothing of a saas package");
	}
}
