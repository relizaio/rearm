import { describe, it, expect } from 'vitest';
import ExcelJS from 'exceljs';
import { bomToCsv, bomToExcel, tableRowsOf, holderLabelOf, containedInCellOf } from '../../src/services/bom/bomExportService';

// FDAW-416 architecture-2 3.3 and 4.2 (T-12 to T-15, T-24 to T-27): CSV and Excel list every component at every depth,
// in pre-order, with a 7th column 'contained in'.

async function load(base64: string): Promise<ExcelJS.Workbook> {
    const wb = new ExcelJS.Workbook();
    await wb.xlsx.load(Buffer.from(base64, 'base64') as any);
    return wb;
}

function sheetRows(sheet: ExcelJS.Worksheet): string[][] {
    const rows: string[][] = [];
    for (let r = 1; r <= sheet.rowCount; r++) {
        const v = sheet.getRow(r).values as any[];
        rows.push([1, 2, 3, 4, 5, 6, 7].map(i => (v[i] === undefined || v[i] === null ? '' : String(v[i]))));
    }
    return rows;
}

/** The reading rule of 3.3 (after CSV unquoting): a backslash yields the next character; '; ' separates labels. */
function readContainedIn(cell: string): string[] {
    if (cell === '') return [];
    const out: string[] = [];
    let label = '';
    for (let i = 0; i < cell.length; i++) {
        const ch = cell[i];
        if (ch === '\\') {
            label += cell[i + 1];
            i++;
        } else if (ch === ';') {
            out.push(label);
            label = '';
            if (cell[i + 1] === ' ') i++;
        } else {
            label += ch;
        }
    }
    out.push(label);
    return out;
}

const names = (rows: any[]) => rows.map(r => r.component.name);
const holderNames = (rows: any[]) => rows.map(r => r.holders.map((h: any) => h.name));

describe('tableRowsOf (T-12)', () => {
    it('lists D, n1, m, x in pre-order with their holders; skips a null entry; never reads the root parts', () => {
        const bom = {
            metadata: { component: { name: 'root', components: [{ name: 'part', 'bom-ref': 'part' }] } },
            components: [
                { name: 'D', 'bom-ref': 'D', components: [{ name: 'n1', 'bom-ref': 'n1', components: [{ name: 'm', 'bom-ref': 'm' }] }] },
                null,
                'text',
                { name: 'x', 'bom-ref': 'x', components: { not: 'an array' } }
            ]
        };
        const rows = tableRowsOf(bom);
        expect(names(rows)).toEqual(['D', 'n1', 'm', 'x']);
        expect(holderNames(rows)).toEqual([[], ['D'], ['n1'], []]);
    });

    it('answers no rows for a document without a components array', () => {
        expect(tableRowsOf({})).toEqual([]);
        expect(tableRowsOf(null)).toEqual([]);
        expect(tableRowsOf({ components: {} })).toEqual([]);
    });
});

describe('the renderers at depth (T-13, T-14, T-15)', () => {
    const NESTED = {
        components: [
            { name: 'D', purl: 'pkg:npm/d@1', 'bom-ref': 'D', components: [{ name: '=cmd', version: '1', 'bom-ref': 'n1' }] },
            { name: 'R', purl: 'pkg:npm/r@1' }
        ]
    };

    it('T-13: a nested row is present and its name cell gets the FDAW-383 apostrophe', () => {
        const lines = bomToCsv(NESTED).split('\n');
        expect(lines[0]).toBe('name,group,version,purl,author,license,contained in');
        expect(lines).toEqual([
            'name,group,version,purl,author,license,contained in',
            'D,,,pkg:npm/d@1,,,',
            "'=cmd,,1,,,,pkg:npm/d@1",
            'R,,,pkg:npm/r@1,,,'
        ]);
    });

    it('T-14: Excel has seven columns ending contained in, one row per component in pre-order, the About sheet as today', async () => {
        const wb = await load(await bomToExcel(NESTED, ['a note']));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM', 'About']);
        const rows = sheetRows(wb.getWorksheet('SBOM')!);
        expect(rows[0]).toEqual(['name', 'group', 'version', 'purl', 'author', 'license', 'contained in']);
        expect(rows.slice(1).map(r => [r[0], r[6]])).toEqual([['D', ''], ['=cmd', 'pkg:npm/d@1'], ['R', '']]);
        const cell = wb.getWorksheet('SBOM')!.getCell('G3');
        expect(cell.type).toBe(ExcelJS.ValueType.String);
        expect(wb.getWorksheet('About')!.getCell('A1').value).toBe('a note');
    });

    it('T-15: 10000 levels of nesting give one row per level in both renderers', async () => {
        const depth = 10000;
        const top: any = { name: 'c0', 'bom-ref': 'c0' };
        let holder = top;
        for (let i = 1; i < depth; i++) {
            const child = { name: 'c' + i, 'bom-ref': 'c' + i };
            holder.components = [child];
            holder = child;
        }
        const bom = { components: [top] };
        const lines = bomToCsv(bom).split('\n');
        expect(lines.length).toBe(depth + 1);
        expect(lines[depth]).toBe('c' + (depth - 1) + ',,,,,,c' + (depth - 2));
        const wb = await load(await bomToExcel(bom));
        expect(wb.getWorksheet('SBOM')!.rowCount).toBe(depth + 1);
    });
});

