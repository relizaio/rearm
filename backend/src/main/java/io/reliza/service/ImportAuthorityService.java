/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;

import org.springframework.stereotype.Service;

import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ApiKeyData;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.RelizaObject;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;

/**
 * Builds the {@link ImportAuthority} of a request's principal (SAFE-1 REQ-100, REQ-101), the way
 * {@link SbomWriteAuthorityService} builds the SBOM write authority: after the entry point's own
 * authorization passed, from the same principal. A key's type, object and organization are read from
 * the stored key row, never from the presented header. Nothing on the import path reads
 * {@code WhoUpdated.actor}, {@code WhoUpdated.lastUpdatedBy} or a key's owner to decide what an import
 * may do; for a CLI browser-login session the authority is the bound key's, and the logged-in human
 * stays attribution only.
 *
 * <p>Only {@code ReleaseDatafetcher}, the import authority report and the safety recheck inject this bean;
 * nothing on the upload chain depends on it, so it adds no constructor cycle. Its own dependencies reach
 * {@link CliSessionService} and {@link UserService} already through {@link AuthorizationService}, so taking
 * them directly adds no cycle either.
 */
@Service
public class ImportAuthorityService {

	private final AuthorizationService authorizationService;
	private final SharedReleaseService sharedReleaseService;
	private final GetComponentService getComponentService;
	private final BranchService branchService;
	private final GetOrganizationService getOrganizationService;
	private final ApiKeyService apiKeyService;
	private final UserService userService;
	private final CliSessionService cliSessionService;

	public ImportAuthorityService(AuthorizationService authorizationService, SharedReleaseService sharedReleaseService,
			GetComponentService getComponentService, BranchService branchService,
			GetOrganizationService getOrganizationService, ApiKeyService apiKeyService, UserService userService,
			CliSessionService cliSessionService) {
		this.authorizationService = authorizationService;
		this.sharedReleaseService = sharedReleaseService;
		this.getComponentService = getComponentService;
		this.branchService = branchService;
		this.getOrganizationService = getOrganizationService;
		this.apiKeyService = apiKeyService;
		this.userService = userService;
		this.cliSessionService = cliSessionService;
	}

	/**
	 * A signed-in user's authority in {@code org}: the user's combined user and group grants, global
	 * admin included ({@code isUserAuthorizedForObject}). A null user or org answers false everywhere.
	 */
	public ImportAuthority forUser(UserData ud, UUID org) {
		String describe = "USER:" + (null == ud ? "none" : ud.getUuid());
		if (null == ud || null == org) {
			return new BoundAuthority(org, (s, o) -> false, ImportCredential.NONE, describe);
		}
		return new BoundAuthority(org,
				(scope, target) -> authorizationService.isUserAuthorizedForObject(ud,
						PermissionFunction.FINDING_ANALYSIS_WRITE, scope, target.object(), List.of(target.ro()),
						CallType.WRITE),
				new ImportCredential(ImportPrincipal.USER, ud.getUuid()), describe);
	}

	/**
	 * A programmatic key's authority in {@code org}, from the principal
	 * {@code AuthorizationService.verifyProgrammaticKey} returned (it carries the verified key uuid, so
	 * no secret is checked again). A missing key row, or a row of another organization, answers false
	 * everywhere with credential NONE. Legacy COMPONENT and ORGANIZATION_RW keys hold no
	 * FINDING_ANALYSIS_WRITE anywhere (REQ-109); FREEFORM, USER and FEDERATED keys are judged by
	 * {@link AuthorizationService#rbacKeyAuthorizes} (a USER key: its ceiling intersected with its
	 * owner's current grants; a FEDERATED key: its trust rules); other key types never reach the upload
	 * mutations and answer false.
	 */
	public ImportAuthority forKey(AuthHeaderParse verifiedPrincipal, UUID org) {
		UUID keyUuid = null == verifiedPrincipal ? null : verifiedPrincipal.getVerifiedKeyUuid();
		Optional<ApiKey> oak = null == keyUuid ? Optional.empty() : apiKeyService.getApiKey(keyUuid);
		if (oak.isEmpty() || null == org || !org.equals(oak.get().getOrg())) {
			return new BoundAuthority(org, (s, o) -> false, ImportCredential.NONE, "KEY:none:" + keyUuid);
		}
		ApiKey key = oak.get();
		String describe = "KEY:" + key.getObjectType() + ":" + key.getUuid();
		ImportCredential credential = new ImportCredential(principalOf(key.getObjectType()), key.getUuid());
		return switch (key.getObjectType()) {
			case FREEFORM, USER, FEDERATED -> new BoundAuthority(org,
					(scope, target) -> authorizationService.rbacKeyAuthorizes(verifiedPrincipal, org,
							PermissionFunction.FINDING_ANALYSIS_WRITE, scope, target.object(), CallType.WRITE),
					credential, describe);
			case COMPONENT, ORGANIZATION_RW, ORGANIZATION, INSTANCE, CLUSTER, APPROVAL, EXTERNAL ->
				new BoundAuthority(org, (s, o) -> false, credential, describe);
		};
	}

