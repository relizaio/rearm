/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.VulnAnalysisData;
import lombok.extern.slf4j.Slf4j;

/**
 * Hands the recompute that follows an analysis write to {@link VulnAnalysisUpdateService} once the
 * write is visible to other connections (TPF-217). {@code VulnAnalysisService.saveVulnAnalysis} is
 * the one writer of analyses and the only caller of {@link #analysisWritten}.
 *
 * <p><b>When.</b> With a transaction synchronization active the write is collected for after the
 * commit of the current (innermost) transaction; a transaction that rolls back hands nothing off.
 * With none active (the update path, which has no transaction of its own) the hand-off happens at
 * once, with a list of one: the repository's save has committed by then.
 *
 * <p><b>One hand-off per transaction.</b> Every analysis a transaction writes goes into one
 * collector, a synchronization of that transaction found among the thread's current
 * synchronizations, keyed by analysis uuid in the order of the first write (a later write of the
 * same analysis replaces the copy). Its {@code afterCommit} makes one hand-off with all of them, so
 * a document that writes many analyses to one release costs one task and one recompute of that
 * release. The collector is looked up through the synchronization list and not through a bound
 * resource because Spring swaps that list on suspend and resume: a {@code REQUIRES_NEW} transaction
 * inside another gets a collector of its own and hands off at its own commit.
 *
 * <p><b>Detached from the finished transaction.</b> The hand-off calls an {@code @Async} method, which
 * may run on the calling thread: always in the test build, and in production when the executor's
 * queue is full (caller-runs). Inside {@code afterCommit} that thread still carries the finished
 * transaction, and a {@code @Transactional} recompute would join it and fail on its first lock. So,
 * whenever an actual transaction is bound at the hand-off, the call is made in a
 * {@code PROPAGATION_NOT_SUPPORTED} scope, which suspends the finished transaction (its resources and
 * its remaining callbacks) and resumes it afterwards. {@code NOT_SUPPORTED} and not
 * {@code REQUIRES_NEW}: one new transaction around an inline run would make it one long transaction
 * over every affected release, in which one failed release rolls all of them back. Inside the scope
 * the scope's own synchronization, which nobody has registered anything on, is switched off for the
 * length of the call and put back before the scope completes: the committing thread is then in the
 * state of a pool thread (no synchronization, no transaction, nothing bound), so code that registers
 * after-commit work outside a transaction runs it at once, and reads outside a transaction do not
 * share one EntityManager. Only a synchronization that is active and empty is switched off, so a
 * callback somebody registered is never dropped.
 *
 * <p><b>Failures.</b> The writes are committed when the hand-off runs, so a hand-off that throws is
 * logged once at ERROR with the identifiers of the analyses it carried and not rethrown: rethrowing
 * would tell the committer that its own work failed and would skip the callbacks registered after
 * this one. There is no retry; the release is caught up by its next compute.
 */
@Service
@Slf4j
public class VulnAnalysisRecomputeDispatcher {

	@Autowired
	private VulnAnalysisUpdateService vulnAnalysisUpdateService;

	@Autowired
	private PlatformTransactionManager transactionManager;

	/**
	 * At most this many analyses are named in the ERROR line of a failed hand-off; the rest are
	 * counted. One transaction may write up to 5000.
	 */
	static final int MAX_ANALYSES_IN_FAILURE_LINE = 20;

	/**
	 * Called by the writer right after an analysis is saved, with the saved copy: collects it for one
	 * hand-off after the commit of the current transaction, or hands it off at once when there is none.
	 */
	public void analysisWritten(VulnAnalysisData saved) {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			collectorOfCurrentTransaction().add(saved);
		} else {
			handOff(List.of(saved));
		}
	}

	/** The collector of the current transaction, registered on the first write. */
	private Collector collectorOfCurrentTransaction() {
		for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
			if (s instanceof Collector c && c.of(this)) {
				return c;
			}
		}
		Collector c = new Collector();
		TransactionSynchronizationManager.registerSynchronization(c);
		return c;
	}

	/** The analyses one transaction wrote, handed off together at its commit. */
	private final class Collector implements TransactionSynchronization {

		private final Map<UUID, VulnAnalysisData> written = new LinkedHashMap<>();

		boolean of(VulnAnalysisRecomputeDispatcher dispatcher) {
			return VulnAnalysisRecomputeDispatcher.this == dispatcher;
		}

		void add(VulnAnalysisData saved) {
			written.put(saved.getUuid(), saved);
		}

		@Override
		public void afterCommit() {
			handOff(List.copyOf(written.values()));
		}
	}

	private void handOff(List<VulnAnalysisData> written) {
		try {
			if (TransactionSynchronizationManager.isActualTransactionActive()) {
				detached(() -> vulnAnalysisUpdateService.processVulnAnalysisUpdates(written));
			} else {
				vulnAnalysisUpdateService.processVulnAnalysisUpdates(written);
			}
		} catch (RuntimeException e) {
			log.error("The recompute after the analysis write could not be handed off; {}", identifiers(written), e);
		}
	}

	/**
	 * The identifiers of the analyses of a failed hand-off, no content: for each one
	 * {@code analysis=<uuid> scope=<scope> scopeUuid=<uuid>}, at most
	 * {@link #MAX_ANALYSES_IN_FAILURE_LINE} of them, then how many more there were.
	 */
	static String identifiers(List<VulnAnalysisData> written) {
		String named = written.stream().limit(MAX_ANALYSES_IN_FAILURE_LINE)
				.map(va -> "analysis=" + va.getUuid() + " scope=" + va.getScope() + " scopeUuid=" + va.getScopeUuid())
				.collect(Collectors.joining(", "));
		int more = written.size() - MAX_ANALYSES_IN_FAILURE_LINE;
		return more > 0 ? named + " and " + more + " more of " + written.size() + " analyses" : named;
	}

	/**
	 * Runs {@code handOff} with the thread's transaction suspended and no synchronization active; the
	 * scope's own, empty synchronization is put back before the scope completes, which then resumes
	 * the suspended transaction with its remaining callbacks.
	 */
	private void detached(Runnable handOff) {
		TransactionTemplate detach = new TransactionTemplate(transactionManager);
		detach.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
		detach.executeWithoutResult(status -> {
			boolean ownEmpty = TransactionSynchronizationManager.isSynchronizationActive()
					&& TransactionSynchronizationManager.getSynchronizations().isEmpty();
			if (ownEmpty) TransactionSynchronizationManager.clearSynchronization();
			try {
				handOff.run();
			} finally {
				if (ownEmpty) TransactionSynchronizationManager.initSynchronization();
			}
		});
	}
}
