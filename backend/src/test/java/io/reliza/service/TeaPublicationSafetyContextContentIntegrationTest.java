/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.ImportMode;
import io.reliza.model.ReleaseData;
import io.reliza.model.dto.ImportSummary;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * SAFE-4 architecture 4.4 e7 to e9 (SAFE-20): mixed documents, a document without levels, import errors and no
 * import (p17), the binding of the reviewed content to the advertised checksum (3.10.2 steps 3 to 6), and the
 * release view's read cap and its one read per release per publish (step 7).
 */
public class TeaPublicationSafetyContextContentIntegrationTest extends TeaPublicationSafetyContextTestBase {

	/**
	 * e7: matched auto-accepted plus unmatched staged (p1 + p5): "1 of 2"; no level: PUBLISHED; one valid and one
	 * unknown-scheme level (p17): the import reported errors; stored without any import: no import summary.
	 */
	@Test
	void e7MixedSkippedNoLevelPublishedImportErrorsAndNoSummarySkipped() throws Exception {
		String matched = purl("matched", "1.0.0");
		String valid = purl("valid", "1.0.0");
		Rel r = rel(matched, valid);

		byte[] mixed = doc(List.of(new Asset("asset-1", "comp-1", matched, IEC, "B"),
				new Asset("asset-2", "comp-2", purl("absent", "1.0.0"), IEC, "B")));
		UUID aMixed = upload(r, mixed, ImportMode.AUTO_ACCEPT);
		ImportSummary sMixed = summaryOf(aMixed);
		assertEquals(1, sMixed.getProposalsAutoAccepted());
		assertEquals(1, sMixed.getProposalsCreated());
		assertEquals(1, sMixed.getStatementsUnmatched());

		byte[] none = doc(List.of());
		UUID aNone = upload(r, none, ImportMode.AUTO_ACCEPT);
		ImportSummary sNone = summaryOf(aNone);
		assertEquals(0, sNone.getStatementsTotal());
		assertEquals(0, sNone.getStatementsErrored());

		byte[] errors = doc(List.of(new Asset("asset-3", "comp-3", valid, IEC, "B"),
				new Asset("asset-4", "comp-3", valid, "FOO-123", "x")));
		UUID aErrors = upload(r, errors, ImportMode.AUTO_ACCEPT);
		ImportSummary sErrors = summaryOf(aErrors);
		assertEquals(1, sErrors.getStatementsErrored());
		assertEquals(1, sErrors.getProposalsAutoAccepted());

		byte[] never = level(matched, "B");
		UUID aNever = stored(r, never);

		TeaPublishResult res = publish(r);
		assertSkipped(res, r, aMixed, notInEffect(1, 2));
		assertPublished(res, r, aNone, none);
		assertSkipped(res, r, aErrors, IMPORT_ERRORS);
		assertSkipped(res, r, aNever, NO_SUMMARY);
	}

	/**
	 * e8, steps 3 to 6 on documents whose import was clean and accepted: other bytes than the advertised SHA-256,
	 * only a SHA-512 advertised, a download that throws, a download over the size bound, bytes with an
	 * unknown-scheme level under a summary of an import that never ran on them, and non-JSON bytes.
	 */
	@Test
	void e8ContentBindingSkips() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");

		UUID otherBytes = stored(r, d);
		assertEquals(1, runImport(otherBytes, r, d, ImportMode.AUTO_ACCEPT, AnalysisScope.COMPONENT)
				.getProposalsAutoAccepted());
		serve(otherBytes, level(pump, "C"));

		UUID sha512Only = storeVersion(null, "1", List.of(new DigestRecord(DigestAlgorithm.SHA_512, sha512(d),
				DigestScope.ORIGINAL_FILE)));
		serve(sha512Only, d);
		releaseService.addArtifact(sha512Only, r.release(), WU);
		assertEquals(0, runImport(sha512Only, r, d, ImportMode.AUTO_ACCEPT, AnalysisScope.COMPONENT)
				.getStatementsErrored());

		UUID throwing = stored(r, d);
		cleanImport(throwing, r, d);
		downloads.put(throwing, inv -> {
			throw new IllegalStateException("storage unavailable");
		});

