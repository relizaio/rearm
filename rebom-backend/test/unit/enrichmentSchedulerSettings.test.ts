import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { randomUUID } from 'node:crypto';

/**
 * The scheduler works through its BOMs one after another, so a cycle can last for hours. Each BOM is
 * enriched with the settings its organization has when its turn comes. The settings are changed here
 * through the functions of the API, over a store in memory.
 */
const store = vi.hoisted(() => ({
    integrations: new Map<string, { uuid: string; config: any }>(),
    secrets: new Map<string, string>()
}));
const fetchBom = vi.hoisted(() => vi.fn());
const enrich = vi.hoisted(() => vi.fn());
const candidates = vi.hoisted(() => vi.fn());
const releaseLock = vi.hoisted(() => vi.fn(async () => undefined));

vi.mock('../../src/logger', () => ({
    logger: { info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn() }
}));
vi.mock('../../src/utils', () => ({ runQuery: candidates }));
vi.mock('../../src/bomRepository', () => ({}));
vi.mock('../../src/services/oci', () => ({ fetchProcessedBomWithRetry: fetchBom }));
vi.mock('../../src/services/bom/bomProcessingService', () => ({
    enrichBomAsync: enrich,
    abandonStaleEnrichmentRuns: vi.fn(async () => undefined)
}));
vi.mock('../../src/services/advisoryLock', () => ({
    AdvisoryLockKey: { ENRICHMENT_SCHEDULER: 1 },
    tryAdvisoryLock: vi.fn(async () => ({})),
    releaseAdvisoryLock: releaseLock
}));
vi.mock('../../src/services/encryptionService', () => ({
    encrypt: (value: string) => `encrypted_${value}`,
    decrypt: (value: string) => value.replace('encrypted_', ''),
    isEncryptionConfigured: () => true
}));
vi.mock('../../src/integrationRepository', () => ({
    findIntegrationByTypeAndOrg: async (_type: string, org: string) => store.integrations.get(org) ?? null,
    upsertIntegration: async (config: any, org: string) => {
        store.integrations.set(org, { uuid: store.integrations.get(org)?.uuid ?? randomUUID(), config });
    },
    createSecret: async (value: string) => {
        const uuid = randomUUID();
        store.secrets.set(uuid, value);
        return { uuid };
    },
    updateSecret: async (uuid: string, value: string) => { store.secrets.set(uuid, value); },
    findSecretById: async (uuid: string) =>
        store.secrets.has(uuid) ? { uuid, encrypted_value: store.secrets.get(uuid) } : null,
    deleteSecret: async (uuid: string) => { store.secrets.delete(uuid); },
    deleteIntegration: async (uuid: string) => {
        for (const [org, row] of store.integrations) if (row.uuid === uuid) store.integrations.delete(org);
    }
}));

import { startEnrichmentScheduler, stopEnrichmentScheduler } from '../../src/services/enrichmentScheduler';
import { deleteBearIntegration, setBearIntegration, updateBearSkipPatterns } from '../../src/services/integrationService';

const URI = 'https://enrichment.example';
const settings = (skipPatterns: string[], bearApiKey = 'key', bearUri = URI) => ({ bearUri, bearApiKey, skipPatterns });

/** Runs one cycle; `during` is called while a BOM is enriched. Returns the settings each BOM was enriched with. */
async function cycle(boms: [string, string][], during: Record<string, () => Promise<unknown>> = {}) {
    candidates.mockResolvedValue({ rows: boms.map(([uuid, organization]) => ({ uuid, organization, serialNumber: uuid })) });
    const enrichedWith: Record<string, any> = {};
    enrich.mockImplementation(async (uuid: string, _bom: any, _org: string, credentials: any) => {
        enrichedWith[uuid] = credentials;
        await during[uuid]?.();
    });
    startEnrichmentScheduler();
    await vi.waitFor(() => expect(releaseLock).toHaveBeenCalledTimes(1));
    return enrichedWith;
}

describe('settings of an enrichment cycle', () => {
    beforeEach(async () => {
        vi.clearAllMocks();
        store.integrations.clear();
        store.secrets.clear();
        fetchBom.mockImplementation(async (bom: any) => ({ serialNumber: bom.uuid }));
        await setBearIntegration('org-1', URI, 'key', ['pkg:npm/first']);
    });

    afterEach(() => stopEnrichmentScheduler());

    it('uses skip patterns saved between two BOMs for the second one', async () => {
        const enrichedWith = await cycle([['bom-1', 'org-1'], ['bom-2', 'org-1']], {
            'bom-1': () => updateBearSkipPatterns('org-1', ['pkg:npm/first', 'pkg:npm/second'])
        });
        expect(enrichedWith).toEqual({
            'bom-1': settings(['pkg:npm/first']),
            'bom-2': settings(['pkg:npm/first', 'pkg:npm/second'])
        });
    });

    it('uses an address and a key saved between two BOMs for the second one', async () => {
        const enrichedWith = await cycle([['bom-1', 'org-1'], ['bom-2', 'org-1']], {
            'bom-1': () => setBearIntegration('org-1', 'https://other.example', 'new-key', [])
        });
        expect(enrichedWith['bom-2']).toEqual(settings([], 'new-key', 'https://other.example'));
    });

    it('enriches no further BOM of an organization whose integration was deleted, and goes on with the others', async () => {
        await setBearIntegration('org-2', URI, 'key-2', ['pkg:npm/other']);
        const enrichedWith = await cycle(
            [['bom-1', 'org-1'], ['bom-2', 'org-1'], ['bom-3', 'org-2'], ['bom-4', 'org-1']],
            { 'bom-1': () => deleteBearIntegration('org-1') });
        expect(enrichedWith).toEqual({
            'bom-1': settings(['pkg:npm/first']),
            'bom-3': settings(['pkg:npm/other'], 'key-2')
        });
        expect(fetchBom.mock.calls.map(([bom]) => bom.uuid)).toEqual(['bom-1', 'bom-3']);
    });

    it('enriches the next BOM of an organization whose integration was made during the cycle', async () => {
        await deleteBearIntegration('org-1');
        await setBearIntegration('org-2', URI, 'key-2');
        const enrichedWith = await cycle([['bom-1', 'org-1'], ['bom-2', 'org-2'], ['bom-3', 'org-1']], {
            'bom-2': () => setBearIntegration('org-1', URI, 'key', ['pkg:npm/first'])
        });
        expect(Object.keys(enrichedWith)).toEqual(['bom-2', 'bom-3']);
        expect(enrichedWith['bom-3']).toEqual(settings(['pkg:npm/first']));
    });
});
