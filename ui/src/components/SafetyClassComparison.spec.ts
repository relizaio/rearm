// @vitest-environment happy-dom
//
// The advisory comparison on a release's Safety tab (SAFE-69 z1-z9): hidden unless the release's
// component has a manufacturer-assigned class and the read answered; a table with one row per scheme
// (comparisonRows), the gap line, and the rules in a popover behind "About this comparison".
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { h } from 'vue'
import { NPopover, NTable, NTooltip } from 'naive-ui'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query } }))
const { default: SafetyClassComparison } = await import('./SafetyClassComparison.vue')
const { RELEASE_COMPONENT_SAFETY_CLASSES } = await import('@/graphql/componentSafetyClass')
const {
    CLASS_COLUMN_PARTS, CLASS_COLUMN_SCHEME, CLASS_COLUMN_YOURS, COMPARISON_BUTTON, COMPARISON_NOTE, GAP_LINE,
    LIVE_CLASS_TEXT, PARTS_NOT_LOADED
} = await import('@/utils/componentSafetyClass')
const { helpShown, sampleShown, tap } = await import('./safetyHelpTapEvents')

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
    const w = mount(SafetyClassComparison, { props: { releaseUuid: 'rel-1', view }, attachTo: document.body })
    await flushPromises()
    return w
}

const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const cells = (w: any) => w.findAll('[data-testid="safety-class-comparison-row"]').map((r: any) => [
    r.find('[data-testid="safety-class-comparison-scheme"]').text(),
    r.find('[data-testid="safety-class-comparison-yours"]').text(),
    r.find('[data-testid="safety-class-comparison-parts"]').text()
])

