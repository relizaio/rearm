import { describe, it, expect, beforeAll, afterAll, afterEach, vi } from 'vitest';
import * as http from 'node:http';
import Module from 'node:module';
import { AddressInfo } from 'node:net';

// Mock integrationRepository before importing bomService (table may not exist in test DB)
vi.mock('../../src/integrationRepository', () => ({
    findIntegrationByTypeAndOrg: vi.fn().mockResolvedValue(null),
    upsertIntegration: vi.fn(),
    createSecret: vi.fn(),
    findSecretById: vi.fn(),
    updateSecret: vi.fn(),
    deleteSecret: vi.fn(),
    deleteIntegration: vi.fn(),
}));

import * as BomService from '../../src/bomService';
import * as BomRepository from '../../src/bomRepository';
import * as BomLineageRepository from '../../src/bomLineageRepository';
import { pool, withTransaction } from '../../src/utils';
import { logger } from '../../src/logger';
import { COMPONENT_RULE_VERSION, walkComponents } from '../../src/services/bom/bomComponentExtractor';
import { enrichCycloneDxBom } from '../../src/services/bom/bomProcessingService';
import { mergeBomObjects } from '../../src/services/bom/bomMergeService';
import resolvers from '../../src/bomResolver';
import * as oci from '../../src/services/oci';
import { BomVersionConflictError } from '../../src/types/errors';
import { TEST_ORG_UUID, createTestRebomOptions, generateSerialNumber } from '../helpers';

/**
 * SBOMs whose components hold components, through the real store: the upload, the list, the same file again, the limits,
 * the merge with the real `rearm bomutils merge-boms` and the enrichment with the real `rearm bomutils enrich`.
 */

const OTHER_ORG = '6890423f-2e70-4e92-9abc-3fbb8c9ddb97';

const lib = (name: string, held?: any[]) => {
    const purl = `pkg:npm/${name}@1.0.0`;
    return { type: 'library', name, version: '1.0.0', purl, 'bom-ref': purl, ...(held ? { components: held } : {}) };
};
function sbom(name: string, components: any[], { rootHolds, dependencies = [], version = 1, serialNumber = generateSerialNumber() }: any = {}): any {
    const purl = `pkg:npm/${name}@1.0.0`;
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber, version,
        metadata: { timestamp: '2026-10-07T00:00:00Z', component: { type: 'application', name, version: '1.0.0', purl, 'bom-ref': purl, ...(rootHolds ? { components: rootHolds } : {}) } },
        components, dependencies
    };
}
function chain(levels: number): any {
    let component: any = lib('last');
    for (let i = levels - 1; i > 0; i--) component = lib(`level-${i}`, [component]);
    return component;
}

const created: string[] = [];
async function upload(bom: any, org = TEST_ORG_UUID) {
    const record = await BomService.addBom({
        bomInput: {
            format: 'CYCLONEDX' as const, bom: structuredClone(bom), org,
            rebomOptions: createTestRebomOptions({ serialNumber: bom.serialNumber, name: bom.metadata.component.name, version: '1.0.0' })
        }
    } as any);
    created.push(record.uuid);
    return record;
}
const rowOf = async (uuid: string) => (await pool.query('SELECT * FROM rebom.boms WHERE uuid = $1', [uuid])).rows[0];
const setDigest = (uuid: string, digest: string) =>
    pool.query(`UPDATE rebom.boms SET meta = jsonb_set(meta, '{bomDigest}', to_jsonb($2::text)) WHERE uuid = $1`, [uuid, digest]);
const listed = async (uuid: string, org = TEST_ORG_UUID) => (await BomService.parseBomById(uuid, org)).components.map((c) => c.canonicalPurl.replace(/^pkg:npm\/(.*)@1\.0\.0$/, '$1'));
/** Stands for the digest of a rule that read the top level only. */
const EARLIER_DIGEST = 'e'.repeat(64);

