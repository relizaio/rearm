/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.VcsType;
import io.reliza.exceptions.ComponentCreationContendedException;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.repositories.ComponentRepository;

/**
 * TPF-275 3.2, 3.3 steps 1 and 2, D2, D3, D7 and D8, mutation round for TPF-276: what the entry method
 * of a creating call refuses before it provisions anything or asks for the lock, what it hands to
 * the provisioning and to the locked method, the retry and its log line, and the bounded wait's
 * hook and constants. The service runs with mocked collaborators (the locked method behind the
 * bean's proxy is the mock {@code self}); no database.
 */
public class ComponentAutoCreateValidationTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID ORG = UUID.randomUUID();
	private static final String NEEDS_VCS_URI = "createComponentIfMissing needs vcsUri: a component is created on a repository";
	private static final String URI = "https://github.com/tpf276/validation";
	private static final String CLEAN_URI = "github.com/tpf276/validation";

	private ComponentRepository repository;
	private VcsRepositoryService vcsRepositoryService;
	private ComponentService self;
	private ComponentService service;
	private ProgrammaticAuthContext authCtx;
	private UUID provisioned;
	private ComponentService.AutoCreateResult locked;

	@BeforeEach
	void wire() throws RelizaException {
		repository = mock(ComponentRepository.class);
		vcsRepositoryService = mock(VcsRepositoryService.class);
		self = mock(ComponentService.class);
		service = new ComponentService(repository, "http://localhost");
		ReflectionTestUtils.setField(service, "vcsRepositoryService", vcsRepositoryService);
		ReflectionTestUtils.setField(service, "self", self);
		authCtx = new ProgrammaticAuthContext(null, ORG);
		provisioned = UUID.randomUUID();
		locked = new ComponentService.AutoCreateResult(ComponentService.AutoCreateOutcome.CREATED, new ComponentData());
		when(vcsRepositoryService.provisionVcsRepository(any(), any(), any(), any(), any())).thenReturn(provisioned);
		when(self.lockResolveAndCreate(any(), any(), any(), any(), any())).thenReturn(locked);
	}

	private static Map<String, Object> input(String reference, String vcsUri, String createComponentName) {
		Map<String, Object> in = new HashMap<>();
		if (null != reference) in.put(CommonVariables.COMPONENT_FIELD, reference);
		if (null != vcsUri) in.put("vcsUri", vcsUri);
		if (null != createComponentName) in.put("createComponentName", createComponentName);
		in.put("repoPath", ".");
		in.put("createComponentIfMissing", true);
		return in;
	}

	private void assertNothingStarted() throws RelizaException {
		verify(vcsRepositoryService, never()).provisionVcsRepository(any(), any(), any(), any(), any());
		verify(vcsRepositoryService, never()).provisionVcsRepository(any(), any(), any(), any());
		verify(self, never()).lockResolveAndCreate(any(), any(), any(), any(), any());
		verify(repository, never()).lockAutoCreate(anyInt(), anyString());
	}

	private String refusal(Map<String, Object> in) {
		return assertThrows(RelizaException.class, () -> service.createComponentIfStillMissing(in, authCtx, null, null, WU)).getMessage();
	}

	// ---------------------------------------------------------------- the refusals before anything is written

	@Test
	void aCallWithoutAnOrganizationIsAnIllegalArgumentAndStartsNothing() throws RelizaException {
		Map<String, Object> in = input("svc", URI, null);
		IllegalArgumentException noContext = assertThrows(IllegalArgumentException.class,
				() -> service.createComponentIfStillMissing(in, null, null, null, WU));
		assertEquals("a component is created in the organization of the key", noContext.getMessage());
		assertThrows(IllegalArgumentException.class,
				() -> service.createComponentIfStillMissing(in, new ProgrammaticAuthContext(null, null), null, null, WU));
		assertNothingStarted();
	}

	@Test
	void aReferenceOfSpacesIsRefusedFirstAndStartsNothing() throws RelizaException {
		assertEquals("Component name must not be empty", refusal(input("   ", URI, null)));
		assertEquals("Component name must not be empty", refusal(input(" ", null, null)), "before the missing vcsUri is looked at");
		assertEquals("Component name must not be empty", refusal(input("  ", URI, "something else")));
		assertNothingStarted();
	}

	@Test
	void aMissingOrBlankVcsUriIsRefusedWithAndWithoutAReference() throws RelizaException {
		for (String vcsUri : new String[] { null, "", " ", "   \t" }) {
			assertEquals(NEEDS_VCS_URI, refusal(input("svc", vcsUri, null)), "name, vcsUri '" + vcsUri + "'");
			assertEquals(NEEDS_VCS_URI, refusal(input(null, vcsUri, "named")), "no reference, vcsUri '" + vcsUri + "'");
			assertEquals(NEEDS_VCS_URI, refusal(input("", vcsUri, null)), "empty reference, vcsUri '" + vcsUri + "'");
		}
		assertNothingStarted();
	}

	@Test
	void createComponentNameMustBeAbsentBlankOrTheReferenceForANameAndTheRefusalSaysSo() throws RelizaException {
		for (String accepted : new String[] { null, "", " ", "   ", "Svc", "svc", "SVC", "  sVc ", " svc" }) {
			assertSame(locked, assertDoesNotThrow(() -> service.createComponentIfStillMissing(input(" Svc ", URI, accepted), authCtx, null, null, WU)),
					"createComponentName '" + accepted + "' for the reference ' Svc '");
		}
		verify(self, times(9)).lockResolveAndCreate(any(), any(), any(), any(), any());

		verify(vcsRepositoryService, times(9)).provisionVcsRepository(any(), any(), any(), any(), any());
		for (String refused : new String[] { "other", "svc2", "s vc", "svc.", "sv" }) {
			assertEquals("createComponentName '" + refused + "' does not match the component reference 'Svc': "
					+ "a component created through a name reference takes the reference as its name",
					refusal(input(" Svc ", URI, refused)));
		}
		assertEquals("createComponentName '  other  ' does not match the component reference 'Svc': "
				+ "a component created through a name reference takes the reference as its name",
				refusal(input("  Svc  ", URI, "  other  ")), "the given text as it was sent, the reference trimmed");
		verify(vcsRepositoryService, times(9)).provisionVcsRepository(any(), any(), any(), any(), any());
		verify(self, times(9)).lockResolveAndCreate(any(), any(), any(), any(), any());
	}

	@Test
	void createComponentNameIsNotCheckedWithoutANameReference() throws RelizaException {
		UUID uuid = UUID.randomUUID();
		for (String reference : new String[] { null, "", uuid.toString(), " " + uuid + " " }) {
			assertSame(locked, assertDoesNotThrow(() -> service.createComponentIfStillMissing(input(reference, URI, "any name at all"), authCtx, null, null, WU)),
					"reference '" + reference + "'");
		}
		verify(self, times(4)).lockResolveAndCreate(any(), any(), any(), any(), any());
	}

	// ---------------------------------------------------------------- what is handed on

	@Test
	void theRepositoryIsProvisionedOnTheCleanUriWithTheDisplayNameAndTypeAndTheLockedMethodGetsEverythingElse() throws RelizaException {
		Map<String, Object> in = input("svc", "https://user:secret@github.com/tpf276/validation.git", null);
		in.put("vcsDisplayName", "Validation repo");
		UUID perspective = UUID.randomUUID();
		assertSame(locked, service.createComponentIfStillMissing(in, authCtx, perspective, VcsType.SUBVERSION, WU));
		verify(vcsRepositoryService).provisionVcsRepository(ORG, "github.com/tpf276/validation", "Validation repo", VcsType.SUBVERSION, WU);
		verify(self).lockResolveAndCreate(in, authCtx, provisioned, perspective, WU);
	}

	@Test
	void theRetryProvisionsWithTheSameArgumentsAndTheLockedMethodGetsTheCommittedRow() throws RelizaException {
		UUID committed = UUID.randomUUID();
		when(vcsRepositoryService.provisionVcsRepository(eq(ORG), eq(CLEAN_URI), eq("Display"), eq(VcsType.MERCURIAL), any()))
				.thenThrow(new DataIntegrityViolationException("duplicate key")).thenReturn(committed);
		Map<String, Object> in = input("svc", URI, null);
		in.put("vcsDisplayName", "Display");
		service.createComponentIfStillMissing(in, authCtx, null, VcsType.MERCURIAL, WU);
		verify(vcsRepositoryService, times(2)).provisionVcsRepository(ORG, CLEAN_URI, "Display", VcsType.MERCURIAL, WU);
		verify(self).lockResolveAndCreate(in, authCtx, committed, null, WU);
	}

	@Test
	void anUnsetTypeIsGitOnTheFirstCallAndOnTheRetry() throws RelizaException {
		when(vcsRepositoryService.provisionVcsRepository(eq(ORG), eq(CLEAN_URI), any(), eq(VcsType.GIT), any()))
				.thenThrow(new DataIntegrityViolationException("duplicate key")).thenReturn(provisioned);
		service.createComponentIfStillMissing(input("svc", URI, null), authCtx, null, null, WU);
		verify(vcsRepositoryService, times(2)).provisionVcsRepository(ORG, CLEAN_URI, null, VcsType.GIT, WU);
	}

	@Test
	void onlyAnIntegrityViolationIsRetried() throws RelizaException {
		when(vcsRepositoryService.provisionVcsRepository(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("not a collision"));
		assertThrows(IllegalStateException.class, () -> service.createComponentIfStillMissing(input("svc", URI, null), authCtx, null, null, WU));
		verify(vcsRepositoryService, times(1)).provisionVcsRepository(any(), any(), any(), any(), any());
		verify(self, never()).lockResolveAndCreate(any(), any(), any(), any(), any());
	}

	// ---------------------------------------------------------------- the log line of the retry

	/** In-memory appender on ComponentService's own logger. */
	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private CapturingAppender capture;

	@AfterEach
	void stopCapture() {
		if (null == capture) return;
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(ComponentService.class)).removeAppender(capture);
		capture.stop();
	}

	private void capture() {
		capture = new CapturingAppender();
		capture.start();
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(ComponentService.class)).addAppender(capture);
	}

	@Test
	void aCollisionIsLoggedOnceAtErrorWithTheThrowableAndNothingIsLoggedWithout() throws RelizaException {
		capture();
		service.createComponentIfStillMissing(input("svc", URI, null), authCtx, null, null, WU);
		assertEquals(List.of(), capture.events.stream().filter(e -> e.getMessage().getFormattedMessage().contains("collided")).toList());

		DataIntegrityViolationException collision = new DataIntegrityViolationException("duplicate key");
		when(vcsRepositoryService.provisionVcsRepository(any(), any(), any(), any(), any())).thenThrow(collision).thenReturn(provisioned);
		service.createComponentIfStillMissing(input("svc", URI, null), authCtx, null, null, WU);
		List<LogEvent> lines = capture.events.stream().filter(e -> e.getMessage().getFormattedMessage().contains("collided")).toList();
		assertEquals(1, lines.size(), capture.events.toString());
		assertEquals(Level.ERROR, lines.get(0).getLevel());
		assertTrue(lines.get(0).getMessage().getFormattedMessage().contains("orgUuid=" + ORG), lines.get(0).getMessage().getFormattedMessage());
		assertSame(collision, lines.get(0).getThrown(), "the throwable is logged, not only its text");
		assertTrue(!lines.get(0).getMessage().getFormattedMessage().contains(URI), "the repository is not named in the line");
	}

	// ---------------------------------------------------------------- the bounded wait (3.3.3, D7)

	@Test
	void theLockWaitIsThirtySecondsUntilATestShortensIt() {
		assertEquals("30s", ComponentService.AUTO_CREATE_LOCK_TIMEOUT);
		assertEquals("30s", service.getAutoCreateLockTimeout());
		assertEquals("Component creation for this name or repository path is in progress in another request; retry",
				ComponentService.AUTO_CREATE_CONTENDED_TEXT);
	}

	@Test
	void theTestHookNeverSetsAnUnboundedWait() {
		for (String unbounded : new String[] { null, "", " ", "0", "00", "0s", "0ms", " 0 ", "0 ms", "000s", "0min" }) {
			assertThrows(IllegalArgumentException.class, () -> service.setAutoCreateLockTimeoutForTests(unbounded), "'" + unbounded + "'");
			assertEquals("30s", service.getAutoCreateLockTimeout(), "a refused value changes nothing: '" + unbounded + "'");
		}
		assertEquals("the auto-create lock wait must be bounded",
				assertThrows(IllegalArgumentException.class, () -> service.setAutoCreateLockTimeoutForTests("0")).getMessage());
		for (String bounded : new String[] { "1s", "10", "100ms", "05s", "30s", "1000" }) {
			service.setAutoCreateLockTimeoutForTests(bounded);
			assertEquals(bounded, service.getAutoCreateLockTimeout());
		}
		service.setAutoCreateLockTimeoutForTests("  2s ");
		assertEquals("2s", service.getAutoCreateLockTimeout(), "trimmed");
		service.setAutoCreateLockTimeoutForTests(ComponentService.AUTO_CREATE_LOCK_TIMEOUT);
		assertEquals("30s", service.getAutoCreateLockTimeout());
	}

	@Test
	void theContendedRefusalKeepsTheLockFailureAsItsCause() {
		PessimisticLockingFailureException failure = new PessimisticLockingFailureException("lock timeout");
		ComponentCreationContendedException e = new ComponentCreationContendedException(ComponentService.AUTO_CREATE_CONTENDED_TEXT, failure);
		assertEquals(ComponentService.AUTO_CREATE_CONTENDED_TEXT, e.getMessage());
		assertSame(failure, e.getCause());
		assertTrue(RelizaException.class.isAssignableFrom(ComponentCreationContendedException.class));
	}
}
