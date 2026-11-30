/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.reliza.service.BomLinkIndex;

/**
 * The write-time credential test on the text a TEA device support statement renders (FDAW-35 3.4, REQ-3): a
 * string carries a credential when a URL in it holds a userinfo by {@link UrlCredentials}' rule, or names one
 * of {@link #CREDENTIAL_PARAMETERS} as a query or fragment parameter, raw or decoded once. The parameter's value
 * is never read. Not part of {@link UrlCredentials}, which stays byte for byte with rebom's S10 and serves SBOM
 * fields, where a query parameter is not a credential.
 *
 * <p>What it does not catch, by design: a capability in a URL path or a share link's opaque id, a URL written
 * without a scheme, and a token outside a URL. Every pattern is a single character class in a {@code find}
 * loop, linear in the input.
 *
 * <p>Also the input rule of a release's displayed version ({@code DisplayedVersion}): a parameter name added here
 * makes a stored displayed version that holds it invalid at its release's next save.
 */
public final class ProseCredentials {

	private ProseCredentials() {}

	/** The parameter names that carry a credential, lower case; a name equal to one of them is a hit. */
	public static final Set<String> CREDENTIAL_PARAMETERS = Set.of("token", "access_token", "id_token", "refresh_token",
			"auth_token", "api_key", "apikey", "client_secret", "password", "passwd", "pwd", "secret", "sig", "signature",
			"x-amz-signature", "x-amz-credential", "x-amz-security-token", "x-goog-signature", "x-goog-credential", "jwt");

	/** A URL token's start, as {@link UrlCredentials} finds one: a scheme not preceded by a scheme character, then {@code ://}. */
	private static final Pattern URL_START = Pattern.compile("(?<![A-Za-z0-9+.\\-])[A-Za-z][A-Za-z0-9+.\\-]*://");

	/** One parameter of a URL tail: group 1 is its name. */
	private static final Pattern PARAMETER = Pattern.compile("[?&;#]([A-Za-z0-9._~%+-]+)=");

	/** Whether {@code v} carries a credential by any of the three tests of FDAW-35 3.4. */
	public static boolean carriesCredential(String v) {
		if (null == v || v.isEmpty()) return false;
		// 1. userinfo: the encoded shape, and D2a's pass-3 rule over the whole value (a raw URL inside a pkg: string)
		if (UrlCredentials.carriesCredential(v) || UrlCredentials.stripUserinfo(v) != v) return true;
		// 2. a credential parameter in a URL, raw
		if (namesCredentialParameter(v)) return true;
		// 3. the same, decoded once
		return v.indexOf('%') >= 0 && namesCredentialParameter(BomLinkIndex.decodeFragment(v));
	}

	/** Whether a query or fragment parameter of any URL token of {@code v} is named in {@link #CREDENTIAL_PARAMETERS}. */
	static boolean namesCredentialParameter(String v) {
		Matcher url = URL_START.matcher(v);
		int from = 0;
		// a URL token inside a tail ends where that tail ends, so its parameters are already read: resume after the
		// tail, which keeps the scan linear in the input
		while (from < v.length() && url.find(from)) {
			int start = url.end();
			int end = tailEnd(v, start);
			Matcher p = PARAMETER.matcher(v).region(start, end);
			while (p.find()) {
				String name = BomLinkIndex.decodeFragment(p.group(1)).toLowerCase(Locale.ROOT);
				if (CREDENTIAL_PARAMETERS.contains(name)) return true;
			}
			from = Math.max(end, start);
		}
		return false;
	}

	/** The end of a URL tail: the first whitespace or space character, {@code <}, {@code >} or {@code "}, else the end. */
	private static int tailEnd(String v, int from) {
		for (int i = from; i < v.length(); i++) {
			char c = v.charAt(i);
			if (Character.isWhitespace(c) || Character.isSpaceChar(c) || '<' == c || '>' == c || '"' == c) return i;
		}
		return v.length();
	}
}
