// @vitest-environment happy-dom
//
// FDAW-362 round 3: useTabsActiveInView asks naive to scroll the active tab into view again once the strip's scroll box
// has a width, and again while the box or the row of tabs still changes, until a person moves the strip. happy-dom
// lays nothing out and its ResizeObserver never reports, so the observer is a fake driven by hand with the widths of
// FDAW-412 report-1 (box 0 -> 731 -> 663 at 800 px, row 1637 / 1676).
// FDAW-423: on the same resizes it also asks naive to re-place the line bar (syncBarPosition), armed or not.
// FDAW-409 round 4: on the same resizes it fires a scroll event on the box, so naive re-derives its scroll buttons (T-2),
// and it settles again when a transition or animation of an element that holds the strip ends or is cancelled (T-3).
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, shallowRef } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NTabPane, NTabs } from 'naive-ui'
import { TABS_USER_SCROLL_EVENTS, useTabsActiveInView } from './useTabsActiveInView'
import type { TabsScrollInst } from './useTabsActiveInView'

type Entry = { target: Element, contentRect: { width: number } }

class FakeResizeObserver {
    static all: FakeResizeObserver[] = []
    observed: Element[] = []
    disconnected = false
    constructor (private readonly cb: (entries: Entry[]) => void) {
        FakeResizeObserver.all.push(this)
    }
    observe (el: Element) { this.observed.push(el) }
    unobserve () {}
    disconnect () { this.disconnected = true }
    report (target: Element, width: number) { this.cb([{ target, contentRect: { width } }]) }
}

/** The parts of naive 2.45.3's line strip the composable reads: root > nav > scroll wrapper > box > content > row > tab. */
function strip () {
    const root = document.createElement('div')
    root.className = 'n-tabs'
    root.innerHTML = '<div class="n-tabs-nav"><div class="n-tabs-nav-scroll-wrapper"><div class="v-x-scroll">'
        + '<div class="n-tabs-nav-scroll-content"><div class="n-tabs-wrapper">'
        + '<div class="n-tabs-tab" data-name="components">Components</div>'
        + '</div></div></div></div></div><div class="n-tabs-pane-wrapper"><input class="pane-input"></div>'
    document.body.appendChild(root)
    return {
        root,
        box: root.querySelector('.v-x-scroll') as Element,
        row: root.querySelector('.n-tabs-wrapper') as Element,
        tab: root.querySelector('.n-tabs-tab') as Element,
        paneInput: root.querySelector('.pane-input') as Element,
    }
}

function host () {
    const tabs = shallowRef<TabsScrollInst | null>(null)
    const value = shallowRef('components')
    const w = mount(defineComponent({
        setup () {
            useTabsActiveInView(tabs, value)
            return () => h('div')
        },
    }))
    return { tabs, value, w }
}

async function attached () {
    const t = host()
    const s = strip()
    const scrollToCurrentTab = vi.fn()
    const syncBarPosition = vi.fn()
    t.tabs.value = { $el: s.root, scrollToCurrentTab, syncBarPosition }
    await nextTick()
    const ro = FakeResizeObserver.all.find(o => o.observed.includes(s.box)) as FakeResizeObserver
    return { ...t, ...s, scrollToCurrentTab, syncBarPosition, ro }
}