describe('the contained in label (T-24)', () => {
    const cases: [any, string][] = [
        [{ purl: 'pkg:npm/a@1', name: 'a', version: '1' }, 'pkg:npm/a@1'],
        [{ name: 'a', version: '1' }, 'a@1'],
        [{ name: 'a' }, 'a'],
        [{ 'bom-ref': 'r1' }, 'r1'],
        [{}, '(unnamed)'],
        [{ purl: '', name: 'b' }, 'b'],
        [{ name: '', 'bom-ref': 'r1' }, 'r1'],
        [{ name: '' }, '(unnamed)'],
        [{ name: 5, 'bom-ref': 'r2' }, 'r2'],
        [{ name: 'a', version: '' }, 'a'],
        [{ 'bom-ref': '' }, '(unnamed)']
    ];

    it.each(cases)('holder %j is labelled %s', (holder, label) => {
        expect(holderLabelOf(holder)).toBe(label);
    });

    it('a nested row under any of these holders has a non-empty cell', () => {
        for (const [holder] of cases) {
            const bom = { components: [{ ...holder, components: [{ name: 'child' }] }] };
            const lines = bomToCsv(bom).split('\n');
            expect(lines[2].split(',').pop()).not.toBe('');
        }
    });
});

describe('several holders (T-25)', () => {
    it('one row for a repeated nested bom-ref, its holders in pre-order without repeats; a copy of a top-level bom-ref is not listed again', () => {
        const bom = {
            components: [
                { name: 't', 'bom-ref': 't' },
                { name: 'P1', purl: 'pkg:npm/p1@1', 'bom-ref': 'P1', components: [
                    { name: 'n', 'bom-ref': 'n', components: [{ name: 'k1', 'bom-ref': 'k1' }] },
                    { name: 't-copy', 'bom-ref': 't', components: [{ name: 'k2', 'bom-ref': 'k2' }] }] },
                { name: 'P2', purl: 'pkg:npm/p2@1', 'bom-ref': 'P2', components: [
                    { name: 'n-copy', 'bom-ref': 'n', components: [{ name: 'k3', 'bom-ref': 'k3' }] }] },
                { name: 'P1-again', purl: 'pkg:npm/p1@1', 'bom-ref': 'P1b', components: [{ name: 'n-third', 'bom-ref': 'n' }] }
            ]
        };
        const rows = tableRowsOf(bom);
        expect(names(rows)).toEqual(['t', 'P1', 'n', 'k1', 'k2', 'P2', 'k3', 'P1-again']);
        const n = rows.find(r => r.component.name === 'n')!;
        expect(containedInCellOf(n.holders)).toBe('pkg:npm/p1@1; pkg:npm/p2@1');
        expect(rows.find(r => r.component.name === 't')!.holders).toEqual([]);
        expect(containedInCellOf(rows.find(r => r.component.name === 'k2')!.holders)).toBe('t-copy');
        expect(containedInCellOf(rows.find(r => r.component.name === 'k3')!.holders)).toBe('n-copy');
    });
});

describe('escaping (T-26)', () => {
    const cell = (...holders: any[]) => containedInCellOf(holders);
    const csvCell = (holderName: string) => {
        const lines = bomToCsv({ components: [{ name: holderName, components: [{ name: 'c' }] }] }).split('\n');
        return lines[2].slice('c,,,,,,'.length);
    };

    it('escapes ; and the backslash, and leaves everything else', () => {
        expect(cell({ name: 'x;y', version: '1' })).toBe('x\\;y@1');
        expect(cell({ name: 'c:\\tmp' })).toBe('c:\\\\tmp');
        expect(cell({ name: 'x\\' })).toBe('x\\\\');
        expect(cell({ name: 'a\\;b' })).toBe('a\\\\\\;b');
        expect(cell({ name: '日本 é' })).toBe('日本 é');
        expect(cell({ name: 'x;y', version: '1' }, { name: 'z' })).toBe('x\\;y@1; z');
    });

    it('the CSV rules apply to the whole cell after the join', () => {
        expect(csvCell('=evil')).toBe("'=evil");
        expect(csvCell('p, "q"')).toBe('"p, ""q"""');
    });

    it('the reading rule returns the original labels', () => {
        const lists = [['x;y@1'], ['c:\\tmp'], ['x\\'], ['a\\;b'], ['=evil'], ['p, "q"'], ['日本 é'], ['x;y@1', 'z']];
        for (const labels of lists) {
            expect(readContainedIn(cell(...labels.map(name => ({ name }))))).toEqual(labels);
        }
    });

    it('round-trips 1000 random label lists', () => {
        let seed = 416;
        const next = () => {
            seed = (seed + 0x6d2b79f5) | 0;
            let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
            t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
            return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
        };
        const alphabet = 'abcdefghijklmnopqrstuvwxyz;\\ ,"=é';
        for (let n = 0; n < 1000; n++) {
            const count = 1 + Math.floor(next() * 4);
            const labels: string[] = [];
            for (let i = 0; i < count; i++) {
                const len = 1 + Math.floor(next() * 8);
                let s = '';
                for (let j = 0; j < len; j++) s += alphabet[Math.floor(next() * alphabet.length)];
                if (!labels.includes(s)) labels.push(s);
            }
            expect(readContainedIn(cell(...labels.map(name => ({ name }))))).toEqual(labels);
        }
    });
});

describe('HIERARCHICAL shape (T-27)', () => {
    it('roots are top-level rows; each SBOM component names its root', () => {
        const bom = {
            components: [
                { name: 'R1', 'bom-ref': 'R1', components: [{ name: 'a', 'bom-ref': 'a' }] },
                { name: 'R2', 'bom-ref': 'R2', components: [{ name: 'b', 'bom-ref': 'b', components: [{ name: 'c', 'bom-ref': 'c' }] }] }
            ]
        };
        const rows = tableRowsOf(bom);
        expect(names(rows)).toEqual(['R1', 'a', 'R2', 'b', 'c']);
        expect(rows.map(r => containedInCellOf(r.holders))).toEqual(['', 'R1', '', 'R2', 'b']);
    });
});
