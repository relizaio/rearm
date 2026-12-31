import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

// CBOM-23 (CBOM-5 architecture 4.2): a merge keeps distinct same-name crypto assets, re-points the
// refs inside cryptoProperties, and lets no curated node replace another input's node. The row lookup
// and `rearm bomutils merge-boms` are mocked as in mergeBomsServices.test.ts, so each case controls
// what the CLI returns and every pass rebom runs on it runs for real. No database.
const findBomObjectById = vi.fn();
const shellExec = vi.fn();
const createTmpFiles = vi.fn(async (objs: any[]) => objs.map((_: any, i: number) => `/tmp/merge-input-${i}.json`));

vi.mock('../../src/services/bom/bomCrudService', () => ({
    findBomObjectById: (...a: any[]) => findBomObjectById.apply(null, a as any),
    findBomObjectWithMetaById: async (id: string, org: string) => ({ bom: await findBomObjectById(id, org), meta: undefined })
}));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        createTmpFiles: (...a: any[]) => createTmpFiles.apply(null, a as any),
        deleteTmpFiles: vi.fn(async () => undefined),
        shellExec: (...a: any[]) => shellExec.apply(null, a as any)
    };
});

import { mergeBomObjects, mergeBomsWithInputRecord } from '../../src/services/bom/bomMergeService';
import {
    assignMissingBomRefs,
    rekeyUnlistedInputs,
    linkOrphanComponents,
    dedupeBomRefs,
    FOLDED_ROOT_PROPERTY,
    DEPENDENCIES_INFERRED_PROPERTY
} from '../../src/services/bom/bomProcessingService';
import {
    renameCryptoRefs,
    curatedLastOrder,
    inOrder,
    curatedNodesLast,
    restoreFrameModules,
    CBOM_CURATED_PROPERTY,
    CRYPTO_REF_FIELDS
} from '../../src/services/bom/cryptoMerge';
import { ingestDocumentOf } from '../../src/services/bom/bomAddService';
import validateBom from '../../src/validateBom';
import { logger } from '../../src/logger';
import { readFixture, NESTED, allComponents } from './cbomFixtureSupport';

const SERIAL = 'urn:uuid:00000000-0000-4000-8000-0000000000a1';
const NESTED_ROOT = 'pkg:generic/nested-sample@1.0.0';
const N1 = 'crypto/algorithm/rsa-2048-sig';
const N2 = 'crypto/algorithm/rsa-2048-pke';
const N3 = 'crypto/material/rsa-2048-public';
const N6 = 'crypto/algorithm/rsa-pkcs1-sha256';
const N7 = 'crypto/algorithm/aes-256-gcm';
const N8 = 'crypto/algorithm/sha-256';
const N9 = 'crypto/certificate/test-ca';
const N10 = 'crypto/protocol/tls-1.3';
const MERGED_ROOT = 'pkg:generic/Example/merged@1.0.0';
const OPTIONS: any = { name: 'merged', group: 'Example', version: '1.0.0', structure: 'FLAT', tldOnly: false, ignoreDev: false };
const INGEST_CONTEXT: any = { name: 'merged', group: 'Example', version: '1.0.0', belongsTo: 'RELEASE' };
const CURATED_MARK = { name: CBOM_CURATED_PROPERTY, value: 'true' };

function doc(root: any, components: any[], extra: any = {}): any {
    return { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, metadata: { component: root, ...(extra.metadata || {}) }, components, ...extra.top };
}

function appRoot(ref: string, extra: any = {}): any {
    return { type: 'application', name: ref, version: '1', 'bom-ref': ref, ...extra };
}

function lib(ref: string, name: string, version: string, extra: any = {}): any {
    return { type: 'library', 'bom-ref': ref, name, version, ...extra };
}

/** What the mocked CLI returns: the merged root and `components` as given (the CLI's own order). */
function cliOutput(components: any[], extra: any = {}): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
        serialNumber: 'urn:uuid:3c1f0a7e-14a1-4c1e-8f00-000000000023',
        metadata: { component: { type: 'application', name: 'merged', group: 'Example', version: '1.0.0', purl: MERGED_ROOT, 'bom-ref': MERGED_ROOT } },
        components,
        ...extra
    };
}

/** Sorted by the CLI's key (purl, else bom-ref), as merge-boms writes its flat list. */
function sortedByKey(components: any[]): any[] {
    const key = (c: any) => (typeof c.purl === 'string' && c.purl !== '' ? c.purl : c['bom-ref']);
    return [...components].sort((a, b) => (key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0));
}

