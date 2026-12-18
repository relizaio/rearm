/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;


import java.util.Collection;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.Organization;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.oss.TestInitializer;

@ExtendWith(SpringExtension.class)
@SpringBootTest
public class BranchTest 
{
	
	@Autowired
    private BranchService branchService;
	
	@Autowired
    private ComponentService ComponentService;
	
	@Autowired
    private SharedReleaseService sharedReleaseService;
	
	@Autowired
    private OssReleaseService ossReleaseService;
	
	@Autowired
	private TestInitializer testInitializer;
	
	@Test
	public void testCreateBranchWithoutReqFieldsThrowsIllegalState() throws RelizaException {
		Assertions.assertThrows(InvalidDataAccessApiUsageException.class,
				() -> branchService.createBranch(null, null, BranchType.REGULAR, null));
	}
	
	@Test
	public void testCreateBranchProper() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component p = ComponentService.createComponent("testProjectForBranch", org.getUuid(), ComponentType.COMPONENT, "semver", "Branch.Micro", null, WhoUpdated.getTestWhoUpdated());
		Branch b = branchService.createBranch("testBranch", p.getUuid(), BranchType.REGULAR, WhoUpdated.getTestWhoUpdated());
		Branch bSaved = branchService.getBranch(b.getUuid()).get();
		Assertions.assertEquals(b.getUuid(), bSaved.getUuid());
	}
	
	@Test
	public void testListBranchesOfComponent() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component p = ComponentService.createComponent("testProjectForBranchList", org.getUuid(), ComponentType.COMPONENT, "semver", "Branch.Micro", null, WhoUpdated.getTestWhoUpdated());
		@SuppressWarnings("unused")
		Branch b1 = branchService.createBranch("testBranch1", p.getUuid(), BranchType.REGULAR, WhoUpdated.getTestWhoUpdated());
		@SuppressWarnings("unused")
		Branch b2 = branchService.createBranch("testBranch2", p.getUuid(), BranchType.REGULAR, WhoUpdated.getTestWhoUpdated());
		@SuppressWarnings("unused")
		Branch b3 = branchService.createBranch("testBranch3", p.getUuid(), BranchType.REGULAR, WhoUpdated.getTestWhoUpdated());
		
		Collection<BranchData> bDataList = branchService.listBranchDataOfComponent(p.getUuid(), null);
		
		Assertions.assertEquals(4,  bDataList.size());
	}
	
	@Test
	public void testRetrieveLatestBranchRelease() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component prod = ComponentService.createComponent("testProductForLatestRlz", org.getUuid(), 
				ComponentType.PRODUCT, "semver", "Branch.Micro", null, WhoUpdated.getTestWhoUpdated());
		// get base feature set of product
		Branch fs = branchService.getBaseBranchOfComponent(prod.getUuid()).get();
		BranchData fsData = BranchData.branchDataFromDbRecord(fs);
		Assertions.assertEquals("semver", fsData.getVersionSchema());
		// create releases for feature set

		var releaseDtoBuilder = ReleaseDto.builder()
				.component(prod.getUuid())
				.branch(fs.getUuid())
				.org(org.getUuid())
				.lifecycle(ReleaseLifecycle.ASSEMBLED);
		Release r1 = ossReleaseService.createRelease(releaseDtoBuilder.version("0.0.0").build(), WhoUpdated.getTestWhoUpdated());
		Release r2 = ossReleaseService.createRelease(releaseDtoBuilder.version("0.0.1+testRlz").build(), WhoUpdated.getTestWhoUpdated());
		Release r3 = ossReleaseService.createRelease(releaseDtoBuilder.version("0.0.7+test.Rlz").lifecycle(ReleaseLifecycle.ASSEMBLED).build(), WhoUpdated.getTestWhoUpdated());
		Release r4 = ossReleaseService.createRelease(releaseDtoBuilder.version("0.0.8+test.Rlz").lifecycle(ReleaseLifecycle.DRAFT).build(), WhoUpdated.getTestWhoUpdated());
		Release r5 = ossReleaseService.createRelease(releaseDtoBuilder.version("2020.01").build(), WhoUpdated.getTestWhoUpdated());

		ReleaseData latestRd = sharedReleaseService.getReleaseDataOfBranch(org.getUuid(), fs.getUuid(), ReleaseLifecycle.ASSEMBLED).get();
		Assertions.assertEquals("0.0.7+test.Rlz", latestRd.getVersion());
	}
	
}
