import { describe, it, expect } from 'vitest';
import { createHash } from 'crypto';
import ExcelJS from 'exceljs';
import { hasNestedComponents, parseBom, STORED_NESTING_LEVELS, UPLOAD_NESTING_LEVELS, walkComponents } from '../../src/services/bom/bomComponentExtractor';
import { computeBomDigest, computeBomDigestOnly, computeEnrichedBomContent, dropExcludedAndDevComponents } from '../../src/services/bom/bomProcessingService';
import { deduplicateBom } from '../../src/services/bom/bomAddService';
import { bomToCsv, bomToExcel } from '../../src/services/bom/bomExportService';
import { BomNestingError, BomValidationError } from '../../src/types/errors';
import { loadFixture } from '../helpers';

/** The walk over nested components and its readers: the list, the digest, the store's de-dup and the tables. */

const lib = (name: string, extra: any = {}) => {
    const purl = `pkg:npm/${name}@1.0.0`;
    return { type: 'library', name, version: '1.0.0', purl, 'bom-ref': purl, ...extra };
};
const doc = (components: any[], extra: any = {}) => ({
    bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
    metadata: { component: { type: 'application', name: 'app', version: '1.0.0', 'bom-ref': 'pkg:npm/app@1.0.0' } },
    components, dependencies: [], ...extra
});
const withRootHolding = (components: any[], held: any[]) => {
    const bom: any = doc(components);
    bom.metadata.component.components = held;
    return bom;
};
/** One top-level component with a chain below it, `levels` components in all. */
function chain(levels: number): any {
    let component: any = lib('last');
    for (let i = 1; i < levels; i++) component = { type: 'library', name: `level-${levels - i}`, components: [component] };
    return doc([component]);
}
const purls = (bom: any) => parseBom(bom).components.map((c) => c.canonicalPurl);

describe('walkComponents', () => {
    it('gives the root, the top level, then what is nested in the order of the document', () => {
        const bom = withRootHolding(
            [
                lib('top-1', { components: [lib('one-a', { components: [lib('one-a-x')] }), null, 'text', lib('one-b')] }),
                { type: 'device', name: 'board', components: [lib('on-board')] },
                { name: 'wrapper', components: [lib('wrapped')] },
                lib('top-2', { components: 'not a list' }),
                7
            ],
            [lib('root-a', { components: [lib('root-a-x')] })]
        );

        const entries = walkComponents(bom);

        expect(entries.map((e) => [e.component.name, e.level, e.holder?.component.name ?? null, e.isRoot])).toStrictEqual([
            ['app', 0, null, true],
            ['top-1', 1, null, false],
            ['board', 1, null, false],
            ['wrapper', 1, null, false],
            ['top-2', 1, null, false],
            ['root-a', 1, 'app', false],
            ['root-a-x', 2, 'root-a', false],
            ['one-a', 2, 'top-1', false],
            ['one-a-x', 3, 'one-a', false],
            ['one-b', 2, 'top-1', false],
            ['on-board', 2, 'board', false],
            ['wrapped', 2, 'wrapper', false]
        ]);
        expect(hasNestedComponents(entries)).toBe(true);
    });

    it('finds no nesting in a flat document, an empty one or none', () => {
        expect(hasNestedComponents(walkComponents(doc([lib('a', { components: [] })])))).toBe(false);
        expect(walkComponents(null)).toStrictEqual([]);
        expect(walkComponents({ components: {} })).toStrictEqual([]);
    });

    it.each([UPLOAD_NESTING_LEVELS, STORED_NESTING_LEVELS])('takes %i levels and refuses one more', (limit) => {
        expect(walkComponents(chain(limit), limit)).toHaveLength(limit + 1);
        expect(() => walkComponents(chain(limit + 1), limit)).toThrow(BomNestingError);
    });

    it.each([UPLOAD_NESTING_LEVELS, STORED_NESTING_LEVELS])('does not refuse %i levels', (limit) => {
        expect(() => walkComponents(chain(limit), limit)).not.toThrow();
    });

    it('has one text for an upload and one for a stored document', () => {
        expect(UPLOAD_NESTING_LEVELS).toBe(32);
        expect(STORED_NESTING_LEVELS).toBe(64);
        expect(() => walkComponents(chain(33), UPLOAD_NESTING_LEVELS))
            .toThrow('The SBOM nests components more than 32 levels deep. ReARM reads up to 32 levels.');
        expect(() => walkComponents(chain(65)))
            .toThrow('The stored SBOM nests components more than 64 levels deep, which ReARM does not read. Make the SBOM again with at most 32 levels and upload it.');
    });

    it('refuses a chain of 100,000 levels with the validation error', () => {
        expect(() => walkComponents(chain(100_000))).toThrow(BomValidationError);
    });

    it('lists and digests 200,000 components in one holder', () => {
        const wide = doc([{ name: 'holder', components: Array.from({ length: 200_000 }, (_, i) => lib(`n${i}`)) }]);
        expect(parseBom(wide).components).toHaveLength(200_000);
        expect(computeBomDigest(wide)).toMatch(/^[0-9a-f]{64}$/);
    });

    it('is the limit of the two calls of the SBOM check', async () => {
        await expect(computeBomDigestOnly('CYCLONEDX', chain(33))).rejects.toThrow('more than 32 levels');
        await expect(computeEnrichedBomContent('CYCLONEDX', chain(33), 'org')).rejects.toThrow('more than 32 levels');
        await expect(computeBomDigestOnly('CYCLONEDX', chain(32))).resolves.toBe(computeBomDigest(chain(32)));
    });
});

