/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.testsupport;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.config.Configurator;

/**
 * Lets a test that captures log events read a level the build does not print.
 *
 * <p>The surefire run logs at WARN (see the logging.level properties in backend/pom.xml), so an appender a
 * test adds to a logger only sees WARN and above. A test that asserts on INFO or DEBUG lines raises that
 * logger for the duration of its capture and puts the level back afterwards. Raise it after adding the
 * appender: the first appender on a logger gives it its own configuration, which resets the levels.
 */
public final class CapturedLoggerLevel {

	private CapturedLoggerLevel() {
	}

	/**
	 * Make events at {@code level} reach the appenders of {@code owner}'s logger.
	 *
	 * @return the level to hand back to {@link #restore}
	 */
	public static Level atLeast(Class<?> owner, Level level) {
		Logger logger = (Logger) LogManager.getLogger(owner);
		Level before = logger.getLevel();
		if (!logger.isEnabled(level)) Configurator.setLevel(logger.getName(), level);
		return before;
	}

	public static void restore(Class<?> owner, Level before) {
		Logger logger = (Logger) LogManager.getLogger(owner);
		if (null != before && !before.equals(logger.getLevel())) Configurator.setLevel(logger.getName(), before);
	}
}
