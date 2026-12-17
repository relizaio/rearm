/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.BranchData.DependencyPattern;
import io.reliza.model.BranchData.FallbackToBase;
import io.reliza.model.Component;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.model.dto.BranchDto;
import io.reliza.service.DependencyPatternService;
import io.reliza.ws.App;

/**
 * TPF-403 T-6027 and T-6028: the trigger path. A new release of an entry excluded from auto-integrate
 * starts nothing, and a product release triggered by another part leaves the excluded part out; a
 * pattern entry reads as included, and a manual entry set to DISABLED that overrides it is left out.
 *
 * <p>The design placed these two in AutoIntegrateProductsTest; that class is far over the 500-line
 * limit for an integration class, so they live here, on the dry-run rig (deferred releases, so every
 * product release is made by the test's own direct trigger, which runs inline without an ambient
 * transaction).
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class, TestAsyncConfig.class})
public class AutoIntegrateInclusionTriggerTest extends AutoIntegrateDryRunTestBase {

	@Autowired private DependencyPatternService dependencyPatternService;

	private static ChildComponent excluded(Comp c, StatusEnum status) {
		ChildComponent cp = dep(c, status);
		cp.setAutoIntegrateInclusion(AutoIntegrateInclusion.DISABLED);
		return cp;
	}

	private UUID latest(UUID fs) {
		return sharedReleaseService.getReleaseDataOfBranch(fs).orElseThrow().getUuid();
	}

	// T-6027
	@Test
	public void aNewReleaseOfAnExcludedPartTriggersNothingAndAnotherPartsReleaseLeavesItOut() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp req = component(org, "inclTrigReq");
		Comp tra = component(org, "inclTrigTra");
		assembled(org, req, "1.0.0");
		assembled(org, tra, "1.0.0");
		Component product = product(org);
		UUID fs = featureSet(product, "fs");
		configure(fs, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED), excluded(tra, StatusEnum.TRANSIENT));
		UUID control = featureSet(product, "control");
		configure(control, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED), dep(tra, StatusEnum.TRANSIENT));

		ReleaseData tra2 = assembled(org, tra, "1.0.1");
		ossReleaseService.autoIntegrateProducts(tra2);

		assertEquals(0, count(fs), "a new release of an excluded part creates no product release");
		assertEquals(1, count(control), "the control composes the part as today");
		assertTrue(parentsOf(latest(control)).contains(tra2.getUuid()));

		ReleaseData req2 = assembled(org, req, "1.0.1");
		ossReleaseService.autoIntegrateProducts(req2);

		assertEquals(1, count(fs));
		List<UUID> parents = parentsOf(latest(fs));
		assertEquals(List.of(req2.getUuid()), parents);
		assertFalse(parents.contains(tra2.getUuid()));
	}

	// T-6028
	@Test
	public void aPatternEntryIsIncludedAndAManualOverrideSetToDisabledIsLeftOut() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		String prefix = "inclPat" + UUID.randomUUID().toString().replace("-", "");
		Comp patterned = component(org, prefix + "A");
		Comp overridden = component(org, prefix + "B");
		assembled(org, patterned, "1.0.0");
		ReleaseData overriddenRel = assembled(org, overridden, "1.0.0");
		UUID fs = featureSet(product(org), "fs");
		BranchData seed = read(fs);
		DependencyPattern pattern = DependencyPattern.builder().pattern("^" + prefix + ".*")
				.defaultStatus(StatusEnum.REQUIRED).fallbackToBase(FallbackToBase.ENABLED).build();
		branchService.updateBranch(BranchDto.builder().uuid(seed.getUuid()).name(seed.getName())
				.versionSchema(seed.getVersionSchema()).type(seed.getType())
				.dependencies(List.of(excluded(overridden, StatusEnum.REQUIRED)))
				.dependencyPatterns(List.of(pattern)).autoIntegrate(AutoIntegrateState.ENABLED).build(), WU);

		Map<UUID, ChildComponent> effective = dependencyPatternService.resolveEffectiveDependencies(read(fs)).stream()
				.collect(Collectors.toMap(ChildComponent::getUuid, c -> c));
		assertEquals(2, effective.size());
		assertEquals(AutoIntegrateInclusion.ENABLED, effective.get(patterned.uuid()).effectiveAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.DISABLED, effective.get(overridden.uuid()).effectiveAutoIntegrateInclusion());

		ReleaseData patterned2 = assembled(org, patterned, "1.0.1");
		ossReleaseService.autoIntegrateProducts(patterned2);

		assertEquals(1, count(fs));
		List<UUID> parents = parentsOf(latest(fs));
		assertEquals(List.of(patterned2.getUuid()), parents);
		assertFalse(parents.contains(overriddenRel.getUuid()));

		ReleaseData overridden2 = assembled(org, overridden, "1.0.1");
		ossReleaseService.autoIntegrateProducts(overridden2);
		assertEquals(1, count(fs), "a new release of the overridden, excluded part creates nothing");
	}
}
