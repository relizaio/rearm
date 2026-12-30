/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.RegistryHash;
import io.reliza.model.RegistryHashLookupState;
import io.reliza.model.RegistryHashOrgSettings;
import io.reliza.model.RegistryHashState;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.WireInstants;
import io.reliza.repositories.RegistryHashRepository;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.OrganizationService;
import io.reliza.service.SupportBomInjector;
import io.reliza.ws.RelizaConfigProps;
import io.reliza.ws.RelizaConfigProps.RegistryHashes;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The package registry hash lookups (FDAW-168 3.3, 3.4, 3.7, 3.9; built as FDAW-207): the two switches (the
 * deployment property {@code relizaprops.registryHashes.enabled}, which no API writes, and the organization setting
 * {@link RegistryHashOrgSettings}), the queue of the instance-wide cache {@code registry_hashes}, and its reads.
 * The fetching is {@link RegistryHashFetcher}'s.
 */
@Slf4j
@Service
public class RegistryHashService {

	/** At most this many keys per enqueue; the rest are logged as one WARN line (3.4). */
	public static final int MAX_ENQUEUE = 5000;
	static final int MAX_PATTERNS = 100;
	static final int MAX_PATTERN_LENGTH = 256;

	/** The settings an organization reads (GraphQL {@code RegistryHashSettings}). */
	public record Settings(boolean available, boolean enabled, List<String> skipPatterns) {}

	@Autowired private RelizaConfigProps relizaConfigProps;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private RegistryHashRepository registryHashRepository;
	@Autowired private GetOrganizationService getOrganizationService;
	@Autowired private OrganizationService organizationService;

	/** 3.9: every registry hash property is validated at startup, the feature on or off; a failure names it. */
	@PostConstruct
	void validateAtStartup() {
		RegistryBases.of(config());
	}

	// ------------------------------------------------------------------ switches and configuration

	public RegistryHashes config() {
		return relizaConfigProps.getRegistryHashes();
	}

	/** The instance switch. */
	public boolean instanceOn() {
		return null != config() && config().isEnabled();
	}

	public RegistryBases bases() {
		return RegistryBases.of(config());
	}

	public RegistryHosts hosts() {
		return RegistryHosts.of(bases());
	}

	/** The organization's stored setting; never null (unset reads as off with no patterns). */
	public RegistryHashOrgSettings orgSettings(UUID org) {
		if (null == org) return new RegistryHashOrgSettings(null, null);
		OrganizationData od = getOrganizationService.getOrganizationData(org).orElse(null);
		RegistryHashOrgSettings s = null == od || null == od.getSettings() ? null : od.getSettings().getRegistryHashes();
		return null == s ? new RegistryHashOrgSettings(null, null) : s;
	}

	/** Both switches on for {@code org}. */
	public boolean enabledFor(UUID org) {
		return instanceOn() && orgSettings(org).isOn();
	}

	public Settings settings(UUID org) {
		RegistryHashOrgSettings s = orgSettings(org);
		return new Settings(instanceOn(), s.isOn(), s.patternsOrEmpty());
	}

	/**
	 * Writes the organization's setting (3.7): {@code enabled} true is refused while the instance switch is off;
	 * the patterns are bounded, trimmed and de-duplicated in order ({@link #normalizedPatterns}).
	 */
	public Settings setSettings(UUID org, boolean enabled, List<String> skipPatterns, WhoUpdated wu)
			throws RelizaException {
		if (enabled && !instanceOn()) throw new RelizaException(RegistryHashTexts.NOT_AVAILABLE);
		List<String> patterns = normalizedPatterns(skipPatterns);
		organizationService.setRegistryHashSettings(org, new RegistryHashOrgSettings(enabled, patterns), wu);
		return settings(org);
	}

