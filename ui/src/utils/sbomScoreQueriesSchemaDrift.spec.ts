import { describe, it, expect } from 'vitest'
import { validate } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { ceSchema, proSchema } from './schemaDriftSupport'

// The two SBOM score queries (SCORE-6) against both schemas. They are statically parseable,
// so scripts/validate-graphql checks them too; this spec pins the CE side, which that script
// only warns about.
//
// Pro (SCORE-5) has both fields, and the CE backend in this repo has them since the CE sync of
// October 2026 (SCORE-2 design C-3.8): they must validate on both. A CE backend older than that
// rejects the documents as schema drift, which the panel shows as "SBOM scoring is not
// available on this server".
const SCORE_DOCUMENTS: Array<[string, any]> = [
    ['ReleaseSbomScoreGql', graphqlQueries.ReleaseSbomScoreGql],
    ['ArtifactSbomScoreGql', graphqlQueries.ArtifactSbomScoreGql],
]

describe('SBOM score queries vs the schemas', () => {
    it.runIf(proSchema).each(SCORE_DOCUMENTS)('%s is valid against the Pro schema', (_name, doc) => {
        expect(validate(proSchema as any, doc).map(e => e.message)).toEqual([])
    })

    it.each(SCORE_DOCUMENTS)('%s is valid against the CE schema', (_name, doc) => {
        expect(validate(ceSchema, doc).map(e => e.message)).toEqual([])
    })

    it.each(SCORE_DOCUMENTS)('%s is a query (scores are read-only and never cached)', (_name, doc) => {
        expect(doc.definitions[0].operation).toBe('query')
    })
})

// FDAW-280 U4: the release score with the Dev switch. Pro serves the argument; the CE canary pins
// graphql 16.14.2's message until CE serves it (CE deferred), then expects none.
describe('the release score query with the Dev switch (FDAW-280)', () => {
    const doc: any = graphqlQueries.ReleaseSbomScoreWithDevGql
    const argumentNames = (d: any): string[] => d.definitions[0].selectionSet.selections[0].arguments.map((a: any) => a.name.value)

    it.runIf(proSchema)('is valid against the Pro schema', () => {
        expect(validate(proSchema as any, doc).map(e => e.message)).toEqual([])
    })

    it('is a query whose arguments minus includeDevClassifiedComponents are ReleaseSbomScoreGql\'s', () => {
        expect(doc.definitions[0].operation).toBe('query')
        expect(argumentNames(doc)).toContain('includeDevClassifiedComponents')
        expect(argumentNames(doc).filter(a => a !== 'includeDevClassifiedComponents'))
            .toEqual(argumentNames(graphqlQueries.ReleaseSbomScoreGql))
        expect(argumentNames(graphqlQueries.ReleaseSbomScoreGql)).not.toContain('includeDevClassifiedComponents')
    })

    it('CE canary: rejected for the unknown argument until CE serves it, then valid', () => {
        const ceServes = Boolean(ceSchema.getQueryType()?.getFields().releaseSbomScore?.args
            .some(a => a.name === 'includeDevClassifiedComponents'))
        expect(validate(ceSchema, doc).map(e => e.message)).toEqual(ceServes ? [] : [
            'Unknown argument "includeDevClassifiedComponents" on field "Query.releaseSbomScore". Did you mean "excludeFileComponents"?'
        ])
    })
})
