/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.SafetyContextReleaseViewService.ConstituentStatus;
import io.reliza.service.SafetyContextReleaseViewService.FullView;
import io.reliza.service.SafetyContextReleaseViewService.ReleaseView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import io.reliza.service.SafetyContextReleaseViewService.ShownRow;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;

/**
 * SAFE-73 test i7 (REQ-7303): {@link SafetyContextReleaseViewService#fullView} returns every row the
 * pages of {@code view} return (superseded excluded), each with its purl, the same counts and summary,
 * and one status per constituent in the view's order.
 */
class SafetyContextReleaseViewFullViewIntegrationTest extends SafetyContextReleaseViewTestBase {

	ReleaseReadability far(UserData user) {
		return authorizationService.releaseReadability(user, org.getUuid(), PermissionFunction.FINDING_ANALYSIS_READ);
	}

	static String key(ViewRow r) {
		return r.release().getUuid() + "/" + r.level().record().getUuid();
	}

	@Test
	void fullViewRowsAreEveryPageOfTheView() throws Exception {
		World w = world();
		UserData reader = orgReader();
		ReleaseReadability far = far(reader);
		FullView full = releaseViewService.fullView(org.getUuid(), w.p1, far);
		List<String> paged = new ArrayList<>();
		ReleaseView first = null;
		for (int offset = 0; ; offset += 2) {
			ReleaseView page = releaseViewService.view(org.getUuid(), w.p1, far, false, 2, offset);
			if (first == null) first = page;
			if (page.rows().isEmpty()) break;
			page.rows().forEach(r -> paged.add(key(r)));
		}
		assertEquals(paged, full.rows().stream().map(s -> key(s.row())).toList());
		assertEquals(first.totalRows(), full.rows().size());
		assertEquals(first.summary(), full.view().summary());
		assertEquals(first.incompleteReasons(), full.view().incompleteReasons());
		assertEquals(first.hiddenLevelCount(), full.view().hiddenLevelCount());
		assertEquals(first.inventoryComponentCount(), full.view().inventoryComponentCount());
		assertEquals(expected(List.of(w.p1, w.b3, w.a5, w.c1, w.c1h, w.np1, w.a2)),
			full.rows().stream().map(s -> key(s.row())).toList());
	}

	@Test
	void eachRowCarriesItsPurl() throws Exception {
		Pump p = pump();
		String fw11 = "pkg:generic/acme/infusion-fw@1.1.0";
		ReleaseData c2 = release(p.firmware, "1.1.0");
		inventory(c2, fw11);
		FullView exact = releaseViewService.fullView(org.getUuid(), p.c1, far(orgReader()));
		assertEquals(List.of(FW), exact.rows().stream().map(ShownRow::purl).toList());
		assertFalse(exact.rows().get(0).row().level().carried());
		FullView carried = releaseViewService.fullView(org.getUuid(), c2, far(orgReader()));
		assertEquals(1, carried.rows().size());
		assertTrue(carried.rows().get(0).row().level().carried(), "the 1.0.0 level carried to 1.1.0");
		assertEquals(fw11, carried.rows().get(0).purl(), "shownForPurl, not the record's purl");
	}

	@Test
	void supersededRowsAreLeftOut() throws Exception {
		Pump p = pump();
		p.rC.setStatus(RecordStatus.SUPERSEDED);
		safetyContextService.saveRecord(p.rC, WU);
		FullView full = releaseViewService.fullView(org.getUuid(), p.p1, far(orgReader()));
		assertTrue(full.rows().stream().noneMatch(s -> s.row().level().record().getUuid().equals(p.rC.getUuid())));
	}

	@Test
	void oneStatusPerConstituentInTheViewsOrder() throws Exception {
		World w = world();
		UserData reader = user(PermissionScope.COMPONENT, w.compB3);
		FullView full = releaseViewService.fullView(org.getUuid(), w.p1, far(reader), 3);
		List<ReleaseData> order = w.order();
		assertEquals(order.size(), full.constituents().size());
		for (int i = 0; i < order.size(); i++) {
			ConstituentStatus s = full.constituents().get(i);
			assertEquals(order.get(i).getUuid(), s.release(), "entry " + i);
			assertEquals(order.get(i).getComponent(), s.component());
			assertEquals(i < 3, s.evaluated(), "entry " + i);
		}
		assertTrue(full.constituents().get(0).visible(), "the viewed release");
		assertTrue(full.constituents().get(1).visible(), "b3 is under the grant");
		assertFalse(full.constituents().get(2).visible(), "a5 is not");
		assertTrue(full.constituents().get(2).reasons().isEmpty(), "no own reasons on a hidden entry");
		assertTrue(full.view().incompleteReasons().contains(SafetyViewIncompleteReason.CONSTITUENT_CAP));
	}

	@Test
	void ownReasonsOfAVisibleConstituent() throws Exception {
		Pump p = pump();
		inventory(p.a2, true, SHELL);
		FullView full = releaseViewService.fullView(org.getUuid(), p.p1, far(orgReader()));
		ConstituentStatus a2 = full.constituents().stream().filter(s -> s.release().equals(p.a2.getUuid()))
			.findFirst().orElseThrow();
		assertEquals(List.of(SafetyViewIncompleteReason.INVENTORY_PENDING), a2.reasons());
		ConstituentStatus c1 = full.constituents().stream().filter(s -> s.release().equals(p.c1.getUuid()))
			.findFirst().orElseThrow();
		assertTrue(c1.reasons().isEmpty());
	}
}
