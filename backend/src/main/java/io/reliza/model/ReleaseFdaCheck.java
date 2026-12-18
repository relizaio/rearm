/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import io.reliza.service.readiness.ReadinessReport;

/**
 * The fda readiness check of a release's newest versioned release SBOM (FDAW-197 3.3), run now and stored nowhere.
 * {@code profileName} is the head checked (null only when the release has none); {@code message} says why nothing
 * was checked (null when CHECKED); the pin, checker, ranAt, verdict, score and readiness rows are null unless
 * CHECKED; {@code notes} is never null.
 */
public record ReleaseFdaCheck(UUID release, String profileName, List<String> profiles, ReleaseFdaCheckState state,
		String message, ReleaseSbomRef releaseSbom, String checker, ZonedDateTime ranAt, String verdict,
		Integer score, ReadinessReport readiness, List<String> notes) {

	public ReleaseFdaCheck {
		profiles = null == profiles ? List.of() : List.copyOf(profiles);
		notes = null == notes ? List.of() : List.copyOf(notes);
	}
}
