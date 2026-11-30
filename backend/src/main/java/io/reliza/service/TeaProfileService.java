/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.net.URI;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.SidPurlUtils;
import io.reliza.common.Utils;
import io.reliza.common.oss.LicensingConstants;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.OrganizationData;
import io.reliza.model.OrganizationData.TeaServing;
import io.reliza.model.OrganizationData.TeaWellKnownHosting;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SbomProfileData;
import io.reliza.model.ScopedResolutionStatus;
import io.reliza.model.ScopedSettingsMode;
import io.reliza.model.SettingsScope;
import io.reliza.model.TeaProfile;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublishStamp;
import io.reliza.model.TeaProfileData.TeaAutoPublishState;
import io.reliza.model.TeaProfileData.TeaComponentProfileMode;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaTei;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.TeaProfileInputDto;
import io.reliza.repositories.TeaProfileRepository;
import io.reliza.service.SbomProfileResolver.SbomProfileResolution;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;
import io.reliza.service.TeaPublicationService.PublishedCounts;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.oss.OssPerspectiveService;
import io.reliza.service.oss.OssPerspectiveService.TeaPerspectiveRef;
import io.reliza.ws.RelizaConfigProps;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;

/**
 * Stores TEA profiles (task TEA-2): the TEA publishing settings of a scope (a TEA profile): the
 * channel fields and the names of the SBOM profiles it publishes; a recipe lives in an SBOM profile
 * (task TEA-27, {@link SbomProfileService}). One wholesale row per (org, scope, object), validated on
 * every save. Which row a component resolves to is {@link TeaProfileResolver}'s business.
 *
 * <p>Task TEA-9: every save and removal is assessed for what it does to the effective visibility
 * of its scope's object ({@link #assessSave}, {@link #assessRemoval}); a path to PUBLIC needs an
 * organization admin, and an archived component or product accepts only the row that hides it.
 * Round 2: a change of a component's perspectives is assessed the same way ({@link #assessMembership}),
 * and a perspective-row removal or a perspective deletion over the perspective's direct members
 * ({@link #assessPerspectiveDeletion}); an archived member never gains ENABLED or PUBLIC that way.
 */
@Slf4j
@Service
public class TeaProfileService implements SbomProfileConsumer {

	/** The TEA versions the organization's discovery document announces. */
	public static final String TEA_API_VERSION = "1.0.0";

	/** The lifecycles a profile may require of a release before it is published. */
	public static final List<ReleaseLifecycle> ACCEPTED_MINIMUM_LIFECYCLES = List.of(ReleaseLifecycle.ASSEMBLED,
			ReleaseLifecycle.READY_TO_SHIP, ReleaseLifecycle.GENERAL_AVAILABILITY);

	/** The most SBOM profile names one TEA publishing settings row may carry on ReARM Pro (task TEA-27). */
	public static final int MAX_PROFILE_NAMES = 10;

	static final String WHAT = "TEA profile";

	@Autowired private TeaProfileRepository repository;
	@Autowired private AuditService auditService;
	@Autowired private OssPerspectiveService ossPerspectiveService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private GetOrganizationService getOrganizationService;
	@Autowired private OrganizationService organizationService;
	@Autowired private TeaHostAssignmentService teaHostAssignmentService;
	/** The catalog the names of a row must resolve in (task TEA-27); lazy like the TEA resolver. */
	@Autowired @Lazy private SbomProfileResolver sbomProfileResolver;
	/** Lazy: the publication service depends on the resolver, which depends on this service. */
	@Autowired @Lazy private TeaPublicationService teaPublicationService;
	// The resolver reads rows through this service; lazy to break the cycle (no circular references allowed).
	@Autowired @Lazy private TeaProfileResolver teaProfileResolver;
	/** The component's row lock a component row write decides under (task FDAW-96, 3.2a); lazy: it depends on this service. */
	@Autowired @Lazy private ComponentService componentService;
	@PersistenceContext private EntityManager entityManager;

	private RelizaConfigProps relizaConfigProps;

	@Autowired
	public void setProps(RelizaConfigProps relizaConfigProps) {
		this.relizaConfigProps = relizaConfigProps;
	}

	/**
	 * Where the organization's TEA API lives and the {@code .well-known/tea} document naming it
	 * (TPF-142: mode-aware). apiBase is the effective base: the uuid base under LEGACY_UUID,
	 * https://<assignedHost>/tea under DOMAIN, null under NONE and while the base is not served;
	 * assignedHost is the host a global administrator assigned, whatever the mode; wellKnownUrl is set
	 * while the instance hosts the document on the domain.
	 */
	public record TeaOrgDiscovery(UUID org, UUID teaUuid, String apiBase, String wellKnownDocument,
			String assignedHost, TeaServing teaServing, TeaWellKnownHosting teaWellKnownHosting, String wellKnownUrl) {}

	/** The TEA 1.0.0 discovery shape: schemaVersion, endpoints with url, versions, priority. */
	public record WellKnownTea(int schemaVersion, List<WellKnownEndpoint> endpoints) {}

	public record WellKnownEndpoint(String url, List<String> versions, int priority) {}

	/**
	 * The caller's standing in the organization, computed by the fetcher; a scope admin is not an org admin.
	 * SYSTEM: a membership write with no principal to ask, a board's document publish joining the board's own
	 * perspectives ({@code BoardPerspectiveService.joinDocumentComponent}, task TEA-14); the admin rule does not
	 * apply to it, the archived rule does; never derived from a principal.
	 * SCOPE_PUBLISHER (task FDAW-36): a scope admin who also holds PUBLISH_EXTERNALLY at WRITE on the
	 * scope's object; it may confirm publish at shipped and is a non-admin to every PUBLIC gate.
	 */
	public enum TeaCaller { ORG_ADMIN, SCOPE_ADMIN, SCOPE_PUBLISHER, SYSTEM }

	/** The visibility a resolution exposes; a CONFLICT (concealed, nothing readable) is UNRESOLVED. */
	public enum TeaEffectiveVisibility { PUBLIC, PRIVATE, UNRESOLVED }

	/** How a save, a removal or a membership change reaches PUBLIC; anything but NONE needs an organization admin. */
	public enum TeaPublicPath { NONE, ROW_PUBLIC, FOLLOW_RESOLVES_PUBLIC, REMOVAL_RESOLVES_PUBLIC,
			MEMBERSHIP_RESOLVES_PUBLIC }

	/** A component, other than the assessed object, that a write makes PUBLIC, and what it then resolves to. */
	public record TeaWidenedComponent(UUID component, String name, TeaProfileSource afterSource,
			UUID afterSourceObject) {}

	/**
	 * What a save, a removal or a membership change does to the effective visibility of its object.
	 * The after source names the profile the object resolves to afterwards (null on a CONFLICT);
	 * {@code widened} lists the other components the write makes PUBLIC, in name order: the direct
	 * members of a perspective whose row is removed or which is deleted, empty for every other write.
	 * {@code autoPublishStarts} (task FDAW-36, FDAW-25 3.3a): the assessed object does not resolve to a
	 * row that fires before the write and does afterwards (a board document never: it is ineligible);
	 * {@code autoPublishStartsFor} lists the direct members for which the same holds, in name order.
	 * {@code publishedVersions} (task FDAW-38, FDAW-25 3.6) is the sum of the collection versions of the
	 * {@code publishedReleases}, earlier versions included.
	 */
	public record TeaExposureChange(TeaEffectiveVisibility before, TeaEffectiveVisibility after, TeaPublicPath path,
			TeaProfileSource afterSource, UUID afterSourceObject, int publishedReleases,
			List<TeaWidenedComponent> widened, boolean autoPublishStarts,
			List<TeaWidenedComponent> autoPublishStartsFor, int publishedVersions) {

		/** A change that starts no automatic publishing: the shape before task FDAW-36, no version count. */
		public TeaExposureChange(TeaEffectiveVisibility before, TeaEffectiveVisibility after, TeaPublicPath path,
				TeaProfileSource afterSource, UUID afterSourceObject, int publishedReleases,
				List<TeaWidenedComponent> widened) {
			this(before, after, path, afterSource, afterSourceObject, publishedReleases, widened, false, List.of(), 0);
		}

		/** The shape before task FDAW-38: no version count. Main code builds the ten-component record. */
		public TeaExposureChange(TeaEffectiveVisibility before, TeaEffectiveVisibility after, TeaPublicPath path,
				TeaProfileSource afterSource, UUID afterSourceObject, int publishedReleases,
				List<TeaWidenedComponent> widened, boolean autoPublishStarts,
				List<TeaWidenedComponent> autoPublishStartsFor) {
			this(before, after, path, afterSource, afterSourceObject, publishedReleases, widened, autoPublishStarts,
					autoPublishStartsFor, 0);
		}

		/** Whether the write starts publish at shipped for the object or for any of its direct members. */
		public boolean startsAutoPublish() {
			return autoPublishStarts || (null != autoPublishStartsFor && !autoPublishStartsFor.isEmpty());
		}
	}

