/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyPackageState;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.service.ReleasePurlSafetyLevels.RowSafety;
import io.reliza.service.SafetyContextReleaseViewService.FullView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;

/**
 * SAFE-70 I10 (a) and (b) (d2, REQ-7012): through the reader, a package past the view's constituent cap or
 * left uncovered only by a holder whose exact read reached its cap is NOT_COUNTED; an uncapped holder that
 * does not cover it makes it UNDECLARED.
 */
class ReleasePurlSafetyReaderCapsIntegrationTest extends SafetyContextReleaseViewTestBase {

	static final String ONLY_C1 = "pkg:generic/acme/only-c1@1.0.0";
	static final String ONLY_C1_COVERED = "pkg:generic/acme/only-c1-covered@1.0.0";
	static final String BOTH = "pkg:generic/acme/both@1.0.0";
	static final String ONLY_C2 = "pkg:generic/acme/only-c2@1.0.0";

	@MockitoSpyBean SafetyContextService spiedSafetyContextService;
	@Autowired ReleasePurlSafetyReader reader;

	final class Device {
		UUID product, first, second;
		ReleaseData p, c1, c2;
	}

	/** P over C1 (component named to sort first) and C2. */
	Device device() throws Exception {
		Device d = new Device();
		d.product = component("Device", ComponentType.PRODUCT);
		d.first = component("Aaa first", ComponentType.COMPONENT);
		d.second = component("Bbb second", ComponentType.COMPONENT);
		d.c1 = release(d.first, "1.0.0");
		d.c2 = release(d.second, "1.0.0");
		d.p = release(d.product, "1.0.0", d.c1.getUuid(), d.c2.getUuid());
		return d;
	}

	ReleaseReadability far() throws Exception {
		return authorizationService.releaseReadability(orgReader(), org.getUuid(), PermissionFunction.FINDING_ANALYSIS_READ);
	}

	@Test
	void aPackagePastTheConstituentCapIsNotCounted() throws Exception {
		Device d = device();
		inventory(d.c1, BOTH);
		inventory(d.c2, BOTH, ONLY_C2);
		inventory(d.p, BOTH, ONLY_C2);
		record(AnalysisScope.COMPONENT, d.first, d.c1, BOTH, "both", "Class B", 1);
		record(AnalysisScope.COMPONENT, d.second, d.c2, ONLY_C2, "c2", "Class C", 2);
		FullView v = releaseViewService.fullView(org.getUuid(), d.p, far(), 2);
		assertEquals(List.of(d.p.getUuid(), d.c1.getUuid(), d.c2.getUuid()),
			v.constituents().stream().map(c -> c.release()).toList(), "precondition: C1 sorts before C2");
		ReleasePurlSafetyLevels idx = ReleasePurlSafetyLevels.of(v, Set.of());
		RowSafety pastCap = idx.forPurl(ONLY_C2);
		assertEquals(SafetyPackageState.NOT_COUNTED, pastCap.state());
		assertEquals(List.of(), pastCap.levels(), "C2's level is not read");
		assertEquals(SafetyPackageState.DECLARED, idx.forPurl(BOTH).state(), "C1, the only evaluated holder, declares it");
		assertTrue(idx.incompleteReasons().contains(SafetyViewIncompleteReason.CONSTITUENT_CAP));
	}

	@Test
	void anUncoveredPackageOfACappedReadIsNotCountedUnlessAnUncappedHolderLeavesItUncovered() throws Exception {
		Device d = device();
		inventory(d.c1, ONLY_C1, ONLY_C1_COVERED, BOTH);
		inventory(d.c2, BOTH);
		inventory(d.p, ONLY_C1, ONLY_C1_COVERED, BOTH);
		record(AnalysisScope.COMPONENT, d.first, d.c1, ONLY_C1_COVERED, "covered", "Class B", 1);
		ReadCapStub.readCapAt(spiedSafetyContextService, org.getUuid(), d.c1.getUuid());

		ReleasePurlSafetyLevels idx = reader.read(org.getUuid(), d.p, far());
		assertEquals(SafetyPackageState.NOT_COUNTED, idx.forPurl(ONLY_C1).state());
		assertEquals(SafetyPackageState.DECLARED, idx.forPurl(ONLY_C1_COVERED).state());
		assertEquals(SafetyPackageState.UNDECLARED, idx.forPurl(BOTH).state(), "C2 is below its cap and does not cover it");
		assertTrue(idx.incompleteReasons().contains(SafetyViewIncompleteReason.READ_CAP));
		FullView v = releaseViewService.fullView(org.getUuid(), d.p, far());
		assertNull(v.view().inventoryComponentCount(), "the view gives no counts");
		assertNull(v.view().undeclaredComponentCount());
	}
}
