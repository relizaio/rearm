/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

/**
 * One REQUIRED check of the engine's {@code fda-premarket} profile as a build's check read it (FDAW-16 3.3): the engine's
 * check id, its status as the engine wrote it, and its three counts; an absent {@code justified} reads 0.
 */
public record EngineCheck(String id, String status, int passed, int total, int justified) implements Serializable {}
