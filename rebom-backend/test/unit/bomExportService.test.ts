import { describe, it, expect } from 'vitest';
import ExcelJS from 'exceljs';
import { readFileSync } from 'fs';
import { join } from 'path';
import { bomToExcel, bomToCsv } from '../../src/services/bom/bomExportService';

const FIXTURE = JSON.parse(readFileSync(join(__dirname, '../fixtures/cyclonedx-merged-tld.json'), 'utf8'));

async function load(base64: string): Promise<ExcelJS.Workbook> {
    const wb = new ExcelJS.Workbook();
    await wb.xlsx.load(Buffer.from(base64, 'base64') as any);
    return wb;
}

// Today's SBOM rows, built from the fixture independently of bomExportService:
// [name, group, version, purl, publisher || author, license ids/names joined '; '].
function expectedSbomRows(): string[][] {
    return FIXTURE.components.map((c: any) => [
        c.name || '',
        c.group || '',
        c.version || '',
        c.purl || '',
        c.publisher || c.author || '',
        (Array.isArray(c.licenses) ? c.licenses : [])
            .map((l: any) => (l.license && (l.license.id || l.license.name)) || (typeof l === 'string' ? l : ''))
            .filter(Boolean)
            .join('; ')
    ]);
}

function sbomRows(sheet: ExcelJS.Worksheet): string[][] {
    const rows: string[][] = [];
    for (let r = 2; r <= sheet.rowCount; r++) {
        const v = sheet.getRow(r).values as any[];
        rows.push([1, 2, 3, 4, 5, 6].map(i => (v[i] === undefined || v[i] === null ? '' : String(v[i]))));
    }
    return rows;
}

describe('bomToExcel About sheet (FDAW-281)', () => {
    it('without notes has exactly one worksheet SBOM with the header and one row per component', async () => {
        const wb = await load(await bomToExcel(FIXTURE));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM']);
        const sheet = wb.getWorksheet('SBOM')!;
        expect(sheet.getRow(1).values).toEqual([undefined, 'name', 'group', 'version', 'purl', 'author', 'license']);
        expect(sheet.rowCount).toBe(FIXTURE.components.length + 1);
        expect(sbomRows(sheet)).toEqual(expectedSbomRows());
    });

    it('fixture exercises versions, purls and licenses so the row values are not vacuous', () => {
        const rows = expectedSbomRows();
        expect(rows.some(r => r[2] !== '')).toBe(true);
        expect(rows.some(r => r[3] !== '')).toBe(true);
        expect(rows.some(r => r[5] !== '')).toBe(true);
    });

    it('with notes adds About after SBOM, one note per row in column A', async () => {
        const wb = await load(await bomToExcel(FIXTURE, ['a', 'b']));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM', 'About']);
        const about = wb.getWorksheet('About')!;
        expect(about.getCell('A1').value).toBe('a');
        expect(about.getCell('A2').value).toBe('b');
        expect(about.rowCount).toBe(2);
        expect(sbomRows(wb.getWorksheet('SBOM')!)).toEqual(expectedSbomRows());
    });

    it('with a single note About A1 is that note', async () => {
        const wb = await load(await bomToExcel(FIXTURE, ['a']));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM', 'About']);
        expect(wb.getWorksheet('About')!.getCell('A1').value).toBe('a');
        expect(sbomRows(wb.getWorksheet('SBOM')!)).toEqual(expectedSbomRows());
    });

    it('with an empty notes list has no About sheet', async () => {
        const wb = await load(await bomToExcel(FIXTURE, []));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM']);
    });
});

describe('license cell (FDAW-315)', () => {
    const doc = {
        components: [
            { name: 'a', licenses: [{ expression: 'MIT OR CC0-1.0' }] },
            { name: 'b', licenses: [{ license: { id: 'MIT' } }] },
            { name: 'c', licenses: [{ license: { name: 'Custom' } }, { expression: 'Apache-2.0 WITH LLVM-exception' }] },
            { name: 'd' }
        ]
    };
    const cells = ['MIT OR CC0-1.0', 'MIT', 'Custom; Apache-2.0 WITH LLVM-exception', ''];

    it('bomToCsv prints an expression entry beside license.id and license.name', () => {
        const lines = bomToCsv(doc).split('\n').slice(1);
        expect(lines.map(l => l.split(',').pop())).toEqual(cells);
    });

    it('bomToExcel SBOM sheet column 6 prints the same four cells', async () => {
        const wb = await load(await bomToExcel(doc));
        expect(sbomRows(wb.getWorksheet('SBOM')!).map(r => r[5])).toEqual(cells);
    });

    it('bomToCsv quotes an expression holding a comma', () => {
        const csv = bomToCsv({ components: [{ name: 'e', licenses: [{ expression: 'A, B' }] }] });
        expect(csv.split('\n')[1].endsWith(',"A, B"')).toBe(true);
    });
});

describe('bomToCsv of a table projection (FDAW-281)', () => {
    it('equals bomToCsv of the full document it was projected from', () => {
        const members = ['name', 'group', 'version', 'purl', 'author', 'publisher', 'licenses'];
        const projection = {
            components: FIXTURE.components.map((c: any) => {
                const out: any = {};
                for (const m of members) if (m in c) out[m] = c[m];
                return out;
            })
        };
        expect(bomToCsv(projection)).toBe(bomToCsv(FIXTURE));
    });
});
