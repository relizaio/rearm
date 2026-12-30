import { describe, it, expect, vi, beforeEach } from 'vitest';

// No live PG: the raw resolver's stamps go to a stub.
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, runQuery: vi.fn(async () => ({ rows: [] })) };
});

import { rebindToHolderContext, contextKey } from '../../src/services/bom/holderContextRebind';
import { ingestDocumentOf } from '../../src/services/bom/bomAddService';
import { resolveAndFetchRawBom } from '../../src/services/oci/rawBomResolver';
import { REBOM_MERGE_MOD } from '../../src/services/bom/releaseNodeStamp';
import { OciNotFoundError, RawBomUnavailableError } from '../../src/types/errors';
import { logger } from '../../src/logger';

/**
 * FDAW-510 3.4 (tests 1 to 5): a stored upload held by a second release context gets its root
 * re-derived for that context from the row's raw copy; an equal context, a merge row, an SPDX row
 * and an unprocessable spec are returned untouched with nothing fetched.
 */

const SERIAL = 'urn:uuid:5100c0de-0000-4000-8000-000000000510';
const UUID = '5100c0de-aaaa-4bbb-8ccc-000000000510';
const HEX = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';
const ROOT_HASH = 'ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb';
const COMMIT = 'abcdef0123456789abcdef0123456789abcdef01';

function rawUpload(rootPurl = 'pkg:npm/gen-root@9.0.0'): any {
    const libs = ['a', 'b', 'c', 'd', 'e'].map(n => ({ type: 'library', name: 'lib-' + n, version: '1.0.0', purl: `pkg:npm/lib-${n}@1.0.0`, 'bom-ref': `pkg:npm/lib-${n}@1.0.0` }));
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { component: { type: 'application', name: 'gen-root', version: '9.0.0', purl: rootPurl, 'bom-ref': rootPurl, hashes: [{ alg: 'SHA-256', content: ROOT_HASH }] } },
        components: libs,
        dependencies: [{ ref: rootPurl, dependsOn: libs.map(l => l['bom-ref']) }, ...libs.map(l => ({ ref: l['bom-ref'], dependsOn: [] }))]
    };
}

const CTX_A = { name: 'key-test', group: 'Demo Org', version: '0.0.1', belongsTo: 'RELEASE', supplierName: 'Demo Org' };
const CTX_B = { name: 'other', group: 'Demo Org', version: '1.0.0', belongsTo: 'RELEASE', supplierName: 'Demo Org' };

/** The stored, enriched copy of the upload under context A, as the merge reads it, and its row. */
async function storedA(raw = rawUpload(), ctx: any = CTX_A, rowExtra: any = {}): Promise<{ doc: any, row: any }> {
    const doc = structuredClone((await ingestDocumentOf(structuredClone(raw), { ...ctx } as any, 'UPLOAD')).document);
    doc.components[1].licenses = [{ license: { id: 'MIT' } }]; // what enrichment added
    const row = {
        uuid: UUID, created_date: new Date('2026-12-01T10:00:00Z'), source_format: 'CYCLONEDX',
        meta: { serialNumber: SERIAL, mod: 'raw', rawOciRepositoryName: 'repo-a', originalFileDigest: 'raw-digest', ...ctx, ...(rowExtra.meta || {}) },
        bom: { ociRepositoryName: 'repo-a' },
        ...(rowExtra.row || {})
    };
    return { doc, row };
}

function rawFetch(raw: any) {
    return vi.fn(async (tag: string) => {
        if (tag === UUID + '-raw') return structuredClone(raw);
        throw new OciNotFoundError('not found', tag);
    });
}

beforeEach(() => vi.restoreAllMocks());