describe('SafetyClassComparison (SAFE-69 z1-z9)', () => {
    beforeEach(() => {
        query.mockReset()
        document.body.innerHTML = ''
    })

    it('z1 hidden when nothing is declared, and when the read fails, without throwing', async () => {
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

    it('z2 the example: header, one row per scheme, the gap line and the rules button', async () => {
        const w = await mounted(V)
        expect(query.mock.calls[0][0].query).toBe(RELEASE_COMPONENT_SAFETY_CLASSES)
        expect(query.mock.calls[0][0].variables).toEqual({ release: 'rel-1' })
        expect(query.mock.calls[0][0].fetchPolicy).toBe('no-cache')
        const card = tid(w, 'safety-class-comparison')
        expect(card.exists()).toBe(true)
        expect(card.findAll('th').map((t: any) => t.text())).toEqual(['Scheme', 'Your class', 'Parts declare (most stringent)'])
        expect([CLASS_COLUMN_SCHEME, CLASS_COLUMN_YOURS, CLASS_COLUMN_PARTS]).toEqual(['Scheme', 'Your class', 'Parts declare (most stringent)'])
        expect(cells(w)).toEqual([['IEC-62304', 'Class C', 'Class B'], ['IEC-61508', 'none declared', 'SIL 2']])
        expect(tid(w, 'safety-class-comparison-gap').text()).toBe('ReARM shows the gap; your risk file decides.')
        expect(GAP_LINE).toBe('ReARM shows the gap; your risk file decides.')
        const button = tid(w, 'safety-class-comparison-about-button')
        expect(button.text()).toBe('About this comparison')
        expect(COMPARISON_BUTTON).toBe('About this comparison')
        expect(document.body.textContent).not.toContain(LIVE_CLASS_TEXT)
        await button.trigger('click')
        await flushPromises()
        const about = document.querySelector('[data-testid="safety-class-comparison-about"]')
        expect(about).not.toBeNull()
        expect(about!.textContent).toContain(LIVE_CLASS_TEXT)
        expect(about!.textContent).toContain(COMPARISON_NOTE)
        w.unmount()
    })

    it('z3 a new release uuid queries again with it', async () => {
        const w = await mounted(V)
        query.mockClear()
        await w.setProps({ releaseUuid: 'rel-2' })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].variables).toEqual({ release: 'rel-2' })
        w.unmount()
    })

    it('z4 a component view shows the table, never a product-only text; no view gives not loaded', async () => {
        const w = await mounted({ ...V, productView: false })
        expect(cells(w)).toEqual([['IEC-62304', 'Class C', 'Class B'], ['IEC-61508', 'none declared', 'SIL 2']])
        expect(w.text()).not.toContain('product releases only')
        w.unmount()
        const none = await mounted(null)
        expect(cells(none)).toEqual([['IEC-62304', 'Class C', PARTS_NOT_LOADED]])
        none.unmount()
    })

    it('z5 stored text in a level and a scheme key renders as text', async () => {
        const w = await mounted({ ...V, summary: [{ schemeKey: '<i>CUSTOM</i>', level: '<b>Class B</b>', releaseCount: 1 }] },
            [{ ...JANE, level: '<b>x</b>', declaredByName: '<i>y</i>' }])
        const card = tid(w, 'safety-class-comparison')
        expect(card.find('b').exists()).toBe(false)
        expect(card.find('i').exists()).toBe(false)
        expect(cells(w)).toEqual([['IEC-62304', '<b>x</b>', 'none accepted; pending levels are not counted'],
            ['<i>CUSTOM</i>', 'none declared', '<b>Class B</b>']])
        w.unmount()
    })

    // SAFE-69 F-3: naive-ui's table stylesheet gives every th white-space: nowrap, so a header would be cut
    // at phone width however its overflow-wrap is set. The check reads the computed style, with naive-ui's
    // stylesheet loaded; the control th in a bare NTable shows that stylesheet is there and does set nowrap.
    it('z6 fixed table layout, wrapping cells, and headers that wrap despite naive-ui nowrap', async () => {
        const control = mount({ render: () => h(NTable, {}, () => [h('thead', [h('tr', [h('th', { 'data-testid': 'control-th' }, 'x')])])]) },
            { attachTo: document.body })
        expect(getComputedStyle(document.querySelector('[data-testid="control-th"]')!).whiteSpace).toBe('nowrap')
        control.unmount()

        const w = await mounted(V)
        const table = tid(w, 'safety-class-comparison-table')
        expect(table.attributes('style')).toContain('table-layout: fixed')
        for (const cell of [...w.findAll('th'), ...w.findAll('td')]) {
            expect(cell.attributes('style')).toContain('overflow-wrap: anywhere')
        }
        const headers = w.findAll('th')
        expect(headers.map((t: any) => t.text())).toEqual(['Scheme', 'Your class', 'Parts declare (most stringent)'])
        for (const th of headers) expect(getComputedStyle(th.element).whiteSpace).toBe('normal')
        w.unmount()
    })

    it('z7 a component view whose top level is the release itself marks the parts cell', async () => {
        const w = await mounted({ productView: false, complete: true, incompleteReasons: [],
            summary: [{ schemeKey: 'IEC-62304', level: 'Class C', releaseCount: 1, fromOwnEntryOnly: true }] })
        expect(cells(w)).toEqual([['IEC-62304', 'Class C', 'Class C; for this release itself, not a part']])
        w.unmount()
    })

    // SAFE-69 F-1 and F-2: the class detail tooltip and the About popover are bounded by half the window,
    // padding included (safetyHelpStyle.spec.ts h2 and h3).
    it('z8 on a wide window the class detail tooltip and the About popover are bounded in width', async () => {
        const w = await mounted(V)
        const detail = w.findAllComponents(NTooltip)
        expect(detail.length).toBe(1)
        expect(w.findAllComponents(NPopover).length).toBe(2)
        expect(detail[0].vm.$attrs.style).toBe('max-width: min(420px, calc(50vw - 16px)); box-sizing: border-box;')
        const button = tid(w, 'safety-class-comparison-about-button')
        expect(button.attributes('aria-expanded')).toBe('false')
        await button.trigger('click')
        await flushPromises()
        expect(button.attributes('aria-expanded')).toBe('true')
        const about = document.querySelector('[data-testid="safety-class-comparison-about"]')!
        expect(about.getAttribute('id')).toBe(button.attributes('aria-controls'))
        expect(about.closest('.n-popover')!.getAttribute('style'))
            .toContain('max-width: min(480px, calc(50vw - 16px)); box-sizing: border-box;')
        w.unmount()
    })

    // SAFE-69 F-2: below WIDE_LAYOUT_MIN_WIDTH the About text opens inline in the card, so it wraps inside the page.
    it('z9 on a narrow window About this comparison opens inline in the card', async () => {
        try {
            for (const px of [360, 375, 414, 767]) {
                document.body.innerHTML = ''
                ;(window as any).happyDOM.setViewport({ width: px, height: 800 })
                const w = await mounted(V)
                const card = tid(w, 'safety-class-comparison')
                const button = tid(w, 'safety-class-comparison-about-button')
                // NTooltip is built on NPopover: the only popovers left are those of the tooltips.
                expect(w.findAllComponents(NPopover).length).toBe(w.findAllComponents(NTooltip).length)
                expect(button.attributes('aria-expanded')).toBe('false')
                expect(document.querySelector('[data-testid="safety-class-comparison-about"]')).toBeNull()
                await button.trigger('click')
                await flushPromises()
                const about = document.querySelector('[data-testid="safety-class-comparison-about"]')!
                expect(button.attributes('aria-expanded')).toBe('true')
                expect(about.getAttribute('id')).toBe(button.attributes('aria-controls'))
                expect(card.element.contains(about)).toBe(true)
                expect(about.closest('.n-popover')).toBeNull()
                expect(Array.from(about.querySelectorAll('p')).map(p => p.textContent)).toEqual([LIVE_CLASS_TEXT, COMPARISON_NOTE])
                await button.trigger('click')
                await flushPromises()
                expect(document.querySelector('[data-testid="safety-class-comparison-about"]')).toBeNull()
                w.unmount()
            }
        } finally {
            (window as any).happyDOM.setViewport({ width: 1024, height: 768 })
        }
    })
})