	/** A validated save: the organization, the prospective row and, at COMPONENT scope, the component. */
	private record PreparedSave(OrganizationData od, TeaProfileData row, ComponentData cd) {}

	public Optional<TeaProfileData> getProfile(UUID org, TeaProfileScope scope, UUID object) {
		return findEntity(org, scope, object).map(TeaProfileData::dataFromRecord);
	}

	public List<TeaProfileData> listProfilesOfOrg(UUID org) {
		if (null == org) return List.of();
		return repository.listByOrg(org).stream().map(TeaProfileData::dataFromRecord).toList();
	}

	public List<TeaProfileData> listPerspectiveProfiles(UUID org, Collection<UUID> perspectives) {
		if (null == org || null == perspectives || perspectives.isEmpty()) return List.of();
		String[] ids = perspectives.stream().filter(u -> null != u).map(UUID::toString).distinct()
				.toArray(String[]::new);
		if (ids.length == 0) return List.of();
		return repository.listByScopeObjects(org, TeaProfileScope.PERSPECTIVE.name(), ids).stream()
				.map(TeaProfileData::dataFromRecord).toList();
	}

	/** The TEA scope as the shared scoped settings vocabulary names it (task TEA-27). */
	public static SettingsScope settingsScope(TeaProfileScope scope) {
		return null == scope ? null : SettingsScope.valueOf(scope.name());
	}

	/** The shared scope as the TEA API names it (task TEA-27). */
	public static TeaProfileScope teaScope(SettingsScope scope) {
		return null == scope ? null : TeaProfileScope.valueOf(scope.name());
	}

	/** The TEA mode as the shared scoped settings vocabulary names it (task TEA-27). */
	static ScopedSettingsMode settingsMode(TeaComponentProfileMode mode) {
		return null == mode ? null : ScopedSettingsMode.valueOf(mode.name());
	}

	/** The rows of this service as {@link ScopedSettingsResolver} reads them (task TEA-27). */
	public ScopedSettingsStore<TeaProfileData> store() {
		return new TeaProfileStore(this);
	}

	/**
	 * The TEA publishing settings store: one row per scope and object, the built-in defaults, and no
	 * normalization (the supportMetadata rule left with the recipe for the SBOM profile store).
	 */
	static final class TeaProfileStore implements ScopedSettingsStore<TeaProfileData> {
		private final TeaProfileService rows;

		TeaProfileStore(TeaProfileService rows) {
			this.rows = rows;
		}

		@Override public String label() { return WHAT; }
		@Override public Optional<TeaProfileData> organizationRow(UUID org) {
			return rows.getProfile(org, TeaProfileScope.ORGANIZATION, null);
		}
		@Override public Optional<TeaProfileData> perspectiveRow(UUID org, UUID perspective) {
			return rows.getProfile(org, TeaProfileScope.PERSPECTIVE, perspective);
		}
		@Override public List<TeaProfileData> perspectiveRows(UUID org, Collection<UUID> perspectives) {
			return rows.listPerspectiveProfiles(org, perspectives);
		}
		@Override public Optional<TeaProfileData> componentRow(UUID org, UUID component) {
			return rows.getProfile(org, TeaProfileScope.COMPONENT, component);
		}
		@Override public Optional<TeaProfileData> builtInDefault(UUID org) {
			return Optional.of(TeaProfileData.builtInDefault(org));
		}
		@Override public UUID uuidOf(TeaProfileData row) { return row.getUuid(); }
		@Override public UUID objectOf(TeaProfileData row) { return row.getObject(); }
		@Override public ScopedSettingsMode modeOf(TeaProfileData row) { return settingsMode(row.getMode()); }
		@Override public UUID followedPerspectiveOf(TeaProfileData row) { return row.getFollowedPerspective(); }
		@Override public TeaProfileData normalized(UUID org, TeaProfileData row) { return row; }
	}

	/**
	 * Every TEA publishing settings row of the organization that names the SBOM profile {@code name},
	 * ENABLED or DISABLED alike (a DISABLED row may be re-enabled); a FOLLOW row carries no names and is
	 * covered by the row it follows (task TEA-27, the delete guard of the catalog).
	 */
	@Override
	public List<ScopedSettingsRef> referencesTo(UUID org, String name) {
		if (null == org || null == name) return List.of();
		List<ScopedSettingsRef> out = new ArrayList<>();
		for (TeaProfileData d : listProfilesOfOrg(org)) {
			if (null == d.getProfiles() || !d.getProfiles().contains(name)) continue;
			out.add(new ScopedSettingsRef(settingsScope(d.getScope()), d.getObject(),
					"the TEA publishing settings of " + scopeLabel(d.getScope(), d.getObject())));
		}
		return out;
	}

	private Optional<TeaProfile> findEntity(UUID org, TeaProfileScope scope, UUID object) {
		if (null == org || null == scope) return Optional.empty();
		if (TeaProfileScope.ORGANIZATION == scope) return repository.findOrgProfile(org);
		if (null == object) return Optional.empty();
		return repository.findByScopeObject(org, scope.name(), object);
	}

	/**
	 * Upsert the row of (org, scope, object) with {@code incoming}, wholesale. Every field of the
	 * row comes from {@code incoming}; an omitted required field is refused, never defaulted,
	 * because the editor pre-fills from the parent and a server default would silently turn a
	 * copied value into something else. An archived component accepts only the hide row, and a
	 * save whose path to PUBLIC is not NONE needs {@link TeaCaller#ORG_ADMIN}; both are refused
	 * before anything is written.
	 */
	@Transactional
	public TeaProfileData saveProfile(UUID org, TeaProfileScope scope, UUID object, TeaProfileInputDto incoming,
			TeaCaller caller, WhoUpdated wu) throws RelizaException {
		PreparedSave ps = prepareSave(org, scope, object, incoming);
		if (TeaProfileScope.COMPONENT == scope) {
			// decide under the component's row lock, from the component and its own row as committed (3.2a)
			ComponentData locked = componentService.getComponentDataWriteLocked(ps.cd().getUuid());
			refreshedOwnRow(locked);
			ps = new PreparedSave(ps.od(), ps.row(), locked);
		}
		TeaProfileData d = ps.row();
		TeaExposureChange x = assess(org, scope, object, ps);
		if (TeaPublicPath.NONE != x.path() && TeaCaller.ORG_ADMIN != caller) {
			throw new RelizaException(refusalOf(x, scope, object, ps.cd(), d));
		}
		if (x.autoPublishStarts() && refusesStart(caller)) {
			throw new RelizaException(membershipStartRefusal(ps.cd(), x));
		}

		Optional<TeaProfile> existing = findEntity(org, scope, object);
		d.setAutoPublishStamp(autoPublishStampOf(d, existing.map(TeaProfileData::dataFromRecord).orElse(null),
				caller, wu));
		TeaProfile e;
		if (existing.isPresent()) {
			e = existing.get();
			auditService.createAndSaveAuditRecord(TableName.TEA_PROFILE, e);
			e.setRevision(e.getRevision() + 1);
			e.setLastUpdatedDate(ZonedDateTime.now());
		} else {
			e = new TeaProfile();
			e.setUuid(UUID.randomUUID());
		}
		d.setUuid(e.getUuid());
		e.setOrg(org);
		e.setScope(scope);
		e.setObjectUuid(d.getObject());
		e.setRecordData(d.toRecordData());
		e = (TeaProfile) WhoUpdated.injectWhoUpdatedData(e, wu);
		TeaProfileData saved = TeaProfileData.dataFromRecord(repository.save(e));

		// "TEA first enabled" for an org is its first ENABLED save at any scope; a FOLLOW row
		// carries no publishing value and never qualifies, and an archived component cannot
		// get this far with ENABLED.
		if (TeaPublishing.ENABLED == saved.getPublishing() && null == ps.od().getTeaUuid()) {
			organizationService.ensureTeaUuid(org, wu);
		}
		return saved;
	}