	/**
	 * The skip patterns as stored: at most 100, each trimmed, not blank, at most 256 characters and with no Unicode
	 * control (Cc) or format (Cf) character; then de-duplicated in order. Each refusal has its own text.
	 */
	public static List<String> normalizedPatterns(List<String> patterns) throws RelizaException {
		if (null == patterns) return List.of();
		if (patterns.size() > MAX_PATTERNS) throw new RelizaException(RegistryHashTexts.TOO_MANY_PATTERNS);
		LinkedHashSet<String> out = new LinkedHashSet<>();
		for (String raw : patterns) {
			String p = null == raw ? "" : raw.strip();
			if (p.isEmpty()) throw new RelizaException(RegistryHashTexts.BLANK_PATTERN);
			if (p.length() > MAX_PATTERN_LENGTH) throw new RelizaException(RegistryHashTexts.LONG_PATTERN);
			if (p.codePoints().anyMatch(c -> {
				int t = Character.getType(c);
				return t == Character.CONTROL || t == Character.FORMAT;
			})) {
				throw new RelizaException(RegistryHashTexts.CONTROL_PATTERN);
			}
			out.add(p);
		}
		return new ArrayList<>(out);
	}

	// ------------------------------------------------------------------ the queue

	/**
	 * Queues {@code keys} as PENDING rows, a key already in the cache left as it is ({@code ON CONFLICT DO NOTHING}),
	 * in its own transaction; at most {@value #MAX_ENQUEUE} per call. Nothing unless the instance switch is on.
	 *
	 * @return how many rows were inserted
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int enqueue(Collection<RegistryHashKey> keys) {
		if (!instanceOn() || null == keys || keys.isEmpty()) return 0;
		Map<String, RegistryHashKey> distinct = new LinkedHashMap<>();
		for (RegistryHashKey k : keys) distinct.putIfAbsent(k.lookupKey(), k);
		List<RegistryHashKey> list = new ArrayList<>(distinct.values());
		if (list.size() > MAX_ENQUEUE) {
			log.warn("registry hash enqueue: {} keys over the cap of {} were not queued", list.size() - MAX_ENQUEUE,
					MAX_ENQUEUE);
			list = list.subList(0, MAX_ENQUEUE);
		}
		Timestamp now = Timestamp.from(Instant.now());
		int inserted = 0;
		for (int n : jdbc.batchUpdate("INSERT INTO rearm.registry_hashes (uuid, lookup_key, ecosystem, state, attempts,"
				+ " next_attempt_at, record_data, created_date, last_updated_date) VALUES (?, ?, ?, 'PENDING', 0, ?,"
				+ " '{}'::jsonb, ?, ?) ON CONFLICT (lookup_key) DO NOTHING",
				list.stream().map(k -> new Object[] {UUID.randomUUID(), k.lookupKey(), k.ecosystem().purlType(), now,
						now, now}).toList())) {
			if (n > 0) inserted += n;
		}
		return inserted;
	}

	/**
	 * The lookup keys of the eligible nodes of {@code document} for {@code org} (3.4), the org's skip patterns
	 * applied; none unless both switches are on.
	 */
	public List<RegistryHashKey> eligibleKeys(UUID org, JsonNode document) {
		if (!enabledFor(org)) return List.of();
		return RegistryHashKey.keysOf(document, orgSettings(org).patternsOrEmpty(), hosts());
	}

