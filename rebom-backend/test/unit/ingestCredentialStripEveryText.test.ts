import { describe, it, expect, vi, beforeEach } from 'vitest';
import { createHash } from 'crypto';
import * as fs from 'fs';

// FDAW-508 ARCHITECTURE round 4, tests 1 to 12: the ingest strip runs S10 on every text value of an uploaded
// SBOM (stripUrlCredentialsInEveryText) and folds the duplicates the strip made (foldStripTwins). Storage,
// registry and BEAR are mocked as in ingestCredentialStrip.test.ts. The planted marker is s3cret; values
// that must stay hold keep or keptuser.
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

import { ingestDocumentOf, spdxIngestDocumentOf } from '../../src/services/bom/bomAddService';
import {
    stripCredentialsForIngest, foldStripTwins, computeBomDigestOnly
} from '../../src/services/bom/bomProcessingService';
import { BomValidationError } from '../../src/types/errors';
import { logger } from '../../src/logger';

const SERIAL = 'urn:uuid:7c1e5b2a-3d4f-4a6b-8c9d-0e1f2a3b4c5d';
const MARK = 's3cret';
const U = 'https://u:s3cret@host/x';
const CLEAN = 'https://host/x';
/** The digest ingestDocumentOf gives cleanUpload() at the base, rearm 3cabc3551 (test 6). */
const BASE_CLEAN_DIGEST = '2b8ab2d1eb883d0e1b5a0c734633bd690e2ff27c016c8ecfa8f2ec9010f8113c';

const ROOT = { type: 'application', name: 'root', version: '1.0.0', 'bom-ref': 'root' };

/** A CycloneDX upload with the root component, one library and `extra` merged in at the top level. */
function doc(extra: any = {}, metadata: any = {}, specVersion = '1.6'): any {
    return {
        bomFormat: 'CycloneDX', specVersion, serialNumber: SERIAL, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: ROOT, ...metadata },
        components: [{ type: 'library', name: 'lib', version: '1', purl: 'pkg:npm/lib@1', 'bom-ref': 'pkg:npm/lib@1' }],
        dependencies: [{ ref: 'root', dependsOn: ['pkg:npm/lib@1'] }, { ref: 'pkg:npm/lib@1', dependsOn: [] }],
        ...extra
    };
}

/** doc() whose library carries `fields`. */
function withLib(fields: any, extra: any = {}): any {
    const d = doc(extra);
    d.components[0] = { ...d.components[0], ...fields };
    return d;
}

const options = (extra: any = {}): any => ({
    name: 'demo', group: 'io.reliza', version: '1.0.0',
    belongsTo: 'COMPONENT', structure: 'FLAT', bomState: 'RAW', stripBom: 'false',
    tldOnly: false, notes: '', storage: 'OCI', mod: 'raw', ...extra
});
const ingest = (bom: any) => ingestDocumentOf(bom, options(), 'UPLOAD');

/** Test 1: one upload per place, each with U in exactly that place. */
const PLACES: Array<[string, () => any]> = [
    ['top-level externalReferences[].url', () => doc({ externalReferences: [{ type: 'vcs', url: U }] })],
    ['metadata.supplier.url[]', () => doc({}, { supplier: { name: 'S', url: [U] } })],
    ['metadata.manufacturer.url[]', () => doc({}, { manufacturer: { name: 'M', url: [U] } })],
    ['metadata.licenses[].license.url', () => doc({}, { licenses: [{ license: { name: 'Own licence', url: U } }] })],
    ['metadata.properties[].value', () => doc({}, { properties: [{ name: 'p', value: U }] })],
    ['top-level properties[].value', () => doc({ properties: [{ name: 'p', value: U }] })],
    ['vulnerabilities[].source.url', () => doc({ vulnerabilities: [{ id: 'CVE-2026-0001', source: { name: 'src', url: U } }] })],
    ['vulnerabilities[].advisories[].url', () => doc({ vulnerabilities: [{ id: 'CVE-2026-0001', advisories: [{ url: U }] }] })],
    ['annotations[].annotator.organization.url', () => doc({ annotations: [{ subjects: ['root'], timestamp: '2026-12-24T01:00:00Z', text: 'reviewed',
        annotator: { organization: { name: 'O', url: [U] } } }] })],
    ["a component's pedigree.commits[].url", () => withLib({ pedigree: { commits: [{ uid: 'abc', url: U }] } })],
    ["a service's licenses[].license.url", () => doc({ services: [{ 'bom-ref': 'svc', name: 'svc', licenses: [{ license: { name: 'Svc licence', url: U } }] }] })],
    ["a formulation component's externalReferences[].url", () => doc({ formulation: [{ 'bom-ref': 'f1', components: [{ type: 'library', name: 'builder', version: '1',
        externalReferences: [{ type: 'build-system', url: U }] }] }] })],
    ['a component description in prose', () => withLib({ description: `mirrored from ${U} nightly` })]
];

