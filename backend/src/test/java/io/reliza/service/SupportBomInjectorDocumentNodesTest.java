/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.service.SupportBomInjector.DocumentNode;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-396 (design 4 BE-1): {@link SupportBomInjector#documentNodes} keeps document order and marks
 * {@code metadata.component} and the nodes nested under it as the subject, which the Component hash check does
 * not count. Pure, no Spring / DB.
 */
class SupportBomInjectorDocumentNodesTest {

	private static final String A = "pkg:npm/fdaw396-a@1.0.0";
	private static final String B = "pkg:npm/fdaw396-b@1.0.0";
	private static final String C = "pkg:npm/fdaw396-c@1.0.0";
	private static final String R = "pkg:generic/acme/device@1.0.0";
	private static final String S = "pkg:generic/acme/device-part@1.0.0";

	private static final String HASH = "{\"alg\":\"SHA-256\",\"content\":\"" + "00".repeat(32) + "\"}";

	private static JsonNode bom() {
		return Utils.OM.readTree("""
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"type":"application","name":"device","purl":"%s",
			   "components":[{"type":"library","name":"device-part","purl":"%s"}]}},
			 "components":[
			   {"type":"library","name":"a","purl":"%s"},
			   {"type":"library","name":"no-key"},
			   {"type":"library","name":"b","purl":"%s","hashes":[%s],
			    "components":[{"type":"library","name":"c","purl":"%s"}]}]}"""
				.formatted(R, S, A, B, HASH, C));
	}

	@Test
	void theNodesComeInDocumentOrderWithoutTheKeylessNode() {
		List<DocumentNode> nodes = SupportBomInjector.documentNodes(bom());
		assertEquals(List.of(A, B, C, R, S), nodes.stream().map(DocumentNode::key).toList());
	}

	@Test
	void theReleaseAndItsPartsAreTheSubjectAndOnlyBIsHashed() {
		List<DocumentNode> nodes = SupportBomInjector.documentNodes(bom());
		assertEquals(List.of(false, false, false, true, true), nodes.stream().map(DocumentNode::subject).toList());
		assertEquals(List.of(false, true, false, false, false), nodes.stream().map(DocumentNode::hashed).toList());
	}
}
