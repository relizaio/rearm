/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.multipart.support.AbstractMultipartHttpServletRequest;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.DispatcherServlet;

import io.reliza.common.CommonVariables;
import io.reliza.common.UploadCompression;
import io.reliza.ws.CompressedUploadException.Refusal;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import name.nkonev.multipart.spring.graphql.server.support.MultipartVariableMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one unpack step in front of every reader of an uploaded file (task TPF-281, decisions D2, D4, D6, D12): the
 * application's {@code multipartResolver}, so the DispatcherServlet runs it for both multipart GraphQL routes
 * ({@code /api/programmatic/graphql} and {@code /graphql}) before a handler exists. It delegates the parsing to a
 * {@link StandardServletMultipartResolver} configured from {@link MultipartProperties} exactly as Boot configures its
 * own (the container's size limits are untouched, so PFA-3's 413 still comes first for the wire size).
 *
 * <p>For a request that has both an {@code operations} and a {@code map} part (the GraphQL multipart request), it
 * decodes the two as the library handler does and looks for the marker {@code fileCompression: GZIP}. A request that
 * does not use it is returned as the delegate made it: every request of every client that exists today. A request
 * that uses it is checked in this order: the caller (D6), the placement (D4), then each marked part is verified as one
 * complete gzip member and measured against the cap on the unpacked size of the request's files (D12, D13). An accepted
 * request is returned wrapped: the file accessors give an {@link UnpackedUpload} for a marked part and the delegate's
 * own object for every other file. A refused one is answered by {@link CompressedUploadRefusalHandler}; its parts are
 * deleted first.
 *
 * <p>The outcome is kept in a request attribute and reused when the request is resolved again (the ASYNC dispatch
 * after the handler's {@code ServerResponse.async}): no part is verified twice and a request is never answered two ways.
 * An ERROR dispatch that finds no outcome is returned as the delegate made it.
 *
 * <p>{@code getPart} and {@code getParts} of the wrapper are the delegate's: they still return the PACKED bytes of a
 * marked part. The GraphQL handler reads only {@code operations} and {@code map} through them; any future reader of an
 * uploaded file must use the file accessors ({@code getFile}, {@code getFileMap}, ...).
 */
@Component(DispatcherServlet.MULTIPART_RESOLVER_BEAN_NAME)
public class CompressedUploadResolver implements MultipartResolver {

	private static final Logger log = LoggerFactory.getLogger(CompressedUploadResolver.class);

	/** The part names of the GraphQL multipart request specification, and the keys the handler reads. */
	static final String OPERATIONS_PART = "operations";
	static final String MAP_PART = "map";
	static final String QUERY_KEY = "query";
	static final String VARIABLES_KEY = "variables";
	/** The request attribute that keeps the outcome across dispatches. */
	static final String OUTCOME_ATTRIBUTE = CompressedUploadResolver.class.getName() + ".OUTCOME";

	private static final ResolvableType OPERATIONS_TYPE = ResolvableType.forClassWithGenerics(Map.class, String.class,
			Object.class);
	private static final ResolvableType MAP_TYPE = ResolvableType.forClassWithGenerics(Map.class,
			ResolvableType.forClass(String.class), ResolvableType.forClassWithGenerics(List.class, String.class));

	/** What was decided for one request: a refusal, or the unpacked sizes of its marked parts (none: untouched). */
	private record Outcome(Refusal refusal, Map<String, Long> unpackedSizes) {
		static final Outcome UNTOUCHED = new Outcome(null, Map.of());

		static Outcome refused(Refusal refusal) {
			return new Outcome(refusal, Map.of());
		}
	}

	/** One binding of one file part, placed into the variables by the library's own mapper. */
	private record Binding(String part) {}

	private final MultipartResolver delegate;
	private final JacksonJsonHttpMessageConverter converter;
	private final long maxUnpackedBytes;

	@Autowired
	public CompressedUploadResolver(MultipartProperties multipartProperties, JsonMapper jsonMapper,
			@Value("${relizaprops.maxUnpackedUploadSize}") String maxUnpackedUploadSize) {
		this(standardResolver(multipartProperties), jsonMapper, DataSize.parse(maxUnpackedUploadSize).toBytes());
	}

	CompressedUploadResolver(MultipartResolver delegate, JsonMapper jsonMapper, long maxUnpackedBytes) {
		this.delegate = delegate;
		this.converter = new JacksonJsonHttpMessageConverter(jsonMapper);
		this.maxUnpackedBytes = maxUnpackedBytes;
	}

	/** Boot's own resolver, configured as {@code MultipartAutoConfiguration} configures it. */
	private static StandardServletMultipartResolver standardResolver(MultipartProperties properties) {
		StandardServletMultipartResolver resolver = new StandardServletMultipartResolver();
		resolver.setResolveLazily(properties.isResolveLazily());
		resolver.setStrictServletCompliance(properties.isStrictServletCompliance());
		return resolver;
	}

	/** The cap on the unpacked size of the files of one request that uses the marker, in bytes. */
	long maxUnpackedBytes() {
		return maxUnpackedBytes;
	}

	@Override
	public boolean isMultipart(HttpServletRequest request) {
		return delegate.isMultipart(request);
	}

	@Override
	public MultipartHttpServletRequest resolveMultipart(HttpServletRequest request) throws MultipartException {
		MultipartHttpServletRequest resolved = delegate.resolveMultipart(request);
		Outcome outcome = request.getAttribute(OUTCOME_ATTRIBUTE) instanceof Outcome cached ? cached : null;
		// An ERROR dispatch with nothing decided (a filter or the container failed the request first) renders an error
		// page: nothing there reads an uploaded file, so no part is decoded or unpacked for it.
		if (null == outcome && DispatcherType.ERROR == request.getDispatcherType()) return resolved;
		if (null == outcome) {
			try {
				outcome = decide(request, resolved);
			} catch (IOException | ServletException e) {
				log.error("Could not read a part of a multipart request", e);
				delegate.cleanupMultipart(resolved);
				throw new MultipartException("Could not read a part of the multipart request", e);
			}
			request.setAttribute(OUTCOME_ATTRIBUTE, outcome);
		}
		if (null != outcome.refusal()) {
			delegate.cleanupMultipart(resolved);
			throw new CompressedUploadException(outcome.refusal());
		}
		if (outcome.unpackedSizes().isEmpty()) return resolved;
		return new UnpackedMultipartRequest(resolved, outcome.unpackedSizes());
	}

	@Override
	public void cleanupMultipart(MultipartHttpServletRequest request) {
		delegate.cleanupMultipart(request instanceof UnpackedMultipartRequest unpacked ? unpacked.resolved() : request);
	}

	// ---- the decision ----------------------------------------------------------------------------

	private Outcome decide(HttpServletRequest request, MultipartHttpServletRequest resolved)
			throws IOException, ServletException {
		Map<String, Object> operations = decodePart(resolved, OPERATIONS_PART, OPERATIONS_TYPE);
		Map<String, List<String>> map = decodePart(resolved, MAP_PART, MAP_TYPE);
		if (null == operations || null == map) return Outcome.UNTOUCHED;
		Object variables = operations.get(VARIABLES_KEY);
		boolean queryNamesMarker = operations.get(QUERY_KEY) instanceof String query
				&& query.contains(CommonVariables.FILE_COMPRESSION_FIELD);
		if (!queryNamesMarker && !containsMarker(variables)) return Outcome.UNTOUCHED;

		if (!callerVerified(request)) return Outcome.refused(Refusal.CALLER_NOT_VERIFIED);
		// The query text: an inline object or a variable of the marker's type would hide the marker from the walk.
		if (queryNamesMarker || !(variables instanceof Map)) return Outcome.refused(Refusal.MISPLACED_MARKER);
		@SuppressWarnings("unchecked")
		Map<String, Object> boundVariables = (Map<String, Object>) variables;
		Map<String, MultipartFile> files = resolved.getFileMap();
		Set<String> marked = markedParts(boundVariables, map, files);
		if (null == marked) return Outcome.refused(Refusal.MISPLACED_MARKER);

		// The cap: every file part the map names and the request holds, raw at its size, marked at its unpacked size.
		long remaining = maxUnpackedBytes;
		for (String name : map.keySet()) {
			MultipartFile file = files.get(name);
			if (null != file && !marked.contains(name)) remaining -= file.getSize();
		}
		if (remaining < 0) return Outcome.refused(Refusal.UNPACKED_SIZE_LIMIT);
		Map<String, Long> sizes = new TreeMap<>();
		for (String name : new TreeSet<>(marked)) {
			long unpacked;
			try (InputStream packed = files.get(name).getInputStream()) {
				unpacked = StrictGzipReader.verify(packed, remaining);
			} catch (StrictGzipReader.Violation v) {
				return Outcome.refused(v.refusal());
			}
			remaining -= unpacked;
			sizes.put(name, unpacked);
		}
		return new Outcome(null, sizes);
	}

	/**
	 * The parts to unpack: each existing part with exactly one binding, whose holding object says
	 * {@code fileCompression: GZIP} under the key {@code file}. Null when the placement is refused: a marked object
	 * whose {@code file} no existing part is bound to, a part with a compressed binding and any other binding, or a map
	 * the library's mapper cannot place (the handler would fail on it too).
	 *
	 * <p>The bindings are placed into this resolver's own decoded copy of the variables with the library's own
	 * {@link MultipartVariableMapper}, the call the handler makes, so the path rules cannot differ; a map entry whose
	 * part is missing is skipped, as the handler skips it.
	 */
	private static Set<String> markedParts(Map<String, Object> variables, Map<String, List<String>> map,
			Map<String, MultipartFile> files) {
		for (Map.Entry<String, List<String>> entry : map.entrySet()) {
			if (null == files.get(entry.getKey()) || null == entry.getValue()) continue;
			for (String path : entry.getValue()) {
				try {
					MultipartVariableMapper.mapVariable(path, variables, new Binding(entry.getKey()));
				} catch (RuntimeException e) {
					// the path names nothing the handler could place a file at; nothing of it is logged
					return null;
				}
			}
		}
		BindingCount count = new BindingCount();
		count.walk(variables);
		if (count.orphanMarker) return null;
		Set<String> marked = new TreeSet<>();
		for (String part : count.compressed.keySet()) {
			if (1 != count.bindings.getOrDefault(part, 0)) return null;
			marked.add(part);
		}
		return marked;
	}

	/** Counts, per part, where the mapper placed it and how many of those places are compressed bindings. */
	private static final class BindingCount {
		private final Map<String, Integer> bindings = new HashMap<>();
		private final Map<String, Integer> compressed = new HashMap<>();
		private boolean orphanMarker;

		void walk(Object node) {
			if (node instanceof Map<?, ?> object) {
				if (isMarked(object)) {
					if (object.get(CommonVariables.ARTIFACT_FILE_FIELD) instanceof Binding b) {
						compressed.merge(b.part(), 1, Integer::sum);
					} else {
						orphanMarker = true;
					}
				}
				object.values().forEach(this::visit);
			} else if (node instanceof List<?> list) {
				list.forEach(this::visit);
			}
		}

		private void visit(Object value) {
			if (value instanceof Binding b) {
				bindings.merge(b.part(), 1, Integer::sum);
			} else {
				walk(value);
			}
		}
	}

	private static boolean isMarked(Map<?, ?> object) {
		return UploadCompression.GZIP == UploadCompression.parse(object.get(CommonVariables.FILE_COMPRESSION_FIELD));
	}

	/** True when any object anywhere in the decoded variables says {@code fileCompression: GZIP}. */
	private static boolean containsMarker(Object node) {
		if (node instanceof Map<?, ?> object) {
			if (isMarked(object)) return true;
			for (Object value : object.values()) {
				if (containsMarker(value)) return true;
			}
		} else if (node instanceof List<?> list) {
			for (Object value : list) {
				if (containsMarker(value)) return true;
			}
		}
		return false;
	}

	/**
	 * A verified caller (D6): a filter admitted a credential (the programmatic principal attribute, set by the
	 * programmatic filter and by the legacy Basic filter of /graphql), or the security context holds an authenticated,
	 * non-anonymous authentication (the browser's token).
	 */
	private static boolean callerVerified(HttpServletRequest request) {
		if (null != request.getAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE)) return true;
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		return null != authentication && authentication.isAuthenticated()
				&& !(authentication instanceof AnonymousAuthenticationToken);
	}

	/** The part decoded as the library handler decodes it; null when it is absent or does not decode. */
	private <T> T decodePart(MultipartHttpServletRequest request, String name, ResolvableType type)
			throws IOException, ServletException {
		Part part = request.getPart(name);
		if (null == part) return null;
		try {
			@SuppressWarnings("unchecked")
			T decoded = (T) converter.read(type, new JsonPart(part), null);
			return decoded;
		} catch (HttpMessageNotReadableException | IOException e) {
			return null;
		}
	}

	/** A part read as {@code application/json}, as the library handler reads {@code operations} and {@code map}. */
	private record JsonPart(Part part) implements HttpInputMessage {
		@Override
		public InputStream getBody() throws IOException {
			return part.getInputStream();
		}

		@Override
		public HttpHeaders getHeaders() {
			HttpHeaders headers = new HttpHeaders();
			headers.setContentType(MediaType.APPLICATION_JSON);
			return headers;
		}
	}

	// ---- the accepted request --------------------------------------------------------------------

	/**
	 * The delegate's request with its marked parts' files replaced by {@link UnpackedUpload} views; everything else,
	 * {@code getPart} and {@code getParts} included, passes to the delegate's request.
	 */
	static final class UnpackedMultipartRequest extends AbstractMultipartHttpServletRequest {

		private final MultipartHttpServletRequest resolved;

		UnpackedMultipartRequest(MultipartHttpServletRequest resolved, Map<String, Long> unpackedSizes) {
			super(resolved);
			this.resolved = resolved;
			MultiValueMap<String, MultipartFile> files = new LinkedMultiValueMap<>();
			resolved.getMultiFileMap().forEach((name, parts) -> {
				List<MultipartFile> copy = new ArrayList<>(parts);
				Long size = unpackedSizes.get(name);
				// the file of a part name is the first one, as getFileMap() gives it to the handler
				if (null != size && !copy.isEmpty()) copy.set(0, new UnpackedUpload(copy.get(0), size));
				files.put(name, copy);
			});
			setMultipartFiles(files);
		}

		MultipartHttpServletRequest resolved() {
			return resolved;
		}

		@Override
		public String getMultipartContentType(String paramOrFileName) {
			return resolved.getMultipartContentType(paramOrFileName);
		}

		@Override
		public HttpHeaders getMultipartHeaders(String paramOrFileName) {
			return resolved.getMultipartHeaders(paramOrFileName);
		}
	}
}
