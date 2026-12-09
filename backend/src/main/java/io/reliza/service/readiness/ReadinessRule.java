/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

/**
 * One readiness rule (FDAW-16 3.2, FDAW-73 3.9). A rule reads its context only: no injected field, no constructor
 * argument but its own constants. It throws when it cannot evaluate; the service turns that into an ERROR row.
 */
public interface ReadinessRule {

	String id();

	String label();

	ReadinessSeverity severity();

	/** The evaluation order; ten times the rule's row number. */
	int order();

	ReadinessRow evaluate(ReadinessContext ctx);
}
