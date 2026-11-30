/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.parser.ParserOptions;
import graphql.scalars.ExtendedScalars;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.MockedWiringFactory;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.ScalarWiringEnvironment;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.reliza.model.DownloadLogData;
import io.reliza.model.DownloadLogData.DownloadConfig;
import io.reliza.model.DownloadLogData.DownloadSubjectType;
import io.reliza.model.DownloadLogData.DownloadType;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.DownloadLogRepository;

/**
 * FDAW-119 3.7 item 4 (F-1): download-log rows read through the GraphQL types of the schema files, the way
 * {@code listDownloadLogs} serves them, without Spring or a database. The Java class holds several fields as
 * String that the schema serves as enums ({@code DownloadConfig.mediaType} is {@code BomMediaType}); a stored
 * value that is not one of the enum's names is an error of the whole read, and the UI's download-log view then
 * shows no row. A handler test puts what it gave the row writer through {@link #stored} and {@link #read}.
 */
public final class DownloadLogSchemaRead {

	private static final List<String> FILES = List.of("schema.graphqls", "user.graphqls", "programmatic.graphqls");
	private static final int MAX_TOKENS = 1_000_000;

	private DownloadLogSchemaRead() {}

	/**
	 * The row as the real {@link DownloadLogService#recordDownloadLog} maps it into its record and back, over a
	 * repository that stores nothing.
	 */
	public static DownloadLogData stored(UUID org, DownloadType type, DownloadSubjectType subjectType, UUID subject,
			WhoUpdated wu, DownloadConfig config) {
		DownloadLogRepository repository = mock(DownloadLogRepository.class);
		doAnswer(inv -> inv.getArgument(0)).when(repository).save(any());
		return new DownloadLogService(repository).recordDownloadLog(org, type, subjectType, subject, wu, config);
	}

	/** Every field of DownloadLog, and of DownloadConfig under it, as the schema files declare them today. */
	public static String selection() {
		GraphQLSchema schema = schema();
		StringBuilder q = new StringBuilder("{ listDownloadLogs(org: \"o\") {");
		for (GraphQLFieldDefinition f : ((GraphQLObjectType) schema.getType("DownloadLog")).getFieldDefinitions()) {
			q.append(' ').append(f.getName());
			if ("downloadConfig".equals(f.getName())) {
				q.append(" {");
				for (GraphQLFieldDefinition c : ((GraphQLObjectType) schema.getType("DownloadConfig"))
						.getFieldDefinitions()) {
					q.append(' ').append(c.getName());
				}
				q.append(" }");
			}
		}
		return q.append(" } }").toString();
	}

	/** {@link #selection} over {@code rows}: the data and the errors, as a client of the user schema gets them. */
	public static ExecutionResult read(List<DownloadLogData> rows) {
		return GraphQL.newGraphQL(schema()).build().execute(ExecutionInput.newExecutionInput().query(selection())
				.root(Map.of("listDownloadLogs", new ArrayList<>(rows))).build());
	}

	private static GraphQLSchema cached;

	private static synchronized GraphQLSchema schema() {
		if (null != cached) return cached;
		ParserOptions options = ParserOptions.newParserOptions().maxTokens(MAX_TOKENS)
				.maxWhitespaceTokens(MAX_TOKENS).maxCharacters(Integer.MAX_VALUE).build();
		TypeDefinitionRegistry registry = new TypeDefinitionRegistry();
		for (String file : FILES) {
			try (InputStream in = DownloadLogSchemaRead.class.getResourceAsStream("/schema/" + file)) {
				if (null == in) throw new IllegalStateException(file + " is not on the class path");
				Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
				registry.merge(new SchemaParser().parse(reader, options));
			} catch (IOException e) {
				throw new IllegalStateException(e);
			}
		}
		// every field read as a property of its parent, enums by the schema's names as DGS binds them, and the
		// DateTime scalar the application registers; no resolver of the application runs
		RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring().wiringFactory(new MockedWiringFactory() {
			@Override
			public GraphQLScalarType getScalar(ScalarWiringEnvironment environment) {
				return "DateTime".equals(environment.getScalarTypeDefinition().getName()) ? ExtendedScalars.DateTime
						: super.getScalar(environment);
			}
		}).build();
		cached = new SchemaGenerator().makeExecutableSchema(registry, wiring);
		return cached;
	}
}
