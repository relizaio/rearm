import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { logger } from '../../src/logger';
import {
    logListedLicenseDrops,
    recordListedLicenseDrops,
    DROPPED_LICENSE_PROPERTY
} from '../../src/services/bom/bomProcessingService';

/**
 * FDAW-428 T-13 (architecture 3.6 step 3): from rearm-cli 26.12.7 merge-boms folds the nested copies a
 * folded duplicate carries, so rebom predicts the listed licence expressions those folds drop at every
 * depth, with the path of merge-boms keys down to the node, and records them on that node.
 */

const D = 'pkg:npm/d@1';
const N1 = 'pkg:npm/n1@1';
const M1 = 'pkg:npm/m1@1';
const X_TEXT = 'BSD-3-Clause OR MIT';
const LISTED_DROP = 'merge-boms will drop the listed expression: the survivor licenses stand';
const NOT_RECORDED = 'merge-boms left no component at this path: the dropped licence expression is not recorded';

const X = () => [{ expression: X_TEXT }];
const MIT = () => [{ license: { id: 'MIT' } }];
const P = (value: string) => ({ name: DROPPED_LICENSE_PROPERTY, value });

function lib(purl: string, licenses?: any[], components?: any[]): any {
    const name = purl.replace(/^pkg:npm\//, '').replace(/@.*$/, '');
    return { type: 'library', name, version: '1', purl, 'bom-ref': purl, ...(licenses ? { licenses } : {}), ...(components ? { components } : {}) };
}

function input(root: string, components: any[]): any {
    const ref = `pkg:generic/${root}@1`;
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
        metadata: { component: { type: 'application', name: root, version: '1', purl: ref, 'bom-ref': ref } },
        components
    };
}

/** A: `d` holding n1 with the expression X; B: `d` holding n1 with MIT. */
const A = () => input('a', [lib(D, undefined, [lib(N1, X())])]);
const B = () => input('b', [lib(D, undefined, [lib(N1, MIT())])]);

/** The merged document as merge-boms writes it under FLAT: one `d` holding one n1 with the licences kept. */
function merged(n1Licenses: any[], deeper?: any[]): any {
    return { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, components: [lib(D, undefined, [lib(N1, n1Licenses, deeper)])] };
}

function records(component: any): any[] {
    return (component?.properties || []).filter((p: any) => p?.name === DROPPED_LICENSE_PROPERTY);
}

