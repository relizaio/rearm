import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import * as fs from 'fs';
import * as path from 'path';
import { randomUUID } from 'crypto';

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
import validateBom from '../../src/validateBom';
import { pool, runQuery } from '../../src/utils';
import { clearMockOciStorage, pushToOci } from '../../src/services/oci';
import { TEST_ORG_UUID, createTestRebomOptions } from '../helpers';
import {
    CREDENTIALS_STRIPPED_PROPERTY, FOLDED_ROOT_PROPERTY, ORPHAN_COMPONENTS_LINKED_PROPERTY
} from '../../src/services/bom/bomProcessingService';
import { ORG, storeUpload, storeMerge } from '../releaseNodeFacts.fixture';

/**
 * FDAW-508 ARCHITECTURE round 4, tests 13 to 16: the merge runs S10 on every text value and the twin fold on
 * each input (prepareMergeInput), so a row stored before the ingest strip loses a login in any place, a
 * renamed root is still found by the passes that look roots up by bom-ref, and strip-made twins are one node.
 * Rows "stored before" are inserted directly, as enrichment-scheduler-rows.test.ts does, so they never pass
 * the ingest strip. Real `rearm bomutils merge-boms`, real storage path, the documents served as stored.
 */

const U = 'https://u:s3cret@host';
const MARK = 's3cret';
const NAME = 'facts-api';
const VERSION = '1.0.0';
const RELEASE_PURL = 'pkg:generic/Facts%20Org/facts-api@1.0.0?belongsto=RELEASE';
/** The merged document of test 15 as the base gave it, rearm 3cabc3551 (serialNumber, its source link and metadata.timestamp blanked). */
const BASE_FIXTURE = path.join(__dirname, '..', 'fixtures', 'merge', 'fdaw508-clean-merge-at-3cabc3551.json');

function property(bom: any, name: string): string | undefined {
    return (bom.metadata?.properties || []).find((p: any) => p?.name === name)?.value;
}

function rootEntry(bom: any): any {
    return (bom.dependencies || []).find((d: any) => d.ref === bom.metadata.component['bom-ref']);
}

/** Every component at any depth, metadata.component first. */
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

/** Test 13 and 14: a login in a component's pedigree commit and in a service's licence URL. */
function pedigreeAndServiceLicence(serial: string, url = U): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: serial, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: { type: 'application', name: 'svc-app', version: '1.0.0',
            purl: 'pkg:npm/svc-app@1.0.0', 'bom-ref': 'pkg:npm/svc-app@1.0.0' } },
        components: [{ type: 'library', name: 'lib-p', version: '1.0.0', purl: 'pkg:npm/lib-p@1.0.0', 'bom-ref': 'pkg:npm/lib-p@1.0.0',
            pedigree: { commits: [{ uid: 'abc123', url }] } }],
        services: [{ 'bom-ref': 'svc-1', name: 'svc', licenses: [{ license: { name: 'Service licence', url } }] }],
        dependencies: [{ ref: 'pkg:npm/svc-app@1.0.0', dependsOn: ['pkg:npm/lib-p@1.0.0'] }, { ref: 'pkg:npm/lib-p@1.0.0', dependsOn: [] }]
    };
}

/** Test 16: a RELEASE-attached upload whose root bom-ref and two components carry logins (i 0), or none (i 1). */
function renamedRoot(serial: string, i: 0 | 1): any {
    const app = ['https://u:s3cret@h/app', 'https://h/app'][i];
    const comps = i === 0
        ? [{ type: 'library', name: 'c', version: '1', 'bom-ref': 'https://u:s3cret1@h/c' }, { type: 'library', name: 'c', version: '1', 'bom-ref': 'https://u:s3cret2@h/c' }]
        : [{ type: 'library', name: 'c', version: '1', 'bom-ref': 'https://h/c' }];
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: serial, version: 1,
        metadata: { timestamp: '2026-12-24T01:00:00Z', component: { type: 'application', group: ORG, name: NAME, version: VERSION,
            purl: RELEASE_PURL, 'bom-ref': app, description: 'The facts API' } },
        components: comps,
        dependencies: [{ ref: app, dependsOn: comps.map(c => c['bom-ref']) }]
    };
}

