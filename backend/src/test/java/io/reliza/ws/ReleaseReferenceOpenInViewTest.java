/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import graphql.ExecutionResult;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.service.AuthorizationService;
import io.reliza.service.SharedReleaseService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * Release references under open-in-view (TPF-311 round 2, the tester's F-1; design 3.6 row W1, threat model threat
 * 1): the backend binds one EntityManager to a whole GraphQL request, so the fetcher's read of a release is still in
 * the persistence context when the service checks it. The service must decide from the committed release row: a
 * duplicate-component fold that moves the source release between the fetcher's read and the service is refused, and
 * a pinned target release is checked where it is now.
 */
class ReleaseReferenceOpenInViewTest extends ReleaseReferenceTestBase {

	@MockitoSpyBean AuthorizationService authorizationService;
	@Autowired EntityManagerFactory emf;
	@Autowired PlatformTransactionManager transactions;
	@Autowired EntityManager em;
	@Autowired SharedReleaseService sharedReleaseService;

	@AfterEach
	void unspy() {
		reset(authorizationService);
	}

	/** Moves {@code release} to {@code component} by SQL, as a committed fold leaves the release row. */
	private void moveRelease(UUID release, UUID component) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{component}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", component.toString(), release);
	}

	/** The fold commits after the fetcher's loads (K6) and before the service: at the first permission check (K8). */
	private void foldAtFirstPermissionCheck(UUID release, UUID component) throws Exception {
		AtomicBoolean done = new AtomicBoolean();
		doAnswer(inv -> {
			if (done.compareAndSet(false, true)) moveRelease(release, component);
			return inv.callRealMethod();
		}).when(authorizationService).isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any());
	}

	/** What {@code OpenEntityManagerInViewInterceptor.preHandle} does for a request: one EntityManager on the thread. */
	private <T> T inRequest(Callable<T> body) throws Exception {
		EntityManager requestEm = emf.createEntityManager();
		TransactionSynchronizationManager.bindResource(emf, new EntityManagerHolder(requestEm));
		try {
			return body.call();
		} finally {
			TransactionSynchronizationManager.unbindResource(emf);
			requestEm.close();
		}
	}

	private String sourceComponentOfOnlyRow(UUID org) {
		return jdbc.queryForObject("SELECT record_data->>'sourceComponent' FROM rearm.release_references"
				+ " WHERE record_data->>'org' = ?", String.class, org.toString());
	}

	@Test
	void aFoldBetweenTheFetcherAndTheServiceIsRefusedUnderARequestBoundEntityManager() throws Exception {
		World w = world();
		UUID x = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		signInAs(w.w());
		foldAtFirstPermissionCheck(w.d1(), x);
		ExecutionResult r = inRequest(() -> create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())));
		reset(authorizationService);
		assertEquals(NOT_AUTHORIZED, onlyError(r), "the service reads the release where it is now: " + r.getData());
		assertEquals(0, rowsOfOrg(w.org()), "no link with the old component is written");

		// a writer of the release's new component and of the target creates it, and no stale row stands in the way
		signInAs(user(w.org(), Map.of(x, PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE)));
		data(inRequest(() -> create(pin(w.d1(), "DESCRIBES", w.p(), w.p100()))), "createReleaseReference");
		assertEquals(x.toString(), sourceComponentOfOnlyRow(w.org()));
	}

	@Test
	void theSameFoldIsRefusedWithoutARequestBoundEntityManager() throws Exception {
		World w = world();
		UUID x = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		signInAs(w.w());
		foldAtFirstPermissionCheck(w.d1(), x);
		ExecutionResult r = create(pin(w.d1(), "DESCRIBES", w.p(), w.p100()));
		reset(authorizationService);
		assertEquals(NOT_AUTHORIZED, onlyError(r));
		assertEquals(0, rowsOfOrg(w.org()));
	}

	/** Runs {@code body} in a transaction that has loaded {@code release} and then moved it behind the entity manager. */
	private void withMovedRelease(UUID release, UUID component, Runnable body) {
		new TransactionTemplate(transactions).executeWithoutResult(s -> {
			assertEquals(release, sharedReleaseService.getReleaseDataLight(release).orElseThrow().getUuid());
			em.createNativeQuery("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{component}',"
					+ " to_jsonb(CAST(?1 AS text))) WHERE uuid = ?2").setParameter(1, component.toString())
					.setParameter(2, release).executeUpdate();
			body.run();
		});
	}

	@Test
	void theServiceReadsTheSourceReleaseFromItsCommittedRowNotThePersistenceContext() throws Exception {
		World w = world();
		UUID x = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(w.w());
		ReleaseReferenceInput in = new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(),
				null, null, null);
		assertThrows(AccessDeniedException.class,
				() -> withMovedRelease(w.d1(), x, () -> releaseReferenceService.create(w.org(), in, w.d(), wu)));
		assertEquals(0, rowsOfOrg(w.org()));

		// the move rolled back with the transaction; moved for good, the link takes the release's new component
		moveRelease(w.d1(), x);
		new TransactionTemplate(transactions).executeWithoutResult(s -> {
			sharedReleaseService.getReleaseDataLight(w.d1()).orElseThrow();
			releaseReferenceService.create(w.org(), in, x, wu);
		});
		assertEquals(x.toString(), sourceComponentOfOnlyRow(w.org()));
	}

	@Test
	void theServiceReadsAPinnedTargetReleaseFromItsCommittedRow() throws Exception {
		World w = world();
		UUID q = product(w.org());
		WhoUpdated wu = WhoUpdated.getWhoUpdated(w.w());
		ReleaseReferenceInput in = new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(),
				null, null, null);
		ReleaseReferenceRefusedException refused = assertThrows(ReleaseReferenceRefusedException.class,
				() -> withMovedRelease(w.p100(), q, () -> releaseReferenceService.create(w.org(), in, w.d(), wu)));
		assertEquals(Reason.TARGET_RELEASE_NOT_OF_COMPONENT, refused.getReason());
		assertEquals(0, rowsOfOrg(w.org()));
	}
}
