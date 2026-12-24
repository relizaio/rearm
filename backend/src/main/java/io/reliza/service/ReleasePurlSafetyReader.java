/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.model.ReleaseData;
import io.reliza.service.SafetyContextReleaseViewService.ConstituentStatus;
import io.reliza.service.SafetyContextReleaseViewService.FullView;

/**
 * Builds the {@link ReleasePurlSafetyLevels} of a release for a caller (SAFE-70 d4): the release's full
 * Safety Context view and one read of the pending purls uploaded on its visible, evaluated constituents.
 * It does not authorize: the caller has already passed Finding Analysis read on the release.
 */
@Service
public class ReleasePurlSafetyReader {

	@Autowired private SafetyContextReleaseViewService releaseViewService;
	@Autowired private SafetyContextService safetyContextService;

	/** The index of {@code r} for a caller whose Finding Analysis read is {@code canSeeRows}. */
	public ReleasePurlSafetyLevels read(UUID org, ReleaseData r, ReleaseReadability canSeeRows) {
		FullView v = releaseViewService.fullView(org, r, canSeeRows);
		List<UUID> releases = new ArrayList<>();
		for (ConstituentStatus c : v.constituents()) {
			if (c.evaluated() && c.visible()) releases.add(c.release());
		}
		Set<String> pending = safetyContextService.pendingPurlsUploadedOn(org, releases);
		return ReleasePurlSafetyLevels.of(v, pending);
	}
}
