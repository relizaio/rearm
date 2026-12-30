import { describe, it, expect, beforeAll, afterAll, beforeEach, afterEach, vi } from 'vitest';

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

import { dirname, delimiter, isAbsolute } from 'node:path';
import * as BomService from '../../src/bomService';
import validateBom from '../../src/validateBom';
import { pool, createTempFile, deleteTempFile, shellExec } from '../../src/utils';
import { buildChildEnv, ChildTool } from '../../src/childEnv';
import { clearMockOciStorage } from '../../src/services/oci';
import { TEST_ORG_UUID, generateSerialNumber } from '../helpers';
import { FOLDED_ROOT_PROPERTY, DEPENDENCIES_INFERRED_PROPERTY } from '../../src/services/bom/bomProcessingService';
import { CBOM_CURATED_PROPERTY, CRYPTO_REF_FIELDS, EACH_ENTRY } from '../../src/services/bom/cryptoMerge';
import { storeUpload, storeMerge, productMergeRequest } from '../releaseNodeFacts.fixture';
import { readFixture, NESTED, CDXGEN_REBOM, CURATED_REBOM, CDXGEN_BACKEND, CBOMKIT, TRIVY } from '../unit/cbomFixtureSupport';

/**
 * CBOM-23 (CBOM-5 architecture 4.3): a release merge of CBOMs keeps every crypto asset of its
 * uploads with its cryptoProperties and evidence, every ref inside cryptoProperties resolves, and a
 * curated document replaces no scanner node. Stored and merged through BomService with the real
 * `rearm bomutils merge-boms` on PATH, as the other bom-merge-* tests; rows deleted after each case.
 */

/**
 * Whether the CLI the image pins keeps `provides` (rearm-cli with CBOM-5 3.1 and 3.2). The operator's
 * pin commit that moves REARM_CLI_VERSION to such a release sets this to true (case 7 fails until it does).
 */
const PINNED_CLI_KEEPS_PROVIDES = false;
/** Absolute path of a `rearm` built from rearm-cli with CBOM-5 3.1 and 3.2, for runs before the release. */
const CLI_UNDER_TEST = process.env.REARM_CLI_UNDER_TEST;
const EXPECT_PROVIDES = CLI_UNDER_TEST ? true : PINNED_CLI_KEEPS_PROVIDES;

const NAME = 'crypto-release';
const VERSION = '1.0.0';
const CRYPTO = 'cryptographic-asset';
const N1 = 'crypto/algorithm/rsa-2048-sig';
const N2 = 'crypto/algorithm/rsa-2048-pke';
const N6 = 'crypto/algorithm/rsa-pkcs1-sha256';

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

function cryptoAssets(bom: any): any[] {
    return allComponents(bom).filter((c: any) => c.type === CRYPTO);
}

function property(list: any[] | undefined, name: string): any[] {
    return (list || []).filter((p: any) => p?.name === name);
}

function rootRef(bom: any): string {
    return bom.metadata.component['bom-ref'];
}

function rootEntry(bom: any): any {
    return (bom.dependencies || []).find((d: any) => d.ref === rootRef(bom)) || {};
}

/** Every string a CRYPTO_REF_FIELDS field of `component` holds. */
function cryptoRefsOf(component: any): string[] {
    const out: string[] = [];
    const walk = (value: any, path: ReadonlyArray<string>, at: number) => {
        if (at === path.length) { if (typeof value === 'string') out.push(value); return; }
        if (path[at] === EACH_ENTRY) { if (Array.isArray(value)) value.forEach(v => walk(v, path, at + 1)); return; }
        if (value && typeof value === 'object' && !Array.isArray(value)) walk(value[path[at]], path, at + 1);
    };
    CRYPTO_REF_FIELDS.forEach(path => walk(component?.cryptoProperties, path, 0));
    return out;
}

function expectCryptoRefsResolve(bom: any): void {
    const refs = new Set(allComponents(bom).map((c: any) => c['bom-ref']).filter(Boolean));
    const named = cryptoAssets(bom).flatMap(cryptoRefsOf);
    named.forEach(r => expect(refs.has(r), r).toBe(true));
}

