/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import io.reliza.common.Utils;
import io.reliza.model.dto.notifications.AffectedComponent;
import io.reliza.model.dto.notifications.AffectedRelease;
import io.reliza.model.dto.notifications.ApprovalRequestEntryRef;
import io.reliza.model.dto.notifications.ApprovalRequestedPayload;
import io.reliza.model.dto.notifications.ApprovalResolvedPayload;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.notifications.NewVulnAffectsReleasesPayload;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseLifecycleChangedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import lombok.extern.slf4j.Slf4j;

/**
 * Builds the CEL activation map for notification-event-shaped policy
 * evaluation. Sibling to {@link ReleaseActivationMapBuilder} — neither
 * shares dependencies nor a parent interface, because release and event
 * activations have disjoint shapes and would only meet under forced
 * polymorphism (§6.2 of the design doc).
 *
 * <p>The output exposes a single top-level CEL variable, {@code event},
 * whose subobject shape depends on {@link NotificationEventType}.
 * Customer filters read it as e.g.
 *   {@code event.severity in ['CRITICAL','HIGH']}
 *   {@code event.affectedReleases.exists(r, r.lifecycle == 'SHIPPED')}
 *   {@code event.kevListed == true}
 *   {@code event.epssScore > 0.7}
 *
 * <p>Numbers on this surface are {@code long} or {@code double}: whole numbers are handed
 * to the engine as {@code Long} (see {@link #celValue}), so they order against integer literals.
 *
 * <p>The full CEL surface — every field name a customer can reference —
 * is the public API of this builder. Field additions are
 * forward-compatible; renames/removals require the dual-emit period
 * called out in §13.2 "Event-schema versioning discipline."
 */
@Service
@Slf4j
public class EventActivationMapBuilder {

    public Map<String, Object> buildForEvent(NotificationOutboxEvent event) {
        Map<String, Object> eventMap = new HashMap<>();

        // Common fields available on every event type.
        eventMap.put("type", event.getEventType() != null ? event.getEventType().name() : "");
        eventMap.put("org", event.getOrg() != null ? event.getOrg().toString() : "");
        eventMap.put("dedupKey", StringUtils.defaultString(event.getDedupKey()));
        eventMap.put("occurredAt", event.getOccurredAt() != null ? event.getOccurredAt().toString() : "");

        // Type-specific fields. Each branch deserializes the JSONB into the
        // typed payload record and then maps onto the CEL surface. We
        // surface every payload field — keeping the activation map a near-
        // mirror of the typed record makes the customer-facing CEL surface
        // easy to predict from looking at the payload class.
        if (event.getEventType() != null && event.getRecordData() != null) {
            switch (event.getEventType()) {
                case NEW_VULN_AFFECTS_RELEASES -> populateNewVulnAffectsReleases(eventMap, event);
                case VULNERABILITY_RECORD_UPDATED -> populateVulnerabilityRecordUpdated(eventMap, event);
                case VEX_STATE_CHANGED -> populateVexStateChanged(eventMap, event);
                case RELEASE_CREATED -> populateReleaseCreated(eventMap, event);
                case RELEASE_LIFECYCLE_CHANGED -> populateReleaseLifecycleChanged(eventMap, event);
                case RELEASE_BOM_DIFF -> populateReleaseBomDiff(eventMap, event);
                case RELEASE_TEA_PUBLISHED, RELEASE_TEA_HIDDEN -> populateReleaseTeaPublication(eventMap, event);
                case RELEASE_SUBMISSION_CREATED -> populateReleaseSubmission(eventMap, event);
                case RELEASE_SUBMISSION_WITHDRAWN -> populateReleaseSubmission(eventMap, event);
                case APPROVAL_REQUESTED -> populateApprovalRequested(eventMap, event);
                case APPROVAL_RESOLVED -> populateApprovalResolved(eventMap, event);
                case INSTANCE_DEPLOYMENT_CHANGED, INSTANCE_DEPLOYMENT_FAILED ->
                        populateInstanceDeployment(eventMap, event);
                // event.board, event.kind, event.holdKind ... so a subscription narrows by board or kind
                case AGENT_BOARD_ALERT, AGENT_TASK_NEEDS_PERSON, AGENT_TASK_RETURNED, AGENT_TASK_QUEUE_AGE, AGENT_SESSION_IDLE_WARNING ->
                        AgentBoardRenderSupport.populate(eventMap, AgentBoardRenderSupport.payload(event));
                // event.kind, event.email, event.group, event.message (TPF-167)
                case LICENSE_SEAT_EVENT -> LicenseSeatRenderSupport.populate(eventMap, LicenseSeatRenderSupport.payload(event));
                // event.kind, event.source, event.sourceName, event.entries, event.total ... (TPF-183)
                case UPSTREAM_ALERT -> UpstreamAlertRenderSupport.populate(eventMap, UpstreamAlertRenderSupport.payload(event));
            }
        }

        Map<String, Object> activation = new HashMap<>();
        activation.put("event", celValue(eventMap));
        return activation;
    }

