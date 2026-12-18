/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.reliza.model.ExportMetadataChoice;

/** FDAW-280 4.1 S1: the third member of the export options, the DEV-classified choice. */
class ExportMetadataOptionsTest {

	@Test
	void everyPreExistingFormLeavesTheDevChoiceAtDefault() {
		for (ExportMetadataOptions o : new ExportMetadataOptions[] {
				ExportMetadataOptions.fromCallerInput(null, null, null),
				ExportMetadataOptions.fromCallerInput(true, false),
				new ExportMetadataOptions(ExportMetadataChoice.INCLUDE, ExportMetadataChoice.EXCLUDE),
				new ExportMetadataOptions(null, null, null),
				ExportMetadataOptions.callerSilent() }) {
			assertEquals(ExportMetadataChoice.DEFAULT, o.devClassifiedComponents(), o.toString());
			assertFalse(o.devClassifiedIncluded(), o.toString());
		}
	}

	@Test
	void trueIncludesAndFalseExcludes() {
		ExportMetadataOptions in = ExportMetadataOptions.fromCallerInput(null, null, true);
		assertEquals(ExportMetadataChoice.INCLUDE, in.devClassifiedComponents());
		assertTrue(in.devClassifiedIncluded());
		assertEquals(Boolean.TRUE, in.devClassifiedComponents().toCallerInput());

		ExportMetadataOptions out = ExportMetadataOptions.fromCallerInput(null, null, false);
		assertEquals(ExportMetadataChoice.EXCLUDE, out.devClassifiedComponents());
		assertFalse(out.devClassifiedIncluded());
		assertEquals(Boolean.FALSE, out.devClassifiedComponents().toCallerInput());
	}

	@Test
	void theThreeArgumentBoundaryKeepsTheOtherTwoMembers() {
		ExportMetadataOptions o = ExportMetadataOptions.fromCallerInput(false, true, true);
		assertEquals(ExportMetadataChoice.EXCLUDE, o.supportMetadata());
		assertEquals(ExportMetadataChoice.INCLUDE, o.internalMetadata());
		assertEquals(ExportMetadataChoice.INCLUDE, o.devClassifiedComponents());
	}

	@Test
	void withDevClassifiedDefaultKeepsTheOtherTwoAndAnswersFalse() {
		ExportMetadataOptions in = ExportMetadataOptions.fromCallerInput(true, false, true);
		ExportMetadataOptions forced = in.withDevClassified(ExportMetadataChoice.DEFAULT);
		assertEquals(ExportMetadataChoice.INCLUDE, forced.supportMetadata());
		assertEquals(ExportMetadataChoice.EXCLUDE, forced.internalMetadata());
		assertEquals(ExportMetadataChoice.DEFAULT, forced.devClassifiedComponents());
		assertFalse(forced.devClassifiedIncluded());
		assertTrue(in.devClassifiedIncluded());
	}
}
