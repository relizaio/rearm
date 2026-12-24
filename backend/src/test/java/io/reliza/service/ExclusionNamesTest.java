/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.service.ExclusionNames.NameList;
import io.reliza.service.ExclusionNames.RemovedComponent;
import io.reliza.service.ExclusionNames.RemovedComponents;

/**
 * FDAW-369 T-6b (architecture 3.2, 3.9): the names record FDAW-370 reads, its field rule (F-11, the same as rebom's
 * cutField and wellFormedField) and what "recorded" means. No Spring.
 */
class ExclusionNamesTest {

	private static final String DEV = SupportBomInjector.DEV_COMPONENTS_EXCLUDED_PROPERTY;
	private static final String EXCLUDED = SupportBomInjector.EXCLUDED_SCOPE_DROPPED_PROPERTY;
	private static final String OPTIONAL = SupportBomInjector.OPTIONAL_SCOPE_DROPPED_PROPERTY;
	private static final String EMOJI = new String(Character.toChars(0x1F600));
	private static final char FFFD = (char) 0xFFFD;

	private static RemovedComponent c(String name, String version, String purl) {
		return new RemovedComponent(null, name, version, purl);
	}

	@Test
	void aCompleteListIsRecordedWithItsEntriesAndPurls() {
		ExclusionNames names = new ExclusionNames(Map.of(DEV, NameList.of(List.of(c("b", "2", "pkg:npm/b@2"),
				c("a", "1", "pkg:npm/a@1")))));

		RemovedComponents r = names.removedComponentsOf(DEV);

		assertTrue(r.recorded());
		assertEquals(List.of("a 1", "b 2"), r.components().stream().map(RemovedComponent::text).toList());
		assertEquals(List.of("pkg:npm/a@1", "pkg:npm/b@2"), r.components().stream().map(RemovedComponent::purl).toList());
	}

	@Test
	void aTruncatedListIsNotRecordedButKeepsItsEntries() {
		ExclusionNames names = new ExclusionNames(Map.of(EXCLUDED, NameList.of(List.of(c("a", "1", null)), true)));

		RemovedComponents r = names.removedComponentsOf(EXCLUDED);

		assertFalse(r.recorded());
		assertEquals(List.of("a 1"), r.components().stream().map(RemovedComponent::text).toList());
		assertTrue(NameList.of(List.of(c("a", "1", null)), true).truncated(), "truncated is kept");
	}

	@Test
	void anAbsentPropertyAndANullRecordAreNotRecordedAndEmpty() {
		ExclusionNames names = new ExclusionNames(Map.of(DEV, NameList.of(List.of(c("a", "1", null)))));

		RemovedComponents absent = names.removedComponentsOf(OPTIONAL);
		RemovedComponents ofNull = ExclusionNames.removedComponentsOf(null, DEV);

		assertFalse(absent.recorded());
		assertTrue(absent.components().isEmpty());
		assertFalse(ofNull.recorded());
		assertTrue(ofNull.components().isEmpty());
		assertTrue(ExclusionNames.removedComponentsOf(names, DEV).recorded());
	}

	@Test
	void emptyFieldsReadAsNullALongNameIsCutALongPurlIsLeftOut() {
		RemovedComponent empty = new RemovedComponent("", "", "", "");
		assertNull(empty.group());
		assertNull(empty.name());
		assertNull(empty.version());
		assertNull(empty.purl());
		assertEquals("(no name) (no version)", empty.text());

		RemovedComponent longOnes = new RemovedComponent(null, "n".repeat(300), "1", "pkg:npm/" + "p".repeat(1100));
		assertEquals("n".repeat(ExclusionNames.FIELD_CAP), longOnes.name());
		assertNull(longOnes.purl());
	}

	@Test
	void distinctSortedAndCappedAtFiveHundred() {
		List<RemovedComponent> all = new ArrayList<>();
		for (int i = 599; i >= 0; i--) all.add(c(String.format("c%03d", i), "1", null));
		all.add(c("c000", "1", null));
		all.add(new RemovedComponent("g", "a", "1", null));

		NameList list = NameList.of(all);

		assertEquals(ExclusionNames.NAMES_CAP, list.components().size());
		assertEquals("c000 1", list.components().get(0).text());
		assertTrue(list.truncated());
		assertEquals(List.of("a 1", "a 1"), NameList.of(List.of(c("a", "1", "pkg:x/a@1?q"), c("a", "1", "pkg:x/a@1"),
				c("a", "1", "pkg:x/a@1"))).components().stream().map(RemovedComponent::text).toList(),
				"distinct by text and purl: two purls, two entries");
	}

	@Test
	void f11TheCutKeepsWholePairsAndEveryFieldIsWellFormed() {
		RemovedComponent split = c("a".repeat(255) + EMOJI, "1", null);
		assertEquals(255, split.name().length());
		assertTrue(split.name().endsWith("a"));

		RemovedComponent whole = c("b".repeat(254) + EMOJI, "1", null);
		assertEquals(256, whole.name().length());
		assertTrue(whole.name().endsWith(EMOJI));

		RemovedComponent bad = new RemovedComponent("g" + (char) 0 + "h", "c", "1" + (char) 0xD83D, null);
		assertEquals("1" + FFFD, bad.version());
		assertEquals("g" + FFFD + "h", bad.group());

		for (RemovedComponent r : List.of(split, whole, bad)) {
			RemovedComponent again = new RemovedComponent(r.group(), r.name(), r.version(), r.purl());
			assertEquals(r, again, "the cut is idempotent");
		}
	}

	@Test
	void theSevenConstantsAreTheDocumentTexts() {
		assertEquals(500, ExclusionNames.NAMES_CAP);
		assertEquals(256, ExclusionNames.FIELD_CAP);
		assertEquals(1024, ExclusionNames.PURL_CAP);
		assertEquals("/", ExclusionNames.GROUP_SEPARATOR);
		assertEquals(" ", ExclusionNames.VERSION_SEPARATOR);
		assertEquals("(no name)", ExclusionNames.NO_NAME);
		assertEquals("(no version)", ExclusionNames.NO_VERSION);
	}
}
