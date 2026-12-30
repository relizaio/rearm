import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { ApolloServer } from '@apollo/server';
import { buildASTSchema, GraphQLObjectType, isObjectType } from 'graphql';

// CBOM-3 architecture 4.4: parseCbomById with no database and no registry. Rows come from a stubbed
// repository (filtered by org as the repository filters them), the processed and the raw copy from a
// stubbed registry. Secret values are read from the fixtures and only checked for absence.
const reg = vi.hoisted(() => ({
    rows: [] as any[],
    processed: new Map<string, any>(),
    raw: new Map<string, any>(),
    rawFailure: null as null | 'missing' | 'digest'
}));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, runQuery: vi.fn(async () => ({ rows: [] })) };
});
vi.mock('../../src/bomRepository', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        allBomsBySerialNumber: vi.fn(async (serial: string, org: string) => {
            const bare = serial.replace('urn:uuid:', '');
            return reg.rows.filter((r) => r.organization === org && r.meta.serialNumber.replace('urn:uuid:', '') === bare);
        })
    };
});
vi.mock('../../src/services/oci', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        fetchProcessedBomWithRetry: vi.fn(async (row: any) => structuredClone(reg.processed.get(row.uuid))),
        fetchFromOci: vi.fn(async (tag: string) => {
            const errors = await import('../../src/types/errors');
            if (reg.rawFailure === 'digest') throw new errors.DigestValidationError('digest mismatch', tag);
            const uuid = tag.replace(/-raw$/, '');
            if (reg.rawFailure === null && tag.endsWith('-raw') && reg.raw.has(uuid)) return structuredClone(reg.raw.get(uuid));
            throw new errors.OciNotFoundError('not found', tag);
        })
    };
});

import typeDefs from '../../src/schema.graphql';
import bomResolvers from '../../src/bomResolver';
import { parseCbomById, MAX_SECRET_PATHS } from '../../src/services/bom/bomCrudService';
import { fetchFromOci } from '../../src/services/oci';
import { BomNotFoundError, ERROR_CODES } from '../../src/types/errors';
import { CbomSecretRule, CbomSecretScanSource } from '../../src/types/enums';
import { logger } from '../../src/logger';
import { CBOM_PARSER_VERSION } from '../../src/services/cbom/cbomParser';
import { readFixture, ingested, allComponents, NESTED } from './cbomFixtureSupport';

const SERIAL = 'urn:uuid:cb03c0de-0000-4000-8000-000000000003';
const ORG = '00000000-0000-4000-8000-0000000c0b03';
const OTHER_ORG = '00000000-0000-4000-8000-0000000c0b04';
const UUID_V1 = 'cb03c0de-aaaa-4bbb-8ccc-000000000001';
const UUID_V2 = 'cb03c0de-aaaa-4bbb-8ccc-000000000002';

function row(uuid: string, version: number, extra: any = {}): any {
    return {
        uuid, organization: ORG, created_date: new Date('2026-12-01T10:00:00Z'), source_format: 'CYCLONEDX',
        meta: { serialNumber: SERIAL, bomVersion: version, rawOciRepositoryName: 'repo-a', originalFileDigest: 'raw-digest' },
        bom: { ociRepositoryName: 'repo-a' },
        ...extra
    };
}

function secretValues(doc: any): string[] {
    return allComponents(doc)
        .map((c) => c.cryptoProperties?.relatedCryptoMaterialProperties?.value)
        .filter((v) => typeof v === 'string' && v !== '');
}

const logSpies: any[] = [];
beforeEach(() => {
    reg.rows = [];
    reg.processed.clear();
    reg.raw.clear();
    reg.rawFailure = null;
    vi.mocked(fetchFromOci).mockClear();
    for (const level of ['trace', 'debug', 'info', 'warn', 'error', 'fatal'] as const) logSpies.push(vi.spyOn(logger, level));
});
afterEach(() => {
    while (logSpies.length) logSpies.pop().mockRestore();
});

function loggedText(): string {
    return logSpies.flatMap((s) => s.mock.calls).map((args: any[]) => {
        try { return JSON.stringify(args); } catch { return String(args); }
    }).join('\n');
}

