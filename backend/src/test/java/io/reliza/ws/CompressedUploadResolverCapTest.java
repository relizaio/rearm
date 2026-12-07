/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static io.reliza.ws.CompressedUploadTestSupport.random;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import jakarta.servlet.DispatcherType;

import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadTestSupport.TrackedFile;

/**
 * TPF-281 architecture section 4, rows T-1463 to T-1465: the cap on the unpacked size of the files of one request and
 * what it counts (decision D12), one decision per request across dispatches (3.3), and unpacking only for a verified
 * caller (decision D6). The cap here is {@link #CAP}, 64 KB.
 */
class CompressedUploadResolverCapTest extends CompressedUploadResolverTestBase {

	private static final String ADD_ARTIFACT = "mutation ($artifactInput: AddArtifactInput) { addArtifactProgrammatic(artifactInput: $artifactInput) { uuid } }";
	private static final int L = (int) CAP;

	/** An addArtifactProgrammatic request whose release artifacts are the given objects, part i bound to artifact i. */
	private String request(List<Map<String, Object>> artifacts) {
		return operations(ADD_ARTIFACT, obj("artifactInput", obj("release", "r", "releaseArtifacts", artifacts)));
	}

	private static String path(int i) {
		return "variables.artifactInput.releaseArtifacts." + i + ".file";
	}

	/** One marked artifact per content, parts "0", "1", ...; returns the parts. */
	private TrackedFile[] marked(byte[]... originals) {
		List<Map<String, Object>> artifacts = new ArrayList<>();
		List<Object> map = new ArrayList<>();
		TrackedFile[] parts = new TrackedFile[originals.length];
		for (int i = 0; i < originals.length; i++) {
			artifacts.add(artifact("GZIP"));
			map.add(String.valueOf(i));
			map.add(List.of(path(i)));
			parts[i] = file(String.valueOf(i), "f" + i + ".json", gzip(originals[i]));
		}
		prepare(request(artifacts), map(map.toArray()), parts);
		return parts;
	}

	private void fresh() {
		raw.removeAttribute(CompressedUploadResolver.OUTCOME_ATTRIBUTE);
		delegate.cleaned.clear();
	}

	private long unpackedTotal(MultipartHttpServletRequest r) {
		return r.getFileMap().values().stream().filter(UnpackedUpload.class::isInstance).mapToLong(f -> f.getSize()).sum();
	}

