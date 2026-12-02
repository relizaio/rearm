// @vitest-environment happy-dom
//
// The Safety class settings pane (p1-p6): collapsed when nothing is declared, the form only for a
// caller who may declare, the mutation carries exactly the form's values, a refusal is shown verbatim.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { NCollapse, NInput, NSelect } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const success = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query, mutate } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ success, error: vi.fn() }) }))
const { default: Pane } = await import('./ComponentSafetyClassPane.vue')
const { COMPONENT_SAFETY_CLASSES, DECLARE_COMPONENT_SAFETY_CLASS } = await import('@/graphql/componentSafetyClass')

const C = { scheme: 'IEC-62304', level: 'Class C', reason: 'RA-12 section 4', riskFileReference: 'RF-1', declaredBy: 'u1',
    declaredByName: 'Jane Roe', declaredAt: '2026-12-01T10:00:00.000Z' }
const B = { ...C, level: 'Class B', reason: 'first pass', riskFileReference: null, declaredByName: null, declaredAt: '2026-11-20T08:00:00.000Z' }

function answer (over: any = {}) {
    return { data: { componentSafetyClasses: { component: 'c1', canDeclare: true, current: [], history: [], ...over } } }
}

async function mounted (over: any = {}, deviceClass = 'NONE') {
    query.mockResolvedValue(answer(over))
    const w = mount(Pane, { props: { componentUuid: 'c1', deviceClass } })
    await flushPromises()
    return w
}

async function expand (w: any) {
    w.findComponent(NCollapse).vm.$emit('update:expandedNames', ['classes'])
    await flushPromises()
}

const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)

function selects (w: any) {
    const all = w.findAllComponents(NSelect)
    return { scheme: all[0], level: all[1] }
}

function inputs (w: any) {
    const all = w.findAllComponents(NInput)
    return { reason: all[0], reference: all[1] }
}

function declareDisabled (w: any): boolean {
    return tid(w, 'safety-class-declare').attributes('disabled') !== undefined
}

