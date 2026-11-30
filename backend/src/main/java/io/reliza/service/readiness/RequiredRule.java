/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

/** A rule the gate requires a row of, with the label a refusal names it by (FDAW-16 3.2). */
public record RequiredRule(String id, String label) {}
