/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;

/**
 * The issuer override rule shared by VEX and SAFETY_CONTEXT imports (SAFE-1 REQ-103): an override
 * that lowers trust is always applied, for users and keys alike, since it only makes the import more
 * cautious; one that raises trust is applied only when the uploading credential holds Finding
 * Analysis write at the import's target, otherwise the binding's class is used. Trust order:
 * THIRD_PARTY &lt; VENDOR &lt; SELF. Pure.
 */
public final class ImportIssuerPolicy {

	/** The issuer class the import runs with, and what became of the override. */
	public record IssuerDecision(IssuerClass effective, ImportOverrideOutcome outcome) {}

	private ImportIssuerPolicy() {}

	public static IssuerDecision decide(IssuerClass binding, IssuerClass override, boolean fawAtTarget) {
		if (override == null) return new IssuerDecision(binding, ImportOverrideOutcome.NONE);
		if (override == binding) return new IssuerDecision(binding, ImportOverrideOutcome.UNCHANGED);
		if (trust(override) < trust(binding)) return new IssuerDecision(override, ImportOverrideOutcome.LOWERED);
		if (fawAtTarget) return new IssuerDecision(override, ImportOverrideOutcome.RAISED);
		return new IssuerDecision(binding, ImportOverrideOutcome.IGNORED);
	}

	/** THIRD_PARTY 0, VENDOR 1, SELF 2; an unknown (null) class ranks as THIRD_PARTY. */
	static int trust(IssuerClass c) {
		if (c == null) return 0;
		return switch (c) {
			case THIRD_PARTY -> 0;
			case VENDOR -> 1;
			case SELF -> 2;
		};
	}
}
