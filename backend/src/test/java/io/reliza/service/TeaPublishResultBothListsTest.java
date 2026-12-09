/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.service.TeaPublicationService.Act;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentKind;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentOutcome;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentStatus;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * FDAW-200 row 4.3 (architecture 3.4.2): the records both sides widened carry both lists. FDAW-25's generated
 * {@code documents} and TPF-257's {@code withoutAggregate} survive each other: {@code Act.withDocuments} keeps the
 * names left out, and the short forms of {@code TeaPublishResult} give empty lists for what they do not name.
 */
class TeaPublishResultBothListsTest {

	private static final TeaGeneratedDocumentOutcome VEX = new TeaGeneratedDocumentOutcome(TeaGeneratedDocumentKind.VEX,
			"default", TeaGeneratedDocumentStatus.PUBLISHED, null);

	@Test
	void withDocumentsKeepsTheNamesLeftOutAndCarriesTheDocument() {
		Act act = new Act(null, null, TeaPublishOutcome.PUBLISHED, List.of(), true, List.of("default"));
		assertEquals(List.of(), act.documents());

		Act withDocs = act.withDocuments(List.of(VEX));

		assertEquals(List.of("default"), withDocs.withoutAggregate());
		assertEquals(List.of(VEX), withDocs.documents());
		assertEquals(TeaPublishOutcome.PUBLISHED, withDocs.outcome());
		assertEquals(true, withDocs.changed());
	}

	@Test
	void theFiveArgumentActLeavesBothListsEmpty() {
		Act act = new Act(null, null, TeaPublishOutcome.UNCHANGED, List.of(), false);
		assertEquals(List.of(), act.documents());
		assertEquals(List.of(), act.withoutAggregate());
		assertEquals(List.of(), act.withDocuments(List.of(VEX)).withoutAggregate());
	}

	@Test
	void theSevenArgumentResultExposesBothLists() {
		TeaPublishResult r = new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of(),
				List.of(VEX), List.of("default", "runtime"));
		assertEquals(List.of(VEX), r.documents());
		assertEquals(List.of("default", "runtime"), r.withoutAggregate());
	}

	@Test
	void theShortFormsGiveEmptyDocuments() {
		TeaPublishResult five = new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of());
		assertEquals(List.of(), five.documents());
		assertEquals(List.of(), five.withoutAggregate());

		TeaPublishResult six = new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of(),
				List.of("default"));
		assertEquals(List.of(), six.documents());
		assertEquals(List.of("default"), six.withoutAggregate());
	}

	@Test
	void aNullNameListReadsEmpty() {
		TeaPublishResult r = new TeaPublishResult(null, null, TeaPublishOutcome.PUBLISHED, List.of(), List.of(),
				List.of(VEX), null);
		assertEquals(List.of(), r.withoutAggregate());
	}
}