describe('parseBom on nested components', () => {
    it('lists a package below the root, a component, a wrapper without a purl and a device, none as root', () => {
        const bom = withRootHolding(
            [lib('top', { components: [lib('in-top')] }), { name: 'wrapper', components: [lib('wrapped')] }, { type: 'device', name: 'board', purl: 'pkg:generic/board@1', components: [{ type: 'device', name: 'module', components: [lib('on-board', { components: [lib('on-chip')] })] }] }],
            [lib('in-root')]
        );
        const listed = parseBom(bom).components;
        expect(listed.map((c) => c.canonicalPurl)).toStrictEqual(
            ['top', 'in-root', 'in-top', 'wrapped', 'on-board', 'on-chip'].map((name) => `pkg:npm/${name}@1.0.0`));
        expect(listed.every((c) => !c.isRoot)).toBe(true);
    });

    it('lists a package at several places once, as the top level has it', () => {
        const nestedCopy = lib('a', { licenses: [{ license: { id: 'MIT' } }], 'bom-ref': 'copy' });
        const listed = parseBom(doc([lib('h', { components: [nestedCopy] }), lib('g', { components: [nestedCopy] }), lib('a', { licenses: [{ license: { id: 'ISC' } }] })])).components;
        expect(listed.map((c) => c.canonicalPurl)).toStrictEqual(['h', 'g', 'a'].map((name) => `pkg:npm/${name}@1.0.0`));
        expect(JSON.stringify(listed[2].licenses)).toContain('ISC');
        expect(JSON.stringify(listed)).not.toContain('MIT');
    });

    it('lists a nested component by its CPE or by a purl without a version, and one with neither not at all', () => {
        const cpe = 'cpe:2.3:a:vendor:thing:1.0:*:*:*:*:*:*:*';
        const listed = parseBom(doc([{ name: 'holder', components: [{ name: 'thing', cpe }, { name: 'open', purl: 'pkg:npm/open' }, { name: 'nothing', version: '1' }] }])).components;
        expect(listed.map((c) => c.canonicalPurl)).toStrictEqual([cpe, 'pkg:npm/open']);
    });

    it('adds the CPE only a later copy has as one more entry of the package, each CPE once', () => {
        const cpe = (v: string) => `cpe:2.3:a:vendor:thing:${v}:*:*:*:*:*:*:*`;
        const bom = doc([lib('a'), lib('h', { components: [lib('a', { cpe: cpe('1') }), lib('a', { cpe: cpe('1') }), lib('a', { cpe: cpe('2') })] })]);
        const entries = parseBom(bom).components.filter((c) => c.canonicalPurl === 'pkg:npm/a@1.0.0');
        expect(entries.map((c) => c.cpe)).toStrictEqual([null, cpe('1'), cpe('2')]);
        expect(new Set(entries.map((c) => c.fullPurl)).size).toBe(1);
    });

    it('lists the CPE of a package although another package has the same CPE', () => {
        const cpe = 'cpe:2.3:a:vendor:thing:1:*:*:*:*:*:*:*';
        const listed = parseBom(doc([lib('a', { cpe }), lib('b'), lib('h', { components: [lib('b', { cpe })] })])).components;
        expect(listed.filter((c) => c.canonicalPurl === 'pkg:npm/b@1.0.0').map((c) => c.cpe)).toStrictEqual([null, cpe]);
    });

    it('gives a package that has a license no other one, under another full purl either', () => {
        const other = (extra: any = {}) => lib('a', { purl: 'pkg:npm/a@1.0.0?arch=x', 'bom-ref': 'other', ...extra });
        const listed = parseBom(doc([
            lib('a', { licenses: [{ license: { id: 'MIT' } }] }),
            lib('h', { components: [other(), other({ licenses: [{ license: { id: 'ISC' } }] })] })
        ])).components;
        expect(JSON.stringify(listed.filter((c) => c.fullPurl.endsWith('arch=x')).map((c) => c.licenses))).toBe('[[]]');
    });

    it('takes the first license list that is not empty', () => {
        const bom = doc([lib('a', { licenses: [] }), lib('h', { components: [lib('a', { licenses: [{ license: { id: 'MIT' } }] }), lib('a', { licenses: [{ license: { id: 'ISC' } }] })] })]);
        const entry = parseBom(bom).components.find((c) => c.canonicalPurl === 'pkg:npm/a@1.0.0')!;
        expect(JSON.stringify(entry.licenses)).toContain('MIT');
        expect(JSON.stringify(entry.licenses)).not.toContain('ISC');
    });

    it('takes neither from a second copy in a flat document', () => {
        const copy = lib('a', { cpe: 'cpe:2.3:a:vendor:thing:1:*:*:*:*:*:*:*', licenses: [{ license: { id: 'MIT' } }] });
        const listed = parseBom(doc([lib('a'), copy])).components;
        expect(listed).toHaveLength(1);
        expect(listed[0].cpe).toBeNull();
        expect(listed[0].licenses).toStrictEqual([]);
    });

    it('resolves a dependency between two nested components, and makes none of the nesting', () => {
        const bom = doc([lib('h', { components: [lib('a', { 'bom-ref': 'A' }), lib('b', { 'bom-ref': 'B' })] })]);
        expect(parseBom(bom).dependencies).toStrictEqual([]);
        const edges = parseBom({ ...bom, dependencies: [{ ref: 'A', dependsOn: ['B'] }] }).dependencies;
        expect(edges.map((e) => [e.sourceCanonicalPurl, e.targetCanonicalPurl])).toStrictEqual([['pkg:npm/a@1.0.0', 'pkg:npm/b@1.0.0']]);
    });
});

