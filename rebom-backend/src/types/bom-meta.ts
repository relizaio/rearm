import { RebomOptions, RootComponentMergeMode, RemovedNames } from '../types';

export interface BomMetaNested {
    identity: {
        serialNumber: string;
        name: string;
        group: string;
        version: string;
        purl?: string;
        bomVersion: number;
    };
    storage: {
        type: 'OCI' | 'DATABASE';
        state: 'RAW' | 'MERGED' | 'CROSS_MERGED';
        modification: 'RAW' | 'REBOM' | 'USER';
        bomDigest?: string;
        stripBom: boolean;
        ociRepositoryName?: string;
    };
    relationship?: {
        belongsTo?: string;
        hash?: string;
    };
    merge?: {
        structure: 'FLAT' | 'HIERARCHICAL';
        rootComponentMergeMode?: RootComponentMergeMode;
        tldOnly: boolean;
        ignoreDev: boolean;
        excludeFileComponents?: boolean;
        keepExcludedScope?: boolean;
        keepPersonalData?: boolean;
        keepLocalPaths?: boolean;
        mergeVersion?: number;
        sourceIds?: string[];
        // Store-side records of a merge row (SCORE-69 ADR-3).
        nestedProductSerials?: string[];
        listedRootKeys?: string[];
        // FDAW-369 3.1: the names of the components the merge left out, by record. Never in the document.
        removedComponents?: Record<string, RemovedNames>;
    };
    spdx?: {
        // MISNAMED, kept for compatibility: the digest of the SPDX document rebom stored
        // (sha256 of JSON.stringify of the parsed content), NOT of the file the publisher
        // uploaded. ReARM parses the upload into a JsonNode before rebom is called, so the
        // original bytes never reach this service. For the uploaded file's digest see the
        // ReARM artifact's AS_UPLOADED scope.
        originalFileDigest?: string;
        originalFileSize?: number;
        originalMediaType?: string;
    };
    deduplication?: {
        isDuplicate: boolean;
        duplicateOf?: string;
        deduplicationTimestamp?: string;
    };
    notes?: string;
}

export function toNestedMeta(opts: RebomOptions): BomMetaNested {
    const nested: BomMetaNested = {
        identity: {
            serialNumber: opts.serialNumber,
            name: opts.name,
            group: opts.group,
            version: opts.version,
            purl: opts.purl,
            bomVersion: parseInt(opts.bomVersion) || 1
        },
        storage: {
            type: 'OCI',  // OCI is the only storage type
            state: opts.bomState?.toUpperCase().replace('-', '_') as any || 'RAW',
            modification: opts.mod?.toUpperCase() as any || 'RAW',
            bomDigest: opts.bomDigest,
            stripBom: opts.stripBom === 'true' || opts.stripBom === true as any
            // Note: ociRepositoryName is stored separately in database, not via RebomOptions
        }
    };

    if (opts.belongsTo || opts.hash) {
        nested.relationship = {
            belongsTo: opts.belongsTo || undefined,
            hash: opts.hash || undefined
        };
    }

    if (opts.structure || opts.tldOnly !== undefined) {
        nested.merge = {
            structure: (opts.structure?.toUpperCase() as any) || 'FLAT',
            rootComponentMergeMode: opts.rootComponentMergeMode,
            tldOnly: opts.tldOnly ?? false,
            ignoreDev: opts.ignoreDev ?? false,
            excludeFileComponents: opts.excludeFileComponents,
            ...(opts.keepExcludedScope !== undefined ? { keepExcludedScope: opts.keepExcludedScope } : {}),
            ...(opts.keepPersonalData !== undefined ? { keepPersonalData: opts.keepPersonalData } : {}),
            ...(opts.keepLocalPaths !== undefined ? { keepLocalPaths: opts.keepLocalPaths } : {}),
            mergeVersion: opts.mergeVersion,
            ...(opts.nestedProductSerials !== undefined ? { nestedProductSerials: opts.nestedProductSerials } : {}),
            ...(opts.listedRootKeys !== undefined ? { listedRootKeys: opts.listedRootKeys } : {}),
            ...(opts.removedComponents !== undefined ? { removedComponents: opts.removedComponents } : {})
            // missingSbomComponents, releaseNode, releaseRootIds and attachedRootIds are generation-time inputs: not stored.
        };
    }

    if (opts.originalFileDigest) {
        nested.spdx = {
            originalFileDigest: opts.originalFileDigest,
            originalFileSize: opts.originalFileSize,
            originalMediaType: opts.originalMediaType
        };
    }

    if (opts.isDuplicate !== undefined) {
        nested.deduplication = {
            isDuplicate: opts.isDuplicate,
            duplicateOf: opts.duplicateOf,
            deduplicationTimestamp: opts.deduplicationTimestamp
        };
    }

    if (opts.notes) {
        nested.notes = opts.notes;
    }

    return nested;
}

export function fromNestedMeta(nested: BomMetaNested): RebomOptions {
    return {
        serialNumber: nested.identity.serialNumber,
        name: nested.identity.name,
        group: nested.identity.group,
        version: nested.identity.version,
        purl: nested.identity.purl,
        bomVersion: String(nested.identity.bomVersion),
        storage: nested.storage.type.toLowerCase(),
        bomState: nested.storage.state.toLowerCase().replace('_', '-'),
        mod: nested.storage.modification.toLowerCase(),
        bomDigest: nested.storage.bomDigest,
        stripBom: String(nested.storage.stripBom),
        belongsTo: nested.relationship?.belongsTo ?? '',
        hash: nested.relationship?.hash,
        structure: nested.merge?.structure ?? 'FLAT',
        rootComponentMergeMode: nested.merge?.rootComponentMergeMode as any,
        tldOnly: nested.merge?.tldOnly ?? false,
        ignoreDev: nested.merge?.ignoreDev,
        excludeFileComponents: nested.merge?.excludeFileComponents,
        ...(nested.merge?.keepExcludedScope !== undefined ? { keepExcludedScope: nested.merge.keepExcludedScope } : {}),
        ...(nested.merge?.keepPersonalData !== undefined ? { keepPersonalData: nested.merge.keepPersonalData } : {}),
        ...(nested.merge?.keepLocalPaths !== undefined ? { keepLocalPaths: nested.merge.keepLocalPaths } : {}),
        mergeVersion: nested.merge?.mergeVersion,
        ...(nested.merge?.nestedProductSerials !== undefined ? { nestedProductSerials: nested.merge.nestedProductSerials } : {}),
        ...(nested.merge?.listedRootKeys !== undefined ? { listedRootKeys: nested.merge.listedRootKeys } : {}),
        ...(nested.merge?.removedComponents !== undefined ? { removedComponents: nested.merge.removedComponents } : {}),
        originalFileDigest: nested.spdx?.originalFileDigest,
        originalFileSize: nested.spdx?.originalFileSize,
        originalMediaType: nested.spdx?.originalMediaType,
        isDuplicate: nested.deduplication?.isDuplicate,
        duplicateOf: nested.deduplication?.duplicateOf,
        deduplicationTimestamp: nested.deduplication?.deduplicationTimestamp,
        notes: nested.notes ?? ''
        // Note: ociRepositoryName is NOT included - it's rebom's internal storage detail
    };
}
