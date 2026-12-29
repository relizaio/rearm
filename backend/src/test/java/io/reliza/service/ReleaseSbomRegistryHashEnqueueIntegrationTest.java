/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-168 T-10 (built as FDAW-207; architecture 3.4, round 2 F-2): {@code ensureVersion} queues the eligible
 * hashless nodes of the document once it has its pin, on a new version and on a reused one, never twice, never
 * before a pin, never while the organization setting is off, and a queue that throws changes nothing of the call.
 */
class ReleaseSbomRegistryHashEnqueueIntegrationTest extends RegistryHashIntegrationTestBase {

	JsonNode document() {
		return docOf(List.of(hashless(npm("a")), hashless(npm("b")), hashed(npm("hashed")),
				hashless("pkg:deb/debian/" + run + "@1")));
	}

	@Test
	void aNewVersionAndAReusedOneQueueTheTwoEligibleNodesOnce() throws Exception {
		orgSetting(true, List.of());
		World w = componentRelease(null);
		EnsureOutcome first = ensure(w.release(), document(), ReleaseSbomWriter.pkg(null));
		assertTrue(first.created());
		List<Map<String, Object>> rows = cacheRows("a", "b", "hashed");
		assertEquals(2, rows.size(), rows.toString());
		for (Map<String, Object> r : rows) {
			assertEquals("PENDING", r.get("state"));
			assertEquals("npm", r.get("ecosystem"));
			assertEquals(0, r.get("attempts"));
			assertEquals(Boolean.TRUE, r.get("due"));
		}
		assertEquals(List.of(lookupKey("a"), lookupKey("b")), rows.stream().map(r -> r.get("lookup_key")).toList());

		EnsureOutcome again = ensure(w.release(), document(), ReleaseSbomWriter.pkg(null));
		assertFalse(again.created(), "the latest version reused");
		assertEquals(2, cacheCount("a", "b", "hashed"), "no duplicate rows");

		setRowFound("a");
		ensure(w.release(), document(), ReleaseSbomWriter.pkg(null));
		assertEquals("FOUND", cacheRows("a").get(0).get("state"), "a queued key is left as it is");
	}

	@Test
	void aSkipPatternKeepsANodeOutOfTheQueue() throws Exception {
		orgSetting(true, List.of(run + "-B"));
		World w = componentRelease(null);
		ensure(w.release(), document(), ReleaseSbomWriter.pkg(null));
		assertEquals(1, cacheCount("a", "b"));
		assertEquals(lookupKey("a"), cacheRows("a", "b").get(0).get("lookup_key"));
	}

	@Test
	void nothingIsQueuedWhenTheCallThrowsBeforeItHasAPin() throws Exception {
		orgSetting(true, List.of());
		World w = componentRelease(null);
		doThrow(new RelizaException("BOM storage failed: injected")).when(rebomService).uploadSbom(any(), any(), any(),
				any(), any());
		assertThrows(RelizaException.class, () -> ensure(w.release(), document(), ReleaseSbomWriter.pkg(null)));
		Mockito.reset(rebomService);
		wireRebom();
		assertEquals(0, cacheCount("a", "b"), "the upload failed");

		World w2 = componentRelease(null);
		doAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Optional<ArtifactData> real = (Optional<ArtifactData>) inv.callRealMethod();
			real.ifPresent(a -> a.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.SYNTHETIC)));
			return real;
		}).when(artifactService).getArtifactData(any(UUID.class));
		RelizaException readBack = assertThrows(RelizaException.class,
				() -> ensure(w2.release(), document(), ReleaseSbomWriter.pkg(null)));
		assertTrue(readBack.getMessage().contains("another serial"), readBack.getMessage());
		Mockito.reset(artifactService);
		assertEquals(0, cacheCount("a", "b"), "the read-back named another serial");
	}

	@Test
	void nothingIsQueuedWhileTheOrganizationSettingIsOff() throws Exception {
		World w = componentRelease(null);
		ensure(w.release(), document(), ReleaseSbomWriter.pkg(null));
		assertEquals(0, cacheCount("a", "b"), "never turned on");
		orgSetting(false, List.of());
		World w2 = componentRelease(null);
		ensure(w2.release(), document(), ReleaseSbomWriter.pkg(null));
		assertEquals(0, cacheCount("a", "b"), "turned off");
		orgSetting(true, List.of());
		relizaConfigProps.getRegistryHashes().setEnabled(false);
		World w3 = componentRelease(null);
		ensure(w3.release(), document(), ReleaseSbomWriter.pkg(null));
		assertEquals(0, cacheCount("a", "b"), "the instance switch off");
	}

	@Test
	void aQueueThatThrowsDoesNotFailTheCall() throws Exception {
		orgSetting(true, List.of());
		List<LogEvent> warnings = Collections.synchronizedList(new ArrayList<>());
		AbstractAppender appender = new AbstractAppender("fdaw207-" + UUID.randomUUID(), null, null, true, null) {
			@Override
			public void append(LogEvent event) {
				if (event.getLevel() == Level.WARN) warnings.add(event.toImmutable());
			}
		};
		appender.start();
		var logger = (Logger) LogManager.getLogger(ReleaseSbomService.class);
		logger.addAppender(appender);
		World on = componentRelease(null);
		World off = componentRelease(null);
		EnsureOutcome withFeature;
		// a real fault on the queue's write: the cache table is away for this one call
		jdbc.execute("ALTER TABLE rearm.registry_hashes RENAME TO registry_hashes_fdaw207");
		try {
			withFeature = ensure(on.release(), document(), ReleaseSbomWriter.pkg(null));
		} finally {
			jdbc.execute("ALTER TABLE rearm.registry_hashes_fdaw207 RENAME TO registry_hashes");
			logger.removeAppender(appender);
			appender.stop();
		}
		relizaConfigProps.getRegistryHashes().setEnabled(false);
		EnsureOutcome without = ensure(off.release(), document(), ReleaseSbomWriter.pkg(null));
		assertEquals(without.created(), withFeature.created());
		assertEquals(without.needsBind(), withFeature.needsBind());
		assertEquals(without.pin().version(), withFeature.pin().version());
		assertEquals(1, versionRows(withFeature.pin().serial()).size(), "the version was recorded");
		assertEquals(0, cacheCount("a", "b"));
		String prefix = "release " + on.release() + ": queueing 2 registry hash lookups failed: ";
		assertTrue(warnings.stream().anyMatch(e -> e.getMessage().getFormattedMessage().startsWith(prefix)),
				warnings.toString());
		LogEvent matched = warnings.stream()
				.filter(e -> e.getMessage().getFormattedMessage().startsWith(prefix)).findFirst().orElseThrow();
		assertNotNull(matched.getThrown(), "the WARN carries the throwable");
		boolean dataAccess = false;
		for (Throwable t = matched.getThrown(); t != null && !dataAccess; t = t.getCause()) {
			dataAccess = t instanceof DataAccessException;
		}
		assertTrue(dataAccess, "the thrown or a cause is a DataAccessException");
	}

	void setRowFound(String suffix) {
		setRow(suffix, "FOUND", 1, "{\"registry\":\"npm\"}");
	}
}
