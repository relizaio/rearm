/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static io.reliza.ws.CompressedUploadTestSupport.random;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.springframework.mock.web.MockMultipartHttpServletRequest;
import org.springframework.mock.web.MockPart;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadTestSupport.TrackedFile;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Part;

/**
 * TPF-282 mutation round: the seams of {@link CompressedUploadResolver} that the first round leaves to a second layer or
 * to an exception: the placement walk on its own (a variables value that is not an object, a map entry without paths, a
 * part the request does not hold), the cap at its edges with the accepted side asserted, the wrapper's accessors and the
 * failure to read a part. The cap here is {@link #CAP}, 64 KB. Plain JUnit.
 */
class CompressedUploadResolverEdgesTest extends CompressedUploadResolverTestBase {

	private static final String ADD_ARTIFACT = "mutation ($artifactInput: AddArtifactInput) { addArtifactProgrammatic(artifactInput: $artifactInput) { uuid } }";
	private static final int L = (int) CAP;
	/** A variable name with two characters above ASCII, written without them. */
	private static final String KEY = "" + (char) 0xfc + "b" + (char) 0xe4 + "r";

	private String request(List<Map<String, Object>> artifacts) {
		return operations(ADD_ARTIFACT, obj("artifactInput", obj("release", "r", "releaseArtifacts", artifacts)));
	}

	private static String path(int i) {
		return "variables.artifactInput.releaseArtifacts." + i + ".file";
	}

	private void fresh() {
		raw.removeAttribute(CompressedUploadResolver.OUTCOME_ATTRIBUTE);
		delegate.cleaned.clear();
	}

	private MultipartHttpServletRequest accepted(String what) {
		return assertDoesNotThrow(this::resolve, what + ": accepted");
	}

	private static long unpackedSize(MultipartHttpServletRequest r, String part) {
		return assertInstanceOf(UnpackedUpload.class, r.getFile(part), part).getSize();
	}

	@Test
	void variablesThatAreNotAnObjectCannotHoldAMarkedFile() {
		TrackedFile f = file("0", "f.json", gzip(json(1000, 2841)));
		prepare(operations(ADD_ARTIFACT, List.of(artifact("GZIP"))), map("0", List.of("variables.0.file")), f);
		assertRefused(Refusal.MISPLACED_MARKER, "variables a list holding a marked object");
		assertNotOpened("variables a list", f);
		fresh();
		prepare(operations(ADD_ARTIFACT, "GZIP"), map("0", List.of("variables.file")), f);
		assertDoesNotThrow(this::resolve, "variables a string: no object, so no marker");
	}

	@Test
	void aPartTheMapNamesButTheRequestDoesNotHoldIsSkippedAsTheHandlerSkipsIt() throws Exception {
		TrackedFile f = file("0", "f.json", gzip(json(1000, 2842)));
		prepare(request(List.of(artifact("GZIP"), artifact(null))), map("0", List.of(path(0)), "1", List.of(path(1))), f);
		MultipartHttpServletRequest r = accepted("a map entry whose part is missing");
		assertEquals(1000, unpackedSize(r, "0"));
	}

	@Test
	void aMapEntryWithoutPathsLeavesTheMarkedFileUnbound() {
		TrackedFile f = file("0", "f.json", gzip(json(1000, 2843)));
		prepare(request(List.of(artifact("GZIP"))), "{\"0\": null}", f);
		assertRefused(Refusal.MISPLACED_MARKER, "a map entry with no list of paths");
		assertNotOpened("a map entry with no list of paths", f);
		fresh();
		prepare(request(List.of(artifact("GZIP"))), "{\"0\": []}", f);
		assertRefused(Refusal.MISPLACED_MARKER, "a map entry with an empty list of paths");
	}