/** Fixtures without nesting: digest, sha256 (first 16) of the list as JSON and of the CSV, as computed before the walk. */
const FLAT_FIXTURES: [string, string, string, string][] = [
    ['cyclonedx-augmented.json', 'd148f55ffa56d1f7694b6859857e68cd570bf3625a59ceb8a32270dd4209500c', '33eb9058c8d0b267', 'fc56dde229594842'],
    ['cyclonedx-for-merge.json', 'a23747a7343f5cdd1ba08e75a26e54852c22eac17e585c5d6ed799b67cee60f5', '01a3fc1b725759de', 'b414ddace3b78577'],
    ['cyclonedx-merged-tld.json', 'c3b45a79059770bcd3b5a73d011d8cacfba969b0aae9999d44cff92c69caeff4', '58986e6380c7da23', 'd4f91a51a4865496'],
    ['cyclonedx-raw-cdxgen.json', 'd148f55ffa56d1f7694b6859857e68cd570bf3625a59ceb8a32270dd4209500c', '3089beec147b7d3f', 'fc56dde229594842'],
    ['cyclonedx-simple.json', '944e35d079725c0423c03ac67d75571e310981aba9f1f148a9f055a8bf9ba26b', '214dd0c33ae51ef2', '1795babcc9c27fbc'],
    ['merge/app.input.cdx.json', '21b2aa1128bb0eb454d0c15c12ed08016ae9b5dc8e24a8fbb4c5329dd81df936', 'dd8cd8f1eb1f4bd0', '4fcff3e690c2f787'],
    ['merge/engine-check-a.cdx.json', 'c4c6b1cafbaadc20cc89f483943e91156aed7b9be8e7eaf8873f23f4598c9bd1', '70be347379b747f4', '66ba8357dfe8458c'],
    ['merge/engine-check-b.cdx.json', '0c80979701993c0d0ed78145593f610287f2bdd2bccb931e982e143ac671eb8f', '4e040e8b57f46c2f', 'ee38bc4e1306c6bf'],
    ['merge/glucoview-api.input.cdx.json', '89ab63c1cd82b8b242bd8a9fa62f1ccfee728b66089ade4d17a2bd2bf553afc2', '295429ade8068880', '0ea2f34d3806c00c'],
    ['merge/glucoview-web.input.cdx.json', '29d4d93f521f9a4e43e086d2dc85ac152d06bf9fa5efae050db6bb66d5eb33b5', 'd923438f0ce37b67', 'd6957677508f5445'],
    ['merge/nginx-services.input.cdx.json', 'af1bf9d21bf132bf84844a48eb809b682da9b6567a77cf327daea100abb2b7bc', 'd426b443d9d723c5', '03596b55f6b60cdc'],
    ['merge/nginx-services.merge-boms.cdx.json', 'a8a01317a60052e9f418b011a1aaaa715f642744f31869d58baf966ab2829e07', 'e6d707dee02b1dff', 'c2e6035ff2b031e3'],
    ['merge/nginx-services.tld.merge-boms.cdx.json', 'a9476c106045a7ed4581c2565d0718df6e6c2d8516cc926bde4c9b6bdaa4453d', '2040802baedd7a1e', 'c2e6035ff2b031e3']
];
const short = (text: string) => createHash('sha256').update(text).digest('hex').slice(0, 16);
/** No nesting, an empty `components`, a CPE, and two dependency entries of the root. */
const FLAT_TWO_ROOT_ENTRIES = doc(
    [lib('one', { cpe: 'cpe:2.3:a:v:one:1.0.0:*:*:*:*:*:*:*' }), lib('two', { components: [] })],
    { dependencies: [{ ref: 'pkg:npm/app@1.0.0', dependsOn: ['pkg:npm/one@1.0.0'] }, { ref: 'pkg:npm/app@1.0.0', dependsOn: ['pkg:npm/two@1.0.0'] }] });

