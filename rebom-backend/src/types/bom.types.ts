export type BomRecord = {
    uuid: string,
    created_date: Date,
    last_updated_date: Date,
    meta: RebomOptions,
    bom: any,
    tags: Object,
    organization: string,
    public: boolean,
    duplicate: boolean,
    source_format?: string,
    source_spdx_uuid?: string
}

export type BomDto = {
    uuid: string,
    createdDate: Date,
    lastUpdatedDate: Date,
    meta: RebomOptions,
    bom: Object,
    tags: Object,
    organization: string,
    public: boolean,
    bomVersion: string,
    group: string,
    name: string,
    version: string
}

/**
 * FDAW-369 3.1: one component a merge left out, as rebom stores it in the merge row's meta: each a
 * non-empty string field of the node, well-formed (a lone surrogate or U+0000 became U+FFFD), group,
 * name and version at most 256 UTF-16 code units, the purl credential-free and at most 1024 (else absent).
 */
export type RemovedComponent = { group?: string, name?: string, version?: string, purl?: string }

/** FDAW-369 3.1: the components one record counts, distinct and sorted; truncated when more were left out than listed. */
export type RemovedNames = { components: RemovedComponent[], truncated: boolean }

/** FDAW-369 3.1: BomMeta.removedComponents, one entry per record, in the order of the three properties. */
export type RemovedComponentList = { property: string, components: RemovedComponent[], truncated: boolean }

export type BomMetaDto = {
    uuid: string,
    name: string,
    group: string,
    bomVersion: string,
    version: string,
    bomDigest: string | undefined,
    belongsTo: string,
    tldOnly: boolean,
    structure: string,
    notes: string,
    stripBom: string,
    serialNumber: string,
    processedSerialNumber?: string,
    createdDate: Date,
    lastUpdatedDate: Date,
    ignoreDev?: boolean,
    excludeFileComponents?: boolean,
    keepExcludedScope?: boolean,
    keepPersonalData?: boolean,
    keepLocalPaths?: boolean,
    mergeVersion?: number,
    enrichmentStatus?: EnrichmentStatus,
    enrichmentTimestamp?: string,
    enrichmentError?: string,
    enrichments?: EnrichmentRun[],
    removedComponents?: RemovedComponentList[] | null
}

export type BomInput = {
    bomInput: { 
        format: BomFormat,
        bom: any,
        tags?: Object,
        rebomOptions: RebomOptions,
        org: string,
        existingSerialNumber?: string,
    }
}

/** Why ReARM holds no SBOM for a component release of a product merge (SCORE-15 ADR-2). */
export enum MissingSbomReason {
    // the release has no SBOM artifact
    NO_SBOM_ARTIFACT = 'NO_SBOM_ARTIFACT',
    // every SBOM artifact it has was left out by the export's coverage filter
    COVERAGE_EXCLUDED = 'COVERAGE_EXCLUDED'
}

/** One CycloneDX `hashes[]` entry: `alg` a CycloneDX hash algorithm name, `content` its hex value. */
export type BomHash = {
    alg: string,
    content: string
}

/**
 * What ReARM holds about the release a merged root describes (SCORE-30 ADR-7): its supplier, the
 * organization's name, and the digests of its one deliverable. Either may be absent; ReARM sends
 * nothing it does not hold.
 */
export type ReleaseNodeFacts = {
    supplierName?: string | null,
    hashes?: BomHash[] | null,
    /** The SPDX license expression ReARM declares for the release (SCORE-40 ADR-1), as sent. */
    licenseExpression?: string | null,
    /** Where the text of a single LicenseRef- license is; written only beside one (SCORE-40 ADR-2). */
    licenseUrl?: string | null
}

/**
 * A component release of a product merge that has no SBOM (SCORE-15 ADR-2), as ReARM describes
 * it. purl is absent when ReARM records none; hashes are the digests of its one deliverable
 * (SCORE-30 ADR-3), absent otherwise.
 */
export type MissingSbomComponent = {
    releaseUuid: string,
    name: string,
    version: string,
    type: string,
    supplierName?: string | null,
    group?: string | null,
    purl?: string | null,
    hashes?: BomHash[] | null,
    /** The SPDX license expression ReARM declares for the release (SCORE-40 ADR-1), as sent. */
    licenseExpression?: string | null,
    /** Where the text of a single LicenseRef- license is; written only beside one (SCORE-40 ADR-2). */
    licenseUrl?: string | null,
    reason: MissingSbomReason
}

