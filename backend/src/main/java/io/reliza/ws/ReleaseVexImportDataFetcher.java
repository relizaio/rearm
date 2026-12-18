/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.multipart.MultipartFile;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.RelizaObject;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRowRef;
import io.reliza.service.AuthorizationService;
import io.reliza.service.ImportAuthority;
import io.reliza.service.ImportAuthorityService;
import io.reliza.service.ImportTarget;
import io.reliza.service.SbomWriteAuthorityService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;
import io.reliza.service.VexImportService;

/**
 * The release VEX import (FDAW-211 / FDAW-175 3.1, 3.7): a person's preview and apply of one VEX file against one
 * release's findings. Users only (the JWT); there is no API-key variant, automation keeps the artifact upload. The
 * target object and the organization come from the stored release, never from the input. Every check runs before
 * the file is read.
 */
@DgsComponent
public class ReleaseVexImportDataFetcher {

	static final String RELEASE_NOT_FOUND = "Release not found";
	static final String NO_FINDING_ANALYSIS_WRITE =
			"Applying a VEX needs Finding Analysis write at the chosen scope";

	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private UserService userService;

	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private ImportAuthorityService importAuthorityService;

	@Autowired
	private SbomWriteAuthorityService sbomWriteAuthorityService;

	@Autowired
	private VexImportService vexImportService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "previewReleaseVexImport")
	public ReleaseVexImportPreview previewReleaseVexImport(DgsDataFetchingEnvironment dfe) throws RelizaException {
		UserData oud = currentUser();
		ReleaseData rd = readableRelease(oud, dfe.getArgument("release"));
		authorizationService.isUserAuthorizedForObjectGraphQL(oud, PermissionFunction.FINDING_ANALYSIS_READ,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.READ);
		AnalysisScope scope = enumArgument(dfe, "scope", AnalysisScope.class);
		IssuerClass issuerClass = enumArgument(dfe, "issuerClass", IssuerClass.class);
		DiscoveryMethod method = enumArgument(dfe, "discoveryMethod", DiscoveryMethod.class);
		return vexImportService.preview(rd, fileBytes(dfe), scope, issuerClass, method);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "applyReleaseVexImport")
	public ReleaseVexImportResult applyReleaseVexImport(DgsDataFetchingEnvironment dfe) throws RelizaException {
		UserData oud = currentUser();
		ReleaseData rd = readableRelease(oud, dfe.getArgument("release"));
		// It stores an artifact on the release: the gate of addArtifactManual.
		authorizationService.isUserAuthorizedForObjectGraphQL(oud, PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.WRITE);
		AnalysisScope scope = enumArgument(dfe, "scope", AnalysisScope.class);
		ImportMode mode = enumArgument(dfe, "mode", ImportMode.class);
		if (mode != ImportMode.AUTO_ACCEPT && mode != ImportMode.STAGE) {
			throw new RelizaException("Mode must be AUTO_ACCEPT or STAGE");
		}
		if (scope == null || scope == AnalysisScope.RESOURCE_GROUP) {
			throw new RelizaException("A VEX cannot be imported at the resource group scope");
		}
		// FDAW-211 change 5 item 3: SAFE-1's authority, the rule a manual accept of the resulting proposal meets.
		ImportAuthority authority = importAuthorityService.forUser(oud, rd.getOrg());
		if (!authority.holdsFindingAnalysisWrite(ImportTarget.of(scope, rd))) {
			throw new AccessDeniedException(NO_FINDING_ANALYSIS_WRITE);
		}
		IssuerClass issuerClass = enumArgument(dfe, "issuerClass", IssuerClass.class);
		DiscoveryMethod method = enumArgument(dfe, "discoveryMethod", DiscoveryMethod.class);
		String digest = dfe.getArgument("documentDigest");
		List<ReleaseVexImportRowRef> rows = rowRefs(dfe.getArgument("rows"));
		MultipartFile file = dfe.getArgument("file");
		byte[] content = fileBytes(dfe);
		return vexImportService.applyToRelease(rd, content, file != null ? file.getOriginalFilename() : null, scope,
				issuerClass, method, mode, digest, rows, authority,
				sbomWriteAuthorityService.forUser(oud, rd.getOrg()), WhoUpdated.getWhoUpdated(oud));
	}

	private UserData currentUser() {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		return userService.getUserDataByAuth(auth).orElseThrow(() -> new AccessDeniedException("Unauthenticated"));
	}

	/**
	 * The release, read with its own organization; a missing release, or one the user cannot read at all (another
	 * organization's), reads "not found".
	 */
	private ReleaseData readableRelease(UserData oud, Object releaseArgument) {
		UUID release;
		try {
			release = releaseArgument instanceof UUID u ? u : UUID.fromString(String.valueOf(releaseArgument));
		} catch (IllegalArgumentException e) {
			throw new AccessDeniedException(RELEASE_NOT_FOUND);
		}
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(release);
		if (ord.isEmpty()) throw new AccessDeniedException(RELEASE_NOT_FOUND);
		List<RelizaObject> ros = Collections.singletonList(ord.get());
		if (!authorizationService.isUserAuthorizedForObject(oud, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				release, ros, CallType.READ)) {
			throw new AccessDeniedException(RELEASE_NOT_FOUND);
		}
		return ord.get();
	}

	/** The file's bytes; one over the release import's limit is refused by its size before it is read. */
	private byte[] fileBytes(DgsDataFetchingEnvironment dfe) throws RelizaException {
		MultipartFile file = dfe.getArgument("file");
		if (file == null) throw new RelizaException("file: required");
		if (file.getSize() > vexImportService.maxReleaseImportBytes()) {
			throw new RelizaException(vexImportService.tooLargeMessage());
		}
		try {
			return file.getBytes();
		} catch (IOException e) {
			throw new RelizaException("The VEX file could not be read");
		}
	}

	private static <E extends Enum<E>> E enumArgument(DgsDataFetchingEnvironment dfe, String name, Class<E> type) {
		Object v = dfe.getArgument(name);
		if (v == null) return null;
		if (type.isInstance(v)) return type.cast(v);
		return Enum.valueOf(type, String.valueOf(v));
	}

	private static List<ReleaseVexImportRowRef> rowRefs(Object argument) throws RelizaException {
		List<ReleaseVexImportRowRef> out = new ArrayList<>();
		if (!(argument instanceof List<?> list)) return out;
		for (Object o : list) {
			if (!(o instanceof Map<?, ?> m) || !(m.get("statementIndex") instanceof Number n)
					|| !(m.get("findingKey") instanceof String key)) {
				throw new RelizaException("rows: each row needs statementIndex and findingKey");
			}
			out.add(new ReleaseVexImportRowRef(n.intValue(), key));
		}
		return out;
	}
}
