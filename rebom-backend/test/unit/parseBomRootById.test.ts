import { describe, it, expect, vi, beforeEach } from 'vitest';
import { buildASTSchema } from 'graphql';

// FDAW-513 tests 1 to 4: parseBomRootById with no database and no registry. The row is served by a
// stubbed repository, the stored copy and the raw copy by a stubbed registry; parseBom is spied on.
const reg = vi.hoisted(() => ({ rows: [] as any[], serialRows: [] as any[], stored: null as any, raw: null as any }));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, runQuery: vi.fn(async () => ({ rows: [] })) };
});
vi.mock('../../src/bomRepository', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        bomById: vi.fn(async () => reg.rows),
        bomBySerialNumber: vi.fn(async () => reg.serialRows)
    };
});
vi.mock('../../src/services/oci', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        fetchProcessedBomWithRetry: vi.fn(async () => structuredClone(reg.stored)),
        fetchFromOci: vi.fn(async (tag: string) => {
            if (reg.raw && tag === UUID + '-raw') return structuredClone(reg.raw);
            const { OciNotFoundError } = await import('../../src/types/errors');
            throw new OciNotFoundError('not found', tag);
        })
    };
});
vi.mock('../../src/services/bom/bomComponentExtractor', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, parseBom: vi.fn(actual.parseBom) };
});

import typeDefs from '../../src/schema.graphql';
import { parseBomRootById, rootCandidatesOf } from '../../src/services/bom/bomCrudService';
import { parseBom, ParsedBom } from '../../src/services/bom/bomComponentExtractor';
import { ingestDocumentOf } from '../../src/services/bom/bomAddService';
import { fetchFromOci } from '../../src/services/oci';
import { ERROR_CODES, RawBomUnavailableError, toGraphQLError } from '../../src/types/errors';
import bomResolvers from '../../src/bomResolver';

const SERIAL = 'urn:uuid:5130c0de-0000-4000-8000-000000000513';
const UUID = '5130c0de-aaaa-4bbb-8ccc-000000000513';
const ORG = '00000000-0000-4000-8000-000000000513';

function rawUpload(rootPurl = 'pkg:npm/gen-root@9.0.0'): any {
    const libs = ['a', 'b'].map(n => ({ type: 'library', name: 'lib-' + n, version: '1.0.0', purl: `pkg:npm/lib-${n}@1.0.0`, 'bom-ref': `pkg:npm/lib-${n}@1.0.0` }));
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { component: { type: 'application', name: 'gen-root', version: '9.0.0', purl: rootPurl, 'bom-ref': rootPurl } },
        components: libs,
        dependencies: [{ ref: rootPurl, dependsOn: libs.map(l => l['bom-ref']) }, ...libs.map(l => ({ ref: l['bom-ref'], dependsOn: [] }))]
    };
}

const CTX_A = { name: 'c1', group: 'Demo Org', version: '1.0.0', belongsTo: 'RELEASE', supplierName: 'Demo Org' };
const CTX_B = { name: 'c2', group: 'Demo Org', version: '2.0.0', belongsTo: 'RELEASE', supplierName: 'Demo Org' };

/** Stores the upload as ingest wrote it for context A: the row, its processed copy and its raw copy. */
async function storeUnderA(raw = rawUpload(), extraMeta: any = {}): Promise<void> {
    reg.stored = structuredClone((await ingestDocumentOf(structuredClone(raw), { ...CTX_A } as any, 'UPLOAD')).document);
    reg.raw = raw;
    reg.rows = [{
        uuid: UUID, created_date: new Date('2026-12-01T10:00:00Z'), source_format: 'CYCLONEDX', organization: ORG,
        meta: { serialNumber: SERIAL, mod: 'raw', rawOciRepositoryName: 'repo-a', originalFileDigest: 'raw-digest', ...CTX_A, ...extraMeta },
        bom: { ociRepositoryName: 'repo-a' }
    }];
    reg.serialRows = [];
}

beforeEach(() => {
    vi.mocked(parseBom).mockClear();
    vi.mocked(fetchFromOci).mockClear();
});

