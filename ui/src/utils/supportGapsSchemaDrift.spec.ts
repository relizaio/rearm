import { describe, expect, it } from 'vitest'
import { coerceInputValue, parse, validate, type GraphQLInputObjectType, type GraphQLSchema } from 'graphql'
import { RELEASE_SUPPORT_GAPS_QUERY, filterOf, type SupportGapFact, type SupportGapGroup } from './supportGaps'
import { ceSchema, proSchema } from './schemaDriftSupport'
import { bulkGroup, missing, ruleGroup } from './supportGapsFixtures'

// FDAW-22 3.6 item 8: releaseSupportGaps is Pro-only while the CE schema lags (the ce-sync is deferred).

function errorsAgainst (schema: GraphQLSchema, doc: any): string[] {
    return validate(schema, parse(doc.loc.source.body)).map(e => e.message)
}

function coerceErrors (schema: GraphQLSchema, value: any): string[] {
    const type = schema.getType('SupportGapFilterInput') as GraphQLInputObjectType
    const errors: string[] = []
    coerceInputValue(value, type, (_path, _invalid, error) => { errors.push(error.message) })
    return errors
}

/** One group of every kind and form of 3.4, with the fact it belongs to. */
const FILTERS: Array<[string, SupportGapFact, SupportGapGroup]> = [
    ['RULE', 'SUPPORT_DATA', ruleGroup()],
    ['RULE, END_OF_SUPPORT unknown', 'END_OF_SUPPORT', ruleGroup({ basis: 'UNKNOWN', reason: 'COMMUNITY_PROJECT' })],
    ['BULK', 'SUPPLIER', bulkGroup()],
    ['MANUAL', 'SUPPORT_DATA', { kind: 'MANUAL', count: 1 }],
    ['STATED', 'END_OF_SUPPORT', { kind: 'STATED', count: 1, basis: 'DATE' }],
    ['WITHDRAWN', 'END_OF_SUPPORT', { kind: 'WITHDRAWN', count: 1, basis: 'UNKNOWN' }],
    ['MISSING_DEV', 'SUPPORT_DATA', { kind: 'MISSING_DEV', count: 1 }],
    ['MISSING TYPE', 'SUPPORT_DATA', missing('npm')],
    ['MISSING TYPE, no purl', 'SUPPLIER', missing(null)],
    ['MISSING NAMESPACE', 'SUPPLIER', missing('npm', 'NAMESPACE', '@acme')],
    ['MISSING NO_NAMESPACE', 'END_OF_SUPPORT', missing('npm', 'NO_NAMESPACE')]
]

describe('the releaseSupportGaps document (FDAW-22, Pro only while the CE schema lags)', () => {
    it('parses', () => {
        expect(() => parse((RELEASE_SUPPORT_GAPS_QUERY as any).loc.source.body)).not.toThrow()
    })

    it.runIf(proSchema)('validates against the Pro schema', () => {
        expect(errorsAgainst(proSchema as GraphQLSchema, RELEASE_SUPPORT_GAPS_QUERY)).toEqual([])
    })

    it('validates on the CE schema exactly when CE\'s Query has releaseSupportGaps', () => {
        const ceServes = Boolean(ceSchema.getQueryType()?.getFields().releaseSupportGaps)
        expect(errorsAgainst(ceSchema, RELEASE_SUPPORT_GAPS_QUERY).length === 0).toBe(ceServes)
    })

    it.runIf(proSchema).each(FILTERS)('%s: filterOf coerces against Pro\'s SupportGapFilterInput', (_name, fact, group) => {
        expect(coerceErrors(proSchema as GraphQLSchema, filterOf(fact, group))).toEqual([])
    })
})
