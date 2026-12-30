import { describe, it, expect, vi } from 'vitest';
import { buildASTSchema, coerceInputValue, GraphQLInputType } from 'graphql';
import typeDefs from '../../src/schema.graphql';
import { MissingSbomReason } from '../../src/types';

// FDAW-510 test 6: the store path of addBom with no database and no registry; every statement is recorded.
const storeQueries = vi.hoisted(() => ({ calls: [] as { text: string, params?: any[] }[] }));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    const runQuery = async (text: string, params?: any[]) => {
        storeQueries.calls.push({ text, params });
        return /^INSERT/.test(text) ? { rows: [{ uuid: 'inserted', meta: params?.[1] }] } : { rows: [] as any[] };
    };
    return { ...actual, runQuery, withTransaction: async (fn: any) => fn({ query: runQuery }) };
});
vi.mock('../../src/bomRepository', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, allBomsBySerialNumber: vi.fn(async () => [] as any[]), bomById: vi.fn(async () => []) };
});
vi.mock('../../src/services/oci', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        pushToOci: vi.fn(async (tag: string) => ({ ociRepositoryName: 'rebom-artifacts-2026-12', fileSHA256Digest: `digest-of-${tag}`, originalSize: 10 })),
        getMonthlyRepositoryName: () => 'rebom-artifacts-2026-12'
    };
});
vi.mock('../../src/services/bom/bomProcessingService', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, getInitialEnrichmentStatus: vi.fn(async () => 'SKIPPED'), enrichBomAsync: vi.fn(async () => undefined) };
});

import { addBom } from '../../src/services/bom/bomAddService';

/**
 * SCORE-40 (T-7, ADR-1, ADR-5): the merge options rebom's GraphQL schema accepts. The release node
 * facts and the placeholder entries take licenseExpression and licenseUrl; the request of the
 * current backend, without them, is still valid; no other licence field exists.
 */

const schema = buildASTSchema(typeDefs);
const rebomOptions = schema.getType('RebomOptions') as GraphQLInputType;

const SHA256 = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';
const PLACEHOLDER_UUID = '0b0f4a52-6c55-4d1f-9a8e-000000000301';

function placeholderEntry(extra: any = {}): any {
    return { releaseUuid: PLACEHOLDER_UUID, name: 'worker', version: '4.0.0', type: 'library', reason: MissingSbomReason.NO_SBOM_ARTIFACT, ...extra };
}

/** The value coerced, with every error the coercion reported as [path, message]. */
function coerce(value: any): { value: any, errors: [string, string][] } {
    const errors: [string, string][] = [];
    const coerced = coerceInputValue(value, rebomOptions, (path, _invalid, error) => {
        errors.push([path.join('.'), error.message]);
    });
    return { value: coerced, errors };
}

describe('the keep options of the merge (FDAW-19 row 6)', () => {
    const KEEP = ['keepExcludedScope', 'keepPersonalData', 'keepLocalPaths'];

    it('coerces the three as nullable Booleans', () => {
        const { value, errors } = coerce({ keepExcludedScope: true, keepPersonalData: false, keepLocalPaths: null });
        expect(errors).toStrictEqual([]);
        expect({ ...value }).toStrictEqual({ keepExcludedScope: true, keepPersonalData: false, keepLocalPaths: null });
    });

    it('refuses a value that is no Boolean', () => {
        for (const key of KEEP) {
            expect(coerce({ [key]: 'yes' }).errors.map(([path]) => path)).toStrictEqual([key]);
        }
    });

    it('accepts the current backend request without them, and adds no key', () => {
        const { value, errors } = coerce({ tldOnly: false, ignoreDev: true, excludeFileComponents: true, mergeVersion: 19 });
        expect(errors).toStrictEqual([]);
        for (const key of KEEP) expect(value).not.toHaveProperty(key);
    });

    it('serves the three on the BomMeta type', () => {
        const fields = (schema.getType('BomMeta') as any).getFields();
        for (const key of KEEP) expect(String(fields[key].type)).toBe('Boolean');
    });
});

