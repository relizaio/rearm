/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import io.reliza.common.Utils;
import io.reliza.model.RegistryHashData;
import io.reliza.model.RegistryHashState;
import io.reliza.ws.RelizaConfigProps.RegistryHashes;
import lombok.extern.slf4j.Slf4j;

/**
 * The drain of the registry hash queue (FDAW-168 3.5). Run by {@code SchedulingService} on the single
 * {@code registry-hashes-} thread under advisory lock {@code REGISTRY_HASH_FETCH(59)}: it takes due rows one at a
 * time, oldest first, at most {@code batchSize}, and no new row once the budget end has passed; each row is looked up
 * and written back in its own short statement, so no transaction is held across HTTP. Per registry: at most
 * {@code requestsPerSecond} requests in any second, a 429 or 503 pauses it (Retry-After, at most an hour, else 60 s),
 * and 5 FAILED rows in a row pause it for 15 minutes; a paused registry's rows are left due. A FAILED that is ReARM
 * refusing what it built from the key, before any request, neither counts nor resets that streak; a FAILED caused by
 * the registry's answer (including a file URL or file name it returned that ReARM refuses) counts. When the thread
 * is interrupted the drain stops at once: the row in flight is left as it was (still due, attempts unchanged), no
 * further row is taken, and the interrupt status stays set. The notes-4 failure-kind table of FDAW-207 lists every
 * kind and its effect.
 */
@Slf4j
@Component
public class RegistryHashFetcher {

	static final Duration NOT_FOUND_RETRY = Duration.ofDays(7);
	static final Duration FAILED_BASE = Duration.ofMinutes(15);
	static final Duration FAILED_MAX = Duration.ofHours(24);
	static final int BREAKER_FAILURES = 5;
	static final Duration BREAKER_PAUSE = Duration.ofMinutes(15);
	/** Slack added to the rate window, so a peer never sees more than the rate in a second it measures. */
	static final long RATE_SLACK_MILLIS = 50;

	/** One due row as the drain reads it. */
	record DueRow(UUID uuid, String lookupKey, String ecosystem, int attempts) {}

	@Autowired private RegistryHashService registryHashService;
	@Autowired private JdbcTemplate jdbc;

	private final RegistryHttp http = new RegistryHttp();
	private final Map<Ecosystem, RegistryGate> gates = new EnumMap<>(Ecosystem.class);
	private final AtomicInteger drains = new AtomicInteger();
	/** The lookup of an ecosystem; a seam for tests that need a lookup to fail in a given way. */
	volatile Function<Ecosystem, RegistryLookup> lookups = RegistryLookup::of;
	private volatile String lastDrainThread;

	/** How many drains have started on this pod (observability). */
	public int drainsStarted() { return drains.get(); }

	/** The thread the last drain ran on (observability). */
	public String lastDrainThread() { return lastDrainThread; }

	/** Forgets every pause and rate window (tests). */
	public synchronized void resetGates() {
		gates.clear();
		lookups = RegistryLookup::of;
	}

	/**
	 * Takes and looks up due rows until none is due, {@code batchSize} were taken, {@code budgetEnd} has passed, or
	 * the thread is interrupted. Nothing when the instance switch is off.
	 *
	 * @return how many rows were looked up and written back (a row left as it was by an interrupt is not counted)
	 */
	public int drain(Instant budgetEnd) {
		drains.incrementAndGet();
		lastDrainThread = Thread.currentThread().getName();
		if (!registryHashService.instanceOn()) return 0;
		RegistryHashes cfg = registryHashService.config();
		RegistryBases bases = RegistryBases.of(cfg);
		Set<UUID> seen = new HashSet<>();
		int taken = 0;
		int written = 0;
		while (taken < cfg.getBatchSize() && Instant.now().isBefore(budgetEnd)
				&& !Thread.currentThread().isInterrupted()) {
			List<String> paused = pausedEcosystems();
			DueRow row = nextDue(paused, seen);
			if (null == row) break;
			seen.add(row.uuid());
			taken++;
			if (!look(row, bases, cfg)) {
				log.info("registry hash drain interrupted; {} left due as it was, no further row taken",
						row.lookupKey());
				break;
			}
			written++;
		}
		return written;
	}

	/**
	 * Looks up one row and writes its outcome back.
	 *
	 * @return false when the thread was interrupted during the lookup: nothing was written, the row is as it was
	 */
	private boolean look(DueRow row, RegistryBases bases, RegistryHashes cfg) {
		Ecosystem eco = Ecosystem.ofPurlType(row.ecosystem()).orElse(null);
		LookupOutcome outcome;
		RegistryHashKey key = RegistryHashKey.parse(row.lookupKey()).orElse(null);
		if (null == eco || null == key || key.ecosystem() != eco) {
			// ReARM's own stored key, nothing sent: neither counts nor resets the streak
			outcome = LookupOutcome.failed("the stored key does not parse");
		} else {
			RegistryGate gate = gate(eco, cfg.getRequestsPerSecond());
			RegistryExchanges ex = new RegistryExchanges(http, gate, bases, cfg.getMetadataDeadline(),
					cfg.getFileDeadline(), cfg.getMaxFileBytes());
			boolean registryFailed = true;
			try {
				outcome = lookups.apply(eco).lookUp(key, ex);
			} catch (RegistryExchanges.Failed f) {
				if (f.interrupted()) {
					Thread.currentThread().interrupt();
					return false;
				}
				outcome = LookupOutcome.failed(f.getMessage());
				registryFailed = !f.refusal();
			} catch (RuntimeException e) {
				outcome = LookupOutcome.failed("error " + e.getClass().getSimpleName());
				// before any answer nothing reached ReARM from the registry; after one, the answer is the cause
				registryFailed = ex.answers() > 0;
			}
			gate.after(outcome.state(), registryFailed);
		}
		if (RegistryHashState.FAILED == outcome.state()) {
			log.warn("registry hash lookup {} FAILED: {}", row.lookupKey(), outcome.why());
		} else if (RegistryHashState.MISMATCH == outcome.state()) {
			log.error("registry hash lookup {} MISMATCH: {} differs from the digest the registry publishes",
					row.lookupKey(), outcome.why());
		}
		write(row, outcome, null == eco ? null : eco.registry(), null != eco && bases.mirror(eco));
		return true;
	}

