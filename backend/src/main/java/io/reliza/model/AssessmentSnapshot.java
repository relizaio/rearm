/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.reliza.service.kev.KevCatalogStateService.KevCatalogState;

/**
 * What every assessment reader of one release reads, taken once (FDAW-17 / FDAW-73 3.3 rule 8): the resolved
 * findings and the organisation's KEV catalog state.
 */
public record AssessmentSnapshot(UUID release, List<ResolvedFinding> findings, Optional<KevCatalogState> catalog) {}
