/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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
import io.reliza.ws.App;

/**
 * TPF-403: a JOB entry excluded from auto-integrate is left out like a REQUIRED or TRANSIENT one, by
 * the dry run, the on-demand run and both halves of the trigger.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class, TestAsyncConfig.class})
public class AutoIntegrateInclusionJobTest extends AutoIntegrateDryRunTestBase {

	@Test
	public void anExcludedJobEntryIsLeftOutEverywhere() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp req = component(org, "inclJobReq");
		Comp job = component(org, "inclJob");
		ReleaseData req1 = assembled(org, req, "1.0.0");
		ReleaseData job1 = assembled(org, job, "1.0.0");
		Component product = product(org);
		UUID fsUuid = featureSet(product, "fs");
		ChildComponent excludedJob = dep(job, StatusEnum.JOB);
		excludedJob.setAutoIntegrateInclusion(AutoIntegrateInclusion.DISABLED);
		BranchData fs = configure(fsUuid, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED), excludedJob);
		UUID controlUuid = featureSet(product, "control");
		BranchData control = configure(controlUuid, AutoIntegrateState.ENABLED, dep(req, StatusEnum.REQUIRED),
				dep(job, StatusEnum.JOB));

		AutoIntegrateEvaluation ev = releaseService.evaluateAutoIntegrate(fs);

		assertEquals(AutoIntegrateDependencyRow.EXCLUDED_NOTE, row(ev, job).note());
		assertNull(row(ev, job).release());
		UUID first = releaseService.autoIntegrateFeatureSetOnDemand(fs).orElseThrow();
		assertEquals(List.of(req1.getUuid()), parentsOf(first));
		UUID controlFirst = releaseService.autoIntegrateFeatureSetOnDemand(control).orElseThrow();
		assertEquals(Set.of(req1.getUuid(), job1.getUuid()), Set.copyOf(parentsOf(controlFirst)));

		ReleaseData job2 = assembled(org, job, "1.0.1");
		ossReleaseService.autoIntegrateProducts(job2);

		assertEquals(1, count(fsUuid), "a new release of an excluded JOB part creates nothing");
		assertEquals(2, count(controlUuid));

		ReleaseData req2 = assembled(org, req, "1.0.1");
		ossReleaseService.autoIntegrateProducts(req2);

		assertEquals(2, count(fsUuid));
		assertEquals(List.of(req2.getUuid()),
				parentsOf(sharedReleaseService.getReleaseDataOfBranch(fsUuid).orElseThrow().getUuid()));
	}
}
