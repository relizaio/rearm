/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model.dto.notifications;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;

/**
 * The payload of an UPSTREAM_ALERT (TPF-183 design 3.2), for the organization's administrators. It carries no free
 * text: the sentences are fixed and written by {@code UpstreamAlertRenderSupport}. The supplied strings are exactly
 * four, {@code sourceName} here and {@code itemName}, {@code version} and {@code documentName} of an entry; every
 * other field is an enum, a number, a uuid or an instant.
 *
 * @param kind what the alert is about
 * @param org the organization that owns the source
 * @param source the upstream source
 * @param sourceName the source's name, typed by an administrator
 * @param follow the follow; null for SOURCE_FAILING
 * @param run the run that raised it; null when a sync raised it
 * @param sync the sync that raised it; null when a run raised it
 * @param entries at most {@link #MAX_ENTRIES} facts; fields a kind does not use are null
 * @param total the number of facts, which may exceed the entries
 * @param failures SOURCE_FAILING: the failed syncs in a row; null otherwise
 * @param failure SOURCE_FAILING: the name of the typed reason of the last failure; null otherwise
 * @param at when it was written, a UTC instant (serialised as an RFC 3339 string)
 * @param targetUsers who receives it: the organization's administrators when it was written
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UpstreamAlertPayload(UpstreamAlertKind kind, UUID org, UUID source, String sourceName, UUID follow,
		UUID run, UUID sync, List<Entry> entries, int total, Integer failures, String failure,
		@JsonFormat(shape = JsonFormat.Shape.STRING) Instant at, List<UUID> targetUsers) {

	/** The bound on what a supplier can make ReARM send: one event per kind and run or sync, this many entries. */
	public static final int MAX_ENTRIES = 20;

	/**
	 * One fact of an alert.
	 *
	 * @param itemName the supplier's name of the item (the release's product or component)
	 * @param version the supplier's version of the release
	 * @param driftKind DRIFT_HELD and DRIFT_ADAPTED: why the release does not fit
	 * @param depthBefore DRIFT_ADAPTED: the item's depth before the run
	 * @param depthAfter DRIFT_ADAPTED: the depth after it; NEW_COMPONENT: the depth applied
	 * @param documentName LINEAGE_HELD_ELSEWHERE: the supplier's name of the document
	 */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Entry(String itemName, String version, UpstreamDriftKind driftKind, Integer depthBefore,
			Integer depthAfter, String documentName) {
	}
}
