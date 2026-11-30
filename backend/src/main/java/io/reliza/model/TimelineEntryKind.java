/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/** What a timeline entry on a Sent version records (FDAW-10, FDAW-1 D2 and O1): no clock, no state change. */
public enum TimelineEntryKind {
	AI_REQUEST_RECEIVED, RESPONSE_SENT, DECISION
}
