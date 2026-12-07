/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.VcsType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.repositories.ComponentRepository;

/**
 * TPF-275 T-1421 (D8): the provisioning step of createComponentIfStillMissing provisions the
 * repository once more when the first call collides with a concurrent one, and a second
 * collision propagates before the lock is asked for. The service runs with mocked collaborators;
 * the locked method behind the bean's proxy is the mock {@code self}.
 */
public class ComponentAutoCreateProvisionRetryTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID ORG = UUID.randomUUID();

	private ComponentRepository repository;
	private VcsRepositoryService vcsRepositoryService;
	private ComponentService self;
	private ComponentService service;
	private ProgrammaticAuthContext authCtx;
	private Map<String, Object> input;

	@BeforeEach
	void wire() {
		repository = mock(ComponentRepository.class);
		vcsRepositoryService = mock(VcsRepositoryService.class);
		self = mock(ComponentService.class);
		service = new ComponentService(repository, "http://localhost");
		ReflectionTestUtils.setField(service, "vcsRepositoryService", vcsRepositoryService);
		ReflectionTestUtils.setField(service, "self", self);
		authCtx = new ProgrammaticAuthContext(null, ORG);
		input = new HashMap<>();
		input.put(CommonVariables.COMPONENT_FIELD, "tpf275-retry");
		input.put("vcsUri", "https://github.com/tpf275/retry");
		input.put("repoPath", ".");
		input.put("createComponentIfMissing", true);
	}

	private static DataIntegrityViolationException collision() {
		return new DataIntegrityViolationException("duplicate key value violates unique constraint vcs_repositories_org_uri_unique");
	}

	@Test
	void oneCollisionIsProvisionedOnceMoreAndCreatesOnTheCommittedRow() throws RelizaException {
		UUID committed = UUID.randomUUID();
		when(vcsRepositoryService.provisionVcsRepository(eq(ORG), eq("github.com/tpf275/retry"), any(), eq(VcsType.GIT), any()))
				.thenThrow(collision()).thenReturn(committed);
		ComponentService.AutoCreateResult created = new ComponentService.AutoCreateResult(
				ComponentService.AutoCreateOutcome.CREATED, new ComponentData());
		when(self.lockResolveAndCreate(input, authCtx, committed, null, WU)).thenReturn(created);

		assertSame(created, service.createComponentIfStillMissing(input, authCtx, null, null, WU));
		verify(vcsRepositoryService, times(2)).provisionVcsRepository(eq(ORG), eq("github.com/tpf275/retry"), any(),
				eq(VcsType.GIT), any());
		verify(self).lockResolveAndCreate(input, authCtx, committed, null, WU);
	}

	@Test
	void aSecondCollisionPropagatesBeforeTheLock() throws RelizaException {
		when(vcsRepositoryService.provisionVcsRepository(eq(ORG), eq("github.com/tpf275/retry"), any(), eq(VcsType.GIT), any()))
				.thenThrow(collision()).thenThrow(collision());

		assertThrows(DataIntegrityViolationException.class,
				() -> service.createComponentIfStillMissing(input, authCtx, null, null, WU));
		verify(vcsRepositoryService, times(2)).provisionVcsRepository(eq(ORG), eq("github.com/tpf275/retry"), any(),
				eq(VcsType.GIT), any());
		verify(repository, never()).lockAutoCreate(anyInt(), anyString());
		verify(self, never()).lockResolveAndCreate(any(), any(), any(), any(), any());
	}
}