afterEach(async () => {
    vi.restoreAllMocks();
    await oci.clearMockOciStorage();
    await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created.splice(0)]);
});

describe('the upload of an SBOM that nests components', () => {
    it('is listed at every level, with the number of the rule, under the digest the probe gives', async () => {
        const bom = sbom('up', [lib('a', [lib('b', [lib('c')])]), lib('d')], { rootHolds: [lib('e')] });
        const row = await upload(bom);

        expect(await listed(row.uuid)).toStrictEqual(['com.test/up', 'a', 'd', 'e', 'b', 'c']);
        const probed = structuredClone(bom);
        expect(row.meta.bomDigest).toBe(await BomService.computeBomDigestOnly('CYCLONEDX', probed));
        const answer: any = await (resolvers as any).Query.parseBomById(null, { id: row.uuid, org: TEST_ORG_UUID });
        expect(answer.componentRuleVersion).toBe(COMPONENT_RULE_VERSION);
        expect(COMPONENT_RULE_VERSION).toBe(1);
        expect((await rowOf(row.uuid)).meta).not.toHaveProperty('componentRuleVersion');
    });

    it('gets another digest when only a nested package differs', async () => {
        const serialNumber = generateSerialNumber();
        const first = await upload(sbom('v', [lib('a', [lib('b')])], { serialNumber }));
        const second = await upload(sbom('v', [lib('a', [lib('c')])], { serialNumber, version: 2 }));
        expect(second.uuid).not.toBe(first.uuid);
        expect(second.meta.bomDigest).not.toBe(first.meta.bomDigest);
    });

    it('takes no number of the component rule from the caller', async () => {
        const bom = sbom('claimed', [lib('a')]);
        const record: any = await BomService.addBom({
            bomInput: {
                format: 'CYCLONEDX' as const, bom, org: TEST_ORG_UUID,
                // An upload that claims to be a merge of the current rule.
                rebomOptions: { ...createTestRebomOptions({ serialNumber: bom.serialNumber, name: 'claimed', version: '1.0.0' }), componentRuleVersion: 7 }
            }
        } as any);
        created.push(record.uuid);
        expect((await rowOf(record.uuid)).meta).not.toHaveProperty('componentRuleVersion');
    });

    it('takes 32 levels and refuses 33 before anything is stored or pushed', async () => {
        const push = vi.spyOn(oci, 'pushToOci');
        const deep = sbom('deep', [chain(33)]);
        await expect(upload(deep)).rejects.toThrow('The SBOM nests components more than 32 levels deep. ReARM reads up to 32 levels.');
        expect(push).not.toHaveBeenCalled();
        expect((await pool.query(`SELECT 1 FROM rebom.boms WHERE meta->>'serialNumber' = $1`, [deep.serialNumber])).rows).toHaveLength(0);
        expect(await listed((await upload(sbom('fits', [chain(32)]))).uuid)).toHaveLength(33);
    });
});

