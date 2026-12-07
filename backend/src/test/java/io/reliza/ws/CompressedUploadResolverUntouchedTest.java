/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import io.reliza.common.Utils;
import io.reliza.ws.CompressedUploadTestSupport.TrackedFile;

/**
 * TPF-282 mutation round: every request that does not use the marker is the delegate's own, one case at a time. The
 * resolver keeps its decision in a request attribute, so each case here starts from a raw request that has none; in
 * {@link CompressedUploadResolverMarkingTest} the cases after the first meet the first one's cached answer.
 */
class CompressedUploadResolverUntouchedTest extends CompressedUploadResolverTestBase {

	private static final String ADD_RELEASE = "mutation ($releaseInputProg: ReleaseInputProg!) { addReleaseProgrammatic(release: $releaseInputProg) { uuid } }";
	private static final String PATH = "variables.releaseInputProg.artifacts.0.file";
	private static final byte[] DOC = json(8 * 1024, 2831);

	private static Map<String, Object> release(Object... artifacts) {
		return obj("version", "1.0.0", "artifacts", List.of(artifacts));
	}

	private String withMarker(Object marker) {
		Map<String, Object> a = artifact(null);
		a.put("fileCompression", marker);
		return operations(ADD_RELEASE, obj("releaseInputProg", release(a)));
	}

	/** The case is resolved from a raw request that has no decision yet, and is the delegate's request itself. */
	private void assertOwn(String what, String operations, String map, TrackedFile f) {
		raw.removeAttribute(CompressedUploadResolver.OUTCOME_ATTRIBUTE);
		delegate.cleaned.clear();
		prepare(operations, map, f);
		MultipartHttpServletRequest resolved = assertDoesNotThrow(this::resolve, what + ": not refused");
		assertSame(delegate.prepared, resolved, what + ": the delegate's request itself");
		assertNotOpened(what, f);
		assertEquals(List.of(), delegate.cleaned, what + ": nothing cleaned up");
	}

	@Test
	void everyRequestWithoutTheMarkerIsTheDelegatesOwn() {
		TrackedFile f = file("0", "bom.json", gzip(DOC));
		String marked = withMarker("GZIP");
		String map = map("0", List.of(PATH));

		assertOwn("no operations part", null, map, f);
		assertOwn("no map part", marked, null, f);
		assertOwn("neither part", null, null, f);
		assertOwn("both parts, no marker", withMarker(null), map, f);
		assertOwn("operations that is not JSON", "{\"query\": not json", map, f);
		assertOwn("operations that is a JSON list", "[\"query\"]", map, f);
		assertOwn("a map part that does not decode", marked, "[\"not a map\"]", f);
		assertOwn("a map part that is not JSON", marked, "{\"0\": [", f);
		assertOwn("the marker NONE", withMarker("NONE"), map, f);
		assertOwn("the marker null", withMarker(null), map, f);
		assertOwn("the marker in lower case", withMarker("gzip"), map, f);
		assertOwn("the marker in mixed case", withMarker("Gzip"), map, f);
		assertOwn("the marker with a space before", withMarker(" GZIP"), map, f);
		assertOwn("the marker with a space after", withMarker("GZIP "), map, f);
		assertOwn("the marker empty", withMarker(""), map, f);
		assertOwn("the marker a longer word", withMarker("GZIPPED"), map, f);
		assertOwn("the marker a shorter word", withMarker("GZI"), map, f);
		assertOwn("the marker a number", withMarker(1), map, f);
		assertOwn("the marker a boolean", withMarker(true), map, f);
		assertOwn("the marker a list", withMarker(List.of("GZIP")), map, f);
		assertOwn("the marker an object", withMarker(obj("value", "GZIP")), map, f);

		Map<String, Object> other = artifact(null);
		other.put("fileCompress", "GZIP");
		assertOwn("the marker under another key", operations(ADD_RELEASE, obj("releaseInputProg", release(other))), map, f);
		Map<String, Object> inText = artifact(null);
		inText.put("displayIdentifier", "fileCompression GZIP");
		assertOwn("the words in a value", operations(ADD_RELEASE, obj("releaseInputProg", release(inText))), map, f);
		assertOwn("no variables at all", operations(ADD_RELEASE, null), map, f);
		Map<String, Object> noCompressionWord = new LinkedHashMap<>();
		noCompressionWord.put("query", ADD_RELEASE);
		assertOwn("operations without variables", Utils.OM.writeValueAsString(noCompressionWord), map, f);
	}

	/** The marker as a list element two levels down is found; the same words as a value are not a marker. */
	@Test
	void theMarkerIsFoundAnywhereInTheVariablesAndOnlyThere() {
		TrackedFile f = file("0", "bom.json", gzip(DOC));
		List<Object> nested = new ArrayList<>();
		nested.add(obj("inner", List.of(artifact("GZIP"))));
		raw.removeAttribute(CompressedUploadResolver.OUTCOME_ATTRIBUTE);
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", obj("version", "1", "artifacts", nested))),
				map("0", List.of("variables.releaseInputProg.artifacts.0.inner.0.file")), f);
		MultipartHttpServletRequest resolved = assertDoesNotThrow(this::resolve, "a marker in a list in an object in a list");
		assertEquals(DOC.length, resolved.getFile("0").getSize(), "unpacked");
	}
}