	/**
	 * What a stored credential holds at the target now (SAFE-3 REQ-317; the decision of the import
	 * authority report, SAFE-1 REQ-111, which memoises it per credential and target). USER: the user's
	 * current grants ({@link #forUser}); USER_KEY and FREEFORM_KEY: an ACTIVE key of {@code org} and its
	 * grants, a USER key's intersected with its owner's ({@link AuthorizationService#storedKeyAuthorizes});
	 * COMPONENT_KEY and ORGANIZATION_RW_KEY: NO; FEDERATED_KEY, OTHER_KEY, NONE, a null credential and a
	 * missing user or key: UNKNOWN. It answers what the credential holds, not whether it can still act; the
	 * recheck asks through {@link #checkStoredCredentialCanActNow}.
	 */
	public ImportAuthorityCheck checkStoredCredential(ImportCredential credential, UUID org, ImportTarget target) {
		ImportPrincipal kind = null == credential ? null : credential.kind();
		if (kind == null) return ImportAuthorityCheck.UNKNOWN;
		UUID uuid = credential.uuid();
		switch (kind) {
			case USER: {
				if (uuid == null) return ImportAuthorityCheck.UNKNOWN;
				Optional<UserData> ud = userService.getUserData(uuid);
				if (ud.isEmpty()) return ImportAuthorityCheck.UNKNOWN;
				return yesOrNo(forUser(ud.get(), org).holdsFindingAnalysisWrite(target));
			}
			case USER_KEY:
			case FREEFORM_KEY: {
				if (uuid == null) return ImportAuthorityCheck.UNKNOWN;
				Optional<ApiKey> key = apiKeyService.getApiKey(uuid);
				if (key.isEmpty()) return ImportAuthorityCheck.UNKNOWN;
				return yesOrNo(resolve(target, org)
					.map(rt -> authorizationService.storedKeyAuthorizes(key.get(), org,
						PermissionFunction.FINDING_ANALYSIS_WRITE, rt.scope(), rt.object(), CallType.WRITE))
					.orElse(false));
			}
			case COMPONENT_KEY:
			case ORGANIZATION_RW_KEY:
				return ImportAuthorityCheck.NO;
			default:
				return ImportAuthorityCheck.UNKNOWN;
		}
	}

	/**
	 * For the safety recheck only (SAFE-3 REQ-322, design 3.13): NO when the recorded credential cannot
	 * act in {@code org} now, otherwise {@link #checkStoredCredential}. USER: NO unless
	 * {@link CliSessionService#admittedMember} finds the user ACTIVE, a member of the org or a global
	 * admin, and inside the licensed number of users (a deactivated user keeps every grant). FREEFORM_KEY:
	 * NO when the stored key exists and cannot authenticate by any of TPF-174's ways
	 * ({@link AuthorizationService#freeformKeyCanAuthenticate}); a missing key stays UNKNOWN. USER_KEY has
	 * no test of its own: {@code storedKeyAuthorizes} already needs an owner {@code backerOf} admits,
	 * which is the whole authenticate test of a USER key. Every other kind: {@link #checkStoredCredential}.
	 * The act test runs first, so a credential that cannot act is never asked what it holds.
	 */
	public ImportAuthorityCheck checkStoredCredentialCanActNow(ImportCredential credential, UUID org, ImportTarget target) {
		ImportPrincipal kind = null == credential ? null : credential.kind();
		if (ImportPrincipal.USER == kind) {
			if (cliSessionService.admittedMember(credential.uuid(), org).isEmpty()) return ImportAuthorityCheck.NO;
		} else if (ImportPrincipal.FREEFORM_KEY == kind && null != credential.uuid()) {
			Optional<ApiKey> key = apiKeyService.getApiKey(credential.uuid());
			if (key.isPresent()
					&& !authorizationService.freeformKeyCanAuthenticate(key.get(), ApiKeyData.dataFromRecord(key.get()), org)) {
				return ImportAuthorityCheck.NO;
			}
		}
		return checkStoredCredential(credential, org, target);
	}

