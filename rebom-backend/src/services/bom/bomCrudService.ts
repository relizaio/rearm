import * as BomRepository from '../../bomRepository';
import { BomDto, BomMetaDto, BomRecord, BomSearch, SearchObject, RebomOptions } from '../../types';
import { BomNotFoundError, BomDataIntegrityError } from '../../types/errors';
import { BomMapper } from './bomMapper';
import { logger } from '../../logger';
import { fetchFromOci, extractRepositoryNameFromBom, extractRepositoryNameFromSpdxOciResponse, resolveAndFetchRawBom, fetchProcessedBomWithRetry } from '../oci';
import { parseBom, ParsedBom, ParsedBomComponent, parseHbom, ParsedHbom } from './bomComponentExtractor';
import { repairDoubleEncodedRoot, fillRootFromRecordMeta, removedComponentListsOf } from './bomProcessingService';
import { rebindToHolderContext, isSpdxRow } from './holderContextRebind';
import { parseCbom, ParsedCbomDocument } from '../cbom/cbomParser';
import { findSecretMaterial, isCycloneDxDocument, SecretPath } from '../cbom/secretMaterial';
import { CbomSecretScanSource } from '../../types/enums';

/** FDAW-513 3.2: a stored upload's root for one holder's upload context. */
export interface HolderRoot {
    rebound: boolean;
    rootCanonicalPurls: string[];
    roots: ParsedBomComponent[];
}

export async function findAllBoms(): Promise<BomDto[]> {
    const bomRecords = await BomRepository.findAllBoms();
    return BomMapper.toDtoArray(bomRecords);
}

export async function findBomObjectById(id: string, org: string): Promise<Object> {
    return (await findBomObjectWithMetaById(id, org)).bom;
}

/**
 * findBomObjectById with the row's meta beside the document (SCORE-69 ADR-2): the merge reads a
 * row's kind (mod, rootComponentMergeMode), its recorded serial and its merge records from the meta
 * rebom stored, never from the document. `bom` is exactly what findBomObjectById returns. `row` is the
 * row itself, for the merge's holder-context rebind (FDAW-510 3.4); other callers ignore it. `stored` is the
 * document before the read-time fill (fillRootFromRecordMeta), for the SPDX step of the rebind (FDAW-514 3.3);
 * only the merge and findBomForHolder read it.
 */
export async function findBomObjectWithMetaById(id: string, org: string): Promise<{ bom: any, meta: RebomOptions, row: BomRecord, stored: any }> {
    logger.debug({ id, org }, "findBomObjectById called");
    
    // Try to find by UUID first
    let bomResults = await BomRepository.bomById(id);
    
    // If not found by UUID, try by serialNumber (for artifacts that store serialNumber as internalBom.id)
    if (!bomResults || bomResults.length === 0) {
        logger.debug({ id, org }, "BOM not found by UUID, trying serialNumber lookup");
        bomResults = await BomRepository.bomBySerialNumber(id, org);
    }
    
    if (!bomResults || bomResults.length === 0) {
        logger.warn({ id, org }, "No BOM found by UUID or serialNumber");
        throw new BomNotFoundError(
            `BOM not found: ${id}`,
            id,
            { searchType: 'uuid_or_serialNumber', org }
        );
    }
    
    // Validate that only one BOM was found (data integrity check)
    if (bomResults.length > 1) {
        logger.error({ id, org, count: bomResults.length }, "Multiple BOMs found for single ID - data integrity issue");
        throw new BomDataIntegrityError(
            `Multiple BOMs found for single identifier`,
            id,
            bomResults.length,
            { org, searchType: 'uuid_or_serialNumber' }
        );
    }
    
    const bomRecord = bomResults[0];
    
    // Extract repository name from bom field (OASResponse)
    const storedRepositoryName = extractRepositoryNameFromBom(bomRecord);
    
    // Fetch the actual BOM content from OCI storage using the BOM's UUID.
    // Digest-validated with a one-shot retry against a fresh row read, so a
    // concurrent enrichment push (bytes overwritten before the row's digest
    // update lands) does not surface as a spurious validation failure.
    const bomContent = await fetchProcessedBomWithRetry(bomRecord);
    // Uploads stored before the purl fix carry a double-encoded root; every reader of this
    // path (exports, merges, Dependency-Track) gets it single-encoded.
    const repaired = repairDoubleEncodedRoot(bomContent);
    // Rows stored before SCORE-30 carry no supplier or hash on their root: filled from the
    // attachment facts stored with the row, as an upload today is (ADR-4). A no-op on a row
    // that has them.
    return { bom: fillRootFromRecordMeta(repaired, bomRecord.meta), meta: bomRecord.meta, row: bomRecord, stored: repaired };
}

