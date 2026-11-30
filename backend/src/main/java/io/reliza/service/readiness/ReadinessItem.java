/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

/** One item a readiness row may list (FDAW-73 3.9); no rule of FDAW-16 lists items. */
public record ReadinessItem(String key, String label, String detail) {}