function serveCli(output: any) {
    shellExec.mockImplementation(async () => JSON.stringify(output));
}

function refs(list: any[]): string[] {
    return list.map((c: any) => c['bom-ref']);
}

function byRef(bom: any, ref: string): any {
    return allComponents(bom).find((c: any) => c['bom-ref'] === ref);
}

/** Every string a CRYPTO_REF_FIELDS field of `component` holds. */
function cryptoRefsOf(component: any): string[] {
    const out: string[] = [];
    const walk = (value: any, path: ReadonlyArray<string>, at: number) => {
        if (at === path.length) { if (typeof value === 'string') out.push(value); return; }
        if (path[at] === '[]') { if (Array.isArray(value)) value.forEach(v => walk(v, path, at + 1)); return; }
        if (value && typeof value === 'object' && !Array.isArray(value)) walk(value[path[at]], path, at + 1);
    };
    CRYPTO_REF_FIELDS.forEach(path => walk(component?.cryptoProperties, path, 0));
    return out;
}

beforeEach(() => {
    findBomObjectById.mockReset();
    shellExec.mockReset();
    createTmpFiles.mockClear();
    vi.spyOn(logger, 'info').mockImplementation(() => undefined as any);
});
afterEach(() => vi.restoreAllMocks());

describe('assignMissingBomRefs: keyless crypto assets get a bom-ref of their own (case 1, 2)', () => {
    const keyless = (bom: any) => bom.components.filter((c: any) => c.name === 'AES');

    it('nested-crypto: N4 and N5 get serial#AES and serial#AES#2, every other node is the same object, stable', () => {
        const raw = readFixture(NESTED);
        const out = assignMissingBomRefs(raw);
        expect(refs(keyless(out))).toStrictEqual([`${SERIAL}#AES`, `${SERIAL}#AES#2`]);
        out.components.forEach((c: any, i: number) => {
            if (c.name !== 'AES') expect(c).toBe(raw.components[i]);
            else expect(c.cryptoProperties).toBe(raw.components[i].cryptoProperties);
        });
        expect(out.metadata).toBe(raw.metadata);
        expect(assignMissingBomRefs(readFixture(NESTED))).toStrictEqual(out);
        expect(assignMissingBomRefs(out)).toBe(out);
    });

    it('without serialNumber the root bom-ref is the prefix; with neither, AES and AES#2', () => {
        const noSerial = readFixture(NESTED);
        delete noSerial.serialNumber;
        expect(refs(keyless(assignMissingBomRefs(noSerial)))).toStrictEqual([`${NESTED_ROOT}#AES`, `${NESTED_ROOT}#AES#2`]);
        const neither = readFixture(NESTED);
        neither.serialNumber = '';
        delete neither.metadata.component['bom-ref'];
        expect(refs(keyless(assignMissingBomRefs(neither)))).toStrictEqual(['AES', 'AES#2']);
    });

    it('a held candidate gets #2; a held value never enters the ref; keyless libraries still share name@version', () => {
        const material = { type: 'cryptographic-asset', name: 'session-key', cryptoProperties: { assetType: 'related-crypto-material', relatedCryptoMaterialProperties: { type: 'secret-key', value: 'plainword' } } };
        const bom = doc(appRoot('root'), [
            lib(`${SERIAL}#AES`, 'holder', '1'),
            { type: 'cryptographic-asset', name: 'AES', cryptoProperties: { assetType: 'algorithm' } },
            material,
            { type: 'library', name: 'twin', version: '1' },
            { type: 'library', name: 'twin', version: '1' }
        ], { top: { serialNumber: SERIAL } });
        const out = assignMissingBomRefs(bom);
        expect(refs(out.components)).toStrictEqual([`${SERIAL}#AES`, `${SERIAL}#AES#2`, `${SERIAL}#session-key`, 'twin@1', 'twin@1']);
        expect(out.components[2]['bom-ref']).not.toContain('plainword');
    });
});

