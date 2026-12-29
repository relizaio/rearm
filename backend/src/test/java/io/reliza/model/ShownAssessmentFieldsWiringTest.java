/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * FDAW-400 4.6: the renderers that print a discovery method, risk level or controls read them only through
 * {@link ShownAssessmentFields}, never through the entry's getters, so a field the state hides is never printed.
 * Paths are relative to {@code backend/}.
 */
class ShownAssessmentFieldsWiringTest {

	@ParameterizedTest
	@ValueSource(strings = { "src/main/java/io/reliza/service/ReleaseService.java" })
	void theRendererReadsTheFieldsOnlyThroughShownAssessmentFields(String file) throws IOException {
		String source = Files.readString(Path.of(file), StandardCharsets.UTF_8);
		for (String getter : new String[] { ".getDiscoveryMethod()", ".getRiskLevel()", ".getControls()" }) {
			assertFalse(source.contains(getter), file + " reads " + getter + " directly");
		}
		assertTrue(source.contains("ShownAssessmentFields."), file + " does not read ShownAssessmentFields");
	}
}
