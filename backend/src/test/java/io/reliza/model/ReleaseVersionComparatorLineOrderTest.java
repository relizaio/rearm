/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData.ReleaseVersionComparator;

/**
 * TPF-182 design row T-153 (child 3, TPF-193), a unit test without a Spring context: the first lines of
 * {@link ReleaseVersionComparator} (design 3.5.1 point 4). Two releases without a line order compare as at the
 * child's base; two with one compare by it, highest first, whatever their versions, schema, pin and dates say; a
 * release with a line order comes before one without, in both argument orders; and the order is total.
 *
 * <p>The expected signs of the table of (a) were derived from the comparator's body at the child's base
 * ({@code git show HEAD:backend/src/main/java/io/reliza/model/ReleaseData.java}, unchanged below the new first
 * lines): no schema or no pin, by creation date, newest first; both conforming to schema and pin, by the
 * versioning library (higher first); one conforming, it first; neither, by creation date, or for pin
 * {@code major} by the version strings as text, the greater string first.
 */
class ReleaseVersionComparatorLineOrderTest {

	private static final ZonedDateTime D0 = ZonedDateTime.parse("2026-01-01T00:00:00Z");
	private static final ZonedDateTime D1 = D0.plusHours(1);

	private static ReleaseData release(String version, ZonedDateTime created, String lineOrder) {
		ReleaseData rd = new ReleaseData();
		rd.setVersion(version);
		rd.setCreatedDate(created);
		rd.setLineOrder(lineOrder);
		return rd;
	}

	/** A well-formed key whose order is {@code rank}'s (200 characters of 0-9, a-f and -). */
	private static String key(int rank) {
		String uuid = UUID.randomUUID().toString();
		String k = String.format("%018d", rank) + "0".repeat(200 - 18 - uuid.length()) + uuid;
		assertTrue(ReleaseData.isLineOrderKey(k), k);
		return k;
	}

	/** One row of the table of (a): the comparator's schema and pin, two releases, the expected sign. */
	private record Pair(String what, String schema, String pin, String v1, ZonedDateTime d1, String v2,
			ZonedDateTime d2, int sign) {}

	/** The table of (a): pairs without a line order; the signs are the base's (see the class javadoc). */
	private static final List<Pair> TABLE = List.of(
			// no schema: creation date, newest first, whatever the versions
			new Pair("no schema, o2 newer", null, "semver", "2.0.0", D0, "1.0.0", D1, 1),
			new Pair("no schema, o1 newer", null, "semver", "1.0.0", D1, "2.0.0", D0, -1),
			// no pin: the same
			new Pair("no pin, o2 newer", "semver", null, "2.0.0", D0, "1.0.0", D1, 1),
			new Pair("no pin, o1 newer", "semver", "", "1.0.0", D1, "2.0.0", D0, -1),
			// semver, two conforming: the versioning library, higher first, whatever the dates
			new Pair("two conforming, o2 higher", "semver", "semver", "1.2.3", D1, "1.2.10", D0, 1),
			new Pair("two conforming, o1 higher", "semver", "semver", "2.0.0", D0, "1.9.9", D1, -1),
			new Pair("two conforming, equal", "semver", "semver", "1.0.0", D0, "1.0.0", D1, 0),
			// semver, two non-conforming: creation date, newest first
			new Pair("two non-conforming, o2 newer", "semver", "semver", "1.2.10.0", D0, "1.2.3.1", D1, 1),
			new Pair("two non-conforming, o1 newer", "semver", "semver", "1.2.10.0", D1, "1.2.3.1", D0, -1),
			// semver, one of each: the conforming one first, whatever the dates
			new Pair("one of each, o1 conforms", "semver", "semver", "1.2.3", D0, "1.2.10.0", D1, -1),
			new Pair("one of each, o2 conforms", "semver", "semver", "latest", D1, "0.0.1", D0, 1),
			// pin major: two that do not conform are compared as text, the greater string first
			new Pair("major, text, o2 greater", "semver", "major", "10.0.0", D1, "9.0.0", D0, 1),
			new Pair("major, text, o1 greater", "major", "major", "release-b", D0, "release-a", D1, -1),
			new Pair("major, text, equal", "major", "major", "release-a", D0, "release-a", D1, 0),
			// pin major: two that conform go to the library
			new Pair("major, conforming, o2 higher", "major", "major", "5", D1, "7", D0, 1),
			// equal creation dates where the date decides
			new Pair("equal dates, no schema", null, null, "1.0.0", D0, "2.0.0", D0, 0),
			new Pair("equal dates, two non-conforming", "semver", "semver", "a", D0, "b", D0, 0),
			new Pair("equal dates, two conforming", "semver", "semver", "1.0.0", D0, "1.0.1", D0, 1));

