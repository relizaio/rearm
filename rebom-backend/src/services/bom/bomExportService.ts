import ExcelJS from 'exceljs';
import { walkComponents } from './bomComponentExtractor';

/** The components a table has a row for: every one but the root, the top level first, then what is nested. */
function tableComponents(bom: any): any[] {
  return walkComponents(bom).filter((entry) => !entry.isRoot).map((entry) => entry.component);
}

/** The license cell: each entry's license.id, else license.name, else its expression, else a bare string; joined '; '. */
export function licenseCellOf(licenses: any): string {
  if (!Array.isArray(licenses)) return '';
  return licenses
    .map((license: any) => {
      if (license && license.license && license.license.id) return license.license.id;
      if (license && license.license && license.license.name) return license.license.name;
      if (license && typeof license.expression === 'string') return license.expression;
      if (typeof license === 'string') return license;
      return '';
    })
    .filter(Boolean)
    .join('; ');
}

export async function bomToExcel(bom: any, notes: string[] = []): Promise<string> {
  const fields = [
    'name',
    'group',
    'version',
    'purl',
    'author',
    'license'
  ];

  const workbook = new ExcelJS.Workbook();
  const worksheet = workbook.addWorksheet('SBOM');

  worksheet.addRow(fields);

  const boms = Array.isArray(bom) ? bom : [bom];
  if (boms.length !== 0) {

    boms.forEach(b => {
      if (b) {
        tableComponents(b).forEach((component: any) => {
          const row = fields.map(field => {
            if (field === 'license') {
              return licenseCellOf(component.licenses);
            }
            if (field === 'author') {
              const author = component.publisher || component.author || '';
              return author;
            }
            return component[field] || '';
          });
          worksheet.addRow(row);
        });
      }
    });
  }

  if (notes.length > 0) {
    const about = workbook.addWorksheet('About');
    notes.forEach(note => about.addRow([note]));
  }

  const xlsxBuffer = await workbook.xlsx.writeBuffer()
  const xlsxContent = Buffer.from(xlsxBuffer).toString('base64')
  return xlsxContent
}

// CWE-1236: a cell starting with one of these is written with a leading apostrophe (FDAW-383).
const FORMULA_LEADERS = ['=', '+', '-', '@', '\t', '\r'];

export function bomToCsv(bom: any): string {

  const fields = [
    'name',
    'group',
    'version',
    'purl',
    'author',
    'license'
  ];

  const header = fields.join(',');
  let rows: string[] = [];

  const boms = Array.isArray(bom) ? bom : [bom];
  if (boms.length === 0) return '';

  boms.forEach(b => {
    if (b) {
      tableComponents(b).forEach((component: any) => {
        const row = fields.map(field => {
          if (field === 'license') {
            return licenseCellOf(component.licenses);
          }
          if (field === 'author') {
            const author = component.publisher || component.author || '';
            return author;
          }
          return component[field] || '';
        });
        
        const csvRow = row.map(value => {
          const raw = String(value);
          const cell = raw.length > 0 && FORMULA_LEADERS.includes(raw[0]) ? `'${raw}` : raw;
          if (/[",\n\r]/.test(cell)) {
            return `"${cell.replace(/"/g, '""')}"`;
          }
          return cell;
        }).join(',');
        
        rows.push(csvRow);
      });
    }
  });

  return [header, ...rows].join('\n');
}
