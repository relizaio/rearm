/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import io.reliza.model.ReleaseData;

/**
 * Which releases of one organization a caller may read for one permission function, computed once
 * per request (SAFE-4 architecture 3.6). Built by {@link AuthorizationService#releaseReadability},
 * which expands each grant once, so a list of releases is checked without re-expanding the caller's
 * COMPONENT, PERSPECTIVE and product grants per release.
 *
 * <p>It must stay equal to {@code AuthorizationService.isUserAuthorizedForObject(ud, function,
 * PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.READ)} for every release {@code rd}
 * of the organization it was built for; {@code ReleaseReadabilityTest} holds that over a grant
 * matrix. A release of another organization is covered only for a global administrator.
 *
 * <p>Immutable.
 */
public final class ReleaseReadability {

	private final UUID org;
	private final boolean everything;
	private final boolean orgWide;
	private final Set<UUID> releases;
	private final Set<UUID> components;

	private ReleaseReadability(UUID org, boolean everything, boolean orgWide, Set<UUID> releases, Set<UUID> components) {
		this.org = org;
		this.everything = everything;
		this.orgWide = orgWide;
		this.releases = Set.copyOf(releases);
		this.components = Set.copyOf(components);
	}

	/** A global administrator: every release, of any organization. */
	static ReleaseReadability globalAdmin(UUID org) {
		return new ReleaseReadability(org, true, true, Set.of(), Set.of());
	}

	/**
	 * Every release of {@code org} and nothing of another organization: the readability of a package, which is built
	 * for the organization, not for a reader (FDAW-228). Not a caller's readability; never built from a request.
	 */
	public static ReleaseReadability wholeOrganization(UUID org) {
		return new ReleaseReadability(Objects.requireNonNull(org, "org"), false, true, Set.of(), Set.of());
	}

	/**
	 * @param orgWide an ORGANIZATION-scope grant clears the call
	 * @param releases the objects of RELEASE-scope grants that clear the call
	 * @param components the components COMPONENT- and PERSPECTIVE-scope grants that clear the call
	 *        expand to, as the per-object check expands them for a read
	 */
	static ReleaseReadability of(UUID org, boolean orgWide, Set<UUID> releases, Set<UUID> components) {
		return new ReleaseReadability(org, false, orgWide, releases, components);
	}

	/** The organization this was built for. */
	public UUID org() {
		return org;
	}

	/** True when the caller may read every release of the organization (an org-wide grant or global admin). */
	public boolean orgWide() {
		return orgWide;
	}

	/** True when the caller may read {@code rd}, exactly as the per-object check answers for it. */
	public boolean covers(ReleaseData rd) {
		if (null == rd) return false;
		if (everything) return true;
		if (null == org || !org.equals(rd.getOrg())) return false;
		if (orgWide) return true;
		return (null != rd.getUuid() && releases.contains(rd.getUuid()))
			|| (null != rd.getComponent() && components.contains(rd.getComponent()));
	}
}