	/** T-1463 (a): one marked file of L bytes unpacked is accepted, of L+1 refused. */
	@Test
	void oneMarkedFileMayReachTheCapButNotPassIt() {
		marked(json(L, 1));
		assertEquals(L, unpackedTotal(resolve()), "L bytes");
		fresh();
		marked(json(L + 1, 1));
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "L+1 bytes");
	}

	/** T-1463 (b): two marked files summing to L are accepted, to L+1 refused; the second is not read past the budget. */
	@Test
	void theCapIsOnTheSumOfTheMarkedFiles() {
		marked(json(L / 2, 1), json(L / 2, 2));
		assertEquals(L, unpackedTotal(resolve()), "sum L");
		fresh();
		marked(json(L / 2, 1), json(L / 2 + 1, 2));
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "sum L+1");

		fresh();
		byte[] incompressible = random(512 * 1024, 3);
		TrackedFile[] parts = marked(json(L / 2, 1), incompressible);
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "a second part far over the remaining budget");
		long packed = parts[1].getSize();
		assertTrue(parts[1].bytesRead() < packed / 2,
				"the second part was read " + parts[1].bytesRead() + " of " + packed + " bytes");
	}

	/** T-1463 (c): raw files of a marked request count at their size. */
	@Test
	void rawFilesOfAMarkedRequestCountTowardTheCap() {
		int r = 1000;
		for (int u : new int[] { L - r, L - r + 1 }) {
			fresh();
			TrackedFile plain = file("0", "raw.json", json(r, 4));
			TrackedFile packed = file("1", "packed.json", gzip(json(u, 5)));
			prepare(request(List.of(artifact(null), artifact("GZIP"))), map("0", List.of(path(0)), "1", List.of(path(1))),
					plain, packed);
			if (u + r == L) {
				MultipartHttpServletRequest accepted = resolve();
				assertSame(plain, accepted.getFile("0"), "r + u = L: the raw file is the delegate's");
				assertEquals(u, accepted.getFile("1").getSize(), "r + u = L: the marked file unpacked");
			} else {
				assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "r + u = L+1");
			}
			assertNotOpened("the raw file is measured, not read", plain);
		}
		fresh();
		TrackedFile bigRaw = file("0", "raw.json", json(L + 1, 6));
		TrackedFile packed = file("1", "packed.json", gzip(new byte[0]));
		prepare(request(List.of(artifact(null), artifact("GZIP"))), map("0", List.of(path(0)), "1", List.of(path(1))),
				bigRaw, packed);
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "raw files alone over the cap");
		assertNotOpened("raw files alone over the cap: no part is read", bigRaw, packed);
	}

	/** T-1463 (d), (e): raw files over the cap without a marker are not subject to it; operations is not counted. */
	@Test
	void whatIsNotCounted() {
		TrackedFile a = file("0", "a.json", json(L, 7));
		TrackedFile b = file("1", "b.json", json(L, 8));
		prepare(request(List.of(artifact(null), artifact(null))), map("0", List.of(path(0)), "1", List.of(path(1))), a, b);
		assertUntouched("(d) raw files only, 2L in sum, no marker");

		fresh();
		Map<String, Object> variables = obj("artifactInput", obj("release", "r", "releaseArtifacts", List.of(artifact("GZIP"))),
				"padding", " ".repeat(100 * 1024));
		prepare(operations(ADD_ARTIFACT, variables), map("0", List.of(path(0))), file("0", "f.json", gzip(json(L, 9))));
		assertEquals(L, unpackedTotal(resolve()), "(e) a marked file of L with an operations part of 100 KB");
	}

	/** T-1463 (f): a marked part bound to two marked objects is MISPLACED_MARKER at any size, never opened. */
	@Test
	void aCappedFileCannotBeMultipliedByItsBindings() {
		for (int size : new int[] { L / 2, L }) {
			fresh();
			TrackedFile f = file("0", "f.json", gzip(json(size, 10)));
			prepare(request(List.of(artifact("GZIP"), artifact("GZIP"))), map("0", List.of(path(0), path(1))), f);
			assertRefused(Refusal.MISPLACED_MARKER, size + " bytes bound twice");
			assertNotOpened(size + " bytes bound twice", f);
		}
	}

	/** T-1464: one decision per request across dispatches; cleanup always reaches the delegate's own request. */
	@Test
	void aRequestIsDecidedOnceAndItsPartsAreDeleted() throws Exception {
		byte[] doc = json(L / 4, 11);
		TrackedFile[] parts = marked(doc);
		MultipartHttpServletRequest first = resolve();
		int openedAfterFirst = parts[0].opened();
		assertEquals(1, openedAfterFirst, "verified once");
		MultipartHttpServletRequest second = resolve();
		assertEquals(openedAfterFirst, parts[0].opened(), "the second resolution opens no part");
		assertEquals(2, delegate.resolved, "the delegate resolved twice");
		assertNotSame(first, second, "a fresh wrapper over the delegate's request");
		UnpackedUpload again = assertInstanceOf(UnpackedUpload.class, second.getFile("0"));
		assertEquals(doc.length, again.getSize(), "the same unpacked size");
		assertArrayEquals(doc, again.getBytes(), "the same file");
		resolver.cleanupMultipart(second);
		assertEquals(List.of(delegate.prepared), delegate.cleaned, "the delegate cleans up its own request");

		fresh();
		marked(json(L + 1, 12));
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "first resolution");
		TrackedFile[] refusedParts = { (TrackedFile) delegate.prepared.getFile("0") };
		int opened = refusedParts[0].opened();
		delegate.cleaned.clear();
		assertRefused(Refusal.UNPACKED_SIZE_LIMIT, "second resolution: the same answer");
		assertEquals(opened, refusedParts[0].opened(), "the refused request is not read again");

		fresh();
		TrackedFile plain = file("0", "raw.json", json(100, 13));
		prepare(request(List.of(artifact(null))), map("0", List.of(path(0))), plain);
		MultipartHttpServletRequest untouched = resolve();
		resolver.cleanupMultipart(untouched);
		assertEquals(List.of(delegate.prepared), delegate.cleaned, "an untouched request is cleaned up as itself");
	}

	/**
	 * Security review round 2, polish note 3: an ERROR dispatch that finds no outcome (a filter or the container failed
	 * the request first) gets the delegate's request untouched, and no part is decoded or opened; one that finds an
	 * outcome reuses it, as the ASYNC dispatch does.
	 */
	@Test
	void anErrorDispatchUnpacksNothing() throws Exception {
		raw.setDispatcherType(DispatcherType.ERROR);
		TrackedFile[] overCap = marked(json(L + 1, 14));
		assertUntouched("an over-cap marked request on an ERROR dispatch");
		assertNotOpened("ERROR dispatch", overCap);
		assertNull(raw.getAttribute(CompressedUploadResolver.OUTCOME_ATTRIBUTE), "nothing is decided for it");

		fresh();
		raw.setDispatcherType(DispatcherType.REQUEST);
		byte[] doc = json(L / 4, 15);
		TrackedFile[] parts = marked(doc);
		resolve();
		int opened = parts[0].opened();
		raw.setDispatcherType(DispatcherType.ERROR);
		UnpackedUpload after = assertInstanceOf(UnpackedUpload.class, resolve().getFile("0"),
				"an ERROR dispatch after an accepted request sees the same files");
		assertArrayEquals(doc, after.getBytes());
		assertEquals(opened + 1, parts[0].opened(), "only the read above opened the part again, no second verification");
	}

	/** T-1465: a marked request from a caller no filter verified is CALLER_NOT_VERIFIED before any part is opened. */
	@Test
	void onlyAVerifiedCallerHasTheServerUnpack() {
		raw.removeAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE);
		TrackedFile[] parts = marked(json(1000, 14));
		assertRefused(Refusal.CALLER_NOT_VERIFIED, "no principal, no authentication");
		assertNotOpened("no principal, no authentication", parts);

		fresh();
		SecurityContext anonymous = SecurityContextHolder.createEmptyContext();
		anonymous.setAuthentication(new AnonymousAuthenticationToken("key", "anonymousUser",
				AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
		SecurityContextHolder.setContext(anonymous);
		parts = marked(json(1000, 14));
		assertRefused(Refusal.CALLER_NOT_VERIFIED, "an anonymous authentication");
		assertNotOpened("an anonymous authentication", parts);

		fresh();
		SecurityContext unauthenticated = SecurityContextHolder.createEmptyContext();
		unauthenticated.setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated("someone", "x"));
		SecurityContextHolder.setContext(unauthenticated);
		parts = marked(json(1000, 14));
		assertRefused(Refusal.CALLER_NOT_VERIFIED, "an authentication that is not authenticated");

		fresh();
		raw.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, "a verified key");
		marked(json(1000, 14));
		assertEquals(1000, unpackedTotal(resolve()), "the principal attribute");

		fresh();
		raw.removeAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE);
		SecurityContext signedIn = SecurityContextHolder.createEmptyContext();
		signedIn.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("a user", null,
				AuthorityUtils.createAuthorityList("ROLE_USER")));
		SecurityContextHolder.setContext(signedIn);
		marked(json(1000, 14));
		assertEquals(1000, unpackedTotal(resolve()), "an authenticated, non-anonymous authentication");

		fresh();
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		TrackedFile plain = file("0", "raw.json", json(1000, 15));
		prepare(request(List.of(artifact(null))), map("0", List.of(path(0))), plain);
		assertUntouched("an unmarked request from an unverified caller");
	}
}
