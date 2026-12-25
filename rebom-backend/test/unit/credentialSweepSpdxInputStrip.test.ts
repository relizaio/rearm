import { describe, it, expect, vi, beforeEach } from 'vitest';
import { createHash } from 'crypto';
import { readFileSync, writeFileSync } from 'fs';
import { join } from 'path';

// FDAW-499 a (FDAW-499 ARCHITECTURE round 4, 3.1; test 5): the FDAW-498 sweep's ingestDigestOf converts the retained
// SPDX file through the real convertSpdxToCycloneDx, so a retained file that holds a login is converted from its
// stripped text; a clean one gives the digest it gave before. rearm-cli is replaced by a deterministic stand-in that
// derives group the way rearm bomutils convert-spdx does (the purl after its type, up to its last slash, also
// inside a qualifier value), so a login left in the converter input would reach group. Storage is mocked.
const findSpdxBomById = vi.fn(async (..._a: any[]) => null as any);

vi.mock('../../src/utils', async (importOriginal) => ({
    ...(await importOriginal<any>()),
    runQuery: vi.fn(async () => ({ rows: [] })),
    pool: {},
    shellExec: async (cmd: string, args: string[]) => {
        if (cmd === 'rearm') {
            const spdx = JSON.parse(readFileSync(args[args.indexOf('--infile') + 1], 'utf8'));
            writeFileSync(args[args.indexOf('--outfile') + 1], JSON.stringify(standInConvert(spdx)));
        }
        return '';
    }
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
vi.mock('../../src/services/oci', async (importOriginal) => ({
    ...(await importOriginal<any>()),
    getMonthlyRepositoryName: () => 'rebom-artifacts-2026-12'
}));

import { stripStoredCredentials, CredentialSweepDeps } from '../../src/services/bom/credentialSweepService';
import { spdxIngestDocumentOf } from '../../src/services/bom/bomAddService';
import { stripCredentialsInEveryString } from '../../src/services/bom/urlCredentials';

/** rearm bomutils convert-spdx, as far as this test needs it: one component per package, group cut from the purl. */
function standInConvert(spdx: any): any {
    const components = spdx.packages.filter((p: any) => p.SPDXID !== 'SPDXRef-RootPackage').map((p: any) => {
        const purl = (p.externalRefs || []).find((e: any) => e.referenceType === 'purl')?.referenceLocator;
        const c: any = { type: 'library', 'bom-ref': p.SPDXID, name: p.name, version: p.versionInfo };
        if (purl) {
            const path = purl.slice(purl.indexOf('/') + 1);
            if (path.lastIndexOf('/') > 0) c.group = path.slice(0, path.lastIndexOf('/'));
            c.purl = purl;
        }
        return c;
    });
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
        serialNumber: 'urn:uuid:' + createHash('sha256').update(spdx.documentNamespace).digest('hex').slice(0, 32)
            .replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5'),
        metadata: { component: { type: 'application', name: spdx.name, 'bom-ref': 'doc' } },
        components,
        dependencies: [{ ref: 'doc', dependsOn: components.map((c: any) => c['bom-ref']) }]
    };
}

const read = (name: string) => JSON.parse(readFileSync(join(__dirname, '..', 'fixtures', 'spdx-input-strip', name), 'utf8'));

/** An SPDX row whose stored copy still carries a scheme URL login, so the sweep changes it and asks ingestDigestOf. */
function spdxRow(retained: any): { row: any, store: Map<string, any> } {
    const serial = 'urn:uuid:00000000-0000-4000-8000-000000000521';
    const row = {
        uuid: 's-1', organization: 'org-1', created_date: new Date('2026-12-01T00:00:00Z'), source_format: 'SPDX',
        source_spdx_uuid: 'spdx-1', bom: { ociRepositoryName: 'rebom-artifacts-2026-12' },
        meta: { name: 'app', group: 'acme', version: '1.0.0', belongsTo: 'RELEASE', serialNumber: serial, bomVersion: '1',
            bomDigest: 'old-s-1', processedFileDigest: 'copy-digest', rawOciRepositoryName: 'rebom-artifacts-2026-12' }
    };
    const store = new Map<string, any>();
    store.set('s-1', { bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: serial, version: 1,
        components: [{ type: 'library', name: 'left-pad', version: '1.3.0', 'bom-ref': 'lp',
            purl: 'pkg:npm/left-pad@1.3.0?repository_url=https://ci:s3cretH@registry.example.com/npm' }] });
    store.set('spdx-digest', retained);
    findSpdxBomById.mockResolvedValue({ uuid: 'spdx-1', file_sha256: 'f',
        oci_response: { ociResponse: { digest: 'spdx-digest' }, ociRepositoryName: 'rebom-artifacts-2026-12' } });
    return { row, store };
}

function deps(rows: any[], store: Map<string, any>) {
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
            return { ociRepositoryName: 'rebom-artifacts-2026-12', originalSize: JSON.stringify(doc).length,
                fileSHA256Digest: createHash('sha256').update(JSON.stringify(doc)).digest('hex') };
        },
        updateRow: async (uuid: string, previousTag: string, bom: any, meta: any) => {
            updates.push({ uuid, previousTag, bom, meta });
            return true;
        }
    };
    return { d, pushes, updates };
}

describe('FDAW-499 a test 5: the sweep converts a retained SPDX file from its stripped text', () => {
    beforeEach(() => findSpdxBomById.mockReset());

    it('a retained file holding the login: bomDigest is the digest of the document converted from the stripped input', async () => {
        const planted = read('spdx-sample-planted.json');
        const { row, store } = spdxRow(planted);
        const { d, updates, pushes } = deps([row], store);

        const r = await stripStoredCredentials('org-1', false, d);

        expect(r.changed).toBe(1);
        const fromStripped = spdxIngestDocumentOf(standInConvert(stripCredentialsInEveryString(planted).value)).bomDigest;
        const fromRaw = spdxIngestDocumentOf(standInConvert(planted)).bomDigest;
        expect(fromStripped).not.toBe(fromRaw);
        expect(updates[0].meta.bomDigest).toBe(fromStripped);
        expect(JSON.stringify([updates, pushes, r])).not.toContain('s3cret');
        // The ingest strip alone leaves the group login (design 3.1): the digest a copy swept before child a holds.
        expect(JSON.stringify(spdxIngestDocumentOf(standInConvert(planted)).document)).toContain('u:s3cretH@ghcr.io');
        // The retained file itself is not changed.
        expect(store.get('spdx-digest')).toStrictEqual(read('spdx-sample-planted.json'));
    });

    it('a clean retained file: bomDigest is the digest of the input converted as it is, as before child a', async () => {
        const clean = read('spdx-sample-clean.json');
        const { row, store } = spdxRow(clean);
        const { d, updates } = deps([row], store);

        const r = await stripStoredCredentials('org-1', false, d);

        expect(r.changed).toBe(1);
        expect(updates[0].meta.bomDigest).toBe(spdxIngestDocumentOf(standInConvert(clean)).bomDigest);
    });
});