describe('logListedLicenseDrops and recordListedLicenseDrops at every depth (FDAW-428 T-13)', () => {
    let info: ReturnType<typeof vi.spyOn>;

    beforeEach(() => {
        info = vi.spyOn(logger, 'info').mockImplementation(() => undefined as any);
    });

    afterEach(() => {
        info.mockRestore();
    });

    const lines = (message: string) => info.mock.calls.filter((call: any[]) => call[1] === message);

    it('B first: one drop with path [d, n1], the expression X recorded on the nested n1', () => {
        const drops = logListedLicenseDrops([B(), A()]);

        expect(drops).toStrictEqual([{ key: N1, path: [D, N1], bomRef: N1, kept: MIT(), dropped: X(), expressions: [X_TEXT] }]);
        expect(lines(LISTED_DROP)).toStrictEqual([[{ bomRef: N1, kept: MIT(), dropped: X() }, LISTED_DROP]]);
        const bom = merged(MIT());

        expect(recordListedLicenseDrops(bom, drops)).toBe(1);

        expect(records(bom.components[0].components[0])).toStrictEqual([P(X_TEXT)]);
        expect(records(bom.components[0])).toStrictEqual([]);
    });

    it('A first: the line is logged, nothing is recorded, X is kept', () => {
        const drops = logListedLicenseDrops([A(), B()]);

        expect(drops).toStrictEqual([{ key: N1, path: [D, N1], bomRef: N1, kept: X(), dropped: MIT(), expressions: [] }]);
        expect(lines(LISTED_DROP)).toHaveLength(1);
        const bom = merged(X());

        expect(recordListedLicenseDrops(bom, drops)).toBe(0);

        expect(JSON.stringify(bom)).not.toContain(DROPPED_LICENSE_PROPERTY);
        expect(bom.components[0].components[0].licenses).toStrictEqual(X());
    });

    it('two levels: the drop is recorded on the deepest node', () => {
        const a = input('a', [lib(D, undefined, [lib(N1, undefined, [lib(M1, X())])])]);
        const b = input('b', [lib(D, undefined, [lib(N1, undefined, [lib(M1, MIT())])])]);

        const drops = logListedLicenseDrops([b, a]);

        expect(drops.map(d => [d.path, d.expressions])).toStrictEqual([[[D, N1, M1], [X_TEXT]]]);
        const bom = merged(undefined as any, [lib(M1, MIT())]);
        delete bom.components[0].components[0].licenses;
        expect(recordListedLicenseDrops(bom, drops)).toBe(1);
        expect(records(bom.components[0].components[0].components[0])).toStrictEqual([P(X_TEXT)]);
        expect(records(bom.components[0].components[0])).toStrictEqual([]);
    });

    it('a path that does not resolve: one info line, no record', () => {
        const drops = logListedLicenseDrops([B(), A()]);
        const bom = { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, components: [lib(D, undefined, [lib('pkg:npm/other@1', MIT())]), lib(N1, MIT())] };

        expect(recordListedLicenseDrops(bom, drops)).toBe(0);

        expect(JSON.stringify(bom)).not.toContain(DROPPED_LICENSE_PROPERTY);
        expect(lines(NOT_RECORDED)).toStrictEqual([[{ key: N1, path: [D, N1], expressions: [X_TEXT] }, NOT_RECORDED]]);
    });

    it('a drop without a path that does not resolve: the line names [key], no record', () => {
        const drops = [{ key: N1, bomRef: N1, kept: MIT(), dropped: X(), expressions: [X_TEXT] }] as any[];
        const bom = { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, components: [lib(D, undefined, [lib(N1, MIT())])] };

        expect(recordListedLicenseDrops(bom, drops)).toBe(0);

        expect(JSON.stringify(bom)).not.toContain(DROPPED_LICENSE_PROPERTY);
        expect(lines(NOT_RECORDED)).toStrictEqual([[{ key: N1, path: [N1], expressions: [X_TEXT] }, NOT_RECORDED]]);
    });

    it('top-level drops are unchanged: path = [key]', () => {
        const a = input('a', [lib(D, MIT())]);
        const b = input('b', [lib(D, X())]);

        const drops = logListedLicenseDrops([a, b]);

        expect(drops).toStrictEqual([{ key: D, path: [D], bomRef: D, kept: MIT(), dropped: X(), expressions: [X_TEXT] }]);
        const bom = { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, components: [lib(D, MIT())] };
        expect(recordListedLicenseDrops(bom, drops)).toBe(1);
        expect(records(bom.components[0])).toStrictEqual([P(X_TEXT)]);
    });

    it('a fold whose duplicate holds nothing leaves the nested copies alone: no nested drop', () => {
        const a = input('a', [lib(D, undefined, [lib(N1, X())])]);
        const b = input('b', [lib(D)]);

        expect(logListedLicenseDrops([a, b])).toStrictEqual([]);
        expect(logListedLicenseDrops([b, a])).toStrictEqual([]);
    });

    it('repeats in the survivor list fold once the duplicate carries, first of a key kept (unionChildren)', () => {
        const a = input('a', [lib(D, undefined, [lib(N1, MIT()), lib(N1, X())])]);
        const b = input('b', [lib(D, undefined, [lib(M1)])]);

        expect(logListedLicenseDrops([b, a]).map(d => [d.path, d.expressions])).toStrictEqual([[[D, N1], [X_TEXT]]]);
        // A first, B's d carries m1: A's own repeat of n1 is folded too
        expect(logListedLicenseDrops([a, b]).map(d => [d.path, d.expressions])).toStrictEqual([[[D, N1], [X_TEXT]]]);
        // A alone: nothing folds
        expect(logListedLicenseDrops([a])).toStrictEqual([]);
    });

    it('a nested node of the input root carries too, under the root key', () => {
        const a = input('a', []);
        a.metadata.component.components = [lib(N1, MIT())];
        const b = input('b', []);
        b.metadata.component.purl = a.metadata.component.purl;
        b.metadata.component['bom-ref'] = a.metadata.component['bom-ref'];
        b.metadata.component.components = [lib(N1, X())];

        expect(logListedLicenseDrops([a, b]).map(d => d.path)).toStrictEqual([[a.metadata.component.purl, N1]]);
    });

    it('walks a deep tree without recursion', () => {
        let deepA: any = lib('pkg:npm/leaf@1', X());
        let deepB: any = lib('pkg:npm/leaf@1', MIT());
        for (let i = 0; i < 20000; i++) {
            deepA = lib(`pkg:npm/level${i}@1`, undefined, [deepA]);
            deepB = lib(`pkg:npm/level${i}@1`, undefined, [deepB]);
        }
        const drops = logListedLicenseDrops([input('b', [deepB]), input('a', [deepA])]);

        expect(drops).toHaveLength(1);
        expect(drops[0].path).toHaveLength(20001);
        expect(drops[0].key).toBe('pkg:npm/leaf@1');
    });
});
