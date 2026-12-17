/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.Utils;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.ChildComponent;

/**
 * TPF-403 T-6020 and T-6021: the stored form of the auto-integrate inclusion setting of a dependency
 * entry through {@code Utils.OM}. An entry without the key reads as ENABLED and is written back
 * without it; an unknown key in an entry (a record of a newer backend) reads.
 */
class ChildComponentAutoIntegrateInclusionJsonTest {

	private static final String KEY = "autoIntegrateInclusion";

	private static Map<String, Object> entry(UUID component, UUID branch) {
		Map<String, Object> e = new LinkedHashMap<>();
		e.put("status", "TRANSIENT");
		e.put("uuid", component.toString());
		e.put("branch", branch.toString());
		e.put("isFollowVersion", false);
		return e;
	}

	private static Map<String, Object> branchRecord(Map<String, Object> entry) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", "fs-" + UUID.randomUUID());
		m.put("component", UUID.randomUUID().toString());
		m.put("org", UUID.randomUUID().toString());
		m.put("status", "ACTIVE");
		m.put("type", "FEATURE");
		m.put("dependencies", List.of(entry));
		return m;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> writtenEntry(BranchData bd) {
		List<Object> deps = (List<Object>) Utils.dataToRecord(bd).get("dependencies");
		return (Map<String, Object>) deps.get(0);
	}

	@Test
	void t6020_anEntryWithoutTheKeyReadsAsEnabledAndIsWrittenWithoutIt() {
		UUID comp = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		BranchData bd = Utils.OM.convertValue(branchRecord(entry(comp, branch)), BranchData.class);
		ChildComponent cp = bd.getDependencies().get(0);
		assertEquals(comp, cp.getUuid());
		assertEquals(StatusEnum.TRANSIENT, cp.getStatus());
		assertNull(cp.getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.ENABLED, cp.effectiveAutoIntegrateInclusion());
		Map<String, Object> written = writtenEntry(bd);
		assertFalse(written.containsKey(KEY));
		assertEquals(comp.toString(), written.get("uuid"));
	}

	@Test
	void t6020_anEntryWithDisabledReadsAndIsWrittenBackAsDisabled() {
		Map<String, Object> e = entry(UUID.randomUUID(), UUID.randomUUID());
		e.put(KEY, "DISABLED");
		BranchData bd = Utils.OM.convertValue(branchRecord(e), BranchData.class);
		ChildComponent cp = bd.getDependencies().get(0);
		assertEquals(AutoIntegrateInclusion.DISABLED, cp.getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.DISABLED, cp.effectiveAutoIntegrateInclusion());
		assertEquals("DISABLED", String.valueOf(writtenEntry(bd).get(KEY)));
	}

	@Test
	void t6020_anEntryWithEnabledIsWrittenAsEnabled() {
		Map<String, Object> e = entry(UUID.randomUUID(), UUID.randomUUID());
		e.put(KEY, "ENABLED");
		BranchData bd = Utils.OM.convertValue(branchRecord(e), BranchData.class);
		assertEquals(AutoIntegrateInclusion.ENABLED, bd.getDependencies().get(0).getAutoIntegrateInclusion());
		assertEquals("ENABLED", String.valueOf(writtenEntry(bd).get(KEY)));
	}

	@Test
	void t6020_theNullRuleWritesNoSecondProperty() {
		ChildComponent cp = ChildComponent.builder().uuid(UUID.randomUUID()).status(StatusEnum.REQUIRED).build();
		@SuppressWarnings("unchecked")
		Map<String, Object> written = Utils.OM.convertValue(cp, Map.class);
		assertFalse(written.containsKey(KEY));
		assertFalse(written.keySet().stream().anyMatch(k -> k.toLowerCase().contains("effective")));
	}

	@Test
	void t6021_anUnknownKeyInAnEntryReadsAndKeepsTheKnownFields() {
		UUID comp = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		UUID release = UUID.randomUUID();
		Map<String, Object> e = entry(comp, branch);
		e.put("release", release.toString());
		e.put(KEY, "DISABLED");
		e.put("someFutureSetting", Map.of("nested", "value"));
		BranchData bd = Utils.OM.convertValue(branchRecord(e), BranchData.class);
		ChildComponent cp = bd.getDependencies().get(0);
		assertEquals(comp, cp.getUuid());
		assertEquals(branch, cp.getBranch());
		assertEquals(release, cp.getRelease());
		assertEquals(StatusEnum.TRANSIENT, cp.getStatus());
		assertEquals(Boolean.FALSE, cp.getIsFollowVersion());
		assertEquals(AutoIntegrateInclusion.DISABLED, cp.getAutoIntegrateInclusion());
	}
}
