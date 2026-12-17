/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.service.ReleaseReferenceService;

/**
 * The read side of the release reference GraphQL tests (TPF-306, design 3.7 and 3.8): the three queries through the
 * executor, links written through the service as a writer of both ends would, and the users the visibility rows
 * need. The scan limit is restored after every test.
 */
abstract class ReleaseReferenceReadTestBase extends ReleaseReferenceTestBase {

	static final String OF_SOURCE = "query($r: ID!, $s: ReleaseReferenceStatus) { releaseReferencesOfSource("
			+ "releaseUuid: $r, status: $s) { " + LINK_FIELDS + " } }";
	static final String OF_SOURCE_DEFAULT = "query($r: ID!) { releaseReferencesOfSource(releaseUuid: $r) { "
			+ LINK_FIELDS + " } }";
	static final String OF_SOURCE_BRANCH = "query($b: ID!, $s: ReleaseReferenceStatus) {"
			+ " releaseReferencesOfSourceBranch(branchUuid: $b, status: $s) { " + LINK_FIELDS + " } }";
	static final String TO_RELEASE = "query($r: ID!, $t: ReleaseReferenceType!) { releaseReferencesToRelease("
			+ "releaseUuid: $r, type: $t) { " + LINK_FIELDS + " } }";
	static final String TO_COMPONENT = "query($c: ID!, $t: ReleaseReferenceType!, $l: Int, $o: Int) {"
			+ " releaseReferencesToComponent(componentUuid: $c, type: $t, limit: $l, offset: $o) { references { "
			+ LINK_FIELDS + " } hasMore } }";
	static final String TO_COMPONENT_DEFAULT = "query($c: ID!, $t: ReleaseReferenceType!) {"
			+ " releaseReferencesToComponent(componentUuid: $c, type: $t) { references { " + LINK_FIELDS
			+ " } hasMore } }";

	static final String SEALED = "System is sealed";

	@AfterEach
	void restoreScanLimit() {
		setScanLimit(ReleaseReferenceService.SCAN_LIMIT);
	}

	void setScanLimit(int limit) {
		ReleaseReferenceService target = AopTestUtils.getUltimateTargetObject(releaseReferenceService);
		ReflectionTestUtils.invokeMethod(target, "setScanLimitForTests", limit);
	}

	// ---------- links, as the service writes them ----------

	UUID pinLink(UUID org, UUID source, UUID sourceComponent, ReleaseReferenceType type, UUID targetComponent,
			UUID targetRelease) {
		return releaseReferenceService.create(org, new ReleaseReferenceInput(source, null, null, type, targetComponent,
				targetRelease, null, null, null), sourceComponent, WU).uuid();
	}

