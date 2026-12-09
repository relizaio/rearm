/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.SafetyContextProposalData;

/**
 * SAFE-8 pure unit tests for {@link SafetyContextService}'s static helpers that decide org
 * binding and row identity for bulk reject and undo (REQ-821, REQ-822). These are exercised end
 * to end by the integration suite too, but the seven identity columns of {@link
 * SafetyContextService#sameIdentity} are cheapest and most precisely pinned here, one column at a
 * time, without a database.
 */
class SafetyContextServiceTest {

	private static SafetyContextProposalData row(UUID org, AnalysisScope scope, UUID scopeUuid, String purl,
			String scheme, String blueprintRefId, String assetRefId) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setOrg(org);
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setComponentPurl(purl);
		d.setSchemeKey(scheme);
		d.setBlueprintRefId(blueprintRefId);
		d.setAssetRefId(assetRefId);
		return d;
	}

	@Test
	void inOrgIsFalseForNullsAndAnotherOrg() {
		UUID org = UUID.randomUUID();
		SafetyContextProposalData r = row(org, AnalysisScope.RELEASE, UUID.randomUUID(), "pkg:x", "s", "b", "a");
		assertTrue(SafetyContextService.inOrg(r, org));
		assertFalse(SafetyContextService.inOrg(r, UUID.randomUUID()), "another org");
		assertFalse(SafetyContextService.inOrg(null, org), "null row");
		assertFalse(SafetyContextService.inOrg(r, null), "null org");
	}

	/**
	 * {@link SafetyContextService#sameIdentity}: each of the seven identity columns distinguishes
	 * two otherwise-identical rows on its own (REQ-821's restore guard must not cross any of
	 * them), one column flipped at a time.
	 */
	@Test
	void sameIdentityNeedsEveryColumnToMatch() {
		UUID org = UUID.randomUUID();
		UUID scopeUuid = UUID.randomUUID();
		SafetyContextProposalData base = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1", "iso-26262", "bp-1", "as-1");
		SafetyContextProposalData same = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1", "iso-26262", "bp-1", "as-1");
		assertTrue(SafetyContextService.sameIdentity(base, same), "every column equal");

		SafetyContextProposalData otherOrg = row(UUID.randomUUID(), AnalysisScope.RELEASE, scopeUuid, "pkg:x@1",
			"iso-26262", "bp-1", "as-1");
		assertFalse(SafetyContextService.sameIdentity(base, otherOrg), "org differs");

		SafetyContextProposalData otherScope = row(org, AnalysisScope.COMPONENT, scopeUuid, "pkg:x@1", "iso-26262",
			"bp-1", "as-1");
		assertFalse(SafetyContextService.sameIdentity(base, otherScope), "scope differs though scopeUuid matches");

		SafetyContextProposalData otherScopeUuid = row(org, AnalysisScope.RELEASE, UUID.randomUUID(), "pkg:x@1",
			"iso-26262", "bp-1", "as-1");
		assertFalse(SafetyContextService.sameIdentity(base, otherScopeUuid), "scopeUuid differs");

		SafetyContextProposalData otherPurl = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:y@1", "iso-26262",
			"bp-1", "as-1");
		assertFalse(SafetyContextService.sameIdentity(base, otherPurl), "componentPurl differs");

		SafetyContextProposalData otherScheme = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1", "iec-62304",
			"bp-1", "as-1");
		assertFalse(SafetyContextService.sameIdentity(base, otherScheme), "schemeKey differs");

		SafetyContextProposalData otherBlueprint = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1",
			"iso-26262", "bp-2", "as-1");
		assertFalse(SafetyContextService.sameIdentity(base, otherBlueprint), "blueprintRefId differs");

		SafetyContextProposalData otherAsset = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1", "iso-26262",
			"bp-1", "as-2");
		assertFalse(SafetyContextService.sameIdentity(base, otherAsset), "assetRefId differs");

		SafetyContextProposalData bothNullRefs = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1", "iso-26262",
			null, null);
		SafetyContextProposalData bothBlankRefs = row(org, AnalysisScope.RELEASE, scopeUuid, "pkg:x@1", "iso-26262",
			"", "");
		assertTrue(SafetyContextService.sameIdentity(bothNullRefs, bothBlankRefs),
			"null and blank refs are the same identity (blank() normalizes both)");
	}
}
