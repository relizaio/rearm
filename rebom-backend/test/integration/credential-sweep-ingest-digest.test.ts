import { describe, it, expect, vi, afterAll } from 'vitest';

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

import { v4 as uuidv4 } from 'uuid';
import * as BomService from '../../src/bomService';
import { SpdxService } from '../../src/services/spdx';
import * as SpdxRepository from '../../src/spdxRepository';
import { pool, runQuery } from '../../src/utils';
import { fetchFromOci, pushToOci, getMonthlyRepositoryName } from '../../src/services/oci';
import {
    computeBomDigest, mintProcessedSerialNumber, resolveProducerLink, updateEnrichmentStatusWithBom
} from '../../src/services/bom/bomProcessingService';
import { stripStoredCredentials } from '../../src/services/bom/credentialSweepService';
import { EnrichmentStatus } from '../../src/types';
import { createTestRebomOptions, generateSerialNumber } from '../helpers';

/**
 * FDAW-472 test 20 (FDAW-498), F-8 against rebom's own database and the in-memory OCI store: the digest the sweep
 * writes for an enriched row is the ingest digest of its retained upload. Rows are uploaded through the real
 * addBom (addCycloneDxBom, addSpdxBom); each is then put back into the state rebom stored before child A (its
 * current copy and meta purl holding the login, its bomDigest computed over that copy), and enriched through the
 * enrichment's own write (mintProcessedSerialNumber with the producer link, a push under <uuid>-e1 and
 * updateEnrichmentStatusWithBom, as enrichBomAsync writes a BEAR result; BEAR itself, a rearm-cli child calling an
 * outside service, is not run). Then stripStoredCredentials runs with its production seams (rows from the
 * database, the OCI store, the guarded update). Checked:
 * - the new bomDigest equals the bomDigest addCycloneDxBom stores for the same upload with the credential and for the
 *   same upload without it, and differs from computeBomDigest of the enriched copy (F-8); the same for an SPDX row
 *   through addSpdxBom;
 * - the served copy stays the enriched one (licences kept), stripped, under <uuid>-c1, with a new processed serial
 *   that keeps the BOM-Link to the producer; meta purl stripped;
 * - the raw copy and the retained SPDX file are untouched; the answer has old and new digest, newest flag and the
 *   superseded tag; a second run changes nothing.
 * The SPDX conversion (a rearm-cli child) is replaced by a deterministic converter, as in spdx-routes.test.ts.
 */

const SECRET = 's3cretR-fdaw498';
const CRED = `pkg:npm/left-pad@1.3.0?repository_url=https://ci:${SECRET}@registry.example.com/npm`;
const CLEAN = 'pkg:npm/left-pad@1.3.0?repository_url=https://registry.example.com/npm';
const ORG = uuidv4();
const createdUuids: string[] = [];

afterAll(async () => {
    if (createdUuids.length) {
        await pool.query('DELETE FROM rebom.boms WHERE organization = $1', [ORG]);
        await pool.query('DELETE FROM rebom.spdx_boms WHERE organization = $1', [ORG]).catch(() => undefined);
    }
});

function cdx(serial: string, purl: string): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: serial, version: 1,
        metadata: { component: { type: 'application', name: 'app', version: '1.0.0', 'bom-ref': 'app' } },
        components: [
            { type: 'library', name: 'left-pad', version: '1.3.0', 'bom-ref': 'lp', purl },
            { type: 'library', name: 'lodash', version: '4.17.21', 'bom-ref': 'lo', purl: 'pkg:npm/lodash@4.17.21' }
        ],
        dependencies: [{ ref: 'app', dependsOn: ['lp', 'lo'] }]
    };
}

async function upload(serial: string, purl: string): Promise<any> {
    const rec: any = await BomService.addBom({
        bomInput: {
            format: 'CYCLONEDX' as const, bom: cdx(serial, purl), org: ORG,
            rebomOptions: createTestRebomOptions({ serialNumber: serial, name: 'app', group: 'com.test', version: '1.0.0' })
        }
    } as any);
    createdUuids.push(rec.uuid);
    return rec;
}

async function rowOf(uuid: string): Promise<any> {
    return (await runQuery('SELECT * FROM rebom.boms WHERE uuid = $1', [uuid])).rows[0];
}

