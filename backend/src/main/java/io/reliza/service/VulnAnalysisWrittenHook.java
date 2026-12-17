/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.List;

import io.reliza.model.VulnAnalysisData;

/**
 * Told of the analyses one transaction wrote (TPF-293 3.12). {@link VulnAnalysisUpdateService} calls it as the first
 * step of {@code processVulnAnalysisUpdates}, after the writer's commit and outside its transaction, on the executor
 * that runs the recompute of the artifacts and releases the analyses affect. Optional: without an implementation the
 * call is skipped.
 */
public interface VulnAnalysisWrittenHook {

	/**
	 * Called once per hand-off with the analyses it carries. May read and write in transactions of its own. A
	 * {@link RuntimeException} it throws is caught and logged by the caller, and the recompute that follows runs
	 * whatever happened here.
	 */
	void onAnalysesWritten(List<VulnAnalysisData> written);
}
