import { describe, it, expect } from 'vitest';
import ExcelJS from 'exceljs';
import { placeholderBomObjects } from '../../src/services/bom/bomProcessingService';
import { bomToCsv, bomToExcel, holderLabelOf } from '../../src/services/bom/bomExportService';
import { scrubLogValue, scrubHooks } from '../../src/logger';
import { MissingSbomReason } from '../../src/types';

// FDAW-472 4.2 tests 10 and 17 (REQ-472-4, REQ-472-9; TM T-3, T-11): the placeholder purl of a release without an SBOM,
// the purl column and the 'contained in' labels of the CSV and Excel exports, and the arguments of a log call leave
// through the S10 rule; a value with nothing to remove is the same value.

const M = 's3cretT';
const PURL = 'pkg:npm/x@1?repository_url=https://u:' + M + '@registry.example/npm';
const STRIPPED = 'pkg:npm/x@1?repository_url=https://registry.example/npm';

describe('FDAW-472 placeholder purl', () => {
    it('writes the purl of a release without an SBOM without its login', () => {
        const [input] = placeholderBomObjects([{
            releaseUuid: '0b0f4a52-6c55-4d1f-9a8e-000000000497', name: 'x', version: '1', type: 'library',
            supplierName: 'Example Org', group: 'Example Org', purl: PURL, reason: MissingSbomReason.NO_SBOM_ARTIFACT
        }]);
        expect(input.metadata.component.purl).toBe(STRIPPED);
    });
});

describe('FDAW-472 CSV and Excel purl', () => {
    const bom = {
        metadata: { component: { name: 'root', version: '1' } },
        components: [{ type: 'library', name: 'x', version: '1', purl: PURL,
            components: [{ type: 'library', name: 'y', version: '2', purl: 'pkg:npm/y@2' }] }]
    };

    it('writes the purl column and the holder label without the login', async () => {
        const csv = bomToCsv(bom);
        expect(csv).not.toContain(M);
        expect(csv).toContain(STRIPPED);
        const wb = new ExcelJS.Workbook();
        await wb.xlsx.load(Buffer.from(await bomToExcel(bom), 'base64') as any);
        const cells: string[] = [];
        wb.worksheets[0].eachRow(row => (row.values as any[]).forEach(v => cells.push(String(v ?? ''))));
        expect(cells.join('|')).not.toContain(M);
        expect(cells).toContain(STRIPPED);
        expect(holderLabelOf({ purl: PURL })).toBe(STRIPPED);
        expect(holderLabelOf({ purl: 'pkg:npm/y@2' })).toBe('pkg:npm/y@2');
    });
});

describe('FDAW-472 log scrub', () => {
    it('strips a string, a purl token and the string fields of a plain object; keeps everything else', () => {
        expect(scrubLogValue('fetching https://u:' + M + '@mirror.example/x now')).toBe('fetching https://mirror.example/x now');
        expect(scrubLogValue('purl ' + PURL + ', next')).toBe('purl ' + STRIPPED + ', next');
        const clean = 'nothing https://mirror.example/x';
        expect(scrubLogValue(clean)).toBe(clean);
        const obj = { purl: PURL, n: 1 };
        const out = scrubLogValue(obj) as any;
        expect(out).toStrictEqual({ purl: STRIPPED, n: 1 });
        expect(obj.purl).toBe(PURL);
        const plain = { a: 'b' };
        expect(scrubLogValue(plain)).toBe(plain);
        expect(scrubLogValue('git+ssh://git@github.com/acme/lib.git')).toBe('git+ssh://git@github.com/acme/lib.git');
        expect(scrubLogValue(42)).toBe(42);
    });

    it('passes every argument of a log call through the scrub', () => {
        const seen: unknown[][] = [];
        const method = function (this: any, ...args: unknown[]) { seen.push(args); } as any;
        scrubHooks.logMethod.call({} as any, ['msg %s', 'https://u:' + M + '@h.example/x'] as any, method);
        expect(seen).toStrictEqual([['msg %s', 'https://h.example/x']]);
    });
});
