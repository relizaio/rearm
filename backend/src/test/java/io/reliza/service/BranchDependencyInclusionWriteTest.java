/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.BranchDto;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * TPF-403 T-6031: a write of the dependency list that does not mention the auto-integrate inclusion
 * setting keeps the stored value of the entry of the same component; an explicit value changes it; an
 * entry removed and added back without the field starts over as included.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class BranchDependencyInclusionWriteTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Autowired private BranchService branchService;
	@Autowired private ComponentService componentService;
	@Autowired private TestInitializer testInitializer;

	private record Comp(UUID uuid, UUID branch) {}

	private Comp component(UUID org, String prefix) throws RelizaException {
		Component c = componentService.createComponent(prefix + "_" + UUID.randomUUID(), org,
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		Branch base = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow();
		return new Comp(c.getUuid(), base.getUuid());
	}

	private static ChildComponent entry(Comp c, StatusEnum status, AutoIntegrateInclusion inclusion) {
		return ChildComponent.builder().uuid(c.uuid()).branch(c.branch()).status(status)
				.autoIntegrateInclusion(inclusion).build();
	}

	private BranchData save(UUID fs, ChildComponent... deps) throws RelizaException {
		BranchData seed = branchService.getBranchData(fs).orElseThrow();
		branchService.updateBranch(BranchDto.builder().uuid(fs).name(seed.getName())
				.versionSchema(seed.getVersionSchema()).type(seed.getType()).dependencies(List.of(deps)).build(), WU);
		return branchService.getBranchData(fs).orElseThrow();
	}

	private static ChildComponent of(BranchData bd, Comp c) {
		return bd.getDependencies().stream().filter(d -> d.getUuid().equals(c.uuid())).findFirst()
				.orElseThrow(() -> new AssertionError("no entry for " + c.uuid()));
	}

	@Test
	public void aWriteWithoutTheFieldKeepsTheStoredValueAndAnExplicitValueChangesIt() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		Comp x = component(org, "inclWriteX");
		Comp y = component(org, "inclWriteY");
		Component product = componentService.createComponent("inclWriteProduct_" + UUID.randomUUID(), org,
				ComponentType.PRODUCT, "semver", "Branch.Micro", null, WU);
		UUID fs = branchService.createBranch("fs", product.getUuid(), BranchType.FEATURE, WU).getUuid();

		BranchData bd = save(fs, entry(x, StatusEnum.REQUIRED, null), entry(y, StatusEnum.TRANSIENT, AutoIntegrateInclusion.DISABLED));
		assertNull(of(bd, x).getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.ENABLED, of(bd, x).effectiveAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.DISABLED, of(bd, y).getAutoIntegrateInclusion());

		// (a) both entries resent without the field
		bd = save(fs, entry(x, StatusEnum.REQUIRED, null), entry(y, StatusEnum.TRANSIENT, null));
		assertNull(of(bd, x).getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.DISABLED, of(bd, y).getAutoIntegrateInclusion());

		// (b) Y resent without the field and with another status
		bd = save(fs, entry(x, StatusEnum.REQUIRED, null), entry(y, StatusEnum.REQUIRED, null));
		assertEquals(StatusEnum.REQUIRED, of(bd, y).getStatus());
		assertEquals(AutoIntegrateInclusion.DISABLED, of(bd, y).getAutoIntegrateInclusion());

		// (c) only the name of the feature set changes; no dependency list in the write
		String newName = "renamed_" + UUID.randomUUID();
		branchService.updateBranch(BranchDto.builder().uuid(fs).name(newName).build(), WU);
		bd = branchService.getBranchData(fs).orElseThrow();
		assertEquals(newName, bd.getName());
		assertEquals(AutoIntegrateInclusion.DISABLED, of(bd, y).getAutoIntegrateInclusion());
		assertNull(of(bd, x).getAutoIntegrateInclusion());

		// (d) Y sent with ENABLED
		bd = save(fs, entry(x, StatusEnum.REQUIRED, null), entry(y, StatusEnum.REQUIRED, AutoIntegrateInclusion.ENABLED));
		assertEquals(AutoIntegrateInclusion.ENABLED, of(bd, y).getAutoIntegrateInclusion());

		// (e) Y set to no again, removed, and added back without the field
		bd = save(fs, entry(x, StatusEnum.REQUIRED, null), entry(y, StatusEnum.REQUIRED, AutoIntegrateInclusion.DISABLED));
		assertEquals(AutoIntegrateInclusion.DISABLED, of(bd, y).getAutoIntegrateInclusion());
		bd = save(fs, entry(x, StatusEnum.REQUIRED, null));
		assertEquals(1, bd.getDependencies().size());
		bd = save(fs, entry(x, StatusEnum.REQUIRED, null), entry(y, StatusEnum.REQUIRED, null));
		assertNull(of(bd, y).getAutoIntegrateInclusion());
		assertEquals(AutoIntegrateInclusion.ENABLED, of(bd, y).effectiveAutoIntegrateInclusion());
		assertNull(of(bd, x).getAutoIntegrateInclusion());
	}
}
