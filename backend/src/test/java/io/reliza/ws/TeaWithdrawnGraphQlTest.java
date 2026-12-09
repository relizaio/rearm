/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.InterfaceTypeDefinition;
import graphql.language.UnionTypeDefinition;
import graphql.language.Value;
import graphql.schema.Coercing;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import graphql.schema.idl.TypeRuntimeWiring;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.ArtifactData;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.tea.TeaArtifactType;
import io.reliza.service.ArtifactService;
import io.reliza.service.TeaPublicationService.TeaPublishPreview;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;
import io.reliza.service.tea.TeaArtifactSurfaceService;
import io.reliza.service.tea.TeaArtifactSurfaceService.TeaWithdrawnReason;

/**
 * FDAW-80 row 13 (REQ-122, REQ-117): TeaPublishPreview.withdrawn as served over the three schema files merged
 * as the server merges them, with the real TeaPublicationDataFetcher.withdrawn over a real
 * TeaArtifactSurfaceService whose artifact reads are mocked; and the schema enums held to the Java enums.
 */
class TeaWithdrawnGraphQlTest {

	private static final Set<String> BUILT_IN_SCALARS = Set.of("Int", "Float", "String", "Boolean", "ID");
	private static final ApplicationContext NO_CONTEXT = mock(ApplicationContext.class);
	private static final UUID RELEASE = UUID.randomUUID();
	private static final String QUERY = "{ releaseTeaPublicationView(release: \"" + RELEASE + "\") { "
			+ "withdrawn { teaUuid revision reason } collections { version entries { teaUuid revision } } } }";

	private final UUID rowA = UUID.randomUUID();
	private final UUID rowB = UUID.randomUUID();
	private final UUID teaA = UUID.randomUUID();
	private final UUID teaB = UUID.randomUUID();

	private TypeDefinitionRegistry registry;
	private GraphQLSchema schema;
	private ArtifactService artifactService;
	private TeaPublishPreview preview;

	@BeforeEach
	void setUp() throws Exception {
		artifactService = mock(ArtifactService.class);
		TeaArtifactSurfaceService surface = new TeaArtifactSurfaceService();
		ReflectionTestUtils.setField(surface, "artifactService", artifactService);
		TeaPublicationDataFetcher fetcher = new TeaPublicationDataFetcher();
		ReflectionTestUtils.setField(fetcher, "teaArtifactSurfaceService", surface);

		registry = new TypeDefinitionRegistry();
		for (String name : new String[] {"schema.graphqls", "user.graphqls", "programmatic.graphqls"}) {
			registry.merge(new SchemaParser().parse(Files.readString(Path.of("src/main/resources/schema/" + name))));
		}
		RuntimeWiring.Builder wiring = RuntimeWiring.newRuntimeWiring();
		registry.scalars().keySet().stream()
				.filter(n -> !BUILT_IN_SCALARS.contains(n))
				.forEach(n -> wiring.scalar(passThroughScalar(n)));
		registry.types().values().stream()
				.filter(t -> t instanceof InterfaceTypeDefinition || t instanceof UnionTypeDefinition)
				.forEach(t -> wiring.type(TypeRuntimeWiring.newTypeWiring(t.getName()).typeResolver(env -> null)));
		wiring.type("Query", t -> t.dataFetcher("releaseTeaPublicationView", env -> preview));
		wiring.type("TeaPublishPreview", t -> t.dataFetcher("withdrawn", env -> fetcher.withdrawn(dgs(env))));
		schema = new SchemaGenerator().makeExecutableSchema(registry, wiring.build());
	}

	private static DgsDataFetchingEnvironment dgs(DataFetchingEnvironment env) {
		return new DgsDataFetchingEnvironment(env, NO_CONTEXT);
	}