	/**
	 * The save rule of publish at shipped (task FDAW-36, FDAW-25 3.3): the stamp the prepared row
	 * {@code d} is stored with. A result that is not ENABLED and AT_SHIPPED stores none. Otherwise the
	 * first of: (a) the stored row fires and {@code d} hashes as its stamp: that stamp, verbatim;
	 * (b) the caller holds a grant: a fresh stamp naming the saver; (c) the parent resolution is a
	 * stored row that fires and {@code d} narrows it: that row's stamp carried, naming the row;
	 * (d) refused, nothing written.
	 */
	private TeaAutoPublishStamp autoPublishStampOf(TeaProfileData d, TeaProfileData storedRow, TeaCaller caller,
			WhoUpdated wu) throws RelizaException {
		if (!TeaAutoPublishAuthorization.firingShaped(d)) return null;
		String hash = TeaAutoPublishAuthorization.hashOf(d);
		if (null != storedRow && TeaAutoPublishAuthorization.fires(storedRow, this::parentOf)
				&& hash.equals(storedRow.getAutoPublishStamp().hash())) {
			return storedRow.getAutoPublishStamp();
		}
		TeaGrantBasis basis = basisOf(caller);
		if (null != basis) {
			return new TeaAutoPublishStamp(hash, null == wu ? null : wu.getLastUpdatedBy(), basis,
					Instant.now().toString(), null);
		}
		TeaResolvedProfile parent = parentOf(d);
		TeaProfileData p = null == parent || TeaResolutionStatus.CONFLICT == parent.status() ? null : parent.profile();
		if (null != p && null != p.getUuid() && TeaAutoPublishAuthorization.fires(p, this::parentOf)
				&& TeaAutoPublishAuthorization.narrows(d, p)) {
			TeaAutoPublishStamp ps = p.getAutoPublishStamp();
			return new TeaAutoPublishStamp(hash, ps.by(), ps.basis(), ps.at(), p.getUuid());
		}
		throw new RelizaException("Turning on \"publish at shipped\", or changing what it publishes, needs the "
				+ "Publish Externally (TEA) permission on this " + scopeWord(d.getScope())
				+ "; set autoPublish to DISABLED to save the other fields");
	}

	/** The grant a caller confirms publish at shipped on: an org admin's, a holder's, or none. */
	static TeaGrantBasis basisOf(TeaCaller caller) {
		if (null == caller) return null;
		return switch (caller) {
			case ORG_ADMIN -> TeaGrantBasis.ORG_ADMIN;
			case SCOPE_PUBLISHER -> TeaGrantBasis.PUBLISH_EXTERNALLY;
			case SCOPE_ADMIN, SYSTEM -> null;
		};
	}

	private static String scopeWord(TeaProfileScope scope) {
		return scope.name().toLowerCase(Locale.ROOT);
	}

	/** The row's parent resolution now: the row a carried stamp must still come from. */
	private TeaResolvedProfile parentOf(TeaProfileData row) {
		return teaProfileResolver.parentOfScope(row.getOrg(), row.getScope(), row.getObject());
	}

	/**
	 * Whether the resolved profile publishes at shipped (task FDAW-36): the profile half of
	 * {@link TeaAutoPublishAuthorization#blockOf}, so a CONFLICT, the built-in defaults and a null
	 * profile never fire and a followed perspective's row fires as that row does.
	 */
	public boolean fires(TeaResolvedProfile resolved) {
		return TeaAutoPublishAuthorization.profileBlockOf(resolved, this::parentOf).isEmpty();
	}

	/** What the editor shows of publish at shipped for {@code row} (task FDAW-36). */
	public TeaAutoPublishState autoPublishState(TeaProfileData row) {
		return TeaAutoPublishAuthorization.stateOf(row, this::parentOf);
	}

	/**
	 * What saving {@code incoming} would do to the effective visibility of the scope's object,
	 * after exactly the validation of {@link #saveProfile}, the archived rules included; writes nothing.
	 */
	public TeaExposureChange assessSave(UUID org, TeaProfileScope scope, UUID object, TeaProfileInputDto incoming)
			throws RelizaException {
		return assess(org, scope, object, prepareSave(org, scope, object, incoming));
	}

	/**
	 * What removing the scope's row would do to the effective visibility of its object, after the
	 * archived rule when a row exists; writes nothing. The organization row cannot be removed.
	 */
	public TeaExposureChange assessRemoval(UUID org, TeaProfileScope scope, UUID object) throws RelizaException {
		if (null == org) throw new RelizaException("org is required");
		if (null == scope) throw new RelizaException("scope is required");
		if (TeaProfileScope.ORGANIZATION == scope) throw new RelizaException(ORG_ROW_NOT_DELETABLE);
		ComponentData cd = TeaProfileScope.COMPONENT == scope ? componentOf(org, object) : null;
		if (null != cd && findEntity(org, scope, object).isPresent()) refuseArchivedRemoval(cd);
		return assessRemoval(org, scope, object, cd);
	}

	private TeaExposureChange assessRemoval(UUID org, TeaProfileScope scope, UUID object, ComponentData cd) {
		if (TeaProfileScope.COMPONENT == scope) {
			TeaResolvedProfile before = teaProfileResolver.resolveForComponent(cd);
			TeaResolvedProfile after = teaProfileResolver.resolveForComponentWithRow(cd, null);
			ComponentStep step = componentStep(cd, before, after,
					u -> teaProfileResolver.resolveForComponentWithRow(cd, null, u));
			TeaPublicPath path = step.gated() ? TeaPublicPath.REMOVAL_RESOLVES_PUBLIC : TeaPublicPath.NONE;
			return change(org, scope, object, step.before(), step.after(), path, step.afterResolution(), List.of(),
					startsFor(cd, before, after), List.of());
		}
		TeaResolvedProfile before = teaProfileResolver.effectiveOfScope(org, scope, object);
		TeaResolvedProfile after = teaProfileResolver.parentOfScope(org, scope, object);
		MemberChanges members = TeaProfileScope.PERSPECTIVE == scope ? membersChangedByRowRemoval(org, object)
				: MemberChanges.NONE;
		List<TeaWidenedComponent> widened = members.widened();
		TeaPublicPath path = widens(before, after) || !widened.isEmpty() ? TeaPublicPath.REMOVAL_RESOLVES_PUBLIC
				: TeaPublicPath.NONE;
		return change(org, scope, object, visibilityOf(before), visibilityOf(after), path, after, widened,
				starts(before, after), members.starting());
	}

	/**
	 * What a write does to the direct members of a perspective (task FDAW-36): those it makes PUBLIC
	 * ({@code widened}, T-2) and those it starts publishing at shipped ({@code starting}), each in name order.
	 */
	private record MemberChanges(List<TeaWidenedComponent> widened, List<TeaWidenedComponent> starting) {
		static final MemberChanges NONE = new MemberChanges(List.of(), List.of());
	}

	/**
	 * Whether publish at shipped starts for a resolution going from {@code before} to {@code after}:
	 * the row resolved before does not fire and the one resolved after does (task FDAW-36, 3.3a).
	 */
	private boolean starts(TeaResolvedProfile before, TeaResolvedProfile after) {
		return !fires(before) && fires(after);
	}

	/** As {@link #starts}, for a component: a board document is ineligible and never starts (3.3a (i)). */
	private boolean startsFor(ComponentData cd, TeaResolvedProfile before, TeaResolvedProfile after) {
		return TeaAutoPublishAuthorization.eligible(cd) && starts(before, after);
	}

