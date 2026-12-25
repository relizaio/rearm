import { describe, it, expect, vi, beforeEach } from 'vitest';

// FDAW-508 ARCHITECTURE round 4, test 17: S10 on every text value and the twin fold run per merge input, in
// prepareMergeInput, right after the purl strip and before the engine, the rekey and every pass that finds an
// input root by its bom-ref. The mocking pattern of mergeBomsDefaultExclusionsOrder.test.ts, with the two new
// passes recorded: the inputs and `rearm bomutils merge-boms` are mocked, every pass runs for real.
const findBomObjectById = vi.fn();
const shellExec = vi.fn();
const passes = vi.hoisted(() => ({ calls: [] as { name: string, args: any[], result?: any }[] }));
const mergeInputs = vi.hoisted(() => ({ objs: [] as any[] }));

vi.mock('../../src/services/bom/bomCrudService', () => ({
    findBomObjectById: (...a: any[]) => findBomObjectById.apply(null, a as any),
    findBomObjectWithMetaById: async (id: string, org: string) => ({ bom: await findBomObjectById(id, org), meta: undefined })
}));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        createTmpFiles: vi.fn(async (objs: any[]) => {
            mergeInputs.objs = [...objs];
            return objs.map((_: any, i: number) => `/tmp/merge-input-${i}.json`);
        }),
        deleteTmpFiles: vi.fn(async () => undefined),
        shellExec: (...a: any[]) => shellExec.apply(null, a as any)
    };
});
vi.mock('../../src/services/bom/bomProcessingService', async (importOriginal) => {
    const actual: any = await importOriginal();
    const recorded = (name: string) => (...args: any[]) => {
        const call: { name: string, args: any[], result?: any } = { name, args };
        passes.calls.push(call);
        call.result = actual[name](...args);
        return call.result;
    };
    const names = ['extractTldFromBom', 'dropExcludedAndDevComponents', 'stripPurlCredentials', 'stripUrlCredentialsInEveryText',
        'foldStripTwins', 'assignMissingBomRefs', 'rekeyUnlistedInputs',
        'carryServices', 'dedupeBomRefs', 'stripPersonalDataAndLocalPaths', 'foldReleaseRoots', 'fillReleaseNode', 'fillAttachedRoots',
        'markReleaseNode', 'extractFileFilteredBom', 'linkUnfoldedRoots', 'linkOrphanComponents', 'dropDanglingRefs',
        'declareUnknownCompositions', 'declareInferredCompositions', 'recordMergeCounts'];
    return { ...actual, ...Object.fromEntries(names.map(n => [n, recorded(n)])) };
});

import { mergeBoms } from '../../src/services/bom/bomMergeService';
import { CREDENTIALS_STRIPPED_PROPERTY } from '../../src/services/bom/bomProcessingService';

const ROOT = 'pkg:generic/Example/merged@1.0.0';

function input(): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
        serialNumber: 'urn:uuid:5d0b7f6e-0a5c-4b8e-9d1e-000000000508',
        metadata: { component: { type: 'application', name: 'one', 'bom-ref': 'pkg:npm/one@1.0.0' } },
        components: [
            { type: 'library', name: 'lib', version: '1.0.0', purl: 'pkg:npm/lib@1.0.0', 'bom-ref': 'pkg:npm/lib@1.0.0',
                externalReferences: [{ type: 'vcs', url: 'https://u:p@h.example/x' }] },
            { type: 'library', name: 'other', version: '1.0.0', 'bom-ref': 'https://u:p@h.example/y' }
        ],
        dependencies: [{ ref: 'pkg:npm/one@1.0.0', dependsOn: ['pkg:npm/lib@1.0.0'] }]
    };
}

/** merge-boms, faked: the inputs' components under the merged root, and the root entry only. */
function fakeMergeBoms(..._args: any[]) {
    passes.calls.push({ name: 'merge-boms', args: [] });
    const components = mergeInputs.objs.flatMap((b: any) => b.components || []);
    return JSON.stringify({
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, serialNumber: 'urn:uuid:5d0b7f6e-0a5c-4b8e-9d1e-0000000005ff',
        metadata: { timestamp: '2026-12-24T00:00:00Z', component: { type: 'application', name: 'merged', version: '1.0.0', purl: ROOT, 'bom-ref': ROOT }, tools: { components: [] } },
        components,
        dependencies: [{ ref: ROOT, dependsOn: ['pkg:npm/lib@1.0.0'] }]
    });
}

