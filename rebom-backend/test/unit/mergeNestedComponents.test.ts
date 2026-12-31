import { describe, it, expect } from 'vitest';
import { arrangeNestedComponents, dropRepeatedComponents, separateSharedBomRefs, withinNestingLevels } from '../../src/services/bom/mergeNestedComponents';
import { walkComponents } from '../../src/services/bom/bomComponentExtractor';

/** The arrangement of the inputs of a merge, by which every nested component gets into the merged document. */

const lib = (name: string, extra: any = {}) => ({ type: 'library', name, version: '1', purl: `pkg:npm/${name}@1`, 'bom-ref': `pkg:npm/${name}@1`, ...extra });
const input = (root: any, components: any[], dependencies: any[] = []) => ({ metadata: root ? { component: root } : {}, components, dependencies });
const names = (components: any[] = []): any[] => components.map((c) => (c.components ? [c.name, names(c.components)] : c.name));

describe('arrangeNestedComponents, FLAT', () => {
    it('gives the inputs as they are when no copy holds a component', () => {
        const inputs = [input(lib('r1'), [lib('a', { components: [lib('x')] })]), input(lib('r2'), [lib('a'), lib('b')])];
        const out = arrangeNestedComponents(inputs, 'FLAT');
        expect(out.inputs[0]).toBe(inputs[0]);
        expect(out.inputs[1]).toBe(inputs[1]);
        expect(out.addToTopLevel).toStrictEqual([]);
    });

    it('adds what a later copy holds to the first copy, and points its references there', () => {
        const inputs = [
            input(lib('r1'), [lib('a', { components: [lib('x')] })]),
            input(lib('r2'), [lib('a', { 'bom-ref': 'copy', components: [lib('y')] })], [{ ref: 'copy', dependsOn: ['pkg:npm/y@1'] }])
        ];
        const before = structuredClone(inputs);
        const { inputs: out } = arrangeNestedComponents(inputs, undefined);
        expect(names(out[0].components)).toStrictEqual([['a', ['x', 'y']]]);
        expect(names(out[1].components)).toStrictEqual(['a']);
        expect(out[1].dependencies).toStrictEqual([{ ref: 'pkg:npm/a@1', dependsOn: ['pkg:npm/y@1'] }]);
        expect(inputs).toStrictEqual(before);
    });

    it('reads the roots of all inputs before the top levels', () => {
        const { inputs: out } = arrangeNestedComponents([input(lib('r1'), [lib('r2', { components: [lib('x')] })]), input(lib('r2'), [])], 'FLAT');
        expect(names([out[1].metadata.component])).toStrictEqual([['r2', ['x']]]);
        expect(names(out[0].components)).toStrictEqual(['r2']);
    });

    it('moves what a component without a key holds to the top level of its input', () => {
        const { inputs: out } = arrangeNestedComponents([input({ name: 'root', components: [lib('in-root')] }, [{ name: 'wrapper', components: [{ name: 'inner', components: [lib('x')] }] }])], 'FLAT');
        expect(names(out[0].components)).toStrictEqual(['wrapper', 'in-root', 'inner', 'x']);
        expect(out[0].metadata.component).toStrictEqual({ name: 'root' });
    });

    it('adds a package to the result when a component without a purl has its purl as bom-ref', () => {
        const root = { type: 'application', name: 'app', 'bom-ref': 'pkg:npm/a@1' };
        const out = arrangeNestedComponents([input(root, [lib('a', { components: [lib('x')] }), lib('b')]), input(null, [lib('a', { components: [lib('y')] })])], 'FLAT');
        expect(names(out.inputs[0].components)).toStrictEqual(['b']);
        expect(names(out.addToTopLevel)).toStrictEqual([['a', ['x', 'y']]]);
    });
});

describe('arrangeNestedComponents, FLAT, components without a purl under the bom-ref of a package', () => {
    const under = (name: string, held: string) => ({ type: 'library', name, version: '1', 'bom-ref': 'pkg:npm/a@1', components: [lib(held)] });

    it('adds one with another name although it has no purl and the first one has', () => {
        const out = arrangeNestedComponents([input(null, [lib('a')]), input(null, [under('other', 'x')])], 'FLAT');
        expect(names(out.addToTopLevel)).toStrictEqual([['other', ['x']]]);
    });

    it('keeps two of different names apart from each other', () => {
        const out = arrangeNestedComponents([input(null, [lib('a')]), input(null, [under('one', 'x')]), input(null, [under('two', 'y')])], 'FLAT');
        expect(names(out.addToTopLevel)).toStrictEqual([['one', ['x']], ['two', ['y']]]);
    });
});

