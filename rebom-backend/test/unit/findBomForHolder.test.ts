import { describe, it, expect, vi, beforeEach } from 'vitest';
import { buildASTSchema } from 'graphql';

// FDAW-514 tests 2 and 5: findBomForHolder (rebom bomByIdForHolder) with no database and no registry. Rows come
// from a stubbed repository, each row's stored copy and raw copy from a stubbed registry keyed by row uuid.
const reg = vi.hoisted(() => ({ rows: [] as any[], serialRows: [] as any[], allRows: [] as any[], stored: {} as Record<string, any>, raw: {} as Record<string, any> }));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, runQuery: vi.fn(async () => ({ rows: [] })) };
});
vi.mock('../../src/bomRepository', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        bomById: vi.fn(async () => reg.rows),
        bomBySerialNumber: vi.fn(async () => reg.serialRows),
        allBomsBySerialNumber: vi.fn(async () => reg.allRows)
    };
});
vi.mock('../../src/services/oci', async (importOriginal) => {
    const actual: any = await importOriginal();
    const fetchFromOci = vi.fn(async (tag: string) => {
        const uuid = tag.replace(/-raw$/, '');
        if (tag.endsWith('-raw') && reg.raw[uuid]) return structuredClone(reg.raw[uuid]);
        const { OciNotFoundError } = await import('../../src/types/errors');
        throw new OciNotFoundError('not found', tag);
    });
    return {
        ...actual,
        fetchProcessedBomWithRetry: vi.fn(async (row: any) => structuredClone(reg.stored[row.uuid])),
        fetchFromOci,
        // the raw download of bomBySerialNumberAndVersion reads through the same stubbed registry
        resolveAndFetchRawBom: (row: any, fetch?: any, options?: any) => actual.resolveAndFetchRawBom(row, fetch ?? fetchFromOci, options)
    };
});

import typeDefs from '../../src/schema.graphql';
import { findBomForHolder, findBomObjectWithMetaById, findBomBySerialNumberAndVersion } from '../../src/services/bom/bomCrudService';
import { ingestDocumentOf } from '../../src/services/bom/bomAddService';
import { fetchFromOci } from '../../src/services/oci';
import { ERROR_CODES } from '../../src/types/errors';
import bomResolvers from '../../src/bomResolver';

const SERIAL = 'urn:uuid:5140c0de-0000-4000-8000-0000000005f2';
const LINEAGE = '5140c0de-0000-4000-8000-0000000005f2';
const V1 = '5140c0de-aaaa-4bbb-8ccc-000000000001';
const V2 = '5140c0de-aaaa-4bbb-8ccc-000000000002';
const ORG = '00000000-0000-4000-8000-000000000514';

function rawUpload(rootName: string, version: number): any {
    const rootPurl = `pkg:npm/${rootName}@9.0.0`;
    const libs = ['a', 'b'].map(n => ({ type: 'library', name: 'lib-' + n, version: version + '.0.0', purl: `pkg:npm/lib-${n}@${version}.0.0`, 'bom-ref': `pkg:npm/lib-${n}@${version}.0.0` }));
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version,
        metadata: { component: { type: 'application', name: rootName, version: '9.0.0', purl: rootPurl, 'bom-ref': rootPurl } },
        components: libs,
        dependencies: [{ ref: rootPurl, dependsOn: libs.map(l => l['bom-ref']) }, ...libs.map(l => ({ ref: l['bom-ref'], dependsOn: [] }))]
    };
}

const CTX_A = { name: 'c1', group: 'Demo Org', version: '1.0.0', belongsTo: 'RELEASE', supplierName: 'Demo Org' };
const CTX_B = { name: 'c2', group: 'Demo Org', version: '2.0.0', belongsTo: 'RELEASE', supplierName: 'Demo Org' };

/** Stores version `version` of the lineage as ingest wrote it for context A under row uuid `uuid`; returns the row. */
async function storeUnderA(uuid: string, version: number, raw: any, extraMeta: any = {}): Promise<any> {
    reg.stored[uuid] = structuredClone((await ingestDocumentOf(structuredClone(raw), { ...CTX_A } as any, 'UPLOAD')).document);
    reg.stored[uuid].components[0].licenses = [{ license: { id: 'MIT' } }]; // what enrichment added
    reg.raw[uuid] = raw;
    return {
        uuid, created_date: new Date('2026-12-01T10:00:00Z'), source_format: 'CYCLONEDX', organization: ORG,
        meta: { serialNumber: SERIAL, bomVersion: String(version), mod: 'raw', rawOciRepositoryName: 'repo-a', originalFileDigest: 'raw-digest-' + version, ...CTX_A, ...extraMeta },
        bom: { ociRepositoryName: 'repo-a' }
    };
}

/** One version (V1) served by uuid; or two versions in the lineage, V2 the latest. */
async function oneVersion(extraMeta: any = {}): Promise<any> {
    const row = await storeUnderA(V1, 1, rawUpload('gen-root', 1), extraMeta);
    reg.rows = [row];
    reg.serialRows = [];
    reg.allRows = [row];
    return row;
}

async function twoVersions(): Promise<void> {
    const r1 = await storeUnderA(V1, 1, rawUpload('gen-root-old', 1));
    const r2 = await storeUnderA(V2, 2, rawUpload('gen-root-new', 2));
    reg.rows = [r2];
    reg.serialRows = [];
    reg.allRows = [r1, r2];
}

