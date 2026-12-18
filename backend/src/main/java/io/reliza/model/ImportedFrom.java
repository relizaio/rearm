/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.UUID;

/**
 * FDAW-211 / FDAW-175 3.4: the VEX statement proposal an analysis history entry was written from and the VEX artifact
 * that proposal came from. Written only by {@code VexStatementProposalService.applyToVulnAnalysis}, never from a GraphQL
 * input; a separate fact from {@link ConfirmedFrom}, and an entry never holds both.
 */
public record ImportedFrom(UUID proposal, UUID artifact) {}