	private static GraphQLScalarType passThroughScalar(String name) {
		return GraphQLScalarType.newScalar().name(name).coercing(new Coercing<Object, Object>() {
			@Override
			public Object serialize(Object in, GraphQLContext ctx, Locale locale) {
				return in == null ? null : in.toString();
			}

			@Override
			public Object parseValue(Object in, GraphQLContext ctx, Locale locale) {
				return in;
			}

			@Override
			public Object parseLiteral(Value<?> in, CoercedVariables vars, GraphQLContext ctx, Locale locale) {
				return in;
			}
		}).build();
	}

	// ---------------------------------------------------------------- fixtures

	private static ArtifactData tagged(TagRecord... tags) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setTags(new ArrayList<>(List.of(tags)));
		return ad;
	}

	private static TeaPublishedEntry entry(UUID row, UUID tea, int revision) {
		return new TeaPublishedEntry(row, tea, revision, TeaArtifactOrigin.REAL, TeaArtifactType.VULNERABILITIES, "vdr.json",
				"application/json", List.of(), null, null, null, null);
	}

	private static TeaPublishedCollectionData collection(int version, TeaPublishedEntry... entries) {
		TeaPublishedCollectionData c = new TeaPublishedCollectionData();
		c.setUuid(UUID.randomUUID());
		c.setVersion(version);
		c.setEntries(new ArrayList<>(List.of(entries)));
		return c;
	}

	private static TeaPublishPreview previewOf(List<TeaPublishedCollectionData> collections) {
		return new TeaPublishPreview(RELEASE, null, false, null, null, null, null, null, null, null, false, 0, null, null,
				collections, List.of(), null);
	}

	@SuppressWarnings("unchecked")
	private Object servedWithdrawn() {
		ExecutionResult result = GraphQL.newGraphQL(schema).build().execute(ExecutionInput.newExecutionInput(QUERY).build());
		assertTrue(result.getErrors().isEmpty(), () -> "errors: " + result.getErrors());
		return ((Map<String, Object>) ((Map<String, Object>) result.getData()).get("releaseTeaPublicationView")).get("withdrawn");
	}

	// ---------------------------------------------------------------- (a)

	@Test
	void theFieldServesTheWithdrawnRevisionsOfEveryVersion() {
		preview = previewOf(List.of(collection(1, entry(rowB, teaB, 1), entry(rowA, teaA, 1)),
				collection(2, entry(rowB, teaB, 1), entry(rowA, teaA, 2))));
		when(artifactService.getArtifactDataByVersion(rowA, 1)).thenReturn(Optional.of(
				tagged(new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "v", Removable.NO))));
		when(artifactService.getArtifactDataByVersion(rowA, 2)).thenReturn(Optional.of(tagged()));
		when(artifactService.getArtifactDataByVersion(rowB, 1)).thenReturn(Optional.of(
				tagged(new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "v", Removable.YES))));
		assertEquals(List.of(Map.of("teaUuid", teaA.toString(), "revision", 1, "reason", "VDR_SNAPSHOT")), servedWithdrawn());

		when(artifactService.getArtifactDataByVersion(rowA, 1)).thenReturn(Optional.of(tagged()));
		assertEquals(List.of(), servedWithdrawn(), "the control: an untagged row is not withdrawn, and the list is not null");

		preview = previewOf(List.of());
		assertEquals(List.of(), servedWithdrawn(), "no collection");
	}

	// ---------------------------------------------------------------- (b)

	private List<String> schemaEnum(String name) {
		EnumTypeDefinition e = (EnumTypeDefinition) registry.getType(name).orElseThrow();
		return e.getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList();
	}

	@Test
	void theSchemaEnumsAreTheJavaEnums() {
		List<String> statuses = schemaEnum("TeaRideAlongStatus");
		assertEquals(Arrays.stream(TeaRideAlongStatus.values()).map(Enum::name).toList(), statuses);
		assertEquals("SKIPPED_VDR_SNAPSHOT", statuses.get(statuses.size() - 1));
		assertEquals(List.of("VDR_SNAPSHOT"), schemaEnum("TeaWithdrawnReason"));
		assertEquals(Arrays.stream(TeaWithdrawnReason.values()).map(Enum::name).toList(), schemaEnum("TeaWithdrawnReason"));
	}
}
