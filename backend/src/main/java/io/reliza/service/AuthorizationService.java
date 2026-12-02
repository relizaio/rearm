/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.exceptions.DgsEntityNotFoundException;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.ApiKeyGroupKind;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.AuthorizationStatus;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.FederatedContext;
import io.reliza.common.CommonVariables.RequestType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AgentData;
import io.reliza.model.AgentData.AgentType;
import io.reliza.model.AgentIdentityCredential;
import io.reliza.model.AgentIdentityData;
import io.reliza.model.AgentSessionData;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ReleaseData;
import io.reliza.model.ApiKeyData;
import io.reliza.model.AuthPrincipal;
import io.reliza.model.ComponentData;
import io.reliza.model.FederatedTrustRule;
import io.reliza.model.OrganizationData;
import io.reliza.model.RelizaObject;
import io.reliza.model.TeaProfileData;
import io.reliza.model.AgentBoardData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.Permissions;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.UserStatus;
import io.reliza.common.CommonVariables.ProgrammaticType;
import java.util.function.Predicate;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ApiKeyDto;
import io.reliza.model.dto.AuthorizationResponse;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.model.dto.AuthorizationResponse.AllowType;
import io.reliza.model.dto.AuthorizationResponse.ForbidType;
import io.reliza.model.dto.AuthorizationResponse.InitType;
import io.reliza.service.oss.OssPerspectiveService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class AuthorizationService {
	
	@Autowired
	private OrganizationService organizationService;
	
	@Autowired
	private GetOrganizationService getOrganizationService;
	
	@Autowired 
	private ApiKeyAccessService apiKeyAccessService;
	
	@Autowired
	private GetComponentService getComponentService;
	
	@Autowired
	private ApiKeyService apiKeyService;

	@Autowired
	private FederatedTrustRuleService federatedTrustRuleService;
	
	@Autowired
	private UserService userService;
	
	@Autowired
	private OssPerspectiveService ossPerspectiveService;

	@Autowired
	private io.reliza.repositories.AgentBoardRepository agentBoardRepository;
	
	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private BranchService branchService;

	@Autowired
	private LicenseStatus licenseStatus;

	@Autowired
	private AgentService agentService;

	@Autowired
	private AgentSessionService agentSessionService;

	@Autowired
	private AgentIdentityService agentIdentityService;

	// TPF-91: a FREEFORM key's effective permissions union its ACTIVE INTERNAL API key groups (keyPermissions)
	@Autowired
	@Lazy
	private ApiKeyGroupService apiKeyGroupService;

	@Autowired
	@Lazy
	private SeatGate seatGate;

	// TPF-174: way (c) of the stored-key judgement, a person who could sign in with the key through a CLI login
	@Autowired
	@Lazy
	private CliSessionService cliSessionService;
	
	public AuthHeaderParse authenticateProgrammatic (HttpHeaders headers, ServletWebRequest servletWebRequest) {
		AuthHeaderParse ahp = null;
		Object verified = servletWebRequest.getRequest().getAttribute(io.reliza.ws.ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE);
		if (verified instanceof AuthHeaderParse tokenAhp) {
			return tokenAhp; // a bearer or a Basic key credential, verified by the chain's filter on either lane (TPF-27, TPF-29)
		}
		String remoteIp = servletWebRequest.getRequest().getRemoteAddr();
		if (null != headers && headers.getFirst(HttpHeaders.AUTHORIZATION) != null) {
			ahp = AuthHeaderParse.parseAuthHeader(headers, remoteIp);
		}
		return ahp;
	}

	/**
	 * Authenticate a programmatic request and resolve the effective org for the
	 * authenticated key. Use this in preference to {@link #authenticateProgrammatic}
	 * when the caller needs the org for a key type whose auth header does not
	 * embed it (notably FREEFORM). The returned context wraps the parsed
	 * {@link AuthHeaderParse} alongside the resolved org so callers do not need
	 * to mutate the AHP itself.
	 *
	 * For key types that already populate {@code ahp.getOrgUuid()}
	 * (ORGANIZATION/ORGANIZATION_RW), the context's {@code orgUuid()} matches
	 * {@code ahp.getOrgUuid()}. For FREEFORM, the org is looked up from the
	 * stored ApiKey row. A principal verified by the chain's filter on either
	 * lane (ProgrammaticAuthenticationFilter on the programmatic chain,
	 * LegacyGraphqlBasicFilter on /graphql) carries the row org for the
	 * ORGANIZATION types and none otherwise, never an org read from the id text.
	 */
	public ProgrammaticAuthContext authenticateProgrammaticWithOrg (HttpHeaders headers, ServletWebRequest servletWebRequest) {
		AuthHeaderParse ahp = authenticateProgrammatic(headers, servletWebRequest);
		if (ahp == null) return new ProgrammaticAuthContext(null, null);
		UUID orgUuid = ahp.getOrgUuid();
		if (orgUuid == null && ahp.isRbacKey()) {
			orgUuid = apiKeyService.resolveOrgForKey(ahp);
		}
		return new ProgrammaticAuthContext(ahp, orgUuid);
	}
	
//	public AuthPrincipal authenticate (HttpHeaders headers, HttpServletRequest request, 
//			OAuth2User oauth2User, HttpServletResponse response, boolean rebuildCookie) {
//		AuthPrincipal ap = null;
//		// determine whether we are dealing with user or programmatic access
//		if (null != headers && headers.getFirst(HttpHeaders.AUTHORIZATION) != null) {
//			ap = AuthHeaderParse.parseAuthHeader(headers, request.getRemoteAddr());
//		} else {
//			// we are in manual user world
//			try {
//				ap = userService.resolveUser(null, request, oauth2User, response, rebuildCookie);
//			} catch (Exception e) {
//				log.warn("Exception on user auth", e);
//			}
//		}
//		return ap;
//	}

	public AuthorizationResponse authorize(AuthPrincipal ap, CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		UserData ud = (UserData) ap;
		if (ud.isGlobalAdmin() && ct == CallType.GLOBAL_ADMIN) {
			AuthorizationResponse.allow(ar, AllowType.OK);
		}
		if (ud.isPrimaryEmailVerified() && ct == CallType.INIT) {
			AuthorizationResponse.allow(ar, AllowType.OK);
		}
		gqlValidateAuthorizationResponse(ar);
		return ar;
	}
	
	public AuthorizationResponse doUsersBelongToOrg (Collection<UUID> users, final UUID org) {
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.ALLOW);
		if (findUserNotInOrg(users, org).isPresent()) AuthorizationResponse.forbid(ar, "wrong users");
		gqlValidateAuthorizationResponse(ar);
		return ar;
	}

	/**
	 * Non-throwing counterpart of {@link #doUsersBelongToOrg}: the first of the
	 * given users that is not an active member of the org, if any. For callers
	 * that need to name the offending user in a validation error instead of
	 * refusing with a bare "Not authorized".
	 */
	public Optional<UUID> findUserNotInOrg (Collection<UUID> users, final UUID org) {
		if (null == users) return Optional.empty();
		return new LinkedHashSet<>(users).stream()
				.filter(uid -> userService.getUserDataWithOrg(uid, org).isEmpty())
				.findFirst();
	}
	
	public AuthorizationResponse isUserAuthorizedOrgWideGraphQLWithObjects(UserData ud, Collection<RelizaObject> ros, CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		
		UUID org = getMatchingOrg(ros);

		if (null != org) {
			AuthorizationStatus as = isUserAuthorizedOrgWide(ud, org, ct);
			if (as == AuthorizationStatus.AUTHORIZED) AuthorizationResponse.allow(ar);
		}
		
		gqlValidateAuthorizationResponse(ar);
		return ar;
	}

	/**
	 * New authorization call with RBAC
	 * @param ud
	 * @param function
	 * @param releaseData
	 * @param ros - Must contain original object 
	 * @param ct
	 * @return
	 * @throws RelizaException 
	 */
	public AuthorizationResponse isUserAuthorizedForObjectGraphQL(final UserData ud, @NonNull final PermissionFunction function,
			final PermissionScope objectType, final UUID objectUuid, Collection<RelizaObject> ros, CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		if (authorizesObject(ud, function, objectType, objectUuid, ros, ct)) {
			AuthorizationResponse.allow(ar);
		}
		gqlValidateAuthorizationResponse(ar);
		return ar;
	}

	/**
	 * The same question without the refusal: does this user clear {@code ct} on this object.
	 *
	 * <p>For callers that vary what an operation does by tier rather than whether it happens at
	 * all -- a marketing-release lifecycle move is allowed to a writer and allowed to go
	 * backwards only to an administrator, so the second question has to be askable without
	 * throwing at the first person who is merely a writer.
	 */
	public boolean isUserAuthorizedForObject(final UserData ud, @NonNull final PermissionFunction function,
			final PermissionScope objectType, final UUID objectUuid, Collection<RelizaObject> ros, CallType ct) {
		return authorizesObject(ud, function, objectType, objectUuid, ros, ct);
	}

	private boolean authorizesObject(final UserData ud, @NonNull final PermissionFunction function,
			final PermissionScope objectType, final UUID objectUuid, Collection<RelizaObject> ros, CallType ct) {
		if (ud.isGlobalAdmin()) return true;
		final UUID org = getMatchingOrg(ros);
		if (null == org) return false;
		var permissions = organizationService.obtainCombinedUserOrgPermissions(ud, org)
				.getOrgPermissionsAsSet(org);
		return permissions.stream().anyMatch(x ->
			doesPermissionAuthorize(x, org, function, objectType, objectUuid, ct));
	}
	
	public AuthorizationResponse isUserAuthorizedForAnyObjectGraphQL(final UserData ud, @NonNull final PermissionFunction function,
			final PermissionScope objectType, final Set<UUID> objectUuids, Collection<RelizaObject> ros, CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.FORBID);
		if (ud.isGlobalAdmin()) {
			AuthorizationResponse.allow(ar);
		}
		
		if (!AuthorizationResponse.isAllowed(ar) && null != objectUuids && !objectUuids.isEmpty()) {
			final UUID org = getMatchingOrg(ros);
			if (null != org) {
				var permissions = organizationService.obtainCombinedUserOrgPermissions(ud, org)
						.getOrgPermissionsAsSet(org);
				boolean authorized = false;
				Iterator<UUID> objectIter = objectUuids.iterator();
				while (!authorized && objectIter.hasNext()) {
					UUID objectUuid = objectIter.next();
					authorized = permissions.stream().anyMatch(x -> 
						doesPermissionAuthorize(x, org, function, objectType, objectUuid, ct));
				}
				if (authorized) {
					AuthorizationResponse.allow(ar);
				}
			}
		}
		
		gqlValidateAuthorizationResponse(ar);
		return ar;
	}
	
	private boolean hasUserAcceptedAndVerified (UserData ud) {
		return (null != ud && ud.isPoliciesAccepted() && ud.isPrimaryEmailVerified() &&
				(StringUtils.isNotEmpty(ud.getGithubId()) || StringUtils.isNotEmpty(ud.getOauthId())));
	}
	
	/**
	 * The part of {@link #doesPermissionAuthorize} that does not depend on which object is asked
	 * for: the permission belongs to this org, carries the function the call needs and sits at or
	 * above the level the call needs. Org-wide ADMIN clears everything.
	 *
	 * Split out so that the list filters ({@link #readableComponentUuids},
	 * {@link #readableInstanceUuids}) gate a permission exactly the way the per-object check does,
	 * instead of re-deciding it. They enumerate where the check tests membership; that inversion is
	 * the only part they do on their own.
	 *
	 * A PERSPECTIVE-scope grant clears a call only while its perspective is a live (ACTIVE)
	 * perspective of the grant's organization, so a grant deletePerspective left behind clears
	 * nothing, the perspective itself included (task TEA-8, D6).
	 */
	boolean permissionClearsCall(UserPermission permission, UUID org, @NonNull PermissionFunction function, CallType ct) {
		if (!permission.getOrg().equals(org)) {
			return false;
		}
		if (ct == CallType.GLOBAL_ADMIN) {
			return false;
		}

		if (permission.getScope() == PermissionScope.ORGANIZATION && permission.getType() == PermissionType.ADMIN) {
			return true;
		}

		// Through the implication rule, so a BOARD_AGENT or BOARD_WRITE grant clears a BOARD_READ call
		// everywhere this walk is used (board-permissions.md D2).
		if (function != PermissionFunction.RESOURCE && !PermissionFunction.anySatisfies(permission.getFunctions(), function)) {
			return false;
		}

		PermissionType resolvedPt = PermissionType.mapFromCallType(ct);
		if (null == resolvedPt) {
			return false;
		}

		if (permission.getScope() == PermissionScope.PERSPECTIVE && !isLivePerspectiveGrant(permission, org)) {
			return false;
		}

		return permission.getType().ordinal() >= resolvedPt.ordinal();
	}

	/**
	 * The perspective a PERSPECTIVE-scope grant stands on, when it is live: a row exists (a real
	 * perspective, or a PRODUCT component read as one), it belongs to {@code org} and its status is
	 * ACTIVE (task TEA-8, D6). The only reader of a grant's perspective in this class;
	 * {@link #permissionClearsCall} and {@link #componentsInScope} both go through it. It answers a
	 * boolean rather than the row so that this shared class never names the perspective model,
	 * which is a saas type here and an OssPerspectiveService member in CE.
	 */
	private boolean isLivePerspectiveGrant (UserPermission permission, UUID org) {
		var opd = ossPerspectiveService.getPerspectiveData(permission.getObject());
		if (opd.isEmpty() || !org.equals(opd.get().getOrg())) {
			log.error("Empty or wrong match for user permission with org = {}, requested under org = {} with permission object = {}",
					permission.getOrg(), org, permission.getObject());
			return false;
		}
		if (StatusEnum.ACTIVE != opd.get().getStatus()) {
			// A grant left behind by deletePerspective is expected: it clears nothing and reaches no
			// component, not even one that still holds the stale membership (task TEA-8).
			log.warn("Permission of org = {} on perspective {} which is {}: it covers no component",
					permission.getOrg(), permission.getObject(), opd.get().getStatus());
			return false;
		}
		return true;
	}

	/**
	 * The perspectives of the PERSPECTIVE-scope grants among {@code perms} that are live in
	 * {@code org} (task TEA-8, D6: a row exists, it belongs to that organization, its status is
	 * ACTIVE), in iteration order, without duplicates. A grant deletePerspective left behind
	 * contributes nothing. The one entry for a reader outside this class that takes a caller's
	 * perspective grants as a set of keys rather than asking about one object: the notification
	 * inbox. Null or empty {@code perms} answer an empty list.
	 */
	public List<UUID> livePerspectivesOfGrants (Set<UserPermission> perms, UUID org) {
		if (null == perms || perms.isEmpty() || null == org) return List.of();
		Set<UUID> live = new LinkedHashSet<>();
		for (UserPermission p : perms) {
			if (null == p || p.getScope() != PermissionScope.PERSPECTIVE || null == p.getObject()
					|| !org.equals(p.getOrg()) || live.contains(p.getObject())) {
				continue;
			}
			if (isLivePerspectiveGrant(p, org)) live.add(p.getObject());
		}
		return List.copyOf(live);
	}

	boolean doesPermissionAuthorize(UserPermission permission, UUID org, @NonNull PermissionFunction function, PermissionScope objectType, UUID objectUuid, CallType ct) {
		if (null == objectUuid) {
			return false;
		}

		if (!permissionClearsCall(permission, org, function, ct)) {
			return false;
		}
		
		if (permission.getScope() == PermissionScope.ORGANIZATION) {
			return true;
		}
		
		if (objectType.ordinal() > permission.getScope().ordinal()) {
			return false;
		}
		
		if (objectType == permission.getScope() && permission.getObject().equals(objectUuid)) {
			return true;
		}
		
		return doesPermissionScopeContainObject(permission, org, objectType, objectUuid, PermissionType.mapFromCallType(ct));

	}

	/**
	 * Checks if a permission's scope covers a given release, ignoring functions and permission type.
	 * Org-wide permissions always cover any release in that org.
	 * Perspective/component-scoped permissions cover the release if the release's component
	 * is contained within the permission's scope hierarchy.
	 * Release-scoped permissions cover the release if the object UUID matches.
	 * @param permission the user permission to check
	 * @param org the organization UUID
	 * @param releaseUuid the release UUID to check coverage for
	 * @return true if the permission covers the release
	 */
	public boolean doesPermissionCoverRelease(UserPermission permission, UUID org, UUID releaseUuid) {
		if (!permission.getOrg().equals(org)) {
			return false;
		}
		if (permission.getScope() == PermissionScope.ORGANIZATION) {
			return true;
		}
		if (permission.getScope() == PermissionScope.RELEASE && permission.getObject().equals(releaseUuid)) {
			return true;
		}
		return doesPermissionScopeContainObject(permission, org, PermissionScope.RELEASE, releaseUuid, null);
	}

	/**
	 * Resolve the components covered by a permission for a given call.
	 *
	 * scope=PERSPECTIVE always cascades through the perspective's members
	 * (and, when the perspective UUID is itself a PRODUCT, through the
	 * product's dependency tree) regardless of call type — the perspective
	 * scope's whole purpose is to grant joint management.
	 *
	 * scope=COMPONENT pointing at a PRODUCT-typed component is more
	 * restrictive: read calls still see the dependency cascade (so
	 * granting product-READ lets you read every component the product
	 * pulls in), but write/admin calls only authorize the product itself.
	 * Cascading WRITE through dependencies would let a product-write
	 * grant edit access to shared components owned by other teams; users
	 * who want that should grant via PERSPECTIVE scope instead.
	 *
	 * resolvedPt may be null (e.g. {@link #doesPermissionCoverRelease}
	 * which ignores permission type by design) — null is treated as a
	 * read-equivalent and gets the full cascade.
	 */
	private boolean doesPermissionScopeContainObject (UserPermission permission, UUID org, PermissionScope objectType, UUID objectUuid, PermissionType resolvedPt) {
		// Boards and components are sibling leaves (board-permissions.md D1): a board is asked of the
		// board expansion and nothing else. The ordinal gate lets a BOARD grant through for a
		// component, and an INSTANCE or PERSPECTIVE grant through for a board; this dispatch is what
		// decides those, and componentsInScope expands a BOARD grant to no component.
		if (PermissionScope.BOARD == objectType) {
			return boardsInScope(permission, org).covers(objectUuid);
		}
		return doComponentsContainObject(componentsInScope(permission, org, resolvedPt), org, objectType, objectUuid);
	}

	/**
	 * The boards one permission covers: every board of the org, or a set.
	 *
	 * @param all true for an ORGANIZATION grant, which covers every board of the org without the
	 *        boards being listed
	 */
	public record BoardCoverage(boolean all, Set<UUID> boards) {
		static final BoardCoverage NONE = new BoardCoverage(false, Set.of());
		public boolean covers(UUID board) {
			return all || (null != board && boards.contains(board));
		}
	}

	/**
	 * The boards a permission covers (board-permissions.md §2.1): ORGANIZATION, all of the org's;
	 * PERSPECTIVE, the boards whose perspectives contain its object; BOARD, its object when that is
	 * a board of the org; RELEASE, BRANCH, COMPONENT and INSTANCE, none.
	 */
	BoardCoverage boardsInScope(UserPermission permission, UUID org) {
		if (null == permission || null == org || !org.equals(permission.getOrg())) return BoardCoverage.NONE;
		switch (permission.getScope()) {
		case ORGANIZATION:
			return new BoardCoverage(true, Set.of());
		case BOARD: {
			Optional<AgentBoardData> board = agentBoardRepository.findById(permission.getObject())
					.map(AgentBoardData::dataFromRecord);
			return board.isPresent() && org.equals(board.get().getOrg())
					? new BoardCoverage(false, Set.of(permission.getObject())) : BoardCoverage.NONE;
		}
		case PERSPECTIVE: {
			Set<UUID> out = new java.util.HashSet<>();
			for (var row : agentBoardRepository.findByOrg(org.toString())) {
				AgentBoardData bd = AgentBoardData.dataFromRecord(row);
				if (null != bd.getPerspectives() && bd.getPerspectives().contains(permission.getObject())) {
					out.add(bd.getUuid());
				}
			}
			return new BoardCoverage(false, out);
		}
		default:
			return BoardCoverage.NONE;
		}
	}

	/**
	 * Whether a user holds a board function on a board (board-permissions.md §2.3): the user's own
	 * grants and those of every team the user is in. Org ADMIN passes, as everywhere. A pure read.
	 */
	public boolean boardPermission(UserData ud, UUID org, UUID board, @NonNull PermissionFunction function, CallType ct) {
		if (null == ud || null == org || null == board) return false;
		if (ud.isGlobalAdmin()) return true;
		return boardPermission(organizationService.obtainCombinedUserOrgPermissions(ud, org).getOrgPermissionsAsSet(org),
				org, board, function, ct);
	}

	/**
	 * Whether an API key holds a board function on a board: a FREEFORM key's own grants; a USER key's
	 * grants intersected with its owner's current ones, as every key check does.
	 */
	public boolean boardPermission(AuthHeaderParse ahp, UUID org, UUID board, @NonNull PermissionFunction function, CallType ct)
			throws RelizaException {
		if (null == org || null == board) return false;
		RbacKey key = resolveRbacKey(ahp);
		if (!org.equals(key.orgUuid())) return false;
		return bothAuthorize(key, ownerSide(key), org, function, PermissionScope.BOARD, board, ct);
	}

	/**
	 * Whether a stored API key would hold a board function on a board when it calls (task 5c70990d,
	 * the missing-coverage check): judged as {@link #resolveRbacKey} and {@link #bothAuthorize} judge
	 * the key on a call -- a FREEFORM key's grants; a USER key's intersected with its owner's current
	 * ones. A key that cannot authenticate holds nothing. A key can authenticate when it is ACTIVE and
	 * any of three ways holds (TPF-174): (a) it has a usable secret; (b) a usable trust rule is bound to
	 * it (a key an identity token exchanges for); (c) a person could sign in with it through a CLI login
	 * -- its owner (USER) or holder (FREEFORM) is ACTIVE, a member of the org or a global admin, and not
	 * outside the licensed number of users ({@link CliSessionService#backerOf}). (c) is judged on who
	 * could log in, not on whether a session is live now. For a USER key (c) is also the owner rule, so
	 * a USER key whose owner cannot sign in holds nothing whatever its secrets. FEDERATED identity rows
	 * hold nothing here: their functions come from the trust rules on each call -- see
	 * {@link #federatedRulesCoverBoard}.
	 */
	public boolean boardPermission(ApiKey key, UUID org, UUID board, @NonNull PermissionFunction function,
			CallType ct) {
		if (null == key || null == org || null == board) return false;
		ApiTypeEnum type = key.getObjectType();
		if (ApiTypeEnum.FREEFORM != type && ApiTypeEnum.USER != type) return false;
		ApiKeyData akd = ApiKeyData.dataFromRecord(key);
		if (!org.equals(akd.getOrg()) || ApiKeyData.ApiKeyStatus.ACTIVE != akd.getStatus()) return false;
		UserData owner = null;
		if (ApiTypeEnum.USER == type) {
			// way (c) and the owner rule are one judgement: one user read, no secret or rule read
			Optional<UserData> backer = cliSessionService.backerOf(key, akd);
			if (backer.isEmpty()) return false;
			owner = backer.get();
		} else if (!freeformKeyCanAuthenticate(key, akd, org)) {
			return false;
		}
		RbacKey rk = new RbacKey(key.getUuid(), akd, org, owner, type, null);
		return bothAuthorize(rk, ownerSide(rk), org, function, PermissionScope.BOARD, board, ct);
	}

	/**
	 * Whether a FREEFORM key could authenticate now, by any of TPF-174's three ways: (a) it has a usable
	 * secret with a hash; (c) a person could sign in with it through a CLI login ({@link CliSessionService#backerOf}
	 * finds an ACTIVE, admitted holder who is a member of the org or a global admin); (b) a usable trust rule is
	 * bound to it. Checked in that order: (a) in memory, (c) at most one user read, (b) one query, last. The
	 * caller checks the key's type, org and ACTIVE status. Used by {@code boardPermission(ApiKey, ...)} and by
	 * the safety recheck's "can the recorded credential act now" ({@link ImportAuthorityService#checkStoredCredentialCanActNow},
	 * SAFE-3 REQ-322).
	 */
	boolean freeformKeyCanAuthenticate(ApiKey key, ApiKeyData akd, UUID org) {
		return !(akd.effectiveSecrets(key.getApiKey()).stream().noneMatch(s -> s.isUsable() && null != s.getHash()) // (a) in memory
				&& cliSessionService.backerOf(key, akd).isEmpty() // (c) at most one user read; none without a holder
				&& federatedTrustRuleService.listBoundToKey(org, key.getUuid()).stream()
						.noneMatch(FederatedTrustRule::isUsable)); // (b) one query, last
	}

	/**
	 * Whether a usable TEMPLATE trust rule of the org would give a federated identity a board function
	 * on a board (task 5c70990d): its organization level and its static permissions, which need no
	 * calling repository to read. Its per-repository component grants are left out -- a component
	 * grant does not cover a board -- so this is what any identity the rule admits would hold.
	 */
	public boolean federatedRulesCoverBoard(UUID org, UUID board, @NonNull PermissionFunction function, CallType ct) {
		if (null == org || null == board) return false;
		for (io.reliza.model.FederatedTrustRule rule : federatedTrustRuleService.listByOrg(org)) {
			if (!rule.isUsable() || !org.equals(rule.getOrg())) continue;
			io.reliza.model.FederatedGrant g = rule.grantOf();
			if (g.getType() != io.reliza.model.FederatedGrant.GrantType.TEMPLATE) continue;
			Set<UserPermission> perms = new java.util.LinkedHashSet<>();
			Set<PermissionFunction> fns = new java.util.LinkedHashSet<>(g.getFunctions());
			fns.add(PermissionFunction.RESOURCE);
			if (g.getOrgPermission() != PermissionType.NONE) {
				perms.add(UserPermission.permissionFactory(org, PermissionScope.ORGANIZATION, org, g.getOrgPermission(), fns, null));
			}
			for (io.reliza.model.FederatedGrant.StaticPermission sp : g.getPermissions()) {
				Set<PermissionFunction> f = new java.util.LinkedHashSet<>(sp.getFunctions());
				f.add(PermissionFunction.RESOURCE);
				perms.add(UserPermission.permissionFactory(org, sp.getScope(), sp.getObject(), sp.getType(), f, null));
			}
			if (boardPermission(perms, org, board, function, ct)) return true;
		}
		return false;
	}

	/**
	 * A key's board operation (board-permissions.md §4): every function held on the board at the
	 * call type -- a FREEFORM key's grants, a USER key's intersected with its owner's -- with no
	 * organization tier in between, then the write record an organization check would give. Null
	 * when a function is missing; the caller names the refusal.
	 */
	public WhoUpdated keyOnBoard(AuthHeaderParse ahp, UUID org, UUID board, Collection<PermissionFunction> functions,
			CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		RbacKey key = resolveRbacKey(ahp);
		if (!org.equals(key.orgUuid())) return null;
		Optional<Permissions> owner = ownerSide(key);
		for (PermissionFunction fn : functions) {
			if (!orWrite(fn, f -> bothAuthorize(key, owner, org, f, PermissionScope.BOARD, board,
					f == fn ? ct : CallType.WRITE))) return null;
		}
		// On record as what carried the call, as every key check that passes does.
		apiKeyAccessService.recordApiKeyAccess(key.keyUuid(), ahp.getRemoteIp(), org, ahp.getApiKeyId());
		return whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser());
	}

	/**
	 * A key's board access for the declarative surface: its board functions per board, and at the
	 * organization. A key that is not an RBAC key (an organization read-write key) has no functions
	 * to narrow; it passed its organization-wide gate already and keeps what that gives it.
	 */
	public BoardAccess boardAccess(AuthHeaderParse ahp, UUID org) {
		if (null == ahp || !ahp.isRbacKey()) return BoardAccess.ALL;
		RbacKey key = resolveRbacKey(ahp);
		if (!org.equals(key.orgUuid())) {
			return new BoardAccess() {
				@Override public boolean onBoard(UUID board, PermissionFunction fn, CallType ct) { return false; }
				@Override public boolean atOrganization(PermissionFunction fn, CallType ct) { return false; }
			};
		}
		Optional<Permissions> owner = ownerSide(key);
		return new BoardAccess() {
			@Override public boolean onBoard(UUID board, PermissionFunction fn, CallType ct) {
				return orWrite(fn, f -> bothAuthorize(key, owner, org, f, PermissionScope.BOARD, board,
						f == fn ? ct : CallType.WRITE));
			}
			@Override public boolean atOrganization(PermissionFunction fn, CallType ct) {
				return bothAuthorize(key, owner, org, fn, PermissionScope.ORGANIZATION, org, ct);
			}
		};
	}

	/** A user's board access, as above: their grants and their teams'; the global admin passes. */
	public BoardAccess boardAccess(UserData ud, UUID org) {
		if (null == ud) return new BoardAccess() {
			@Override public boolean onBoard(UUID board, PermissionFunction fn, CallType ct) { return false; }
			@Override public boolean atOrganization(PermissionFunction fn, CallType ct) { return false; }
		};
		if (ud.isGlobalAdmin()) return BoardAccess.ALL;
		Set<UserPermission> grants = organizationService.obtainCombinedUserOrgPermissions(ud, org).getOrgPermissionsAsSet(org);
		return new BoardAccess() {
			@Override public boolean onBoard(UUID board, PermissionFunction fn, CallType ct) {
				return orWrite(fn, f -> boardPermission(grants, org, board, f, f == fn ? ct : CallType.WRITE));
			}
			@Override public boolean atOrganization(PermissionFunction fn, CallType ct) {
				return grants.stream().anyMatch(x -> doesPermissionAuthorize(x, org, fn, PermissionScope.ORGANIZATION, org, ct));
			}
		};
	}

	/**
	 * A check of {@code fn}, where CONFIGURATION_WRITE also stands for CONFIGURATION_READ -- as the
	 * declarative read gate and {@link #boardFunctions} treat it; the resolver itself does not.
	 */
	private static boolean orWrite(PermissionFunction fn, java.util.function.Predicate<PermissionFunction> check) {
		return check.test(fn) || (PermissionFunction.CONFIGURATION_READ == fn && check.test(PermissionFunction.CONFIGURATION_WRITE));
	}

	/** As above for a signed-in user: the user's own grants and their teams'; org admin passes. */
	public WhoUpdated userOnBoard(UserData ud, UUID org, UUID board, Collection<PermissionFunction> functions,
			CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		for (PermissionFunction fn : functions) {
			if (!orWrite(fn, f -> boardPermission(ud, org, board, f, f == fn ? ct : CallType.WRITE))) return null;
		}
		return WhoUpdated.getWhoUpdated(ud);
	}

	/** The resolver over a set of grants, for callers and tests that already hold them. */
	boolean boardPermission(Collection<UserPermission> permissions, UUID org, UUID board,
			@NonNull PermissionFunction function, CallType ct) {
		return null != permissions && permissions.stream()
				.anyMatch(x -> doesPermissionAuthorize(x, org, function, PermissionScope.BOARD, board, ct));
	}

	/**
	 * A user's consent to add or remove a board perspective (board-permissions.md D9): BOARD_WRITE and
	 * CONFIGURATION_WRITE at WRITE covering the PERSPECTIVE object -- a grant on it, or organization
	 * coverage; the org's admin passes, as everywhere.
	 */
	public io.reliza.service.BoardPerspectiveService.PerspectiveConsent perspectiveConsent(UserData ud, UUID org) {
		if (null == ud) return io.reliza.service.BoardPerspectiveService.PerspectiveConsent.NONE;
		// a global admin lacks nothing and is an organization admin for the TEA gates
		if (ud.isGlobalAdmin()) return consentOf((fn, p) -> true, TeaProfileService.TeaCaller.ORG_ADMIN);
		Set<UserPermission> grants = organizationService.obtainCombinedUserOrgPermissions(ud, org).getOrgPermissionsAsSet(org);
		return consentOf((fn, p) -> grants.stream().anyMatch(x -> doesPermissionAuthorize(x, org, fn,
				PermissionScope.PERSPECTIVE, p, CallType.WRITE)), teaCaller(ud, org));
	}

	/**
	 * The caller's standing for the TEA gates (task TEA-9): ORG_ADMIN for a global admin or a holder
	 * of organization ADMIN, else SCOPE_ADMIN. It answers no right on an object: the board paths and
	 * the wiring basis keep it; a person's path on a TEA profile object uses
	 * {@link #teaCaller(UserData, UUID, TeaProfileData.TeaProfileScope, UUID)} (task FDAW-36).
	 */
	public TeaProfileService.TeaCaller teaCaller(UserData ud, UUID org) {
		if (null == ud || null == org) return TeaProfileService.TeaCaller.SCOPE_ADMIN;
		if (ud.isGlobalAdmin()) return TeaProfileService.TeaCaller.ORG_ADMIN;
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(org);
		if (od.isEmpty()) return TeaProfileService.TeaCaller.SCOPE_ADMIN;
		return isUserAuthorizedForObject(ud, PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, org,
				List.of(od.get()), CallType.ADMIN) ? TeaProfileService.TeaCaller.ORG_ADMIN
						: TeaProfileService.TeaCaller.SCOPE_ADMIN;
	}

	/**
	 * The caller's standing on a TEA profile object (task FDAW-36, FDAW-25 3.3): ORG_ADMIN as
	 * {@link #teaCaller(UserData, UUID)} answers it, else SCOPE_PUBLISHER for a holder of
	 * PUBLISH_EXTERNALLY at WRITE on the object (COMPONENT: the component; PERSPECTIVE and
	 * ORGANIZATION: at ORGANIZATION scope), else SCOPE_ADMIN. A null user or org is SCOPE_ADMIN.
	 */
	public TeaProfileService.TeaCaller teaCaller(UserData ud, UUID org, TeaProfileData.TeaProfileScope scope,
			UUID object) {
		if (null == ud || null == org) return TeaProfileService.TeaCaller.SCOPE_ADMIN;
		TeaProfileService.TeaCaller standing = teaCaller(ud, org);
		if (TeaProfileService.TeaCaller.ORG_ADMIN == standing) return standing;
		return holdsPublishExternally(ud, org, scope, object) ? TeaProfileService.TeaCaller.SCOPE_PUBLISHER
				: TeaProfileService.TeaCaller.SCOPE_ADMIN;
	}

	private boolean holdsPublishExternally(UserData ud, UUID org, TeaProfileData.TeaProfileScope scope, UUID object) {
		if (TeaProfileData.TeaProfileScope.COMPONENT == scope) {
			if (null == object) return false;
			Optional<ComponentData> cd = getComponentService.getComponentData(object).filter(c -> org.equals(c.getOrg()));
			return cd.isPresent() && isUserAuthorizedForObject(ud, PermissionFunction.PUBLISH_EXTERNALLY,
					PermissionScope.COMPONENT, object, List.of(cd.get()), CallType.WRITE);
		}
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(org);
		return od.isPresent() && isUserAuthorizedForObject(ud, PermissionFunction.PUBLISH_EXTERNALLY,
				PermissionScope.ORGANIZATION, org, List.of(od.get()), CallType.WRITE);
	}

	/**
	 * An API key's consent, as above: a FREEFORM key's grants, a USER key's intersected with its
	 * owner's. A key that is not an RBAC key carries no functions and consents to nothing.
	 */
	public io.reliza.service.BoardPerspectiveService.PerspectiveConsent perspectiveConsent(AuthHeaderParse ahp, UUID org)
			throws RelizaException {
		if (null == ahp || !ahp.isRbacKey()) return io.reliza.service.BoardPerspectiveService.PerspectiveConsent.NONE;
		RbacKey key = resolveRbacKey(ahp);
		if (!org.equals(key.orgUuid())) return io.reliza.service.BoardPerspectiveService.PerspectiveConsent.NONE;
		Optional<Permissions> owner = ownerSide(key);
		// a key is never an organization admin for the TEA gates (TEA-9)
		return consentOf((fn, p) -> bothAuthorize(key, owner, org, fn, PermissionScope.PERSPECTIVE, p, CallType.WRITE),
				TeaProfileService.TeaCaller.SCOPE_ADMIN);
	}

	/**
	 * Rule 3 over one check per function: every consent function held at WRITE covering the
	 * perspective, and, for a refusal to name, the ones that are not; carrying the caller's
	 * {@code standing} for the TEA gate on the board's set change (task TEA-9).
	 */
	private static io.reliza.service.BoardPerspectiveService.PerspectiveConsent consentOf(
			java.util.function.BiPredicate<PermissionFunction, UUID> holds, TeaProfileService.TeaCaller standing) {
		return new io.reliza.service.BoardPerspectiveService.PerspectiveConsent() {
			@Override public TeaProfileService.TeaCaller teaCaller() {
				return standing;
			}
			@Override public boolean allows(UUID perspective) {
				return lacking(perspective).isEmpty();
			}
			@Override public List<PermissionFunction> lacking(UUID perspective) {
				return io.reliza.service.BoardPerspectiveService.CONSENT_FUNCTIONS.stream()
						.filter(fn -> !holds.test(fn, perspective)).toList();
			}
		};
	}

	/** The board functions and the call type each is checked at: its tier floor (board-permissions.md D4). */
	static final Map<PermissionFunction, CallType> BOARD_FUNCTION_FLOORS = Map.of(
			PermissionFunction.BOARD_READ, CallType.READ,
			PermissionFunction.BOARD_AGENT, CallType.READ,
			PermissionFunction.BOARD_WRITE, CallType.WRITE);

	/**
	 * What a user may do on a board: the board functions held at their floors, and the configuration
	 * functions when a grant carrying them covers the board -- CONFIGURATION_WRITE implying
	 * CONFIGURATION_READ, as its callers treat it. For a caller's own view of a board.
	 */
	public Set<PermissionFunction> boardFunctions(UserData ud, UUID org, UUID board) {
		if (null == ud || null == org || null == board) return Set.of();
		if (ud.isGlobalAdmin()) return allBoardFunctions();
		return boardFunctions(organizationService.obtainCombinedUserOrgPermissions(ud, org).getOrgPermissionsAsSet(org),
				org, board);
	}

	Set<PermissionFunction> boardFunctions(Collection<UserPermission> permissions, UUID org, UUID board) {
		Set<PermissionFunction> out = java.util.EnumSet.noneOf(PermissionFunction.class);
		BOARD_FUNCTION_FLOORS.forEach((fn, ct) -> {
			if (boardPermission(permissions, org, board, fn, ct)) out.add(fn);
		});
		if (boardPermission(permissions, org, board, PermissionFunction.CONFIGURATION_WRITE, CallType.WRITE)) {
			out.add(PermissionFunction.CONFIGURATION_WRITE);
			out.add(PermissionFunction.CONFIGURATION_READ);
		} else if (boardPermission(permissions, org, board, PermissionFunction.CONFIGURATION_READ, CallType.READ)) {
			out.add(PermissionFunction.CONFIGURATION_READ);
		}
		return out;
	}

	/** As {@link #boardFunctions(UserData, UUID, UUID)} for an API key: a USER key's grants intersected with its owner's. */
	public Set<PermissionFunction> boardFunctions(AuthHeaderParse ahp, UUID org, UUID board) {
		if (null == ahp || !ahp.isRbacKey() || null == org || null == board) return Set.of();
		RbacKey key = resolveRbacKey(ahp);
		if (!org.equals(key.orgUuid())) return Set.of();
		Optional<Permissions> owner = ownerSide(key);
		Set<PermissionFunction> out = java.util.EnumSet.noneOf(PermissionFunction.class);
		BOARD_FUNCTION_FLOORS.forEach((fn, ct) -> {
			if (bothAuthorize(key, owner, org, fn, PermissionScope.BOARD, board, ct)) out.add(fn);
		});
		if (bothAuthorize(key, owner, org, PermissionFunction.CONFIGURATION_WRITE, PermissionScope.BOARD, board, CallType.WRITE)) {
			out.add(PermissionFunction.CONFIGURATION_WRITE);
			out.add(PermissionFunction.CONFIGURATION_READ);
		} else if (bothAuthorize(key, owner, org, PermissionFunction.CONFIGURATION_READ, PermissionScope.BOARD, board, CallType.READ)) {
			out.add(PermissionFunction.CONFIGURATION_READ);
		}
		return out;
	}

	private static Set<PermissionFunction> allBoardFunctions() {
		return java.util.EnumSet.of(PermissionFunction.BOARD_READ, PermissionFunction.BOARD_AGENT,
				PermissionFunction.BOARD_WRITE, PermissionFunction.CONFIGURATION_READ, PermissionFunction.CONFIGURATION_WRITE);
	}

	/**
	 * Refuse a grant naming a BOARD object that is not a board of the organization, or a PERSPECTIVE
	 * object that is not a live perspective (real or product-derived) of the organization (TPF-15).
	 * The user, team and API key permission inputs call this before storing; a grant on an object
	 * nobody can resolve would sit in the permission JSON covering nothing.
	 */
	public void assertGrantObjectExists(UUID org, PermissionScope scope, UUID object) throws RelizaException {
		if (PermissionScope.PERSPECTIVE == scope) { ossPerspectiveService.requireLivePerspective(org, object); return; }
		if (PermissionScope.BOARD != scope) return;
		boolean ours = null != object && null != org && agentBoardRepository.findById(object)
				.map(AgentBoardData::dataFromRecord)
				.filter(bd -> org.equals(bd.getOrg())).isPresent();
		if (!ours) throw new RelizaException("A BOARD grant names " + object + ", which is not a board of this organization");
	}

	/** {@link #assertGrantObjectExists} over the user and API key permission inputs. */
	public void assertGrantObjectsExist(UUID org, Collection<PermissionDto> permissions) throws RelizaException {
		if (null == permissions) return;
		for (PermissionDto p : permissions) {
			if (null != p) assertGrantObjectExists(org, p.scope(), p.object());
		}
	}

	/**
	 * The components a single permission covers, following the cascade described above. Shared by
	 * the per-object check and by {@link #readableComponentUuids} so both expand a grant the same way.
	 */
	private List<ComponentData> componentsInScope (UserPermission permission, UUID org, PermissionType resolvedPt) {
		// A BOARD grant, like RELEASE, BRANCH and INSTANCE ones, expands to no component: a board
		// grant reaches no component, branch or release (board-permissions.md D1).
		List<ComponentData> authorizedComponents = new LinkedList<>();
		if (permission.getScope() == PermissionScope.PERSPECTIVE) {
			// doesPermissionCoverRelease enters here without permissionClearsCall, so the live-grant
			// rule is applied again (task TEA-8, D6).
			if (!isLivePerspectiveGrant(permission, org)) {
				return List.of();
			}
			authorizedComponents = getComponentService.listComponentsByPerspective(permission.getObject());
		} else if (permission.getScope() == PermissionScope.COMPONENT) {
			var ocd = getComponentService.getComponentData(permission.getObject());
			if (ocd.isEmpty() || !org.equals(ocd.get().getOrg())) {
				log.error("Empty or wrong match for user permission with org = {}, requested under org = {} with permission object = {}",
						permission.getOrg(), org, permission.getObject());
				return List.of();
			}
			authorizedComponents.add(ocd.get());
			boolean isProduct = ocd.get().getType() == ComponentData.ComponentType.PRODUCT;
			boolean writeOrAdminCall = resolvedPt != null
					&& resolvedPt.ordinal() >= PermissionType.READ_WRITE.ordinal();
			if (!(isProduct && writeOrAdminCall)) {
				var childCompList = getComponentService.listComponentsByProduct(permission.getObject());
				authorizedComponents.addAll(childCompList);
			}
		}
		return authorizedComponents;
	}
	
	private boolean doComponentsContainObject (List<ComponentData> authorizedComponents, UUID org, PermissionScope objectType, UUID objectUuid) {
		if (null == authorizedComponents || authorizedComponents.isEmpty()) {
			return false;
		}
		switch (objectType) {
		case RELEASE:
			return doComponentsContainRelease(authorizedComponents, org, objectUuid);
		case BRANCH:
			return doComponentsContainBranch(authorizedComponents, objectUuid);
		case COMPONENT:
			return doComponentsContainComponent(authorizedComponents, objectUuid);
		default:
			return false;
		}
	}
	
	private boolean doComponentsContainRelease (List<ComponentData> authorizedComponents, @NonNull UUID org, @NonNull UUID releaseUuid) {
		var ord = sharedReleaseService.getReleaseData(releaseUuid, org);
		if (ord.isEmpty()) {
			return false;
		}
		UUID releaseComponent = ord.get().getComponent();
		return authorizedComponents.stream().anyMatch(x -> x.getUuid().equals(releaseComponent));
	}
	
	private boolean doComponentsContainBranch (List<ComponentData> authorizedComponents, @NonNull UUID branchUuid) {
		var obd = branchService.getBranchData(branchUuid);
		if (obd.isEmpty()) {
			return false;
		}
		UUID branchComponent = obd.get().getComponent();
		return authorizedComponents.stream().anyMatch(x -> x.getUuid().equals(branchComponent));
	}
	
	private boolean doComponentsContainComponent (List<ComponentData> authorizedComponents, @NonNull UUID componentUuid) {
		var ocd = getComponentService.getComponentData(componentUuid);
		if (ocd.isEmpty()) {
			return false;
		}
		return authorizedComponents.stream().anyMatch(x -> x.getUuid().equals(componentUuid));
	}
	
	public AuthorizationStatus isUserAuthorizedOrgWide(UserData ud, UUID org, CallType ct) {
		AuthorizationStatus as = AuthorizationStatus.AUTHORIZED;
		boolean authorized = false;
		try {
			Optional<OrganizationData> od = Optional.empty();
			if (null != org) od = getOrganizationService.getOrganizationData(org);
			
			authorized = (od.isPresent() && null != ud && ud.isGlobalAdmin());
			boolean acceptedAndVerified = hasUserAcceptedAndVerified(ud);
			// special case for init call
			if (!authorized && od.isPresent() && ct == CallType.INIT && acceptedAndVerified) {
					authorized = true;
			}
			if (!authorized && od.isPresent() && acceptedAndVerified) {
				// for now, all permissions are only resolved on org level - TODO - allow by resource group
				Optional<UserPermission> oup = organizationService.obtainUserOrgPermission(ud, org);
				switch (ct) {
				case ADMIN:
					if (oup.isPresent() && oup.get().getType() == PermissionType.ADMIN) {
						authorized = true;
					}
					break;
				case WRITE:
					if (oup.isPresent() && oup.get().getType().ordinal() >= PermissionType.READ_WRITE.ordinal()) {
						authorized = true;
					}
					break;
				case READ:
					if ((oup.isPresent() && oup.get().getType().ordinal() >= PermissionType.READ_ONLY.ordinal())) {
						authorized = true;
					}
					break;
				case ESSENTIAL_READ:
					if ((oup.isPresent() && oup.get().getType().ordinal() >= PermissionType.ESSENTIAL_READ.ordinal())) {
						authorized = true;
					}
					break;
				case GLOBAL_ADMIN:
				case INIT:
					authorized = true;
					break;
				}
			}
		} catch (Exception e) {
			log.warn("Exception when trying to authorize user, deem as not authorized", e);
			authorized = false;
		}
		if (!authorized) {
			as = AuthorizationStatus.FORBIDDEN;
		}
		return as;
	}
	
	private boolean isUserAuthorizedOrgWide(UserData ud, UUID org, HttpServletResponse response, CallType ct) {
		AuthorizationStatus as = isUserAuthorizedOrgWide(ud, org, ct);
		boolean authorized = (as == AuthorizationStatus.AUTHORIZED);
		if (!authorized) {
			try {
				if (!response.isCommitted()) response.sendError(HttpStatus.FORBIDDEN.value(), "You do not have permissions to this resource");
			} catch (IOException e) {
				log.error("IO error when sending response", e);
				// re-throw
				throw new IllegalStateException("IO error when sending error response");
			}
		}
		return authorized;
	}


	
	public UUID getMatchingOrg (Collection<RelizaObject> ros) {
		UUID org = null;
		boolean orgMatch = (null != ros && !ros.isEmpty());
		if (orgMatch) {
			var rosIter = ros.iterator();
			while (orgMatch && rosIter.hasNext()) {
				var ro = rosIter.next();
				if (null == org && null != ro) org = ro.getOrg();
				if (null == ro || null == org || !org.equals(ro.getOrg())) orgMatch = false; 
			}
		}
		if (!orgMatch) org = null;
		return org;
	}
	
	public RelizaObject resolveRelizaObjectFromApiId (@NonNull AuthHeaderParse ahp, String classType) {
		RelizaObject ro = null;
		if (classType.equals(CommonVariables.COMPONENT_FIELD)
				&& ApiTypeEnum.COMPONENT == ahp.getType()) {
			Optional<ComponentData> ocd = getComponentService.getComponentData(ahp.getObjUuid());
			ro = ocd.isPresent() ? ocd.get() : null;
		} else if (classType.equals(CommonVariables.ORGANIZATION_FIELD)) {
			Optional<OrganizationData> od = getOrganizationService.getOrganizationData(ahp.getObjUuid());
			ro = od.isPresent() ? od.get() : null;
		}
		return ro;
	}
	
	public AuthorizationResponse isApiKeyAuthorized(AuthHeaderParse ahp, List<ApiTypeEnum> supportedApiTypes, UUID org, 
			CallType ct, RelizaObject ro) throws RelizaException {
		validateSystemOperational(ct);
		AuthorizationResponse ar = AuthorizationResponse.initialize(InitType.ALLOW);
		UUID matchingKey = null;
		
		if (ahp == null) {
			AuthorizationResponse.forbid(ar, "Invalid authorization type");
		}
		
		if (AuthorizationResponse.isAllowed(ar) && !supportedApiTypes.contains(ahp.getType())) {
			AuthorizationResponse.forbid(ar, "Unsupported object type");
		}
		
		if (AuthorizationResponse.isAllowed(ar)) {
			boolean orgMatch = (null != ro && null != org && org.equals(ro.getOrg()));
			if (!orgMatch) {
				AuthorizationResponse.forbid(ar, "Org mismatch");
				if (null != ro) log.error("SECURITY: org mismatch, requested org = " + org + " , ro org = " + ro.getOrg());
			}
		}
		
		if (AuthorizationResponse.isAllowed(ar)) {
			matchingKey = isProgrammaticAccessAuthorized(ahp, ct);
			if (null == matchingKey) {
				AuthorizationResponse.forbid(ar, "Key unauthorized");
			}
		}
		
		if (AuthorizationResponse.isAllowed(ar)) confirmApiKeyAccess(ar, ahp, matchingKey, ro, ct);
		
		if (AuthorizationResponse.isAllowed(ar)) {
			WhoUpdated wu = WhoUpdated.getApiWhoUpdated(matchingKey, ahp.getRemoteIp());
			ar.setWhoUpdated(wu);
		}
		gqlValidateAuthorizationResponse(ar);
		return ar;
	}
	
	/**
	 * Checks in-memory license and sealed status before any authorization.
	 * Global admin calls are always allowed (needed for unsealing and license upload).
	 * @throws RelizaException 
	 * @throws AccessDeniedException if system is sealed or license is invalid
	 */
	public void validateSystemOperational(CallType ct) throws RelizaException {
		if (ct == CallType.GLOBAL_ADMIN || ct == CallType.INIT) {
			return;
		}
		if (licenseStatus.isSystemSealed()) {
			throw new RelizaException("System is sealed. Please unseal the system first.");
		}
		if (!licenseStatus.isLicenseValid()) {
			throw new RelizaException("License is invalid or expired. Please upload a valid license.");
		}
	}

	public void gqlValidateAuthorizationResponse(AuthorizationResponse ar) {
		if (!AuthorizationResponse.isAllowed(ar)) {
			if (ar.getHttpStatus() == HttpStatus.FORBIDDEN || ar.getHttpStatus() == HttpStatus.EXPECTATION_FAILED) {
				throw new AccessDeniedException(ar.getMessage());
			} else if (ar.getHttpStatus() == HttpStatus.NOT_FOUND) {
				throw new DgsEntityNotFoundException(ar.getMessage());
			} else {
				throw new RuntimeException(ar.getMessage());
			}
		}
	}
	
	private void confirmApiKeyAccess(AuthorizationResponse ar, AuthHeaderParse ahp, UUID apiKeyId, RelizaObject ro, CallType ct) {
		Optional<ApiKeyDto> oakd = apiKeyService.getApiKeyDto(apiKeyId);
		if (oakd.isEmpty()) {
			AuthorizationResponse.forbid(ar, ForbidType.EXPECTATION_FAILED, "Invalid Api Key");
		}
		if (AuthorizationResponse.isAllowed(ar) && oakd.isPresent()) {
			// confirm if ro and api key have matching organizations
			ApiKeyDto akd = oakd.get();
			if (!ro.getOrg().equals(akd.getOrg())) {
				AuthorizationResponse.forbid(ar, "Org mismatch");
				log.error("SECURITY: org mismatch, api key org={} ro org={} ro uuid={}",
						akd.getOrg(), ro.getOrg(), ro.getUuid());
			}
			
			if (akd.getType() == ApiTypeEnum.ORGANIZATION && ct == CallType.READ && akd.getObject().equals(ro.getOrg())) {
				// authorized
			} else if (akd.getType() == ApiTypeEnum.ORGANIZATION_RW && akd.getObject().equals(ro.getOrg())) {
				// authorized
			} else if (akd.getType() == ahp.getType() && akd.getObject().equals(ro.getUuid())) {
				// authorized
			} else {
				AuthorizationResponse.forbid(ar, "Api Key missing permissions");
			}
		}
	}

	public UUID isProgrammaticAccessAuthorized(AuthHeaderParse ahp, CallType ct) {
		return isProgrammaticAccessAuthorized(ahp, null, RequestType.GRAPHQL, ct);
	}
	
	public UUID isProgrammaticAccessAuthorized(AuthHeaderParse ahp, HttpServletResponse response, CallType ct) {
		return isProgrammaticAccessAuthorized(ahp, response, RequestType.REST, ct);
	}
	
	/**
	 * 
	 * @param ahp
	 * @param response
	 * @param rt
	 * @return if authorized, returns matching key UUID, otherwise returns null
	 */
	public UUID isProgrammaticAccessAuthorized(AuthHeaderParse ahp, HttpServletResponse response, RequestType rt, CallType ct) {
		UUID matchingKeyId = null;;
		String apiKey = ahp.getApiKey();
		if (StringUtils.isNotEmpty(apiKey) || ahp.getVerifiedKeyUuid() != null) matchingKeyId = apiKeyService.isMatchingApiKey(ahp);
		if (null == matchingKeyId) {
			log.warn("SECURITY: programmatic auth failed for {} ip={}", ahp.canonicalId(), ahp.getRemoteIp());
			try {
				if (rt == RequestType.REST) {
					response.sendError(HttpStatus.FORBIDDEN.value(), "You do not have permissions to this resource");
				}
			} catch (IOException e) {
				log.error("IO error when sending response", e);
				// re-throw
				throw new RuntimeException("IO error when sending error response");
			}
		}

		Optional<ApiKeyData> oakd = apiKeyService.getApiKeyData(matchingKeyId);
		if(oakd.isPresent()){
			ApiKeyData akd = oakd.get();
			apiKeyAccessService.recordApiKeyAccess(matchingKeyId, ahp.getRemoteIp(), akd.getOrg(), ahp.getApiKeyId());

		}
		return matchingKeyId;
	}
	
	/**
	 * A programmatic principal whose key has been verified, with the key's organization. The
	 * principal carries the verification (a bearer principal as it came; a Basic one re-issued as
	 * a verified-key principal), so the authorization that follows does not verify the secret again
	 * and records the key access once.
	 */
	public record VerifiedProgrammaticKey(AuthHeaderParse principal, UUID org) {}

	/**
	 * Verify the calling programmatic key before the object it is authorized against is known: a
	 * write addressed by a bare release uuid, whose component is read off the release, scopes that
	 * lookup to {@link VerifiedProgrammaticKey#org()} so another organization's object reads "not
	 * found" exactly like a missing one. It authorizes nothing by itself: the caller still runs the
	 * object authorization, with {@link VerifiedProgrammaticKey#principal()}, before writing.
	 *
	 * @throws AccessDeniedException when the key does not verify or is refused at key level (before
	 *         any lookup, so the refusal says nothing about the uuids in the request)
	 */
	public VerifiedProgrammaticKey verifyProgrammaticKey(AuthHeaderParse ahp) {
		if (null == ahp || (StringUtils.isEmpty(ahp.getApiKey()) && null == ahp.getVerifiedKeyUuid())) {
			throw new AccessDeniedException("Key unauthorized");
		}
		// Key-level refusals happen here, before any lookup, so a caller never sees them as an
		// object "not found": for RBAC keys that is resolveRbacKey (a USER key whose owner is not
		// an active member of the org, a FEDERATED identity presented without its exchange).
		UUID keyUuid = ahp.isRbacKey() ? resolveRbacKey(ahp).keyUuid() : apiKeyService.isMatchingApiKey(ahp);
		Optional<ApiKey> oak = (null == keyUuid) ? Optional.empty() : apiKeyService.getApiKey(keyUuid);
		if (oak.isEmpty()) throw new AccessDeniedException("Key unauthorized");
		AuthHeaderParse principal = (null != ahp.getVerifiedKeyUuid()) ? ahp
				: AuthHeaderParse.fromVerifiedKey(oak.get(), ahp.getMatchedSecretSlot(), ahp.getRemoteIp());
		return new VerifiedProgrammaticKey(principal, oak.get().getOrg());
	}

	/**
	 * @param owner the personal (USER) key's owner, set only where a caller needs to tell a person's key from the
	 *        organization's (the board apply, task SPLIT-5 D11); null for a FREEFORM or federated key, a browser-login
	 *        session on one included, and on every other path
	 */
	public record FreeformKeyVerification(WhoUpdated whoUpdated, UUID orgUuid, UUID apiKeyUuid, UserData owner) {
		public FreeformKeyVerification(WhoUpdated whoUpdated, UUID orgUuid, UUID apiKeyUuid) {
			this(whoUpdated, orgUuid, apiKeyUuid, null);
		}
	}

	/**
	 * Permissions a personal key may store: the requested set reduced to what its owner holds right
	 * now. The organization-wide level drops to the owner's, functions the owner lacks are removed,
	 * object permissions fall to the highest level the owner has on that object (through the same
	 * cascade the runtime check uses) and are dropped when the owner cannot read the object at all.
	 * Approvals pass through; they are validated by the caller. Call-time intersection stays the
	 * second line, so nothing here is security-critical, it keeps the stored ceiling honest.
	 */
	public record ClampedPermissions(PermissionType orgType, List<PermissionDto> permissions, List<String> reductions) {}

	private static final PermissionType[] LEVELS = { PermissionType.ADMIN, PermissionType.READ_WRITE, PermissionType.READ_ONLY, PermissionType.ESSENTIAL_READ };

	private static CallType callTypeOf(PermissionType t) {
		return switch (t) {
			case ADMIN -> CallType.ADMIN;
			case READ_WRITE -> CallType.WRITE;
			case READ_ONLY -> CallType.READ;
			case ESSENTIAL_READ -> CallType.ESSENTIAL_READ;
			default -> null;
		};
	}

	public ClampedPermissions clampToOwner(UserData owner, UUID org, PermissionType requestedOrgType, List<PermissionDto> requested) {
		Permissions ownerPerms = organizationService.obtainCombinedUserOrgPermissions(owner, org);
		return clamp(ownerPerms.getOrgPermissionsAsSet(org), owner.isGlobalAdmin(), owner.getUuid(), org, requestedOrgType, requested);
	}

	/** The clamp over an explicit owner permission set; the entry point above resolves the set. Package-private for tests. */
	ClampedPermissions clamp(Set<UserPermission> ownerSet, boolean globalAdmin, UUID ownerUuid, UUID org, PermissionType requestedOrgType, List<PermissionDto> requested) {
		List<String> reductions = new java.util.ArrayList<>();
		Optional<UserPermission> ownerOrg = ownerSet.stream().filter(p -> p.getScope() == PermissionScope.ORGANIZATION && org.equals(p.getObject())).findFirst();
		boolean ownerAdmin = globalAdmin || ownerOrg.map(p -> p.getType() == PermissionType.ADMIN).orElse(false);
		PermissionType orgType = requestedOrgType == null ? PermissionType.NONE : requestedOrgType;
		if (!ownerAdmin) {
			PermissionType ownerLevel = ownerOrg.map(UserPermission::getType).orElse(PermissionType.NONE);
			if (orgType.ordinal() > ownerLevel.ordinal()) {
				reductions.add("organization-wide " + orgType + " reduced to " + ownerLevel);
				orgType = ownerLevel;
			}
		}
		List<PermissionDto> out = new java.util.ArrayList<>();
		for (PermissionDto p : requested == null ? List.<PermissionDto>of() : requested) {
			if (p.scope() == null || p.type() == null || p.type() == PermissionType.NONE) continue;
			Set<PermissionFunction> wanted = p.functions() == null ? Set.of() : p.functions();
			if (p.scope() == PermissionScope.ORGANIZATION) {
				if (orgType == PermissionType.NONE) { reductions.add("organization-wide permission dropped"); continue; }
				Set<PermissionFunction> allowed = ownerAdmin ? wanted : intersect(wanted, ownerOrg.map(UserPermission::getFunctions).orElse(Set.of()));
				if (!allowed.equals(wanted)) reductions.add("organization-wide functions reduced to " + allowed);
				out.add(new PermissionDto(org, PermissionScope.ORGANIZATION, org, orgType, allowed, p.approvals()));
				continue;
			}
			if (p.object() == null) continue;
			PermissionType granted = null;
			Set<PermissionFunction> ownerFunctions = new java.util.LinkedHashSet<>();
			for (PermissionType level : LEVELS) {
				if (level.ordinal() > p.type().ordinal()) continue;
				CallType ct = callTypeOf(level);
				List<UserPermission> covering = ownerSet.stream()
						.filter(o -> doesPermissionAuthorize(o, org, PermissionFunction.RESOURCE, p.scope(), p.object(), ct)).toList();
				if (!covering.isEmpty()) {
					granted = level;
					for (UserPermission o : covering) {
						if (o.getScope() == PermissionScope.ORGANIZATION && o.getType() == PermissionType.ADMIN) ownerFunctions.addAll(wanted);
						else if (o.getFunctions() != null) ownerFunctions.addAll(o.getFunctions());
					}
					break;
				}
			}
			if (ownerAdmin) { granted = p.type(); ownerFunctions.addAll(wanted); }
			if (granted == null) { reductions.add(p.scope() + " " + p.object() + " dropped: owner cannot read it"); continue; }
			if (granted != p.type()) reductions.add(p.scope() + " " + p.object() + " " + p.type() + " reduced to " + granted);
			Set<PermissionFunction> allowed = intersect(wanted, ownerFunctions);
			if (!allowed.equals(wanted)) reductions.add(p.scope() + " " + p.object() + " functions reduced to " + allowed);
			out.add(new PermissionDto(org, p.scope(), p.object(), granted, allowed, p.approvals()));
		}
		// No owner: a declarative caller's ceiling check (task RD3-11), which refuses rather than clamps.
		if (!reductions.isEmpty() && null != ownerUuid) log.info("personal key permissions clamped to owner {} in org {}: {}", ownerUuid, org, reductions);
		return new ClampedPermissions(orgType, out, reductions);
	}

	/**
	 * The caller of a declarative key write, archive or mint (task RD3-11), as what it may give a key: a FREEFORM
	 * key's own grants, a USER key's with its owner's beside them, a legacy ORGANIZATION_RW key's
	 * organization-wide read-write. A key fits under the caller when the clamp a personal key goes through would
	 * take nothing from it, and the caller holds every approval role it gives.
	 */
	public ApiKeyDeclarativeService.Caller declaringCaller(AuthHeaderParse ahp, UUID org) {
		if (null != ahp && ahp.isRbacKey()) {
			RbacKey key = resolveRbacKey(ahp);
			Set<UserPermission> ownerSet = ownerSide(key).map(p -> p.getOrgPermissionsAsSet(org)).orElse(null);
			return callerOver(org, keyPermissions(key), ownerSet);
		}
		Permissions legacy = new Permissions();
		legacy.setPermission(org, PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, List.of(), List.of());
		return callerOver(org, legacy.getOrgPermissionsAsSet(org), null);
	}

	/** A caller holding this set, and for a personal key its owner's set too (null for none). Package-private for tests. */
	ApiKeyDeclarativeService.Caller callerOver(UUID org, Set<UserPermission> keySet, Set<UserPermission> ownerSet) {
		return new ApiKeyDeclarativeService.Caller() {
			@Override
			public List<String> excess(List<PermissionDto> demand) {
				List<String> out = new java.util.ArrayList<>(excessOver(org, keySet, demand));
				if (null != ownerSet) {
					for (String r : excessOver(org, ownerSet, demand)) out.add("its owner: " + r);
				}
				return out;
			}

			@Override
			public boolean orgAdmin() {
				return administers(org, keySet) && (null == ownerSet || administers(org, ownerSet));
			}
		};
	}

	private List<String> excessOver(UUID org, Set<UserPermission> rawHeld, List<PermissionDto> demand) {
		Set<UserPermission> held = withImpliedFunctions(rawHeld);
		PermissionType orgType = demand.stream().filter(d -> d.scope() == PermissionScope.ORGANIZATION && org.equals(d.object()))
				.map(PermissionDto::type).findFirst().orElse(null);
		List<String> out = new java.util.ArrayList<>(clamp(held, false, null, org, orgType, demand).reductions());
		if (administers(org, held)) return out;
		for (PermissionDto d : demand) {
			if (null == d.approvals() || d.approvals().isEmpty()) continue;
			Set<String> heldApprovals = new java.util.HashSet<>();
			for (UserPermission h : held) {
				boolean orgWide = h.getScope() == PermissionScope.ORGANIZATION && org.equals(h.getObject());
				boolean same = h.getScope() == d.scope() && java.util.Objects.equals(h.getObject(), d.object());
				if ((orgWide || same) && null != h.getApprovals()) heldApprovals.addAll(h.getApprovals());
			}
			Set<String> missing = new java.util.TreeSet<>(d.approvals());
			missing.removeAll(heldApprovals);
			if (!missing.isEmpty()) out.add(d.scope() + " " + d.object() + " approvals " + missing + " not held");
		}
		return out;
	}

	/**
	 * The caller's grants with the functions the gates read into them (RD3-11 T-2): BOARD_AGENT and BOARD_WRITE
	 * imply BOARD_READ ({@link PermissionFunction#satisfies}), and CONFIGURATION_WRITE stands for
	 * CONFIGURATION_READ as the declarative read gate treats it. So a writer can declare the read-only key a
	 * pipeline needs; a function no grant implies stays missing.
	 */
	static Set<UserPermission> withImpliedFunctions(Set<UserPermission> held) {
		Set<UserPermission> out = new java.util.LinkedHashSet<>();
		for (UserPermission p : held) {
			Set<PermissionFunction> fns = new java.util.LinkedHashSet<>(null == p.getFunctions() ? Set.of() : p.getFunctions());
			for (PermissionFunction f : PermissionFunction.values()) {
				if (PermissionFunction.anySatisfies(p.getFunctions(), f)) fns.add(f);
			}
			if (fns.contains(PermissionFunction.CONFIGURATION_WRITE)) fns.add(PermissionFunction.CONFIGURATION_READ);
			out.add(UserPermission.permissionFactory(p.getOrg(), p.getScope(), p.getObject(), p.getType(), fns, p.getApprovals()));
		}
		return out;
	}

	private static boolean administers(UUID org, Set<UserPermission> held) {
		return held.stream().anyMatch(p -> p.getScope() == PermissionScope.ORGANIZATION && org.equals(p.getObject())
				&& p.getType() == PermissionType.ADMIN);
	}

	private static Set<PermissionFunction> intersect(Set<PermissionFunction> a, Set<PermissionFunction> b) {
		Set<PermissionFunction> r = new java.util.LinkedHashSet<>(a);
		r.retainAll(b == null ? Set.of() : b);
		return r;
	}

	/**
	 * The components a user may read, the way the runtime check sees them: everything with
	 * organization-wide read, otherwise component grants plus the components of granted
	 * perspectives and, for read-level product grants, the components the product pulls in.
	 * Empty means "filter to nothing"; null means "no filter, sees all".
	 */
	public Set<UUID> readableComponentUuids(UserData ud, UUID org) {
		if (ud.isGlobalAdmin()) return null;
		Permissions perms = organizationService.obtainCombinedUserOrgPermissions(ud, org);
		return readableComponentUuids(perms.getOrgPermissionsAsSet(org), org);
	}

	/**
	 * The releases of {@code org} the user may read for {@code function}, as one precomputed
	 * predicate (SAFE-4 architecture 3.6). Each grant is expanded once here: a grant must clear
	 * the call ({@link #permissionClearsCall} at READ); an ORGANIZATION grant covers the org, a
	 * RELEASE grant its own release, a COMPONENT or PERSPECTIVE grant the components
	 * {@link #componentsInScope} expands it to for a read; BRANCH, BOARD and INSTANCE grants
	 * expand to no component and so cover no release. That is {@link #doesPermissionAuthorize}
	 * for objectType RELEASE with the release's component taken from the release itself.
	 *
	 * <p>{@link ReleaseReadability#covers} must stay equal to
	 * {@code isUserAuthorizedForObject(ud, function, RELEASE, rd.uuid, [rd], READ)} for every
	 * release of {@code org}; a change to either side changes both (ReleaseReadabilityTest).
	 */
	public ReleaseReadability releaseReadability(UserData ud, UUID org, @NonNull PermissionFunction function) {
		if (ud.isGlobalAdmin()) return ReleaseReadability.globalAdmin(org);
		if (null == org) return ReleaseReadability.of(null, false, Set.of(), Set.of());
		Set<UserPermission> perms = organizationService.obtainCombinedUserOrgPermissions(ud, org)
				.getOrgPermissionsAsSet(org);
		boolean orgWide = false;
		Set<UUID> releases = new HashSet<>();
		Set<UUID> components = new HashSet<>();
		for (UserPermission p : perms) {
			if (!permissionClearsCall(p, org, function, CallType.READ)) continue;
			switch (p.getScope()) {
			case ORGANIZATION:
				orgWide = true;
				break;
			case RELEASE:
				if (null != p.getObject()) releases.add(p.getObject());
				break;
			case COMPONENT:
			case PERSPECTIVE:
				componentsInScope(p, org, PermissionType.READ_ONLY).forEach(c -> components.add(c.getUuid()));
				break;
			default:
				break;
			}
		}
		return ReleaseReadability.of(org, orgWide, releases, components);
	}

	/** The set-only half, so it can be driven from a test without a database. */
	Set<UUID> readableComponentUuids(Set<UserPermission> set, UUID org) {
		return coveredComponentUuids(set, org, PermissionFunction.RESOURCE);
	}

	/**
	 * The components a set of grants covers for a read call needing {@code function}, expanded the way the
	 * per-object check expands them: null when an organization-wide grant clears the call (no filter), else the
	 * union of the component, product and perspective expansions. The TEA listing side (task TEA-3) asks it
	 * with {@code TEA_READ}.
	 */
	Set<UUID> coveredComponentUuids(Set<UserPermission> set, UUID org, PermissionFunction function) {
		Set<UUID> out = new java.util.HashSet<>();
		for (UserPermission p : set) {
			if (!permissionClearsCall(p, org, function, CallType.READ)) continue;
			if (p.getScope() == PermissionScope.ORGANIZATION) return null;
			componentsInScope(p, org, PermissionType.READ_ONLY).forEach(c -> out.add(c.getUuid()));
		}
		return out;
	}

	/**
	 * Instance uuids this user may read, gated the way the per-instance check gates them: a grant
	 * counts only if it clears a DEVOPS_READ read call, so an instance-scoped grant without that
	 * function lists nothing, exactly as it authorizes nothing. Null means "no filter, sees all".
	 */
	public Set<UUID> readableInstanceUuids(UserData ud, UUID org) {
		if (ud.isGlobalAdmin()) return null;
		Permissions perms = organizationService.obtainCombinedUserOrgPermissions(ud, org);
		return readableInstanceUuids(perms.getOrgPermissionsAsSet(org), org);
	}

	/** The set-only half, so it can be driven from a test without a database. */
	Set<UUID> readableInstanceUuids(Set<UserPermission> set, UUID org) {
		Set<UUID> out = new java.util.HashSet<>();
		for (UserPermission p : set) {
			if (!permissionClearsCall(p, org, PermissionFunction.DEVOPS_READ, CallType.READ)) continue;
			if (p.getScope() == PermissionScope.ORGANIZATION) return null;
			if (p.getScope() == PermissionScope.INSTANCE) out.add(p.getObject());
		}
		return out;
	}

	/** A key carrying its own permission set: FREEFORM, or USER whose set is a ceiling over the owner's. */
	private record RbacKey(UUID keyUuid, ApiKeyData akd, UUID orgUuid, UserData owner, ApiTypeEnum type, FederatedContext federation) {}

	private RbacKey resolveRbacKey(AuthHeaderParse ahp) {
		if (ahp == null || !ahp.isRbacKey())
			throw new AccessDeniedException("FREEFORM or USER API key required");
		UUID matchingKeyId = apiKeyService.isMatchingApiKey(ahp);
		if (matchingKeyId == null)
			throw new AccessDeniedException("Invalid API key");
		Optional<ApiKeyData> oakd = apiKeyService.getApiKeyData(matchingKeyId);
		if (oakd.isEmpty())
			throw new AccessDeniedException("API key data not found");
		ApiKeyData akd = oakd.get();
		UserData owner = null;
		if (ahp.getType() == ApiTypeEnum.USER) {
			UUID ownerUuid = apiKeyService.getApiKey(matchingKeyId).map(io.reliza.model.ApiKey::getObjectUuid).orElse(null);
			owner = ownerUuid == null ? null : userService.getUserData(ownerUuid).orElse(null);
			boolean member = owner != null && owner.getStatus() == UserStatus.ACTIVE
					&& (owner.isGlobalAdmin() || owner.getOrganizations().contains(akd.getOrg()));
			if (!member) {
				log.warn("SECURITY: user key {} refused, owner {} is not an active member of org {}", matchingKeyId, ownerUuid, akd.getOrg());
				throw new AccessDeniedException("Owner of this user key is not an active member of the organization");
			}
			// TPF-167 (D7 point 3, F-18): a USER key works only while its owner is admitted
			if (seatGate.outsideLicense(owner)) {
				log.warn("SECURITY: user key {} refused, owner {} is outside the licensed number of users", matchingKeyId, ownerUuid);
				throw new AccessDeniedException("Owner of this user key is outside the licensed number of users");
			}
		}
		if (ahp.getType() == ApiTypeEnum.FEDERATED && !ahp.isFederated()) {
			// an identity row never authenticates on its own: only an access token from a federated exchange carries it
			log.warn("SECURITY: federated identity {} presented without a federated exchange", matchingKeyId);
			throw new AccessDeniedException("Federated identities authenticate through the token endpoint only");
		}
		return new RbacKey(matchingKeyId, akd, akd.getOrg(), owner, ahp.getType(), ahp.getFederation());
	}

	/**
	 * The key's permissions in its org. FREEFORM: its own grants union every ACTIVE INTERNAL API key group of
	 * its organization holding it (TPF-91), the whole story. USER: the stored set, the ceiling the
	 * callers intersect with the owner. FEDERATED: the trust rules.
	 *
	 * <p>Consequences of the FREEFORM union (TPF-91): the stored-key coverage check
	 * {@code boardPermission(ApiKey, ...)} sees group grants (a key covers a board through its group),
	 * and {@code declaringCaller} lets a FREEFORM key declare keys up to its effective, group-included
	 * ceiling, consistent with what it may do itself. The groups are read on every call, no cache, so a
	 * removal, a deactivated group or a deleted key takes effect on the next call. The stored-key branch
	 * is {@link #effectiveStoredKeyPermissions}, which the browser query {@code combinedApiKeyOrgPermissions}
	 * also calls (TPF-123), so the display and every check share one implementation.
	 */
	private Set<UserPermission> keyPermissions(RbacKey key) {
		if (key.type() == ApiTypeEnum.FEDERATED) {
			// nothing is stored on the identity row: the trust rules and the calling repository decide on every call
			return federatedTrustRuleService.permissionsFor(key.orgUuid(), key.federation());
		}
		return effectiveStoredKeyPermissions(key.keyUuid(), key.type(), key.akd(), key.orgUuid());
	}

	/**
	 * The effective permissions of a STORED RBAC key in its organization (TPF-118/TPF-123 extracts this from
	 * keyPermissions so the browser read answers the rows every check enforces, from the same code):
	 * FREEFORM: its own grants union every ACTIVE INTERNAL API key group of the organization holding it (TPF-91),
	 * read per call, no cache; any other stored type (USER): its own grants, the ceiling the callers
	 * intersect with the owner. A FEDERATED identity stores no set and is not answered here: keyPermissions
	 * takes it to the trust rules before calling this.
	 */
	public Set<UserPermission> effectiveStoredKeyPermissions(UUID keyUuid, ApiTypeEnum type, ApiKeyData akd, UUID org) {
		Set<UserPermission> own = akd.getPermissions(org).getOrgPermissionsAsSet(org);
		if (type == ApiTypeEnum.FREEFORM) {
			// own grants union every ACTIVE INTERNAL API key group of this org holding the key (TPF-91); read per call, no cache
			return OrganizationService.combinePermissions(own, org,
					apiKeyGroupService.permissionSetsForKey(keyUuid, org, ApiKeyGroupKind.INTERNAL)).getOrgPermissionsAsSet(org);
		}
		return own;   // USER: the stored ceiling, intersected with ownerSide by the callers, exactly as today
	}

	/**
	 * USER keys: the owner's current permissions (groups included) form the other side of the
	 * intersection, so either side can be lowered at any time and the lowest wins. Empty means
	 * unconstrained: FREEFORM keys, or a global-admin owner (the ceiling still applies).
	 */
	private Optional<Permissions> ownerSide(RbacKey key) {
		if (key.owner() == null || key.owner().isGlobalAdmin()) return Optional.empty();
		return Optional.of(organizationService.obtainCombinedUserOrgPermissions(key.owner(), key.orgUuid()));
	}

	private boolean ownerAlsoAuthorizes(Optional<Permissions> ownerSide, Predicate<Permissions> test) {
		return ownerSide.isEmpty() || test.test(ownerSide.get());
	}

	/** Same object, same call: the key's set and (for USER keys) the owner's set must both authorize it. */
	private boolean bothAuthorize(RbacKey key, Optional<Permissions> ownerSide, UUID org, PermissionFunction function,
			PermissionScope objectType, UUID objectUuid, CallType ct) {
		boolean keyOk = keyPermissions(key).stream().anyMatch(x -> doesPermissionAuthorize(x, org, function, objectType, objectUuid, ct));
		return keyOk && ownerAlsoAuthorizes(ownerSide, p -> p.getOrgPermissionsAsSet(org).stream()
				.anyMatch(x -> doesPermissionAuthorize(x, org, function, objectType, objectUuid, ct)));
	}

	/** Actions through a USER key are attributed to the owner; FREEFORM keys stay attributed to the key. */
	private WhoUpdated whoUpdatedFor(RbacKey key, String ip) {
		return whoUpdatedFor(key, ip, null);
	}

	/** As above; a CLI-session actor (the user who logged in) is recorded on the write when present. */
	private WhoUpdated whoUpdatedFor(RbacKey key, String ip, UUID actorUser) {
		WhoUpdated wu = key.owner() != null
				? WhoUpdated.getWhoUpdated(ProgrammaticType.API, key.owner().getUuid(), ip)
				: WhoUpdated.getApiWhoUpdated(key.keyUuid(), ip);
		return actorUser != null ? wu.withActor(actorUser) : wu;
	}

	public FreeformKeyVerification verifyFreeformKeyForPermissionFunctions(AuthHeaderParse ahp,
			Set<PermissionFunction> requiredFunctions) throws RelizaException {
		return verifyFreeformKeyForPermissionFunctions(ahp, requiredFunctions, true);
	}

	public FreeformKeyVerification verifyFreeformKeyForPermissionFunctions(AuthHeaderParse ahp,
			Set<PermissionFunction> requiredFunctions, boolean recordAccess) throws RelizaException {
		validateSystemOperational(CallType.WRITE);
		RbacKey key = resolveRbacKey(ahp);
		UUID matchingKeyId = key.keyUuid();
		UUID orgUuid = key.orgUuid();
		Optional<UserPermission> oup = keyPermissions(key).stream()
				.filter(p -> p.getScope() == PermissionScope.ORGANIZATION && orgUuid.equals(p.getObject())).findFirst();
		if (oup.isEmpty())
			throw new AccessDeniedException("No org-wide permission on this key");
		UserPermission up = oup.get();
		if (up.getType().ordinal() < PermissionType.READ_WRITE.ordinal())
			throw new AccessDeniedException("Key requires org-wide READ_WRITE or ADMIN permission");
		if (!up.getFunctions().containsAll(requiredFunctions))
			throw new AccessDeniedException("Key missing required permission functions: " + requiredFunctions);
		// USER key: the owner must hold the same org-wide level and functions right now (org ADMIN covers every function)
		boolean ownerOk = ownerAlsoAuthorizes(ownerSide(key), p -> p.getPermission(orgUuid, PermissionScope.ORGANIZATION, orgUuid)
				.filter(o -> o.getType().ordinal() >= PermissionType.READ_WRITE.ordinal())
				.filter(o -> o.getType() == PermissionType.ADMIN || (o.getFunctions() != null && o.getFunctions().containsAll(requiredFunctions)))
				.isPresent());
		if (!ownerOk)
			throw new AccessDeniedException("Key owner lacks the org-wide permission or functions this key would need: " + requiredFunctions);
		if (recordAccess)
			apiKeyAccessService.recordApiKeyAccess(matchingKeyId, ahp.getRemoteIp(), orgUuid, ahp.getApiKeyId());
		return new FreeformKeyVerification(whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser()), orgUuid, matchingKeyId);
	}

	/**
	 * A federated identity creating a component: allowed only for its own repository (the VCS URI
	 * of the new component must be the calling repository) and only when a template rule that
	 * admitted it grants creation. Static permissions play no part; this is the one place where a
	 * TEMPLATE identity acts org-wide, and it is bound to the repository the token names.
	 */
	public FreeformKeyVerification isFederatedKeyAuthorizedToCreateUnderVcs(AuthHeaderParse ahp, UUID orgUuid, String vcsUri,
			Collection<RelizaObject> ros) throws RelizaException {
		validateSystemOperational(CallType.WRITE);
		RbacKey key = resolveRbacKey(ahp);
		if (!ahp.isFederatedIdentity()) throw new AccessDeniedException("Not a federated identity");
		final UUID org = getMatchingOrg(ros);
		boolean authorized = org != null && org.equals(key.orgUuid()) && org.equals(orgUuid)
				&& federatedTrustRuleService.mayCreateComponentUnder(org, key.federation(), vcsUri);
		if (!authorized) {
			log.warn("SECURITY: federated identity {} refused to create a component under {} in org {}", ahp.getFederation().repository(), vcsUri, orgUuid);
			throw new AccessDeniedException("This identity may only create components bound to its own repository, and only when a trust rule allows it");
		}
		apiKeyAccessService.recordApiKeyAccess(key.keyUuid(), ahp.getRemoteIp(), key.orgUuid(), ahp.getApiKeyId());
		return new FreeformKeyVerification(whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser()), key.orgUuid(), key.keyUuid());
	}

	public FreeformKeyVerification isFreeformKeyAuthorizedForAnyObjectGraphQL(AuthHeaderParse ahp,
			PermissionFunction function, PermissionScope objectType, Set<UUID> objectUuids,
			Collection<RelizaObject> ros) throws RelizaException {
		validateSystemOperational(CallType.READ);
		RbacKey key = resolveRbacKey(ahp);
		UUID matchingKeyId = key.keyUuid();
		UUID orgUuid = key.orgUuid();

		boolean authorized = false;
		if (objectUuids != null && !objectUuids.isEmpty()) {
			final UUID org = getMatchingOrg(ros);
			if (org != null) {
				Optional<Permissions> ownerSide = ownerSide(key);
				Iterator<UUID> objectIter = objectUuids.iterator();
				while (!authorized && objectIter.hasNext()) {
					UUID objectUuid = objectIter.next();
					authorized = bothAuthorize(key, ownerSide, org, function, objectType, objectUuid, CallType.READ);
				}
			}
		}
		if (!authorized)
			throw new AccessDeniedException("FreeForm key not authorized for this resource");

		apiKeyAccessService.recordApiKeyAccess(matchingKeyId, ahp.getRemoteIp(), orgUuid, ahp.getApiKeyId());
		return new FreeformKeyVerification(whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser()), orgUuid, matchingKeyId);
	}

	/**
	 * Single-object FREEFORM authorization with arbitrary CallType. Mirrors
	 * {@link #isUserAuthorizedForObjectGraphQL(UserData, PermissionFunction, PermissionScope, UUID, Collection, CallType)}
	 * but for FREEFORM API keys. Org is derived from {@code ros} via {@link #getMatchingOrg(Collection)},
	 * which also enforces that all supplied RelizaObjects belong to the same org as the key.
	 */
	/** The scopes whose grants can cover a board (board-permissions.md §2.1): every other scope covers none. */
	private static final Set<PermissionScope> BOARD_COVERING_SCOPES = java.util.EnumSet.of(PermissionScope.ORGANIZATION,
			PermissionScope.PERSPECTIVE, PermissionScope.BOARD);

	/**
	 * The calling RBAC key as the organization's, for a declarative board operation -- apply,
	 * archive, export (operator report 2026-10-02). No function is asked at organization scope: the
	 * operation judges the board it resolves, or each perspective a new board names, itself
	 * ({@link AgentBoardService}). What is asked here is that the key holds one of {@code functions}
	 * at the call type in a grant that can cover a board -- the organization, a perspective or a
	 * board -- and, for a USER key, that its owner does too, so a key with no board configuration
	 * anywhere (a CI key, say) cannot probe board files for the names a refusal would confirm.
	 * Refused as an access refusal, the form the organization gate it replaces gave (review S-4 on
	 * rearm-saas#765): the caller reads Not authorized, and the server log the function missing.
	 * What the board operation refuses past this point keeps the form it always had.
	 */
	public FreeformKeyVerification rbacKeyForBoardConfiguration(AuthHeaderParse ahp, UUID orgUuid, CallType ct,
			List<PermissionFunction> functions) throws RelizaException {
		validateSystemOperational(ct);
		RbacKey key = resolveRbacKey(ahp);
		if (null == orgUuid || !orgUuid.equals(key.orgUuid())) {
			throw new AccessDeniedException("FreeForm key not authorized for this resource");
		}
		Optional<Permissions> owner = ownerSide(key);
		boolean holds = functions.stream().anyMatch(fn -> holdsCoveringBoards(keyPermissions(key), orgUuid, fn, ct)
				&& ownerAlsoAuthorizes(owner, p -> holdsCoveringBoards(p.getOrgPermissionsAsSet(orgUuid), orgUuid, fn, ct)));
		if (!holds) {
			throw new AccessDeniedException("Not authorized: this needs " + functions.stream().map(Enum::name)
					.collect(java.util.stream.Collectors.joining(" or ")) + " on a board, a perspective or the organization");
		}
		apiKeyAccessService.recordApiKeyAccess(key.keyUuid(), ahp.getRemoteIp(), orgUuid, ahp.getApiKeyId());
		return new FreeformKeyVerification(whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser()), orgUuid, key.keyUuid(),
				key.owner());
	}

	private boolean holdsCoveringBoards(Collection<UserPermission> grants, UUID org, PermissionFunction fn, CallType ct) {
		return null != grants && grants.stream().anyMatch(x -> BOARD_COVERING_SCOPES.contains(x.getScope())
				&& permissionClearsCall(x, org, fn, ct));
	}

	/**
	 * The calling RBAC key, as the organization's, with no function checked here (task RD3-3): for a
	 * programmatic board read, whose gate checks BOARD_READ on each board it reads -- which BOARD_WRITE
	 * and BOARD_AGENT satisfy ({@link PermissionFunction#satisfies}). A key that writes a board, as
	 * Terraform's does, reads it without also holding AGENT. Refused when the key is another org's.
	 */
	public FreeformKeyVerification rbacKeyOfOrg(AuthHeaderParse ahp, UUID orgUuid, CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		RbacKey key = resolveRbacKey(ahp);
		if (null == orgUuid || !orgUuid.equals(key.orgUuid())) {
			throw new AccessDeniedException("FreeForm key not authorized for this resource");
		}
		return new FreeformKeyVerification(whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser()), key.orgUuid(),
				key.keyUuid());
	}

	/**
	 * Whether an RBAC key (FREEFORM, USER, FEDERATED) has RESOURCE WRITE on {@code object} at
	 * {@code scope} in {@code org}: the decision of {@link #isFreeformKeyAuthorizedForObjectGraphQL}
	 * without the refusal and without recording a key access (SCORE-52 ADR-2). A USER key is capped by
	 * its owner's current permissions, a FEDERATED key by its trust rules. A key refused at key level
	 * (an inactive USER-key owner, a FEDERATED identity without its exchange) answers false, as does a
	 * key of another organization.
	 */
	public boolean rbacKeyWrites(AuthHeaderParse ahp, UUID org, PermissionScope scope, UUID object) {
		return rbacKeyAuthorizes(ahp, org, PermissionFunction.RESOURCE, scope, object, CallType.WRITE);
	}

	/**
	 * Whether an RBAC key (FREEFORM, USER, FEDERATED) clears {@code function} at {@code ct} on
	 * {@code object} at {@code scope} in {@code org}, without the refusal and without recording a key
	 * access: {@link #rbacKeyWrites} generalised to any function and call type (SAFE-1 REQ-100). A USER
	 * key is capped by its owner's current permissions, a FEDERATED key by its trust rules. A key refused
	 * at key level (an inactive USER-key owner, a FEDERATED identity without its exchange) answers false,
	 * as does a key of another organization.
	 */
	public boolean rbacKeyAuthorizes(AuthHeaderParse ahp, UUID org, @NonNull PermissionFunction function,
			PermissionScope scope, UUID object, CallType ct) {
		RbacKey key;
		try {
			key = resolveRbacKey(ahp);
		} catch (AccessDeniedException e) {
			return false;
		}
		if (null == org || null == object || !org.equals(key.orgUuid())) {
			return false;
		}
		return bothAuthorize(key, ownerSide(key), org, function, scope, object, ct);
	}

	/**
	 * What a STORED FREEFORM or USER key holds now, for the import authority report (SAFE-1 REQ-111):
	 * an ACTIVE key of {@code org}; a USER key's grants intersected with its owner's current ones, the
	 * owner read through {@link CliSessionService#backerOf} (no backer: false). It mirrors the last steps
	 * of {@code boardPermission(ApiKey, ...)} without that method's usability checks, which ask whether
	 * the key can still act, not what it holds. Any other key type answers false.
	 */
	public boolean storedKeyAuthorizes(ApiKey key, UUID org, @NonNull PermissionFunction function,
			PermissionScope scope, UUID object, CallType ct) {
		if (null == key || null == org || null == object) return false;
		ApiTypeEnum type = key.getObjectType();
		if (ApiTypeEnum.FREEFORM != type && ApiTypeEnum.USER != type) return false;
		ApiKeyData akd = ApiKeyData.dataFromRecord(key);
		if (!org.equals(akd.getOrg()) || ApiKeyData.ApiKeyStatus.ACTIVE != akd.getStatus()) return false;
		UserData owner = null;
		if (ApiTypeEnum.USER == type) {
			Optional<UserData> backer = cliSessionService.backerOf(key, akd);
			if (backer.isEmpty()) return false;
			owner = backer.get();
		}
		RbacKey rk = new RbacKey(key.getUuid(), akd, org, owner, type, null);
		return bothAuthorize(rk, ownerSide(rk), org, function, scope, object, ct);
	}

	public FreeformKeyVerification isFreeformKeyAuthorizedForObjectGraphQL(AuthHeaderParse ahp,
			@NonNull PermissionFunction function, PermissionScope objectType, UUID objectUuid,
			Collection<RelizaObject> ros, CallType ct) throws RelizaException {
		validateSystemOperational(ct);
		RbacKey key = resolveRbacKey(ahp);
		UUID matchingKeyId = key.keyUuid();
		UUID orgUuid = key.orgUuid();

		boolean authorized = false;
		if (objectUuid != null) {
			final UUID org = getMatchingOrg(ros);
			if (org != null && org.equals(orgUuid)) {
				authorized = bothAuthorize(key, ownerSide(key), org, function, objectType, objectUuid, ct);
			}
		}
		if (!authorized)
			throw new AccessDeniedException("FreeForm key not authorized for this resource");

		apiKeyAccessService.recordApiKeyAccess(matchingKeyId, ahp.getRemoteIp(), orgUuid, ahp.getApiKeyId());
		return new FreeformKeyVerification(whoUpdatedFor(key, ahp.getRemoteIp(), ahp.getActorUser()), orgUuid, matchingKeyId);
	}

	/**
	 * Authorization check for an AI agent reading state attributed to
	 * its own session — release lookups, session show, anything where
	 * the agent should only see what it produced.
	 *
	 * <p>Chain of trust (all four checks must pass; any failure throws
	 * {@link AccessDeniedException} and is logged SECURITY-level):
	 * <ol>
	 *   <li>The calling FREEFORM key carries
	 *       {@code PermissionFunction.AGENT} at {@code ORGANIZATION}
	 *       scope (the persistent grant on the key).</li>
	 *   <li>The session identified by {@code sessionUuid} or
	 *       {@code clientSessionId} exists.</li>
	 *   <li>The session's owning root agent has an
	 *       {@code agentIdentity} that matches the calling key's
	 *       identity (resolved via the
	 *       {@code agent_identity_credentials} table — the key uuid is
	 *       the credential value).</li>
	 *   <li>The {@code releaseUuid} is attributed to that session —
	 *       at least one of the session's SCEs produced this release.</li>
	 * </ol>
	 *
	 * <p>Conceptually this is "AGENT permission at session scope" but
	 * it isn't expressed via the {@link PermissionScope} enum — the
	 * scope is enforced inline through the chain check above rather
	 * than carried on a {@link UserPermission} row, since it isn't a
	 * shape an operator could meaningfully grant ahead of time.
	 */
	/**
	 * The calling key owns this session: its resolved agent identity is the identity of the
	 * session's root agent.
	 *
	 * <p>For operations that act <em>as</em> the session rather than reading it -- filing an
	 * attestation, releasing a lock. Without this check any agent key in the organization could
	 * pass another agent's session uuid and have the record name that agent, which would make the
	 * whole attestation worthless: the point of it is who stood behind the claim.
	 */
	public FreeformKeyVerification assertFreeformKeyOwnsSession(AuthHeaderParse ahp, UUID sessionUuid)
			throws RelizaException {
		validateSystemOperational(CallType.WRITE);
		RbacKey key = resolveRbacKey(ahp);
		UUID matchingKeyId = key.keyUuid();
		UUID orgUuid = key.orgUuid();
		AgentSessionData session = agentSessionService.getSessionData(sessionUuid).orElse(null);
		if (session == null || !orgUuid.equals(session.getOrg())) {
			log.error("SECURITY: key {} referenced session {} which is not in its org {}",
					matchingKeyId, sessionUuid, orgUuid);
			throw new AccessDeniedException("Session not found");
		}
		AgentData rootAgent = agentService.getAgentData(session.getAgent()).orElse(null);
		if (rootAgent == null) {
			throw new AccessDeniedException("Session's root agent not found");
		}
		AgentIdentityData callerIdentity = agentIdentityService.findOrRegisterByCredential(
				orgUuid, AgentIdentityCredential.IdentityType.REARM_API_KEY, matchingKeyId.toString(),
				WhoUpdated.getApiWhoUpdated(matchingKeyId, ahp.getRemoteIp()));
		if (!callerIdentity.getUuid().equals(rootAgent.getAgentIdentity())) {
			log.error("SECURITY: key {} (identity {}) tried to act as session {}, owned by agent {} "
					+ "with identity {}", matchingKeyId, callerIdentity.getUuid(), sessionUuid,
					rootAgent.getUuid(), rootAgent.getAgentIdentity());
			throw new AccessDeniedException("Session not owned by calling key");
		}
		return new FreeformKeyVerification(
				WhoUpdated.getApiWhoUpdated(matchingKeyId, ahp.getRemoteIp()), orgUuid, matchingKeyId);
	}

	public FreeformKeyVerification isFreeformKeyAuthorizedForAgenticSessionRead(
			AuthHeaderParse ahp, UUID sessionUuid, String clientSessionId,
			UUID releaseUuid) throws RelizaException {
		validateSystemOperational(CallType.READ);
		RbacKey key = resolveRbacKey(ahp);
		UUID matchingKeyId = key.keyUuid();
		ApiKeyData akd = key.akd();
		UUID orgUuid = key.orgUuid();

		// 1. Org-wide AGENT permission. The threshold is ESSENTIAL_READ —
		// the same floor the rest of the agent-flow programmatic surface
		// uses (see authorizeProgrammaticOrgWrite in AgentDataFetcher).
		// READ_ONLY here would silently lock out ESSENTIAL_READ keys that
		// pass every other agent gate.
		//
		// A missed AGENT-perm check is NOT logged at SECURITY/ERROR — the
		// caller (agenticReleaseProgrammatic) treats a denial here as
		// "wrong auth method" and may fall back to a RESOURCE-on-release
		// permission check. Logging at INFO keeps the diagnostic trail
		// without triggering security alerts on every fallback caller.
		//
		// TPF-91 (decision 10): a FREEFORM key's org-wide entry is read from its effective set, its own grants
		// union every ACTIVE INTERNAL API key group of its organization holding it, through keyPermissions (the same
		// combinePermissions / permissionSetsForKey pair as every other check); read per call, no cache. A
		// USER key keeps its own row here (the owner check below is its ceiling); a FEDERATED identity row
		// stores nothing and stays refused, as today.
		Optional<UserPermission> orgPerm = key.type() == ApiTypeEnum.FREEFORM
				? keyPermissions(key).stream()
						.filter(p -> p.getScope() == PermissionScope.ORGANIZATION && orgUuid.equals(p.getObject())).findFirst()
				: akd.getPermission(orgUuid, PermissionScope.ORGANIZATION, orgUuid);
		boolean hasAgentOrgPerm = orgPerm.isPresent()
				&& orgPerm.get().getFunctions() != null
				&& orgPerm.get().getFunctions().contains(PermissionFunction.AGENT)
				&& orgPerm.get().getType().ordinal() >= PermissionType.ESSENTIAL_READ.ordinal();
		if (!hasAgentOrgPerm) {
			log.info("agentic-session-read: FREEFORM key {} lacks ORGANIZATION-scope AGENT permission (org={}, sessionUuid={}, clientSessionId={}, releaseUuid={}) — caller may fall back to RESOURCE-on-release path",
					matchingKeyId, orgUuid, sessionUuid, clientSessionId, releaseUuid);
			throw new AccessDeniedException("Calling key lacks org-wide AGENT permission");
		}
		// USER key: the owner must currently hold org-wide AGENT (or be org ADMIN) as well
		boolean ownerAgentOk = ownerAlsoAuthorizes(ownerSide(key), p -> p.getPermission(orgUuid, PermissionScope.ORGANIZATION, orgUuid)
				.filter(o -> o.getType() == PermissionType.ADMIN || (o.getFunctions() != null && o.getFunctions().contains(PermissionFunction.AGENT)
						&& o.getType().ordinal() >= PermissionType.ESSENTIAL_READ.ordinal()))
				.isPresent());
		if (!ownerAgentOk) {
			log.info("agentic-session-read: owner of user key {} lacks ORGANIZATION-scope AGENT permission (org={})", matchingKeyId, orgUuid);
			throw new AccessDeniedException("Key owner lacks org-wide AGENT permission");
		}

		// 2. Resolve session — uuid path or clientSessionId path.
		AgentSessionData session = null;
		if (sessionUuid != null) {
			session = agentSessionService.getSessionData(sessionUuid).orElse(null);
			if (session != null && !orgUuid.equals(session.getOrg())) {
				log.info("agentic-session-read: session {} belongs to org {}, calling key {} is in org {} (releaseUuid={}) — caller may fall back to RESOURCE-on-release path",
						sessionUuid, session.getOrg(), matchingKeyId, orgUuid, releaseUuid);
				throw new AccessDeniedException("Session belongs to a different org");
			}
		} else if (StringUtils.isNotBlank(clientSessionId)) {
			// (org, agent, clientSessionId) is unique; look up by walking
			// the agents owned by the calling key's identity.
			AgentIdentityData identity = agentIdentityService.findOrRegisterByCredential(
					orgUuid, AgentIdentityCredential.IdentityType.REARM_API_KEY,
					matchingKeyId.toString(),
					WhoUpdated.getApiWhoUpdated(matchingKeyId, ahp.getRemoteIp()));
			for (AgentData a : agentService.listByOrg(orgUuid)) {
				if (a.getAgentType() != AgentType.ROOT) continue;
				if (!identity.getUuid().equals(a.getAgentIdentity())) continue;
				Optional<AgentSessionData> osd = agentSessionService.getByClientSessionId(
						orgUuid, a.getUuid(), clientSessionId);
				if (osd.isPresent()) { session = osd.get(); break; }
			}
		} else {
			throw new AccessDeniedException("sessionUuid or clientSessionId is required");
		}
		if (session == null) {
			log.info("agentic-session-read: session not found (sessionUuid={}, clientSessionId={}, releaseUuid={}, callingKey={}, org={}) — caller may fall back to RESOURCE-on-release path",
					sessionUuid, clientSessionId, releaseUuid, matchingKeyId, orgUuid);
			throw new AccessDeniedException("Session not found");
		}

		// 3. Session's owning agent must belong to calling key's identity.
		AgentData rootAgent = agentService.getAgentData(session.getAgent()).orElse(null);
		if (rootAgent == null) {
			log.info("agentic-session-read: session {} references missing root agent {} (releaseUuid={}, callingKey={}) — caller may fall back to RESOURCE-on-release path",
					session.getUuid(), session.getAgent(), releaseUuid, matchingKeyId);
			throw new AccessDeniedException("Session's root agent not found");
		}
		AgentIdentityData callerIdentity = agentIdentityService.findOrRegisterByCredential(
				orgUuid, AgentIdentityCredential.IdentityType.REARM_API_KEY,
				matchingKeyId.toString(),
				WhoUpdated.getApiWhoUpdated(matchingKeyId, ahp.getRemoteIp()));
		if (!callerIdentity.getUuid().equals(rootAgent.getAgentIdentity())) {
			log.info("agentic-session-read: session {} owned by agent {} with identity {}, but calling key {} resolves to identity {} (releaseUuid={}) — caller may fall back to RESOURCE-on-release path",
					session.getUuid(), rootAgent.getUuid(), rootAgent.getAgentIdentity(),
					matchingKeyId, callerIdentity.getUuid(), releaseUuid);
			throw new AccessDeniedException("Session not owned by calling key");
		}

		// 4. Release must be attributed to this session.
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty() || !orgUuid.equals(ord.get().getOrg())) {
			log.info("agentic-session-read: release {} not found in org {} (session={}, callingKey={}) — caller may fall back to RESOURCE-on-release path",
					releaseUuid, orgUuid, session.getUuid(), matchingKeyId);
			throw new AccessDeniedException("Release not found in this org");
		}
		boolean releaseInSession = session.getCommits() != null
				&& sharedReleaseService.findReleaseDatasBySces(session.getCommits(), orgUuid)
						.stream().anyMatch(rd -> releaseUuid.equals(rd.getUuid()));
		if (!releaseInSession) {
			log.info("agentic-session-read: release {} is not attributed to session {} (callingKey={}, org={}) — caller may fall back to RESOURCE-on-release path",
					releaseUuid, session.getUuid(), matchingKeyId, orgUuid);
			throw new AccessDeniedException("Release not attributed to this session");
		}

		apiKeyAccessService.recordApiKeyAccess(matchingKeyId, ahp.getRemoteIp(), orgUuid, ahp.getApiKeyId());
		return new FreeformKeyVerification(
				WhoUpdated.getApiWhoUpdated(matchingKeyId, ahp.getRemoteIp()), orgUuid, matchingKeyId);
	}

	public AuthHeaderParse isProgrammaticAccessAuthorized(HttpHeaders headers,
			HttpServletResponse response, String remoteIp, CallType ct) {
		AuthHeaderParse ahp = null;
		try {
			ahp = AuthHeaderParse.parseAuthHeader(headers, remoteIp);
			log.debug("PSDEBUG: ahp org = " + ahp.getOrgUuid() + ", type = " + ahp.getType() + 
					", obj = " + ahp.getObjUuid());
			isProgrammaticAccessAuthorized(ahp, response, ct);
		} catch (Exception e) {
			try {
				log.warn("Exception when authorizing programmatic access", e);
				if (!response.isCommitted()) {
					response.sendError(HttpStatus.FORBIDDEN.value(), "You do not have permissions to this resource");
				}
			} catch (IOException ioe) {
				throw new IllegalStateException("No permissions");
			}
		}
		return ahp;
	}
	
}
