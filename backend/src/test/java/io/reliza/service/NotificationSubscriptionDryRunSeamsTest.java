/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Integration;
import io.reliza.model.IntegrationData;
import io.reliza.model.IntegrationData.IntegrationType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSubscriptionStatus;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.notifications.EvaluationMode;
import io.reliza.model.dto.notifications.NotificationSubscriptionData;
import io.reliza.model.dto.notifications.NotificationSubscriptionData.FilterConfig;
import io.reliza.model.dto.notifications.NotificationSubscriptionData.RouteConfig;
import io.reliza.repositories.IntegrationRepository;
import io.reliza.repositories.NotificationChannelGroupRepository;
import io.reliza.repositories.NotificationSubscriptionRepository;

/**
 * TPF-223 mutation round: the save-time dry run of a subscription filter, asked on its own with a
 * recording evaluator in place of the real one. What it hands the evaluator (the expression exactly
 * as stored, the filter's own mode, a sample of each selected type for the subscription's
 * organization, in the order of the types), when it asks nothing, what it refuses with, that it
 * stops at the first type that fails, and that a refusal saves nothing. The private method is read
 * directly for the inputs the public path keeps out before it (a null or empty list of types).
 */
class NotificationSubscriptionDryRunSeamsTest {

    private static final List<NotificationEventType> TYPES = List.of(NotificationEventType.RELEASE_BOM_DIFF,
            NotificationEventType.NEW_VULN_AFFECTS_RELEASES, NotificationEventType.APPROVAL_REQUESTED);

    private NotificationSubscriptionRepository subRepo;
    private IntegrationRepository integrationRepo;
    private NotificationCelEvaluator celEvaluator;
    private NotificationSubscriptionService service;

    @BeforeEach
    void wire() throws Exception {
        subRepo = mock(NotificationSubscriptionRepository.class);
        integrationRepo = mock(IntegrationRepository.class);
        celEvaluator = mock(NotificationCelEvaluator.class);
        when(subRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new NotificationSubscriptionService();
        inject("subscriptionRepo", subRepo);
        inject("integrationRepo", integrationRepo);
        inject("channelGroupRepo", mock(NotificationChannelGroupRepository.class));
        inject("auditService", mock(AuditService.class));
        inject("celEvaluator", celEvaluator);
        inject("teamService", mock(TeamService.class));
    }

    static Stream<Arguments> modes() {
        return Stream.of(Arguments.of(EvaluationMode.PRESET, EvaluationMode.PRESET),
                Arguments.of(EvaluationMode.ADVANCED, EvaluationMode.ADVANCED),
                Arguments.of(null, EvaluationMode.PRESET));
    }

    @ParameterizedTest(name = "filter mode {0} is evaluated as {1}")
    @MethodSource("modes")
    void everyTypeIsEvaluatedInTheFiltersOwnModeWithTheStoredExpression(EvaluationMode filterMode,
            EvaluationMode evaluatedAs) throws Exception {
        UUID org = UUID.randomUUID();
        String expression = "  event.cvssScore >= 7  ";
        dryRun(org, new FilterConfig(filterMode, null, expression), TYPES);

        ArgumentCaptor<String> cel = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<EvaluationMode> mode = ArgumentCaptor.forClass(EvaluationMode.class);
        ArgumentCaptor<NotificationOutboxEvent> sample = ArgumentCaptor.forClass(NotificationOutboxEvent.class);
        verify(celEvaluator, times(TYPES.size())).evaluate(cel.capture(), mode.capture(), sample.capture());
        assertEquals(List.of(expression, expression, expression), cel.getAllValues());
        assertEquals(List.of(evaluatedAs, evaluatedAs, evaluatedAs), mode.getAllValues());
        List<NotificationEventType> seen = new ArrayList<>();
        for (NotificationOutboxEvent e : sample.getAllValues()) {
            assertEquals(org, e.getOrg());
            assertNotNull(e.getRecordData());
            seen.add(e.getEventType());
        }
        assertEquals(TYPES, seen);
    }

    @Test
    void theFirstTypeThatFailsIsNamedAndTheWalkStopsThere() throws Exception {
        doThrow(new RelizaException("first boom")).when(celEvaluator).evaluate(any(), any(),
                argThat(e -> e != null
                        && e.getEventType() == NotificationEventType.NEW_VULN_AFFECTS_RELEASES));
        doThrow(new RelizaException("second boom")).when(celEvaluator).evaluate(any(), any(),
                argThat(e -> e != null
                        && e.getEventType() == NotificationEventType.APPROVAL_REQUESTED));
        RelizaException e = assertThrows(RelizaException.class,
                () -> dryRun(UUID.randomUUID(), new FilterConfig(EvaluationMode.PRESET, null, "event.x > 1"), TYPES));
        assertEquals("The filter cannot be evaluated against NEW_VULN_AFFECTS_RELEASES events: first boom."
                + " Adjust the filter or remove NEW_VULN_AFFECTS_RELEASES from this subscription's event types.",
                e.getMessage());
        verify(celEvaluator, times(2)).evaluate(any(), any(), any());
    }

    @Test
    void aFailureThatIsNotAnEvaluationErrorIsRefusedTheSameWay() throws Exception {
        doThrow(new IllegalStateException("kaboom")).when(celEvaluator).evaluate(any(), any(), any());
        for (EvaluationMode mode : EvaluationMode.values()) {
            RelizaException e = assertThrows(RelizaException.class,
                    () -> dryRun(UUID.randomUUID(), new FilterConfig(mode, null, "event.x > 1"), TYPES));
            assertEquals("The filter cannot be evaluated against RELEASE_BOM_DIFF events: kaboom."
                    + " Adjust the filter or remove RELEASE_BOM_DIFF from this subscription's event types.",
                    e.getMessage());
        }
    }

    @Test
    void nothingIsEvaluatedWithoutAFilterAnExpressionOrTypes() throws Exception {
        UUID org = UUID.randomUUID();
        assertDoesNotThrow(() -> dryRun(org, null, TYPES));
        for (String blank : new String[] { null, "", " ", "\t\n " }) {
            assertDoesNotThrow(() -> dryRun(org, new FilterConfig(EvaluationMode.ADVANCED, null, blank), TYPES));
            assertDoesNotThrow(() -> dryRun(org, new FilterConfig(EvaluationMode.PRESET, null, blank), TYPES));
        }
        FilterConfig real = new FilterConfig(EvaluationMode.ADVANCED, null, "event.cvssScore >= 7");
        assertDoesNotThrow(() -> dryRun(org, real, null));
        assertDoesNotThrow(() -> dryRun(org, real, List.of()));
        verifyNoInteractions(celEvaluator);
    }

    @Test
    void withoutAnEvaluatorNothingIsAskedAndNothingFails() throws Exception {
        inject("celEvaluator", null);
        for (EvaluationMode mode : EvaluationMode.values()) {
            assertDoesNotThrow(() -> dryRun(UUID.randomUUID(), new FilterConfig(mode, null, "event.cvssScore >= 7"), TYPES));
        }
        verifyNoInteractions(celEvaluator);
    }

    /** Through the public save: the evaluator is asked once per type, for both modes, and a refusal saves nothing. */
    @ParameterizedTest(name = "mode {0}")
    @MethodSource("modes")
    void aSaveAsksOncePerTypeAndARefusalSavesNothing(EvaluationMode filterMode, EvaluationMode evaluatedAs)
            throws Exception {
        UUID org = UUID.randomUUID();
        UUID channel = channelInOrg(org);
        FilterConfig filter = new FilterConfig(filterMode, null, "event.cvssScore >= 7");
        service.upsertSubscription(null, seed(org, channel, filter), WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), "t"));
        ArgumentCaptor<NotificationOutboxEvent> samples = ArgumentCaptor.forClass(NotificationOutboxEvent.class);
        verify(celEvaluator, times(TYPES.size())).evaluate(any(), eq(evaluatedAs), samples.capture());
        assertEquals(TYPES, samples.getAllValues().stream().map(NotificationOutboxEvent::getEventType).toList());
        for (NotificationOutboxEvent sample : samples.getAllValues()) {
            assertEquals(org, sample.getOrg());
        }
        verify(subRepo, times(1)).save(any());