/**
 * Return parsed SBOM components + dependencies for a BOM identified by its UUID
 * or serialNumber. The BOM is fetched from OCI (same path as `findBomObjectById`)
 * and run through the combined parser. Returns an object with both arrays
 * (possibly empty); throws BomNotFoundError if the identifier does not resolve.
 */
export async function parseBomById(id: string, org: string): Promise<ParsedBom> {
    const bom: any = await findBomObjectById(id, org);
    return parseBom(bom);
}

/**
 * The root a stored upload has for one holder's upload context (FDAW-513 3.2), as rearm-saas stores it
 * per (release, canonical artifact). `rebound` false (and nothing else) when FDAW-510's rebind leaves the
 * stored document as it is: an equal context, a merge row, an SPDX row or a spec the processing stack cannot
 * read; nothing is fetched and nothing is parsed then. Otherwise the root candidates of the rebound
 * document: parsed components flagged `isRoot` that no parsed dependency targets from another source (the
 * rule rearm-saas reads root candidates from rows by, so both read the same candidates), with a non-blank
 * canonical purl, one per canonical purl (first seen), sorted by canonical purl, exactly as parseBomById
 * returns them; `rootCanonicalPurls` are their canonical purls in the same order.
 * RawBomUnavailableError (raw copy missing) propagates.
 * FDAW-514 3.3: an SPDX row answers rebound false before the rebind. The SPDX refill writes only supplier,
 * hashes and commits on the root, never a purl or the root's name, version or group, so the root
 * candidates are the stored ones and an own-root row written for them would repeat the canonical's.
 */
export async function parseBomRootById(id: string, org: string, context: RebomOptions): Promise<HolderRoot> {
    const { bom, row } = await findBomObjectWithMetaById(id, org);
    if (isSpdxRow(row)) return { rebound: false, rootCanonicalPurls: [], roots: [] };
    const r = await rebindToHolderContext(row, bom, context);
    if (!r.rebound) return { rebound: false, rootCanonicalPurls: [], roots: [] };
    const roots = rootCandidatesOf(parseBom(r.bom));
    return { rebound: true, rootCanonicalPurls: roots.map(c => c.canonicalPurl), roots };
}

/** The root candidates of a parsed document (FDAW-513 3.2 step 3). */
export function rootCandidatesOf(parsed: ParsedBom): ParsedBomComponent[] {
    const targetedFromOther = new Set<string>();
    for (const d of parsed.dependencies) {
        if (d && d.targetCanonicalPurl && d.sourceCanonicalPurl !== d.targetCanonicalPurl) {
            targetedFromOther.add(d.targetCanonicalPurl);
        }
    }
    const byPurl = new Map<string, ParsedBomComponent>();
    for (const c of parsed.components) {
        if (!c || !c.isRoot) continue;
        if (typeof c.canonicalPurl !== 'string' || c.canonicalPurl.trim() === '') continue;
        if (targetedFromOther.has(c.canonicalPurl)) continue;
        if (!byPurl.has(c.canonicalPurl)) byPurl.set(c.canonicalPurl, c);
    }
    return [...byPurl.keys()].sort().map(k => byPurl.get(k)!);
}

/**
 * Return parsed HBOM (hardware BOM) components for a BOM identified by its UUID
 * or serialNumber — the `type: device` / `type: firmware` nodes that the SBOM
 * parser drops (no purl). Same fetch path as parseBomById.
 */
export async function parseHbomById(id: string, org: string): Promise<ParsedHbom> {
    const bom: any = await findBomObjectById(id, org);
    return parseHbom(bom);
}

/** At most this many pointers in a secret report (CBOM-3 3.7). */
export const MAX_SECRET_PATHS = 200;

/** CBOM-3 3.7: where secret material sits in a stored BOM version: pointers and rules only, never a value. */
export interface CbomSecretMaterial {
    source: CbomSecretScanSource;
    total: number;
    truncated: boolean;
    paths: SecretPath[];
}

