/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.TeaPublicationService.Commit;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * FDAW-72 rows 1 to 3, 5 (a, b) and 11 (REQ-115, REQ-116, REQ-121): a fault in a cascade child's publish serves
 * {@link TeaPublicationService#PUBLISH_FAULT_DETAIL}, by either route (the cascade's own catch, or the refusal
 * {@code publishCore} wraps), in every mode of the act, and is logged once at ERROR with the exception; a business
 * message is served as raised. On the rig of {@code TeaPublicationPreviewChildrenTest}.
 */
class TeaPublicationCascadeFaultTest extends TeaPublicationServiceTestBase {

	private static final String D = TeaPublicationService.PUBLISH_FAULT_DETAIL;

	private TeaPublicationService proxy;

	@BeforeEach
	void wireProxy() {
		proxy = spy(service);
		ReflectionTestUtils.setField(service, "self", proxy);
	}

	// ---------------------------------------------------------------- helpers

	/** A component release of a new COMPONENT resolving to the organization's profile, publishable. */
	private ReleaseData child(String name) {
		ComponentData cd = component(name, ComponentType.COMPONENT);
		resolutions.put(cd.getUuid(), resolvedFromOrg(profile(TeaVisibility.PRIVATE)));
		ReleaseData rd = release(cd, ReleaseLifecycle.ASSEMBLED, List.of(inventoryBom));
		documents.put(rd.getUuid(), bom("pkg:generic/" + name + "@1"));
		return rd;
	}

	/** A product over {@code children} whose profile publishes its components with it. */
	private ReleaseData product(List<ReleaseData> children) {
		TeaProfileData p = profile(TeaVisibility.PRIVATE);
		p.setProductComponents(TeaProductComponents.PUBLISH_WITH_PRODUCT);
		return productOver("platform", resolvedFromOrg(p), children.stream().map(ReleaseData::getUuid).toList());
	}

	private static String label(ReleaseData x, String name) {
		return name + " 1.2.3 (" + x.getUuid() + ")";
	}

	private UUID pub(ReleaseData x) {
		return service.getPublicationOfRelease(x.getUuid()).orElseThrow().getUuid();
	}

	/** Stub A, route 1: the child's profile resolution throws. */
	private void resolutionThrows(ReleaseData x, RuntimeException a) {
		UUID broken = x.getComponent();
		doThrow(a).when(resolver)
				.resolveForComponent(argThat((ComponentData cd) -> null != cd && broken.equals(cd.getUuid())));
	}

	/** Stub B, route 2: the child's commit throws inside {@code publishCore}'s try. */
	private void commitThrows(ReleaseData x, Exception b) throws RelizaException {
		UUID release = x.getUuid();
		doThrow(b).when(proxy).commitPublication(any(), argThat((Commit c) -> null != c && release.equals(c.release())),
				any());
	}

	/** Stub C: the child's fresh read throws a business exception into the cascade's own catch. */
	private void readFreshThrows(ReleaseData x, RelizaException c) throws RelizaException {
		doThrow(c).when(proxy).readFresh(x.getUuid());
	}

	private static List<Level> levels(List<LogEvent> events) {
		return events.stream().map(LogEvent::getLevel).toList();
	}

	private static void assertOneErrorWith(List<LogEvent> hits, Throwable thrown, UUID child, String marker) {
		assertEquals(1, hits.size(), String.valueOf(levels(hits)));
		assertEquals(Level.ERROR, hits.get(0).getLevel());
		assertSame(thrown, hits.get(0).getThrown());
		String message = hits.get(0).getMessage().getFormattedMessage();
		assertTrue(message.contains(child.toString()), message);
		assertFalse(message.contains(marker), message);
	}

	private static long count(String haystack, String needle) {
		return StringUtils.countMatches(haystack, needle);
	}

	// ---------------------------------------------------------------- row 1

