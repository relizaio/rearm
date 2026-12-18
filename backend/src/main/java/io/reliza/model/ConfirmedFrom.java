/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.UUID;

/**
 * FDAW-165: the organization-wide analysis entry a RELEASE-scoped entry was confirmed from: the ORG record's uuid and
 * the createdDate of its entry the person read. Written only by the confirm act
 * ({@code OrgAssessmentConfirmationService}), never from a GraphQL input.
 */
public record ConfirmedFrom(UUID analysis, ZonedDateTime entryAt) {}
