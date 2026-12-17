/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.model.BranchData.AutoIntegrateInclusion;
import io.reliza.model.BranchData.AutoIntegrateState;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.ws.App;

/**
 * TPF-403 T-6029: the shared matcher does not read the auto-integrate inclusion setting. Parts A and B
 * REQUIRED, part C TRANSIENT, a product release of A1, B1, C1: {A1, B1, C1} and {A1, B1} match it,
 * {A1, B1, C2} does not, with the setting absent on C and with C set to DISABLED alike.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class, TestAsyncConfig.class})
public class AutoIntegrateInclusionMatchTest extends AutoIntegrateDryRunTestBase {

	@Test
	public void theThreeMatchAnswersAreTheSameWithTheSettingAbsentAndSetToDisabled() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Comp a = component(org, "inclMatchA");
		Comp b = component(org, "inclMatchB");
		Comp c = component(org, "inclMatchC");
		ReleaseData a1 = assembled(org, a, "1.0.0");
		ReleaseData b1 = assembled(org, b, "1.0.0");
		ReleaseData c1 = assembled(org, c, "1.0.0");
		UUID fs = featureSet(product(org), "fs");
		configure(fs, AutoIntegrateState.ENABLED, dep(a, StatusEnum.REQUIRED), dep(b, StatusEnum.REQUIRED),
				dep(c, StatusEnum.TRANSIENT));
		UUID productRelease = releaseService.autoIntegrateFeatureSetOnDemand(read(fs)).orElseThrow();
		assertEquals(Set.of(a1.getUuid(), b1.getUuid(), c1.getUuid()), Set.copyOf(parentsOf(productRelease)));
		ReleaseData c2 = assembled(org, c, "2.0.0");

		List<Optional<UUID>> absent = answers(fs, a1, b1, c1, c2);

		ChildComponent cExcluded = dep(c, StatusEnum.TRANSIENT);
		cExcluded.setAutoIntegrateInclusion(AutoIntegrateInclusion.DISABLED);
		configure(fs, AutoIntegrateState.ENABLED, dep(a, StatusEnum.REQUIRED), dep(b, StatusEnum.REQUIRED), cExcluded);
		assertEquals(AutoIntegrateInclusion.DISABLED, read(fs).getDependencies().get(2).getAutoIntegrateInclusion());

		List<Optional<UUID>> disabled = answers(fs, a1, b1, c1, c2);

		assertEquals(Optional.of(productRelease), absent.get(0), "the part at the older release's version matches");
		assertEquals(Optional.of(productRelease), absent.get(1), "without the part it matches");
		assertTrue(absent.get(2).isEmpty(), "another version of the part does not match");
		assertEquals(absent, disabled);
	}

	private List<Optional<UUID>> answers(UUID fs, ReleaseData a1, ReleaseData b1, ReleaseData c1, ReleaseData c2) {
		return List.of(
				releaseService.matchToProductRelease(fs, Set.of(a1.getUuid(), b1.getUuid(), c1.getUuid())).map(ReleaseData::getUuid),
				releaseService.matchToProductRelease(fs, Set.of(a1.getUuid(), b1.getUuid())).map(ReleaseData::getUuid),
				releaseService.matchToProductRelease(fs, Set.of(a1.getUuid(), b1.getUuid(), c2.getUuid())).map(ReleaseData::getUuid));
	}
}
