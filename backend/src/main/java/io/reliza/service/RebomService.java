/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import java.time.Duration;
import java.time.ZonedDateTime;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;


import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import io.reliza.common.Utils;
import io.reliza.exceptions.RebomResponseTooLargeException;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomScoreException;
import io.reliza.exceptions.SbomScoreException.SbomScoreErrorReason;
import io.reliza.model.dto.BearIntegrationDto;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.WeaknessDto;
import io.reliza.model.Rebom.ParsedBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.Rebom.RebomResponse;
import lombok.extern.slf4j.Slf4j;
import reactor.core.Exceptions;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

@Slf4j
@Service
public class RebomService {

    @Autowired
    @Lazy
    private VulnAnalysisService vulnAnalysisService;

	private final WebClient rebomWebClient;

    public enum BomStructureType {
		FLAT,
		HIERARCHICAL;
	}

    public enum BomMediaType {
        JSON,
        CSV,
        EXCEL;
    }
    
    public enum EnrichmentStatus {
        PENDING,
        COMPLETED,
        FAILED,
        SKIPPED
    }
    
    /**
     * Default of {@code relizaprops.rebom.score-timeout-seconds}: rebom gives the engine 60 s and
     * a request may first wait for one of its 4 slots, so the whole exchange gets 180 s.
     */
    static final long DEFAULT_SCORE_TIMEOUT_SECONDS = 180;

    private final Duration scoreTimeout;

    /**
     * Largest answer one rebom read buffers, in bytes. Bounded on purpose (never -1): rebom refuses
     * a request over 52428800 bytes (its Apollo body limit), so a document above that can never be
     * scored, and the read only has to admit such a document plus the GraphQL envelope and the gap
     * between raw and JSON-escaped bytes. An answer over it is {@link RebomResponseTooLargeException}
     * (task SCORE-19).
     */
    public static final int REBOM_RESPONSE_LIMIT = 64 * 1024 * 1024;

    /** {@link #REBOM_RESPONSE_LIMIT} in whole MB, for the messages that name it. */
    public static final int REBOM_RESPONSE_LIMIT_MB = REBOM_RESPONSE_LIMIT / (1024 * 1024);

    public RebomService(String rebomHost) {
        this(rebomHost, DEFAULT_SCORE_TIMEOUT_SECONDS);
    }

    @Autowired
    public RebomService(
		@Value("${relizaprops.rebom.url}") String rebomHost,
		@Value("${relizaprops.rebom.score-timeout-seconds:" + DEFAULT_SCORE_TIMEOUT_SECONDS + "}") long scoreTimeoutSeconds
	) {
		this.scoreTimeout = Duration.ofSeconds(scoreTimeoutSeconds);
		// rebom-backend is an @apollo/server v5 standalone server
		// (rearm/rebom-backend/src/index.ts:61, via startStandaloneServer);
		// its underlying Node http.Server defaults keepAliveTimeout to
		// 5 seconds and the standalone API does not expose a knob to raise
		// it. Without a matching cap on the WebClient side, Reactor Netty's
		// default ConnectionProvider keeps idle sockets indefinitely, then
		// reuses one that the server has already FIN'd — surfacing as
		// `PrematureCloseException: Connection prematurely closed BEFORE
		// response` on the next addArtifact / verifySignature call.
		// Capping maxIdleTime below the server's keepAliveTimeout forces
		// the client to close first so we never grab a half-closed socket.
		ConnectionProvider rebomPool = ConnectionProvider.builder("rebom")
			.maxIdleTime(Duration.ofSeconds(4))
			.maxLifeTime(Duration.ofMinutes(5))
			.evictInBackground(Duration.ofSeconds(15))
			.build();
		HttpClient rebomHttpClient = HttpClient.create(rebomPool);
		this.rebomWebClient = WebClient.builder()
                                .baseUrl(rebomHost + "graphql")
                                .clientConnector(new ReactorClientHttpConnector(rebomHttpClient))
                                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .exchangeStrategies(
                                    ExchangeStrategies.builder()
                                    .codecs(codecs -> codecs
                                        .defaultCodecs()
                                        .maxInMemorySize(REBOM_RESPONSE_LIMIT)
                                    ).build()
                                ).build();
	}

    public record BomInput(JsonNode bom, RebomOptions rebomOptions, BomFormat format, UUID org, String existingSerialNumber) {
        // Constructor without existingSerialNumber for backward compatibility
        public BomInput(JsonNode bom, RebomOptions rebomOptions, BomFormat format, UUID org) {
            this(bom, rebomOptions, format, org, null);
        }
    }

    public record GraphQLResponse<T>(T data, List<Object> errors) {}
    
    /**
     * Structured error codes from rebom-backend
     */
    public enum RebomErrorCode {
        BOM_VALIDATION_ERROR,
        BOM_STORAGE_ERROR,
        BOM_NOT_FOUND,
        BOM_CONVERSION_ERROR,
        BOM_MERGE_ERROR,
        OCI_STORAGE_ERROR,
        BOM_VERSION_CONFLICT,
        INTERNAL_ERROR,
        UNKNOWN
    }
    
    /**
     * Parse and handle structured errors from rebom-backend GraphQL response
     */
    private void handleRebomError(GraphQLResponse<?> response) throws RelizaException {
        if (response.errors() != null && !response.errors().isEmpty()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> error = (Map<String, Object>) response.errors().get(0);
            String message = (String) error.get("message");
            
            // Extract structured error information
            @SuppressWarnings("unchecked")
            Map<String, Object> extensions = (Map<String, Object>) error.get("extensions");
            
            if (extensions != null) {
                String codeStr = (String) extensions.get("code");
                Object details = extensions.get("details");
                
                RebomErrorCode code = parseErrorCode(codeStr);
                
                // Log structured error with details
                log.warn("Rebom error [{}]: {} - Details: {}", code, message, details);
                
                // Throw specific exception based on error code
                switch (code) {
                    case BOM_VALIDATION_ERROR:
                        throw new RelizaException("BOM validation failed: " + message);
                    case BOM_STORAGE_ERROR:
                        throw new RelizaException("BOM storage failed: " + message);
                    case BOM_NOT_FOUND:
                        throw new RelizaException("BOM not found: " + message);
                    case BOM_CONVERSION_ERROR:
                        throw new RelizaException("BOM conversion failed: " + message);
                    case BOM_MERGE_ERROR:
                        throw new RelizaException("BOM merge failed: " + message);
                    case OCI_STORAGE_ERROR:
                        throw new RelizaException("OCI storage error: " + message);
                    case BOM_VERSION_CONFLICT:
                        // Verbatim. rebom's message already names the serial number, both
                        // versions and what to do about it, and this is a message a person
                        // reads at the CLI -- a prefix here would only push the useful half
                        // further along the line. Same rule the artifact update path states
                        // in ArtifactService.validateCycloneDxUpdate.
                        throw new RelizaException(message);
                    case INTERNAL_ERROR:
                    case UNKNOWN:
                    default:
                        throw new RelizaException("Rebom error: " + message);
                }
            } else {
                // Fallback for errors without extensions
                log.warn("Rebom error (no extensions): {}", message);
                throw new RelizaException("Rebom error: " + message);
            }
        }
    }
    
