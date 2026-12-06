/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static io.reliza.ws.CompressedUploadTestSupport.readAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadTestSupport.TrackedFile;

/**
 * TPF-281 architecture section 4, rows T-1460 to T-1462: which requests the resolver leaves alone, which parts it
 * unpacks and the view it hands out (decisions D4, D5), and every placement of the marker it refuses.
 */
class CompressedUploadResolverMarkingTest extends CompressedUploadResolverTestBase {

	private static final String ADD_RELEASE = "mutation ($releaseInputProg: ReleaseInputProg!) { addReleaseProgrammatic(release: $releaseInputProg) { uuid } }";
	private static final String ADD_RELEASES = "mutation ($releaseInputsProg: [ReleaseInputProg!]!) { addReleasesProgrammatic(releases: $releaseInputsProg) { uuid } }";
	private static final byte[] DOC = json(20 * 1024, 1461);
	private static final byte[] OTHER_DOC = json(12 * 1024, 14611);

	private static Map<String, Object> release(Object... artifacts) {
		return obj("version", "1.0." + System.nanoTime(), "artifacts", List.of(artifacts));
	}

	// ---- T-1460 --------------------------------------------------------------------------------

	/** T-1460: requests of today's clients come back as the delegate made them, and no file part is opened. */
	@Test
	void aRequestThatDoesNotUseTheMarkerIsTheDelegatesOwn() {
		String marked = operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP"))));
		String map = map("0", List.of("variables.releaseInputProg.artifacts.0.file"));
		TrackedFile f = file("0", "bom.json", gzip(DOC));

		prepare(null, map, f);
		assertUntouched("no operations part");
		prepare(marked, null, f);
		assertUntouched("no map part");
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(artifact(null)))), map, f);
		assertUntouched("both parts, no marker");
		prepare("{\"query\": not json", map, f);
		assertUntouched("operations that is not JSON");
		prepare(marked, "[\"not a map\"]", f);
		assertUntouched("a map part that does not decode");
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("NONE")))), map, f);
		assertUntouched("the marker NONE");
		Map<String, Object> nullMarker = artifact(null);
		nullMarker.put("fileCompression", null);
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(nullMarker))), map, f);
		assertUntouched("the marker null");
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("gzip")))), map, f);
		assertUntouched("a value that is not GZIP (left to GraphQL validation)");

		assertNotOpened("unmarked requests", f);
		assertEquals(List.of(), delegate.cleaned, "nothing cleaned up by the resolver");
	}

	// ---- T-1461 --------------------------------------------------------------------------------

	/** Asserts the view of a marked part and that every accessor of the wrapper agrees. */
	private static void assertUnpacked(MultipartHttpServletRequest r, String part, TrackedFile packed, byte[] original)
			throws Exception {
		MultipartFile f = r.getFile(part);
		UnpackedUpload u = assertInstanceOf(UnpackedUpload.class, f, part);
		assertArrayEquals(original, u.getBytes(), part + " getBytes");
		assertArrayEquals(original, readAll(u.getInputStream()), part + " getInputStream, first read");
		assertArrayEquals(original, readAll(u.getInputStream()), part + " getInputStream, second read");
		assertArrayEquals(original, u.getResource().getContentAsByteArray(), part + " getResource");
		assertEquals(original.length, u.getSize(), part + " getSize");
		assertEquals(original.length, u.getResource().contentLength(), part + " resource length");
		assertEquals(packed.getOriginalFilename(), u.getOriginalFilename(), part + " original file name");
		assertEquals(packed.getOriginalFilename(), u.getResource().getFilename(), part + " resource file name");
		assertEquals(packed.getName(), u.getName(), part + " name");
		assertEquals(packed.getContentType(), u.getContentType(), part + " content type");
		assertEquals(0 == original.length, u.isEmpty(), part + " isEmpty");
		assertAgree(r, part, u);
	}

	private static void assertAgree(MultipartHttpServletRequest r, String part, MultipartFile expected) {
		assertSame(expected, r.getFile(part), part + " getFile");
		assertSame(expected, r.getFileMap().get(part), part + " getFileMap");
		assertSame(expected, r.getFiles(part).get(0), part + " getFiles");
		assertSame(expected, r.getMultiFileMap().getFirst(part), part + " getMultiFileMap");
		List<String> names = new ArrayList<>();
		for (Iterator<String> it = r.getFileNames(); it.hasNext();) names.add(it.next());
		assertEquals(true, names.contains(part), part + " getFileNames " + names);
	}

	/** T-1461: one marked artifact of one release. */
	@Test
	void oneMarkedArtifactIsUnpacked() throws Exception {
		TrackedFile f = file("0", "bom.json", gzip(DOC));
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP")))),
				map("0", List.of("variables.releaseInputProg.artifacts.0.file")), f);
		MultipartHttpServletRequest r = resolve();
		assertNotSame(delegate.prepared, r, "a wrapper");
		assertUnpacked(r, "0", f, DOC);
		assertSame(delegate.prepared.getPart(CompressedUploadResolver.OPERATIONS_PART),
				r.getPart(CompressedUploadResolver.OPERATIONS_PART), "getPart passes to the delegate's request");
	}

	/** T-1461: the file of the second release of a batch. */
	@Test
	void aMarkedArtifactInTheSecondReleaseOfABatchIsUnpacked() throws Exception {
		TrackedFile f = file("0", "vex.json", gzip(DOC));
		prepare(operations(ADD_RELEASES, obj("releaseInputsProg", List.of(release(), release(artifact("GZIP"))))),
				map("0", List.of("variables.releaseInputsProg.1.artifacts.0.file")), f);
		assertUnpacked(resolve(), "0", f, DOC);
	}

	/** T-1461: an artifact nested in an artifact's artifacts. */
	@Test
	void aMarkedNestedArtifactIsUnpacked() throws Exception {
		TrackedFile f = file("0", "nested.json", gzip(DOC));
		Map<String, Object> outer = artifact(null);
		outer.remove("file");
		outer.put("artifacts", List.of(artifact("GZIP")));
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(outer))),
				map("0", List.of("variables.releaseInputProg.artifacts.0.artifacts.0.file")), f);
		assertUnpacked(resolve(), "0", f, DOC);
	}

	/** T-1461: two parts, one marked and one raw: the raw one is the delegate's own object. */
	@Test
	void aRawPartBesideAMarkedOneIsTheDelegatesOwnObject() throws Exception {
		TrackedFile packed = file("0", "bom.json", gzip(DOC));
		TrackedFile plain = file("1", "report.json", OTHER_DOC);
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP"), artifact(null)))),
				map("0", List.of("variables.releaseInputProg.artifacts.0.file"),
						"1", List.of("variables.releaseInputProg.artifacts.1.file")), packed, plain);
		MultipartHttpServletRequest r = resolve();
		assertUnpacked(r, "0", packed, DOC);
		assertAgree(r, "1", plain);
		assertNotOpened("the raw part", plain);
		assertEquals(2, r.getFileMap().size(), "two files");
	}

	/** An empty file packed as gzip is a valid marked part: an empty view. */
	@Test
	void anEmptyFilePackedAsGzipIsAnEmptyView() throws Exception {
		TrackedFile f = file("0", "empty.json", gzip(new byte[0]));
		prepare(operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP")))),
				map("0", List.of("variables.releaseInputProg.artifacts.0.file")), f);
		assertUnpacked(resolve(), "0", f, new byte[0]);
	}

	// ---- T-1462 --------------------------------------------------------------------------------

	private void assertMisplaced(String what, String operations, String map, TrackedFile... files) {
		delegate.cleaned.clear();
		prepare(operations, map, files);
		raw.removeAttribute(CompressedUploadResolver.OUTCOME_ATTRIBUTE);
		assertRefused(Refusal.MISPLACED_MARKER, what);
		assertNotOpened(what, files);
	}

	/** T-1462: every placement of the marker the walk can see but not honour is MISPLACED_MARKER, before any read. */
	@Test
	void everyAmbiguousPlacementOfTheMarkerIsRefused() {
		String oneArtifact = operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP"))));
		String path = "variables.releaseInputProg.artifacts.0.file";

		assertMisplaced("a marked object whose file has no entry in map", oneArtifact, map(),
				file("0", "bom.json", gzip(DOC)));
		assertMisplaced("a map entry naming a part that is not in the request", oneArtifact, map("0", List.of(path)),
				file("1", "bom.json", gzip(DOC)));

		String markedAndUnmarked = operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP"), artifact(null))));
		assertMisplaced("a part bound to one marked and one unmarked object", markedAndUnmarked,
				map("0", List.of(path, "variables.releaseInputProg.artifacts.1.file")), file("0", "bom.json", gzip(DOC)));
		String unmarkedThenMarked = operations(ADD_RELEASE, obj("releaseInputProg", release(artifact(null), artifact("GZIP"))));
		assertMisplaced("a part bound to one unmarked and then one marked object", unmarkedThenMarked,
				map("0", List.of(path, "variables.releaseInputProg.artifacts.1.file")), file("0", "bom.json", gzip(DOC)));

		String twoMarked = operations(ADD_RELEASE, obj("releaseInputProg", release(artifact("GZIP"), artifact("GZIP"))));
		assertMisplaced("a part bound to two marked objects", twoMarked,
				map("0", List.of(path, "variables.releaseInputProg.artifacts.1.file")), file("0", "bom.json", gzip(DOC)));
		String threeMarked = operations(ADD_RELEASE,
				obj("releaseInputProg", release(artifact("GZIP"), artifact("GZIP"), artifact("GZIP"))));
		assertMisplaced("a part bound to three marked objects", threeMarked, map("0", List.of(path,
				"variables.releaseInputProg.artifacts.1.file", "variables.releaseInputProg.artifacts.2.file")),
				file("0", "bom.json", gzip(DOC)));

		String inline = "mutation { addReleaseProgrammatic(release: { version: \"1\", artifacts: [{ type: BOM, fileCompression: GZIP }] }) { uuid } }";
		assertMisplaced("the word in the query as an inline object field, no marker in the variables",
				operations(inline, obj()), map("0", List.of("variables.file")), file("0", "bom.json", gzip(DOC)));
		assertMisplaced("the word in the query as an inline object field, with a marker in the variables",
				operations(inline, obj("a", artifact("GZIP"))), map("0", List.of("variables.a.file")),
				file("0", "bom.json", gzip(DOC)));
		String variableUse = "mutation ($c: UploadCompression, $f: Upload) { addArtifactProgrammatic(artifactInput: { releaseArtifacts: [{ file: $f, fileCompression: $c }] }) { uuid } }";
		assertMisplaced("the word in the query as a variable use, no marker in the variables",
				operations(variableUse, obj("c", "GZIP", "f", null)), map("0", List.of("variables.f")),
				file("0", "bom.json", gzip(DOC)));
		assertMisplaced("the word in the query as a variable use, with a marker in the variables",
				operations(variableUse, obj("a", artifact("GZIP"), "f", null)), map("0", List.of("variables.a.file")),
				file("0", "bom.json", gzip(DOC)));

		String listThatBindsNothing = operations(ADD_RELEASE,
				obj("releaseInputProg", release(artifact(null)), "extra", List.of(obj("x", List.of(artifact("GZIP"))))));
		assertMisplaced("a marker in an object inside a list that binds nothing", listThatBindsNothing,
				map("0", List.of(path)), file("0", "bom.json", gzip(DOC)));

		assertMisplaced("a map path the library mapper cannot place", oneArtifact,
				map("0", List.of("variables.releaseInputProg.artifacts.7.file")), file("0", "bom.json", gzip(DOC)));
		assertMisplaced("the same path bound twice", oneArtifact, map("0", List.of(path, path)),
				file("0", "bom.json", gzip(DOC)));
		assertMisplaced("the marked part also bound at a list index", operations(ADD_RELEASE,
				obj("releaseInputProg", release(artifact("GZIP")), "files", new ArrayList<>(Arrays.asList((Object) null)))),
				map("0", List.of(path, "variables.files.0")), file("0", "bom.json", gzip(DOC)));
	}
}
