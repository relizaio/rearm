/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.convert.ConversionFailedException;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.support.AnnotatedControllerConfigurer;
import org.springframework.graphql.execution.DataFetcherExceptionResolver;
import org.springframework.security.access.AccessDeniedException;

import com.netflix.graphql.dgs.exceptions.DgsEntityNotFoundException;

import graphql.GraphQL;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import io.reliza.exceptions.AccountRefusedException;
import io.reliza.exceptions.ActionRefusedException;
import io.reliza.exceptions.ArtifactRetainedException;
import io.reliza.exceptions.ComponentRevisionConflictException;
import io.reliza.exceptions.IdentifierValueRefusedException;
import io.reliza.exceptions.IngestedSnapshotException;
import io.reliza.exceptions.InvalidInputException;
import io.reliza.exceptions.PackageRetainedException;
import io.reliza.exceptions.RebomResponseTooLargeException;
import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomScoreException;
import io.reliza.exceptions.SbomScoreException.SbomScoreErrorReason;
import io.reliza.exceptions.SbomUpdateNotPermittedException;
import io.reliza.exceptions.SealedCertRefusedException;
import io.reliza.exceptions.SubmissionRefusedException;
import io.reliza.exceptions.UpstreamFollowRefusedException;
import io.reliza.exceptions.UpstreamSourceRefusedException;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.SubmissionRefusal;
import io.reliza.service.tea.TeaLogCapture;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PessimisticLockException;

/**
 * FDAW-104 row 1 (REQ-177, REQ-178): what the wire answers when a fetcher throws, through the real
 * {@link GraphQLExceptionHandlers} routed by Spring's resolver as the application wires it
 * ({@link GraphQLExceptionHandlersRegistrationTest}) and graphql-java's engine. A refusal answers one
 * error with the field's path and locations, and no NullValueInNonNullableField after it; every
 * message, extension and log line is written here as a literal, never read from the class under test.
 */
class GraphQLExceptionHandlersWireTest {

	private static final String SDL = "type Query { q: String } type Mutation { act: R! opt: R ok: R! } "
			+ "type R { id: String! inner: String! }";
	private static final String REF = "<ref>";
	private static final String PLANTED = "planted";

	private StaticApplicationContext context;
	private GraphQL graphQL;
	/** What the fetchers of {@code act}, {@code opt} and {@code inner} do in the case at hand. */
	private DataFetcher<Object> faulty;

