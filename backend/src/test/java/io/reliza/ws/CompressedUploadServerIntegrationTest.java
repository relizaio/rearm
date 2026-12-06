/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.gzipOfZeros;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static io.reliza.ws.CompressedUploadTestSupport.random;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.DispatcherServlet;

import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.TypeName;
import graphql.parser.ParserOptions;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.reliza.common.Utils;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.ws.CompressedUploadException.Refusal;
import tools.jackson.databind.JsonNode;

/**
 * TPF-281 architecture section 4, rows T-1467 to T-1472 and T-1470 (a), on a real Tomcat: the refusal answers and that
 * nothing is stored (D14), PFA-3's answer first for the wire size, the caller rule on /graphql (D6), a bomb over HTTP,
 * a gzip file uploaded on purpose, the bean and the public schema (Threat 8), and what a server answers for an input
 * key its schema does not have (the library's resend rule, D9).
 */
class CompressedUploadServerIntegrationTest extends CompressedUploadServerTestBase {

	private static final String ADD_RELEASE = "mutation ($releaseInputProg: ReleaseInputProg!) "
			+ "{ addReleaseProgrammatic(release: $releaseInputProg) { uuid } }";
	private static final String ADD_ARTIFACT = "mutation ($artifactInput: AddArtifactInput) "
			+ "{ addArtifactProgrammatic(artifactInput: $artifactInput) { uuid } }";
	private static final int KB = 1024;

	@Autowired private ApplicationContext applicationContext;

	/** addReleaseProgrammatic with one artifact per given marker, part i bound to artifact i. */
	private static Multipart addRelease(Fixture f, boolean[] marked, FilePart... parts) throws Exception {
		List<Map<String, Object>> artifacts = new ArrayList<>();
		Map<String, List<String>> map = new LinkedHashMap<>();
		for (int i = 0; i < marked.length; i++) {
			artifacts.add(artifactInput(ArtifactType.BOM, "tpf281-" + UUID.randomUUID(), marked[i]));
			if (i < parts.length) map.put(parts[i].name(), List.of("variables.releaseInputProg.artifacts." + i + ".file"));
		}
		Map<String, Object> release = obj("component", f.component().getUuid().toString(), "branch", f.branch(),
				"version", nextVersion(), "artifacts", artifacts);
		return multipart(ADD_RELEASE, obj("releaseInputProg", release), map, parts);
	}

	private static Multipart addRelease(Fixture f, boolean marked, byte[] part) throws Exception {
		return addRelease(f, new boolean[] { marked }, new FilePart("0", "bom.json", part));
	}

	private static void assertRefusal(Refusal refusal, HttpResponse<String> r, String what) {
		assertStatus(refusal.status().value(), r, what);
		assertEquals(refusal.body(), r.body(), what + ": the constant body");
		assertEquals("application/json", header(r, HttpHeaders.CONTENT_TYPE), what);
		assertEquals("no-store", header(r, HttpHeaders.CACHE_CONTROL), what);
		assertNull(header(r, HttpHeaders.SET_COOKIE), what + ": no session cookie");
		if (Refusal.CALLER_NOT_VERIFIED == refusal) {
			assertEquals(ProgrammaticAuthenticationFilter.NO_CREDENTIAL_CHALLENGE, header(r, HttpHeaders.WWW_AUTHENTICATE),
					what + ": the challenge");
		} else {
			assertNull(header(r, HttpHeaders.WWW_AUTHENTICATE), what + ": no challenge");
		}
	}

