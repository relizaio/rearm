/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.UUID;

/**
 * The bulk act of a BULK gap group (FDAW-22 3.3 item 6): what it selected, when and by whom (a display name,
 * never an e-mail). Deliberately without the act's release, counts or list hash: those describe the act across
 * the organisation, and the read is gated on one release (REQ-415).
 */
public record SupportGapBulkActRef(UUID uuid, SupportBulkActKind kind, String form, String type, String namespace,
		String assertedByName, String assertedDate) {}
