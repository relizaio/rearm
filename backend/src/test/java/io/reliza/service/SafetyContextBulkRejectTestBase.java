/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.OrganizationData;
import io.reliza.model.ProposalStatus;
import io.reliza.model.RelizaObject;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.service.SafetyContextImportTestBase.Asset;

/**
 * Helpers of the SAFE-8 bulk reject tests (architecture-5 4.2, i16 to i23, i36): row snapshots and
 * the per-row assertions every case makes on rejected and unchanged rows, two-org users, and
 * uploads with a fixed artifact uuid.
 */
abstract class SafetyContextBulkRejectTestBase extends SafetyContextReviewTestBase {

	static final String REASON = "wrong upload";

	@Autowired GetOrganizationService getOrganizationService;

	/** What a row looked like before a call: status, revision and number of audit rows. */
	record Snap(ProposalStatus status, int revision, int audits) {}

	Map<UUID, Snap> snap(UUID... ids) {
		Map<UUID, Snap> out = new HashMap<>();
		for (UUID id : ids) out.put(id, new Snap(stored(id).getStatus(), revision(id), auditRows(id)));
		return out;
	}

	Map<UUID, Snap> snap(List<UUID> ids) {
		return snap(ids.toArray(new UUID[0]));
	}

	/**
	 * The row was rejected by the call of {@code caller}: status, reason, actedBy, batch and kind
	 * stored; revision + 1 with one new audit row; the who-updated keys name the caller, MANUAL.
	 */
	void assertRejected(UUID id, Snap before, UUID caller, String reason, UUID batch, RejectKind kind) {
		SafetyContextProposalData d = stored(id);
		assertEquals(ProposalStatus.REJECTED, d.getStatus(), "status of " + id);
		assertEquals(reason, d.getRejectReason(), "rejectReason of " + id);
		assertEquals(caller, d.getActedBy(), "actedBy of " + id);
		assertNotNull(d.getActedAt(), "actedAt of " + id);
		assertNotNull(batch, "batch of the call");
		assertEquals(batch, d.getRejectBatch(), "rejectBatch of " + id);
		assertEquals(kind, d.getRejectKind(), "rejectKind of " + id);
		assertEquals(before.revision() + 1, revision(id), "revision of " + id);
		assertEquals(before.audits() + 1, auditRows(id), "one new audit row for " + id);
		Map<String, Object> rd = recordData(id);
		assertEquals(caller.toString(), String.valueOf(rd.get("lastUpdatedBy")), "lastUpdatedBy of " + id);
		assertEquals(ProgrammaticType.MANUAL.name(), String.valueOf(rd.get("createdType")), "createdType of " + id);
	}

	/** The row was not touched by the call: same status and revision, no new audit row, no batch. */
	void assertUnchanged(UUID id, Snap before) {
		SafetyContextProposalData d = stored(id);
		assertEquals(before.status(), d.getStatus(), "status of " + id);
		assertEquals(before.revision(), revision(id), "revision of " + id);
		assertEquals(before.audits(), auditRows(id), "no new audit row for " + id);
		assertNull(d.getRejectBatch(), "rejectBatch of " + id);
	}

	void assertAllUnchanged(Map<UUID, Snap> before) {
		before.forEach(this::assertUnchanged);
	}

	/** The batch of a result, null when it has none. */
	static UUID batchOf(Map<String, Object> result) {
		Object b = result.get("batch");
		return b == null ? null : UUID.fromString(b.toString());
	}

	/** The only error message of a refused call. */
	static String error(ExecutionResult r) {
		assertFalse(r.getErrors().isEmpty(), "the call must be refused");
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		return r.getErrors().get(0).getMessage();
	}

	/** {@code n} distinct purls, one per asset of a test document. */
	static List<String> purls(int n) {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		List<String> out = new ArrayList<>();
		for (int i = 0; i < n; i++) out.add("pkg:generic/acme/part-" + tag + "-" + i + "@1.0.0");
		return out;
	}

	/** One asset per purl, each with its own ref id, at {@code level}. */
	static String docOf(List<String> purls, String level) {
		List<Asset> assets = new ArrayList<>();
		String tag = UUID.randomUUID().toString().substring(0, 8);
		for (int i = 0; i < purls.size(); i++) assets.add(asset("a" + i + "-" + tag, purls.get(i), level));
		return doc(assets);
	}

	/**
	 * Uploads {@code json} on {@code on} under the fixed artifact uuid {@code artifact} (an in-place
	 * new version of an artifact keeps its uuid), staging at each of {@code targets}.
	 */
	ImportSummary dispatch(World w, UUID artifact, ReleaseData on, String json, ImportAuthority authority,
			WhoUpdated wu, MatchCandidate... targets) throws Exception {
		when(scopeTargetResolver.targets(eq(w.orgUuid), any(), any(), eq(on.getUuid()))).thenReturn(List.of(targets));
		ArtifactDto dto = ArtifactDto.builder().importScope(targets[0].scope()).build();
		return handler.dispatch(artifact, dto, on, ImportOrigin.of(ArtifactBelongsTo.RELEASE, on, null, Set.of()),
			json.getBytes(StandardCharsets.UTF_8), authority, wu);
	}

	/** The uuids of the proposals stored on {@code release} with {@code status}. */
	List<UUID> uuidsOn(UUID org, UUID release, ProposalStatus status) {
		return proposalsOn(org, release).stream().filter(p -> p.getStatus() == status)
			.map(SafetyContextProposalData::getUuid).toList();
	}

	/** {@code user}, already a member of {@code w1}'s org, made a member of {@code w2}'s org too. */
	void joinOrg(User user, World w2) {
		userService.addUserToOrg(user.getUuid(), w2.orgUuid, WU);
	}

	/** A grant at ORGANIZATION scope of {@code org} with the functions passed explicitly. */
	void orgGrant(User user, UUID org, PermissionType type, List<PermissionFunction> functions) {
		userService.setUserPermission(user.getUuid(), org, PermissionScope.ORGANIZATION, org, type, functions, null, WU);
	}

	/** Whether {@code user} passes (function, call type) at ORGANIZATION scope of {@code org}. */
	boolean orgAuthorized(UserData user, UUID org, PermissionFunction function, CallType ct) {
		OrganizationData od = getOrganizationService.getOrganizationData(org).orElseThrow();
		return authorizationService.isUserAuthorizedForObject(user, function, PermissionScope.ORGANIZATION, org,
			List.of((RelizaObject) od), ct);
	}
}
