/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * TPF-282 mutation round: how the value of {@code fileCompression} is read. It is matched exactly, by name: a decoded
 * string or the coerced enum; anything else (absent, null, empty, another case, padded, a number) marks nothing and is
 * left to the GraphQL validation, which refuses an unknown enum value before anything runs. Plain JUnit.
 */
class UploadCompressionTest {

	@Test
	void theEnumHasTheTwoValuesOfTheContractInOrder() {
		assertEquals(List.of("NONE", "GZIP"), Arrays.stream(UploadCompression.values()).map(Enum::name).toList());
	}

	@Test
	void anEnumOrItsExactNameIsParsed() {
		assertSame(UploadCompression.GZIP, UploadCompression.parse(UploadCompression.GZIP));
		assertSame(UploadCompression.NONE, UploadCompression.parse(UploadCompression.NONE));
		assertSame(UploadCompression.GZIP, UploadCompression.parse("GZIP"));
		assertSame(UploadCompression.NONE, UploadCompression.parse("NONE"));
	}

	@Test
	void everythingElseIsNoCompressionAtAll() {
		Object[] others = { null, "", " ", "gzip", "Gzip", "none", " GZIP", "GZIP ", "GZIP\n", "GZ", "G", "GZIPP", "N", "NON",
				"ZSTD", "DEFLATE", "GZIP,NONE", 1, 0, true, 'G', List.of("GZIP"), Map.of("GZIP", "GZIP"), new StringBuilder("GZIP"),
				new Object() };
		for (Object other : others) {
			assertNull(UploadCompression.parse(other), "[" + other + "]");
		}
	}
}
