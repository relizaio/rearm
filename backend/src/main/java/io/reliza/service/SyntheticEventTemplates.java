/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.time.Instant;
import io.reliza.model.LicenseSeatEventKind;
import io.reliza.model.dto.notifications.LicenseSeatEventPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.PackageKind;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;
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
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload.ChangeType;
import io.reliza.model.dto.UpdateStatus;

/**
 * Curated synthetic event payloads used by {@link SyntheticEventService}.
 * Each template exercises one interesting path through the rest of the
 * pipeline — different severities, different KEV/EPSS states, different
 * release counts, etc.
 *
 * <p>Templates live in code (not the DB) so they evolve with the event
 * schema. Adding a new template is a one-line registry update.
 *
 * <p>The {@code org} on the payload's {@link AffectedRelease} fields is
 * left as a randomly-generated UUID — the caller of
 * {@link SyntheticEventService#inject} supplies the *outer* org for the
 * outbox event; release UUIDs in the payload are illustrative and do
 * not need to resolve to real rows for the synthetic flow to work.
 */
public final class SyntheticEventTemplates {

    private SyntheticEventTemplates() {}

    /** Identifier of a template — stable across releases for replay. */
    public enum Template {
        /** Critical CVE affecting one shipped release. Headline use case. */
        CRITICAL_VULN_SINGLE_SHIPPED_RELEASE,
        /**
         * Critical CVE with KEV-listed=true carrying three affectedReleases
         * in the payload. Same number of outbox events / fan-out fan-outs
         * as the single-release template — exercises the channel formatter's
         * list-rendering path, not worker-level fan-out.
         */
        CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD,
        /** KEV-listed CVE on a draft release. */
        KEV_LISTED_DRAFT_RELEASE,
        /** Existing vuln whose severity jumped from MEDIUM to CRITICAL. */
        SEVERITY_BUMP_MEDIUM_TO_CRITICAL,
        /** Existing vuln whose CISA KEV listing was added today. */
        KEV_ADDED,
        /** VEX statement flipped from affected to not_affected. */
        VEX_RESOLVED_NOT_AFFECTED;

        // String constants per coding_principles.md — call sites that
        // need the wire form (GraphQL schema mirror, JSONB serialization)
        // import these instead of using .name(). A future rename here
        // breaks the constant's body, which fails the build at the call
        // site — silent drift via .name() is what we're avoiding.
        public static final String CRITICAL_VULN_SINGLE_SHIPPED_RELEASE_VALUE = "CRITICAL_VULN_SINGLE_SHIPPED_RELEASE";
        public static final String CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD_VALUE = "CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD";
        public static final String KEV_LISTED_DRAFT_RELEASE_VALUE = "KEV_LISTED_DRAFT_RELEASE";
        public static final String SEVERITY_BUMP_MEDIUM_TO_CRITICAL_VALUE = "SEVERITY_BUMP_MEDIUM_TO_CRITICAL";
        public static final String KEV_ADDED_VALUE = "KEV_ADDED";
        public static final String VEX_RESOLVED_NOT_AFFECTED_VALUE = "VEX_RESOLVED_NOT_AFFECTED";

        /**
         * Tolerant boundary parser. The GraphQL fetcher hands us the
         * schema-enum string; map to the matching Template constant
         * with an explicit error message on miss. Keeps parser logic in
         * the enum (not duplicated at call sites) per coding_principles.md.
         */
        public static Template parse(String raw) {
            if (raw == null) return null;
            return switch (raw) {
                case CRITICAL_VULN_SINGLE_SHIPPED_RELEASE_VALUE -> CRITICAL_VULN_SINGLE_SHIPPED_RELEASE;
                case CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD_VALUE -> CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD;
                case KEV_LISTED_DRAFT_RELEASE_VALUE -> KEV_LISTED_DRAFT_RELEASE;
                case SEVERITY_BUMP_MEDIUM_TO_CRITICAL_VALUE -> SEVERITY_BUMP_MEDIUM_TO_CRITICAL;
                case KEV_ADDED_VALUE -> KEV_ADDED;
                case VEX_RESOLVED_NOT_AFFECTED_VALUE -> VEX_RESOLVED_NOT_AFFECTED;
                default -> throw new IllegalArgumentException("Unknown synthetic event template: " + raw);
            };
        }
    }

