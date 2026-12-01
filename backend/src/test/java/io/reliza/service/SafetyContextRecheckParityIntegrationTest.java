/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.UserPermission.PermissionFunction;

/**
 * SAFE-3 4.2 i23 (d10, REQ-306, REQ-309): a recheck equals an import against the settled inventory.
 * Two organizations built alike: org A uploads the case's document on a settled inventory, org B
 * uploads it while the reconcile is queued, then settles and rechecks. B's row must equal A's on
 * status, match, gate rule, level change, compared-with, conflict flag and notes (B carries
 * RECHECKED_AFTER_RECONCILE in addition), and B has an ACTIVE record exactly when A has.
 */
class SafetyContextRecheckParityIntegrationTest extends SafetyContextRecheckTestBase {

	/** The cases of i23, by the outcome row of 3.6 they exercise. */
	enum Case {
		/** SELF NEW by a FAW holder. */
		O1,
		/** SELF Class B over an ACTIVE COMPONENT Class C. */
		O3,
		/** SELF by a key without FAW. */
		O8,
		/** SELF NEW in import mode STAGE. */
		O11,
		/** THIRD_PARTY. */
		O5
	}

	@ParameterizedTest
	@EnumSource(Case.class)
	void i23_recheckEqualsImport(Case c) throws Exception {
		World a = world(newOrg());
		settle(a, PUMP);
		World b = world(newOrg());
		settle(b, PUMP);
		SafetyContextProposalData imported = run(a, c, false);
		SafetyContextProposalData rechecked = run(b, c, true);

		String at = c.name() + ": ";
		assertEquals(imported.getStatus(), rechecked.getStatus(), at + "status");
		assertEquals(imported.getMatchStatus(), rechecked.getMatchStatus(), at + "match status");
		assertEquals(imported.getGateRule(), rechecked.getGateRule(), at + "gate rule");
		assertEquals(imported.getLevelChange(), rechecked.getLevelChange(), at + "level change");
		assertEquals(imported.getComparedWith(), rechecked.getComparedWith(), at + "compared with");
		assertEquals(imported.isConflictFlag(), rechecked.isConflictFlag(), at + "conflict flag");
		Set<Note> expected = new HashSet<>(imported.getNotes());
		expected.add(Note.RECHECKED_AFTER_RECONCILE);
		assertEquals(expected, new HashSet<>(rechecked.getNotes()), at + "notes");
		assertEquals(activeAt(imported).filter(r -> imported.getUuid().equals(r.getProposalUuid())).isPresent(),
			activeAt(rechecked).filter(r -> rechecked.getUuid().equals(r.getProposalUuid())).isPresent(),
			at + "an ACTIVE record exactly when the import made one");
	}

	/**
	 * Runs the case on {@code w}: its precondition on the settled inventory, then the case's upload
	 * (while pending, settled after and rechecked, when {@code viaRecheck}). Returns the case's row.
	 */
	private SafetyContextProposalData run(World w, Case c, boolean viaRecheck) throws Exception {
		Principal holder = fawUser(w);
		if (c == Case.O3) upload(w, holder, doc(pumpAt("class-c")));
		Principal uploader = c == Case.O8
			? principal("key without FAW", w, usableFreeformKey(w, componentGrant(w, PermissionFunction.RESOURCE)))
			: holder;
		String level = c == Case.O3 ? "class-b" : "class-c";
		ImportMode mode = c == Case.O11 ? ImportMode.STAGE : null;
		ArtifactBelongsTo binding = c == Case.O5 ? null : ArtifactBelongsTo.RELEASE;
		if (viaRecheck) pending(w, PUMP);
		upload(w, uploader, doc(pumpAt(level)), AnalysisScope.COMPONENT, binding,
			mode, UUID.randomUUID());
		SafetyContextProposalData row = rowsBy(w, uploader.wu().getLastUpdatedBy()).stream()
			.filter(p -> level.equals(p.getLevelRaw())).findFirst().orElseThrow();
		if (viaRecheck) {
			assertWaiting(row);
			settle(w, PUMP);
			recheck.recheckRelease(w.org(), w.release());
		}
		SafetyContextProposalData after = reread(row);
		assertTrue(after.getMatchStatus() != null, c + ": a match status");
		return after;
	}
}
