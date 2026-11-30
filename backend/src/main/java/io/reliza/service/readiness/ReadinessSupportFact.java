/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.UUID;

import io.reliza.model.SupportData;

/**
 * One component's support facts as a readiness rule reads them (FDAW-161 3.5), plain data: the component's canonical
 * purl, its name and version from its record (null when absent), its uuid, the support row's uuid (null without
 * one) and the parsed attestation (null when unassessed). The caller builds it from the facts the fingerprint was
 * read through, so the core imports no service.
 */
public record ReadinessSupportFact(String purl, String name, String version, UUID component, UUID supportRow,
		SupportData support) {}
