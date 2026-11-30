/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service.tea;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.model.ArtifactData.ArtifactType;

/**
 * TPF-182 design 3.10 (child 4, TPF-194), unit rows of the inverse of the TEA type mapping: the ReARM type of a TEA
 * artifact type as a server names it, for an ingested document. BOM is BOM, VULNERABILITIES is VEX, the types ReARM
 * knows by the same name are themselves, and anything else, nothing, or another spelling is OTHER.
 */
class TeaArtifactTypeOfTeaTest {

	@Test
	void everyTeaTypeMapsToItsReArmType() {
		Map<String, ArtifactType> table = new LinkedHashMap<>();
		table.put("BOM", ArtifactType.BOM);
		table.put("VULNERABILITIES", ArtifactType.VEX);
		table.put("ATTESTATION", ArtifactType.ATTESTATION);
		table.put("BUILD_META", ArtifactType.BUILD_META);
		table.put("CERTIFICATION", ArtifactType.CERTIFICATION);
		table.put("FORMULATION", ArtifactType.FORMULATION);
		table.put("LICENSE", ArtifactType.LICENSE);
		table.put("RELEASE_NOTES", ArtifactType.RELEASE_NOTES);
		table.put("SECURITY_TXT", ArtifactType.SECURITY_TXT);
		table.put("THREAT_MODEL", ArtifactType.THREAT_MODEL);
		table.put("OTHER", ArtifactType.OTHER);
		for (Map.Entry<String, ArtifactType> e : table.entrySet()) {
			assertEquals(e.getValue(), TeaTransformerService.artifactTypeOfTea(e.getKey()), e.getKey());
		}
	}

	@Test
	void anythingElseIsOther() {
		assertEquals(ArtifactType.OTHER, assertDoesNotThrow(() -> TeaTransformerService.artifactTypeOfTea(null)));
		assertEquals(ArtifactType.OTHER, TeaTransformerService.artifactTypeOfTea(""));
		assertEquals(ArtifactType.OTHER, TeaTransformerService.artifactTypeOfTea("bom"), "the comparison is exact");
		assertEquals(ArtifactType.OTHER, TeaTransformerService.artifactTypeOfTea("License"));
		assertEquals(ArtifactType.OTHER, TeaTransformerService.artifactTypeOfTea("VEX"), "a ReARM name is no TEA name");
		assertEquals(ArtifactType.OTHER, TeaTransformerService.artifactTypeOfTea("SOMETHING_NEW"));
		assertEquals(ArtifactType.OTHER, TeaTransformerService.artifactTypeOfTea(" BOM"));
	}
}
