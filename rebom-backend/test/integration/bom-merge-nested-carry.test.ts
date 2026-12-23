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

import * as BomService from '../../src/bomService';
import validateBom from '../../src/validateBom';
import { pool } from '../../src/utils';
import { clearMockOciStorage } from '../../src/services/oci';
import { TEST_ORG_UUID, generateSerialNumber } from '../helpers';
import { DANGLING_REFS_DROPPED_PROPERTY, NODES_REKEYED_PROPERTY } from '../../src/services/bom/bomProcessingService';
import {
    ORG, PRODUCT_ROOT, PRODUCT_LICENSE, releaseAttachedUpload, releaseUpload, productMergeRequest, storeUpload, storeMerge, Q, P
} from '../releaseNodeFacts.fixture';

/**
 * FDAW-428 T-14 (architecture 3.1-3.3, 3.7; FDAW-437): from rearm-cli 26.12.7 a FLAT merge keeps the
 * components nested in a folded duplicate, in either input order, with the folded copy's own
 * dependency entry. Stored and merged through BomService with the real pinned `rearm bomutils
 * merge-boms`, as the other bom-merge-* tests; the release mode FLATTEN_UNDER_NEW_ROOT unless a case
 * says otherwise. The security case: SCORE-66's re-key still reaches a node an unlisted input nests
 * under a component it shares with a listed input, when the carry moves it into the listed copy.
 */

const RELEASE_MERGE_VERSION = 24;
const D = 'pkg:npm/d@1';
const N1 = 'pkg:npm/n1@1';
const N2 = 'pkg:npm/n2@1';
const X = 'pkg:npm/x@1';
const Y = 'pkg:npm/y@1';
const LODASH = 'pkg:npm/lodash@1';
/** The purl rebom gives the root of an upload named d under the test org: the root case keys B's d by it. */
const D_ROOT = 'pkg:npm/facts%20org/d@1';

function lib(name: string, ref: string, purl: string, components?: any[]): any {
    return { type: 'library', name, version: '1', purl, 'bom-ref': ref, ...(components ? { components } : {}) };
}

function doc(rootName: string, rootRef: string, components: any[], dependencies: any[], rootPurl = `pkg:generic/${rootName}@1`, rootType = 'application'): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: generateSerialNumber(), version: 1,
        metadata: { component: { type: rootType, name: rootName, version: '1', purl: rootPurl, 'bom-ref': rootRef } },
        components,
        dependencies
    };
}

function property(list: any[] | undefined, name: string): any[] {
    return (list || []).filter((p: any) => p?.name === name);
}

function dangling(bom: any): any[] {
    return property(bom.metadata.properties, DANGLING_REFS_DROPPED_PROPERTY);
}

/** Every component at any depth, metadata.component first. */
function allComponents(bom: any): any[] {
    const out: any[] = [];
    const stack = [bom.metadata?.component, ...[...(bom.components || [])].reverse()];
    while (stack.length > 0) {
        const c = stack.shift();
        if (!c || typeof c !== 'object') continue;
        out.push(c);
        stack.unshift(...(c.components || []));
    }
    return out;
}

/** The one top-level component of `purl`. */
function top(bom: any, purl: string): any {
    const found = (bom.components || []).filter((c: any) => c.purl === purl);
    expect(found, purl).toHaveLength(1);
    return found[0];
}

function entry(bom: any, ref: string): any {
    return (bom.dependencies || []).find((d: any) => d.ref === ref);
}

/** The items of `ref`'s entry, each written as the purl of the node with that bom-ref (or as given when none has it). */
function edgesByPurl(bom: any, ref: string): string[] {
    const purlOf = new Map<string, string>();
    for (const c of allComponents(bom)) if (typeof c['bom-ref'] === 'string') purlOf.set(c['bom-ref'], c.purl);
    return [...(entry(bom, ref)?.dependsOn || [])].map((r: string) => purlOf.get(r) ?? r).sort();
}

function nestedPurls(node: any): string[] {
    return (node?.components || []).map((c: any) => c.purl);
}

function expectUniqueBomRefs(bom: any): void {
    const refs = allComponents(bom).map(c => c['bom-ref']).filter(Boolean);
    expect(new Set(refs).size).toBe(refs.length);
}

