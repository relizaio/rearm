import gql from 'graphql-tag';

// The GraphQL schema
const typeDefs = gql`
  type Query {
    bomByIdExcel(id: ID, org: ID): String
    rawBomIdExcel(id: ID, org: ID): String
    hello: String
    dbtest: String
    allBoms: [Bom]
    bomMetadataById(id: ID!, org: ID!): BomMeta
    bomById(id: ID, org: ID): Object
    rawBomId(id: ID, org: ID, format: BomFormat): Object
    bomByIdCsv(id: ID, org: ID): String
    bomDocumentCsv(bom: Object!): String
    bomDocumentExcel(bom: Object!, notes: [String!]): String
    rawBomIdCsv(id: ID, org: ID): String
    bomBySerialNumberAndVersion(serialNumber: ID!, version: Int!, org: ID!, raw: Boolean): Object
    bomMetaBySerialNumber(serialNumber: ID!, org: ID!): [BomMeta]
    parseBomById(id: ID!, org: ID!): ParsedBom
    # FDAW-513: the root a stored upload has for one holder's upload context (only the context fields
    # name, group, version, belongsTo, hash, purl and supplierName are read). rebound false and empty
    # lists when the stored root is already that context's; error code RAW_BOM_UNAVAILABLE when the raw
    # copy it is re-derived from is missing.
    parseBomRootById(id: ID!, org: ID!, context: RebomOptions!): HolderRoot
    # FDAW-514: the processed document of a stored upload (the latest, or version) with its root written for one
    # holder's upload context (the same context fields as parseBomRootById); the stored document when the root is
    # already that context's; error code RAW_BOM_UNAVAILABLE when the raw copy it is re-derived from is missing.
    bomByIdForHolder(id: ID!, org: ID!, version: Int, context: RebomOptions!): Object
    parseHbomById(id: ID!, org: ID!): ParsedHbom
    # CBOM-3: the cryptographic assets of version "version" of lineage "id" (serial number) in "org", read from
    # that version's processed copy, and the JSON pointers (never values) of any secret material. Error code
    # BOM_NOT_FOUND when there is no such version.
    parseCbomById(id: ID!, org: ID!, version: Int!): ParsedCbom!
    bomDiff(fromIds: [ID], toIds: [ID], org: ID!): BomDiffResult
    parseSarifContent(sarifContent: String!): [Weakness]
    parseCycloneDxContent(vdrContent: String!): [Vulnerability]
    health: HealthStatus!
    getBearIntegration(org: ID!): BearIntegration
    getBomDigestProbe(bomContent: BomContentInput!): String!
    getEnrichedBomProbe(bomContent: BomContentInput!): EnrichedBomProbeResult!
    scoreBomProbe(bom: String!, profiles: [String!]!): String!
    isEnrichmentConfigured(org: ID!): Boolean!
    # TEA operations (teaApiVersion 1): every one needs the X-Rebom-Caller-Token header. Outcomes
    # are data in the result, never GraphQL errors.
    # Whether the TEA operations are usable on this rebom: configured, caller accepted, CLI present.
    teaStatus: TeaStatus!
    # length bytes from offset of one held file of a fetch, as base64; length is clamped to the
    # chunk ceiling and to the rest of the file.
    teaFetchedFileChunk(fetchId: String!, number: Int!, offset: Int!, length: Int!): TeaFileChunk!
  }

  type Mutation {
    mergeAndStoreBomsExcel(ids: [ID]!, rebomOptions: RebomOptions!, org: ID): String
    addBom(bomInput: BomInput!): Bom
    mergeAndStoreBoms(ids: [ID]!, rebomOptions: RebomOptions!, org: ID): Bom
    mergeAndStoreBomsCsv(ids: [ID]!, rebomOptions: RebomOptions!, org: ID): String
    triggerEnrichment(id: ID!, org: ID!, force: Boolean): EnrichmentTriggerResult
    setBearIntegration(org: ID!, uri: String!, apiKey: String!, skipPatterns: [String]): BearIntegration
    updateBearSkipPatterns(org: ID!, skipPatterns: [String]): BearIntegration
    deleteBearIntegration(org: ID!): Boolean!
    """
    Verify a detached signature against a payload using one of the
    supported wire formats (SSH | GPG). The trust store is the
    aggregated list of enrolled public keys for the org — passed
    inline by rearm-backend so this resolver is stateless w.r.t.
    the ReARM keystore. Never consults the public key embedded in
    the signature blob; the trust store is authoritative.
    """
    verifySignature(input: VerifySignatureInput!): VerifySignatureResult!
    # TEA operations (teaApiVersion 1). Each one that carries a source credential is a mutation, so
    # it never executes over GET. The credential is always a GraphQL variable.
    # Resolves a TEI to its product release(s): the CLI's TEA_RESOLUTION document.
    teaResolve(input: TeaResolveInput!): TeaDocumentResult!
    # One product: TEA_PRODUCT.
    teaProduct(input: TeaObjectInput!): TeaDocumentResult!
    # One component: TEA_COMPONENT.
    teaComponent(input: TeaObjectInput!): TeaDocumentResult!
    # One page of the products of an API root, sorted by name: TEA_PRODUCT_LIST, typed. One CLI run
    # and one list request per call; rebom never follows nextPageToken itself and stores nothing.
    teaProducts(input: TeaListInput!): TeaListResult!
    # One page of the components of an API root, sorted by name: TEA_COMPONENT_LIST, typed.
    teaComponents(input: TeaListInput!): TeaListResult!
    # The releases of a product or component, paged: TEA_RELEASE_LIST.
    teaReleases(input: TeaReleasesInput!): TeaDocumentResult!
    # One release with its latest collection and lifecycle: TEA_RELEASE.
    teaRelease(input: TeaReleaseInput!): TeaDocumentResult!
    # Downloads and verifies the documents of one collection version and holds them under a fetchId.
    teaFetchCollection(input: TeaFetchInput!): TeaFetchResult!
    # Stores one held file as an SBOM through the existing add path.
    teaStoreFetchedSbom(input: TeaSbomStoreInput!): TeaSbomStoreResult!
    # Removes a held fetch at once; OK also when it is already gone.
    teaReleaseFetch(fetchId: String!): TeaReleaseFetchResult!
  }

  # The outcome of a TEA operation. An open set: a caller treats a value it does not know as FAILED.
  enum TeaOutcome {
    OK
    PARTIAL
    NOT_CONFIGURED
    CALLER_REFUSED
    NOT_AVAILABLE
    INVALID_REQUEST
    BUSY
    FETCH_NOT_HELD
    NOT_FOUND
    URL_REFUSED
    AUTH
    ADDRESS_REFUSED
    LIMIT
    CONNECT_FAILED
    TIMEOUT
    CONTRACT_MISMATCH
    FAILED
  }
  enum TeaCredentialKind { NONE BEARER_TOKEN API_KEY }
  enum TeaParentKind { PRODUCT COMPONENT }
  enum TeaReleaseKind { PRODUCT_RELEASE COMPONENT_RELEASE }
  # The identifier types of TEA 1.0.0, for the exact lookup of a list.
  enum TeaIdentifierType { CPE TEI PURL COMPLIANCE_DOCUMENT }
  # By name; the server breaks ties by uuid.
  enum TeaSortOrder { ASC DESC }
  # Whether rows of the server's answer are missing from the page: NONE; MAX_ROWS (the answer held
  # more rows than rebom keeps); OTHER (a cut this rebom does not know; rows are missing all the same).
  enum TeaListCut { NONE MAX_ROWS OTHER }
  # NONE: no page follows. TOKEN: nextPageToken is the token of the next page. TOKEN_UNUSABLE: a
  # page follows, but the server's token is not one rebom accepts back, so none is returned.
  enum TeaListNext { NONE TOKEN TOKEN_UNUSABLE }
  # SBOM: TEA artifact type BOM; VEX: VULNERABILITIES; OTHER: every other type, unknown ones included.
  enum TeaDocumentClass { SBOM VEX OTHER }
  enum TeaFileStatus { VERIFIED FAILED NOT_ATTEMPTED NOT_SELECTED }
  enum TeaLocalTesting { OFF ON }
  enum TeaSbomStoreOutcome {
    CREATED
    EXISTING
    LINEAGE_EXISTS
    VERSION_CONFLICT
    NOT_PARSEABLE
    NOT_AN_SBOM
    INVALID
    TOO_LARGE
    STORE_FAILED
  }

  # The credential of a TEA source, for one call. Never logged, never in an argument of the CLI.
  input TeaCredentialInput {
    kind: TeaCredentialKind!
    # Required unless kind is NONE: the API root the credential is for.
    authRoot: String
    # BEARER_TOKEN only.
    token: String
    # API_KEY only, with keySecret.
    keyId: String
    keySecret: String
  }
  # Each value may lower a ceiling of this rebom, never raise it.
  input TeaLimitsInput {
    deadlineSeconds: Int
    connectTimeoutSeconds: Int
    maxDocumentBytes: Int
    maxOutputBytes: Int
  }
  input TeaFetchLimitsInput {
    maxArtifactBytes: Int
    maxTotalBytes: Int
    maxFiles: Int
    holdSeconds: Int
  }
  input TeaResolveInput {
    # tei://<domain>/<type>/<id>
    tei: String!
    credential: TeaCredentialInput!
    limits: TeaLimitsInput
    # Refused unless local testing is ON: the plain http port of the well-known resource.
    localPlainHttpPort: Int
    # 1 to 64 of [A-Za-z0-9_-]; only echoed in log lines.
    correlationId: String
  }
  input TeaObjectInput {
    apiRoot: String!
    uuid: ID!
    credential: TeaCredentialInput!
    limits: TeaLimitsInput
    correlationId: String
  }
  input TeaReleasesInput {
    apiRoot: String!
    parentKind: TeaParentKind!
    parentUuid: ID!
    # The nextPageToken of the previous call.
    pageToken: String
    # 1 to 100, default 100.
    pageSize: Int
    # 1 to 1000, at most the page ceiling of this rebom.
    maxPages: Int
    credential: TeaCredentialInput!
    limits: TeaLimitsInput
    correlationId: String
  }
  input TeaListInput {
    apiRoot: String!
    # The exact lookup by identifier: idType and idValue together or not at all.
    idType: TeaIdentifierType
    # 1 to 2048 bytes of printable ASCII.
    idValue: String
    # How many rows to ask the server for, 1 to 100, default 100. Not a bound on the answer: see cut.
    pageSize: Int
    # The nextPageToken of an earlier result of the same operation, root, filter and sort order.
    pageToken: String
    # Absent: the server's default (ascending).
    sortOrder: TeaSortOrder
    credential: TeaCredentialInput!
    limits: TeaLimitsInput
    correlationId: String
  }
  input TeaReleaseInput {
    apiRoot: String!
    releaseKind: TeaReleaseKind!
    releaseUuid: ID!
    credential: TeaCredentialInput!
    limits: TeaLimitsInput
    correlationId: String
  }
  input TeaFetchInput {
    apiRoot: String!
    releaseKind: TeaReleaseKind!
    releaseUuid: ID!
    collectionVersion: Int!
    # Which of SBOMs, VEX and everything else to fetch: 1 to 3 distinct values.
    documentClasses: [TeaDocumentClass!]!
    # Only formats of these media types (type/subtype), at most 16.
    mediaTypes: [String!]
    credential: TeaCredentialInput!
    limits: TeaLimitsInput
    fetchLimits: TeaFetchLimitsInput
    correlationId: String
  }
  input TeaSbomStoreInput {
    fetchId: String!
    # The row number of a held file of the fetch.
    number: Int!
    org: ID!
    tags: Object
    rebomOptions: RebomOptions!
    # The serialNumber of a stored lineage this document may continue; without it a CycloneDX document
    # whose serialNumber is already stored is answered LINEAGE_EXISTS. For SPDX: this document, under a
    # namespace of its own, is the next version of that lineage.
    continueLineage: String
  }

  type TeaError {
    # The CLI's reason, or one of rebom's own; an open set.
    reason: String!
    # The real exit code, when a process ran and exited.
    cliExitCode: Int
    # A fixed sentence per outcome, safe to show to a tenant.
    message: String!
    # The CLI's message, printable ASCII, at most 2048 bytes; for administrators.
    detail: String
    url: String
    httpStatus: Int
    address: String
    addressClass: String
    phase: String
    hint: String
    ignoredProxyVariables: [String!]
  }
  # The limits that ran, after clamping to the ceilings.
  type TeaEffectiveLimits {
    deadlineSeconds: Int!
    connectTimeoutSeconds: Int!
    maxDocumentBytes: Int!
    maxOutputBytes: Int!
    maxPages: Int
    pageSize: Int
    maxArtifactBytes: Int
    maxTotalBytes: Int
    maxFiles: Int
    holdSeconds: Int
  }
  type TeaDocumentResult {
    teaApiVersion: Int!
    outcome: TeaOutcome!
    error: TeaError
    limits: TeaEffectiveLimits
    # The CLI's JSON line, as it wrote it, when outcome is OK.
    document: String
  }
  # Strings of the upstream server, unchanged; idType is an open set.
  type TeaListIdentifier {
    idType: String!
    idValue: String!
  }
  # One product or component; every string is the server's text, unchanged (data, never markup).
  type TeaListRow {
    uuid: ID!
    name: String!
    identifiers: [TeaListIdentifier!]!
  }
  type TeaListPage {
    # In the server's order; an empty page is an empty list.
    rows: [TeaListRow!]!
    next: TeaListNext!
    # Not null exactly when next is TOKEN; at most 4096 bytes of printable ASCII.
    nextPageToken: String
    # How many rows the server's answer held.
    rowsReceived: Int!
    cut: TeaListCut!
  }
  type TeaListResult {
    teaApiVersion: Int!
    outcome: TeaOutcome!
    error: TeaError
    limits: TeaEffectiveLimits
    # Not null exactly when outcome is OK.
    page: TeaListPage
  }
  type TeaFetchedFile {
    number: Int!
    status: TeaFileStatus!
    # Why a file was not kept; an open set.
    reason: String
    documentClass: TeaDocumentClass!
    # VERIFIED rows.
    sizeBytes: Int
    # VERIFIED rows: SHA-256 of the held file, computed by rebom, lower-case hex.
    sha256: String
  }
  type TeaFetchResult {
    teaApiVersion: Int!
    # OK or PARTIAL when a manifest exists.
    outcome: TeaOutcome!
    error: TeaError
    limits: TeaEffectiveLimits
    # The TEA_DOWNLOAD_MANIFEST line, verbatim.
    manifest: String
    # One per manifest row, in manifest order.
    files: [TeaFetchedFile!]
    # 32 lower-case hex; present when at least one file is held.
    fetchId: String
    # UTC instant after which the held files are gone.
    expiresAt: DateTime
  }
  type TeaLineageConflict {
    serialNumber: String!
    storedVersion: String
    documentVersion: String
    existingUuid: ID
  }
  type TeaSbomStoreResult {
    teaApiVersion: Int!
    # OK when the store was attempted; then stored says how it ended.
    outcome: TeaOutcome!
    error: TeaError
    stored: TeaSbomStoreOutcome
    format: BomFormat
    # CREATED and EXISTING: the stored row.
    bom: Bom
    # LINEAGE_EXISTS and VERSION_CONFLICT; INVALID for an SPDX namespace that holds another document.
    conflict: TeaLineageConflict
    # INVALID and STORE_FAILED: bounded text.
    storeMessage: String
  }
  type TeaFileChunk {
    teaApiVersion: Int!
    outcome: TeaOutcome!
    error: TeaError
    dataBase64: String
    offset: Int
    # Null at the end of the file.
    nextOffset: Int
    fileSizeBytes: Int
  }
  type TeaReleaseFetchResult {
    teaApiVersion: Int!
    # OK also when the fetch was already gone.
    outcome: TeaOutcome!
    error: TeaError
  }
  type TeaStatus {
    teaApiVersion: Int!
    # OK, NOT_CONFIGURED, CALLER_REFUSED or NOT_AVAILABLE.
    outcome: TeaOutcome!
    error: TeaError
    localTesting: TeaLocalTesting
    ceilings: TeaEffectiveLimits
  }

  input VerifySignatureInput {
    format: VerifierSignatureFormat!
    """Base64-encoded raw signature bytes (the gpgsig blob or the ssh-keygen -Y signature)."""
    signatureB64: String!
    """Base64-encoded signed payload bytes (commit object body, etc.)."""
    payloadB64: String!
    """Base64-encoded trust store — ssh allowed_signers file for SSH; concatenated ASCII-armoured pubkeys for GPG."""
    trustStoreB64: String!
    """SSH allowed_signers principal expected on the signature; optional."""
    expectedIdentity: String
  }

  type VerifySignatureResult {
    verdict: VerifierVerdict!
    """Fingerprint of the enrolled key that matched, when verdict = VERIFIED."""
    matchedFingerprint: String
    """Free-form diagnostic for the UI / debugging."""
    details: String
  }

  enum VerifierSignatureFormat {
    SSH
    GPG
  }

  enum VerifierVerdict {
    VERIFIED
    INVALID_SIGNATURE
    UNKNOWN_KEY
    ERRORED
  }

  type EnrichmentTriggerResult {
    triggered: Boolean!
    message: String
    bomUuid: ID
  }

  type Bom {
    uuid: ID!
    createdDate: DateTime
    lastUpdatedDate: DateTime
    meta: Object
    bom: Object
    tags: Object
    organization: ID
    public: Boolean
    bomVersion: String
    group: String
    name: String
    version: String
    duplicate: Boolean
    sourceFormat: BomFormat
    sourceSpdxUuid: ID
  }

  type BomMeta {
    uuid: ID
    name: String
    group: String
    bomVersion: String
    version: String
    bomDigest: String
    belongsTo: String
    tldOnly: Boolean
    structure: String
    notes: String
    stripBom: String
    serialNumber: ID
    """
    The identity of the processed document the row currently serves, which is a
    different document from the one the producer uploaded and so carries a
    different serialNumber. The serialNumber above stays the producer's: it is the
    row's identity and what every lookup keys on. Null on rows written before
    processed documents carried their own.
    """
    processedSerialNumber: ID
    createdDate: DateTime
    lastUpdatedDate: DateTime
    ignoreDev: Boolean
    """
    True on a merged BOM whose components of type file were left out (see the
    RebomOptions input); null or false when they were kept.
    """
    excludeFileComponents: Boolean
    """
    True on a merged BOM that kept the components of scope excluded (see the
    RebomOptions input); null or false when they were left out.
    """
    keepExcludedScope: Boolean
    """
    True on a merged BOM that kept personal data (see the RebomOptions input); null or
    false when it was stripped.
    """
    keepPersonalData: Boolean
    """
    True on a merged BOM that kept local paths (see the RebomOptions input); null or
    false when they were stripped.
    """
    keepLocalPaths: Boolean
    """
    The merge rule set a merged BOM was built with (see the RebomOptions input); null on
    merges stored before rebom de-duplicated bom-refs.
    """
    mergeVersion: Int
    """
    The components a merge left out, by the record that counts them (reliza:export:devComponentsExcluded,
    reliza:export:excludedScopeDropped, reliza:export:optionalScopeDropped), each named once and sorted, at most 500 and
    at most 131072 bytes of entries per record; truncated is true when there were more or when an input merge did not
    record its names. Null on a row that is not a merge, or that was merged before rebom kept the names.
    """
    removedComponents: [RemovedComponentList!]
    enrichmentStatus: EnrichmentStatus
    enrichmentTimestamp: String
    enrichmentError: String
    """
    Every processed artifact this BOM has ever pointed at, oldest first, entry 0
    being the upload. The scalars above summarise the last completed run; this
    is the whole history, including runs that failed and moved nothing.
    """
    enrichments: [EnrichmentRun]
  }

  """One record of BomMeta.removedComponents: the components a merge left out under one count property."""
  type RemovedComponentList {
    property: String!
    components: [RemovedComponent!]!
    truncated: Boolean!
  }

  """A component a merge left out, as its input named it (fields cleaned and cut; the purl without credentials)."""
  type RemovedComponent {
    group: String
    name: String
    version: String
    purl: String
  }

  """One enrichment run, or entry 0: the upload that created the row."""
  type EnrichmentRun {
    """The n in <uuid>-e<n>; 0 is the upload itself."""
    sequence: Int
    """Null when the run pushed nothing -- it failed, or it changed nothing."""
    tag: String
    repository: String
    digest: String
    size: Int
    """The identity of the document this run pushed. Null when it pushed nothing."""
    serialNumber: ID
    startedAt: String
    completedAt: String
    """RUNNING, COMPLETED, FAILED, or ABANDONED when a run never reported back."""
    status: String
    error: String
    source: String
    enricherVersion: String
  }

  enum EnrichmentStatus {
    PENDING
    COMPLETED
    FAILED
    SKIPPED
  }

  type BomDiffResult {
    added: [BomDiffComponent]
    removed: [BomDiffComponent]
  }
  type BomDiffComponent {
    purl: String
    version: String
  }

  type BomComponent {
    canonicalPurl: String!
    fullPurl: String!
    type: String
    group: String
    name: String
    version: String
    isRoot: Boolean!
    cpe: String
    licenses: [Object!]!
  }

  type BomDependency {
    sourceCanonicalPurl: String!
    sourceFullPurl: String!
    targetCanonicalPurl: String!
    targetFullPurl: String!
    relationshipType: String!
  }

  type ParsedBom {
    components: [BomComponent]!
    dependencies: [BomDependency]!
  }

  # FDAW-513: parseBomRootById's answer. roots: the root candidate components of the document rebound
  # to the holder's context, as parseBomById returns them, sorted by canonicalPurl; rootCanonicalPurls:
  # their canonical purls in the same order.
  type HolderRoot {
    rebound: Boolean!
    rootCanonicalPurls: [String!]!
    roots: [BomComponent!]!
  }

  type HbomParty {
    bomRef: String
    roles: [String]
    name: String
    address: Object
    url: String
  }

  type HbomIdentityClaim {
    idType: String
    idValue: String
  }

  type HbomIdentifier {
    bomRef: String
    party: String
    identities: [HbomIdentityClaim]
  }

  type HbomComponent {
    bomRef: String
    type: String
    operator: String
    name: String
    version: String
    description: String
    category: String
    subcategory: String
    parties: [HbomParty]
    identifiers: [HbomIdentifier]
    boardLocation: String
    deviceType: String
    quantity: Int
    parentRef: String
    isRoot: Boolean
  }

  type ParsedHbom {
    components: [HbomComponent]!
  }

  # CBOM-3 3.9: what parseCbomById returns. Strings are cut to 1024 UTF-16 units; a string that holds
  # secret material is [redacted]. No field carries a material value.
  enum CbomParseStatus { PARSED UNSUPPORTED_SPEC }
  enum CbomAssetType { ALGORITHM CERTIFICATE PROTOCOL RELATED_MATERIAL UNKNOWN }
  enum CbomScope { APPLICATION TRUST_STORE OS_PACKAGE_KEY TEST UNKNOWN }
  enum CbomUsage { DIRECT LIBRARY SUBPROCESS CONFIG PROTOCOL MATERIAL UNKNOWN }
  enum CbomProducerKind { SCANNER CURATED UPLOADED MIXED }
  enum CbomSecretRule { TYPE_VALUE PEM_PRIVATE_KEY JWK_PRIVATE }
  enum CbomSecretScanSource { RAW PROCESSED }

  type ParsedCbom {
    parserVersion: Int!
    status: CbomParseStatus!
    bomVersion: Int!
    specVersion: String
    cryptoAssetCount: Int!
    otherComponentCount: Int!
    assetTotal: Int!
    assetsTruncated: Boolean!
    unresolvedRefCount: Int!
    producerKind: CbomProducerKind!
    producers: [CbomProducer!]!
    assets: [CbomAsset!]!
    secretMaterial: CbomSecretMaterial!
  }
  type CbomProducer { name: String, version: String }
  type CbomSecretMaterial { source: CbomSecretScanSource!, total: Int!, truncated: Boolean!, paths: [CbomSecretPath!]! }
  type CbomSecretPath { pointer: String!, rule: CbomSecretRule! }
  type CbomOccurrence { location: String!, line: Int, usage: CbomUsage!, scope: CbomScope! }
  type CbomToolVerdict { name: String!, value: String }
  type CbomCipherSuite { name: String, algorithms: [String!]! }
  type CbomAlgorithm { canonicalName: String!, family: String, primitive: String, parameterSetIdentifier: String,
    curve: String, mode: String, padding: String, cryptoFunctions: [String!]!,
    classicalSecurityLevel: Int, nistQuantumSecurityLevel: Int }
  type CbomCertificate { subjectName: String, issuerName: String, notValidBefore: String, notValidAfter: String,
    signatureAlgorithm: String, subjectPublicKey: String, format: String, selfSigned: Boolean! }
  type CbomProtocol { type: String, version: String, cipherSuites: [CbomCipherSuite!]!, relatedAssets: [String!]! }
  type CbomMaterial { type: String, size: Int, state: String, format: String, expirationDate: String,
    algorithm: String, securedByMechanism: String, securedByAlgorithm: String }
  type CbomAsset {
    identityKey: String!
    assetType: CbomAssetType!
    rawName: String
    displayName: String
    oid: String
    bomRefs: [String!]!
    componentCount: Int!
    scope: CbomScope!
    usages: [CbomUsage!]!
    occurrences: [CbomOccurrence!]!
    occurrenceTotal: Int!
    occurrencesTruncated: Boolean!
    usedBy: [String!]!
    usedByTotal: Int!
    toolVerdicts: [CbomToolVerdict!]!
    algorithm: CbomAlgorithm
    certificate: CbomCertificate
    protocol: CbomProtocol
    material: CbomMaterial
  }

  type Weakness {
    cweId: String
    ruleId: String!
    location: String
    fingerprint: String
    severity: VulnerabilitySeverity
  }

  type Vulnerability {
    purl: String!
    vulnId: String!
    severity: VulnerabilitySeverity!
  }

  type HealthStatus {
    status: String!
    database: Boolean!
    oci: Boolean!
    version: String!
  }

  enum VulnerabilitySeverity {
    CRITICAL
    HIGH
    MEDIUM
    LOW
    UNKNOWN
  }
  input BomContentInput {
    format: BomFormat!
    bom: Object!
    org: ID
  }

  type EnrichedBomProbeResult {
    status: EnrichmentStatus!
    enrichedBom: String
  }

  input BomInput {
    meta: String
    bom: Object
    format: BomFormat
    tags: Object
    org: ID
    rebomOptions: RebomOptions
    existingSerialNumber: ID  # For SPDX updates: existing serialNumber to maintain continuity
  }

  enum RootComponentMergeMode {
    PRESERVE_UNDER_NEW_ROOT
    FLATTEN_UNDER_NEW_ROOT
}

input RebomOptions {
    name: String
    group: String
    version: String
    # The attachment's reference: the commit of a source code entry, the digest of a deliverable.
    # With belongsTo DELIVERABLE an upload's root without hashes gets the digest as one when it
    # reads as a SHA-1, SHA-256 or SHA-512 value; with belongsTo SCE a root without pedigree
    # commits gets the commit as pedigree.commits[].uid, never as a hash (a commit id addresses a
    # commit object, not the root's bytes); any other belongsTo fills nothing from it.
    hash: String
    belongsTo: String
    # The supplier ReARM names for the root of this upload: the deliverable's publisher or the
    # organization for its own software; absent for third-party software. Filled into the root
    # where it names no supplier; stored with the row.
    supplierName: String
    tldOnly: Boolean
    structure: String
    notes: String
    stripBom: String
    serialNumber: ID
    bomDigest: String
    # MISNAMED. Not the digest of the uploaded file -- ReARM parses the upload before
    # calling rebom, so rebom never sees those bytes. This is the digest of the document
    # rebom STORED (JSON.stringify of the parsed object). The uploaded file's own digest
    # lives on the ReARM artifact under the AS_UPLOADED scope. Kept under this name
    # because it is persisted on every existing row and sent by ReARM.
    originalFileDigest: String
    originalFileSize: Int       # Size of original file in bytes (for SPDX)
    originalMediaType: String   # Media type of original file (for SPDX)
    purl: String
    rootComponentMergeMode: RootComponentMergeMode
    ignoreDev: Boolean
    # Merge only: leave components of type file out of the merged BOM. Null or false
    # keeps them. The merged document then carries reliza:export:fileComponentsExcluded.
    excludeFileComponents: Boolean
    # Merge only (FDAW-19): a profile keeps what the default merge leaves out. Null or false runs the
    # pass; true skips it and the pass's reliza:export:* record is then absent from the document.
    keepExcludedScope: Boolean
    keepPersonalData: Boolean
    keepLocalPaths: Boolean
    # Merge only: the caller's version of the merge rules, stored verbatim with the merged
    # BOM so the caller can tell merges built before a rule change; rebom does not read it.
    mergeVersion: Int
    # Merge only: the component releases of a product merge that have no SBOM. Each becomes a
    # placeholder component with the property reliza:sbom:missing, a direct dependency of the
    # merged root, and the document states their dependencies unknown (compositions). Not stored.
    missingSbomComponents: [MissingSbomComponentInput!]
    # Merge only: what ReARM holds about the release the merged root describes. Filled into the
    # root where it names no supplier, carries no hashes or carries no license of its own; never
    # replaces a value.
    # Derived by ReARM at generation time, not part of the options it matches stored merges on.
    releaseNode: ReleaseNodeFactsInput
    # Merge only: the entries of ids whose roots describe the merged release itself (its own
    # RELEASE-attached uploads, as ReARM's rows say). Their roots are folded into the merged root;
    # every other input's root is left where the merge put it. Absent or empty: nothing is folded.
    # Not stored.
    releaseRootIds: [ID!]
    # Merge only: the entries of ids that are the uploads attached to the merged release's own
    # source code entry and to the deliverables it ships, as ReARM's rows say. Their roots get the
    # release's declared licence (releaseNode) where the upload wrote none; every other node is left
    # as the merge made it. Absent or empty: nothing is filled. Not stored. (SCORE-63)
    attachedRootIds: [ID!]
    # Merge only (FDAW-510): for an input id whose lineage other releases of the organization hold too,
    # the upload context this release would have sent for it (name, group, version, belongsTo, hash,
    # purl, supplierName). When it differs from the row's stored context the input's root is
    # re-derived for this release from the row's raw copy before any merge pass. Not stored.
    inputContexts: [InputContext]
    bomVersion: String  # Rearm-managed version for SPDX (1, 2, 3...)
  }

  # One entry of RebomOptions.inputContexts: an input id of the merge and the merging release's upload
  # context for it (FDAW-510).
  input InputContext {
    id: ID!
    context: RebomOptions!
  }

  # The release a merged root describes. supplierName: the organization's name. hashes: the digest
  # records of the release's deliverable when it has exactly one deliverable with digests, else
  # none (several deliverables have no single set of bytes). Either may be absent.
  input ReleaseNodeFactsInput {
    supplierName: String
    hashes: [BomHashInput!]
    # The license ReARM declares for the release's software: an SPDX license expression
    # (Apache-2.0, MIT OR GPL-2.0-only, LicenseRef-Acme-Commercial for a proprietary license),
    # as rearm-saas canonicalised it. Written as the root's licenses where the root has none.
    licenseExpression: String
    # Where the text of the license is. Carried only beside a single LicenseRef- expression,
    # in the named CycloneDX form; CycloneDX cannot carry a url beside an expression.
    licenseUrl: String
  }

  # One CycloneDX hashes[] entry. alg: a CycloneDX hash algorithm (SHA-256, SHA-512, ...);
  # content: the hex value. An entry the CycloneDX schema refuses is left out.
  input BomHashInput {
    alg: String!
    content: String!
  }

  # A component release ReARM holds no SBOM for. reason: NO_SBOM_ARTIFACT or COVERAGE_EXCLUDED.
  # purl only when ReARM records one; it is never made up. hashes: the digests of its one
  # deliverable, by the rule of ReleaseNodeFactsInput.hashes.
  input MissingSbomComponentInput {
    releaseUuid: String!
    name: String!
    version: String!
    type: String!
    supplierName: String
    group: String
    purl: String
    hashes: [BomHashInput!]
    # licenseExpression, licenseUrl: as on ReleaseNodeFactsInput, written as the placeholder's licenses.
    licenseExpression: String
    licenseUrl: String
    reason: String!
  }

  input BomSearch {
    serialNumber: ID
    version: String
    componentVersion: String
    componentGroup: String
    componentName: String,
    singleQuery: String,
    page: Int,
    offset: Int
  }

  input BomMerge {
    ids: ID,
    version: String,
    name: String,
    group: String
  }

  enum BomFormat {
    CYCLONEDX
    SPDX
  }

  type BearIntegration {
    uri: String
    configured: Boolean!
    skipPatterns: [String]
  }

  scalar Object
  scalar DateTime
`;

export default typeDefs;