	/**
	 * Whether a start is refused to the caller (task FDAW-36, 3.3a): every standing without a right,
	 * that is SCOPE_ADMIN, SYSTEM and none; ORG_ADMIN and SCOPE_PUBLISHER pass.
	 */
	static boolean refusesStart(TeaCaller caller) {
		return null == basisOf(caller);
	}

	/**
	 * Whether a change of resolution needs an organization admin (task FDAW-96, 3.3 point 4): it comes to a
	 * profile with visibility PUBLIC it did not resolve to, whatever that profile's publishing (the base's
	 * rule), or it becomes readable by anyone ({@link TeaAuthorizationService#servesAnyone}).
	 */
	private static boolean widens(TeaResolvedProfile before, TeaResolvedProfile after) {
		return (resolvesPublic(after) && !resolvesPublic(before))
				|| (TeaAuthorizationService.servesAnyone(after) && !TeaAuthorizationService.servesAnyone(before));
	}

	/** Not a CONFLICT, and a profile with visibility PUBLIC, whatever its publishing. */
	static boolean resolvesPublic(TeaResolvedProfile r) {
		return null != r && TeaResolutionStatus.CONFLICT != r.status() && null != r.profile()
				&& TeaVisibility.PUBLIC == r.profile().getVisibility();
	}

	/**
	 * A component's step of an assessment (task FDAW-96, 3.3 point 5): what is reported before and after,
	 * the resolution the source is taken from, and whether the step needs an organization admin.
	 */
	private record ComponentStep(TeaEffectiveVisibility before, TeaEffectiveVisibility after,
			TeaResolvedProfile afterResolution, boolean gated) {}

	/**
	 * A component's step from {@code before} (its stored state, {@code resolveForComponent}) to {@code after},
	 * with a CONFLICT read as the serving side reads it: through the rows its direct publications recorded
	 * ({@code afterWith} is the after reading taken with one recorded row). The gate is {@link #widens} on the
	 * plain resolutions, or a recorded row through which something becomes readable (the reading that gates).
	 * An act that makes something readable reports the plain {@code before}, so it never reads PUBLIC to PUBLIC.
	 */
	private ComponentStep componentStep(ComponentData cd, TeaResolvedProfile before, TeaResolvedProfile after,
			Function<UUID, TeaResolvedProfile> afterWith) {
		List<UUID> recorded = isConflict(before) || isConflict(after) ? recordedRowsOf(cd) : List.of();
		Function<UUID, TeaResolvedProfile> beforeWith = u -> teaProfileResolver.resolveForComponent(cd, u);
		TeaResolvedProfile gating = null;
		if (isConflict(after)) {
			for (UUID u : recorded) {
				TeaResolvedProfile w = afterWith.apply(u);
				if (TeaAuthorizationService.servesAnyone(w) && !TeaAuthorizationService.servesAnyone(beforeWith.apply(u))) {
					gating = w;
					break;
				}
			}
		}
		boolean makesReadable = null != gating
				|| (TeaAuthorizationService.servesAnyone(after) && !TeaAuthorizationService.servesAnyone(before));
		TeaResolvedProfile reportedAfter = null != gating ? gating : served(after, recorded, afterWith);
		TeaResolvedProfile reportedBefore = makesReadable ? before : served(before, recorded, beforeWith);
		return new ComponentStep(visibilityOf(reportedBefore), visibilityOf(reportedAfter), reportedAfter,
				widens(before, after) || null != gating);
	}

	/** The served reading of {@code r}: a CONFLICT that serves anyone through a recorded row is read with the first such row. */
	private static TeaResolvedProfile served(TeaResolvedProfile r, List<UUID> recorded,
			Function<UUID, TeaResolvedProfile> with) {
		if (!isConflict(r)) return r;
		for (UUID u : recorded) {
			TeaResolvedProfile w = with.apply(u);
			if (TeaAuthorizationService.servesAnyone(w)) return w;
		}
		return r;
	}

	private static boolean isConflict(TeaResolvedProfile r) {
		return null != r && TeaResolutionStatus.CONFLICT == r.status();
	}

	/**
	 * The rows the component's direct publications recorded (task FDAW-96, 3.3 point 5), each once, in the
	 * order listed: not HIDDEN, no {@code cascadeOf}, a profile; the serving side's CONFLICT fallback.
	 */
	private List<UUID> recordedRowsOf(ComponentData cd) {
		if (null == teaPublicationService) return List.of();
		return teaPublicationService.listPublicationsOfComponent(cd.getOrg(), cd.getUuid()).stream()
				.filter(p -> TeaPublicationState.HIDDEN != p.getState() && null == p.getCascadeOf()
						&& null != p.getProfile())
				.map(TeaPublicationData::getProfile).distinct().toList();
	}

	/**
	 * The component's own stored row read as committed (task FDAW-96, 3.2a point 3): looked up again and
	 * refreshed, so a copy this persistence context loaded before the row lock is not decided from.
	 */
	private Optional<TeaProfile> refreshedOwnRow(ComponentData cd) {
		Optional<TeaProfile> row = findEntity(cd.getOrg(), TeaProfileScope.COMPONENT, cd.getUuid());
		row.ifPresent(entityManager::refresh);
		return row;
	}

	/**
	 * The direct members of the perspective that resolve PUBLIC without its row and did not before (T-2),
	 * and those that start publishing at shipped without it (task FDAW-36).
	 */
	private MemberChanges membersChangedByRowRemoval(UUID org, UUID perspective) {
		List<TeaWidenedComponent> widened = new ArrayList<>();
		List<TeaWidenedComponent> starting = new ArrayList<>();
		for (ComponentData m : directMembers(org, perspective)) {
			TeaResolvedProfile mb = teaProfileResolver.resolveForComponent(m);
			TeaResolvedProfile ma = teaProfileResolver.resolveForComponentWithoutPerspectiveRow(m, perspective);
			ComponentStep step = componentStep(m, mb, ma,
					u -> teaProfileResolver.resolveForComponentWithoutPerspectiveRow(m, perspective, u));
			if (step.gated()) widened.add(widenedOf(m, step.afterResolution()));
			if (startsFor(m, mb, ma)) starting.add(widenedOf(m, ma));
		}
		return new MemberChanges(sortedByName(widened), sortedByName(starting));
	}

	private List<ComponentData> directMembers(UUID org, UUID perspective) {
		return getComponentService.listDirectComponentsOfPerspective(perspective).stream()
				.filter(m -> org.equals(m.getOrg())).toList();
	}

	private static TeaWidenedComponent widenedOf(ComponentData m, TeaResolvedProfile after) {
		return new TeaWidenedComponent(m.getUuid(), m.getName(), after.source(), after.sourceObject());
	}

	private static List<TeaWidenedComponent> sortedByName(List<TeaWidenedComponent> widened) {
		return widened.stream().sorted(Comparator.comparing(TeaWidenedComponent::name, TeaProfileResolver.NAME_ORDER))
				.toList();
	}

	/**
	 * What setting the component's perspectives to exactly {@code next} would do to its effective
	 * visibility (task TEA-9, round 2): the stored row, with the candidates of {@code next}. On an
	 * archived component or product a change that gains publishing ENABLED or visibility PUBLIC is
	 * refused here, for everyone, so the dry-run reports it too. Writes nothing.
	 */
	public TeaExposureChange assessMembership(ComponentData cd, Collection<UUID> next) throws RelizaException {
		if (null == cd) throw new RelizaException("component is required");
		Collection<UUID> wanted = null == next ? List.of() : next;
		TeaResolvedProfile before = teaProfileResolver.resolveForComponent(cd);
		TeaResolvedProfile after = teaProfileResolver.resolveForComponentWithPerspectives(cd, wanted);
		refuseArchivedMembership(cd, wanted, before, after);
		ComponentStep step = componentStep(cd, before, after,
				u -> teaProfileResolver.resolveForComponentWithPerspectives(cd, wanted, u));
		TeaPublicPath path = step.gated() ? TeaPublicPath.MEMBERSHIP_RESOLVES_PUBLIC : TeaPublicPath.NONE;
		return change(cd.getOrg(), TeaProfileScope.COMPONENT, cd.getUuid(), step.before(), step.after(), path,
				step.afterResolution(), List.of(), startsFor(cd, before, after), List.of());
	}