describe('rebindToHolderContext: an equal context is not touched (test 1)', () => {
    it('returns the same object and fetches nothing for the stored context up to null, empty and undefined', async () => {
        const { doc, row } = await storedA(rawUpload(), { ...CTX_A, hash: null, purl: '' });
        const fetch = rawFetch(rawUpload());

        const out = await rebindToHolderContext(row, doc, { ...CTX_A, belongsTo: 'release', hash: '', purl: undefined } as any, fetch);

        expect(out.rebound).toBe(false);
        expect(out.bom).toBe(doc);
        expect(fetch).not.toHaveBeenCalled();
    });

    it('reads a credential in a purl URL qualifier as absent', async () => {
        const { doc, row } = await storedA(rawUpload(), { ...CTX_A, purl: 'pkg:generic/Demo%20Org/key-test@0.0.1?repository_url=https://host.example/repo' });
        const fetch = rawFetch(rawUpload());

        const out = await rebindToHolderContext(row, doc, { ...CTX_A, purl: 'pkg:generic/Demo%20Org/key-test@0.0.1?repository_url=https://user:pass@host.example/repo' } as any, fetch);

        expect(out.bom).toBe(doc);
        expect(fetch).not.toHaveBeenCalled();
    });

    it('reads a deliverable digest stored as the bare hex and sent as sha256:<HEX> as one digest, both ways (F-1)', async () => {
        const deliverable = { ...CTX_A, belongsTo: 'DELIVERABLE' };
        for (const [stored, sent] of [[HEX, 'sha256:' + HEX.toUpperCase()], ['sha256:' + HEX.toUpperCase(), HEX]]) {
            const { doc, row } = await storedA(rawUpload(), { ...deliverable, hash: stored });
            const fetch = rawFetch(rawUpload());

            const out = await rebindToHolderContext(row, doc, { ...deliverable, hash: sent } as any, fetch);

            expect(out.bom).toBe(doc);
            expect(fetch).not.toHaveBeenCalled();
        }
    });

    it('contextKey: one key for the digest forms, trimmed text for a value that is no digest, commits as stored', () => {
        const del = (hash: string) => contextKey({ ...CTX_A, belongsTo: 'DELIVERABLE', hash });
        expect(del(HEX)).toBe(del('sha256:' + HEX));
        expect(del('SHA256:' + HEX.toUpperCase())).toBe(del(HEX));
        expect(del(' v1.2 ')).toBe(del('v1.2'));
        expect(del('v1.3')).not.toBe(del('v1.2'));
        const sce = (hash: string) => contextKey({ ...CTX_A, belongsTo: 'SCE', hash });
        expect(sce(COMMIT.toUpperCase())).not.toBe(sce(COMMIT));
        expect(contextKey({ ...CTX_A, supplierName: '' })).toBe(contextKey({ ...CTX_A, supplierName: undefined }));
        expect(contextKey(CTX_A)).not.toBe(contextKey(CTX_B));
    });
});

describe('rebindToHolderContext: another context gets its own root (test 2)', () => {
    it('writes the root ingest writes for the context, renames the root entry and keeps every component as stored', async () => {
        const raw = rawUpload();
        const { doc, row } = await storedA(raw);
        const before = structuredClone(doc);
        const fetch = rawFetch(raw);
        const info = vi.spyOn(logger, 'info');

        const out = await rebindToHolderContext(row, doc, { ...CTX_B } as any, fetch);

        const expected = (await ingestDocumentOf(structuredClone(raw), { ...CTX_B } as any, 'UPLOAD')).document;
        expect(out.rebound).toBe(true);
        expect(out.bom.metadata.component).toStrictEqual(expected.metadata.component);
        expect(out.bom.metadata.authors).toStrictEqual(expected.metadata.authors);
        expect(out.bom.metadata.supplier).toStrictEqual(expected.metadata.supplier);
        expect(out.bom.metadata.component.name).toBe('other');
        expect(out.bom.metadata.component.version).toBe('1.0.0');
        expect(out.bom.metadata.component.hashes).toStrictEqual([{ alg: 'SHA-256', content: ROOT_HASH }]);
        const rootRef = out.bom.metadata.component['bom-ref'];
        expect(out.bom.dependencies[0].ref).toBe(rootRef);
        expect(out.bom.dependencies[0].dependsOn).toStrictEqual(before.dependencies[0].dependsOn);
        expect(out.bom.dependencies.slice(1)).toStrictEqual(before.dependencies.slice(1));
        expect(out.bom.components).toStrictEqual(before.components);
        expect(out.bom.components[1].licenses).toStrictEqual([{ license: { id: 'MIT' } }]);
        expect(out.bom.metadata.timestamp).toBe(before.metadata.timestamp);
        expect(out.bom.serialNumber).toBe(before.serialNumber);
        expect(doc).toStrictEqual(before);
        expect(JSON.stringify(out.bom)).not.toContain('key-test');
        expect(fetch).toHaveBeenCalledTimes(1);
        const lines = info.mock.calls.filter(c => c[1] === 'merge input rebound to the merging release context');
        expect(lines).toStrictEqual([[{ serialNumber: SERIAL, rowUuid: UUID, belongsTo: 'RELEASE' }, 'merge input rebound to the merging release context']]);
    });
});