beforeEach(() => {
    vi.clearAllMocks();
    allBomsBySerialNumber.mockResolvedValue([]);
    getBearCredentials.mockResolvedValue(null);
});

describe('FDAW-508 test 1: every place of an uploaded SBOM loses a URL login', () => {
    it.each(PLACES)('%s', async (_place, make) => {
        const out = await ingest(make());

        // Augmentation rewrites the metadata supplier and authors from ReARM's facts, so the host and path
        // are read on the strip's own output; the stored copy is read for the marker.
        expect(JSON.stringify(out.document)).not.toContain(MARK);
        expect(out.removed).toBe(1);
        const stripped = JSON.stringify(stripCredentialsForIngest(make()).bom);
        expect(stripped).not.toContain(MARK);
        expect(stripped).toContain(CLEAN);
    });
});

describe('FDAW-508 tests 2 and 3: CycloneDX 1.5 manufacture, metadata authors', () => {
    it('strips metadata.manufacture.url[] of a 1.5 upload', async () => {
        const out = await ingest(doc({}, { manufacture: { name: 'M', url: [U] } }, '1.5'));

        expect(JSON.stringify(out.document)).not.toContain(MARK);
        expect(out.document.metadata.manufacture.url).toStrictEqual([CLEAN]);
        expect(out.removed).toBe(1);
    });

    it('edits a URL login typed into an author name and keeps an e-mail address', async () => {
        const upload = () => doc({}, { authors: [{ name: 'https://u:s3cret@host', email: 'dev@example.com' }] });
        const out = await ingest(upload());

        // The stored copy's authors are ReARM's (augmentation); the strip's own output is read for the edit.
        expect(stripCredentialsForIngest(upload()).bom.metadata.authors).toStrictEqual([{ name: 'https://host', email: 'dev@example.com' }]);
        expect(JSON.stringify(out.document)).not.toContain(MARK);
        expect(out.removed).toBe(1);
    });
});

