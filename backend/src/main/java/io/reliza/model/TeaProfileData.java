/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * The TEA publishing settings of a scope (a TEA profile, task TEA-2; trimmed by task TEA-27): the
 * channel fields and the names of the SBOM profiles it publishes; a recipe lives in an SBOM profile
 * ({@link SbomProfileData}). A lower scope replaces its parent as a whole, never per field;
 * {@code TeaProfileResolver} decides which row a component resolves to.
 *
 * <p>Every setting is an enum or a set of enums, never a boolean: each domain can grow a value
 * without every reader growing a ternary.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class TeaProfileData extends RelizaDataParent implements RelizaObject {

	public enum TeaProfileScope { ORGANIZATION, PERSPECTIVE, COMPONENT }

	/** What a COMPONENT-scope row does: carry its own profile, or follow one perspective's. */
	public enum TeaComponentProfileMode { OVERRIDE, FOLLOW_PERSPECTIVE }

	/** DISABLED at any scope conceals everything resolving there and blocks new publishes. */
	public enum TeaPublishing { ENABLED, DISABLED }

	/** Resolved at request time: switching a profile changes who can read what is already published. */
	public enum TeaVisibility { PRIVATE, PUBLIC }

	/** Which existing release artifacts ride along with a publication (part 4). */
	public enum TeaRawArtifacts { NONE, NON_BOM, ALL }

	/** Read only from the profile a product cascade starts from (part 4). */
	public enum TeaProductComponents { PUBLISH_WITH_PRODUCT, PRODUCT_ONLY }

	/** UUID stamps tei://&lt;teiDomain&gt;/uuid/&lt;TEA release uuid&gt; onto the release identifiers at publish (part 4). */
	public enum TeaTei { DISABLED, UUID }

	/**
	 * Publish at shipped (task FDAW-36): AT_SHIPPED lets the Pro trigger pass publish a release at
	 * GENERAL_AVAILABILITY or later, and re-publish a published one, while the row fires.
	 */
	public enum TeaAutoPublish { DISABLED, AT_SHIPPED }

	/**
	 * What the editor shows of publish at shipped (task FDAW-36): OFF when the row is not ENABLED and
	 * AT_SHIPPED, ARMED when it fires, NEEDS_CONFIRMATION when it is ENABLED and AT_SHIPPED but stale.
	 */
	public enum TeaAutoPublishState { OFF, ARMED, NEEDS_CONFIRMATION }

	/**
	 * Written by the server when a save confirms publish at shipped (task FDAW-36): the content hash
	 * of the row and its owner, who confirmed it, on what grant, when (an ISO-8601 instant), and, for
	 * a stamp carried from the parent row a narrowing child inherits, that row's uuid (null when the
	 * holder saved this row). Never on an input and never served.
	 */
	public record TeaAutoPublishStamp(String hash, UUID by, TeaGrantBasis basis, String at, UUID carriedFrom)
			implements Serializable {}

	@JsonProperty
	private UUID uuid;
	@JsonProperty
	private UUID org;
	@JsonProperty
	private TeaProfileScope scope;
	@JsonProperty
	private UUID object;

	/** COMPONENT scope only; null elsewhere. */
	@JsonProperty
	private TeaComponentProfileMode mode;
	/** FOLLOW_PERSPECTIVE only: the perspective whose row this component follows. */
	@JsonProperty
	private UUID followedPerspective;

	@JsonProperty
	private TeaPublishing publishing;
	@JsonProperty
	private TeaVisibility visibility;
	@JsonProperty
	private TeaRawArtifacts rawArtifacts;
	@JsonProperty
	private TeaProductComponents productComponents;
	@JsonProperty
	private ReleaseLifecycle minimumLifecycle;
	@JsonProperty
	private TeaTei tei;
	@JsonProperty
	private String teiDomain;
	/**
	 * The names of the SBOM profiles this row publishes, in the order given: non-empty on every
	 * OVERRIDE, PERSPECTIVE and ORGANIZATION row, null on a FOLLOW_PERSPECTIVE row.
	 */
	@JsonProperty
	private List<String> profiles;
	/** Read through {@link #getAutoPublish()}: an absent value is DISABLED. */
	@JsonProperty
	private TeaAutoPublish autoPublish;
	/**
	 * Server-written (task FDAW-36): the confirmation publish at shipped fires under; never compared,
	 * never on an input or the wire, never copied from an input.
	 */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@EqualsAndHashCode.Exclude
	@ToString.Exclude
	private TeaAutoPublishStamp autoPublishStamp;

	/** The row's revision, from the entity; not part of the record. */
	@JsonIgnore
	private int revision;

	/** DISABLED when the stored record has no value, so an absent key and DISABLED are the same row. */
	public TeaAutoPublish getAutoPublish() {
		return null == autoPublish ? TeaAutoPublish.DISABLED : autoPublish;
	}

	/** A detached list, order kept, so no caller shares the row's own list. */
	public void setProfiles(List<String> profiles) {
		this.profiles = null == profiles ? null : new ArrayList<>(profiles);
	}

	/**
	 * The profile every organization has before it saves one: the decided defaults, scope
	 * ORGANIZATION, no uuid and no object. AT_SHIPPED with publishing DISABLED and no stamp, so it
	 * never fires (task FDAW-36).
	 */
	public static TeaProfileData builtInDefault(UUID org) {
		TeaProfileData d = new TeaProfileData();
		d.setOrg(org);
		d.setScope(TeaProfileScope.ORGANIZATION);
		d.setPublishing(TeaPublishing.DISABLED);
		d.setVisibility(TeaVisibility.PRIVATE);
		d.setRawArtifacts(TeaRawArtifacts.NONE);
		d.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT);
		d.setMinimumLifecycle(ReleaseLifecycle.ASSEMBLED);
		d.setTei(TeaTei.DISABLED);
		d.setProfiles(List.of(SbomProfileData.DEFAULT_NAME));
		d.setAutoPublish(TeaAutoPublish.AT_SHIPPED);
		return d;
	}

	/** A detached copy, so a reader may normalize the effective value without touching what is stored. */
	public TeaProfileData copy() {
		TeaProfileData c = Utils.OM.convertValue(toRecordData(), TeaProfileData.class);
		c.setRevision(revision);
		return c;
	}

	public Map<String, Object> toRecordData() {
		return Utils.dataToRecord(this);
	}

	public static TeaProfileData dataFromRecord(TeaProfile p) {
		if (p.getSchemaVersion() != 0) {
			throw new IllegalStateException("TEA profile schema version is " + p.getSchemaVersion()
					+ ", which is not currently supported");
		}
		TeaProfileData d = Utils.OM.convertValue(p.getRecordData(), TeaProfileData.class);
		d.setUuid(p.getUuid());
		d.setRevision(p.getRevision());
		d.setCreatedDate(p.getCreatedDate());
		return d;
	}

	@Override
	@JsonIgnore
	public UUID getResourceGroup() {
		return null;
	}
}
