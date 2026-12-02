/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.User;
import io.reliza.model.UserPermission.PermissionScope;

/**
 * SAFE-36 architecture 4.3b, v1-v3 and v5: the SAFE-4 view through GraphQL lists INVENTORY_NOT_ANALYSABLE
 * and counts the visible releases whose SBOM includes a BOM document ReARM could not analyse; a hidden
 * constituent adds nothing as a constituent. v4 is the existing view tests, whose {@code assertCounts} now
 * also reads the new count. The inventory is mocked per release, as in {@code SafetyContextReleaseViewIntegrationTest}.
 */
class SafetyContextReleaseViewNotAnalysableIntegrationTest extends SafetyContextReleaseViewTestBase {

	/** v1: a component release whose SBOM includes such a document shows its levels and reads incomplete. */
	@Test
	void v1_aComponentReleaseReadsIncompleteWithItsLevels() throws Exception {
		UUID comp = component("Firmware", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		inventory(r, false, 1, FW);
		record(AnalysisScope.COMPONENT, comp, r, FW, "fw", "Class C", 2);

		Map<String, Object> view = view(orgReader(), r);

		assertEquals(1, rows(view).size());
		assertEquals(FW, rows(view).get(0).get("componentPurl"));
		assertEquals(false, view.get("complete"));
		assertEquals(List.of("INVENTORY_NOT_ANALYSABLE"), view.get("incompleteReasons"));
		assertEquals(1, view.get("notAnalysableInventoryReleaseCount"));
		assertEquals(0, view.get("pendingInventoryReleaseCount"));
	}

	/** v2: a hidden constituent carrying such a document is not counted; the order is the enum order. */
	@Test
	void v2_aHiddenConstituentIsNotCounted() throws Exception {
		UUID product = component("Device", ComponentType.PRODUCT);
		UUID compA = component("A", ComponentType.COMPONENT);
		UUID compB = component("B", ComponentType.COMPONENT);
		UUID compH = component("H", ComponentType.COMPONENT);
		ReleaseData a = release(compA, "1.0.0");
		ReleaseData b = release(compB, "1.0.0");
		ReleaseData h = release(compH, "1.0.0");
		ReleaseData p = release(product, "1.0.0", a.getUuid(), b.getUuid(), h.getUuid());
		inventory(a, false, 1, FW);
		inventory(b, false, 0, SHELL);
		inventory(h, false, 1, ALARM);
		inventory(p, false, 0, FW, SHELL, ALARM);
		User u = member();
		grant(u, PermissionScope.RELEASE, p.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, compA, FAR);
		grant(u, PermissionScope.COMPONENT, compB, FAR);

		Map<String, Object> view = view(reload(u), p);

		assertEquals(List.of("HIDDEN_RELEASES", "INVENTORY_NOT_ANALYSABLE"), view.get("incompleteReasons"));
		assertEquals(1, view.get("notAnalysableInventoryReleaseCount"));
		assertEquals(1, view.get("hiddenReleaseCount"));
	}

	/** v3: pending and not analysable at once list both reasons, in the enum order. */
	@Test
	void v3_pendingAndNotAnalysableListBoth() throws Exception {
		UUID comp = component("Firmware", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		inventory(r, true, 1, FW);

		Map<String, Object> view = view(orgReader(), r);

		assertEquals(List.of("INVENTORY_PENDING", "INVENTORY_NOT_ANALYSABLE"), view.get("incompleteReasons"));
		assertEquals(1, view.get("pendingInventoryReleaseCount"));
		assertEquals(1, view.get("notAnalysableInventoryReleaseCount"));
	}

	/** v5: a product whose own union holds such a document through a hidden constituent counts itself only. */
	@Test
	void v5_theProductCountsItsOwnUnionNeverTheHiddenConstituent() throws Exception {
		UUID product = component("Device", ComponentType.PRODUCT);
		UUID compB = component("B", ComponentType.COMPONENT);
		UUID compH = component("H", ComponentType.COMPONENT);
		ReleaseData b = release(compB, "1.0.0");
		ReleaseData h = release(compH, "1.0.0");
		ReleaseData p = release(product, "1.0.0", b.getUuid(), h.getUuid());
		inventory(b, false, 0, SHELL);
		inventory(h, false, 1, ALARM);
		inventory(p, false, 1, SHELL, ALARM);
		User u = member();
		grant(u, PermissionScope.RELEASE, p.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, compB, FAR);

		Map<String, Object> view = view(reload(u), p);

		assertEquals(List.of("HIDDEN_RELEASES", "INVENTORY_NOT_ANALYSABLE"), view.get("incompleteReasons"));
		assertEquals(1, view.get("notAnalysableInventoryReleaseCount"));
		assertEquals(1, view.get("hiddenReleaseCount"));
		String json = Utils.OM.writeValueAsString(view);
		assertFalse(json.contains(h.getUuid().toString()), "no field names the hidden release");
		assertFalse(json.contains(compH.toString()), "no field names its component");
	}
}
