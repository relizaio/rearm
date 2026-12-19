/**
* Copyright 2019 - 2026 Reliza Incorporated. Licensed under MIT License.
* https://reliza.io
*/

package io.reliza.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.repositories.ReleaseRepository;

/**
 * Release touches that run in their OWN transaction after a commit: the attach-time touches and,
 * since TPF-272, the metrics compute's child-to-product push and its TPF-68 child nudge. They are invoked from
 * {@code afterCommit} synchronizations (see {@link io.reliza.common.TxUtils#afterCommitOrNow}),
 * where the just-completed transaction is still the ambient one: a plain {@code @Transactional}
 * (REQUIRED) modifying query would join it and fail with "No active transaction for update or
 * delete query". REQUIRES_NEW opens a fresh transaction for the touch.
 */
@Service
public class ReleaseMetricsTouchService {

	@Autowired
	private ReleaseRepository releaseRepository;

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void touchByDeliverableArtifact(String artifactUuid) {
		releaseRepository.disableJitForTransaction();
		releaseRepository.touchReleasesByScannedDeliverableArtifact(artifactUuid);
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void touchBySceArtifact(String artifactUuid) {
		releaseRepository.disableJitForTransaction();
		releaseRepository.touchReleasesByScannedSceArtifact(artifactUuid);
	}

	/**
	 * Re-queue one release after a commit that changed what its gather reads without saving the release
	 * row: new outbound deliverables on one of its variants. Guarded like every touch (a dirty, unfenced,
	 * not parked row is left alone), and it un-parks a release whose hold gathered nothing
	 * (ReleaseRepository.recordMetricsHeldEmpty), which nothing else would wake when the deliverables'
	 * artifacts are already scanned or never scan.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void touchRelease(UUID release) {
		releaseRepository.touchForMetricsRecompute(release);
	}

	/**
	 * TPF-272: the products a release's metrics change re-queues (the statement the push used inside
	 * the compute before), in ascending uuid order. Read after the release's commit, so a product
	 * created while that compute was open is found too.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public List<UUID> findProductsToRequeue(UUID org, UUID release) {
		// The skip test's cost estimate would otherwise pull the read over the JIT threshold.
		releaseRepository.disableJitForTransaction();
		List<UUID> products = new ArrayList<>(releaseRepository.findProductUuidsToRequeueByRelease(
				org.toString(), release.toString()));
		Collections.sort(products);
		return products;
	}

	/**
	 * TPF-272: re-queue one product after a child's commit without waiting for its row. True when the
	 * row was free and the guarded touch ran; false, with nothing written, when the row is locked (a
	 * compute of the product in flight) or gone: the caller then hands it to the push executor.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public boolean tryRequeueProductAfterChildCommit(UUID product) {
		if (releaseRepository.tryLockForMetricsPush(product).isEmpty()) return false;
		releaseRepository.touchForMetricsRecompute(product);
		return true;
	}

	/**
	 * TPF-272: re-queue one product after a child's commit, waiting for its row first: a compute of
	 * the product in flight ends before the guarded touch decides on what it committed. Runs on the
	 * push executor, never on a committing thread.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void requeueProductAfterChildCommit(UUID product) {
		releaseRepository.lockForMetricsPush(product);
		releaseRepository.touchForMetricsRecompute(product);
	}

	/** TPF-272: the TPF-68 nudge's selection, read after the product's commit, in ascending uuid order. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public List<UUID> findSettledUnscannedAmong(Collection<UUID> candidates) {
		List<UUID> eligible = new ArrayList<>(releaseRepository.findSettledUnscannedAmong(candidates));
		Collections.sort(eligible);
		return eligible;
	}

	/**
	 * TPF-272: the TPF-68 nudge of one child, without waiting for its row. False, with nothing
	 * written, when the child's row is locked (mostly a compute of it in flight) or gone.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public boolean tryNudgeChild(UUID child) {
		if (releaseRepository.tryLockForMetricsPush(child).isEmpty()) return false;
		releaseRepository.touchForMetricsRecompute(child);
		return true;
	}
}
