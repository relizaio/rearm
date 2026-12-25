import { describe, it, expect, vi, beforeEach } from 'vitest';
import { createHash } from 'crypto';
import * as fs from 'fs';

// FDAW-472 design 3.2.2, test 5: every add path of rebom stores an upload without a credential
// userinfo, the processed copy and the meta alike, while the raw copy and the retained SPDX file stay
// as uploaded. Storage, registry, the SPDX conversion (cyclonedx-cli) and BEAR are mocked; runQuery is
// also the transaction client. Markers are s3cret... strings; values that must stay hold keptuser.
const runQuery = vi.fn(async (text: string, _params?: any[]) =>
    (/^INSERT/.test(text) ? { rows: [{ uuid: 'inserted' }] } : { rows: [] as any[] }));
// The registry answers the sha256 of the bytes it got, as a real push does.
const pushToOci = vi.fn(async (_tag: string, doc: any, _repo?: string) => ({
    ociRepositoryName: 'rebom-artifacts-2026-12',
    fileSHA256Digest: createHash('sha256').update(JSON.stringify(doc)).digest('hex'),
    originalSize: JSON.stringify(doc).length
}));
const allBomsBySerialNumber = vi.fn(async (..._a: any[]) => [] as any[]);
const rawCopy = vi.hoisted(() => ({ bom: null as any, spdx: null as any }));
const getBearCredentials = vi.fn(async (..._a: any[]) => null as any);
const shellExec = vi.fn(async (..._a: any[]) => '');
const findSpdxBomById = vi.fn(async (..._a: any[]) => null as any);

vi.mock('../../src/utils', async (importOriginal) => ({
    ...(await importOriginal<any>()),
    runQuery: (...a: any[]) => runQuery.apply(null, a as any),
    pool: {},
    withTransaction: async (fn: any) => fn({ query: (...a: any[]) => runQuery.apply(null, a as any) }),
    shellExec: (...a: any[]) => shellExec.apply(null, a as any)
}));
vi.mock('../../src/logger', () => ({
    logger: { info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn() }
}));
vi.mock('../../src/bomRepository', () => ({
    allBomsBySerialNumber: (...a: any[]) => allBomsBySerialNumber.apply(null, a as any),
    bomById: vi.fn(async () => [])
}));
vi.mock('../../src/spdxRepository', () => ({
    findSpdxBomBySerialNumber: vi.fn(async () => null),
    findSpdxBomByNamespace: vi.fn(async () => null),
    findSpdxBomById: (...a: any[]) => findSpdxBomById.apply(null, a as any),
    createSpdxBom: vi.fn(async (rec: any) => ({ ...rec })),
    linkConvertedBom: vi.fn(async () => undefined),
    updateSpdxBomConversionStatus: vi.fn(async () => undefined)
}));
vi.mock('../../src/services/oci', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        pushToOci: (...a: any[]) => pushToOci.apply(null, a as any),
        getMonthlyRepositoryName: () => 'rebom-artifacts-2026-12',
        resolveAndFetchRawBom: vi.fn(async () => rawCopy.bom),
        fetchFromOci: vi.fn(async () => rawCopy.spdx)
    };
});
vi.mock('../../src/services/integrationService', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, getBearCredentials: (...a: any[]) => getBearCredentials.apply(null, a as any) };
});
vi.mock('../../src/services/bom/bomProcessingService', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        getInitialEnrichmentStatus: vi.fn(async () => 'SKIPPED'),
        enrichBomAsync: vi.fn(async () => undefined)
    };
});

import { addBomDetailed, ingestDocumentOf, spdxIngestDocumentOf } from '../../src/services/bom/bomAddService';
import {
    establishPurl, reprocessCycloneDxBom, reprocessSpdxBom, computeBomDigestOnly, computeEnrichedBomContent
} from '../../src/services/bom/bomProcessingService';
import { SpdxService } from '../../src/services/spdx';
import { EnrichmentStatus } from '../../src/types';

const ORG = '00000000-0000-0000-0000-000000000000';
const SERIAL = 'urn:uuid:4a7e2c1d-9b3f-4e5a-8c6d-7f0e1d2c3b4a';
const MARK = 's3cret';

