/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentClassification;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleMatcherForm;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.RelizaObject;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportTextBounds;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.AuthorizationService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.SbomOverlayRuleService;
import io.reliza.service.UserService;

/**
 * The overlay rule verbs and list (FDAW-20 3.4, 3.10), the gate order of FDAW-14 3.8: inputs parsed and
 * bounded with no database access; for update and status the rule loaded and its organization taken from it,
 * never from an argument (an unknown uuid answers {@code rule not found} before any gate); then RESOURCE /
 * ORGANIZATION / WRITE (READ for the list); then the service.
 */
@DgsComponent
public class SbomOverlayRuleDataFetcher {

	@Autowired private AuthorizationService authorizationService;
	@Autowired private UserService userService;
	@Autowired private GetOrganizationService getOrganizationService;
	@Autowired private SbomOverlayRuleService ruleService;

	/** A rule input, bounded: the service re-bounds the name and validates the value for the field. */
	private record RuleInput(String name, OverlayRuleField field, Integer priority, OverlayRuleMatcher matcher,
			OverlayRuleValue value) {}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "sbomOverlayRules")
	public List<Map<String, Object>> sbomOverlayRules(@InputArgument("orgUuid") UUID orgUuid) throws RelizaException {
		requireOrg(caller(), orgUuid, CallType.READ);
		return dtos(ruleService.list(orgUuid));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createSbomOverlayRule")
	public Map<String, Object> createSbomOverlayRule(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("rule") Map<String, Object> rule) throws RelizaException {
		RuleInput in = ruleInput(rule);
		UserData caller = caller();
		requireOrg(caller, orgUuid, CallType.WRITE);
		return dto(bound(() -> ruleService.create(orgUuid, in.name(), in.field(), in.priority(), in.matcher(), in.value(),
				caller.getUuid())));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateSbomOverlayRule")
	public Map<String, Object> updateSbomOverlayRule(
			@InputArgument("ruleUuid") UUID ruleUuid,
			@InputArgument("version") Integer version,
			@InputArgument("rule") Map<String, Object> rule) throws RelizaException {
		RuleInput in = ruleInput(rule);
		int expected = requiredVersion(version);
		UserData caller = caller();
		requireOrg(caller, loadedRule(ruleUuid).getOrg(), CallType.WRITE);
		return dto(bound(() -> ruleService.update(ruleUuid, expected, in.name(), in.field(), in.priority(), in.matcher(),
				in.value(), caller.getUuid())));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setSbomOverlayRuleStatus")
	public Map<String, Object> setSbomOverlayRuleStatus(
			@InputArgument("ruleUuid") UUID ruleUuid,
			@InputArgument("version") Integer version,
			@InputArgument("status") Object status) throws RelizaException {
		OverlayRuleStatus st = enumOf(OverlayRuleStatus.class, status, "status");
		int expected = requiredVersion(version);
		UserData caller = caller();
		requireOrg(caller, loadedRule(ruleUuid).getOrg(), CallType.WRITE);
		return dto(bound(() -> ruleService.setStatus(ruleUuid, expected, st, caller.getUuid())));
	}

	private SbomOverlayRule loadedRule(UUID ruleUuid) throws RelizaException {
		if (null == ruleUuid) throw new RelizaException(SbomOverlayRuleService.RULE_NOT_FOUND);
		return ruleService.find(ruleUuid).orElseThrow(() -> new RelizaException(SbomOverlayRuleService.RULE_NOT_FOUND));
	}

	private static RuleInput ruleInput(Map<String, Object> input) throws RelizaException {
		Map<String, Object> in = null == input ? Map.of() : input;
		OverlayRuleField field = enumOf(OverlayRuleField.class, in.get("field"), "field");
		if (null == field) throw new RelizaException(OverlayRuleValue.FIELD_REQUIRED);
		Object priority = in.get("priority");
		Integer p = null == priority ? null : ((Number) priority).intValue();
		@SuppressWarnings("unchecked")
		Map<String, Object> m = (Map<String, Object>) in.get("matcher");
		if (null == m) throw new RelizaException(SbomOverlayRuleService.MATCHER_REQUIRED);
		OverlayRuleMatcherForm form = enumOf(OverlayRuleMatcherForm.class, m.get("form"), "rule matcher: form");
		OverlayRuleMatcher matcher = bound(() -> OverlayRuleMatcher.validated(form, text(m, "type"),
				text(m, "namespace"), text(m, "name")));
		String name = bound(() -> SupportTextBounds.bounded(text(in, "name"), "rule name",
				SbomOverlayRuleService.MAX_RULE_NAME_LENGTH));
		LevelOfSupport level = enumOf(LevelOfSupport.class, in.get("levelOfSupport"), "levelOfSupport");
		@SuppressWarnings("unchecked")
		JustifiedUnknownInput unknown = SbomComponentDataFetcher.unknownInput(
				(Map<String, Object>) in.get("endOfSupportUnknown"));
		ComponentClassification classification = enumOf(ComponentClassification.class, in.get("classification"),
				"classification");
		OverlayRuleValue value = bound(() -> new OverlayRuleValue(text(in, "supplier"), level,
				text(in, "justification"), null == unknown ? null : unknown.code(),
				null == unknown ? null : unknown.text(), classification).validatedFor(field));
		return new RuleInput(name, field, p, matcher, value);
	}

	private static int requiredVersion(Integer version) throws RelizaException {
		if (null == version) throw new RelizaException("version is required");
		return version;
	}

	/** The enum value of a GraphQL input that may arrive coerced or as its name; null when absent. */
	private static <E extends Enum<E>> E enumOf(Class<E> type, Object raw, String field) throws RelizaException {
		if (null == raw) return null;
		if (type.isInstance(raw)) return type.cast(raw);
		try {
			return Enum.valueOf(type, raw.toString());
		} catch (IllegalArgumentException e) {
			throw new RelizaException(field + " is not a known value");
		}
	}

	private static String text(Map<String, Object> input, String field) {
		Object v = input.get(field);
		return null == v ? null : v.toString();
	}

	private List<Map<String, Object>> dtos(List<SbomOverlayRule> rules) {
		Map<UUID, String> names = new HashMap<>();
		rules.stream().map(SbomOverlayRule::getLastUpdatedBy).filter(Objects::nonNull).distinct()
				.forEach(u -> userService.getUserData(u).map(UserData::getName).ifPresent(n -> names.put(u, n)));
		return rules.stream().map(r -> dto(r, names)).toList();
	}

	private Map<String, Object> dto(SbomOverlayRule rule) {
		return dtos(List.of(rule)).get(0);
	}

	/** The wire {@code SbomOverlayRule}. */
	static Map<String, Object> dto(SbomOverlayRule r, Map<UUID, String> names) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("uuid", r.getUuid());
		dto.put("name", r.getName());
		dto.put("field", r.getField().name());
		dto.put("status", r.getStatus().name());
		dto.put("version", r.getVersion());
		dto.put("appliedVersion", r.getAppliedVersion());
		dto.put("priority", r.getPriority());
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("form", r.getMatcher().form().name());
		m.put("type", r.getMatcher().type());
		m.put("namespace", r.getMatcher().decodedNamespace());
		m.put("name", r.getMatcher().name());
		dto.put("matcher", m);
		OverlayRuleValue v = r.getValueSpec();
		dto.put("supplier", v.supplier());
		dto.put("levelOfSupport", null == v.levelOfSupport() ? null : v.levelOfSupport().name());
		dto.put("justification", v.justification());
		dto.put("classification", null == v.classification() ? null : v.classification().name());
		Map<String, Object> unknown = null;
		if (null != v.endOfSupportUnknown()) {
			unknown = new LinkedHashMap<>();
			unknown.put("field", JustifiedUnknownField.END_OF_SUPPORT.name());
			unknown.put("code", v.endOfSupportUnknown().name());
			unknown.put("text", v.endOfSupportUnknownText());
		}
		dto.put("endOfSupportUnknown", unknown);
		dto.put("lastUpdatedBy", r.getLastUpdatedBy());
		dto.put("lastUpdatedByName", null == r.getLastUpdatedBy() ? null : names.get(r.getLastUpdatedBy()));
		dto.put("lastUpdatedDate", null == r.getLastUpdatedDate() ? null
				: r.getLastUpdatedDate().toInstant().truncatedTo(ChronoUnit.SECONDS).toString());
		return dto;
	}

	private UserData caller() {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		return userService.getUserDataByAuth(auth).orElseThrow();
	}

	private void requireOrg(UserData caller, UUID orgUuid, CallType callType) throws RelizaException {
		RelizaObject ro = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("organization not found"));
		authorizationService.isUserAuthorizedForObjectGraphQL(caller, PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(ro), callType);
	}

	private interface Bound<T> {
		T get();
	}

	/** A refusal as a GraphQL error: the handler answers any other IllegalArgumentException as a server error. */
	private static <T> T bound(Bound<T> check) throws RelizaException {
		try {
			return check.get();
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}
}