function expectUniqueBomRefs(bom: any): void {
    const refs = allComponents(bom).map((c: any) => c['bom-ref']).filter(Boolean);
    expect(new Set(refs).size).toBe(refs.length);
}

/** Every crypto asset of the upload is in the merge, with equal cryptoProperties and evidence. */
function expectAssetsKept(merged: any, upload: any): void {
    const mergedAssets = cryptoAssets(merged);
    for (const asset of cryptoAssets(upload)) {
        const ref = asset['bom-ref'];
        const found = ref
            ? mergedAssets.filter((m: any) => m['bom-ref'] === ref)
            : mergedAssets.filter((m: any) => JSON.stringify(sortKeys(m.cryptoProperties)) === JSON.stringify(sortKeys(asset.cryptoProperties)));
        expect(found.length, ref ?? asset.name).toBeGreaterThanOrEqual(1);
        expect(found[0].cryptoProperties, ref ?? asset.name).toStrictEqual(asset.cryptoProperties);
        expect(found[0].evidence, ref ?? asset.name).toStrictEqual(asset.evidence);
    }
}

function sortKeys(value: any): any {
    if (Array.isArray(value)) return value.map(sortKeys);
    if (value && typeof value === 'object') return Object.fromEntries(Object.keys(value).sort().map(k => [k, sortKeys(value[k])]));
    return value;
}

