import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { assignMissingBomRefs } from '../../src/services/bom/bomProcessingService';
import { logger } from '../../src/logger';

/**
 * CBOM-23 T-1: the suffix walk of assignMissingBomRefs (CBOM-5 3.3) stays one pass over the document.
 * The refs are those of the walk that restarts at `#2` for every node (the reference below).
 */

const SERIAL = 'urn:uuid:3e671687-395b-41f5-a30f-a58921a69b79';

beforeEach(() => {
    vi.spyOn(logger, 'info').mockImplementation(() => undefined as any);
});
afterEach(() => vi.restoreAllMocks());

const refOf = (n: any) => (typeof n?.['bom-ref'] === 'string' && n['bom-ref'] !== '' ? n['bom-ref'] : undefined);
const isCrypto = (n: any) => !!n && typeof n === 'object' && !Array.isArray(n) && n.type === 'cryptographic-asset';
const versionOf = (n: any) => (n?.version === undefined || n?.version === null || n?.version === '' ? null : n.version);

/** The refs of every keyless named node, in walk order, by the walk that restarts at `#2` per node. */
function referenceRefs(bom: any): string[] {
    const holders = new Map<string, { node: any, service: boolean }>();
    const note = (node: any, service: boolean) => {
        const ref = refOf(node);
        if (ref && !holders.has(ref)) holders.set(ref, { node, service });
    };
    const collect = (node: any) => {
        if (!node || typeof node !== 'object') return;
        note(node, false);
        if (Array.isArray(node.components)) node.components.forEach(collect);
    };
    collect(bom.metadata?.component);
    (bom.components ?? []).forEach(collect);
    const collectServices = (s: any) => {
        if (!s || typeof s !== 'object') return;
        note(s, true);
        if (Array.isArray(s.services)) s.services.forEach(collectServices);
    };
    (bom.services ?? []).forEach(collectServices);
    const cryptoAssigned = new Set<string>();
    const reusable = (node: any, holder: { node: any, service: boolean }, ref: string) =>
        !isCrypto(node) && !cryptoAssigned.has(ref) &&
        !holder.service && holder.node?.name === node.name && versionOf(holder.node) === versionOf(node);
    const serial = typeof bom.serialNumber === 'string' && bom.serialNumber !== '' ? bom.serialNumber : undefined;
    const prefix = serial ?? refOf(bom.metadata?.component);
    const out: string[] = [];
    const visit = (node: any) => {
        if (!node || typeof node !== 'object') return;
        if (!refOf(node) && typeof node.name === 'string' && node.name !== '') {
            const version = versionOf(node);
            const nameVersion = version === null ? node.name : `${node.name}@${version}`;
            const crypto = isCrypto(node);
            const base = crypto && prefix !== undefined ? `${prefix}#${nameVersion}` : nameVersion;
            let ref = base;
            for (let n = 2; holders.has(ref) && !reusable(node, holders.get(ref)!, ref); n++) ref = `${base}#${n}`;
            if (!holders.has(ref)) holders.set(ref, { node, service: false });
            if (crypto) cryptoAssigned.add(ref);
            out.push(ref);
        }
        if (Array.isArray(node.components)) node.components.forEach(visit);
    };
    (bom.components ?? []).forEach(visit);
    return out;
}

/** The refs the keyless named nodes of `input` got in `out`, in walk order. */
function assignedRefs(input: any, out: any): string[] {
    const refs: string[] = [];
    const walk = (before: any, after: any) => {
        if (!before || typeof before !== 'object') return;
        if (!refOf(before) && typeof before.name === 'string' && before.name !== '') refs.push(after['bom-ref']);
        if (Array.isArray(before.components)) before.components.forEach((c: any, i: number) => walk(c, after.components[i]));
    };
    (input.components ?? []).forEach((c: any, i: number) => walk(c, out.components[i]));
    return refs;
}

const crypto = (name: string, version?: any) => ({ type: 'cryptographic-asset', name, ...(version === undefined ? {} : { version }), cryptoProperties: { assetType: 'algorithm' } });
const lib = (name: string, version?: any, ref?: string) => ({ type: 'library', name, ...(version === undefined ? {} : { version }), ...(ref ? { 'bom-ref': ref } : {}) });

