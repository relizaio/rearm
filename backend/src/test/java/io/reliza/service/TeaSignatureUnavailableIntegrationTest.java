/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

import java.net.http.HttpResponse;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import reactor.core.publisher.Mono;

/**
 * FDAW-79 row 6s (REQ-73, REQ-74): the detached signature download answers 410 when the registry states its bytes
 * do not exist and 503 for any other failed read, never 500, only after the access decision. The read of one
 * signature row is stubbed (the fixture seeds its rows without a push); every other row keeps the base's answer.
 */
class TeaSignatureUnavailableIntegrationTest extends TeaSurfaceArtifactIntegrationTestBase {

	private static final String GONE_BODY = "{\"error\":\"OBJECT_UNKNOWN\",\"message\":\"The stored content of this artifact revision is no longer available.\"}";

	private final List<HttpResponse<String>> refused = new ArrayList<>();

	private void failRead(UUID sigRow, Throwable error) throws Exception {
		doReturn(Mono.error(error)).when(sharedArtifactSpy).downloadRawArtifact(argThat(ad -> null != ad && sigRow.equals(ad.getUuid())));
	}

	private static List<String> signatureUrls(ArtWorld w, Art a) {
		return List.of(url(w, a, String.valueOf(a.revision()), "/signature/download"), url(w, a, "latest", "/signature/download"));
	}

	private void assertGone(HttpResponse<String> r, String what) {
		refused.add(r);
		assertEquals(410, r.statusCode(), what + ": " + r.body());
		assertEquals(GONE_BODY, r.body(), what);
		assertTrue(header(r, "Content-Type").startsWith("application/json"), what);
		assertEquals("no-store", header(r, "Cache-Control"), what);
	}

	private void assertContentServes(ArtWorld w, Art a, String bearer) throws Exception {
		HttpResponse<byte[]> r = getBytes(url(w, a, String.valueOf(a.revision()), "/download"), bearer, null);
		assertEquals(200, r.statusCode(), "the content download, the control");
		assertArrayEquals(a.bytes(), r.body());
	}

	@Test
	void aSignatureWhoseBytesCannotBeReadAnswers410Or503() throws Exception {
		ArtWorld w = artifactWorld();
		Art lic = w.pub().lic();
		UUID sig = w.pub().sigRow();

		// (a) control, before any stub; (e) one download row per 200
		ZonedDateTime since = ZonedDateTime.now();
		for (String u : signatureUrls(w, lic)) {
			HttpResponse<byte[]> r = getBytes(u, null, null);
			assertEquals(200, r.statusCode(), u);
			assertArrayEquals(w.pub().sigBytes(), r.body(), u);
		}
		assertEquals(2, awaitTeaDownloads(since, 2).size());

		// (b) gone
		since = ZonedDateTime.now();
		failRead(sig, WebClientResponseException.create(404, "Not Found", null, null, null));
		for (String u : signatureUrls(w, lic)) assertGone(get(u, null), "gone " + u);
		assertEquals(0, awaitTeaDownloads(since, 1).size(), "no download row for a 410");
		assertContentServes(w, lic, null);

		// (c) unreadable
		failRead(sig, new IllegalStateException("registry down"));
		since = ZonedDateTime.now();
		for (String u : signatureUrls(w, lic)) {
			HttpResponse<String> r = get(u, null);
			refused.add(r);
			assertEquals(503, r.statusCode(), u + ": " + r.body());
			assertEquals("", r.body(), u);
			assertEquals("no-store", header(r, "Cache-Control"), u);
			assertEquals(null, header(r, "Retry-After"), u);
		}
		assertEquals(0, awaitTeaDownloads(since, 1).size(), "no download row for a 503");
		assertContentServes(w, lic, null);

		// (d) concealed first: the outsider's answer does not change when the bytes go
		Art privLic = w.priv().lic();
		String privSig = url(w, privLic, String.valueOf(privLic.revision()), "/signature/download");
		HttpResponse<String> outsiderBefore = get(privSig, null);
		failRead(w.priv().sigRow(), WebClientResponseException.create(404, "Not Found", null, null, null));
		assertGone(get(privSig, w.cover()), "the covering key");
		HttpResponse<String> outsiderAfter = get(privSig, null);
		refused.add(outsiderAfter);
		assertEquals(outsiderBefore.statusCode(), outsiderAfter.statusCode());
		assertEquals(outsiderBefore.body(), outsiderAfter.body());
		assertFalse(List.of(200, 410).contains(outsiderAfter.statusCode()), String.valueOf(outsiderAfter.statusCode()));

		// (f)
		for (HttpResponse<String> r : refused) {
			String all = r.body() + " " + r.headers().map();
			for (String f : List.of(sig.toString(), w.priv().sigRow().toString(), "Exception")) {
				assertFalse(all.contains(f), f + " in " + all);
			}
		}
	}
}