describe('a release merge keeps crypto assets intact (CBOM-23, CBOM-5 4.3)', () => {
    const created: string[] = [];
    const originalPath = process.env.PATH;

    beforeAll(() => {
        if (CLI_UNDER_TEST) {
            expect(isAbsolute(CLI_UNDER_TEST), 'REARM_CLI_UNDER_TEST must be an absolute path').toBe(true);
            process.env.PATH = `${dirname(CLI_UNDER_TEST)}${delimiter}${originalPath ?? ''}`;
        }
    });

    afterAll(() => {
        process.env.PATH = originalPath;
    });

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

    /** Stores `bom` as an upload of the release; returns its id and the upload as served. */
    async function upload(bom: any): Promise<{ id: string, served: any }> {
        const id = await storeUpload(created, bom, { name: NAME, version: VERSION, belongsTo: 'RELEASE' });
        return { id, served: await BomService.findBomObjectById(id, TEST_ORG_UUID) };
    }

    /** The release merge (FLATTEN_UNDER_NEW_ROOT, every upload listed) as stored and served. */
    async function releaseMerge(ids: string[]): Promise<{ id: string, bom: any }> {
        const id = await storeMerge(created, ids, { name: NAME, version: VERSION, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT' }, { releaseRootIds: ids });
        const bom = await BomService.findBomObjectById(id, TEST_ORG_UUID);
        await expect(validateBom(structuredClone(bom))).resolves.toBeTruthy();
        expectUniqueBomRefs(bom);
        return { id, bom };
    }

    function expectFoldedOnce(bom: any, uploadRoot: string): void {
        expect(property(bom.metadata.component.properties, FOLDED_ROOT_PROPERTY)).toStrictEqual([{ name: FOLDED_ROOT_PROPERTY, value: uploadRoot }]);
        expect((bom.components || []).filter((c: any) => c['bom-ref'] === uploadRoot)).toStrictEqual([]);
    }

    it('1. nested-crypto: 10 assets, N4 and N5 apart, refs resolve, root folded, N4 and N5 inferred', async () => {
        const up = await upload(readFixture(NESTED));
        const { bom } = await releaseMerge([up.id]);

        expect(cryptoAssets(up.served)).toHaveLength(10);
        expect(cryptoAssets(bom)).toHaveLength(10);
        expectAssetsKept(bom, up.served);
        const rsa = cryptoAssets(bom).filter((c: any) => c.name === 'RSA').map((c: any) => c['bom-ref']).sort();
        expect(rsa).toStrictEqual([N1, N2].sort());
        const serial = up.served.serialNumber;
        const aes = cryptoAssets(bom).filter((c: any) => c.name === 'AES').map((c: any) => c['bom-ref']).sort();
        expect(aes).toStrictEqual([`${serial}#AES`, `${serial}#AES#2`]);
        expectCryptoRefsResolve(bom);
        expectFoldedOnce(bom, rootRef(up.served));
        const dependsOn = rootEntry(bom).dependsOn || [];
        aes.forEach(r => expect(dependsOn).toContain(r));
        if (EXPECT_PROVIDES) {
            expect([...(rootEntry(bom).provides || [])].sort()).toStrictEqual([N1, N2, N6].sort());
            [N1, N2, N6].forEach(r => expect(dependsOn).not.toContain(r));
            expect(property(bom.metadata.component.properties, DEPENDENCIES_INFERRED_PROPERTY)).toStrictEqual([{ name: DEPENDENCIES_INFERRED_PROPERTY, value: '2' }]);
        }
    });

    it('2. curated root equals the SBOM root: 19 assets, one fold, in both orders; a curated root first gives no description', async () => {
        const variants: { curatedFirst: boolean, description?: string }[] = [
            { curatedFirst: false }, { curatedFirst: true }, { curatedFirst: true, description: 'curated root description' }
        ];
        for (const variant of variants) {
            const curatedDoc = readFixture(CURATED_REBOM);
            if (variant.description) curatedDoc.metadata.component.description = variant.description;
            const scanner = await upload(readFixture(CDXGEN_REBOM));
            const curated = await upload(curatedDoc);
            expect(rootRef(curated.served)).toBe(rootRef(scanner.served));
            const ids = variant.curatedFirst ? [curated.id, scanner.id] : [scanner.id, curated.id];
            const { bom } = await releaseMerge(ids);

            expect(cryptoAssets(bom), JSON.stringify(variant)).toHaveLength(19);
            expectAssetsKept(bom, scanner.served);
            expectAssetsKept(bom, curated.served);
            expectCryptoRefsResolve(bom);
            expectFoldedOnce(bom, rootRef(scanner.served));
            if (variant.description) expect(bom.metadata.component.description).toBeUndefined();
            if (EXPECT_PROVIDES) {
                const all = cryptoAssets(bom).map((c: any) => c['bom-ref']).sort();
                expect([...(rootEntry(bom).provides || [])].sort()).toStrictEqual(all);
                (rootEntry(bom).dependsOn || []).forEach((r: string) => expect(all).not.toContain(r));
                expect(property(bom.metadata.component.properties, DEPENDENCIES_INFERRED_PROPERTY)).toStrictEqual([]);
            }
            await pool.query('DELETE FROM rebom.boms WHERE uuid = ANY($1::uuid[])', [created]);
            created.length = 0;
        }
    });

    it('3. backend.cdxgen13120.crypto: the merge is stored, 4 assets, frames with an empty module kept', async () => {
        const up = await upload(readFixture(CDXGEN_BACKEND));
        const { bom } = await releaseMerge([up.id]);
        expect(cryptoAssets(bom)).toHaveLength(4);
        expectAssetsKept(bom, up.served);
    });

    it('4. backend.cbomkit3-beta3 (no root): 4 assets, the one no entry names is an inferred dependency', async () => {
        const up = await upload(readFixture(CBOMKIT));
        const { bom } = await releaseMerge([up.id]);
        expect(cryptoAssets(bom)).toHaveLength(4);
        expectAssetsKept(bom, up.served);
        const named = new Set<string>();
        for (const d of up.served.dependencies || []) {
            named.add(d.ref);
            (d.dependsOn || []).forEach((r: string) => named.add(r));
            (d.provides || []).forEach((r: string) => named.add(r));
        }
        const unnamed = cryptoAssets(up.served).map((c: any) => c['bom-ref']).filter((r: string) => !named.has(r));
        expect(unnamed).toHaveLength(1);
        expect(rootEntry(bom).dependsOn).toContain(unnamed[0]);
        expect(property(bom.metadata.component.properties, DEPENDENCIES_INFERRED_PROPERTY)).toStrictEqual([{ name: DEPENDENCIES_INFERRED_PROPERTY, value: '1' }]);
    });

    it('5. image.trivy0770: 266 assets', async () => {
        const up = await upload(readFixture(TRIVY));
        const { bom } = await releaseMerge([up.id]);
        expect(cryptoAssets(bom)).toHaveLength(266);
        expectAssetsKept(bom, up.served);
    });

    it('6. product merge of the release row: 10 assets, refs resolve, N4 and N5 keep the release row refs', async () => {
        const up = await upload(readFixture(NESTED));
        const release = await releaseMerge([up.id]);
        const aesOf = (bom: any) => cryptoAssets(bom).filter((c: any) => c.name === 'AES').map((c: any) => c['bom-ref']).sort();
        const request = productMergeRequest(false);
        const productId = await storeMerge(created, [release.id], request.overrides, request.extra);
        const product = await BomService.findBomObjectById(productId, TEST_ORG_UUID);
        await expect(validateBom(structuredClone(product))).resolves.toBeTruthy();
        expectUniqueBomRefs(product);

        expect(cryptoAssets(product)).toHaveLength(10);
        expectAssetsKept(product, release.bom);
        expectCryptoRefsResolve(product);
        expect(aesOf(product)).toStrictEqual(aesOf(release.bom));
    });

    it('7. the gate is honest: merge-boms writes provides on the merged root exactly when it is expected', async () => {
        const purl = 'pkg:generic/Example/gate@1';
        const input = {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: generateSerialNumber(), version: 1,
            metadata: { component: { type: 'application', name: 'gate-input', version: '1', 'bom-ref': 'pkg:generic/gate-input@1', purl: 'pkg:generic/gate-input@1' } },
            components: [{ type: CRYPTO, 'bom-ref': 'crypto/algorithm/gate', name: 'GATE', cryptoProperties: { assetType: 'algorithm' } }],
            dependencies: [{ ref: 'pkg:generic/gate-input@1', provides: ['crypto/algorithm/gate'] }]
        };
        const path = await createTempFile(input);
        try {
            const out = JSON.parse(await shellExec('rearm', ['bomutils', 'merge-boms', '--root-component-merge-mode', 'FLATTEN_UNDER_NEW_ROOT',
                '--structure', 'FLAT', '--group', 'Example', '--name', 'gate', '--version', '1', '--input-files', path, '--purl', purl],
                undefined, 'info', buildChildEnv(ChildTool.REARM_BOM)));
            const entry = (out.dependencies || []).find((d: any) => d.ref === purl) || {};
            expect('provides' in entry).toBe(EXPECT_PROVIDES);
        } finally {
            await deleteTempFile(path);
        }
    });

    it('8. a curated node does not replace a scanner node on the stored path', async () => {
        const scannerRoot = 'pkg:generic/scanner-app@1';
        const scannerDoc = {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: generateSerialNumber(), version: 1,
            metadata: { component: { type: 'application', name: 'scanner-app', version: '1', 'bom-ref': scannerRoot, purl: scannerRoot } },
            components: [{ type: 'library', 'bom-ref': 'zz-lib', name: 'x', version: '1' }],
            dependencies: [{ ref: scannerRoot, dependsOn: ['zz-lib'] }]
        };
        const curatedDoc = {
            bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: generateSerialNumber(), version: 1,
            metadata: {
                component: { type: 'application', name: 'scanner-app', version: '1', 'bom-ref': scannerRoot, purl: scannerRoot },
                properties: [{ name: CBOM_CURATED_PROPERTY, value: 'true' }]
            },
            components: [{ type: 'library', 'bom-ref': 'curated/lib', name: 'x', version: '1' }]
        };
        const curated = await upload(curatedDoc);
        const scanner = await upload(scannerDoc);
        const { bom } = await releaseMerge([curated.id, scanner.id]);

        expect(allComponents(bom).filter((c: any) => c['bom-ref'] === 'zz-lib')).toHaveLength(1);
        expect(rootEntry(bom).dependsOn).toContain('zz-lib');
        expect(allComponents(bom).filter((c: any) => c['bom-ref'] === 'curated/lib')).toStrictEqual([]);
    });
});