	private static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] p : parts) out.writeBytes(p);
		return out.toByteArray();
	}

	/** T-1467: the refusal answers on the programmatic path, as a bearer and as Basic; nothing is stored. */
	@Test
	void refusedCompressedUploadsGetTheConstantAnswersAndStoreNothing() throws Exception {
		Fixture f = fixture();
		String bearer = bearer(exchanged(f.key()));
		String basic = basic(f.key());
		int releases = releasesOf(f.org());
		int artifacts = artifactsOf(f.org());
		byte[] doc = json(300 * KB, 1467);
		for (Map.Entry<String, String> c : List.of(Map.entry("bearer", bearer), Map.entry("basic", basic))) {
			String as = c.getKey();
			String credential = c.getValue();
			assertRefusal(Refusal.UNPACKED_SIZE_LIMIT, send(PROGRAMMATIC_GRAPHQL, addRelease(f, true, gzip(json(600 * KB, 1))),
					HttpHeaders.AUTHORIZATION, credential), as + ": one marked file of 600 KB unpacked");
			assertRefusal(Refusal.UNPACKED_SIZE_LIMIT, send(PROGRAMMATIC_GRAPHQL, addRelease(f, new boolean[] { true, true },
					new FilePart("0", "a.json", gzip(doc)), new FilePart("1", "b.json", gzip(json(300 * KB, 2)))),
					HttpHeaders.AUTHORIZATION, credential), as + ": two marked files of 300 KB");
			assertRefusal(Refusal.INVALID_GZIP, send(PROGRAMMATIC_GRAPHQL, addRelease(f, true, json(10 * KB, 3)),
					HttpHeaders.AUTHORIZATION, credential), as + ": a marked part of plain JSON");
			assertRefusal(Refusal.INVALID_GZIP, send(PROGRAMMATIC_GRAPHQL,
					addRelease(f, true, concat(gzip(json(10 * KB, 4)), new byte[] { 0 })),
					HttpHeaders.AUTHORIZATION, credential), as + ": a valid member and one byte");
			assertRefusal(Refusal.INVALID_GZIP, send(PROGRAMMATIC_GRAPHQL,
					addRelease(f, true, concat(gzip(json(10 * KB, 5)), gzip(json(10 * KB, 6)))),
					HttpHeaders.AUTHORIZATION, credential), as + ": two members");
			assertRefusal(Refusal.MISPLACED_MARKER, send(PROGRAMMATIC_GRAPHQL, addRelease(f, new boolean[] { true }),
					HttpHeaders.AUTHORIZATION, credential), as + ": a marked object with no bound part");

			HttpResponse<String> rawOverTheWire = send(PROGRAMMATIC_GRAPHQL, addRelease(f, false, doc),
					HttpHeaders.AUTHORIZATION, credential);
			assertStatus(413, rawOverTheWire, as + ": a raw request of 300 KB");
			assertEquals(UploadLimitExceededHandler.BODY, rawOverTheWire.body(), as + ": PFA-3's body, raw");
			HttpResponse<String> markedOverTheWire = send(PROGRAMMATIC_GRAPHQL, addRelease(f, true, gzip(random(300 * KB, 7))),
					HttpHeaders.AUTHORIZATION, credential);
			assertStatus(413, markedOverTheWire, as + ": a marked request whose body is 300 KB");
			assertEquals(UploadLimitExceededHandler.BODY, markedOverTheWire.body(), as + ": PFA-3's body, marked");
		}
		assertEquals(List.of(), reads, "the upload was never called");
		assertEquals(releases, releasesOf(f.org()), "no new release");
		assertEquals(artifacts, artifactsOf(f.org()), "no new artifact");
	}

	/** T-1468: an anonymous caller cannot make the server inflate; unmarked anonymous requests are as before. */
	@Test
	void anAnonymousCallerCannotHaveTheServerUnpack() throws Exception {
		Fixture f = fixture();
		byte[] doc = json(20 * KB, 1468);
		Csrf csrf = csrf();
		HttpResponse<String> marked = send(LEGACY_GRAPHQL, addRelease(f, true, gzip(doc)), csrf.headerName(), csrf.token(),
				HttpHeaders.COOKIE, csrf.cookies());
		assertRefusal(Refusal.CALLER_NOT_VERIFIED, marked, "anonymous /graphql, marked");

		Csrf again = csrf();
		HttpResponse<String> unmarked = send(LEGACY_GRAPHQL, addRelease(f, false, doc), again.headerName(), again.token(),
				HttpHeaders.COOKIE, again.cookies());
		assertFalse(Utils.OM.readTree(unmarked.body()).has("code"), "anonymous /graphql, unmarked: not the advice's answer: "
				+ unmarked.body());
		assertNotNull(Utils.OM.readTree(unmarked.body()).get("errors"), "the resolvers' own refusal: " + unmarked.body());

		HttpResponse<String> programmatic = send(PROGRAMMATIC_GRAPHQL, addRelease(f, true, gzip(doc)));
		assertStatus(401, programmatic, "programmatic, no Authorization");
		assertEquals(ProgrammaticAuthenticationFilter.NO_CREDENTIAL_CHALLENGE, header(programmatic, HttpHeaders.WWW_AUTHENTICATE),
				"programmatic, no Authorization: the filter's challenge");
		assertFalse(programmatic.body().contains(Refusal.CALLER_NOT_VERIFIED.name()), "the filter answered, not the advice");
		assertEquals(List.of(), reads, "the upload was never called");
	}

	/** T-1469: a bomb over HTTP is a 413, and the next ordinary compressed upload of the same key succeeds. */
	@Test
	void aBombIsRefusedAndTheServerServesTheNextUpload() throws Exception {
		Fixture f = fixture();
		String bearer = bearer(exchanged(f.key()));
		byte[] bomb = gzipOfZeros(200L * KB * KB);
		assertTrue(bomb.length < 256 * KB, "the bomb fits the wire limit: " + bomb.length);
		assertRefusal(Refusal.UNPACKED_SIZE_LIMIT, send(PROGRAMMATIC_GRAPHQL, addRelease(f, true, bomb),
				HttpHeaders.AUTHORIZATION, bearer), "200 MB of zeros");

		byte[] doc = json(150 * KB, 1469);
		assertGraphqlOk(send(PROGRAMMATIC_GRAPHQL, addRelease(f, true, gzip(doc)), HttpHeaders.AUTHORIZATION, bearer),
				"the next upload");
		assertEquals(1, reads.size(), "one upload read");
		assertArrayEquals(doc, reads.get(0).bytes(), "the original bytes");
		assertEquals("bom.json", reads.get(0).filename(), "the original file name");
	}

	/** T-1470 (a): a gzip file uploaded as itself, without a marker, is stored as sent. */
	@Test
	void aGzipFileSentWithoutTheMarkerIsNotTouched() throws Exception {
		Fixture f = fixture();
		byte[] packed = gzip(json(30 * KB, 1470));
		assertGraphqlOk(send(PROGRAMMATIC_GRAPHQL, addRelease(f, new boolean[] { false },
				new FilePart("0", "bom.json.gz", packed)), HttpHeaders.AUTHORIZATION, basic(f.key())), "bom.json.gz, raw");
		assertEquals(1, reads.size());
		assertArrayEquals(packed, reads.get(0).bytes(), "the gzip bytes as sent");
		assertEquals("bom.json.gz", reads.get(0).filename());
	}

	/** T-1471: the resolver bean is the DispatcherServlet's, and the public schema advertises exactly the field and enum. */
	@Test
	void theSchemaHasTheFieldAndTheServerHasTheResolver() throws Exception {
		HttpResponse<String> schema = http.send(HttpRequest.newBuilder(
				URI.create("http://localhost:" + port + ProgrammaticSchemaController.PATH)).GET().build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		assertStatus(200, schema, "the public schema");

		assertInstanceOf(CompressedUploadResolver.class, applicationContext.getBean(DispatcherServlet.MULTIPART_RESOLVER_BEAN_NAME),
				"the multipartResolver bean");
		DispatcherServlet dispatcher = applicationContext.getBean(DispatcherServlet.class);
		assertSame(applicationContext.getBean(DispatcherServlet.MULTIPART_RESOLVER_BEAN_NAME), dispatcher.getMultipartResolver(),
				"the resolver the DispatcherServlet uses");

		TypeDefinitionRegistry registry = new SchemaParser().parse(new StringReader(schema.body()), ParserOptions.newParserOptions()
				.maxTokens(1_000_000).maxWhitespaceTokens(Integer.MAX_VALUE).maxCharacters(Integer.MAX_VALUE).build());
		InputObjectTypeDefinition artifactInput = registry.getType("ArtifactInput", InputObjectTypeDefinition.class).orElseThrow();
		InputValueDefinition field = artifactInput.getInputValueDefinitions().stream()
				.filter(v -> "fileCompression".equals(v.getName())).findFirst().orElseThrow();
		assertEquals("UploadCompression", assertInstanceOf(TypeName.class, field.getType()).getName(), "the field's type");
		EnumTypeDefinition uploadCompression = registry.getType("UploadCompression", EnumTypeDefinition.class).orElseThrow();
		assertEquals(List.of("NONE", "GZIP"), uploadCompression.getEnumValueDefinitions().stream()
				.map(EnumValueDefinition::getName).toList(), "exactly NONE and GZIP");
	}

	/** T-1472: an input key the schema does not have is a ValidationError naming it, and nothing executes. */
	@Test
	void anUnknownInputKeyIsAValidationErrorThatNamesIt() throws Exception {
		Fixture f = fixture();
		String bearer = bearer(exchanged(f.key()));
		for (Object value : new Object[] { "GZIP", null }) {
			Map<String, Object> artifact = artifactInput(ArtifactType.BOM, "tpf281-" + UUID.randomUUID(), false);
			artifact.put("tpf281NoSuchField", value);
			Map<String, Object> input = obj("release", UUID.randomUUID().toString(), "releaseArtifacts", List.of(artifact));
			HttpResponse<String> r = send(PROGRAMMATIC_GRAPHQL, multipart(ADD_ARTIFACT, obj("artifactInput", input),
					Map.of("0", List.of("variables.artifactInput.releaseArtifacts.0.file")),
					new FilePart("0", "bom.json", json(5 * KB, 1472))), HttpHeaders.AUTHORIZATION, bearer);
			String what = "tpf281NoSuchField = " + value;
			assertStatus(200, r, what);
			JsonNode envelope = Utils.OM.readTree(r.body());
			assertTrue(null == envelope.get("data") || envelope.get("data").isNull(), what + ": no data " + r.body());
			JsonNode errors = envelope.get("errors");
			assertTrue(null != errors && !errors.isEmpty(), what + ": errors " + r.body());
			for (JsonNode e : errors) {
				assertEquals("ValidationError", e.get("extensions").get("classification").asText(), what + ": " + e);
				assertTrue(e.get("message").asText().contains("tpf281NoSuchField"), what + ": " + e);
			}
		}
		assertEquals(List.of(), reads, "the upload was never called");
	}
}
