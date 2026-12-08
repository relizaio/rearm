import { describe, it, expect } from 'vitest'
import { DOCUMENT_VALUES_LABEL, OVERLAY_PRECEDENCE_SENTENCE, VENDORED_PRECEDENCE_SENTENCE,
    documentValueLine } from './documentValues'

/** FDAW-277 (FDAW-266 3.2.1, D-2 option C): the editors' "In this release's SBOM" line and the precedence sentences. */
describe('documentValueLine', () => {
    const values = { licences: ['Apache-2.0', 'MIT OR GPL-2.0-only'], suppliers: ['Uploaded A'], descriptions: [] }

    it('labels the values of one field, joined in the order the server sent them', () => {
        expect(DOCUMENT_VALUES_LABEL).toBe('In this release\'s SBOM')
        expect(documentValueLine(values, 'licences')).toBe('In this release\'s SBOM: Apache-2.0; MIT OR GPL-2.0-only')
        expect(documentValueLine(values, 'suppliers')).toBe('In this release\'s SBOM: Uploaded A')
    })

    it('says none when the SBOM states none, and blank values count as none', () => {
        expect(documentValueLine(values, 'descriptions')).toBe('In this release\'s SBOM: none')
        expect(documentValueLine({ licences: [' '], suppliers: [], descriptions: [] }, 'licences'))
            .toBe('In this release\'s SBOM: none')
    })

    it('shows no line at all when no values were served', () => {
        expect(documentValueLine(null, 'licences')).toBeNull()
        expect(documentValueLine(undefined, 'suppliers')).toBeNull()
    })

    it('states the precedence the server applies', () => {
        expect(OVERLAY_PRECEDENCE_SENTENCE).toBe('A supplier or licence saved here replaces the SBOM\'s in every document'
            + ' ReARM produces. A supplier from a rule is used only where the SBOM states none.')
        expect(VENDORED_PRECEDENCE_SENTENCE).toBe('A supplier, licence or description saved here replaces the SBOM\'s in'
            + ' every document ReARM produces.')
    })
})