describe('FDAW-508 test 4: kept by rule (FDAW-512 test 2: a scheme-URL login in any part of a pkg: value is edited)', () => {
    const RAW_PKG = 'pkg:generic/x@1?foo=https://u:keep@h/y';
    const RAW_PKG_OUT = 'pkg:generic/x@1?foo=https://h/y';
    const ENCODED_PKG = 'pkg:generic/q@1?foo=https%3A%2F%2Fu%3Akeep%40h';
    const SCP = 'pkg:generic/kept@1?vcs_url=keptuser%40github.com%3Aorg%2Frepo';

    function kept(): any {
        return {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
            metadata: { timestamp: '2026-12-24T01:00:00Z', component: ROOT },
            externalReferences: [{ type: 'vcs', url: 'ssh://keptuser@host/r' }, { type: 'website', url: 'u:keep@host/x' }],
            properties: [{ name: 'note', value: 'pkg:npm/a@1 from https://u:keep@host/r' }],
            components: [
                { type: 'library', name: 'raw', version: '1', 'bom-ref': RAW_PKG },
                { type: 'library', name: 'q', version: '1', 'bom-ref': ENCODED_PKG, description: 'see https%3A%2F%2Fu%3Akeep%40h%2Fx' },
                { type: 'library', name: 'kept', version: '1', purl: SCP, 'bom-ref': SCP }
            ],
            dependencies: [
                { ref: 'root', dependsOn: [RAW_PKG, ENCODED_PKG, SCP] },
                { ref: RAW_PKG, dependsOn: [] }
            ]
        };
    }

    it('keeps an SSH user name, the scp vcs_url, a scheme-less login and a percent-encoded URL, and edits the raw pkg: logins in a qualifier outside the three and before the qualifiers', async () => {
        const out = await ingest(kept());
        const d = out.document;

        // the RAW_PKG node in stripPurlCredentials, then the top-level property in the every-text pass
        expect(out.removed).toBe(2);
        expect(d.externalReferences.filter((r: any) => r.type !== 'bom').map((r: any) => r.url)).toStrictEqual(['ssh://keptuser@host/r', 'u:keep@host/x']);
        expect(d.properties[0].value).toBe('pkg:npm/a@1 from https://host/r');
        const byName = (n: string) => d.components.find((c: any) => c.name === n);
        expect(byName('raw')['bom-ref']).toBe(RAW_PKG_OUT);
        expect(byName('q')['bom-ref']).toBe(ENCODED_PKG);
        expect(byName('q').description).toBe('see https%3A%2F%2Fu%3Akeep%40h%2Fx');
        expect(byName('kept').purl).toBe(SCP);
        const root = d.dependencies.find((e: any) => e.ref === d.metadata.component['bom-ref']);
        expect(root.dependsOn).toContain(RAW_PKG_OUT);
        expect(root.dependsOn).not.toContain(RAW_PKG);
        expect(d.dependencies.map((e: any) => e.ref)).toContain(RAW_PKG_OUT);
        expect(d.dependencies.map((e: any) => e.ref)).not.toContain(RAW_PKG);
    });

    it("edits a raw pkg: login in a service's licence URL, which RO-17's walk does not read (F-5), by the every-text pass", async () => {
        const out = await ingest(doc({ services: [{ 'bom-ref': 'svc', name: 'svc', licenses: [{ license: { name: 'Svc licence', url: RAW_PKG } }] }] }));

        expect(out.removed).toBe(1);
        expect(out.document.services[0].licenses[0].license.url).toBe(RAW_PKG_OUT);
    });

    it("edits the same pkg: value in a component property value and external reference, RO-17's fields", async () => {
        const marked = 'pkg:generic/x@1?foo=https://u:s3cret@h/y';
        const out = await ingest(withLib({ properties: [{ name: 'origin', value: marked }], externalReferences: [{ type: 'distribution', url: marked }] }));
        const lib = out.document.components[0];

        expect(lib.properties[0].value).toBe('pkg:generic/x@1?foo=https://h/y');
        expect(lib.externalReferences[0].url).toBe('pkg:generic/x@1?foo=https://h/y');
        expect(out.removed).toBe(2);
    });
});

/** Test 5: a non-purl component bom-ref and a purl service bom-ref, each named in every reference field. */
function references(i: 0 | 1): any {
    const C = ['https://u:s3cret@h/c', 'https://h/c'][i];
    const S = ['pkg:generic/svc@1?repository_url=u:s3cret@ghcr.io/ns', 'pkg:generic/svc@1?repository_url=ghcr.io/ns'][i];
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: ROOT },
        components: [{ type: 'library', name: 'c', version: '1', 'bom-ref': C }],
        services: [{ 'bom-ref': S, name: 'svc' }],
        dependencies: [{ ref: 'root', dependsOn: [C, S] }, { ref: C, dependsOn: [] }, { ref: S, dependsOn: [] }],
        compositions: [{ aggregate: 'complete', assemblies: [C, S], dependencies: [C] }],
        vulnerabilities: [{ id: 'CVE-2026-0002', affects: [{ ref: C }, { ref: S }] }],
        annotations: [{ subjects: [C, S], timestamp: '2026-12-24T01:00:00Z', text: 'checked', annotator: { organization: { name: 'O' } } }]
    };
}

/** Test 6: a clean upload that reaches every place the new pass reads. */
function cleanUpload(): any {
    return references(1);
}

describe('FDAW-508 test 5: references stay consistent', () => {
    it('edits a bom-ref and every reference to it to the same text, and the graph is that of the clean upload', async () => {
        const out = await ingest(references(0));
        const clean = await ingest(references(1));

        expect(JSON.stringify(out.document)).not.toContain(MARK);
        for (const key of ['components', 'services', 'dependencies', 'compositions', 'vulnerabilities', 'annotations']) {
            expect(out.document[key]).toStrictEqual(clean.document[key]);
        }
        expect(out.document.compositions[0].assemblies).toStrictEqual(['https://h/c', 'pkg:generic/svc@1?repository_url=ghcr.io/ns']);
        expect(out.bomDigest).toBe(clean.bomDigest);
    });
});

