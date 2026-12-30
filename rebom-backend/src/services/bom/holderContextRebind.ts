import { logger } from '../../logger';
import { BomRecord, RebomOptions, ArtifactBelongsTo, normalizeArtifactBelongsTo } from '../../types';
import { fetchFromOci as defaultFetchFromOci, resolveAndFetchRawBom } from '../oci';
import { isProcessableCycloneDxSpec } from '../cyclonedx/cdxSpecDowngrade';
import { isRebomMergeOutput } from './releaseNodeStamp';
import { hashFromReference, stripPurlQualifierCredentials, fillRootFromRecordMeta } from './bomProcessingService';
import { ingestDocumentOf } from './bomAddService';

/**
 * FDAW-510 3.4: one stored upload (organization, serialNumber, raw digest) can be held by several
 * releases of one organization, but its root was rewritten at ingest for the first uploader only. A
 * merge that lists such an input for another release re-derives the input's root for that release
 * from the row's raw copy, exactly as ingest would have written it, before any merge pass.
 */

/** The upload context a row's root was written for, or a merge sends for an input, as one comparable key. */
type ContextFacts = Partial<Pick<RebomOptions, 'name' | 'group' | 'version' | 'belongsTo' | 'hash' | 'purl' | 'supplierName'>>

function orNull(value: unknown): string | null {
    if (value === undefined || value === null) return null;
    const text = String(value);
    return text === '' ? null : text;
}

/**
 * The JSON of [name, group, version, belongsTo, hash, purl, supplierName]: null, undefined and '' read
 * as null; belongsTo read through normalizeArtifactBelongsTo; the purl without URL qualifier
 * credentials; a DELIVERABLE hash as alg:content when hashFromReference parses it (so sha256:<hex>,
 * SHA256:<HEX> and the bare hex are one key, F-1), any other hash as its trimmed text (an SCE commit is
 * compared as stored, as fillRootFromRecordMeta writes it).
 */
export function contextKey(facts: ContextFacts | null | undefined): string {
    const f: ContextFacts = facts || {};
    const { belongsTo, hash } = belongsToAndHashOf(f);
    const purl = orNull(f.purl);
    return JSON.stringify([
        orNull(f.name), orNull(f.group), orNull(f.version), belongsTo, hash,
        purl === null ? null : stripPurlQualifierCredentials(purl), orNull(f.supplierName)
    ]);
}

/** contextKey's reading of belongsTo and hash, shared with spdxFactsKey (FDAW-514 3.3). */
function belongsToAndHashOf(f: ContextFacts): { belongsTo: string | null, hash: string | null } {
    const belongsTo = normalizeArtifactBelongsTo(f.belongsTo) ?? orNull(typeof f.belongsTo === 'string' ? f.belongsTo.trim() : f.belongsTo);
    let hash: string | null = null;
    if (typeof f.hash === 'string') {
        const parsed = belongsTo === ArtifactBelongsTo.DELIVERABLE ? hashFromReference(f.hash) : undefined;
        hash = parsed ? parsed.alg + ':' + parsed.content : orNull(f.hash.trim());
    } else {
        hash = orNull(f.hash);
    }
    return { belongsTo, hash };
}

/**
 * FDAW-514 3.3: the context facts the read-time fill (fillRootFromRecordMeta) writes on an SPDX row's root, as one
 * comparable key: the JSON of [supplierName, belongsTo, hash], each read by contextKey's rules.
 */
export function spdxFactsKey(facts: ContextFacts | null | undefined): string {
    const f: ContextFacts = facts || {};
    const { belongsTo, hash } = belongsToAndHashOf(f);
    return JSON.stringify([orNull(f.supplierName), belongsTo, hash]);
}

/** FDAW-514 3.3: a row whose document was converted from an SPDX upload. */
export function isSpdxRow(row: BomRecord | null | undefined): boolean {
    return !!row && (row.source_format === 'SPDX' || !!row.source_spdx_uuid);
}

type RawFetch = (tag: string, repo?: string, digest?: string) => Promise<any>;

