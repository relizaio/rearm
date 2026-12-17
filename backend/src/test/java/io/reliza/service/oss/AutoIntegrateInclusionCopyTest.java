/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.ws.App;

/**
 * TPF-403 T-6033 and T-6034: the auto-integrate inclusion setting survives the copies of a feature set:
 * a feature set created from a release (the entry built from a part the release holds takes the source
 * entry's setting, the seeded IGNORED entry carries its own), and a cloned branch.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class, TestAsyncConfig.class})
public class AutoIntegrateInclusionCopyTest extends AutoIntegrateDryRunTestBase {

	private static ChildComponent excluded(Comp c, StatusEnum status) {
		ChildComponent cp = dep(c, status);
		cp.setAutoIntegrateInclusion(AutoIntegrateInclusion.DISABLED);
		return cp;
	}

	private static Map<UUID, ChildComponent> byComponent(BranchData bd) {
		return bd.getDependencies().stream().collect(Collectors.toMap(ChildComponent::getUuid, c -> c));
	}

	// T-6033
	@Test
	public void aFeatureSetCreatedFromAReleaseCarriesTheSetting() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp req = component(org, "inclCopyReq");
		Comp tra = component(org, "inclCopyTra");
		Comp ign = component(org, "inclCopyIgn");
		ReleaseData reqRel = assembled(org, req, "1.0.0");
		ReleaseData traRel = assembled(org, tra, "1.0.0");
		assembled(org, ign, "1.0.0");
		UUID fs = featureSet(product(org), "fs");
		// the source holds the TRANSIENT part as included first, so the release holds it; then it is set to no
		configure(fs, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED), dep(tra, StatusEnum.TRANSIENT),
				dep(ign, StatusEnum.IGNORED));
		UUID productRelease = releaseService.autoIntegrateFeatureSetOnDemand(read(fs)).orElseThrow();
		assertEquals(2, parentsOf(productRelease).size());
		configure(fs, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED), excluded(tra, StatusEnum.TRANSIENT),
				excluded(ign, StatusEnum.IGNORED));
		ReleaseData rd = sharedReleaseService.getReleaseData(productRelease).orElseThrow();

		BranchData copy = releaseService.createFeatureSetFromRelease("copy_" + UUID.randomUUID(), rd, org.getUuid(), WU);

		Map<UUID, ChildComponent> deps = byComponent(read(copy.getUuid()));
		assertEquals(3, deps.size());
		assertEquals(StatusEnum.REQUIRED, deps.get(req.uuid()).getStatus());
		assertEquals(reqRel.getUuid(), deps.get(req.uuid()).getRelease());
		assertEquals(AutoIntegrateInclusion.ENABLED, deps.get(req.uuid()).effectiveAutoIntegrateInclusion());
		assertEquals(StatusEnum.TRANSIENT, deps.get(tra.uuid()).getStatus());
		assertEquals(traRel.getUuid(), deps.get(tra.uuid()).getRelease());
		assertEquals(AutoIntegrateInclusion.DISABLED, deps.get(tra.uuid()).getAutoIntegrateInclusion());
		assertEquals(StatusEnum.IGNORED, deps.get(ign.uuid()).getStatus());
		assertEquals(AutoIntegrateInclusion.DISABLED, deps.get(ign.uuid()).getAutoIntegrateInclusion());
	}

	// a REQUIRED entry's setting is carried too, and an entry without one is copied without one
	@Test
	public void aCopiedRequiredEntryKeepsItsSettingAndAnUnsetOneStaysUnset() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp off = component(org, "inclCopyOff");
		Comp unset = component(org, "inclCopyUnset");
		Comp ign = component(org, "inclCopyIgnUnset");
		assembled(org, off, "1.0.0");
		assembled(org, unset, "1.0.0");
		UUID fs = featureSet(product(org), "fs");
		configure(fs, AutoIntegrateState.ENABLED, dep(off, StatusEnum.REQUIRED), dep(unset, StatusEnum.REQUIRED),
				dep(ign, StatusEnum.IGNORED));
		UUID productRelease = releaseService.autoIntegrateFeatureSetOnDemand(read(fs)).orElseThrow();
		configure(fs, AutoIntegrateState.ENABLED, excluded(off, StatusEnum.REQUIRED), dep(unset, StatusEnum.REQUIRED),
				dep(ign, StatusEnum.IGNORED));
		ReleaseData rd = sharedReleaseService.getReleaseData(productRelease).orElseThrow();

		BranchData copy = releaseService.createFeatureSetFromRelease("copy_" + UUID.randomUUID(), rd, org.getUuid(), WU);

		Map<UUID, ChildComponent> deps = byComponent(read(copy.getUuid()));
		assertEquals(3, deps.size());
		assertEquals(StatusEnum.REQUIRED, deps.get(off.uuid()).getStatus());
		assertEquals(AutoIntegrateInclusion.DISABLED, deps.get(off.uuid()).getAutoIntegrateInclusion());
		assertNull(deps.get(unset.uuid()).getAutoIntegrateInclusion());
		assertEquals(StatusEnum.IGNORED, deps.get(ign.uuid()).getStatus());
		assertNull(deps.get(ign.uuid()).getAutoIntegrateInclusion());
	}

	// two source entries of one component: the copy takes the setting of the entry of the held branch
	@Test
	public void aCopyTakesTheSettingOfTheSourceEntryOfTheSameBranch() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp part = component(org, "inclCopyTwo");
		Branch other = branchService.createBranch("other", part.uuid(), BranchType.FEATURE, WU);
		assembled(org, part, "1.0.0");
		UUID fs = featureSet(product(org), "fs");
		configure(fs, AutoIntegrateState.ENABLED, dep(part, StatusEnum.REQUIRED));
		UUID productRelease = releaseService.autoIntegrateFeatureSetOnDemand(read(fs)).orElseThrow();
		ChildComponent otherEntry = ChildComponent.builder().uuid(part.uuid()).branch(other.getUuid())
				.status(StatusEnum.REQUIRED).autoIntegrateInclusion(AutoIntegrateInclusion.ENABLED).build();
		configure(fs, AutoIntegrateState.ENABLED, otherEntry, excluded(part, StatusEnum.REQUIRED));
		ReleaseData rd = sharedReleaseService.getReleaseData(productRelease).orElseThrow();

		BranchData copy = releaseService.createFeatureSetFromRelease("copy_" + UUID.randomUUID(), rd, org.getUuid(), WU);

		Map<UUID, ChildComponent> deps = byComponent(read(copy.getUuid()));
		assertEquals(part.branchUuid(), deps.get(part.uuid()).getBranch());
		assertEquals(AutoIntegrateInclusion.DISABLED, deps.get(part.uuid()).getAutoIntegrateInclusion());
	}

	// T-6034
	@Test
	public void aClonedBranchCarriesTheSetting() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp req = component(org, "inclCloneReq");
		Comp tra = component(org, "inclCloneTra");
		UUID fs = featureSet(product(org), "fs");
		configure(fs, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED), excluded(tra, StatusEnum.TRANSIENT));

		Branch clone = branchService.cloneBranch(read(fs), "clone_" + UUID.randomUUID(), null, BranchType.FEATURE, WU);

		Map<UUID, ChildComponent> deps = byComponent(read(clone.getUuid()));
		assertNotNull(deps.get(tra.uuid()));
		assertEquals(AutoIntegrateInclusion.DISABLED, deps.get(tra.uuid()).getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.ENABLED, deps.get(req.uuid()).effectiveAutoIntegrateInclusion());
	}
}
