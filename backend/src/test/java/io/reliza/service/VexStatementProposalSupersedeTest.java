/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * What the proposal service does with the several rows its dedupe finders return, with the
 * repository as a double: every row is looked at whatever happens to the one before it (a row
 * that vanished, or that reads closed under the lock, passes over), the rows are taken in the
 * order found, the saved row is the one read under the lock, and the create path refuses a
 * missing target before it reads anything.
 */
class VexStatementProposalSupersedeTest {

    private VexStatementProposalRepository repo;
    private VexStatementProposalService svc;

    @BeforeEach
    void setUp() {
        repo = mock(VexStatementProposalRepository.class);
        svc = new VexStatementProposalService(repo);
        svc.auditService = mock(AuditService.class);
        when(repo.save(any(VexStatementProposal.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repo.findById(any(UUID.class))).thenReturn(Optional.empty());
    }

    private static VexStatementProposalData proposal(UUID org, UUID artifact, UUID target, String location) {
        return VexStatementProposalData.createVexStatementProposalData(
            org, artifact, SourceFormat.OPENVEX, "h1", "{}", AnalysisScope.RELEASE, target,
            location, "pkg:maven/x/y@1.2.3", LocationType.PURL,
            "CVE-2026-1", List.of(), FindingType.VULNERABILITY,
            AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
            "details", VulnerabilitySeverity.MEDIUM, List.of(), null, null, List.of(),
            null, null, null);
    }

    private static VexStatementProposal row(ProposalStatus status) {
        VexStatementProposalData d = proposal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "L1");
        d.setStatus(status);
        VexStatementProposal e = new VexStatementProposal();
        e.setUuid(d.getUuid());
        e.setRecordData(d.toRecordData());
        return e;
    }

    private static ProposalStatus statusOf(VexStatementProposal e) {
        return VexStatementProposalData.dataFromRecord(e).getStatus();
    }

    private static final UUID ORG = UUID.randomUUID();
    private static final UUID ARTIFACT = UUID.randomUUID();
    private static final UUID TARGET = UUID.randomUUID();

    private void found(List<VexStatementProposal> rows) {
        when(repo.findForDedupe(ORG.toString(), ARTIFACT.toString(), "h1", AnalysisScope.RELEASE.name(),
            TARGET.toString())).thenReturn(rows);
    }

    private List<VexStatementProposal> saved() {
        ArgumentCaptor<VexStatementProposal> captor = ArgumentCaptor.forClass(VexStatementProposal.class);
        verify(repo, atLeast(0)).save(captor.capture());
        return captor.getAllValues();
    }

    /** A row whose lock read finds nothing is passed over; the rows after it are still taken. */
    @Test
    void aRowThatVanishedBeforeTheLockDoesNotStopTheRowsAfterIt() throws Exception {
        VexStatementProposal gone = row(ProposalStatus.PENDING);
        VexStatementProposal next = row(ProposalStatus.PENDING);
        found(List.of(gone, next));
        when(repo.findByIdWriteLocked(gone.getUuid())).thenReturn(Optional.empty());
        when(repo.findByIdWriteLocked(next.getUuid())).thenReturn(Optional.of(next));

        svc.markSuperseded(ORG, ARTIFACT, "h1", AnalysisScope.RELEASE, TARGET, WhoUpdated.getTestWhoUpdated());

        List<VexStatementProposal> saved = saved();
        assertEquals(1, saved.size());
        assertEquals(next.getUuid(), saved.get(0).getUuid());
        assertEquals(ProposalStatus.SUPERSEDED, statusOf(saved.get(0)));
    }

    /** A row that reads closed under the lock is passed over; the rows after it are still taken. */
    @Test
    void aRowClosedUnderTheLockDoesNotStopTheRowsAfterIt() throws Exception {
        VexStatementProposal closedByThen = row(ProposalStatus.PENDING);
        VexStatementProposal closedRead = row(ProposalStatus.ACCEPTED);
        closedRead.setUuid(closedByThen.getUuid());
        VexStatementProposal next = row(ProposalStatus.PENDING);
        found(List.of(closedByThen, next));
        when(repo.findByIdWriteLocked(closedByThen.getUuid())).thenReturn(Optional.of(closedRead));
        when(repo.findByIdWriteLocked(next.getUuid())).thenReturn(Optional.of(next));

        svc.markSuperseded(ORG, ARTIFACT, "h1", AnalysisScope.RELEASE, TARGET, WhoUpdated.getTestWhoUpdated());

        List<VexStatementProposal> saved = saved();
        assertEquals(1, saved.size());
        assertEquals(next.getUuid(), saved.get(0).getUuid());
    }

    /** A row that reads closed in the finder's list is passed over without a lock; the rows after it are taken. */
    @Test
    void aRowClosedInTheFindersListIsNotLockedAndDoesNotStopTheRowsAfterIt() throws Exception {
        VexStatementProposal closed = row(ProposalStatus.REJECTED);
        VexStatementProposal next = row(ProposalStatus.PENDING);
        found(List.of(closed, next));
        when(repo.findByIdWriteLocked(next.getUuid())).thenReturn(Optional.of(next));

        svc.markSuperseded(ORG, ARTIFACT, "h1", AnalysisScope.RELEASE, TARGET, WhoUpdated.getTestWhoUpdated());

        verify(repo, never()).findByIdWriteLocked(closed.getUuid());
        List<VexStatementProposal> saved = saved();
        assertEquals(List.of(next.getUuid()), saved.stream().map(VexStatementProposal::getUuid).toList());
    }

    /** The rows are locked and saved in the order found, each saved as the row read under its lock. */
    @Test
    void theRowsAreTakenInTheOrderFoundAndSavedAsReadUnderTheLock() throws Exception {
        VexStatementProposal first = row(ProposalStatus.PENDING);
        VexStatementProposal second = row(ProposalStatus.PENDING);
        VexStatementProposal third = row(ProposalStatus.PENDING);
        found(List.of(first, second, third));
        VexStatementProposal firstLocked = row(ProposalStatus.PENDING);
        firstLocked.setUuid(first.getUuid());
        when(repo.findByIdWriteLocked(first.getUuid())).thenReturn(Optional.of(firstLocked));
        when(repo.findByIdWriteLocked(second.getUuid())).thenReturn(Optional.of(second));
        when(repo.findByIdWriteLocked(third.getUuid())).thenReturn(Optional.of(third));

        svc.markSuperseded(ORG, ARTIFACT, "h1", AnalysisScope.RELEASE, TARGET, WhoUpdated.getTestWhoUpdated());

        InOrder order = inOrder(repo);
        order.verify(repo).findByIdWriteLocked(first.getUuid());
        order.verify(repo).save(firstLocked);
        order.verify(repo).findByIdWriteLocked(second.getUuid());
        order.verify(repo).save(second);
        order.verify(repo).findByIdWriteLocked(third.getUuid());
        order.verify(repo).save(third);
        for (VexStatementProposal s : saved()) {
            VexStatementProposalData d = VexStatementProposalData.dataFromRecord(s);
            assertEquals(ProposalStatus.SUPERSEDED, d.getStatus());
            assertNotNull(d.getActedAt());
        }
    }

    /** No rows found: nothing is locked and nothing is saved. */
    @Test
    void noRowsFoundTouchesNothing() throws Exception {
        found(List.of());

        svc.markSuperseded(ORG, ARTIFACT, "h1", AnalysisScope.RELEASE, TARGET, WhoUpdated.getTestWhoUpdated());

        verify(repo, never()).findByIdWriteLocked(any());
        verify(repo, never()).save(any(VexStatementProposal.class));
    }

    /** createProposal refuses a missing scope or scope uuid itself, before it reads or writes anything. */
    @Test
    void createProposalRefusesAMissingTargetBeforeReadingAnything() {
        VexStatementProposalData noScope = proposal(ORG, ARTIFACT, TARGET, "L1");
        noScope.setScope(null);
        VexStatementProposalData noTarget = proposal(ORG, ARTIFACT, TARGET, "L1");
        noTarget.setScopeUuid(null);

        IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class,
            () -> svc.createProposal(noScope, WhoUpdated.getTestWhoUpdated()));
        IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class,
            () -> svc.createProposal(noTarget, WhoUpdated.getTestWhoUpdated()));