describe('parseBomRootById: an equal context (test 1)', () => {
    it('answers rebound false with empty lists, and neither fetches the raw copy nor parses', async () => {
        await storeUnderA();

        const out = await parseBomRootById(UUID, ORG, { ...CTX_A, hash: '' } as any);

        expect(out).toStrictEqual({ rebound: false, rootCanonicalPurls: [], roots: [] });
        expect(fetchFromOci).not.toHaveBeenCalled();
        expect(parseBom).not.toHaveBeenCalled();
    });
});

describe('parseBomRootById: an SPDX row (FDAW-514 test 3)', () => {
    it('answers rebound false with empty lists for a differing context, and neither fetches the raw copy nor parses', async () => {
        await storeUnderA(rawUpload(), { belongsTo: 'DELIVERABLE', hash: 'sha256:' + 'a'.repeat(64), supplierName: 'First Supplier' });
        reg.rows[0].source_format = 'SPDX';
        reg.rows[0].source_spdx_uuid = '5130c0de-5bd0-4000-8000-000000000513';

        const out = await parseBomRootById(UUID, ORG, { ...CTX_B, belongsTo: 'DELIVERABLE', hash: 'sha256:' + 'b'.repeat(64), supplierName: 'Second Supplier' } as any);

        expect(out).toStrictEqual({ rebound: false, rootCanonicalPurls: [], roots: [] });
        expect(fetchFromOci).not.toHaveBeenCalled();
        expect(parseBom).not.toHaveBeenCalled();
    });
});

describe('parseBomRootById: another context (test 1)', () => {
    it('answers the root candidates of the document ingest writes for that context, all nine fields', async () => {
        const raw = rawUpload();
        await storeUnderA(raw);
        const fresh = (await ingestDocumentOf(structuredClone(raw), { ...CTX_B } as any, 'UPLOAD')).document;
        const expected = parseBom(fresh).components.filter(c => c.isRoot);
        vi.mocked(parseBom).mockClear();

        const out = await parseBomRootById(UUID, ORG, { ...CTX_B } as any);

        expect(out.rebound).toBe(true);
        expect(expected).toHaveLength(1);
        expect(out.roots).toStrictEqual(expected);
        expect(Object.keys(out.roots[0]).sort()).toStrictEqual(['canonicalPurl', 'cpe', 'fullPurl', 'group', 'isRoot', 'licenses', 'name', 'type', 'version']);
        expect(out.rootCanonicalPurls).toStrictEqual(expected.map(c => c.canonicalPurl));
        expect(out.roots[0].version).toBe('2.0.0');
        expect(out.rootCanonicalPurls[0]).not.toBe(parseBom(reg.stored).components.find(c => c.isRoot)!.canonicalPurl);
        expect(fetchFromOci).toHaveBeenCalled();
    });

    it('rootCandidatesOf: a second isRoot component a dependency targets from another source is left out; one per canonical purl, sorted', () => {
        const comp = (canonicalPurl: string, isRoot: boolean, fullPurl = canonicalPurl) =>
            ({ canonicalPurl, fullPurl, type: 'library', group: null, name: canonicalPurl, version: null, isRoot, cpe: null, licenses: [] });
        const parsed: ParsedBom = {
            components: [
                comp('pkg:npm/zeta@1', true), comp('pkg:npm/inner@1', true), comp('pkg:npm/alpha@1', true),
                comp('pkg:npm/alpha@1', true, 'pkg:npm/alpha@1?x=1'), comp('pkg:npm/lib@1', false), comp(' ', true)
            ],
            dependencies: [
                { sourceCanonicalPurl: 'pkg:npm/zeta@1', sourceFullPurl: 'pkg:npm/zeta@1', targetCanonicalPurl: 'pkg:npm/inner@1', targetFullPurl: 'pkg:npm/inner@1', relationshipType: 'DEPENDS_ON' },
                { sourceCanonicalPurl: 'pkg:npm/zeta@1', sourceFullPurl: 'pkg:npm/zeta@1', targetCanonicalPurl: 'pkg:npm/zeta@1', targetFullPurl: 'pkg:npm/zeta@1', relationshipType: 'DEPENDS_ON' }
            ]
        };

        const roots = rootCandidatesOf(parsed);

        expect(roots.map(r => r.canonicalPurl)).toStrictEqual(['pkg:npm/alpha@1', 'pkg:npm/zeta@1']);
        expect(roots[0].fullPurl).toBe('pkg:npm/alpha@1');
    });
});

