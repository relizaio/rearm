/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.reliza.exceptions.PinnedBytesException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomScoreException;
import io.reliza.exceptions.SbomScoreException.SbomScoreErrorReason;
import io.reliza.model.ArtifactData;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseFdaCheck;
import io.reliza.model.ReleaseFdaCheckState;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.service.readiness.CheckReportReader;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessFixtures;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessService;
import io.reliza.service.readiness.ReadinessSeverity;
import io.reliza.service.readiness.rules.EngineCheckRule;
import reactor.core.publisher.Mono;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-197 4.4: the FDA check of a release over mocks: which head, the pinned bytes read as pinned (the real
 * {@link ReleaseSbomChecks} over mocked storage), the engine's errors, the release-SBOM rows without verbs, and the
 * relationship row without its pointer to the missing-information document.
 */
class ReleaseFdaCheckServiceTest {

	ReleaseSbomService releaseSbomService;
	ArtifactService artifactService;
	SharedArtifactService sharedArtifactService;
	RebomService rebomService;
	GetComponentService getComponentService;
	ReadinessService readinessService;
	ReleaseFdaCheckService service;
	ReleaseData rd;
	ComponentData cd;

	@BeforeEach
	void rig() {
		releaseSbomService = mock(ReleaseSbomService.class);
		artifactService = mock(ArtifactService.class);
		sharedArtifactService = mock(SharedArtifactService.class);
		rebomService = mock(RebomService.class);
		getComponentService = mock(GetComponentService.class);
		readinessService = ReadinessFixtures.service();
		ReleaseSbomChecks checks = new ReleaseSbomChecks();
		ReflectionTestUtils.setField(checks, "artifactService", artifactService);
		ReflectionTestUtils.setField(checks, "sharedArtifactService", sharedArtifactService);
		service = new ReleaseFdaCheckService();
		ReflectionTestUtils.setField(service, "releaseSbomService", releaseSbomService);
		ReflectionTestUtils.setField(service, "releaseSbomChecks", checks);
		ReflectionTestUtils.setField(service, "rebomService", rebomService);
		ReflectionTestUtils.setField(service, "readinessService", readinessService);
		ReflectionTestUtils.setField(service, "getComponentService", getComponentService);
		cd = new ComponentData();
		cd.setUuid(UUID.randomUUID());
		cd.setOrg(UUID.randomUUID());
		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", cd.getOrg());
		ReflectionTestUtils.setField(rd, "component", cd.getUuid());
		when(getComponentService.getComponentData(cd.getUuid())).thenReturn(Optional.of(cd));
	}