describe('ComponentSafetyClassPane', () => {
    beforeEach(() => { query.mockReset(); mutate.mockReset(); success.mockReset() })

    it('p1 empty: collapsed, and expanded it says nothing is declared; one entry: expanded with its cells', async () => {
        const empty = await mounted()
        expect(empty.findComponent(NCollapse).props('expandedNames')).toEqual([])
        expect(query.mock.calls[0][0].query).toBe(COMPONENT_SAFETY_CLASSES)
        expect(query.mock.calls[0][0].variables).toEqual({ component: 'c1' })
        // the user can open it
        await expand(empty)
        expect(empty.findComponent(NCollapse).props('expandedNames')).toEqual(['classes'])
        expect(tid(empty, 'safety-class-empty').text()).toBe('No safety class declared yet.')
        expect(tid(empty, 'safety-class-help').text()).toBe('The class you assign to this item under its safety standard.'
            + ' Every declaration is kept; the latest one per scheme is current.')

        const one = await mounted({ current: [C], history: [C] })
        expect(one.findComponent(NCollapse).props('expandedNames')).toEqual(['classes'])
        const table = tid(one, 'safety-class-current')
        expect(table.exists()).toBe(true)
        const text = table.text()
        for (const s of ['Scheme', 'Level', 'Declared by', 'Declared at', 'Reason', 'Risk file reference',
            'IEC-62304', 'Class C', 'Jane Roe', '2026-12-01', 'RA-12 section 4', 'RF-1']) expect(text).toContain(s)
        expect(tid(one, 'safety-class-empty').exists()).toBe(false)
    })

    it('p2 no form without canDeclare; with it, the scheme is preselected only for a medical device', async () => {
        const ro = await mounted({ canDeclare: false, current: [C], history: [C] })
        expect(tid(ro, 'safety-class-form').exists()).toBe(false)
        expect(tid(ro, 'safety-class-declare').exists()).toBe(false)

        const med = await mounted({ current: [C], history: [C] }, 'MEDICAL_UNTRACKED')
        expect(tid(med, 'safety-class-form').exists()).toBe(true)
        expect(selects(med).scheme.props('value')).toBe('IEC_62304')
        expect(selects(med).level.props('options').map((o: any) => o.value)).toEqual(['Class A', 'Class B', 'Class C'])

        const none = await mounted({ current: [C], history: [C] }, 'NONE')
        expect(selects(none).scheme.props('value')).toBeNull()
        expect(selects(none).level.props('options')).toEqual([])
    })

    it('p3 Declare waits for scheme, level and a non-blank reason, then sends exactly the form', async () => {
        const w = await mounted({ current: [C], history: [C] })
        const s = selects(w)
        const i = inputs(w)
        expect(declareDisabled(w)).toBe(true)
        s.scheme.vm.$emit('update:value', 'ISO_26262')
        await flushPromises()
        expect(declareDisabled(w)).toBe(true)
        expect(selects(w).level.props('options').map((o: any) => o.value)).toEqual(['QM', 'ASIL A', 'ASIL B', 'ASIL C', 'ASIL D'])
        selects(w).level.vm.$emit('update:value', 'ASIL B')
        await flushPromises()
        expect(declareDisabled(w)).toBe(true)
        i.reason.vm.$emit('update:value', '   ')
        await flushPromises()
        expect(declareDisabled(w)).toBe(true)
        i.reason.vm.$emit('update:value', 'HARA v3')
        await flushPromises()
        expect(declareDisabled(w)).toBe(false)

        mutate.mockResolvedValue({ data: {} })
        query.mockClear()
        await tid(w, 'safety-class-declare').trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(mutate.mock.calls[0][0].mutation).toBe(DECLARE_COMPONENT_SAFETY_CLASS)
        expect(mutate.mock.calls[0][0].variables).toEqual({
            component: 'c1', declaration: { scheme: 'ISO_26262', level: 'ASIL B', reason: 'HARA v3', riskFileReference: null }
        })
        expect(success).toHaveBeenCalledWith(expect.objectContaining({ title: 'Safety class declared' }))
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].query).toBe(COMPONENT_SAFETY_CLASSES)
        expect(selects(w).level.props('value')).toBeNull()
        expect(inputs(w).reason.props('value')).toBe('')
    })

    it('p3 a typed reference is sent as typed, and a scheme change clears the level', async () => {
        const w = await mounted({}, 'MEDICAL_TRACKED')
        await expand(w)
        selects(w).level.vm.$emit('update:value', 'Class C')
        inputs(w).reason.vm.$emit('update:value', 'RA-12')
        inputs(w).reference.vm.$emit('update:value', 'docs/ra-12.pdf')
        await flushPromises()
        mutate.mockResolvedValue({ data: {} })
        await tid(w, 'safety-class-declare').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.declaration).toEqual(
            { scheme: 'IEC_62304', level: 'Class C', reason: 'RA-12', riskFileReference: 'docs/ra-12.pdf' })

        // the reload answered nothing declared, so the pane folded again (expanded names follow each load)
        expect(w.findComponent(NCollapse).props('expandedNames')).toEqual([])
        await expand(w)
        selects(w).level.vm.$emit('update:value', 'Class A')
        await flushPromises()
        selects(w).scheme.vm.$emit('update:value', 'IEC_61508')
        await flushPromises()
        expect(selects(w).level.props('value')).toBeNull()
    })

    it('p4 a refusal is shown verbatim and the form keeps its values', async () => {
        const w = await mounted({}, 'MEDICAL_UNTRACKED')
        await expand(w)
        selects(w).level.vm.$emit('update:value', 'Class B')
        inputs(w).reason.vm.$emit('update:value', 'see https://u:p@files.example/ra')
        await flushPromises()
        mutate.mockRejectedValue(Object.assign(new Error('joined'), {
            graphQLErrors: [{ message: 'reason holds a URL credential', extensions: { classification: 'BAD_REQUEST' } }]
        }))
        await tid(w, 'safety-class-declare').trigger('click')
        await flushPromises()
        expect(tid(w, 'safety-class-error').text()).toBe('reason holds a URL credential')
        expect(selects(w).scheme.props('value')).toBe('IEC_62304')
        expect(selects(w).level.props('value')).toBe('Class B')
        expect(inputs(w).reason.props('value')).toBe('see https://u:p@files.example/ra')
        expect(success).not.toHaveBeenCalled()
    })

    it('p5 the history toggle only when history is longer, and it shows every entry newest first', async () => {
        const same = await mounted({ current: [C], history: [C] })
        expect(tid(same, 'safety-class-history-toggle').exists()).toBe(false)

        const w = await mounted({ current: [C], history: [C, B] })
        const toggle = tid(w, 'safety-class-history-toggle')
        expect(toggle.text()).toBe('Show earlier declarations')
        expect(tid(w, 'safety-class-history').exists()).toBe(false)
        await toggle.trigger('click')
        await flushPromises()
        const rows = tid(w, 'safety-class-history').findAll('tbody tr')
        expect(rows.length).toBe(2)
        expect(rows[0].text()).toContain('Class C')
        expect(rows[1].text()).toContain('Class B')
        expect(rows[1].text()).toContain('unknown user')
        expect(rows[1].text()).toContain('2026-11-20')
    })

    it('p6 stored text renders as text', async () => {
        const w = await mounted({ current: [{ ...C, reason: '<b>x</b>' }], history: [{ ...C, reason: '<b>x</b>' }] })
        const table = tid(w, 'safety-class-current')
        expect(table.find('b').exists()).toBe(false)
        expect(table.text()).toContain('<b>x</b>')
    })
})
