/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import io.reliza.model.ImportCredential;

/**
 * What the credential behind an inbound import may make take effect (SAFE-1 REQ-100): Finding
 * Analysis write at an import target, checked the way a manual accept of the resulting proposal is
 * checked. Built by {@link ImportAuthorityService} at each upload entry point after that entry
 * point's own authorization passed, from the same principal; bound to one organization. Lives for
 * one request and is never stored in a bean or a cache. An interface so a dedicated import
 * permission can replace FINDING_ANALYSIS_WRITE in one place later.
 */
public interface ImportAuthority {

	/**
	 * FINDING_ANALYSIS_WRITE at {@code CallType.WRITE} on the target: RELEASE on the release,
	 * COMPONENT on the component, BRANCH and ORG on the organization; RESOURCE_GROUP, a target of
	 * another organization, a missing object or a null uuid answer false.
	 */
	boolean holdsFindingAnalysisWrite(ImportTarget target);

	/** The calling credential (a user, or the key itself), recorded on accepted VEX proposals. */
	ImportCredential credential();

	/** For logs only: "USER:&lt;uuid&gt;", "KEY:&lt;type&gt;:&lt;key uuid&gt;", "NONE"; never a secret. */
	String describe();

	/** No principal: false everywhere, credential NONE. Tests and the process methods' test callers. */
	ImportAuthority NONE = new ImportAuthority() {
		@Override
		public boolean holdsFindingAnalysisWrite(ImportTarget target) {
			return false;
		}

		@Override
		public ImportCredential credential() {
			return ImportCredential.NONE;
		}

		@Override
		public String describe() {
			return "NONE";
		}
	};
}
