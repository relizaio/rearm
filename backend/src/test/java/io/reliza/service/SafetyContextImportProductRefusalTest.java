/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.ws.oss.TestInitializer;

/**
 * SAFE-4 i11 (REQ-411, architecture 3.9): SAFETY_CONTEXT on a release of a PRODUCT component is
 * refused before the SBOM check, on the precondition check and on dispatch, and nothing is stored.
 * A component release with no SBOM still gets today's message. The product component is real; the
 * release and its inventory are the import base's stubs.
 */
class SafetyContextImportProductRefusalTest extends SafetyContextImportTestBase {

	static final String PRODUCT_REFUSAL = "Cannot import SAFETY_CONTEXT on a product release. Upload the document "
		+ "to the component releases it describes; the product release's Safety Context tab shows their levels.";
	static final String NO_SBOM = "Cannot import SAFETY_CONTEXT: release has no SBOM components yet. "
		+ "Upload an SBOM/BOM artifact for this release first.";

	@Autowired private TestInitializer testInitializer;
	@Autowired private ComponentService componentService;

	private UUID realComponent(ComponentType type) throws Exception {
		return componentService.createComponent(CreateComponentDto.builder()
			.organization(testInitializer.obtainOrganization().getUuid()).name("safe4-" + type + "-" + UUID.randomUUID())
			.type(type).versionSchema("semver").featureBranchVersioning("Branch.Micro").build(),
			WhoUpdated.getTestWhoUpdated()).getUuid();
	}

	@Test
	void productReleaseIsRefusedWithThePlainMessageWhateverItsSbom() throws Exception {
		ReleaseData product = release(realComponent(ComponentType.PRODUCT), branch, PUMP, TLS);
		RelizaException withSbom = assertThrows(RelizaException.class, () -> handler.verifyPreconditions(product));
		assertEquals(PRODUCT_REFUSAL, withSbom.getMessage());

		when(sbomComponentService.releaseHasSbomComponents(product.getUuid(), org)).thenReturn(false);
		RelizaException withoutSbom = assertThrows(RelizaException.class, () -> handler.verifyPreconditions(product));
		assertEquals(PRODUCT_REFUSAL, withoutSbom.getMessage(), "the product check comes before the SBOM check");
	}

	@Test
	void componentReleaseWithoutSbomKeepsTodaysMessage() throws Exception {
		ReleaseData real = release(realComponent(ComponentType.COMPONENT), branch, PUMP);
		when(sbomComponentService.releaseHasSbomComponents(real.getUuid(), org)).thenReturn(false);
		RelizaException e = assertThrows(RelizaException.class, () -> handler.verifyPreconditions(real));
		assertEquals(NO_SBOM, e.getMessage());

		when(sbomComponentService.releaseHasSbomComponents(real.getUuid(), org)).thenReturn(true);
		handler.verifyPreconditions(real);
	}

	@Test
	void dispatchOnAProductReleaseStoresNothing() throws Exception {
		ReleaseData product = release(realComponent(ComponentType.PRODUCT), branch, PUMP, TLS);
		String json = twoAssets("Class C");
		RelizaException e = assertThrows(RelizaException.class, () -> handler.dispatch(UUID.randomUUID(),
			ArtifactDto.builder().build(), product, ImportOrigin.of(ArtifactBelongsTo.RELEASE, product, null, Set.of()),
			json.getBytes(StandardCharsets.UTF_8), HOLDS_FAW, uploader));
		assertEquals(PRODUCT_REFUSAL, e.getMessage());
		assertTrue(service.listProposalsForRelease(org, product.getUuid(), 500, 0).isEmpty(), "no proposal row");
	}
}