describe('the same file again', () => {
    it('gives the row the digest of the current rule, and changes nothing else of it', async () => {
        const bom = sbom('again', [lib('a', [lib('b')])]);
        const row = await upload(bom);
        const digest = row.meta.bomDigest!;
        await setDigest(row.uuid, EARLIER_DIGEST);
        const before = await rowOf(row.uuid);
        const info = vi.spyOn(logger, 'info');

        const again: any = await upload(bom).catch((e) => e);

        expect(again.message).toBeUndefined();
        expect(again.uuid).toBe(row.uuid);
        expect(again.meta.bomDigest).toBe(digest);
        expect(await rowOf(row.uuid)).toStrictEqual({ ...before, meta: { ...before.meta, bomDigest: digest } });
        const lines = info.mock.calls.filter((c: any[]) => String(c[1]).startsWith('digest of a stored BOM replaced'));
        expect(lines.map((c: any[]) => c[0])).toStrictEqual([{ bomUuid: row.uuid, org: TEST_ORG_UUID, storedDigest: EARLIER_DIGEST, bomDigest: digest }]);
        expect((await upload(bom)).meta.bomDigest).toBe(digest);
    });

    it('gives a row that has no digest the one of the current rule', async () => {
        const bom = sbom('nodigest', [lib('a', [lib('b')])]);
        const row = await upload(bom);
        await pool.query(`UPDATE rebom.boms SET meta = meta - 'bomDigest' WHERE uuid = $1`, [row.uuid]);
        await upload(bom);
        expect((await rowOf(row.uuid)).meta.bomDigest).toBe(row.meta.bomDigest);
    });

    it('reads the newest version of the lineage under its lock', async () => {
        const serialNumber = generateSerialNumber();
        const one = sbom('locked', [lib('a', [lib('b')])], { serialNumber });
        const first = await upload(one);
        await setDigest(first.uuid, EARLIER_DIGEST);
        const lock = BomLineageRepository.lockLineage;
        // Version 2 is stored by another upload while this one waits for the lock.
        vi.spyOn(BomLineageRepository, 'lockLineage').mockImplementationOnce(async (client, org, key) => {
            await upload(sbom('locked', [lib('a', [lib('c')])], { serialNumber, version: 2 }));
            return lock(client, org, key);
        });

        expect(await upload(one).then(() => 'taken', (e) => e.message)).toContain('upload it with a version above 2.');
        expect((await rowOf(first.uuid)).meta.bomDigest).toBe(EARLIER_DIGEST);
    });

    it('reads a row for its own organization only', async () => {
        const row = await upload(sbom('mine', [lib('a')]));
        const of = (org: string) => withTransaction((client) => BomRepository.bomOfOrg(client, row.uuid, org));
        expect((await of(TEST_ORG_UUID))?.uuid).toBe(row.uuid);
        expect(await of(OTHER_ORG)).toBeUndefined();
    });

    it('never changes the row of a document without nesting', async () => {
        const bom = sbom('flat', [lib('a'), lib('b')]);
        const row = await upload(bom);
        await setDigest(row.uuid, EARLIER_DIGEST);
        const before = await rowOf(row.uuid);
        expect((await upload(bom)).meta.bomDigest).toBe(EARLIER_DIGEST);
        expect(await rowOf(row.uuid)).toStrictEqual(before);
    });

    it('never changes the row of another organization', async () => {
        const bom = sbom('orgs', [lib('a', [lib('b')])]);
        const row = await upload(bom);
        await setDigest(row.uuid, EARLIER_DIGEST);
        const other = await upload(bom, OTHER_ORG);
        await setDigest(other.uuid, EARLIER_DIGEST);

        await upload(bom, OTHER_ORG);

        expect((await rowOf(other.uuid)).meta.bomDigest).toBe(row.meta.bomDigest);
        expect((await rowOf(row.uuid)).meta.bomDigest).toBe(EARLIER_DIGEST);
        // The statement itself names the organization too.
        const none = await withTransaction((client) => BomRepository.replaceBomDigest(client, row.uuid, OTHER_ORG, EARLIER_DIGEST, 'f'.repeat(64)));
        expect(none).toBeUndefined();
        expect((await rowOf(row.uuid)).meta.bomDigest).toBe(EARLIER_DIGEST);
    });

    it('keeps what an enrichment writes between the read of the row and the change of its digest', async () => {
        const bom = sbom('race', [lib('a', [lib('b')])]);
        const row = await upload(bom);
        await setDigest(row.uuid, EARLIER_DIGEST);
        const lock = BomLineageRepository.lockLineage;
        vi.spyOn(BomLineageRepository, 'lockLineage').mockImplementation(async (client, org, key) => {
            await pool.query(`UPDATE rebom.boms SET meta = jsonb_set(meta, '{enrichmentStatus}', '"COMPLETED"') WHERE uuid = $1`, [row.uuid]);
            return lock(client, org, key);
        });

        const again = await upload(bom);

        expect(again.meta.enrichmentStatus).toBe('COMPLETED');
        expect((await rowOf(row.uuid)).meta).toMatchObject({ enrichmentStatus: 'COMPLETED', bomDigest: row.meta.bomDigest });
    });

    it('answers what is stored when another upload was first, and two at once agree', async () => {
        const bom = sbom('first', [lib('a', [lib('b')])]);
        const row = await upload(bom);
        await setDigest(row.uuid, EARLIER_DIGEST);
        const answers = await Promise.all([upload(bom), upload(bom), upload(bom)]);
        expect(answers.map((a) => a.meta.bomDigest)).toStrictEqual(Array(3).fill(row.meta.bomDigest));

        await setDigest(row.uuid, EARLIER_DIGEST);
        const lock = BomLineageRepository.lockLineage;
        vi.spyOn(BomLineageRepository, 'lockLineage').mockImplementation(async (client, org, key) => {
            await setDigest(row.uuid, 'd'.repeat(64));
            return lock(client, org, key);
        });
        expect((await upload(bom)).meta.bomDigest).toBe('d'.repeat(64));
    });

    it('refuses an older version whose digest is of an earlier rule, by version numbers only', async () => {
        const serialNumber = generateSerialNumber();
        const one = sbom('old', [lib('a', [lib('b')])], { serialNumber });
        const first = await upload(one);
        const second = await upload(sbom('old', [lib('a', [lib('c')])], { serialNumber, version: 2 }));
        // As stored by the current rule, the older version is answered like any stored file.
        expect(await upload(one).then((r) => r.uuid, (e) => e.message)).toBe(first.uuid);
        await setDigest(first.uuid, EARLIER_DIGEST);

        const refusal: any = await upload(one).catch((e) => e);

        expect(refusal).toBeInstanceOf(BomVersionConflictError);
        expect(refusal).toMatchObject({ serialNumber, storedVersion: 2, newVersion: 1, existingUuid: first.uuid });
        expect(refusal.message).toBe('This SBOM is stored as version 1, and version 2 is stored too, so version 1 is not read again. '
            + 'Make the SBOM again with its tool, or upload it with a version above 2.');
        expect((await rowOf(first.uuid)).meta.bomDigest).toBe(EARLIER_DIGEST);
        expect((await rowOf(second.uuid)).meta.bomDigest).toBe(second.meta.bomDigest);
    });

    it('still answers an older version without nesting', async () => {
        const serialNumber = generateSerialNumber();
        const one = sbom('oldflat', [lib('a')], { serialNumber });
        const first = await upload(one);
        await upload(sbom('oldflat', [lib('b')], { serialNumber, version: 2 }));
        await setDigest(first.uuid, EARLIER_DIGEST);
        expect((await upload(one)).uuid).toBe(first.uuid);
    });
});

