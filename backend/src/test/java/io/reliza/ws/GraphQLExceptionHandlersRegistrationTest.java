/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.graphql.data.method.annotation.support.AnnotatedControllerConfigurer;
import org.springframework.graphql.execution.DataFetcherExceptionResolver;

import graphql.GraphQLContext;
import graphql.Scalars;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.MergedField;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.exceptions.ComponentRevisionConflictException;
import io.reliza.exceptions.RebomResponseTooLargeException;
import io.reliza.exceptions.RelizaException;
import io.reliza.service.UserService;

/**
 * Which handler Spring routes an exception to, through the same resolver the application wires
 * from the {@code @ControllerAdvice} (task SCORE-19, design ADR-3). Calling a handler method
 * directly does not hold its {@code @GraphQlExceptionHandler}: without it, the exception falls back
 * to {@link GraphQLExceptionHandlers#handleGeneric} and an export reads "Internal server error"
 * again.
 */
class GraphQLExceptionHandlersRegistrationTest {

	private StaticApplicationContext context;
	private DataFetcherExceptionResolver resolver;

	@BeforeEach
	void setUp() {
		context = new StaticApplicationContext();
		context.registerSingleton("graphQLExceptionHandlers", GraphQLExceptionHandlers.class);
		context.refresh();
		AnnotatedControllerConfigurer configurer = new AnnotatedControllerConfigurer();
		configurer.setApplicationContext(context);
		configurer.afterPropertiesSet();
		resolver = configurer.getExceptionResolver();
	}

	@AfterEach
	void tearDown() {
		context.close();
	}

	private GraphQLError resolve(Throwable ex) {
		// FDAW-104: the handlers build each error from the field's environment, so the rig gives one
		// a field and its step information, as the engine does for every fetcher call
		DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(GraphQLContext.newContext().build())
				.mergedField(MergedField.newMergedField(Field.newField("act").build()).build())
				.executionStepInfo(ExecutionStepInfo.newExecutionStepInfo().type(Scalars.GraphQLString)
						.path(ResultPath.rootPath().segment("act")).build())
				.build();
		List<GraphQLError> errors = resolver.resolveException(ex, env).block();
		assertEquals(1, errors.size(), String.valueOf(errors));
		return errors.get(0);
	}

	// T-4 (tests/SCORE-19/run-1.md, ADR-3)
	@Test
	void anExportTooLargeToReadIsRoutedToItsNamedError() {
		GraphQLError err = resolve(new RebomResponseTooLargeException(new IllegalStateException("cause text")));
		assertEquals(GraphQLExceptionHandlers.EXPORT_TOO_LARGE_MESSAGE, err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
	}

	// TPF-61 row 20c: the stale-save refusal reaches its own handler, not handleReliza (which sets no extensions)
	@Test
	void aComponentRevisionConflictIsRoutedToItsHandler() {
		GraphQLError err = resolve(new ComponentRevisionConflictException(4, 5, null, null, null,
				ZonedDateTime.parse("2026-10-13T10:00:00Z")));
		assertEquals("COMPONENT_REVISION_CONFLICT", err.getExtensions().get("code"));
	}

	// SAFE-38 t15: the signup refusals the fetchers now pass through reach the client as their own text
	@Test
	void aRelizaExceptionIsRoutedToHandleReliza() {
		GraphQLError err = resolve(new RelizaException(UserService.SIGNUP_EMAIL_INVALID));
		assertEquals(UserService.SIGNUP_EMAIL_INVALID, err.getMessage());
		assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()));
		assertFalse(null != err.getExtensions() && err.getExtensions().containsKey("ref"), String.valueOf(err.getExtensions()));
	}

	// The fallback the test above tells apart from: what an unregistered handler leaves behind
	@Test
	void anyOtherRuntimeExceptionIsRoutedToTheOpaqueServerError() {
		String msg = resolve(new RuntimeException("cause text")).getMessage();
		assertTrue(msg.matches("Internal server error \\(ref [0-9a-f]{8}\\)"), msg);
	}
}