// Each credentialed value and the value the strip leaves.
const A = ['pkg:oci/app@sha256%3Aab?repository_url=u:s3cretA@ghcr.io/ns', 'pkg:oci/app@sha256%3Aab?repository_url=ghcr.io/ns'];
const G = ['pkg:generic/x@1?download_url=https%3A%2F%2Fs3cretG%40h.example%2Fx', 'pkg:generic/x@1?download_url=https%3A%2F%2Fh.example%2Fx'];
const R = ['pkg:oci/root@1.0.0?repository_url=u:s3cretR@ghcr.io/ns', 'pkg:oci/root@1.0.0?repository_url=ghcr.io/ns'];
const E = ['git+https://u:s3cretE@github.com/o/r.git', 'git+https://github.com/o/r.git'];
const V = ['https://u:s3cretV@git.example/r.git', 'https://git.example/r.git'];
const P = ['pkg:generic/demo@1.0.0?repository_url=u:s3cretP@ghcr.io/ns', 'pkg:generic/demo@1.0.0?repository_url=ghcr.io/ns'];
// The scp form of a vcs_url is a user name, not a credential: it stays.
const KEPT = 'pkg:generic/kept@1?vcs_url=git%40github.com%3Akeptuser%2Frepo';

/** A CycloneDX upload; `i` 0 carries the markers, 1 is the same upload as the strip leaves it. */
function upload(i: 0 | 1, specVersion = '1.6'): any {
    return {
        bomFormat: 'CycloneDX', specVersion, serialNumber: SERIAL, version: 1,
        metadata: {
            timestamp: '2026-12-24T01:00:00Z',
            component: { type: 'application', name: 'root', version: '1.0.0', purl: R[i], 'bom-ref': R[i],
                externalReferences: [{ type: 'vcs', url: V[i] }] }
        },
        components: [
            { type: 'container', name: 'app', version: 'sha256:ab', purl: A[i], 'bom-ref': A[i],
                externalReferences: [{ type: 'vcs', url: E[i] }] },
            { type: 'library', name: 'kept', version: '1', purl: KEPT, 'bom-ref': KEPT }
        ],
        dependencies: [
            { ref: R[i], dependsOn: [A[i], KEPT] },
            { ref: A[i], dependsOn: [] },
            { ref: KEPT, dependsOn: [] }
        ]
    };
}

/**
 * Two components whose purls differ only by a marker; `i` 1 is the same upload without it. Their
 * descriptions differ: two wholly identical components fail the schema's uniqueItems in processBomObj's
 * first validation, before its de-duplication, with or without the marker; so do a dependsOn naming
 * both twins and a dependencies entry for each once the strip has made their refs one (uniqueItems):
 * only the first twin has a dependencies entry here.
 */
function twins(i: 0 | 1): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: { type: 'application', name: 'root', version: '1.0.0', 'bom-ref': 'root' } },
        components: [
            { type: 'library', name: 'x', version: '1', description: 'mirror', purl: G[i], 'bom-ref': G[i] },
            { type: 'library', name: 'x', version: '1', description: 'origin', purl: G[1], 'bom-ref': G[1] }
        ],
        dependencies: [
            { ref: 'root', dependsOn: [G[i]] },
            { ref: G[i], dependsOn: [] }
        ]
    };
}

// Augmentation needs the component context ReARM sends with every upload.
const options = (extra: any = {}): any => ({
    name: 'demo', group: 'io.reliza', version: '1.0.0',
    belongsTo: 'COMPONENT', structure: 'FLAT', bomState: 'RAW', stripBom: 'false',
    tldOnly: false, notes: '', storage: 'OCI', mod: 'raw', ...extra
});

const addCdx = (bom: any, rebomOptions: any = options()) => addBomDetailed({
    bomInput: { format: 'CYCLONEDX', org: ORG, bom, tags: [], rebomOptions }
} as any);

const insertMeta = (): any => (runQuery.mock.calls.find(c => String(c[0]).startsWith('INSERT INTO rebom.boms'))![1] as any[])[1];
const pushed = (n: number): any => pushToOci.mock.calls[n][1];

function spdxUpload(purl: string): any {
    return {
        SPDXID: 'SPDXRef-DOCUMENT', spdxVersion: 'SPDX-2.3', dataLicense: 'CC0-1.0', name: 'doc',
        documentNamespace: 'https://spdx.example/doc-1',
        packages: [{ SPDXID: 'SPDXRef-x', name: 'app', versionInfo: 'sha256:ab',
            externalRefs: [{ referenceCategory: 'PACKAGE-MANAGER', referenceType: 'purl', referenceLocator: purl }] }]
    };
}

// What cyclonedx-cli makes of spdxUpload (absent on this host): one component per package, its purl
// from the purl externalRef, as the converter carries it.
function convert(spdx: any): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: 'urn:uuid:9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b', version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z' },
        components: spdx.packages.map((p: any) => {
            const purl = p.externalRefs.find((r: any) => r.referenceType === 'purl').referenceLocator;
            return { type: 'library', name: p.name, version: p.versionInfo, purl, 'bom-ref': purl };
        })
    };
}
const convertSpy = vi.spyOn(SpdxService, 'convertSpdxToCycloneDx');

