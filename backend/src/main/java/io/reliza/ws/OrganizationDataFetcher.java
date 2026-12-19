/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.BranchSuffixMode;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.InstallationType;
import io.reliza.common.CommonVariables.UserStatus;
import io.reliza.exceptions.RelizaException;
import io.reliza.common.InputConversion;
import io.reliza.common.PermissionInputs;
import io.reliza.common.Utils;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.UserPermission.Permissions;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.OrganizationData;
import io.reliza.model.RelizaObject;
import io.reliza.model.ResourceGroupData;
import io.reliza.model.UserData;
import io.reliza.model.UserData.OrgUserData;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKeyData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ApiKeyDto;
import io.reliza.model.dto.ApiKeyForUserDto;
import io.reliza.service.ApiKeyService;
import io.reliza.service.AuthorizationService;
import io.reliza.service.BrandingService;
import io.reliza.service.CdxImportService;
import io.reliza.service.ExternalApiKeyService;
import io.reliza.service.ExternalApiKeyService.AccessChange;
import io.reliza.service.CdxImportService.ImportComponentResult;
import io.reliza.service.CliSessionService;
import io.reliza.service.FindingChangeEventBackfillService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.OrganizationService;
import io.reliza.service.ResourceGroupService;
import io.reliza.service.SystemInfoService;
import io.reliza.service.UserService;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@DgsComponent
public class OrganizationDataFetcher {

	/** Upper bound on the findings priority scale; see updateOrganizationSettings. */
	
	@Autowired
	private ApiKeyService apiKeyService;

	@Autowired
	private io.reliza.service.ApiKeyDeclarativeService apiKeyDeclarativeService;

	@Autowired
	private ExternalApiKeyService externalApiKeyService;
	
	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private BrandingService brandingService;
	
	@Autowired
	private GetOrganizationService getOrganizationService;
	
	@Autowired
	private OrganizationService organizationService;

	@Autowired
	private FindingChangeEventBackfillService findingChangeEventBackfillService;
	
	@Autowired
	private UserService userService;
	
	@Autowired
	private ResourceGroupService resourceGroupService;

	@Autowired
	private SystemInfoService systemInfoService;

