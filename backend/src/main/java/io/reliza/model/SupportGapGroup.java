/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * One gap group of one fact (FDAW-22 3.5): a source (RULE, BULK, MANUAL, STATED), END_OF_SUPPORT's WITHDRAWN
 * bucket, the dev share, or a missing group by type or namespace. Each member is set only for the kinds that
 * carry it; {@code namespaceKey} is the stored spelling the filter takes back, {@code namespace} its decoded form.
 */
public record SupportGapGroup(SupportGapGroupKind kind, int count, SupportGapRuleRef rule, SupportGapBulkActRef bulkAct,
		SupportGapBasis basis, JustifiedUnknownReason reason, SupportGapNamespaceForm namespaceForm, String type,
		String namespace, String namespaceKey) {}
