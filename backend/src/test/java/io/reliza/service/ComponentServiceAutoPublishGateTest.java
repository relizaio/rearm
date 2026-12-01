/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.PerspectiveType;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Component;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublish;
import io.reliza.model.TeaProfileData.TeaAutoPublishStamp;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.ComponentRepository;
import io.reliza.repositories.TeaProfileRepository;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaProfileService.TeaCaller;
import io.reliza.service.oss.OssPerspectiveService;
import io.reliza.service.oss.OssPerspectiveService.TeaPerspectiveRef;
import jakarta.persistence.EntityManager;

/**
 * Task FDAW-57 (FDAW-36c; FDAW-25 row 32, REQ-16): the perspective writers of ComponentService
 * with the real TEA gate (a mocked resolver under it). A change that starts publish at shipped is
 * refused to SCOPE_ADMIN and to SYSTEM before anything is written, and written for SCOPE_PUBLISHER;
 * a board document starts nothing, so its SYSTEM join is written, with the PUBLIC WARN line as today.
 */
class ComponentServiceAutoPublishGateTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final String REFUSAL = "Only a holder of Publish Externally (TEA) on component widget or an "
			+ "organization admin can change its perspectives: with them, it publishes at shipped through the TEA "
			+ "profile of perspective Payments";
	private static final String WARN_TEXT = "joins the perspectives of its board and resolves to the PUBLIC TEA profile of";

	private final UUID org = UUID.randomUUID();
	private final TeaPerspectiveRef payments = new TeaPerspectiveRef(UUID.randomUUID(), "Payments",
			PerspectiveType.PERSPECTIVE);
	private final UUID other = UUID.randomUUID();

	private ComponentRepository repository;
	private TeaProfileResolver resolver;
	private ComponentService service;
	private Component row;
	private CapturingAppender logs;
	private Level levelBefore;
	private TeaVisibility paymentsVisibility = TeaVisibility.PRIVATE;

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	@BeforeEach
	void setUp() {
		repository = mock(ComponentRepository.class);
		OssPerspectiveService perspectives = mock(OssPerspectiveService.class);
		GetComponentService getComponentService = mock(GetComponentService.class);
		resolver = mock(TeaProfileResolver.class);

		TeaProfileService tea = new TeaProfileService();
		ReflectionTestUtils.setField(tea, "teaProfileResolver", resolver);
		ReflectionTestUtils.setField(tea, "ossPerspectiveService", perspectives);
		ReflectionTestUtils.setField(tea, "getComponentService", getComponentService);
		// the membership gate reads the component's own row as committed (task FDAW-96, 3.2a); none is stored here
		ReflectionTestUtils.setField(tea, "repository", mock(TeaProfileRepository.class));
		ReflectionTestUtils.setField(tea, "entityManager", mock(EntityManager.class));

		service = new ComponentService(repository, "https://rearm.example.com");
		ReflectionTestUtils.setField(service, "getComponentService", getComponentService);
		ReflectionTestUtils.setField(service, "auditService", mock(AuditService.class));
		ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
		ReflectionTestUtils.setField(service, "getOrganizationService", mock(GetOrganizationService.class));
		ReflectionTestUtils.setField(service, "ossPerspectiveService", perspectives);
		ReflectionTestUtils.setField(service, "teaProfileService", tea);

		row = new Component();
		when(repository.findByIdWriteLocked(row.getUuid())).thenReturn(Optional.of(row));
		when(getComponentService.getComponent(row.getUuid())).thenReturn(Optional.of(row));
		when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
		when(repository.currentTeaUuidForUpdate(any())).thenReturn(Optional.empty());
		when(perspectives.assignablePerspectiveUuids(eq(org), anyCollection()))
				.thenAnswer(inv -> new ArrayList<>(inv.<Collection<UUID>>getArgument(1)));
		when(perspectives.teaPerspectiveRef(payments.uuid())).thenReturn(Optional.of(payments));

		// the component resolves to a row that does not fire now; with Payments among its perspectives,
		// to Payments' row, which fires
		when(resolver.resolveForComponent(any())).thenAnswer(inv -> notFiring());
		when(resolver.resolveForComponentWithPerspectives(any(), any())).thenAnswer(inv -> {
			Collection<UUID> next = inv.getArgument(1);
			return next.contains(payments.uuid()) ? firingPayments() : notFiring();
		});

		logs = new CapturingAppender();
		logs.start();
		org.apache.logging.log4j.core.Logger target = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ComponentService.class);
		levelBefore = target.getLevel();
		target.addAppender(logs);
		Configurator.setLevel(ComponentService.class.getName(), Level.WARN);
	}

	@AfterEach
	void tearDown() {
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(ComponentService.class)).removeAppender(logs);
		Configurator.setLevel(ComponentService.class.getName(), levelBefore);
		logs.stop();
	}

	private TeaResolvedProfile notFiring() {
		TeaProfileData p = TeaProfileData.builtInDefault(org);
		p.setPublishing(TeaPublishing.ENABLED);
		p.setAutoPublish(TeaAutoPublish.DISABLED);
		return TeaResolvedProfile.resolved(TeaProfileSource.ORGANIZATION, null, p);
	}

	private TeaResolvedProfile firingPayments() {
		TeaProfileData p = TeaProfileData.builtInDefault(org);
		p.setUuid(UUID.randomUUID());
		p.setScope(TeaProfileScope.PERSPECTIVE);
		p.setObject(payments.uuid());
		p.setVisibility(paymentsVisibility);
		p.setPublishing(TeaPublishing.ENABLED);
		p.setAutoPublish(TeaAutoPublish.AT_SHIPPED);
		p.setAutoPublishStamp(new TeaAutoPublishStamp(TeaAutoPublishAuthorization.hashOf(p), UUID.randomUUID(),
				TeaGrantBasis.ORG_ADMIN, Instant.now().toString(), null));
		return TeaResolvedProfile.resolved(TeaProfileSource.PERSPECTIVE, payments.uuid(), p);
	}

	private void stored(ComponentKind kind, UUID... stored) {
		ComponentData cd = new ComponentData();
		cd.setUuid(row.getUuid());
		cd.setName("widget");
		cd.setOrg(org);
		cd.setType(ComponentType.COMPONENT);
		cd.setKind(kind);
		cd.setPerspectives(new LinkedHashSet<>(List.of(stored)));
		row.setRecordData(Utils.dataToRecord(cd));
	}

	private Set<UUID> savedPerspectives() {
		ArgumentCaptor<Component> saved = ArgumentCaptor.forClass(Component.class);
		verify(repository).save(saved.capture());
		return ComponentData.dataFromRecord(saved.getValue()).getPerspectives();
	}

	private List<LogEvent> publicWarnings() {
		return logs.events.stream().filter(e -> e.getLevel() == Level.WARN
				&& e.getMessage().getFormattedMessage().contains(WARN_TEXT)).toList();
	}

	@Test
	void setPerspectivesThatStartsPublishAtShippedIsRefusedToAScopeAdmin() {
		stored(ComponentKind.GENERIC, other);
		assertEquals(REFUSAL, assertThrows(RelizaException.class, () -> service.setPerspectives(row.getUuid(),
				List.of(other, payments.uuid()), TeaCaller.SCOPE_ADMIN, WU)).getMessage());
		verify(repository, never()).save(any());
	}

	@Test
	void setPerspectivesThatStartsPublishAtShippedIsWrittenForAScopePublisher() throws RelizaException {
		stored(ComponentKind.GENERIC, other);
		service.setPerspectives(row.getUuid(), List.of(other, payments.uuid()), TeaCaller.SCOPE_PUBLISHER, WU);
		assertEquals(Set.of(other, payments.uuid()), savedPerspectives());
	}

	@Test
	void changePerspectivesThatStartsPublishAtShippedIsRefusedToAScopeAdminAndWrittenForAScopePublisher()
			throws RelizaException {
		stored(ComponentKind.GENERIC, other);
		assertEquals(REFUSAL, assertThrows(RelizaException.class, () -> service.changePerspectives(row.getUuid(),
				Set.of(payments.uuid()), Set.of(), TeaCaller.SCOPE_ADMIN, WU)).getMessage());
		verify(repository, never()).save(any());
		service.changePerspectives(row.getUuid(), Set.of(payments.uuid()), Set.of(), TeaCaller.SCOPE_PUBLISHER, WU);
		assertEquals(Set.of(other, payments.uuid()), savedPerspectives());
	}

	@Test
	void aSystemChangeThatStartsPublishAtShippedOnAnEligibleComponentIsRefused() {
		stored(ComponentKind.GENERIC, other);
		assertEquals(REFUSAL, assertThrows(RelizaException.class, () -> service.changePerspectives(row.getUuid(),
				Set.of(payments.uuid()), Set.of(), TeaCaller.SYSTEM, WU)).getMessage());
		verify(repository, never()).save(any());
		assertTrue(publicWarnings().isEmpty(), logs.events.toString());
	}

	@Test
	void aSystemJoinOfABoardDocumentStartsNothingAndIsWrittenWithThePublicWarning() throws RelizaException {
		paymentsVisibility = TeaVisibility.PUBLIC;
		stored(ComponentKind.BOARD_DOCUMENT, other);
		service.changePerspectives(row.getUuid(), Set.of(payments.uuid()), Set.of(), TeaCaller.SYSTEM, WU);
		assertEquals(Set.of(other, payments.uuid()), savedPerspectives());
		assertEquals(1, publicWarnings().size(), logs.events.toString());
	}
}