	@Autowired
	private CdxImportService cdxImportService;

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "importCyclonedxComponents")
	public List<ImportComponentResult> importCyclonedxComponents(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("cdxJson") String cdxJson) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ros = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ros), CallType.WRITE);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		NulInputInstrumentation.refuseDecodedCycloneDxJson("cdxJson", cdxJson);
		List<ImportComponentResult> results = cdxImportService.importFromCycloneDx(orgUuid, cdxJson, wu);
		return results.stream().filter(r -> r != null).toList();
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "organizations")
	public Iterable<OrganizationData> getOrganizations() {
		Collection<OrganizationData> orgs = new LinkedList<>();
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		if (oud.isPresent()) {
			orgs = organizationService.listMyOrganizationData(oud.get());
		}
		return orgs; 
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "users")
	public List<OrgUserData> getUsers(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("includeInactive") Boolean includeInactive) throws RelizaException{
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roUsers = od.isPresent() ? od.get() : null;
		InstallationType systemInstallationType = userService.getInstallationType();
		CallType ct = CallType.READ;
		if (InstallationType.DEMO == systemInstallationType) {
			ct = CallType.ADMIN;
		}
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roUsers), ct);
		boolean includeInactiveUsers = includeInactive != null && includeInactive;
		return userService.listOrgUserDataByOrg(od.get().getUuid(), includeInactiveUsers);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "combinedUserOrgPermissions")
	public Permissions getCombinedUserOrgPermissions(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("userUuid") UUID userUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roUsers = od.isPresent() ? od.get() : null;
		// A member may always read their own effective permissions: the profile page and the CLI login
		// form show what a personal key may be given, and that answer must not itself need a level in
		// the org -- a user holding only component-scoped grants has to see them too. Anyone else's
		// permissions need org admin.
		boolean self = userUuid.equals(oud.get().getUuid());
		if (self) {
			authorizationService.validateSystemOperational(CallType.ESSENTIAL_READ);
		} else {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roUsers), CallType.ADMIN);
		}
		var targetUser = userService.getUserDataWithOrg(userUuid, orgUuid)
				.orElseThrow(() -> new AccessDeniedException("User is not in organization"));
		return organizationService.obtainCombinedUserOrgPermissions(targetUser, orgUuid);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "resourceGroups")
	public List<ResourceGroupData> getApplications(@InputArgument("orgUuid") String orgUuidStr) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		var odRg = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roRg = odRg.isPresent() ? odRg.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roRg), CallType.READ);
		return resourceGroupService.listResourceGroupDataOfOrg(orgUuid);
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "totalsAnalytics")
	public Map<String,Object> getTotalsAnalytics(@InputArgument("orgUuid") String orgUuidStr) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		var odTotals = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roTotals = odTotals.isPresent() ? odTotals.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roTotals), CallType.READ);
		return organizationService.getNumericAnalytics(odTotals.get());
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "apiKeys")
	public List<ApiKeyDto> getApiKeys(@InputArgument("orgUuid") String orgUuidStr) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roApiKeys = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roApiKeys), CallType.ADMIN);
		return apiKeyService.listApiKeyDtoByOrgWithLastAccessDate(od.get().getUuid());
	}
	
	/** The organization's EXTERNAL keys alone (task TEA-3), for the External Keys panel; org admins only. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "externalApiKeys")
	public List<ApiKeyDto> externalApiKeys(@InputArgument("orgUuid") String orgUuidStr) throws RelizaException {
		UUID orgUuid = UUID.fromString(orgUuidStr);
		OrganizationData od = authorizeOrgAdmin(orgUuid);
		return apiKeyService.listApiKeyDtoByOrgWithLastAccessDate(od.getUuid()).stream()
				.filter(k -> k.getType() == ApiTypeEnum.EXTERNAL).toList();
	}

	/**
	 * Create an EXTERNAL key id (task TEA-3) for the named outside party, with no secret and no grant; mints the
	 * organization's TEA id when it has none. Org admins only.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createExternalApiKey")
	public ApiKeyDto createExternalApiKey(@InputArgument("orgUuid") String orgUuidStr, @InputArgument("holderName") String holderName,
			@InputArgument("notes") String notes) throws RelizaException {
		UUID orgUuid = UUID.fromString(orgUuidStr);
		OrganizationData od = authorizeOrgAdmin(orgUuid);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		WhoUpdated wu = WhoUpdated.getWhoUpdated(userService.getUserDataByAuth(auth).get());
		// the bound every key creator applies to notes (task TEA-14)
		notes = ApiKeyService.checkedNotes(notes);
		ApiKey ak = externalApiKeyService.create(od.getUuid(), holderName, notes, wu);
		return ApiKeyDto.fromApiKey(apiKeyService.getApiKey(ak.getUuid()).orElse(ak));
	}

	/** Rename the outside party of an EXTERNAL key (task TEA-3); org admins only. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setApiKeyHolderName")
	public ApiKeyDto setApiKeyHolderName(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("holderName") String holderName)
			throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, false);
		return externalApiKeyService.setHolderName(apiKeyUuid, holderName, wu);
	}

	private OrganizationData authorizeOrgAdmin(UUID orgUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.ADMIN);
		return od.orElseThrow(() -> new RelizaException("Organization not found"));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setOrgApiKey")
	public ApiKeyForUserDto setOrgApiKey(
			@InputArgument("orgUuid") String orgUuidStr,
			@InputArgument("apiType") ApiTypeEnum keyType,
			@InputArgument("notes") String notes
		) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roSetKey = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roSetKey), CallType.ADMIN);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		String apiKey = null;
		String keyId = null;
		notes = ApiKeyService.checkedNotes(notes);
		if (keyType == ApiTypeEnum.FREEFORM || keyType == ApiTypeEnum.ORGANIZATION || keyType == ApiTypeEnum.ORGANIZATION_RW) {
			String keyOrder = UUID.randomUUID().toString();
			// gated on org ADMIN above, so the caller administers the org
			apiKey = apiKeyService.setObjectApiKey(od.get().getUuid(), keyType, od.get().getUuid(), keyOrder, notes, true, wu);
			keyId = keyType.toString() + "__" + od.get().getUuid().toString() + "__ord__" + keyOrder;
		} else {
			throw new RelizaException("Unsupported Key type for this location");
		}
		
		ApiKeyForUserDto retKey = ApiKeyForUserDto.builder()
				.apiKey(apiKey)
				.id(keyId)
				.authorizationHeader("Basic " + HttpHeaders.encodeBasicAuth(keyId, apiKey, StandardCharsets.UTF_8))
				.build();

		return retKey;
	}
	
	/** Create an org-level key id with no secret; the first secret is minted separately via addApiKeySecret. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createOrgApiKey")
	public ApiKeyDto createOrgApiKey(
			@InputArgument("orgUuid") String orgUuidStr,
			@InputArgument("apiType") ApiTypeEnum keyType,
			@InputArgument("notes") String notes
		) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roSetKey = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roSetKey), CallType.ADMIN);
		if (keyType != ApiTypeEnum.FREEFORM && keyType != ApiTypeEnum.ORGANIZATION && keyType != ApiTypeEnum.ORGANIZATION_RW) {
			throw new RelizaException("Unsupported Key type for this location");
		}
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		String keyOrder = UUID.randomUUID().toString();
		notes = ApiKeyService.checkedNotes(notes);
		return ApiKeyDto.fromApiKey(apiKeyService.createObjectApiKey(od.get().getUuid(), keyType, od.get().getUuid(), keyOrder, notes, wu));
	}

	/**
	 * Gate for key lifecycle mutations: the owner of a USER key may manage their own key;
	 * anyone else needs the given permission level on the key's org.
	 */
	private WhoUpdated authorizeKeyOwnerOr(UUID apiKeyUuid, CallType ct) throws RelizaException {
		return authorizeKeyOwnerOr(apiKeyUuid, ct, true);
	}

	/**
	 * True when the caller is the owner of a USER key or the holder of a FREEFORM key and a member of its org
	 * (global admins excepted): a former member still named holder keeps no say over the org's keys. The rule
	 * a CLI session on the key must meet too.
	 */
	private static boolean isOwnerOrHolder(UserData ud, ApiKey ak) {
		return CliSessionService.backs(ud, ak, ApiKeyData.dataFromRecord(ak));
	}

	private WhoUpdated authorizeKeyOwnerOr(UUID apiKeyUuid, CallType ct, boolean holderMayAct) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ApiKey> oak = apiKeyService.getApiKey(apiKeyUuid);
		if (oak.isPresent() && isOwnerOrHolder(oud.get(), oak.get())
				&& (holderMayAct || oak.get().getObjectType() == ApiTypeEnum.USER)) {
			authorizationService.validateSystemOperational(CallType.WRITE);
			return WhoUpdated.getWhoUpdated(oud.get());
		}
		if (oak.isEmpty()) throw new RelizaException("API key not found");
		RelizaObject ro = ApiKeyData.dataFromRecord(oak.get());
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION,
				ro.getOrg(), List.of(ro), ct);
		return WhoUpdated.getWhoUpdated(oud.get());
	}

	/**
	 * Whether the caller administers the key's org on their own account (as opposed to the owner / holder shortcut
	 * or org write access): the bar for the kill switch.
	 */
	private boolean hasOrgAdminOnKey(UUID apiKeyUuid) {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		return hasOrgAccessOnKey(oud.get(), apiKeyService.getApiKeyData(apiKeyUuid).orElse(null), CallType.ADMIN);
	}

	/** Whether the user clears the given level on the key's org on their own account; false for a key that is gone. */
	private boolean hasOrgAccessOnKey(UserData ud, ApiKeyData akd, CallType ct) {
		return akd != null && authorizationService.isUserAuthorizedForObject(ud, PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, akd.getOrg(), List.<RelizaObject>of(akd), ct);
	}

	/** Secret lifecycle mutations: owner of a USER key, holder of a FREEFORM key, or write access on the key's org. */
	private WhoUpdated authorizeKeyAdmin(UUID apiKeyUuid) throws RelizaException {
		return authorizeKeyOwnerOr(apiKeyUuid, CallType.WRITE);
	}

	/**
	 * Lifecycle changes whose gate depends on their direction (TEA-3 design round 2, the one-way rule). On an EXTERNAL
	 * key a change that restores or extends the outside party's access needs org ADMIN, as minting does, and one that
	 * withdraws it keeps org WRITE; every other key type keeps {@link #authorizeKeyAdmin} exactly as before.
	 */
	private WhoUpdated authorizeKeyChange(UUID apiKeyUuid, AccessChange change) throws RelizaException {
		ApiKey ak = apiKeyService.getApiKey(apiKeyUuid).orElseThrow(() -> new RelizaException("API key not found"));
		if (ak.getObjectType() != ApiTypeEnum.EXTERNAL) return authorizeKeyAdmin(apiKeyUuid);
		return authorizeKeyOwnerOr(apiKeyUuid, change == AccessChange.WIDENS ? CallType.ADMIN : CallType.WRITE, false);
	}

	/** The expiry a secret slot has now, or null when it never expires or the slot does not exist (the service then refuses). */
	private ZonedDateTime currentSecretExpiry(UUID apiKeyUuid, Integer slot) throws RelizaException {
		ApiKey ak = apiKeyService.getApiKey(apiKeyUuid).orElseThrow(() -> new RelizaException("API key not found"));
		if (slot == null) return null;
		return ApiKeyData.dataFromRecord(ak).effectiveSecrets(ak.getApiKey()).stream().filter(x -> x.getSlot() == slot)
				.findFirst().map(ApiKeyData.ApiKeySecret::getExpiresDate).orElse(null);
	}

	/**
	 * Minting returns cleartext: a personal key's owner mints it, a held FREEFORM key's holder mints it, and any
	 * other key (an unheld FREEFORM key, whose uuid every reader of its agent sees, or an org-level key) needs an org
	 * admin; admins keep retire / delete / deactivate. Requests and denied keys cannot be minted at all. The org gate
	 * runs first on the unlocked row, so an outsider is refused before anything is locked; the rest is decided on
	 * the row locked next, the row the mint then writes, so a holder replaced meanwhile gets nothing. Callers run in
	 * a transaction.
	 * An EXTERNAL key is refused first unless the caller is an org admin (task TEA-3).
	 */
	private WhoUpdated authorizeKeyMinter(UUID apiKeyUuid) throws RelizaException {
		WhoUpdated wu = authorizeKeyAdmin(apiKeyUuid);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		ApiKey ak = apiKeyService.getApiKeyWriteLocked(apiKeyUuid).orElseThrow(() -> new RelizaException("API key not found"));
		ApiKeyData akd = ApiKeyData.dataFromRecord(ak);
		if (akd.getStatus() != ApiKeyData.ApiKeyStatus.ACTIVE && akd.getStatus() != ApiKeyData.ApiKeyStatus.INACTIVE) {
			throw new RelizaException("This key is a request; it can be minted once an admin approves it");
		}
		// a secret that leaves the organization is an administrator's act (task TEA-3)
		if (ak.getObjectType() == ApiTypeEnum.EXTERNAL) return authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, false);
		if (ak.getObjectType() == ApiTypeEnum.USER) {
			// a personal key acts as its owner and is attributed to them: nobody else, admins included, may hold a secret for it
			if (!oud.get().getUuid().equals(ak.getObjectUuid())) throw new RelizaException("Only the owner of a personal key may mint its secrets");
		} else if (ak.getObjectType() == ApiTypeEnum.FREEFORM && akd.getHolder() != null) {
			if (!akd.getHolder().equals(oud.get().getUuid())) throw new RelizaException("Only the holder of this key may mint its secrets");
		} else if (!hasOrgAccessOnKey(oud.get(), akd, CallType.ADMIN)) {
			throw new RelizaException(ak.getObjectType() == ApiTypeEnum.FREEFORM
					? "Only an organization administrator may mint secrets for a Free Form key that has no holder"
					: "Only an organization administrator may mint secrets for this key");
		}
		return wu;
	}

	private static ZonedDateTime futureOrNull(ZonedDateTime expiresDate) throws RelizaException {
		if (expiresDate != null && !expiresDate.isAfter(ZonedDateTime.now())) throw new RelizaException("Expiry must be in the future");
		return expiresDate;
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setApiKeySecretExpiry")
	public ApiKeyDto setApiKeySecretExpiry(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("slot") Integer slot,
			@InputArgument("expiresDate") ZonedDateTime expiresDate) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		ZonedDateTime requested = futureOrNull(expiresDate);
		WhoUpdated wu = authorizeKeyChange(apiKeyUuid, ExternalApiKeyService.ofExpiry(currentSecretExpiry(apiKeyUuid, slot), requested));
		return apiKeyService.setApiKeySecretExpiry(apiKeyUuid, slot, requested, wu);
	}

	/** Write users ask for a free-form key; admins see it as a pending request. */
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "requestFreeformApiKey")
	public ApiKeyDto requestFreeformApiKey(
			@InputArgument("orgUuid") String orgUuidStr,
			@InputArgument("notes") String notes,
			@InputArgument("permissionType") PermissionType permissionType,
			@InputArgument("permissions") List<LinkedHashMap<String, Object>> permissions
		) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.WRITE);
		if (!oud.get().isGlobalAdmin() && !oud.get().getOrganizations().contains(orgUuid)) {
			throw new RelizaException("Not a member of this organization");
		}
		List<PermissionDto> convertedPermissions = permissions == null ? List.of()
				: InputConversion.convertEach(permissions, PermissionDto.class, "permissions");
		PermissionInputs.requireComplete(convertedPermissions, orgUuid, "permissions");
		authorizationService.assertGrantObjectsExist(orgUuid, convertedPermissions);
		for (PermissionDto p : convertedPermissions) {
			if (null != p.approvals() && !p.approvals().isEmpty() && !Utils.isSanitizedApprovalsSent(p.approvals(), od.get())) {
				throw new RuntimeException("Invalid approvals sent");
			}
		}
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		notes = ApiKeyService.checkedNotes(notes);
		return ApiKeyDto.fromApiKey(apiKeyService.requestFreeformApiKey(oud.get().getUuid(), orgUuid, notes,
				permissionType == null ? PermissionType.NONE : permissionType, convertedPermissions, wu));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "resolveApiKeyRequest")
	public ApiKeyDto resolveApiKeyRequest(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("approve") Boolean approve,
			@InputArgument("reason") String reason) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, false);
		return apiKeyService.resolveApiKeyRequest(apiKeyUuid, Boolean.TRUE.equals(approve), reason, wu);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setApiKeyHolder")
	public ApiKeyDto setApiKeyHolder(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("holder") String holderStr) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, false);
		if (apiKeyService.getApiKey(apiKeyUuid).map(k -> k.getObjectType() == ApiTypeEnum.EXTERNAL).orElse(false)) {
			throw new RelizaException(ApiKeyService.EXTERNAL_HOLDER_REFUSAL);
		}
		UUID holder = StringUtils.isBlank(holderStr) ? null : UUID.fromString(holderStr);
		if (holder != null) {
			ApiKey ak = apiKeyService.getApiKey(apiKeyUuid).orElseThrow(() -> new RelizaException("API key not found"));
			Optional<UserData> oh = userService.getUserData(holder);
			if (oh.isEmpty() || !oh.get().getOrganizations().contains(ak.getOrg())) throw new RelizaException("Holder must be a member of the key's organization");
		}
		return apiKeyService.setApiKeyHolder(apiKeyUuid, holder, wu);
	}

	/** Personal key: an active member creates one for themselves, with no secret and no permissions yet (the ceiling starts empty). */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "createUserApiKey")
	public ApiKeyDto createUserApiKey(@InputArgument("orgUuid") String orgUuidStr, @InputArgument("notes") String notes) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.ESSENTIAL_READ);
		if (!oud.get().isGlobalAdmin() && !oud.get().getOrganizations().contains(orgUuid)) {
			throw new RelizaException("Not a member of this organization");
		}
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		notes = ApiKeyService.checkedNotes(notes);
		return ApiKeyDto.fromApiKey(apiKeyService.createObjectApiKey(oud.get().getUuid(), ApiTypeEnum.USER, orgUuid, UUID.randomUUID().toString(), notes, wu));
	}

	/** The calling user's own USER keys across organizations (metadata only). */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "myApiKeys")
	public List<ApiKeyDto> myApiKeys() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		authorizationService.validateSystemOperational(CallType.READ);
		return apiKeyService.listUserKeyDtos(oud.get().getUuid());
	}

	private ApiKeyForUserDto keyForUser(UUID apiKeyUuid, String cleartext) {
		ApiKey ak = apiKeyService.getApiKey(apiKeyUuid).orElseThrow();
		String keyId = ApiKeyService.keyIdOf(ak);
		return ApiKeyForUserDto.builder().apiKey(cleartext).id(keyId)
				.authorizationHeader("Basic " + HttpHeaders.encodeBasicAuth(keyId, cleartext, StandardCharsets.UTF_8)).build();
	}

	@Transactional(rollbackFor = RelizaException.class)
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "addApiKeySecret")
	public ApiKeyForUserDto addApiKeySecret(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("expiresDate") ZonedDateTime expiresDate) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyMinter(apiKeyUuid);
		return keyForUser(apiKeyUuid, apiKeyService.addApiKeySecret(apiKeyUuid, futureOrNull(expiresDate), wu));
	}

	@Transactional(rollbackFor = RelizaException.class)
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "regenerateApiKeySecret")
	public ApiKeyForUserDto regenerateApiKeySecret(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("slot") Integer slot,
			@InputArgument("expiresDate") ZonedDateTime expiresDate) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyMinter(apiKeyUuid);
		return keyForUser(apiKeyUuid, apiKeyService.regenerateApiKeySecret(apiKeyUuid, slot, futureOrNull(expiresDate), wu));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setApiKeySecretActive")
	public ApiKeyDto setApiKeySecretActive(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("slot") Integer slot,
			@InputArgument("active") Boolean active) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyChange(apiKeyUuid, ExternalApiKeyService.ofSecretActive(Boolean.TRUE.equals(active)));
		return apiKeyService.setApiKeySecretActive(apiKeyUuid, slot, Boolean.TRUE.equals(active), wu);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "deleteApiKeySecret")
	public ApiKeyDto deleteApiKeySecret(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("slot") Integer slot) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyAdmin(apiKeyUuid);
		return apiKeyService.deleteApiKeySecret(apiKeyUuid, slot, wu);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setApiKeyStatus")
	public ApiKeyDto setApiKeyStatus(@InputArgument("apiKeyUuid") String apiKeyUuidStr, @InputArgument("status") ApiKeyData.ApiKeyStatus status) throws RelizaException {
		UUID apiKeyUuid = UUID.fromString(apiKeyUuidStr);
		WhoUpdated wu = authorizeKeyChange(apiKeyUuid, ExternalApiKeyService.ofStatus(status));
		return apiKeyService.setApiKeyStatus(apiKeyUuid, status, hasOrgAdminOnKey(apiKeyUuid), wu);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "deleteApiKey")
	public Boolean deleteApiKey(@InputArgument("apiKeyUuid") String apiKeyRef) throws RelizaException {
		// The key's uuid or the key id it was issued with; anything else is the caller's mistake,
		// not a server error.
		UUID apiKeyUuid = apiKeyService.resolveApiKeyReference(apiKeyRef)
				.map(ApiKey::getUuid)
				.orElseThrow(() -> new RelizaException("No API key found for '" + apiKeyRef
						+ "'. Pass the key's uuid (apiKeys { uuid }) or the full key id it was issued with."));
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN);
		apiKeyService.deleteApiKey(apiKeyUuid, wu);
		return true;
	}

	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "removeUser")
	public Boolean removeUser (@InputArgument("org") UUID org, @InputArgument("user") UUID user) {
		Optional<UserData> oud = Optional.empty();
		try {
			JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
			oud = userService.getUserDataByAuth(auth);
			var odRemove = getOrganizationService.getOrganizationData(org);
			RelizaObject roRemove = odRemove.isPresent() ? odRemove.get() : null;
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, org, List.of(roRemove), CallType.ADMIN);
			WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
			userService.removeUserFromOrg(org, user, wu);
		} catch (Exception e) {
			throw new AccessDeniedException("Error removing user from organization, please contact support at "
					+ brandingService.current().values().supportEmail());
		}
		return true;
	}
	
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateOrganizationTerminology")
	public OrganizationData updateOrganizationTerminology(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("terminology") Map<String, Object> terminology) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var odTerm = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roTerm = odTerm.isPresent() ? odTerm.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roTerm), CallType.ADMIN);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		
		String featureSetLabel = terminology != null ? (String) terminology.get("featureSetLabel") : null;
		return organizationService.updateTerminology(orgUuid, featureSetLabel, wu);
	}
	
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateOrganizationIgnoreViolation")
	public OrganizationData updateOrganizationIgnoreViolation(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("ignoreViolation") Map<String, Object> ignoreViolation) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var odIgnore = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roIgnore = odIgnore.isPresent() ? odIgnore.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roIgnore), CallType.ADMIN);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		
		@SuppressWarnings("unchecked")
		List<String> licenseViolationRegexIgnore = ignoreViolation != null ? 
				(List<String>) ignoreViolation.get("licenseViolationRegexIgnore") : null;
		@SuppressWarnings("unchecked")
		List<String> securityViolationRegexIgnore = ignoreViolation != null ? 
				(List<String>) ignoreViolation.get("securityViolationRegexIgnore") : null;
		@SuppressWarnings("unchecked")
		List<String> operationalViolationRegexIgnore = ignoreViolation != null ? 
				(List<String>) ignoreViolation.get("operationalViolationRegexIgnore") : null;
		
		// Validate regex patterns
		OrganizationService.validateIgnoreViolation(licenseViolationRegexIgnore, securityViolationRegexIgnore,
				operationalViolationRegexIgnore, odIgnore.map(OrganizationData::getIgnoreViolation).orElse(null));
		
		return organizationService.updateIgnoreViolation(orgUuid, licenseViolationRegexIgnore, 
				securityViolationRegexIgnore, operationalViolationRegexIgnore, wu);
	}
	
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateOrganizationSettings")
	public OrganizationData updateOrganizationSettings(
			@InputArgument("orgUuid") String orgUuidStr,
			@InputArgument("settings") Map<String, Object> settings) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		UUID orgUuid = UUID.fromString(orgUuidStr);
		var odSettings = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roSettings = odSettings.isPresent() ? odSettings.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roSettings), CallType.ADMIN);
		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());

		OrganizationData.Settings settingsPatch = settings == null
				? new OrganizationData.Settings()
				: InputConversion.convert(settings, OrganizationData.Settings.class, "settings");
		if (settingsPatch.getBranchSuffixMode() == BranchSuffixMode.INHERIT) {
			throw new RelizaException("INHERIT is not a valid branchSuffixMode for organization settings");
		}
		return organizationService.updateSettings(orgUuid, settingsPatch, wu);
	}

	/**
	 * Admin-gated, org-scoped one-time backfill of the branch-grain {@code finding_change_events_v3}
	 * (events-lite) store from the existing {@code metrics_audit} history (board task #38 + the v3
	 * follow-on; v1/v2 were dropped in V64, so v3 is the sole store). The org-ADMIN authorization below
	 * also carries tenant scoping: the backfill only ever touches the audited releases of {@code org}, so
	 * a caller can never seed another tenant's data. Idempotent + restartable -- re-running is a near
	 * no-op. Returns the number of releases processed for the org.
	 *
	 * <p>The v3 backfill is branch-chained + full-history, so the legacy {@code sinceRevisionDate} /
	 * {@code reseed} arguments (which drove the per-release v1/v2 coverage skip) no longer apply and are
	 * ignored; the mutation shape is kept for backward compatibility.
	 *
	 * <p>Intentionally NOT {@code @Transactional}: the backfill isolates each release in its own
	 * {@code TransactionTemplate} transaction so one release's failure cannot roll back the batch. An
	 * ambient resolver transaction would be joined by those templates (PROPAGATION_REQUIRED) and defeat
	 * that isolation. The auth check above is read-only and needs no surrounding transaction.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "backfillFindingChangeEvents")
	public Integer backfillFindingChangeEvents(
			@InputArgument("org") UUID org,
			@InputArgument("sinceRevisionDate") ZonedDateTime sinceRevisionDate,
			@InputArgument("reseed") Boolean reseed) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var odBackfill = getOrganizationService.getOrganizationData(org);
		RelizaObject roBackfill = odBackfill.isPresent() ? odBackfill.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, org, List.of(roBackfill), CallType.ADMIN);
		return findingChangeEventBackfillService.backfillOrgV3(org).releasesProcessed();
	}

	@DgsData(parentType = "Organization", field = "type")
	public String organizationType(DgsDataFetchingEnvironment dfe) {
		OrganizationData od = dfe.getSource();
		UUID defaultOrg = systemInfoService.getDefaultOrg();
		if (defaultOrg != null && defaultOrg.equals(od.getUuid())) {
			return "DEFAULT";
		}
		return "REGULAR";
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "OrgUserData", field = "combinedUserOrgPermissions")
	public Permissions getCombinedUserOrgPermissionsSubfield(DgsDataFetchingEnvironment dfe) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		
		OrgUserData orgUserData = dfe.getSource();
		UUID userUuid = orgUserData.getUuid();
		UUID orgUuid = orgUserData.getOrgUuid();
		
		if (orgUuid == null) {
			return new Permissions();
		}
		
		Optional<OrganizationData> od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject roUsers = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(roUsers), CallType.ADMIN);
		
		if (orgUserData.getStatus() == UserStatus.INACTIVE) {
			// a deactivated member cannot act (FIND_USER_BY_OAUTH_ID_AND_TYPE excludes INACTIVE), so their
			// effective permissions are none; the active-member gate below must not fail the list for them
			return new Permissions();
		}
		
		var targetUser = userService.getUserDataWithOrg(userUuid, orgUuid)
				.orElseThrow(() -> new AccessDeniedException("User is not in organization"));
		return organizationService.obtainCombinedUserOrgPermissions(targetUser, orgUuid);
	}
	
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setPermissionsOnFreeformApiKey")
	public ApiKeyDto setPermissionsOnFreeformApiKey(
			@InputArgument("apiKeyUuid") UUID apiKeyUuid,
			@InputArgument("permissionType") PermissionType permissionType,
			@InputArgument("permissions") List<LinkedHashMap<String, Object>> permissions
		) throws RelizaException {
		Optional<ApiKey> oakFirst = apiKeyService.getApiKey(apiKeyUuid);
		if (oakFirst.isPresent() && oakFirst.get().getObjectType() == ApiTypeEnum.EXTERNAL) {
			return setGrantsOnExternalKey(apiKeyUuid, permissionType, permissions);
		}
		var oakd = apiKeyService.getApiKeyData(apiKeyUuid);
		boolean holderMayEdit = oakd.isPresent() && oakd.get().getStatus() == ApiKeyData.ApiKeyStatus.REQUESTED; // the requester shapes the proposal; admins own it once approved
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, holderMayEdit);
		OrganizationData od = getOrganizationService.getOrganizationData(oakd.get().getOrg()).get();
		// FDAW-296: the list replaces every grant of the key, so a left-out list is refused, not read as empty
		if (null == permissions) throw new RelizaException("permissions: required");
		List<PermissionDto> convertedPermissions = InputConversion.convertEach(permissions, PermissionDto.class, "permissions");
		PermissionInputs.requireComplete(convertedPermissions, od.getUuid(), "permissions");
		authorizationService.assertGrantObjectsExist(od.getUuid(), convertedPermissions);
		for (PermissionDto p : convertedPermissions) {
			if (null != p.approvals() && !p.approvals().isEmpty()) {
				if (!Utils.isSanitizedApprovalsSent(p.approvals(), od)) {
					throw new RuntimeException("Invalid approvals sent");
				}
			}
		}
		Optional<ApiKey> oak = apiKeyService.getApiKey(apiKeyUuid);
		if (oak.isPresent() && oak.get().getObjectType() == ApiTypeEnum.USER) {
			// a personal key stores no more than its owner holds right now, whoever edits it; call time intersects again
			UserData owner = userService.getUserData(oak.get().getObjectUuid()).orElseThrow(() -> new RelizaException("Key owner not found"));
			AuthorizationService.ClampedPermissions clamped = authorizationService.clampToOwner(owner, oak.get().getOrg(), permissionType, convertedPermissions);
			return apiKeyService.setPermissionsOnApiKey(apiKeyUuid, clamped.orgType(), clamped.permissions(), wu);
		}
		return apiKeyService.setPermissionsOnApiKey(apiKeyUuid, permissionType, convertedPermissions, wu);
	}

	/**
	 * The grants of an EXTERNAL key (task TEA-3): org admins only; the org-wide level may be absent, NONE or
	 * READ_ONLY, and the list is authoritative (the editor sends the org-wide grant in it too). The service
	 * normalizes every grant to READ_ONLY with the TEA_READ function and refuses the other scopes.
	 */
	private ApiKeyDto setGrantsOnExternalKey(UUID apiKeyUuid, PermissionType permissionType,
			List<LinkedHashMap<String, Object>> permissions) throws RelizaException {
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, false);
		if (permissionType != null && permissionType != PermissionType.NONE && permissionType != PermissionType.READ_ONLY) {
			throw new RelizaException("An external key is READ_ONLY only; permissionType " + permissionType + " is refused");
		}
		List<PermissionDto> converted = permissions == null ? List.of()
				: InputConversion.convertEach(permissions, PermissionDto.class, "permissions");
		UUID org = apiKeyService.getApiKey(apiKeyUuid).map(ApiKey::getOrg).orElseThrow(() -> new RelizaException("API key not found"));
		authorizationService.assertGrantObjectsExist(org, converted);
		return externalApiKeyService.setGrants(apiKeyUuid, converted, wu);
	}

	/**
	 * Edit just the {@code notes} field on an API key. Admin auth on
	 * the key's owning org -- same org gate as setPermissionsOnFreeformApiKey
	 * -- so a notes-only edit doesn't require the caller to round-trip
	 * the full permissions list. Works for any key type, not only
	 * FREEFORM (notes is a generic field on api_keys recordData). A denied
	 * request's note is the admin's alone: its holder may not rewrite it,
	 * so a note cannot pose as the reason on a key denied before
	 * deniedReason existed, whose reason is read from the notes.
	 */
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setNotesOnApiKey")
	public ApiKeyDto setNotesOnApiKey(
			@InputArgument("apiKeyUuid") UUID apiKeyUuid,
			@InputArgument("notes") String notes
		) throws RelizaException {
		Optional<ApiKeyData> oakd = apiKeyService.getApiKeyData(apiKeyUuid);
		boolean holderMayEdit = oakd.isEmpty() || oakd.get().getStatus() != ApiKeyData.ApiKeyStatus.DENIED;
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, holderMayEdit);
		return apiKeyService.setNotesOnApiKey(apiKeyUuid, notes, wu);
	}

	/**
	 * Declare a key made by hand under a name, or release its name with null (task RD3-11): the next apply of an
	 * API_KEYS file naming it updates this key rather than creating another. An organization administrator's.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "declareApiKey")
	public ApiKeyDto declareApiKey(@InputArgument("apiKeyUuid") UUID apiKeyUuid, @InputArgument("name") String name)
			throws RelizaException {
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN, false);
		UUID org = apiKeyService.getApiKey(apiKeyUuid).map(ApiKey::getOrg).orElseThrow(() -> new RelizaException("API key not found"));
		return ApiKeyDto.fromApiKey(apiKeyDeclarativeService.declare(org, apiKeyUuid, name, wu));
	}

	/** The device-login session bound of a key (task RD3-7): an org admin's, or the key's owner or holder's. */
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setApiKeySessionMaxMinutes")
	public ApiKeyDto setApiKeySessionMaxMinutes(
			@InputArgument("apiKeyUuid") UUID apiKeyUuid,
			@InputArgument("sessionMaxMinutes") Integer sessionMaxMinutes
		) throws RelizaException {
		WhoUpdated wu = authorizeKeyOwnerOr(apiKeyUuid, CallType.ADMIN);
		return apiKeyService.setSessionMaxMinutesOnApiKey(apiKeyUuid, sessionMaxMinutes, wu);
	}

}