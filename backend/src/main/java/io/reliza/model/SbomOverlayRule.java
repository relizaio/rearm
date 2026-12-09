/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.Type;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import io.reliza.common.Utils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One overlay rule of an organization (FDAW-20 3.3, 3.4). Never deleted. {@code version} and
 * {@code appliedVersion} are plain columns the service sets, not a JPA {@code @Version}: every save moves
 * {@code version}, and the drain sets {@code appliedVersion} to the version it applied, so a rule with
 * {@code appliedVersion < version} is pending. {@code valueChangedDate} is when {@code valueSpec} was last
 * stated. Audited whole-record through {@code rearm.audit}: {@link #getRecordData} is the snapshot of the
 * columns the audit stores, and {@link #getRevision} the version.
 */
@Entity
@Table(schema = ModelProperties.DB_SCHEMA, name = "sbom_overlay_rules")
public class SbomOverlayRule implements Serializable, RelizaEntity {
	private static final long serialVersionUID = 20261110L;

	@Id
	private UUID uuid = UUID.randomUUID();

	@Column(nullable = false)
	private UUID org;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private OverlayRuleField field;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private OverlayRuleStatus status;

	@Column(nullable = false)
	private int version = 1;

	@Column(name = "applied_version", nullable = false)
	private int appliedVersion = 0;

	@Column(nullable = false)
	private int priority = 0;

	@Type(JsonBinaryType.class)
	@Column(columnDefinition = ModelProperties.JSONB, nullable = false)
	private OverlayRuleMatcher matcher;

	@Type(JsonBinaryType.class)
	@Column(name = "value_spec", columnDefinition = ModelProperties.JSONB, nullable = false)
	private OverlayRuleValue valueSpec;

	@Column(name = "created_date", nullable = false)
	private ZonedDateTime createdDate = ZonedDateTime.now();

	@Column(name = "last_updated_date", nullable = false)
	private ZonedDateTime lastUpdatedDate = ZonedDateTime.now();

	@Column(name = "value_changed_date", nullable = false)
	private ZonedDateTime valueChangedDate;

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "last_updated_by")
	private UUID lastUpdatedBy;

	@Override public UUID getUuid() { return uuid; }
	public void setUuid(UUID uuid) { this.uuid = uuid; }

	public UUID getOrg() { return org; }
	public void setOrg(UUID org) { this.org = org; }

	public String getName() { return name; }
	public void setName(String name) { this.name = name; }

	public OverlayRuleField getField() { return field; }
	public void setField(OverlayRuleField field) { this.field = field; }

	public OverlayRuleStatus getStatus() { return status; }
	public void setStatus(OverlayRuleStatus status) { this.status = status; }

	public int getVersion() { return version; }
	public void setVersion(int version) { this.version = version; }

	public int getAppliedVersion() { return appliedVersion; }
	public void setAppliedVersion(int appliedVersion) { this.appliedVersion = appliedVersion; }

	public int getPriority() { return priority; }
	public void setPriority(int priority) { this.priority = priority; }

	public OverlayRuleMatcher getMatcher() { return matcher; }
	public void setMatcher(OverlayRuleMatcher matcher) { this.matcher = matcher; }

	public OverlayRuleValue getValueSpec() { return valueSpec; }
	public void setValueSpec(OverlayRuleValue valueSpec) { this.valueSpec = valueSpec; }

	@Override public ZonedDateTime getCreatedDate() { return createdDate; }

	@Override public ZonedDateTime getLastUpdatedDate() { return lastUpdatedDate; }
	public void setLastUpdatedDate(ZonedDateTime lastUpdatedDate) { this.lastUpdatedDate = lastUpdatedDate; }

	public ZonedDateTime getValueChangedDate() { return valueChangedDate; }
	public void setValueChangedDate(ZonedDateTime valueChangedDate) { this.valueChangedDate = valueChangedDate; }

	public UUID getCreatedBy() { return createdBy; }
	public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }

	public UUID getLastUpdatedBy() { return lastUpdatedBy; }
	public void setLastUpdatedBy(UUID lastUpdatedBy) { this.lastUpdatedBy = lastUpdatedBy; }

	/** The audit's revision: the rule's version. */
	@Override public int getRevision() { return version; }

	@Override public int getSchemaVersion() { return 0; }

	/** The audited state of the columns, timestamps as UTC instants. */
	@SuppressWarnings("unchecked")
	@Override
	public Map<String, Object> getRecordData() {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("uuid", uuid.toString());
		m.put("org", null == org ? null : org.toString());
		m.put("name", name);
		m.put("field", null == field ? null : field.name());
		m.put("status", null == status ? null : status.name());
		m.put("version", version);
		m.put("appliedVersion", appliedVersion);
		m.put("priority", priority);
		m.put("matcher", null == matcher ? null : Utils.OM.convertValue(matcher, Map.class));
		m.put("valueSpec", null == valueSpec ? null : Utils.OM.convertValue(valueSpec, Map.class));
		m.put("valueChangedDate", null == valueChangedDate ? null
				: DateTimeFormatter.ISO_INSTANT.format(valueChangedDate.toInstant()));
		m.put("lastUpdatedBy", null == lastUpdatedBy ? null : lastUpdatedBy.toString());
		return m;
	}

	/** No-op: the columns are the record, and nothing writes a rule through a map (ReleaseSbomComponent's shape). */
	@Override
	public void setRecordData(Map<String, Object> recordData) { /* no-op: written through the columns */ }
}
