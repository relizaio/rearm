/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.Branch;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.dto.SafetyContextDecisionContextWebDto;
import io.reliza.model.dto.SafetyContextDecisionContextWebDto.BaselineDetail;
import io.reliza.model.dto.SafetyContextDtoReflection;
import io.reliza.model.dto.SafetyContextEntryWebDto;
import io.reliza.model.dto.SafetyContextEntryWebDto.Kind;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;

/**
 * SAFE-8 decision context access (architecture-5 section 4.2, i13 to i15): the LEVEL_ONLY
 * keep-list, the gate, and the source release of a baseline whose upload release was deleted.
 */
class SafetyContextDecisionContextAccessIntegrationTest extends SafetyContextDecisionContextTestBase {

	private static final String FIELD = "getSafetyContextDecisionContext";

	/**
	 * i13 (REQ-802, F-4): the baseline is an ORG-scope Class C uploaded on a release of another
	 * component K2, accepted MANUAL with a comment, every other stored field then filled with a
	 * non-default value; the caller holds read and write at component K only (the proposal's scope
	 * target). The data fetcher method is called directly (with a signed-in security context) so the
	 * reflection check runs over the Java DTO the resolver returns, not over a GraphQL map: every
	 * declared field outside LEVEL_ONLY_FIELDS is null, or false for a primitive boolean. i26: the
	 * baseline has sourceRedacted true, and both entries have NOT_VISIBLE exactly when sourceRedacted.
	 */
	@Test
	void i13LevelOnlyKeepList() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		UUID k2 = w.component(w.orgUuid);
		Branch k2Main = w.mainOf(k2);
		ReleaseData r2 = w.release(k2, k2Main, "2.0.0", PUMP);
		UserData a = reload(w.member());
		SafetyContextProposalData orgLevel = stage(w, r2, AnalysisScope.ORG, w.orgUuid, PUMP, "class-c");
		SafetyContextRecordData accepted = accepted(a, orgLevel.getUuid(), "org-wide class c");
		SafetyContextRecordData filled = filledAsStored(accepted);
		service.saveRecord(filled, WU);
		SafetyContextProposalData p = stage(w, r, AnalysisScope.COMPONENT, w.component, PUMP, "class-b");
		UserData caller = w.user(PermissionScope.COMPONENT, w.component, READ_WRITE);

