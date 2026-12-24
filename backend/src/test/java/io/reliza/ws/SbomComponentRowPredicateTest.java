/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import io.reliza.model.SafetyPackageState;
import io.reliza.model.SbomFindingsFilter;
import io.reliza.model.SbomSafetyFilter;

/**
 * SAFE-70 U1 (REQ-7003, REQ-7004): the page's row predicate over eight rows for all nine filter pairs. The
 * predicate reads the row's state, never its levels, and a pending marker does not make a row declared.
 */
class SbomComponentRowPredicateTest {

	/** One row: whether it has findings, its state, whether it lists levels, and whether it is pending. */
	record Row(String name, boolean findings, SafetyPackageState state, boolean levels, boolean pending) {}

	static final List<Row> ROWS = List.of(
		new Row("findings+declared", true, SafetyPackageState.DECLARED, true, false),
		new Row("findings+undeclared", true, SafetyPackageState.UNDECLARED, false, false),
		new Row("findings+notCounted", true, SafetyPackageState.NOT_COUNTED, false, false),
		new Row("clean+declared", false, SafetyPackageState.DECLARED, true, false),
		new Row("clean+undeclared", false, SafetyPackageState.UNDECLARED, false, true),
		new Row("clean+notCounted", false, SafetyPackageState.NOT_COUNTED, false, false),
		new Row("clean+undeclared+levels", false, SafetyPackageState.UNDECLARED, true, false),
		new Row("clean+notCounted+levels+pending", false, SafetyPackageState.NOT_COUNTED, true, true));

	final Map<UUID, Row> byId = new LinkedHashMap<>();

	{
		for (Row r : ROWS) byId.put(UUID.randomUUID(), r);
	}

	Set<String> kept(SbomFindingsFilter f, SbomSafetyFilter s) {
		Predicate<UUID> p = SbomComponentDataFetcher.rowPredicate(f, s, id -> byId.get(id).findings(),
			id -> byId.get(id).state());
		assertNotNull(p, f + "/" + s);
		Set<String> out = new LinkedHashSet<>();
		byId.forEach((id, row) -> {
			if (p.test(id)) out.add(row.name());
		});
		return out;
	}

	static Set<String> names(String... n) {
		return new LinkedHashSet<>(List.of(n));
	}

	@Test
	void allAndAllDoesNotNarrow() {
		assertNull(SbomComponentDataFetcher.rowPredicate(SbomFindingsFilter.ALL, SbomSafetyFilter.ALL, id -> {
			throw new AssertionError("findings read");
		}, id -> {
			throw new AssertionError("state read");
		}));
		assertNull(SbomComponentDataFetcher.rowPredicate(null, null, id -> true, id -> null), "null means ALL");
	}

	@Test
	void everyFilterPairKeepsExactlyItsRows() {
		assertEquals(names("findings+declared", "findings+undeclared", "findings+notCounted"),
			kept(SbomFindingsFilter.ANY, SbomSafetyFilter.ALL));
		assertEquals(names("clean+declared", "clean+undeclared", "clean+notCounted", "clean+undeclared+levels",
			"clean+notCounted+levels+pending"), kept(SbomFindingsFilter.NONE, SbomSafetyFilter.ALL));
		assertEquals(names("findings+declared", "clean+declared"), kept(SbomFindingsFilter.ALL, SbomSafetyFilter.DECLARED));
		assertEquals(names("findings+undeclared", "clean+undeclared", "clean+undeclared+levels"),
			kept(SbomFindingsFilter.ALL, SbomSafetyFilter.UNDECLARED));
		assertEquals(names("findings+declared"), kept(SbomFindingsFilter.ANY, SbomSafetyFilter.DECLARED));
		assertEquals(names("findings+undeclared"), kept(SbomFindingsFilter.ANY, SbomSafetyFilter.UNDECLARED));
		assertEquals(names("clean+declared"), kept(SbomFindingsFilter.NONE, SbomSafetyFilter.DECLARED));
		assertEquals(names("clean+undeclared", "clean+undeclared+levels"),
			kept(SbomFindingsFilter.NONE, SbomSafetyFilter.UNDECLARED));
	}

	@Test
	void declaredKeepsNoLevelledRowThatIsNotDeclaredAndPendingDoesNotDeclare() {
		Set<String> declared = kept(SbomFindingsFilter.ALL, SbomSafetyFilter.DECLARED);
		for (Row r : ROWS) {
			if (r.levels() && r.state() != SafetyPackageState.DECLARED) {
				assertEquals(false, declared.contains(r.name()), r.name());
			}
			if (r.pending()) assertEquals(false, declared.contains(r.name()), r.name() + ": pending is a marker");
		}
	}

	@Test
	void aNotCountedRowIsKeptOnlyUnderAll() {
		for (SbomFindingsFilter f : SbomFindingsFilter.values()) {
			for (SbomSafetyFilter s : SbomSafetyFilter.values()) {
				if (f == SbomFindingsFilter.ALL && s == SbomSafetyFilter.ALL) continue;
				Set<String> kept = kept(f, s);
				for (Row r : ROWS) {
					if (r.state() != SafetyPackageState.NOT_COUNTED) continue;
					boolean expected = s == SbomSafetyFilter.ALL && (f == SbomFindingsFilter.ALL || (f == SbomFindingsFilter.ANY) == r.findings());
					assertEquals(expected, kept.contains(r.name()), f + "/" + s + " " + r.name());
				}
			}
		}
	}

	@Test
	void aFilterReadsOnlyWhatItNeeds() {
		Predicate<UUID> byFindings = SbomComponentDataFetcher.rowPredicate(SbomFindingsFilter.ANY, SbomSafetyFilter.ALL,
			id -> true, id -> {
				throw new AssertionError("state read under safety ALL");
			});
		assertEquals(true, byFindings.test(UUID.randomUUID()));
		Predicate<UUID> bySafety = SbomComponentDataFetcher.rowPredicate(SbomFindingsFilter.ALL, SbomSafetyFilter.DECLARED,
			id -> {
				throw new AssertionError("findings read under findings ALL");
			}, id -> SafetyPackageState.DECLARED);
		assertEquals(true, bySafety.test(UUID.randomUUID()));
		Predicate<UUID> redacted = SbomComponentDataFetcher.rowPredicate(SbomFindingsFilter.ALL,
			SbomSafetyFilter.UNDECLARED, id -> true, id -> null);
		assertEquals(false, redacted.test(UUID.randomUUID()), "no state keeps nothing under a safety filter");
	}
}
