/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.ReleaseData;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.SbomComponentService.ResolvedBom;

/**
 * SAFE-36 u2 (REQ-3600, REQ-3601, REQ-3609): the reconcile acts on {@link SbomComponentService#reconcileRole}.
 * A BOM document ReARM stored without a BOM format is not a skip and not indexed, logs one INFO line and is
 * counted; the RETRY shapes keep the skip and today's WARN. Rigged as
 * {@code SbomComponentServiceSyntheticExclusionTest} (mocked collaborators, a {@code self} mock), with its
 * own log capture at INFO.
 */
class SbomComponentServiceNotAnalysableTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final DigestRecord OCI = new DigestRecord(DigestAlgorithm.SHA_256, "a".repeat(64), DigestScope.OCI_STORAGE);
	private static final DigestRecord ORIGINAL = new DigestRecord(DigestAlgorithm.SHA_256, "b".repeat(64), DigestScope.ORIGINAL_FILE);

	private SbomComponentService service;
	private SbomComponentService self;
	private SharedReleaseService sharedReleaseService;
	private ArtifactService artifactService;
	private ArtifactCanonicalMapRepository canonicalMapRepository;
	private CapturingAppender logs;
	private ReleaseData rd;

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		private Level previousLevel;
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
		List<LogEvent> naming(Level level, UUID artifact) {
			return events.stream().filter(e -> e.getLevel() == level
					&& e.getMessage().getFormattedMessage().contains(artifact.toString())).toList();
		}
	}

	private static CapturingAppender capture(Class<?> loggerClass) {
		CapturingAppender a = new CapturingAppender();
		a.start();
		org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(loggerClass);
		a.previousLevel = logger.getLevel();
		Configurator.setLevel(loggerClass.getName(), Level.INFO);
		logger.addAppender(a);
		return a;
	}

	private static void release(Class<?> loggerClass, CapturingAppender a) {
		org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(loggerClass);
		logger.removeAppender(a);
		Configurator.setLevel(loggerClass.getName(), a.previousLevel);
		a.stop();
	}

	@BeforeEach
	void setUp() {
		canonicalMapRepository = mock(ArtifactCanonicalMapRepository.class);
		ArtifactSbomComponentRepository artifactSbomComponentRepository = mock(ArtifactSbomComponentRepository.class);
		service = new SbomComponentService(mock(SbomComponentRepository.class), artifactSbomComponentRepository,
				mock(ReleaseArtifactIndexRepository.class), canonicalMapRepository,
				mock(SbomComponentSupportRepository.class), mock(SbomComponentSupportAuditRepository.class));
		self = mock(SbomComponentService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		artifactService = mock(ArtifactService.class);
		VariantService variantService = mock(VariantService.class);
		GetDeliverableService getDeliverableService = mock(GetDeliverableService.class);
		when(variantService.findBaseVariantForRelease(any())).thenReturn(Optional.empty());
		when(getDeliverableService.getDeliverableDataList(any())).thenReturn(List.of());
		ReflectionTestUtils.setField(service, "self", self);
		ReflectionTestUtils.setField(service, "sharedReleaseService", sharedReleaseService);
		ReflectionTestUtils.setField(service, "artifactService", artifactService);
		ReflectionTestUtils.setField(service, "rebomService", mock(RebomService.class));
		ReflectionTestUtils.setField(service, "variantService", variantService);
		ReflectionTestUtils.setField(service, "getDeliverableService", getDeliverableService);
		ReflectionTestUtils.setField(service, "getSourceCodeEntryService", mock(GetSourceCodeEntryService.class));
		// The reconcile asks first whether the release's own artifacts are scanned (TPF-307): these are.
		ComponentKindPolicy componentKindPolicy = mock(ComponentKindPolicy.class);
		when(componentKindPolicy.isScannableRelease(any(ReleaseData.class))).thenReturn(true);
		ReflectionTestUtils.setField(service, "componentKindPolicy", componentKindPolicy);
		when(artifactSbomComponentRepository.existsByCanonicalArtifactUuid(any())).thenReturn(false);
		when(self.parseAndUpsertArtifactSbomComponents(any(), any(), any())).thenReturn(true);

		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", UUID.randomUUID());
		when(sharedReleaseService.getReleaseData(rd.getUuid())).thenReturn(Optional.of(rd));

		logs = capture(SbomComponentService.class);
	}

	@AfterEach
	void tearDown() {
		release(SbomComponentService.class, logs);
	}

	private ArtifactData row(ArtifactType type, StoredIn storedIn, InternalBom internalBom, BomFormat format,
			DigestRecord... digests) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setOrg(ORG);
		ad.setType(type);
		ad.setStoredIn(storedIn);
		ad.setInternalBom(internalBom);
		ad.setBomFormat(format);
		ad.setDigestRecords(new LinkedHashSet<>(Arrays.asList(digests)));
		when(artifactService.getArtifactData(ad.getUuid())).thenReturn(Optional.of(ad));
		return ad;
	}

	/** r1, with its canonical mapped. */
	private ArtifactData analysed(UUID canonical) {
		ArtifactData ad = row(ArtifactType.BOM, StoredIn.REARM, new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE),
				BomFormat.CYCLONEDX);
		ArtifactCanonicalMap map = new ArtifactCanonicalMap();
		ReflectionTestUtils.setField(map, "canonicalArtifactUuid", canonical);
		when(canonicalMapRepository.findByArtifactUuid(ad.getUuid())).thenReturn(Optional.of(map));
		return ad;
	}

	private ArtifactData notAnalysable() {
		return row(ArtifactType.BOM, StoredIn.REARM, null, null, OCI, ORIGINAL);
	}

	private void lists(UUID... artifacts) {
		rd.setArtifacts(new LinkedList<>(List.of(artifacts)));
	}

	private record Rebuild(Map<UUID, ResolvedBom> resolved, boolean complete, int count) {}

	@SuppressWarnings("unchecked")
	private Rebuild rebuild() {
		ArgumentCaptor<Map<UUID, ResolvedBom>> resolved = ArgumentCaptor.forClass(Map.class);
		ArgumentCaptor<Boolean> complete = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Integer> count = ArgumentCaptor.forClass(Integer.class);
		verify(self).rebuildReleaseArtifactIndex(eq(rd.getUuid()), eq(ORG), resolved.capture(), complete.capture(),
				count.capture());
		return new Rebuild(resolved.getValue(), complete.getValue(), count.getValue());
	}

	@Test
	void a_aNotAnalysableDocumentAloneCompletesThePass() {
		ArtifactData r4 = notAnalysable();
		lists(r4.getUuid());

		assertEquals(0, service.reconcileReleaseSbomComponents(rd.getUuid()));

		verify(canonicalMapRepository, never()).findByArtifactUuid(r4.getUuid());
		verify(self, never()).parseAndUpsertArtifactSbomComponents(eq(r4), any(), any());
		Rebuild r = rebuild();
		assertTrue(r.resolved().isEmpty());
		assertTrue(r.complete());
		assertEquals(1, r.count());
		List<LogEvent> info = logs.naming(Level.INFO, r4.getUuid());
		assertEquals(1, info.size());
		assertTrue(info.get(0).getMessage().getFormattedMessage().contains("not inventory"));
		assertEquals(0, logs.naming(Level.WARN, r4.getUuid()).size());
	}

	@Test
	void b_anAnalysedBomBesideItIsTheWholeIndex() {
		UUID canonical = UUID.randomUUID();
		ArtifactData r1 = analysed(canonical);
		ArtifactData r4 = notAnalysable();
		lists(r1.getUuid(), r4.getUuid());

		assertEquals(0, service.reconcileReleaseSbomComponents(rd.getUuid()));

		verify(self, times(1)).parseAndUpsertArtifactSbomComponents(any(), any(), any());
		verify(self).parseAndUpsertArtifactSbomComponents(r1, canonical, ORG);
		Rebuild r = rebuild();
		assertEquals(Set.of(canonical), r.resolved().values().stream().map(ResolvedBom::canonical).collect(Collectors.toSet()));
		assertEquals(Set.of(r1.getUuid()), r.resolved().keySet());
		assertTrue(r.complete());
		assertEquals(1, r.count());
	}

	@Test
	void c_aBomWithAFormatAndNoInternalBomIsStillRetried() {
		ArtifactData r5 = row(ArtifactType.BOM, StoredIn.REARM, null, BomFormat.CYCLONEDX, OCI);
		lists(r5.getUuid());

		assertEquals(1, service.reconcileReleaseSbomComponents(rd.getUuid()));

		Rebuild r = rebuild();
		assertEquals(false, r.complete());
		assertEquals(0, r.count());
		assertEquals(1, logs.naming(Level.WARN, r5.getUuid()).size());
	}

	@Test
	void d_theCountIsPassedOnAnIncompletePassToo() {
		ArtifactData r4 = notAnalysable();
		ArtifactData r5 = row(ArtifactType.BOM, StoredIn.REARM, null, BomFormat.SPDX);
		lists(r4.getUuid(), r5.getUuid());

		assertEquals(1, service.reconcileReleaseSbomComponents(rd.getUuid()));

		Rebuild r = rebuild();
		assertEquals(false, r.complete());
		assertEquals(1, r.count());
	}

	@Test
	void e_anUnreadableRowIsStillASkip() {
		ArtifactData r4 = notAnalysable();
		lists(UUID.randomUUID(), r4.getUuid());

		assertEquals(1, service.reconcileReleaseSbomComponents(rd.getUuid()));

		assertEquals(1, rebuild().count());
	}

	@Test
	void f_onlyABomTypeRowIsLoggedAndCounted() {
		ArtifactData r8 = row(ArtifactType.VEX, StoredIn.REARM, null, null, OCI);
		ArtifactData r4 = notAnalysable();
		lists(r8.getUuid(), r4.getUuid());

		assertEquals(0, service.reconcileReleaseSbomComponents(rd.getUuid()));

		assertEquals(1, logs.naming(Level.INFO, r4.getUuid()).size());
		assertEquals(0, logs.naming(Level.INFO, r8.getUuid()).size());
		assertEquals(0, logs.naming(Level.WARN, r8.getUuid()).size());
		assertEquals(1, rebuild().count());
	}

	@Test
	void g_aFormatLessBomWithoutDigestRecordsIsRetried() {
		ArtifactData r4w = row(ArtifactType.BOM, StoredIn.REARM, null, null);
		lists(r4w.getUuid());

		assertEquals(1, service.reconcileReleaseSbomComponents(rd.getUuid()));

		Rebuild r = rebuild();
		assertEquals(false, r.complete());
		assertEquals(0, r.count());
		assertEquals(1, logs.naming(Level.WARN, r4w.getUuid()).size());
		assertEquals(0, logs.naming(Level.INFO, r4w.getUuid()).size());
	}

	@Test
	void h_anOriginalFileRecordIsNotAStoredFileRecord() {
		ArtifactData r4wo = row(ArtifactType.BOM, StoredIn.REARM, null, null, ORIGINAL);
		ArtifactData r4 = notAnalysable();
		lists(r4wo.getUuid(), r4.getUuid());

		assertEquals(1, service.reconcileReleaseSbomComponents(rd.getUuid()));

		assertEquals(1, logs.naming(Level.INFO, r4.getUuid()).size());
		assertEquals(0, logs.naming(Level.WARN, r4.getUuid()).size());
		assertEquals(1, logs.naming(Level.WARN, r4wo.getUuid()).size());
		assertEquals(0, logs.naming(Level.INFO, r4wo.getUuid()).size());
		assertEquals(1, rebuild().count());
	}

	@Test
	void i_twoDocumentsAreCountedAndExternalOrSyntheticRowsAreNot() {
		ArtifactData first = notAnalysable();
		ArtifactData second = notAnalysable();
		ArtifactData r7 = row(ArtifactType.BOM, StoredIn.EXTERNALLY, null, BomFormat.CYCLONEDX);
		ArtifactData r3 = row(ArtifactType.BOM, StoredIn.REARM, new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.SYNTHETIC),
				BomFormat.CYCLONEDX);
		lists(first.getUuid(), second.getUuid(), r7.getUuid(), r3.getUuid());

		assertEquals(0, service.reconcileReleaseSbomComponents(rd.getUuid()));

		verify(self).rebuildReleaseArtifactIndex(eq(rd.getUuid()), eq(ORG), any(), anyBoolean(), anyInt());
		Rebuild r = rebuild();
		assertTrue(r.complete());
		assertEquals(2, r.count());
	}
}
