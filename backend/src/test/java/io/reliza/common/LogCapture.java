/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * The lines one class logs, for a test that says what may and may not be in them. Every line keeps its level, its
 * formatted message, its parameters and the messages of its throwable chain; {@link #text} is all of that as one
 * string, so that a test can look for a piece of text anywhere in a line. Close it to restore the logger.
 */
public final class LogCapture implements AutoCloseable {

	/** One logged line. */
	public record Line(Level level, String message, String text) {}

	private final Logger logger;
	private final Level before;
	private final List<Line> lines = Collections.synchronizedList(new ArrayList<>());
	private final AbstractAppender appender = new AbstractAppender("capture-" + UUID.randomUUID(), null, null, true,
			Property.EMPTY_ARRAY) {
		@Override public void append(LogEvent event) {
			StringBuilder b = new StringBuilder(event.getMessage().getFormattedMessage());
			Object[] params = event.getMessage().getParameters();
			if (null != params) for (Object p : params) b.append(' ').append(p);
			for (Throwable t = event.getThrown(); null != t; t = t.getCause()) b.append(' ').append(t.getMessage());
			lines.add(new Line(event.getLevel(), event.getMessage().getFormattedMessage(), b.toString()));
		}
	};

	private LogCapture(Class<?> source, Level level) {
		logger = (Logger) LogManager.getLogger(source);
		before = logger.getLevel();
		appender.start();
		logger.addAppender(appender);
		logger.setLevel(level);
		// FDAW-312 (design 3.4.1b): the build logs tests at WARN; show that this capture receives events at the level
		// set above before any test asserts that a line is absent. The canary is dropped again.
		String canary = "fdaw312-canary-" + UUID.randomUUID();
		LogManager.getLogger(source).log(level, canary);
		if (!lines.removeIf(l -> canary.equals(l.message()))) {
			throw new AssertionError("no " + level + " event reaches the capture on " + source.getName());
		}
	}

	/** Captures {@code source}'s logger at {@code level} and above. */
	public static LogCapture of(Class<?> source, Level level) {
		return new LogCapture(source, level);
	}

	public List<Line> lines() {
		synchronized (lines) {
			return List.copyOf(lines);
		}
	}

	public List<Line> at(Level level) {
		return lines().stream().filter(l -> level == l.level()).toList();
	}

	@Override
	public void close() {
		logger.removeAppender(appender);
		logger.setLevel(before);
		appender.stop();
	}
}