	/**
	 * What deleting the perspective would do (task TEA-9, round 2): its own step as a removal of its
	 * row, and every direct member resolved without it as a candidate, which also drops its row from
	 * the walk. The archived rule runs per member, for everyone. Writes nothing.
	 */
	public TeaExposureChange assessPerspectiveDeletion(UUID org, UUID perspective) throws RelizaException {
		if (null == org) throw new RelizaException("org is required");
		if (null == perspective) throw new RelizaException("perspective is required");
		TeaResolvedProfile before = teaProfileResolver.effectiveOfScope(org, TeaProfileScope.PERSPECTIVE, perspective);
		TeaResolvedProfile after = teaProfileResolver.parentOfScope(org, TeaProfileScope.PERSPECTIVE, perspective);
		List<TeaWidenedComponent> widened = new ArrayList<>();
		List<TeaWidenedComponent> starting = new ArrayList<>();
		for (ComponentData m : directMembers(org, perspective)) {
			List<UUID> next = new ArrayList<>(null == m.getPerspectives() ? List.of() : m.getPerspectives());
			next.remove(perspective);
			TeaResolvedProfile mb = teaProfileResolver.resolveForComponent(m);
			TeaResolvedProfile ma = teaProfileResolver.resolveForComponentWithPerspectives(m, next);
			refuseArchivedMembership(m, next, mb, ma);
			ComponentStep step = componentStep(m, mb, ma,
					u -> teaProfileResolver.resolveForComponentWithPerspectives(m, next, u));
			if (step.gated()) widened.add(widenedOf(m, step.afterResolution()));
			if (startsFor(m, mb, ma)) starting.add(widenedOf(m, ma));
		}
		TeaPublicPath path = widens(before, after) || !widened.isEmpty() ? TeaPublicPath.REMOVAL_RESOLVES_PUBLIC
				: TeaPublicPath.NONE;
		return change(org, TeaProfileScope.PERSPECTIVE, perspective, visibilityOf(before), visibilityOf(after), path,
				after, sortedByName(widened),
				starts(before, after), sortedByName(starting));
	}

	/**
	 * The gate of {@code setPerspectivesOnComponent}: the assessment, then a widening by a caller who
	 * is not an organization admin is refused; then a start of publish at shipped by a caller without
	 * the right, SYSTEM included (task FDAW-36, 3.3a). Answers the assessment.
	 */
	public TeaExposureChange requireMembershipAllowed(ComponentData cd, Collection<UUID> next, TeaCaller caller)
			throws RelizaException {
		// the callers hold the component's row lock; read its own row as committed under it (task FDAW-96, 3.2a)
		if (null != cd) refreshedOwnRow(cd);
		TeaExposureChange x = assessMembership(cd, next);
		if (TeaPublicPath.NONE != x.path() && TeaCaller.ORG_ADMIN != caller && TeaCaller.SYSTEM != caller) {
			throw new RelizaException("Only an organization admin can change the perspectives of component "
					+ cd.getName() + ": with them, it resolves to the PUBLIC TEA profile of " + sourceLabelOf(x));
		}
		if (x.startsAutoPublish() && refusesStart(caller)) {
			throw new RelizaException(membershipStartRefusal(cd, x));
		}
		return x;
	}

	/** The membership refusal of a start (task FDAW-36, 3.3a); also the FOLLOW_PERSPECTIVE save's. */
	private String membershipStartRefusal(ComponentData cd, TeaExposureChange x) {
		return "Only a holder of Publish Externally (TEA) on component " + cd.getName() + " or an organization admin "
				+ "can change its perspectives: with them, it publishes at shipped through the TEA profile of "
				+ sourceLabelOf(x);
	}

	/** The gate of {@code deletePerspective}, before anything is dropped. Answers the assessment. */
	public TeaExposureChange requirePerspectiveDeletionAllowed(UUID org, UUID perspective, TeaCaller caller)
			throws RelizaException {
		TeaExposureChange x = assessPerspectiveDeletion(org, perspective);
		if (TeaPublicPath.NONE != x.path() && TeaCaller.ORG_ADMIN != caller) {
			String name = perspectiveName(perspective);
			if (!x.widened().isEmpty()) {
				TeaWidenedComponent first = x.widened().get(0);
				throw new RelizaException("Only an organization admin can delete perspective " + name + ": without it, "
						+ "component " + first.name() + " resolves to the PUBLIC TEA profile of "
						+ sourceLabel(first.afterSource(), first.afterSourceObject()));
			}
			throw new RelizaException("Only an organization admin can delete perspective " + name + ": it deletes its "
					+ "TEA profile, without which it resolves to the PUBLIC TEA profile of " + sourceLabelOf(x));
		}
		if (x.startsAutoPublish() && refusesStart(caller)) {
			String name = perspectiveName(perspective);
			if (!x.autoPublishStartsFor().isEmpty()) {
				TeaWidenedComponent first = x.autoPublishStartsFor().get(0);
				throw new RelizaException("Only a holder of Publish Externally (TEA) or an organization admin can delete "
						+ "perspective " + name + ": without it, component " + first.name() + " publishes at shipped "
						+ "through the TEA profile of " + sourceLabel(first.afterSource(), first.afterSourceObject()));
			}
			throw new RelizaException("Only a holder of Publish Externally (TEA) or an organization admin can delete "
					+ "perspective " + name + ": without it, its releases publish at shipped through the TEA profile of "
					+ sourceLabelOf(x));
		}
		return x;
	}

	/** The source a change resolves its object to afterwards, as the refusals word it. */
	public String sourceLabelOf(TeaExposureChange x) {
		return sourceLabel(x.afterSource(), x.afterSourceObject());
	}

	/**
	 * Whether a resolution exposes: {@link TeaPublishing#ENABLED}, then {@link TeaVisibility#PUBLIC}, in
	 * that order; a CONFLICT or no profile is neither. The refusals print the values by name.
	 */
	private static List<Enum<?>> exposureOf(TeaResolvedProfile r) {
		List<Enum<?>> out = new ArrayList<>();
		if (null == r || TeaResolutionStatus.CONFLICT == r.status() || null == r.profile()) return out;
		if (TeaPublishing.ENABLED == r.profile().getPublishing()) out.add(TeaPublishing.ENABLED);
		if (TeaVisibility.PUBLIC == r.profile().getVisibility()) out.add(TeaVisibility.PUBLIC);
		return out;
	}

	/** The exposure values by name, separated by a space, as the refusals word them. */
	private static String exposureNames(List<Enum<?>> exposure) {
		return exposure.stream().map(Enum::name).collect(Collectors.joining(" "));
	}

	/**
	 * An archived component or product takes no membership change that gains publishing ENABLED or
	 * visibility PUBLIC, whoever makes it (T-3); one that leaves it as exposed as before passes.
	 */
	private void refuseArchivedMembership(ComponentData cd, Collection<UUID> next, TeaResolvedProfile before,
			TeaResolvedProfile after) throws RelizaException {
		if (!archived(cd)) return;
		List<Enum<?>> b = exposureOf(before);
		List<Enum<?>> a = exposureOf(after);
		if (b.containsAll(a)) return;
		List<TeaPerspectiveRef> refs = ossPerspectiveService.teaPerspectiveRefs(cd.getOrg(), next);
		String names = refs.isEmpty() ? "none"
				: refs.stream().map(TeaPerspectiveRef::name).collect(Collectors.joining(", "));
		throw new RelizaException("Component " + cd.getName() + " is archived: with perspectives " + names
				+ " it would resolve to the " + exposureNames(a) + " TEA profile of " + sourceLabel(after)
				+ "; an archived component cannot widen its TEA exposure");
	}