describe('a stored document deeper than 64 levels', () => {
    it.each(['parseBomById', 'bomByIdCsv', 'bomByIdExcel'])('%s refuses it and logs its row once', async (query) => {
        const row = await upload(sbom('stored-deep', [lib('a', [lib('b')])]));
        vi.spyOn(oci, 'fetchProcessedBomWithRetry').mockResolvedValue(sbom('stored-deep', [chain(65)]));
        const error = vi.spyOn(logger, 'error');

        await expect((resolvers as any).Query[query](null, { id: row.uuid, org: TEST_ORG_UUID })).rejects.toThrow('The stored SBOM nests components more than 64 levels deep');

        const lines = error.mock.calls.filter((c: any[]) => String(c[1]).includes('nests components too deep'));
        expect(lines.map((c: any[]) => c[0])).toStrictEqual([{ bomUuid: row.uuid, maxLevel: 64 }]);
    });
});

describe('a raw stored document deeper than 64 levels', () => {
    it.each(['rawBomIdCsv', 'rawBomIdExcel'])('%s refuses it and logs its row once', async (query) => {
        const bom = sbom('raw-deep', [lib('a', [lib('b')])]);
        const row = await upload(bom);
        // The reader of the raw document loads two modules with require(), which finds no TypeScript file here; this
        // format of a native CycloneDX row uses neither of them.
        const load = (Module as any)._load;
        vi.spyOn(Module as any, '_load').mockImplementation((...args: any[]) =>
            args[0] === '../oci/ociService' || args[0] === '../../spdxRepository' ? {} : load.apply(Module, args));
        vi.spyOn(oci, 'resolveAndFetchRawBom').mockResolvedValue(sbom('raw-deep', [chain(65)]));
        const error = vi.spyOn(logger, 'error');

        const answer = await (resolvers as any).Query[query](null, { id: bom.serialNumber, org: TEST_ORG_UUID })
            .then(() => 'read', (e: any) => e.message);
        expect(answer).toContain('nests components more than 64 levels deep');

        const lines = error.mock.calls.filter((c: any[]) => String(c[1]).includes('nests components too deep'));
        expect(lines.map((c: any[]) => c[0])).toStrictEqual([{ bomUuid: row.uuid, maxLevel: 64 }]);
    });
});

