/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * A package of a release's Safety Context view as the view's package count judges it (SAFE-70 d2, d15),
 * for a given caller.
 */
public enum SafetyPackageState {
	/** Every counted component release holding the package declares it with an ACTIVE level of its own. */
	DECLARED,
	/** A counted component release holding the package, whose level read was not cut, does not declare it. */
	UNDECLARED,
	/**
	 * The view does not count the package: it sits only in releases the caller may not read, past the view
	 * limit or in product releases, or only a release whose level read was cut leaves it uncovered.
	 */
	NOT_COUNTED
}
