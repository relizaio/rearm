/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws.oss;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.InputConversion;
import io.reliza.common.PermissionInputs;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.UserData;
import io.reliza.model.UserData.OrgUserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ApiKeyDto;
import io.reliza.service.AuthorizationService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.UserService;
import io.reliza.ws.UnknownObjectRefusal;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@DgsComponent
public class OssOrganizationDataFetcher {
		
	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private UserService userService;
	
	@Autowired
	private GetOrganizationService getOrganizationService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "defaultApprovalRoles")
	public void getDefaultApprovalRoles() {
		throw new RuntimeException("Currently not part of ReARM CE");
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "addApprovalRole")
	public void addApprovalRole(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid
		) {
		throw new RuntimeException("Currently not part of ReARM CE");
	}
	
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "deleteApprovalRole")
	public OrganizationData archiveApprovalRole(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("approvalRoleId") String approvalRoleId
		) {
		throw new RuntimeException("Currently not part of ReARM CE");
	}
	
	@Transactional
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "updateUserPermissions")
	public OrgUserData updateUserPermissions(DgsDataFetchingEnvironment dfe,
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("userUuid") UUID userUuid,
			@InputArgument("permissionType") PermissionType permissionType,
			@InputArgument("permissions") List<LinkedHashMap<String, Object>> permissions) throws RelizaException {
		
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		// an org uuid that names nothing answers like one the caller cannot administer
		OrganizationData od = UnknownObjectRefusal.requireFound(getOrganizationService.getOrganizationData(orgUuid), oud.get(),
				authorizationService, CallType.ADMIN, UnknownObjectRefusal.ORGANIZATION_NOT_FOUND, "updateUserPermissions", orgUuid);
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, List.of(od), CallType.ADMIN);

		if (null == permissions) throw new RelizaException("permissions: required");
		List<PermissionDto> convertedPermissions = InputConversion.convertEach(permissions, PermissionDto.class, "permissions");
		PermissionInputs.requireComplete(convertedPermissions, orgUuid, "permissions");
		authorizationService.assertGrantObjectsExist(orgUuid, convertedPermissions);

		WhoUpdated wu = WhoUpdated.getWhoUpdated(oud.get());
		// a left-out permissionType keeps the member's current organization-wide level
		UserData ud = userService.setUserPermissions(userUuid, orgUuid, Optional.ofNullable(permissionType), convertedPermissions, wu);
		return UserData.convertUserDataToOrgUserData(ud, orgUuid);
	}
	
	@Transactional
	@DgsData(parentType = "Mutation", field = "setApprovalsOnApiKey")
	public ApiKeyDto setApprovalsOnApiKey(
			@InputArgument("apiKeyUuid") UUID apiKeyUuid,
			@InputArgument("approvals") List<String> approvals,
			@InputArgument("notes") String notes
		) {
		throw new RuntimeException("Currently not part of ReARM CE");
	}
}