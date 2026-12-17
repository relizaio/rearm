/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.Utils;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Branch is the child of Project and VcsRepository
 * It is created under project, but then vcs repository gets assigned to it
 * @author pavel
 *
 */
@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class BranchData extends RelizaDataParent implements RelizaObject {
	
	@Builder
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ChildComponent {
		@JsonProperty(CommonVariables.STATUS_FIELD)
		private StatusEnum status;
		@JsonProperty(CommonVariables.UUID_FIELD)
		private UUID uuid; // this is project UUID
		@JsonProperty(CommonVariables.BRANCH_FIELD)
		private UUID branch; // this is optional, and if set would be used for the auto-integrate functionality
		@JsonProperty(CommonVariables.RELEASE_FIELD)
		private UUID release; // this is also optional, if present this would essentially pin release to this UUID on auto-integrate rather than exploring latest or some other logic
		@JsonProperty
		private Boolean isFollowVersion;
		/**
		 * Whether auto-integrate puts this entry into new product releases. Null (an entry stored
		 * before the setting existed, or never set) reads as ENABLED; see
		 * {@link #effectiveAutoIntegrateInclusion()}. Not written when null, so a record changes
		 * only where somebody set the value.
		 */
		@JsonProperty
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private AutoIntegrateInclusion autoIntegrateInclusion;

		/**
		 * The single place of the null rule: an entry without the setting is included.
		 * Deliberately not named like a bean getter, so Jackson writes no second property.
		 */
		public AutoIntegrateInclusion effectiveAutoIntegrateInclusion () {
			return null == autoIntegrateInclusion ? AutoIntegrateInclusion.ENABLED : autoIntegrateInclusion;
		}
	}
	
	/**
	 * Pattern-based dependency matching for auto-integrate.
	 * Allows regex patterns to automatically include matching components.
	 */
	@Builder
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class DependencyPattern {
		@JsonProperty(CommonVariables.UUID_FIELD)
		private UUID uuid;
		
		@JsonProperty
		private String pattern;  // include regex pattern, e.g., "^reliza-.*"
		
		@JsonProperty
		private String targetBranchName;  // specific branch name like "main"
		
		@JsonProperty
		private StatusEnum defaultStatus;
		
		@JsonProperty
		private FallbackToBase fallbackToBase;  // if ENABLED (default), fall back to BASE branch when targetBranchName doesn't exist
	}
	
	public enum FallbackToBase {
		ENABLED,   // Fall back to BASE branch if specified branch doesn't exist (default behavior)
		DISABLED;  // Skip component if specified branch doesn't exist
	}
	
	/**
	 * Per dependency entry: whether auto-integrate builds new product releases with the entry.
	 * Does not change how instances are matched; status decides that.
	 */
	public enum AutoIntegrateInclusion {
		ENABLED,   // the entry is composed into new product releases (default, also for null)
		DISABLED;  // the entry is left out of new product releases
	}
	
	public enum BranchType {
		BASE, // main branch
		FEATURE,
		REGULAR, // legacy type or for unknown
		RELEASE,
		PULL_REQUEST,
		TAG,
		DEVELOP,
		HOTFIX;
	}
	
	public enum AutoIntegrateState {
		ENABLED,
		DISABLED;
	}
	
	public enum FindingAnalyticsParticipation {
		INCLUDED,
		EXCLUDED;
	}
	
	private UUID uuid;
	@JsonProperty(CommonVariables.NAME_FIELD)
	private String name;
	@JsonProperty(CommonVariables.COMPONENT_FIELD)
	private UUID component;
	@JsonProperty(CommonVariables.STATUS_FIELD)
	private StatusEnum status;
	@JsonProperty(CommonVariables.TYPE_FIELD)
	private BranchType type;
	private UUID vcs;
	/**
	 * This field corresponds to branch name in vcs; by default we use branch name, but this
	 * field allows to make it different
	 */
	@JsonProperty(CommonVariables.VCS_BRANCH_FIELD)
	private String vcsBranch;
	
	private List<ChildComponent> dependencies = new LinkedList<>();
	
	private List<DependencyPattern> dependencyPatterns = new LinkedList<>();
	
	private UUID org;
	
	/**
	 * This version schema field is normally based on project's version schema but uses some elements
	 * to pin parent's schema
	 * I.e., if parent schema is YYYY.0M.Modifier.Minor.Micro+Metadata,
	 * branch's schema could be 2020.01.Latest.Minor.Micro+Metadata
	 * this would mean that "2020.01.Latest" will be constant part for every release of the branch
	 * while Minor.Micro+Metadata would be variable part
	 */
	@JsonProperty(CommonVariables.VERSION_SCHEMA_FIELD)
	private String versionSchema;

	@JsonProperty(CommonVariables.MARKETING_VERSION_SCHEMA_FIELD)
	private String marketingVersionSchema;
	
	/**
	 * This field is used to supply metadata for version generations
	 * if supplied, metadata would be added to release
	 */
	@JsonProperty(CommonVariables.METADATA_FIELD)
	private String metadata;
	
	private AutoIntegrateState autoIntegrate = AutoIntegrateState.DISABLED;
	/** Last declarative apply that touched this row; null when never applied declaratively. */
	@JsonProperty
	private DeclarativeProvenance declarative;

	/**
	 * Locks raised on this branch, active and recently released. Same shape and same bound as
	 * {@code ComponentData.locks}; a branch lock stops this branch's builds while the component
	 * keeps working.
	 */
	@JsonProperty
	private List<ComponentLock> locks;
	
	@JsonProperty("findingAnalyticsParticipation")
	private FindingAnalyticsParticipation findingAnalyticsParticipation;

	private BranchData () {}


	public Optional<ChildComponent> getFollowedVersionComponent () {
		Optional<ChildComponent> followedVersionComponent = Optional.empty();
		if (null != this.dependencies && !this.dependencies.isEmpty()) {
			var depIter = this.dependencies.iterator();
			while (followedVersionComponent.isEmpty() && depIter.hasNext()) {
				var dep = depIter.next();
				if (null != dep.isFollowVersion && dep.isFollowVersion) {
					followedVersionComponent = Optional.of(dep);
				}
			}
		}
		return followedVersionComponent;
	}

	public static BranchData branchDataFactory (String name, UUID component, UUID orgUuid,
												StatusEnum status, BranchType bType,
												UUID vcs, String vcsBranch, String versionPin, String marketingVersionPin) {
		BranchData bd = new BranchData();
		bd.setName(name);
		bd.setComponent(component);
		bd.setStatus(status);
		bd.setType(bType);
		bd.setVcs(vcs);
		bd.setVcsBranch(vcsBranch);
		bd.setVersionSchema(versionPin);
		bd.setMarketingVersionSchema(marketingVersionPin);
		bd.setOrg(orgUuid);
		
		// Set findingAnalyticsParticipation to EXCLUDED for TAG branches
		if (bType == BranchType.TAG) {
			bd.setFindingAnalyticsParticipation(FindingAnalyticsParticipation.EXCLUDED);
		} else {
			bd.setFindingAnalyticsParticipation(FindingAnalyticsParticipation.INCLUDED);
		}

		return bd;
	}
	
	public static BranchType resolveBranchTypeByName (String name) {
		BranchType bt = BranchType.REGULAR;
		if (name.startsWith("pull/") || name.startsWith("pullrequest/")) {
			bt = BranchType.PULL_REQUEST;
		} else if (name.startsWith("tags/")) {
			bt = BranchType.TAG;
		} else if (name.toLowerCase().contains("hotfix")) {
			bt = BranchType.HOTFIX;
		} else if (name.toLowerCase().contains("release/")) {
			bt = BranchType.RELEASE;
		} else if (name.equalsIgnoreCase("develop")) {
			bt = BranchType.DEVELOP;
		} else if (name.toLowerCase().contains("feature/")
				|| name.toLowerCase().contains("feature-") 
				|| name.toLowerCase().contains("-feature")) {
			bt = BranchType.FEATURE;
		}
		return bt;
	}
	
	public static BranchData branchDataFromDbRecord (Branch b) {
		if (b.getSchemaVersion() != 0) { // we'll be adding new schema versions later as required, if schema version is not supported, throw exception
			throw new IllegalStateException("Branch schema version is " + b.getSchemaVersion() + ", which is not currently supported");
		}
		Map<String,Object> recordData = b.getRecordData();
		BranchData bd = Utils.OM.convertValue(recordData, BranchData.class);
		bd.setUuid(b.getUuid());
		bd.setCreatedDate(b.getCreatedDate());
		if (null == bd.getFindingAnalyticsParticipation()) bd.setFindingAnalyticsParticipation(FindingAnalyticsParticipation.INCLUDED);
		return bd;
	}
	
	@JsonIgnore
	@Override
	public UUID getResourceGroup() {
		// TODO Auto-generated method stub
		return null;
	}
}
