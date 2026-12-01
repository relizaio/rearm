/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

/** One readiness row as a Final version stores it (FDAW-16 3.7): the manifest's check row plus its text. */
public record CheckRow(String rule, String severity, String outcome, int count, Integer justified, String text)
		implements Serializable {}
