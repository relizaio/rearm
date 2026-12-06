/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class PurlFoldedCoordinatesTest {

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"pkg:npm/a%", "pkg:npm/a%4", "pkg:npm/a%ZZ", "pkg:npm/a%FF", "cpe:2.3:a:b:c:1:*:*:*:*:*:*:*", ""})
	void badInputIsNull(String purl) {
		assertNull(Utils.purlFoldedCoordinates(purl));
	}

	@Test
	void caseEscapesQualifiersAndSubpathDoNotCount() {
		assertEquals("pkg:npm/@scope/foo@1.0+x", Utils.purlFoldedCoordinates("pkg:npm/%40Scope/Foo@1.0%2Bx?a=b#c"));
		assertEquals("pkg:npm/@scope/foo@1.0+x", Utils.purlFoldedCoordinates("pkg:npm/@scope/foo@1.0+x"));
	}

	@Test
	void theCorrectedCanonicalKeepsTheUploadedCase() {
		assertEquals("pkg:npm/JSONStream@1.3.5",
				Utils.correctedCanonicalPurl("pkg:npm/JSONStream@1.3.5?a=b", "pkg:npm/jsonstream@1.3.5"));
		assertEquals("pkg:deb/debian/attr@1:2.5?distro=d",
				Utils.correctedCanonicalPurl("pkg:deb/debian/attr@1%3A2.5?arch=x&distro=d", "pkg:deb/debian/attr@1:2.5?distro=d"));
		assertEquals("cpe:2.3:a:b", Utils.correctedCanonicalPurl("cpe:2.3:a:b", "cpe:2.3:a:b"));
		assertEquals("pkg:npm/a@1", Utils.correctedCanonicalPurl(null, "pkg:npm/a@1"));
	}
}