		signIn(caller);
		SafetyContextDecisionContextWebDto ctx = fetcher.getDecisionContext(p.getUuid());
		assertEquals(LevelChange.DOWNGRADE, ctx.getLevelChange());
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, ctx.getComparedWith());
		assertEquals(BaselineDetail.LEVEL_ONLY, ctx.getBaselineDetail());
		SafetyContextEntryWebDto b = ctx.getBaseline();
		assertEquals(Kind.RECORD, b.getKind());
		assertEquals(w.orgUuid, b.getOrg());
		assertEquals(AnalysisScope.ORG, b.getScope());
		assertEquals(PUMP, b.getComponentPurl());
		assertEquals(accepted.getSchemeKey(), b.getSchemeKey());
		assertEquals(accepted.getLevelRaw(), b.getLevelRaw());
		assertEquals("Class C", b.getLevelNormalized());
		assertEquals(accepted.getLevelRank(), b.getLevelRank());
		assertEquals(RecordStatus.ACTIVE, b.getRecordStatus());
		assertEquals(AcceptedVia.MANUAL, b.getAcceptedVia());
		assertEquals(accepted.getAcceptedAt().toString(), b.getAcceptedAt());
		assertEquals(SourceReleaseState.NOT_VISIBLE, b.getSourceReleaseState());
		// i26: sourceRedacted joins the keep-list with the value true.
		assertEquals(Boolean.TRUE, b.getSourceRedacted());
		assertOneSignal(b, "i13 baseline");
		assertOneSignal(ctx.getProposal(), "i13 proposal");
		SafetyContextDtoReflection.assertKeepListNamesDeclaredFields();
		SafetyContextDtoReflection.assertOnlyKeepListSet(b);
	}

	/**
	 * {@code stored} with every field set to a non-default value except those its identity, level,
	 * status and acceptance need to stay the ACTIVE baseline of the line: any copied field would show.
	 */
	private static SafetyContextRecordData filledAsStored(SafetyContextRecordData stored) {
		SafetyContextRecordData f = SafetyContextDtoReflection.fillEveryField(new SafetyContextRecordData());
		f.setUuid(stored.getUuid());
		f.setOrg(stored.getOrg());
		f.setScope(stored.getScope());
		f.setScopeUuid(stored.getScopeUuid());
		f.setComponentPurl(stored.getComponentPurl());
		f.setSchemeKey(stored.getSchemeKey());
		f.setBlueprintRefId(stored.getBlueprintRefId());
		f.setAssetRefId(stored.getAssetRefId());
		f.setLevelRaw(stored.getLevelRaw());
		f.setLevelNormalized(stored.getLevelNormalized());
		f.setLevelRank(stored.getLevelRank());
		f.setLevelNote(stored.getLevelNote());
		f.setReleaseUuid(stored.getReleaseUuid());
		f.setReleaseComponent(stored.getReleaseComponent());
		f.setStatus(RecordStatus.ACTIVE);
		f.setSupersededBy(null);
		f.setAcceptedVia(AcceptedVia.MANUAL);
		f.setAcceptedAt(stored.getAcceptedAt());
		return f;
	}

	/**
	 * i14 (REQ-801): a caller who can neither list nor read the proposal and an unknown uuid get the
	 * same NOT_FOUND text and no data; a caller with read and write on the upload release only, for
	 * a COMPONENT-scope proposal (listable, not readable at its scope, F-2), gets the scope text; an
	 * ACCEPTED proposal is refused with the not-pending text.
	 */
	@Test
	void i14Gate() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0", PUMP);
		SafetyContextProposalData p = stage(w, r, AnalysisScope.COMPONENT, w.component, PUMP, "class-b");
		UUID otherComponent = w.component(w.orgUuid);
		UserData stranger = w.user(PermissionScope.COMPONENT, otherComponent, READ_WRITE);

		String unlistable = refusal(context(stranger, p.getUuid()), FIELD);
		String unknown = refusal(context(stranger, UUID.randomUUID()), FIELD);
		UserData writer = w.orgWriter();
		String unknownToWriter = refusal(context(writer, UUID.randomUUID()), FIELD);

		UserData releaseOnly = w.user(PermissionScope.RELEASE, r.getUuid(), READ_WRITE);
		String scopeRefusal = refusal(context(releaseOnly, p.getUuid()), FIELD);

		service.accept(p.getUuid(), null, null, WU);
		String notPending = refusal(context(writer, p.getUuid()), FIELD);

		// Every refusal is collected first, so one wrong text does not hide the others.
		assertAll(
			() -> assertEquals(unknown, unlistable, "an unlistable row answers as an unknown uuid"),
			() -> assertEquals(NOT_FOUND, unlistable, "unlistable"),
			() -> assertEquals(NOT_FOUND, unknown, "unknown uuid"),
			() -> assertEquals(NOT_FOUND, unknownToWriter, "unknown uuid, org writer"),
			() -> assertEquals("You need Finding Analysis read and write at the COMPONENT scope to decide this level",
				scopeRefusal),
			() -> assertEquals("Safety context proposal is not pending (was ACCEPTED)", notPending));
	}

	/**
	 * i15 (REQ-811): a COMPONENT-scope baseline whose upload release is deleted after acceptance: an
	 * org-wide reader sees FULL with DELETED, a reader at the component only sees FULL with
	 * NOT_VISIBLE; neither gets a component name. i26: NOT_VISIBLE exactly when sourceRedacted.
	 */
	@Test
	void i15DeletedSourceRelease() throws Exception {
		World w = new World();
		ReleaseData r1 = w.release("1.0.0", PUMP);
		ReleaseData r2 = w.release("1.0.1", PUMP);
		SafetyContextProposalData c = stage(w, r1, AnalysisScope.COMPONENT, w.component, PUMP, "class-c");
		SafetyContextRecordData record = accepted(w.orgWriter(), c.getUuid(), "c");
		SafetyContextProposalData p = stage(w, r2, AnalysisScope.RELEASE, r2.getUuid(), PUMP, "class-b");
		jdbc.update("DELETE FROM rearm.releases WHERE uuid = ?", r1.getUuid());

		UserData orgReader = w.user(PermissionScope.ORGANIZATION, w.orgUuid, READ);
		Map<String, Object> ctx = contextOf(context(orgReader, p.getUuid()));
		assertEquals(BaselineDetail.FULL.name(), ctx.get("baselineDetail"));
		Map<String, Object> b = baselineOf(ctx);
		assertEquals(record.getUuid().toString(), b.get("uuid"));
		assertEquals(SourceReleaseState.DELETED.name(), b.get("sourceReleaseState"));
		assertNull(b.get("sourceComponentName"));
		assertEquals(Boolean.FALSE, b.get("sourceRedacted"));
		assertOneSignal(b, "i15 org-wide baseline");
		assertOneSignal(proposalOf(ctx), "i15 org-wide proposal");

		UserData componentReader = w.user(PermissionScope.COMPONENT, w.component, READ_WRITE);
		ctx = contextOf(context(componentReader, p.getUuid()));
		assertEquals(BaselineDetail.FULL.name(), ctx.get("baselineDetail"));
		b = baselineOf(ctx);
		assertEquals(record.getUuid().toString(), b.get("uuid"));
		assertEquals(SourceReleaseState.NOT_VISIBLE.name(), b.get("sourceReleaseState"));
		assertNull(b.get("sourceComponentName"));
		// i26: the deleted release is readable only org-wide, so the component reader's baseline is redacted.
		assertEquals(Boolean.TRUE, b.get("sourceRedacted"));
		assertOneSignal(b, "i15 component-reader baseline");
		assertOneSignal(proposalOf(ctx), "i15 component-reader proposal");
	}
}
