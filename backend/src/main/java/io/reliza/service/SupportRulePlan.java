/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Objects;
import java.util.Set;

import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportClaimConflict;
import io.reliza.model.SupportData;
import io.reliza.model.SupportState;

/**
 * What the overlay rule pass does to one key's support row (FDAW-20 3.9 items 4 to 6), pure: given the stored
 * row and the key's SUPPORT winner, the request the pass sends and the rule ref it stores, or null when it
 * writes nothing. A row that is not rule-owned ({@link SupportData#ruleOwned}) is never written; an absent row
 * is created only by a winner; an equal row writes nothing. A winner whose value contradicts itself (FDAW-161 3.4
 * item 4, {@link #contradicts}: a rule stored with the pair before the save refused it) writes nothing either: the
 * row is left as it is, and the key does not fall through to a lower SUPPORT rule.
 */
final class SupportRulePlan {

	/** The audit reason of a withdrawal (3.12); nothing of it enters {@code support_data}. */
	static final String WITHDRAWAL_REASON = SbomComponentOverlayService.RULE_REMOVAL_REASON;

	/** One write: the request and the {@code rule} argument of {@code setSbomComponentSupportByRule}. */
	record Step(SupportAttestationRequest request, OverlayRuleRef rule) {}

	private SupportRulePlan() {}

	/** The pass's write for a key whose stored support row is {@code stored} and SUPPORT winner {@code winner}. */
	static Step plan(SupportData stored, SbomOverlayRule winner) {
		if (!SupportData.ruleOwned(stored)) return null;
		if (null != winner) {
			if (contradicts(winner)) return null;
			if (null != stored && equalToWinner(stored, winner)) return null;
			return write(stored, winner);
		}
		if (null == stored || SupportState.WITHDRAWN == stored.state()) return null;
		return withdrawal(stored);
	}

	/**
	 * FDAW-161 3.4 item 4: the winner's value sets the level actively maintained with the end-of-support reason
	 * community project, which {@link #plan} never writes. True only for a rule stored before the save refused the
	 * pair; the pass counts such keys for its warning.
	 */
	static boolean contradicts(SbomOverlayRule winner) {
		OverlayRuleValue v = null == winner ? null : winner.getValueSpec();
		return null != v && SupportClaimConflict.contradicts(v.levelOfSupport(), v.endOfSupportUnknown());
	}

	/**
	 * 3.9 item 6: the stored row equals what {@code winner} would write, on state, level, justification (blank
	 * read as absent), the end-of-support unknown's presence, code and text, and the rule ref's uuid and
	 * version. {@code assessedAt}, the unknown's {@code assertedAt} and {@code party} are not compared.
	 */
	static boolean equalToWinner(SupportData stored, SbomOverlayRule winner) {
		OverlayRuleValue v = winner.getValueSpec();
		JustifiedUnknown u = stored.endOfSupportUnknown();
		boolean unknownEqual = null == u
				? null == v.endOfSupportUnknown()
				: u.code() == v.endOfSupportUnknown() && Objects.equals(blankToNull(u.text()),
						blankToNull(v.endOfSupportUnknownText()));
		OverlayRuleRef ref = stored.rule();
		return SupportState.ATTESTED == stored.state()
				&& stored.levelOfSupport() == v.levelOfSupport()
				&& Objects.equals(blankToNull(stored.justification()), blankToNull(v.justification()))
				&& unknownEqual
				&& null != ref && winner.getUuid().equals(ref.rule()) && winner.getVersion() == ref.version();
	}

	/** The ref the pass stores for {@code winner}. */
	static OverlayRuleRef refOf(SbomOverlayRule winner) {
		return new OverlayRuleRef(OverlayRuleField.SUPPORT, winner.getUuid(), winner.getVersion(), winner.getName());
	}

	/** {@code rule pass: SUPPORT <name> v<version>} (3.12). */
	static String writeReason(SbomOverlayRule winner) {
		return SbomOverlayRuleService.WRITE_REASON_PREFIX + OverlayRuleField.SUPPORT.name() + " " + winner.getName()
				+ " v" + winner.getVersion();
	}

	/**
	 * 3.9 item 5, the write: the winner's level, {@code ATTESTED} (an omitted state is preserved, so a
	 * withdrawn row would stay withdrawn), its justification or {@code ""} (never null, so the level-change
	 * guard never refuses, and {@code ""} clears an earlier basis), {@code assessedAt} the rule's
	 * {@code valueChangedDate} (when a person last stated the value, item 10), its unknown, and the clear of a
	 * stored unknown when the winner has none (with the reason a clear needs).
	 */
	private static Step write(SupportData stored, SbomOverlayRule winner) {
		OverlayRuleValue v = winner.getValueSpec();
		JustifiedUnknownInput unknown = null == v.endOfSupportUnknown() ? null
				: new JustifiedUnknownInput(v.endOfSupportUnknown(), v.endOfSupportUnknownText());
		boolean clearUnknown = null == unknown && null != stored && null != stored.endOfSupportUnknown();
		SupportAttestationRequest request = new SupportAttestationRequest(v.levelOfSupport(), SupportState.ATTESTED,
				null, null == v.justification() ? "" : v.justification(), winner.getValueChangedDate(), null, null,
				null, null, Set.of(), writeReason(winner), unknown, clearUnknown);
		return new Step(request, refOf(winner));
	}

	/**
	 * 3.9 item 5, the withdrawal: {@code WITHDRAWN} and nothing else, so the level, its basis and its date are
	 * kept and no text of the pass enters {@code support_data}; the reason goes on the audit row; the stored
	 * rule ref is kept.
	 */
	private static Step withdrawal(SupportData stored) {
		SupportAttestationRequest request = new SupportAttestationRequest(null, SupportState.WITHDRAWN, null, null,
				null, null, null, null, null, Set.of(), WITHDRAWAL_REASON, null, false);
		return new Step(request, stored.rule());
	}

	private static String blankToNull(String s) {
		return null == s || s.isBlank() ? null : s;
	}
}
