/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.util.UUID;

/**
 * Told when a changed metrics document of a release is stored (TPF-291 3.9). {@link SharedReleaseService}
 * calls it from {@code saveReleaseMetrics}, the one place every changed findings document of a release
 * passes, inside the transaction of the write. Optional: without an implementation the call is skipped.
 */
public interface ReleaseMetricsChangeHook {

	/**
	 * Called inside the transaction that stored a changed metrics document of the release. Must not throw,
	 * must not run a statement on the calling thread and must not hold the write: work that reads or
	 * writes belongs after the commit.
	 */
	void onReleaseMetricsSaved(UUID release);
}