	@Test
	void aPublishServesTheConstantForAFaultByEitherRouteAndABusinessMessageAsRaised() throws Exception {
		ReleaseData alpha = child("alpha");
		ReleaseData bravo = child("bravo");
		ReleaseData charlie = child("charlie");
		ReleaseData delta = child("delta");
		ReleaseData echo = child("echo");
		ReleaseData golf = child("golf");
		ReleaseData p = product(List.of(alpha, bravo, charlie, delta, echo, golf));
		String ma = FaultLogCapture.marker();
		String mb = FaultLogCapture.marker();
		String mc = FaultLogCapture.marker();
		String md = FaultLogCapture.marker();
		RuntimeException a = new RuntimeException(ma);
		IllegalStateException b = new IllegalStateException(mb);
		resolutionThrows(bravo, a);
		commitThrows(charlie, b);
		readFreshThrows(delta, new RelizaException("business " + mc));
		commitThrows(echo, new RelizaException("business " + md));

		TeaPublishResult r;
		List<LogEvent> hitsA;
		List<LogEvent> hitsB;
		List<LogEvent> hitsC;
		List<LogEvent> hitsD;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class)) {
			r = publishRelease(p.getUuid(), TeaPublishMode.PUBLISH);
			hitsA = capture.hits(ma);
			hitsB = capture.hits(mb);
			hitsC = capture.hits(mc);
			hitsD = capture.hits(md);
		}

		// (a) the lines, compared whole
		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(
				new TeaChildPublishResult(alpha.getUuid(), "alpha", "1.2.3", TeaChildOutcome.PUBLISHED, null, null, pub(alpha)),
				new TeaChildPublishResult(bravo.getUuid(), "bravo", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, D, null),
				new TeaChildPublishResult(charlie.getUuid(), "charlie", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, "Release " + label(charlie, "charlie") + ": " + D, null),
				new TeaChildPublishResult(delta.getUuid(), "delta", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, "business " + mc, null),
				new TeaChildPublishResult(echo.getUuid(), "echo", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED,
						"Release " + label(echo, "echo") + ": publishing on TEA failed: business " + md, null),
				new TeaChildPublishResult(golf.getUuid(), "golf", "1.2.3", TeaChildOutcome.PUBLISHED, null, null, pub(golf))),
				r.children());
		for (ReleaseData refused : List.of(bravo, charlie, delta, echo)) {
			assertTrue(service.getPublicationOfRelease(refused.getUuid()).isEmpty(), String.valueOf(refused.getUuid()));
		}

		// (b) no fault text served; the business texts and the constant are
		String served = FaultLogCapture.served(r);
		assertTrue(!served.contains(ma) && !served.contains(mb) && served.contains(mc) && served.contains(md)
				&& served.contains(D), served);

		// (c) each fault once at ERROR with its exception; a business message logged as today
		assertOneErrorWith(hitsA, a, bravo.getUuid(), ma);
		assertOneErrorWith(hitsB, b, charlie.getUuid(), mb);
		assertEquals(List.of(Level.ERROR), levels(hitsC));
		assertEquals(List.of(Level.ERROR, Level.WARN), levels(hitsD));
		assertNotNull(hitsD.get(0).getThrown());
		assertTrue(hitsD.get(1).getMessage().getFormattedMessage().contains(md));
	}

	// ---------------------------------------------------------------- row 2

	@Test
	void aRepublishServesTheConstantAndKeepsEachHead() throws Exception {
		ReleaseData alpha = child("alpha");
		ReleaseData bravo = child("bravo");
		ReleaseData charlie = child("charlie");
		ReleaseData golf = child("golf");
		ReleaseData p = product(List.of(alpha, bravo, charlie, golf));

		TeaPublishResult r0 = publishRelease(p.getUuid(), TeaPublishMode.PUBLISH);
		assertEquals(List.of(TeaChildOutcome.PUBLISHED, TeaChildOutcome.PUBLISHED, TeaChildOutcome.PUBLISHED,
				TeaChildOutcome.PUBLISHED), r0.children().stream().map(TeaChildPublishResult::outcome).toList());

		// the control: a healthy re-publish
		TeaPublishResult r1 = publishRelease(p.getUuid(), TeaPublishMode.REPUBLISH);
		assertEquals(4, r1.children().size());
		for (int i = 0; i < 4; i++) {
			assertNotEquals(TeaChildOutcome.REFUSED, r1.children().get(i).outcome());
			assertEquals(r0.children().get(i).publication(), r1.children().get(i).publication());
		}

		String ma = FaultLogCapture.marker();
		String mb = FaultLogCapture.marker();
		RuntimeException a = new RuntimeException(ma);
		IllegalStateException b = new IllegalStateException(mb);
		resolutionThrows(bravo, a);
		commitThrows(charlie, b);
		TeaPublishResult r2;
		List<LogEvent> hitsA;
		List<LogEvent> hitsB;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class)) {
			r2 = publishRelease(p.getUuid(), TeaPublishMode.REPUBLISH);
			hitsA = capture.hits(ma);
			hitsB = capture.hits(mb);
		}

		assertEquals(List.of(r1.children().get(0),
				new TeaChildPublishResult(bravo.getUuid(), "bravo", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, D, r1.children().get(1).publication()),
				new TeaChildPublishResult(charlie.getUuid(), "charlie", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, "Release " + label(charlie, "charlie") + ": " + D,
						r1.children().get(2).publication()),
				r1.children().get(3)), r2.children());
		String served = FaultLogCapture.served(r2);
		assertTrue(!served.contains(ma) && !served.contains(mb) && served.contains(D), served);
		assertEquals(List.of(Level.ERROR), levels(hitsA));
		assertSame(a, hitsA.get(0).getThrown());
		assertEquals(List.of(Level.ERROR), levels(hitsB));
		assertSame(b, hitsB.get(0).getThrown());
		for (int i : new int[] { 1, 2 }) {
			ReleaseData x = List.of(alpha, bravo, charlie, golf).get(i);
			var head = service.getPublicationOfRelease(x.getUuid()).orElseThrow();
			assertEquals(r0.children().get(i).publication(), head.getUuid());
			assertEquals(TeaPublicationState.PUBLISHED, head.getState());
		}
	}

	// ---------------------------------------------------------------- row 3

	@Test
	void theAutomaticActsModeServesTheConstant() throws Exception {
		ReleaseData bravo = child("bravo");
		ReleaseData golf = child("golf");
		ReleaseData p = product(List.of(bravo, golf));
		String mb = FaultLogCapture.marker();
		commitThrows(bravo, new IllegalStateException(mb));

		TeaPublishResult r;
		List<LogEvent> hits;
		try (FaultLogCapture capture = new FaultLogCapture(TeaPublicationService.class)) {
			r = service.publish(new TeaPublishRequest(p.getUuid(), TeaPublishMode.PUBLISH_OR_REPUBLISH, null, WU,
					TeaActLane.BACKGROUND, (rd, cd) -> { }));
			hits = capture.hits(mb);
		}

		assertEquals(List.of(
				new TeaChildPublishResult(bravo.getUuid(), "bravo", "1.2.3", TeaChildOutcome.REFUSED,
						TeaPublishRefusal.GENERATION_FAILED, "Release " + label(bravo, "bravo") + ": " + D, null),
				new TeaChildPublishResult(golf.getUuid(), "golf", "1.2.3", TeaChildOutcome.PUBLISHED, null, null, pub(golf))),
				r.children());
		String served = FaultLogCapture.served(r);
		assertTrue(!served.contains(mb) && served.contains(D), served);
		assertEquals(List.of(Level.ERROR), levels(hits));
	}

	// ---------------------------------------------------------------- rows 5 (a, b) and 11

	@Test
	void thePublishConstantHasOneDefinition() throws Exception {
		assertEquals("publishing on TEA failed; the server log has the cause", TeaPublicationService.PUBLISH_FAULT_DETAIL);
		String src = Files.readString(Path.of("src/main/java/io/reliza/service/TeaPublicationService.java"));
		assertEquals(1, count(src, TeaPublicationService.PUBLISH_FAULT_DETAIL));
		assertTrue(count(src, "PUBLISH_FAULT_DETAIL") >= 3, "the definition and the two uses");
		assertEquals(1, count(src, "\"could not be checked\""), "the control: the preview's literal");
	}

	@Test
	void theDocumentConstantHasOneDefinitionAndNoClassNameIsServed() throws Exception {
		assertEquals("skipped for a server fault; the server log has the cause",
				TeaPublicationService.DOCUMENT_FAULT_DETAIL);
		String tea = Files.readString(Path.of("src/main/java/io/reliza/service/TeaPublicationService.java"));
		String vex = Files.readString(Path.of("src/main/java/io/reliza/service/ReleaseVexService.java"));
		String literal = "\"" + TeaPublicationService.DOCUMENT_FAULT_DETAIL + "\"";
		assertEquals(1, count(tea + vex, literal));
		assertEquals(1, count(tea, literal));
		assertEquals(0, count(vex, "getSimpleName"));
		assertEquals(1, count(vex, "class ReleaseVexService"), "the control: the file read is the service");
	}
}
