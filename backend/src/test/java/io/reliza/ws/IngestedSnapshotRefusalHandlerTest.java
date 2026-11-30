/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import io.reliza.exceptions.IngestedSnapshotException;
import io.reliza.exceptions.IngestedSnapshotException.Reason;

/**
 * TPF-195 design 3.3: the refusal of the read-only guarantee. Each reason has a fixed, plain-ASCII sentence of its own
 * that repeats no value; the exception is unchecked (a transaction rolls back on it); and the refusal is routed, through
 * the resolver the application wires, to its own handler: BAD_REQUEST with {@code extensions.code} and
 * {@code extensions.reason}, never the opaque server error.
 */
class IngestedSnapshotRefusalHandlerTest {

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
		// FDAW-104 (merged in FDAW-144, design 3.7.2): the handlers build each error from the field's environment,
		// so the rig gives one a field and its step information, as the engine does for every fetcher call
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

	@Test
	void eachReasonIsRoutedToItsHandlerWithItsSentence() {
		for (Reason reason : Reason.values()) {
			GraphQLError err = resolve(new IngestedSnapshotException(reason));
			assertEquals(reason.sentence(), err.getMessage(), reason.name());
			assertEquals("BAD_REQUEST", String.valueOf(err.getErrorType()), reason.name());
			assertEquals(Map.of("code", IngestedSnapshotException.ERROR_CODE, "reason", reason.name()),
					err.getExtensions(), reason.name());
		}
	}

	@Test
	void theSentencesAreFixedPlainAndOnePerReason() {
		assertEquals(List.of("ARTIFACT_INGESTED", "RELEASE_INGESTED", "VERSION_OWNED_BY_SYNC", "IDENTIFIERS_OWNED_BY_SYNC",
				"COMPONENT_LINK_OWNED_BY_SYNC", "SBOM_LINEAGE_INGESTED", "ITEM_OWNED_BY_SYNC"),
				List.of(Reason.values()).stream().map(Reason::name).toList());
		Set<String> seen = new HashSet<>();
		for (Reason reason : Reason.values()) {
			String s = reason.sentence();
			assertTrue(seen.add(s), "a sentence of its own: " + reason);
			assertTrue(s.chars().allMatch(c -> c >= 0x20 && c < 0x7F), "plain ASCII: " + reason);
			assertTrue(s.endsWith("."), reason.name());
			assertFalse(s.contains("%") || s.contains("{"), "no placeholder: " + reason);
			IngestedSnapshotException e = new IngestedSnapshotException(reason);
			assertEquals(reason, e.getReason());
			assertEquals(s, e.getMessage());
		}
		assertTrue(RuntimeException.class.isAssignableFrom(IngestedSnapshotException.class), "unchecked");
		assertEquals("INGESTED_SNAPSHOT_REFUSED", IngestedSnapshotException.ERROR_CODE);
	}

	/** The words of design 3.3, verbatim: a caller that shows the message shows these sentences. */
	@Test
	void theSentencesAreTheOnesOfTheDesign() {
		assertEquals("This document was ingested from an upstream source and cannot be changed, replaced, moved or removed.",
				Reason.ARTIFACT_INGESTED.sentence());
		assertEquals("This release was ingested from an upstream source and cannot be rebuilt or completed by creating a release.",
				Reason.RELEASE_INGESTED.sentence());
		assertEquals("The version of an ingested release is set by its upstream source.",
				Reason.VERSION_OWNED_BY_SYNC.sentence());
		assertEquals("The CPE, TEI, PURL and compliance document identifiers of an ingested release are set by its upstream source.",
				Reason.IDENTIFIERS_OWNED_BY_SYNC.sentence());
		assertEquals("This component link was made from the upstream source of the release and cannot be removed.",
				Reason.COMPONENT_LINK_OWNED_BY_SYNC.sentence());
		assertEquals("This SBOM continues a document that was ingested from an upstream source."
				+ " A new version of it can only come from that source.", Reason.SBOM_LINEAGE_INGESTED.sentence());
		assertEquals("The classification, the type and the CPE, TEI, PURL and compliance document identifiers of a followed"
				+ " item are set by its upstream source.", Reason.ITEM_OWNED_BY_SYNC.sentence());
	}
}
