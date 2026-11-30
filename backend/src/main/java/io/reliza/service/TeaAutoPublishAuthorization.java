/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.Utils;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublish;
import io.reliza.model.TeaProfileData.TeaAutoPublishStamp;
import io.reliza.model.TeaProfileData.TeaAutoPublishState;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaProfileResolver.TeaResolutionStatus;
import io.reliza.service.TeaProfileResolver.TeaResolvedProfile;

/**
 * Who confirmed publish at shipped, and whether a row still fires (task FDAW-36, FDAW-25 3.3). A row
 * fires when it is ENABLED and AT_SHIPPED and its {@link TeaAutoPublishStamp} matches {@link #hashOf}
 * of its content and owner now; a stamp carried from the parent row also needs that row to be the
 * row's parent resolution now, to fire, and to be narrowed by the row. Everything else is stale with
 * one of the {@link TeaAutoPublishStale} words. {@link #blockOf} is the one predicate for "this release
 * publishes at shipped": the trigger pass asks it before it queues the act, the act again under the
 * release's lease.
 *
 * <p>Static and free of Spring: the parent of a row is read through the {@code parentLookup} a caller
 * passes ({@code r -> resolver.parentOfScope(r.getOrg(), r.getScope(), r.getObject())}). The hash is a
 * content hash, not a signature, as {@code TeaWiringAuthorization}'s: it binds content to an owner so
 * that an edit, a copy to another scope or a resurrected uuid carries no confirmation.
 */
public final class TeaAutoPublishAuthorization {

	/** The version word of the hashed list; a later change of the hashed fields bumps it. */
	public static final String VERSION = "tea-autopublish-1";

	/** COMPONENT carried from PERSPECTIVE carried from ORGANIZATION: the most carried hops a row may sit on. */
	static final int MAX_CARRIED_HOPS = 2;

	/** Why a firing-shaped row does not fire. */
	public enum TeaAutoPublishStale { ABSENT, CHANGED, PARENT_GONE, PARENT_NOT_FIRING, NOT_NARROWER }

	/** Why a release does not publish at shipped, in the order {@link #blockOf} checks. */
	public enum TeaAutoPublishBlockReason { BELOW_SHIPPED, ARCHIVED, INELIGIBLE, CONFLICT, DEFAULT,
			PUBLISHING_DISABLED, AUTO_PUBLISH_DISABLED, STALE }

	/** A block: {@code stale} is set exactly when the reason is STALE. */
	public record TeaAutoPublishBlock(TeaAutoPublishBlockReason reason, TeaAutoPublishStale stale) {

		public TeaAutoPublishBlock {
			Objects.requireNonNull(reason, "reason");
			if ((TeaAutoPublishBlockReason.STALE == reason) != (null != stale)) {
				throw new IllegalArgumentException("stale is set exactly when the reason is STALE");
			}
		}

		static TeaAutoPublishBlock of(TeaAutoPublishBlockReason reason) {
			return new TeaAutoPublishBlock(reason, null);
		}

		/** The word a log line names: the stale word for STALE, else the reason. */
		public String word() {
			return null != stale ? stale.name() : reason.name();
		}
	}

	private TeaAutoPublishAuthorization() {}

	/**
	 * The content hash of the row: its owner (org, scope, object) and every field that decides what
	 * publish at shipped publishes, in a fixed order, the profile names last in the row's order. Equal
	 * content gives an equal hash on every call; an absent autoPublish hashes as DISABLED.
	 */
	public static String hashOf(TeaProfileData row) {
		List<String> parts = new ArrayList<>(List.of(VERSION, "PROFILE", str(row.getOrg()), row.getScope().name(),
				str(row.getObject()), str(row.getMode()), str(row.getFollowedPerspective()), str(row.getPublishing()),
				row.getAutoPublish().name(), str(row.getVisibility()), str(row.getRawArtifacts()),
				str(row.getProductComponents()), str(row.getMinimumLifecycle()), str(row.getTei()),
				str(row.getTeiDomain())));
		if (null != row.getProfiles()) row.getProfiles().forEach(n -> parts.add(str(n)));
		return Utils.bytesToHexSha256(Utils.OM.writeValueAsString(parts).getBytes(StandardCharsets.UTF_8));
	}

	/** ENABLED and AT_SHIPPED: the row claims publish at shipped, whether or not its stamp holds. */
	public static boolean firingShaped(TeaProfileData row) {
		return null != row && TeaPublishing.ENABLED == row.getPublishing()
				&& TeaAutoPublish.AT_SHIPPED == row.getAutoPublish();
	}

