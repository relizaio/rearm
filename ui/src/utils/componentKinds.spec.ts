import { describe, expect, it } from 'vitest'
import { CREATE_KIND_OPTIONS, DEFAULT_CREATE_KIND, withCreateKind } from './componentKinds'
import { LISTED_COMPONENT_KINDS } from './agentDocumentsView'

// TPF-308: the kind offered when a component or a product is created, and the input it gives.
describe('the kind chosen at creation', () => {
    it('offers Generic and Document as {label, value} options, starting on Generic', () => {
        expect(CREATE_KIND_OPTIONS).toEqual([{ label: 'Generic', value: 'GENERIC' }, { label: 'Document', value: 'DOCUMENT' }])
        for (const o of CREATE_KIND_OPTIONS) expect(Object.keys(o).sort()).toEqual(['label', 'value'])
        expect(DEFAULT_CREATE_KIND).toBe('GENERIC')
        // a component made with either kind is listed afterwards
        for (const o of CREATE_KIND_OPTIONS) expect(LISTED_COMPONENT_KINDS).toContain(o.value)
    })
    it('sends kind DOCUMENT only, and no kind key for any other choice', () => {
        const form = { name: 'n', type: 'COMPONENT' }
        expect(withCreateKind(form, 'DOCUMENT')).toEqual({ name: 'n', type: 'COMPONENT', kind: 'DOCUMENT' })
        for (const kind of ['GENERIC', 'HELM', null, undefined] as const) {
            const input = withCreateKind(form, kind)
            expect(Object.prototype.hasOwnProperty.call(input, 'kind')).toBe(false)
            expect(input).toEqual(form)
        }
        // a kind left on the form object is not sent unless DOCUMENT is chosen, and the form is not changed
        const stale = { name: 'n', kind: 'DOCUMENT' }
        expect(Object.prototype.hasOwnProperty.call(withCreateKind(stale, 'GENERIC'), 'kind')).toBe(false)
        expect(stale.kind).toBe('DOCUMENT')
    })
})