beforeEach(() => {
    vi.clearAllMocks();
    allBomsBySerialNumber.mockResolvedValue([]);
    getBearCredentials.mockResolvedValue(null);
    convertSpy.mockImplementation(async (spdx: any) => ({ success: true, convertedBom: convert(spdx) } as any));
});

describe('FDAW-472 3.2.2: CycloneDX upload', () => {
    it('stores the processed copy and the meta without a credential, and counts what it removed', async () => {
        const out = await addCdx(upload(0));

        expect(out.disposition).toBe('CREATED');
        const processed = JSON.stringify(pushed(1));
        expect(processed).not.toContain(MARK);
        expect(processed).toContain('keptuser');
        const meta = insertMeta();
        expect(JSON.stringify(meta)).not.toContain(MARK);
        expect(typeof meta.credentialsRemovedAtIngest).toBe('number');
        expect(meta.credentialsRemovedAtIngest).toBeGreaterThan(0);
    });

    it('gives the same components, dependencies and bomDigest as the same upload without the markers', async () => {
        await addCdx(upload(0));
        const withMarks = { doc: pushed(1), meta: insertMeta() };
        vi.clearAllMocks();
        await addCdx(upload(1));
        const without = { doc: pushed(1), meta: insertMeta() };

        expect(withMarks.doc.components).toStrictEqual(without.doc.components);
        expect(withMarks.doc.dependencies).toStrictEqual(without.doc.dependencies);
        expect(withMarks.meta.bomDigest).toBe(without.meta.bomDigest);
        expect(without.meta.credentialsRemovedAtIngest).toBe(0);
    });

    it('folds two components that differ only by a credential, as the upload without it (strip before processBomObj)', async () => {
        await addCdx(twins(0));
        const withMarks = { doc: pushed(1), meta: insertMeta() };
        vi.clearAllMocks();
        await addCdx(twins(1));
        const without = { doc: pushed(1), meta: insertMeta() };

        expect(withMarks.doc.components).toHaveLength(1);
        expect(withMarks.doc.components).toStrictEqual(without.doc.components);
        expect(withMarks.doc.dependencies).toStrictEqual(without.doc.dependencies);
        expect(withMarks.meta.bomDigest).toBe(without.meta.bomDigest);
        expect(JSON.stringify(withMarks.doc)).not.toContain(MARK);
    });

    it('stores the bomDigest ingestDocumentOf returns for the same input (one function)', async () => {
        const ingested = await ingestDocumentOf(upload(0), options(), 'UPLOAD');
        await addCdx(upload(0));

        expect(insertMeta().bomDigest).toBe(ingested.bomDigest);
        expect(insertMeta().credentialsRemovedAtIngest).toBe(ingested.removed);
        expect(pushed(1).components).toStrictEqual(ingested.document.components);
        expect(JSON.stringify(ingested.document)).not.toContain(MARK);
    });

    it('ingestDocumentOf leaves the upload it is given as it was', async () => {
        const raw = upload(0);
        const before = structuredClone(raw);

        await ingestDocumentOf(raw, options(), 'UPLOAD');

        expect(raw).toStrictEqual(before);
    });

    it('pushes the raw copy as uploaded, and a re-upload of the same file is still a duplicate', async () => {
        const raw = upload(0);
        const bytes = JSON.stringify(raw);

        await addCdx(raw);
        expect(pushToOci.mock.calls[0][0]).toMatch(/-raw$/);
        expect(JSON.stringify(pushed(0))).toBe(bytes);
        expect(JSON.stringify(raw)).toBe(bytes);
        const stored = { uuid: 'stored-uuid', meta: insertMeta(), bom: {} };
        expect(stored.meta.originalFileDigest).toBe(createHash('sha256').update(bytes).digest('hex'));

        vi.clearAllMocks();
        allBomsBySerialNumber.mockResolvedValue([stored]);
        const again = await addCdx(JSON.parse(bytes));

        expect(again.disposition).toBe('EXISTING');
        expect(again.record).toBe(stored);
        expect(pushToOci).not.toHaveBeenCalled();
    });

    it('stores the meta purl without the credential of rebomOptions.purl (F-9)', async () => {
        await addCdx(upload(1), options({ purl: P[0] }));

        expect(insertMeta().purl).toBe(P[1]);
        expect(JSON.stringify(insertMeta())).not.toContain(MARK);
        expect(JSON.stringify(pushed(1))).not.toContain(MARK);
    });

    it('stores a non-processable spec upload without the marker', async () => {
        const raw = upload(0, '2.0');

        await addCdx(raw);

        expect(JSON.stringify(pushed(0))).toContain(MARK);
        expect(JSON.stringify(pushed(1))).not.toContain(MARK);
        expect(pushed(1).specVersion).toBe('2.0');
        expect(insertMeta().credentialsRemovedAtIngest).toBeGreaterThan(0);
    });
});