describe.skipIf(process.arch !== 'x64')('the merge strips every text value of each input and folds strip-made twins (FDAW-508)', () => {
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

    /** A row stored before the ingest strip: the document pushed and the row inserted as they are, never ingested. */
    async function storeRaw(bom: any, overrides: any = {}): Promise<string> {
        const uuid = randomUUID();
        const pushed = await pushToOci(uuid, bom);
        const meta = createTestRebomOptions({ serialNumber: bom.serialNumber, group: ORG, name: NAME, version: VERSION, ...overrides });
        await runQuery(`INSERT INTO rebom.boms (uuid, meta, bom, organization, source_format) VALUES ($1, $2, $3, $4, 'CYCLONEDX')`,
            [uuid, meta, pushed, TEST_ORG_UUID]);
        created.push(uuid);
        return uuid;
    }

    /** The component release merge (FLATTEN) as rearm-saas asks for it. */
    async function merge(ids: string[], extra: any = {}, serialNumber?: string): Promise<any> {
        const id = await storeMerge(created, ids,
            { name: NAME, version: VERSION, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', ...(serialNumber ? { serialNumber } : {}) },
            { releaseNode: { supplierName: ORG }, ...extra });
        return BomService.findBomObjectById(id, TEST_ORG_UUID);
    }

    it('strips a stored row\'s pedigree commit URL and service licence URL, and counts both (test 13)', async () => {
        const row = await storeRaw(pedigreeAndServiceLicence('urn:uuid:50800000-0000-4000-8000-000000000013'));

        const bom = await merge([row]);

        expect(JSON.stringify(bom)).not.toContain(MARK);
        expect(property(bom, CREDENTIALS_STRIPPED_PROPERTY)).toBe('2');
        expect(bom.services[0].licenses[0].license.url).toBe('https://host');
    });

    it('strips a stored row\'s login in a purl qualifier outside the three from the merged purl and bom-ref, and counts it (FDAW-512 test 5)', async () => {
        const raw = 'pkg:generic/x@1?foo=https://u:s3cretE@h/y';
        const clean = 'pkg:generic/x@1?foo=https://h/y';
        const doc = pedigreeAndServiceLicence('urn:uuid:51200000-0000-4000-8000-000000000005', 'https://host');
        doc.components.push({ type: 'library', name: 'x', version: '1', purl: raw, 'bom-ref': raw });
        doc.dependencies[0].dependsOn.push(raw);
        const row = await storeRaw(doc);

        const bom = await merge([row]);

        expect(JSON.stringify(bom)).not.toContain('s3cretE');
        const x = allComponents(bom).filter(c => c.name === 'x');
        expect(x).toHaveLength(1);
        expect(x[0].purl).toBe(clean);
        expect(x[0]['bom-ref']).toBe(clean);
        expect(property(bom, CREDENTIALS_STRIPPED_PROPERTY)).toBe('1');
    });

    it('counts 0 in the merge for inputs that went through ingest, whose rows count 2 each (test 14)', async () => {
        const a = await storeUpload(created, pedigreeAndServiceLicence('urn:uuid:50800000-0000-4000-8000-000000000141'), { name: NAME, version: VERSION });
        const b = await storeUpload(created, pedigreeAndServiceLicence('urn:uuid:50800000-0000-4000-8000-000000000142'), { name: NAME, version: VERSION });
        for (const id of [a, b]) {
            expect((await BomRepository.bomById(id))[0].meta.credentialsRemovedAtIngest).toBe(2);
        }

        const bom = await merge([a, b]);

        expect(JSON.stringify(bom)).not.toContain(MARK);
        expect(property(bom, CREDENTIALS_STRIPPED_PROPERTY)).toBe('0');
    });

    it('gives a clean merge byte for byte as the base did (test 15)', async () => {
        const row = await storeRaw(pedigreeAndServiceLicence('urn:uuid:50800000-0000-4000-8000-000000000015', 'https://host'));

        const bom = await merge([row], {}, 'urn:uuid:50800000-0000-4000-8000-0000000015ff');
        // The merge mints the processed serialNumber and its source link at random, and stamps the time: blanked.
        const served = JSON.stringify({
            ...bom, serialNumber: '', metadata: { ...bom.metadata, timestamp: '' },
            externalReferences: (bom.externalReferences || []).map((r: any) => (r.type === 'bom' ? { ...r, url: '' } : r))
        }, null, 2) + '\n';

        expect(served).toBe(fs.readFileSync(BASE_FIXTURE, 'utf8'));
    });

    it('finds a renamed root of a stored row and folds strip-made twins, as the clean control (test 16, F-1)', async () => {
        const row = await storeRaw(renamedRoot('urn:uuid:50800000-0000-4000-8000-000000000161', 0), { belongsTo: 'RELEASE' });
        const control = await storeRaw(renamedRoot('urn:uuid:50800000-0000-4000-8000-000000000162', 1), { belongsTo: 'RELEASE' });

        const bom = await merge([row], { releaseRootIds: [row] });
        const expected = await merge([control], { releaseRootIds: [control] });

        const folded = (b: any) => (b.metadata.component.properties || []).filter((p: any) => p.name === FOLDED_ROOT_PROPERTY);
        expect(folded(expected)).toStrictEqual([{ name: FOLDED_ROOT_PROPERTY, value: 'https://h/app' }]);
        expect(folded(bom)).toStrictEqual(folded(expected));
        expect(allComponents(bom).filter(c => c !== bom.metadata.component && c['bom-ref'] === 'https://h/app')).toStrictEqual([]);
        expect(property(bom, ORPHAN_COMPONENTS_LINKED_PROPERTY)).toBe(property(expected, ORPHAN_COMPONENTS_LINKED_PROPERTY));
        expect(allComponents(bom).filter(c => c['bom-ref'] === 'https://h/c')).toHaveLength(1);
        for (const entry of bom.dependencies || []) {
            expect((entry.dependsOn || []).filter((r: string) => r === 'https://h/c').length).toBeLessThanOrEqual(1);
        }
        expect(rootEntry(bom).dependsOn).toContain('https://h/c');
        expect((bom.dependencies || []).filter((d: any) => d.ref === 'https://h/c')).toHaveLength((expected.dependencies || []).filter((d: any) => d.ref === 'https://h/c').length);
        expect((bom.dependencies || []).filter((d: any) => d.ref === 'https://h/c').length).toBeLessThanOrEqual(1);
        await expect(validateBom(bom)).resolves.toBeTruthy();
        expect(JSON.stringify(bom)).not.toContain(MARK);
    });
});
