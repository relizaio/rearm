/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * The compact record of a draft build's readiness check (FDAW-16 3.3), read from the build's CHECK_REPORT part:
 * the engine ({@code <name> <version>}), the profile ({@code fda-premarket}, {@code fda} in an older report), when
 * it ran, the profile's verdict and score, the ten REQUIRED checks in the order of the rules, the injector's count of
 * components without an identifier, the count of those that may be described as vendored, the release SBOM pin that
 * was checked, and the number of dependency links ReARM inferred in that SBOM (FDAW-160 3.4; boxed, null for a build
 * stored before it). Record only, not on the wire.
 */
public record BuildCheck(String checkerVersion, String profile, ZonedDateTime ranAt, String verdict, Integer score,
		List<EngineCheck> checks, Integer unidentifiedComponents, Integer describableComponents,
		ReleaseSbomRef releaseSbom, Integer inferredDependencyLinks) implements Serializable {}