        doThrow(new RelizaException("no")).when(celEvaluator).evaluate(any(), any(), any());
        assertThrows(RelizaException.class, () -> service.upsertSubscription(null, seed(org, channel, filter),
                WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), "t")));
        verify(subRepo, times(1)).save(any());
    }

    // ---------- helpers ----------

    private void dryRun(UUID org, FilterConfig filter, List<NotificationEventType> types) throws Exception {
        Method m = NotificationSubscriptionService.class.getDeclaredMethod("dryRunFilterAgainstEventTypes", UUID.class,
                FilterConfig.class, List.class);
        m.setAccessible(true);
        try {
            m.invoke(service, org, filter, types);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
    }

    private static NotificationSubscriptionData seed(UUID org, UUID channel, FilterConfig filter) {
        return new NotificationSubscriptionData(org, null, "dry run seams", NotificationSubscriptionStatus.ACTIVE,
                TYPES, filter, List.of(new RouteConfig(null, null, null, List.of(channel))), null, null);
    }

    private UUID channelInOrg(UUID org) {
        UUID channelUuid = UUID.randomUUID();
        Integration channel = new Integration();
        channel.setUuid(channelUuid);
        IntegrationData data = new IntegrationData();
        data.setUuid(channelUuid);
        data.setIdentifier(channelUuid.toString());
        data.setOrg(org);
        data.setName("dry-run-channel");
        data.setType(IntegrationType.SLACK);
        data.setIsEnabled(Boolean.TRUE);
        data.setSecret("ENC:stub");
        data.setParameters(new HashMap<>());
        channel.setRecordData(Utils.dataToRecord(data));
        when(integrationRepo.findById(channelUuid)).thenReturn(Optional.of(channel));
        return channelUuid;
    }

    private void inject(String field, Object value) throws Exception {
        java.lang.reflect.Field f = NotificationSubscriptionService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(service, value);
    }
}
