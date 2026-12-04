// @vitest-environment happy-dom
//
// The advisory comparison on a release's Safety tab (s1-s4): hidden unless the release's component
// has a manufacturer-assigned class and the read answered; the live-class line first, then the
// lines of comparisonLines, then the note.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query } }))
const { default: SafetyClassComparison } = await import('./SafetyClassComparison.vue')
const { RELEASE_COMPONENT_SAFETY_CLASSES } = await import('@/graphql/componentSafetyClass')
const { COMPARISON_NOTE, INCOMPLETE_SUFFIX, LIVE_CLASS_TEXT, SUPPLIER_NOT_LOADED_TEXT } = await import('@/utils/componentSafetyClass')

const JANE = { scheme: 'IEC-62304', level: 'Class C', reason: 'r', riskFileReference: null, declaredBy: 'u1',
    declaredByName: 'Jane Roe', declaredAt: '2026-12-01T10:00:00.000Z' }
const V = {
    productView: true, complete: true, incompleteReasons: [],
    summary: [{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 2 }, { schemeKey: 'IEC-61508', level: 'SIL 2', releaseCount: 1 }]
}

function answer (current: any[]) {
    return { data: { componentSafetyClassesOfRelease: { component: 'c1', canDeclare: false, current, history: current } } }
}

async function mounted (view: any, current: any[] = [JANE]) {
    query.mockResolvedValue(answer(current))
    const w = mount(SafetyClassComparison, { props: { releaseUuid: 'rel-1', view } })
    await flushPromises()
    return w
}

const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const lineTexts = (w: any) => w.findAll('[data-testid="safety-class-comparison-line"]').map((l: any) => l.text())

describe('SafetyClassComparison', () => {
    beforeEach(() => { query.mockReset() })

    it('s1 hidden when nothing is declared, and when the read fails, without throwing', async () => {
        const empty = await mounted(V, [])
        expect(tid(empty, 'safety-class-comparison').exists()).toBe(false)

        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        query.mockRejectedValue(new Error('Not authorized'))
        const refused = mount(SafetyClassComparison, { props: { releaseUuid: 'rel-1', view: V } })
        await flushPromises()
        expect(tid(refused, 'safety-class-comparison').exists()).toBe(false)
        expect(warn).toHaveBeenCalled()
        warn.mockRestore()
    })

    it('s2 the example: the live line first, the three lines, then the note', async () => {
        const w = await mounted(V)
        expect(query.mock.calls[0][0].query).toBe(RELEASE_COMPONENT_SAFETY_CLASSES)
        expect(query.mock.calls[0][0].variables).toEqual({ release: 'rel-1' })
        expect(query.mock.calls[0][0].fetchPolicy).toBe('no-cache')
        const card = tid(w, 'safety-class-comparison')
        expect(card.exists()).toBe(true)
        expect(tid(w, 'safety-class-comparison-live').text()).toBe(LIVE_CLASS_TEXT)
        expect(lineTexts(w)).toEqual([
            'Manufacturer-assigned: Class C (IEC-62304), recorded by Jane Roe on 2026-12-01',
            'Most stringent accepted supplier-declared, IEC-62304: Class B (2 releases)',
            'Most stringent accepted supplier-declared, IEC-61508: SIL 2 (1 release); not comparable: no manufacturer-assigned class in this scheme'
        ])
        expect(tid(w, 'safety-class-comparison-note').text()).toBe(COMPARISON_NOTE)
        const ids = card.findAll('[data-testid]').map((n: any) => n.attributes('data-testid'))
            .filter((id: string) => id.startsWith('safety-class-comparison-'))
        expect(ids).toEqual(['safety-class-comparison-live', 'safety-class-comparison-line', 'safety-class-comparison-line',
            'safety-class-comparison-line', 'safety-class-comparison-note'])
    })

    it('s3 a new release uuid queries again with it', async () => {
        const w = await mounted(V)
        query.mockClear()
        await w.setProps({ releaseUuid: 'rel-2' })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].variables).toEqual({ release: 'rel-2' })
    })

    it('s4 an incomplete view qualifies both supplier lines; no view gives the not-loaded line', async () => {
        const w = await mounted({ ...V, complete: false, incompleteReasons: ['HIDDEN_RELEASES'] })
        const lines = lineTexts(w)
        expect(lines.length).toBe(3)
        expect(lines[1].endsWith(INCOMPLETE_SUFFIX)).toBe(true)
        expect(lines[2].endsWith(INCOMPLETE_SUFFIX)).toBe(true)

        const none = await mounted(null)
        expect(lineTexts(none)).toEqual([
            'Manufacturer-assigned: Class C (IEC-62304), recorded by Jane Roe on 2026-12-01', SUPPLIER_NOT_LOADED_TEXT])
    })

    it('stored text renders as text', async () => {
        const w = await mounted(null, [{ ...JANE, level: '<b>x</b>', declaredByName: '<i>y</i>' }])
        expect(tid(w, 'safety-class-comparison').find('b').exists()).toBe(false)
        expect(tid(w, 'safety-class-comparison').find('i').exists()).toBe(false)
        expect(lineTexts(w)[0]).toContain('<b>x</b>')
    })
})
