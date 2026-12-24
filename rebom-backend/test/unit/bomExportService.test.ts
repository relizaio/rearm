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
// [name, group, version, purl, publisher || author, license ids/names joined '; ', contained in] (FDAW-416: the
// fixture nests nothing, so the 7th cell is empty on every row).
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
            .join('; '),
        ''
    ]);
}

function sbomRows(sheet: ExcelJS.Worksheet): string[][] {
    const rows: string[][] = [];
    for (let r = 2; r <= sheet.rowCount; r++) {
        const v = sheet.getRow(r).values as any[];
        rows.push([1, 2, 3, 4, 5, 6, 7].map(i => (v[i] === undefined || v[i] === null ? '' : String(v[i]))));
    }
    return rows;
}

describe('bomToExcel About sheet (FDAW-281)', () => {
    it('without notes has exactly one worksheet SBOM with the header and one row per component', async () => {
        const wb = await load(await bomToExcel(FIXTURE));
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM']);
        const sheet = wb.getWorksheet('SBOM')!;
        expect(sheet.getRow(1).values).toEqual([undefined, 'name', 'group', 'version', 'purl', 'author', 'license', 'contained in']);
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
        expect(lines.map(l => l.split(',')[5])).toEqual(cells);
    });

    it('bomToExcel SBOM sheet column 6 prints the same four cells', async () => {
        const wb = await load(await bomToExcel(doc));
        expect(sbomRows(wb.getWorksheet('SBOM')!).map(r => r[5])).toEqual(cells);
    });

    it('bomToCsv quotes an expression holding a comma', () => {
        const csv = bomToCsv({ components: [{ name: 'e', licenses: [{ expression: 'A, B' }] }] });
        expect(csv.split('\n')[1].endsWith(',"A, B",')).toBe(true);
    });
});

describe('bomToCsv of a table projection (FDAW-281)', () => {
    it('equals bomToCsv of the full document it was projected from', () => {
        const members = ['name', 'group', 'version', 'purl', 'author', 'publisher', 'licenses', 'bom-ref'];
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

describe('bomToCsv formula prefix (FDAW-383)', () => {
    const HEADER = 'name,group,version,purl,author,license,contained in';
    const csv = (c: any) => bomToCsv({ components: [c] });
    const line = (v: string, field = 'name') => csv({ [field]: v }).split('\n')[1];

    it('1: each leader gets one apostrophe in the name column', () => {
        expect(line('=1+1')).toBe("'=1+1,,,,,,");
        expect(line('+1')).toBe("'+1,,,,,,");
        expect(line('-1')).toBe("'-1,,,,,,");
        expect(line('@SUM(A1)')).toBe("'@SUM(A1),,,,,,");
        expect(line('\t=1')).toBe("'\t=1,,,,,,");
    });

    it('2: a CR leader is prefixed and quoted', () => {
        expect(csv({ name: '\r=1' })).toBe(HEADER + '\n' + '"\'\r=1",,,,,,');
    });

    it('3: prefix then quote', () => {
        expect(line('=a,b')).toBe('"\'=a,b",,,,,,');
        expect(line('=HYPERLINK("u")')).toBe('"\'=HYPERLINK(""u"")",,,,,,');
    });

    it('4: a CR inside, not leading, forces quoting', () => {
        expect(csv({ name: 'x\r=1+1' })).toBe(HEADER + '\n"x\r=1+1",,,,,,');
        expect(csv({ name: 'x\r=HYPERLINK("u")' })).toBe(HEADER + '\n"x\r=HYPERLINK(""u"")",,,,,,');
    });

    it('5: a negative number in the version column is prefixed', () => {
        expect(csv({ name: 'a', version: '-1' }).split('\n')[1]).toBe("a,,'-1,,,,");
    });

    it('6: a scoped group is prefixed', () => {
        expect(csv({ name: 'core', group: '@angular' }).split('\n')[1]).toBe("core,'@angular,,,,,");
    });

    it('7: author, licence and purl cells are prefixed', () => {
        expect(csv({ purl: '=cmd' }).split('\n')[1]).toBe(",,,'=cmd,,,");
        expect(csv({ publisher: '=cmd' }).split('\n')[1]).toBe(",,,,'=cmd,,");
        expect(csv({ licenses: [{ license: { name: '-MIT' } }] }).split('\n')[1]).toBe(",,,,,'-MIT,");
    });

    it('8: values without a leader or CR are unchanged', () => {
        expect(line('pkg:npm/a@1', 'purl')).toBe(',,,pkg:npm/a@1,,,');
        expect(line('1.2.3', 'version')).toBe(',,1.2.3,,,,');
        expect(line('a=b')).toBe('a=b,,,,,,');
        expect(csv({ name: '' }).split('\n')[1]).toBe(',,,,,,');
        expect(line('a, b')).toBe('"a, b",,,,,,');
        expect(csv({ name: 'a\nb' })).toBe(HEADER + '\n"a\nb",,,,,,');
        expect(csv({ name: 'a' }).split('\n')[0]).toBe(HEADER);
    });

    it('9: Excel export is unchanged', async () => {
        const wb = await load(await bomToExcel({ components: [{ name: '=1+1', version: '-1' }] }));
        const sheet = wb.worksheets.find(ws => ws.getCell('A2').value === '=1+1') || wb.worksheets[0];
        const a2 = sheet.getCell('A2');
        expect(a2.type).toBe(ExcelJS.ValueType.String);
        expect(a2.value).toBe('=1+1');
        expect(sheet.getCell('C2').value).toBe('-1');
    });
});
