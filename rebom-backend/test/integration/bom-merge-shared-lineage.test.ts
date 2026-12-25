import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';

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
// Every raw-copy read, counted: a merge whose contexts all equal the stored ones reads none.
const rawReads = vi.hoisted(() => ({ count: 0 }));
vi.mock('../../src/services/oci/rawBomResolver', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        resolveAndFetchRawBom: (...args: any[]) => {
            rawReads.count++;
            return actual.resolveAndFetchRawBom(...args);
        }
    };
});

import { PackageURL } from 'packageurl-js';
import * as BomService from '../../src/bomService';
import { addBomDetailed, AddDisposition } from '../../src/services/bom/bomAddService';
import validateBom from '../../src/validateBom';
import { pool } from '../../src/utils';
import { clearMockOciStorage } from '../../src/services/oci';
import { TEST_ORG_UUID, createTestRebomOptions, generateSerialNumber } from '../helpers';
import { FOLDED_ROOT_PROPERTY } from '../../src/services/bom/bomProcessingService';

/**
 * FDAW-510 (tests 8, 9, 10, 10b): one CycloneDX file uploaded for two release contexts of one
 * organization is stored once, with the first context's root; each release's merge gets its own root,
 * re-derived from the raw copy, equal to the merge a lone upload into a fresh organization gives.
 * Real storage path (mock OCI), real `rearm bomutils merge-boms`.
 */

const ORG_NAME = 'Shared Lineage Org';
const SECOND_ORG_UUID = '5100c0de-0000-4510-8000-0000000005b2';
const ROOT_HASH = 'ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb';
const HEX = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';
const PUBLISHER = 'Shared Publisher Inc';
const LIBS = ['a', 'b', 'c', 'd', 'e'];

/** The uploaded file: 5 components, a root with one SHA-256 hash (or none). */
function upload(serialNumber: string, rootHash = true): any {
    const libs = LIBS.map(n => ({ type: 'library', name: 'shared-lib-' + n, version: '1.0.0', purl: `pkg:npm/shared-lib-${n}@1.0.0`, 'bom-ref': `pkg:npm/shared-lib-${n}@1.0.0` }));
    const root: any = { type: 'application', name: 'generator-root', version: '9.0.0', purl: 'pkg:npm/generator-root@9.0.0', 'bom-ref': 'pkg:npm/generator-root@9.0.0' };
    if (rootHash) root.hashes = [{ alg: 'SHA-256', content: ROOT_HASH }];
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber, version: 1,
        metadata: { timestamp: '2026-12-20T10:00:00Z', component: root },
        components: libs,
        dependencies: [{ ref: root['bom-ref'], dependsOn: libs.map(l => l['bom-ref']) }, ...libs.map(l => ({ ref: l['bom-ref'], dependsOn: [] }))]
    };
}

const A = { name: 'key-test', version: '0.0.1', belongsTo: 'RELEASE', supplierName: ORG_NAME };
const B = { name: 'other', version: '1.0.0', belongsTo: 'RELEASE', supplierName: ORG_NAME };

/** The id rearm-saas sends for an upload (its internalBom.id): the serialNumber's uuid, the lineage. */
function lineage(serialNumber: string): string {
    return serialNumber.replace('urn:uuid:', '');
}

/** What rearm-saas sends as the upload context of a merge input (RebomUploadContexts). */
function ctx(c: any): any {
    return { group: ORG_NAME, stripBom: 'FALSE', ...c };
}

function allComponents(bom: any): any[] {
    const out: any[] = [];
    const visit = (c: any) => {
        if (!c || typeof c !== 'object') return;
        out.push(c);
        (c.components || []).forEach(visit);
    };
    visit(bom.metadata?.component);
    (bom.components || []).forEach(visit);
    return out;
}

/** A purl's qualifiers, keys lower-cased. */
function qualifiers(purl: string): Record<string, string> {
    const q: any = PackageURL.fromString(purl).qualifiers || {};
    return Object.fromEntries(Object.entries(q).map(([k, v]) => [k.toLowerCase(), String(v)]));
}

function property(list: any[] | undefined, name: string): any[] {
    return (list || []).filter((p: any) => p?.name === name);
}

/** A merged document without what differs between two stores of one merge: its serials and timestamps. */
function normalized(bom: any, serials: string[]): string {
    const copy = structuredClone(bom);
    delete copy.serialNumber;
    if (copy.metadata) delete copy.metadata.timestamp;
    let text = JSON.stringify(copy);
    for (const s of serials) text = text.split(s).join('<serial>');
    return text.replace(/urn:(uuid|cdx):[0-9a-f-]{36}/g, '<serial>').replace(/\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z/g, '<time>');
}