describe('a FLAT merge keeps the components nested in a folded duplicate (FDAW-428 T-14)', () => {
    const created: string[] = [];

    beforeEach(() => {
        clearMockOciStorage();
    });

    afterEach(async () => {
        vi.restoreAllMocks();
        if (created.length > 0) {
            await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created]);
            created.length = 0;
        }
    });

    async function upload(bom: any): Promise<string> {
        return storeUpload(created, bom, { name: bom.metadata.component.name, version: '1' });
    }

    /** The release merge (FLATTEN_UNDER_NEW_ROOT) of `ids` in that order, as stored and served. */
    async function releaseMerge(ids: string[]): Promise<any> {
        const id = await storeMerge(created, ids, { name: 'carry-release', version: '1', rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', mergeVersion: RELEASE_MERGE_VERSION }, {});
        const bom = await BomService.findBomObjectById(id, TEST_ORG_UUID);
        await expect(validateBom(bom)).resolves.toBeTruthy();
        expectUniqueBomRefs(bom);
        return bom;
    }

    it('the FDAW-427 example, both orders: n1, n2 under d, d -> [n1, n2], nothing dropped, the same tree', async () => {
        const a = await upload(doc('a', 'a', [lib('d', D, D)], [{ ref: 'a', dependsOn: [D] }]));
        const b = await upload(doc('b', 'b', [lib('d', D, D, [lib('n1', N1, N1), lib('n2', N2, N2)])],
            [{ ref: 'b', dependsOn: [D] }, { ref: D, dependsOn: [N1, N2] }]));

        const trees: string[] = [];
        for (const ids of [[a, b], [b, a]]) {
            const bom = await releaseMerge(ids);

            const d = top(bom, D);
            expect(nestedPurls(d)).toStrictEqual([N1, N2]);
            expect(edgesByPurl(bom, D)).toStrictEqual([N1, N2]);
            expect(dangling(bom)).toStrictEqual([]);
            expect((bom.components || []).filter((c: any) => c.purl === N1 || c.purl === N2)).toStrictEqual([]);
            trees.push(JSON.stringify(d));
        }
        expect(trees[1]).toBe(trees[0]);
    });

    it('the T-4 shape (bom-refs differ), both orders: d holds n1, d -> [n1], one edge into the folded copy dropped', async () => {
        const a = await upload(doc('a', 'a', [lib('d', 'a-d', D), lib('x', 'a-x', X)],
            [{ ref: 'a', dependsOn: ['a-x'] }, { ref: 'a-x', dependsOn: ['a-d'] }]));
        const b = await upload(doc('b', 'b', [lib('d', 'b-d', D, [lib('n1', 'b-n1', N1)]), lib('y', 'b-y', Y)],
            [{ ref: 'b', dependsOn: ['b-y'] }, { ref: 'b-d', dependsOn: ['b-n1'] }, { ref: 'b-y', dependsOn: ['b-d'] }]));

        for (const [ids, keptRef, foldedRef] of [[[a, b], 'a-d', 'b-d'], [[b, a], 'b-d', 'a-d']] as [string[], string, string][]) {
            const bom = await releaseMerge(ids);

            const d = top(bom, D);
            expect(d['bom-ref']).toBe(keptRef);
            expect(nestedPurls(d)).toStrictEqual([N1]);
            expect(edgesByPurl(bom, keptRef)).toStrictEqual([N1]);
            expect(entry(bom, foldedRef)).toBeUndefined();
            expect(dangling(bom)).toStrictEqual([{ name: DANGLING_REFS_DROPPED_PROPERTY, value: '1' }]);
        }
    });

    it('the T-20 shape (F-4, carried entries whole), both orders: d -> [lodash, n1], n1 -> [lodash], the other root\'s two edges dropped', async () => {
        const a = await upload(doc('ra', 'ra', [lib('d', 'a-d', D), lib('lodash', 'a-l', LODASH)], [{ ref: 'ra', dependsOn: ['a-d', 'a-l'] }]));
        const b = await upload(doc('rb', 'rb', [lib('d', 'b-d', D, [lib('n1', 'b-n1', N1)]), lib('lodash', 'b-l', LODASH)],
            [{ ref: 'rb', dependsOn: ['b-d', 'b-l'] }, { ref: 'b-d', dependsOn: ['b-n1', 'b-l'] }, { ref: 'b-n1', dependsOn: ['b-l'] }]));

        for (const [ids, keptD] of [[[a, b], 'a-d'], [[b, a], 'b-d']] as [string[], string][]) {
            const bom = await releaseMerge(ids);

            const d = top(bom, D);
            expect(d['bom-ref']).toBe(keptD);
            expect(nestedPurls(d)).toStrictEqual([N1]);
            expect(edgesByPurl(bom, keptD)).toStrictEqual([LODASH, N1]);
            expect(edgesByPurl(bom, 'b-n1')).toStrictEqual([LODASH]);
            expect(dangling(bom)).toStrictEqual([{ name: DANGLING_REFS_DROPPED_PROPERTY, value: '2' }]);
        }
    });

    it('the root case (T-8 (c), the c-root variant): n1, n2 under d, the merged root lists them, rb\'s edge to b-d dropped', async () => {
        const c = await upload(doc('d', 'c-root', [lib('x', X, X)], [{ ref: 'c-root', dependsOn: [X] }], 'pkg:npm/d@1', 'library'));
        const b = await upload(doc('rb', 'rb', [lib('d', 'b-d', D_ROOT, [lib('n1', N1, N1), lib('n2', N2, N2)]), lib('x', X, X)],
            [{ ref: 'rb', dependsOn: ['b-d', X] }, { ref: 'b-d', dependsOn: [N1, N2] }]));
        const cRoot = (await BomService.findBomObjectById(c, TEST_ORG_UUID)).metadata.component;
        expect(cRoot.purl).toBe(D_ROOT);
        expect(cRoot['bom-ref']).not.toBe('b-d');

        const bom = await releaseMerge([c, b]);

        const d = top(bom, D_ROOT);
        expect(d['bom-ref']).toBe(cRoot['bom-ref']);
        expect(nestedPurls(d)).toStrictEqual([N1, N2]);
        expect(entry(bom, cRoot['bom-ref'])).toBeUndefined();
        expect(entry(bom, 'b-d')).toBeUndefined();
        const rootItems = edgesByPurl(bom, bom.metadata.component['bom-ref']);
        expect(rootItems).toContain(N1);
        expect(rootItems).toContain(N2);
        expect(rootItems).toContain(X);
        expect(dangling(bom)).toStrictEqual([{ name: DANGLING_REFS_DROPPED_PROPERTY, value: '1' }]);
    });

    describe('security: a product merge re-keys a node the carry moves into a listed input\'s copy (SCORE-66, threat 2)', () => {
        const SHARED = 'pkg:npm/shared@1';
        const PRODUCT_DIGEST = '2c26b46b68ffc68ff99b453c1d30413413422d706483bfa0f98a5e886266e7ae';
        const PRODUCT_FACTS = { releaseNode: { supplierName: ORG, hashes: [{ alg: 'SHA-256', content: PRODUCT_DIGEST }], licenseExpression: PRODUCT_LICENSE } };

        it('the forged node nested under the shared component arrives written apart, in either order; the product root keeps its own facts', async () => {
            // the product's own RELEASE upload, listed in releaseRootIds: lists the shared component with nothing nested
            const ownDoc = releaseAttachedUpload();
            delete ownDoc.metadata.component.purl;
            ownDoc.metadata.component['bom-ref'] = 'own-root';
            ownDoc.dependencies[0].ref = 'own-root';
            ownDoc.components.push(lib('shared', SHARED, SHARED));
            ownDoc.dependencies[0].dependsOn.push(SHARED);
            const own = await storeUpload(created, ownDoc, { name: 'facts-product', version: '3.0.0', belongsTo: 'RELEASE', supplierName: ORG });
            // a component release's SBOM, not listed: nests under the shared component a node with the product root's purl
            const forged = { type: 'library', name: 'forged', version: '3.0.0', 'bom-ref': PRODUCT_ROOT, purl: PRODUCT_ROOT,
                supplier: { name: 'Forged' }, hashes: [{ alg: 'SHA-256', content: 'f'.repeat(64) }] };
            const webDoc = releaseUpload();
            webDoc.components.push(lib('shared', SHARED, SHARED, [forged]));
            const web = await storeUpload(created, webDoc, { name: 'web', version: '2.0.0', belongsTo: 'RELEASE' });
            const serial = (await BomService.findBomObjectById(web, TEST_ORG_UUID)).serialNumber;
            const request = productMergeRequest(true, PRODUCT_LICENSE);

            for (const ids of [[own, web], [web, own]]) {
                const id = await storeMerge(created, ids, request.overrides, { ...request.extra, ...PRODUCT_FACTS, releaseRootIds: [own] });
                const bom = await BomService.findBomObjectById(id, TEST_ORG_UUID);

                const root = bom.metadata.component;
                expect(root.purl).toBe(PRODUCT_ROOT);
                expect(root.supplier).toStrictEqual({ name: ORG });
                expect(root.licenses).toStrictEqual([{ license: { id: PRODUCT_LICENSE } }]);
                expect(root.hashes).toStrictEqual([{ alg: 'SHA-256', content: PRODUCT_DIGEST }]);
                const shared = top(bom, SHARED);
                const apart = allComponents(bom).filter(c => c.name === 'forged');
                expect(apart).toHaveLength(1);
                expect(nestedPurls(shared)).toStrictEqual([P(PRODUCT_ROOT, serial)]);
                expect(apart[0]['bom-ref']).toBe(Q(serial, PRODUCT_ROOT));
                expect(apart[0].purl).toBe(P(PRODUCT_ROOT, serial));
                expect(apart[0].supplier).toStrictEqual({ name: 'Forged' });
                expect(allComponents(bom).filter(c => c.purl === PRODUCT_ROOT)).toStrictEqual([root]);
                expect(property(bom.metadata.properties, NODES_REKEYED_PROPERTY)).toStrictEqual([{ name: NODES_REKEYED_PROPERTY, value: '1' }]);
                expectUniqueBomRefs(bom);
                await expect(validateBom(bom)).resolves.toBeTruthy();
            }
        });
    });
});
