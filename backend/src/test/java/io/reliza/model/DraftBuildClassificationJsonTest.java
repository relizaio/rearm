/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.node.ObjectNode;

/** FDAW-385 U11: the stored mark of a build made without the component classifications. */
class DraftBuildClassificationJsonTest {

	private static DraftBuild build() {
		return new DraftBuild(ZonedDateTime.parse("2026-12-21T00:00:00Z"), null, "sha256:00", List.of("a=1"), List.of(),
				List.of("pkg:npm/a@1"), List.of(), null, false, List.of(), null, null, List.of("v"), null, null, null, null,
				null, Boolean.TRUE, List.of("p"), List.of("k"));
	}

	private static DraftBuild read(ObjectNode json) {
		return Utils.OM.treeToValue(json, DraftBuild.class);
	}

	@Test
	void theMarkSurvivesARoundTripAndIsTheOnlyMemberThatMoves() {
		DraftBuild marked = build().withClassificationUnavailable(Boolean.TRUE);
		assertTrue(marked.classificationFailed());
		ObjectNode json = Utils.OM.valueToTree(marked);
		assertTrue(json.get("classificationUnavailable").asBoolean());
		assertFalse(json.has("classificationFailed"), json.toString());
		assertEquals(marked, read(json));
		assertEquals(build(), marked.withClassificationUnavailable(null));
	}

	@Test
	void aBuildStoredBeforeTheMarkReadsNull() {
		ObjectNode json = Utils.OM.valueToTree(build());
		json.remove("classificationUnavailable");
		DraftBuild old = read(json);
		assertNull(old.classificationUnavailable());
		assertFalse(old.classificationFailed());
		assertEquals(build(), old);
	}
}
