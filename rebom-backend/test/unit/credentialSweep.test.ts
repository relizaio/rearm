import { describe, it, expect, vi, beforeEach } from 'vitest';
import { createHash } from 'crypto';

// FDAW-472 design 3.4 step 1, test 20 (FDAW-498): rebom's sweep of one organization's stored copies.
// A row whose copy or meta S10 changes gets its copy stripped and pushed under <uuid>-c<n>, the pointer,
// digests, serial and meta moved in one write, and as bomDigest the ingest digest of its retained upload
// (F-8: the raw copy for CycloneDX, the retained SPDX file converted for SPDX). A dry run counts and writes
// nothing; a second run changes nothing; a row whose retained upload cannot be read is counted and left; a
// row that moved between read and write is left for the next run. The answer holds no credential.
// Storage and the SPDX conversion are mocked; the markers are s3cret... strings.
const SECRET = 's3cret-fdaw498';
const CRED = `pkg:npm/left-pad@1.3.0?repository_url=https://ci:${SECRET}@registry.example.com/npm`;

const findSpdxBomById = vi.fn(async (..._a: any[]) => null as any);
const convertSpdxToCycloneDx = vi.fn(async (..._a: any[]) => ({ success: false } as any));

vi.mock('../../src/utils', async (importOriginal) => ({
    ...(await importOriginal<any>()),
    runQuery: vi.fn(async () => ({ rows: [] })),
    pool: {}
}));
vi.mock('../../src/logger', () => ({
    logger: { info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn() }
}));
vi.mock('../../src/bomRepository', () => ({
    allBomsBySerialNumber: vi.fn(async () => []),
    bomById: vi.fn(async () => [])
}));
vi.mock('../../src/spdxRepository', () => ({
    findSpdxBomById: (...a: any[]) => findSpdxBomById.apply(null, a as any)
}));
vi.mock('../../src/services/spdx', () => ({
    SpdxService: { convertSpdxToCycloneDx: (...a: any[]) => convertSpdxToCycloneDx.apply(null, a as any) }
}));
vi.mock('../../src/services/oci', async (importOriginal) => ({
    ...(await importOriginal<any>()),
    getMonthlyRepositoryName: () => 'rebom-artifacts-2026-12'
}));

import { stripStoredCredentials, strippedMeta, CredentialSweepDeps } from '../../src/services/bom/credentialSweepService';
import { ingestDocumentOf, spdxIngestDocumentOf } from '../../src/services/bom/bomAddService';
import { stripCredentialsForIngest } from '../../src/services/bom/bomProcessingService';

function upload(serial: string, purl = CRED): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: serial, version: 1,
        metadata: { component: { type: 'application', name: 'app', version: '1.0.0', 'bom-ref': 'app' } },
        components: [{ type: 'library', name: 'left-pad', version: '1.3.0', 'bom-ref': 'lp', purl }]
    };
}

type Store = Map<string, any>;

/** A row as stored: its current copy under its tag, its raw copy under <uuid>-raw. */
function row(uuid: string, serial: string, version: number, extraMeta: any = {}): any {
    return {
        uuid, organization: 'org-1', created_date: new Date('2026-12-01T00:00:00Z'), source_format: 'CYCLONEDX',
        bom: { ociRepositoryName: 'rebom-artifacts-2026-12' },
        // The meta is the stored RebomOptions of the upload, as ingest and reprocess read it.
        meta: { name: 'app', group: 'acme', version: '1.0.0', belongsTo: 'RELEASE',
            serialNumber: serial, bomVersion: String(version), bomDigest: 'old-' + uuid,
            originalFileDigest: 'raw-digest', processedFileDigest: 'copy-digest', rawOciRepositoryName: 'rebom-artifacts-2026-12',
            ...extraMeta }
    };
}

function deps(rows: any[], store: Store, moved = true) {
    const pushes: any[] = [];
    const updates: any[] = [];
    const d: CredentialSweepDeps = {
        listRows: async () => rows,
        fetchFromOci: async (tag: string) => {
            if (!store.has(tag)) throw new Error('not found');
            return JSON.parse(JSON.stringify(store.get(tag)));
        },
        pushToOci: async (tag: string, doc: any) => {
            pushes.push({ tag, doc });
            store.set(tag, doc);
            return { ociRepositoryName: 'rebom-artifacts-2026-12', originalSize: JSON.stringify(doc).length,
                fileSHA256Digest: createHash('sha256').update(JSON.stringify(doc)).digest('hex') };
        },
        updateRow: async (uuid: string, previousTag: string, bom: any, meta: any) => {
            updates.push({ uuid, previousTag, bom, meta });
            if (moved) {
                const r = rows.find(x => x.uuid === uuid);
                r.bom = bom;
                r.meta = meta;
            }
            return moved;
        }
    };
    return { d, pushes, updates };
}