	/**
	 * The lookup mutation's re-queue (3.3, 3.7): NOT_FOUND and FAILED rows among {@code lookupKeys} get
	 * {@code attempts} 0 and are due now; FOUND, AMBIGUOUS, TOO_LARGE and MISMATCH are left as they are.
	 *
	 * @return how many rows were reset
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int requeue(Collection<String> lookupKeys) {
		if (null == lookupKeys || lookupKeys.isEmpty()) return 0;
		return jdbc.update("UPDATE rearm.registry_hashes SET attempts = 0, next_attempt_at = now(),"
				+ " last_updated_date = now() WHERE lookup_key = ANY(?) AND state IN ('NOT_FOUND', 'FAILED')",
				(Object) lookupKeys.toArray(new String[0]));
	}

	// ------------------------------------------------------------------ reads

	/**
	 * The {@code registryHash} of each hashless component (3.7), from its registry lookup key (null: not eligible):
	 * OFF while either switch is off for {@code org}; NOT_APPLICABLE without a key; NOT_REQUESTED without a row;
	 * else the row's state, with registry, file and fetchedAt only for FOUND; {@code detail} a fixed sentence. One
	 * query for every key.
	 */
	public Map<String, Map<String, Object>> lookups(UUID org, Map<String, String> registryKeyByComponentKey) {
		Map<String, Map<String, Object>> out = new LinkedHashMap<>();
		boolean on = enabledFor(org);
		Map<String, RegistryHash> rows = on ? rows(registryKeyByComponentKey.values().stream()
				.filter(Objects::nonNull).toList()) : Map.of();
		registryKeyByComponentKey.forEach((componentKey, registryKey) -> {
			RegistryHashLookupState state;
			RegistryHash row = null;
			if (!on) state = RegistryHashLookupState.OFF;
			else if (null == registryKey) state = RegistryHashLookupState.NOT_APPLICABLE;
			else if (null == (row = rows.get(registryKey))) state = RegistryHashLookupState.NOT_REQUESTED;
			else state = RegistryHashLookupState.of(row.getState());
			Map<String, Object> dto = new LinkedHashMap<>();
			dto.put("state", state);
			boolean found = null != row && RegistryHashState.FOUND == row.getState() && null != row.getRecordData();
			dto.put("registry", found ? row.getRecordData().registry() : null);
			dto.put("file", found ? row.getRecordData().file() : null);
			dto.put("fetchedAt", found ? WireInstants.utc(row.getRecordData().fetchedAt()) : null);
			dto.put("detail", RegistryHashTexts.detail(state));
			out.put(componentKey, dto);
		});
		return out;
	}

	/** The rows of {@code lookupKeys}, by lookup key. */
	public Map<String, RegistryHash> rows(Collection<String> lookupKeys) {
		Map<String, RegistryHash> out = new LinkedHashMap<>();
		if (null == lookupKeys || lookupKeys.isEmpty()) return out;
		registryHashRepository.findByLookupKeyIn(lookupKeys).forEach(r -> out.put(r.getLookupKey(), r));
		return out;
	}

	/**
	 * The FOUND rows of {@code lookupKeys}, by lookup key: the only rows ever served. Read in chunks of
	 * {@value #READ_CHUNK} keys, so a document of any size stays under the driver's bind parameter limit.
	 */
	public Map<String, RegistryHash> found(Collection<String> lookupKeys) {
		Map<String, RegistryHash> out = new LinkedHashMap<>();
		if (null == lookupKeys || lookupKeys.isEmpty()) return out;
		List<String> all = new ArrayList<>(new LinkedHashSet<>(lookupKeys));
		for (int i = 0; i < all.size(); i += READ_CHUNK) {
			registryHashRepository.findByLookupKeyInAndState(all.subList(i, Math.min(all.size(), i + READ_CHUNK)),
					RegistryHashState.FOUND).forEach(r -> out.put(r.getLookupKey(), r));
		}
		return out;
	}

	/** At most this many keys per read of {@link #found}. */
	static final int READ_CHUNK = 1000;

	/**
	 * The FOUND facts of {@code lookupKeys} as the support injection seam writes them (FDAW-168 3.6, built as
	 * FDAW-208), by lookup key; a FOUND row without a hash, registry, file or instant is left out.
	 */
	public Map<String, RegistryHashFacts.Fact> foundFacts(Collection<String> lookupKeys) {
		Map<String, RegistryHashFacts.Fact> out = new LinkedHashMap<>();
		found(lookupKeys).forEach((k, row) -> RegistryHashFacts.Fact.of(row.getRecordData())
				.ifPresent(f -> out.put(k, f)));
		return out;
	}

	// ------------------------------------------------------------------ the draft fingerprint (FDAW-168 3.12)

	/** The line of a draft's fingerprint that says both switches are on for its organization. */
	public static final String ORG_LINE_PREFIX = "registryHashOrg:";
	/** The line of a draft's fingerprint per FOUND key its SBOM's hashless nodes name. */
	public static final String HASH_LINE_PREFIX = "registryHash:";