describe('FDAW-472 3.2.2: SPDX upload', () => {
    const uploadSpdx = (doc: any, rebomOptions: any = {}) => addBomDetailed({
        bomInput: { bom: doc, format: 'SPDX', org: ORG, rebomOptions }
    } as any);

    it('stores the converted copy without the marker, its digest spdxIngestDocumentOf\'s, and retains the SPDX as uploaded', async () => {
        const doc = spdxUpload(A[0]);
        const bytes = JSON.stringify(doc);

        await uploadSpdx(doc);

        expect(JSON.stringify(pushed(0))).toBe(bytes);
        expect(JSON.stringify(pushed(0))).toContain(MARK);
        const stored = pushed(1);
        expect(JSON.stringify(stored)).not.toContain(MARK);
        expect(stored.components[0].purl).toBe(A[1]);
        const meta = insertMeta();
        expect(meta.bomDigest).toBe(spdxIngestDocumentOf(convert(doc)).bomDigest);
        expect(meta.credentialsRemovedAtIngest).toBeGreaterThan(0);
        expect(JSON.stringify(meta)).not.toContain(MARK);
    });

    it('stores the meta purl without the credential of rebomOptions.purl (F-9)', async () => {
        await uploadSpdx(spdxUpload(A[1]), { purl: P[0] });

        expect(insertMeta().purl).toBe(P[1]);
        expect(JSON.stringify(insertMeta())).not.toContain(MARK);
    });
});

describe('FDAW-472 3.2.2: establishPurl', () => {
    it('returns a credentialed option purl stripped', () => {
        expect(establishPurl(undefined, options({ purl: P[0] }))).toBe(P[1]);
    });

    it('strips a purl it builds from the original purl\'s qualifiers', () => {
        const built = establishPurl(R[0], options());
        expect(built).not.toContain(MARK);
        expect(built).toContain('ghcr.io');
    });
});

describe('FDAW-472 3.2.2: reprocess', () => {
    const row = (meta: any = options()): any => ({ uuid: 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', meta, bom: {} });

    it('reprocessCycloneDxBom of a credentialed raw copy returns a copy without the marker', async () => {
        rawCopy.bom = upload(0);

        const out = await reprocessCycloneDxBom(row());

        expect(out).not.toBeNull();
        expect(JSON.stringify(out)).not.toContain(MARK);
        expect(JSON.stringify(out)).toContain('keptuser');
    });

    it('reprocessSpdxBom of a credentialed SPDX file returns a copy without the marker', async () => {
        rawCopy.spdx = spdxUpload(A[0]);
        findSpdxBomById.mockResolvedValue({ uuid: 'spdx-uuid', file_sha256: 'x',
            oci_response: { ociRepositoryName: 'rebom-artifacts-2026-12', ociResponse: { digest: 'sha256:1' } } });

        const out = await reprocessSpdxBom(row(), 'spdx-uuid', ORG);

        expect(out).not.toBeNull();
        expect(JSON.stringify(out)).not.toContain(MARK);
        expect(out.components[0].purl).toBe(A[1]);
    });
});

describe('FDAW-472 3.2.2: probes', () => {
    it('computeBomDigestOnly gives one digest for a file with and without the marker', async () => {
        expect(await computeBomDigestOnly('CYCLONEDX', upload(0))).toBe(await computeBomDigestOnly('CYCLONEDX', upload(1)));
    });

    it('computeEnrichedBomContent hands BEAR, and returns, a document without the marker', async () => {
        getBearCredentials.mockResolvedValue({ bearUri: 'http://bear.invalid', bearApiKey: 'markerkey', skipPatterns: [] });
        let handed = '';
        // BEAR answers the document it was given.
        shellExec.mockImplementation(async (_cmd: any, args: any) => {
            const a = args as string[];
            handed = await fs.promises.readFile(a[a.indexOf('-f') + 1], 'utf8');
            await fs.promises.writeFile(a[a.indexOf('-o') + 1], handed);
            return '';
        });

        const probe = await computeEnrichedBomContent('CYCLONEDX', upload(0), ORG);

        expect(shellExec).toHaveBeenCalledTimes(1);
        expect(probe.status).toBe(EnrichmentStatus.COMPLETED);
        expect(handed).not.toContain(MARK);
        expect(probe.enrichedBom).not.toContain(MARK);
        expect(probe.enrichedBom).toContain('keptuser');
    });
});