describe('a document without nesting', () => {
    it.each(FLAT_FIXTURES)('%s keeps its digest, list and table', (file, digest, list, csv) => {
        const bom = loadFixture(file);
        expect(hasNestedComponents(walkComponents(bom))).toBe(false);
        expect(computeBomDigest(bom)).toBe(digest);
        expect(short(JSON.stringify(parseBom(bom)))).toBe(list);
        expect(short(bomToCsv(bom))).toBe(csv);
    });

    it('keeps its digest when the root has two dependency entries', () => {
        expect(computeBomDigest(FLAT_TWO_ROOT_ENTRIES)).toBe('89fad6c0568890d58a74b8d4ddb291e9e257580713ebe0717b0c15cfbe08ba56');
    });
});

describe('computeBomDigest on nested components', () => {
    const digest = (components: any[], held: any[] = []) => computeBomDigest(held.length ? withRootHolding(components, held) : doc(components));
    const base = [lib('a', { components: [lib('x')] }), lib('b')];

    it('changes with a nested component, its version, its CPE and its place', () => {
        const digests = [
            digest([lib('a'), lib('b')]),
            digest(base),
            digest([lib('a', { components: [lib('x', { version: '2.0.0' })] }), lib('b')]),
            digest([lib('a', { components: [lib('x', { cpe: 'cpe:2.3:a:v:x:1:*:*:*:*:*:*:*' })] }), lib('b')]),
            digest([lib('a'), lib('b', { components: [lib('x')] })]),
            digest([lib('a'), lib('b'), lib('x')]),
            digest([lib('a'), lib('b')], [lib('x')]),
            digest([lib('a', { components: [lib('x')], cpe: 'cpe:2.3:a:v:a:1:*:*:*:*:*:*:*' }), lib('b')])
        ];
        expect(new Set(digests).size).toBe(digests.length);
    });

    it('changes when two holders swap what they hold', () => {
        const held = (one: string, two: string) => digest([lib('a', { components: [lib(one)] }), lib('b', { components: [lib(two)] })]);
        expect(held('x', 'y')).not.toBe(held('y', 'x'));
    });

    it('does not depend on the order of what a component or the root holds', () => {
        expect(digest([lib('a', { components: [lib('x'), lib('y')] })])).toBe(digest([lib('a', { components: [lib('y'), lib('x')] })]));
        expect(digest([lib('a')], [lib('x'), lib('y')])).toBe(digest([lib('a')], [lib('y'), lib('x')]));
    });

    it('leaves the root out: its version changes nothing', () => {
        const one = doc(base, { dependencies: [{ ref: 'pkg:npm/app@1.0.0', dependsOn: ['pkg:npm/a@1.0.0'] }] });
        const two = structuredClone(one);
        two.metadata.component.version = '2.0.0';
        two.metadata.component['bom-ref'] = two.dependencies[0].ref = 'pkg:npm/app@2.0.0';
        expect(computeBomDigest(two)).toBe(computeBomDigest(one));
    });

    it('leaves the root out although it has two dependency entries', () => {
        const at = (version: string) => {
            const bom = doc(base, { dependencies: [
                { ref: `pkg:npm/app@${version}`, dependsOn: ['pkg:npm/a@1.0.0'] },
                { ref: `pkg:npm/app@${version}`, dependsOn: ['pkg:npm/b@1.0.0'] }
            ] });
            bom.metadata.component['bom-ref'] = `pkg:npm/app@${version}`;
            return computeBomDigest(bom);
        };
        expect(at('2.0.0')).toBe(at('1.0.0'));
    });

    it('keeps the version in a dependency entry of a nested component', () => {
        const at = (version: string) => computeBomDigest(doc(
            [lib('a', { components: [{ type: 'library', name: 'x', 'bom-ref': 'pkg:npm/x@1.0.0' }, { type: 'library', name: 'x', 'bom-ref': 'pkg:npm/x@2.0.0' }] })],
            { dependencies: [{ ref: `pkg:npm/x@${version}`, dependsOn: ['pkg:npm/a@1.0.0'] }] }));
        expect(at('1.0.0')).not.toBe(at('2.0.0'));
    });
});

