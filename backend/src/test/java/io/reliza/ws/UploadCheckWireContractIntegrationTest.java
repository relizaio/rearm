/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.ApiKeyData;
import io.reliza.model.ApiKeyData.ApiKeyStatus;
import io.reliza.model.Organization;
import io.reliza.model.UserPermission.PermissionType;

/**
 * TPF-287, mutation round 1: the upload key check on a real Tomcat, asked as the UI nginx asks it, with the path, the
 * header names and every text written as a literal. The answers for every kind of bad credential are compared with each
 * other and with the GraphQL upload path's, so the check cannot say yes where the upload path says no, and a refusal
 * does not tell an unknown key from a disabled or expired one.
 */
class UploadCheckWireContractIntegrationTest extends ProgrammaticArtifactDownloadTestBase {

	private static final String CHECK = "/api/programmatic/upload/check";
	private static final String GRAPHQL = "/api/programmatic/graphql";
	private static final String SMALL_GRAPHQL = "{\"query\":\"{ __typename }\"}";
	private static final String NO_CREDENTIAL_TEXT = "{\"error\":\"invalid_request\",\"error_description\":\"authentication required: "
			+ "a bearer access token from /api/programmatic/token, or the API key as HTTP Basic\"}";
	private static final String INVALID_CREDENTIAL_TEXT = "{\"error\":\"invalid_token\",\"error_description\":\"The access token is invalid, "
			+ "expired or revoked\"}";
	private static final String LIMITED_TEXT = "{\"error\":\"Rate limit exceeded\"}";
	private static final String ADDRESS_PREFIX = "2001:db8:" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x1000, 0xFFFF)) + ":1::";
	private static final AtomicInteger ADDRESSES = new AtomicInteger(1);

	@Autowired private RateLimitingFilter rateLimitingFilter;

	private static String freshAddress() {
		return ADDRESS_PREFIX + Integer.toHexString(ADDRESSES.getAndIncrement());
	}

	/** One request with a fresh address and one {@code Authorization} header per value (none when empty); a body only for a POST. */
	private HttpResponse<String> send(String method, String path, List<String> authorizations, String address) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("X-Forwarded-For", address);
		for (String a : authorizations) {
			b.header("Authorization", a);
		}
		if ("POST".equals(method)) {
			b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(SMALL_GRAPHQL));
		} else {
			b.method(method, HttpRequest.BodyPublishers.noBody());
		}
		return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	private HttpResponse<String> check(String authorization) throws Exception {
		return send("GET", CHECK, null == authorization ? List.of() : List.of(authorization), freshAddress());
	}

	private HttpResponse<String> upload(String authorization) throws Exception {
		return send("POST", GRAPHQL, null == authorization ? List.of() : List.of(authorization), freshAddress());
	}

	private Key freshKey() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		return freeform(org, orgWide(org, PermissionType.READ_ONLY));
	}

	private int slotOf(Key k) {
		var row = apiKeyService.getApiKey(k.row().getUuid()).orElseThrow();
		return ApiKeyData.dataFromRecord(row).effectiveSecrets(row.getApiKey()).get(0).getSlot();
	}

	private static List<String> values(HttpResponse<String> r, String name) {
		return r.headers().allValues(name);
	}

	/** A 204 as nginx reads it, by literal names. */
	private static void assertAdmitted(HttpResponse<String> r, String what) {
		assertEquals(204, r.statusCode(), what + ": " + r.body() + r.headers().map());
		assertEquals("", r.body(), what);
		assertEquals(List.of("1"), values(r, "X-Rearm-Upload-Check"), what);
		assertEquals(List.of(), values(r, "X-Rearm-Refusal-Status"), what);
		assertEquals(List.of(), values(r, "X-Rearm-Refusal-Body"), what);
	}

	/** What a refused check says about the credential: status, challenge, cache rule, body and the two refusal headers. */
	private static Map<String, Object> refusalOf(HttpResponse<String> r) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("status", r.statusCode());
		m.put("challenge", values(r, "WWW-Authenticate"));
		m.put("cache", values(r, "Cache-Control"));
		m.put("body", r.body());
		m.put("marker", values(r, "X-Rearm-Upload-Check"));
		m.put("refusalStatus", values(r, "X-Rearm-Refusal-Status"));
		m.put("refusalBody", values(r, "X-Rearm-Refusal-Body"));
		return m;
	}

	/** The exact answers of the contract: a valid key 204, no credential and a wrong one the two fixed 401 texts. */
	@Test
	void theCheckAnswersAsTheContractSaysByLiteralPathAndHeaders() throws Exception {
		assertAdmitted(check(basic(freshKey())), "a valid key");

		HttpResponse<String> none = check(null);
		assertEquals(401, none.statusCode());
		assertEquals(NO_CREDENTIAL_TEXT, none.body());
		assertEquals(List.of("1"), values(none, "X-Rearm-Upload-Check"));
		assertEquals(List.of("401"), values(none, "X-Rearm-Refusal-Status"));
		assertEquals(List.of(NO_CREDENTIAL_TEXT), values(none, "X-Rearm-Refusal-Body"));
		assertEquals(List.of("Bearer realm=\"rearm\""), values(none, "WWW-Authenticate"));

		HttpResponse<String> wrong = check(bearer("garbage"));
		assertEquals(401, wrong.statusCode());
		assertEquals(INVALID_CREDENTIAL_TEXT, wrong.body());
		assertEquals(List.of("1"), values(wrong, "X-Rearm-Upload-Check"));
		assertEquals(List.of("401"), values(wrong, "X-Rearm-Refusal-Status"));
		assertEquals(List.of(INVALID_CREDENTIAL_TEXT), values(wrong, "X-Rearm-Refusal-Body"));
		assertEquals(List.of("Bearer realm=\"rearm\", error=\"invalid_token\", error_description=\"The access token is invalid, expired or revoked\""),
				values(wrong, "WWW-Authenticate"));
	}

	/** The 101st check from one address: the limiter's text handed over as a 401 with the 429 and the text in the literal headers. */
	@Test
	void theLimitedCheckIsAnswered401WithTheLiteralHeaders() throws Exception {
		rateLimitingFilter.clock.pause();
		try {
			String address = freshAddress();
			for (int i = 1; i <= 100; i++) {
				HttpResponse<String> r = send("GET", CHECK, List.of(), address);
				assertEquals(401, r.statusCode(), "check " + i);
				assertEquals(List.of("401"), values(r, "X-Rearm-Refusal-Status"), "check " + i);
			}
			HttpResponse<String> limited = send("GET", CHECK, List.of(), address);
			assertEquals(401, limited.statusCode());
			assertEquals(LIMITED_TEXT, limited.body());
			assertEquals(List.of("1"), values(limited, "X-Rearm-Upload-Check"));
			assertEquals(List.of("429"), values(limited, "X-Rearm-Refusal-Status"));
			assertEquals(List.of(LIMITED_TEXT), values(limited, "X-Rearm-Refusal-Body"));
			assertEquals(List.of(), values(limited, "WWW-Authenticate"));
			assertEquals(1, values(limited, "Retry-After").size());
		} finally {
			rateLimitingFilter.clock.resume();
		}
	}

	/**
	 * A key that is unknown, one with a wrong secret, a key an administrator disabled, a secret switched off, a secret
	 * past its expiry and a deleted secret all get one and the same refusal, byte for byte, so a caller learns nothing
	 * about which key exists or why it was refused; the same keys on the upload path are 401 too, and a restored key is
	 * admitted again.
	 */
	@Test
	void everyKindOfBadKeyGetsTheSameRefusalAndTheUploadPathAgrees() throws Exception {
		Key valid = freshKey();
		Key disabled = freshKey();
		Key off = freshKey();
		Key expired = freshKey();
		Key deleted = freshKey();
		apiKeyService.setApiKeyStatus(disabled.row().getUuid(), ApiKeyStatus.INACTIVE, true, WU);
		apiKeyService.setApiKeySecretActive(off.row().getUuid(), slotOf(off), false, WU);
		apiKeyService.setApiKeySecretExpiry(expired.row().getUuid(), slotOf(expired), ZonedDateTime.now().minusMinutes(1), WU);
		apiKeyService.deleteApiKeySecret(deleted.row().getUuid(), slotOf(deleted), WU);

		Map<String, String> bad = new LinkedHashMap<>();
		bad.put("unknown key", basic(UUID.randomUUID().toString(), "no-such-secret"));
		bad.put("wrong secret", basic(valid.id(), valid.secret() + "x"));
		bad.put("empty secret", basic(valid.id(), ""));
		bad.put("disabled key", basic(disabled));
		bad.put("secret switched off", basic(off));
		bad.put("expired secret", basic(expired));
		bad.put("deleted secret", basic(deleted));
		Map<String, Object> reference = refusalOf(check(basic(UUID.randomUUID().toString(), "no-such-secret")));
		assertEquals(401, reference.get("status"));
		assertEquals(INVALID_CREDENTIAL_TEXT, reference.get("body"));
		for (Map.Entry<String, String> c : bad.entrySet()) {
			assertEquals(reference, refusalOf(check(c.getValue())), c.getKey() + ": the refusal of the check");
			assertEquals(401, upload(c.getValue()).statusCode(), c.getKey() + ": the upload path says no too");
		}

		assertAdmitted(check(basic(valid)), "the valid key");
		assertEquals(200, upload(basic(valid)).statusCode(), "the upload path says yes for the valid key");
		apiKeyService.setApiKeyStatus(disabled.row().getUuid(), ApiKeyStatus.ACTIVE, true, WU);
		assertAdmitted(check(basic(disabled)), "the disabled key once it is enabled again");
		apiKeyService.setApiKeySecretActive(off.row().getUuid(), slotOf(off), true, WU);
		assertAdmitted(check(basic(off)), "the secret once it is switched on again");
	}

	/**
	 * Headers that are empty, padded, cased differently, cut, doubled or too long: for each, the check says what the
	 * upload path says, a 204 exactly where that path does not refuse the credential and the same 401 otherwise.
	 */
	@Test
	void theCheckSaysWhatTheUploadPathSaysForMalformedAndOddCredentials() throws Exception {
		Key key = freshKey();
		String good = basic(key);
		String goodB64 = good.substring("Basic ".length());
		String token = exchanged(key);
		Map<String, List<String>> variants = new LinkedHashMap<>();
		variants.put("empty value", List.of(""));
		variants.put("one space", List.of(" "));
		variants.put("Basic alone", List.of("Basic"));
		variants.put("Basic and a space", List.of("Basic "));
		variants.put("Bearer alone", List.of("Bearer"));
		variants.put("Bearer and a space", List.of("Bearer "));
		variants.put("not base64", List.of("Basic !!!not-base64!!!"));
		variants.put("no colon", List.of("Basic " + Base64.getEncoder().encodeToString("nocolon".getBytes(StandardCharsets.UTF_8))));
		variants.put("scheme in lower case", List.of("basic " + goodB64));
		variants.put("scheme in upper case", List.of("BASIC " + goodB64));
		variants.put("two spaces after the scheme", List.of("Basic  " + goodB64));
		variants.put("trailing space", List.of(good + " "));
		variants.put("trailing tab", List.of(good + "\t"));
		variants.put("secret padded with a space", List.of(basic(key.id(), key.secret() + " ")));
		variants.put("secret in upper case", List.of(basic(key.id(), key.secret().toUpperCase())));
		variants.put("key id in upper case", List.of(basic(key.id().toUpperCase(), key.secret())));
		variants.put("key id padded", List.of(basic(" " + key.id(), key.secret())));
		variants.put("non ASCII secret", List.of(basic(key.id(), key.secret() + "\u00e9")));
		variants.put("over long secret", List.of(basic(key.id(), key.secret() + "x".repeat(4000))));
		variants.put("bearer in lower case", List.of("bearer " + token));
		variants.put("bearer with two spaces", List.of("Bearer  " + token));
		variants.put("bearer with a trailing space", List.of("Bearer " + token + " "));
		variants.put("bearer cut short", List.of("Bearer " + token.substring(0, token.length() - 3)));
		variants.put("bearer over long", List.of("Bearer " + token + "x".repeat(4000)));
		variants.put("another scheme", List.of("Digest " + goodB64));
		variants.put("the secret alone", List.of(key.secret()));
		variants.put("valid then garbage", List.of(good, "Bearer garbage"));
		variants.put("garbage then valid", List.of("Bearer garbage", good));
		variants.put("valid twice", List.of(good, good));
		variants.put("Basic then Bearer, both valid", List.of(good, bearer(token)));
		for (Map.Entry<String, List<String>> v : variants.entrySet()) {
			HttpResponse<String> checked = send("GET", CHECK, v.getValue(), freshAddress());
			HttpResponse<String> direct = send("POST", GRAPHQL, v.getValue(), freshAddress());
			String what = v.getKey();
			if (direct.statusCode() == 401) {
				assertEquals(401, checked.statusCode(), what);
				assertEquals(List.of("1"), values(checked, "X-Rearm-Upload-Check"), what);
				assertEquals(List.of("401"), values(checked, "X-Rearm-Refusal-Status"), what);
				assertEquals(direct.body(), checked.body(), what + ": the body");
				assertEquals(List.of(direct.body()), values(checked, "X-Rearm-Refusal-Body"), what);
				assertEquals(values(direct, "WWW-Authenticate"), values(checked, "WWW-Authenticate"), what + ": the challenge");
				assertTrue(INVALID_CREDENTIAL_TEXT.equals(checked.body()) || NO_CREDENTIAL_TEXT.equals(checked.body()), what + ": " + checked.body());
			} else if (direct.statusCode() == 200) {
				assertAdmitted(checked, what);
			} else {
				assertEquals(direct.statusCode(), checked.statusCode(), what + ": a refusal of the container's own is the same on both paths");
				assertFalse(checked.statusCode() < 400, what);
			}
		}
	}

	/** The lower-case scheme and the doubled header are admitted or refused by the upload path; pin what that is for the key. */
	@Test
	void aValidKeyIsAdmittedInTheFormsTheUploadPathAdmits() throws Exception {
		Key key = freshKey();
		assertAdmitted(check(basic(key)), "Basic");
		assertAdmitted(check(bearer(exchanged(key))), "Bearer");
		for (String credential : new String[] { basic(key), bearer(exchanged(key)) }) {
			assertNotNull(credential);
			assertEquals(200, upload(credential).statusCode(), "the upload path admits what the check admits");
		}
	}

	/** The exact path, with a query string or a percent-encoded letter, is the check; no other spelling is, for a key or without one. */
	@Test
	void onlyTheExactPathIsTheCheckWhateverTheCredential() throws Exception {
		String good = basic(freshKey());
		for (String path : new String[] { "/api/programmatic/upload/check", "/api/programmatic/upload/%63heck", "/api/programmatic/upload/check?x=1" }) {
			assertAdmitted(send("GET", path, List.of(good), freshAddress()), path + " with a key");
			HttpResponse<String> none = send("GET", path, List.of(), freshAddress());
			assertEquals(401, none.statusCode(), path);
			assertEquals(List.of("1"), values(none, "X-Rearm-Upload-Check"), path);
			assertEquals(List.of("401"), values(none, "X-Rearm-Refusal-Status"), path);
		}
		for (String path : new String[] { "/api/programmatic/upload/check/", "/api/programmatic/upload/Check", "/api/programmatic/upload/CHECK",
				"/api/programmatic/upload/chec", "/api/programmatic/upload/checks", "/api/programmatic/upload/check/x", "/api/programmatic/upload/check.json",
				"/api/programmatic/upload", "/api/programmatic/upload/", "/api/programmatic/upload/other", "/api/programmatic/check" }) {
			for (List<String> credential : List.of(List.of(good), List.<String>of())) {
				HttpResponse<String> r = send("GET", path, credential, freshAddress());
				String what = path + (credential.isEmpty() ? " without a credential" : " with a key");
				assertEquals(401, r.statusCode(), what);
				assertEquals(List.of(), values(r, "X-Rearm-Upload-Check"), what + ": not the check");
				assertEquals(List.of(), values(r, "X-Rearm-Refusal-Status"), what);
				assertEquals(List.of(), values(r, "X-Rearm-Refusal-Body"), what);
			}
		}
		for (String path : new String[] { "/api/programmatic/upload/check;a=b", "/api/programmatic//upload/check", "/api/programmatic/upload//check",
				"/api/programmatic/upload/./check", "/api/programmatic/upload/x/../check", "/api/programmatic/upload/%2e/check",
				"/api/programmatic/upload/check%2f", "/api/programmatic/upload/check%00" }) {
			for (List<String> credential : List.of(List.of(good), List.<String>of())) {
				HttpResponse<String> r = send("GET", path, credential, freshAddress());
				String what = path + (credential.isEmpty() ? " without a credential" : " with a key");
				assertEquals(400, r.statusCode(), what + ": refused before the chain");
				assertEquals(List.of(), values(r, "X-Rearm-Upload-Check"), what);
			}
		}
	}

	/** A GET and a HEAD with a key are the check; no other method is a 2xx or a 204, and without a credential every method is the 401. */
	@Test
	void onlyAGetIsAnsweredYesToAKey() throws Exception {
		String good = basic(freshKey());
		assertAdmitted(send("GET", CHECK, List.of(good), freshAddress()), "GET");
		HttpResponse<String> head = send("HEAD", CHECK, List.of(good), freshAddress());
		assertEquals(204, head.statusCode(), "HEAD");
		assertEquals(List.of("1"), values(head, "X-Rearm-Upload-Check"), "HEAD");
		for (String method : new String[] { "POST", "PUT", "DELETE", "PATCH" }) {
			HttpResponse<String> r = send(method, CHECK, List.of(good), freshAddress());
			// TPF-287 D14: the error dispatch of the handler's 405 stays on the programmatic chain, so it is the 405 itself
			assertEquals(405, r.statusCode(), method + " with a key");
			assertEquals(List.of("GET"), values(r, "Allow"), method + ": the handler's refusal of the method");
			assertEquals(List.of("1"), values(r, "X-Rearm-Upload-Check"), method);
			assertEquals(List.of(), values(r, "X-Rearm-Refusal-Status"), method + ": the 405 of the handler is no refusal of the credential");
		}
		HttpResponse<String> options = send("OPTIONS", CHECK, List.of(good), freshAddress());
		assertFalse(options.statusCode() == 204, "OPTIONS is not the check");
		assertEquals(List.of("1"), values(options, "X-Rearm-Upload-Check"));
		for (String method : new String[] { "GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS" }) {
			HttpResponse<String> none = send(method, CHECK, List.of(), freshAddress());
			assertEquals(401, none.statusCode(), method + " without a credential");
			assertEquals(List.of("1"), values(none, "X-Rearm-Upload-Check"), method);
			assertEquals(List.of("401"), values(none, "X-Rearm-Refusal-Status"), method);
		}
	}

	/** nginx hands the client's own request headers on: the answer must not depend on what the client accepts, and must not be cacheable. */
	@Test
	void theAnswerDoesNotDependOnAcceptAndIsNotCacheable() throws Exception {
		String good = basic(freshKey());
		for (String accept : new String[] { "text/html", "application/xml", "image/png", "application/json", "*/*", "text/plain;q=0.1" }) {
			HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + CHECK)).header("X-Forwarded-For", freshAddress())
					.header("Authorization", good).header("Accept", accept).GET().build();
			HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertAdmitted(r, "Accept " + accept);
			assertEquals(List.of(), values(r, "Content-Type"), "Accept " + accept + ": no body, no type");
			assertEquals(List.of(), values(r, "Set-Cookie"), "Accept " + accept);
		}
		HttpResponse<String> r = check(good);
		assertEquals(1, values(r, "Cache-Control").size());
		assertTrue(values(r, "Cache-Control").get(0).contains("no-store"), values(r, "Cache-Control").toString());
		assertFalse(values(r, "Cache-Control").get(0).contains("max-age=3600"), values(r, "Cache-Control").toString());
	}
}
