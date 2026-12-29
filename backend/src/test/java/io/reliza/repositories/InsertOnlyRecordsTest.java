/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Locale;

import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.GenericTypeResolver;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

import io.reliza.model.Audit;

/**
 * The record tables have no database trigger: that they are insert-only rests on their repositories and
 * entities, so this test holds both.
 * Shared: the CE mirror runs it too.
 */
public class InsertOnlyRecordsTest {

	@ParameterizedTest
	@ValueSource(classes = {ReleaseSbomVersionRepository.class, ReleaseVexVersionRepository.class,
			ReleaseSbomJustificationAuditRepository.class, SbomComponentOverlayAuditRepository.class,
			SbomComponentSupportAuditRepository.class, SupportBulkActRepository.class,
			PackageVexVersionRepository.class, TeaPublishedCollectionRepository.class,
			FindingDimRepository.class})
	void theRepositoryInsertsAndReadsAndTheEntityIsImmutable(Class<?> repository) {
		assertInsertOnly(repository);
		Class<?> entity = GenericTypeResolver.resolveTypeArguments(repository, Repository.class)[0];
		assertTrue(entity.isAnnotationPresent(Immutable.class), entity.getName());
	}

	/** {@code AuditRepository} is an ordinary repository: what is held here is that no row is updated, not deletes. */
	@Test
	void anAuditRowIsNeverUpdated() {
		assertTrue(Audit.class.isAnnotationPresent(Immutable.class));
	}

	/** {@code repository} declares no update and no delete, by name or by a modifying query. */
	public static void assertInsertOnly(Class<?> repository) {
		assertFalse(CrudRepository.class.isAssignableFrom(repository), repository.getName());
		for (Method m : repository.getMethods()) {
			String n = m.getName().toLowerCase(Locale.ROOT);
			assertFalse(n.contains("delete") || n.contains("remove") || n.contains("update"), m.toString());
			assertNull(m.getAnnotation(Modifying.class), m.toString());
		}
	}
}