export interface ParsedCbom extends ParsedCbomDocument {
    secretMaterial: CbomSecretMaterial;
}

function secretReportOf(doc: any, source: CbomSecretScanSource): CbomSecretMaterial {
    const all = findSecretMaterial(doc);
    return { source, total: all.length, truncated: all.length > MAX_SECRET_PATHS, paths: all.slice(0, MAX_SECRET_PATHS) };
}

/**
 * CBOM-3 3.7: the secret report of a stored version. The raw copy first (the upload as rebom keeps it),
 * fetched without a substitute; the processed copy when the row is SPDX-sourced, the raw copy is missing
 * or not CycloneDX, or its fetch fails (logged at warn with the row uuid only).
 */
export async function secretScanOf(row: BomRecord, processed: any): Promise<CbomSecretMaterial> {
    if (!row.source_spdx_uuid) {
        try {
            const raw = await resolveAndFetchRawBom(row, fetchFromOci, { allowSubstitute: false });
            if (isCycloneDxDocument(raw)) return secretReportOf(raw, CbomSecretScanSource.RAW);
        } catch {
            logger.warn({ bomUuid: row.uuid }, 'CBOM secret scan: raw copy unavailable; scanning the processed copy');
        }
    }
    return secretReportOf(processed, CbomSecretScanSource.PROCESSED);
}

/**
 * CBOM-3 3.1: the crypto assets of version `version` of lineage `id` (serial number, with or without
 * urn:uuid:) in `org`, read from that version's processed copy, with the secret report of 3.7.
 * BomNotFoundError when there is no such row. Logs ids and counts only.
 */
export async function parseCbomById(id: string, org: string, version: number): Promise<ParsedCbom> {
    const row = await findBomRowBySerialNumberAndVersion(id, version, org);
    const document = await fetchProcessedBomWithRetry(row);
    const parsed = parseCbom(document, version);
    const secretMaterial = await secretScanOf(row, document);
    logger.info({
        bomUuid: row.uuid,
        version,
        status: parsed.status,
        cryptoAssetCount: parsed.cryptoAssetCount,
        otherComponentCount: parsed.otherComponentCount,
        assetTotal: parsed.assetTotal,
        secretPathCount: secretMaterial.total
    }, 'Parsed CBOM');
    return { ...parsed, secretMaterial };
}

export async function findBomMetasBySerialNumber(serialNumber: string, org: string): Promise<BomMetaDto[]> {
    const bomsBySerialNumber = await BomRepository.bomBySerialNumber(serialNumber, org);
    return bomsBySerialNumber.map(record => ({ ...BomMapper.toMetaDto(record), removedComponents: removedComponentListsOf(record.meta) }));
}

/**
 * FDAW-514 3.2: the per-artifact processed download of holder `context`: the stored document of lineage `id`
 * (the latest one when `version` is null, as findBomObjectById serves it; else that version's processed copy,
 * as bomBySerialNumberAndVersion serves it) with its root rebound to the context by rebindToHolderContext.
 * An equal context, or one the rebind leaves alone, returns the stored document and fetches no raw copy.
 * RawBomUnavailableError (raw copy missing) propagates. Org scoping is that of the two reads.
 */
export async function findBomForHolder(id: string, org: string, version: number | null | undefined, context: RebomOptions): Promise<any> {
    let bom: any;
    let row: BomRecord;
    let stored: any;
    if (version === null || version === undefined) {
        ({ bom, row, stored } = await findBomObjectWithMetaById(id, org));
    } else {
        row = await findBomRowBySerialNumberAndVersion(id, version, org);
        bom = await fetchProcessedBomWithRetry(row);
        stored = bom;
    }
    return (await rebindToHolderContext(row, bom, context, undefined, stored)).bom;
}