beforeEach(() => {
    reg.rows = []; reg.serialRows = []; reg.allRows = []; reg.stored = {}; reg.raw = {};
    vi.mocked(fetchFromOci).mockClear();
});

describe('findBomForHolder: the latest version (FDAW-514 test 2)', () => {
    it('an equal context returns the document findBomObjectWithMetaById returns, with no raw fetch', async () => {
        await oneVersion();

        const out = await findBomForHolder(V1, ORG, null, { ...CTX_A, hash: '' } as any);

        expect(out).toStrictEqual((await findBomObjectWithMetaById(V1, ORG)).bom);
        expect(fetchFromOci).not.toHaveBeenCalled();
    });

    it('another context: the root ingest writes for it from the raw copy, every component as stored', async () => {
        await oneVersion();
        const fresh = (await ingestDocumentOf(rawUpload('gen-root', 1), { ...CTX_B } as any, 'UPLOAD')).document;

        const out = await findBomForHolder(V1, ORG, null, { ...CTX_B } as any);

        expect(out.metadata.component).toStrictEqual(fresh.metadata.component);
        expect(out.metadata.component.name).toBe('c2');
        expect(out.components).toStrictEqual(reg.stored[V1].components);
        expect(out.components[0].licenses).toStrictEqual([{ license: { id: 'MIT' } }]);
        expect(JSON.stringify(out.metadata.component)).not.toContain('c1@');
        expect(fetchFromOci).toHaveBeenCalledWith(V1 + '-raw', 'repo-a', 'raw-digest-1');
    });
});

describe('findBomForHolder: a version given (FDAW-514 test 2)', () => {
    it('the older of two versions is rebound from that row\'s raw copy', async () => {
        await twoVersions();
        const fresh = (await ingestDocumentOf(rawUpload('gen-root-old', 1), { ...CTX_B } as any, 'UPLOAD')).document;

        const out = await findBomForHolder(LINEAGE, ORG, 1, { ...CTX_B } as any);

        expect(out.metadata.component).toStrictEqual(fresh.metadata.component);
        expect(out.components).toStrictEqual(reg.stored[V1].components);
        expect(out.components[0].version).toBe('1.0.0');
        expect(vi.mocked(fetchFromOci).mock.calls.map(c => c[0])).toStrictEqual([V1 + '-raw']);
    });

    it('findBomBySerialNumberAndVersion still serves that version\'s processed copy (raw false) and raw copy (raw true)', async () => {
        await twoVersions();

        expect(await findBomBySerialNumberAndVersion(LINEAGE, 1, ORG, false)).toStrictEqual(reg.stored[V1]);
        expect(await findBomBySerialNumberAndVersion(LINEAGE, 1, ORG)).toStrictEqual(reg.stored[V1]);
        expect(await findBomBySerialNumberAndVersion(LINEAGE, 1, ORG, true)).toStrictEqual(reg.raw[V1]);
        expect(await findBomBySerialNumberAndVersion(LINEAGE, 2, ORG, false)).toStrictEqual(reg.stored[V2]);
        await expect(findBomBySerialNumberAndVersion(LINEAGE, 3, ORG, false)).rejects.toMatchObject({ name: 'BomNotFoundError' });
    });
});

describe('bomByIdForHolder: errors (FDAW-514 test 2)', () => {
    it('a missing raw copy answers RAW_BOM_UNAVAILABLE', async () => {
        await oneVersion({ rawBomMissing: true });
        const resolve = (bomResolvers as any).Query.bomByIdForHolder;

        const error: any = await resolve(null, { id: V1, org: ORG, context: { ...CTX_B } }).catch((e: any) => e);

        expect(error.extensions.code).toBe(ERROR_CODES.RAW_BOM_UNAVAILABLE);
    });

    it('the resolver answers the rebound document', async () => {
        await oneVersion();
        const resolve = (bomResolvers as any).Query.bomByIdForHolder;

        const out: any = await resolve(null, { id: V1, org: ORG, version: null, context: { ...CTX_B } });

        expect(out.metadata.component.name).toBe('c2');
    });

    it('a serial number of another org: the error the plain read gives, nothing fetched', async () => {
        await oneVersion();
        reg.rows = []; // not a row uuid; the serial lookup is the org-filtered one, and it finds nothing for this org
        reg.serialRows = [];
        const Q = (bomResolvers as any).Query;

        const holderErr: any = await Q.bomByIdForHolder(null, { id: SERIAL, org: 'other-org', context: { ...CTX_B } }).catch((e: any) => e);
        const plainErr: any = await Q.parseBomById(null, { id: SERIAL, org: 'other-org' }).catch((e: any) => e);

        expect(holderErr.extensions.code).toBe(ERROR_CODES.BOM_NOT_FOUND);
        expect(holderErr.message).toBe(plainErr.message);
        expect(fetchFromOci).not.toHaveBeenCalled();
    });
});

describe('the schema (FDAW-514 test 5)', () => {
    it('declares bomByIdForHolder with id, org, version and context, answering Object', () => {
        const field = (buildASTSchema(typeDefs).getQueryType() as any).getFields()['bomByIdForHolder'];
        expect(field.args.map((a: any) => [a.name, String(a.type)])).toStrictEqual([['id', 'ID!'], ['org', 'ID!'], ['version', 'Int'], ['context', 'RebomOptions!']]);
        expect(String(field.type)).toBe('Object');
    });
});
