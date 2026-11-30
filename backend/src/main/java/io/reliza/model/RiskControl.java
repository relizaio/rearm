/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

/** One risk control: its kind and a one-line description. */
public record RiskControl(RiskControlType type, String description) implements Serializable {}