describe('one CycloneDX file in two release contexts of one organization (FDAW-510)', () => {
    const created: string[] = [];

    beforeEach(() => {
        clearMockOciStorage();
        rawReads.count = 0;
    });

    afterEach(async () => {
        vi.restoreAllMocks();
        if (created.length > 0) {
            await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created]);
            created.length = 0;
        }
    });

    async function store(doc: any, c: any, org = TEST_ORG_UUID): Promise<{ uuid: string, disposition: string }> {
        const out = await addBomDetailed({
            bomInput: { format: 'CYCLONEDX' as const, bom: structuredClone(doc), org, rebomOptions: createTestRebomOptions({ serialNumber: doc.serialNumber, group: ORG_NAME, ...c }) }
        });
        if (!created.includes(out.record.uuid)) created.push(out.record.uuid);
        return { uuid: out.record.uuid, disposition: out.disposition };
    }

    /** The component release merge as rearm-saas asks for it; returns the merged document as served and its serial. */
    async function merge(ids: string[], release: { name: string, version: string }, extra: any, org = TEST_ORG_UUID): Promise<{ bom: any, serial: string }> {
        const serialNumber = generateSerialNumber();
        const record = await BomService.mergeAndStoreBoms(ids, {
            ...createTestRebomOptions({ serialNumber, group: ORG_NAME, name: release.name, version: release.version, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', mergeVersion: 27 }),
            ...extra
        }, org, BomService.addBom);
        created.push(record.uuid);
        return { bom: await BomService.findBomObjectById(record.uuid, org), serial: serialNumber };
    }

    it('test 8: the second release folds its own root; the first is unchanged; equal to a lone upload in another org', async () => {
        const serial = generateSerialNumber();
        const first = await store(upload(serial), A);
        const second = await store(upload(serial), B);
        expect(first.disposition).toBe(AddDisposition.CREATED);
        expect(second).toStrictEqual({ uuid: first.uuid, disposition: AddDisposition.EXISTING });

        const mergeA = await merge([lineage(serial)], A, { releaseRootIds: [lineage(serial)], inputContexts: [{ id: lineage(serial), context: ctx(A) }] });
        const plainA = await merge([lineage(serial)], A, { releaseRootIds: [lineage(serial)] });
        expect(rawReads.count).toBe(0);
        expect(normalized(mergeA.bom, [mergeA.serial])).toBe(normalized(plainA.bom, [plainA.serial]));

        const mergeB = await merge([lineage(serial)], B, { releaseRootIds: [lineage(serial)], inputContexts: [{ id: lineage(serial), context: ctx(B) }] });
        expect(rawReads.count).toBe(1);
        const root = mergeB.bom.metadata.component;
        expect([root.name, root.version]).toStrictEqual(['other', '1.0.0']);
        expect(property(root.properties, FOLDED_ROOT_PROPERTY)).toHaveLength(1);
        expect(root.hashes).toContainEqual({ alg: 'SHA-256', content: ROOT_HASH });
        expect(allComponents(mergeB.bom).filter(c => c.name === 'key-test')).toStrictEqual([]);
        expect(JSON.stringify(mergeB.bom)).not.toContain('key-test');
        expect(mergeB.bom.components).toHaveLength(5);
        await expect(validateBom(mergeB.bom)).resolves.toBeTruthy();

        // Before the fix: the same merge without the context keeps the first release's root beside the merged root.
        const unbound = await merge([lineage(serial)], B, { releaseRootIds: [lineage(serial)] });
        expect(allComponents(unbound.bom).filter(c => c.name === 'key-test')).toHaveLength(1);
        expect(unbound.bom.components).toHaveLength(6);

        await store(upload(serial), B, SECOND_ORG_UUID);
        const lone = await merge([lineage(serial)], B, { releaseRootIds: [lineage(serial)] }, SECOND_ORG_UUID);
        expect(normalized(mergeB.bom, [mergeB.serial])).toBe(normalized(lone.bom, [lone.serial]));
    });

    it('test 9: the same component in two releases: the second release folds its root', async () => {
        const serial = generateSerialNumber();
        await store(upload(serial), A);
        const A2 = { ...A, version: '0.0.2' };
        expect((await store(upload(serial), A2)).disposition).toBe(AddDisposition.EXISTING);

        const merged = await merge([lineage(serial)], A2, { releaseRootIds: [lineage(serial)], inputContexts: [{ id: lineage(serial), context: ctx(A2) }] });

        const root = merged.bom.metadata.component;
        expect([root.name, root.version]).toStrictEqual(['key-test', '0.0.2']);
        expect(property(root.properties, FOLDED_ROOT_PROPERTY)).toHaveLength(1);
        expect(root.hashes).toContainEqual({ alg: 'SHA-256', content: ROOT_HASH });
        expect(allComponents(merged.bom).filter(c => c.version === '0.0.1')).toStrictEqual([]);
        expect(merged.bom.components).toHaveLength(5);
    });

    it('test 10: a deliverable holder gets its own attached root: name, belongsTo, digest qualifier, supplier and hashes', async () => {
        const serial = generateSerialNumber();
        await store(upload(serial, false), A);
        const D = { name: 'other', version: '1.0.0', belongsTo: 'DELIVERABLE', hash: 'sha256:' + HEX, supplierName: PUBLISHER };
        expect((await store(upload(serial, false), D)).disposition).toBe(AddDisposition.EXISTING);

        const merged = await merge([lineage(serial)], { name: 'other', version: '1.0.0' }, { attachedRootIds: [lineage(serial)], inputContexts: [{ id: lineage(serial), context: ctx(D) }] });

        const attached = merged.bom.components.filter((c: any) => typeof c.purl === 'string' && qualifiers(c.purl).belongsto !== undefined);
        expect(attached).toHaveLength(1);
        expect(attached[0].name).toBe('other');
        expect(qualifiers(attached[0].purl)).toMatchObject({ belongsto: 'DELIVERABLE', hash: 'sha256:' + HEX });
        expect(attached[0].supplier).toStrictEqual({ name: PUBLISHER });
        expect(attached[0].hashes).toStrictEqual([{ alg: 'SHA-256', content: HEX }]);
        expect(JSON.stringify(merged.bom)).not.toContain('key-test');
        expect(rawReads.count).toBe(1);
    });

    it('test 10 variant: a deliverable uploaded with the bare hex and merged with sha256:<hex> is not rebound', async () => {
        const serial = generateSerialNumber();
        const R1 = { name: 'key-test', version: '0.0.1' };
        await store(upload(serial, false), { ...R1, belongsTo: 'DELIVERABLE', hash: HEX, supplierName: PUBLISHER });

        const withContext = await merge([lineage(serial)], R1, { attachedRootIds: [lineage(serial)], inputContexts: [{ id: lineage(serial), context: ctx({ ...R1, belongsTo: 'DELIVERABLE', hash: 'sha256:' + HEX, supplierName: PUBLISHER }) }] });
        const without = await merge([lineage(serial)], R1, { attachedRootIds: [lineage(serial)] });

        expect(rawReads.count).toBe(0);
        expect(normalized(withContext.bom, [withContext.serial])).toBe(normalized(without.bom, [without.serial]));
    });

    it('test 10b (F-2): one release holding one file as deliverable first, then as its release SBOM, folds it as when the release upload came first', async () => {
        const R = { name: 'key-test', version: '0.0.1' };
        const asDeliverable = { ...R, belongsTo: 'DELIVERABLE', hash: 'sha256:' + HEX, supplierName: ORG_NAME };
        const asRelease = { ...R, belongsTo: 'RELEASE', supplierName: ORG_NAME };
        const lists = (serial: string) => ({ releaseRootIds: [lineage(serial)], attachedRootIds: [lineage(serial)], inputContexts: [{ id: lineage(serial), context: ctx(asRelease) }] });

        const serial = generateSerialNumber();
        await store(upload(serial), asDeliverable);
        expect((await store(upload(serial), asRelease)).disposition).toBe(AddDisposition.EXISTING);
        const merged = await merge([lineage(serial)], R, lists(serial));

        const root = merged.bom.metadata.component;
        expect(property(root.properties, FOLDED_ROOT_PROPERTY)).toHaveLength(1);
        expect(root.hashes).toContainEqual({ alg: 'SHA-256', content: ROOT_HASH });
        expect(merged.bom.components.filter((c: any) => c.name === 'key-test' || c.name === 'generator-root')).toStrictEqual([]);
        expect(merged.bom.components).toHaveLength(5);
        expect(rawReads.count).toBe(1);

        await store(upload(serial), asRelease, SECOND_ORG_UUID);
        expect((await store(upload(serial), asDeliverable, SECOND_ORG_UUID)).disposition).toBe(AddDisposition.EXISTING);
        const releaseFirst = await merge([lineage(serial)], R, lists(serial), SECOND_ORG_UUID);

        expect(rawReads.count).toBe(1);
        expect(normalized(merged.bom, [merged.serial])).toBe(normalized(releaseFirst.bom, [releaseFirst.serial]));
    });
});