	/**
	 * T-153 (a): every pair without a line order compares with the sign the table writes (the base's), in both
	 * argument orders (the reversed sign).
	 */
	@Test
	void t153_pairsWithoutALineOrderCompareAsAtTheBase() {
		for (Pair p : TABLE) {
			ReleaseVersionComparator c = new ReleaseVersionComparator(p.schema(), p.pin());
			ReleaseData a = release(p.v1(), p.d1(), null);
			ReleaseData b = release(p.v2(), p.d2(), null);
			assertEquals(p.sign(), Integer.signum(c.compare(a, b)), p.what());
			assertEquals(-p.sign(), Integer.signum(c.compare(b, a)), p.what() + ", reversed");
		}
	}

	/**
	 * T-153 (b): two with a line order whose versions, creation dates, schema and pin all say the opposite: the
	 * higher key is first.
	 */
	@Test
	void t153_twoWithALineOrderCompareByItHighestFirst() {
		String[][] combos = { { null, null }, { "semver", "semver" }, { "semver", "major" }, { "major", "major" },
				{ "semver", null } };
		for (String[] sp : combos) {
			ReleaseVersionComparator c = new ReleaseVersionComparator(sp[0], sp[1]);
			// lower version, older, but the higher key
			ReleaseData high = release("1.0.0", D0, key(2));
			ReleaseData low = release("2.0.0", D1, key(1));
			assertTrue(c.compare(high, low) < 0, sp[0] + "/" + sp[1]);
			assertTrue(c.compare(low, high) > 0, sp[0] + "/" + sp[1]);
			// the base alone would have put the other first
			ReleaseData highPlain = release("1.0.0", D0, null);
			ReleaseData lowPlain = release("2.0.0", D1, null);
			assertTrue(c.compare(highPlain, lowPlain) > 0, "control: without keys the other is first");
		}
	}

	/** T-153 (c): one with a line order and one without: the one with it is first, in both argument orders. */
	@Test
	void t153_oneWithALineOrderIsBeforeOneWithout() {
		String[][] combos = { { null, null }, { "semver", "semver" }, { "semver", "major" } };
		for (String[] sp : combos) {
			ReleaseVersionComparator c = new ReleaseVersionComparator(sp[0], sp[1]);
			ReleaseData with = release("0.0.1", D0, key(0));
			ReleaseData without = release("9.0.0", D1, null);
			assertEquals(-1, Integer.signum(c.compare(with, without)), sp[0] + "/" + sp[1]);
			assertEquals(1, Integer.signum(c.compare(without, with)), sp[0] + "/" + sp[1]);
		}
	}

	/**
	 * T-153 (d): 20 shuffles of 10 releases with a line order and 10 without sort to one order: the keyed ones
	 * first, highest key first; then the others by the base's rule.
	 */
	@Test
	void t153_shufflesSortToOneOrder() {
		ReleaseVersionComparator c = new ReleaseVersionComparator("semver", "semver");
		List<ReleaseData> all = new ArrayList<>();
		List<ReleaseData> keyed = new ArrayList<>();
		List<ReleaseData> plain = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			// keyed: versions and dates against the key order
			ReleaseData k = release("1.0." + (20 - i), D0.plusMinutes(10 - i), key(i));
			keyed.add(k);
			// plain: five conforming, five not, distinct versions and dates
			String v = i < 5 ? "3.0." + i : "x-" + i;
			plain.add(release(v, D0.plusMinutes(100 + i), null));
		}
		all.addAll(keyed);
		all.addAll(plain);
		List<ReleaseData> expected = new ArrayList<>(keyed);
		Collections.reverse(expected);
		// plain: conforming first by the library (3.0.4 .. 3.0.0), then non-conforming newest first (x-9 .. x-5)
		for (int i = 4; i >= 0; i--) expected.add(plain.get(i));
		for (int i = 9; i >= 5; i--) expected.add(plain.get(i));
		Random random = new Random(153);
		Comparator<GenericReleaseData> comparator = c;
		for (int s = 0; s < 20; s++) {
			List<ReleaseData> shuffled = new ArrayList<>(all);
			Collections.shuffle(shuffled, random);
			shuffled.sort(comparator);
			assertEquals(ids(expected), ids(shuffled), "shuffle " + s);
		}
	}

	/** The versions in order: every version of (d) is distinct. */
	private static List<String> ids(List<ReleaseData> l) {
		return l.stream().map(ReleaseData::getVersion).toList();
	}
}
