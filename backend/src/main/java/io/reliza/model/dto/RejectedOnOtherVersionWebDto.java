/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

/**
 * GraphQL type SafetyRejectedOnOtherVersion (SAFE-72): a reviewer's rejection of a proposal's level and
 * scheme on an earlier version of the same package that still holds there, counted only from rejections
 * the caller may read (architecture d5). {@code version} carries an rpm or deb epoch qualifier folded in
 * as {@code <epoch>:<version>}; {@code otherVersionCount} is how many other earlier versions have one.
 */
public record RejectedOnOtherVersionWebDto(String version, String level, Integer otherVersionCount) {}