	@BeforeEach
	void setUp() {
		context = new StaticApplicationContext();
		context.registerSingleton("graphQLExceptionHandlers", GraphQLExceptionHandlers.class);
		context.refresh();
		AnnotatedControllerConfigurer configurer = new AnnotatedControllerConfigurer();
		configurer.setApplicationContext(context);
		configurer.afterPropertiesSet();
		DataFetcherExceptionResolver resolver = configurer.getExceptionResolver();
		DataFetcher<Object> delegating = env -> faulty.get(env);
		RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
				.type("Mutation", b -> b.dataFetcher("act", delegating).dataFetcher("opt", delegating)
						.dataFetcher("ok", env -> Map.of("id", "1")))
				.type("R", b -> b.dataFetcher("inner", delegating))
				.build();
		GraphQLSchema schema = new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(SDL), wiring);
		graphQL = GraphQL.newGraphQL(schema)
				.defaultDataFetcherExceptionHandler(DataFetcherExceptionResolver.createExceptionHandler(List.of(resolver)))
				.build();
	}

	@AfterEach
	void tearDown() {
		context.close();
	}

	private void throwing(Throwable t) {
		faulty = env -> {
			if (t instanceof Exception e) throw e;
			throw (Error) t;
		};
	}

	private Map<String, Object> run(String query) {
		return graphQL.execute(query).toSpecification();
	}

	private static Map<String, Object> answer(List<Map<String, Object>> errors, Object data) {
		Map<String, Object> m = new LinkedHashMap<>();
		if (null != errors) m.put("errors", errors);
		m.put("data", data);
		return m;
	}

	private static Map<String, Object> error(String message, int column, List<String> path, Map<String, Object> extensions) {
		Map<String, Object> e = new LinkedHashMap<>();
		e.put("message", message);
		if (column > 0) e.put("locations", List.of(Map.of("line", 1, "column", column)));
		e.put("path", path);
		e.put("extensions", extensions);
		return e;
	}

	private static Map<String, Object> mapOf(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private static SubmissionRefusedException draftNotFound() {
		return new SubmissionRefusedException(SubmissionRefusal.DRAFT_NOT_FOUND, null, "Draft not found");
	}

	private static final Map<String, Object> BAD_REQUEST = Map.of("classification", "BAD_REQUEST");

	// (a) the refused act answers one error, with its path and locations
	@Test
	void aRefusedNonNullActAnswersOneErrorWithItsPath() {
		throwing(draftNotFound());
		assertEquals(answer(List.of(error("Draft not found", 12, List.of("act"), BAD_REQUEST)), null),
				run("mutation { act { id } }"));
	}

	/** One case of (b): a handler, what the fetcher throws, and the one error and log it answers. */
	record Case(int no, String handler, Throwable thrown, String message, Map<String, Object> extensions, List<String> log) {
		@Override
		public String toString() {
			return no + " " + handler;
		}
	}

	private static final ConversionFailedException NOT_A_UUID = new ConversionFailedException(
			TypeDescriptor.valueOf(String.class), TypeDescriptor.valueOf(UUID.class), "planted-value",
			new IllegalArgumentException("Invalid UUID string: planted-value"));
	private static final ConversionFailedException NOT_A_NUMBER = new ConversionFailedException(
			TypeDescriptor.valueOf(String.class), TypeDescriptor.valueOf(Integer.class), "planted-value",
			new NumberFormatException("planted number"));

	/** Names the caller's own value, so the answer carries the planted text (the control of the planted search). */
	private static final IdentifierValueRefusedException IDENTIFIER_REFUSED = new IdentifierValueRefusedException(
			"identifiers[0].idValue", RearmIdentifierType.CPE, "planted-value");

	static Stream<Case> cases() {
		Map<String, Object> fault = mapOf("ref", REF, "classification", "DataFetchingException");
		Map<String, Object> plain = Map.of("classification", "DataFetchingException");
		return Stream.of(
				new Case(1, "handleReliza", new RelizaException("planted reliza"), "planted reliza", BAD_REQUEST, List.of()),
				new Case(2, "handleInvalidInput", new InvalidInputException("planted input"), "planted input", BAD_REQUEST,
						List.of()),
				new Case(3, "handleActionRefused", new ActionRefusedException("planted action"), "planted action", BAD_REQUEST,
						List.of()),
				new Case(4, "handleArtifactRetained", new ArtifactRetainedException("planted retained", List.of()),
						"planted retained", BAD_REQUEST, List.of()),
				new Case(5, "handleRebomResponseTooLarge",
						new RebomResponseTooLargeException(new IllegalStateException("planted cause")),
						"Release SBOM export is too large to serve (limit 64 MB); export with fewer components (top-level only)",
						BAD_REQUEST, List.of()),
				new Case(6, "handleSbomScore", new SbomScoreException(SbomScoreErrorReason.TIMEOUT, "planted score"),
						"planted score", Map.of("code", "SBOM_SCORE_ERROR", "reason", "TIMEOUT", "classification", "BAD_REQUEST"),
						List.of()),
				new Case(7, "handleComponentRevisionConflict",
						new ComponentRevisionConflictException(4, 5, null, null, null, ZonedDateTime.parse("2026-10-13T10:00:00Z")),
						"Component was changed since it was read: expected revision 4, current revision 5",
						Map.of("code", "COMPONENT_REVISION_CONFLICT", "revision", 5, "lastUpdatedDate", "2026-10-13T10:00:00Z",
								"classification", "BAD_REQUEST"),
						List.of()),
				new Case(8, "handleSbomUpdateNotPermitted", new SbomUpdateNotPermittedException("planted serial", "urn:uuid:1", 2),
						"planted serial", Map.of("code", "SBOM_SERIAL_NUMBER_UPDATE_NOT_PERMITTED", "classification", "BAD_REQUEST"),
						List.of()),
				new Case(9, "handleAccessDenied", new AccessDeniedException("planted reason"), "Not authorized", plain,
						List.of("ERROR: Access denied: planted reason")),
				new Case(10, "handleNotFound", new DgsEntityNotFoundException("planted miss"), "planted miss",
						Map.of("classification", "NOT_FOUND"), List.of()),
				new Case(11, "handleDataIntegrity", new DataIntegrityViolationException("planted constraint"),
						"Request violates data constraints", plain, List.of("WARN: Data integrity violation")),
				new Case(12, "handleDataAccess", new DataAccessResourceFailureException("planted pool"), "Database error (ref <ref>)",
						fault, List.of("ERROR: Data access error [ref <ref>]")),
				new Case(13, "handlePersistence", new PersistenceException("planted persistence"), "Database error (ref <ref>)",
						fault, List.of("ERROR: Persistence error [ref <ref>]")),
				new Case(14, "handleLockTimeout", new LockTimeoutException("planted timeout"), "Resource is busy, please retry",
						plain, List.of("WARN: Lock timeout while accessing resource")),
				new Case(15, "handlePessimistic", new PessimisticLockException("planted lock"), "Resource is busy, please retry",
						plain, List.of("WARN: Pessimistic lock acquisition failed")),
				new Case(16, "handleConversion", NOT_A_UUID, "an argument: not a uuid", BAD_REQUEST, List.of()),
				new Case(17, "handleConversion", NOT_A_NUMBER, "Internal server error (ref <ref>)", fault,
						List.of("ERROR: Unhandled server error [ref <ref>]")),
				new Case(18, "handleIllegalArgument", new IllegalArgumentException("Invalid UUID string: planted-value"),
						"an argument: not a uuid", BAD_REQUEST, List.of()),
				new Case(19, "handleIllegalArgument", new IllegalArgumentException("planted argument"),
						"Internal server error (ref <ref>)", fault, List.of("ERROR: Unhandled server error [ref <ref>]")),
				new Case(20, "handleGeneric", new RuntimeException("planted fault"), "Internal server error (ref <ref>)", fault,
						List.of("ERROR: Unhandled server error [ref <ref>]")),
				new Case(21, "handlePackageRetained", new PackageRetainedException(2, "planted retained named", "planted count only"),
						"planted retained named", mapOf("classification", "BAD_REQUEST", "code", "PACKAGE_EXPORT_REQUIRED", "count", 2), List.of()),
				new Case(22, "handleAccountRefused", AccountRefusedException.noRole(),
						"You signed in, but no ReARM role is assigned to your account. Ask your ReARM administrator to add you"
								+ " to a ReARM user group or assign you the application role in your identity provider."
								+ " Reference: NO-ROLE.",
						Map.of("code", "LICENSE_SEAT_REFUSED", "reason", "NO_ROLE", "classification", "BAD_REQUEST"), List.of()),
				new Case(23, "handleUpstreamSourceRefused",
						new UpstreamSourceRefusedException(UpstreamSourceRefusedException.Reason.ARCHIVED, "The upstream source is archived."),
						"The upstream source is archived.",
						Map.of("code", "UPSTREAM_SOURCE_REFUSED", "reason", "ARCHIVED", "classification", "BAD_REQUEST"), List.of()),
				new Case(24, "handleUpstreamFollowRefused",
						new UpstreamFollowRefusedException(UpstreamFollowRefusedException.Reason.SOURCE_ARCHIVED,
								"The upstream source is archived."),
						"The upstream source is archived.",
						Map.of("code", "UPSTREAM_FOLLOW_REFUSED", "reason", "SOURCE_ARCHIVED", "classification", "BAD_REQUEST"),
						List.of()),
				new Case(25, "handleIngestedSnapshotRefused",
						new IngestedSnapshotException(IngestedSnapshotException.Reason.VERSION_OWNED_BY_SYNC),
						"The version of an ingested release is set by its upstream source.",
						Map.of("code", "INGESTED_SNAPSHOT_REFUSED", "reason", "VERSION_OWNED_BY_SYNC", "classification", "BAD_REQUEST"),
						List.of()),
				new Case(26, "handleIdentifierValueRefused", IDENTIFIER_REFUSED, IDENTIFIER_REFUSED.getMessage(), BAD_REQUEST,
						List.of()),
				new Case(27, "handleReleaseReferenceRefused",
						new ReleaseReferenceRefusedException(ReleaseReferenceRefusedException.Reason.RANGE_INVALID,
								"write one canonical vers range", "BOUND_NOT_A_VERSION"),
						"write one canonical vers range",
						mapOf("code", "RELEASE_REFERENCE_REFUSED", "reason", "RANGE_INVALID", "detail", "BOUND_NOT_A_VERSION",
								"classification", "BAD_REQUEST"),
						List.of()),
				new Case(28, "handleSealedCertRefused",
						new SealedCertRefusedException(SealedCertRefusedException.Reason.DIFFERENT_CERTIFICATE_STORED),
						SealedCertRefusedException.DIFFERENT_CERTIFICATE_STORED_TEXT,
						Map.of("code", "SEALED_CERT_REFUSED", "reason", "DIFFERENT_CERTIFICATE_STORED", "classification",
								"BAD_REQUEST"),
						List.of()));
	}

	// (b) every handler, by literals
	@ParameterizedTest(name = "case {0}")
	@MethodSource("cases")
	@SuppressWarnings("unchecked")
	void everyHandlerAnswersOneErrorWithItsPath(Case c) {
		throwing(c.thrown());
		Map<String, Object> got;
		List<String> log;
		List<Throwable> thrown;
		try (TeaLogCapture capture = TeaLogCapture.of(GraphQLExceptionHandlers.class)) {
			got = run("mutation { act { id } }");
			log = capture.aboveDebug();
			thrown = capture.thrown();
		}
		String ref = REF;
		if (c.message().contains(REF)) {
			List<Map<String, Object>> errors = (List<Map<String, Object>>) got.get("errors");
			ref = String.valueOf(((Map<String, Object>) errors.get(0).get("extensions")).get("ref"));
			assertTrue(ref.matches("[0-9a-f]{8}"), ref);
		}
		String r = ref;
		Map<String, Object> extensions = new LinkedHashMap<>();
		c.extensions().forEach((k, v) -> extensions.put(k, REF.equals(v) ? r : v));
		assertEquals(answer(List.of(error(c.message().replace(REF, r), 12, List.of("act"), extensions)), null), got);
		assertEquals(c.log().stream().map(l -> l.replace(REF, r)).toList(), log);
		if (c.log().isEmpty()) {
			assertEquals(List.of(), thrown);
		} else {
			assertEquals(1, thrown.size(), String.valueOf(thrown));
			assertSame(c.thrown(), thrown.get(0));
		}
		String whole = String.valueOf(got);
		if (containsPlanted(c.thrown()) && !c.message().contains(PLANTED)) {
			assertFalse(whole.contains(PLANTED), whole);
		} else if (c.message().contains(PLANTED)) {
			assertTrue(whole.contains(PLANTED), "the control of the planted search: " + whole);
		}
	}

	private static boolean containsPlanted(Throwable t) {
		for (Throwable x = t; null != x; x = x.getCause()) {
			if (null != x.getMessage() && x.getMessage().contains(PLANTED)) return true;
		}
		return false;
	}

	// (b) the cases name every handler, and every handler takes the environment
	@Test
	void theCasesCoverEveryHandlerAndEachTakesTheEnvironment() {
		List<Method> handlers = Arrays.stream(GraphQLExceptionHandlers.class.getDeclaredMethods())
				.filter(m -> m.isAnnotationPresent(GraphQlExceptionHandler.class)).toList();
		assertEquals(26, handlers.size());
		Set<String> named = cases().map(Case::handler).collect(Collectors.toSet());
		assertEquals(handlers.stream().map(Method::getName).collect(Collectors.toSet()), named);
		for (Method m : handlers) {
			assertTrue(Arrays.asList(m.getParameterTypes()).contains(DataFetchingEnvironment.class), m.getName());
		}
	}

	// (c) a fault: the generic text and a ref, the cause in the log only
	@Test
	@SuppressWarnings("unchecked")
	void aFaultAnswersTheGenericTextOnceAndLogsItOnce() {
		RuntimeException boom = new RuntimeException("boom: secret was blank");
		throwing(boom);
		Map<String, Object> got;
		List<String> errors;
		List<Throwable> thrown;
		try (TeaLogCapture capture = TeaLogCapture.of(GraphQLExceptionHandlers.class)) {
			got = run("mutation { act { id } }");
			errors = capture.errors();
			thrown = capture.thrown();
		}
		Map<String, Object> e = ((List<Map<String, Object>>) got.get("errors")).get(0);
		String message = String.valueOf(e.get("message"));
		assertTrue(message.matches("Internal server error \\(ref [0-9a-f]{8}\\)"), message);
		String ref = message.substring(message.length() - 9, message.length() - 1);
		assertEquals(answer(List.of(error(message, 12, List.of("act"),
				mapOf("ref", ref, "classification", "DataFetchingException"))), null), got);
		String whole = String.valueOf(got);
		assertFalse(whole.contains("boom"), whole);
		assertFalse(whole.contains("blank"), whole);
		assertEquals(1, errors.size(), String.valueOf(errors));
		assertTrue(errors.get(0).contains(ref), errors.get(0));
		assertEquals(1, thrown.size(), String.valueOf(thrown));
		assertSame(boom, thrown.get(0));
	}

	// (d) a nullable field: the same one error, and the field null
	@Test
	void aRefusedNullableFieldAnswersOneErrorAndANull() {
		throwing(draftNotFound());
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("opt", null);
		assertEquals(answer(List.of(error("Draft not found", 12, List.of("opt"), BAD_REQUEST)), data),
				run("mutation { opt { id } }"));
	}

	// (e) a nested non-null field
	@Test
	void aRefusedNestedFieldAnswersOneErrorWithItsPath() {
		throwing(draftNotFound());
		assertEquals(answer(List.of(error("Draft not found", 20, List.of("ok", "inner"), BAD_REQUEST)), null),
				run("mutation { ok { id inner } }"));
	}

	// (f) control: a success answers no errors
	@Test
	void aSuccessAnswersNoErrors() {
		throwing(draftNotFound());
		assertEquals(Map.of("data", Map.of("ok", Map.of("id", "1"))), run("mutation { ok { id } }"));
	}

	// (g) control: a null that is a fault still answers the engine's error
	@Test
	void aNullOnANonNullFieldStillAnswersTheEnginesError() {
		faulty = env -> null;
		String text = "The field at path '/act' was declared as a non null type, but the code involved in retrieving data "
				+ "has wrongly returned a null value.  The graphql specification requires that the parent field be set to "
				+ "null, or if that is non nullable that it bubble up null to its parent and so on. The non-nullable type "
				+ "is 'R' within parent type 'Mutation'";
		assertEquals(answer(List.of(error(text, 0, List.of("act"), Map.of("classification", "NullValueInNonNullableField"))),
				null), run("mutation { act { id } }"));
	}

	// (h) two roots, one refused
	@Test
	void aRefusedSecondRootAnswersOneError() {
		throwing(draftNotFound());
		assertEquals(answer(List.of(error("Draft not found", 22, List.of("act"), BAD_REQUEST)), null),
				run("mutation { ok { id } act { id } }"));
	}
}