	/** The outcome written back in its own statement (3.3's next attempt per state). */
	void write(DueRow row, LookupOutcome o, String registry, boolean mirror) {
		Instant now = Instant.now();
		Instant next = switch (o.state()) {
			case NOT_FOUND -> now.plus(NOT_FOUND_RETRY);
			case FAILED -> now.plus(backoff(row.attempts()));
			default -> now;
		};
		RegistryHashData data = switch (o.state()) {
			case FOUND -> new RegistryHashData(o.hashes(), registry, mirror ? Boolean.TRUE : null, o.file(),
					now.truncatedTo(ChronoUnit.SECONDS).toString(), null);
			case AMBIGUOUS -> new RegistryHashData(null, registry, null, null, null, o.fileCount());
			default -> RegistryHashData.empty();
		};
		jdbc.update("UPDATE rearm.registry_hashes SET state = ?, attempts = attempts + 1, next_attempt_at = ?,"
				+ " record_data = ?::jsonb, last_updated_date = ? WHERE uuid = ?", o.state().name(),
				Timestamp.from(next), Utils.OM.writeValueAsString(data), Timestamp.from(now), row.uuid());
	}

	/** 15 minutes x 2^attempts (the attempts before this one), at most 24 hours. */
	static Duration backoff(int attemptsBefore) {
		if (attemptsBefore >= 7) return FAILED_MAX;
		Duration d = FAILED_BASE.multipliedBy(1L << Math.max(0, attemptsBefore));
		return d.compareTo(FAILED_MAX) > 0 ? FAILED_MAX : d;
	}

	private DueRow nextDue(List<String> pausedEcosystems, Set<UUID> seen) {
		List<DueRow> rows = jdbc.query("SELECT uuid, lookup_key, ecosystem, attempts FROM rearm.registry_hashes"
				+ " WHERE next_attempt_at <= now() AND (state = 'PENDING' OR (state = 'NOT_FOUND' AND attempts < ?)"
				+ " OR (state = 'FAILED' AND attempts < ?)) AND NOT (ecosystem = ANY(?)) AND NOT (uuid::text = ANY(?))"
				+ " ORDER BY next_attempt_at, created_date LIMIT 1",
				(rs, i) -> new DueRow(rs.getObject("uuid", UUID.class), rs.getString("lookup_key"),
						rs.getString("ecosystem"), rs.getInt("attempts")),
				RegistryHashState.NOT_FOUND_MAX_ATTEMPTS, RegistryHashState.FAILED_MAX_ATTEMPTS,
				pausedEcosystems.toArray(new String[0]), seen.stream().map(UUID::toString).toArray(String[]::new));
		return rows.isEmpty() ? null : rows.get(0);
	}

	private synchronized List<String> pausedEcosystems() {
		List<String> out = new ArrayList<>();
		Instant now = Instant.now();
		gates.forEach((e, g) -> {
			if (g.pausedUntil().isAfter(now)) out.add(e.purlType());
		});
		return out;
	}

	private synchronized RegistryGate gate(Ecosystem e, int requestsPerSecond) {
		RegistryGate g = gates.computeIfAbsent(e, x -> new RegistryGate());
		g.rate = requestsPerSecond;
		return g;
	}

	/** Whether {@code e} is paused now (tests). */
	public synchronized boolean paused(Ecosystem e) {
		RegistryGate g = gates.get(e);
		return null != g && g.pausedUntil().isAfter(Instant.now());
	}

	/** One registry's rate window, pause and failure streak; used only on the drain thread. */
	static final class RegistryGate implements RegistryExchanges.Gate {
		private final Deque<Long> sent = new ArrayDeque<>();
		private volatile Instant pausedUntil = Instant.EPOCH;
		private int failures;
		private int rate = 5;

		Instant pausedUntil() { return pausedUntil; }

		@Override
		public void beforeRequest() throws InterruptedException {
			while (true) {
				long now = System.currentTimeMillis();
				while (!sent.isEmpty() && sent.peekFirst() <= now - 1000 - RATE_SLACK_MILLIS) sent.pollFirst();
				if (sent.size() < Math.max(1, rate)) {
					sent.addLast(now);
					return;
				}
				Thread.sleep(Math.max(1, sent.peekFirst() + 1000 + RATE_SLACK_MILLIS - now + 1));
			}
		}

		@Override
		public void pause(Duration d) {
			Instant until = Instant.now().plus(d);
			if (until.isAfter(pausedUntil)) pausedUntil = until;
		}

		/**
		 * The failure streak after one row. A FAILED that is not the registry failing (ReARM refusing what it built
		 * from the key, an error of ReARM's before any answer) leaves the streak as it was: it neither counts nor
		 * resets (FDAW-207 r3, T-4), so a key that is refused before any request can never pause a registry for every
		 * organization. Every other FAILED counts (r4, T-5); any other state resets.
		 */
		void after(RegistryHashState state, boolean registryFailed) {
			if (RegistryHashState.FAILED == state && !registryFailed) return;
			if (RegistryHashState.FAILED == state) {
				if (++failures >= BREAKER_FAILURES) {
					failures = 0;
					pause(BREAKER_PAUSE);
				}
			} else {
				failures = 0;
			}
		}
	}
}
