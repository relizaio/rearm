/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.util.List;

/**
 * The schema type {@code ReleaseReferencePage} (TPF-306, design 3.8): one page of the live links that target a
 * component. {@code hasMore} counts links the caller may see; there is no total.
 */
public record ReleaseReferencePage(List<ReleaseReferenceView> references, boolean hasMore) {}
