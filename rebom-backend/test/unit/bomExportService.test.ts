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

describe('bomToExcel About sheet (FDAW-281)', () => {
    it('without notes has exactly one worksheet SBOM with the header and one row per component', async () => {
        const wb = await load(await bomToExcel(FIXTURE));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM']);
        const sheet = wb.getWorksheet('SBOM')!;
        expect(sheet.getRow(1).values).toEqual([undefined, 'name', 'group', 'version', 'purl', 'author', 'license']);
        expect(sheet.rowCount).toBe(FIXTURE.components.length + 1);
    });

    it('with notes adds About after SBOM, one note per row in column A', async () => {
        const wb = await load(await bomToExcel(FIXTURE, ['a', 'b']));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM', 'About']);
        const about = wb.getWorksheet('About')!;
        expect(about.getCell('A1').value).toBe('a');
        expect(about.getCell('A2').value).toBe('b');
        expect(about.rowCount).toBe(2);
    });

    it('with a single note About A1 is that note', async () => {
        const wb = await load(await bomToExcel(FIXTURE, ['a']));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM', 'About']);
        expect(wb.getWorksheet('About')!.getCell('A1').value).toBe('a');
    });

    it('with an empty notes list has no About sheet', async () => {
        const wb = await load(await bomToExcel(FIXTURE, []));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM']);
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