describe('FDAW-508 test 6: a clean upload is unchanged', () => {
    it('returns the input instance, removes nothing and keeps the digest of the base', async () => {
        const bom = cleanUpload();
        const stripped = stripCredentialsForIngest(bom);

        expect(stripped.bom).toBe(bom);
        expect(stripped.removed).toBe(0);
        const out = await ingest(cleanUpload());
        expect(out.removed).toBe(0);
        expect(out.bomDigest).toBe(BASE_CLEAN_DIGEST);
    });
});

const G = (n: string) => `pkg:oci/app@sha256%3Aab?repository_url=u:s3cret${n}@ghcr.io/ns`;
const GC = 'pkg:oci/app@sha256%3Aab?repository_url=ghcr.io/ns';
const A_ = 'pkg:npm/a@1';
const B_ = 'pkg:npm/b@1';

/** Test 7 (coder Finding 1 of FDAW-496): twins that differ by their login and their description. */
function twinUpload(descriptions: [string, string]): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: ROOT },
        components: [
            { type: 'container', name: 'app', version: 'sha256:ab', description: descriptions[0], purl: G('1'), 'bom-ref': G('1') },
            { type: 'container', name: 'app', version: 'sha256:ab', description: descriptions[1], purl: G('2'), 'bom-ref': G('2') },
            { type: 'library', name: 'a', version: '1', purl: A_, 'bom-ref': A_ },
            { type: 'library', name: 'b', version: '1', purl: B_, 'bom-ref': B_ }
        ],
        dependencies: [
            { ref: 'root', dependsOn: [G('1'), G('2')] },
            { ref: G('1'), dependsOn: [A_] },
            { ref: G('2'), dependsOn: [B_, A_] },
            { ref: A_, dependsOn: [] },
            { ref: B_, dependsOn: [] }
        ]
    };
}

/** The valid upload test 7 must equal: one component and the union of both entries. */
function oneTwin(): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: ROOT },
        components: [
            { type: 'container', name: 'app', version: 'sha256:ab', description: 'mirror', purl: GC, 'bom-ref': GC },
            { type: 'library', name: 'a', version: '1', purl: A_, 'bom-ref': A_ },
            { type: 'library', name: 'b', version: '1', purl: B_, 'bom-ref': B_ }
        ],
        dependencies: [
            { ref: 'root', dependsOn: [GC] },
            { ref: GC, dependsOn: [A_, B_] },
            { ref: A_, dependsOn: [] },
            { ref: B_, dependsOn: [] }
        ]
    };
}

describe('FDAW-508 tests 7 to 9: the twin fold', () => {
    it('accepts twins whose refs only the logins kept apart, as the valid one-component upload (test 7)', async () => {
        const out = await ingest(twinUpload(['mirror', 'origin']));
        const valid = await ingest(oneTwin());
        const d = out.document;

        expect(JSON.stringify(d)).not.toContain(MARK);
        expect(d.components.filter((c: any) => c.name === 'app')).toStrictEqual([
            { type: 'container', name: 'app', version: 'sha256:ab', description: 'mirror', purl: GC, 'bom-ref': GC }]);
        expect(d.dependencies.find((e: any) => e.ref === d.metadata.component['bom-ref']).dependsOn).toStrictEqual([GC]);
        const entries = d.dependencies.filter((e: any) => e.ref === GC);
        expect(entries).toHaveLength(1);
        expect(entries[0].dependsOn).toStrictEqual([A_, B_]);
        expect(out.bomDigest).toBe(valid.bomDigest);
    });

    it('keeps one of two twins that are equal after the strip (test 8)', async () => {
        const out = await ingest(twinUpload(['same', 'same']));

        expect(out.document.components.filter((c: any) => c.name === 'app')).toHaveLength(1);
        expect(JSON.stringify(out.document)).not.toContain(MARK);
    });

    it('folds two components whose refs differ only by a login in a qualifier outside the three (FDAW-512 test 3)', async () => {
        const A = 'pkg:generic/x@1?foo=https://u:a@h/y';
        const B = 'pkg:generic/x@1?foo=https://u:b@h/y';
        const OUT = 'pkg:generic/x@1?foo=https://h/y';
        const twin = (ref: string) => ({ type: 'library', name: 'x', version: '1', purl: ref, 'bom-ref': ref });
        const out = await ingest({
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
            metadata: { timestamp: '2026-12-24T01:00:00Z', component: ROOT },
            components: [twin(A), twin(B)],
            dependencies: [{ ref: 'root', dependsOn: [A, B] }]
        });
        const d = out.document;

        expect(d.components.filter((c: any) => c.name === 'x')).toStrictEqual([twin(OUT)]);
        expect(d.dependencies.find((e: any) => e.ref === d.metadata.component['bom-ref']).dependsOn).toStrictEqual([OUT]);
        expect(JSON.stringify(d)).not.toContain('u:a@');
        expect(JSON.stringify(d)).not.toContain('u:b@');
    });

    it('still refuses the same upload written without a login, with genuine duplicates (test 9)', async () => {
        const genuine = twinUpload(['mirror', 'origin']);
        const text = JSON.stringify(genuine).split(G('1')).join(GC).split(G('2')).join(GC);

        await expect(ingest(JSON.parse(text))).rejects.toBeInstanceOf(BomValidationError);
    });
});

