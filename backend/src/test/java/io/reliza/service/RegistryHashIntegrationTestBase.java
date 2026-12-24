/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.RegistryHashOrgSettings;
import io.reliza.service.registryhash.RegistryHashService;
import io.reliza.ws.RelizaConfigProps;
import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * FDAW-207 fixtures over the FDAW-14 release SBOM base: the instance switch turned on for the case on the one
 * {@link RelizaConfigProps} bean (put back after, so the class shares its base's context), the organization setting
 * written directly, and package names unique to the case so the instance-wide cache never mixes runs.
 */
abstract class RegistryHashIntegrationTestBase extends ReleaseSbomJustificationTestBase {

	@Autowired RelizaConfigProps relizaConfigProps;
	@Autowired RegistryHashService registryHashService;

	RegistryHashes savedRegistryHashes;
	final String run = "f207" + UUID.randomUUID().toString().substring(0, 6);

	@BeforeEach
	void instanceSwitchOn() {
		savedRegistryHashes = relizaConfigProps.getRegistryHashes();
		RegistryHashes on = new RegistryHashes();
		on.setEnabled(true);
		relizaConfigProps.setRegistryHashes(on);
	}

	@AfterEach
	void instanceSwitchBack() {
		relizaConfigProps.setRegistryHashes(savedRegistryHashes);
	}

	void orgSetting(boolean on, List<String> skipPatterns) throws Exception {
		organizationService.setRegistryHashSettings(org.getUuid(), new RegistryHashOrgSettings(on, skipPatterns), WU);
	}

	/** {@code pkg:npm/<run>-<suffix>@1.0.0}. */
	String npm(String suffix) {
		return "pkg:npm/" + run + "-" + suffix + "@1.0.0";
	}

	/** The lookup key of {@link #npm}. */
	String lookupKey(String suffix) {
		return "npm:" + run + "-" + suffix + "@1.0.0";
	}

	List<Map<String, Object>> cacheRows(String... suffixes) {
		String[] keys = Arrays.stream(suffixes).map(this::lookupKey).toArray(String[]::new);
		return jdbc.queryForList("SELECT lookup_key, ecosystem, state, attempts, next_attempt_at <= now() AS due"
				+ " FROM rearm.registry_hashes WHERE lookup_key = ANY(?) ORDER BY lookup_key", (Object) keys);
	}

	long cacheCount(String... suffixes) {
		return cacheRows(suffixes).size();
	}

	void setRow(String suffix, String state, int attempts, String data) {
		jdbc.update("UPDATE rearm.registry_hashes SET state = ?, attempts = ?, next_attempt_at = now() + interval"
				+ " '1 day', record_data = ?::jsonb WHERE lookup_key = ?", state, attempts, data, lookupKey(suffix));
	}
}
