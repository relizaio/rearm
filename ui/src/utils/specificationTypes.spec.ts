import { describe, expect, it } from 'vitest'
import type { GraphQLSchema } from 'graphql'
import constants from './constants'
import { enumValuesOf, proSchema } from './schemaDriftSupport'

// The specification identifier picker (CreateComponent, ComponentView): a broken entry renders a blank
// option and saves a value the server refuses, since it enforces SpecificationType on write.
describe('specification types', () => {
    it('are {label, value} options with unique values', () => {
        for (const o of constants.SpecificationTypes) {
            expect(Object.keys(o).sort()).toEqual(['label', 'value'])
        }
        const values = constants.SpecificationTypes.map(o => o.value)
        expect(new Set(values).size).toBe(values.length)
    })
    it('offer a threat model', () => {
        expect(constants.SpecificationTypes).toContainEqual({ label: 'Threat model', value: 'THREAT_MODEL' })
    })
    // T-2601
    it('offer a system model directly after the threat model', () => {
        const values = constants.SpecificationTypes.map(o => o.value)
        const at = values.indexOf('SYSTEM_MODEL')
        expect(constants.SpecificationTypes[at]).toEqual({ label: 'System model', value: 'SYSTEM_MODEL' })
        expect(values[at - 1]).toBe('THREAT_MODEL')
    })
    // T-2602: a misspelt value, or a value the server does not have yet, fails here.
    it.runIf(proSchema)('offer only values of SpecificationType in the target schema', () => {
        const known = enumValuesOf(proSchema as GraphQLSchema, 'SpecificationType')
        for (const o of constants.SpecificationTypes) {
            expect(known).toContain(o.value)
        }
    })
})