	/** The stamp is present, names a grant and hashes the row as it is now. */
	public static boolean matches(TeaAutoPublishStamp stamp, TeaProfileData row) {
		return null != stamp && null != stamp.basis() && null != stamp.hash() && null != row
				&& stamp.hash().equals(hashOf(row));
	}

	/**
	 * The child publishes to no more readers, bytes, releases, component publications or documents
	 * than the parent: both firing-shaped, equal TEI fields, and each other field equal or narrower
	 * (PRIVATE under PUBLIC; rawArtifacts lower on NONE &lt; NON_BOM &lt; ALL; a minimum lifecycle
	 * of higher maturity; PRODUCT_ONLY under PUBLISH_WITH_PRODUCT; names a subset, order free).
	 */
	public static boolean narrows(TeaProfileData child, TeaProfileData parent) {
		if (!firingShaped(child) || !firingShaped(parent)) return false;
		if (child.getTei() != parent.getTei() || !Objects.equals(child.getTeiDomain(), parent.getTeiDomain())) {
			return false;
		}
		boolean visibility = child.getVisibility() == parent.getVisibility()
				|| (TeaVisibility.PRIVATE == child.getVisibility() && TeaVisibility.PUBLIC == parent.getVisibility());
		boolean raw = child.getRawArtifacts() == parent.getRawArtifacts()
				|| (null != child.getRawArtifacts() && null != parent.getRawArtifacts()
						&& rawRank(child.getRawArtifacts()) < rawRank(parent.getRawArtifacts()));
		boolean lifecycle = child.getMinimumLifecycle() == parent.getMinimumLifecycle()
				|| (null != child.getMinimumLifecycle() && null != parent.getMinimumLifecycle()
						&& ReleaseLifecycle.maturity(child.getMinimumLifecycle())
								> ReleaseLifecycle.maturity(parent.getMinimumLifecycle()));
		boolean products = child.getProductComponents() == parent.getProductComponents()
				|| (TeaProductComponents.PRODUCT_ONLY == child.getProductComponents()
						&& TeaProductComponents.PUBLISH_WITH_PRODUCT == parent.getProductComponents());
		boolean names = Objects.equals(child.getProfiles(), parent.getProfiles())
				|| (null != child.getProfiles() && null != parent.getProfiles()
						&& new HashSet<>(parent.getProfiles()).containsAll(child.getProfiles()));
		return visibility && raw && lifecycle && products && names;
	}

	private static int rawRank(TeaRawArtifacts r) {
		return switch (r) {
			case NONE -> 0;
			case NON_BOM -> 1;
			case ALL -> 2;
		};
	}

	/**
	 * Why the row's stamp does not hold, empty when it does: ABSENT (no stamp), CHANGED (the hash is
	 * not the row's now), and for a carried stamp PARENT_GONE (the parent resolution is not the stored
	 * row it was carried from), PARENT_NOT_FIRING (that row does not fire) or NOT_NARROWER (the row no
	 * longer narrows it). Follows at most {@link #MAX_CARRIED_HOPS} carried hops.
	 */
	public static Optional<TeaAutoPublishStale> staleReason(TeaProfileData row,
			Function<TeaProfileData, TeaResolvedProfile> parentLookup) {
		return staleReason(row, parentLookup, MAX_CARRIED_HOPS);
	}

	private static Optional<TeaAutoPublishStale> staleReason(TeaProfileData row,
			Function<TeaProfileData, TeaResolvedProfile> parentLookup, int hopsLeft) {
		TeaAutoPublishStamp stamp = row.getAutoPublishStamp();
		if (null == stamp) return Optional.of(TeaAutoPublishStale.ABSENT);
		if (!matches(stamp, row)) return Optional.of(TeaAutoPublishStale.CHANGED);
		if (null == stamp.carriedFrom()) return Optional.empty();
		if (hopsLeft <= 0) return Optional.of(TeaAutoPublishStale.PARENT_GONE);
		TeaResolvedProfile parent = parentLookup.apply(row);
		if (null == parent || TeaResolutionStatus.CONFLICT == parent.status() || null == parent.profile()
				|| !stamp.carriedFrom().equals(parent.profile().getUuid())) {
			return Optional.of(TeaAutoPublishStale.PARENT_GONE);
		}
		TeaProfileData p = parent.profile();
		if (!firingShaped(p) || staleReason(p, parentLookup, hopsLeft - 1).isPresent()) {
			return Optional.of(TeaAutoPublishStale.PARENT_NOT_FIRING);
		}
		if (!narrows(row, p)) return Optional.of(TeaAutoPublishStale.NOT_NARROWER);
		return Optional.empty();
	}

	/** The stamp holds: {@link #staleReason} is empty. */
	public static boolean valid(TeaProfileData row, Function<TeaProfileData, TeaResolvedProfile> parentLookup) {
		return staleReason(row, parentLookup).isEmpty();
	}

