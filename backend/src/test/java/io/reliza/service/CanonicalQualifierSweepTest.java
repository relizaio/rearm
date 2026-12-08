/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.common.HeapPressureGuard;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.Organization;
import io.reliza.model.SbomComponent;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactCanonicalMapRepository.PendingCanonicalForm;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Covers the stale-canonical-qualifier sweep
 * ({@link SbomComponentService#sweepStaleCanonicalQualifiers}), which repoints
 * {@code artifact_sbom_components} rows written under the old qualifier-stripping
 * canonicalization onto the correct qualifier-bearing {@code sbom_components} row.
 *
 * <p>The repair is asserted through {@code repointCanonicalArtifactQualifiers}
 * rather than through the batch entry point wherever the assertion is about one
 * canonical's outcome: the batch picks up whatever else the shared test database
 * has left below the current form version, so anything phrased as "the sweep
 * returned exactly these" would be coupled to neighbouring suites. The stamping
 * test runs the batch body ({@code verifyCanonicalForms}) on its own canonical only.
 *
 * <p>The batch body starts each canonical with {@link HeapPressureGuard}, which returns
 * without repairing or stamping anything when the heap of the whole JVM is nearly full.
 * In the full suite that heap is the test fork's, filled by every cached Spring context,
 * so the methods that go through the body call it with the guard pinned to "no pressure"
 * ({@link #verifyWithoutHeapPressure}); the abort itself is pinned by
 * {@link #sweepUnderHeapPressureLeavesTheCanonicalForTheNextPass} (TPF-212).
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class CanonicalQualifierSweepTest {

	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private ArtifactSbomComponentRepository artifactSbomComponentRepository;
	@Autowired private ArtifactCanonicalMapRepository artifactCanonicalMapRepository;
	@Autowired private TestInitializer testInitializer;
	@Autowired private JdbcTemplate jdbcTemplate;

	private static final String STRIPPED = "pkg:apk/alpine/musl@1.2.4";
	private static final String EXACT = "pkg:apk/alpine/musl@1.2.4?distro=alpine-3.18&arch=x86_64";
	private static final String CORRECTED = "pkg:apk/alpine/musl@1.2.4?distro=alpine-3.18";

	/**
	 * Also TPF-114 W3 (architecture 4.12): through the sweep body, a repoint that repaired a
	 * mapping requeues the canonical for fan-out (fanOutAt removed) before it is stamped
	 * verified, because the repoint changes the canonical's findings without moving any bucket.
	 */
	@Test
	public void repointsStaleMappingOntoQualifierBearingCanonical() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent stripped = saveComponent(org, STRIPPED, null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, stripped.getUuid(), EXACT, null);
		ArtifactCanonicalMap map = saveCanonicalMap(org, canonicalArtifact);
		assertEquals(1, stampFanOut(org, canonicalArtifact, T1));

		verifyWithoutHeapPressure(List.of(pending(org, canonicalArtifact)));

		ArtifactCanonicalMap after = artifactCanonicalMapRepository.findById(map.getUuid()).orElseThrow();
		assertNull(after.getFlowControl().fanOutAt(), "a repaired canonical is requeued for fan-out");
		assertNotNull(after.getFlowControl().fanOutRequeuedAt());
		assertEquals(SbomComponentService.CANONICAL_FORM_VERSION, after.getFlowControl().canonicalFormVersion(),
				"and then stamped verified");
		UUID nowPointsAt = artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid();
		assertNotEquals(stripped.getUuid(), nowPointsAt, "mapping must no longer point at the stripped canonical");
		assertEquals(CORRECTED, sbomComponentRepository.findById(nowPointsAt).orElseThrow().getCanonicalPurl(),
				"mapping must point at the canonical derived from exact_purl, keeping distro and dropping arch");
	}

	/**
	 * The corrected canonical inherits licenses and enriched_at from the row it
	 * replaces. A cold row would be withheld by submitOrg's enrichment gate until
	 * the puller happened to stamp it, which is a coverage gap plus a burst of
	 * [SYNTHETIC-STALL] noise for what is the same package.
	 */
	@Test
	public void carriesEnrichmentForwardOntoTheCorrectedCanonical() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		List<Map<String, Object>> licenses = new ArrayList<>();
		Map<String, Object> lic = new LinkedHashMap<>();
		lic.put("id", "MIT");
		licenses.add(lic);
		ZonedDateTime enrichedAt = ZonedDateTime.now().minusDays(3);
		SbomComponent stripped = saveComponent(org, STRIPPED, licenses, enrichedAt);
		UUID canonicalArtifact = UUID.randomUUID();
		saveMapping(org, canonicalArtifact, stripped.getUuid(), EXACT, null);

		sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		SbomComponent corrected = sbomComponentRepository
				.findByOrgAndCanonicalPurl(org, CORRECTED).orElseThrow();
		assertNotNull(corrected.getEnrichedAt(), "corrected canonical must not start un-enriched");
		assertEquals("MIT", corrected.getLicenses().get(0).get("id"),
				"licenses must be carried over from the stripped canonical");
	}

	/**
	 * A move that only changes the letter case does not carry enriched_at over: the puller may have stamped the old
	 * row without licences, and the new row takes its licences from the next pull. The licences are carried over.
	 */
	@Test
	public void aMoveThatOnlyChangesTheCaseIsEnrichedAgain() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		List<Map<String, Object>> licenses = List.<Map<String, Object>>of(Map.of("id", "ISC"));
		SbomComponent lower = saveComponent(org, "pkg:npm/jsonstream@1.3.5", licenses, ZonedDateTime.now().minusDays(1));
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, lower.getUuid(), "pkg:npm/JSONStream@1.3.5", null);

		assertEquals(1, sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact));

		SbomComponent moved = sbomComponentRepository.findById(componentOf(mapping)).orElseThrow();
		assertEquals("pkg:npm/JSONStream@1.3.5", moved.getCanonicalPurl());
		assertNull(moved.getEnrichedAt(), "the new row is enriched on the next pull");
		assertEquals("ISC", moved.getLicenses().get(0).get("id"));
	}

	/** Moving an artifact to another canonical removes the retry keys of the old one. */
	@Test
	public void aMoveToAnotherCanonicalRemovesTheRetryKeys() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactCanonicalMap map = saveCanonicalMap(org, canonicalArtifact);
		assertEquals(1, artifactCanonicalMapRepository.recordCanonicalFormFailure(org, canonicalArtifact, 60));
		assertNotNull(flowControl(canonicalArtifact, "canonicalFormSkipUntil"));
		assertEquals("1", flowControl(canonicalArtifact, "canonicalFormFailureCount"));
		UUID target = UUID.randomUUID();

		assertEquals(1, artifactCanonicalMapRepository.moveToCanonical(org, map.getArtifactUuid(), target, "d"));

		assertNull(flowControl(target, "canonicalFormSkipUntil"));
		assertNull(flowControl(target, "canonicalFormFailureCount"));
		assertNotNull(flowControl(target, "fanOutRequeuedAt"));
	}

	/** A mapping already on the correct canonical is left completely alone. */
	@Test
	public void alreadyCorrectMappingIsANoOp() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent correct = saveComponent(org, CORRECTED, null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, correct.getUuid(), EXACT, null);

		int repaired = sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		assertEquals(0, repaired, "an already-correct mapping must not be counted as repaired");
		assertEquals(correct.getUuid(), artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid(), "the mapping must be untouched");

		// TPF-114 4.12: through the sweep body, repaired == 0 requeues nothing.
		ArtifactCanonicalMap map = saveCanonicalMap(org, canonicalArtifact);
		assertEquals(1, stampFanOut(org, canonicalArtifact, T1));
		verifyWithoutHeapPressure(List.of(pending(org, canonicalArtifact)));
		ArtifactCanonicalMap after = artifactCanonicalMapRepository.findById(map.getUuid()).orElseThrow();
		assertEquals(DateTimeFormatter.ISO_INSTANT.format(T1.toInstant()), after.getFlowControl().fanOutAt(),
				"an already-correct canonical keeps its fan-out stamp");
		assertEquals(SbomComponentService.CANONICAL_FORM_VERSION, after.getFlowControl().canonicalFormVersion());
	}

	/**
	 * A purl type with no identity-bearing qualifiers keeps its bare canonical.
	 * This is the case the user tolerance rests on: a qualifier-less canonical is
	 * only wrong when some exact_purl feeding it carried a preserved qualifier.
	 */
	@Test
	public void purlWithoutPreservedQualifiersIsNotRewritten() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent npm = saveComponent(org, "pkg:npm/lodash@4.17.21", null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, npm.getUuid(),
				"pkg:npm/lodash@4.17.21?foo=bar", null);

		int repaired = sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		assertEquals(0, repaired, "npm has no preserved qualifiers, so nothing is stale");
		assertEquals(npm.getUuid(), artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid());
	}

	/**
	 * Parent edges embed the parent's canonical uuid and purl, so they go stale by
	 * the same mechanism and must be rewritten from their own sourceExactPurl -
	 * otherwise the dependency graph keeps pointing into the stripped rows.
	 */
	@Test
	public void rewritesStaleParentEdges() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent strippedParent = saveComponent(org, STRIPPED, null, null);
		SbomComponent child = saveComponent(org, "pkg:npm/leftpad@1.0.0", null, null);
		UUID canonicalArtifact = UUID.randomUUID();

		Map<String, Object> parent = new LinkedHashMap<>();
		parent.put("sourceSbomComponentUuid", strippedParent.getUuid().toString());
		parent.put("sourceCanonicalPurl", STRIPPED);
		parent.put("relationshipType", "DEPENDS_ON");
		parent.put("sourceExactPurl", EXACT);
		parent.put("targetExactPurl", "pkg:npm/leftpad@1.0.0");
		List<Map<String, Object>> parents = new ArrayList<>();
		parents.add(parent);

		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, child.getUuid(),
				"pkg:npm/leftpad@1.0.0", parents);

		sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		Map<String, Object> rewritten = artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getParents().get(0);
		assertEquals(CORRECTED, rewritten.get("sourceCanonicalPurl"),
				"the parent edge's canonical purl must be corrected");
		assertNotEquals(strippedParent.getUuid().toString(), rewritten.get("sourceSbomComponentUuid"),
				"the parent edge must no longer reference the stripped canonical");
	}

	/**
	 * The sweep stamps flow_control so a verified canonical drops out
	 * of the pickup query permanently - that is what makes the sweep converge
	 * instead of re-examining the estate every tick.
	 *
	 * <p>This failed only in full-suite runs with "sweep must write flow_control".
	 * Every cached context used to run the per-minute dependency-track tick, which
	 * sweeps the same pickup query, so a tick could repoint this fixture at the same
	 * moment as the direct call below. The two then race to mint the same corrected
	 * canonical, the loser's transaction fails, and the sweep logs the failure and
	 * leaves that canonical unstamped by design. The test build now runs no ticks
	 * (relizaprops.schedulingEnabled=false). It also no longer drives the batch through
	 * a fixed limit: the pickup query is database-wide and unordered, so on the shared
	 * test database a page could leave this fixture out, and canonicals other runs left
	 * failing stay pending forever. It asserts the pickup selects this canonical, then
	 * verifies exactly that one through the sweep's own body.
	 *
	 * <p>It went on failing in full-suite runs with the same message after the ticks were
	 * gone (TPF-212): the body returns before the canonical when the heap guard reports
	 * pressure, and the heap is the whole fork's, not this test's. The body is now called
	 * with the guard pinned to "no pressure"; the abort has its own test below.
	 */
	@Test
	public void sweepStampsFlowControlSoCanonicalIsNotRevisited() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent stripped = saveComponent(org, STRIPPED, null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		saveMapping(org, canonicalArtifact, stripped.getUuid(), EXACT, null);
		ArtifactCanonicalMap map = saveCanonicalMap(org, canonicalArtifact);
		assertTrue(map.getFlowControl() == null
				|| map.getFlowControl().canonicalFormVersion() == null,
				"fixture must start unverified");

		List<PendingCanonicalForm> mine = artifactCanonicalMapRepository
				.findPendingCanonicalForm(SbomComponentService.CANONICAL_FORM_VERSION, Integer.MAX_VALUE)
				.stream().filter(p -> canonicalArtifact.equals(p.getCanonicalArtifactUuid())).toList();
		assertEquals(1, mine.size(), "the pickup query must select an unverified canonical, once");

		verifyWithoutHeapPressure(mine);

		ArtifactCanonicalMap after = artifactCanonicalMapRepository.findById(map.getUuid()).orElseThrow();
		assertNotNull(after.getFlowControl(), "sweep must write flow_control");
		assertEquals(SbomComponentService.CANONICAL_FORM_VERSION,
				after.getFlowControl().canonicalFormVersion(),
				"the canonical must be stamped at the current canonical form version");
		assertFalse(artifactCanonicalMapRepository
				.findPendingCanonicalForm(SbomComponentService.CANONICAL_FORM_VERSION, Integer.MAX_VALUE)
				.stream().anyMatch(p -> canonicalArtifact.equals(p.getCanonicalArtifactUuid())),
				"a stamped canonical must no longer appear in the pickup query");
	}

	/**
	 * TPF-212: under heap pressure the sweep body stops before the canonical and leaves it
	 * exactly as it was, still pending, so the next tick takes it; a later pass without
	 * pressure repairs, requeues and stamps it. This is also the proof that the static mock
	 * in {@link #verifyWithoutHeapPressure} is what the sweep consults: if it did not reach
	 * the sweep, the first pass would repair and this test would fail.
	 */
	@Test
	public void sweepUnderHeapPressureLeavesTheCanonicalForTheNextPass() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent stripped = saveComponent(org, STRIPPED, null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, stripped.getUuid(), EXACT, null);
		ArtifactCanonicalMap map = saveCanonicalMap(org, canonicalArtifact);
		assertEquals(1, stampFanOut(org, canonicalArtifact, T1));
		ArtifactCanonicalMap before = artifactCanonicalMapRepository.findById(map.getUuid()).orElseThrow();

		try (MockedStatic<HeapPressureGuard> guard = mockStatic(HeapPressureGuard.class)) {
			guard.when(() -> HeapPressureGuard.checkAndMaybeGc(any(Logger.class), anyString(), anyString()))
					.thenReturn(true);
			sbomComponentService.verifyCanonicalForms(List.of(pending(org, canonicalArtifact)));
		}

		assertEquals(stripped.getUuid(), artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid(), "under heap pressure the mapping must not be repaired");
		ArtifactCanonicalMap held = artifactCanonicalMapRepository.findById(map.getUuid()).orElseThrow();
		assertEquals(DateTimeFormatter.ISO_INSTANT.format(T1.toInstant()), held.getFlowControl().fanOutAt(),
				"under heap pressure the fan-out stamp must not be cleared");
		assertEquals(before.getFlowControl().fanOutRequeuedAt(), held.getFlowControl().fanOutRequeuedAt(),
				"under heap pressure the canonical must not be requeued");
		assertNull(held.getFlowControl().canonicalFormVersion(),
				"under heap pressure the canonical must not be stamped verified");
		assertEquals(1, artifactCanonicalMapRepository
				.findPendingCanonicalForm(SbomComponentService.CANONICAL_FORM_VERSION, Integer.MAX_VALUE)
				.stream().filter(p -> canonicalArtifact.equals(p.getCanonicalArtifactUuid())).count(),
				"the canonical must stay pending for the next tick, once");

		verifyWithoutHeapPressure(List.of(pending(org, canonicalArtifact)));

		UUID nowPointsAt = artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid();
		assertEquals(CORRECTED, sbomComponentRepository.findById(nowPointsAt).orElseThrow().getCanonicalPurl(),
				"the next pass without pressure must repair the mapping");
		ArtifactCanonicalMap after = artifactCanonicalMapRepository.findById(map.getUuid()).orElseThrow();
		assertNull(after.getFlowControl().fanOutAt(), "the next pass must requeue the canonical for fan-out");
		assertNotNull(after.getFlowControl().fanOutRequeuedAt());
		assertEquals(SbomComponentService.CANONICAL_FORM_VERSION, after.getFlowControl().canonicalFormVersion(),
				"the next pass must stamp the canonical verified");
	}

	/**
	 * THE live-incident regression: a mapping already pointing at rebom's
	 * byte-form canonical (epoch colon raw) must be a no-op. v1 of the sweep
	 * compared against the Java PackageURL round-trip (%3A) and "repaired" every
	 * such row into an encoding-variant duplicate.
	 */
	@Test
	public void rebomEncodedCanonicalWithEpochColonIsANoOp() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent rebomForm = saveComponent(org, "pkg:deb/debian/attr@1:2.5.2-3?distro=debian-13", null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, rebomForm.getUuid(),
				"pkg:deb/debian/attr@1:2.5.2-3?arch=amd64&distro=debian-13&distro_name=trixie&epoch=1", null);

		int repaired = sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		assertEquals(0, repaired,
				"encoding variants are the same identity; repairing them mints duplicate canonicals");
		assertEquals(rebomForm.getUuid(), artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid());
	}

	/**
	 * A mapping stranded on an encoding-variant duplicate (the v1-incident state)
	 * is deliberately NOT repaired: the drifted row denotes the same identity, so
	 * the semantic guard sees no defect. This pins the design decision that the
	 * sweep repairs identity defects, not encoding preferences -- making the
	 * byte form authoritative here would mass-churn the legitimate mixed-era
	 * rows (raw + vs %2B) the guard exists to protect. Cleanup of such
	 * strandings is a one-time surgical operation, not sweep behaviour.
	 */
	@Test
	public void mappingOnEncodingVariantDuplicateIsLeftAlone() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		saveComponent(org, "pkg:deb/debian/attr@1:2.5.2-3?distro=debian-13", null, null);
		SbomComponent javaDrifted = saveComponent(org, "pkg:deb/debian/attr@1%3A2.5.2-3?distro=debian-13", null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, javaDrifted.getUuid(),
				"pkg:deb/debian/attr@1:2.5.2-3?arch=amd64&distro=debian-13&distro_name=trixie&epoch=1", null);

		int repaired = sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		assertEquals(0, repaired,
				"an encoding-variant stranding is the same identity -- repairing it would reintroduce churn");
		assertEquals(javaDrifted.getUuid(), artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid());
	}

	/**
	 * Mint-path guard for mixed-encoding data: when the byte-equal lookup misses
	 * but a row with the SAME identity exists in another percent-encoding era
	 * (raw + vs %2B), the sweep must reuse that row -- minting would split the
	 * identity between encoding variants, the same duplicate class the
	 * encoding-drift incident produced.
	 */
	@Test
	public void reusesEncodingVariantRowInsteadOfMintingDuplicate() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		// The stale row the mapping points at (no distro).
		SbomComponent stripped = saveComponentNamed(org, "pkg:deb/debian/libstdc%2B%2B6@12.2.0-14+deb12u1",
				"libstdc++6", "12.2.0-14+deb12u1");
		// A correct row already exists -- in the RAW-plus era's encoding for the
		// version, while the exact_purl below uses the %2B era.
		SbomComponent otherEra = saveComponentNamed(org,
				"pkg:deb/debian/libstdc%2B%2B6@12.2.0-14+deb12u1?distro=debian-12",
				"libstdc++6", "12.2.0-14+deb12u1");
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent mapping = saveMapping(org, canonicalArtifact, stripped.getUuid(),
				"pkg:deb/debian/libstdc%2B%2B6@12.2.0-14%2Bdeb12u1?arch=amd64&distro=debian-12", null);

		int repaired = sbomComponentService.repointCanonicalArtifactQualifiers(org, canonicalArtifact);

		assertEquals(1, repaired);
		assertEquals(otherEra.getUuid(), artifactSbomComponentRepository.findById(mapping.getUuid())
				.orElseThrow().getSbomComponentUuid(),
				"the existing encoding-variant row must be reused, not a freshly minted duplicate");
	}

	/**
	 * Two rows of one SBOM whose corrected canonical is the same component: the first moves, the second keeps the
	 * component it has (an SBOM maps a component once), and the SBOM counts as verified.
	 */
	@Test
	public void twoRowsWithOneCorrectedCanonicalMoveOnlyOnce() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent a = saveComponent(org, "pkg:apk/alpine/musl@1?distro=a", null, null);
		SbomComponent b = saveComponent(org, "pkg:apk/alpine/musl@1?distro=b", null, null);
		UUID canonicalArtifact = UUID.randomUUID();
		ArtifactSbomComponent rowA = saveMapping(org, canonicalArtifact, a.getUuid(), "pkg:APK/alpine/musl@1?distro=a", null);
		ArtifactSbomComponent rowB = saveMapping(org, canonicalArtifact, b.getUuid(), "pkg:APK/alpine/musl@1?distro=b", null);
		saveCanonicalMap(org, canonicalArtifact);

		verifyWithoutHeapPressure(List.of(pending(org, canonicalArtifact)));

		boolean movedA = !a.getUuid().equals(componentOf(rowA));
		boolean movedB = !b.getUuid().equals(componentOf(rowB));
		assertTrue(movedA ^ movedB, "one row moves and one stays: moved a=" + movedA + ", b=" + movedB);
		assertEquals(String.valueOf(SbomComponentService.CANONICAL_FORM_VERSION),
				flowControl(canonicalArtifact, "canonicalFormVersion"), "the SBOM is stamped as verified");
		assertFalse(isPending(canonicalArtifact));
	}

	/**
	 * An SBOM whose check fails waits before it is tried again, longer after each failure, and does not stop the
	 * others of its batch. It is never stamped as verified by a failure, and a clean check removes the wait.
	 */
	@Test
	public void aFailedCheckWaitsBeforeItIsRetried() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		// a mapping whose verification fails
		StringBuilder letters = new StringBuilder();
		Random random = new Random(42);
		String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
		for (int i = 0; i < 2200; i++) letters.append(alphabet.charAt(random.nextInt(alphabet.length())));
		SbomComponent stored = saveComponent(org, "pkg:npm/" + letters.toString().toLowerCase(Locale.ROOT)
				+ "a".repeat(200) + "@1", null, null);
		UUID failing = UUID.randomUUID();
		ArtifactSbomComponent failingRow = saveMapping(org, failing, stored.getUuid(),
				"pkg:npm/" + letters + "%41".repeat(200) + "@1", null);
		saveCanonicalMap(org, failing);
		SbomComponent stripped = saveComponent(org, STRIPPED, null, null);
		UUID healthy = UUID.randomUUID();
		saveMapping(org, healthy, stripped.getUuid(), EXACT, null);
		saveCanonicalMap(org, healthy);
		assertTrue(isPending(failing));

		verifyWithoutHeapPressure(List.of(pending(org, failing), pending(org, healthy)));

		assertEquals(String.valueOf(SbomComponentService.CANONICAL_FORM_VERSION),
				flowControl(healthy, "canonicalFormVersion"), "the other SBOM of the batch is checked");
		assertNull(flowControl(failing, "canonicalFormVersion"), "a failed check is no verification");
		assertEquals(stored.getUuid(), componentOf(failingRow));
		assertFalse(isPending(failing), "a failed SBOM must wait before the next try");
		assertEquals("1", flowControl(failing, "canonicalFormFailureCount"));
		long firstWait = secondsUntilRetry(failing);
		assertTrue(firstWait > 0 && firstWait <= 60, "first wait " + firstWait);

		retryIsDue(failing);
		assertTrue(isPending(failing), "a failed SBOM is picked up again once its wait is over");
		verifyWithoutHeapPressure(List.of(pending(org, failing)));
		assertEquals("2", flowControl(failing, "canonicalFormFailureCount"));
		long secondWait = secondsUntilRetry(failing);
		assertTrue(secondWait > 60 && secondWait <= 120, "second wait " + secondWait);

		// what made the check fail is gone
		failingRow.setExactPurl(stored.getCanonicalPurl());
		artifactSbomComponentRepository.save(failingRow);
		retryIsDue(failing);
		verifyWithoutHeapPressure(List.of(pending(org, failing)));
		assertEquals(String.valueOf(SbomComponentService.CANONICAL_FORM_VERSION),
				flowControl(failing, "canonicalFormVersion"));
		assertNull(flowControl(failing, "canonicalFormSkipUntil"));
		assertNull(flowControl(failing, "canonicalFormFailureCount"));
	}

	/**
	 * Orphaned-component GC safety triple: delete ONLY unreferenced+unbucketed
	 * rows; anything a mapping references or a bucket carries must survive.
	 */
	@Test
	public void gcDeletesOnlyUnreferencedUnbucketedComponents() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		// 1. pure debris: unreferenced + unbucketed -> deleted
		SbomComponent debris = saveComponent(org, "pkg:npm/debris-" + UUID.randomUUID() + "@1.0", null, null);
		// 2. referenced (mapping row points at it) -> survives
		SbomComponent referenced = saveComponent(org, "pkg:npm/referenced-" + UUID.randomUUID() + "@1.0", null, null);
		saveMapping(org, UUID.randomUUID(), referenced.getUuid(), "pkg:npm/referenced@1.0", null);
		// 3. bucketed (even if unreferenced) -> survives
		SbomComponent bucketed = saveComponent(org, "pkg:npm/bucketed-" + UUID.randomUUID() + "@1.0", null, null);
		bucketed.setSyntheticBucketIndex(7);
		bucketed = sbomComponentRepository.save(bucketed);

		sbomComponentService.gcOrphanedComponents(100000);

		assertFalse(sbomComponentRepository.findById(debris.getUuid()).isPresent(),
				"unreferenced+unbucketed debris must be GC'd");
		assertTrue(sbomComponentRepository.findById(referenced.getUuid()).isPresent(),
				"a mapping-referenced component must never be GC'd");
		assertTrue(sbomComponentRepository.findById(bucketed.getUuid()).isPresent(),
				"a bucketed component must never be GC'd -- buckets/ref_maps know it");
	}

	/**
	 * Terminal state (V75): marking a component enrichment-terminal removes it
	 * from the matchable universe -- candidate window and dirty-check -- while
	 * enriched_at stays NULL, and the jsonb maps back through the entity.
	 */
	@Test
	public void terminalComponentLeavesTheMatchableUniverse() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		SbomComponent stuck = saveComponentNamed(org, "pkg:generic/stuck-" + UUID.randomUUID() + "@1.0",
				"stuck", "1.0");
		assertTrue(sbomComponentRepository.findUnenrichedMatchableByOrgOrdered(org.toString(), 1000)
				.stream().anyMatch(c -> c.getUuid().equals(stuck.getUuid())),
				"un-enriched matchable row must be a candidate before terminal");

		int marked = sbomComponentRepository.markEnrichmentTerminal(stuck.getUuid(), "OWN_BOM_PULLED_UNMATCHED");
		assertEquals(1, marked);

		assertFalse(sbomComponentRepository.findUnenrichedMatchableByOrgOrdered(org.toString(), 1000)
				.stream().anyMatch(c -> c.getUuid().equals(stuck.getUuid())),
				"terminal row must leave the candidate window");
		SbomComponent reloaded = sbomComponentRepository.findById(stuck.getUuid()).orElseThrow();
		assertTrue(reloaded.isEnrichmentTerminal(), "flow_control jsonb must map back through the entity");
		assertEquals("OWN_BOM_PULLED_UNMATCHED", reloaded.getFlowControl().enrichmentTerminalReason());
		assertTrue(reloaded.getEnrichedAt() == null, "terminal must NOT fake enrichment");
		assertEquals(1, sbomComponentRepository.countEnrichmentTerminal(org.toString()));
	}

	// ---------------- fixtures ----------------

	private UUID componentOf(ArtifactSbomComponent row) {
		return artifactSbomComponentRepository.findById(row.getUuid()).orElseThrow().getSbomComponentUuid();
	}

	private boolean isPending(UUID canonicalArtifact) {
		return artifactCanonicalMapRepository
				.findPendingCanonicalForm(SbomComponentService.CANONICAL_FORM_VERSION, Integer.MAX_VALUE)
				.stream().anyMatch(p -> canonicalArtifact.equals(p.getCanonicalArtifactUuid()));
	}

	private String flowControl(UUID canonicalArtifact, String key) {
		return jdbcTemplate.queryForObject("SELECT flow_control->>? FROM rearm.artifact_canonical_map"
				+ " WHERE canonical_artifact_uuid = ?", String.class, key, canonicalArtifact);
	}

	private long secondsUntilRetry(UUID canonicalArtifact) {
		return jdbcTemplate.queryForObject("SELECT ceil(extract(epoch FROM"
				+ " (flow_control->>'canonicalFormSkipUntil')::timestamptz - clock_timestamp()))::bigint"
				+ " FROM rearm.artifact_canonical_map WHERE canonical_artifact_uuid = ?", Long.class, canonicalArtifact);
	}

	private void retryIsDue(UUID canonicalArtifact) {
		jdbcTemplate.update("UPDATE rearm.artifact_canonical_map SET flow_control = flow_control"
				+ " || jsonb_build_object('canonicalFormSkipUntil', '2020-01-01T00:00:00.000000Z')"
				+ " WHERE canonical_artifact_uuid = ?", canonicalArtifact);
	}

	/** A fan-out stamp instant (TPF-114 4.12), at the database's microsecond precision. */
	private static final ZonedDateTime T1 =
			ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(5).truncatedTo(ChronoUnit.MICROS);

	/**
	 * Runs the sweep body with {@link HeapPressureGuard} pinned to "no pressure" (an unstubbed
	 * static mock answers false). The guard reads the heap of the whole JVM, which in the full
	 * suite is the test fork's; without the pin the body can return before this test's canonical
	 * (TPF-212). The mock is bound to this thread and closed when the call returns; everything
	 * after the guard runs for real against the database.
	 */
	private void verifyWithoutHeapPressure(List<PendingCanonicalForm> pending) {
		try (MockedStatic<HeapPressureGuard> guard = mockStatic(HeapPressureGuard.class)) {
			sbomComponentService.verifyCanonicalForms(pending);
		}
	}

	private int stampFanOut(UUID org, UUID canonicalArtifact, ZonedDateTime at) {
		return artifactCanonicalMapRepository.stampFanOutPass(org, canonicalArtifact,
				DateTimeFormatter.ISO_INSTANT.format(at.toInstant()),
				ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
	}

	private static PendingCanonicalForm pending(UUID org, UUID canonicalArtifact) {
		return new PendingCanonicalForm() {
			@Override public UUID getOrg() { return org; }
			@Override public UUID getCanonicalArtifactUuid() { return canonicalArtifact; }
		};
	}

	private SbomComponent saveComponentNamed(UUID org, String canonicalPurl, String name, String version) {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(org);
		sc.setCanonicalPurl(canonicalPurl);
		Map<String, Object> rec = new HashMap<>();
		rec.put("name", name);
		rec.put("version", version);
		rec.put("type", "library");
		sc.setRecordData(rec);
		return sbomComponentRepository.save(sc);
	}

	private SbomComponent saveComponent(UUID org, String canonicalPurl,
			List<Map<String, Object>> licenses, ZonedDateTime enrichedAt) {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(org);
		sc.setCanonicalPurl(canonicalPurl);
		Map<String, Object> rec = new HashMap<>();
		rec.put("name", "musl");
		rec.put("version", "1.2.4");
		rec.put("type", "library");
		sc.setRecordData(rec);
		if (licenses != null) sc.setLicenses(licenses);
		if (enrichedAt != null) sc.setEnrichedAt(enrichedAt);
		return sbomComponentRepository.save(sc);
	}

	private ArtifactSbomComponent saveMapping(UUID org, UUID canonicalArtifactUuid,
			UUID sbomComponentUuid, String exactPurl, List<Map<String, Object>> parents) {
		ArtifactSbomComponent asc = new ArtifactSbomComponent();
		asc.setOrg(org);
		asc.setCanonicalArtifactUuid(canonicalArtifactUuid);
		asc.setSbomComponentUuid(sbomComponentUuid);
		asc.setExactPurl(exactPurl);
		asc.setParents(parents != null ? parents : new ArrayList<>());
		return artifactSbomComponentRepository.save(asc);
	}

	private ArtifactCanonicalMap saveCanonicalMap(UUID org, UUID canonicalArtifactUuid) {
		ArtifactCanonicalMap m = new ArtifactCanonicalMap();
		m.setOrg(org);
		m.setArtifactUuid(UUID.randomUUID());
		m.setCanonicalArtifactUuid(canonicalArtifactUuid);
		return artifactCanonicalMapRepository.save(m);
	}
}
