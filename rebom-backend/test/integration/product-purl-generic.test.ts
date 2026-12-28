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
import { pool } from '../../src/utils';
import { clearMockOciStorage } from '../../src/services/oci';
import { FOLDED_ROOT_PROPERTY } from '../../src/services/bom/bomProcessingService';
import { TEST_ORG_UUID, generateSerialNumber } from '../helpers';
import { COMMIT, COMPONENT_LICENSE, COMPONENT_LICENSE_URL, LICENSE_MERGE_VERSION, ORG, node, storeMerge, storeUpload } from '../releaseNodeFacts.fixture';

/**
 * An SBOM of a Go product, uploaded for a release whose version is not one of Go: it is stored with the
 * product as pkg:generic, and the merges find that root. Real `rearm bomutils merge-boms`, real storage path.
 */

const PRODUCT = 'pkg:golang/example.com/tool@v1.2.0';
const LIB = 'pkg:golang/example.com/lib@v1.0.0';
const RELEASE = { name: 'tool-api', version: 'v1.2', supplierName: ORG };
const SCE_ROOT = `pkg:generic/example.com/tool@v1.2?belongsto=SCE&hash=${COMMIT}`;
const RELEASE_ROOT = 'pkg:generic/example.com/tool@v1.2?belongsto=RELEASE';
const NAMED = [{ license: { name: COMPONENT_LICENSE, url: COMPONENT_LICENSE_URL } }];

function goUpload(): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: generateSerialNumber(), version: 1,
        metadata: {
            timestamp: '2026-10-13T00:00:00Z',
            component: { type: 'application', name: 'tool', version: 'v1.2.0', purl: PRODUCT, 'bom-ref': PRODUCT }
        },
        components: [{ type: 'library', name: 'example.com/lib', version: 'v1.0.0', purl: LIB, 'bom-ref': LIB }],
        dependencies: [{ ref: PRODUCT, dependsOn: [LIB] }, { ref: LIB, dependsOn: [] }]
    };
}

function expectEveryReferenceToNameANode(bom: any): void {
    const refs = new Set<string>([bom.metadata.component['bom-ref']]);
    const visit = (c: any) => { refs.add(c['bom-ref']); (c.components || []).forEach(visit); };
    (bom.components || []).forEach(visit);
    const used = bom.dependencies.flatMap((d: any) => [d.ref, ...(d.dependsOn || [])]);
    expect(used.length).toBeGreaterThan(0);
    expect(used.filter((ref: string) => !refs.has(ref))).toEqual([]);
}

describe('an SBOM whose product purl cannot be built with the version of the release', () => {
    const created: string[] = [];
    const served = (id: string) => BomService.findBomObjectById(id, TEST_ORG_UUID);

    beforeEach(() => { clearMockOciStorage(); });

    afterEach(async () => {
        if (created.length > 0) {
            await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created]);
            created.length = 0;
        }
    });

    it('is stored with a generic product, and folds and fills in the merges of its release and of a product', async () => {
        const sce = await storeUpload(created, goUpload(), { ...RELEASE, belongsTo: 'SCE', hash: COMMIT });
        const release = await storeUpload(created, goUpload(), { ...RELEASE, belongsTo: 'RELEASE' });

        for (const [id, root] of [[sce, SCE_ROOT], [release, RELEASE_ROOT]]) {
            const bom = await served(id);
            expect(bom.metadata.component).toMatchObject({ purl: root, 'bom-ref': root, name: 'tool-api', version: 'v1.2', group: ORG });
            expect(bom.components.map((c: any) => c.purl)).toEqual([LIB]);
            expect(bom.dependencies).toContainEqual({ ref: root, dependsOn: [LIB] });
            expectEveryReferenceToNameANode(bom);
        }

        const releaseMerge = await storeMerge(created, [sce, release],
            { ...RELEASE, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', mergeVersion: LICENSE_MERGE_VERSION },
            {
                releaseNode: { supplierName: ORG, licenseExpression: COMPONENT_LICENSE, licenseUrl: COMPONENT_LICENSE_URL },
                releaseRootIds: [release], attachedRootIds: [sce]
            });
        const merged = await served(releaseMerge);
        expect(merged.metadata.component.properties.filter((p: any) => p.name === FOLDED_ROOT_PROPERTY))
            .toEqual([{ name: FOLDED_ROOT_PROPERTY, value: RELEASE_ROOT }]);
        expect(node(merged, RELEASE_ROOT)).toBeUndefined();
        expect(node(merged, SCE_ROOT).licenses).toEqual(NAMED);
        expect(node(merged, LIB)).toBeDefined();
        expectEveryReferenceToNameANode(merged);

        const productMerge = await storeMerge(created, [releaseMerge],
            { name: 'suite', version: '3.0.0', rootComponentMergeMode: 'PRESERVE_UNDER_NEW_ROOT', mergeVersion: LICENSE_MERGE_VERSION }, {});
        const product = await served(productMerge);
        expect(node(product, SCE_ROOT).licenses).toEqual(NAMED);
        expect(node(product, RELEASE_ROOT)).toBeUndefined();
        expect(node(product, merged.metadata.component['bom-ref'])).toBeDefined();
        expect(node(product, LIB)).toBeDefined();
        expectEveryReferenceToNameANode(product);
    });
});
