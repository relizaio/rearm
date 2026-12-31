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

import { readFileSync } from 'node:fs';
import { dirname, delimiter, isAbsolute, join } from 'node:path';
import * as BomService from '../../src/bomService';
import { scoreBom } from '../../src/services/bom/bomScoreService';
import { pool } from '../../src/utils';
import { clearMockOciStorage } from '../../src/services/oci';
import { TEST_ORG_UUID } from '../helpers';
import { storeUpload, storeMerge } from '../releaseNodeFacts.fixture';
import { readFixture, TRIVY, CDXGEN_BACKEND } from '../unit/cbomFixtureSupport';

/**
 * CBOM-29 (CBOM-6 architecture 4.3): the scoring engine's component checks of cisa-2026, ntia-2021 and
 * fda-premarket do not judge components of type cryptographic-asset from FDA checker rule set 4 on, and
 * report them per check in componentsSkipped and skippedTypes. Scored through scoreBom with the real
 * `rearm bomutils score` on PATH; the stored-path case stores and merges through BomService and deletes
 * its rows after the case.
 */

/**
 * Whether the CLI the image pins skips cryptographic-asset in the component checks (rearm-cli with FDA
 * checker rule set 4). The operator's pin commit that moves REARM_CLI_VERSION to such a release sets this
 * to true (case 2 fails until it does).
 */
const PINNED_CLI_SKIPS_CRYPTO_ASSETS = false;
/** Absolute path of a `rearm` built from rearm-cli with FDA checker rule set 4, for runs before the release. */
const CLI_UNDER_TEST = process.env.REARM_CLI_UNDER_TEST;
const EXPECT_SKIP = CLI_UNDER_TEST ? true : PINNED_CLI_SKIPS_CRYPTO_ASSETS;

const PROFILES = ['cisa-2026', 'ntia-2021', 'fda-premarket'];
const CRYPTO = 'cryptographic-asset';
const SUPPORT = ['fda.component.support-level', 'fda.component.end-of-support'];
const TRIVY_CRYPTO_ASSETS = 266;
const SCORE_FIXTURES = join(__dirname, '..', 'fixtures', 'score');

function scoreFixture(name: string): string {
    return readFileSync(join(SCORE_FIXTURES, name), 'utf8');
}

async function score(bom: string, profiles: string[] = PROFILES): Promise<any> {
    return JSON.parse(await scoreBom(bom, profiles));
}

function profileOf(report: any, key: string): any {
    const found = report.profiles.find((p: any) => p.key === key);
    expect(found, key).toBeDefined();
    return found;
}

function componentChecks(report: any): any[] {
    return report.profiles.flatMap((p: any) => p.checks).filter((c: any) => c.scope === 'COMPONENT');
}

describe('the component checks skip cryptographic assets (CBOM-29, CBOM-6 4.3)', () => {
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

    it('1. image.trivy0770: 283 components, both fda support checks skip the 266 crypto assets', async () => {
        const report = await score(JSON.stringify(readFixture(TRIVY)));
        expect(report.input.components).toBe(283);
        expect(report.profiles.map((p: any) => p.key)).toStrictEqual(PROFILES);
        const fda = profileOf(report, 'fda-premarket');
        for (const id of SUPPORT) {
            const check = fda.checks.find((c: any) => c.id === id);
            expect(check, id).toBeDefined();
            expect(check.componentsSkipped, id).toBeGreaterThanOrEqual(TRIVY_CRYPTO_ASSETS);
            expect(check.skippedTypes, id).toContain(CRYPTO);
        }
    });

    it('2. the gate is honest: the engine reports FDA checker rule set 4 or later exactly when it is expected', async () => {
        const report = await score(scoreFixture('full.types.cdx.json'), ['fda-premarket']);
        const ruleSet = Number(profileOf(report, 'fda-premarket').ruleSetVersion);
        expect(Number.isInteger(ruleSet), `ruleSetVersion ${ruleSet}`).toBe(true);
        expect(ruleSet >= 4).toBe(EXPECT_SKIP);
    });

    it.runIf(EXPECT_SKIP)('3. image.trivy0770: every other component check skips 266 cryptographic-asset and judges 17', async () => {
        const report = await score(JSON.stringify(readFixture(TRIVY)));
        const checks = componentChecks(report).filter((c: any) => !SUPPORT.includes(c.id));
        expect(checks.length).toBeGreaterThan(0);
        for (const check of checks) {
            expect(check.componentsSkipped, check.id).toBe(TRIVY_CRYPTO_ASSETS);
            expect(check.skippedTypes, check.id).toStrictEqual([CRYPTO]);
            expect(check.total, check.id).toBe(17);
        }
    });

    it.runIf(EXPECT_SKIP)('4. stored path: a release merge with a CBOM upload keeps every verdict and REQUIRED check of the SBOM alone', async () => {
        const NAME = 'crypto-score-release';
        const VERSION = '1.0.0';
        const merge = async (ids: string[]) => {
            const id = await storeMerge(created, ids, { name: NAME, version: VERSION, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT' }, { releaseRootIds: ids });
            return BomService.findBomObjectById(id, TEST_ORG_UUID);
        };
        const sbom = await storeUpload(created, JSON.parse(scoreFixture('full.cdx.json')), { name: NAME, version: VERSION, belongsTo: 'RELEASE' });
        const cbomDoc = readFixture(CDXGEN_BACKEND);
        const cbom = await storeUpload(created, cbomDoc, { name: NAME, version: VERSION, belongsTo: 'RELEASE' });
        const cbomAssets = (cbomDoc.components || []).filter((c: any) => c.type === CRYPTO);
        expect(cbomAssets).toHaveLength(4);
        expect((cbomDoc.components || []).filter((c: any) => c.type !== CRYPTO)).toStrictEqual([]);

        const a = await score(JSON.stringify(await merge([sbom])));
        const b = await score(JSON.stringify(await merge([sbom, cbom])));

        for (const key of PROFILES) {
            const pa = profileOf(a, key);
            const pb = profileOf(b, key);
            expect(pb.verdict, key).toBe(pa.verdict);
            const required = (p: any) => p.checks.filter((c: any) => c.level === 'REQUIRED')
                .map((c: any) => ({ id: c.id, status: c.status, passed: c.passed, total: c.total }));
            expect(required(pb), key).toStrictEqual(required(pa));
        }
        const bChecks = componentChecks(b);
        expect(bChecks.length).toBeGreaterThan(0);
        for (const check of bChecks) {
            expect(check.componentsSkipped, check.id).toBe(4);
            expect(check.skippedTypes, check.id).toContain(CRYPTO);
        }
    });
});
