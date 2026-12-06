/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.reliza.model.ReleaseData;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;
import io.reliza.service.SafetyContextTrustPolicy.Rejection;

/**
 * The rejected-level hold's reads (SAFE-68) for one {@code importAll} call or one recheck unit
 * ({@code rematchUnit}): the REJECTED proposal rows and the MANUAL record rows of each (org, purl),
 * and the release of each rejection's upload release (present or gone), each read at most once and
 * reused for every candidate or row of the unit. Not a Spring bean: created with {@code new} after
 * the unit's locks and kept only in that method's local variable.
 *
 * <p>Valid only inside one transaction that holds the line locks of every row it is asked about:
 * no other transaction can then reject or manually accept a row of those hold keys, and the unit
 * itself writes no counted rejection and no MANUAL record (the recheck's import-mode rejection has
 * no kind and no actor and never counts). A later change that makes a unit write a counted
 * rejection or a MANUAL record must drop the memo of that (org, purl) at that write.
 */
public final class SafetyContextHoldReads {

	/** The key of both hold reads: the org and the canonical purl. */
	record HoldReadKey(UUID org, String componentPurl) {}

	/**
	 * One REJECTED proposal row as read: the rejection without its chain, and its upload release
	 * (null when the row names none), from which the chain is built when it is needed.
	 */
	record RejectionRow(Rejection rejection, UUID releaseUuid) {}

	final Map<HoldReadKey, List<RejectionRow>> rejections = new HashMap<>();
	final Map<HoldReadKey, List<LevelDecision>> manualAcceptances = new HashMap<>();
	final Map<UUID, Optional<ReleaseData>> releases = new HashMap<>();
}
