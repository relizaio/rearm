/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.notifications.AffectedComponent;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.UpdateStatus;
import io.reliza.model.dto.notifications.AffectedRelease;
import io.reliza.model.dto.notifications.NewVulnAffectsReleasesPayload;
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.PackageKind;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload.ChangeType;

/**
 * Covers the happy path of each event type's activation surface plus the
 * deserialization-failure path. The CEL surface (every field name a
 * customer can reference) is the public API of the builder — these tests
 * pin the names so a typo refactor breaks loudly.
 */
class EventActivationMapBuilderTest {

    private final EventActivationMapBuilder builder = new EventActivationMapBuilder();

    @Test
    void newVulnAffectsReleasesExposesAllPayloadFields() {
        UUID releaseUuid = UUID.randomUUID();
        NewVulnAffectsReleasesPayload payload = new NewVulnAffectsReleasesPayload(
                "CVE-2025-12345",
                List.of("GHSA-aaaa-bbbb-cccc"),
                9.8,
                "CVSS:3.1/AV:N/...",
                0.92,
                Boolean.TRUE,
                "2.17.1",
                NotificationSeverity.CRITICAL,
                new AffectedComponent("pkg:maven/...", "log4j-core", "2.14.1"),
                List.of(new AffectedRelease(
                        releaseUuid, "myapp", "v2.0", "main",
                        ReleaseLifecycle.GENERAL_AVAILABILITY,
                        List.of("prod-us", "prod-eu"))));

        Map<String, Object> activation = builder.buildForEvent(
                eventOf(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, payload));

        Map<String, Object> event = castEvent(activation);
        assertEquals("NEW_VULN_AFFECTS_RELEASES", event.get("type"));
        assertEquals("CVE-2025-12345", event.get("vulnPrimaryId"));
        assertEquals(List.of("GHSA-aaaa-bbbb-cccc"), event.get("aliases"));
        assertEquals(9.8, event.get("cvssScore"));
        assertEquals(0.92, event.get("epssScore"));
        assertEquals(Boolean.TRUE, event.get("kevListed"));
        assertEquals("2.17.1", event.get("fixVersion"));
        assertEquals("CRITICAL", event.get("severity"));

        @SuppressWarnings("unchecked")
        Map<String, Object> component = (Map<String, Object>) event.get("affectedComponent");
        assertEquals("log4j-core", component.get("name"));
        assertEquals("2.14.1", component.get("version"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> releases = (List<Map<String, Object>>) event.get("affectedReleases");
        assertEquals(1, releases.size());
        Map<String, Object> r = releases.get(0);
        assertEquals(releaseUuid.toString(), r.get("uuid"));
        assertEquals("myapp", r.get("component"));
        assertEquals("v2.0", r.get("version"));
        assertEquals("GENERAL_AVAILABILITY", r.get("lifecycle"));
        assertEquals(List.of("prod-us", "prod-eu"), r.get("deployedEnvs"));
    }

    @Test
    void vulnerabilityRecordUpdatedSurfacesNewSeverityAsEventSeverity() {
        VulnerabilityRecordUpdatedPayload payload = new VulnerabilityRecordUpdatedPayload(
                "CVE-2025-99999",
                ChangeType.SEVERITY_BUMPED,
                NotificationSeverity.MEDIUM,
                NotificationSeverity.CRITICAL,
                null,
                null,
                Boolean.FALSE,
                List.of());

        Map<String, Object> activation = builder.buildForEvent(
                eventOf(NotificationEventType.VULNERABILITY_RECORD_UPDATED, payload));

        Map<String, Object> event = castEvent(activation);
        assertEquals("SEVERITY_BUMPED", event.get("changeType"));
        assertEquals("MEDIUM", event.get("oldSeverity"));
        assertEquals("CRITICAL", event.get("newSeverity"));
        // Cross-type uniformity: filters reading event.severity see the
        // post-change severity for VULNERABILITY_RECORD_UPDATED.
        assertEquals("CRITICAL", event.get("severity"));
    }

    @Test
    void vexStateChangedExposesPayloadFields() {
        UUID releaseUuid = UUID.randomUUID();
        VexStateChangedPayload payload = new VexStateChangedPayload(
                "CVE-2025-77777",
                releaseUuid,
                "pkg:maven/foo/bar@1.0",
                "affected",
                "not_affected");

        Map<String, Object> activation = builder.buildForEvent(
                eventOf(NotificationEventType.VEX_STATE_CHANGED, payload));

        Map<String, Object> event = castEvent(activation);
        assertEquals("CVE-2025-77777", event.get("vulnPrimaryId"));
        assertEquals(releaseUuid.toString(), event.get("releaseUuid"));
        assertEquals("affected", event.get("oldState"));
        assertEquals("not_affected", event.get("newState"));
    }

    @Test
    void commonFieldsAlwaysPresentRegardlessOfPayload() {
        NotificationOutboxEvent ev = new NotificationOutboxEvent();
        ev.setOrg(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        ev.setEventType(NotificationEventType.NEW_VULN_AFFECTS_RELEASES);
        ev.setDedupKey("test-dedup");
        ev.setOccurredAt(ZonedDateTime.parse("2026-05-26T10:00:00Z"));
        ev.setRecordData(null); // no payload

        Map<String, Object> activation = builder.buildForEvent(ev);
        Map<String, Object> event = castEvent(activation);

        // Type-specific keys absent because recordData is null …
        assertFalse(event.containsKey("vulnPrimaryId"),
                "Type-specific keys should be absent when payload is missing");
        // … but the common surface is always populated.
        assertEquals("NEW_VULN_AFFECTS_RELEASES", event.get("type"));
        assertEquals("00000000-0000-0000-0000-000000000001", event.get("org"));
        assertEquals("test-dedup", event.get("dedupKey"));
        assertTrue(((String) event.get("occurredAt")).startsWith("2026-05-26"));
    }

    @Test
    void deserializationFailureLeavesEventMapMinimal() {
        // Payload has an invalid enum value for 'severity'. Jackson can't
        // coerce "NOT_A_SEVERITY_VALUE" into the NotificationSeverity enum,
        // so convertValue throws — builder's deserialize() catches, logs,
        // returns null, and the populator early-returns. The 'event' map
        // gets only the common fields. (Note: Jackson DOES auto-coerce
        // many type mismatches — int → string for example — so we
        // deliberately use an enum-value mismatch as the trigger.)
        Map<String, Object> garbage = new HashMap<>();
        garbage.put("severity", "NOT_A_SEVERITY_VALUE");

        NotificationOutboxEvent ev = new NotificationOutboxEvent();
        ev.setOrg(UUID.randomUUID());
        ev.setEventType(NotificationEventType.NEW_VULN_AFFECTS_RELEASES);
        ev.setRecordData(garbage);

        Map<String, Object> activation = builder.buildForEvent(ev);
        Map<String, Object> event = castEvent(activation);

        // Common fields populated …
        assertNotNull(event.get("type"));
        // … type-specific fields absent (deserialize() returned null and
        // the populator early-returned).
        assertFalse(event.containsKey("affectedComponent"));
        assertFalse(event.containsKey("affectedReleases"));
    }

    /** TPF-158 row 6: event.componentKind is on the CEL surface of every release-shaped type. */
    @Test
    void releaseEventsExposeComponentKind() {
        for (NotificationEventType type : ReleaseShapedEvents.TYPES) {
            Object payload = ReleaseShapedEvents.payload(type, ReleaseShapedEvents.ref("BOARD_DOCUMENT"));
            Map<String, Object> event = castEvent(builder.buildForEvent(eventOf(type, payload)));
            assertEquals("BOARD_DOCUMENT", event.get("componentKind"), "componentKind on " + type);
        }
    }

    /** TPF-158 row 7: an absent kind is the empty string, never an omitted key. */
    @Test
    void componentKindIsEmptyWhenAbsent() {
        Map<String, Object> fromRecord = castEvent(builder.buildForEvent(eventOf(
                NotificationEventType.RELEASE_CREATED,
                new ReleaseCreatedPayload(ReleaseShapedEvents.ref(null), false))));
        assertEquals("", fromRecord.get("componentKind"));

        Map<String, Object> olderRelease = new HashMap<>();
        olderRelease.put("releaseUuid", UUID.randomUUID().toString());
        olderRelease.put("version", "v2.0");
        Map<String, Object> olderPayload = new HashMap<>();
        olderPayload.put("release", olderRelease);
        olderPayload.put("scheduled", false);
        NotificationOutboxEvent ev = new NotificationOutboxEvent();
        ev.setOrg(UUID.randomUUID());
        ev.setEventType(NotificationEventType.RELEASE_CREATED);
        ev.setOccurredAt(ZonedDateTime.now());
        ev.setRecordData(olderPayload);
        Map<String, Object> fromOlderRow = castEvent(builder.buildForEvent(ev));
        assertTrue(fromOlderRow.containsKey("componentKind"), "the key is present even on an older payload");
        assertEquals("", fromOlderRow.get("componentKind"));
        assertEquals("v2.0", fromOlderRow.get("version"));
    }

    /** TPF-158 row 5: the back-compat constructor yields null; Jackson binds the canonical one. */
    @Test
    void releaseRefBackCompatConstructorAndJacksonBinding() {
        assertNull(ReleaseShapedEvents.ref(null).componentKind());

        Map<String, Object> map = new HashMap<>();
        map.put("releaseUuid", UUID.randomUUID().toString());
        map.put("version", "v1.0");
        map.put("componentKind", "BOARD_DOCUMENT");
        ReleaseRef read = Utils.OM.convertValue(map, ReleaseRef.class);
        assertEquals("BOARD_DOCUMENT", read.componentKind());
        assertEquals("v1.0", read.version());

        map.remove("componentKind");
        assertNull(Utils.OM.convertValue(map, ReleaseRef.class).componentKind());
    }

    // ---------- TPF-210 T-328: the map holds only types the engine compares ----------

    /**
     * Guard: every container in the map of every event type is a map with String keys or a list,
     * and every leaf is null, a String, a Boolean, a Long or a Double. A key that brings an
     * Integer (or any other number type) past {@code celValue} fails here with its path.
     */
    @Test
    void everyEventMapHoldsOnlyTypesTheEngineCompares() {
        List<NotificationOutboxEvent> events = new ArrayList<>();
        for (NotificationEventType type : NotificationEventType.values()) {
            events.add(SyntheticEventTemplates.sampleEventForType(UUID.randomUUID(), type));
        }
        events.addAll(NumericEventPayloads.all());
        for (NotificationOutboxEvent ev : events) {
            assertTypesTheEngineCompares(builder.buildForEvent(ev).get("event"),
                    ev.getEventType() + ": event");
        }
    }

    @Test
    void celValueTurnsWholeNumbersIntoLongsAndCopies() {
        Map<String, Object> nested = new HashMap<>();
        nested.put("n", 1);
        nested.put("none", null);
        List<Object> listWithNull = new ArrayList<>(List.of((short) 3, Map.of("n", 1)));
        listWithNull.add(null);
        Map<String, Object> raw = new HashMap<>();
        raw.put("int", 7);
        raw.put("short", (short) 8);
        raw.put("byte", (byte) 9);
        raw.put("ints", List.of(1, 2));
        raw.put("maps", List.of(Map.of("n", 1)));
        raw.put("nested", Collections.unmodifiableMap(nested));
        raw.put("mixed", Collections.unmodifiableList(listWithNull));
        raw.put("null", null);
        raw.put("string", "s");
        raw.put("bool", Boolean.TRUE);
        raw.put("long", 10L);
        raw.put("double", 2.5);
        Map<String, Object> input = Collections.unmodifiableMap(raw);
        Map<String, Object> before = new HashMap<>(input);

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) EventActivationMapBuilder.celValue(input);

        assertEquals(7L, out.get("int"));
        assertEquals(8L, out.get("short"));
        assertEquals(9L, out.get("byte"));
        assertEquals(List.of(1L, 2L), out.get("ints"));
        assertEquals(List.of(Map.of("n", 1L)), out.get("maps"));
        Map<String, Object> expectedNested = new HashMap<>();
        expectedNested.put("n", 1L);
        expectedNested.put("none", null);
        assertEquals(expectedNested, out.get("nested"));
        List<Object> expectedMixed = new ArrayList<>(List.of(3L, Map.of("n", 1L)));
        expectedMixed.add(null);
        assertEquals(expectedMixed, out.get("mixed"));
        assertTrue(out.containsKey("null"));
        assertNull(out.get("null"));
        assertEquals("s", out.get("string"));
        assertEquals(Boolean.TRUE, out.get("bool"));
        assertEquals(10L, out.get("long"));
        assertEquals(2.5, out.get("double"));
        assertEquals(before, input, "the input is not written into");
        assertEquals(Integer.valueOf(1), nested.get("n"), "nested input maps are not written into");
        assertEquals(Short.valueOf((short) 3), listWithNull.get(0), "nested input lists are not written into");
        assertNull(EventActivationMapBuilder.celValue(null));
    }

    @SuppressWarnings("unchecked")
    private static void assertTypesTheEngineCompares(Object v, String path) {
        if (v instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                assertInstanceOf(String.class, e.getKey(), path + " has a key that is not a String");
                assertTypesTheEngineCompares(e.getValue(), path + "." + e.getKey());
            }
            return;
        }
        if (v instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                assertTypesTheEngineCompares(list.get(i), path + "[" + i + "]");
            }
            return;
        }
        assertTrue(null == v || v instanceof String || v instanceof Boolean || v instanceof Long
                || v instanceof Double, () -> path + " is a " + v.getClass().getName()
                        + "; the engine compares only String, Boolean, Long and Double leaves");
    }