describe('rebindToHolderContext: no raw copy, no substitute (test 3)', () => {
    it('throws RawBomUnavailableError for a row marked raw-missing, fetching nothing', async () => {
        const { doc, row } = await storedA(rawUpload(), CTX_A, { meta: { rawBomMissing: true } });
        const fetch = rawFetch(rawUpload());

        await expect(rebindToHolderContext(row, doc, { ...CTX_B } as any, fetch)).rejects.toBeInstanceOf(RawBomUnavailableError);
        expect(fetch).not.toHaveBeenCalled();
    });

    it('throws RawBomUnavailableError when no candidate holds the raw copy, and never reads the processed copy', async () => {
        const { doc, row } = await storedA();
        const fetch = vi.fn(async (tag: string) => { throw new OciNotFoundError('not found', tag); });

        const err = await rebindToHolderContext(row, doc, { ...CTX_B } as any, fetch).catch(e => e);

        expect(err).toBeInstanceOf(RawBomUnavailableError);
        expect(err.serialNumber).toBe(SERIAL);
        expect(fetch.mock.calls.every(c => c[0] === UUID + '-raw')).toBe(true);
    });

    it('resolveAndFetchRawBom without the option still serves the processed substitute', async () => {
        const { doc, row } = await storedA();
        const fetch = vi.fn(async (tag: string) => {
            if (tag === UUID) return doc;
            throw new OciNotFoundError('not found', tag);
        });

        await expect(resolveAndFetchRawBom(row, fetch)).resolves.toBe(doc);
        await expect(resolveAndFetchRawBom({ ...row, meta: { ...row.meta, rawBomMissing: true } }, fetch)).resolves.toBe(doc);
    });
});

describe('rebindToHolderContext: rows it never touches (test 4)', () => {
    it('leaves a merge row, an SPDX row and a CycloneDX 2.0 document alone though the context differs', async () => {
        const { doc, row } = await storedA();
        const fetch = rawFetch(rawUpload());
        const cases: [any, any][] = [
            [{ ...row, meta: { ...row.meta, mod: REBOM_MERGE_MOD } }, doc],
            // FDAW-514: an SPDX row whose supplier, belongsTo and hash equal the context's (CTX_A and CTX_B differ in name and version only)
            [{ ...row, source_format: 'SPDX' }, doc],
            [row, { ...doc, specVersion: '2.0' }]
        ];
        for (const [r, d] of cases) {
            const out = await rebindToHolderContext(r, d, { ...CTX_B } as any, fetch);
            expect(out.bom).toBe(d);
            expect(out.rebound).toBe(false);
        }
        expect(await rebindToHolderContext(row, doc, undefined, fetch)).toStrictEqual({ bom: doc, rebound: false });
        expect(fetch).not.toHaveBeenCalled();
    });
});

describe('rebindToHolderContext: the raw copy keeps a URL credential, the rebound root does not (test 5)', () => {
    it('strips user:pass@ from the rebound root purl and bom-ref', async () => {
        const raw = rawUpload('pkg:npm/gen-root@9.0.0?repository_url=https://user:pass@host.example/repo');
        const { doc, row } = await storedA(raw);
        const fetch = rawFetch(raw);

        const out = await rebindToHolderContext(row, doc, { ...CTX_B } as any, fetch);

        expect(out.rebound).toBe(true);
        expect(out.bom.metadata.component.purl).not.toContain('user:pass@');
        expect(out.bom.metadata.component['bom-ref']).not.toContain('user:pass@');
        expect(decodeURIComponent(out.bom.metadata.component.purl)).not.toContain('user:pass@');
        expect(JSON.stringify(out.bom)).not.toContain('user:pass');
    });
});