describe('the merge input schema', () => {
    it('accepts licenseExpression and licenseUrl on the release node and on a placeholder (T-7)', () => {
        const { value, errors } = coerce({
            releaseNode: {
                supplierName: 'Acme',
                hashes: [{ alg: 'SHA-256', content: SHA256 }],
                licenseExpression: 'LicenseRef-Acme-Commercial',
                licenseUrl: 'https://acme.example/licence'
            },
            missingSbomComponents: [
                placeholderEntry({ licenseExpression: 'AGPL-3.0-only', licenseUrl: 'https://agpl.example/text' }),
                placeholderEntry({ releaseUuid: '0b0f4a52-6c55-4d1f-9a8e-000000000302', licenseExpression: 'MIT OR Apache-2.0' })
            ]
        });

        expect(errors).toStrictEqual([]);
        expect({ ...value.releaseNode }).toStrictEqual({
            supplierName: 'Acme',
            hashes: [expect.objectContaining({ alg: 'SHA-256', content: SHA256 })],
            licenseExpression: 'LicenseRef-Acme-Commercial',
            licenseUrl: 'https://acme.example/licence'
        });
        expect(value.missingSbomComponents.map((m: any) => [m.licenseExpression, m.licenseUrl])).toStrictEqual([
            ['AGPL-3.0-only', 'https://agpl.example/text'],
            ['MIT OR Apache-2.0', undefined]
        ]);
    });

    it('accepts the SCORE-30 request without the licence fields, and adds no licence key (T-7, ADR-5)', () => {
        const { value, errors } = coerce({
            mergeVersion: 6,
            releaseNode: { supplierName: 'Acme', hashes: [{ alg: 'SHA-256', content: SHA256 }] },
            missingSbomComponents: [placeholderEntry({ supplierName: 'Acme', group: 'Acme' }), placeholderEntry()]
        });

        expect(errors).toStrictEqual([]);
        expect(Object.keys(value.releaseNode)).toStrictEqual(['supplierName', 'hashes']);
        expect(Object.keys(value.missingSbomComponents[0])).toStrictEqual(['releaseUuid', 'name', 'version', 'type', 'supplierName', 'group', 'reason']);
        expect(Object.keys(value.missingSbomComponents[1])).toStrictEqual(['releaseUuid', 'name', 'version', 'type', 'reason']);
    });

    it('accepts a null release node (T-7)', () => {
        const { value, errors } = coerce({ releaseNode: null });

        expect(errors).toStrictEqual([]);
        expect(value.releaseNode).toBeNull();
    });

    it('refuses releaseNode.licenseName, naming the field (T-7)', () => {
        const onError = vi.fn();
        coerceInputValue({ releaseNode: { licenseExpression: 'MIT', licenseName: 'MIT License' } }, rebomOptions, onError);

        expect(onError).toHaveBeenCalledTimes(1);
        expect(onError.mock.calls[0][0]).toStrictEqual(['releaseNode']);
        expect(onError.mock.calls[0][2].message).toContain('"licenseName"');
        expect(onError.mock.calls[0][2].message).toContain('"ReleaseNodeFactsInput"');
    });

    it('refuses missingSbomComponents[0].licenses, naming the field (T-7)', () => {
        const onError = vi.fn();
        coerceInputValue({ missingSbomComponents: [placeholderEntry({ licenses: [{ expression: 'MIT' }] })] }, rebomOptions, onError);

        expect(onError).toHaveBeenCalledTimes(1);
        expect(onError.mock.calls[0][0]).toStrictEqual(['missingSbomComponents', 0]);
        expect(onError.mock.calls[0][2].message).toContain('"licenses"');
        expect(onError.mock.calls[0][2].message).toContain('"MissingSbomComponentInput"');
    });

    it('names the two fields exactly as rearm-saas sends them, on both input types (T-7)', () => {
        for (const type of ['ReleaseNodeFactsInput', 'MissingSbomComponentInput']) {
            const fields = (schema.getType(type) as any).getFields();
            expect(String(fields['licenseExpression']?.type), type).toBe('String');
            expect(String(fields['licenseUrl']?.type), type).toBe('String');
        }
    });
});

