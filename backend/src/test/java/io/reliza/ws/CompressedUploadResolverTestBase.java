/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartHttpServletRequest;
import org.springframework.mock.web.MockPart;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.MultipartResolver;

import io.reliza.common.Utils;
import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadTestSupport.TrackedFile;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared rig of the TPF-281 resolver unit tests: {@link CompressedUploadResolver} over a stand-in delegate that
 * returns a prepared {@link MockMultipartHttpServletRequest} (the delegate's request) for a raw servlet request (the
 * one the container hands the DispatcherServlet), and records what it was asked to clean up. Parts are
 * {@link TrackedFile}s, so a test can say whether a part was opened.
 */
abstract class CompressedUploadResolverTestBase {

	/** The cap of the unit rows: 64 KB. */
	protected static final long CAP = 64 * 1024;
	protected static final String JSON_TYPE = "application/json";

	/** The stand-in for the container's resolver: hands out the prepared request, records cleanups. */
	protected static final class StubDelegate implements MultipartResolver {
		MockMultipartHttpServletRequest prepared;
		final List<MultipartHttpServletRequest> cleaned = new ArrayList<>();
		int resolved;

		@Override
		public boolean isMultipart(HttpServletRequest request) {
			return true;
		}

		@Override
		public MultipartHttpServletRequest resolveMultipart(HttpServletRequest request) {
			resolved++;
			return prepared;
		}

		@Override
		public void cleanupMultipart(MultipartHttpServletRequest request) {
			cleaned.add(request);
		}
	}

	protected StubDelegate delegate;
	protected CompressedUploadResolver resolver;
	/** The raw request: the attributes (the principal, the outcome) live here. */
	protected MockHttpServletRequest raw;

	@BeforeEach
	void rig() {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		delegate = new StubDelegate();
		resolver = new CompressedUploadResolver(delegate, JsonMapper.builder().build(), CAP);
		raw = new MockHttpServletRequest("POST", "/api/programmatic/graphql");
		raw.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, "a verified key");
	}

	/** A multipart request with the given operations and map JSON (null leaves the part out) and files. */
	protected MockMultipartHttpServletRequest prepare(String operations, String map, TrackedFile... files) {
		MockMultipartHttpServletRequest r = new MockMultipartHttpServletRequest();
		if (null != operations) r.addPart(new MockPart(CompressedUploadResolver.OPERATIONS_PART, operations.getBytes(StandardCharsets.UTF_8)));
		if (null != map) r.addPart(new MockPart(CompressedUploadResolver.MAP_PART, map.getBytes(StandardCharsets.UTF_8)));
		for (TrackedFile f : files) r.addFile(f);
		delegate.prepared = r;
		return r;
	}

	/** {@code {"query": query, "variables": variables}} as JSON. */
	protected static String operations(String query, Object variables) {
		Map<String, Object> ops = new LinkedHashMap<>();
		ops.put("query", query);
		ops.put("variables", variables);
		return Utils.OM.writeValueAsString(ops);
	}

	/** {@code {"0": [paths...]}} style map JSON from name, paths pairs. */
	protected static String map(Object... nameThenPaths) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < nameThenPaths.length; i += 2) m.put((String) nameThenPaths[i], nameThenPaths[i + 1]);
		return Utils.OM.writeValueAsString(m);
	}

	/** An artifact input object as a client sends it: the file slot null, and the marker when given. */
	protected static Map<String, Object> artifact(String marker) {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", "BOM");
		a.put("displayIdentifier", "tpf281-" + System.nanoTime());
		a.put("file", null);
		if (null != marker) a.put("fileCompression", marker);
		return a;
	}

	protected static Map<String, Object> obj(Object... keyThenValue) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < keyThenValue.length; i += 2) m.put((String) keyThenValue[i], keyThenValue[i + 1]);
		return m;
	}

	protected static TrackedFile file(String part, String filename, byte[] content) {
		return new TrackedFile(part, filename, JSON_TYPE, content);
	}

	protected MultipartHttpServletRequest resolve() {
		return resolver.resolveMultipart(raw);
	}

	/** The request is returned as the delegate made it. */
	protected void assertUntouched(String what) {
		MockMultipartHttpServletRequest prepared = delegate.prepared;
		assertSame(prepared, resolve(), what + ": the delegate's request itself");
	}

	protected Refusal refusalOf(String what) {
		MultipartException e = assertThrows(MultipartException.class, this::resolve, what);
		assertEquals(CompressedUploadException.class, e.getClass(), what + ": " + e);
		return ((CompressedUploadException) e).refusal();
	}

	protected void assertRefused(Refusal expected, String what) {
		assertEquals(expected, refusalOf(what), what);
		assertEquals(List.of(delegate.prepared), delegate.cleaned, what + ": the parts are deleted");
	}

	protected static void assertNotOpened(String what, TrackedFile... files) {
		for (TrackedFile f : files) assertEquals(0, f.opened(), what + ": part " + f.getName() + " was opened");
	}
}
