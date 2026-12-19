import { describe, it, expect } from 'vitest'
import { parse, validate, type GraphQLSchema } from 'graphql'
import { UNCONTROLLED_RISKS_OF_RELEASE_QUERY } from './vulnAnalysisQueries'
import { ceSchema, proSchema } from './schemaDriftSupport'

/**
 * FDAW-227 3.5 (FDAW-251): the release findings view's uncontrolledRisksOfRelease document validates against the Pro
 * schema (SKIPPED when the rearm-core checkout is absent) and not against CE, so only Pro sends it.
 */
describe('FDAW-227 3.5: the uncontrolledRisksOfRelease document', () => {
    it.runIf(proSchema)('validates against the Pro schema', () => {
        expect(validate(proSchema as GraphQLSchema, parse(UNCONTROLLED_RISKS_OF_RELEASE_QUERY))).toEqual([])
    })
    it('validates against the CE schema, which declares it with the shared schema files (only Pro serves it)', () => {
        expect(validate(ceSchema, parse(UNCONTROLLED_RISKS_OF_RELEASE_QUERY))).toEqual([])
    })
})