    // ---------- helpers ----------

    @SuppressWarnings("unchecked")
    @Test
    void instanceDeploymentExposesInstanceStatusesAndSeverity() {
        UUID instUuid = UUID.randomUUID();
        UUID compUuid = UUID.randomUUID();
        InstanceDeploymentChangedPayload payload = new InstanceDeploymentChangedPayload(
                new InstanceRef(instUuid, "test.relizahub.com", "test", "PRODUCTION", "STANDALONE_INSTANCE"),
                4, 5,
                List.of(new InstanceDeploymentItem(ComponentType.PRODUCT, "Reliza", "reliza",
                        UpdateStatus.CONVERGED, "26.02.4.14", null, null, compUuid, UUID.randomUUID())),
                List.of("CONVERGED"),
                NotificationSeverity.MEDIUM);

        Map<String, Object> event = castEvent(builder.buildForEvent(
                eventOf(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, payload)));

        assertEquals("INSTANCE_DEPLOYMENT_CHANGED", event.get("type"));
        assertEquals("MEDIUM", event.get("severity"));
        // statuses MUST be a List<String> so a customer CEL `in` matches (not raw enums).
        assertTrue(event.get("statuses") instanceof List, "statuses must be a list for CEL `in`");
        assertEquals(List.of("CONVERGED"), event.get("statuses"));

        @SuppressWarnings("unchecked")
        Map<String, Object> inst = (Map<String, Object>) event.get("instance");
        assertNotNull(inst);
        assertEquals("test.relizahub.com", inst.get("uri"));
        assertEquals("PRODUCTION", inst.get("environment"));
        assertEquals(instUuid.toString(), inst.get("uuid"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) event.get("items");
        assertEquals(1, items.size());
        assertEquals("PRODUCT", items.get(0).get("componentType"));
        assertEquals("CONVERGED", items.get(0).get("status"));
        assertEquals("26.02.4.14", items.get(0).get("version"));
    }

    /**
     * FDAW-8 (FDAW-1 F-1 item 2): the CEL values of a submission event after the state rename,
     * which the release note declares: FINAL replaces ACTIVE, CANCELLED replaces WITHDRAWN.
     */
    @Test
    void releaseSubmissionCreatedExposesTheFinalStateAndTheAct() {
        UUID releaseUuid = UUID.randomUUID();
        UUID submission = UUID.randomUUID();
        ReleaseSubmissionPayload payload = new ReleaseSubmissionPayload(submissionRelease(releaseUuid), submission,
                PackageKind.FDA_PREMARKET, SubmissionState.FINAL, 1, SubmissionActKind.FINALIZE);

        Map<String, Object> event = castEvent(builder.buildForEvent(
                eventOf(NotificationEventType.RELEASE_SUBMISSION_CREATED, payload)));

        assertEquals("RELEASE_SUBMISSION_CREATED", event.get("type"));
        assertEquals("FINAL", event.get("submissionState"));
        assertEquals("FINALIZE", event.get("submissionAct"));
        assertEquals("FDA_PREMARKET", event.get("submissionKind"));
        assertEquals(1L, event.get("submissionVersion"));
        assertEquals(submission.toString(), event.get("submission"));
        assertEquals(releaseUuid.toString(), event.get("releaseUuid"));
    }

    @Test
    void releaseSubmissionWithdrawnExposesTheCancelledStateAndTheCancelledAct() {
        UUID releaseUuid = UUID.randomUUID();
        ReleaseSubmissionPayload payload = new ReleaseSubmissionPayload(submissionRelease(releaseUuid),
                UUID.randomUUID(), PackageKind.FDA_PREMARKET, SubmissionState.CANCELLED, 2,
                SubmissionActKind.CANCEL);

        Map<String, Object> event = castEvent(builder.buildForEvent(
                eventOf(NotificationEventType.RELEASE_SUBMISSION_WITHDRAWN, payload)));

        assertEquals("RELEASE_SUBMISSION_WITHDRAWN", event.get("type"));
        assertEquals("CANCELLED", event.get("submissionState"));
        assertEquals("CANCEL", event.get("submissionAct"));
        assertEquals(2L, event.get("submissionVersion"));
        assertEquals(releaseUuid.toString(), event.get("releaseUuid"));
    }

    private static ReleaseRef submissionRelease(UUID releaseUuid) {
        return new ReleaseRef(releaseUuid, "1.4.2", UUID.randomUUID(), "widget", ComponentType.PRODUCT,
                UUID.randomUUID(), "main", ReleaseLifecycle.ASSEMBLED, null, null, null, null, null);
    }

    private NotificationOutboxEvent eventOf(NotificationEventType type, Object payload) {
        NotificationOutboxEvent ev = new NotificationOutboxEvent();
        ev.setOrg(UUID.randomUUID());
        ev.setEventType(type);
        ev.setOccurredAt(ZonedDateTime.now());
        // Round-trip through Map.class — sufficient for our payloads
        // (records / nested records of scalars + lists). Avoids needing
        // a TypeReference and the Jackson-3 (tools.jackson.*) import surface.
        ev.setRecordData(Utils.OM.convertValue(payload, Map.class));
        return ev;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castEvent(Map<String, Object> activation) {
        return (Map<String, Object>) activation.get("event");
    }
}
