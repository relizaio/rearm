/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.Component;
import io.reliza.model.Organization;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.service.ArtifactImportRegistry;
import io.reliza.service.ArtifactService;
import tools.jackson.databind.JsonNode;

/**
 * Shared rig of the TPF-281 server rows (architecture section 4, T-1466 to T-1472): a real Tomcat on a random port, so
 * every request crosses the container's multipart parsing, the security chains, the DispatcherServlet's multipart
 * resolution (where {@link CompressedUploadResolver} sits) and the GraphQL handler. The wire limit is 256KB and the cap
 * on the unpacked size 512KB.
 *
 * <p>The upload stops at a spy on {@link ArtifactService#uploadArtifact} (both overloads), which
 * records the dto it received and what it read from the {@link Resource} (bytes, length, file name), and stores an
 * artifact row of the dto's type so the mutation can finish. The import registry is a spy too: the precondition is
 * waived and a dispatch records the bytes the import would have read. Each test owns its organisation, component and
 * keys.
 */
@TestPropertySource(properties = { "spring.servlet.multipart.max-file-size=256KB",
		"spring.servlet.multipart.max-request-size=256KB", "relizaprops.maxUnpackedUploadSize=512KB" })
abstract class CompressedUploadServerTestBase extends ProgrammaticArtifactDownloadTestBase {

	protected static final String PROGRAMMATIC_GRAPHQL = ProgrammaticGraphQlConfig.PATH;
	protected static final String LEGACY_GRAPHQL = "/graphql";
	protected static final String OCTET_STREAM = "application/octet-stream";
	/** Fresh addresses from 203.0.113.0/24 (documentation range), so no request shares a limiter bucket. */
	private static final AtomicInteger ADDRESSES = new AtomicInteger(1);
	private static final AtomicInteger VERSIONS = new AtomicInteger(1);

	@MockitoSpyBean protected ArtifactService uploads;
	@MockitoSpyBean protected ArtifactImportRegistry importRegistry;

	/** What the spy read at one call of uploadArtifact. */
	protected record Read(ArtifactDto dto, byte[] bytes, long length, String filename) {}

	protected final List<Read> reads = Collections.synchronizedList(new ArrayList<>());
	protected final List<byte[]> importReads = Collections.synchronizedList(new ArrayList<>());

	@BeforeEach
	void uploadStopsAtTheSpy() throws Exception {
		reads.clear();
		importReads.clear();
		doAnswer(inv -> record(inv.getArgument(0), inv.getArgument(1)))
				.when(uploads).uploadArtifact(any(), any(), any(), any(), any());
		doAnswer(inv -> record(inv.getArgument(0), inv.getArgument(1)))
				.when(uploads).uploadArtifact(any(), any(), any(), any(), any(), any());
		doNothing().when(importRegistry).verifyPreconditions(any(), any());
		doAnswer(inv -> {
			importReads.add(inv.getArgument(4));
			return null;
		}).when(importRegistry).dispatchAndRecord(any(), any(), any(), any(), any(), any(), any());
	}

