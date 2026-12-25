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
// Every raw-copy read, counted: the SPDX refill reads none.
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

import { v4 as uuidv4 } from 'uuid';
import * as BomService from '../../src/bomService';
import { addBomDetailed, AddDisposition } from '../../src/services/bom/bomAddService';
import { SpdxService } from '../../src/services/spdx';
import { pool } from '../../src/utils';
import { clearMockOciStorage } from '../../src/services/oci';
import { TEST_ORG_UUID, loadFixture, createTestRebomOptions, generateSerialNumber } from '../helpers';

/**
 * FDAW-514 test 4 (ARCH 3.3): one SPDX file (same namespace and content) uploaded as the SBOM of deliverables D1 and D2
 * of releases R1 and R2 in one organization is stored once (EXISTING on the second); R2's merge with its own input
 * context names R2's supplier and deliverable digest on that file's root, and R1's merge with its context equals its
 * merge without one. Real storage path (mock OCI), real `rearm bomutils merge-boms`; the SPDX conversion is stubbed.
 */

const ORG_NAME = 'SPDX Twins Org';
const H1 = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';
const H2 = 'ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb';
const S1 = 'First Publisher Inc';
const S2 = 'Second Publisher Ltd';
const R1 = { name: 'spdx-one', version: '1.0.0' };
const R2 = { name: 'spdx-two', version: '2.0.0' };
const D1 = { ...R1, group: ORG_NAME, belongsTo: 'DELIVERABLE', hash: 'sha256:' + H1, supplierName: S1 };
const D2 = { ...R2, group: ORG_NAME, belongsTo: 'DELIVERABLE', hash: 'sha256:' + H2, supplierName: S2 };

const convertSpy = vi.spyOn(SpdxService, 'convertSpdxToCycloneDx');

function convertsTo(serialNumber: string) {
    const converted = loadFixture('cyclonedx-simple.json');
    converted.serialNumber = serialNumber;
    converted.version = 1;
    convertSpy.mockResolvedValueOnce({ success: true, convertedBom: converted } as any);
}

const spdx = (ns: string) => ({
    SPDXID: 'SPDXRef-DOCUMENT', spdxVersion: 'SPDX-2.3', dataLicense: 'CC0-1.0', name: 'doc',
    documentNamespace: ns, packages: []
});

function ctx(c: any): any {
    return { stripBom: 'FALSE', ...c };
}

function normalized(bom: any): string {
    const copy = structuredClone(bom);
    delete copy.serialNumber;
    if (copy.metadata) delete copy.metadata.timestamp;
    return JSON.stringify(copy).replace(/urn:(uuid|cdx):[0-9a-f-]{36}/g, '<serial>').replace(/\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z/g, '<time>');
}

describe('one SPDX file as the SBOM of two deliverables of one organization (FDAW-514)', () => {
    const created: string[] = [];
    const namespaces: string[] = [];

    beforeEach(() => {
        clearMockOciStorage();
        rawReads.count = 0;
    });

    afterEach(async () => {
        if (created.length > 0) {
            await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created]);
            created.length = 0;
        }
        for (const ns of namespaces) {
            await pool.query(`DELETE FROM rebom.spdx_boms WHERE spdx_metadata->>'documentNamespace' = $1`, [ns]);
        }
        namespaces.length = 0;
    });

    async function upload(ns: string, c: any): Promise<{ uuid: string, disposition: string, serial: string }> {
        const out = await addBomDetailed({ bomInput: { bom: spdx(ns), format: 'SPDX', org: TEST_ORG_UUID, rebomOptions: { ...c } } } as any);
        if (!created.includes(out.record.uuid)) created.push(out.record.uuid);
        return { uuid: out.record.uuid, disposition: out.disposition, serial: out.record.meta.serialNumber };
    }

    async function merge(id: string, release: { name: string, version: string }, extra: any): Promise<any> {
        const serialNumber = generateSerialNumber();
        const record = await BomService.mergeAndStoreBoms([id], {
            ...createTestRebomOptions({ serialNumber, group: ORG_NAME, name: release.name, version: release.version, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', mergeVersion: 28 }),
            ...extra
        }, TEST_ORG_UUID, BomService.addBom);
        created.push(record.uuid);
        return BomService.findBomObjectById(record.uuid, TEST_ORG_UUID);
    }

    function spdxRoot(bom: any): any {
        const found = (bom.components || []).filter((c: any) => c?.name === 'test-app');
        expect(found).toHaveLength(1);
        return found[0];
    }

    it('test 4: R2 reads S2 and D2 on the SPDX root; R1 with its context equals R1 without one', async () => {
        const ns = `https://spdx.example.test/fdaw-514/${uuidv4()}`;
        namespaces.push(ns);
        const serial = generateSerialNumber();
        convertsTo(serial);
        const first = await upload(ns, D1);
        const second = await upload(ns, D2);
        expect(first.disposition).toBe(AddDisposition.CREATED);
        expect(second).toStrictEqual({ ...first, disposition: AddDisposition.EXISTING });
        const lineage = first.serial.replace('urn:uuid:', '');

        const mergeR2 = await merge(lineage, R2, { attachedRootIds: [lineage], inputContexts: [{ id: lineage, context: ctx(D2) }] });
        const root2 = spdxRoot(mergeR2);
        expect(root2.supplier).toStrictEqual({ name: S2 });
        expect(root2.hashes).toStrictEqual([{ alg: 'SHA-256', content: H2 }]);
        expect(JSON.stringify(mergeR2)).not.toContain(S1);
        expect(JSON.stringify(mergeR2)).not.toContain(H1);

        // Before the fix: the same merge without the context names R1's supplier and digest on the SPDX root.
        const unbound = await merge(lineage, R2, { attachedRootIds: [lineage] });
        expect(spdxRoot(unbound).supplier).toStrictEqual({ name: S1 });
        expect(spdxRoot(unbound).hashes).toStrictEqual([{ alg: 'SHA-256', content: H1 }]);

        const withContext = await merge(lineage, R1, { attachedRootIds: [lineage], inputContexts: [{ id: lineage, context: ctx(D1) }] });
        const without = await merge(lineage, R1, { attachedRootIds: [lineage] });
        expect(normalized(withContext)).toBe(normalized(without));
        expect(spdxRoot(withContext).supplier).toStrictEqual({ name: S1 });
        expect(rawReads.count).toBe(0);
    });
});
