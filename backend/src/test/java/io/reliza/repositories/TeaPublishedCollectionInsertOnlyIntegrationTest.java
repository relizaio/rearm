/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.TeaPublishedCollection;
import io.reliza.ws.App;

/**
 * FDAW-373 (security review F-3): a TEA collection version is written once. Every save is an INSERT
 * ({@link TeaPublishedCollection#isNew()} is always true), so a second write of a stored (uuid, version), new or
 * loaded, is refused and the stored row is unchanged; with {@code @Immutable} a merge would instead be silently ignored.
 */
@SpringBootTest(classes = {App.class})
class TeaPublishedCollectionInsertOnlyIntegrationTest {

	private static final String ROWS = "SELECT uuid, version, org, release, created_date, created_by, schema_version,"
			+ " CAST(record_data AS text) AS record_data, document, document_sha256, signature"
			+ " FROM rearm.tea_collections WHERE uuid = ? ORDER BY version";

	@Autowired private TeaPublishedCollectionRepository repository;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private PlatformTransactionManager transactionManager;

	private final UUID publication = UUID.randomUUID();
	private final UUID org = UUID.randomUUID();
	private final UUID release = UUID.randomUUID();

	private TeaPublishedCollection version1(String document, char sha) {
		TeaPublishedCollection c = new TeaPublishedCollection();
		c.setUuid(publication);
		c.setVersion(1);
		c.setOrg(org);
		c.setRelease(release);
		c.setRecordData(Map.of("document", document));
		c.setDocument(document);
		c.setDocumentSha256(String.valueOf(sha).repeat(64));
		return c;
	}

	/** Version 1 stored through the repository, and its row as the database holds it. */
	private List<Map<String, Object>> storeFirst(TransactionTemplate tx) {
		tx.executeWithoutResult(s -> repository.save(version1("first", 'a')));
		List<Map<String, Object>> stored = jdbc.queryForList(ROWS, publication);
		assertEquals(1, stored.size());
		assertEquals("first", stored.get(0).get("document"));
		return stored;
	}

	@AfterEach
	void removeRows() {
		jdbc.update("DELETE FROM rearm.tea_collections WHERE uuid = ?", publication);
	}

	/** A new instance of a stored key with other content: an INSERT refused on tea_collections_pk; the row unchanged. */
	@Test
	void aSecondSaveOfOneKeyFailsOnThePrimaryKey() {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		List<Map<String, Object>> stored = storeFirst(tx);

		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
				() -> tx.executeWithoutResult(s -> repository.save(version1("second", 'b'))));
		assertTrue(String.valueOf(e.getMostSpecificCause().getMessage()).contains("tea_collections_pk"),
				e.getMostSpecificCause().getMessage());
		assertEquals(stored, jdbc.queryForList(ROWS, publication), "the stored row is unchanged");
	}

	/** A loaded row, changed and saved: still an INSERT, so refused, never a merge; the row unchanged. */
	@Test
	void aSaveOfALoadedChangedRowIsRefused() {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		List<Map<String, Object>> stored = storeFirst(tx);

		TeaPublishedCollection loaded = repository.findVersion(publication, 1).orElseThrow();
		assertTrue(loaded.isNew(), "a loaded row is still saved as an INSERT");
		loaded.setDocument("changed");
		loaded.setDocumentSha256("c".repeat(64));
		assertThrows(DataAccessException.class, () -> tx.executeWithoutResult(s -> repository.save(loaded)));
		assertEquals(stored, jdbc.queryForList(ROWS, publication), "the stored row is unchanged");
	}
}
