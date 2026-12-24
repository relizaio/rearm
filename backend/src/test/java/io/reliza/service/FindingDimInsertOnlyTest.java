/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import io.reliza.repositories.FindingDimRepository;
import io.reliza.repositories.InsertOnlyRecordsTest;

/**
 * FDAW-374: rearm.finding_dim is insert-only. Its repository only reads (no method saves, inserts, updates, deletes or
 * removes, and every query is a SELECT), and the one INSERT, the JDBC batch text DIM_INSERT_SQL, is an INSERT into
 * finding_dim that does nothing on conflict and never updates. The entity's @Immutable is held by InsertOnlyRecordsTest.
 * Shared: the CE mirror runs it too.
 */
class FindingDimInsertOnlyTest {

	@Test
	void theRepositoryOnlyReads() {
		InsertOnlyRecordsTest.assertInsertOnly(FindingDimRepository.class);
		List<String> writers = Arrays.stream(FindingDimRepository.class.getMethods()).map(Method::getName)
				.filter(n -> n.startsWith("save") || n.startsWith("insert") || n.startsWith("update")
						|| n.startsWith("delete") || n.startsWith("remove"))
				.toList();
		assertEquals(List.of(), writers);
		List<String> queries = Arrays.stream(FindingDimRepository.class.getMethods())
				.filter(m -> m.isAnnotationPresent(Query.class)).map(Method::getName).toList();
		assertEquals(List.of("findByOrgAndHashes"), queries, "the scan finds the query it is about");
		for (Method m : FindingDimRepository.class.getMethods()) {
			Query q = m.getAnnotation(Query.class);
			if (q != null) {
				assertTrue(q.value().strip().toUpperCase(Locale.ROOT).startsWith("SELECT "), m.toString());
			}
		}
	}

	@Test
	void theOneInsertDoesNothingOnConflictAndNeverUpdates() {
		String sql = FindingDimBackfillService.DIM_INSERT_SQL;
		String upper = sql.toUpperCase(Locale.ROOT);
		assertTrue(upper.startsWith("INSERT INTO REARM.FINDING_DIM "), sql);
		assertTrue(upper.endsWith(" ON CONFLICT (ORG, DIM_HASH) DO NOTHING"), sql);
		assertEquals(1, upper.split("INSERT", -1).length - 1, sql);
		assertFalse(upper.contains("UPDATE"), sql);
		assertFalse(upper.contains("DELETE"), sql);
	}
}