/** Two candidate components made equal by the strip (both keys in `produced`) except for a field `x`. */
function pair(x1: any, x2: any): { bom: any, produced: Set<string> } {
    const c = (x: any) => ({ type: 'library', name: 'p', purl: GC, 'bom-ref': GC, x });
    return { bom: { components: [c(x1), c(x2)] }, produced: new Set([GC]) };
}
const keptCount = (x1: any, x2: any) => {
    const { bom, produced } = pair(x1, x2);
    return foldStripTwins(bom, produced).bom.components.length;
};

describe('FDAW-508 test 8b: the fold is linear and exact', () => {
    it('folds 5,000 strip-made twin pairs and a 200-deep chain of produced refs within the bound', () => {
        const chain = (n: number): any => {
            let node: any = { type: 'library', name: 'leaf', 'bom-ref': 'pkg:generic/leaf@1?repository_url=u:s3cret@r.example/ns' };
            for (let i = n - 1; i > 0; i--) {
                node = { type: 'library', name: `c${i}`, 'bom-ref': `pkg:generic/c${i}@1?repository_url=u:s3cret@r.example/ns`, components: [node] };
            }
            return node;
        };
        const components: any[] = [];
        const dependsOn: string[] = [];
        for (let i = 0; i < 5000; i++) {
            const ref = (n: string) => `pkg:oci/img${i}@1?repository_url=u:s3cret${n}@ghcr.io/ns`;
            const twin = (n: string) => ({ type: 'container', name: `img${i}`, version: '1', purl: ref(n), 'bom-ref': ref(n),
                ...(i === 0 ? { components: [chain(200)] } : {}) });
            components.push(twin('a'), twin('b'));
            dependsOn.push(ref('a'), ref('b'));
        }
        const bom = {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
            metadata: { component: ROOT }, components, dependencies: [{ ref: 'root', dependsOn }]
        };

        const started = Date.now();
        const out = stripCredentialsForIngest(bom);
        const elapsed = Date.now() - started;

        expect(out.bom.components).toHaveLength(5000);
        expect(out.bom.dependencies[0].dependsOn).toHaveLength(5000);
        expect(JSON.stringify(out.bom)).not.toContain(MARK);
        expect(elapsed).toBeLessThan(10000);
    });

    it('keeps two elements that differ only in key order', () => {
        const a = { type: 'library', name: 'p', purl: GC, 'bom-ref': GC };
        const b = { 'bom-ref': GC, purl: GC, name: 'p', type: 'library' };
        expect(foldStripTwins({ components: [a, b] }, new Set([GC])).bom.components).toHaveLength(2);
    });

    it('does not take the string "#1" for a child object', () => {
        expect(keptCount('#0', { a: 'x' })).toBe(2);
        expect(keptCount('#1', { a: 'x' })).toBe(2);
        expect(keptCount(['#0'], [{ a: 'x' }])).toBe(2);
    });

    it('separates items: [1,2]/[12], [1,0.5]/[10.5] and child-plus-number cases are kept, an equal control is dropped (F-6)', () => {
        expect(keptCount([1, 2], [12])).toBe(2);
        expect(keptCount([1, 0.5], [10.5])).toBe(2);
        expect(keptCount([{ a: 'x' }, 2], [{ a: 'x' }])).toBe(2);
        expect(keptCount([{ a: 'x' }, 2], [{ a: 'x' }, 2, 2])).toBe(2);
        expect(keptCount([1, 2], [1, 2])).toBe(1);
    });

    it('gives the same result on a repeat call, with another document folded in between', () => {
        const { bom, produced } = pair([{ a: 'x' }, 2], [{ a: 'x' }, 2]);
        const first = foldStripTwins(bom, produced);
        const other = pair([1], [2]);
        foldStripTwins(other.bom, other.produced);
        const second = foldStripTwins(bom, produced);

        expect(second.bom).toStrictEqual(first.bom);
        expect(second.folded).toBe(first.folded);
        expect(first.bom.components).toHaveLength(1);
        const differing = pair([1, 2], [12]);
        expect(foldStripTwins(differing.bom, differing.produced).bom).toBe(differing.bom);
        expect(foldStripTwins(differing.bom, differing.produced).bom).toBe(differing.bom);
    });
});