describe('mergeBomObjects: the merge-side name and version fold leaves crypto assets alone (case 3, 9)', () => {
    async function mergedRsaAndTwins(): Promise<any> {
        const nested = readFixture(NESTED);
        const rsa = nested.components.filter((c: any) => c.name === 'RSA');
        expect(refs(rsa)).toStrictEqual([N1, N2]);
        serveCli(cliOutput([...rsa, lib('twin-a', 'twin', '1'), lib('twin-b', 'twin', '1')]));
        return mergeBomObjects([nested], OPTIONS);
    }

    it('keeps both RSA 2048 assets and folds one of two purl-less libraries of one name and version', async () => {
        const bom = await mergedRsaAndTwins();
        expect(refs(bom.components.filter((c: any) => c.name === 'RSA'))).toStrictEqual([N1, N2]);
        expect(refs(bom.components.filter((c: any) => c.name === 'twin'))).toStrictEqual(['twin-a']);
    });

    it('the stored path keeps both RSA assets (ingestDocumentOf, origin MERGE)', async () => {
        const bom = await mergedRsaAndTwins();
        const stored = (await ingestDocumentOf(structuredClone(bom), { ...INGEST_CONTEXT }, 'MERGE')).document;
        expect(refs(allComponents(stored).filter((c: any) => c.name === 'RSA')).sort()).toStrictEqual([N1, N2].sort());
    });
});

describe('rekeyUnlistedInputs re-points the refs inside cryptoProperties (case 4)', () => {
    it('every ref field that named a re-keyed node names <base>#<ref>; N8 and the input are untouched', () => {
        const nested = readFixture(NESTED);
        nested.components.push({
            type: 'cryptographic-asset', 'bom-ref': 'crypto/protocol/ikev2', name: 'IKEv2',
            cryptoProperties: { assetType: 'protocol', protocolProperties: { type: 'ikev2', ikev2TransformTypes: { encr: [N7], prf: [N8] } } }
        });
        const before = structuredClone(nested);
        const listedRoots = [N1, N3, N6, N7, N9];
        const listed = listedRoots.map((ref, i) => doc({ type: 'library', name: `listed-${i}`, version: '1', 'bom-ref': ref }, [], { top: { serialNumber: `urn:uuid:00000000-0000-4000-8000-00000000010${i}` } }));
        const ids = [...listedRoots.map((_, i) => `listed-${i}`), 'nested'];
        const options = { ...OPTIONS, rootComponentMergeMode: 'PRESERVE_UNDER_NEW_ROOT', releaseRootIds: listedRoots.map((_, i) => `listed-${i}`) };

        const result = rekeyUnlistedInputs(ids, [...listed, nested], options);
        const out = result.inputs[5];
        const Q = (ref: string) => `${SERIAL}#${ref}`;

        expect(nested).toStrictEqual(before);
        result.inputs.slice(0, 5).forEach((input: any, i: number) => expect(input).toBe(listed[i]));
        const material = byRef(out, Q(N3)).cryptoProperties.relatedCryptoMaterialProperties;
        expect(material.algorithmRef).toBe(Q(N1));
        expect(material.securedBy.algorithmRef).toBe(Q(N7));
        const cert = byRef(out, Q(N9)).cryptoProperties.certificateProperties;
        expect(cert.signatureAlgorithmRef).toBe(Q(N6));
        expect(cert.subjectPublicKeyRef).toBe(Q(N3));
        const tls = byRef(out, N10).cryptoProperties.protocolProperties;
        expect(tls.cipherSuites[0].algorithms).toStrictEqual([Q(N7), N8]);
        expect(tls.cryptoRefArray).toStrictEqual([Q(N9)]);
        const ike = byRef(out, 'crypto/protocol/ikev2').cryptoProperties.protocolProperties.ikev2TransformTypes;
        expect(ike.encr).toStrictEqual([Q(N7)]);
        expect(ike.prf).toStrictEqual([N8]);
        expect(out.dependencies.find((d: any) => d.ref === NESTED_ROOT).provides).toStrictEqual([Q(N1), N2, Q(N6)]);
        expect(out.dependencies.find((d: any) => d.ref === Q(N9)).dependsOn).toStrictEqual([Q(N6), Q(N3)]);
        const refsNow = new Set(allComponents(out).map((c: any) => c['bom-ref']));
        allComponents(out).flatMap(cryptoRefsOf).forEach(r => expect(refsNow.has(r), r).toBe(true));
    });
});