/** Deterministic pseudo-random documents that mix every case of 3.3 and FDAW-6 3.4a on few names. */
function mixedDoc(seed: number, size: number, top: 'serial' | 'root' | 'neither'): any {
    let s = seed;
    const rnd = (k: number) => { s = (s * 1103515245 + 12345) % 2147483648; return s % k; };
    const names = ['AES', 'RSA', 'lib'];
    const versions = [undefined, '1', 1, '2'];
    const prefix = top === 'serial' ? SERIAL : 'root';
    const node = (depth: number): any => {
        const name = names[rnd(names.length)];
        const version = versions[rnd(versions.length)];
        const nv = version === undefined ? name : `${name}@${version}`;
        let n: any;
        switch (rnd(7)) {
            case 0: case 1: n = crypto(name, version); break;
            case 2: case 3: n = lib(name, version); break;
            // explicit holders of the candidates the walk looks at, of this or another name
            case 4: n = lib(rnd(2) ? name : 'other', version, `${nv}#${1 + rnd(4)}`.replace(/#1$/, '')); break;
            case 5: n = crypto(name, version); n['bom-ref'] = `${prefix}#${nv}${rnd(2) ? '' : `#${2 + rnd(3)}`}`; break;
            default: n = { type: 'library', name: '' }; break;
        }
        if (depth < 2 && rnd(5) === 0) n.components = Array.from({ length: 1 + rnd(3) }, () => node(depth + 1));
        return n;
    };
    const doc: any = {
        bomFormat: 'CycloneDX',
        metadata: { component: top === 'neither' ? { name: 'root' } : { name: 'root', 'bom-ref': 'root' } },
        components: Array.from({ length: size }, () => node(0)),
        services: [{ name: 'AES', 'bom-ref': top === 'neither' ? 'AES#3' : `${prefix}#AES#3` }, { name: 'lib', 'bom-ref': 'lib@1' }]
    };
    if (top === 'serial') doc.serialNumber = SERIAL;
    return doc;
}

/** Counts Map.prototype.has calls made while fn runs. */
function countHas(fn: () => void): number {
    const original = Map.prototype.has;
    let calls = 0;
    Map.prototype.has = function (this: Map<any, any>, key: any) { calls++; return original.call(this, key); };
    try { fn(); } finally { Map.prototype.has = original; }
    return calls;
}

describe('assignMissingBomRefs: one walk for same-name keyless nodes (CBOM-23 T-1)', () => {
    it('gives the refs of the walk from #2 on mixed documents (serial, root ref, neither prefix)', () => {
        for (const top of ['serial', 'root', 'neither'] as const) {
            for (let seed = 1; seed <= 60; seed++) {
                const input = mixedDoc(seed, 40, top);
                const expected = referenceRefs(input);
                expect(assignedRefs(input, assignMissingBomRefs(input)), `${top} seed ${seed}`).toStrictEqual(expected);
            }
        }
    });

    it('keeps the order of the walk from #2 when crypto assets and libraries of one name interleave without a prefix', () => {
        const input = { components: [crypto('AES'), lib('AES'), crypto('AES'), lib('AES'), lib('other', undefined, 'AES#4'), crypto('AES'), lib('AES')] };
        const out = assignMissingBomRefs(input);
        expect(assignedRefs(input, out)).toStrictEqual(['AES', 'AES#2', 'AES#3', 'AES#2', 'AES#5', 'AES#2']);
        expect(assignedRefs(input, out)).toStrictEqual(referenceRefs(input));
    });

    it('n keyless same-name crypto assets cost a number of lookups linear in n', () => {
        const doc = (n: number) => ({ serialNumber: SERIAL, metadata: { component: { name: 'root', 'bom-ref': 'root' } }, components: Array.from({ length: n }, () => crypto('AES')) });
        const small = countHas(() => assignMissingBomRefs(doc(1000)));
        const large = countHas(() => assignMissingBomRefs(doc(4000)));
        // linear: 4x the input costs about 4x the lookups; the walk from #2 costs about 16x (n^2/2: 500k and 8M)
        expect(large).toBeLessThan(5 * small);
        expect(large).toBeLessThan(10 * 4000);
    });

    it('n keyless libraries after n same-name crypto assets without a prefix cost a number of lookups linear in n', () => {
        const doc = (n: number) => ({ components: [...Array.from({ length: n }, () => crypto('AES')), ...Array.from({ length: n }, () => lib('AES'))] });
        const small = countHas(() => assignMissingBomRefs(doc(1000)));
        const large = countHas(() => assignMissingBomRefs(doc(4000)));
        expect(large).toBeLessThan(5 * small);
        expect(large).toBeLessThan(10 * 8000);
    });

    it('20000 keyless AES assets get serial#AES, serial#AES#2 .. serial#AES#20000', () => {
        const n = 20000;
        const input = { serialNumber: SERIAL, metadata: { component: { name: 'root', 'bom-ref': 'root' } }, components: Array.from({ length: n }, () => crypto('AES')) };
        const refs = assignMissingBomRefs(input).components.map((c: any) => c['bom-ref']);
        expect(refs[0]).toBe(`${SERIAL}#AES`);
        expect(refs.slice(1)).toStrictEqual(Array.from({ length: n - 1 }, (_, i) => `${SERIAL}#AES#${i + 2}`));
        expect(new Set(refs).size).toBe(n);
    }, 30000); // generous: about 0.1 s in one walk, about 35 s with the walk from #2 per asset
});