describe('parseBomRootById: errors (test 2)', () => {
    it('a missing raw copy throws RawBomUnavailableError, which the resolver answers as RAW_BOM_UNAVAILABLE', async () => {
        await storeUnderA(rawUpload(), { rawBomMissing: true });

        await expect(parseBomRootById(UUID, ORG, { ...CTX_B } as any)).rejects.toBeInstanceOf(RawBomUnavailableError);
        expect(toGraphQLError(new RawBomUnavailableError(SERIAL)).extensions.code).toBe(ERROR_CODES.RAW_BOM_UNAVAILABLE);
        expect(ERROR_CODES.RAW_BOM_UNAVAILABLE).toBe('RAW_BOM_UNAVAILABLE');

        const resolve = (bomResolvers as any).Query.parseBomRootById;
        const error: any = await resolve(null, { id: UUID, org: ORG, context: { ...CTX_B } }).catch((e: any) => e);
        expect(error.extensions.code).toBe(ERROR_CODES.RAW_BOM_UNAVAILABLE);
        expect(parseBom).not.toHaveBeenCalled();
    });

    it('a serial number of another org: the same error parseBomById gives', async () => {
        await storeUnderA();
        reg.rows = []; // not a row uuid; the serial lookup is the org-filtered one, and it finds nothing for this org
        reg.serialRows = [];
        const Q = (bomResolvers as any).Query;

        const rootErr: any = await Q.parseBomRootById(null, { id: SERIAL, org: 'other-org', context: { ...CTX_B } }).catch((e: any) => e);
        const parseErr: any = await Q.parseBomById(null, { id: SERIAL, org: 'other-org' }).catch((e: any) => e);

        expect(rootErr.extensions.code).toBe(ERROR_CODES.BOM_NOT_FOUND);
        expect(rootErr.extensions.code).toBe(parseErr.extensions.code);
        expect(rootErr.message).toBe(parseErr.message);
        expect(fetchFromOci).not.toHaveBeenCalled();
    });
});

describe('parseBomRootById: credentials (test 3, threat model T-2)', () => {
    it('no returned canonicalPurl, fullPurl or rootCanonicalPurls entry carries the URL login of the raw root purl', async () => {
        const purl = 'pkg:npm/gen-root@9.0.0?repository_url=https://user:pass@host.example/repo';
        await storeUnderA(rawUpload(purl));

        const out = await parseBomRootById(UUID, ORG, { ...CTX_B, purl: 'pkg:generic/Demo%20Org/c2@2.0.0?repository_url=https://user:pass@host.example/repo' } as any);

        expect(out.rebound).toBe(true);
        expect(out.roots.length).toBeGreaterThan(0);
        for (const r of out.roots) {
            expect(r.canonicalPurl).not.toContain('user:pass@');
            expect(r.fullPurl).not.toContain('user:pass@');
        }
        for (const p of out.rootCanonicalPurls) expect(p).not.toContain('user:pass@');
        expect(JSON.stringify(out)).not.toContain('user:pass@');
    });
});

describe('the schema (test 4)', () => {
    const schema = buildASTSchema(typeDefs);

    it('declares parseBomRootById with id, org and context, answering HolderRoot', () => {
        const field = (schema.getQueryType() as any).getFields()['parseBomRootById'];
        expect(field.args.map((a: any) => [a.name, String(a.type)])).toStrictEqual([['id', 'ID!'], ['org', 'ID!'], ['context', 'RebomOptions!']]);
        expect(String(field.type)).toBe('HolderRoot');
    });

    it('declares HolderRoot with rebound, rootCanonicalPurls and roots: [BomComponent!]!', () => {
        const fields = (schema.getType('HolderRoot') as any).getFields();
        expect(Object.keys(fields)).toStrictEqual(['rebound', 'rootCanonicalPurls', 'roots']);
        expect(String(fields.rebound.type)).toBe('Boolean!');
        expect(String(fields.rootCanonicalPurls.type)).toBe('[String!]!');
        expect(String(fields.roots.type)).toBe('[BomComponent!]!');
    });
});