describe('the version is named and the org scopes the row (4.4 case 1)', () => {
    it('version 1 and 2 parse their own documents; an unknown version and another org are not found', async () => {
        const nested = await ingested(readFixture(NESTED));
        const single = await ingested({
            bomFormat: 'CycloneDX', specVersion: '1.6', version: 2, serialNumber: SERIAL,
            metadata: { component: { type: 'application', name: 'v2', version: '2.0.0', 'bom-ref': 'v2' } },
            components: [{ type: 'cryptographic-asset', name: 'SHA-256', 'bom-ref': 'h', cryptoProperties: { assetType: 'algorithm', algorithmProperties: { primitive: 'hash' } } }]
        });
        reg.rows = [row(UUID_V1, 1), row(UUID_V2, 2)];
        reg.processed.set(UUID_V1, nested);
        reg.processed.set(UUID_V2, single);

        const v1 = await parseCbomById(SERIAL, ORG, 1);
        const v2 = await parseCbomById(SERIAL.replace('urn:uuid:', ''), ORG, 2);
        expect([v1.bomVersion, v1.cryptoAssetCount, v1.assets.length]).toStrictEqual([1, 10, 9]);
        expect([v2.bomVersion, v2.cryptoAssetCount, v2.assets.length]).toStrictEqual([2, 1, 1]);
        await expect(parseCbomById(SERIAL, ORG, 3)).rejects.toBeInstanceOf(BomNotFoundError);
        await expect(parseCbomById(SERIAL, OTHER_ORG, 1)).rejects.toBeInstanceOf(BomNotFoundError);

        const Q = (bomResolvers as any).Query;
        const err: any = await Q.parseCbomById(null, { id: SERIAL, org: OTHER_ORG, version: 1 }).catch((e: any) => e);
        expect(err.extensions.code).toBe(ERROR_CODES.BOM_NOT_FOUND);
    });
});

describe('which copy the secret report is about (4.4 case 2)', () => {
    async function storeSecretRow(extra: any = {}): Promise<{ raw: any; processed: any }> {
        const raw = readFixture('secret/secret-value.cdx.json');
        raw.serialNumber = SERIAL;
        const processed = await ingested(raw);
        // The processed copy lacks the secret: as if processing had dropped the component.
        processed.components = processed.components.filter((c: any) => c['bom-ref'] !== 'crypto/material/private-key');
        reg.rows = [row(UUID_V1, 1, extra)];
        reg.processed.set(UUID_V1, processed);
        reg.raw.set(UUID_V1, raw);
        return { raw, processed };
    }

    it('the raw copy holds a secret the processed copy lacks: source RAW with the raw pointer', async () => {
        const { raw } = await storeSecretRow();
        const out = await parseCbomById(SERIAL, ORG, 1);
        expect(out.secretMaterial.source).toBe(CbomSecretScanSource.RAW);
        expect(out.secretMaterial.paths[0]).toStrictEqual({ pointer: '/components/0/cryptoProperties/relatedCryptoMaterialProperties/value', rule: CbomSecretRule.TYPE_VALUE });
        expect(out.secretMaterial.total).toBe(8);
        const text = JSON.stringify(out) + '\n' + loggedText();
        for (const v of secretValues(raw)) expect(text.includes(v), 'a value of secret/secret-value.cdx.json in the answer or the log').toBe(false);
    });

    for (const failure of ['missing', 'digest'] as const) {
        it(`a raw fetch that fails (${failure}): source PROCESSED, the parse answers, no document or value in the log`, async () => {
            const { raw } = await storeSecretRow();
            reg.rawFailure = failure;
            const out = await parseCbomById(SERIAL, ORG, 1);
            expect(out.secretMaterial.source).toBe(CbomSecretScanSource.PROCESSED);
            expect(out.secretMaterial.total).toBe(7);
            expect(out.cryptoAssetCount).toBe(7);
            expect(fetchFromOci).toHaveBeenCalled();
            const logged = loggedText();
            for (const v of secretValues(raw)) expect(logged.includes(v), 'a value of secret/secret-value.cdx.json in the log').toBe(false);
            expect(logged).not.toContain('sample private key');
            expect(logged).not.toContain('relatedCryptoMaterialProperties');
        });
    }

    it('an SPDX-sourced row: no raw fetch, source PROCESSED', async () => {
        await storeSecretRow({ source_format: 'SPDX', source_spdx_uuid: 'cb03c0de-5bd0-4000-8000-000000000003' });
        const out = await parseCbomById(SERIAL, ORG, 1);
        expect(out.secretMaterial.source).toBe(CbomSecretScanSource.PROCESSED);
        expect(fetchFromOci).not.toHaveBeenCalled();
    });
});