/** FDAW-510 test 6: inputContexts on the merge options, never on a stored row's meta. */
describe('the merge input schema: inputContexts', () => {
    const SERIAL = 'urn:uuid:5100c0de-0000-4000-8000-000000000606';
    const CONTEXT = { name: 'other', group: 'Demo Org', version: '1.0.0', belongsTo: 'DELIVERABLE', hash: 'sha256:abc', purl: 'pkg:generic/x@1', supplierName: 'Demo Org' };

    it('accepts inputContexts entries of an id and a context, coerced as sent', () => {
        const { value, errors } = coerce({ releaseRootIds: [SERIAL], inputContexts: [{ id: SERIAL, context: CONTEXT }] });

        expect(errors).toStrictEqual([]);
        expect(value.inputContexts).toHaveLength(1);
        expect(value.inputContexts[0].id).toBe(SERIAL);
        expect({ ...value.inputContexts[0].context }).toStrictEqual(CONTEXT);
    });

    it('refuses an entry without its id or its context, naming the field', () => {
        expect(coerce({ inputContexts: [{ context: CONTEXT }] }).errors.map(([path]) => path)).toStrictEqual(['inputContexts.0']);
        expect(coerce({ inputContexts: [{ id: SERIAL }] }).errors.map(([path]) => path)).toStrictEqual(['inputContexts.0']);
    });

    it('coerces a request without it, with no inputContexts key', () => {
        const { value, errors } = coerce({ releaseRootIds: [SERIAL] });

        expect(errors).toStrictEqual([]);
        expect(value).not.toHaveProperty('inputContexts');
    });

    it('addCycloneDxBom stores no inputContexts in meta, for an upload and for a merge row', async () => {
        for (const origin of ['UPLOAD', 'MERGE'] as const) {
            storeQueries.calls.length = 0;
            const doc = {
                bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
                metadata: { timestamp: '2026-12-24T00:00:00Z' },
                components: [{ type: 'library', 'bom-ref': 'pkg:npm/left-pad@1.3.0', name: 'left-pad', version: '1.3.0', purl: 'pkg:npm/left-pad@1.3.0' }]
            };
            const rebomOptions: any = {
                name: 'demo', group: 'Demo Org', version: '1.0.0', belongsTo: 'RELEASE', structure: 'FLAT', bomState: 'RAW',
                stripBom: 'false', tldOnly: false, notes: '', storage: 'OCI', mod: 'raw',
                inputContexts: [{ id: SERIAL, context: CONTEXT }]
            };

            await addBom({ bomInput: { format: 'CYCLONEDX', org: '00000000-0000-0000-0000-000000000510', bom: doc, rebomOptions } } as any, origin);

            const inserts = storeQueries.calls.filter(c => c.text.startsWith('INSERT INTO rebom.boms'));
            expect(inserts, origin).toHaveLength(1);
            expect(inserts[0].params![1], origin).not.toHaveProperty('inputContexts');
            expect(JSON.stringify(inserts[0].params), origin).not.toContain('inputContexts');
        }
    });
});

/** SCORE-63 T-4: attachedRootIds beside releaseRootIds on the merge options. */
describe('the merge input schema: the release root lists', () => {
    const A1 = '0b0f4a52-6c55-4d1f-9a8e-000000006301';
    const A2 = '0b0f4a52-6c55-4d1f-9a8e-000000006302';
    const R1 = '0b0f4a52-6c55-4d1f-9a8e-000000006303';

    it('accepts attachedRootIds beside releaseRootIds, both coerced to the arrays sent', () => {
        const { value, errors } = coerce({ releaseRootIds: [R1], attachedRootIds: [A1, A2] });

        expect(errors).toStrictEqual([]);
        expect(value.releaseRootIds).toStrictEqual([R1]);
        expect(value.attachedRootIds).toStrictEqual([A1, A2]);
    });

    it('refuses a null entry, naming the field', () => {
        const { errors } = coerce({ attachedRootIds: [A1, null] });

        expect(errors).toHaveLength(1);
        expect(errors[0][0]).toBe('attachedRootIds.1');
    });

    it('refuses a non-array value that is not an id, naming the field', () => {
        const { errors } = coerce({ attachedRootIds: { id: A1 } });

        expect(errors).toHaveLength(1);
        expect(errors[0][0]).toBe('attachedRootIds');
    });

    it('coerces a request without it, with no attachedRootIds key', () => {
        const { value, errors } = coerce({ releaseRootIds: [R1] });

        expect(errors).toStrictEqual([]);
        expect(value).not.toHaveProperty('attachedRootIds');
    });
});