	/**
	 * The purls a draft build records ({@code DraftBuild.registryPurls}, FDAW-168 3.12, built as FDAW-208): of every
	 * component node of the merged, injected {@code document} the build pins ({@link RegistryHashKey#nodes}: every
	 * depth and the root's children, never the root), in document order and distinct, the {@code purl} of each node
	 * that is not marked {@link SupportBomInjector#PROP_SELF}, is hashless in the SBOM the build produced (no
	 * {@code hashes}, or {@code hashes} this task wrote: {@link SupportBomInjector#PROP_HASH_ORIGIN} =
	 * {@link SupportBomInjector#HASH_ORIGIN_PACKAGE_REGISTRY}) and has a key with no skip pattern (the patterns are
	 * applied when the lines are read). Recorded whether or not the switches are on.
	 */
	public List<String> registryPurlsOf(JsonNode document) {
		return registryPurlsOf(document, hosts());
	}

	/** {@link #registryPurlsOf(JsonNode)} with the hosts given. */
	public static List<String> registryPurlsOf(JsonNode document, RegistryHosts hosts) {
		LinkedHashSet<String> out = new LinkedHashSet<>();
		for (ObjectNode n : RegistryHashKey.nodes(document)) {
			if (carries(n, SupportBomInjector.PROP_SELF, "true")) continue;
			JsonNode hashes = n.get("hashes");
			boolean hashless = null == hashes || hashes.isNull() || (hashes.isArray() && hashes.isEmpty());
			if (!hashless && !carries(n, SupportBomInjector.PROP_HASH_ORIGIN,
					SupportBomInjector.HASH_ORIGIN_PACKAGE_REGISTRY)) {
				continue;
			}
			JsonNode purl = n.get("purl");
			if (null == purl || !purl.isString()) continue;
			String p = purl.asString();
			if (RegistryHashKey.ofPurl(p, List.of(), hosts).isPresent()) out.add(p);
		}
		return new ArrayList<>(out);
	}

	/**
	 * The registry lines of a draft's fingerprint (FDAW-168 3.12): none unless the instance switch and the
	 * organization setting are both on; else {@code registryHashOrg:<org>=on} and, per purl of
	 * {@code registryPurls} whose key with the organization's skip patterns read now has a FOUND row,
	 * {@code registryHash:<lookup key>=<file>|<fetchedAt>}, distinct by key: exactly the hashes the seam writes now.
	 * A null {@code registryPurls} (a build made before this change) adds the first line only. Read-only, one query,
	 * inside the caller's transaction.
	 */
	public List<String> fingerprintLines(UUID org, List<String> registryPurls) {
		if (!enabledFor(org)) return List.of();
		List<String> lines = new ArrayList<>();
		lines.add(ORG_LINE_PREFIX + org + "=on");
		foundFactsOf(org, registryPurls).forEach((key, fact) -> lines.add(HASH_LINE_PREFIX + key + "=" + fact.file()
				+ "|" + fact.fetchedAt()));
		return lines;
	}

	/**
	 * The FOUND facts by lookup key of a draft build's {@code registryPurls}, exactly as {@link #fingerprintLines}
	 * derives its {@code registryHash:} lines (FDAW-399 3.4): empty unless both switches are on for {@code org} and
	 * there is a purl; else each purl's key with the organization's skip patterns read now and the registry hosts,
	 * distinct, and the FOUND rows of those keys. Read-only, one query, inside the caller's transaction.
	 */
	public Map<String, RegistryHashFacts.Fact> foundFactsOf(UUID org, List<String> registryPurls) {
		if (!enabledFor(org) || null == registryPurls || registryPurls.isEmpty()) return Map.of();
		List<String> patterns = orgSettings(org).patternsOrEmpty();
		RegistryHosts hosts = hosts();
		LinkedHashSet<String> keys = new LinkedHashSet<>();
		for (String purl : registryPurls) {
			RegistryHashKey.ofPurl(purl, patterns, hosts).ifPresent(k -> keys.add(k.lookupKey()));
		}
		return foundFacts(keys);
	}

	private static boolean carries(ObjectNode node, String name, String value) {
		JsonNode props = node.get("properties");
		if (null == props || !props.isArray()) return false;
		for (JsonNode p : props) {
			JsonNode n = p.get("name");
			JsonNode v = p.get("value");
			if (null != n && n.isString() && name.equals(n.asString()) && null != v && v.isString()
					&& value.equals(v.asString())) {
				return true;
			}
		}
		return false;
	}
}
