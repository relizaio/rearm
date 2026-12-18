/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.UUID;

import io.reliza.model.ComponentData.ComponentType;

/**
 * One row of the organization's Submissions list (FDAW-24 3.2): a package row holds the head of a release and kind
 * and/or its open draft; a discarded-draft row holds {@code discarded} only. The hook answers it with the three
 * name fields null; the fetcher fills them for the page rows with {@link #withNames}.
 */
public record OrgSubmissionRow(UUID release, String releaseVersion, UUID component, String componentName,
		ComponentType componentType, PackageKind kind, ZonedDateTime lastActivity, SubmissionData head,
		SubmissionDraftData draft, DiscardedDraft discarded) {

	public OrgSubmissionRow withNames(String releaseVersion, String componentName, ComponentType componentType) {
		return new OrgSubmissionRow(release, releaseVersion, component, componentName, componentType, kind,
				lastActivity, head, draft, discarded);
	}
}
