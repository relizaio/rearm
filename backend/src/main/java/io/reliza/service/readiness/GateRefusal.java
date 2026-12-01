/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import io.reliza.model.SubmissionRefusal;

/** The gate's answer when it refuses (FDAW-16 3.2): the refusal value and its text, without the release prefix. */
public record GateRefusal(SubmissionRefusal refusal, String text) {}