        assertTrue(e1.getMessage().contains("scope"));
        assertTrue(e2.getMessage().contains("scope"));
        verify(repo, never()).findForDedupeAtLocation(any(), any(), any(), any(), any(), any(), any());
        verify(repo, never()).save(any(VexStatementProposal.class));
    }

    /** markSuperseded with only the scope missing, and with only the scope uuid missing, is refused. */
    @Test
    void markSupersededRefusesEitherMissingPartOfTheTarget() {
        assertThrows(IllegalArgumentException.class, () -> svc.markSuperseded(ORG, ARTIFACT, "h1", null, TARGET,
            WhoUpdated.getTestWhoUpdated()));
        assertThrows(IllegalArgumentException.class, () -> svc.markSuperseded(ORG, ARTIFACT, "h1",
            AnalysisScope.RELEASE, null, WhoUpdated.getTestWhoUpdated()));
        verify(repo, never()).findForDedupe(any(), any(), any(), any(), any());
    }

    /**
     * createProposal's finder gets every part of the key from the data, the location included, even a null one, and
     * the finding id (FDAW-211 / FDAW-175 3.5).
     */
    @Test
    void createProposalReadsWithEveryPartOfItsKey() throws Exception {
        VexStatementProposalData d = proposal(ORG, ARTIFACT, TARGET, null);

        svc.createProposal(d, WhoUpdated.getTestWhoUpdated());

        verify(repo).findForDedupeAtLocation(ORG.toString(), ARTIFACT.toString(), "h1",
            AnalysisScope.RELEASE.name(), TARGET.toString(), null, "CVE-2026-1");
        verify(repo, never()).findForDedupe(any(), any(), any(), any(), any());
        assertEquals(List.of(d.getUuid()), saved().stream().map(VexStatementProposal::getUuid).toList());
    }
}