    /** Returns the v1 event-type each template emits. */
    public static NotificationEventType eventTypeOf(Template template) {
        return switch (template) {
            case CRITICAL_VULN_SINGLE_SHIPPED_RELEASE,
                    CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD,
                    KEV_LISTED_DRAFT_RELEASE -> NotificationEventType.NEW_VULN_AFFECTS_RELEASES;
            case SEVERITY_BUMP_MEDIUM_TO_CRITICAL,
                    KEV_ADDED -> NotificationEventType.VULNERABILITY_RECORD_UPDATED;
            case VEX_RESOLVED_NOT_AFFECTED -> NotificationEventType.VEX_STATE_CHANGED;
        };
    }

    /**
     * Build the typed payload for a template. Caller serializes to JSONB
     * before storing on the outbox row.
     */
    public static Object payloadOf(Template template) {
        return switch (template) {
            case CRITICAL_VULN_SINGLE_SHIPPED_RELEASE -> new NewVulnAffectsReleasesPayload(
                    "CVE-2025-12345",
                    List.of("GHSA-aaaa-bbbb-cccc"),
                    9.8,
                    "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H",
                    0.85,
                    false,
                    "2.17.1",
                    NotificationSeverity.CRITICAL,
                    new AffectedComponent(
                            "pkg:maven/org.apache.logging.log4j/log4j-core@2.14.1",
                            "log4j-core",
                            "2.14.1"),
                    List.of(new AffectedRelease(
                            UUID.randomUUID(), "myapp", "v2.0", "main",
                            ReleaseLifecycle.GENERAL_AVAILABILITY,
                            List.of("prod-us"))));

            case CRITICAL_KEV_VULN_THREE_RELEASES_IN_PAYLOAD -> new NewVulnAffectsReleasesPayload(
                    "CVE-2025-67890",
                    List.of("GHSA-dddd-eeee-ffff"),
                    9.6,
                    "CVSS:3.1/AV:N/AC:L/PR:L/UI:N/S:U/C:H/I:H/A:H",
                    0.55,
                    true, // KEV-listed
                    "1.0.5",
                    NotificationSeverity.CRITICAL,
                    new AffectedComponent(
                            "pkg:npm/lodash@4.17.20",
                            "lodash",
                            "4.17.20"),
                    List.of(
                            new AffectedRelease(UUID.randomUUID(), "frontend",
                                    "v3.1", "main", ReleaseLifecycle.GENERAL_AVAILABILITY,
                                    List.of("prod-us", "prod-eu")),
                            new AffectedRelease(UUID.randomUUID(), "frontend",
                                    "v3.0", "main", ReleaseLifecycle.GENERAL_AVAILABILITY,
                                    List.of("prod-us")),
                            new AffectedRelease(UUID.randomUUID(), "admin-tools",
                                    "v0.9", "main", ReleaseLifecycle.READY_TO_SHIP,
                                    List.of())));

            case KEV_LISTED_DRAFT_RELEASE -> new NewVulnAffectsReleasesPayload(
                    "CVE-2025-11111",
                    List.of(),
                    7.5,
                    "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H",
                    0.95,
                    true, // KEV-listed
                    null,
                    NotificationSeverity.HIGH,
                    new AffectedComponent(
                            "pkg:pypi/requests@2.28.0",
                            "requests",
                            "2.28.0"),
                    List.of(new AffectedRelease(
                            UUID.randomUUID(), "data-pipeline", "v0.2", "feature/refactor",
                            ReleaseLifecycle.DRAFT,
                            List.of())));

            case SEVERITY_BUMP_MEDIUM_TO_CRITICAL -> new VulnerabilityRecordUpdatedPayload(
                    "CVE-2025-22222",
                    ChangeType.SEVERITY_BUMPED,
                    NotificationSeverity.MEDIUM,
                    NotificationSeverity.CRITICAL,
                    0.10,
                    0.10,
                    false,
                    List.of(new AffectedRelease(
                            UUID.randomUUID(), "backend", "v4.5", "main",
                            ReleaseLifecycle.GENERAL_AVAILABILITY,
                            List.of("prod-us"))));

            case KEV_ADDED -> new VulnerabilityRecordUpdatedPayload(
                    "CVE-2025-33333",
                    ChangeType.KEV_ADDED,
                    NotificationSeverity.HIGH,
                    NotificationSeverity.HIGH,
                    0.20,
                    0.20,
                    true,
                    List.of(new AffectedRelease(
                            UUID.randomUUID(), "api-gateway", "v1.2", "main",
                            ReleaseLifecycle.GENERAL_AVAILABILITY,
                            List.of("prod-us", "prod-eu"))));

            case VEX_RESOLVED_NOT_AFFECTED -> new VexStateChangedPayload(
                    "CVE-2025-44444",
                    UUID.randomUUID(),
                    "pkg:maven/com.fasterxml.jackson.core/jackson-databind@2.13.0",
                    "affected",
                    "not_affected");
        };
    }