    /**
     * Parse error code string to enum
     */
    private RebomErrorCode parseErrorCode(String codeStr) {
        if (codeStr == null) {
            return RebomErrorCode.UNKNOWN;
        }
        try {
            return RebomErrorCode.valueOf(codeStr);
        } catch (IllegalArgumentException e) {
            log.warn("Unknown error code from rebom-backend: {}", codeStr);
            return RebomErrorCode.UNKNOWN;
        }
    }


    private Mono<Map<String, Object>> executeGraphQLQuery(String query, Map<String, Object> variables) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("query", query);
        requestBody.put("variables", variables);
        // log.info("executing graphql query: {}", variables);
        return rebomWebClient.post()
            .bodyValue(requestBody)
            .retrieve()
            .onStatus(httpStatus -> httpStatus.is4xxClientError() || httpStatus.is5xxServerError(), clientResponse -> 
                Mono.error(new RuntimeException("Error: " + clientResponse.statusCode()))
            )
            .bodyToMono(GraphQLResponse.class)
            .map(response -> {
                // Use structured error handler
                try {
                    handleRebomError(response);
                } catch (RelizaException e) {
                    throw new RuntimeException(e);
                }
                @SuppressWarnings("unchecked")
				Map<String, Object> gqlResp = (Map<String, Object>) response.data();
                return gqlResp;
            })
            .onErrorMap(RebomService::isOverReadLimit, RebomResponseTooLargeException::new);
    }

    /**
     * Whether a failed read overflowed the buffer: decided on the class anywhere in the cause chain,
     * never on a message, since the wrapper WebClient puts around the decoder's exception is Spring's.
     */
    static boolean isOverReadLimit(Throwable t) {
        for (Throwable c = Exceptions.unwrap(t); null != c; c = c.getCause()) {
            if (c instanceof DataBufferLimitException) {
                return true;
            }
        }
        return false;
    }   
    /**
     * Rebom's refusals have to arrive as refusals.
     *
     * <p>{@code executeGraphQLQuery} maps a GraphQL error to a RelizaException and then wraps it
     * in a RuntimeException to cross the reactive boundary, which is fine until the wrapper is
     * what reaches DGS: a RuntimeException is reported to the caller as "Internal server error"
     * and the message is dropped. For a version conflict that message is the entire answer --
     * which serial number, which versions, what to do -- so it is unwrapped back into the checked
     * exception the GraphQL layer knows how to surface.
     */
    private static RelizaException unwrapRebomRefusal(RuntimeException e) {
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof RelizaException re) return re;
            cause = cause.getCause();
        }
        return null;
    }

    /**
     * Runs a rebom call and blocks, answering rebom's refusal as the checked exception
     * {@link #handleRebomError} made of it ({@link #unwrapRebomRefusal}) rather than its
     * RuntimeException wrapper; anything else is rethrown as it is.
     */
    private Map<String, Object> executeUnwrapped(String query, Map<String, Object> variables) throws RelizaException {
        try {
            return executeGraphQLQuery(query, variables).block();
        } catch (RuntimeException e) {
            RelizaException refusal = unwrapRebomRefusal(e);
            if (null != refusal) throw refusal;
            throw e;
        }
    }

    private RebomResponse uploadRebomRequest(JsonNode bomJson, RebomOptions rebomOptions, BomFormat bomFormat, UUID org, String existingSerialNumber) throws RelizaException {
        String mutation = """
            mutation addBom ($bomInput: BomInput!) {
                addBom(bomInput: $bomInput) {
                    uuid
                    meta
                    bom
                    duplicate
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        BomInput bomInput = new BomInput(bomJson, rebomOptions, bomFormat, org, existingSerialNumber);
        variables.put("bomInput", bomInput);
        Map<String, Object> response = executeUnwrapped(mutation, variables);
        // Jackson 3: ObjectMapper is immutable and ObjectReader no longer
        // takes a tree node directly. Round-trip through a JSON string so
        // the per-call FAIL_ON_UNKNOWN_PROPERTIES toggle still applies.
        String addBomJson = Utils.OM.writeValueAsString(response.get("addBom"));
        RebomResponse bomResponse = Utils.OM
                .readerFor(RebomResponse.class)
                .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(addBomJson);
        return bomResponse;
    }
    public record EnrichedBomProbeResult(EnrichmentStatus status, String enrichedBom) {}

    /**
     * Calls rebom getBomDigestProbe to get the REARM digest for a BOM without storing it.
     */
    public String getBomDigestProbe(String bomContent, BomFormat format, UUID org) {
        String query = """
            query getBomDigestProbe ($bomContent: BomContentInput!) {
                getBomDigestProbe(bomContent: $bomContent)
            }""";
        Map<String, Object> bomContentInput = new HashMap<>();
        try {
            bomContentInput.put("bom", Utils.OM.readTree(bomContent));
        } catch (Exception e) {
            throw new RuntimeException("Invalid BOM JSON for digest probe: " + e.getMessage(), e);
        }
        bomContentInput.put("format", format != null ? format.name() : null);
        bomContentInput.put("org", org != null ? org.toString() : null);
        Map<String, Object> variables = new HashMap<>();
        variables.put("bomContent", bomContentInput);
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        return (String) response.get("getBomDigestProbe");
    }

    /**
     * Calls rebom getEnrichedBomProbe to enrich a BOM via BEAR.
     * Blocks until enrichment is complete (COMPLETED, SKIPPED, or FAILED).
     */
    public EnrichedBomProbeResult getEnrichedBomProbe(String bomContent, BomFormat format, UUID org) {
        String query = """
            query getEnrichedBomProbe ($bomContent: BomContentInput!) {
                getEnrichedBomProbe(bomContent: $bomContent) {
                    status
                    enrichedBom
                }
            }""";
        Map<String, Object> bomContentInput = new HashMap<>();
        try {
            bomContentInput.put("bom", Utils.OM.readTree(bomContent));
        } catch (Exception e) {
            throw new RuntimeException("Invalid BOM JSON for enrichment probe: " + e.getMessage(), e);
        }
        bomContentInput.put("format", format != null ? format.name() : null);
        bomContentInput.put("org", org != null ? org.toString() : null);
        Map<String, Object> variables = new HashMap<>();
        variables.put("bomContent", bomContentInput);
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) response.get("getEnrichedBomProbe");
        EnrichmentStatus status = EnrichmentStatus.valueOf((String) result.get("status"));
        String enrichedBom = (String) result.get("enrichedBom");
        return new EnrichedBomProbeResult(status, enrichedBom);
    }

    public JsonNode findBomByIdJson(UUID bomSerialNumber, UUID org) throws JacksonException{
        String query = """
            query bomById ($id: ID, $org: ID) {
                bomById(id: $id, org: $org)
            }
        """;
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomSerialNumber.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomById");
        JsonNode bomJson = Utils.OM.valueToTree(br);
        return bomJson;
    }

    /**
     * Fetch parsed SBOM components and dependencies for a BOM identified by
     * UUID or serialNumber. A single round trip returns both arrays so the
     * backend can ingest components and edges from the same payload.
     */
    public ParsedBom parseBom(UUID bomSerialNumber, UUID org) {
        String query = """
            query parseBomById ($id: ID!, $org: ID!) {
                parseBomById(id: $id, org: $org) {
                    components {
                        canonicalPurl fullPurl type group name version isRoot
                        cpe licenses
                    }
                    dependencies {
                        sourceCanonicalPurl sourceFullPurl
                        targetCanonicalPurl targetFullPurl
                        relationshipType
                    }
                }
            }""";
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomSerialNumber.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        Object raw = response.get("parseBomById");
        if (raw == null) return new ParsedBom(List.of(), List.of());
        return Utils.OM.convertValue(raw, ParsedBom.class);
    }

    /**
     * Fetch parsed HBOM (hardware BOM) components — the device/firmware nodes
     * the SBOM parser drops. Returns an empty list for a software-only BOM.
     */
    public io.reliza.model.Rebom.ParsedHbom parseHbom(UUID bomSerialNumber, UUID org) {
        String query = """
            query parseHbomById ($id: ID!, $org: ID!) {
                parseHbomById(id: $id, org: $org) {
                    components {
                        bomRef type operator name version description category subcategory
                        parties { bomRef roles name address url }
                        identifiers { bomRef party identities { idType idValue } }
                        boardLocation deviceType quantity parentRef isRoot
                    }
                }
            }""";
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomSerialNumber.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        Object raw = response.get("parseHbomById");
        if (raw == null) return new io.reliza.model.Rebom.ParsedHbom(List.of());
        return Utils.OM.convertValue(raw, io.reliza.model.Rebom.ParsedHbom.class);
    }

    /**
     * Find augmented BOM by serialNumber and specific version.
     * Used for downloading historical versions of augmented BOMs.
     */
    public JsonNode findBomByVersion(UUID bomSerialNumber, UUID org, Integer version) throws JacksonException{
        String query = """
            query bomBySerialNumberAndVersion ($serialNumber: ID!, $version: Int!, $org: ID!, $raw: Boolean) {
                bomBySerialNumberAndVersion(serialNumber: $serialNumber, version: $version, org: $org, raw: $raw)
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("serialNumber", bomSerialNumber.toString());
        variables.put("version", version);
        variables.put("org", org.toString());
        variables.put("raw", false);  // false for augmented
        
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomBySerialNumberAndVersion");
        JsonNode bomJson = Utils.OM.valueToTree(br);
        return bomJson;
    }

    public String findBomByIdCsv(UUID bomSerialNumber, UUID org) {
        String query = """
            query bomByIdCsv ($id: ID, $org: ID) {
                bomByIdCsv(id: $id, org: $org)
            }
        """;
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomSerialNumber.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomByIdCsv");
        return br.toString();
    }

    public String findBomByIdExcel(UUID bomSerialNumber, UUID org) {
        String query = """
            query bomByIdExcel ($id: ID, $org: ID) {
                bomByIdExcel(id: $id, org: $org)
            }
        """;
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomSerialNumber.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomByIdExcel");
        return br.toString();
    }

    /**
     * Renders a CSV from a document ReARM sends (FDAW-280 3.4), with rebom's {@code bomToCsv} as
     * {@link #findBomByIdCsv} renders a stored one; {@code projection} is a {@link TableProjection}.
     */
    public String renderCsv(JsonNode projection) {
        String query = """
            query bomDocumentCsv($bom: Object!) {
                bomDocumentCsv(bom: $bom)
            }
        """;
        Map<String, Object> variables = new HashMap<>();
        variables.put("bom", Utils.OM.convertValue(projection, new TypeReference<Map<String, Object>>() {}));
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomDocumentCsv");
        return br.toString();
    }

    /**
     * Renders an EXCEL workbook (base64) from a document ReARM sends (FDAW-280 3.4), with rebom's
     * {@code bomToExcel}; each of {@code notes} is one row of an About sheet.
     */
    public String renderExcel(JsonNode projection, List<String> notes) {
        String query = """
            query bomDocumentExcel($bom: Object!, $notes: [String!]) {
                bomDocumentExcel(bom: $bom, notes: $notes)
            }
        """;
        Map<String, Object> variables = new HashMap<>();
        variables.put("bom", Utils.OM.convertValue(projection, new TypeReference<Map<String, Object>>() {}));
        variables.put("notes", notes);
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomDocumentExcel");
        return br.toString();
    }

    public JsonNode findRawBomById(UUID bomSerialNumber, UUID org) throws JacksonException{
        return findRawBomById(bomSerialNumber, org, null);
    }

    /**
     * Find BOM by serialNumber and specific version.
     * Used for downloading historical versions of SPDX BOMs.
     */
    public JsonNode findRawBomByVersion(UUID bomSerialNumber, UUID org, Integer version) throws JacksonException{
        String query = """
            query bomBySerialNumberAndVersion ($serialNumber: ID!, $version: Int!, $org: ID!, $raw: Boolean) {
                bomBySerialNumberAndVersion(serialNumber: $serialNumber, version: $version, org: $org, raw: $raw)
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("serialNumber", bomSerialNumber.toString());
        variables.put("version", version);
        variables.put("org", org.toString());
        variables.put("raw", true);
        
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomBySerialNumberAndVersion");
        JsonNode bomJson = Utils.OM.valueToTree(br);
        return bomJson;
    }

    /**
     * Finds a raw BOM by its ID and organization.
     * 
     * Note: rebom-backend manages its own OCI storage internally, including monthly repository rotation.
     * The ociRepositoryName is stored in the BOM's JSONB meta field and retrieved automatically by rebom-backend.
     * This method does not need to know about repository names - it only needs the BOM UUID.
     * 
     * @param bomSerialNumber The UUID of the BOM
     * @param org The organization UUID
     * @param format Optional BomFormat (CYCLONEDX or SPDX) - used for SPDX to retrieve original format vs converted
     * @return JsonNode containing the raw BOM data
     * @throws JacksonException if JSON processing fails
     */
    public JsonNode findRawBomById(UUID bomSerialNumber, UUID org, BomFormat format) throws JacksonException{
        String query;
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomSerialNumber.toString());
        variables.put("org", org.toString());
        
        if (format != null) {
            query = """
                query rawBomId ($id: ID, $org: ID, $format: BomFormat) {
                    rawBomId(id: $id, org: $org, format: $format)
                }""";
            variables.put("format", format);
        } else {
            query = """
                query rawBomId ($id: ID, $org: ID) {
                    rawBomId(id: $id, org: $org)
                }""";
        }
        
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("rawBomId");
        JsonNode bomJson = Utils.OM.valueToTree(br);
        return bomJson;
    }
    
    public record BomMeta (String name, String group, String version, String bomVersion, String bomDigest, String belongsTo, Boolean tldOnly, Boolean ignoreDev, String structure,
    		String notes, String stripBom, String serialNumber, EnrichmentStatus enrichmentStatus, String enrichmentTimestamp, String enrichmentError, String lastUpdatedDate) {}
    
    /**
     * The message graphql-js 16 gives, as a GRAPHQL_VALIDATION_FAILED error served by Apollo Server 5 with HTTP 400,
     * when rebom does not serve {@code BomMeta.removedComponents}: a rebom without FDAW-369 (architecture 3.2, F-5).
     */
    public static final String REMOVED_COMPONENTS_NOT_SERVED = "Cannot query field \"removedComponents\" on type \"BomMeta\".";

    private static final String REMOVED_COMPONENTS_QUERY = """
            query bomRemovedComponents ($id: ID!, $org: ID!) {
                bomMetadataById(id: $id, org: $org) {
                    removedComponents {
                        property
                        components { group name version purl }
                        truncated
                    }
                }
            }""";

    private static final Set<String> REMOVED_COMPONENT_PROPERTIES = Set.of(
            SupportBomInjector.DEV_COMPONENTS_EXCLUDED_PROPERTY, SupportBomInjector.EXCLUDED_SCOPE_DROPPED_PROPERTY,
            SupportBomInjector.OPTIONAL_SCOPE_DROPPED_PROPERTY);

    /**
     * The names rebom recorded of the components the merge row {@code bomId} left out, by count property, in rebom's
     * order (FDAW-369 3.2). Each list goes through {@link ExclusionNames.NameList#of(java.util.Collection, boolean)}, so
     * rearm-saas applies its own cuts, distinct, order and cap; a property other than the three rebom records is
     * ignored. A null row or field answers an empty map. A rebom that does not serve the field (the exact
     * field-undefined validation answer, {@link #REMOVED_COMPONENTS_NOT_SERVED}) is logged at warn and answers an
     * empty map: names not recorded. Any other error, non-2xx status, unreadable body, transport failure or the read
     * limit throws.
     */
    public Map<String, ExclusionNames.NameList> removedComponentsOf(UUID bomId, UUID org) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("id", bomId.toString());
        variables.put("org", org.toString());
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("query", REMOVED_COMPONENTS_QUERY);
        requestBody.put("variables", variables);
        // Read whatever the status, so a validation error's body is not lost to executeGraphQLQuery's onStatus.
        ResponseEntity<byte[]> response;
        try {
            response = rebomWebClient.post()
                    .bodyValue(requestBody)
                    .exchangeToMono(r -> r.toEntity(byte[].class))
                    .block();
        } catch (RuntimeException e) {
            if (isOverReadLimit(e)) throw new RebomResponseTooLargeException(e);
            throw e;
        }
        if (null == response || null == response.getBody()) {
            throw new RuntimeException("rebom answered no body to bomRemovedComponents for bom " + bomId);
        }
        JsonNode root;
        try {
            root = Utils.OM.readTree(response.getBody());
        } catch (JacksonException e) {
            throw new RuntimeException("rebom answered an unreadable body to bomRemovedComponents for bom " + bomId
                    + " (status " + response.getStatusCode().value() + ")", e);
        }
        if (null == root || !root.isObject()) {
            throw new RuntimeException("rebom answered an unreadable body to bomRemovedComponents for bom " + bomId
                    + " (status " + response.getStatusCode().value() + ")");
        }
        JsonNode errors = root.get("errors");
        if (null != errors && !errors.isNull() && (!errors.isArray() || !errors.isEmpty())) {
            if (onlyRemovedComponentsNotServed(errors)) {
                log.warn("rebom does not serve BomMeta.removedComponents (a rebom without FDAW-369); bom {} is read as names not recorded", bomId);
                return Map.of();
            }
            throw new RuntimeException("rebom refused bomRemovedComponents for bom " + bomId + " (status "
                    + response.getStatusCode().value() + ")");
        }
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new RuntimeException("Error: " + response.getStatusCode());
        }
        JsonNode row = root.path("data").path("bomMetadataById");
        JsonNode lists = row.path("removedComponents");
        if (!lists.isArray()) return Map.of();
        Map<String, ExclusionNames.NameList> out = new LinkedHashMap<>();
        for (JsonNode list : lists) {
            String property = textOrNull(list.get("property"));
            if (null == property || !REMOVED_COMPONENT_PROPERTIES.contains(property) || out.containsKey(property)) continue;
            List<ExclusionNames.RemovedComponent> components = new ArrayList<>();
            JsonNode entries = list.get("components");
            if (null != entries && entries.isArray()) {
                for (JsonNode c : entries) {
                    components.add(new ExclusionNames.RemovedComponent(textOrNull(c.get("group")),
                            textOrNull(c.get("name")), textOrNull(c.get("version")), textOrNull(c.get("purl"))));
                }
            }
            JsonNode truncated = list.get("truncated");
            out.put(property, ExclusionNames.NameList.of(components, null != truncated && truncated.asBoolean(false)));
        }
        return out;
    }

    /** True when every error is the field-undefined validation answer of an older rebom (F-5). */
    private static boolean onlyRemovedComponentsNotServed(JsonNode errors) {
        if (!errors.isArray() || errors.isEmpty()) return false;
        for (JsonNode error : errors) {
            String message = textOrNull(error.get("message"));
            String code = textOrNull(error.path("extensions").get("code"));
            if (null == message || !message.startsWith(REMOVED_COMPONENTS_NOT_SERVED)
                    || !"GRAPHQL_VALIDATION_FAILED".equals(code)) {
                return false;
            }
        }
        return true;
    }

    private static String textOrNull(JsonNode node) {
        return null != node && node.isString() ? node.asString() : null;
    }

    public BomMeta getBomMetadataById(UUID bomId, UUID org) {
        String query = """
                query bomMetadataById ($id: ID!, $org: ID!) {
                    bomMetadataById(id: $id, org: $org) {
                        name
                        group
                        version
                        bomVersion
                        bomDigest
                        belongsTo
                        tldOnly
                        ignoreDev
                        structure
                        notes
                        stripBom
                        serialNumber
                        enrichmentStatus
                        enrichmentTimestamp
                        enrichmentError
                        lastUpdatedDate
                    }
                }""";
            
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomId.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomMetadataById");
        if (br == null) {
            return null;
        }
        return Utils.OM.convertValue(br, BomMeta.class);
    }

    /**
     * Whether BEAR enrichment is configured for the org (rebom-side integration).
     * Drives the synthetic Dependency-Track gate and the enrichment puller: a
     * BEAR-configured org ships only enriched components and is drained by the
     * puller; a non-BEAR org ships every matchable component immediately and is
     * skipped by the puller.
     */
    public boolean isEnrichmentConfigured(UUID org) {
        String query = """
                query isEnrichmentConfigured ($org: ID!) {
                    isEnrichmentConfigured(org: $org)
                }""";
        Map<String, Object> variables = new HashMap<>();
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        Object val = response != null ? response.get("isEnrichmentConfigured") : null;
        // The field is Boolean! in rebom's schema: a missing value is a failed
        // answer, not "not configured", and callers must not act on a guess.
        if (!(val instanceof Boolean configured)) {
            throw new IllegalStateException("rebom gave no answer to isEnrichmentConfigured for org " + org);
        }
        return configured;
    }

    public List<BomMeta> resolveBomMetas(UUID bomSerialNumber, UUID org) {
        String query = """
                query bomMetaBySerialNumber ($serialNumber: ID!, $org: ID!) {
                    bomMetaBySerialNumber(serialNumber: $serialNumber, org: $org) {
                   	    name
					    group
					    bomVersion
					    bomDigest
					    belongsTo
					    tldOnly
					    ignoreDev
					    serialNumber
                    }
                }""";
            
        Map<String, Object> variables = new HashMap<>();
        variables.put("serialNumber", bomSerialNumber.toString());
        variables.put("org", org.toString());
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var br = response.get("bomMetaBySerialNumber");
        List<BomMeta> bomMetas = Utils.OM.convertValue(br, new TypeReference<List<BomMeta>>() {});
        return bomMetas;
    }

    /**
     * rebom answered a read with something rearm-saas cannot read (SCORE-52 ADR-3): not an error rebom
     * raised, which arrives as the {@link RelizaException} it maps to, but an answer of the wrong shape.
     */
    public static class MalformedRebomAnswerException extends RelizaException {
        private static final long serialVersionUID = 1L;

        public MalformedRebomAnswerException(String message) {
            super(message);
        }
    }

    /**
     * The newest version rebom stores of {@code serialKeyText} in {@code org}, matched as rebom's own
     * version check matches an upload (the exact text, with or without a lower-case {@code urn:uuid:}
     * prefix): empty when rebom has no row (SCORE-52 ADR-3 step 2 (b)). No bytes leave.
     *
     * @throws MalformedRebomAnswerException when the answer is not a list of at most one row with a
     *         readable {@code bomVersion}
     * @throws RelizaException rebom's own error, as itself
     */
    public OptionalInt latestStoredBomVersion(UUID org, String serialKeyText) throws RelizaException {
        String query = """
                query bomMetaBySerialNumber ($serialNumber: ID!, $org: ID!) {
                    bomMetaBySerialNumber(serialNumber: $serialNumber, org: $org) {
                        bomVersion
                    }
                }""";
        Map<String, Object> variables = new HashMap<>();
        variables.put("serialNumber", serialKeyText);
        variables.put("org", org.toString());
        Map<String, Object> response = executeUnwrapped(query, variables);
        Object rows = null == response ? null : response.get("bomMetaBySerialNumber");
        if (!(rows instanceof List<?> list) || list.size() > 1) {
            throw new MalformedRebomAnswerException("bomMetaBySerialNumber answered " + rows);
        }
        if (list.isEmpty()) {
            return OptionalInt.empty();
        }
        Object version = list.get(0) instanceof Map<?, ?> row ? row.get("bomVersion") : null;
        try {
            return OptionalInt.of(Integer.parseInt(String.valueOf(version).trim()));
        } catch (NumberFormatException e) {
            throw new MalformedRebomAnswerException("bomMetaBySerialNumber answered bomVersion " + version);
        }
    }

    public RebomResponse uploadSbom(JsonNode bomJson, RebomOptions rebomOverride, BomFormat bomFormat, UUID org)  throws RelizaException{
        return uploadRebomRequest(bomJson, rebomOverride, bomFormat, org, null);
    }
    
    /**
     * Upload SBOM with optional existingSerialNumber for SPDX updates.
     * When updating an existing SPDX artifact, pass the existing internalBom.id as existingSerialNumber
     * to maintain serialNumber continuity for DTrack and artifact identity.
     */
    public RebomResponse uploadSbom(JsonNode bomJson, RebomOptions rebomOverride, BomFormat bomFormat, UUID org, UUID existingSerialNumber)  throws RelizaException{
        String serialStr = existingSerialNumber != null ? existingSerialNumber.toString() : null;
        return uploadRebomRequest(bomJson, rebomOverride, bomFormat, org, serialStr);
    }

    // public JsonNode mergeBoms(List<UUID> bomIds, RebomOptions rebomOptions) throws RelizaException{ 
    //     if(bomIds.size() < 1){
    //         throw new RelizaException("Merge Error: Need atleast two bomIds in the list to merge!");
    //     }
    //     String mergedBomString = mergeBomsRequest(bomIds, rebomOptions);
    //     JsonNode mergedBomJsonNode;
    //     try {
    //         mergedBomJsonNode = Utils.OM.readTree(mergedBomString);
    //     } catch (JacksonException e) {
    //         throw new RelizaException(e.getMessage());
    //     }
    //     return mergedBomJsonNode;
    // }

    // private String mergeBomsRequest(List<UUID> bomIds, RebomOptions rebomOptions) {
    //     String query = """
    //         query mergeBoms ($ids: [ID]!, $rebomOptions: RebomOptions!) {
    //             mergeBoms(ids: $ids, rebomOptions: $rebomOptions)
    //         }""";
        
    //     Map<String, Object> variables = new HashMap<>();
    //     variables.put("ids", bomIds);
    //     variables.put("rebomOptions", rebomOptions);
       
    //     Map<String, Object> response = executeGraphQLQuery(query, variables).block();
    //     String mergedBom = Utils.OM.convertValue(response.get("mergeBoms"), String.class);
        
    //     return mergedBom;

    // }

    /**
     * Merges the given boms in rebom and stores the result; answers the merged bom's id.
     *
     * <p>Every failure arrives as a RelizaException, the way uploadRebomRequest's do: a rebom
     * refusal (BOM not found, BOM merge failed, ...) as itself, anything else (an HTTP status, a
     * connection failure, a response that does not deserialize) as "rebom merge call failed".
     * The merged-SBOM path names each failing component release with this message; a raw
     * RuntimeException would instead escape to DGS as "Internal server error" and lose it.
     */
    public UUID mergeAndStoreBoms(List<UUID> bomIds, RebomOptions rebomOptions, UUID org) throws RelizaException {
        try {
            return mergeAndStoreBomsCall(bomIds, rebomOptions, org);
        } catch (RuntimeException e) {
            RelizaException refusal = unwrapRebomRefusal(e);
            if (null != refusal) throw refusal;
            // RelizaException carries no cause, so the trace is kept here.
            log.error("rebom mergeAndStoreBoms call failed for boms {}", bomIds, e);
            throw new RelizaException("rebom merge call failed: " + e.getMessage());
        }
    }

    private UUID mergeAndStoreBomsCall(List<UUID> bomIds, RebomOptions rebomOptions, UUID org) {
        String query = """
            mutation mergeAndStoreBoms ($ids: [ID]!, $rebomOptions: RebomOptions!, $org: ID!) {
                mergeAndStoreBoms(ids: $ids, rebomOptions: $rebomOptions, org: $org){
                    uuid
                    meta
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("ids", bomIds);
        // The facts key and the missing-SBOM mode belong to the stored row only; rebom declares
        // neither input (SCORE-39 ADR-5, TEA-15).
        variables.put("rebomOptions", rebomOptions.withReleaseNodeFactsKey(null).withMissingSbomMode(null));
        variables.put("org", org);
       
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        String mergedJson = Utils.OM.writeValueAsString(response.get("mergeAndStoreBoms"));
        RebomResponse bomResponse = Utils.OM
                .readerFor(RebomResponse.class)
                .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(mergedJson);
        String bomSerialNumber = bomResponse.meta().serialNumber();
        if(bomSerialNumber.startsWith("urn")){
            bomSerialNumber = bomSerialNumber.replace("urn:uuid:","");
        }
        return UUID.fromString(bomSerialNumber);
    }

    public ReleaseMetricsDto parseSarifOnRebom(String sarifContent, ArtifactDto artifactDto) {
        UUID artifactUuid = artifactDto.getUuid();
        String query = """
            query parseSarifContent($sarifContent: String!) {
                parseSarifContent(sarifContent: $sarifContent) {
                    cweId
                    ruleId
                    location
                    fingerprint
                    severity
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("sarifContent", sarifContent);
        
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var weaknessesResponse = response.get("parseSarifContent");
        
        // Directly convert to WeaknessDto using a custom TypeReference
        List<Map<String, Object>> rawWeaknesses = Utils.OM.convertValue(weaknessesResponse, new TypeReference<List<Map<String, Object>>>() {});
        
        final FindingSourceDto source = new FindingSourceDto(artifactUuid, null, null);
        
        ReleaseMetricsDto rmd = new ReleaseMetricsDto();
        
        // Map raw response to WeaknessDto objects
        List<WeaknessDto> weaknessDtos = rawWeaknesses.stream()
            .map(w -> new WeaknessDto(
                (String) w.get("cweId"), 
                (String) w.get("ruleId"), 
                (String) w.get("location"), 
                (String) w.get("fingerprint"), 
                mapSeverity((String) w.get("severity")),
                Set.of(source),
                null,
                null,
                null
            ))
            .toList();
        
        rmd.setWeaknessDetails(weaknessDtos);
        // Mark scan as complete. Without these the UI artifact-row gate
        // (`row.metrics.firstScanned`) is false for direct-parse SARIF
        // artifacts that don't go through DTrack, so the row always shows
        // N/A in the Vulnerabilities & Weaknesses / Policy Violations
        // columns even after the SARIF has been parsed (including the
        // happy-path zero-findings case).
        ZonedDateTime now = ZonedDateTime.now();
        rmd.setFirstScanned(now);
        rmd.setLastScanned(now);
        vulnAnalysisService.processReleaseMetricsDto(artifactDto.getOrg(), artifactDto.getOrg(), AnalysisScope.ORG, rmd);
        return rmd;
    }

    public ReleaseMetricsDto parseCycloneDxContent(String vdrContent, ArtifactDto artifactDto) {
        UUID artifactUuid = artifactDto.getUuid();
        String query = """
            query parseCycloneDxContent($vdrContent: String!) {
                parseCycloneDxContent(vdrContent: $vdrContent) {
                    purl
                    vulnId
                    severity
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("vdrContent", vdrContent);
        
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var vulnsResponse = response.get("parseCycloneDxContent");
        
        List<Map<String, Object>> rawVulns = Utils.OM.convertValue(vulnsResponse, new TypeReference<List<Map<String, Object>>>() {});
        
        ReleaseMetricsDto rmd = new ReleaseMetricsDto();
        final FindingSourceDto source = new FindingSourceDto(artifactUuid, null, null);
        List<ReleaseMetricsDto.VulnerabilityDto> vulnerabilityDtos = rawVulns.stream()
            .map(v -> {
                String vulnId = (String) v.get("vulnId");
                ReleaseMetricsDto.VulnerabilitySeverity severity = mapSeverity((String) v.get("severity"));
                ReleaseMetricsDto.SeveritySourceDto severitySource = Utils.createSeveritySourceDto(vulnId, severity);
                
                return new ReleaseMetricsDto.VulnerabilityDto(
                    (String) v.get("purl"),
                    vulnId,
                    severity,
                    new LinkedHashSet<ReleaseMetricsDto.VulnerabilityAliasDto>(),
                    Set.of(source),
                    Set.of(severitySource),
                    null,
                    null,
                    null,
                    null, null, null, null, null,
                    null
                );
            })
            .toList();
        rmd.setVulnerabilityDetails(vulnerabilityDtos);
        // Same temporal-marker fix as parseSarifOnRebom — see comment
        // there. Without these, direct-parse VDR/BOV artifacts (those
        // not routed through DTrack) leave firstScanned null and the
        // UI artifact-row columns render N/A even after parsing.
        ZonedDateTime now = ZonedDateTime.now();
        rmd.setFirstScanned(now);
        rmd.setLastScanned(now);
        vulnAnalysisService.processReleaseMetricsDto(artifactDto.getOrg(), artifactDto.getOrg(), AnalysisScope.ORG, rmd);
        return rmd;
    }

    private ReleaseMetricsDto.VulnerabilitySeverity mapSeverity(String severity) {
        if (severity == null) return ReleaseMetricsDto.VulnerabilitySeverity.UNASSIGNED;
        
        return switch (severity.toUpperCase()) {
            case "CRITICAL" -> ReleaseMetricsDto.VulnerabilitySeverity.CRITICAL;
            case "HIGH" -> ReleaseMetricsDto.VulnerabilitySeverity.HIGH;
            case "MEDIUM" -> ReleaseMetricsDto.VulnerabilitySeverity.MEDIUM;
            case "LOW" -> ReleaseMetricsDto.VulnerabilitySeverity.LOW;
            case "UNKNOWN" -> ReleaseMetricsDto.VulnerabilitySeverity.UNASSIGNED;
            default -> ReleaseMetricsDto.VulnerabilitySeverity.UNASSIGNED;
        };
    }
    
    public BearIntegrationDto getBearIntegration(UUID org) {
        String query = """
            query getBearIntegration($org: ID!) {
                getBearIntegration(org: $org) {
                    uri
                    configured
                    skipPatterns
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("org", org.toString());
        
        Map<String, Object> response = executeGraphQLQuery(query, variables).block();
        var result = response.get("getBearIntegration");
        if (result == null) {
            return BearIntegrationDto.builder().configured(false).build();
        }
        return Utils.OM.convertValue(result, BearIntegrationDto.class);
    }
    
    public BearIntegrationDto setBearIntegration(UUID org, String uri, String apiKey, List<String> skipPatterns) {
        String mutation = """
            mutation setBearIntegration($org: ID!, $uri: String!, $apiKey: String!, $skipPatterns: [String]) {
                setBearIntegration(org: $org, uri: $uri, apiKey: $apiKey, skipPatterns: $skipPatterns) {
                    uri
                    configured
                    skipPatterns
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("org", org.toString());
        variables.put("uri", uri);
        variables.put("apiKey", apiKey);
        variables.put("skipPatterns", skipPatterns);
        
        Map<String, Object> response = executeGraphQLQuery(mutation, variables).block();
        var result = response.get("setBearIntegration");
        if (result == null) {
            return BearIntegrationDto.builder().configured(false).build();
        }
        return Utils.OM.convertValue(result, BearIntegrationDto.class);
    }
    
    public BearIntegrationDto updateBearSkipPatterns(UUID org, List<String> skipPatterns) {
        String mutation = """
            mutation updateBearSkipPatterns($org: ID!, $skipPatterns: [String]) {
                updateBearSkipPatterns(org: $org, skipPatterns: $skipPatterns) {
                    uri
                    configured
                    skipPatterns
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("org", org.toString());
        variables.put("skipPatterns", skipPatterns);
        
        Map<String, Object> response = executeGraphQLQuery(mutation, variables).block();
        var result = response.get("updateBearSkipPatterns");
        if (result == null) {
            return BearIntegrationDto.builder().configured(false).build();
        }
        return Utils.OM.convertValue(result, BearIntegrationDto.class);
    }
    
    public Boolean deleteBearIntegration(UUID org) {
        String mutation = """
            mutation deleteBearIntegration($org: ID!) {
                deleteBearIntegration(org: $org)
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("org", org.toString());
        
        Map<String, Object> response = executeGraphQLQuery(mutation, variables).block();
        var result = response.get("deleteBearIntegration");
        return result != null ? (Boolean) result : false;
    }
    
    public record EnrichmentTriggerResult(Boolean triggered, String message, UUID bomUuid) {}
    
    public EnrichmentTriggerResult triggerEnrichment(UUID bomId, UUID org) {
        String mutation = """
            mutation triggerEnrichment($id: ID!, $org: ID!, $force: Boolean) {
                triggerEnrichment(id: $id, org: $org, force: $force) {
                    triggered
                    message
                    bomUuid
                }
            }""";
        
        Map<String, Object> variables = new HashMap<>();
        variables.put("id", bomId.toString());
        variables.put("org", org.toString());
        variables.put("force", true);
        
        Map<String, Object> response = executeGraphQLQuery(mutation, variables).block();
        var result = response.get("triggerEnrichment");
        if (result == null) {
            return new EnrichmentTriggerResult(false, "No response from rebom", null);
        }
        return Utils.OM.convertValue(result, EnrichmentTriggerResult.class);
    }

    public record SignatureVerifyResult(String verdict, String matchedFingerprint, String details) {}

    /**
     * Calls rebom-backend's verifySignature mutation. Signature +
     * payload bytes are passed inline base64. The trust store is the
     * format-appropriate aggregate of enrolled pubkeys (ssh
     * allowed_signers lines or ascii-armoured GPG blocks); the caller
     * builds it from {@code SigningKeyService.listByOrg}.
     *
     * Returns a verdict string matching the
     * {@link io.reliza.model.SignatureVerificationData.SignatureVerificationState}
     * enum names — {@code VERIFIED}, {@code INVALID_SIGNATURE},
     * {@code UNKNOWN_KEY}, {@code ERRORED}. Mapping to
     * KEY_REVOKED / WRONG_SIGNER is the caller's job (verifier
     * subprocess doesn't know our org's revocation state or the
     * expected-owner constraint).
     */
    public SignatureVerifyResult verifySignature(String format, String signatureB64, String payloadB64,
            String trustStoreB64, String expectedIdentity) {
        String mutation = """
            mutation verifySignature ($input: VerifySignatureInput!) {
                verifySignature(input: $input) {
                    verdict
                    matchedFingerprint
                    details
                }
            }""";
        Map<String, Object> input = new HashMap<>();
        input.put("format", format);
        input.put("signatureB64", signatureB64);
        input.put("payloadB64", payloadB64);
        input.put("trustStoreB64", trustStoreB64);
        if (expectedIdentity != null) input.put("expectedIdentity", expectedIdentity);
        Map<String, Object> variables = new HashMap<>();
        variables.put("input", input);
        Map<String, Object> response = executeGraphQLQuery(mutation, variables).block();
        var result = response.get("verifySignature");
        if (result == null) {
            return new SignatureVerifyResult("ERRORED", null, "No response from rebom");
        }
        return Utils.OM.convertValue(result, SignatureVerifyResult.class);
    }
    /**
     * Largest document {@link #scoreBom} sends, in UTF-16 units: rebom refuses a request body over
     * 52428800 bytes, and a string's UTF-16 length never exceeds its UTF-8 byte count, so a longer
     * string is certainly over and is refused here without a request. The JSON escaping overhead of
     * a string at or under the limit is rebom's to judge.
     */
    static final int SCORE_REQUEST_LIMIT = 52428800;

    /** {@link #SCORE_REQUEST_LIMIT} in whole MB, for the message that names it. */
    public static final int SCORE_REQUEST_LIMIT_MB = SCORE_REQUEST_LIMIT / (1024 * 1024);

    static final String SCORE_TOO_LARGE_MESSAGE =
            "SBOM is too large to score: the request to the scoring service is limited to " + SCORE_REQUEST_LIMIT_MB
            + " MB; export with fewer components (top-level only)";
    static final String SCORE_TIMEOUT_MESSAGE = "SBOM scoring timed out";
    static final String SCORE_UNAVAILABLE_MESSAGE = "SBOM scoring is not available on this server";
    static final String SCORE_FAILED_MESSAGE = "SBOM scoring failed";

    private static final String SCORE_QUERY =
            "query scoreBomProbe($bom: String!, $profiles: [String!]!) { scoreBomProbe(bom: $bom, profiles: $profiles) }";
    private static final String REBOM_SCORE_ERROR_CODE = "BOM_SCORE_ERROR";
    private static final String GRAPHQL_VALIDATION_FAILED = "GRAPHQL_VALIDATION_FAILED";

    /** rebom's reasons for a refused score (rebom-backend BomScoreErrorReason); anything else is a failure. */
    private enum RebomScoreReason {
        UNKNOWN_PROFILE,
        INPUT_TOO_LARGE,
        INPUT_REFUSED,
        TIMEOUT,
        CLI_UNAVAILABLE,
        CLI_FAILED,
        REPORT_INVALID;

        static RebomScoreReason parse(String raw) {
            if (null == raw) return null;
            try {
                return valueOf(raw);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /**
     * Scores a document with rebom's {@code scoreBomProbe} and returns the engine's report exactly
     * as rebom answered it. Nothing is stored, here or in rebom.
     *
     * <p>Its own exchange rather than {@link #executeGraphQLQuery}, which turns every 4xx and 5xx
     * into a bare status and drops {@code extensions.details}, the only place rebom says why a
     * score was refused. Both bodies cross the client as bytes, serialised and parsed here: the
     * codecs log what they encode and decode at DEBUG, and neither the document nor the report is
     * ever written to the log.
     *
     * @param bom the document, sent unchanged (the only transformation is JSON string escaping)
     * @param profiles passed to rebom as given; rebom owns the list of profiles
     * @return the report string, byte for byte
     * @throws SbomScoreException with the reason the caller decides on
     */
    public String scoreBom(String bom, List<String> profiles) {
        if (bom.length() > SCORE_REQUEST_LIMIT) {
            log.debug("Score refused before sending: document of {} UTF-16 units is over the limit", bom.length());
            throw new SbomScoreException(SbomScoreErrorReason.INPUT_TOO_LARGE, SCORE_TOO_LARGE_MESSAGE);
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("bom", bom);
        variables.put("profiles", profiles);
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("query", SCORE_QUERY);
        requestBody.put("variables", variables);
        byte[] request = Utils.OM.writeValueAsBytes(requestBody);

        ResponseEntity<byte[]> response;
        try {
            response = rebomWebClient.post()
                    .bodyValue(request)
                    .exchangeToMono(r -> r.toEntity(byte[].class))
                    .timeout(scoreTimeout)
                    .block();
        } catch (RuntimeException e) {
            if (Exceptions.unwrap(e) instanceof TimeoutException) {
                warnScoreFailure(SbomScoreErrorReason.TIMEOUT, null, null, null,
                        "no answer within " + scoreTimeout.toSeconds() + " s");
                throw new SbomScoreException(SbomScoreErrorReason.TIMEOUT, SCORE_TIMEOUT_MESSAGE);
            }
            warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, null, null, null,
                    "exchange failed: " + e.getClass().getSimpleName());
            throw new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
        if (null == response) {
            warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, null, null, null, "no response");
            throw new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
        int status = response.getStatusCode().value();
        // Decided on the status alone: the 413 body is the HTTP server's page, not GraphQL.
        if (HttpStatus.CONTENT_TOO_LARGE.value() == status) {
            log.debug("Score refused by rebom: HTTP 413");
            throw new SbomScoreException(SbomScoreErrorReason.INPUT_TOO_LARGE, SCORE_TOO_LARGE_MESSAGE);
        }
        JsonNode answer = null;
        byte[] body = response.getBody();
        if (null != body && body.length > 0) {
            try {
                answer = Utils.OM.readTree(body);
            } catch (JacksonException e) {
                answer = null;
            }
        }
        JsonNode errors = null == answer ? null : answer.get("errors");
        if (null != errors && errors.isArray() && !errors.isEmpty()) {
            throw scoreErrorFrom(status, errors.get(0));
        }
        if (status < 200 || status > 299) {
            warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, status, null, null,
                    null == answer ? "non-2xx answer that is not JSON" : "non-2xx answer without errors");
            throw new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
        JsonNode report = null == answer ? null : answer.path("data").get("scoreBomProbe");
        if (null == report || !report.isString()) {
            warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, status, null, null,
                    null == answer ? "answer is not JSON" : "answer carries no report");
            throw new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
        String reportText = report.stringValue();
        if (!isScoreReport(reportText)) {
            warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, status, null, null,
                    "report is not a JSON object with an integer reportVersion >= 1");
            throw new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
        return reportText;
    }

    /**
     * A report is a JSON object whose {@code reportVersion} is an integer of at least 1. A version
     * above 1 is still a report: what it means is for the reader to decide.
     */
    private static boolean isScoreReport(String reportText) {
        JsonNode parsed;
        try {
            parsed = Utils.OM.readTree(reportText);
        } catch (JacksonException e) {
            return false;
        }
        if (null == parsed || !parsed.isObject()) return false;
        JsonNode version = parsed.get("reportVersion");
        return null != version && version.isIntegralNumber() && version.canConvertToLong()
                && version.longValue() >= 1;
    }

    /** One rebom GraphQL error, mapped on its code and reason; the message text decides nothing. */
    private SbomScoreException scoreErrorFrom(int status, JsonNode error) {
        JsonNode extensions = error.path("extensions");
        String code = extensions.path("code").isString() ? extensions.path("code").stringValue() : null;
        String rawReason = extensions.path("details").path("reason").isString()
                ? extensions.path("details").path("reason").stringValue() : null;
        String message = error.path("message").isString() ? error.path("message").stringValue() : "";
        if (GRAPHQL_VALIDATION_FAILED.equals(code)) {
            // A rebom that predates scoreBomProbe: the field does not validate.
            warnScoreFailure(SbomScoreErrorReason.SCORING_UNAVAILABLE, status, code, null, message);
            return new SbomScoreException(SbomScoreErrorReason.SCORING_UNAVAILABLE, SCORE_UNAVAILABLE_MESSAGE);
        }
        RebomScoreReason reason = REBOM_SCORE_ERROR_CODE.equals(code) ? RebomScoreReason.parse(rawReason) : null;
        if (null == reason) {
            warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, status, code, rawReason, message);
            return new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
        switch (reason) {
            case UNKNOWN_PROFILE:
                log.debug("Score refused by rebom: {}", reason);
                return new SbomScoreException(SbomScoreErrorReason.UNKNOWN_PROFILE, message);
            case INPUT_REFUSED:
                log.debug("Score refused by rebom: {}", reason);
                return new SbomScoreException(SbomScoreErrorReason.INPUT_REFUSED, message);
            case INPUT_TOO_LARGE:
                log.debug("Score refused by rebom: {}", reason);
                return new SbomScoreException(SbomScoreErrorReason.INPUT_TOO_LARGE, SCORE_TOO_LARGE_MESSAGE);
            case TIMEOUT:
                warnScoreFailure(SbomScoreErrorReason.TIMEOUT, status, code, rawReason, message);
                return new SbomScoreException(SbomScoreErrorReason.TIMEOUT, SCORE_TIMEOUT_MESSAGE);
            case CLI_UNAVAILABLE:
                warnScoreFailure(SbomScoreErrorReason.SCORING_UNAVAILABLE, status, code, rawReason, message);
                return new SbomScoreException(SbomScoreErrorReason.SCORING_UNAVAILABLE, SCORE_UNAVAILABLE_MESSAGE);
            case CLI_FAILED:
            case REPORT_INVALID:
            default:
                warnScoreFailure(SbomScoreErrorReason.SCORING_FAILED, status, code, rawReason, message);
                return new SbomScoreException(SbomScoreErrorReason.SCORING_FAILED, SCORE_FAILED_MESSAGE);
        }
    }

    /** The one WARN line of a failed score: rebom's status, code, reason and message, never a body. */
    private static void warnScoreFailure(SbomScoreErrorReason outcome, Integer status, String code,
            String rebomReason, String message) {
        log.warn("SBOM score {}: rebom status={} code={} reason={} message={}",
                outcome, status, code, rebomReason, message);
    }
}