describe('arrangeNestedComponents, HIERARCHICAL', () => {
    it('moves what a root holds to the top level of its input', () => {
        const untouched = input(lib('r2'), [lib('b', { components: [lib('y')] })]);
        const { inputs: out } = arrangeNestedComponents([input(lib('r1', { components: [lib('x')] }), [lib('a')]), untouched], 'HIERARCHICAL');
        expect(names(out[0].components)).toStrictEqual(['a', 'x']);
        expect(out[0].metadata.component).not.toHaveProperty('components');
        expect(out[1]).toBe(untouched);
    });

    it('sends an input without a root last and empty, and adds its components to the result', () => {
        const rooted = input(lib('r'), [lib('b')]);
        const out = arrangeNestedComponents([input(null, [lib('a')]), rooted], 'HIERARCHICAL');
        expect(out.inputs[0]).toBe(rooted);
        expect(out.inputs[1].components).toStrictEqual([]);
        expect(names(out.addToTopLevel)).toStrictEqual(['a']);
    });
});

describe('separateSharedBomRefs', () => {
    const line = (name: string, extra: any = {}) => lib(name, { 'bom-ref': 'L1', ...extra });

    it('gives a second package of a bom-ref one of its own, and its input\'s references follow', () => {
        const first = input(lib('r1'), [line('a')], [{ ref: 'L1', dependsOn: [] }]);
        const second = input(lib('r2'), [lib('h', { components: [line('b')] })], [{ ref: 'pkg:npm/h@1', dependsOn: ['L1'] }]);
        const out = separateSharedBomRefs([first, second]);
        expect(out[0]).toBe(first);
        expect(out[1].components[0].components[0]['bom-ref']).toBe('L1#2');
        expect(out[1].dependencies).toStrictEqual([{ ref: 'pkg:npm/h@1', dependsOn: ['L1#2'] }]);
    });

    it('keeps the bom-ref of copies of one package', () => {
        const inputs = [input(null, [line('a')]), input(null, [line('a')]), input(null, [{ name: 'a', version: '1', 'bom-ref': 'L1' }])];
        separateSharedBomRefs(inputs).forEach((out, i) => expect(out).toBe(inputs[i]));
    });

    it('gives a package that the root holds a bom-ref of its own', () => {
        const out = separateSharedBomRefs([input(null, [line('a')]), input(lib('r', { components: [line('b')] }), [])]);
        expect(out[1].metadata.component.components[0]['bom-ref']).toBe('L1#2');
    });

    it('keeps one bom-ref for a package URL written in two ways', () => {
        const at = (purl: string) => input(null, [line('a', { purl })]);
        const out = separateSharedBomRefs([at('pkg:npm/%40scope/a@1'), at('pkg:npm/@scope/a@1')]);
        expect(out.map((bom) => bom.components[0]['bom-ref'])).toStrictEqual(['L1', 'L1']);
    });

    it('keeps the bom-ref for a component with a CPE that follows the same one with a package URL', () => {
        const out = separateSharedBomRefs([input(null, [line('a')]), input(null, [{ name: 'a', version: '1', cpe: 'cpe:one', 'bom-ref': 'L1' }])]);
        expect(out[1].components[0]['bom-ref']).toBe('L1');
    });

    it('never gives a bom-ref that is taken', () => {
        const out = separateSharedBomRefs([input(null, [line('a')]), input(null, [line('b')]), input(null, [lib('c', { 'bom-ref': 'L1#2' })]), { ...input(null, [line('d')]), services: [{ 'bom-ref': 'L1#3' }] }]);
        expect(out.map((bom) => bom.components[0]['bom-ref'])).toStrictEqual(['L1', 'L1#4', 'L1#2', 'L1#5']);
    });

    it('settles the roots first, wherever a bom-ref is used before', () => {
        const out = separateSharedBomRefs([input(null, [line('a')]), input(line('root'), [])]);
        expect(out[1].metadata.component['bom-ref']).toBe('L1');
        expect(out[0].components[0]['bom-ref']).toBe('L1#2');
    });

    it('tells roots of different packages with one bom-ref apart, with their references and copies', () => {
        const out = separateSharedBomRefs([
            input(line('r1'), [], [{ ref: 'L1', dependsOn: [] }]),
            input(line('r2'), [lib('h')], [{ ref: 'L1', dependsOn: ['pkg:npm/h@1'] }]),
            input(null, [line('r1'), line('r2')])
        ]);
        expect(out[0].metadata.component['bom-ref']).toBe('L1');
        expect(out[1].metadata.component['bom-ref']).toBe('L1#2');
        expect(out[1].dependencies).toStrictEqual([{ ref: 'L1#2', dependsOn: ['pkg:npm/h@1'] }]);
        expect(out[2].components.map((c: any) => c['bom-ref'])).toStrictEqual(['L1', 'L1#2']);
    });

    it('tells two components without a purl apart by group, version and CPE', () => {
        const plain = (extra: any) => ({ name: 'n', version: '1', 'bom-ref': 'L1', ...extra });
        const refs = (a: any, b: any) => separateSharedBomRefs([input(null, [plain(a)]), input(null, [plain(b)])])[1].components[0]['bom-ref'];
        expect(refs({}, {})).toBe('L1');
        expect(refs({ cpe: 'cpe:one' }, {})).toBe('L1');
        expect(refs({ cpe: 'cpe:one' }, { cpe: 'cpe:two' })).toBe('L1#2');
        expect(refs({ group: 'g' }, {})).toBe('L1#2');
        expect(refs({}, { version: '2' })).toBe('L1#2');
    });

    it('never joins two packages through a component that could be either', () => {
        const plain = (extra: any) => input(null, [{ name: 'n', version: '1', 'bom-ref': 'L1', ...extra }]);
        const refs = (...extras: any[]) => separateSharedBomRefs(extras.map(plain)).map((bom) => bom.components[0]['bom-ref']);
        expect(refs({}, { purl: 'pkg:npm/n@1' }, { purl: 'pkg:npm/n@1?q=1' }, { purl: 'pkg:npm/n@1' })).toStrictEqual(['L1', 'L1', 'L1#2', 'L1']);
        expect(refs({}, { cpe: 'cpe:one' }, { cpe: 'cpe:two' }, { cpe: 'cpe:two' })).toStrictEqual(['L1', 'L1', 'L1#2', 'L1#2']);
    });
});