describe('renameCryptoRefs: shapes it leaves alone (case 5)', () => {
    it('a non-string ref, a cipher suite without algorithms and a node without cryptoProperties are left as they are', () => {
        const odd = { type: 'cryptographic-asset', 'bom-ref': 'odd', name: 'odd', cryptoProperties: { relatedCryptoMaterialProperties: { algorithmRef: 7 }, protocolProperties: { cipherSuites: [{ name: 'X' }], cryptoRefArray: 'a' } } };
        const plain = lib('a', 'a', '1');
        const bom = doc(appRoot('root'), [odd, plain]);
        const out = renameCryptoRefs(bom, new Map([['a', 'b'], ['7', 'x']]));
        expect(out).toBe(bom);
        expect(renameCryptoRefs(bom, new Map())).toBe(bom);
    });

    it('renames a ref at any depth, metadata.component included, and copies only the changed path', () => {
        const deep = { type: 'cryptographic-asset', 'bom-ref': 'cert', name: 'cert', cryptoProperties: { certificateProperties: { signatureAlgorithmRef: 'old' } } };
        const sibling = lib('s', 's', '1');
        const root = appRoot('root', { components: [{ ...lib('mid', 'mid', '1'), components: [deep] }] });
        const bom = doc(root, [sibling]);
        const out = renameCryptoRefs(bom, new Map([['old', 'new']]));
        expect(out.metadata.component.components[0].components[0].cryptoProperties.certificateProperties.signatureAlgorithmRef).toBe('new');
        expect(deep.cryptoProperties.certificateProperties.signatureAlgorithmRef).toBe('old');
        expect(out.components).toBe(bom.components);
    });
});

describe('linkOrphanComponents: a crypto asset named in provides is not an orphan (case 6)', () => {
    const crypto = (ref: string) => ({ type: 'cryptographic-asset', 'bom-ref': ref, name: ref, cryptoProperties: { assetType: 'algorithm' } });

    it('B and C are linked and counted, A (provided by the root) is not', () => {
        const bom = doc(appRoot('root'), [crypto('A'), crypto('B'), lib('C', 'C', '1')], { top: { dependencies: [{ ref: 'root', provides: ['A', 'C'] }] } });
        const out = linkOrphanComponents(bom);
        expect(out.count).toBe(2);
        expect(out.bom.dependencies.find((d: any) => d.ref === 'root').dependsOn).toStrictEqual(['B', 'C']);
        expect(out.bom.metadata.component.properties).toStrictEqual([{ name: DEPENDENCIES_INFERRED_PROPERTY, value: '2' }]);
    });

    it('A provided only by an entry whose ref resolves to nothing is linked', () => {
        const bom = doc(appRoot('root'), [crypto('A')], { top: { dependencies: [{ ref: 'ghost', provides: ['A'] }] } });
        const out = linkOrphanComponents(bom);
        expect(out.count).toBe(1);
        expect(out.bom.dependencies.find((d: any) => d.ref === 'root').dependsOn).toStrictEqual(['A']);
    });
});

describe('curated inputs are merged last (case 7)', () => {
    const curated = (name: string, value = 'true') => doc(appRoot(name), [], { metadata: { properties: [{ name: CBOM_CURATED_PROPERTY, value }] } });
    const scanner = (name: string) => doc(appRoot(name), []);

    it('mergeBomObjects writes [a, b, curated, curated 2]; without a curated input the very array is used', async () => {
        const c1 = curated('c1'), a = scanner('a'), c2 = curated('c2'), b = scanner('b');
        serveCli(cliOutput([]));
        await mergeBomObjects([c1, a, c2, b], OPTIONS);
        expect(createTmpFiles.mock.calls[0][0]).toStrictEqual([a, b, c1, c2]);
        createTmpFiles.mock.calls[0][0].forEach((o: any, i: number) => expect(o).toBe([a, b, c1, c2][i]));

        const plain = [scanner('x'), scanner('y')];
        await mergeBomObjects(plain, OPTIONS);
        expect(createTmpFiles.mock.calls[1][0]).toBe(plain);
    });

    it('a property on a component, the value false and True do not make an input curated', () => {
        const onComponent = doc(appRoot('p', { properties: [CURATED_MARK] }), [lib('l', 'l', '1', { properties: [CURATED_MARK] })]);
        const inputs = [onComponent, curated('f', 'false'), curated('t', 'True'), scanner('s')];
        expect(curatedLastOrder(inputs)).toStrictEqual([0, 1, 2, 3]);
        expect(inOrder(inputs, curatedLastOrder(inputs))).toBe(inputs);
    });

    it('curatedLastOrder gives [1, 3, 0, 2] and keeps three aligned arrays aligned', () => {
        const inputs = [curated('c1'), scanner('a'), curated('c2'), scanner('b')];
        const order = curatedLastOrder(inputs);
        expect(order).toStrictEqual([1, 3, 0, 2]);
        const ids = ['id-c1', 'id-a', 'id-c2', 'id-b'];
        const meta = [{ m: 'c1' }, { m: 'a' }, { m: 'c2' }, { m: 'b' }];
        const [i2, d2, m2] = [inOrder(ids, order), inOrder(inputs, order), inOrder(meta, order)];
        expect(i2).toStrictEqual(['id-a', 'id-b', 'id-c1', 'id-c2']);
        d2.forEach((d: any, k: number) => {
            expect(`id-${d.metadata.component.name}`).toBe(i2[k]);
            expect(m2[k].m).toBe(d.metadata.component.name);
        });
        expect(ids).toStrictEqual(['id-c1', 'id-a', 'id-c2', 'id-b']);
    });
});

