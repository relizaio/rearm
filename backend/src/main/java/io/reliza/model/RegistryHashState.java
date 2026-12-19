/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * The state of one package registry hash lookup (FDAW-168 3.3), stored by name in {@code registry_hashes.state}.
 * Forward-only: only the lookup mutation moves NOT_FOUND and FAILED rows back to due (attempts reset), and FOUND,
 * AMBIGUOUS, TOO_LARGE and MISMATCH are never queued again.
 */
public enum RegistryHashState {
	/** Queued; due now. */
	PENDING,
	/** The file was downloaded and every digest the registry publishes matched; {@code hashes} is set. Never again. */
	FOUND,
	/** The registry answered 404 for the version or the file; +7 days, at most 3 attempts. */
	NOT_FOUND,
	/** A pypi version with more than one file and no {@code file_name} qualifier; never again. */
	AMBIGUOUS,
	/** The metadata or the file was over its cap; never again. */
	TOO_LARGE,
	/** A published digest did not equal the digest of the served file; never served, never again. */
	MISMATCH,
	/** Network, deadline, 5xx, 429, redirect, unparseable answer or a refused URL; backoff, at most 8 attempts. */
	FAILED;

	/** NOT_FOUND rows stop being due after this many attempts. */
	public static final int NOT_FOUND_MAX_ATTEMPTS = 3;
	/** FAILED rows stop being due after this many attempts. */
	public static final int FAILED_MAX_ATTEMPTS = 8;
}
