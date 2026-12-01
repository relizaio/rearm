/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.UUID;

/**
 * The calling credential itself (SAFE-1 REQ-115): a user's uuid, or a key's own uuid for every key
 * kind (a USER key's, never its owner's; for a CLI browser-login session, the key the session is
 * bound to). Carries no secret.
 */
public record ImportCredential(ImportPrincipal kind, UUID uuid) {

	/** No principal: tests, and the credential-less system importers. */
	public static final ImportCredential NONE = new ImportCredential(ImportPrincipal.NONE, null);
}
