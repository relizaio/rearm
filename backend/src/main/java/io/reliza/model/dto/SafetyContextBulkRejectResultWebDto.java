/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.List;
import java.util.UUID;

import io.reliza.model.ProposalStatus;
import lombok.Data;

/**
 * The answer of one bulk reject call (GraphQL type SafetyContextBulkRejectResult, SAFE-8 REQ-805):
 * the count of each outcome, the call's batch (null when nothing was rejected) and one row per
 * proposal the call answers about, in ascending uuid order.
 */
@Data
public class SafetyContextBulkRejectResultWebDto {

	/**
	 * REJECTED by this call; ALREADY_DECIDED (not PENDING when locked); NOT_PERMITTED (listed to the
	 * caller, not writable); NOT_FOUND (unknown, another org's, or neither listable nor writable);
	 * RESTORED (back to PENDING because a row this call rejected had superseded it).
	 */
	public enum Outcome { REJECTED, ALREADY_DECIDED, NOT_PERMITTED, NOT_FOUND, RESTORED }

	/** One proposal's outcome; {@code status} is its status after the call (null for NOT_FOUND). */
	public record Row(UUID uuid, Outcome outcome, ProposalStatus status) {}

	private int rejected;
	private int alreadyDecided;
	private int notPermitted;
	private int notFound;
	private int restored;
	private UUID batch;
	private List<Row> rows = List.of();
}