describe('the merge of SBOMs that nest components', () => {
    async function merge(boms: any[], structure: string) {
        const ids: string[] = [];
        for (const bom of boms) ids.push((await upload(bom)).uuid);
        const record: any = await BomService.mergeAndStoreBoms(ids, createTestRebomOptions({
            serialNumber: generateSerialNumber(), name: 'product', version: '9.0.0', structure, rootComponentMergeMode: 'PRESERVE_UNDER_NEW_ROOT', mergeVersion: 23
        }), TEST_ORG_UUID, BomService.addBom);
        created.push(record.uuid);
        const bom: any = await BomService.findBomObjectById(record.uuid, TEST_ORG_UUID);
        const entries = walkComponents(bom);
        const refs = new Set(entries.map((e) => e.component['bom-ref']));
        const dangling = bom.dependencies.flatMap((d: any) => [d.ref, ...(d.dependsOn ?? [])]).filter((ref: string) => !refs.has(ref));
        return { record, bom, dangling, names: entries.filter((e) => !e.isRoot).map((e) => e.component.name), holderOf: (name: string) => entries.find((e) => e.component.name === name)?.holder?.component.name ?? null, deepest: Math.max(...entries.map((e) => e.level)) };
    }
    const both = ['FLAT', 'HIERARCHICAL'];
    const edge = (ref: string, on: string) => ({ ref: `pkg:npm/${ref}@1.0.0`, dependsOn: [`pkg:npm/${on}@1.0.0`] });
    const plain = () => sbom('one', [lib('shared', [lib('x1')])], { dependencies: [edge('one', 'shared'), edge('shared', 'x1')] });
    const holding = () => sbom('two', [lib('shared', [lib('x2', [lib('x3')])])], { dependencies: [edge('two', 'shared'), edge('shared', 'x2'), edge('x2', 'x3')] });

    it.each(both.flatMap((s) => [[s, 'in one order', () => [plain(), holding()]], [s, 'in the other', () => [holding(), plain()]]] as const))(
        '%s, two inputs with one package, %s: what each copy holds is there, and its references resolve', async (structure, _order, inputs) => {
            const { names, bom, dangling, holderOf } = await merge(inputs(), structure);
            expect(names).toEqual(expect.arrayContaining(['shared', 'x1', 'x2', 'x3']));
            expect(names.filter((n) => n === 'shared')).toHaveLength(1);
            expect(['x1', 'x2', 'x3'].map(holderOf)).toStrictEqual(['shared', 'shared', 'x2']);
            expect(dangling).toStrictEqual([]);
            expect(bom.dependencies).toContainEqual(edge('x2', 'x3'));
        });

    it.each(both)('%s, one input with two copies of a package: what the second holds is there', async (structure) => {
        const second = { ...lib('twice', [lib('x')]), 'bom-ref': 'second' };
        const { names, dangling } = await merge([sbom('copies', [lib('twice'), second])], structure);
        expect(names).toEqual(expect.arrayContaining(['twice', 'x']));
        expect(dangling).toStrictEqual([]);
    });

    it.each(both)('%s, an input whose root holds packages: they are there', async (structure) => {
        const { names, dangling, bom } = await merge([sbom('holder', [lib('a')], { rootHolds: [lib('x', [lib('y')])], dependencies: [edge('holder', 'x'), edge('x', 'y')] }), sbom('beside', [lib('b')])], structure);
        expect(names).toEqual(expect.arrayContaining(['a', 'b', 'x', 'y']));
        expect(dangling).toStrictEqual([]);
        expect(bom.dependencies).toContainEqual(edge('x', 'y'));
    });

    it.each(both)('%s, equal nested entries of two inputs without a bom-ref: the merge is valid', async (structure) => {
        const plainEntry = { type: 'library', name: 'same', version: '1' };
        const merged = merge([sbom('e1', [lib('shared', [plainEntry])]), sbom('e2', [lib('shared', [plainEntry])], { rootHolds: [plainEntry] })], structure);
        expect(await merged.then(() => 'merged', (e) => e.message)).toBe('merged');
        const { names } = await merged;
        expect(names).toContain('same');
    });

    it.each(both)('%s, equal nested entries with an empty name, which get no bom-ref: the merge is valid', async (structure) => {
        const nameless = { type: 'library', name: '' };
        const merged = merge([sbom('n1', [lib('shared', [nameless])]), sbom('n2', [lib('other', [lib('shared', [nameless])])])], structure);
        expect(await merged.then(() => 'merged', (e) => e.message)).toBe('merged');
        expect(walkComponents((await merged).bom).filter((e) => e.component.name === '')).toHaveLength(1);
    });

    it.each(both)('%s, two packages under one bom-ref: both are there', async (structure) => {
        const line = (name: string) => ({ ...lib(name), 'bom-ref': 'requirements-L1' });
        const { names, dangling } = await merge([sbom('p1', [lib('h1', [line('left')])]), sbom('p2', [lib('h2', [line('right')])])], structure);
        expect(names).toEqual(expect.arrayContaining(['left', 'right']));
        expect(dangling).toStrictEqual([]);
    });

    it('FLAT, components without a purl that differ in group or CPE: all are there, an equal one once', async () => {
        const entry = (ref: string, extra: any = {}) => ({ type: 'library', name: 'n', version: '1', 'bom-ref': ref, ...extra });
        const wrapper = (held: any[]) => ({ type: 'application', name: 'wrapper', components: held });
        const cpe = 'cpe:2.3:a:vendor:n:1:*:*:*:*:*:*:*';
        const { bom } = await merge([sbom('g', [], { rootHolds: [wrapper([entry('one')])] }), sbom('h', [entry('two', { group: 'g' }), lib('z')]), sbom('i', [entry('three', { cpe })]), sbom('j', [entry('four', { cpe })])], 'FLAT');
        const found = walkComponents(bom).map((e) => e.component).filter((c) => c.name === 'n');
        expect(found.map((c) => [c.group ?? null, c.cpe ?? null]).sort()).toStrictEqual([['g', null], [null, cpe], [null, null]].sort());
    });

    it.each(both)('%s, three chains that hang on one another: every package is there, no level is above 64', async (structure) => {
        // Each chain begins with a copy of the last component of the one before.
        const components = [0, 1, 2].map((i) => {
            let c: any = lib(`end-${i}`);
            for (let level = 30; level > 1; level--) c = lib(`c${i}-${level}`, [c]);
            return lib(`wrap-${i}`, [i === 0 ? c : { ...lib(`end-${i - 1}`), 'bom-ref': `pkg:npm/end-${i - 1}@1.0.0`, components: [c] }]);
        });
        const wanted = new Set(walkComponents({ components }).map((e) => e.component.name));
        // One document has each bom-ref once, so the chains come from three inputs.
        const merged = merge(components.map((c, i) => sbom(`chain-${i}`, [c])), structure);
        expect(await merged.then(() => 'merged', (e) => e.message)).toBe('merged');
        const { names, deepest } = await merged;
        expect([...wanted].filter((name) => !names.includes(name))).toStrictEqual([]);
        expect(deepest).toBe(64);
    });

    it.each(both)('%s, inputs without a root: what they hold is there', async (structure) => {
        const rootless = (held: any[]) => ({ ...sbom('none', [lib('shared', held)]), metadata: {} });
        const bom = await mergeBomObjects([rootless([lib('x')]), sbom('rooted', [lib('a')]), rootless([lib('y')])],
            createTestRebomOptions({ name: 'product', version: '9.0.0', structure, rootComponentMergeMode: 'PRESERVE_UNDER_NEW_ROOT' }));
        const entries = walkComponents(bom);
        expect(entries.map((e) => e.component.name)).toEqual(expect.arrayContaining(['rooted', 'a', 'shared', 'x', 'y']));
        expect(entries.find((e) => e.component.name === 'a')!.holder?.component.name ?? null).toBe(structure === 'FLAT' ? null : 'rooted');
    });

    it('stores the number of the component rule with a merge and gives it beside the merge version', async () => {
        const { record } = await merge([plain()], 'FLAT');
        expect(record.meta.componentRuleVersion).toBe(1);
        expect((await rowOf(record.uuid)).meta).toMatchObject({ componentRuleVersion: 1, mergeVersion: 23 });
        expect(await BomService.bomMetadataById(record.uuid, TEST_ORG_UUID)).toMatchObject({ componentRuleVersion: 1 });
    });

    it('has a row for each component of the merge in the CSV', async () => {
        const { record, names } = await merge([plain(), holding()], 'HIERARCHICAL');
        const csv: string = await (resolvers as any).Query.bomByIdCsv(null, { id: record.uuid, org: TEST_ORG_UUID });
        expect(csv.split('\n').slice(1).map((line) => line.split(',')[0])).toStrictEqual(names);
    });
});