/** The row of version `version` of lineage `serialNumber` in `org` (BomNotFoundError when there is none). */
export async function findBomRowBySerialNumberAndVersion(serialNumber: string, version: number, org: string): Promise<BomRecord> {
    const allBoms = await BomRepository.allBomsBySerialNumber(serialNumber, org);
    
    logger.debug({ 
        serialNumber, 
        version, 
        org, 
        totalBoms: allBoms.length,
        bomVersions: allBoms.map(b => ({ uuid: b.uuid, bomVersion: b.meta?.bomVersion }))
    }, "Finding BOM by serial number and version");
    
    const versionedBom = allBoms.filter((b: BomRecord) => {
        const bomVersionNum = typeof b.meta.bomVersion === 'string' 
            ? parseInt(b.meta.bomVersion) 
            : b.meta.bomVersion;
        return bomVersionNum === version;
    });
    
    if (!versionedBom || versionedBom.length === 0) {
        // Backward compatibility: If requesting version 1 and only one BOM exists without proper versioning,
        // assume it's the first/only version
        throw new BomNotFoundError(
            `No BOM found with serial number ${serialNumber} and version ${version}`,
            serialNumber,
            { searchType: 'serialNumber_and_version', org, version, availableVersions: allBoms.map(b => b.meta?.bomVersion) }
        );
    }
    
    const bomRecord = versionedBom[0];
    
    logger.debug({ uuid: bomRecord.uuid, version, serialNumber }, "Found BOM record");
    return bomRecord;
}

export async function findBomBySerialNumberAndVersion(serialNumber: string, version: number, org: string, raw?: boolean): Promise<Object> {
    const bomRecord = await findBomRowBySerialNumberAndVersion(serialNumber, version, org);
    
    // Extract repository name from bom field (OASResponse)
    const storedRepositoryName = extractRepositoryNameFromBom(bomRecord);
    
    // Fetch the actual BOM content from OCI storage
    if (raw) {
        // Raw BOM requested - check if this is SPDX-sourced or native CycloneDX
        if (bomRecord.source_spdx_uuid) {
            // SPDX-sourced - fetch original SPDX
            const SpdxRepository = require('../../spdxRepository');
            const spdxBom = await SpdxRepository.findSpdxBomById(bomRecord.source_spdx_uuid, org);
            if (spdxBom?.oci_response) {
                const fetchId = spdxBom.oci_response.ociResponse?.digest || spdxBom.uuid;
                // Use SPDX BOM's repository name from oci_response, not the CycloneDX BOM's
                const spdxRepositoryName = extractRepositoryNameFromSpdxOciResponse(spdxBom.oci_response);
                logger.debug({ fetchId, version, serialNumber, spdxRepositoryName }, "Fetching raw SPDX BOM by version");
                // Use file_sha256 field as authoritative source for SPDX digest validation
                const spdxDigest = spdxBom.file_sha256;
                return await fetchFromOci(fetchId, spdxRepositoryName, spdxDigest);
            }
        }
        // Native CycloneDX - resolve raw BOM repository (digest-verified)
        logger.debug({ bomUuid: bomRecord.uuid, version, serialNumber }, "Fetching raw CycloneDX BOM by version");
        return await resolveAndFetchRawBom(bomRecord);
    } else {
        // Augmented/processed BOM requested - digest-validated, race-tolerant
        logger.debug({ uuid: bomRecord.uuid, version, serialNumber }, "Fetching augmented BOM by version");
        return await fetchProcessedBomWithRetry(bomRecord);
    }
}

export async function findBomsByIds(ids: string[]): Promise<BomDto[]> {
    const bomRecords = await BomRepository.bomsByIds(ids);
    return BomMapper.toDtoArray(bomRecords);
}

export async function findBomByOrgAndDigest(digest: string, org: string): Promise<BomDto[]> {
    const bomRecords = await BomRepository.bomByOrgAndDigest(digest, org);
    return BomMapper.toDtoArray(bomRecords);
}