/**
 * The stored document `doc` of merge input row `row`, with its root re-derived for `context`, the upload
 * context the merging release would have sent (FDAW-510 3.4):
 * 1. returned as is, nothing fetched, when there is no context, the row is a merge output, not a
 *    CycloneDX row (source_format, any case) or of a spec the processing stack cannot read, or the context equals the row's
 *    stored one (contextKey); an SPDX row (isSpdxRow) goes to step 1b instead;
 * 1b. (FDAW-514 3.3) an SPDX row: returned as is when spdxFactsKey of the context equals the row meta's; else
 *    fillRootFromRecordMeta of `stored`, the document before the read-time fill, with the context. Nothing is
 *    fetched: the SPDX ingest wrote no context into the stored document. Without `stored` it throws;
 * 2. else the row's raw copy, never the processed substitute (RawBomUnavailableError when it is
 *    missing; a DigestValidationError propagates);
 * 3. re-ingested with a copy of the context (ingestDocumentOf: credential strip, processing, augmentation);
 * 4. a copy of `doc` with only what augmentation writes replaced: metadata.component, metadata.authors,
 *    metadata.supplier, and the ref of the dependency entry of the stored root. Every other member stays
 *    as stored, enrichment included. `doc` is not changed.
 */
export async function rebindToHolderContext(row: BomRecord, doc: any, context: RebomOptions | undefined,
    fetchFromOci: RawFetch = defaultFetchFromOci, stored?: any): Promise<{ bom: any, rebound: boolean }> {
    const unchanged = { bom: doc, rebound: false };
    if (!context || !row) return unchanged;
    if (isRebomMergeOutput(row.meta)) return unchanged;
    if (isSpdxRow(row)) return rebindSpdxRow(row, doc, context, stored);
    // Rows stored before V6 carry the column default 'cyclonedx': the same format, any case.
    if (typeof row.source_format !== 'string' || row.source_format.toUpperCase() !== 'CYCLONEDX') return unchanged;
    if (!isProcessableCycloneDxSpec(doc?.specVersion)) return unchanged;
    if (contextKey(context) === contextKey(row.meta)) return unchanged;

    const raw = await resolveAndFetchRawBom(row, fetchFromOci, { allowSubstitute: false });
    const fresh = (await ingestDocumentOf(raw, { ...context }, 'UPLOAD')).document;

    const storedRootRef = doc.metadata?.component?.['bom-ref'];
    const freshMeta = fresh.metadata || {};
    const metadata: any = { ...(doc.metadata || {}) };
    for (const member of ['component', 'authors', 'supplier']) {
        if (freshMeta[member] !== undefined) metadata[member] = freshMeta[member];
        else delete metadata[member];
    }
    const bom: any = { ...doc, metadata };
    const freshRootRef = freshMeta.component?.['bom-ref'];
    if (Array.isArray(doc.dependencies) && storedRootRef !== undefined && freshRootRef !== undefined) {
        bom.dependencies = doc.dependencies.map((dep: any) =>
            dep && typeof dep === 'object' && dep.ref === storedRootRef ? { ...dep, ref: freshRootRef } : dep);
    }
    logger.info({ serialNumber: row.meta?.serialNumber, rowUuid: row.uuid, belongsTo: normalizeArtifactBelongsTo(context.belongsTo) ?? null },
        'merge input rebound to the merging release context');
    return { bom, rebound: true };
}

/** FDAW-514 3.3, step 1b of rebindToHolderContext. */
function rebindSpdxRow(row: BomRecord, doc: any, context: RebomOptions, stored: any): { bom: any, rebound: boolean } {
    if (spdxFactsKey(context) === spdxFactsKey(row.meta)) return { bom: doc, rebound: false };
    if (stored === undefined || stored === null) throw new Error('rebind of an SPDX row needs the stored document');
    const bom = fillRootFromRecordMeta(stored, context);
    logger.info({ serialNumber: row.meta?.serialNumber, rowUuid: row.uuid, belongsTo: normalizeArtifactBelongsTo(context.belongsTo) ?? null,
        sourceFormat: 'SPDX' }, 'merge input rebound to the merging release context');
    return { bom, rebound: true };
}
