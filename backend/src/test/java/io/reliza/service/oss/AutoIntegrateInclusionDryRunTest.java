/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.Component;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateDependencyRow;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateEvaluation;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateOutcome;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateReleaseSource;
import io.reliza.model.dto.AutoIntegrateDtos.AutoIntegrateResult;
import io.reliza.ws.App;

/**
 * TPF-403 T-6024 to T-6026: the dry run and the on-demand run with dependency entries excluded from
 * auto-integrate (autoIntegrateInclusion DISABLED). The excluded row carries the fixed note, the real
 * run leaves the same part out, an excluded REQUIRED entry without a release does not block, IGNORED
 * wins over the setting and the setting wins over a pin.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class, TestAsyncConfig.class})
public class AutoIntegrateInclusionDryRunTest extends AutoIntegrateDryRunTestBase {

	private static ChildComponent excluded(Comp c, StatusEnum status) {
		ChildComponent cp = dep(c, status);
		cp.setAutoIntegrateInclusion(AutoIntegrateInclusion.DISABLED);
		return cp;
	}

	private static void assertExcludedRow(AutoIntegrateDependencyRow r, StatusEnum status) {
		assertEquals(status, r.status());
		assertEquals(AutoIntegrateReleaseSource.NONE, r.source());
		assertNull(r.release());
		assertEquals(AutoIntegrateDependencyRow.EXCLUDED_NOTE, r.note());
		assertEquals("excluded from auto-integrate", r.note());
	}

	// T-6024
	@Test
	public void anExcludedTransientEntryIsAnExcludedRowAndIsNotAParentOfTheCreatedRelease() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp req = component(org, "inclReq");
		Comp tra = component(org, "inclTra");
		ReleaseData reqRel = assembled(org, req, "1.0.0");
		ReleaseData traRel = assembled(org, tra, "2.0.0");
		Component product = product(org);
		BranchData fs = configure(featureSet(product, "fs"), AutoIntegrateState.ENABLED,
				dep(req, StatusEnum.REQUIRED), excluded(tra, StatusEnum.TRANSIENT));
		BranchData control = configure(featureSet(product, "control"), AutoIntegrateState.ENABLED,
				dep(req, StatusEnum.REQUIRED), dep(tra, StatusEnum.TRANSIENT));

		AutoIntegrateEvaluation ev = releaseService.evaluateAutoIntegrate(fs);

		assertEquals(AutoIntegrateOutcome.WOULD_CREATE, ev.outcome());
		assertExcludedRow(row(ev, tra), StatusEnum.TRANSIENT);
		assertEquals(tra.branchUuid(), row(ev, tra).branch().uuid());
		assertRowRelease(row(ev, req), reqRel);
		AutoIntegrateResult created = releaseService.autoIntegrateFeatureSetOnDemandExplained(fs);
		assertEquals(List.of(reqRel.getUuid()), parentsOf(created.release().orElseThrow()));

		AutoIntegrateEvaluation controlEv = releaseService.evaluateAutoIntegrate(control);
		assertNotEquals(AutoIntegrateDependencyRow.EXCLUDED_NOTE, row(controlEv, tra).note());
		AutoIntegrateResult controlCreated = releaseService.autoIntegrateFeatureSetOnDemandExplained(control);
		assertEquals(Set.of(reqRel.getUuid(), traRel.getUuid()),
				Set.copyOf(parentsOf(controlCreated.release().orElseThrow())));
	}

	// T-6025
	@Test
	public void anExcludedRequiredEntryWithoutAReleaseDoesNotBlock() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp gone = component(org, "inclGone");
		Comp req = component(org, "inclReq");
		ReleaseData reqRel = assembled(org, req, "1.0.0");
		Component product = product(org);
		UUID fsUuid = featureSet(product, "fs");
		BranchData fs = configure(fsUuid, AutoIntegrateState.ENABLED,
				excluded(gone, StatusEnum.REQUIRED), dep(req, StatusEnum.REQUIRED));
		UUID controlUuid = featureSet(product, "control");
		BranchData control = configure(controlUuid, AutoIntegrateState.ENABLED,
				dep(gone, StatusEnum.REQUIRED), dep(req, StatusEnum.REQUIRED));

		AutoIntegrateEvaluation ev = releaseService.evaluateAutoIntegrate(fs);

		assertNotEquals(AutoIntegrateOutcome.REQUIRED_DEPENDENCY_WITHOUT_RELEASE, ev.outcome());
		assertEquals(AutoIntegrateOutcome.WOULD_CREATE, ev.outcome());
		assertExcludedRow(row(ev, gone), StatusEnum.REQUIRED);
		AutoIntegrateResult created = releaseService.autoIntegrateFeatureSetOnDemandExplained(fs);
		assertEquals(List.of(reqRel.getUuid()), parentsOf(created.release().orElseThrow()));
		assertEquals(1, count(fsUuid));

		// a new release of the other part, triggered, creates a product release
		ReleaseData reqRel2 = assembled(org, req, "1.0.1");
		ossReleaseService.autoIntegrateProducts(reqRel2);
		assertEquals(2, count(fsUuid));
		UUID latest = sharedReleaseService.getReleaseDataOfBranch(fsUuid).orElseThrow().getUuid();
		assertEquals(List.of(reqRel2.getUuid()), parentsOf(latest));

		// the control: the same REQUIRED entry without the setting blocks and creates nothing
		AutoIntegrateEvaluation controlEv = releaseService.evaluateAutoIntegrate(control);
		assertEquals(AutoIntegrateOutcome.REQUIRED_DEPENDENCY_WITHOUT_RELEASE, controlEv.outcome());
		AutoIntegrateResult controlCreated = releaseService.autoIntegrateFeatureSetOnDemandExplained(control);
		assertTrue(controlCreated.release().isEmpty());
		assertEquals(0, count(controlUuid));
	}

	// T-6026
	@Test
	public void ignoredWinsOverTheSettingAndTheSettingWinsOverAPin() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp req = component(org, "inclReq");
		Comp ign = component(org, "inclIgn");
		Comp pin = component(org, "inclPin");
		ReleaseData reqRel = assembled(org, req, "1.0.0");
		assembled(org, ign, "3.0.0");
		ReleaseData pinned = assembled(org, pin, "4.0.0");
		ChildComponent pinnedEntry = excluded(pin, StatusEnum.TRANSIENT);
		pinnedEntry.setRelease(pinned.getUuid());
		BranchData fs = configure(featureSet(product(org), "fs"), AutoIntegrateState.ENABLED,
				dep(req, StatusEnum.REQUIRED), excluded(ign, StatusEnum.IGNORED), pinnedEntry);

		AutoIntegrateEvaluation ev = releaseService.evaluateAutoIntegrate(fs);

		assertEquals(AutoIntegrateOutcome.WOULD_CREATE, ev.outcome());
		AutoIntegrateDependencyRow ignored = row(ev, ign);
		assertEquals(StatusEnum.IGNORED, ignored.status());
		assertEquals("ignored", ignored.note());
		assertNull(ignored.release());
		assertExcludedRow(row(ev, pin), StatusEnum.TRANSIENT);
		AutoIntegrateResult created = releaseService.autoIntegrateFeatureSetOnDemandExplained(fs);
		List<UUID> parents = parentsOf(created.release().orElseThrow());
		assertEquals(List.of(reqRel.getUuid()), parents);
		assertFalse(parents.contains(pinned.getUuid()));
	}
}
