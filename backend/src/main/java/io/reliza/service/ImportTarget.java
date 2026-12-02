/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.UUID;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ReleaseData;

/**
 * The object an import takes effect on at one scope (SAFE-1 REQ-101): a release, its branch, its
 * component, the organization, or (never authorized) a resource group.
 */
public record ImportTarget(AnalysisScope scope, UUID scopeUuid) {

	/**
	 * The target of an upload bound to {@code rd} at {@code scope}. Every upload dispatch binds the
	 * uploading release, so an upload has exactly one possible target per scope.
	 */
	public static ImportTarget of(AnalysisScope scope, ReleaseData rd) {
		if (scope == null || rd == null) return new ImportTarget(scope, null);
		return switch (scope) {
			case RELEASE -> new ImportTarget(scope, rd.getUuid());
			case BRANCH -> new ImportTarget(scope, rd.getBranch());
			case COMPONENT -> new ImportTarget(scope, rd.getComponent());
			case ORG -> new ImportTarget(scope, rd.getOrg());
			case RESOURCE_GROUP -> new ImportTarget(scope, null);
		};
	}
}