describe('frame module restore (case 8)', () => {
    it('mergeBomObjects resolves on a frame without module, which gets module "", the other frame unchanged', async () => {
        const asset = {
            type: 'cryptographic-asset', 'bom-ref': 'crypto/algorithm/x', name: 'X', cryptoProperties: { assetType: 'algorithm' },
            evidence: { callstack: { frames: [{ function: 'f', line: 1 }, { module: 'm', function: 'g' }] } }
        };
        const raw = cliOutput([asset]);
        await expect(validateBom(structuredClone(raw))).rejects.toBeTruthy();
        serveCli(raw);
        const bom = await mergeBomObjects([doc(appRoot('a'), [])], OPTIONS);
        expect(bom.components[0].evidence.callstack.frames).toStrictEqual([{ function: 'f', line: 1, module: '' }, { module: 'm', function: 'g' }]);
        expect(restoreFrameModules(bom).bom).toBe(bom);
    });
});

describe('curated nodes never win a later fold (case 10)', () => {
    const curatedDoc = (components: any[]) => doc(appRoot('curated-root'), components, { metadata: { properties: [CURATED_MARK] } });
    const scannerDoc = (components: any[]) => doc(appRoot('scanner-root'), components);

    async function merge(inputs: any[], components: any[]): Promise<any> {
        serveCli(cliOutput(sortedByKey(components)));
        return mergeBomObjects(inputs, OPTIONS);
    }

    it('(a) by prefix and origin: zz-lib is kept over curated/lib, also on the stored path', async () => {
        const c = lib('curated/lib', 'x', '1');
        const s = lib('zz-lib', 'x', '1');
        const bom = await merge([curatedDoc([c]), scannerDoc([s])], [c, s]);
        expect(refs(bom.components)).toStrictEqual(['zz-lib']);
        const stored = (await ingestDocumentOf(structuredClone(bom), { ...INGEST_CONTEXT }, 'MERGE')).document;
        expect(refs(stored.components)).toStrictEqual(['zz-lib']);
    });

    it('(b) by origin: a curated aa-lib without the prefix does not replace zz-lib', async () => {
        const c = lib('aa-lib', 'x', '1');
        const s = lib('zz-lib', 'x', '1');
        const bom = await merge([curatedDoc([c]), scannerDoc([s])], [c, s]);
        expect(refs(bom.components)).toStrictEqual(['zz-lib']);
    });

    it('(c) by prefix: no input carries the marker, zz-lib is kept over curated/lib', async () => {
        const c = lib('curated/lib', 'x', '1');
        const s = lib('zz-lib', 'x', '1');
        const bom = await merge([doc(appRoot('one'), [c]), scannerDoc([s])], [c, s]);
        expect(refs(bom.components)).toStrictEqual(['zz-lib']);
    });

    it('(d) fold by bom-ref: one a1 is left, with the scanner name', async () => {
        const c = lib('a1', 'curated-name', '1');
        const s = lib('a1', 'scanner-name', '1', { purl: 'pkg:npm/scanner-name@1' });
        const bom = await merge([curatedDoc([c]), scannerDoc([s])], [c, s]);
        const deduped = dedupeBomRefs(bom).bom;
        const a1 = allComponents(deduped).filter((x: any) => x['bom-ref'] === 'a1');
        expect(a1).toHaveLength(1);
        expect(a1[0].name).toBe('scanner-name');
        expect(allComponents(deduped).filter((x: any) => x.name === 'curated-name')).toStrictEqual([]);
    });

    it('(e) the same list when no component is curated; nested components are not moved', () => {
        const plain = doc(appRoot('r'), [lib('a', 'a', '1'), lib('b', 'b', '1')]);
        expect(curatedNodesLast(plain, new Set(['zzz']))).toBe(plain);
        const nested = doc(appRoot('r'), [{ ...lib('p', 'p', '1'), components: [lib('curated/n', 'n', '1'), lib('m', 'm', '1')] }, lib('q', 'q', '1')]);
        expect(curatedNodesLast(nested, new Set())).toBe(nested);
        const top = doc(appRoot('r'), [lib('curated/t', 't', '1'), nested.components[0], nested.components[1]]);
        const out = curatedNodesLast(top, new Set());
        expect(refs(out.components)).toStrictEqual(['p', 'q', 'curated/t']);
        expect(out.components[0]).toBe(nested.components[0]);
    });
});

