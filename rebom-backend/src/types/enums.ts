export enum StorageType {
    OCI = 'OCI'
}

export enum BomState {
    RAW = 'RAW',
    PROCESSED = 'PROCESSED',
    MERGED = 'MERGED',
    CONVERTED = 'CONVERTED'
}

export enum BomModification {
    RAW = 'RAW',
    TLD = 'TLD',
    DEV_FILTERED = 'DEV_FILTERED',
    MERGED = 'MERGED'
}

export enum BomStructure {
    FLAT = 'FLAT',
    HIERARCHICAL = 'HIERARCHICAL'
}

/** What an upload is attached to in ReARM: rearm-saas ArtifactBelongsTo, sent as its enum name. */
export enum ArtifactBelongsTo {
    DELIVERABLE = 'DELIVERABLE',
    RELEASE = 'RELEASE',
    SCE = 'SCE',
    AGENT_SESSION = 'AGENT_SESSION'
}

export function normalizeBomState(value: string): BomState {
    const upper = value.toUpperCase().replace('-', '_');
    return BomState[upper as keyof typeof BomState] ?? BomState.RAW;
}

export function normalizeBomModification(value: string): BomModification {
    const upper = value.toUpperCase();
    return BomModification[upper as keyof typeof BomModification] ?? BomModification.RAW;
}

/** The attachment a stored `belongsTo` names, in any case; undefined when absent or unknown. */
export function normalizeArtifactBelongsTo(value: unknown): ArtifactBelongsTo | undefined {
    if (typeof value !== 'string') return undefined;
    const upper = value.trim().toUpperCase();
    return ArtifactBelongsTo[upper as keyof typeof ArtifactBelongsTo];
}

export function normalizeBomStructure(value: string): BomStructure {
    const upper = value.toUpperCase();
    return BomStructure[upper as keyof typeof BomStructure] ?? BomStructure.FLAT;
}

/** CBOM-3 3.9: whether parseCbomById read the document (UNSUPPORTED_SPEC: a spec the parser does not read, never "parsed, none"). */
export enum CbomParseStatus {
    PARSED = 'PARSED',
    UNSUPPORTED_SPEC = 'UNSUPPORTED_SPEC'
}

/** CBOM-3 3.4: cryptoProperties.assetType of a cryptographic-asset; UNKNOWN for anything else or absent. */
export enum CbomAssetType {
    ALGORITHM = 'ALGORITHM',
    CERTIFICATE = 'CERTIFICATE',
    PROTOCOL = 'PROTOCOL',
    RELATED_MATERIAL = 'RELATED_MATERIAL',
    UNKNOWN = 'UNKNOWN'
}

/** CBOM-3 3.5: where an occurrence sits, from its location. */
export enum CbomScope {
    APPLICATION = 'APPLICATION',
    TRUST_STORE = 'TRUST_STORE',
    OS_PACKAGE_KEY = 'OS_PACKAGE_KEY',
    TEST = 'TEST',
    UNKNOWN = 'UNKNOWN'
}

/** CBOM-3 3.5: the component property reliza:cbom:usage; UNKNOWN when absent or not one of these. */
export enum CbomUsage {
    DIRECT = 'DIRECT',
    LIBRARY = 'LIBRARY',
    SUBPROCESS = 'SUBPROCESS',
    CONFIG = 'CONFIG',
    PROTOCOL = 'PROTOCOL',
    MATERIAL = 'MATERIAL',
    UNKNOWN = 'UNKNOWN'
}

/** CBOM-3 3.6: who made the document, as the document declares it (never proof). */
export enum CbomProducerKind {
    SCANNER = 'SCANNER',
    CURATED = 'CURATED',
    UPLOADED = 'UPLOADED',
    MIXED = 'MIXED'
}

/** CBOM-3 3.7: the rule of the one definition of secret material a string meets. */
export enum CbomSecretRule {
    TYPE_VALUE = 'TYPE_VALUE',
    PEM_PRIVATE_KEY = 'PEM_PRIVATE_KEY',
    JWK_PRIVATE = 'JWK_PRIVATE'
}

/** CBOM-3 3.7: which stored copy the secret report is about. */
export enum CbomSecretScanSource {
    RAW = 'RAW',
    PROCESSED = 'PROCESSED'
}