export enum RootComponentMergeMode {
    PRESERVE_UNDER_NEW_ROOT = 'PRESERVE_UNDER_NEW_ROOT',
    FLATTEN_UNDER_NEW_ROOT = 'FLATTEN_UNDER_NEW_ROOT'
}

export enum EnrichmentStatus {
    PENDING = 'PENDING',
    COMPLETED = 'COMPLETED',
    FAILED = 'FAILED',
    SKIPPED = 'SKIPPED'  // When BEAR env vars are not set
}

/** One enrichment run, or entry 0: the upload that created the row. */
export type EnrichmentRun = {
    sequence: number,            // the n in '<uuid>-e<n>'; 0 is the upload
    tag?: string,                // null when the run pushed nothing
    repository?: string,
    digest?: string,
    size?: number,
    serialNumber?: string,       // identity of the document this run pushed
    startedAt?: string,
    completedAt?: string,
    // ABANDONED: started and never reported back; aged out by a later run.
    status: 'RUNNING' | 'COMPLETED' | 'FAILED' | 'ABANDONED',
    error?: string | null,
    source?: 'scheduler' | 'on-upload' | 'manual',
    enricherVersion?: string
}

export type RebomOptions = {
    serialNumber: string,
    name: string,
    group: string,
    version: string,
    belongsTo: string,
    hash?: string,
    // The supplier ReARM names for the upload's root (SCORE-30 ADR-12): the deliverable's
    // publisher or the organization; absent for third-party software and on older rows.
    supplierName?: string,
    notes: string,
    tldOnly: boolean,
    structure: string,
    bomState: string,
    mod: string,
    storage: string,
    bomDigest?: string,
    // MISNAMED: the digest of the document rebom stored, not of the uploaded file. ReARM
    // parses the upload before calling rebom, so the publisher's bytes never arrive here;
    // their digest is on the ReARM artifact under the AS_UPLOADED scope. Name retained
    // because it is persisted and part of the input contract.
    originalFileDigest?: string,
    originalFileSize?: number,
    originalMediaType?: string,
    processedFileDigest?: string,  // SHA256 of augmented/processed BOM file
    processedFileSize?: number,
    // serialNumber INSIDE the processed document the row currently points at.
    // Not the row's identity -- that is `serialNumber` above and it stays the
    // producer's. The processed copy is a different document (augmented at
    // ingest, rewritten by every enrichment run) and carries its own, so a
    // BOM-Link to the producer's identity still means one thing. Absent on
    // rows written before that was true, and on uploads stored without
    // augmentation; readers must not assume the two differ.
    processedSerialNumber?: string,
    // FDAW-472 3.2.2: how many credential userinfos the ingest strip removed from the stored copy
    // (stripCredentialsForIngest). A count only, never a value; absent on rows stored before it.
    credentialsRemovedAtIngest?: number,
    // Repository holding the '-raw' copy. The processed BOM's repository
    // (bom.ociRepositoryName) moves to the CURRENT month on enrichment
    // re-push, but the raw copy stays where it was uploaded -- one pointer
    // cannot describe both. Stamped at upload; resolved-and-stamped on
    // demand for legacy rows (see rawBomResolver).
    rawOciRepositoryName?: string,
    // True when no '-raw' copy exists anywhere (pre-2026-01 uploads, or
    // removed by retention). Raw requests then serve the processed BOM as
    // an explicit substitute instead of re-probing repositories every time.
    rawBomMissing?: boolean,
    stripBom: string,
    bomVersion: string,
    purl?: string,
    rootComponentMergeMode?: RootComponentMergeMode,
    ignoreDev?: boolean,
    // Merge only: components of type file were left out of the merged BOM (SCORE-11).
    // Part of the merge options, so of the cache key ReARM matches stored merges on.
    excludeFileComponents?: boolean,
    // Merge only (FDAW-19): a profile keeps what the default merge leaves out. Only true skips the
    // pass; its reliza:export:* record is then absent. Stored on the row when sent. No switch
    // reaches the credential strip (S10).
    keepExcludedScope?: boolean,
    keepPersonalData?: boolean,
    keepLocalPaths?: boolean,
    // Merge only: the caller's merge rule version (SCORE-13), stored verbatim, part of the
    // merge options ReARM matches stored merges on. rebom does not interpret it.
    mergeVersion?: number,
    // Merge only: the component releases of a product merge ReARM holds no SBOM for (SCORE-15).
    // Each becomes a placeholder component with unknown dependencies. Not stored with the row.
    missingSbomComponents?: MissingSbomComponent[],
    // Merge only: what ReARM holds about the release the merged root describes (SCORE-30), filled
    // into the root where it has no supplier or hashes of its own. Derived by ReARM from the
    // release at generation time, like missingSbomComponents: not part of the options ReARM
    // matches stored merges on.
    releaseNode?: ReleaseNodeFacts | null,
    // Merge only: the entries of the merge's ids whose roots describe the merged release itself (its
    // own RELEASE-attached uploads, as ReARM's rows say, SCORE-57 ADR-11); their roots are folded
    // into the merged root and no other. Absent or empty: nothing is folded. Derived by ReARM at
    // generation time: not part of the options ReARM matches stored merges on, not stored.
    releaseRootIds?: string[] | null,
    // Merge only: the entries of ids that are the uploads attached to the merged release's own
    // source code entry and to the deliverables it ships, as ReARM's rows say (SCORE-63 ADR-5).
    // Their roots get the release's declared licence (releaseNode) where the upload wrote none; every
    // other node is left as the merge made it. In a product merge they are also listed inputs for
    // the re-key (ADR-9). Absent or empty: nothing is filled. Derived by ReARM at generation time:
    // not part of the options ReARM matches stored merges on, not stored.
    attachedRootIds?: string[] | null,
    // Merge only (FDAW-510 3.3): for an input id whose lineage other releases of the organization hold
    // too, the upload context this release would have sent (name, group, version, belongsTo, hash,
    // purl, supplierName); the input's root is re-derived for it from the row's raw copy when it
    // differs from the row's stored context (holderContextRebind). Derived by ReARM at generation
    // time: not part of the options ReARM matches stored merges on, never stored (addCycloneDxBom
    // deletes it for every origin).
    inputContexts?: InputContext[] | null,
    // Store-side, merge rows only (SCORE-69 ADR-3): written by rebom at the merge from the inputs it
    // was handed, never from a request (the GraphQL input does not declare them, and the store deletes
    // both for every origin but MERGE). nestedProductSerials: the recorded serials (meta.serialNumber)
    // of the unlisted inputs that were product rows; listedRootKeys: the root purls and bom-refs of the
    // listed inputs. Read by a product merge above to reserve a nested product's keys (ADR-4, ADR-5).
    nestedProductSerials?: string[],
    listedRootKeys?: string[],
    // Store-side, merge rows only (FDAW-369 3.1), under the same rule as the two above: the names of the
    // components the merge left out, by the record that counts them (DEV_COMPONENTS_EXCLUDED_PROPERTY,
    // EXCLUDED_SCOPE_DROPPED_PROPERTY, OPTIONAL_SCOPE_DROPPED_PROPERTY). Never written into the document.
    removedComponents?: Record<string, RemovedNames>,
    // Deduplication metadata
    isDuplicate?: boolean,
    duplicateOf?: string,  // UUID of the original BOM if this is a duplicate
    deduplicationTimestamp?: string,  // ISO timestamp when deduplication was detected
    // Which artifact holds the processed BOM. Enrichment never overwrites in
    // place: each run pushes '<uuid>-e<n>' and moves this pointer, so a reader
    // holding an older row still finds the bytes its digest describes. Absent
    // on rows written before that change, which resolve to the bare uuid.
    processedTag?: string,
    // Enrichment metadata
    enrichmentStatus?: EnrichmentStatus,
    enrichmentTimestamp?: string,  // ISO timestamp when enrichment completed/failed
    enrichmentError?: string,  // Error message if enrichment failed
    // Append-only history of every processed artifact this row has pointed at,
    // entry 0 being the upload itself. The scalars above are the summary of the
    // last COMPLETED entry; a FAILED run appends an entry and moves nothing.
    // Retention reads it to know which superseded tags are safe to remove.
    enrichments?: EnrichmentRun[]
}

/** One entry of the merge-only RebomOptions.inputContexts (FDAW-510 3.3): an input id of the merge and the upload context of the merging release for it. */
export type InputContext = {
    id: string,
    context: RebomOptions
}

export type BomSearch = {
    bomSearch: {
        serialNumber: string,
        version: string,
        componentVersion: string,
        componentGroup: string,
        componentName: string,
        singleQuery: string,
        page: number,
        offset: number
    }
}

export type BomFormat = 'CYCLONEDX' | 'SPDX';

export const HIERARCHICHAL = 'hierarchical'