	private TeaExposureChange assess(UUID org, TeaProfileScope scope, UUID object, PreparedSave ps) {
		TeaProfileData d = ps.row();
		if (TeaProfileScope.COMPONENT == scope) {
			ComponentData cd = ps.cd();
			TeaResolvedProfile before = teaProfileResolver.resolveForComponent(cd);
			TeaResolvedProfile after = teaProfileResolver.resolveForComponentWithRow(cd, d);
			ComponentStep step = componentStep(cd, before, after,
					u -> teaProfileResolver.resolveForComponentWithRow(cd, d, u));
			TeaPublicPath path = TeaPublicPath.NONE;
			boolean starts = false;
			if (TeaComponentProfileMode.OVERRIDE == d.getMode()) {
				if (TeaVisibility.PUBLIC == d.getVisibility()) path = TeaPublicPath.ROW_PUBLIC;
			} else {
				if (step.gated()) path = TeaPublicPath.FOLLOW_RESOLVES_PUBLIC;
				// the FOLLOW case of 3.3 (task FDAW-36): an OVERRIDE save is the save rule's
				starts = startsFor(cd, before, after);
			}
			return change(org, scope, object, step.before(), step.after(), path, step.afterResolution(), List.of(),
					starts, List.of());
		}
		TeaEffectiveVisibility b = visibilityOf(teaProfileResolver.effectiveOfScope(org, scope, object));
		TeaEffectiveVisibility a = TeaAuthorizationService.servesAnyone(d) ? TeaEffectiveVisibility.PUBLIC
				: TeaEffectiveVisibility.PRIVATE;
		TeaProfileSource source = TeaProfileScope.PERSPECTIVE == scope ? TeaProfileSource.PERSPECTIVE
				: TeaProfileSource.ORGANIZATION;
		// the row rule: a saved row whose visibility is PUBLIC needs an organization admin, whatever its publishing
		TeaPublicPath path = TeaVisibility.PUBLIC == d.getVisibility() ? TeaPublicPath.ROW_PUBLIC : TeaPublicPath.NONE;
		PublishedCounts counts = countPublishedReleasesResolvingTo(org, scope, object);
		return new TeaExposureChange(b, a, path, source, TeaProfileScope.PERSPECTIVE == scope ? object : null,
				counts.releases(), List.of(), false, List.of(), counts.versions());
	}

	private TeaExposureChange change(UUID org, TeaProfileScope scope, UUID object, TeaEffectiveVisibility before,
			TeaEffectiveVisibility after, TeaPublicPath path, TeaResolvedProfile afterResolution,
			List<TeaWidenedComponent> widened, boolean autoPublishStarts,
			List<TeaWidenedComponent> autoPublishStartsFor) {
		boolean conflict = TeaResolutionStatus.CONFLICT == afterResolution.status();
		PublishedCounts counts = countPublishedReleasesResolvingTo(org, scope, object);
		return new TeaExposureChange(before, after, path, conflict ? null : afterResolution.source(),
				conflict ? null : afterResolution.sourceObject(), counts.releases(),
				widened, autoPublishStarts, autoPublishStartsFor, counts.versions());
	}

	static TeaEffectiveVisibility visibilityOf(TeaResolvedProfile r) {
		if (null == r || TeaResolutionStatus.CONFLICT == r.status() || null == r.profile()) {
			return TeaEffectiveVisibility.UNRESOLVED;
		}
		return TeaAuthorizationService.servesAnyone(r) ? TeaEffectiveVisibility.PUBLIC : TeaEffectiveVisibility.PRIVATE;
	}

	/** The validation of a save, the archived rules included, and the prospective row. */
	private PreparedSave prepareSave(UUID org, TeaProfileScope scope, UUID object, TeaProfileInputDto incoming)
			throws RelizaException {
		if (null == org) throw new RelizaException("org is required");
		if (null == scope) throw new RelizaException("scope is required");
		if (null == incoming) throw new RelizaException("profile is required");
		OrganizationData od = getOrganizationService.getOrganizationData(org)
				.orElseThrow(() -> new RelizaException("Organization not found: " + org));

		TeaProfileData d = new TeaProfileData();
		d.setOrg(org);
		d.setScope(scope);
		ComponentData cd = ScopedSettingsValidation.validateScope(org, settingsScope(scope), object,
				settingsMode(incoming.getMode()), incoming.getFollowedPerspective(), WHAT, ossPerspectiveService,
				getComponentService);
		d.setObject(object);
		boolean follows = TeaProfileScope.COMPONENT == scope
				&& TeaComponentProfileMode.FOLLOW_PERSPECTIVE == incoming.getMode();
		if (TeaProfileScope.COMPONENT == scope) d.setMode(incoming.getMode());
		if (follows) {
			d.setFollowedPerspective(incoming.getFollowedPerspective());
			if (null != incoming.getProfiles() && !incoming.getProfiles().isEmpty()) {
				throw new RelizaException("profiles must be empty when mode is FOLLOW_PERSPECTIVE");
			}
		} else {
			copyProfileFields(incoming, d);
			d.setProfiles(editionProfileNames(d.getProfiles(), LicensingConstants.isOssEdition()));
			validateProfileFields(d);
		}
		if (null != cd) refuseArchivedSave(cd, d);
		if (follows) {
			refuseFollowedNamesNotResolving(cd, d.getFollowedPerspective());
		} else if (TeaPublishing.ENABLED == d.getPublishing()) {
			refuseNamesNotResolving(org, scope, object, cd, d.getProfiles());
		}
		return new PreparedSave(od, d, cd);
	}

	/**
	 * The resolve check of an ENABLED row (task TEA-27, F-4): every name must resolve at the row's
	 * scope, at COMPONENT scope (an OVERRIDE row) at the component itself with no fallback, because the
	 * settings are the component's own. A DISABLED row is never refused for a recipe it does not
	 * generate; its names are checked the moment it is saved ENABLED.
	 */
	private void refuseNamesNotResolving(UUID org, TeaProfileScope scope, UUID object, ComponentData cd,
			List<String> names) throws RelizaException {
		String where = scopeLabel(scope, object);
		for (String name : names) {
			SbomProfileResolution r = TeaProfileScope.COMPONENT == scope
					? sbomProfileResolver.resolveForComponent(cd, name)
					: sbomProfileResolver.effectiveOfScope(org, settingsScope(scope), object, name);
			if (ScopedResolutionStatus.NOT_FOUND == r.status()) {
				throw new RelizaException("SBOM profile " + name + " does not resolve at " + where
						+ ": define it there or at a higher scope");
			}
			if (ScopedResolutionStatus.CONFLICT == r.status()) {
				throw new RelizaException("SBOM profile " + name + " resolves to a conflict between perspectives "
						+ perspectiveNames(r.conflictingPerspectives()) + " at " + where
						+ ": define it on the component or follow one perspective for it");
			}
		}
	}

	/**
	 * The save rule of a FOLLOW row (task TEA-27, F-1): when the followed perspective's row exists and
	 * is ENABLED, every name of it must resolve at the component with the followed perspective
	 * preferred, which is how the publish resolves it. An absent or DISABLED followed row leaves
	 * nothing to check; the publish-time refusal and the preview hold whatever changes later.
	 */
	private void refuseFollowedNamesNotResolving(ComponentData cd, UUID followed) throws RelizaException {
		Optional<TeaProfileData> row = getProfile(cd.getOrg(), TeaProfileScope.PERSPECTIVE, followed);
		if (row.isEmpty() || TeaPublishing.ENABLED != row.get().getPublishing() || null == row.get().getProfiles()) {
			return;
		}
		for (String name : row.get().getProfiles()) {
			SbomProfileResolution r = sbomProfileResolver.resolveForComponent(cd, name, null, followed);
			String named = "SBOM profile " + name + ", named by the TEA publishing settings of perspective "
					+ perspectiveName(followed) + " that component " + cd.getName() + " would follow, ";
			if (ScopedResolutionStatus.NOT_FOUND == r.status()) {
				throw new RelizaException(named + "does not resolve for the component");
			}
			if (ScopedResolutionStatus.CONFLICT == r.status()) {
				throw new RelizaException(named + "resolves to a conflict between perspectives "
						+ perspectiveNames(r.conflictingPerspectives())
						+ " for the component; define it on the component or follow one perspective for it");
			}
		}
	}

	private static String perspectiveNames(List<TeaPerspectiveRef> refs) {
		return refs.stream().map(TeaPerspectiveRef::name).collect(Collectors.joining(", "));
	}