	/** ENABLED, AT_SHIPPED and a stamp that holds. */
	public static boolean fires(TeaProfileData row, Function<TeaProfileData, TeaResolvedProfile> parentLookup) {
		return firingShaped(row) && valid(row, parentLookup);
	}

	/** A board's own document component never publishes at shipped. */
	public static boolean eligible(ComponentData cd) {
		return ComponentKind.BOARD_DOCUMENT != cd.getKind();
	}

	/** OFF when not firing-shaped, ARMED when the row fires, NEEDS_CONFIRMATION when firing-shaped and stale. */
	public static TeaAutoPublishState stateOf(TeaProfileData row,
			Function<TeaProfileData, TeaResolvedProfile> parentLookup) {
		if (!firingShaped(row)) return TeaAutoPublishState.OFF;
		return valid(row, parentLookup) ? TeaAutoPublishState.ARMED : TeaAutoPublishState.NEEDS_CONFIRMATION;
	}

	/**
	 * The profile half of {@link #blockOf}, first match wins: a null resolution, a CONFLICT or a null
	 * profile is CONFLICT; the built-in defaults DEFAULT; then PUBLISHING_DISABLED,
	 * AUTO_PUBLISH_DISABLED and STALE with its word. Empty: the resolved row fires. A
	 * FOLLOWED_PERSPECTIVE resolution is judged as the perspective row it carries.
	 */
	public static Optional<TeaAutoPublishBlock> profileBlockOf(TeaResolvedProfile resolved,
			Function<TeaProfileData, TeaResolvedProfile> parentLookup) {
		if (null == resolved || TeaResolutionStatus.CONFLICT == resolved.status() || null == resolved.profile()) {
			return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.CONFLICT));
		}
		if (TeaProfileSource.DEFAULT == resolved.source()) {
			return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.DEFAULT));
		}
		TeaProfileData row = resolved.profile();
		if (TeaPublishing.ENABLED != row.getPublishing()) {
			return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.PUBLISHING_DISABLED));
		}
		if (TeaAutoPublish.AT_SHIPPED != row.getAutoPublish()) {
			return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.AUTO_PUBLISH_DISABLED));
		}
		return staleReason(row, parentLookup)
				.map(s -> new TeaAutoPublishBlock(TeaAutoPublishBlockReason.STALE, s));
	}

	/**
	 * Whether the release publishes at shipped under {@code resolved}, first match wins: a lifecycle
	 * below GENERAL_AVAILABILITY is BELOW_SHIPPED; an archived release or component ARCHIVED; an
	 * ineligible component INELIGIBLE; then {@link #profileBlockOf}. Empty: it publishes.
	 */
	public static Optional<TeaAutoPublishBlock> blockOf(ReleaseData rd, ComponentData cd, TeaResolvedProfile resolved,
			Function<TeaProfileData, TeaResolvedProfile> parentLookup) {
		Optional<TeaAutoPublishBlock> release = releaseBlockOf(rd, cd);
		return release.isPresent() ? release : profileBlockOf(resolved, parentLookup);
	}

	/**
	 * As {@link #blockOf(ReleaseData, ComponentData, TeaResolvedProfile, Function)}, resolving the
	 * component's profile with {@code resolver} only when the release half passes. The one call the
	 * trigger pass and the act's gate make, so the queue-time and the run-time judgement are one code.
	 */
	public static Optional<TeaAutoPublishBlock> blockOf(ReleaseData rd, ComponentData cd, TeaProfileResolver resolver) {
		Optional<TeaAutoPublishBlock> release = releaseBlockOf(rd, cd);
		if (release.isPresent()) return release;
		return profileBlockOf(resolver.resolveForComponent(cd),
				r -> resolver.parentOfScope(r.getOrg(), r.getScope(), r.getObject()));
	}

	private static Optional<TeaAutoPublishBlock> releaseBlockOf(ReleaseData rd, ComponentData cd) {
		if (ReleaseLifecycle.maturity(rd.getLifecycle())
				< ReleaseLifecycle.maturity(ReleaseLifecycle.GENERAL_AVAILABILITY)) {
			return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.BELOW_SHIPPED));
		}
		if (ReleaseStatus.ARCHIVED == rd.getStatus() || StatusEnum.ARCHIVED == cd.getStatus()) {
			return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.ARCHIVED));
		}
		if (!eligible(cd)) return Optional.of(TeaAutoPublishBlock.of(TeaAutoPublishBlockReason.INELIGIBLE));
		return Optional.empty();
	}

	private static String str(Object o) {
		return null == o ? "" : (o instanceof Enum<?> e ? e.name() : o.toString());
	}
}
