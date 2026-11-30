/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.Organization;
import io.reliza.model.SbomComponent;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.SbomComponentRepository;

/**
 * FDAW-183: every refusal of setSbomComponentSupport is a BAD_REQUEST with its fixed text, never
 * "Internal server error", and writes nothing. Runs the real GraphQL executor and exception handlers,
 * the path the tester saw (a HASH-only code on endOfSupportUnknown answered a server error).
 */
class SbomComponentSupportRefusalGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final String SET_SUPPORT = "mutation($c: ID!, $l: LevelOfSupport, $j: String,"
			+ " $at: String, $eogs: String, $eos: String, $eol: String, $clear: [SupportMilestoneType!], $reason: String,"
			+ " $u: JustifiedUnknownInput, $clearU: Boolean) {"
			+ " setSbomComponentSupport(sbomComponentUuid: $c, levelOfSupport: $l, justification: $j,"
			+ " assessedAt: $at,"
			+ " endOfGuaranteedSupportDate: $eogs, endOfSupportDate: $eos, endOfLifeDate: $eol,"
			+ " clearMilestones: $clear, reason: $reason, endOfSupportUnknown: $u,"
			+ " clearEndOfSupportUnknown: $clearU) { uuid } }";

	private static final String BULK_SET_SUPPORT = "mutation($cs: [ID!]!, $l: LevelOfSupport, $at: String) {"
			+ " bulkSetSbomComponentSupport(sbomComponentUuids: $cs, levelOfSupport: $l, assessedAt: $at)"
			+ " { appliedCount } }";

	private static final String EOS_ACCEPTED =
			"(accepted: NO_COMMITTED_END_OF_SUPPORT, COMMUNITY_PROJECT, SUPPLIER_PUBLISHES_NO_DATE, OTHER)";

	@Autowired private SbomComponentRepository sbomComponentRepository;

	private Organization org;
	private UserData writer;

	@BeforeEach
	void writerOfTheOrganization() throws RelizaException {
		org = testInitializer.obtainOrganization();
		writer = userWith(PermissionType.READ_WRITE, List.of(PermissionFunction.RESOURCE));
	}

	// ---- 1, 2: the reported bug, a HASH-only code on END_OF_SUPPORT -----------------------------

	@Test
	void hashCodeOnEndOfSupportUnknownIsBadRequestNotInternalError() {
		UUID c = component();
		refused(c, vars(c, "u", unknown("PUBLISHED_HASH_NOT_CAPTURED", null)),
				"justified unknown: the code PUBLISHED_HASH_NOT_CAPTURED is not accepted for END_OF_SUPPORT "
						+ EOS_ACCEPTED);
	}

	static Stream<JustifiedUnknownReason> hashOnlyCodes() {
		EnumSet<JustifiedUnknownReason> codes = EnumSet.copyOf(JustifiedUnknownField.HASH.accepted());
		codes.removeAll(JustifiedUnknownField.END_OF_SUPPORT.accepted());
		assertFalse(codes.isEmpty(), "no HASH-only code");
		return codes.stream();
	}

	@ParameterizedTest
	@MethodSource("hashOnlyCodes")
	void everyHashOnlyCodeIsRefusedOverAStoredRow(JustifiedUnknownReason code) {
		UUID c = component();
		written(vars(c, "l", "ACTIVELY_MAINTAINED"));
		refused(c, vars(c, "u", unknown(code.name(), "the distribution has no hash"), "l", "ACTIVELY_MAINTAINED"),
				"justified unknown: the code " + code + " is not accepted for END_OF_SUPPORT " + EOS_ACCEPTED);
	}

	// ---- 3 to 6: the other pure rules of the unknown ---------------------------------------------

	@Test
	void otherWithABlankTextIsRefused() {
		UUID c = component();
		refused(c, vars(c, "u", unknown("OTHER", "   ")), "justified unknown: the code OTHER needs a text");
	}

	@Test
	void unknownBesideAnEndOfSupportDateIsRefused() {
		UUID c = component();
		refused(c, vars(c, "u", unknown("NO_COMMITTED_END_OF_SUPPORT", null), "eos", "2030-01-01"),
				"end of support: give the date or the justified unknown, not both");
	}

	@Test
	void unknownSetAndClearedInOneCallIsRefused() {
		UUID c = component();
		refused(c, vars(c, "u", unknown("NO_COMMITTED_END_OF_SUPPORT", null), "clearU", true, "reason", "wrong"),
				"justified unknown: cannot set and clear it in one call");
	}

	@Test
	void clearingTheUnknownWithoutAReasonIsRefused() {
		UUID c = component();
		refused(c, vars(c, "clearU", true), "justified unknown: clearing it needs a reason");
	}

	// ---- 7 to 14: refusals of the write core, which need the stored row --------------------------

	@Test
	void anEmptyFirstAttestationIsRefused() {
		UUID c = component();
		refused(c, vars(c), "a first attestation must record something: supply a levelOfSupport, a"
				+ " milestone date, a justification, or a justified unknown");
	}

	@Test
	void unknownOverAStoredEndOfSupportDateIsRefused() {
		UUID c = component();
		written(vars(c, "eos", "2030-01-01"));
		refused(c, vars(c, "u", unknown("NO_COMMITTED_END_OF_SUPPORT", null)),
				"end of support: give the date or the justified unknown, not both");
	}

	@Test
	void clearingAMilestoneThatIsNotSetIsRefused() {
		UUID c = component();
		written(vars(c, "l", "ACTIVELY_MAINTAINED"));
		refused(c, vars(c, "clear", List.of("END_OF_LIFE"), "reason", "not published"),
				"cannot clear a milestone that is not set: END_OF_LIFE");
	}

	@Test
	void clearingAMilestoneWithoutAReasonIsRefused() {
		UUID c = component();
		written(vars(c, "eos", "2030-01-01"));
		refused(c, vars(c, "clear", List.of("END_OF_SUPPORT")), "reason is required when clearing a milestone");
	}

	@Test
	void settingAndClearingTheSameMilestoneIsRefused() {
		UUID c = component();
		refused(c, vars(c, "eos", "2030-01-01", "clear", List.of("END_OF_SUPPORT"), "reason", "both"),
				"cannot set and clear the same milestone in one call: END_OF_SUPPORT");
	}

	@Test
	void guaranteedSupportAfterEndOfSupportIsRefused() {
		UUID c = component();
		refused(c, vars(c, "eogs", "2031-01-01", "eos", "2030-01-01"),
				"endOfGuaranteedSupportDate must not be after endOfSupportDate");
	}

	@Test
	void abandonedWithoutAJustificationIsRefused() {
		UUID c = component();
		refused(c, vars(c, "l", "ABANDONED"), "justification is required for levelOfSupport ABANDONED");
	}

	@Test
	void changingTheLevelOverAStoredBasisWithoutAJustificationIsRefused() {
		UUID c = component();
		written(vars(c, "l", "NO_LONGER_MAINTAINED", "j", "upstream archived the repository"));
		refused(c, vars(c, "l", "ABANDONED"), "changing levelOfSupport to ABANDONED requires a justification,"
				+ " or an empty one to clear the previous basis: a basis belongs to the claim it was written for");
	}

	// ---- 15: control -----------------------------------------------------------------------------

	@Test
	void aValidUnknownIsWrittenWithOneAuditRow() {
		UUID c = component();
		ExecutionResult r = as(writer, SET_SUPPORT, vars(c, "u", unknown("NO_COMMITTED_END_OF_SUPPORT", null)));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<String, Object> dto = r.<Map<String, Map<String, Object>>>getData().get("setSbomComponentSupport");
		assertEquals(c.toString(), String.valueOf(dto.get("uuid")));
		Stored s = stored(c);
		assertNotNull(s.supportData(), "no support row written");
		assertTrue(s.supportData().contains("NO_COMMITTED_END_OF_SUPPORT"), s.supportData());
		assertEquals(1, s.audits());
	}

	// ---- 16: the order of checks before authorization is unchanged ------------------------------

	@Test
	void pureRefusalPrecedesAuthorizationAndAuthorizationIsUnchanged() throws RelizaException {
		UserData outsider = userWith(PermissionType.NONE, List.of());
		UUID c = component();
		refusedAs(outsider, c, vars(c, "u", unknown("PUBLISHED_HASH_NOT_CAPTURED", null)),
				"justified unknown: the code PUBLISHED_HASH_NOT_CAPTURED is not accepted for END_OF_SUPPORT "
						+ EOS_ACCEPTED, "BAD_REQUEST");
		refusedAs(outsider, c, vars(c, "u", unknown("NO_COMMITTED_END_OF_SUPPORT", null)), "Not authorized", null);
	}

	// ---- 17, 19: an assessedAt that parses but has no UTC instant (T-1) --------------------------

	static Stream<String> assessedAtRangeEnds() {
		return Stream.of("+999999999-12-31T23:59:59-18:00", "-999999999-01-01T00:00:00+18:00");
	}

	@ParameterizedTest
	@MethodSource("assessedAtRangeEnds")
	void assessedAtAtTheRangeEndsIsRefused(String assessedAt) {
		UUID c = component();
		refused(c, vars(c, "l", "ACTIVELY_MAINTAINED", "at", assessedAt),
				"assessedAt must be an RFC-3339 instant, got: " + assessedAt);
	}

	@Test
	void bulkAssessedAtAtTheRangeEndIsRefusedForTheWholeCall() {
		UUID c = component();
		String assessedAt = "+999999999-12-31T23:59:59-18:00";
		Stored before = stored(c);
		Map<String, Object> vars = new LinkedHashMap<>();
		vars.put("cs", List.of(c.toString()));
		vars.put("l", "ACTIVELY_MAINTAINED");
		vars.put("at", assessedAt);
		ExecutionResult r = as(writer, BULK_SET_SUPPORT, vars);
		GraphQLError e = onlyError(r);
		assertEquals("assessedAt must be an RFC-3339 instant, got: " + assessedAt, e.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(e.getErrorType()));
		assertFalse(e.getMessage().matches("(?s).*Internal server error.*"), e.getMessage());
		assertEquals(before, stored(c), "the refused bulk call wrote something");
	}

	// ---- 18: an empty sbomComponentUuid (T-2) ------------------------------------------------------

	@Test
	void anEmptyComponentIdIsRefusedAsNotAUuid() {
		long supportRows = countInOrg("sbom_component_support");
		long auditRows = countInOrg("sbom_component_support_audit");
		Map<String, Object> vars = new LinkedHashMap<>();
		vars.put("c", "");
		vars.put("l", "ACTIVELY_MAINTAINED");
		ExecutionResult r = as(writer, SET_SUPPORT, vars);
		GraphQLError e = onlyError(r);
		assertEquals("sbomComponentUuid: not a uuid", e.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(e.getErrorType()));
		assertFalse(e.getMessage().matches("(?s).*(Internal server error|Database error).*"), e.getMessage());
		assertEquals(supportRows, countInOrg("sbom_component_support"));
		assertEquals(auditRows, countInOrg("sbom_component_support_audit"));
	}

	// ---- helpers ---------------------------------------------------------------------------------

	private long countInOrg(String table) {
		return jdbcTemplate.queryForObject("select count(*) from rearm." + table + " t join rearm.sbom_components sc"
				+ " on sc.uuid = t.sbom_component_uuid where sc.org = ?", Long.class, org.getUuid());
	}

	private record Stored(Integer revision, String supportData, long audits) {}

	private UUID component() {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(org.getUuid());
		sc.setCanonicalPurl("pkg:npm/fdaw183-" + UUID.randomUUID() + "@1.0.0");
		return sbomComponentRepository.save(sc).getUuid();
	}

	private UserData userWith(PermissionType type, List<PermissionFunction> functions) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Fdaw183 " + tag, "fdaw183-" + tag + "@support.io", true,
				List.of(org.getUuid()), "fdaw183-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(), type,
				functions, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private static Map<String, Object> unknown(String code, String text) {
		Map<String, Object> u = new LinkedHashMap<>();
		u.put("code", code);
		if (null != text) u.put("text", text);
		return u;
	}

	private static Map<String, Object> vars(UUID component, Object... pairs) {
		Map<String, Object> vars = new LinkedHashMap<>();
		vars.put("c", component.toString());
		for (int i = 0; i < pairs.length; i += 2) {
			vars.put((String) pairs[i], pairs[i + 1]);
		}
		return vars;
	}

	private void written(Map<String, Object> vars) {
		ExecutionResult r = as(writer, SET_SUPPORT, vars);
		assertTrue(r.getErrors().isEmpty(), "setup write refused: " + r.getErrors());
	}

	private Stored stored(UUID c) {
		List<Map<String, Object>> rows = jdbcTemplate.queryForList(
				"select revision, support_data::text as d from rearm.sbom_component_support where sbom_component_uuid = ?",
				c);
		Long audits = jdbcTemplate.queryForObject(
				"select count(*) from rearm.sbom_component_support_audit where sbom_component_uuid = ?", Long.class, c);
		if (rows.isEmpty()) return new Stored(null, null, audits);
		return new Stored((Integer) rows.get(0).get("revision"), (String) rows.get(0).get("d"), audits);
	}

	private void refused(UUID c, Map<String, Object> vars, String message) {
		refusedAs(writer, c, vars, message, "BAD_REQUEST");
	}

	/** (a) one error with exactly that text, (b) its type, (c) not a server error, (d) nothing written. */
	private void refusedAs(UserData user, UUID c, Map<String, Object> vars, String message, String errorType) {
		Stored before = stored(c);
		ExecutionResult r = as(user, SET_SUPPORT, vars);
		GraphQLError e = onlyError(r);
		assertEquals(message, e.getMessage());
		if (null != errorType) assertEquals(errorType, String.valueOf(e.getErrorType()));
		assertFalse(e.getMessage().matches("(?s).*Internal server error.*"), e.getMessage());
		Map<String, Object> data = r.getData();
		assertNull(null == data ? null : data.get("setSbomComponentSupport"));
		assertEquals(before, stored(c), "the refused call wrote something");
	}
}
