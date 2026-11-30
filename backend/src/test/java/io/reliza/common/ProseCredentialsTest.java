/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * FDAW-35 row 6 (3.4, rounds 3 and 4): the credential test on the text a TEA device support statement renders.
 * One cell per stated part of the rule, so a change to any one part fails here.
 */
class ProseCredentialsTest {

	static Set<String> twentyNames() {
		return Set.of("token", "access_token", "id_token", "refresh_token", "auth_token", "api_key", "apikey",
				"client_secret", "password", "passwd", "pwd", "secret", "sig", "signature", "x-amz-signature",
				"x-amz-credential", "x-amz-security-token", "x-goog-signature", "x-goog-credential", "jwt");
	}

	@Test
	void theListIsExactlyTheTwentyNames() {
		assertEquals(twentyNames(), ProseCredentials.CREDENTIAL_PARAMETERS);
	}

	@ParameterizedTest
	@MethodSource("twentyNames")
	void eachNameIsACredentialInEveryPosition(String name) {
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d?" + name + "=v"), name);
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d?" + name.toUpperCase(Locale.ROOT) + "=v"),
				name + " upper-cased");
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d?a=1&" + name + "=v"), name + " second");
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d;" + name + "=v"), name + " after ;");
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d#" + name + "=v"), name + " after #");
	}

	@Test
	void anEmptyValueIsACredential() {
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d?token="));
	}

	@Test
	void aUrlEncodedOnceIsCaught() {
		assertTrue(ProseCredentials.carriesCredential("https%3A%2F%2Fh.example%2Fd%3Fsig%3Dv"));
		assertTrue(ProseCredentials.carriesCredential("https://h.example/d?X%2DAmz%2DSignature=v"));
	}

	@Test
	void aUrlEncodedTwiceIsNot() {
		assertFalse(ProseCredentials.carriesCredential("https%3A%2F%2Fh.example%2Fd%253Fsig%253Dv"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"https://qms.example/doc/SOP-12?rev=3", "https://h.example/d?design=1",
			"https://h.example/d?signed_by=qa", "https://h.example/d?tokens=2", "https://h.example/d?sig"})
	void otherParametersAreNotCredentials(String v) {
		assertFalse(ProseCredentials.carriesCredential(v), v);
	}

	@Test
	void aParameterOutsideAUrlIsNot() {
		assertFalse(ProseCredentials.carriesCredential("sig=abc"));
		assertFalse(ProseCredentials.carriesCredential("see token=abc in the manual"));
	}

	@Test
	void theTailEndsAtASpace() {
		assertFalse(ProseCredentials.carriesCredential("https://h.example/d ?sig=x"));
	}

	@Test
	void theTailEndsAtANonBreakingSpace() {
		assertFalse(ProseCredentials.carriesCredential("https://h.example/d\u00a0?sig=x"));
	}

	@Test
	void everyUrlTokenIsRead() {
		assertTrue(ProseCredentials.carriesCredential("See https://qms.example/doc/SOP-12 and https://b.example/c?sig=x"));
	}

	@Test
	void theNameIsDecodedOnce() {
		assertTrue(ProseCredentials.carriesCredential("https://h.example/a%20b?X%2DAmz%2DSignature=v"));
	}

	@Test
	void theTailEndsAtATab() {
		assertFalse(ProseCredentials.carriesCredential("https://h.example/d\t?sig=x"));
	}

	@Test
	void theTailEndsAtALessThan() {
		assertFalse(ProseCredentials.carriesCredential("https://h.example/d<?sig=x"));
	}

	@Test
	void theTailEndsAtAGreaterThan() {
		assertFalse(ProseCredentials.carriesCredential("<https://h.example/d>?sig=x"));
	}

	@Test
	void theTailEndsAtADoubleQuote() {
		assertFalse(ProseCredentials.carriesCredential("\"https://h.example/d\"?sig=x"));
	}

	@Test
	void theSchemeIsReadWithAPlus() {
		assertTrue(ProseCredentials.carriesCredential("git+https://h.example/r.git?token=x"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"https://u:tok@h.example/x", "pkg:generic/x@1?other=https://u:p@h/x",
			"https%3A%2F%2Fu%3Ap%40h.example"})
	void theUserinfoShapesAreCredentials(String v) {
		assertTrue(ProseCredentials.carriesCredential(v), v);
	}

	@Test
	void nullAndEmptyAreNot() {
		assertFalse(ProseCredentials.carriesCredential(null));
		assertFalse(ProseCredentials.carriesCredential(""));
	}
}
