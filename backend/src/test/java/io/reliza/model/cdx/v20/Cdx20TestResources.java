/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.cdx.v20;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * Test resources for the CycloneDX 2.0 subset. The schema snapshot is the bundled 2.0-dev schema
 * at {@link Cdx20DocumentReader#CDX_2_0_DEV_PINNED_COMMIT}, copied byte for byte (never reformat it)
 * from https://github.com/CycloneDX/specification/blob/af522c00512170a677885525b3c2796ce183ed0b/schema/2.0/cyclonedx-2.0-bundled.schema.json.
 * The valid-/invalid- fixtures are copied from tools/src/test/resources/2.0/ at
 * ea8c3605829d1da13339a0790b6da73548e42a6b and are byte-identical at the pinned commit;
 * rearm-safety-context-2.0.json is ReARM's own.
 */
final class Cdx20TestResources {

	static final String SCHEMA = "/schema/cyclonedx-2.0-dev-af522c00.bundled.schema.json";
	/** The upstream git blob id of the schema snapshot. */
	static final String SCHEMA_GIT_BLOB = "8ac1e6ab94feab175d56ce78c58106f791504304";
	static final String REARM_FIXTURE = "/cdx20/rearm-safety-context-2.0.json";
	static final String UPSTREAM_VALID_FIXTURE = "/cdx20/valid-safety-impact-assessment-2.0.json";
	static final String UPSTREAM_INVALID_FIXTURE = "/cdx20/invalid-safety-integrity-level-missing-level-2.0.json";

	private Cdx20TestResources() {}

	static String read(String path) {
		return new String(readBytes(path), StandardCharsets.UTF_8);
	}

	static byte[] readBytes(String path) {
		try (InputStream in = Cdx20TestResources.class.getResourceAsStream(path)) {
			if (in == null) throw new IllegalStateException("Missing test resource " + path);
			return in.readAllBytes();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
