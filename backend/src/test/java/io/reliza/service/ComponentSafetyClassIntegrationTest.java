/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData.DeclaredSafetyClass;
import io.reliza.model.ComponentLock;
import io.reliza.model.DeclaredSafetyClasses;
import io.reliza.model.DeclaredSafetyScheme;
import io.reliza.model.Organization;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ComponentDto;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * SAFE-61 (SAFE-58 4.1 i1-i4): {@code ComponentService.declareSafetyClass} on a real database. Append-only,
 * the general save cannot touch the list, the archived / board document / cap refusals write nothing,
 * and two concurrent declarations are both stored.
 */
@SpringBootTest(classes = {App.class})
class ComponentSafetyClassIntegrationTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Autowired private TestInitializer testInitializer;
	@Autowired private ComponentService componentService;
	@Autowired private GetComponentService getComponentService;

	private Organization org;
	private UUID component;

	@BeforeEach
	void fixture() throws Exception {
		org = testInitializer.obtainOrganization();
		component = componentService.createComponent(CreateComponentDto.builder()
			.organization(org.getUuid()).name("safe61-" + UUID.randomUUID()).type(ComponentType.COMPONENT)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
	}

	private static DeclaredSafetyClasses.Validated v(DeclaredSafetyScheme scheme, String level, String reason) {
		return DeclaredSafetyClasses.validated(scheme, level, reason, null);
	}

	private ComponentData data(UUID uuid) {
		return getComponentService.getComponentData(uuid).orElseThrow();
	}

	private int revision(UUID uuid) {
		return getComponentService.getComponent(uuid).orElseThrow().getRevision();
	}

	@Test
	void i1_aDeclarationAppendsOneEntryAndKeepsEveryEarlierOne() throws Exception {
		UUID user = UUID.randomUUID();
		int rev0 = revision(component);
		componentService.declareSafetyClass(component, v(DeclaredSafetyScheme.IEC_62304, "A", "first"), user, WU);
		List<DeclaredSafetyClass> afterA = List.copyOf(data(component).getDeclaredSafetyClasses());
		assertEquals(1, afterA.size());
		assertEquals(rev0 + 1, revision(component));
		componentService.declareSafetyClass(component, v(DeclaredSafetyScheme.IEC_62304, "B", "second"), user, WU);
		List<DeclaredSafetyClass> afterB = List.copyOf(data(component).getDeclaredSafetyClasses());
		assertEquals(rev0 + 2, revision(component));
		ComponentData saved = componentService.declareSafetyClass(component,
			v(DeclaredSafetyScheme.ISO_26262, "asil-b", "third"), user, WU);
		assertEquals(rev0 + 3, revision(component));
		List<DeclaredSafetyClass> list = data(component).getDeclaredSafetyClasses();
		assertEquals(list, saved.getDeclaredSafetyClasses(), "the returned data is the stored data");
		assertEquals(3, list.size());
		assertEquals(afterA.get(0), list.get(0));
		assertEquals(afterB, list.subList(0, 2));
		DeclaredSafetyClass b = list.get(1);
		DeclaredSafetyClass c = list.get(2);
		assertEquals("Class B", b.level());
		assertEquals(new DeclaredSafetyClass("ISO-26262", "ASIL B", "third", null, user, c.declaredAt()), c);
		assertEquals(List.of(b, c), DeclaredSafetyClasses.current(list));
		for (DeclaredSafetyClass d : list) {
			assertEquals(user, d.declaredBy());
			assertTrue(d.declaredAt().endsWith("Z"), d.declaredAt());
			assertDoesNotThrow(() -> Instant.parse(d.declaredAt()));
		}
	}

	@Test
	void i2_theGeneralSaveCannotTouchTheList() throws Exception {
		componentService.declareSafetyClass(component, v(DeclaredSafetyScheme.IEC_62304, "C", "RA-12"),
			UUID.randomUUID(), WU);
		List<DeclaredSafetyClass> before = List.copyOf(data(component).getDeclaredSafetyClasses());
		assertEquals(1, before.size());
		String newName = "safe61-renamed-" + UUID.randomUUID();
		componentService.updateComponent(ComponentDto.builder().uuid(component).name(newName).build(), WU);
		assertEquals(newName, data(component).getName());
		assertEquals(before, data(component).getDeclaredSafetyClasses());
		componentService.setLocks(component, new ArrayList<ComponentLock>(), WU);
		assertEquals(before, data(component).getDeclaredSafetyClasses());
	}

	@Test
	void i3_theFiftyFirstDeclarationIsRefusedAndNothingIsWritten() throws Exception {
		for (int i = 0; i < DeclaredSafetyClasses.MAX_DECLARATIONS; i++) {
			componentService.declareSafetyClass(component, v(DeclaredSafetyScheme.IEC_61508, "SIL " + (1 + i % 4),
				"round " + i), UUID.randomUUID(), WU);
		}
		List<DeclaredSafetyClass> full = List.copyOf(data(component).getDeclaredSafetyClasses());
		assertEquals(50, full.size());
		int rev = revision(component);
		RelizaException e = assertThrows(RelizaException.class, () -> componentService.declareSafetyClass(component,
			v(DeclaredSafetyScheme.IEC_62304, "C", "one too many"), UUID.randomUUID(), WU));
		assertEquals("This component already has 50 safety class declarations, the most it can hold", e.getMessage());
		assertEquals(full, data(component).getDeclaredSafetyClasses());
		assertEquals(rev, revision(component));
	}

	@Test
	void i3_anArchivedComponentRefusesAndKeepsItsList() throws Exception {
		componentService.declareSafetyClass(component, v(DeclaredSafetyScheme.IEC_62304, "B", "before archive"),
			UUID.randomUUID(), WU);
		componentService.archiveComponent(component, WU);
		ComponentData archived = data(component);
		assertEquals(StatusEnum.ARCHIVED, archived.getStatus());
		List<DeclaredSafetyClass> kept = List.copyOf(archived.getDeclaredSafetyClasses());
		assertEquals(1, kept.size(), "archiving carries the list");
		int rev = revision(component);
		RelizaException e = assertThrows(RelizaException.class, () -> componentService.declareSafetyClass(component,
			v(DeclaredSafetyScheme.IEC_62304, "C", "after archive"), UUID.randomUUID(), WU));
		assertEquals("This component is archived: its safety class cannot be declared", e.getMessage());
		assertEquals(kept, data(component).getDeclaredSafetyClasses());
		assertEquals(rev, revision(component));
	}

	@Test
	void i3_aBoardDocumentRefusesAndWritesNothing() throws Exception {
		UUID doc = componentService.createBoardDocumentComponent(CreateComponentDto.builder()
			.name("safe61-doc-" + UUID.randomUUID()).organization(org.getUuid()).type(ComponentType.COMPONENT)
			.kind(ComponentKind.BOARD_DOCUMENT).versionSchema("Micro").featureBranchVersioning("Branch.Micro").build(),
			WU).getUuid();
		int rev = revision(doc);
		RelizaException e = assertThrows(RelizaException.class, () -> componentService.declareSafetyClass(doc,
			v(DeclaredSafetyScheme.IEC_62304, "C", "a document"), UUID.randomUUID(), WU));
		assertEquals("A board document has no safety class", e.getMessage());
		assertEquals(List.of(), data(doc).getDeclaredSafetyClasses());
		assertEquals(rev, revision(doc));
	}

	@Test
	void i4_twoConcurrentDeclarationsAreBothStored() throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Future<ComponentData>> done = new ArrayList<>();
			for (String reason : List.of("thread one", "thread two")) {
				done.add(pool.submit(() -> {
					start.await();
					return componentService.declareSafetyClass(component, v(DeclaredSafetyScheme.IEC_62304, "C", reason),
						UUID.randomUUID(), WU);
				}));
			}
			start.countDown();
			for (Future<ComponentData> f : done) f.get(60, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}
		List<DeclaredSafetyClass> list = data(component).getDeclaredSafetyClasses();
		assertEquals(2, list.size());
		assertEquals(Set.of("thread one", "thread two"),
			list.stream().map(DeclaredSafetyClass::reason).collect(Collectors.toSet()));
	}
}
