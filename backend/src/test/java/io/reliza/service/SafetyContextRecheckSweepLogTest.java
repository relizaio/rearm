/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.OrgReleaseRow;

/**
 * SAFE-3 tester F-19 (run 7): the sweep query's row with an unreadable org or release uuid is skipped,
 * the readable rows are kept, and the skip is logged once as a WARN that carries the parse exception as
 * its throwable (coding principles, Errors).
 */
@ExtendWith(MockitoExtension.class)
class SafetyContextRecheckSweepLogTest {

	@Mock private SafetyContextProposalRepository proposalRepository;
	@InjectMocks private SafetyContextRecheckService recheck;

	@Test
	void anUnreadableSweepRowIsSkippedAndLoggedWithItsThrowable() {
		UUID org = UUID.randomUUID();
		UUID release = UUID.randomUUID();
		when(proposalRepository.findReleasesWithSbomPending(anyString(), anyInt()))
				.thenReturn(List.of(row("not-a-uuid", release.toString()), row(org.toString(), release.toString())));

		Logger logger = (Logger) LogManager.getLogger(SafetyContextRecheckService.class);
		Level before = logger.getLevel();
		CapturingAppender appender = new CapturingAppender();
		appender.start();
		Configurator.setLevel(SafetyContextRecheckService.class.getName(), Level.WARN);
		logger.addAppender(appender);
		List<SafetyContextRecheckService.OrgRelease> out;
		try {
			out = recheck.releasesWithSbomPending("", 20);
		} finally {
			logger.removeAppender(appender);
			Configurator.setLevel(SafetyContextRecheckService.class.getName(), before);
			appender.stop();
		}

		assertEquals(List.of(new SafetyContextRecheckService.OrgRelease(org, release)), out);
		List<LogEvent> skipped;
		synchronized (appender.events) {
			skipped = appender.events.stream()
					.filter(e -> e.getMessage().getFormattedMessage().contains("unreadable org or release")).toList();
		}
		assertEquals(1, skipped.size());
		LogEvent warn = skipped.get(0);
		assertEquals(Level.WARN, warn.getLevel());
		assertEquals("Safety context sweep: skipped a row with an unreadable org or release: org=not-a-uuid release="
				+ release, warn.getMessage().getFormattedMessage());
		assertNotNull(warn.getThrown());
		assertEquals(IllegalArgumentException.class, warn.getThrown().getClass());
	}

	private static OrgReleaseRow row(String org, String release) {
		return new OrgReleaseRow() {
			@Override
			public String getOrg() {
				return org;
			}

			@Override
			public String getReleaseUuid() {
				return release;
			}
		};
	}

	/** In-memory appender on the service's own logger (the TeaPublicationServiceTestBase idiom). */
	private static final class CapturingAppender extends AbstractAppender {
		final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());

		CapturingAppender() {
			super("safe3-sweep-log", null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}
	}
}