	/** How a refusal names a scope: "the organization", "perspective Alpha", "component widget". */
	private String scopeLabel(TeaProfileScope scope, UUID object) {
		return switch (scope) {
			case ORGANIZATION -> "the organization";
			case PERSPECTIVE -> "perspective " + perspectiveName(object);
			case COMPONENT -> "component " + (null == object ? "null"
					: getComponentService.getComponentData(object).map(ComponentData::getName)
							.orElse(object.toString()));
		};
	}

	private static boolean archived(ComponentData cd) {
		return StatusEnum.ARCHIVED == cd.getStatus();
	}

	/** An archived component or product takes only the hide row: OVERRIDE, publishing DISABLED, visibility PRIVATE. */
	private static void refuseArchivedSave(ComponentData cd, TeaProfileData d) throws RelizaException {
		if (!archived(cd)) return;
		if (TeaComponentProfileMode.FOLLOW_PERSPECTIVE == d.getMode()) {
			throw new RelizaException("Component " + cd.getName() + " is archived: it cannot follow a perspective; save an "
					+ "OVERRIDE with publishing DISABLED and visibility PRIVATE to hide what it published, or remove its "
					+ "TEA profile");
		}
		List<String> widening = new ArrayList<>();
		if (TeaPublishing.ENABLED == d.getPublishing()) widening.add("publishing ENABLED");
		if (TeaVisibility.PUBLIC == d.getVisibility()) widening.add("visibility PUBLIC");
		if (!widening.isEmpty()) {
			throw new RelizaException("Component " + cd.getName() + " is archived: its TEA profile can only hide it "
					+ "(publishing DISABLED, visibility PRIVATE); " + String.join(" and ", widening)
					+ (widening.size() > 1 ? " are" : " is") + " refused");
		}
	}

	/** Removing an archived component's row must not let it resolve to an ENABLED or PUBLIC profile, for anyone. */
	private void refuseArchivedRemoval(ComponentData cd) throws RelizaException {
		if (!archived(cd)) return;
		TeaResolvedProfile parent = teaProfileResolver.resolveForComponentWithRow(cd, null);
		List<Enum<?>> exposing = exposureOf(parent);
		if (!exposing.isEmpty()) {
			throw new RelizaException("Component " + cd.getName() + " is archived: without its TEA profile it would "
					+ "resolve to the " + exposureNames(exposing) + " profile of " + sourceLabel(parent)
					+ "; set publishing DISABLED and visibility PRIVATE on it instead");
		}
	}

	private String refusalOf(TeaExposureChange x, TeaProfileScope scope, UUID object, ComponentData cd,
			TeaProfileData d) {
		String source = sourceLabel(x.afterSource(), x.afterSourceObject());
		return switch (x.path()) {
			case FOLLOW_RESOLVES_PUBLIC -> "Only an organization admin can make component " + cd.getName()
					+ " follow perspective " + perspectiveName(d.getFollowedPerspective())
					+ ": it resolves to the PUBLIC TEA profile of " + source;
			case REMOVAL_RESOLVES_PUBLIC -> x.widened().isEmpty()
					? "Only an organization admin can remove the TEA profile of "
							+ (TeaProfileScope.COMPONENT == scope ? "component " + cd.getName()
									: "perspective " + perspectiveName(object))
							+ ": without it, it resolves to the PUBLIC TEA profile of " + source
					: "Only an organization admin can remove the TEA profile of perspective " + perspectiveName(object)
							+ ": without it, " + x.widened().size() + " component(s) resolve to a PUBLIC TEA profile, "
							+ "for instance component " + x.widened().get(0).name() + " to the PUBLIC TEA profile of "
							+ sourceLabel(x.widened().get(0).afterSource(), x.widened().get(0).afterSourceObject());
			default -> "Only an organization admin can save a PUBLIC TEA profile; an admin can make it PRIVATE first";
		};
	}

	/** The removal refusal of a start (task FDAW-36, 3.3a): the first member that starts, else the object's releases. */
	private String removalStartRefusal(TeaExposureChange x, TeaProfileScope scope, UUID object) {
		String who;
		String source;
		if (x.autoPublishStartsFor().isEmpty()) {
			who = "its releases";
			source = sourceLabelOf(x);
		} else {
			TeaWidenedComponent first = x.autoPublishStartsFor().get(0);
			who = first.name();
			source = sourceLabel(first.afterSource(), first.afterSourceObject());
		}
		return "Removing the TEA profile of " + scopeLabel(scope, object) + " needs the Publish Externally (TEA) "
				+ "permission or an organization admin: without it, " + who + " publish at shipped through the TEA "
				+ "profile of " + source;
	}

	private String sourceLabel(TeaResolvedProfile r) {
		return sourceLabel(r.source(), r.sourceObject());
	}

	private String sourceLabel(TeaProfileSource source, UUID sourceObject) {
		if (null == source) return "conflicting perspectives";
		return switch (source) {
			case COMPONENT -> "component " + getComponentService.getComponentData(sourceObject)
					.map(ComponentData::getName).orElse(String.valueOf(sourceObject));
			case FOLLOWED_PERSPECTIVE, PERSPECTIVE -> "perspective " + perspectiveName(sourceObject);
			case ORGANIZATION -> "the organization";
			case DEFAULT -> "the built-in defaults";
		};
	}

	private String perspectiveName(UUID perspective) {
		if (null == perspective) return "null";
		return ossPerspectiveService.teaPerspectiveRef(perspective).map(TeaPerspectiveRef::name)
				.orElse(perspective.toString());
	}

	private ComponentData componentOf(UUID org, UUID object) throws RelizaException {
		return ScopedSettingsValidation.componentOf(org, object, WHAT, getComponentService);
	}

	private static void copyProfileFields(TeaProfileInputDto in, TeaProfileData d) {
		d.setPublishing(in.getPublishing());
		d.setVisibility(in.getVisibility());
		d.setRawArtifacts(in.getRawArtifacts());
		d.setProductComponents(in.getProductComponents());
		d.setMinimumLifecycle(in.getMinimumLifecycle());
		d.setTei(in.getTei());
		d.setTeiDomain(in.getTeiDomain());
		d.setProfiles(in.getProfiles());
		// optional: an input without it stores DISABLED; the stamp is the server's and never copied
		d.setAutoPublish(in.getAutoPublish());
	}

	/** The profile fields every OVERRIDE, PERSPECTIVE or ORGANIZATION save must carry; teiDomain is checked with tei. */
	static final Map<String, Function<TeaProfileData, Object>> REQUIRED_FIELDS = requiredFields();

	private static Map<String, Function<TeaProfileData, Object>> requiredFields() {
		Map<String, Function<TeaProfileData, Object>> m = new LinkedHashMap<>();
		m.put("publishing", TeaProfileData::getPublishing);
		m.put("visibility", TeaProfileData::getVisibility);
		m.put("rawArtifacts", TeaProfileData::getRawArtifacts);
		m.put("productComponents", TeaProfileData::getProductComponents);
		m.put("minimumLifecycle", TeaProfileData::getMinimumLifecycle);
		m.put("tei", TeaProfileData::getTei);
		m.put("profiles", TeaProfileData::getProfiles);
		return m;
	}

	private static void validateProfileFields(TeaProfileData d) throws RelizaException {
		for (Map.Entry<String, Function<TeaProfileData, Object>> f : REQUIRED_FIELDS.entrySet()) {
			if (null == f.getValue().apply(d)) throw new RelizaException(f.getKey() + " is required");
		}
		validateProfileNames(d.getProfiles(), LicensingConstants.isOssEdition());
		ReleaseLifecycle ml = d.getMinimumLifecycle();
		if (!ACCEPTED_MINIMUM_LIFECYCLES.contains(ml)) {
			if (ReleaseLifecycle.maturity(ml) < ReleaseLifecycle.maturity(ReleaseLifecycle.ASSEMBLED)) {
				throw new RelizaException("minimumLifecycle " + ml + " is too low: use ASSEMBLED, READY_TO_SHIP or "
						+ "GENERAL_AVAILABILITY");
			}
			throw new RelizaException("minimumLifecycle " + ml + " ranks with GENERAL_AVAILABILITY as a threshold: "
					+ "use GENERAL_AVAILABILITY");
		}
		if (TeaTei.UUID == d.getTei()) {
			validateTeiDomain(d.getTeiDomain());
		} else {
			d.setTeiDomain(null);
		}
	}