	@Test
	void theCapAtItsEdgesHasItsAcceptedSideToo() {
		TrackedFile[] raws = new TrackedFile[] { file("0", "raw.json", json(L, 2844)), file("1", "packed.json", gzip(new byte[0])) };
		prepare(request(List.of(artifact(null), artifact("GZIP"))), map("0", List.of(path(0)), "1", List.of(path(1))), raws);
		MultipartHttpServletRequest r = accepted("raw files that reach the cap, one empty marked file");
		assertEquals(0, unpackedSize(r, "1"));
		assertSame(raws[0], r.getFile("0"), "the raw file is the delegate's");

		fresh();
		prepare(request(List.of(artifact("GZIP"))), map("0", List.of(path(0))), file("0", "f.json", gzip(json(L, 2845))));
		assertEquals(L, unpackedSize(accepted("one marked file at the cap"), "0"));

		fresh();
		byte[] noise = random(40000, 2846);
		TrackedFile packed = file("0", "noise.bin", gzip(noise));
		assertTrue(packed.getSize() > noise.length, "incompressible: the packed part is larger than the file");
		prepare(request(List.of(artifact("GZIP"))), map("0", List.of(path(0))), packed);
		assertEquals(noise.length, unpackedSize(accepted("a marked file counts at its unpacked size only"), "0"));

		fresh();
		TrackedFile plain = file("0", "raw.json", json(40000, 2847));
		TrackedFile small = file("1", "packed.json", gzip(json(30000, 2848)));
		prepare(request(List.of(artifact(null), artifact("GZIP"))), map("0", List.of(path(0)), "1", List.of(path(1))), plain, small);
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "raw 40000 and unpacked 30000 are over the cap of 65536");

