/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * The re-run of a Final version's check (FDAW-16 3.9a): the engine report the version's CHECK_REPORT part stored and
 * the report the engine gives now on the same pinned release SBOM, each as the report string
 * {@code releaseSbomScore} returns, with the checker ({@code <engine name> <engine version>}) that made it. A read:
 * nothing of it is stored.
 */
public record CheckRerun(String storedChecker, String stored, String freshChecker, String fresh) {}
