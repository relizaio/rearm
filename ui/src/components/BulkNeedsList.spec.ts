// @vitest-environment happy-dom
//
// FDAW-171 T-10: the needs list renders the heading, at most 50 rows, the rest as a count, the notes and the
// tooMany line, and every name as text.
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import BulkNeedsList from './BulkNeedsList.vue'
import { NEEDS_LIST_MAX, NEEDS_TOO_MANY_TEXT, needsSummary } from '@/utils/bulkNeeds'
import type { NeedsRow } from '@/utils/bulkNeeds'

const explicit = { form: 'EXPLICIT' as const, type: '', namespace: '', scope: 'RELEASE' as const }
const rows = (n: number): NeedsRow[] => Array.from({ length: n },
    (_, i) => ({ key: `pkg:npm/p${i}@1`, name: `p${i}`, version: '1', type: 'npm', namespace: null }))

describe('BulkNeedsList (FDAW-171 T-10)', () => {
    it('heading, at most 50 rows, and N more', () => {
        const w = mount(BulkNeedsList, { props: { summary: needsSummary(rows(53), [], 'supplier', explicit) } })
        expect(w.find('[data-testid="bulk-needs-heading"]').text())
            .toBe('53 components in this release have no supplier recorded in ReARM')
        expect(w.findAll('[data-testid="bulk-needs-row"]')).toHaveLength(NEEDS_LIST_MAX)
        expect(w.find('[data-testid="bulk-needs-row"]').text()).toBe('p0 1')
        expect(w.find('[data-testid="bulk-needs-more"]').text()).toBe('and 3 more')
    })

    it('no more line when everything is shown; the note', () => {
        const w = mount(BulkNeedsList, { props: { summary: needsSummary(rows(2), [], 'supplier', explicit),
            note: 'Listed for this release only.' } })
        expect(w.find('[data-testid="bulk-needs-more"]').exists()).toBe(false)
        expect(w.find('[data-testid="bulk-needs-note"]').text()).toBe('Listed for this release only.')
    })

    it('the tooMany line instead of a list', () => {
        const w = mount(BulkNeedsList, { props: { summary: null, tooMany: true } })
        expect(w.find('[data-testid="bulk-needs-too-many"]').text()).toBe(NEEDS_TOO_MANY_TEXT)
        expect(NEEDS_TOO_MANY_TEXT).toBe('This release has more than 5000 components; the list is not shown.'
            + ' Review counts the matches.')
        expect(w.find('[data-testid="bulk-needs-heading"]').exists()).toBe(false)
    })

    it('a name holding <b> renders as text', () => {
        const evil = [{ key: 'k', name: '<b>bold</b>', version: '1', type: 'npm', namespace: null }]
        const w = mount(BulkNeedsList, { props: { summary: needsSummary(evil, [], 'supplier', explicit) } })
        expect(w.find('[data-testid="bulk-needs-row"]').text()).toBe('<b>bold</b> 1')
        expect(w.find('b').exists()).toBe(false)
    })

    it('other shows when set and is absent when null', () => {
        const summary = needsSummary(rows(1), [], 'support', explicit)
        const w = mount(BulkNeedsList, { props: { summary, other: '3 components need a reason.' } })
        expect(w.find('[data-testid="bulk-needs-other"]').text()).toBe('3 components need a reason.')
        const w2 = mount(BulkNeedsList, { props: { summary, other: null } })
        expect(w2.find('[data-testid="bulk-needs-other"]').exists()).toBe(false)
    })

    it('pending shows as bulk-needs-pending when set and is absent when null (round 3, tester T-1)', () => {
        const typeEmpty = { form: 'TYPE' as const, type: '', namespace: '', scope: 'RELEASE' as const }
        const w = mount(BulkNeedsList, { props: { summary: needsSummary(rows(3), [], 'supplier', typeEmpty) } })
        expect(w.find('[data-testid="bulk-needs-heading"]').text())
            .toBe('3 components in this release have no supplier recorded in ReARM')
        expect(w.find('[data-testid="bulk-needs-pending"]').text())
            .toBe('Choose an ecosystem above to see which of them match.')
        expect(w.findAll('[data-testid="bulk-needs-row"]')).toHaveLength(3)
        const w2 = mount(BulkNeedsList, { props: { summary: needsSummary(rows(3), [], 'supplier', explicit) } })
        expect(w2.find('[data-testid="bulk-needs-pending"]').exists()).toBe(false)
    })

    it('an error in an alert, and a spin while loading', () => {
        const w = mount(BulkNeedsList, { props: { summary: null, error: 'boom' } })
        expect(w.text()).toContain('boom')
        const w2 = mount(BulkNeedsList, { props: { summary: null, loading: true } })
        expect(w2.find('[data-testid="bulk-needs-loading"]').exists()).toBe(true)
    })
})