    /**
     * Build a representative, in-memory (unsaved) {@link NotificationOutboxEvent}
     * for one event type. Used by save-time CEL-filter validation to dry-run a
     * subscription's expression against every event type it selects, and reusable
     * by any "preview this event type" surface. The payload is fully populated
     * (see {@link #samplePayloadForEventType}) so nested fields the CEL surface
     * exposes conditionally (e.g. {@code event.affectedComponent},
     * {@code event.instance}) are present -- which catches a reference to a field
     * a type NEVER has, but not unguarded access to an OPTIONAL field this type
     * carries only sometimes at runtime (a fully-null-optionals variant would be
     * needed for that; those want a {@code has()} guard regardless).
     */
    public static NotificationOutboxEvent sampleEventForType(UUID org, NotificationEventType eventType) {
        NotificationOutboxEvent event = new NotificationOutboxEvent();
        event.setOrg(org);
        event.setEventType(eventType);
        event.setOccurredAt(ZonedDateTime.now());
        event.setDedupKey("sample-" + eventType.name());
        @SuppressWarnings("unchecked")
        Map<String, Object> recordData = Utils.OM.convertValue(samplePayloadForEventType(eventType), Map.class);
        event.setRecordData(recordData);
        return event;
    }

    /**
     * Representative payload per event type. The three vuln/VEX types reuse a
     * curated {@link Template}; the rest carry an inline sample with every nested
     * object populated. Exhaustive over {@link NotificationEventType} with no
     * default per coding_principles.md -- a new event type does not compile until
     * it has a sample, which is what keeps the validation and preview surfaces
     * complete rather than silently skipping the new type.
     */
    private static Object samplePayloadForEventType(NotificationEventType eventType) {
        return switch (eventType) {
            case NEW_VULN_AFFECTS_RELEASES -> payloadOf(Template.CRITICAL_VULN_SINGLE_SHIPPED_RELEASE);
            case VULNERABILITY_RECORD_UPDATED -> payloadOf(Template.SEVERITY_BUMP_MEDIUM_TO_CRITICAL);
            case VEX_STATE_CHANGED -> payloadOf(Template.VEX_RESOLVED_NOT_AFFECTED);
            case RELEASE_CREATED -> new ReleaseCreatedPayload(sampleRelease(), false);
            case RELEASE_LIFECYCLE_CHANGED -> new ReleaseLifecycleChangedPayload(
                    sampleRelease(), ReleaseLifecycle.DRAFT, ReleaseLifecycle.ASSEMBLED);
            case RELEASE_TEA_PUBLISHED -> new ReleaseTeaPublicationPayload(sampleRelease(), UUID.randomUUID(),
                    io.reliza.service.TeaPublicationService.TeaPublicationState.PUBLISHED, 1,
                    io.reliza.service.TeaPublicationService.TeaExposureState.PRIVATE,
                    "https://demo.example.com/tea/00000000-0000-0000-0000-000000000000/v1.0.0/componentRelease/"
                            + UUID.randomUUID(), 0);
            case RELEASE_TEA_HIDDEN -> new ReleaseTeaPublicationPayload(sampleRelease(), UUID.randomUUID(),
                    io.reliza.service.TeaPublicationService.TeaPublicationState.HIDDEN, null, null, null, 0);
            case RELEASE_SUBMISSION_CREATED -> new ReleaseSubmissionPayload(sampleRelease(), UUID.randomUUID(),
                    PackageKind.FDA_PREMARKET, SubmissionState.FINAL, 1, SubmissionActKind.FINALIZE);
            case RELEASE_SUBMISSION_WITHDRAWN -> new ReleaseSubmissionPayload(sampleRelease(), UUID.randomUUID(),
                    PackageKind.FDA_PREMARKET, SubmissionState.CANCELLED, 1, SubmissionActKind.CANCEL);
            case RELEASE_BOM_DIFF -> new ReleaseBomDiffPayload(
                    sampleRelease(),
                    List.of(new BomComponentChange("pkg:npm/left-pad@1.3.0", "1.3.0")),
                    List.of(new BomComponentChange("pkg:npm/old-lib@0.9.0", "0.9.0")));
            case APPROVAL_REQUESTED -> new ApprovalRequestedPayload(
                    sampleRelease(), UUID.randomUUID(), UUID.randomUUID(),
                    "Sample Requester", "requester@example.com",
                    List.of(new ApprovalRequestEntryRef(UUID.randomUUID(), "QA sign-off")),
                    List.of(UUID.randomUUID()));
            case APPROVAL_RESOLVED -> new ApprovalResolvedPayload(
                    sampleRelease(), UUID.randomUUID(), "QA sign-off",
                    ApprovalResolvedPayload.Resolution.APPROVED, UUID.randomUUID(),
                    "Sample Approver", "approver@example.com", List.of(UUID.randomUUID()));
            case INSTANCE_DEPLOYMENT_CHANGED, INSTANCE_DEPLOYMENT_FAILED -> new InstanceDeploymentChangedPayload(
                    new InstanceRef(UUID.randomUUID(), "demo.example.com", "Demo Instance",
                            "PRODUCTION", "STANDALONE_INSTANCE"),
                    1, 2,
                    List.of(new InstanceDeploymentItem(ComponentType.COMPONENT, "sample-service", "default",
                            UpdateStatus.CONVERGED, "1.4.5", "1.4.4", "sample failure detail",
                            UUID.randomUUID(), UUID.randomUUID())),
                    List.of("CONVERGED"), NotificationSeverity.MEDIUM);
            case AGENT_BOARD_ALERT, AGENT_TASK_NEEDS_PERSON, AGENT_TASK_RETURNED, AGENT_TASK_QUEUE_AGE, AGENT_SESSION_IDLE_WARNING -> {
                UUID task = UUID.randomUUID();
                yield new io.reliza.model.dto.notifications.AgentBoardEventPayload(UUID.randomUUID(), "Sample board",
                        eventType == NotificationEventType.AGENT_BOARD_ALERT ? null : task,
                        eventType == NotificationEventType.AGENT_BOARD_ALERT ? null : "Sample task",
                        eventType == NotificationEventType.AGENT_BOARD_ALERT ? "ALERT" : "HUMAN_GATE",
                        "Task sample-task stopped by no progress: [F-1] stayed OPEN after a coder round",
                        eventType == NotificationEventType.AGENT_TASK_NEEDS_PERSON ? "HUMAN_GATE" : null,
                        eventType == NotificationEventType.AGENT_TASK_NEEDS_PERSON ? "OPERATOR" : null,
                        io.reliza.model.dto.notifications.AgentBoardEventPayload.taskLink(task),
                        eventType == NotificationEventType.AGENT_TASK_QUEUE_AGE ? 45L : null);
            }
            case LICENSE_SEAT_EVENT -> new LicenseSeatEventPayload(LicenseSeatEventKind.SYNC_SKIPPED, "user@example.com",
                    "Sample write group", "SSO group sync did not add user@example.com to Sample write group: no free write"
                            + " seat (3 of 3). The user keeps read access.", Instant.parse("2026-11-07T00:00:00Z"),
                    List.of(UUID.randomUUID()));
            case UPSTREAM_ALERT -> new UpstreamAlertPayload(UpstreamAlertKind.DRIFT_HELD, UUID.randomUUID(),
                    UUID.randomUUID(), "Sample supplier", UUID.randomUUID(), UUID.randomUUID(), null,
                    List.of(new UpstreamAlertPayload.Entry("sample-supplied-service", "2.0.0", UpstreamDriftKind.NUMBERING_RESTART,
                            null, null, null)), 1, null, null, Instant.parse("2026-11-19T00:00:00Z"),
                    List.of(UUID.randomUUID()));
        };
    }

    /** A fully-populated {@link ReleaseRef} shared across the release/approval samples. */
    private static ReleaseRef sampleRelease() {
        return new ReleaseRef(
                UUID.randomUUID(), "v2.0", UUID.randomUUID(), "sample-service",
                ComponentType.COMPONENT, UUID.randomUUID(), "main",
                ReleaseLifecycle.GENERAL_AVAILABILITY, "0123abcd",
                "https://git.example.com/commit/0123abcd", "Sample commit message",
                "Sample User", "user@example.com", ComponentKind.GENERIC.name());
    }
}
