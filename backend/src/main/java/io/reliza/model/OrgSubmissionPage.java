/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.List;

/** A page of the organization's Submissions list (FDAW-24 3.2); {@code total} counts every row the caller may read. */
public record OrgSubmissionPage(List<OrgSubmissionRow> rows, int total) {

	public static final OrgSubmissionPage EMPTY = new OrgSubmissionPage(List.of(), 0);
}