describe('FDAW-508 test 10: SPDX', () => {
    it('strips the top-level externalReferences of a converted document and counts it', () => {
        const converted = {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: 'urn:uuid:9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b', version: 1,
            metadata: { timestamp: '2026-12-24T01:00:00Z' },
            externalReferences: [{ type: 'bom', url: 'https://u:s3cret@host' }],
            components: [{ type: 'library', name: 'app', version: '1', purl: 'pkg:npm/app@1', 'bom-ref': 'pkg:npm/app@1' }]
        };

        const out = spdxIngestDocumentOf(converted);

        expect(JSON.stringify(out.document)).not.toContain(MARK);
        expect(out.document.externalReferences[0].url).toBe('https://host');
        expect(out.removed).toBe(1);
    });
});

describe('FDAW-508 test 11: logs carry counts only', () => {
    it('logs no argument holding the marker for cases 1, 5 and 7, and the walk and fold lines are numbers only', async () => {
        for (const [, make] of PLACES) await ingest(make());
        await ingest(references(0));
        await ingest(twinUpload(['mirror', 'origin']));

        const calls = [...(logger.info as any).mock.calls, ...(logger.warn as any).mock.calls];
        for (const args of calls) {
            for (const a of args) expect(typeof a === 'string' ? a : JSON.stringify(a) ?? '').not.toContain(MARK);
        }
        const lines = calls.map(args => args[0]).filter((a: any) => typeof a === 'string');
        const walk = lines.filter((l: string) => l.startsWith('URL credential strip, whole document:'));
        const fold = lines.filter((l: string) => l.startsWith('Credential strip twin fold:'));
        expect(walk.length).toBeGreaterThan(0);
        expect(fold.length).toBeGreaterThan(0);
        for (const l of walk) expect(l).toMatch(/^URL credential strip, whole document: \d+ text values edited$/);
        for (const l of fold) expect(l).toMatch(/^Credential strip twin fold: \d+ duplicates folded$/);
    });
});

describe('FDAW-508 test 12: probes', () => {
    // The probe runs the strip and no processBomObj (bomProcessingService computeBomDigestOnly), so twins that
    // differ in another field (case 7) stay two components there; the fold's own edits are what it pins.
    it('computeBomDigestOnly gives one digest for equal twins and their valid one-component form', async () => {
        const one = oneTwin();
        one.components[0].description = 'same';
        expect(await computeBomDigestOnly('CYCLONEDX', twinUpload(['same', 'same']))).toBe(await computeBomDigestOnly('CYCLONEDX', one));
    });

    it('computeBomDigestOnly of case 7 equals that of the same upload written without logins, as the fold leaves it', async () => {
        const folded = oneTwin();
        folded.components.splice(1, 0, { type: 'container', name: 'app', version: 'sha256:ab', description: 'origin', purl: GC, 'bom-ref': GC });
        expect(await computeBomDigestOnly('CYCLONEDX', twinUpload(['mirror', 'origin']))).toBe(await computeBomDigestOnly('CYCLONEDX', folded));
    });
});