	private static ImportAuthorityCheck yesOrNo(boolean holds) {
		return holds ? ImportAuthorityCheck.YES : ImportAuthorityCheck.NO;
	}

	/** The credential kind of a stored key type. */
	public static ImportPrincipal principalOf(ApiTypeEnum type) {
		if (null == type) return ImportPrincipal.OTHER_KEY;
		return switch (type) {
			case USER -> ImportPrincipal.USER_KEY;
			case FREEFORM -> ImportPrincipal.FREEFORM_KEY;
			case FEDERATED -> ImportPrincipal.FEDERATED_KEY;
			case COMPONENT -> ImportPrincipal.COMPONENT_KEY;
			case ORGANIZATION_RW -> ImportPrincipal.ORGANIZATION_RW_KEY;
			default -> ImportPrincipal.OTHER_KEY;
		};
	}

	/** The object a permission check is asked about, with the RelizaObject that binds it to its org. */
	record ResolvedTarget(PermissionScope scope, UUID object, RelizaObject ro) {}

	/**
	 * The REQ-101 mapping, bound to {@code org}: RELEASE on the release, COMPONENT on the component,
	 * BRANCH and ORG on the organization (a BRANCH target must be a branch of the org, an ORG target
	 * the org itself). Empty for RESOURCE_GROUP, a null uuid, a missing object or one of another
	 * organization. Package-private for the report service, which applies the same mapping.
	 */
	Optional<ResolvedTarget> resolve(ImportTarget target, UUID org) {
		if (null == target || null == target.scope() || null == target.scopeUuid() || null == org) {
			return Optional.empty();
		}
		UUID id = target.scopeUuid();
		return switch (target.scope()) {
			case RELEASE -> sharedReleaseService.getReleaseDataLight(id, org)
					.filter(rd -> org.equals(rd.getOrg()))
					.map(rd -> new ResolvedTarget(PermissionScope.RELEASE, id, rd));
			case COMPONENT -> getComponentService.getComponentData(id)
					.filter(cd -> org.equals(cd.getOrg()))
					.map(cd -> new ResolvedTarget(PermissionScope.COMPONENT, id, cd));
			case BRANCH -> branchService.getBranchData(id)
					.filter(bd -> org.equals(bd.getOrg()))
					.flatMap(bd -> orgTarget(org));
			case ORG -> org.equals(id) ? orgTarget(org) : Optional.empty();
			case RESOURCE_GROUP -> Optional.empty();
		};
	}

	private Optional<ResolvedTarget> orgTarget(UUID org) {
		return getOrganizationService.getOrganizationData(org)
				.map(od -> new ResolvedTarget(PermissionScope.ORGANIZATION, org, od));
	}

	/**
	 * An authority bound to one organization: a target is asked about only once it resolves in that
	 * organization. Answers are memoised per target for the life of the object.
	 */
	private final class BoundAuthority implements ImportAuthority {

		private final UUID org;
		private final BiPredicate<PermissionScope, ResolvedTarget> check;
		private final ImportCredential credential;
		private final String describe;
		private final Map<ImportTarget, Boolean> memo = new HashMap<>();

		private BoundAuthority(UUID org, BiPredicate<PermissionScope, ResolvedTarget> check,
				ImportCredential credential, String describe) {
			this.org = org;
			this.check = check;
			this.credential = credential;
			this.describe = describe;
		}

		@Override
		public boolean holdsFindingAnalysisWrite(ImportTarget target) {
			if (null == target) return false;
			return memo.computeIfAbsent(target, t -> resolve(t, org)
					.map(rt -> check.test(rt.scope(), rt))
					.orElse(false));
		}

		@Override
		public ImportCredential credential() {
			return credential;
		}

		@Override
		public String describe() {
			return describe;
		}
	}
}