// SAFE-82 (F-1 of SAFE-81 report-2): a tap on the class cell keeps its detail open at phone width.
describe('SafetyClassComparison help on a tap (SAFE-82 p3, p5)', () => {
    beforeEach(() => {
        query.mockReset()
        document.body.innerHTML = ''
        ;(window as any).happyDOM.setViewport({ width: 375, height: 800 })
    })
    afterEach(() => {
        vi.useRealTimers()
        ;(window as any).happyDOM.setViewport({ width: 1024, height: 768 })
        document.body.innerHTML = ''
    })

    const DETAIL = 'safety-class-comparison-yours-detail'
    const classSpan = () => document.querySelector('[data-testid="safety-class-comparison-yours"] span:not([data-testid])')!

    it('p3 a tap on the class keeps who recorded it and when open', async () => {
        for (const leaveAfter of [20, 139]) {
            document.body.innerHTML = ''
            const w = await mounted(V)
            vi.useFakeTimers()
            await tap(classSpan(), leaveAfter)
            expect(await sampleShown(() => helpShown(DETAIL)
                && document.querySelector(`[data-testid="${DETAIL}"]`)!.textContent === 'recorded by Jane Roe on 2026-12-01 10:00 UTC',
            300, 3000, 100)).toEqual(Array(28).fill(true))
            w.unmount()
            vi.useRealTimers()
        }
    })

    it('p5 the class detail trigger sits in a help wrapper with a manual tooltip', async () => {
        const w = await mounted(V)
        expect(classSpan().textContent).toBe('Class C')
        expect(classSpan().closest('[data-testid="safety-help-trigger"]')).not.toBeNull()
        const tooltips = w.findAllComponents(NTooltip)
        expect(tooltips.map((t: any) => t.props('trigger'))).toEqual(['manual'])
        w.unmount()
    })
})
