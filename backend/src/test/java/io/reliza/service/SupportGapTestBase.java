/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.reliza.model.JustifiedUnknownReason;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponentPage;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportData;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapFilter;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapNamespaceForm;
import io.reliza.model.SupportGaps;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-22 fixtures: support rows written straight to the table (a person's, a sweep's, a supplier's), the gap
 * read, the page walked under a gap filter, and {@link #filterOf}, the Java twin of the UI's {@code filterOf}
 * (3.6 item 1): exactly the members a group requires.
 */
abstract class SupportGapTestBase extends SupportRuleTestBase {

	@Autowired SupportGapService supportGapService;

	/** A release of the test's organization holding fresh non-root components of {@code keys}, by key. */
	Map<String, UUID> releaseOf(UUID release, String... keys) {
		Map<String, UUID> out = new LinkedHashMap<>();
		var rows = components(org, release, List.of(keys), false);
		for (int i = 0; i < keys.length; i++) out.put(keys[i], rows.get(i).getUuid());
		return out;
	}

	UUID newRelease() throws Exception {
		return componentReleaseIn(org, null).release();
	}

	/** Writes {@code data} as the component's support row. */
	void row(UUID component, String key, SupportData data) {
		SbomComponentSupport row = supportRowRepository.findBySbomComponentUuid(component).orElse(null);
		if (null == row) {
			row = new SbomComponentSupport();
			row.setSbomComponentUuid(component);
			row.setOrg(org.getUuid());
			row.setCanonicalPurl(key);
		}
		row.setSupportData(data);
		supportRowRepository.save(row);
	}

	static String now() {
		return ZonedDateTime.now().toInstant().toString();
	}

	/** A person's level of support, or a sweep's when {@code bulkAct} is set. */
	static SupportData manualLevel(UUID bulkAct) {
		return new SupportData(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED, null, SupportSource.MANUAL,
				now(), random(), null, Map.of(), null, bulkAct);
	}

	/** A row whose only content is an END_OF_SUPPORT date from {@code source}. */
	static SupportData dateOnly(SupportSource source, SupportState state) {
		Map<SupportMilestoneType, SupportMilestoneFact> m = new EnumMap<>(SupportMilestoneType.class);
		m.put(SupportMilestoneType.END_OF_SUPPORT, new SupportMilestoneFact("2030-01-01", source, null,
				SupportSource.MANUAL == source ? random() : null, null));
		return new SupportData(null, state, null, null, now(), null, null, m, null, null);
	}

	/** A row whose only content is an END_OF_SUPPORT justified unknown. */
	static SupportData unknownOnly(JustifiedUnknownReason code, UUID bulkAct, UUID assertedBy) {
		Map<JustifiedUnknownField, JustifiedUnknown> u = new EnumMap<>(JustifiedUnknownField.class);
		u.put(JustifiedUnknownField.END_OF_SUPPORT, new JustifiedUnknown(code, null, bulkAct, assertedBy, now()));
		return new SupportData(null, SupportState.ATTESTED, null, null, now(), assertedBy, null, Map.of(), u, bulkAct);
	}

	/** A recorded bulk act receipt of the test's organization, by a fresh user. */
	UUID act(SupportBulkActKind kind, Map<String, Object> selector, UUID by) {
		UUID act = UUID.randomUUID();
		supportBulkActService.record(new SupportBulkActService.Receipt(act, org.getUuid(), kind, null, null, selector,
				List.of("x"), 1, by, Map.of()));
		return act;
	}

	SupportGaps gaps(UUID release) {
		return supportGapService.summarise(org.getUuid(), release);
	}

	static SupportGapFactSummary fact(SupportGaps g, SupportGapFact f) {
		return g.facts().get(f.ordinal());
	}

	/** Every component id of the release under the filters, walked page by page with the cursor. */
	List<UUID> walk(UUID release, SupportAttestationFilter attestation, String search, SupportGapFilter gap)
			throws Exception {
		List<UUID> out = new ArrayList<>();
		UUID after = null;
		long total = -1;
		for (int i = 0; i < 1000; i++) {
			SbomComponentPage p = sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
					attestation, search, 7, after, gap);
			if (total < 0) total = p.totalCount();
			out.addAll(p.componentUuids());
			if (!p.hasMore()) break;
			after = p.endCursor();
		}
		assertEquals(total, out.size(), "the page's total is what the walk visits");
		return out;
	}

	List<UUID> walk(UUID release, SupportGapFilter gap) throws Exception {
		return walk(release, SupportAttestationFilter.ALL, null, gap);
	}

	long pageTotal(UUID release, SupportAttestationFilter attestation, SupportGapFilter gap) throws Exception {
		return sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release, attestation, null, 50, null,
				gap).totalCount();
	}

	/** The members a group requires (the UI's {@code filterOf}), validated as the resolver validates them. */
	static SupportGapFilter filterOf(SupportGapFact fact, SupportGapGroup g) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("fact", fact.name());
		m.put("kind", g.kind().name());
		switch (g.kind()) {
			case RULE -> {
				m.put("rule", g.rule().uuid().toString());
				m.put("ruleVersion", g.rule().version());
			}
			case BULK -> m.put("bulkAct", g.bulkAct().uuid().toString());
			case MISSING -> {
				m.put("namespaceForm", g.namespaceForm().name());
				if (null != g.type()) m.put("type", g.type());
				if (SupportGapNamespaceForm.NAMESPACE == g.namespaceForm()) m.put("namespaceKey", g.namespaceKey());
			}
			default -> { }
		}
		if (SupportGapFact.END_OF_SUPPORT == fact && null != g.basis()) {
			m.put("basis", g.basis().name());
			if (null != g.reason()) m.put("reason", g.reason().name());
		}
		return SupportGapFilter.validated(m);
	}

	static SupportGapFilter filter(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return SupportGapFilter.validated(m);
	}

	/** Every group of a fact the read serves, each with a filter: sources, withdrawn, types and namespaces. */
	static List<SupportGapGroup> everyGroup(SupportGapFactSummary f) {
		List<SupportGapGroup> all = new ArrayList<>(f.sources());
		all.addAll(f.withdrawnGroups());
		all.addAll(f.missingByType());
		all.addAll(f.missingByNamespace());
		return all;
	}

	/** Each group's page walks exactly {@code count} components, and the source groups do not overlap. */
	void assertEveryGroupRoundTrips(UUID release, SupportGapFact fact, SupportGapFactSummary f) throws Exception {
		Set<UUID> seen = new HashSet<>();
		for (SupportGapGroup g : everyGroup(f)) {
			List<UUID> members = walk(release, filterOf(fact, g));
			assertEquals(g.count(), members.size(), fact + " " + g);
			if (g.kind().isSource()) {
				for (UUID u : members) assertEquals(true, seen.add(u), "a component in two sources: " + g);
			}
		}
		if (f.missingDev() > 0) {
			assertEquals(f.missingDev(), walk(release, filter("fact", fact.name(), "kind", "MISSING_DEV")).size());
		}
	}

	static SupportGapGroup only(List<SupportGapGroup> groups, SupportGapGroupKind kind) {
		List<SupportGapGroup> of = groups.stream().filter(g -> kind == g.kind()).toList();
		assertEquals(1, of.size(), kind + " in " + groups);
		return of.get(0);
	}

	static int sum(List<SupportGapGroup> groups, SupportGapGroupKind kind) {
		return groups.stream().filter(g -> kind == g.kind()).mapToInt(SupportGapGroup::count).sum();
	}
}
