/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.InputArgument;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.DeclaredSafetyClass;
import io.reliza.model.DeclaredSafetyClasses;
import io.reliza.model.DeclaredSafetyScheme;
import io.reliza.model.ReleaseData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ComponentSafetyClassesView;
import io.reliza.model.dto.ComponentSafetyClassesView.DeclaredSafetyClassView;
import io.reliza.service.AuthorizationService;
import io.reliza.service.ComponentService;
import io.reliza.service.GetComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;

/**
 * The manufacturer-assigned safety class of a component or product (SAFE-58 3.4), user surface only, both
 * editions. The component is loaded by uuid and its organization taken from it, never from an argument.
 * Callers must hold a JWT (an API key on {@code /graphql} is refused). Every refusal for a missing, foreign
 * or unreadable object, missing WRITE or a non-JWT caller is the same {@link AccessDeniedException}, which
 * the client sees as "Not authorized". READ and WRITE are the central RESOURCE check on the component alone;
 * this class adds no function or perspective rule of its own.
 */
@DgsComponent
public class ComponentSafetyClassDataFetcher {

	@Autowired private UserService userService;
	@Autowired private AuthorizationService authorizationService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private ComponentService componentService;

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "componentSafetyClasses")
	public ComponentSafetyClassesView componentSafetyClasses(@InputArgument("component") UUID component) {
		UserData ud = currentUser();
		ComponentData cd = readableComponent(ud, component);
		return view(ud, cd);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "componentSafetyClassesOfRelease")
	public ComponentSafetyClassesView componentSafetyClassesOfRelease(@InputArgument("release") UUID release) {
		UserData ud = currentUser();
		Optional<ReleaseData> ord = null == release ? Optional.empty() : sharedReleaseService.getReleaseData(release);
		if (ord.isEmpty() || !ud.isInOrganization(ord.get().getOrg())) {
			throw new AccessDeniedException("Release not found or not in the caller's organizations");
		}
		// the release's own component (or product) only, never a constituent's (REQ-5807)
		ComponentData cd = readableComponent(ud, ord.get().getComponent());
		return view(ud, cd);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "declareComponentSafetyClass")
	public ComponentSafetyClassesView declareComponentSafetyClass(@InputArgument("component") UUID component,
			@InputArgument("declaration") Map<String, Object> declaration) throws RelizaException {
		// the bounds first, before any lookup (FDAW-14's order): the texts reveal nothing stored
		DeclaredSafetyClasses.Validated v = validated(declaration);
		UserData ud = currentUser();
		ComponentData cd = componentInOrganization(ud, component);
		if (!authorized(ud, cd, CallType.READ) || !authorized(ud, cd, CallType.WRITE)) {
			throw new AccessDeniedException("No WRITE on the component");
		}
		// the gate of updateComponent: refuses a sealed or unlicensed system
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.COMPONENT,
				cd.getUuid(), List.of(cd), CallType.WRITE);
		ComponentData saved = componentService.declareSafetyClass(cd.getUuid(), v, ud.getUuid(),
				WhoUpdated.getWhoUpdated(ud));
		return view(ud, saved);
	}

	/** The input through {@link DeclaredSafetyClasses#validated}; a refusal is the client text as is. */
	static DeclaredSafetyClasses.Validated validated(Map<String, Object> declaration) throws RelizaException {
		Map<String, Object> d = null == declaration ? Map.of() : declaration;
		try {
			return DeclaredSafetyClasses.validated(DeclaredSafetyScheme.parse(d.get("scheme")), text(d.get("level")),
					text(d.get("reason")), text(d.get("riskFileReference")));
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}

	private static String text(Object raw) {
		return null == raw ? null : raw.toString();
	}

	private UserData currentUser() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (!(auth instanceof JwtAuthenticationToken jwt)) {
			throw new AccessDeniedException("Safety class fields need a user (JWT) caller");
		}
		return userService.getUserDataByAuth(jwt).orElseThrow(() -> new AccessDeniedException("Unauthenticated"));
	}

	/** The component, when it exists and is in one of the caller's organizations; else the uniform refusal. */
	private ComponentData componentInOrganization(UserData ud, UUID component) {
		Optional<ComponentData> ocd = null == component ? Optional.empty()
				: getComponentService.getComponentData(component);
		if (ocd.isEmpty() || !ud.isInOrganization(ocd.get().getOrg())) {
			throw new AccessDeniedException("Component not found or not in the caller's organizations");
		}
		return ocd.get();
	}

	private ComponentData readableComponent(UserData ud, UUID component) {
		ComponentData cd = componentInOrganization(ud, component);
		if (!authorized(ud, cd, CallType.READ)) throw new AccessDeniedException("No READ on the component");
		return cd;
	}

	private boolean authorized(UserData ud, ComponentData cd, CallType ct) {
		return authorizationService.isUserAuthorizedForObject(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), ct);
	}

	/** The answer: current and history of 3.2, each user's name looked up once, and canDeclare. */
	private ComponentSafetyClassesView view(UserData ud, ComponentData cd) {
		boolean canDeclare = authorized(ud, cd, CallType.WRITE) && StatusEnum.ARCHIVED != cd.getStatus()
				&& ComponentKind.BOARD_DOCUMENT != cd.getKind();
		Map<UUID, Optional<String>> names = new HashMap<>();
		List<DeclaredSafetyClass> stored = cd.getDeclaredSafetyClasses();
		return new ComponentSafetyClassesView(cd.getUuid(),
				DeclaredSafetyClasses.current(stored).stream().map(d -> entry(d, names)).toList(),
				DeclaredSafetyClasses.history(stored).stream().map(d -> entry(d, names)).toList(), canDeclare);
	}

	private DeclaredSafetyClassView entry(DeclaredSafetyClass d, Map<UUID, Optional<String>> names) {
		String name = null == d.declaredBy() ? null : names.computeIfAbsent(d.declaredBy(),
				u -> userService.getUserData(u).map(UserData::getName)).orElse(null);
		return new DeclaredSafetyClassView(d.scheme(), d.level(), d.reason(), d.riskFileReference(), d.declaredBy(),
				name, d.declaredAt());
	}
}
