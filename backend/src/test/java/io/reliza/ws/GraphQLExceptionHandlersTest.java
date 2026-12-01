/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.GraphQLError;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.exceptions.AccountRefusedException;
import io.reliza.exceptions.ComponentRevisionConflictException;
import io.reliza.exceptions.RebomResponseTooLargeException;
import io.reliza.exceptions.RelizaException;

/**
 * Pins the user-facing error-surfacing contract the GitHub PR_VALIDATE
 * validation depends on: a {@link RelizaException} (a business/validation error)
 * must reach the client as a BAD_REQUEST carrying its message, while any other
 * exception is deliberately opaque.
 *
 * <p>{@code OssIntegrationDataFetcher#createIntegration} lets the
 * {@link RelizaException} propagate to {@link GraphQLExceptionHandlers#handleReliza}
 * for exactly this reason. Wrapping it in a {@code RuntimeException} (the bug this
 * follow-up fixes) would route it through {@link GraphQLExceptionHandlers#handleGeneric}
 * and surface a generic "Internal server error" instead of the actionable message.
 */
public class GraphQLExceptionHandlersTest {

	private final GraphQLExceptionHandlers handlers = new GraphQLExceptionHandlers();

	@Test
	public void relizaException_surfacesMessageAsBadRequest() {
		String msg = "GitHub integration with PR_VALIDATE capability requires a "
				+ "non-empty GitHub App private key (secret); none was provided";
		GraphQLError err = handlers.handleReliza(new RelizaException(msg), null);
		assertEquals(msg, err.getMessage(),
				"RelizaException message must reach the client verbatim");
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()),
				"RelizaException must be classified BAD_REQUEST, not a server error");
	}

	@Test
	public void genericException_isOpaqueServerError() {
		// The trap this follow-up avoids: wrapping a validation RelizaException in a
		// RuntimeException routes it here and hides the reason from the user.
		GraphQLError err = handlers.handleGeneric(new RuntimeException("boom: secret was blank"), null);
		assertTrue(err.getMessage().matches("Internal server error \\(ref [0-9a-f]{8}\\)"), err.getMessage());
		assertFalse(err.getMessage().contains("blank"),
				"the generic handler must not leak the underlying exception message");
	}

	/**
	 * T-7 (SCORE-19, ADR-3): an export whose answer from rebom is over the read limit is a named
	 * error with no extensions, never the opaque server error.
	 */
	@Test
	public void rebomResponseTooLarge_isNamedExportError() {
		GraphQLError err = handlers.handleRebomResponseTooLarge(
				new RebomResponseTooLargeException(new IllegalStateException("cause text")), null);
		assertEquals("Release SBOM export is too large to serve (limit 64 MB); "
				+ "export with fewer components (top-level only)", err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
		assertTrue(null == err.getExtensions() || err.getExtensions().isEmpty(), "no extensions");
	}

	/** TPF-61 row 20a: a stale component save carries the code, the revision and who changed it when. */
	@Test
	public void componentRevisionConflict_carriesCodeRevisionAndLastChange() {
		UUID u = UUID.randomUUID();
		ZonedDateTime d = ZonedDateTime.parse("2026-10-13T10:00:00Z");
		GraphQLError err = handlers.handleComponentRevisionConflict(
				new ComponentRevisionConflictException(4, 5, u, ProgrammaticType.MANUAL, null, d), null);
		assertEquals("Component was changed since it was read: expected revision 4, current revision 5", err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
		assertEquals(Map.of("code", "COMPONENT_REVISION_CONFLICT", "revision", 5, "lastUpdatedDate", "2026-10-13T10:00:00Z",
				"lastUpdatedBy", u.toString(), "lastUpdatedType", "MANUAL"), err.getExtensions());
	}

	/** TPF-61 row 20b: unknown values are left out, never sent as null. */
	@Test
	public void componentRevisionConflict_leavesUnknownValuesOut() {
		ZonedDateTime d = ZonedDateTime.parse("2026-10-13T10:00:00Z");
		GraphQLError err = handlers.handleComponentRevisionConflict(
				new ComponentRevisionConflictException(4, 5, null, null, null, d), null);
		assertEquals(Map.of("code", "COMPONENT_REVISION_CONFLICT", "revision", 5, "lastUpdatedDate", "2026-10-13T10:00:00Z"),
				err.getExtensions());
	}

	/**
	 * A server fault carries a short reference, in the message and in the extensions, and the
	 * log line carries the same one -- so "Internal server error" can be matched to its stack by
	 * the reference rather than by timestamp. Two faults get two references.
	 */
	@Test
	public void serverErrorsCarryAReferenceTheLogCanBeSearchedFor() {
		GraphQLError a = handlers.handleGeneric(new NullPointerException("branch is null"), null);
		GraphQLError b = handlers.handleGeneric(new NullPointerException("branch is null"), null);
		String ref = String.valueOf(a.getExtensions().get("ref"));
		assertTrue(ref.matches("[0-9a-f]{8}"), ref);
		assertTrue(a.getMessage().endsWith("(ref " + ref + ")"), a.getMessage());
		assertNotEquals(ref, String.valueOf(b.getExtensions().get("ref")));
		GraphQLError db = handlers.handleDataAccess(new org.springframework.dao.DataAccessResourceFailureException("pool exhausted"), null);
		assertTrue(db.getMessage().matches("Database error \\(ref [0-9a-f]{8}\\)"), db.getMessage());
		assertFalse(db.getMessage().contains("pool"));
	}

	/** Client errors stay as they were: no reference, nothing logged as a fault. */
	@Test
	public void clientErrorsCarryNoReference() {
		GraphQLError denied = handlers.handleAccessDenied(
				new org.springframework.security.access.AccessDeniedException("key lacks READ"), null);
		assertEquals("Not authorized", denied.getMessage());
		GraphQLError bad = handlers.handleReliza(new RelizaException("branch is required"), null);
		assertEquals("branch is required", bad.getMessage());
		assertTrue(null == bad.getExtensions() || !bad.getExtensions().containsKey("ref"));
	}

	@Test
	public void accountRefused_surfacesCodeAndReasonAsBadRequest() {
		GraphQLError err = handlers.handleAccountRefused(AccountRefusedException.noRole(), null);
		assertEquals(AccountRefusedException.NO_ROLE_TEXT, err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
		assertEquals(Map.of("code", "LICENSE_SEAT_REFUSED", "reason", "NO_ROLE"), err.getExtensions());
	}
}