    /**
     * The filter's view of a value: every {@code Integer}, {@code Short} and {@code Byte}, at any
     * depth, becomes the equal {@code Long}, because the engine compares (and orders) only its
     * 64-bit int, a Java {@code Long}: an {@code Integer} matches no overload of {@code <},
     * {@code <=}, {@code >}, {@code >=} (TPF-210). Maps and lists are copied with their values
     * converted, never written into (payload lists may be immutable); every other value, null
     * included, is returned as it is. Converting here, once, by type rather than at each put keeps
     * a key added later from bringing the defect back; the populate methods and the log records
     * they also fill keep their own types.
     */
    static Object celValue(Object v) {
        if (v instanceof Integer || v instanceof Short || v instanceof Byte) {
            return Long.valueOf(((Number) v).longValue());
        }
        if (v instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new HashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                copy.put(e.getKey(), celValue(e.getValue()));
            }
            return copy;
        }
        if (v instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(celValue(element));
            }
            return copy;
        }
        return v;
    }

    private void populateNewVulnAffectsReleases(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        NewVulnAffectsReleasesPayload p = deserialize(event, NewVulnAffectsReleasesPayload.class);
        if (p == null) return;

        eventMap.put("vulnPrimaryId", StringUtils.defaultString(p.vulnPrimaryId()));
        eventMap.put("aliases", p.aliases() != null ? p.aliases() : List.of());
        eventMap.put("cvssScore", p.cvssScore() != null ? p.cvssScore() : 0.0);
        eventMap.put("cvssVector", StringUtils.defaultString(p.cvssVector()));
        eventMap.put("epssScore", p.epssScore() != null ? p.epssScore() : 0.0);
        eventMap.put("kevListed", Boolean.TRUE.equals(p.kevListed()));
        eventMap.put("fixVersion", StringUtils.defaultString(p.fixVersion()));
        eventMap.put("severity", p.severity() != null ? p.severity().name() : "");

        AffectedComponent c = p.affectedComponent();
        if (c != null) {
            Map<String, Object> componentMap = new HashMap<>();
            componentMap.put("purl", StringUtils.defaultString(c.purl()));
            componentMap.put("name", StringUtils.defaultString(c.name()));
            componentMap.put("version", StringUtils.defaultString(c.version()));
            eventMap.put("affectedComponent", componentMap);
        }

        List<Map<String, Object>> releaseList = new ArrayList<>();
        if (p.affectedReleases() != null) {
            for (AffectedRelease r : p.affectedReleases()) {
                if (r == null) continue;
                Map<String, Object> rm = new HashMap<>();
                rm.put("uuid", r.uuid() != null ? r.uuid().toString() : "");
                rm.put("component", StringUtils.defaultString(r.component()));
                rm.put("version", StringUtils.defaultString(r.version()));
                rm.put("branch", StringUtils.defaultString(r.branch()));
                rm.put("lifecycle", r.lifecycle() != null ? r.lifecycle().name() : "");
                rm.put("deployedEnvs", r.deployedEnvs() != null ? r.deployedEnvs() : List.of());
                releaseList.add(rm);
            }
        }
        eventMap.put("affectedReleases", releaseList);
    }

    private void populateVulnerabilityRecordUpdated(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        VulnerabilityRecordUpdatedPayload p = deserialize(event, VulnerabilityRecordUpdatedPayload.class);
        if (p == null) return;

        eventMap.put("vulnPrimaryId", StringUtils.defaultString(p.vulnPrimaryId()));
        eventMap.put("changeType", p.changeType() != null ? p.changeType().name() : "");
        eventMap.put("oldSeverity", p.oldSeverity() != null ? p.oldSeverity().name() : "");
        eventMap.put("newSeverity", p.newSeverity() != null ? p.newSeverity().name() : "");
        // Convenience: report "severity" as the new severity so route-table
        // filters that always read event.severity work uniformly.
        eventMap.put("severity", p.newSeverity() != null ? p.newSeverity().name() : "");
        eventMap.put("oldEpssScore", p.oldEpssScore() != null ? p.oldEpssScore() : 0.0);
        eventMap.put("newEpssScore", p.newEpssScore() != null ? p.newEpssScore() : 0.0);
        eventMap.put("kevListedNow", Boolean.TRUE.equals(p.kevListedNow()));

        List<Map<String, Object>> releaseList = new ArrayList<>();
        if (p.affectedReleases() != null) {
            for (AffectedRelease r : p.affectedReleases()) {
                if (r == null) continue;
                Map<String, Object> rm = new HashMap<>();
                rm.put("uuid", r.uuid() != null ? r.uuid().toString() : "");
                rm.put("component", StringUtils.defaultString(r.component()));
                rm.put("version", StringUtils.defaultString(r.version()));
                rm.put("branch", StringUtils.defaultString(r.branch()));
                rm.put("lifecycle", r.lifecycle() != null ? r.lifecycle().name() : "");
                rm.put("deployedEnvs", r.deployedEnvs() != null ? r.deployedEnvs() : List.of());
                releaseList.add(rm);
            }
        }
        eventMap.put("affectedReleases", releaseList);
    }

    private void populateVexStateChanged(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        VexStateChangedPayload p = deserialize(event, VexStateChangedPayload.class);
        if (p == null) return;

        eventMap.put("vulnPrimaryId", StringUtils.defaultString(p.vulnPrimaryId()));
        eventMap.put("releaseUuid", p.releaseUuid() != null ? p.releaseUuid().toString() : "");
        eventMap.put("componentPurl", StringUtils.defaultString(p.componentPurl()));
        eventMap.put("oldState", StringUtils.defaultString(p.oldState()));
        eventMap.put("newState", StringUtils.defaultString(p.newState()));
    }

    private void populateReleaseCreated(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ReleaseCreatedPayload p = deserialize(event, ReleaseCreatedPayload.class);
        if (p == null) return;
        eventMap.put("scheduled", p.scheduled());
        populateReleaseRef(eventMap, p.release());
    }

    private void populateReleaseLifecycleChanged(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ReleaseLifecycleChangedPayload p = deserialize(event, ReleaseLifecycleChangedPayload.class);
        if (p == null) return;
        eventMap.put("oldLifecycle", p.oldLifecycle() != null ? p.oldLifecycle().name() : "");
        eventMap.put("newLifecycle", p.newLifecycle() != null ? p.newLifecycle().name() : "");
        populateReleaseRef(eventMap, p.release());
    }

    /** Task TEA-35: event.submission, event.submissionKind, ... so a subscription narrows by kind or act. */
    private void populateReleaseSubmission(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ReleaseSubmissionPayload p = deserialize(event, ReleaseSubmissionPayload.class);
        if (p == null) return;
        eventMap.put("submission", p.submission() != null ? p.submission().toString() : "");
        eventMap.put("submissionKind", p.kind() != null ? p.kind().name() : "");
        eventMap.put("submissionState", p.state() != null ? p.state().name() : "");
        eventMap.put("submissionVersion", p.version());
        eventMap.put("submissionAct", p.act() != null ? p.act().name() : "");
        populateReleaseRef(eventMap, p.release());
    }

    private void populateReleaseTeaPublication(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ReleaseTeaPublicationPayload p = deserialize(event, ReleaseTeaPublicationPayload.class);
        if (p == null) return;
        eventMap.put("teaPublication", p.publication() != null ? p.publication().toString() : "");
        eventMap.put("teaState", p.state() != null ? p.state().name() : "");
        eventMap.put("teaCollectionVersion", p.collectionVersion() != null ? p.collectionVersion() : 0);
        eventMap.put("teaExposure", p.exposure() != null ? p.exposure().name() : "");
        eventMap.put("teaUrl", StringUtils.defaultString(p.publicUrl()));
        eventMap.put("teaChildrenPublished", p.childrenPublished());
        populateReleaseRef(eventMap, p.release());
    }

    private void populateReleaseBomDiff(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ReleaseBomDiffPayload p = deserialize(event, ReleaseBomDiffPayload.class);
        if (p == null) return;
        eventMap.put("addedCount", p.added() != null ? p.added().size() : 0);
        eventMap.put("removedCount", p.removed() != null ? p.removed().size() : 0);
        eventMap.put("added", bomPurls(p.added()));
        eventMap.put("removed", bomPurls(p.removed()));
        populateReleaseRef(eventMap, p.release());
    }

    private void populateApprovalRequested(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ApprovalRequestedPayload p = deserialize(event, ApprovalRequestedPayload.class);
        if (p == null) return;
        eventMap.put("requestUuid", p.requestUuid() != null ? p.requestUuid().toString() : "");
        eventMap.put("requestedBy", p.requestedBy() != null ? p.requestedBy().toString() : "");
        eventMap.put("requestedByEmail", StringUtils.defaultString(p.requestedByEmail()));
        List<Map<String, Object>> entryList = new ArrayList<>();
        if (p.entries() != null) {
            for (ApprovalRequestEntryRef e : p.entries()) {
                if (e == null) continue;
                Map<String, Object> em = new HashMap<>();
                em.put("uuid", e.approvalEntryUuid() != null ? e.approvalEntryUuid().toString() : "");
                em.put("name", StringUtils.defaultString(e.approvalEntryName()));
                entryList.add(em);
            }
        }
        eventMap.put("approvalEntries", entryList);
        populateReleaseRef(eventMap, p.release());
    }

    private void populateApprovalResolved(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        ApprovalResolvedPayload p = deserialize(event, ApprovalResolvedPayload.class);
        if (p == null) return;
        eventMap.put("approvalEntryUuid", p.approvalEntryUuid() != null ? p.approvalEntryUuid().toString() : "");
        eventMap.put("approvalEntryName", StringUtils.defaultString(p.approvalEntryName()));
        eventMap.put("resolution", p.resolution() != null ? p.resolution().name() : "");
        eventMap.put("resolvedBy", p.resolvedBy() != null ? p.resolvedBy().toString() : "");
        eventMap.put("resolvedByEmail", StringUtils.defaultString(p.resolvedByEmail()));
        populateReleaseRef(eventMap, p.release());
    }

    /**
     * Surfaces an instance-deployment event onto the CEL activation map.
     * Nested {@code instance} object + top-level {@code statuses} (a list of
     * {@code UpdateStatus.name()} strings) + {@code severity} are the fields
     * customer filters read, e.g.
     *   {@code event.instance.environment == "PRODUCTION"}
     *   {@code "CONVERGED" in event.statuses && !("ERROR" in event.statuses)}
     *   {@code event.instance.uri == "test.relizahub.com"}
     * PRESET mode keeps {@code ==} and {@code in} (only macros are dropped), so
     * these evaluate. {@code statuses} MUST be a {@code List<String>} -- CEL's
     * {@code in} does not match raw enum objects.
     */
    private void populateInstanceDeployment(Map<String, Object> eventMap, NotificationOutboxEvent event) {
        InstanceDeploymentChangedPayload p = deserialize(event, InstanceDeploymentChangedPayload.class);
        if (p == null) return;
        eventMap.put("severity", p.severity() != null ? p.severity().name() : "");
        eventMap.put("fromRevision", p.fromRevision());
        eventMap.put("toRevision", p.toRevision());
        eventMap.put("statuses", p.statuses() != null ? p.statuses() : List.of());

        InstanceRef inst = p.instance();
        if (inst != null) {
            Map<String, Object> instanceMap = new HashMap<>();
            instanceMap.put("uuid", inst.uuid() != null ? inst.uuid().toString() : "");
            instanceMap.put("uri", StringUtils.defaultString(inst.uri()));
            instanceMap.put("name", StringUtils.defaultString(inst.name()));
            instanceMap.put("environment", StringUtils.defaultString(inst.environment()));
            instanceMap.put("instanceType", StringUtils.defaultString(inst.instanceType()));
            eventMap.put("instance", instanceMap);
        }

        List<Map<String, Object>> itemList = new ArrayList<>();
        if (p.items() != null) {
            for (InstanceDeploymentItem it : p.items()) {
                if (it == null) continue;
                Map<String, Object> im = new HashMap<>();
                im.put("componentType", it.componentType() != null ? it.componentType().name() : "");
                im.put("name", StringUtils.defaultString(it.name()));
                im.put("namespace", StringUtils.defaultString(it.namespace()));
                im.put("status", it.status() != null ? it.status().name() : "");
                im.put("version", StringUtils.defaultString(it.version()));
                im.put("componentUuid", it.componentUuid() != null ? it.componentUuid().toString() : "");
                itemList.add(im);
            }
        }
        eventMap.put("items", itemList);
    }

    /**
     * Flattens the shared {@link ReleaseRef} onto the CEL surface. The
     * {@code lifecycle} key here is the release's current lifecycle; for
     * {@code RELEASE_LIFECYCLE_CHANGED} the transition is additionally
     * exposed as {@code oldLifecycle} / {@code newLifecycle}.
     * {@code componentKind} (TPF-158) is the component's kind name
     * ({@code GENERIC}, {@code HELM}, {@code BOARD_DOCUMENT}, {@code DOCUMENT}), the empty
     * string on a payload written before the kind was stamped; never
     * omitted, so naming it in CEL never raises "no such key".
     */
    private void populateReleaseRef(Map<String, Object> eventMap, ReleaseRef r) {
        if (r == null) return;
        eventMap.put("releaseUuid", r.releaseUuid() != null ? r.releaseUuid().toString() : "");
        eventMap.put("version", StringUtils.defaultString(r.version()));
        eventMap.put("componentUuid", r.componentUuid() != null ? r.componentUuid().toString() : "");
        eventMap.put("componentName", StringUtils.defaultString(r.componentName()));
        eventMap.put("componentType", r.componentType() != null ? r.componentType().name() : "");
        eventMap.put("componentKind", StringUtils.defaultString(r.componentKind()));
        eventMap.put("branchUuid", r.branchUuid() != null ? r.branchUuid().toString() : "");
        eventMap.put("branch", StringUtils.defaultString(r.branchName()));
        eventMap.put("lifecycle", r.lifecycle() != null ? r.lifecycle().name() : "");
        eventMap.put("commitHash", StringUtils.defaultString(r.commitHash()));
        eventMap.put("updatedByEmail", StringUtils.defaultString(r.updatedByEmail()));
    }

    private static List<String> bomPurls(List<BomComponentChange> changes) {
        if (changes == null) return List.of();
        return changes.stream()
                .filter(c -> c != null && c.purl() != null)
                .map(BomComponentChange::purl)
                .collect(java.util.stream.Collectors.toList());
    }

    /**
     * Tolerant payload deserialization. A mismatched payload shape — e.g.
     * an event written by an older producer with a schema_version we don't
     * recognise — is logged and yields null; the type-specific branch
     * then leaves the event-map empty for those fields rather than
     * throwing. CEL filters referencing the missing fields evaluate to
     * defaults (null/empty), which is the right semantics for "we don't
     * know enough about this event to match."
     */
    private <T> T deserialize(NotificationOutboxEvent event, Class<T> payloadClass) {
        try {
            return Utils.OM.convertValue(event.getRecordData(), payloadClass);
        } catch (Exception e) {
            log.warn("Failed to deserialize {} payload for event {}: {}",
                    payloadClass.getSimpleName(),
                    event.getUuid(),
                    e.getMessage());
            return null;
        }
    }
}
