/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

import io.reliza.service.registryhash.RegistryHttp.Answer;

/**
 * The exchanges of one lookup with one registry (FDAW-168 3.5): every URL is {@link RegistryUrls#check}ed against
 * its base before anything is sent, the registry's request rate is waited for, and an answer that ends the lookup
 * (a redirect, a 429 or 503 (which also pauses the registry), another 5xx or unexpected status, a deadline, a
 * network error) is thrown as {@link Failed}. A 200 and a 404 are returned for the lookup to judge.
 */
public final class RegistryExchanges {

	/** The pause after a 429 or 503 without a usable Retry-After (3.5). */
	static final Duration DEFAULT_PAUSE = Duration.ofSeconds(60);
	/** The longest pause a Retry-After can ask for (3.5). */
	static final Duration MAX_PAUSE = Duration.ofHours(1);

	/**
	 * The lookup ends; {@code why} is for the log line. Three kinds (FDAW-207 r4, notes-4 failure-kind table):
	 * <ul>
	 * <li>the registry failing (the default): an exchange that was sent ended in a network error, deadline, redirect
	 * or status, or the registry's answer was unusable, including a file URL or file name it returned that ReARM
	 * refuses (T-5). FAILED, and it counts toward the registry's 5-in-a-row pause (3.5);</li>
	 * <li>{@link #refusal()}: ReARM's own rule refusing something ReARM built from the key (a built URL
	 * {@link RegistryUrls#check} refuses, a built maven file name), before the request it refuses. FAILED, but it says
	 * nothing about the registry, so it neither counts toward nor resets the pause (r3, T-4);</li>
	 * <li>{@link #interrupted()}: the drain thread was interrupted while waiting for the rate or during an exchange.
	 * No outcome: the row is left as it was and the drain stops (T-6).</li>
	 * </ul>
	 */
	public static final class Failed extends Exception {
		private static final long serialVersionUID = 1L;
		private enum Kind { REGISTRY, REFUSED, INTERRUPTED }
		private final Kind kind;
		Failed(String why) { this(why, Kind.REGISTRY); }
		private Failed(String why, Kind kind) {
			super(why, null, false, false);
			this.kind = kind;
		}
		/** A refusal by ReARM's own rules of something it built from the key, made before the request it refuses. */
		static Failed refused(String why) { return new Failed(why, Kind.REFUSED); }
		/** The drain thread was interrupted; the caller has the interrupt status set again. */
		static Failed ofInterrupt() { return new Failed("interrupted", Kind.INTERRUPTED); }
		public boolean refusal() { return Kind.REFUSED == kind; }
		public boolean interrupted() { return Kind.INTERRUPTED == kind; }
	}

	/** What the registry's gate does: waits for the request rate, and pauses the registry. */
	public interface Gate {
		void beforeRequest() throws InterruptedException;
		void pause(Duration d);
	}

	/** A gate that never waits or pauses (the lookups' unit tests). */
	public static final Gate OPEN = new Gate() {
		@Override public void beforeRequest() {}
		@Override public void pause(Duration d) {}
	};

	private final RegistryHttp http;
	private final Gate gate;
	private final RegistryBases bases;
	private final Duration metadataDeadline;
	private final Duration fileDeadline;
	private final long maxFileBytes;
	private int answers;

	public RegistryExchanges(RegistryHttp http, Gate gate, RegistryBases bases, Duration metadataDeadline,
			Duration fileDeadline, long maxFileBytes) {
		this.http = http;
		this.gate = gate;
		this.bases = bases;
		this.metadataDeadline = metadataDeadline;
		this.fileDeadline = fileDeadline;
		this.maxFileBytes = maxFileBytes;
	}

	public RegistryBases bases() { return bases; }

	/** How many answers (any status) the registry has sent this lookup so far. */
	public int answers() { return answers; }

	/** A metadata request to a URL built under {@code base}, or returned by the registry when {@code built} is false. */
	public Answer metadata(URI uri, RegistryBase base, boolean built) throws Failed {
		return send(uri, base, built, false);
	}

	/** A file request; see {@link #metadata}. */
	public Answer file(URI uri, RegistryBase base, boolean built) throws Failed {
		return send(uri, base, built, true);
	}

	private Answer send(URI uri, RegistryBase base, boolean built, boolean file) throws Failed {
		Optional<String> refused = RegistryUrls.check(uri, base, built);
		if (refused.isPresent()) {
			// a URL ReARM built is ReARM's own refusal; a URL the registry returned is the registry failing (T-5)
			String why = "URL refused: " + refused.get();
			throw built ? Failed.refused(why) : new Failed(why);
		}
		if (Thread.currentThread().isInterrupted()) throw Failed.ofInterrupt();
		Answer a;
		try {
			gate.beforeRequest();
			a = file ? http.file(uri, fileDeadline, maxFileBytes) : http.metadata(uri, metadataDeadline);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw Failed.ofInterrupt();
		} catch (RegistryHttp.Deadline d) {
			throw new Failed("deadline " + d.getMessage() + " at " + uri);
		} catch (IOException e) {
			throw new Failed("network error " + e.getClass().getSimpleName() + " at " + uri);
		}
		answers++;
		int s = a.status();
		if (200 == s || 404 == s) return a;
		if (429 == s || 503 == s) {
			gate.pause(pauseOf(a.retryAfter(), Instant.now()));
			throw new Failed("status " + s + " at " + uri + "; registry paused");
		}
		if (s >= 300 && s < 400) throw new Failed("redirect " + s + " at " + uri + " not followed");
		throw new Failed("status " + s + " at " + uri);
	}

	/** A Retry-After in seconds or as an HTTP date, at most an hour; absent or unreadable is 60 s. */
	static Duration pauseOf(Optional<String> retryAfter, Instant now) {
		if (retryAfter.isEmpty()) return DEFAULT_PAUSE;
		String v = retryAfter.get().trim();
		Duration d;
		try {
			d = Duration.ofSeconds(Long.parseLong(v));
		} catch (NumberFormatException notSeconds) {
			try {
				d = Duration.between(now, ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
			} catch (RuntimeException notADate) {
				return DEFAULT_PAUSE;
			}
		}
		if (d.isNegative() || d.isZero()) return DEFAULT_PAUSE;
		return d.compareTo(MAX_PAUSE) > 0 ? MAX_PAUSE : d;
	}
}
