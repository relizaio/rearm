/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.CheckSummary;

/**
 * FDAW-161 3.2, architecture test 3: the review count of a check summary counts the REVIEW engine rows apart from
 * failed, the four counts sum to ten, and a summary stored before the count reads back with review null.
 */
class CheckSummariesReviewTest {

	@Test
	void aReviewEngineRowIsCountedInReviewNotFailed() {
		List<ReadinessRow> rows = new ArrayList<>(CheckSummariesTest.report(null).rows());
		rows.replaceAll(r -> "SUPPORT_END_DATE".equals(r.rule()) ? ReadinessGateReviewRowTest.endOfSupportReview() : r);
		// a REVIEW row that is not an engine row is not counted
		rows.replaceAll(r -> "SUPPORT_CLAIM_CONFLICT".equals(r.rule()) ? ReadinessGateReviewRowTest.conflictReview() : r);
		CheckSummary s = CheckSummaries.of(ReadinessFixtures.passingCheck(CheckSummariesTest.PIN),
				new ReadinessReport("3", rows));
		assertEquals(List.of(9, 0, 0, 1), List.of(s.passed(), s.passedWithJustified(), s.failed(), s.review()));
		assertEquals(10, s.passed() + s.passedWithJustified() + s.failed() + s.review());
	}

	@Test
	void anErrorAndAMustFixFailAreFailed() {
		List<ReadinessRow> rows = new ArrayList<>(CheckSummariesTest.report(null).rows());
		rows.replaceAll(r -> switch (r.rule()) {
			case "SBOM_AUTHOR" -> new ReadinessRow(r.rule(), ReadinessSeverity.MUST_FIX, ReadinessOutcome.ERROR, 0,
					null, ReadinessService.ERROR_TEXT, null, List.of(), false);
			case "SBOM_SUPPLIER" -> new ReadinessRow(r.rule(), ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 2,
					null, "Supplier name: 2 of 4 not met", null, List.of(), false);
			case "SBOM_HASH" -> ReadinessGateReviewRowTest.hashReview();
			default -> r;
		});
		CheckSummary s = CheckSummaries.of(ReadinessFixtures.passingCheck(CheckSummariesTest.PIN),
				new ReadinessReport("3", rows));
		assertEquals(List.of(7, 0, 2, 1), List.of(s.passed(), s.passedWithJustified(), s.failed(), s.review()));
	}

	@Test
	void aSummaryStoredWithoutReviewReadsBackNull() throws Exception {
		CheckSummary s = CheckSummaries.of(ReadinessFixtures.passingCheck(CheckSummariesTest.PIN),
				CheckSummariesTest.report(null));
		String json = Utils.OM.writeValueAsString(s).replace(",\"review\":0", "");
		assertEquals(-1, json.indexOf("\"review\""));
		CheckSummary read = Utils.OM.readValue(json, CheckSummary.class);
		assertNull(read.review());
		assertEquals(10, read.passed());
	}
}