describe('the enrichment of an SBOM that nests components', () => {
    const asked: string[] = [];
    let server: http.Server;
    let uri: string;

    beforeAll(async () => {
        server = http.createServer((req, res) => {
            let body = '';
            req.on('data', (part) => { body += part; });
            req.on('end', () => {
                const purls: string[] = JSON.parse(`[${/purls: \[(.*?)\]\)/s.exec(JSON.parse(body).query)![1]}]`);
                asked.push(...purls);
                res.setHeader('Content-Type', 'application/json');
                res.end(JSON.stringify({ data: { enrichBatch: purls.map((purl) => ({ type: 'library', name: purl, purl, licenses: [{ license: { id: 'MIT' } }] })) } }));
            });
        });
        await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()));
        uri = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
    });
    afterAll(async () => { await new Promise<void>((resolve) => server.close(() => resolve())); });

    it('asks for every component once and puts the licenses where the components are', async () => {
        const bom = sbom('en', [lib('a', [lib('b', [lib('c')])]), lib('d')], { rootHolds: [lib('e')] });
        const result = await enrichCycloneDxBom(bom, uri, '', []);

        expect(result.error).toBeUndefined();
        expect(asked.sort()).toStrictEqual(['a', 'b', 'c', 'd', 'e'].map((name) => `pkg:npm/${name}@1.0.0`));
        const shape = (document: any) => walkComponents(document).map((e) => [e.component.name, e.level, e.holder?.component.name]);
        expect(shape(result.enrichedBom)).toStrictEqual(shape(bom));
        for (const { component, isRoot } of walkComponents(result.enrichedBom)) {
            if (!isRoot) expect(component.licenses, component.name).toStrictEqual([{ license: { id: 'MIT' } }]);
        }
    });
});
