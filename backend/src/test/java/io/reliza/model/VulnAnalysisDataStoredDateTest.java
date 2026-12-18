/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.hypersistence.utils.hibernate.type.util.ObjectMapperWrapper;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-220 T-16 (F-3): history entry dates are microsecond-exact, so the conclusion stamp (the entry's date
 * formatted) equals the date read back from {@code vuln_analysis.record_data}, which hypersistence's Jackson 2 reads
 * as a Double. The store helper reproduces that path without a database: {@code Utils.OM} to a map
 * ({@code toRecordData}), {@code ObjectMapperWrapper} to JSON and back (what {@code JsonBinaryType} does), then
 * {@link VulnAnalysisData#dataFromRecord}.
 */
class VulnAnalysisDataStoredDateTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, DANA, "10.0.0.1");
	private static final AssessmentFields CONCLUSION = new AssessmentFields(null, null, null,
			ResidualRiskAcceptability.ACCEPTABLE, "Isolated device network.", null, null);

	private static VulnAnalysisData concluded() {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, RELEASE, RELEASE, null,
				null, AnalysisState.EXPLOITABLE, null, "Reachable.", List.of(AnalysisResponse.UPDATE), null, null,
				CONCLUSION, BY_DANA);
	}

	/** The record_data path: Utils.OM to a map, hypersistence's mapper to JSON and back, then dataFromRecord. */
	static VulnAnalysisData stored(VulnAnalysisData vad) {
		Map<String, Object> map = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		String json = ObjectMapperWrapper.INSTANCE.toString(map);
		@SuppressWarnings("unchecked")
		Map<String, Object> back = ObjectMapperWrapper.INSTANCE.fromString(json, Map.class);
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(vad.getUuid());
		va.setRecordData(back);
		return VulnAnalysisData.dataFromRecord(va);
	}

	private static VulnAnalysisData.AnalysisHistory first(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(0);
	}

	/** (a) every constructor of a new entry, and a withdrawal, gives a microsecond date. */
	@Test
	void newEntriesHaveMicrosecondDates() {
		for (int i = 0; i < 200; i++) {
			assertEquals(0, new VulnAnalysisData.AnalysisHistory(AnalysisState.EXPLOITABLE, null, null, null, BY_DANA)
					.getCreatedDate().getNano() % 1000);
			assertEquals(0, new VulnAnalysisData.AnalysisHistory(AnalysisState.EXPLOITABLE, null, null, null, null,
					null, null, BY_DANA).getCreatedDate().getNano() % 1000);
			VulnAnalysisData vad = concluded();
			vad.addConclusionWithdrawalEntry(new ConclusionWithdrawal("wrong scope", DANA, "Dana"), BY_DANA);
			List<VulnAnalysisData.AnalysisHistory> h = vad.getAnalysisHistory();
			assertEquals(0, h.get(h.size() - 1).getCreatedDate().getNano() % 1000);
		}
	}

	/** (b) control: a nanosecond date moves on the stored path, so the helper reproduces it. */
	@Test
	void theHelperReproducesTheDoublePath() {
		VulnAnalysisData vad = concluded();
		Instant nanos = Instant.ofEpochSecond(1796280705L, 71227973L);
		first(vad).setCreatedDate(ZonedDateTime.ofInstant(nanos, ZoneOffset.UTC));
		Instant back = first(stored(vad)).getCreatedDate().toInstant();
		assertNotEquals(nanos, back, "helper no longer reproduces the stored path");
		assertEquals(Instant.ofEpochSecond(1796280705L, 71228000L), back);
	}

	/** (c) 10000 microsecond dates between 2026 and 2040: the stamp equals the stored date, and its entry is found. */
	@Test
	void microsecondDatesSurviveTheStoredPath() {
		Random random = new Random(20261203L);
		long from = Instant.parse("2026-01-01T00:00:00Z").getEpochSecond();
		long to = Instant.parse("2040-01-01T00:00:00Z").getEpochSecond();
		for (int i = 0; i < 10000; i++) {
			VulnAnalysisData vad = concluded();
			long second = from + (long) (random.nextDouble() * (to - from));
			Instant at = Instant.ofEpochSecond(second, random.nextInt(1_000_000) * 1000L);
			ZonedDateTime date = ZonedDateTime.ofInstant(at, ZoneOffset.UTC);
			VulnAnalysisData.AnalysisHistory e = first(vad);
			e.setCreatedDate(date);
			e.setConcludedAt(ConclusionStamps.format(date));
			vad.setConcludedAt(ConclusionStamps.format(date));
			VulnAnalysisData back = stored(vad);
			VulnAnalysisData.AnalysisHistory b = first(back);
			assertEquals(at, b.getCreatedDate().toInstant(), at.toString());
			assertEquals(b.getConcludedAt(), ConclusionStamps.format(b.getCreatedDate()), at.toString());
			List<VulnAnalysisData.AnalysisHistory> h = back.getAnalysisHistory();
			assertSame(h.get(0), ConclusionStamps.stampOf(h, h.get(0)).orElseThrow().source(), at.toString());
			assertFalse(ConclusionStamps.notReconfirmed(h, h.get(0)), at.toString());
		}
	}
}
