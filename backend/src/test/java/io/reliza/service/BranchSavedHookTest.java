/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.LogCapture;
import io.reliza.model.Branch;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.BranchRepository;

/**
 * TPF-294 T-2455 and T-2456 (child 2, TPF-318): the branch-saved hook of {@link BranchService} is optional and
 * contained. Without one a branch is saved as before; one that throws does not stop the save, and the failure is one
 * ERROR line that names the branch. The service is built by hand with a mocked repository, so no Spring context runs.
 */
class BranchSavedHookTest {

	private BranchRepository repository;
	private BranchService service;

	private final UUID org = UUID.randomUUID();
	private final UUID component = UUID.randomUUID();

	@BeforeEach
	void wireMocks() {
		repository = mock(BranchRepository.class);
		when(repository.save(any(Branch.class))).thenAnswer(i -> i.getArgument(0));
		service = new BranchService(repository);
	}

	private void hook(BranchSavedHook hook) throws Exception {
		Field f = BranchService.class.getDeclaredField("branchSavedHook");
		f.setAccessible(true);
		f.set(service, hook);
	}

	/** A new feature branch of a product built by hand: the create path reads nothing but the repository. */
	private Branch create() throws Exception {
		ComponentData cd = new ComponentData();
		cd.setUuid(component);
		cd.setOrg(org);
		cd.setName("tpf318-product");
		cd.setType(ComponentType.PRODUCT);
		return service.createBranch("tpf318-fs", cd, BranchType.FEATURE, null, null, "semver", null,
				WhoUpdated.getTestWhoUpdated());
	}

	/** T-2456. */
	@Test
	void withoutAHookABranchIsSavedAsBefore() throws Exception {
		hook(null);
		try (LogCapture log = LogCapture.of(BranchService.class, Level.ERROR)) {
			Branch saved = create();
			assertNotNull(saved);
			verify(repository, times(1)).save(saved);
			assertEquals(List.of(), log.at(Level.ERROR));
		}
	}

	/** T-2455. */
	@Test
	void aHookThatThrowsLeavesTheSaveAndLogsTheBranch() throws Exception {
		BranchSavedHook hook = mock(BranchSavedHook.class);
		doThrow(new IllegalStateException("tpf318 hook")).when(hook).onBranchSaved(any(), any(), any());
		hook(hook);
		try (LogCapture log = LogCapture.of(BranchService.class, Level.ERROR)) {
			Branch saved = create();
			assertNotNull(saved, "the branch is saved and returned");
			verify(repository, times(1)).save(saved);
			verify(hook, times(1)).onBranchSaved(saved.getUuid(), component, org);
			List<LogCapture.Line> errors = log.at(Level.ERROR);
			assertEquals(1, errors.size(), errors.toString());
			assertTrue(errors.get(0).message().contains(saved.getUuid().toString()), errors.get(0).message());
		}
	}

	@Test
	void theHookIsToldOfTheSavedBranchAfterTheSave() throws Exception {
		BranchSavedHook hook = mock(BranchSavedHook.class);
		hook(hook);
		Branch saved = create();
		InOrder order = inOrder(repository, hook);
		order.verify(repository).save(saved);
		order.verify(hook).onBranchSaved(saved.getUuid(), component, org);
	}

	/** CE has no bean for the field, so it must stay optional. */
	@Test
	void theHookFieldIsAnOptionalAutowire() throws Exception {
		Field field = BranchService.class.getDeclaredField("branchSavedHook");
		Autowired autowired = field.getAnnotation(Autowired.class);
		assertNotNull(autowired, "the field is autowired");
		assertFalse(autowired.required(), "no bean is needed: CE has none");
		assertEquals(BranchSavedHook.class, field.getType());
	}

	/**
	 * The interface and the branch service are shared code: they import and name nothing of a saas package. The
	 * interface does not mention the word at all; the branch service has older comments that do, so it is held to
	 * naming no package.
	 */
	@Test
	void theSharedFilesNameNothingOfASaasPackage() throws Exception {
		String hook = Files.readString(Path.of("src/main/java/io/reliza/service/BranchSavedHook.java"));
		assertTrue(hook.contains("package io.reliza.service;"), "sanity: the interface was read");
		assertFalse(hook.contains("saas"), "the interface names nothing of a saas package");
		String service = Files.readString(Path.of("src/main/java/io/reliza/service/BranchService.java"));
		assertTrue(service.contains("package io.reliza.service;"), "sanity: the branch service was read");
		assertFalse(service.contains(".saas"), "the branch service names no saas package");
	}
}