	UUID rangeLink(UUID org, UUID source, UUID sourceComponent, UUID targetComponent, String range) {
		return releaseReferenceService.create(org, new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				targetComponent, null, range, null, null), sourceComponent, WU).uuid();
	}

	// ---------- users ----------

	/** A member of {@code org} with an organization ADMIN grant. */
	UserData admin(UUID org) throws RelizaException {
		return orgUser(org, PermissionType.ADMIN);
	}

	/** A member of {@code org} with one organization-wide grant of {@code type}. */
	UserData orgUser(UUID org, PermissionType type) throws RelizaException {
		String tag = suffix();
		User u = userService.createUser("TPF306 org " + tag, "tpf306-org-" + tag + "@release-references.io", true,
				List.of(org), "tpf306-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org, PermissionScope.ORGANIZATION, org, type,
				List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** {@code u} with one more grant, read again. */
	UserData granted(UserData u, UUID org, PermissionScope scope, UUID object, PermissionType type)
			throws RelizaException {
		userService.setUserPermission(u.getUuid(), org, scope, object, type, List.of(PermissionFunction.RESOURCE), null,
				WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	// ---------- the queries ----------

	ExecutionResult ofSource(UUID release, String status) {
		Map<String, Object> vars = new HashMap<>();
		vars.put("r", release.toString());
		if (null != status) vars.put("s", status);
		return dgsQueryExecutor.execute(OF_SOURCE, vars);
	}

	ExecutionResult ofSourceBranch(UUID branch, String status) {
		Map<String, Object> vars = new HashMap<>();
		vars.put("b", branch.toString());
		if (null != status) vars.put("s", status);
		return dgsQueryExecutor.execute(OF_SOURCE_BRANCH, vars);
	}

	List<Map<String, Object>> ofSourceBranchLinks(UUID branch, String status) {
		return links(ofSourceBranch(branch, status), "releaseReferencesOfSourceBranch");
	}

	// ---------- branch links and the releases they resolve to (TPF-352) ----------

	/** A release of {@code component} on {@code branch}, at {@code lifecycle}, created {@code minutes} after a fixed instant. */
	UUID releaseAt(UUID org, UUID component, UUID branch, String version, ReleaseLifecycle lifecycle, int minutes)
			throws RelizaException {
		UUID release = releaseOn(org, component, branch, version);
		setLifecycle(release, lifecycle);
		jdbc.update("UPDATE rearm.releases SET created_date = TIMESTAMPTZ '2026-01-01 00:00:00+00' + ? * INTERVAL '1 minute'"
				+ " WHERE uuid = ?", minutes, release);
		return release;
	}

	void setLifecycle(UUID release, ReleaseLifecycle lifecycle) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{lifecycle}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", lifecycle.name(), release);
	}

	/** A link from a branch to a pin (target release) or a range, written through the service. */
	UUID branchLink(UUID org, UUID branch, UUID sourceComponent, ReleaseReferenceMinLifecycle minLifecycle,
			UUID targetComponent, UUID targetRelease, String range) {
		return releaseReferenceService.create(org, branchInput(branch, minLifecycle, ReleaseReferenceType.DESCRIBES,
				targetComponent, targetRelease, range, null, null), sourceComponent, WU).uuid();
	}

	/** The uuid of an object field of an answer ({@code source}, {@code supersededBy}), or null. */
	@SuppressWarnings("unchecked")
	static UUID uuidField(Map<String, Object> link, String field) {
		Map<String, Object> o = (Map<String, Object>) link.get(field);
		return null == o ? null : UUID.fromString((String) o.get("uuid"));
	}

	ExecutionResult toRelease(UUID release, String type) {
		return dgsQueryExecutor.execute(TO_RELEASE, Map.of("r", release.toString(), "t", type));
	}

	ExecutionResult toComponent(UUID component, String type, Integer limit, Integer offset) {
		Map<String, Object> vars = new HashMap<>();
		vars.put("c", component.toString());
		vars.put("t", type);
		if (null != limit) vars.put("l", limit);
		if (null != offset) vars.put("o", offset);
		return dgsQueryExecutor.execute(TO_COMPONENT, vars);
	}

	/** The links of a list answer that must succeed. */
	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> links(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		List<Map<String, Object>> answer = (List<Map<String, Object>>) ((Map<String, Object>) r.getData()).get(field);
		assertTrue(null != answer, "an answer for " + field);
		return answer;
	}

	List<Map<String, Object>> ofSourceLinks(UUID release) {
		return links(ofSource(release, null), "releaseReferencesOfSource");
	}

	List<Map<String, Object>> ofSourceLinks(UUID release, String status) {
		return links(ofSource(release, status), "releaseReferencesOfSource");
	}

	List<Map<String, Object>> toReleaseLinks(UUID release, String type) {
		return links(toRelease(release, type), "releaseReferencesToRelease");
	}

	/** One page that must succeed: its links and {@code hasMore}. */
	@SuppressWarnings("unchecked")
	static Page page(ExecutionResult r) {
		Map<String, Object> p = data(r, "releaseReferencesToComponent");
		return new Page((List<Map<String, Object>>) p.get("references"), (Boolean) p.get("hasMore"));
	}

	record Page(List<Map<String, Object>> references, boolean hasMore) {
		List<UUID> uuids() {
			return ReleaseReferenceReadTestBase.uuids(references);
		}
	}

	Page toComponentPage(UUID component, String type, Integer limit, Integer offset) {
		return page(toComponent(component, type, limit, offset));
	}

	static List<UUID> uuids(List<Map<String, Object>> links) {
		return links.stream().map(ReleaseReferenceTestBase::uuidOf).toList();
	}

	/** The link with this uuid in an answer; fails when it is not there. */
	static Map<String, Object> linkOf(List<Map<String, Object>> links, UUID link) {
		return links.stream().filter(l -> link.equals(uuidOf(l))).findFirst()
				.orElseThrow(() -> new AssertionError("no link " + link + " in " + links));
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> scopeOf(Map<String, Object> link) {
		return (Map<String, Object>) link.get("scope");
	}

	/** The uuids of the releases a served scope lists, in order. */
	@SuppressWarnings("unchecked")
	static List<UUID> scopeReleases(Map<String, Object> link) {
		return ((List<Map<String, Object>>) scopeOf(link).get("releases")).stream()
				.map(ReleaseReferenceTestBase::uuidOf).toList();
	}

	@SuppressWarnings("unchecked")
	static UUID componentUuid(Map<String, Object> link, String side) {
		return UUID.fromString((String) ((Map<String, Object>) link.get(side)).get("uuid"));
	}

	@SuppressWarnings("unchecked")
	static Object componentField(Map<String, Object> link, String side, String field) {
		return ((Map<String, Object>) link.get(side)).get(field);
	}
}