		fresh();
		TrackedFile plainOk = file("0", "raw.json", json(20000, 2849));
		TrackedFile packedOk = file("1", "packed.json", gzip(json(30000, 2850)));
		prepare(request(List.of(artifact(null), artifact("GZIP"))), map("0", List.of(path(0)), "1", List.of(path(1))), plainOk, packedOk);
		MultipartHttpServletRequest both = accepted("raw 20000 and unpacked 30000");
		assertSame(plainOk, both.getFile("0"), "the raw file beside a marked one is the delegate's");
		assertEquals(30000, unpackedSize(both, "1"));
	}

	/** The caller first, then the placement, then the raw files against the cap, then the marked parts in part-name order. */
	@Test
	void theChecksRunInTheOrderOfTheDesign() {
		String twice = request(List.of(artifact("GZIP"), artifact("GZIP")));
		String twiceMap = map("0", List.of(path(0), path(1)));
		TrackedFile good = file("0", "f.json", gzip(json(1000, 2856)));
		raw.removeAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE);
		prepare(twice, twiceMap, good);
		assertRefused(Refusal.CALLER_NOT_VERIFIED, "no caller, a part bound to two marked objects");
		assertNotOpened("no caller, misplaced", good);
		fresh();
		prepare(operations(ADD_ARTIFACT, List.of(artifact("GZIP"))), map("0", List.of("variables.0.file")), good);
		assertRefused(Refusal.CALLER_NOT_VERIFIED, "no caller, variables that are a list");
		fresh();
		prepare(operations("mutation { addArtifactProgrammatic(artifactInput: { fileCompression: GZIP }) { uuid } }", obj()),
				map("0", List.of("variables.file")), good);
		assertRefused(Refusal.CALLER_NOT_VERIFIED, "no caller, the marker in the query text");

		fresh();
		raw.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, "a verified key");
		TrackedFile big = file("1", "raw.json", json(L + 1, 2857));
		prepare(request(List.of(artifact("GZIP"), artifact("GZIP"), artifact(null))),
				map("0", List.of(path(0), path(1)), "1", List.of(path(2))), good, big);
		assertRefused(Refusal.MISPLACED_MARKER, "a misplaced marker and raw files over the cap: the placement first");

		fresh();
		TrackedFile bad = file("0", "bad.json", json(1000, 2858));
		prepare(request(List.of(artifact("GZIP"), artifact(null))), map("0", List.of(path(0)), "1", List.of(path(1))), bad, big);
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "raw files over the cap and a marked part that is not gzip: the cap first");
		assertNotOpened("raw files over the cap", bad, big);

		fresh();
		TrackedFile bomb = file("10", "bomb.gz", gzip(json(L + 1, 2859)));
		TrackedFile notGzip = file("2", "plain.json", json(1000, 2860));
		prepare(request(List.of(artifact("GZIP"), artifact("GZIP"))), map("10", List.of(path(0)), "2", List.of(path(1))), bomb, notGzip);
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "marked parts are verified in the order of their names: 10 before 2");
		assertNotOpened("the part after the refusal", notGzip);
		fresh();
		TrackedFile first = file("0", "plain.json", json(1000, 2861));
		TrackedFile second = file("1", "bomb.gz", gzip(json(L + 1, 2862)));
		prepare(request(List.of(artifact("GZIP"), artifact("GZIP"))), map("0", List.of(path(0)), "1", List.of(path(1))), first, second);
		assertRefused(Refusal.INVALID_GZIP, "0 is not gzip and is verified before 1, which is a bomb");
		assertNotOpened("the part after the refusal", second);
	}

	@Test
	void anErrorDispatchIsTheDelegatesWhateverTheRequestHolds() {
		raw.setDispatcherType(DispatcherType.ERROR);
		TrackedFile[] parts = new TrackedFile[] { file("0", "f.json", gzip(json(L + 1, 2851))) };
		prepare(request(List.of(artifact("GZIP"))), map("0", List.of(path(0))), parts);
		assertSame(delegate.prepared, assertDoesNotThrow(this::resolve, "an over-cap marked request on an ERROR dispatch"));
		assertNotOpened("an ERROR dispatch", parts);
		fresh();
		raw.setDispatcherType(DispatcherType.ASYNC);
		assertThrows(CompressedUploadException.class, this::resolve, "the same request on an ASYNC dispatch is decided");
	}

	@Test
	void twoPartsOfOneNameGiveTheViewForTheFirstOnlyAndTheWrapperPassesTheHeadersOn() throws Exception {
		TrackedFile first = file("0", "first.json", gzip(json(1000, 2852)));
		TrackedFile second = file("0", "second.json", json(500, 2853));
		prepare(request(List.of(artifact("GZIP"))), map("0", List.of(path(0))), first, second);
		MultipartHttpServletRequest r = accepted("two parts of one name");
		List<MultipartFile> files = r.getFiles("0");
		assertEquals(2, files.size());
		assertInstanceOf(UnpackedUpload.class, files.get(0), "the first is the view");
		assertSame(second, files.get(1), "the second is the delegate's own object");
		assertSame(files.get(0), r.getFile("0"));

		assertEquals("application/json", r.getMultipartContentType("0"));
		assertEquals(delegate.prepared.getMultipartHeaders("0"), r.getMultipartHeaders("0"));
		assertNotNull(r.getMultipartHeaders("0"));
		assertEquals(delegate.prepared.getMultipartContentType("0"), r.getMultipartContentType("0"));
		assertNotSame(delegate.prepared, r);
	}

	/** What the resolver logged, kept by a log4j2 appender added to its logger for the length of a test. */
	private static final class Capture extends AbstractAppender {
		private final List<LogEvent> events = new ArrayList<>();

		Capture() {
			super("tpf282-capture", null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}
	}

	/** A part that cannot be read is a MultipartException with a fixed text and the cause, logged once at ERROR. */
	@Test
	void aPartThatCannotBeReadIsAMultipartExceptionAndTheRequestIsCleanedUp() throws Exception {
		LoggerContext context = (LoggerContext) LogManager.getContext(false);
		Configuration configuration = context.getConfiguration();
		LoggerConfig loggerConfig = configuration.getLoggerConfig(CompressedUploadResolver.class.getName());
		Capture capture = new Capture();
		capture.start();
		loggerConfig.addAppender(capture, Level.ALL, null);
		context.updateLoggers();
		try {
			for (Exception failure : new Exception[] { new IOException("disk gone"), new ServletException("too large") }) {
				fresh();
				capture.events.clear();
				MockMultipartHttpServletRequest broken = new MockMultipartHttpServletRequest() {
					@Override
					public Part getPart(String name) throws IOException, ServletException {
						if (failure instanceof IOException io) throw io;
						throw (ServletException) failure;
					}
				};
				delegate.prepared = broken;
				MultipartException e = assertThrows(MultipartException.class, this::resolve, failure.toString());
				assertEquals(MultipartException.class, e.getClass(), "not a refusal");
				assertEquals("Could not read a part of the multipart request", e.getMessage());
				assertSame(failure, e.getCause(), "the cause is kept");
				assertEquals(List.of(broken), delegate.cleaned, "the request is cleaned up");
				assertEquals(1, capture.events.size(), "one log line");
				LogEvent line = capture.events.get(0);
				assertEquals(Level.ERROR, line.getLevel());
				assertEquals("Could not read a part of a multipart request", line.getMessage().getFormattedMessage());
				assertSame(failure, line.getThrown(), "with the throwable");
			}
		} finally {
			loggerConfig.removeAppender(capture.getName());
			context.updateLoggers();
			capture.stop();
		}
	}

	/** The two parts are read as JSON in whatever form JSON arrives in: a byte order mark or UTF-16 hides no marker. */
	@Test
	void theOperationsAndTheMapAreReadAsJsonWhateverTheEncoding() {
		String operations = request(List.of(artifact("GZIP")));
		String map = map("0", List.of(path(0)));
		byte[] bom = { (byte) 0xef, (byte) 0xbb, (byte) 0xbf };
		Function<String, byte[]> withBom = text -> {
			byte[] body = text.getBytes(StandardCharsets.UTF_8);
			byte[] all = Arrays.copyOf(bom, bom.length + body.length);
			System.arraycopy(body, 0, all, bom.length, body.length);
			return all;
		};
		Function<String, byte[]> utf16 = text -> text.getBytes(StandardCharsets.UTF_16LE);
		for (Map.Entry<String, Function<String, byte[]>> encoding : Map.of("a UTF-8 byte order mark", withBom,
				"UTF-16", utf16).entrySet()) {
			fresh();
			TrackedFile f = file("0", "f.json", gzip(json(1000, 2855)));
			MockMultipartHttpServletRequest r = new MockMultipartHttpServletRequest();
			r.addPart(new MockPart(CompressedUploadResolver.OPERATIONS_PART, encoding.getValue().apply(operations)));
			r.addPart(new MockPart(CompressedUploadResolver.MAP_PART, encoding.getValue().apply(map)));
			r.addFile(f);
			delegate.prepared = r;
			MultipartHttpServletRequest resolved = accepted(encoding.getKey());
			assertEquals(1000, unpackedSize(resolved, "0"), encoding.getKey() + ": the marker is found");
		}
	}

	@Test
	void aVariableNameInAnyScriptIsTheSameNameInTheMapAndTheOperations() throws Exception {
		TrackedFile f = file("0", "f.json", gzip(json(1000, 2854)));
		Map<String, Object> variables = obj(KEY, obj("version", "1", "artifacts", List.of(artifact("GZIP"))));
		prepare(operations(ADD_ARTIFACT, variables), map("0", List.of("variables." + KEY + ".artifacts.0.file")), f);
		assertEquals(1000, unpackedSize(accepted("a non-ASCII key"), "0"));
		List<String> names = new ArrayList<>();
		accepted("again").getFileNames().forEachRemaining(names::add);
		assertEquals(List.of("0"), names);
	}
}