describe('withinNestingLevels', () => {
    const chain = (levels: number) => {
        let component: any = { name: `n${levels}` };
        for (let i = levels - 1; i > 0; i--) component = { name: `n${i}`, components: [component] };
        return component;
    };
    const depth = (bom: any) => Math.max(...walkComponents(bom, 1_000_000).map((e) => e.level));

    it('gives a document within the limit back as it is', () => {
        const bom = { components: [chain(64)] };
        expect(withinNestingLevels(bom, 64)).toStrictEqual({ bom, moved: 0 });
        expect(withinNestingLevels(bom, 64).bom).toBe(bom);
    });

    it('moves the one component of the 65th level, and leaves the given document as it was', () => {
        const source = { components: [chain(65)] };
        const before = structuredClone(source);
        expect(() => withinNestingLevels(source, 64)).not.toThrow();
        expect(source).toStrictEqual(before);
        expect(depth(withinNestingLevels(source, 64).bom)).toBe(64);
        expect(withinNestingLevels(source, 64).moved).toBe(1);
    });

    it.each([65, 200, 100_000])('moves what lies deeper to the top level: a chain of %i', (levels) => {
        const source = { components: [chain(levels)] };
        const { bom, moved } = withinNestingLevels(source, 64);
        const entries = walkComponents(bom, 64);
        expect(moved).toBe(Math.ceil(levels / 64) - 1);
        expect(new Set(entries.map((e) => e.component.name)).size).toBe(levels);
        expect(entries).toHaveLength(levels);
        expect(bom.components[1].name).toBe('n65');
        expect(bom.components[0].components).toHaveLength(1);
    });

    it('does the same below the root', () => {
        const { bom } = withinNestingLevels({ metadata: { component: { name: 'root', components: [chain(70)] } } }, 64);
        expect(depth(bom)).toBe(64);
        expect(names(bom.components)).toStrictEqual([['n65', [['n66', [['n67', [['n68', [['n69', ['n70']]]]]]]]]]]);
    });
});

describe('dropRepeatedComponents', () => {
    it('keeps one of two equal entries of a list, at every level and whatever the order of their fields', () => {
        const x = { name: 'x', version: '1' };
        const bom = { metadata: { component: { name: 'r', components: [x, { ...x }] } }, components: [{ name: 'h', components: [x, { version: '1', name: 'x' }, { name: 'x' }] }, { name: 'h', components: [x, { name: 'x' }] }] };
        const out = dropRepeatedComponents(bom);
        expect(out.components).toStrictEqual([{ name: 'h', components: [x, { name: 'x' }] }]);
        expect(out.metadata.component.components).toStrictEqual([x]);
    });

    it('gives a document without repeats back as it is', () => {
        const bom = { metadata: {}, components: [{ name: 'h', components: [{ name: 'x' }] }, { name: 'x' }, { name: 'e', components: [] }] };
        expect(dropRepeatedComponents(bom)).toBe(bom);
    });
});
