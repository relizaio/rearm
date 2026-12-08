import { describe, it, expect, beforeAll, afterAll } from 'vitest';
import { ApolloServer } from '@apollo/server';
import { buildASTSchema, GraphQLObjectType } from 'graphql';
import ExcelJS from 'exceljs';
import typeDefs from '../../src/schema.graphql';
import { createGraphqlServer } from '../../src/graphqlServer';
import { TeaRequestContext } from '../../src/services/tea/teaCallerGate';
import { bomToCsv } from '../../src/services/bom/bomExportService';

const DOC = {
    bomFormat: 'CycloneDX',
    components: [
        { name: 'a', group: 'g', version: '1', purl: 'pkg:x/a@1', licenses: [{ license: { id: 'MIT' } }] },
        { name: 'b, "q"', version: '2', publisher: 'P' }
    ]
};
const MSG = 'bom must be a CycloneDX document object';

describe('bomDocumentCsv / bomDocumentExcel (FDAW-281)', () => {
    let server: ApolloServer<TeaRequestContext>;

    async function run(query: string, variables: Record<string, unknown>): Promise<any> {
        const response = await server.executeOperation({ query, variables }, { contextValue: { teaCallerToken: null } as any });
        expect(response.body.kind).toBe('single');
        return (response.body as any).singleResult;
    }

    beforeAll(async () => { server = createGraphqlServer(); await server.start(); });
    afterAll(async () => { await server.stop(); });

    it('bomDocumentCsv answers bomToCsv of the sent document', async () => {
        const r = await run('query($bom: Object!) { bomDocumentCsv(bom: $bom) }', { bom: DOC });
        expect(r.errors).toBeUndefined();
        expect(r.data.bomDocumentCsv).toBe(bomToCsv(DOC));
    });

    it('bomDocumentExcel without notes has no About sheet', async () => {
        const r = await run('query($bom: Object!) { bomDocumentExcel(bom: $bom) }', { bom: DOC });
        expect(r.errors).toBeUndefined();
        const wb = new ExcelJS.Workbook();
        await wb.xlsx.load(Buffer.from(r.data.bomDocumentExcel, 'base64') as any);
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM']);
        expect(wb.getWorksheet('SBOM')!.rowCount).toBe(3);
    });

    it('bomDocumentExcel passes notes to the About sheet', async () => {
        const r = await run('query($bom: Object!, $n: [String!]) { bomDocumentExcel(bom: $bom, notes: $n) }', { bom: DOC, n: ['left out 2'] });
        expect(r.errors).toBeUndefined();
        const wb = new ExcelJS.Workbook();
        await wb.xlsx.load(Buffer.from(r.data.bomDocumentExcel, 'base64') as any);
        expect(wb.worksheets.map(w => w.name)).toEqual(['SBOM', 'About']);
        expect(wb.getWorksheet('About')!.getCell('A1').value).toBe('left out 2');
    });

    it.each([
        ['null', null], ['an array', [DOC]], ['a string', 'x'], ['a number', 3]
    ])('refuses a bom that is %s with the document message', async (_n, bom) => {
        for (const q of ['query($bom: Object!) { bomDocumentCsv(bom: $bom) }', 'query($bom: Object!) { bomDocumentExcel(bom: $bom) }']) {
            const r = await run(q, { bom });
            expect(r.errors).toBeDefined();
            if (bom === null) continue; // Object! is refused by the schema before the resolver
            expect(r.errors[0].message).toContain(MSG);
            expect(r.data == null || Object.values(r.data).every(v => v == null)).toBe(true);
        }
    });

    it('the schema declares both queries with the designed argument types', () => {
        const query = buildASTSchema(typeDefs as any).getQueryType() as GraphQLObjectType;
        const csv = query.getFields().bomDocumentCsv;
        const xl = query.getFields().bomDocumentExcel;
        expect(csv.type.toString()).toBe('String');
        expect(csv.args.map(a => `${a.name}: ${a.type}`)).toEqual(['bom: Object!']);
        expect(xl.type.toString()).toBe('String');
        expect(xl.args.map(a => `${a.name}: ${a.type}`)).toEqual(['bom: Object!', 'notes: [String!]']);
    });
});