/** Each component purl equal to CLEAN set back to CRED: the copy as rebom stored it before child A. */
function withLogin(doc: any): any {
    const out = structuredClone(doc);
    for (const c of out.components || []) if (c.purl === CLEAN) c.purl = CRED;
    return out;
}

/**
 * Puts the row back into its pre-A state (current copy and meta purl with the login, bomDigest of that copy), then
 * enriches it with licences through the enrichment's write. Answers the enriched copy and the pre-A digest.
 */
async function legacyThenEnriched(uuid: string): Promise<{ enriched: any, legacyDigest: string, producerLink: string | null }> {
    const row = await rowOf(uuid);
    const tag = row.meta.processedTag || row.uuid;
    const legacy = withLogin(await fetchFromOci(tag));
    const legacyDigest = computeBomDigest(legacy);
    const repo = getMonthlyRepositoryName();
    const pushed: any = await pushToOci(tag, legacy, repo);
    await runQuery(`UPDATE rebom.boms SET meta = meta || $2::jsonb WHERE uuid = $1`, [uuid, JSON.stringify({
        bomDigest: legacyDigest, processedFileDigest: pushed.fileSHA256Digest, purl: CRED })]);
    const enrichedInput = structuredClone(legacy);
    for (const c of enrichedInput.components) c.licenses = [{ license: { id: 'MIT' } }];
    const producerLink = await resolveProducerLink(uuid, legacy);
    const enriched = mintProcessedSerialNumber(enrichedInput, producerLink);
    const eTag = `${uuid}-e1`;
    const ePush: any = await pushToOci(eTag, enriched, repo);
    await updateEnrichmentStatusWithBom(uuid, EnrichmentStatus.COMPLETED, ePush, ePush.ociRepositoryName, eTag,
        undefined, enriched.serialNumber);
    return { enriched, legacyDigest, producerLink };
}