describe('the report is capped (4.4 case 3)', () => {
    it('more than 200 secret strings: 200 paths, the full total, truncated', async () => {
        const value = readFixture('secret/secret-value.cdx.json').components[0].cryptoProperties.relatedCryptoMaterialProperties.value;
        const components = Array.from({ length: 205 }, (_, i) => ({
            type: 'cryptographic-asset', name: `k${i}`, 'bom-ref': `k${i}`,
            cryptoProperties: { assetType: 'related-crypto-material', relatedCryptoMaterialProperties: { type: 'secret-key', value } }
        }));
        const doc = { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, serialNumber: SERIAL, components };
        reg.rows = [row(UUID_V1, 1, { source_spdx_uuid: 'cb03c0de-5bd0-4000-8000-000000000003' })];
        reg.processed.set(UUID_V1, doc);
        const out = await parseCbomById(SERIAL, ORG, 1);
        expect(out.secretMaterial.paths).toHaveLength(MAX_SECRET_PATHS);
        expect(out.secretMaterial.total).toBe(205);
        expect(out.secretMaterial.truncated).toBe(true);
        expect(JSON.stringify(out)).not.toContain(value);
    });
});

describe('through the schema (4.4 case 4)', () => {
    const QUERY = `query($id: ID!, $org: ID!, $version: Int!) { parseCbomById(id: $id, org: $org, version: $version) {
        parserVersion status bomVersion specVersion cryptoAssetCount otherComponentCount assetTotal assetsTruncated
        unresolvedRefCount producerKind producers { name version }
        secretMaterial { source total truncated paths { pointer rule } }
        assets { identityKey assetType rawName displayName oid bomRefs componentCount scope usages
            occurrences { location line usage scope } occurrenceTotal occurrencesTruncated usedBy usedByTotal
            toolVerdicts { name value }
            algorithm { canonicalName family primitive parameterSetIdentifier curve mode padding cryptoFunctions classicalSecurityLevel nistQuantumSecurityLevel }
            certificate { subjectName issuerName notValidBefore notValidAfter signatureAlgorithm subjectPublicKey format selfSigned }
            protocol { type version cipherSuites { name algorithms } relatedAssets }
            material { type size state format expirationDate algorithm securedByMechanism securedByAlgorithm } } } }`;

    it('returns parserVersion 1 and every field for the nested sample', async () => {
        reg.rows = [row(UUID_V1, 1)];
        const nested = await ingested(readFixture(NESTED));
        reg.processed.set(UUID_V1, nested);
        reg.raw.set(UUID_V1, readFixture(NESTED));
        const direct = await parseCbomById(SERIAL, ORG, 1);

        const server = new ApolloServer({ typeDefs, resolvers: bomResolvers as any });
        const res: any = await server.executeOperation({ query: QUERY, variables: { id: SERIAL, org: ORG, version: 1 } });
        expect(res.body.kind).toBe('single');
        const result = res.body.singleResult;
        expect(result.errors).toBeUndefined();
        const answer = result.data.parseCbomById;
        expect(answer.parserVersion).toBe(CBOM_PARSER_VERSION);
        expect(CBOM_PARSER_VERSION).toBe(1);
        expect(JSON.parse(JSON.stringify(answer))).toStrictEqual(JSON.parse(JSON.stringify(direct)));
        expect({ ...answer.secretMaterial }).toEqual({ source: 'RAW', total: 0, truncated: false, paths: [] });
        await server.stop();
    });

    it('the SDL has no field named value under any Cbom type but the tool verdict, and ParsedCbom has the 3.9 fields', () => {
        const schema = buildASTSchema(typeDefs);
        const cbomTypes = Object.values(schema.getTypeMap()).filter((t) => isObjectType(t) && (t.name.startsWith('Cbom') || t.name === 'ParsedCbom')) as GraphQLObjectType[];
        expect(cbomTypes.length).toBe(12);
        // CbomToolVerdict.value is the tool's verdict text (3.9 declares it); no other Cbom type has a value field.
        const withValue = cbomTypes.filter((t) => t.name !== 'CbomToolVerdict' && 'value' in t.getFields());
        expect(withValue.map((t) => t.name)).toStrictEqual([]);
        expect(Object.keys((schema.getType('CbomMaterial') as GraphQLObjectType).getFields())).not.toContain('value');
        const field = (schema.getQueryType() as any).getFields()['parseCbomById'];
        expect(field.args.map((a: any) => [a.name, String(a.type)])).toStrictEqual([['id', 'ID!'], ['org', 'ID!'], ['version', 'Int!']]);
        expect(String(field.type)).toBe('ParsedCbom!');
        expect(Object.keys((schema.getType('ParsedCbom') as GraphQLObjectType).getFields())).toStrictEqual([
            'parserVersion', 'status', 'bomVersion', 'specVersion', 'cryptoAssetCount', 'otherComponentCount', 'assetTotal',
            'assetsTruncated', 'unresolvedRefCount', 'producerKind', 'producers', 'assets', 'secretMaterial'
        ]);
    });
});
