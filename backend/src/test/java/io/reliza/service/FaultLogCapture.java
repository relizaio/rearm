/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;

/**
 * FDAW-72 section 4: one in-memory appender on the logger of each given class, at {@code Level.ALL} until
 * {@link #close()}, which removes it and restores each level. A unit test has no log4j2 test configuration, so the
 * level is set explicitly.
 */
final class FaultLogCapture implements AutoCloseable {

	/** A component name with a carriage return, a line feed and one letter outside ASCII (rows 7 (e), 8 (a), 9). */
	static final String HOSTILE = "pump\r\nERROR forged \u00e9";
	/** What {@code LogSafe.text} makes of {@link #HOSTILE}. */
	static final String SAFE = "pump??ERROR forged ?";

	/** A marker no other text of a case holds. */
	static String marker() {
		return "fdaw72-" + UUID.randomUUID();
	}

	/**
	 * The three lists of records of a publish result, as text: the components a catch of the act can write a text
	 * into (FDAW-72 section 4, "Served text").
	 */
	static String served(TeaPublicationService.TeaPublishResult r) {
		return String.valueOf(r.children()) + r.documents() + r.artifacts();
	}

	private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
	private final Map<String, Level> levelsBefore = new LinkedHashMap<>();
	private final AbstractAppender appender = new AbstractAppender("fdaw72-" + UUID.randomUUID(), null, null, true,
			Property.EMPTY_ARRAY) {
		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}
	};

	FaultLogCapture(Class<?>... loggers) {
		this(Arrays.stream(loggers).map(Class::getName).toArray(String[]::new));
	}

	/** FDAW-364: a logger that is not a class's, e.g. Hibernate's "org.hibernate.orm.jdbc.error". */
	FaultLogCapture(String... loggerNames) {
		appender.start();
		for (String name : loggerNames) {
			Logger logger = (Logger) LogManager.getLogger(name);
			levelsBefore.put(name, logger.getLevel());
			Configurator.setLevel(name, Level.ALL);
			logger.addAppender(appender);
			// FDAW-312 (design 3.4.1b): the build logs tests at WARN; show that this capture receives TRACE events
			// (Level.ALL, set above) before any test asserts that a line is absent. The canary is dropped again.
			String canary = "fdaw312-canary-" + UUID.randomUUID();
			LogManager.getLogger(name).trace(canary);
			if (!events.removeIf(e -> canary.equals(e.getMessage().getFormattedMessage()))) {
				throw new AssertionError("no TRACE event reaches the capture on " + name);
			}
		}
	}

	/** Every captured event, in order. */
	List<LogEvent> events() {
		synchronized (events) {
			return List.copyOf(events);
		}
	}

	/**
	 * The captured events, in order and of any level, whose formatted message contains {@code m}, or whose thrown,
	 * or any cause in its chain, has a message containing {@code m}.
	 */
	List<LogEvent> hits(String m) {
		return events().stream().filter(e -> e.getMessage().getFormattedMessage().contains(m) || thrownSays(e, m))
				.toList();
	}

	private static boolean thrownSays(LogEvent e, String m) {
		for (Throwable t = e.getThrown(); null != t; t = t.getCause() == t ? null : t.getCause()) {
			if (null != t.getMessage() && t.getMessage().contains(m)) return true;
		}
		return false;
	}

	@Override
	public void close() {
		for (Map.Entry<String, Level> l : levelsBefore.entrySet()) {
			((Logger) LogManager.getLogger(l.getKey())).removeAppender(appender);
			Configurator.setLevel(l.getKey(), l.getValue());
		}
		appender.stop();
	}
}
