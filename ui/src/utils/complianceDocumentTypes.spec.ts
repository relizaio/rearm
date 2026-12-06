import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { parse } from 'yaml'
import constants from './constants'
import {
    complianceDocumentFallbackOption, complianceDocumentStatus, isComplianceDocumentType
} from './complianceDocumentTypes'

// The TEA 1.0.0 specification file of this repository (the backend's generated classes come from it).
// A missing file throws, so the spec cannot pass by reading nothing.
const SPEC_FILE = fileURLToPath(new URL(
    '../../../backend/src/test/resources/schema/tea-1.0.0-openapi.yaml', import.meta.url))
const specValues: string[] = parse(readFileSync(SPEC_FILE, 'utf8'))
    .components.schemas['compliance-document-type'].enum

// T-2240: the picker's option list is TEA's closed list. A select cannot be checked by lint, vite
// build or validate:graphql; a list that drifts from the specification offers a value the server
// refuses, or hides one it accepts.
describe('the compliance document option list', () => {
    const options = constants.ComplianceDocumentTypes

    it('equals the compliance-document-type enum of the TEA 1.0.0 specification, in order, with 21 values', () => {
        expect(specValues).toHaveLength(21)
        expect(options.map(o => o.value)).toEqual(specValues)
        expect(options).toHaveLength(21)
    })
    it('has {label, value} options with non-empty unique labels', () => {
        for (const o of options) {
            expect(Object.keys(o).sort()).toEqual(['label', 'value'])
            expect(o.label.length).toBeGreaterThan(0)
        }
        expect(new Set(options.map(o => o.label)).size).toBe(options.length)
    })
    it('spells FedRAMP as TEA does and offers the EU declaration of conformity', () => {
        expect(options).toContainEqual({ label: 'FedRAMP', value: 'FEDRAMP' })
        expect(options.map(o => o.value)).not.toContain('FedRAMP')
        expect(options[options.length - 1]).toEqual(
            { label: 'EU Declaration of Conformity', value: 'EU_DECLARATION_OF_CONFORMITY' })
    })
})

// T-2241: the marker and the error state of a stored value outside the list.
describe('the compliance document helpers', () => {
    it('isComplianceDocumentType is an exact membership test', () => {
        expect(isComplianceDocumentType('FEDRAMP')).toBe(true)
        for (const v of specValues) expect(isComplianceDocumentType(v)).toBe(true)
        for (const v of ['FedRAMP', 'fedramp', 'FEDRAMP ', ' FEDRAMP', '', null, undefined]) {
            expect(isComplianceDocumentType(v)).toBe(false)
        }
    })
    it('complianceDocumentStatus is error only for a non-empty value outside the list', () => {
        for (const v of ['', null, undefined, 'FEDRAMP']) expect(complianceDocumentStatus(v)).toBeUndefined()
        expect(complianceDocumentStatus('FedRAMP')).toBe('error')
    })
    it('complianceDocumentFallbackOption keeps the stored text and marks it', () => {
        expect(complianceDocumentFallbackOption('FedRAMP')).toEqual(
            { label: 'FedRAMP (not a TEA compliance document type)', value: 'FedRAMP' })
    })
})
