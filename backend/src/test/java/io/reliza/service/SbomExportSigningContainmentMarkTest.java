/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static io.reliza.service.SbomExportSigningFixtures.ORG;
import static io.reliza.service.SbomExportSigningFixtures.RELEASE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.SbomSigningKeyData;
import io.reliza.service.JsfVerifier.Outcome;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-416 architecture-2 3.10, T-21: the export signature covers {@code reliza:export:containmentDependsOn}: a lifted
 * document carrying the mark verifies, and one changed character of the mark value fails verification.
 */
class SbomExportSigningContainmentMarkTest {

	private static final String NESTED = """
			{"bomFormat":"CycloneDX","specVersion":"1.6","serialNumber":"urn:uuid:00000000-0000-4000-8000-0000000000ab",
			 "version":1,"metadata":{"component":{"bom-ref":"app","type":"application","name":"app"}},
			 "components":[{"bom-ref":"D","type":"library","name":"D",
			   "components":[{"bom-ref":"n1","type":"library","name":"n1"},{"bom-ref":"n 2","type":"library","name":"n2"}]}],
			 "dependencies":[{"ref":"app","dependsOn":["D"]}]}""";

	@Test
	void theSignatureCoversTheMark() throws Exception {
		SbomSigningKeyService keys = mock(SbomSigningKeyService.class);
		SbomSigningKeyData key = SbomExportSigningFixtures.test1Key();
		when(keys.currentKey(ORG)).thenReturn(Optional.of(key));
		SbomExportSigningService service = new SbomExportSigningService(keys, SbomExportSigningFixtures.signer());

		JsonNode doc = Utils.OM.readTree(NESTED);
		FlatComponents.lift(doc);
		String emitted = service.stampAndSign(doc, ORG, RELEASE);
		var pub = JsfVerifier.keyFromJwk(key.getPublicKeyJwk());
		assertEquals(Outcome.VERIFIED, JsfVerifier.verify(emitted, pub));

		ObjectNode signed = (ObjectNode) Utils.OM.readTree(emitted);
		ObjectNode mark = (ObjectNode) signed.get("components").get(0).get("properties").get(0);
		assertEquals(SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY, mark.get("name").asString());
		assertEquals("[\"n1\",\"n 2\"]", mark.get("value").asString());
		mark.put("value", "[\"n1\",\"n 3\"]");
		assertNotEquals(Outcome.VERIFIED, JsfVerifier.verify(signed.toString(), pub));
	}
}
