/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.Utils;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * The record of a {@link ReleaseReference} (TPF-306, design 3.3).
 *
 * <p>{@code org}, {@code type}, {@code sourceRelease}, {@code sourceBranch}, {@code minLifecycle},
 * {@code targetRelease}, {@code targetRange}, {@code note} and {@code createdBy} are write-once. Exactly one of
 * {@code sourceRelease} and {@code sourceBranch} is set (TPF-352, design 3.2); a branch link carries its
 * {@code minLifecycle}, a release link none. {@code sourceComponent}, and {@code targetComponent} of a pin, are
 * copies of where the releases live: the duplicate-component repair re-points them in place when it moves a release
 * (design 3.9). {@code targetComponent} of a range never changes. Archive sets {@code status}, {@code archivedBy} and
 * {@code archivedDate}.
 */
@Data
@EqualsAndHashCode(callSuper = false)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReleaseReferenceData extends RelizaDataParent implements RelizaObject {

	/** The row's primary key; not stored in {@code record_data}. */
	@JsonIgnore private UUID uuid;
	/** The organization of the source release, its component and the target component. */
	@JsonProperty private UUID org;
	@JsonProperty private ReleaseReferenceType type;
	@JsonProperty private ReleaseReferenceStatus status;
	/** The source of a release link; null on a branch link. */
	@JsonProperty private UUID sourceRelease;
	/** The source of a branch link (TPF-352): a branch or feature set; null on a release link. */
	@JsonProperty private UUID sourceBranch;
	/** The threshold of a branch link: it stands for the newest release of its branch that reached it. */
	@JsonProperty private ReleaseReferenceMinLifecycle minLifecycle;
	/**
	 * The component of the source release, copied at create and re-pointed by the duplicate-component repair; of a
	 * branch link the branch's component, which never changes.
	 */
	@JsonProperty private UUID sourceComponent;
	/** Always set: the component of the pinned release, or the component the range was written for. */
	@JsonProperty private UUID targetComponent;
	/** A pin; null for a range. */
	@JsonProperty private UUID targetRelease;
	/** A range, as written; null for a pin. */
	@JsonProperty private String targetRange;
	@JsonProperty private String note;
	/** The user who created the link. */
	@JsonProperty private UUID createdBy;
	@JsonProperty private UUID archivedBy;
	/** Set by archive, in UTC. */
	@JsonProperty private ZonedDateTime archivedDate;

	public boolean isActive() {
		return ReleaseReferenceStatus.ACTIVE == status;
	}

	/** A branch link names its branch; every other row is a release link. */
	public ReleaseReferenceSourceKind sourceKind() {
		return null != sourceBranch ? ReleaseReferenceSourceKind.BRANCH : ReleaseReferenceSourceKind.RELEASE;
	}

	public boolean isRange() {
		return null != targetRange;
	}

	public ReleaseReferenceTargetMode targetMode() {
		return isRange() ? ReleaseReferenceTargetMode.RANGE : ReleaseReferenceTargetMode.PIN;
	}

	public static ReleaseReferenceData dataFromRecord(ReleaseReference r) {
		ReleaseReferenceData d = Utils.OM.convertValue(r.getRecordData(), ReleaseReferenceData.class);
		d.setUuid(r.getUuid());
		return d;
	}

	@Override
	public UUID getResourceGroup() {
		return null;
	}
}