describe('mergeBomsWithInputRecord: the folds that go by input order (case 11)', () => {
    const GROUP = 'Example';
    const REL = { name: 'rel', version: '1', group: GROUP };
    const SCANNER_ROOT = 'pkg:generic/Example/rel@1?belongsto=RELEASE';
    const CURATED_ROOT = 'pkg:generic/Example/rel@1?belongsto=RELEASE&curated=yes';
    const releaseRoot = (purl: string, description: string) => ({ type: 'application', ...REL, purl, 'bom-ref': purl, description });
    const curated = (services: any[] = []) => ({ ...doc(releaseRoot(CURATED_ROOT, 'curated root'), [], { metadata: { properties: [CURATED_MARK] } }), ...(services.length ? { services } : {}) });
    const scanner = (services: any[] = []) => ({ ...doc(releaseRoot(SCANNER_ROOT, 'scanner root'), []), ...(services.length ? { services } : {}) });
    const options = (extra: any = {}) => ({ ...REL, structure: 'FLAT', tldOnly: false, ignoreDev: false, rootComponentMergeMode: 'FLATTEN_UNDER_NEW_ROOT', ...extra });
    const merged = (components: any[]) => ({
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, serialNumber: 'urn:uuid:3c1f0a7e-14a1-4c1e-8f00-000000000024',
        metadata: { component: { type: 'application', ...REL, purl: 'pkg:generic/Example/rel@1', 'bom-ref': 'pkg:generic/Example/rel@1' } },
        components
    });

    function serve(inputs: Record<string, any>, out: any) {
        findBomObjectById.mockImplementation(async (id: string) => structuredClone(inputs[id]));
        serveCli(out);
    }

    it('(a) services: one svc, with the scanner name', async () => {
        serve({ cur: curated([{ 'bom-ref': 'svc', name: 'curated-svc' }]), scan: scanner([{ 'bom-ref': 'svc', name: 'scanner-svc' }]) }, merged([]));
        const ids = ['cur', 'scan'];
        const { bom } = await mergeBomsWithInputRecord(ids, options() as any, 'org');
        expect(bom.services).toStrictEqual([{ 'bom-ref': 'svc', name: 'scanner-svc' }]);
        expect(ids).toStrictEqual(['cur', 'scan']);
    });

    it('(b) release roots: the merged root takes the scanner root description', async () => {
        serve({ cur: curated(), scan: scanner() }, merged([releaseRoot(CURATED_ROOT, 'curated root'), releaseRoot(SCANNER_ROOT, 'scanner root')].map(r => ({ ...r }))));
        const { bom } = await mergeBomsWithInputRecord(['cur', 'scan'], options({ releaseRootIds: ['cur', 'scan'] }) as any, 'org');
        expect(bom.metadata.component.description).toBe('scanner root');
    });

    it('(c) alignment: with only the scanner listed, the scanner root is folded and the curated root stays', async () => {
        serve({ cur: curated(), scan: scanner() }, merged([releaseRoot(CURATED_ROOT, 'curated root'), releaseRoot(SCANNER_ROOT, 'scanner root')]));
        const { bom } = await mergeBomsWithInputRecord(['cur', 'scan'], options({ releaseRootIds: ['scan'] }) as any, 'org');
        expect((bom.metadata.component.properties || []).filter((p: any) => p.name === FOLDED_ROOT_PROPERTY)).toStrictEqual([{ name: FOLDED_ROOT_PROPERTY, value: SCANNER_ROOT }]);
        expect(refs(bom.components)).toContain(CURATED_ROOT);
        expect(refs(bom.components)).not.toContain(SCANNER_ROOT);
    });
});
