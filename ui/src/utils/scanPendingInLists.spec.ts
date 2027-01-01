import { describe, expect, it, vi } from 'vitest'
import { buildASTSchema, parse, print, printSchema, validate, visit, type DocumentNode, type GraphQLSchema } from 'graphql'
import { ceSchema, proSchema } from './schemaDriftSupport'

// Every document whose rows show the scan state of a release asks why a scan is incomplete, so a list gives a release the
// same name as its page. An older server is served the same document without the reason.
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const { default: queries } = await import('./graphqlQueries')
const { releaseScanStateDocumentsForTests: hoisted } = await import('@/store')
const { withoutAdditiveFields } = await import('./graphqlDriftFallback')
const { getReleaseScanStatus } = await import('./releaseScanStatus')

const LISTS: Array<[string, DocumentNode, DocumentNode]> = [
    ['the releases of a branch', hoisted.FETCH_RELEASES_GQL, hoisted.FETCH_RELEASES_GQL_CORE],
    ['the newest releases of a component', queries.LatestReleasesOfComponentGql, queries.LatestReleasesOfComponentGqlCore],
    ['the newest releases of the organization', queries.ReleasesByDateRangeGql, queries.ReleasesByDateRangeGqlCore],
    ['those of a perspective', queries.ReleasesByDateRangeAndPerspectiveGql, queries.ReleasesByDateRangeAndPerspectiveGqlCore],
    ...(['releases', 'targetReleases', 'productReleases'] as const).map((part): [string, DocumentNode, DocumentNode] =>
        [`${part} of an instance`, queries.InstanceReleaseDetailsGql[part], withoutAdditiveFields(queries.InstanceReleaseDetailsGql[part])])
]
const errors = (schema: GraphQLSchema, doc: DocumentNode) => validate(schema, doc).map(e => e.message)
const schemaWithout = (name: string) => {
    let removed = 0
    const gone = (node: { name: { value: string } }) => { if (node.name.value === name) { removed++; return null } }
    const older = visit(parse(printSchema(proSchema ?? ceSchema)), { FieldDefinition: gone, EnumValueDefinition: gone })
    expect(removed).toBe(1)
    return buildASTSchema(older)
}

describe.each(LISTS)('%s', (_name, full, core) => {
    it('asks for the reason where it asks for the state', () => {
        expect(print(full)).toMatch(/scanIncomplete \{\s*reason\s*at\s*components\s*\}/)
        for (const schema of [ceSchema, proSchema]) if (schema) expect(errors(schema, full)).toEqual([])
    })

    it('an older server without the field refuses it for that field only, and answers the document without it', () => {
        const older = schemaWithout('scanIncomplete')
        const refused = errors(older, full)
        expect(refused.length).toBeGreaterThan(0)
        for (const message of refused) expect(message).toMatch(/^Cannot query field "scanIncomplete"/)
        expect(print(core)).not.toContain('scanIncomplete')
        expect(errors(older, core)).toEqual([])
    })

    it('a server that does not have the newest reason answers it as it is', () => {
        expect(errors(schemaWithout('DATA_NOT_LOADED'), full)).toEqual([])
    })
})

describe('one name for one release', () => {
    const marker = (reason: string) => ({ reason, at: '2026-12-26T14:00:00Z', components: 2 })
    const sbom = (scanIncomplete?: any) => ({ type: 'BOM', enrichmentStatus: 'COMPLETED', metrics: { scanState: 'SCAN_INCOMPLETE', firstScanned: null, scanIncomplete } })
    // what a row of a list has, and what the page has of the same release
    const row = (...artifactDetails: any[]) => ({ lifecycle: 'ASSEMBLED', componentDetails: { type: 'COMPONENT' }, metrics: { firstScanned: null }, artifactDetails })
    const page = (...artifacts: any[]) => ({ ...row(...artifacts), componentDetails: { type: 'COMPONENT', kind: 'GENERIC', uuid: 'c' }, sourceCodeEntryDetails: null, variantDetails: [] })

    it.each([
        ['one that waits for the data', [marker('DATA_NOT_LOADED')], 'Scan pending'],
        ['one with a batch at rest', [marker('INGEST_FAILED')], 'Scan incomplete'],
        ['both', [marker('DATA_NOT_LOADED'), marker('INGEST_FAILED')], 'Scan incomplete'],
        ['a reason an older server did not give', [undefined], 'Scan incomplete']
    ])('%s: list and page agree, in the title too', (_name, markers, label) => {
        const [list, full] = [row, page].map(shape => getReleaseScanStatus(shape(...markers.map(sbom)), true))
        expect(list.label).toBe(label)
        expect(list).toEqual(full)
    })
})