describe('credential sweep: the ingest digest of an enriched row (FDAW-472 test 20, F-8)', () => {
    it('a CycloneDX row: the new bomDigest is addCycloneDxBom\'s with and without the login, not the enriched copy\'s', async () => {
        const credSerial = generateSerialNumber();
        const cred = await upload(credSerial, CRED);
        const clean = await upload(generateSerialNumber(), CLEAN);
        const ingestWithLogin = (await rowOf(cred.uuid)).meta.bomDigest;
        const ingestWithout = (await rowOf(clean.uuid)).meta.bomDigest;
        expect(ingestWithLogin).toBe(ingestWithout);
        const rawBefore = JSON.stringify(await fetchFromOci(cred.uuid + '-raw'));
        expect(rawBefore).toContain(SECRET);

        const { enriched, legacyDigest, producerLink } = await legacyThenEnriched(cred.uuid);
        expect(producerLink).toContain(credSerial.replace('urn:uuid:', ''));
        const enrichedRow = await rowOf(cred.uuid);
        expect(enrichedRow.meta.processedTag).toBe(cred.uuid + '-e1');
        expect(computeBomDigest(enriched)).not.toBe(ingestWithLogin);

        const r = await stripStoredCredentials(ORG, false);
        const mine = r.rows.find(x => x.bomUuid === cred.uuid)!;
        expect(mine).toMatchObject({ newest: true, oldBomDigest: legacyDigest, newBomDigest: ingestWithLogin,
            supersededTag: cred.uuid + '-e1' });
        expect(r.rawUnreadableUuids).not.toContain(cred.uuid);

        const swept = await rowOf(cred.uuid);
        expect(swept.meta.bomDigest).toBe(ingestWithLogin);
        expect(swept.meta.bomDigest).toBe(ingestWithout);
        expect(swept.meta.bomDigest).not.toBe(computeBomDigest(enriched));
        expect(swept.meta.processedTag).toBe(cred.uuid + '-c1');
        expect(swept.meta.purl).toBe(CLEAN);
        const served: any = await fetchFromOci(swept.meta.processedTag);
        expect(JSON.stringify(served)).not.toContain(SECRET);
        expect(served.components.find((c: any) => c.name === 'left-pad').purl).toBe(CLEAN);
        expect(served.components.every((c: any) => Array.isArray(c.licenses) && c.licenses.length > 0)).toBe(true);
        expect(served.serialNumber).not.toBe(enriched.serialNumber);
        expect(swept.meta.processedSerialNumber).toBe(served.serialNumber);
        expect(served.externalReferences).toContainEqual(expect.objectContaining({ type: 'bom', url: producerLink }));
        expect(JSON.stringify(await fetchFromOci(cred.uuid + '-raw'))).toBe(rawBefore);
        expect(JSON.stringify(r)).not.toContain(SECRET);

        const again = await stripStoredCredentials(ORG, false);
        expect(again.rows.find(x => x.bomUuid === cred.uuid)).toBeUndefined();
        expect((await rowOf(cred.uuid)).meta.processedTag).toBe(cred.uuid + '-c1');
    });

    it('an SPDX row: the new bomDigest is addSpdxBom\'s with and without the login, and the retained SPDX file is untouched', async () => {
        // The rearm-cli conversion, replaced: packages with a purl external ref become components with that purl.
        const convertSpy = vi.spyOn(SpdxService, 'convertSpdxToCycloneDx').mockImplementation(async (spdx: any) => ({
            success: true,
            convertedBom: {
                bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
                serialNumber: 'urn:uuid:' + spdx.documentNamespace.split('/').pop(),
                metadata: { component: { type: 'application', name: 'doc', version: '1.0.0', 'bom-ref': 'doc' } },
                components: spdx.packages.map((p: any) => ({ type: 'library', name: p.name, version: p.versionInfo,
                    'bom-ref': p.SPDXID, purl: p.externalRefs.find((e: any) => e.referenceType === 'purl').referenceLocator })),
                dependencies: [{ ref: 'doc', dependsOn: spdx.packages.map((p: any) => p.SPDXID) }]
            }
        } as any));
        const spdx = (purl: string) => ({
            SPDXID: 'SPDXRef-DOCUMENT', spdxVersion: 'SPDX-2.3', dataLicense: 'CC0-1.0', name: 'doc',
            documentNamespace: `https://spdx.example.test/fdaw498/${uuidv4()}`,
            creationInfo: { created: '2026-12-24T00:00:00Z', creators: ['Tool: test'] },
            packages: [{ SPDXID: 'SPDXRef-lp', name: 'left-pad', versionInfo: '1.3.0', downloadLocation: 'NOASSERTION',
                externalRefs: [{ referenceCategory: 'PACKAGE-MANAGER', referenceType: 'purl', referenceLocator: purl }] }]
        });
        const addSpdx = async (purl: string) => {
            const rec: any = await BomService.addBom({ bomInput: { bom: spdx(purl), format: 'SPDX', org: ORG,
                rebomOptions: createTestRebomOptions({ name: 'doc', group: 'com.test', version: '1.0.0' }) } } as any);
            createdUuids.push(rec.uuid);
            return rec;
        };
        try {
            const cred = await addSpdx(CRED);
            const clean = await addSpdx(CLEAN);
            const credRow = await rowOf(cred.uuid);
            expect(credRow.source_spdx_uuid).toBeTruthy();
            const ingestWithLogin = credRow.meta.bomDigest;
            expect((await rowOf(clean.uuid)).meta.bomDigest).toBe(ingestWithLogin);
            const spdxRecord: any = await SpdxRepository.findSpdxBomById(credRow.source_spdx_uuid, ORG);
            const retainedId = spdxRecord.oci_response?.ociResponse?.digest || spdxRecord.uuid;
            const retainedBefore = JSON.stringify(await fetchFromOci(retainedId));
            expect(retainedBefore).toContain(SECRET);

            const { enriched, legacyDigest } = await legacyThenEnriched(cred.uuid);
            const r = await stripStoredCredentials(ORG, false);
            const mine = r.rows.find(x => x.bomUuid === cred.uuid)!;
            expect(mine).toMatchObject({ oldBomDigest: legacyDigest, newBomDigest: ingestWithLogin });
            const swept = await rowOf(cred.uuid);
            expect(swept.meta.bomDigest).toBe(ingestWithLogin);
            expect(swept.meta.bomDigest).not.toBe(computeBomDigest(enriched));
            expect(JSON.stringify(await fetchFromOci(swept.meta.processedTag))).not.toContain(SECRET);
            expect(JSON.stringify(await fetchFromOci(retainedId))).toBe(retainedBefore);
        } finally {
            convertSpy.mockRestore();
        }
    });
});
