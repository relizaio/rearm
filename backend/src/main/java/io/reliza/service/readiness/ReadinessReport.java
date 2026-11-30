/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.List;

/** Every rule's row in the rules' order, and the rule set's version (FDAW-16 3.2). */
public record ReadinessReport(String ruleSetVersion, List<ReadinessRow> rows) {}
