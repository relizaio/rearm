import ExcelJS from 'exceljs';
import { stripPurlQualifierCredentials } from './urlCredentials';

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

/** One table row: a component and the components that hold it (empty at the top level), in walk order (FDAW-416). */
export interface TableRow {
  component: any;
  holders: any[];
}

function isObject(v: any): boolean {
  return v !== null && typeof v === 'object' && !Array.isArray(v);
}

function nonEmptyString(v: any): v is string {
  return typeof v === 'string' && v.length > 0;
}

/**
 * Every component of bom.components at every depth, in pre-order (each component, then the components it holds, depth
 * first, in document order), with its holders (FDAW-416 3.3). A top-level object is always a row, with no holders. A
 * nested object whose non-empty bom-ref a top-level object or an earlier nested row carries is not a new row: its
 * holder is added to that earlier nested row (a top-level row stays without holders). Every other nested object is a
 * row whose holders start with its own holder. The children of every object are walked; non-objects are skipped, and
 * a components member that is not an array is ignored. metadata.component is never read. An explicit stack, no
 * recursion: the tree comes from uploads.
 */
export function tableRowsOf(bom: any): TableRow[] {
  const rows: TableRow[] = [];
  if (!bom || !Array.isArray(bom.components)) return rows;
  const topRefs = new Set<string>();
  for (const c of bom.components) {
    if (isObject(c) && nonEmptyString(c['bom-ref'])) topRefs.add(c['bom-ref']);
  }
  const nestedRows = new Map<string, TableRow>();
  const labelsOf = new Map<TableRow, Set<string>>();
  const addHolder = (row: TableRow, holder: any) => {
    const label = holderLabelOf(holder);
    let labels = labelsOf.get(row);
    if (!labels) {
      labels = new Set<string>();
      labelsOf.set(row, labels);
    }
    if (labels.has(label)) return;
    labels.add(label);
    row.holders.push(holder);
  };
  type Frame = { node: any; holder: any; top: boolean };
  const stack: Frame[] = [];
  for (let i = bom.components.length - 1; i >= 0; i--) {
    stack.push({ node: bom.components[i], holder: null, top: true });
  }
  while (stack.length > 0) {
    const frame = stack.pop() as Frame;
    const node = frame.node;
    if (!isObject(node)) continue;
    if (frame.top) {
      rows.push({ component: node, holders: [] });
    } else {
      const ref = nonEmptyString(node['bom-ref']) ? node['bom-ref'] : null;
      if (ref !== null && topRefs.has(ref)) {
        // listed once, at the top level, with no holders
      } else if (ref !== null && nestedRows.has(ref)) {
        addHolder(nestedRows.get(ref) as TableRow, frame.holder);
      } else {
        const row: TableRow = { component: node, holders: [] };
        addHolder(row, frame.holder);
        rows.push(row);
        if (ref !== null) nestedRows.set(ref, row);
      }
    }
    const children = node.components;
    if (Array.isArray(children)) {
      for (let i = children.length - 1; i >= 0; i--) {
        stack.push({ node: children[i], holder: node, top: false });
      }
    }
  }
  return rows;
}

/**
 * The label of one holder (FDAW-416 3.3, F-5): its purl, else its name (with '@' and its version when that is a
 * non-empty string), else its bom-ref, else '(unnamed)'; each only when a non-empty string, so a label is never empty.
 */
export function holderLabelOf(holder: any): string {
  if (!isObject(holder)) return '(unnamed)';
  // FDAW-472 3.3.2: a purl label through S10
  if (nonEmptyString(holder.purl)) return stripPurlQualifierCredentials(holder.purl);
  if (nonEmptyString(holder.name)) {
    return nonEmptyString(holder.version) ? holder.name + '@' + holder.version : holder.name;
  }
  if (nonEmptyString(holder['bom-ref'])) return holder['bom-ref'];
  return '(unnamed)';
}

/**
 * The 'contained in' cell (FDAW-416 3.3): each holder's label with every backslash doubled and then every ';'
 * preceded by a backslash, joined with '; '; empty for no holder. A reader undoes it left to right: a backslash yields the next character, an
 * unescaped ';' ends a label and the one space after it is skipped.
 */
export function containedInCellOf(holders: any[]): string {
  return holders
    .map(h => holderLabelOf(h).replace(/\\/g, '\\\\').replace(/;/g, '\\;'))
    .join('; ');
}

function cellsOf(row: TableRow, fields: string[]): string[] {
  const component = row.component;
  return fields.map(field => {
    if (field === 'license') {
      return licenseCellOf(component.licenses);
    }
    if (field === 'author') {
      return component.publisher || component.author || '';
    }
    if (field === 'contained in') {
      return containedInCellOf(row.holders);
    }
    if (field === 'purl') {
      // FDAW-472 3.3.2: the purl column through S10
      return nonEmptyString(component.purl) ? stripPurlQualifierCredentials(component.purl) : (component.purl || '');
    }
    return component[field] || '';
  });
}

const TABLE_FIELDS = [
  'name',
  'group',
  'version',
  'purl',
  'author',
  'license',
  'contained in'
];

export async function bomToExcel(bom: any, notes: string[] = []): Promise<string> {
  const fields = TABLE_FIELDS;

  const workbook = new ExcelJS.Workbook();
  const worksheet = workbook.addWorksheet('SBOM');

  worksheet.addRow(fields);

  const boms = Array.isArray(bom) ? bom : [bom];
  if (boms.length !== 0) {

    boms.forEach(b => {
      tableRowsOf(b).forEach(row => {
        worksheet.addRow(cellsOf(row, fields));
      });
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

  const fields = TABLE_FIELDS;

  const header = fields.join(',');
  let rows: string[] = [];

  const boms = Array.isArray(bom) ? bom : [bom];
  if (boms.length === 0) return '';

  boms.forEach(b => {
    tableRowsOf(b).forEach(tableRow => {
        const row = cellsOf(tableRow, fields);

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
  });

  return [header, ...rows].join('\n');
}