describe('useTabsActiveInView (FDAW-362 round 3)', () => {
    beforeEach(() => {
        FakeResizeObserver.all = []
        vi.stubGlobal('ResizeObserver', FakeResizeObserver)
    })
    afterEach(() => {
        vi.unstubAllGlobals()
        document.body.innerHTML = ''
    })

    it('observes the scroll box and the row of tabs of the strip it is given, and scrolls nothing yet', async () => {
        const t = await attached()
        expect(t.ro).toBeDefined()
        expect(t.ro.observed).toEqual([t.box, t.row])
        expect(t.scrollToCurrentTab).not.toHaveBeenCalled()
        t.w.unmount()
    })

    it('waits while the box is 0 px wide (a row report alone does nothing), then scrolls on its first width', async () => {
        const t = await attached()
        t.value.value = 'regulatory'
        await nextTick()
        t.ro.report(t.box, 0)
        t.ro.report(t.row, 1676)
        expect(t.scrollToCurrentTab).not.toHaveBeenCalled()
        t.ro.report(t.box, 663)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
        t.w.unmount()
    })

    it('scrolls again when the box narrows for the scroll buttons and when the row of tabs grows', async () => {
        const t = await attached()
        t.value.value = 'vex'
        await nextTick()
        t.ro.report(t.box, 731)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
        t.ro.report(t.box, 663)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(2)
        t.ro.report(t.row, 1637)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(3)
        t.w.unmount()
    })

    for (const type of TABS_USER_SCROLL_EVENTS) {
        it(`a ${type} in the strip stops it until the next value change`, async () => {
            const t = await attached()
            t.ro.report(t.box, 663)
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
            t.tab.dispatchEvent(new Event(type, { bubbles: true }))
            t.ro.report(t.box, 595)
            t.ro.report(t.row, 1700)
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
            t.value.value = 'vex'
            await nextTick()
            t.ro.report(t.box, 663)
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(2)
            t.w.unmount()
        })
    }

    it('input in a pane, outside the strip\'s nav, does not stop it', async () => {
        const t = await attached()
        t.paneInput.dispatchEvent(new Event('keydown', { bubbles: true }))
        t.paneInput.dispatchEvent(new Event('pointerdown', { bubbles: true }))
        t.ro.report(t.box, 663)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
        t.w.unmount()
    })

    it('lets go of a strip that is replaced, removed or unmounted', async () => {
        const t = await attached()
        const s2 = strip()
        const second = vi.fn()
        t.tabs.value = { $el: s2.root, scrollToCurrentTab: second }
        await nextTick()
        expect(t.ro.disconnected).toBe(true)
        const ro2 = FakeResizeObserver.all.find(o => o.observed.includes(s2.box)) as FakeResizeObserver
        expect(ro2.observed).toEqual([s2.box, s2.row])
        ro2.report(s2.box, 663)
        expect(second).toHaveBeenCalledTimes(1)
        expect(t.scrollToCurrentTab).not.toHaveBeenCalled()
        t.tabs.value = null
        await nextTick()
        expect(ro2.disconnected).toBe(true)
        t.tabs.value = { $el: strip().root, scrollToCurrentTab: vi.fn() }
        await nextTick()
        const ro3 = FakeResizeObserver.all[FakeResizeObserver.all.length - 1]
        expect(ro3.disconnected).toBe(false)
        t.w.unmount()
        expect(ro3.disconnected).toBe(true)
    })

    it('does nothing for an element that is not a line strip, or without a ResizeObserver', async () => {
        const a = host()
        const segmentLike = document.createElement('div')
        segmentLike.innerHTML = '<div class="n-tabs-nav"><div class="n-tabs-rail"></div></div>'
        a.tabs.value = { $el: segmentLike, scrollToCurrentTab: vi.fn() }
        await nextTick()
        expect(FakeResizeObserver.all).toHaveLength(0)
        a.w.unmount()

        vi.stubGlobal('ResizeObserver', undefined)
        const b = host()
        b.tabs.value = { $el: strip().root, scrollToCurrentTab: vi.fn() }
        await nextTick()
        expect(FakeResizeObserver.all).toHaveLength(0)
        b.w.unmount()
    })

    it('naive 2.45.3\'s line strip has what it reads: scrollToCurrentTab, the scroll box and the row of tabs', async () => {
        // A callback ref hands the composable a thin wrapper over the real instance, so the test counts the calls and
        // each call still runs naive's own scrollToCurrentTab (a no-op here: happy-dom's rects are all 0).
        const tabs = shallowRef<TabsScrollInst | null>(null)
        let naive: any = null
        let calls = 0
        const setTabs = (inst: any) => {
            naive = inst
            tabs.value = inst ? { $el: inst.$el, scrollToCurrentTab: () => { calls++; inst.scrollToCurrentTab() } } : null
        }
        const w = mount(defineComponent({
            setup () {
                useTabsActiveInView(tabs, shallowRef('b'))
                return () => h(NTabs, { ref: setTabs, type: 'line', showScrollButton: true, value: 'b' }, () => [
                    h(NTabPane, { name: 'a', tab: 'A' }, () => h('div', 'A')),
                    h(NTabPane, { name: 'b', tab: 'B' }, () => h('div', 'B')),
                ])
            },
        }), { attachTo: document.body })
        await flushPromises()
        try {
            expect(typeof naive.scrollToCurrentTab).toBe('function')
            const box = (naive.$el as Element).querySelector('.n-tabs-nav .n-tabs-nav-scroll-wrapper .v-x-scroll')
            const row = box?.querySelector('.n-tabs-wrapper')
            expect(box).not.toBeNull()
            expect(row?.querySelectorAll('.n-tabs-tab[data-name]')).toHaveLength(2)
            const ro = FakeResizeObserver.all.find(o => o.observed.includes(box as Element)) as FakeResizeObserver
            expect(ro.observed).toEqual([box, row])
            ro.report(box as Element, 663)
            expect(calls).toBe(1)
        } finally {
            w.unmount()
        }
    })

    it('FDAW-423: re-places the line bar on every box or row resize once the box has a width', async () => {
        const t = await attached()
        t.ro.report(t.box, 0)
        t.ro.report(t.row, 1676)
        expect(t.syncBarPosition).not.toHaveBeenCalled()
        t.ro.report(t.box, 663)
        expect(t.syncBarPosition).toHaveBeenCalledTimes(1)
        t.ro.report(t.row, 1739)
        expect(t.syncBarPosition).toHaveBeenCalledTimes(2)
        t.ro.report(t.box, 653)
        expect(t.syncBarPosition).toHaveBeenCalledTimes(3)
        t.w.unmount()
    })

    for (const type of TABS_USER_SCROLL_EVENTS) {
        it(`FDAW-423: after a ${type} in the strip the bar still follows a tab that joins before it, without a scroll`, async () => {
            const t = await attached()
            t.ro.report(t.box, 663)
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
            expect(t.syncBarPosition).toHaveBeenCalledTimes(1)
            t.tab.dispatchEvent(new Event(type, { bubbles: true }))
            t.ro.report(t.row, 1739)
            expect(t.syncBarPosition).toHaveBeenCalledTimes(2)
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
            t.w.unmount()
        })
    }

    it('FDAW-423: a strip whose instance has no syncBarPosition still scrolls', async () => {
        const t = host()
        const s = strip()
        const scrollToCurrentTab = vi.fn()
        t.tabs.value = { $el: s.root, scrollToCurrentTab }
        await nextTick()
        const ro = FakeResizeObserver.all.find(o => o.observed.includes(s.box)) as FakeResizeObserver
        expect(() => ro.report(s.box, 663)).not.toThrow()
        expect(scrollToCurrentTab).toHaveBeenCalledTimes(1)
        t.w.unmount()
    })

    it('FDAW-423: naive 2.45.3\'s real syncBarPosition copies the active tab\'s offsetLeft into the bar inside the row when the row reports', async () => {
        // The composable gets the real instance, so naive's own syncBarPosition writes the bar. happy-dom has no layout,
        // so the Regulatory tab's offsets are defined by hand: 1466 px before Support joins, 1529 px after (FDAW-421, 800 px).
        const tabs = shallowRef<TabsScrollInst | null>(null)
        const setTabs = (inst: any) => { tabs.value = inst }
        const w = mount(defineComponent({
            setup () {
                useTabsActiveInView(tabs, shallowRef('regulatory'))
                return () => h(NTabs, { ref: setTabs, type: 'line', showScrollButton: true, value: 'regulatory' }, () => [
                    h(NTabPane, { name: 'tea', tab: 'TEA' }, () => h('div', 'T')),
                    h(NTabPane, { name: 'regulatory', tab: 'Regulatory' }, () => h('div', 'R')),
                ])
            },
        }), { attachTo: document.body })
        await flushPromises()
        try {
            expect(typeof (tabs.value as any).syncBarPosition).toBe('function')
            const box = ((tabs.value as any).$el as Element).querySelector('.n-tabs-nav .n-tabs-nav-scroll-wrapper .v-x-scroll') as Element
            const row = box.querySelector('.n-tabs-wrapper') as Element
            const tab = row.querySelector('.n-tabs-tab[data-name="regulatory"]') as HTMLElement
            const bar = row.querySelector('.n-tabs-bar') as HTMLElement
            expect(tab).not.toBeNull()
            expect(bar).not.toBeNull()
            let left = 1466
            Object.defineProperty(tab, 'offsetLeft', { configurable: true, get: () => left })
            Object.defineProperty(tab, 'offsetWidth', { configurable: true, get: () => 76 })
            const ro = FakeResizeObserver.all.find(o => o.observed.includes(box)) as FakeResizeObserver
            ro.report(box, 663)
            expect(bar.style.left).toBe('1466px')
            expect(bar.style.maxWidth).toBe('76px')
            box.dispatchEvent(new Event('wheel', { bubbles: true }))
            left = 1529
            expect(bar.style.left).toBe('1466px')
            ro.report(row, 1739)
            expect(bar.style.left).toBe('1529px')
        } finally {
            w.unmount()
        }
    })

    it('FDAW-409 r4 (T-2): fires a scroll event on the box on every box or row resize once the box has a width, armed or not', async () => {
        const t = await attached()
        const scrolls = vi.fn()
        t.box.addEventListener('scroll', scrolls)
        t.ro.report(t.box, 0)
        t.ro.report(t.row, 212)
        expect(scrolls).not.toHaveBeenCalled()
        t.ro.report(t.box, 170)
        expect(scrolls).toHaveBeenCalledTimes(1)
        t.ro.report(t.row, 290)
        expect(scrolls).toHaveBeenCalledTimes(2)
        t.tab.dispatchEvent(new Event('wheel', { bubbles: true }))
        t.ro.report(t.row, 300)
        expect(scrolls).toHaveBeenCalledTimes(3)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(2)
        t.w.unmount()
    })

    it('FDAW-409 r4 (T-2): naive 2.45.3 shows its two scroll buttons when a tab joins after the strip has its width', async () => {
        // The product page strip (tester run 2): Latest and Feature Sets fit the 170 px root, then Submissions joins and the
        // row is 290 px. happy-dom has no layout, so the box's widths are defined by hand; naive reads them in its own
        // scroll handler (Tabs.mjs 478-512) and renders its buttons only while isOverflow is true.
        const tabs = shallowRef<TabsScrollInst | null>(null)
        const setTabs = (inst: any) => { tabs.value = inst }
        const offered = shallowRef(false)
        const w = mount(defineComponent({
            setup () {
                useTabsActiveInView(tabs, shallowRef('branches'))
                return () => h(NTabs, { ref: setTabs, type: 'line', showScrollButton: true, value: 'branches' }, () => [
                    h(NTabPane, { name: 'latest', tab: 'Latest' }, () => h('div', 'L')),
                    h(NTabPane, { name: 'branches', tab: 'Feature Sets' }, () => h('div', 'B')),
                    ...(offered.value ? [h(NTabPane, { name: 'submissions', tab: 'Submissions' }, () => h('div', 'S'))] : []),
                ])
            },
        }), { attachTo: document.body })
        await flushPromises()
        try {
            const root = (tabs.value as any).$el as Element
            const box = root.querySelector('.n-tabs-nav .n-tabs-nav-scroll-wrapper .v-x-scroll') as HTMLElement
            const row = box.querySelector('.n-tabs-wrapper') as Element
            let scrollWidth = 170
            Object.defineProperty(box, 'offsetWidth', { configurable: true, get: () => 170 })
            Object.defineProperty(box, 'scrollWidth', { configurable: true, get: () => scrollWidth })
            const ro = FakeResizeObserver.all.find(o => o.observed.includes(box)) as FakeResizeObserver
            ro.report(box, 170)
            await nextTick()
            expect(root.querySelectorAll('.n-tabs-scroll-button')).toHaveLength(0)
            offered.value = true
            scrollWidth = 290
            await flushPromises()
            ro.report(row, 290)
            // naive's handleScroll is lodash's throttle of 64 ms: a second scroll inside the window runs on its trailing edge
            await new Promise((resolve) => setTimeout(resolve, 100))
            await flushPromises()
            expect(root.querySelectorAll('.n-tabs-scroll-button')).toHaveLength(2)
        } finally {
            w.unmount()
        }
    })

    for (const type of ['transitionend', 'transitioncancel', 'animationend', 'animationcancel']) {
        it(`FDAW-409 r4 (T-3): a ${type} on an element that holds the strip settles it again`, async () => {
            const t = await attached()
            const modal = document.createElement('div')
            document.body.appendChild(modal)
            modal.appendChild(t.root)
            t.ro.report(t.box, 596)
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
            modal.dispatchEvent(new Event(type, { bubbles: true }))
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(2)
            expect(t.syncBarPosition).toHaveBeenCalledTimes(2)
            // inside the strip (a tab's own colour transition) or beside it (the modal's mask): nothing
            t.tab.dispatchEvent(new Event(type, { bubbles: true }))
            const mask = document.createElement('div')
            document.body.appendChild(mask)
            mask.dispatchEvent(new Event(type, { bubbles: true }))
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(2)
            t.w.unmount()
            modal.dispatchEvent(new Event(type, { bubbles: true }))
            expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(2)
        })
    }

    it('FDAW-409 r4 (T-3): before the box has a width, or after a person moved the strip, a transition end does not scroll', async () => {
        const t = await attached()
        const modal = document.createElement('div')
        document.body.appendChild(modal)
        modal.appendChild(t.root)
        modal.dispatchEvent(new Event('transitionend', { bubbles: true }))
        expect(t.scrollToCurrentTab).not.toHaveBeenCalled()
        t.ro.report(t.box, 254)
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
        t.tab.dispatchEvent(new Event('pointerdown', { bubbles: true }))
        modal.dispatchEvent(new Event('transitionend', { bubbles: true }))
        expect(t.scrollToCurrentTab).toHaveBeenCalledTimes(1)
        expect(t.syncBarPosition).toHaveBeenCalledTimes(2)
        t.w.unmount()
    })
})