	static String resource(String name) {
		try (InputStream in = ReleaseFdaCheckServiceTest.class.getResourceAsStream("/readiness/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Heads named {@code names}; each has one version whose pin is answered. */
	void heads(String... names) {
		when(releaseSbomService.profileNames(rd.getUuid())).thenReturn(List.of(names));
	}

	/** The pin of {@code name} over {@code bytes}, stored as pinned in the release's organization. */
	ReleaseSbomRef pinned(String name, byte[] bytes) throws Exception {
		ReleaseSbomRef pin = new ReleaseSbomRef(UUID.randomUUID(), 2, Utils.bytesToHexSha256(bytes), UUID.randomUUID());
		ArtifactData row = new ArtifactData();
		ReflectionTestUtils.setField(row, "uuid", pin.artifact());
		row.setOrg(rd.getOrg());
		when(releaseSbomService.latestPin(rd.getUuid(), name)).thenReturn(Optional.of(pin));
		when(artifactService.getArtifactDataByVersion(pin.artifact(), pin.version())).thenReturn(Optional.of(row));
		when(sharedArtifactService.downloadRawArtifact(row)).thenReturn(Mono.just(ResponseEntity.ok(bytes)));
		return pin;
	}

	ReleaseSbomRef pinned(String name, String text) throws Exception {
		return pinned(name, text.getBytes(StandardCharsets.UTF_8));
	}

	static String fixture() {
		return resource("fixture-keyless-2.cdx.json");
	}

	static String fixtureReport() {
		return resource("fixture-keyless-report-2.json");
	}

	ReleaseFdaCheck checkFixture(String document, String report) throws Exception {
		heads("default");
		pinned("default", document);
		when(rebomService.scoreBom(any(), any())).thenReturn(report);
		return service.check(rd, null);
	}

	// ---- (a) no head

	@Test
	void aNoHeadIsNoReleaseSbom() throws Exception {
		heads();
		ReleaseFdaCheck c = service.check(rd, null);
		assertEquals(ReleaseFdaCheckState.NO_RELEASE_SBOM, c.state());
		assertEquals(ReleaseFdaCheckService.NO_RELEASE_SBOM_TEXT, c.message());
		assertEquals(List.of(), c.profiles());
		assertNull(c.profileName());
		assertNull(c.readiness());
		assertNull(c.releaseSbom());
		assertEquals(List.of(), c.notes());
		verify(rebomService, never()).scoreBom(any(), any());
		verify(artifactService, never()).getArtifactDataByVersion(any(), any(Integer.class));
	}

	@Test
	void aAHeadWithoutAVersionIsNoReleaseSbom() throws Exception {
		heads("default");
		when(releaseSbomService.latestPin(rd.getUuid(), "default")).thenReturn(Optional.empty());
		ReleaseFdaCheck c = service.check(rd, null);
		assertEquals(ReleaseFdaCheckState.NO_RELEASE_SBOM, c.state());
		assertEquals(ReleaseFdaCheckService.NO_RELEASE_SBOM_TEXT, c.message());
		verify(rebomService, never()).scoreBom(any(), any());
	}

	// ---- (b) which head

	@Test
	void bDefaultIsCheckedWhenNoNameIsGiven() throws Exception {
		heads("default", "fda-recipe");
		pinned("default", fixture());
		pinned("fda-recipe", fixture());
		when(rebomService.scoreBom(any(), any())).thenReturn(fixtureReport());
		ReleaseFdaCheck c = service.check(rd, null);
		assertEquals("default", c.profileName());
		assertEquals(List.of("default", "fda-recipe"), c.profiles());
		verify(releaseSbomService).latestPin(rd.getUuid(), "default");
		verify(releaseSbomService, never()).latestPin(rd.getUuid(), "fda-recipe");
	}

	@Test
	void bTheFirstByNameWithoutDefaultAndANamedOne() throws Exception {
		heads("alpha", "beta");
		ReleaseSbomRef alpha = pinned("alpha", fixture());
		ReleaseSbomRef beta = pinned("beta", fixture() + " ");
		when(rebomService.scoreBom(any(), any())).thenReturn(fixtureReport());
		ReleaseFdaCheck first = service.check(rd, null);
		assertEquals("alpha", first.profileName());
		assertEquals(alpha, first.releaseSbom());
		ReleaseFdaCheck named = service.check(rd, "beta");
		assertEquals("beta", named.profileName());
		assertEquals(beta, named.releaseSbom());
		assertEquals(List.of("alpha", "beta"), named.profiles());
	}

	@Test
	void bAnUnknownNameIsNoReleaseSbomWithTheList() throws Exception {
		heads("alpha", "beta");
		ReleaseFdaCheck c = service.check(rd, "gamma");
		assertEquals(ReleaseFdaCheckState.NO_RELEASE_SBOM, c.state());
		assertEquals(ReleaseFdaCheckService.NO_RELEASE_SBOM_TEXT, c.message());
		assertEquals(List.of("alpha", "beta"), c.profiles());
		assertNull(c.profileName(), "a name that is no head is not echoed (threat model T-5)");
		verify(releaseSbomService, never()).latestPin(any(), any());
		verify(rebomService, never()).scoreBom(any(), any());
	}

	// ---- (c) the pinned bytes, as pinned

	void assertUnreadable() throws Exception {
		ReleaseFdaCheck c = service.check(rd, null);
		assertEquals(ReleaseFdaCheckState.UNREADABLE, c.state());
		assertEquals(ReleaseFdaCheckService.UNREADABLE_TEXT, c.message());
		assertEquals("default", c.profileName());
		assertNull(c.readiness());
		assertNull(c.releaseSbom());
		verify(rebomService, never()).scoreBom(any(), any());
	}

	@Test
	void cAMissingRowIsUnreadable() throws Exception {
		heads("default");
		ReleaseSbomRef pin = pinned("default", fixture());
		when(artifactService.getArtifactDataByVersion(pin.artifact(), pin.version())).thenReturn(Optional.empty());
		try (FaultLogCapture capture = new FaultLogCapture(ReleaseFdaCheckService.class)) {
			assertUnreadable();
			var errors = capture.events().stream().filter(ev -> ev.getLevel() == Level.ERROR
					&& ev.getMessage().getFormattedMessage().contains("could not be read as pinned")).toList();
			assertEquals(1, errors.size(), errors.toString());
			assertTrue(errors.get(0).getThrown() instanceof PinnedBytesException,
					String.valueOf(errors.get(0).getThrown()));
		}
	}

	@Test
	void cAFailedReadIsUnreadable() throws Exception {
		heads("default");
		pinned("default", fixture());
		when(sharedArtifactService.downloadRawArtifact(any())).thenReturn(Mono.error(new IllegalStateException("down")));
		assertUnreadable();
	}

	@Test
	void cBytesThatAreNotThePinsAreUnreadable() throws Exception {
		heads("default");
		ReleaseSbomRef pin = pinned("default", fixture());
		when(releaseSbomService.latestPin(rd.getUuid(), "default")).thenReturn(Optional.of(
				new ReleaseSbomRef(pin.serial(), pin.version(), "00".repeat(32), pin.artifact())));
		assertUnreadable();
	}

	@Test
	void cARowOfAnotherOrganizationIsUnreadableBeforeAnyByteIsRead() throws Exception {
		heads("default");
		ReleaseSbomRef pin = pinned("default", fixture());
		ArtifactData other = new ArtifactData();
		ReflectionTestUtils.setField(other, "uuid", pin.artifact());
		other.setOrg(UUID.randomUUID());
		when(artifactService.getArtifactDataByVersion(pin.artifact(), pin.version())).thenReturn(Optional.of(other));
		assertUnreadable();
		verify(sharedArtifactService, never()).downloadRawArtifact(any());
	}

	// ---- (d), (e) the engine

	@Test
	void dAnEngineErrorLeavesAsItIs() throws Exception {
		heads("default");
		pinned("default", fixture());
		SbomScoreException tooLarge = new SbomScoreException(SbomScoreErrorReason.INPUT_TOO_LARGE, "too large");
		when(rebomService.scoreBom(any(), any())).thenThrow(tooLarge);
		SbomScoreException thrown = assertThrows(SbomScoreException.class, () -> service.check(rd, null));
		assertSame(tooLarge, thrown);
	}

	@Test
	void eAReportWithoutTheFdaProfileIsTextR() throws Exception {
		String noFda = "{\"reportVersion\":1,\"engine\":{\"name\":\"rearm-cli\",\"version\":\"1\"},\"profiles\":"
				+ "[{\"key\":\"other\",\"verdict\":\"READY\",\"score\":1,\"checks\":[]}]}";
		RelizaException e = assertThrows(RelizaException.class, () -> checkFixture(fixture(), noFda));
		assertEquals(ReleaseFdaCheckService.REPORT_UNREADABLE_TEXT, e.getMessage());
	}

	@Test
	void eANonJsonReportIsTextR() throws Exception {
		try (FaultLogCapture capture = new FaultLogCapture(ReleaseFdaCheckService.class)) {
			RelizaException e = assertThrows(RelizaException.class, () -> checkFixture(fixture(), "not json"));
			assertEquals(ReleaseFdaCheckService.REPORT_UNREADABLE_TEXT, e.getMessage());
			var errors = capture.events().stream().filter(ev -> ev.getLevel() == Level.ERROR
					&& ev.getMessage().getFormattedMessage().contains("the engine's report cannot be read")).toList();
			assertEquals(1, errors.size(), errors.toString());
			assertTrue(errors.get(0).getThrown() instanceof IllegalArgumentException,
					String.valueOf(errors.get(0).getThrown()));
		}
		RelizaException array = assertThrows(RelizaException.class, () -> checkFixture(fixture(), "[1,2]"));
		assertEquals(ReleaseFdaCheckService.REPORT_UNREADABLE_TEXT, array.getMessage());
	}

	// ---- (f) to (i) the rows

	@Test
	void fAStampedDocumentAnswersElevenRows() throws Exception {
		ReleaseFdaCheck c = checkFixture(fixture(), fixtureReport());
		assertEquals(ReleaseFdaCheckState.CHECKED, c.state());
		assertNull(c.message());
		assertEquals(ReadinessService.RELEASE_SBOM_RULES, c.readiness().rows().stream().map(ReadinessRow::rule).toList());
		assertEquals(List.of(), c.notes());
		assertEquals("NOT_READY", c.verdict());
		assertEquals(66, c.score());
		assertEquals("rearm-cli 26.10.17", c.checker());
		assertTrue(null != c.ranAt());
	}

	@Test
	void fAnUnstampedDocumentAnswersTenRowsAndTheNote() throws Exception {
		String unstamped = fixture().replace("reliza:support:unidentifiedComponents", "reliza:support:other");
		ReleaseFdaCheck c = checkFixture(unstamped, fixtureReport());
		List<String> ten = new ArrayList<>(ReadinessService.RELEASE_SBOM_RULES);
		ten.remove("VENDORED_UNDESCRIBED");
		assertEquals(ten, c.readiness().rows().stream().map(ReadinessRow::rule).toList());
		assertEquals(List.of(ReleaseFdaCheckService.VENDORED_NOT_CHECKED_TEXT), c.notes());
		assertFalse(c.readiness().rows().stream().anyMatch(r -> ReadinessOutcome.ERROR == r.outcome()));
	}

	@Test
	void gEveryVerbIsNullAlsoForAFailingSupplierRow() throws Exception {
		ReleaseFdaCheck c = checkFixture(fixture(), fixtureReport());
		ReadinessRow supplier = c.readiness().rows().stream().filter(r -> "SBOM_SUPPLIER".equals(r.rule())).findFirst()
				.orElseThrow();
		assertEquals(ReadinessOutcome.FAIL, supplier.outcome());
		for (ReadinessRow r : c.readiness().rows()) assertNull(r.verb(), r.rule());
		// control: the rule itself gives the verb on the same check
		ReadinessRow ruleRow = readinessService.evaluate(contextOf(fixture(), fixtureReport()),
				ReadinessService.RELEASE_SBOM_RULES).rows().stream().filter(r -> "SBOM_SUPPLIER".equals(r.rule()))
				.findFirst().orElseThrow();
		assertEquals("ADD_SUPPLIERS", ruleRow.verb());
	}

	@Test
	void hTheRuleSetVersionIsTheConstant() throws Exception {
		assertEquals(ReadinessService.RULE_SET_VERSION, checkFixture(fixture(), fixtureReport()).readiness()
				.ruleSetVersion());
	}

	@Test
	void iRebomScoresExactlyThePinnedBytesOnce() throws Exception {
		String pinnedText = fixture();
		checkFixture(pinnedText, fixtureReport());
		verify(rebomService, times(1)).scoreBom(eq(pinnedText), eq(List.of("fda-premarket")));
		verifyNoMoreInteractions(rebomService);
		verify(releaseSbomService, never()).ensureVersion(any(), anyString(), any(), any(), any(), any());
	}

	// ---- (j) the relationship REVIEW row without its pointer (F-2)

	static String withInferredLinks(int links) {
		ObjectNode doc = (ObjectNode) Utils.OM.readTree(fixture());
		((ArrayNode) doc.get("components")).addObject().put("type", "library").put("bom-ref", "holder")
				.put("name", "holder").put("purl", "pkg:npm/holder@1.0.0").putArray("properties").addObject()
				.put("name", SupportBomInjector.DEPENDENCIES_INFERRED_PROPERTY).put("value", String.valueOf(links));
		return Utils.OM.writeValueAsString(doc);
	}

	/** The fixture with the metadata count of linked orphans 0: inferredDependencyLinks 0, not null. */
	static String withOrphanCountZero() {
		ObjectNode doc = (ObjectNode) Utils.OM.readTree(fixture());
		((ArrayNode) doc.get("metadata").get("properties")).addObject()
				.put("name", SupportBomInjector.ORPHAN_COMPONENTS_LINKED_PROPERTY).put("value", "0");
		return Utils.OM.writeValueAsString(doc);
	}

	/** The context the service builds for {@code document} scored as {@code report}. */
	ReadinessContext contextOf(String document, String report) {
		ObjectNode body = ReleaseSbomChecks.checkReportBody(new ReleaseSbomRef(UUID.randomUUID(), 1, "ab".repeat(32),
				UUID.randomUUID()), Utils.OM.readTree(document), Utils.OM.readTree(report), rd.getOrg(),
				"2026-12-01T10:00:00Z");
		return new ReadinessContext(rd, cd, null, CheckReportReader.read(ReleaseFdaCheckService.CHECK_PROFILE, Utils.OM.writeValueAsBytes(body)), 0, null,
				List.of());
	}

	@Test
	void jTheRelationshipReviewRowDropsTheMissingInformationPointer() throws Exception {
		String report = ReadinessFixtures.report("READY", 100, null);
		String document = withInferredLinks(2);
		ReleaseFdaCheck c = checkFixture(document, report);
		ReadinessRow rel = c.readiness().rows().stream().filter(r -> "SBOM_RELATIONSHIP".equals(r.rule()))
				.findFirst().orElseThrow();
		assertEquals(ReadinessSeverity.REVIEW, rel.severity());
		assertEquals(ReadinessOutcome.FAIL, rel.outcome());
		assertEquals(2, rel.count());
		String full = EngineCheckRule.inferredLinksText("Dependency relationships", 2);
		assertTrue(full.endsWith(EngineCheckRule.REVIEW_INFERRED_LINKS), "control: the rule's text has the pointer");
		assertEquals(full.substring(0, full.length() - EngineCheckRule.REVIEW_INFERRED_LINKS.length()), rel.text());
		assertFalse(rel.text().endsWith(EngineCheckRule.REVIEW_INFERRED_LINKS));
		assertFalse(rel.text().contains("missing-information"));
		// every other row's text is the rule's own
		List<ReadinessRow> own = readinessService.evaluate(contextOf(document, report),
				ReadinessService.RELEASE_SBOM_RULES).rows();
		assertEquals(own.size(), c.readiness().rows().size());
		for (int i = 0; i < own.size(); i++) {
			ReadinessRow mine = c.readiness().rows().get(i);
			assertEquals(own.get(i).rule(), mine.rule());
			if (!"SBOM_RELATIONSHIP".equals(mine.rule())) assertEquals(own.get(i).text(), mine.text(), mine.rule());
			else assertEquals(full, own.get(i).text(), "control: the rule's row keeps the pointer");
		}
	}

	@Test
	void jWithoutInferredLinksTheRelationshipRowIsTheRulesOwn() throws Exception {
		String report = ReadinessFixtures.report("READY", 100, null);
		List<String> documents = List.of(withOrphanCountZero(), fixture());
		List<Integer> links = Arrays.asList(0, null);
		for (int k = 0; k < documents.size(); k++) {
			String document = documents.get(k);
			assertEquals(links.get(k), contextOf(document, report).check().inferredDependencyLinks());
			ReleaseFdaCheck c = checkFixture(document, report);
			ReadinessRow rel = c.readiness().rows().stream().filter(r -> "SBOM_RELATIONSHIP".equals(r.rule()))
					.findFirst().orElseThrow();
			ReadinessRow own = readinessService.evaluate(contextOf(document, report),
					ReadinessService.RELEASE_SBOM_RULES).rows().stream()
					.filter(r -> "SBOM_RELATIONSHIP".equals(r.rule())).findFirst().orElseThrow();
			assertEquals(own, rel);
			assertEquals(ReadinessOutcome.PASS, rel.outcome());
		}
	}
}