describe('credential sweep of stored copies (FDAW-472 3.4 step 1)', () => {
    const serial = 'urn:uuid:3f0c8a5e-1b2c-4d3e-8f4a-5b6c7d8e9f01';
    let store: Store;
    let rows: any[];

    beforeEach(() => {
        store = new Map();
        rows = [row('b-1', serial, 1), row('b-2', serial, 2)];
        for (const r of rows) {
            store.set(r.uuid, upload(serial));
            store.set(r.uuid + '-raw', upload(serial));
        }
        findSpdxBomById.mockReset();
        convertSpdxToCycloneDx.mockReset();
    });

    it('a dry run counts the rows it would change and writes nothing', async () => {
        const { d, pushes, updates } = deps(rows, store);
        const r = await stripStoredCredentials('org-1', true, d);
        expect(r).toMatchObject({ dryRun: true, examined: 2, changed: 2, rawUnreadable: 0, rows: [] });
        expect(pushes).toEqual([]);
        expect(updates).toEqual([]);
    });

    it('the sweep pushes the stripped copy under <uuid>-c1 and moves pointer, digests and meta in one write', async () => {
        const { d, pushes, updates } = deps(rows, store);
        const expected = (await ingestDocumentOf(upload(serial), { ...rows[1].meta }, 'UPLOAD')).bomDigest;
        const r = await stripStoredCredentials('org-1', false, d);
        expect(r.changed).toBe(2);
        expect(pushes.map(p => p.tag)).toEqual(['b-1-c1', 'b-2-c1']);
        expect(JSON.stringify(pushes)).not.toContain(SECRET);
        const u = updates.find(x => x.uuid === 'b-2');
        expect(u.previousTag).toBe('b-2');
        expect(u.meta).toMatchObject({ processedTag: 'b-2-c1', credentialStripSequence: 1, bomDigest: expected,
            processedFileDigest: expect.any(String), processedSerialNumber: pushes[1].doc.serialNumber });
        expect(pushes[1].doc.serialNumber).not.toBe(serial);
        expect(r.rows.map(x => [x.bomUuid, x.newest, x.oldBomDigest, x.supersededTag])).toEqual([
            ['b-1', false, 'old-b-1', 'b-1'], ['b-2', true, 'old-b-2', 'b-2']]);
        expect(JSON.stringify(r)).not.toContain(SECRET);
        // The raw copy is never written.
        expect(store.get('b-2-raw').components[0].purl).toBe(CRED);
    });

    it('a second run changes nothing', async () => {
        const { d } = deps(rows, store);
        await stripStoredCredentials('org-1', false, d);
        const again = deps(rows, store);
        const r = await stripStoredCredentials('org-1', false, again.d);
        expect(r.changed).toBe(0);
        expect(again.pushes).toEqual([]);
        expect(again.updates).toEqual([]);
    });

    it('a row without its retained upload is counted as rawUnreadable and left', async () => {
        rows[0].meta.rawBomMissing = true;
        store.delete('b-2-raw');
        const { d, pushes, updates } = deps(rows, store);
        const r = await stripStoredCredentials('org-1', false, d);
        expect(r).toMatchObject({ changed: 0, rawUnreadable: 2, rawUnreadableUuids: ['b-1', 'b-2'] });
        expect(pushes).toEqual([]);
        expect(updates).toEqual([]);
    });

    it('a clean row is not counted and a meta-only credential is', async () => {
        const clean = row('b-3', 'urn:uuid:00000000-0000-4000-8000-000000000003', 1);
        const metaOnly = row('b-4', 'urn:uuid:00000000-0000-4000-8000-000000000004', 1, { purl: CRED });
        for (const r of [clean, metaOnly]) {
            store.set(r.uuid, upload(r.meta.serialNumber, 'pkg:npm/left-pad@1.3.0'));
            store.set(r.uuid + '-raw', upload(r.meta.serialNumber, 'pkg:npm/left-pad@1.3.0'));
        }
        const { d, updates } = deps([clean, metaOnly], store);
        const r = await stripStoredCredentials('org-1', false, d);
        expect(r).toMatchObject({ examined: 2, changed: 1 });
        expect(updates.map(u => u.uuid)).toEqual(['b-4']);
        expect(updates[0].meta.purl).not.toContain(SECRET);
    });

    it('a row that moved between read and write is left for the next run', async () => {
        const { d, pushes } = deps(rows, store, false);
        const r = await stripStoredCredentials('org-1', false, d);
        expect(pushes.length).toBe(2);
        expect(r).toMatchObject({ changed: 0, rows: [] });
    });

    it('an SPDX row takes the ingest digest of its retained SPDX file converted', async () => {
        const spdx = row('s-1', 'urn:uuid:00000000-0000-4000-8000-000000000005', 1);
        spdx.source_format = 'SPDX';
        spdx.source_spdx_uuid = 'spdx-1';
        store.set('s-1', upload(spdx.meta.serialNumber));
        store.set('spdx-digest', { spdxVersion: 'SPDX-2.3' });
        const converted = upload('urn:uuid:00000000-0000-4000-8000-000000000006');
        findSpdxBomById.mockResolvedValue({ uuid: 'spdx-1', file_sha256: 'f',
            oci_response: { ociResponse: { digest: 'spdx-digest' }, ociRepositoryName: 'rebom-artifacts-2026-12' } });
        convertSpdxToCycloneDx.mockResolvedValue({ success: true, convertedBom: converted });
        const { d, updates } = deps([spdx], store);
        const r = await stripStoredCredentials('org-1', false, d);
        expect(r.changed).toBe(1);
        expect(updates[0].meta.bomDigest).toBe(spdxIngestDocumentOf(upload('urn:uuid:00000000-0000-4000-8000-000000000006')).bomDigest);
    });

    it('a login only in a place FDAW-508 strips at upload is found and removed, with strip-made twins folded', async () => {
        // FDAW-508 (RO-18): the sweep strips through stripCredentialsForIngest, so a stored copy is cleaned as a new
        // upload is: the SBOM's own external references, metadata supplier and manufacturer URLs and a component's
        // pedigree commit URL, none of which the purl and URL-field passes of RO-17 read.
        const login = `https://ci:${SECRET}@git.example.com`;
        const twin = 'pkg:npm/right-pad@1.0.0?repository_url=https://registry.example.com/npm';
        const twinCred = `pkg:npm/right-pad@1.0.0?repository_url=https://ci:${SECRET}@registry.example.com/npm`;
        const copy: any = {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: 'urn:uuid:00000000-0000-4000-8000-000000000007', version: 1,
            externalReferences: [{ type: 'vcs', url: `${login}/acme/app` }],
            metadata: {
                component: { type: 'application', name: 'app', version: '1.0.0', 'bom-ref': 'app' },
                supplier: { name: 'acme', url: [`${login}/supplier`] },
                manufacturer: { name: 'acme', url: [`${login}/manufacturer`] }
            },
            components: [
                { type: 'library', name: 'left-pad', version: '1.3.0', 'bom-ref': 'lp', purl: 'pkg:npm/left-pad@1.3.0',
                    pedigree: { commits: [{ uid: 'abc', url: `${login}/left-pad/commit/abc` }] } },
                { type: 'library', name: 'right-pad', version: '1.0.0', 'bom-ref': twin, purl: twin },
                { type: 'library', name: 'right-pad', version: '1.0.0', 'bom-ref': twinCred, purl: twinCred }
            ]
        };
        const r1 = row('b-5', copy.serialNumber, 1);
        store.set('b-5', copy);
        store.set('b-5-raw', upload(copy.serialNumber, 'pkg:npm/left-pad@1.3.0'));
        const { d, pushes } = deps([r1], store);
        const dry = await stripStoredCredentials('org-1', true, deps([r1], store).d);
        expect(dry.changed).toBe(1);
        const r = await stripStoredCredentials('org-1', false, d);
        expect(r.changed).toBe(1);
        const pushed = pushes[0].doc;
        expect(JSON.stringify(pushed)).not.toContain(SECRET);
        const expected = stripCredentialsForIngest(JSON.parse(JSON.stringify(copy))).bom;
        expect({ ...pushed, serialNumber: expected.serialNumber }).toEqual(expected);
        expect(pushed.externalReferences[0].url).toBe('https://git.example.com/acme/app');
        expect(pushed.metadata.supplier.url).toEqual(['https://git.example.com/supplier']);
        expect(pushed.components[0].pedigree.commits[0].url).toBe('https://git.example.com/left-pad/commit/abc');
        expect(pushed.components.filter((c: any) => c.name === 'right-pad').length).toBe(1);
        const again = deps([r1], store);
        expect((await stripStoredCredentials('org-1', false, again.d)).changed).toBe(0);
    });

    it('strippedMeta strips purl, listedRootKeys and removedComponents and keeps the instance when clean', () => {
        const clean = { purl: 'pkg:npm/a@1', listedRootKeys: ['pkg:npm/a@1'], removedComponents: {} };
        expect(strippedMeta(clean)).toBe(clean);
        const m = strippedMeta({ purl: CRED, listedRootKeys: [CRED, 'x'], removedComponents: { excluded: { components: [{ purl: CRED }] } } });
        expect(JSON.stringify(m)).not.toContain(SECRET);
        expect(m.listedRootKeys[1]).toBe('x');
    });
});