export async function findRawBomObjectById(id: string, org: string, format?: string): Promise<Object> {
    const { fetchFromOci } = require('../oci/ociService');
    const SpdxRepository = require('../../spdxRepository');
    
    logger.debug({ id, org, format }, "findRawBomObjectById called");
    
    const bomResults = await BomRepository.bomBySerialNumber(id, org);
    
    // Validate that only one BOM was found (data integrity check)
    if (bomResults && bomResults.length > 1) {
        logger.error({ id, org, count: bomResults.length }, "Multiple BOMs found for single serial number - data integrity issue");
        throw new BomDataIntegrityError(
            `Multiple BOMs found for single serial number`,
            id,
            bomResults.length,
            { org, searchType: 'serialNumber', context: 'raw_bom_lookup' }
        );
    }
    
    const bomById = bomResults[0];
    
    const bomMeta = bomById?.meta as any;
    
    logger.debug({ 
        found: !!bomById, 
        bomUuid: bomById?.uuid,
        sourceFormat: bomById?.source_format,
        sourceSpdxUuid: bomById?.source_spdx_uuid,
        rawBomUuid: bomMeta?.rawBomUuid
    }, "BOM record lookup result");
    
    if (!bomById) {
        throw new BomNotFoundError(
            `BOM not found with id: ${id}`,
            id,
            { searchType: 'serialNumber', org, context: 'raw_bom_lookup' }
        );
    }

    // Extract repository name from bom field (OASResponse)
    const storedRepositoryName = extractRepositoryNameFromBom(bomById);

    if (format === 'CYCLONEDX') {
        // Check if this is an SPDX-sourced BOM
        if (bomById.source_spdx_uuid) {
            // For SPDX-sourced BOMs, return the converted CycloneDX (not raw SPDX)
            // We don't store a raw CycloneDX for SPDX sources
            logger.debug({ 
                bomUuid: bomById.uuid, 
                sourceSpdxUuid: bomById.source_spdx_uuid 
            }, "Fetching converted CycloneDX from SPDX source");
            // Converted BOMs are processed versions - digest-validated, race-tolerant
            return await fetchProcessedBomWithRetry(bomById);
        }
        
        // Native CycloneDX - fetch raw BOM with automatic fallback for legacy BOMs
        logger.debug({ bomUuid: bomById.uuid }, "Fetching raw CycloneDX BOM");
        return await resolveAndFetchRawBom(bomById);
    } 
    else if (format === 'SPDX') {
        if (bomById.source_format === 'SPDX' && bomById.source_spdx_uuid) {
            const spdxBom = await SpdxRepository.findSpdxBomById(bomById.source_spdx_uuid, org);
            if (spdxBom?.oci_response) {
                // Use SPDX BOM's repository name from oci_response
                const spdxRepositoryName = extractRepositoryNameFromSpdxOciResponse(spdxBom.oci_response);
                // Use file_sha256 field as authoritative source for SPDX digest validation
                const spdxDigest = spdxBom.file_sha256;
                return await fetchFromOci(spdxBom.oci_response.ociResponse?.digest || spdxBom.uuid, spdxRepositoryName, spdxDigest);
            }
        }
        throw new BomNotFoundError(
            `No SPDX source found for BOM: ${id}`,
            id,
            { format: 'SPDX', org, searchType: 'spdx_source' }
        );
    } 
    else {
        // No format specified - check if this is an SPDX-sourced BOM first
        if (bomById.source_spdx_uuid) {
            logger.debug({ sourceSpdxUuid: bomById.source_spdx_uuid, sourceFormat: bomById.source_format }, 
                "BOM has SPDX source - fetching original SPDX");
            const spdxBom = await SpdxRepository.findSpdxBomById(bomById.source_spdx_uuid, org);
            logger.debug({ 
                spdxBomFound: !!spdxBom,
                spdxBomUuid: spdxBom?.uuid,
                hasOciResponse: !!spdxBom?.oci_response,
                ociDigest: spdxBom?.oci_response?.ociResponse?.digest
            }, "SPDX BOM record lookup result");
            
            if (spdxBom?.oci_response) {
                const fetchId = spdxBom.oci_response.ociResponse?.digest || spdxBom.uuid;
                // Use SPDX BOM's repository name from oci_response
                const spdxRepositoryName = extractRepositoryNameFromSpdxOciResponse(spdxBom.oci_response);
                logger.debug({ fetchId, spdxRepositoryName }, "Fetching SPDX content from OCI");
                // Use file_sha256 field as authoritative source for SPDX digest validation
                const spdxDigest = spdxBom.file_sha256;
                return await fetchFromOci(fetchId, spdxRepositoryName, spdxDigest);
            }
        }
        
        // Not SPDX-sourced - resolve raw CycloneDX BOM repository (digest-verified)
        if (bomById.source_format === 'CYCLONEDX' || !bomById.source_spdx_uuid) {
            logger.debug({ bomUuid: bomById.uuid, sourceFormat: bomById.source_format },
                "Fetching raw CycloneDX BOM (no format specified)");
            return await resolveAndFetchRawBom(bomById);
        }
        
        // Fallback to primary UUID (processed/augmented BOM) - digest-validated, race-tolerant
        logger.debug({ uuid: bomById.uuid }, "Falling back to primary BOM UUID");
        return await fetchProcessedBomWithRetry(bomById);
    }
}