describe('deduplicateBom of an upload', () => {
    it('keeps a second copy that holds a component and drops one that does not', () => {
        const holder = lib('a', { 'bom-ref': 'second', components: [lib('x')] });
        expect(purls(deduplicateBom(doc([lib('a'), holder])))).toStrictEqual(['pkg:npm/a@1.0.0', 'pkg:npm/x@1.0.0']);
        expect(deduplicateBom(doc([holder, lib('a')])).components).toHaveLength(2);
        expect(deduplicateBom(doc([lib('a'), lib('a', { 'bom-ref': 'second', components: [] })])).components).toHaveLength(1);
        const named = { type: 'library', name: 'n', version: '1' };
        expect(deduplicateBom(doc([named, { ...named, components: [lib('x')] }])).components).toHaveLength(2);
    });
});

describe('deduplicateBom of a merge', () => {
    it('tells components without a purl apart by group and CPE, an upload by name and version only', () => {
        const named = { type: 'library', name: 'n', version: '1' };
        const bom = () => doc([named, { ...named, group: 'g' }, { ...named, cpe: 'cpe:one' }, { ...named }]);
        expect(deduplicateBom(bom(), 'MERGE').components).toStrictEqual([named, { ...named, group: 'g' }, { ...named, cpe: 'cpe:one' }]);
        expect(deduplicateBom(bom()).components).toStrictEqual([named]);
    });
});

describe('dropExcludedAndDevComponents on nested components', () => {
    it('counts and unlinks every level below a dropped component', () => {
        const bom = doc(
            [lib('gone', { scope: 'excluded', components: [lib('child', { components: [lib('grandchild')] })] }), lib('stays')],
            { dependencies: [{ ref: 'pkg:npm/stays@1.0.0', dependsOn: ['pkg:npm/grandchild@1.0.0'] }] });
        const out = dropExcludedAndDevComponents(bom, { dropOptional: false });
        expect(out.excludedScopeDropped).toBe(3);
        expect(out.bom.dependencies).toStrictEqual([{ ref: 'pkg:npm/stays@1.0.0', dependsOn: [] }]);
    });
});

describe('the tables', () => {
    const bom = withRootHolding([lib('top', { components: [{ type: 'library', name: '=1+1', version: '1' }] }), lib('last')], [lib('in-root')]);

    it('bomToCsv has a row for each component but the root, with the same guard for a formula', () => {
        expect(bomToCsv(bom).split('\n')).toStrictEqual([
            'name,group,version,purl,author,license',
            'top,,1.0.0,pkg:npm/top@1.0.0,,',
            'last,,1.0.0,pkg:npm/last@1.0.0,,',
            'in-root,,1.0.0,pkg:npm/in-root@1.0.0,,',
            "'=1+1,,1,,,"
        ]);
    });

    it('bomToExcel has the same rows', async () => {
        const workbook = new ExcelJS.Workbook();
        await workbook.xlsx.load(Buffer.from(await bomToExcel(bom), 'base64') as any);
        const names: any[] = [];
        workbook.worksheets[0].eachRow((row) => names.push(row.getCell(1).value));
        expect(names).toStrictEqual(['name', 'top', 'last', 'in-root', '=1+1']);
    });
});