function property(bom: any, name: string): string | undefined {
    return (bom.metadata.properties || []).find((p: any) => p.name === name)?.value;
}

describe('mergeBoms: the FDAW-508 per-input pass', () => {
    beforeEach(() => {
        passes.calls.length = 0;
        mergeInputs.objs = [];
        findBomObjectById.mockReset();
        shellExec.mockReset();
        findBomObjectById.mockImplementation(async () => input());
        shellExec.mockImplementation(async (...args: any[]) => fakeMergeBoms(...args));
    });

    it('runs S10 on every text value and the fold after the purl strip, per input, before the engine', async () => {
        const bom = await mergeBoms(['one'], { name: 'merged', group: 'Example', version: '1.0.0', purl: ROOT, structure: 'FLAT', tldOnly: false, ignoreDev: false } as any, 'org');

        expect(passes.calls.map(c => c.name)).toStrictEqual([
            'extractTldFromBom', 'dropExcludedAndDevComponents', 'stripPurlCredentials', 'stripUrlCredentialsInEveryText', 'foldStripTwins',
            'assignMissingBomRefs', 'rekeyUnlistedInputs', 'merge-boms', 'carryServices', 'dedupeBomRefs', 'stripPersonalDataAndLocalPaths',
            'foldReleaseRoots', 'fillReleaseNode', 'fillAttachedRoots', 'markReleaseNode', 'linkUnfoldedRoots',
            'linkOrphanComponents', 'dropDanglingRefs', 'declareUnknownCompositions', 'declareInferredCompositions', 'recordMergeCounts'
        ].filter(n => n !== 'extractTldFromBom'));
        const at = (name: string) => passes.calls.find(c => c.name === name)!;
        const all = (name: string) => passes.calls.filter(c => c.name === name);
        expect(all('stripUrlCredentialsInEveryText')).toHaveLength(1);
        expect(at('stripUrlCredentialsInEveryText').args[0]).toBe(at('stripPurlCredentials').result.bom);
        expect(at('foldStripTwins').args[0]).toBe(at('stripUrlCredentialsInEveryText').result.bom);
        expect([...at('foldStripTwins').args[1]].sort()).toStrictEqual(
            [...(at('stripPurlCredentials').result.produced ?? []), ...at('stripUrlCredentialsInEveryText').result.produced].sort());
        expect(at('assignMissingBomRefs').args[0]).toBe(at('foldStripTwins').result.bom);
        // never with the merged document
        expect(at('stripUrlCredentialsInEveryText').args[0].serialNumber).toBe('urn:uuid:5d0b7f6e-0a5c-4b8e-9d1e-000000000508');

        expect(JSON.stringify(mergeInputs.objs)).not.toContain('u:p@');
        expect(mergeInputs.objs[0].components.map((c: any) => c['bom-ref'])).toStrictEqual(['pkg:npm/lib@1.0.0', 'https://h.example/y']);
        expect(property(bom, CREDENTIALS_STRIPPED_PROPERTY)).toBe('2');
        expect(JSON.stringify(bom)).not.toContain('u:p@');
    });

    it('calls the pass once per input, each handed its own input', async () => {
        const second = () => JSON.parse(JSON.stringify(input()).split('"lib"').join('"lib2"').split('npm/lib@').join('npm/lib2@').split('"other"').join('"other2"')
            .split('h.example/y').join('h.example/y2').split('000000000508').join('000000000509'));
        findBomObjectById.mockImplementation(async (id: string) => (id === 'two' ? second() : input()));
        await mergeBoms(['one', 'two'], { name: 'merged', group: 'Example', version: '1.0.0', purl: ROOT, structure: 'FLAT', tldOnly: false, ignoreDev: false } as any, 'org');

        const calls = passes.calls.filter(c => c.name === 'stripUrlCredentialsInEveryText');
        expect(calls).toHaveLength(2);
        const purls = passes.calls.filter(c => c.name === 'stripPurlCredentials');
        calls.forEach((c, i) => expect(c.args[0]).toBe(purls[i].result.bom));
    });
});