		UUID oversize = stored(r, d);
		cleanImport(oversize, r, d);
		serve(oversize, new byte[SafetyContextImportService.MAX_DOCUMENT_BYTES + 1]);

		byte[] unknownScheme = doc(List.of(new Asset("asset-1", "comp-1", pump, IEC, "B"),
				new Asset("asset-2", "comp-1", pump, "FOO-123", "x")));
		UUID notImported = stored(r, unknownScheme);
		cleanImport(notImported, r, d);

		UUID nonJson = stored(r, "this is not a safety document".getBytes(StandardCharsets.UTF_8));
		cleanImport(nonJson, r, d);

		TeaPublishResult res = publish(r);
		assertSkipped(res, r, otherBytes, CHECKSUM_MISMATCH);
		assertSkipped(res, r, sha512Only, CHECKSUM_MISMATCH);
		assertSkipped(res, r, throwing, CONTENT_UNREADABLE);
		assertSkipped(res, r, oversize, CONTENT_UNREADABLE);
		assertSkipped(res, r, notImported, NOT_IMPORTABLE);
		assertSkipped(res, r, nonJson, NOT_READABLE);
	}

	/**
	 * Tester F-1 (run 2): a download that throws logs one WARN that names the artifact and carries the exception
	 * as its throwable (coding principles, Errors), not the exception text folded into the message.
	 */
	@Test
	void aThrowingDownloadLogsOneWarnWithItsThrowable() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID throwing = stored(r, d);
		assertEquals(1, runImport(throwing, r, d, ImportMode.AUTO_ACCEPT, AnalysisScope.COMPONENT)
				.getProposalsAutoAccepted());
		IllegalStateException cause = new IllegalStateException("storage unavailable");
		downloads.put(throwing, inv -> {
			throw cause;
		});

		Logger logger = (Logger) LogManager.getLogger(SafetyContextPublicationCheck.class);
		Level before = logger.getLevel();
		CapturingAppender appender = new CapturingAppender();
		appender.start();
		Configurator.setLevel(SafetyContextPublicationCheck.class.getName(), Level.WARN);
		logger.addAppender(appender);
		TeaPublishResult res;
		try {
			res = publish(r);
		} finally {
			logger.removeAppender(appender);
			Configurator.setLevel(SafetyContextPublicationCheck.class.getName(), before);
			appender.stop();
		}

		assertSkipped(res, r, throwing, CONTENT_UNREADABLE);
		List<LogEvent> unread;
		synchronized (appender.events) {
			unread = appender.events.stream()
					.filter(e -> e.getMessage().getFormattedMessage().contains("could not be read")).toList();
		}
		assertEquals(1, unread.size());
		LogEvent warn = unread.get(0);
		assertEquals(Level.WARN, warn.getLevel());
		assertEquals("SAFETY_CONTEXT review: content of artifact " + throwing + " could not be read",
				warn.getMessage().getFormattedMessage());
		assertNotNull(warn.getThrown());
		assertEquals(IllegalStateException.class, warn.getThrown().getClass());
		assertEquals("storage unavailable", warn.getThrown().getMessage());
		assertFalse(warn.getMessage().getFormattedMessage().contains("storage unavailable"));
	}

	/** In-memory appender on the review's own logger (the TeaPublicationServiceTestBase idiom). */
	private static final class CapturingAppender extends AbstractAppender {
		final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());

		CapturingAppender() {
			super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}
	}

	/**
	 * Step 4 checks every advertised SHA-256, not just one of them: a row carrying two ORIGINAL_FILE SHA-256
	 * digests where only one matches the served content is a mismatch, not a match.
	 */
	@Test
	void twoAdvertisedSha256sMustBothMatchTheContent() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID a = storeVersion(null, "1", List.of(
				new DigestRecord(DigestAlgorithm.SHA_256, sha256(d), DigestScope.ORIGINAL_FILE),
				new DigestRecord(DigestAlgorithm.SHA_256, "0".repeat(64), DigestScope.ORIGINAL_FILE)));
		serve(a, d);
		releaseService.addArtifact(a, r.release(), WU);
		assertEquals(1, runImport(a, r, d, ImportMode.AUTO_ACCEPT, AnalysisScope.COMPONENT).getProposalsAutoAccepted());

		assertSkipped(publish(r), r, a, CHECKSUM_MISMATCH);
	}

	/**
	 * Step 3's length bound is exclusive: a document of exactly {@code MAX_DOCUMENT_BYTES} is read and, having no
	 * statements, is publishable (rule 9); the import itself (the same bound in {@code parse}) accepts it too.
	 */
	@Test
	void contentExactlyAtTheSizeBoundIsStillReadable() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] exact = exactlyAtBound(SafetyContextImportService.MAX_DOCUMENT_BYTES);
		assertEquals(SafetyContextImportService.MAX_DOCUMENT_BYTES, exact.length);
		UUID a = upload(r, exact, ImportMode.AUTO_ACCEPT);
		ImportSummary s = summaryOf(a);
		assertEquals(0, s.getStatementsErrored());
		assertEquals(0, s.getStatementsTotal());
		assertPublished(publish(r), r, a, exact);
	}

	/** A valid, statement-free SAFETY_CONTEXT document padded with an unused field to exactly {@code totalBytes}. */
	private static byte[] exactlyAtBound(int totalBytes) {
		String baseStr = new String(doc(List.of()), StandardCharsets.UTF_8);
		String withoutLastBrace = baseStr.substring(0, baseStr.length() - 1);
		int overhead = ",\"pad\":\"\"}".getBytes(StandardCharsets.UTF_8).length;
		int padNeeded = totalBytes - (withoutLastBrace.getBytes(StandardCharsets.UTF_8).length + overhead);
		String padded = withoutLastBrace + ",\"pad\":\"" + "x".repeat(Math.max(0, padNeeded)) + "\"}";
		return padded.getBytes(StandardCharsets.UTF_8);
	}

	/** Imports {@code d} on {@code artifact}: a clean summary (the statement is unchanged against its record). */
	private void cleanImport(UUID artifact, Rel r, byte[] d) throws Exception {
		ImportSummary s = runImport(artifact, r, d, ImportMode.AUTO_ACCEPT, AnalysisScope.COMPONENT);
		assertEquals(0, s.getStatementsErrored());
		assertEquals(1, s.getStatementsUnchanged());
	}

	private static String sha512(byte[] bytes) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes));
	}

	/**
	 * e9, step 7: the release's view reports its read cap reached: skipped; two fully accepted SAFETY_CONTEXT
	 * documents on one release are both published and the release's view is read once for the publish.
	 */
	@Test
	void e9ReadCapSkippedAndOneViewReadPerReleasePerPublish() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel capped = rel(pump);
		byte[] d = level(pump, "B");
		UUID a = upload(capped, d, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(a).getProposalsAutoAccepted());
		doReturn(new SafetyContextService.ReleaseLevels(List.of(), true, false, 0, Set.of(), null, Set.of())).when(safetyContextSpy)
				.appliedFor(eq(org.getUuid()), argThat((ReleaseData rd) -> null != rd
						&& capped.release().equals(rd.getUuid())), anyBoolean());
		assertSkipped(publish(capped), capped, a, READ_CAP);

		String first = purl("first", "1.0.0");
		String second = purl("second", "1.0.0");
		Rel r = rel(first, second);
		byte[] d1 = level(first, "B");
		byte[] d2 = level(second, "C");
		UUID a1 = upload(r, d1, ImportMode.AUTO_ACCEPT);
		UUID a2 = upload(r, d2, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(a1).getProposalsAutoAccepted());
		assertEquals(1, summaryOf(a2).getProposalsAutoAccepted());
		clearInvocations(safetyContextSpy);
		TeaPublishResult res = publish(r);
		assertPublished(res, r, a1, d1);
		assertPublished(res, r, a2, d2);
		verify(safetyContextSpy, times(1)).appliedFor(any(), argThat((ReleaseData rd) -> null != rd
				&& r.release().equals(rd.getUuid())), anyBoolean());
	}
}
