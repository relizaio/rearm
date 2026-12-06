/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;

import io.reliza.model.FederatedGrant;
import io.reliza.model.FederatedGrant.GrantType;
import io.reliza.model.FederatedMatcher;
import io.reliza.model.FederatedTrustRule;
import io.reliza.model.Organization;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ApiTokenService;

/**
 * TPF-280, T-1432 to T-1435 (b), and TPF-287 T-1492: the upload key check ({@link UploadCheckController#PATH}) on a real Tomcat, so every
 * request crosses the real programmatic chain: {@link UploadCheckFilter}, the limiter and
 * {@link ProgrammaticAuthenticationFilter}. The check admits exactly what the GraphQL endpoint admits, refuses with the
 * same answer, in the same rate bucket, and hands a refusal to nginx in a relayable form.
 *
 * <p>Every request carries a fresh {@code X-Forwarded-For} address unless a test says otherwise, so no case shares the
 * limiter's address bucket with another; every test owns its organisation and keys.
 */
class UploadCheckServerIntegrationTest extends ProgrammaticArtifactDownloadTestBase {

	private static final String LIMITED_BODY = "{\"error\":\"Rate limit exceeded\"}";
	private static final String SMALL_GRAPHQL = "{\"query\":\"{ __typename }\"}";
	/** Addresses from the 2001:db8::/32 documentation range, one random segment per run, so no bucket is shared. */
	private static final String ADDRESS_PREFIX = "2001:db8:" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x1000, 0xFFFF)) + "::";
	private static final AtomicInteger ADDRESSES = new AtomicInteger(1);

	@Autowired private RateLimitingFilter rateLimitingFilter;

	private static String freshAddress() {
		return ADDRESS_PREFIX + Integer.toHexString(ADDRESSES.getAndIncrement());
	}

	/** One request, from {@code address}; {@code body} null sends none. */
	private HttpResponse<String> send(String method, String path, String authorization, String address, String body) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header("X-Forwarded-For", address);
		if (null == body) {
			b.method(method, HttpRequest.BodyPublishers.noBody());
		} else {
			b.header(HttpHeaders.CONTENT_TYPE, "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
		}
		if (null != authorization) b.header(HttpHeaders.AUTHORIZATION, authorization);
		return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	private HttpResponse<String> check(String authorization) throws Exception {
		return check(authorization, freshAddress());
	}

	private HttpResponse<String> check(String authorization, String address) throws Exception {
		return send("GET", UploadCheckController.PATH, authorization, address, null);
	}

	/** A small GraphQL POST to the upload path, as the client sends one. */
	private HttpResponse<String> graphql(String authorization, String address) throws Exception {
		return send("POST", ProgrammaticGraphQlConfig.PATH, authorization, address, SMALL_GRAPHQL);
	}

	private static void assertMarker(HttpResponse<String> r, String what) {
		assertEquals(List.of(UploadCheckFilter.MARKER_VALUE), r.headers().allValues(UploadCheckFilter.MARKER_HEADER), what + ": the marker, once");
	}

	private static void assertAdmitted(HttpResponse<String> r, String what) {
		assertStatus(204, r, what);
		assertEquals("", r.body(), what + ": no body");
		assertMarker(r, what);
		assertNull(header(r, UploadCheckFilter.REFUSAL_STATUS_HEADER), what);
		assertNull(header(r, UploadCheckFilter.REFUSAL_BODY_HEADER), what);
	}

	/** A Free Form key of a fresh organization, its own buckets and rows. */
	private Key freshKey() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		return freeform(org, orgWide(org, PermissionType.READ_ONLY));
	}

	/** A key bound to a usable federated trust rule, and a token minted through it, as a CI exchange leaves it. */
	private record Federated(FederatedTrustRule rule, String token) {}

	private Federated federated() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Key bound = freeform(org, orgWide(org, PermissionType.READ_ONLY));
		FederatedMatcher m = new FederatedMatcher();
		m.setOwner("tpf280");
		FederatedGrant g = new FederatedGrant();
		g.setType(GrantType.KEY);
		g.setKeyUuid(bound.row().getUuid());
		FederatedTrustRule rule = federatedTrustRuleService.create(org.getUuid(), "tpf280-rule-" + UUID.randomUUID(), null, null, m, g, null, WU);
		String token = apiTokenService.issueForFederation(bound.row(), List.of(rule),
				Map.of("repository", "tpf280/app", "ref", "refs/heads/main"), ApiTokenService.AUD_PROGRAMMATIC, null);
		return new Federated(rule, token);
	}

	/** A CLI browser login of a fresh member on a personal key of theirs. */
	private CliLogin session() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData owner = user(org, List.of(PermissionFunction.RESOURCE));
		Key personal = personal(owner, org, orgWide(org, PermissionType.READ_ONLY, PermissionFunction.RESOURCE));
		return login(owner, personal.row());
	}

	// ---- T-1432 -------------------------------------------------------------------------------------

	/** T-1432: every credential kind the filter admits is admitted by the check: 204, empty, the marker only. */
	@Test
	void theCheckAdmitsEveryCredentialKindTheFilterAdmits() throws Exception {
		Key key = freshKey();
		Federated fed = federated();
		CliLogin login = session();
		Map<String, String> credentials = new LinkedHashMap<>();
		credentials.put("Basic key", basic(key));
		credentials.put("exchanged bearer", bearer(exchanged(freshKey())));
		credentials.put("CLI session token", bearer(login.token()));
		credentials.put("federated token", bearer(fed.token()));
		for (Map.Entry<String, String> c : credentials.entrySet()) {
			assertAdmitted(check(c.getValue()), c.getKey());
		}
	}

	// ---- T-1433 -------------------------------------------------------------------------------------

	/**
	 * T-1433: for every refusal case the check answers what the GraphQL path answers for the same header (status,
	 * challenge, Cache-Control and body, byte for byte), plus the marker, the refusal status and the body in a header.
	 */
	@Test
	void theCheckRefusesWithTheGraphQlPathsOwnAnswer() throws Exception {
		Key key = freshKey();
		Federated fed = federated();
		federatedTrustRuleService.setStatus(fed.rule().getUuid(), FederatedTrustRule.Status.DISABLED, WU);
		CliLogin login = session();
		cliSessionService.revoke(cliSessionService.get(login.session()).orElseThrow(), WU);

		Map<String, String> invalid = new LinkedHashMap<>();
		invalid.put("Basic with a wrong secret", basic(key.id(), key.secret() + "x"));
		invalid.put("garbage bearer", bearer("garbage"));
		invalid.put("federated token after its rule is disabled", bearer(fed.token()));
		invalid.put("session token after its session is revoked", bearer(login.token()));

		assertSameRefusal(null, ProgrammaticAuthenticationFilter.NO_CREDENTIAL_CHALLENGE, ProgrammaticAuthenticationFilter.NO_CREDENTIAL_BODY,
				"no Authorization");
		for (Map.Entry<String, String> c : invalid.entrySet()) {
			assertSameRefusal(c.getValue(), ProgrammaticAuthenticationFilter.INVALID_CREDENTIAL_CHALLENGE,
					ProgrammaticAuthenticationFilter.INVALID_CREDENTIAL_BODY, c.getKey());
		}
	}

	private void assertSameRefusal(String authorization, String challenge, String body, String what) throws Exception {
		HttpResponse<String> checked = check(authorization);
		HttpResponse<String> direct = graphql(authorization, freshAddress());
		assertStatus(401, direct, what + " on the GraphQL path");
		assertStatus(401, checked, what + " on the check");
		assertMarker(checked, what);
		assertNull(header(direct, UploadCheckFilter.MARKER_HEADER), what + ": the GraphQL path carries no marker");
		assertEquals("401", header(checked, UploadCheckFilter.REFUSAL_STATUS_HEADER), what);
		assertEquals(challenge, header(direct, HttpHeaders.WWW_AUTHENTICATE), what + ": the GraphQL path's challenge");
		assertEquals(body, direct.body(), what + ": the GraphQL path's body");
		assertEquals(direct.headers().allValues(HttpHeaders.WWW_AUTHENTICATE), checked.headers().allValues(HttpHeaders.WWW_AUTHENTICATE),
				what + ": the challenge");
		assertEquals(direct.headers().allValues(HttpHeaders.CACHE_CONTROL), checked.headers().allValues(HttpHeaders.CACHE_CONTROL),
				what + ": Cache-Control");
		assertEquals(direct.body(), checked.body(), what + ": the body");
		assertEquals(direct.body(), header(checked, UploadCheckFilter.REFUSAL_BODY_HEADER), what + ": the body in the header");
		assertNotNull(header(checked, "X-Rate-Limit-Remaining"), what + ": the limiter counted the check");
	}

	// ---- T-1434 -------------------------------------------------------------------------------------

	/**
	 * T-1434 (a): the check counts in the caller's address bucket, the bucket the upload path uses: the 101st check is
	 * the limiter's refusal handed over as a 401 carrying 429, and the upload path from the same address is then 429.
	 */
	@Test
	void theCheckCountsInTheCallersBucketAndALimitedCheckIsRelayable() throws Exception {
		rateLimitingFilter.clock.pause();
		try {
			String address = freshAddress();
			for (int i = 1; i <= RateLimitingFilter.REQUESTS_PER_WINDOW; i++) {
				HttpResponse<String> r = check(null, address);
				assertStatus(401, r, "check " + i);
				assertEquals("401", header(r, UploadCheckFilter.REFUSAL_STATUS_HEADER), "check " + i);
			}
			HttpResponse<String> limited = check(null, address);
			assertStatus(401, limited, "the limited check");
			assertMarker(limited, "the limited check");
			assertEquals("429", header(limited, UploadCheckFilter.REFUSAL_STATUS_HEADER));
			assertEquals(LIMITED_BODY, header(limited, UploadCheckFilter.REFUSAL_BODY_HEADER));
			assertEquals(LIMITED_BODY, limited.body());
			String retryAfter = header(limited, HttpHeaders.RETRY_AFTER);
			assertNotNull(retryAfter, "Retry-After");
			assertTrue(Long.parseLong(retryAfter) >= 1, retryAfter);
			assertNull(header(limited, HttpHeaders.WWW_AUTHENTICATE), "the limiter's answer has no challenge");

			HttpResponse<String> upload = graphql(null, address);
			assertStatus(429, upload, "the upload path from the same address");
		} finally {
			rateLimitingFilter.clock.resume();
		}
	}

	/** T-1434 (b): with one valid key two checks in a row take two tokens of the key's bucket. */
	@Test
	void twoChecksWithOneKeyTakeTwoTokensOfItsBucket() throws Exception {
		rateLimitingFilter.clock.pause();
		try {
			String credential = basic(freshKey());
			HttpResponse<String> first = check(credential);
			HttpResponse<String> second = check(credential);
			assertAdmitted(first, "first");
			assertAdmitted(second, "second");
			long a = Long.parseLong(header(first, "X-Rate-Limit-Remaining"));
			long b = Long.parseLong(header(second, "X-Rate-Limit-Remaining"));
			assertEquals(a - 1, b, "one token per check, from the key's bucket, whatever the address");
		} finally {
			rateLimitingFilter.clock.resume();
		}
	}

	// ---- T-1435 (b) ---------------------------------------------------------------------------------

	/** T-1435 (b): the encoded spelling is the check, the neighbour path is not on the chain, and the endpoint is a GET. */
	@Test
	void theChainClaimsTheCheckPathOnlyAndOnlyAsAGet() throws Exception {
		HttpResponse<String> encoded = send("GET", "/api/programmatic/upload/%63heck", null, freshAddress(), null);
		assertStatus(401, encoded, "the encoded spelling");
		assertMarker(encoded, "the encoded spelling");
		assertEquals(ProgrammaticAuthenticationFilter.NO_CREDENTIAL_BODY, encoded.body(), "the programmatic 401");
		assertEquals("401", header(encoded, UploadCheckFilter.REFUSAL_STATUS_HEADER));

		HttpResponse<String> neighbour = send("GET", "/api/programmatic/upload/other", null, freshAddress(), null);
		assertNull(header(neighbour, UploadCheckFilter.MARKER_HEADER), "the neighbour path carries no marker");
		assertNull(header(neighbour, UploadCheckFilter.REFUSAL_STATUS_HEADER), "the neighbour path");
		assertNotEquals(ProgrammaticAuthenticationFilter.NO_CREDENTIAL_BODY, neighbour.body(), "not the programmatic 401");
		assertTrue(neighbour.statusCode() >= 400, "the neighbour path is not served: " + neighbour.statusCode());

		HttpResponse<String> postWithKey = send("POST", UploadCheckController.PATH, basic(freshKey()), freshAddress(), "{}");
		// the mapping refuses the method (Spring's 405, Allow: GET); the container's error dispatch of that 405 stays on
		// the programmatic chain (TPF-287 D14), so the client gets the 405 itself, not the browser chain's 401
		assertStatus(405, postWithKey, "a POST with a valid key");
		assertEquals("GET", header(postWithKey, HttpHeaders.ALLOW), "the handler's method refusal");
		assertNull(header(postWithKey, HttpHeaders.WWW_AUTHENTICATE), "no challenge on a method refusal");
		assertMarker(postWithKey, "a POST with a valid key");
		assertNull(header(postWithKey, UploadCheckFilter.REFUSAL_STATUS_HEADER), "a 405 is not a refusal");

		HttpResponse<String> postWithout = send("POST", UploadCheckController.PATH, null, freshAddress(), "{}");
		assertStatus(401, postWithout, "a POST without a credential");
		assertEquals(ProgrammaticAuthenticationFilter.NO_CREDENTIAL_BODY, postWithout.body());
		assertMarker(postWithout, "a POST without a credential");
	}

	// ---- T-1492 (TPF-287, D14) ----------------------------------------------------------------------

	/**
	 * T-1492: a fault behind the check (here the owner lookup of a CLI session token throws, as a database failure
	 * does) reaches nginx as a fault: 500 with the marker, nothing nginx would relay, no challenge, no exception text.
	 * The faulted call is counted once by the limiter and its error dispatch not at all; the GraphQL path under the
	 * same fault answers as before this change (its error dispatch is still the browser chain's 401).
	 */
	@Test
	void aFaultBehindTheCheckReachesNginxAsAFault() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData owner = user(org, List.of(PermissionFunction.RESOURCE));
		Key personal = personal(owner, org, orgWide(org, PermissionType.READ_ONLY, PermissionFunction.RESOURCE));
		String credential = bearer(login(owner, personal.row()).token());
		String faultText = "tpf287-injected-fault-" + UUID.randomUUID();
		rateLimitingFilter.clock.pause();
		try {
			HttpResponse<String> before = check(credential);
			HttpResponse<String> faulted;
			doThrow(new IllegalStateException(faultText)).when(userService).getUserData(owner.getUuid());
			try {
				faulted = check(credential);
			} finally {
				doCallRealMethod().when(userService).getUserData(owner.getUuid());
			}
			HttpResponse<String> after = check(credential);

			assertStatus(500, faulted, "the faulted check");
			assertMarker(faulted, "the faulted check");
			assertNull(header(faulted, UploadCheckFilter.REFUSAL_STATUS_HEADER), "a fault is not a refusal");
			assertNull(header(faulted, UploadCheckFilter.REFUSAL_BODY_HEADER), "a fault is not a refusal");
			assertNull(header(faulted, HttpHeaders.WWW_AUTHENTICATE), "a fault carries no challenge");
			assertFalse(faulted.body().contains(faultText), "the exception's text is not in the body: " + faulted.body());

			assertAdmitted(before, "before the fault");
			assertAdmitted(after, "after the fault");
			long a = Long.parseLong(header(before, "X-Rate-Limit-Remaining"));
			long b = Long.parseLong(header(after, "X-Rate-Limit-Remaining"));
			assertEquals(a - 2, b, "the faulted check took one token of the key's bucket and its error dispatch none");

			HttpResponse<String> graphql;
			doThrow(new IllegalStateException(faultText)).when(userService).getUserData(owner.getUuid());
			try {
				graphql = graphql(credential, freshAddress());
			} finally {
				doCallRealMethod().when(userService).getUserData(owner.getUuid());
			}
			assertStatus(401, graphql, "the GraphQL path under the same fault, as before D14");
			assertNull(header(graphql, UploadCheckFilter.MARKER_HEADER), "the GraphQL path carries no marker");
		} finally {
			rateLimitingFilter.clock.resume();
		}
	}
}
