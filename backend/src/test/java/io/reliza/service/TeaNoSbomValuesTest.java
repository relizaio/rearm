/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.WhoUpdated;
import io.reliza.service.TeaCollectionAssembler.Changes;
import io.reliza.service.TeaPublicationService.Commit;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * Task TPF-257, the plain values of the noSbom policy (mutation round for TPF-258): what each constructor of the
 * request carries, what the two results and the commit make of a null or a mutable list, and the exact comment part
 * the collection assembler writes. No Spring, no mocks.
 */
class TeaNoSbomValuesTest {

	private static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	private static final UUID RELEASE = UUID.randomUUID();

	// ------------------------------------------------------------------ the request

	@Test
	void thePolicyDeclaresRefuseFirstAsTheSchemaDoes() {
		assertEquals(List.of(TeaNoSbomPolicy.REFUSE, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE),
				List.of(TeaNoSbomPolicy.values()));
	}

	@Test
	void everyShortFormOfTheRequestRefusesAMissingSbom() {
		assertEquals(TeaNoSbomPolicy.REFUSE,
				new TeaPublishRequest(RELEASE, TeaPublishMode.PUBLISH, null, WU).noSbom());
		assertEquals(TeaNoSbomPolicy.REFUSE,
				new TeaPublishRequest(RELEASE, TeaPublishMode.PUBLISH, null, WU, TeaActLane.BACKGROUND).noSbom());
		assertEquals(TeaNoSbomPolicy.REFUSE,
				new TeaPublishRequest(RELEASE, TeaPublishMode.PUBLISH, null, WU, TeaActLane.INTERACTIVE, null).noSbom());
	}

	@Test
	void aNullPolicyIsRefuseAndANamedPolicyIsKept() {
		assertEquals(TeaNoSbomPolicy.REFUSE, new TeaPublishRequest(RELEASE, TeaPublishMode.PUBLISH, null, WU,
				TeaActLane.INTERACTIVE, null, null).noSbom());
		assertEquals(TeaNoSbomPolicy.REFUSE, new TeaPublishRequest(RELEASE, TeaPublishMode.PUBLISH, null, WU,
				TeaActLane.INTERACTIVE, null, TeaNoSbomPolicy.REFUSE).noSbom());
		assertEquals(TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE, new TeaPublishRequest(RELEASE, TeaPublishMode.REPUBLISH,
				null, WU, TeaActLane.INTERACTIVE, null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE).noSbom());
	}

	@Test
	void theLongFormKeepsEveryOtherComponentOfTheRequest() {
		TeaPublishRequest r = new TeaPublishRequest(RELEASE, TeaPublishMode.REPUBLISH, "why", WU, TeaActLane.BACKGROUND,
				null, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(RELEASE, r.release());
		assertEquals(TeaPublishMode.REPUBLISH, r.mode());
		assertEquals("why", r.comment());
		assertEquals(TeaActLane.BACKGROUND, r.lane());
	}

	// ------------------------------------------------------------------ the results and the commit

	@Test
	void aChildResultKeepsItsNamesAsACopyAndReadsNullAsNone() {
		List<String> names = new ArrayList<>(List.of("default"));
		TeaChildPublishResult c = new TeaChildPublishResult(RELEASE, "pump", "1", TeaChildOutcome.PUBLISHED, null, null,
				null, names);
		names.add("later");
		assertEquals(List.of("default"), c.withoutAggregate());
		assertThrows(UnsupportedOperationException.class, () -> c.withoutAggregate().add("x"));
		assertEquals(List.of(), assertDoesNotThrow(() -> new TeaChildPublishResult(RELEASE, "pump", "1",
				TeaChildOutcome.PUBLISHED, null, null, null, null)).withoutAggregate());
		assertEquals(List.of(), new TeaChildPublishResult(RELEASE, "pump", "1", TeaChildOutcome.PUBLISHED, null, null,
				null).withoutAggregate());
	}

	@Test
	void aPublishResultKeepsItsNamesAsACopyAndReadsNullAsNone() {
		List<String> names = new ArrayList<>(List.of("default", "top"));
		TeaPublishResult r = new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of(), names);
		names.clear();
		assertEquals(List.of("default", "top"), r.withoutAggregate());
		assertThrows(UnsupportedOperationException.class, () -> r.withoutAggregate().add("x"));
		assertEquals(List.of(), assertDoesNotThrow(() -> new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED,
				List.of(), List.of(), null)).withoutAggregate());
		assertEquals(List.of(), new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of())
				.withoutAggregate());
	}

	@Test
	void aCommitKeepsItsNamesAsACopyAndTheTwelveArgumentFormNamesNone() {
		List<String> names = new ArrayList<>(List.of("default"));
		Commit c = new Commit(RELEASE, null, null, null, null, null, null, List.of(), null, List.of(), "c", names, WU);
		names.add("later");
		assertEquals(List.of("default"), c.withoutAggregate());
		assertThrows(UnsupportedOperationException.class, () -> c.withoutAggregate().add("x"));
		assertEquals(List.of(), assertDoesNotThrow(() -> new Commit(RELEASE, null, null, null, null, null, null, List.of(),
				null, List.of(), "c", null, WU)).withoutAggregate());
		Commit twelve = new Commit(RELEASE, null, null, null, null, null, null, List.of(), null, List.of(), "c", WU);
		assertEquals(List.of(), twelve.withoutAggregate());
		assertSame(WU, twelve.wu());
		assertEquals("c", twelve.comment());
	}

	// ------------------------------------------------------------------ the comment part

	private static final Changes FIRST = TeaCollectionAssembler.classify(null, List.of());

	@Test
	void theCommentPartNamesEveryNameAfterTheChangesAndBeforeTheCallersComment() {
		assertEquals("initial publication: 0 artifacts; no aggregate SBOM for default: the release has no SBOM; why",
				TeaCollectionAssembler.updateComment(FIRST, List.of("default"), "why"));
		assertEquals("initial publication: 0 artifacts; no aggregate SBOM for default, top: the release has no SBOM",
				TeaCollectionAssembler.updateComment(FIRST, List.of("default", "top"), null));
		assertEquals("no aggregate SBOM for a, b, c: the release has no SBOM; x",
				TeaCollectionAssembler.updateComment(new Changes(false, List.of(), List.of(), List.of()),
						List.of("a", "b", "c"), "  x "));
	}

	@Test
	void anEmptyOrAbsentListGivesTheTwoArgumentCommentExactly() {
		String plain = TeaCollectionAssembler.updateComment(FIRST, "why");
		assertEquals("initial publication: 0 artifacts; why", plain);
		assertEquals(plain, TeaCollectionAssembler.updateComment(FIRST, List.of(), "why"));
		assertEquals(plain, assertDoesNotThrow(() -> TeaCollectionAssembler.updateComment(FIRST, null, "why")));
		assertEquals("initial publication: 0 artifacts",
				assertDoesNotThrow(() -> TeaCollectionAssembler.updateComment(FIRST, null, null)));
	}
}