	/**
	 * ReARM CE publishes the {@code default} SBOM profile only: whatever names a save sends are replaced
	 * by it, so a CE caller never has to know the name. ReARM Pro keeps the names as sent.
	 */
	static List<String> editionProfileNames(List<String> names, boolean ossEdition) {
		return ossEdition ? List.of(SbomProfileData.DEFAULT_NAME) : names;
	}

	/**
	 * The names a non-FOLLOW row publishes (task TEA-27): non-empty, every name a valid SBOM profile
	 * name, no duplicate; exactly one on ReARM CE, at most {@link #MAX_PROFILE_NAMES} on ReARM Pro. The
	 * edition comes from the oss seam ({@code LicensingConstants.isOssEdition()}) at the one call site,
	 * so this rule never branches on an edition flag of its own and both branches are unit-testable.
	 */
	static void validateProfileNames(List<String> names, boolean ossEdition) throws RelizaException {
		if (null == names || names.isEmpty()) {
			throw new RelizaException("profiles must name at least one SBOM profile");
		}
		Set<String> seen = new HashSet<>();
		for (String name : names) {
			SbomProfileService.validateName(name);
			if (!seen.add(name)) throw new RelizaException("profiles names SBOM profile " + name + " twice");
		}
		if (ossEdition && names.size() != 1) {
			throw new RelizaException("ReARM CE publishes one SBOM profile per TEA publishing settings; several profiles "
					+ "are a ReARM Pro feature");
		}
		if (names.size() > MAX_PROFILE_NAMES) {
			throw new RelizaException("TEA publishing settings name at most " + MAX_PROFILE_NAMES + " SBOM profiles");
		}
	}

	/**
	 * The TEI authority: the sid PURL domain form, plus TEA discovery's own rules (lowercase, at
	 * least one dot), since the domain is resolved through DNS.
	 */
	static void validateTeiDomain(String teiDomain) throws RelizaException {
		if (StringUtils.isEmpty(teiDomain)) throw new RelizaException("teiDomain is required when tei is UUID");
		if (!teiDomain.chars().allMatch(c -> c < 0x80)) {
			throw new RelizaException("teiDomain must be ASCII (use punycode for IDN domains)");
		}
		if (!teiDomain.equals(teiDomain.toLowerCase(Locale.ROOT))) {
			throw new RelizaException("teiDomain must be lowercase");
		}
		if (!teiDomain.contains(".")) throw new RelizaException("teiDomain must be a domain name with at least one dot");
		SidPurlUtils.ValidationResult vr = SidPurlUtils.validateAuthoritySegments(List.of(teiDomain));
		if (!vr.valid()) {
			throw new RelizaException("teiDomain is not a valid domain: " + vr.error());
		}
	}

	private static final String ORG_ROW_NOT_DELETABLE =
			"The organization TEA profile cannot be deleted; reset it to the defaults instead";

	/**
	 * Remove a PERSPECTIVE or COMPONENT row; the organization row is reset, never deleted. An
	 * archived component's row stays while its parent would expose it, and a removal that makes
	 * the object resolve PUBLIC needs {@link TeaCaller#ORG_ADMIN}.
	 */
	@Transactional
	public boolean deleteProfile(UUID org, TeaProfileScope scope, UUID object, TeaCaller caller, WhoUpdated wu)
			throws RelizaException {
		if (TeaProfileScope.ORGANIZATION == scope) throw new RelizaException(ORG_ROW_NOT_DELETABLE);
		Optional<TeaProfile> existing = findEntity(org, scope, object);
		if (existing.isEmpty()) return false;
		ComponentData cd = TeaProfileScope.COMPONENT == scope ? componentOf(org, object) : null;
		if (null != cd) {
			// decide under the component's row lock, from the component and its own row as committed (3.2a);
			// a row another writer removed while this one waited is not removed again
			cd = componentService.getComponentDataWriteLocked(cd.getUuid());
			existing = refreshedOwnRow(cd);
			if (existing.isEmpty()) return false;
			refuseArchivedRemoval(cd);
		}
		TeaExposureChange x = assessRemoval(org, scope, object, cd);
		if (TeaPublicPath.NONE != x.path() && TeaCaller.ORG_ADMIN != caller) {
			throw new RelizaException(refusalOf(x, scope, object, cd, null));
		}
		if (x.startsAutoPublish() && refusesStart(caller)) {
			throw new RelizaException(removalStartRefusal(x, scope, object));
		}
		auditService.createAndSaveAuditRecord(TableName.TEA_PROFILE, existing.get());
		repository.delete(existing.get());
		return true;
	}

	/**
	 * Remove every row whose object is {@code object}, whatever its scope: called in the same
	 * transaction as the deletion of the object (a perspective), since there is no FOREIGN KEY.
	 */
	@Transactional
	public void deleteProfilesOfObject(UUID org, UUID object, WhoUpdated wu) {
		if (null == org || null == object) return;
		for (TeaProfile p : repository.listByObject(org, object)) {
			auditService.createAndSaveAuditRecord(TableName.TEA_PROFILE, p);
			repository.delete(p);
		}
	}

	/**
	 * How many published releases resolve to the profile of this scope, and the sum of their collection
	 * versions (task FDAW-38); the confirmation before a profile goes PUBLIC states both. The publication
	 * engine (task TEA-5) answers it.
	 */
	public PublishedCounts countPublishedReleasesResolvingTo(UUID org, TeaProfileScope scope, UUID object) {
		return null == teaPublicationService ? PublishedCounts.NONE
				: teaPublicationService.countPublishedResolvingTo(org, scope, object);
	}

	/**
	 * The organization's discovery (TPF-142, architecture D15): the one source of every TEA URL the
	 * instance advertises (TeaPublicationService.apiBaseOf reads apiBase from here). A NONE
	 * organization advertises nothing; a DOMAIN organization whose host left the allow-list, or that
	 * has no TEA id yet, advertises nothing either, since neither is served.
	 */
	public TeaOrgDiscovery orgDiscovery(UUID org) throws RelizaException {
		OrganizationData od = getOrganizationService.getOrganizationData(org)
				.orElseThrow(() -> new RelizaException("Organization not found: " + org));
		UUID teaUuid = od.getTeaUuid();
		TeaServing serving = od.effectiveTeaServing();
		TeaWellKnownHosting hosting = od.effectiveTeaWellKnownHosting();
		String assignedHost = null == teaHostAssignmentService ? null : teaHostAssignmentService.hostOfOrg(org).orElse(null);
		String baseuri = StringUtils.stripEnd(null == relizaConfigProps ? "" : relizaConfigProps.getBaseuri(), "/");
		String apiBase = null;
		String wellKnownUrl = null;
		if (null != teaUuid && TeaServing.LEGACY_UUID == serving) {
			apiBase = baseuri + "/tea/" + teaUuid;
		} else if (null != teaUuid && TeaServing.DOMAIN == serving && null != assignedHost) {
			String origin = schemeOf(assignedHost, baseuri) + "://" + assignedHost;
			apiBase = origin + "/tea";
			if (TeaWellKnownHosting.DOMAIN == hosting) wellKnownUrl = origin + "/.well-known/tea";
		}
		String document = null == apiBase ? null : Utils.OM.writeValueAsString(new WellKnownTea(1,
				List.of(new WellKnownEndpoint(apiBase, List.of(TEA_API_VERSION), 1))));
		return new TeaOrgDiscovery(org, teaUuid, apiBase, document, assignedHost, serving, hosting, wellKnownUrl);
	}

	/**
	 * https for every custom host (TPF-143 serves them on TLS only); the baseuri's own scheme when the
	 * assigned host is the instance host, so a plain-http install assigning its own host advertises
	 * what it serves.
	 */
	private String schemeOf(String assignedHost, String baseuri) {
		if (null != teaHostAssignmentService && teaHostAssignmentService.isBaseuriHost(assignedHost)) {
			try {
				String scheme = URI.create(baseuri).getScheme();
				if (null != scheme) return scheme;
			} catch (IllegalArgumentException e) {
				log.error("relizaprops.baseuri is not a URI; https assumed for the TEA base of the instance host", e);
			}
		}
		return "https";
	}
}
