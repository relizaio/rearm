/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import io.reliza.common.Utils;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationOutboxStatus;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;
import io.reliza.model.dto.notifications.AffectedRelease;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.notifications.NewVulnAffectsReleasesPayload;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload.ChangeType;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationState;

/**
 * TPF-210 test support: outbox events whose payloads carry known whole numbers (and the score
 * doubles), so the filter rows can compare every number key the event map exposes against a known
 * value. The events go through {@code Utils.OM.convertValue(payload, Map.class)}, as stored events
 * and {@link SyntheticEventTemplates#sampleEventForType} do. Shared by the CEL rows (T-325 to
 * T-327), the guard over the map (T-328) and the fan-out rows (T-329).
 */
public final class NumericEventPayloads {

    private NumericEventPayloads() {
    }

    /** RELEASE_SUBMISSION_CREATED with submissionVersion {@code version}. */
    public static NotificationOutboxEvent submission(int version) {
        return event(NotificationEventType.RELEASE_SUBMISSION_CREATED, new ReleaseSubmissionPayload(
                ReleaseShapedEvents.ref("GENERIC"), UUID.randomUUID(), PackageKind.FDA_PREMARKET,
                SubmissionState.FINAL, version, SubmissionActKind.FINALIZE));
    }

    /** RELEASE_TEA_PUBLISHED with teaCollectionVersion {@code collectionVersion} and teaChildrenPublished {@code children}. */
    public static NotificationOutboxEvent teaPublished(int collectionVersion, int children) {
        return event(NotificationEventType.RELEASE_TEA_PUBLISHED, new ReleaseTeaPublicationPayload(
                ReleaseShapedEvents.ref("GENERIC"), UUID.randomUUID(), TeaPublicationState.PUBLISHED,
                collectionVersion, TeaExposureState.PRIVATE,
                "https://tea.example.com/v1.0.0/componentRelease/" + UUID.randomUUID(), children));
    }

    /** RELEASE_BOM_DIFF with {@code added} added and {@code removed} removed components. */
    public static NotificationOutboxEvent bomDiff(int added, int removed) {
        return event(NotificationEventType.RELEASE_BOM_DIFF, new ReleaseBomDiffPayload(
                ReleaseShapedEvents.ref("GENERIC"), changes("added", added), changes("removed", removed)));
    }

    /** INSTANCE_DEPLOYMENT_CHANGED from revision {@code from} to revision {@code to}. */
    public static NotificationOutboxEvent deployment(int from, int to) {
        return event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, new InstanceDeploymentChangedPayload(
                new InstanceRef(UUID.randomUUID(), "demo.example.com", "Demo", "PRODUCTION", "STANDALONE_INSTANCE"),
                from, to, List.of(), List.of("CONVERGED"), NotificationSeverity.MEDIUM));
    }

    /** UPSTREAM_ALERT of kind SOURCE_FAILING with {@code total} and {@code failures}, no entries. */
    public static NotificationOutboxEvent sourceFailing(int total, int failures) {
        return event(NotificationEventType.UPSTREAM_ALERT, new UpstreamAlertPayload(UpstreamAlertKind.SOURCE_FAILING,
                UUID.randomUUID(), UUID.randomUUID(), "Supplier", UUID.randomUUID(), UUID.randomUUID(), null,
                List.of(), total, failures, "connection refused", Instant.parse("2026-11-22T00:00:00Z"),
                List.of()));
    }

    /** UPSTREAM_ALERT of kind DRIFT_ADAPTED with one entry from depth {@code before} to depth {@code after}. */
    public static NotificationOutboxEvent driftAdapted(int before, int after) {
        return event(NotificationEventType.UPSTREAM_ALERT, new UpstreamAlertPayload(UpstreamAlertKind.DRIFT_ADAPTED,
                UUID.randomUUID(), UUID.randomUUID(), "Supplier", UUID.randomUUID(), UUID.randomUUID(), null,
                List.of(new UpstreamAlertPayload.Entry("supplied-service", "2.0.0", UpstreamDriftKind.NUMBERING_RESTART,
                        before, after, null)),
                1, null, null, Instant.parse("2026-11-22T00:00:00Z"), List.of()));
    }

    /** NEW_VULN_AFFECTS_RELEASES of severity CRITICAL with the given scores. */
    public static NotificationOutboxEvent newVuln(double cvss, double epss) {
        return newVuln(NotificationSeverity.CRITICAL, cvss, epss);
    }

    /**
     * TPF-223: NEW_VULN_AFFECTS_RELEASES of the given severity with the given scores; a null score is
     * left out of the payload, as for a vulnerability that has none.
     */
    public static NotificationOutboxEvent newVuln(NotificationSeverity severity, Double cvss, Double epss) {
        return event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, new NewVulnAffectsReleasesPayload(
                "CVE-2026-0001", List.of(), cvss, "CVSS:3.1/AV:N", epss, Boolean.FALSE, "1.0.1",
                severity, null,
                List.of(new AffectedRelease(UUID.randomUUID(), "myapp", "v1.0", "main",
                        ReleaseLifecycle.ASSEMBLED, List.of()))));
    }

    /** TPF-223: NEW_VULN_AFFECTS_RELEASES of severity CRITICAL without a CVSS or an EPSS score. */
    public static NotificationOutboxEvent newVulnWithoutScores() {
        return newVuln(NotificationSeverity.CRITICAL, null, null);
    }

    /** VULNERABILITY_RECORD_UPDATED with the given EPSS scores. */
    public static NotificationOutboxEvent epssSpiked(double oldEpss, double newEpss) {
        return event(NotificationEventType.VULNERABILITY_RECORD_UPDATED, new VulnerabilityRecordUpdatedPayload(
                "CVE-2026-0002", ChangeType.EPSS_SPIKED, NotificationSeverity.HIGH, NotificationSeverity.HIGH,
                oldEpss, newEpss, Boolean.FALSE, List.of()));
    }

    /** The events of T-325 and T-326 together: they fill the number keys the samples leave null. */
    public static List<NotificationOutboxEvent> all() {
        return List.of(submission(3), teaPublished(3, 2), bomDiff(2, 1), deployment(4, 5),
                sourceFailing(9, 6), driftAdapted(1, 2));
    }

    private static List<BomComponentChange> changes(String prefix, int n) {
        return IntStream.range(0, n)
                .mapToObj(i -> new BomComponentChange("pkg:npm/" + prefix + "-" + i + "@1.0." + i, "1.0." + i))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static NotificationOutboxEvent event(NotificationEventType type, Object payload) {
        NotificationOutboxEvent event = new NotificationOutboxEvent();
        event.setUuid(UUID.randomUUID());
        event.setOrg(UUID.randomUUID());
        event.setEventType(type);
        event.setStatus(NotificationOutboxStatus.PENDING);
        event.setOccurredAt(ZonedDateTime.now());
        event.setDedupKey("tpf210:" + type + ":" + UUID.randomUUID());
        event.setRecordData(Utils.OM.convertValue(payload, Map.class));
        return event;
    }
}