	private UUID record(ArtifactDto dto, Resource file) throws Exception {
		reads.add(new Read(dto, file.getContentAsByteArray(), file.contentLength(), file.getFilename()));
		ArtifactType type = null == dto.getType() ? ArtifactType.BOM : dto.getType();
		return artifactService.createArtifact(ArtifactDto.builder().org(dto.getOrg()).type(type)
				.bomFormat(ArtifactType.BOM == type ? BomFormat.CYCLONEDX : null)
				.displayIdentifier("tpf281-" + UUID.randomUUID())
				.internalBom(ArtifactType.BOM == type ? new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE) : null)
				.build(), WU).getUuid();
	}

	// ---- fixture ---------------------------------------------------------------------------------

	/** An organisation of the test's own, a component with its base branch (as a uuid), and an admin Free Form key of it. */
	protected record Fixture(Organization org, Component component, String branch, Key key) {}

	protected Fixture fixture() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		String branch = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow().getUuid().toString();
		return new Fixture(org, c, branch, freeform(org, orgWide(org, PermissionType.ADMIN)));
	}

	/** A person who administers {@code org}, as the browser chain would resolve the signed-in user. */
	protected UserData admin(Organization org) throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("TPF281 " + tag, "tpf281-" + tag + "@example.com", true, List.of(org.getUuid()),
				"tpf281-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION,
				org.getUuid(), PermissionType.ADMIN, List.of(), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	protected static String nextVersion() {
		return "28.1." + VERSIONS.getAndIncrement();
	}

	/** An artifact input object as the CLI sends it: the file slot null, and the marker when {@code marked}. */
	protected static Map<String, Object> artifactInput(ArtifactType type, String displayIdentifier, boolean marked) {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", type.name());
		a.put("displayIdentifier", displayIdentifier);
		a.put("file", null);
		if (marked) a.put("fileCompression", "GZIP");
		return a;
	}

	protected static Map<String, Object> obj(Object... keyThenValue) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < keyThenValue.length; i += 2) m.put((String) keyThenValue[i], keyThenValue[i + 1]);
		return m;
	}

	// ---- the multipart request -------------------------------------------------------------------

	protected record FilePart(String name, String filename, byte[] bytes) {}

	protected record Multipart(String boundary, byte[] body) {
		String contentType() {
			return "multipart/form-data; boundary=" + boundary;
		}
	}

	/** {@code {"query":..., "variables":...}} and the map, then the file parts in order, as rearm-client-go builds it. */
	protected static Multipart multipart(String query, Map<String, Object> variables, Map<String, List<String>> map,
			FilePart... files) throws Exception {
		Map<String, Object> operations = new LinkedHashMap<>();
		operations.put("query", query);
		operations.put("variables", variables);
		String boundary = "tpf281-" + UUID.randomUUID();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		textPart(out, boundary, CompressedUploadResolver.OPERATIONS_PART, Utils.OM.writeValueAsString(operations));
		textPart(out, boundary, CompressedUploadResolver.MAP_PART, Utils.OM.writeValueAsString(map));
		for (FilePart f : files) {
			out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.name() + "\"; filename=\""
					+ f.filename() + "\"\r\nContent-Type: " + OCTET_STREAM + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
			out.write(f.bytes());
			out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
		}
		out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
		return new Multipart(boundary, out.toByteArray());
	}

	private static void textPart(ByteArrayOutputStream out, String boundary, String name, String value) throws Exception {
		out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
				.getBytes(StandardCharsets.UTF_8));
	}

	/** The multipart POST, from a fresh address, with the given extra headers as name, value pairs. */
	protected HttpResponse<String> send(String path, Multipart m, String... headers) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header("X-Forwarded-For", "203.0.113." + (ADDRESSES.getAndIncrement() % 250 + 1))
				.header(HttpHeaders.CONTENT_TYPE, m.contentType())
				.POST(HttpRequest.BodyPublishers.ofByteArray(m.body()));
		for (int i = 0; i < headers.length; i += 2) b.header(headers[i], headers[i + 1]);
		return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	/** The CSRF handshake of the browser chain: the header name, the token and the cookies to send back. */
	protected record Csrf(String headerName, String token, String cookies) {}

	protected Csrf csrf() throws Exception {
		HttpResponse<String> handshake = http.send(HttpRequest.newBuilder(
				URI.create("http://localhost:" + port + "/api/manual/v1/fetchCsrf"))
				.header("X-Forwarded-For", "203.0.113." + (ADDRESSES.getAndIncrement() % 250 + 1)).GET().build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		assertStatus(200, handshake, "fetchCsrf");
		JsonNode body = Utils.OM.readTree(handshake.body());
		List<String> cookies = new ArrayList<>();
		for (String setCookie : handshake.headers().allValues(HttpHeaders.SET_COOKIE)) {
			cookies.add(setCookie.split(";", 2)[0]);
		}
		return new Csrf(body.get("headerName").asText(), body.get("token").asText(), String.join("; ", cookies));
	}

	/** A GraphQL answer with HTTP 200 and no errors; returns its data. */
	protected static JsonNode assertGraphqlOk(HttpResponse<String> r, String what) {
		assertStatus(200, r, what);
		JsonNode envelope = Utils.OM.readTree(r.body());
		assertTrue(null == envelope.get("errors") || envelope.get("errors").isEmpty(), what + ": " + r.body());
		return envelope.get("data");
	}

	/** Releases and artifacts the organisation has, for the nothing-stored assertions. */
	protected int releasesOf(Organization org) {
		return jdbcTemplate.queryForObject("select count(*) from rearm.releases where record_data->>'org' = ?",
				Integer.class, org.getUuid().toString());
	}

	protected int artifactsOf(Organization org) {
		return jdbcTemplate.queryForObject("select count(*) from rearm.artifacts where record_data->>'org' = ?",
				Integer.class, org.getUuid().toString());
	}

	protected static void assertSameRead(Read raw, Read packed, byte[] original, String filename, String what) {
		assertEquals(original.length, raw.bytes().length, what + ": raw send, length read");
		assertArrayEquals(original, raw.bytes(), what + ": raw send, the original bytes");
		assertArrayEquals(original, packed.bytes(), what + ": compressed send, the original bytes");
		assertEquals(original.length, raw.length(), what + ": raw send, resource length");
		assertEquals(original.length, packed.length(), what + ": compressed send, resource length");
		assertEquals(filename, raw.filename(), what + ": raw send, file name");
		assertEquals(filename, packed.filename(), what + ": compressed send, file name");
		assertEquals(Utils.OM.writeValueAsString(raw.dto()), Utils.OM.writeValueAsString(packed.dto()),
				what + ": the dto is the same");
	}
}
