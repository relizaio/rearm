// @vitest-environment happy-dom
import { afterEach, describe, expect, it } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import { NSelect } from 'naive-ui'
import constants from '@/utils/constants'
import ComplianceDocumentSelect from './ComplianceDocumentSelect.vue'

// T-2242: the picker accepts no typed value, and a stored value outside the list stays visible
// and replaceable.
const mounted: VueWrapper[] = []
function mountWith (value: string | null | undefined) {
    const w = mount(ComplianceDocumentSelect, { props: { value } })
    mounted.push(w)
    return w
}
const select = (w: VueWrapper) => w.findComponent(NSelect)

describe('the compliance document picker', () => {
    afterEach(() => {
        while (mounted.length) mounted.pop()?.unmount()
    })

    it('is a closed, filterable select over the list', () => {
        const s = select(mountWith(null))
        expect(s.props('options')).toEqual(constants.ComplianceDocumentTypes)
        expect(s.props('tag')).toBe(false)
        expect(s.props('filterable')).toBe(true)
        expect(s.attributes('data-testid')).toBe('compliance-document-select')
    })
    it('shows a stored value outside the list with the marker and the error state', () => {
        const w = mountWith('FedRAMP')
        expect(select(w).props('status')).toBe('error')
        expect(w.text()).toContain('FedRAMP (not a TEA compliance document type)')
    })
    it('shows a value of the list by its label, without the marker or the error state', () => {
        const w = mountWith('FEDRAMP')
        expect(select(w).props('status')).toBeUndefined()
        expect(w.text()).toContain('FedRAMP')
        expect(w.text()).not.toContain('not a TEA compliance document type')
    })
    it('shows the placeholder, not a marker, for an empty new row', () => {
        for (const v of ['', null, undefined]) {
            const w = mountWith(v)
            expect(select(w).props('status')).toBeUndefined()
            expect(w.text()).toContain('Choose a compliance document')
            expect(w.text()).not.toContain('not a TEA compliance document type')
        }
    })
    it('passes the chosen value on as update:value', async () => {
        const w = mountWith('FedRAMP')
        await select(w).vm.$emit('update:value', 'SOC_3')
        expect(w.emitted('update:value')).toEqual([['SOC_3']])
    })
})
