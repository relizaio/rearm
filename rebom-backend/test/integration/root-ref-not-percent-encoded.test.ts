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
import { TEST_ORG_UUID, generateSerialNumber } from '../helpers';
import { LICENSE_MERGE_VERSION, node, storeMerge, storeUpload } from '../releaseNodeFacts.fixture';

/**
 * SBOMs whose product or component references hold a percent sign that starts no escape: they are stored,
 * and the product's entry in `dependencies` is found by the reference as it is written.
 */

const RELEASE = { name: 'my-app', version: '1.0.0', belongsTo: 'RELEASE' };
const LIB = 'lib-50%';

function upload(product: string, dependencies: any[]): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: generateSerialNumber(), version: 1,
        metadata: {
            timestamp: '2026-10-13T00:00:00Z',
            component: { type: 'application', name: 'my-app', version: '1.0.0', 'bom-ref': product }
        },
        components: [{ type: 'library', name: 'lib', version: '1.0.0', purl: 'pkg:npm/lib@1.0.0', 'bom-ref': LIB }],
        dependencies
    };
}

describe('an SBOM with a reference that is not percent-encoded text', () => {
    const created: string[] = [];
    const served = (id: string) => BomService.findBomObjectById(id, TEST_ORG_UUID);

    beforeEach(() => { clearMockOciStorage(); });

    afterEach(async () => {
        if (created.length > 0) {
            await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created]);
            created.length = 0;
        }
    });

    async function storedDigest(id: string): Promise<string> {
        return (await pool.query('SELECT meta FROM rebom.boms WHERE uuid = $1', [id])).rows[0].meta.bomDigest;
    }

    it('is stored, read back and merged when the product has no entry of its own', async () => {
        const bom = upload('my-app-100%', [{ ref: LIB, dependsOn: [] }]);
        const first = await storeUpload(created, structuredClone(bom), RELEASE);

        const stored = await served(first);
        expect(stored.components).toEqual(bom.components);
        expect(stored.dependencies).toEqual(bom.dependencies);

        const digest = await storedDigest(first);
        expect(await BomService.computeBomDigestOnly('CYCLONEDX', structuredClone(bom))).toBe(digest);

        const second = await storeUpload(created, { ...structuredClone(bom), serialNumber: generateSerialNumber() }, RELEASE);
        expect(second).not.toBe(first);
        expect(await storedDigest(second)).toBe(digest);

        const merged = await served(await storeMerge(created, [first],
            { ...RELEASE, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', mergeVersion: LICENSE_MERGE_VERSION }, {}));
        expect(node(merged, LIB)).toMatchObject(bom.components[0]);
    });

    it.each([
        ['a b', 'a%20b'],
        ['my-app-100%', 'my-app-100%25'],
    ])('product %j: the entry %j is the product\'s', async (product, entry) => {
        const bom = upload(product, [{ ref: LIB, dependsOn: [] }, { ref: entry, dependsOn: [LIB] }]);

        const stored = await served(await storeUpload(created, bom, RELEASE));

        expect(stored.dependencies).toEqual([
            { ref: LIB, dependsOn: [] },
            { ref: stored.metadata.component['bom-ref'], dependsOn: [LIB] }
        ]);
    });

    it('product "a%20b%": the entry "a b%" stays another\'s, as no part of a reference is decoded alone', async () => {
        const dependencies = [{ ref: LIB, dependsOn: [] }, { ref: 'a b%', dependsOn: [LIB] }];

        const stored = await served(await storeUpload(created, upload('a%20b%', structuredClone(dependencies)), RELEASE));

        expect(stored.dependencies).toEqual(dependencies);
    });
});
