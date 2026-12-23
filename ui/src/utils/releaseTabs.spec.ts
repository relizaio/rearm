// @vitest-environment happy-dom
//
// SAFE-74 t1-t7: the release page's BOM sub-tab names, the ?tab=vex / ?tab=safety mapping, the sub-tab default, and
// the helpers that keep the active tab visible in the outer strip by the strip's own scrollLeft.
// SAFE-93 t8-t10: a reveal asked while the strip has no layout runs once the strip first gets a size.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { h } from 'vue'
import { NTabPane, NTabs } from 'naive-ui'
import { BOM_COMPONENTS_TAB, BomSubTab, bomSubTabFromQuery, cancelStripReveal, defaultBomSubTab, revealTabInStrip, stripScrollDelta } from './releaseTabs'

const routed = (query?: Record<string, any>) => ({ name: 'ReleaseView', query })

function rect (left: number, right: number): DOMRect {
    return { left, right, top: 0, bottom: 20, width: right - left, height: 20, x: left, y: 0, toJSON: () => ({}) } as DOMRect
}

/** happy-dom may not keep scrollLeft writes on an element without layout: give it a plain field. */
function keepScrollLeft (el: Element): void {
    let value = 0
    Object.defineProperty(el, 'scrollLeft', { configurable: true, get: () => value, set: (v: number) => { value = v } })
}

afterEach(() => {
    vi.restoreAllMocks()
    document.body.innerHTML = ''
})

describe('bomSubTabFromQuery', () => {
    it('t1: maps tab=vex and tab=safety on the routed page', () => {
        expect(bomSubTabFromQuery(routed({ tab: 'vex' }))).toBe(BomSubTab.VEX)
        expect(bomSubTabFromQuery(routed({ tab: 'safety' }))).toBe(BomSubTab.SAFETY)
    })

    it('t2: gives null for any other value, an array, an empty or missing value, and no query', () => {
        for (const tab of ['regulatory', 'components', 'bomComponents', 'VEX', ['vex'], '']) {
            expect(bomSubTabFromQuery(routed({ tab })), JSON.stringify(tab)).toBeNull()
        }
        expect(bomSubTabFromQuery(routed({}))).toBeNull()
        expect(bomSubTabFromQuery(routed(undefined))).toBeNull()
        expect(bomSubTabFromQuery(routed({ tab: 'constructor' }))).toBeNull()
        expect(bomSubTabFromQuery(null)).toBeNull()
    })

    it('t3: gives null in an embedded release view and on another route', () => {
        expect(bomSubTabFromQuery(routed({ tab: 'safety' }), 'r1')).toBeNull()
        expect(bomSubTabFromQuery({ name: 'VulnerabilityAnalysis', query: { tab: 'safety' } })).toBeNull()
    })
})

describe('the sub-tab names and default', () => {
    it('t4: HBOM for a hardware release, else SBOM; the enum values are the pane names', () => {
        expect(defaultBomSubTab(true)).toBe('hbomSub')
        expect(defaultBomSubTab(false)).toBe('sbomSub')
        expect(Object.values(BomSubTab)).toEqual(['sbomSub', 'hbomSub', 'vexSub', 'safetySub'])
        expect(BOM_COMPONENTS_TAB).toBe('bomComponents')
    })
})

describe('stripScrollDelta', () => {
    it('t5: the 375 px strip: inside, past the right edge, before the left edge, wider than the strip', () => {
        const container = { left: 66, right: 375 }
        expect(stripScrollDelta(container, { left: 100, right: 200 })).toBe(0)
        expect(stripScrollDelta(container, { left: 500, right: 640 })).toBe(265)
        expect(stripScrollDelta(container, { left: 20, right: 90 })).toBe(-46)
        expect(stripScrollDelta(container, { left: 60, right: 420 })).toBe(-6)
    })
})

describe('revealTabInStrip', () => {
    it('t6: moves only the nav scrollLeft, by the tab name, and ignores a missing tab or root', () => {
        const parent = document.createElement('div')
        keepScrollLeft(parent)
        const root = document.createElement('div')
        root.className = 'n-tabs'
        const nav = document.createElement('div')
        nav.className = 'n-tabs-nav'
        keepScrollLeft(nav)
        const rail = document.createElement('div')
        rail.className = 'n-tabs-rail'
        const tabs: Record<string, HTMLElement> = {}
        for (const name of ['components', 'bomComponents', 'meta']) {
            const wrapper = document.createElement('div')
            wrapper.className = 'n-tabs-tab-wrapper'
            const tab = document.createElement('div')
            tab.className = 'n-tabs-tab'
            tab.setAttribute('data-name', name)
            wrapper.appendChild(tab)
            rail.appendChild(wrapper)
            tabs[name] = tab
        }
        nav.appendChild(rail)
        root.appendChild(nav)
        parent.appendChild(root)
        document.body.appendChild(parent)
        vi.spyOn(nav, 'getBoundingClientRect').mockReturnValue(rect(66, 375))
        vi.spyOn(tabs.bomComponents, 'getBoundingClientRect').mockReturnValue(rect(500, 640))
        const scrollIntoView = vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(() => {})

        revealTabInStrip(root, 'bomComponents')
        expect(nav.scrollLeft).toBe(265)
        revealTabInStrip(root, 'nope')
        expect(nav.scrollLeft).toBe(265)
        revealTabInStrip(null, 'meta')
        expect(nav.scrollLeft).toBe(265)
        expect(scrollIntoView).not.toHaveBeenCalled()
        expect(parent.scrollLeft).toBe(0)
    })

    it('t7: works on a rendered naive segment n-tabs with twelve panes', () => {
        if (typeof (globalThis as any).ResizeObserver === 'undefined') {
            vi.stubGlobal('ResizeObserver', class { observe () {} unobserve () {} disconnect () {} })
        }
        const panes = Array.from({ length: 12 }, (_, i) => h(NTabPane, { name: `p${i}`, tab: `Tab ${i}` }, () => `body ${i}`))
        const wrapper = mount(() => h(NTabs, { type: 'segment', class: 'release-tabs', value: 'p0' }, () => panes),
            { attachTo: document.body })
        const root = wrapper.element as Element
        const nav = Array.from(root.children).find(child => child.classList.contains('n-tabs-nav')) as HTMLElement | undefined
        expect(nav).toBeDefined()
        const tab = Array.from(nav!.querySelectorAll('.n-tabs-tab')).find(el => el.getAttribute('data-name') === 'p11')
        expect(tab).toBeDefined()
        keepScrollLeft(nav!)
        vi.spyOn(nav!, 'getBoundingClientRect').mockReturnValue(rect(66, 375))
        vi.spyOn(tab!, 'getBoundingClientRect').mockReturnValue(rect(700, 790))

        revealTabInStrip(root, 'p11')
        expect(nav!.scrollLeft).toBe(415)
        wrapper.unmount()
    })
})

/** A ResizeObserver stand-in the test fires by hand (happy-dom does no layout). */
class FakeResizeObserver {
    static instances: FakeResizeObserver[] = []
    readonly callback: ResizeObserverCallback
    readonly observed: Element[] = []
    disconnected = false
    constructor (callback: ResizeObserverCallback) {
        this.callback = callback
        FakeResizeObserver.instances.push(this)
    }

    observe (el: Element): void { this.observed.push(el) }
    unobserve (): void {}
    disconnect (): void { this.disconnected = true }
}

function fire (observer: FakeResizeObserver): void {
    observer.callback(observer.observed.map(target => ({ target }) as ResizeObserverEntry), observer as unknown as ResizeObserver)
}

function fireAll (): void {
    FakeResizeObserver.instances.forEach(fire)
}

/** The t6 DOM, with a mutable rect per element so a test can give the strip its size between calls. */
function stripAtZeroSize () {
    const parent = document.createElement('div')
    keepScrollLeft(parent)
    const root = document.createElement('div')
    root.className = 'n-tabs'
    const nav = document.createElement('div')
    nav.className = 'n-tabs-nav'
    keepScrollLeft(nav)
    const rail = document.createElement('div')
    rail.className = 'n-tabs-rail'
    const rects = new Map<Element, DOMRect>()
    const sized = (el: Element) => vi.spyOn(el, 'getBoundingClientRect').mockImplementation(() => rects.get(el) ?? rect(0, 0))
    const tabs: Record<string, HTMLElement> = {}
    for (const name of ['components', 'bomComponents', 'meta']) {
        const wrapper = document.createElement('div')
        wrapper.className = 'n-tabs-tab-wrapper'
        const tab = document.createElement('div')
        tab.className = 'n-tabs-tab'
        tab.setAttribute('data-name', name)
        wrapper.appendChild(tab)
        rail.appendChild(wrapper)
        tabs[name] = tab
        sized(tab)
    }
    sized(nav)
    nav.appendChild(rail)
    root.appendChild(nav)
    parent.appendChild(root)
    document.body.appendChild(parent)
    const setRect = (el: Element, left: number, right: number) => { rects.set(el, rect(left, right)) }
    return { parent, root, nav, tabs, setRect }
}

describe('revealTabInStrip on a strip with no layout yet', () => {
    beforeEach(() => {
        FakeResizeObserver.instances = []
        vi.stubGlobal('ResizeObserver', FakeResizeObserver)
    })

    afterEach(() => {
        vi.unstubAllGlobals()
    })

    it('t8: a reveal asked at zero size runs once the strip gets its size, through one observer on the nav', () => {
        const { parent, root, nav, tabs, setRect } = stripAtZeroSize()
        const scrollIntoView = vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(() => {})

        revealTabInStrip(root, 'bomComponents')
        expect(nav.scrollLeft).toBe(0)

        setRect(nav, 66, 375)
        setRect(tabs.bomComponents, 500, 640)
        fireAll()
        expect(nav.scrollLeft).toBe(265)
        fireAll()
        expect(nav.scrollLeft).toBe(265)

        expect(FakeResizeObserver.instances).toHaveLength(1)
        expect(FakeResizeObserver.instances[0].observed).toEqual([nav])
        expect(FakeResizeObserver.instances[0].disconnected).toBe(true)
        expect(scrollIntoView).not.toHaveBeenCalled()
        expect(parent.scrollLeft).toBe(0)
    })

    it('t9: the tab asked last wins, and a reveal with layout drops the pending one', () => {
        const first = stripAtZeroSize()
        revealTabInStrip(first.root, 'bomComponents')
        revealTabInStrip(first.root, 'meta')
        first.setRect(first.nav, 66, 375)
        first.setRect(first.tabs.meta, 700, 790)
        fireAll()
        expect(FakeResizeObserver.instances).toHaveLength(1)
        expect(first.nav.scrollLeft).toBe(415)

        document.body.innerHTML = ''
        FakeResizeObserver.instances = []
        const second = stripAtZeroSize()
        revealTabInStrip(second.root, 'bomComponents')
        second.setRect(second.nav, 66, 375)
        second.setRect(second.tabs.bomComponents, 500, 640)
        second.setRect(second.tabs.components, 70, 160)
        revealTabInStrip(second.root, 'components')
        expect(FakeResizeObserver.instances).toHaveLength(1)
        expect(FakeResizeObserver.instances[0].disconnected).toBe(true)
        expect(second.nav.scrollLeft).toBe(0)
        fire(FakeResizeObserver.instances[0])
        expect(second.nav.scrollLeft).toBe(0)
    })

    it('t10: cancel, a null or nav-less root, no ResizeObserver global, and a fire while still at zero size', () => {
        const cancelled = stripAtZeroSize()
        revealTabInStrip(cancelled.root, 'bomComponents')
        cancelStripReveal(cancelled.root)
        expect(FakeResizeObserver.instances[0].disconnected).toBe(true)
        cancelled.setRect(cancelled.nav, 66, 375)
        cancelled.setRect(cancelled.tabs.bomComponents, 500, 640)
        fireAll()
        expect(cancelled.nav.scrollLeft).toBe(0)

        expect(() => cancelStripReveal(null)).not.toThrow()
        expect(() => cancelStripReveal(undefined)).not.toThrow()
        expect(() => cancelStripReveal(document.createElement('div'))).not.toThrow()

        document.body.innerHTML = ''
        FakeResizeObserver.instances = []
        vi.stubGlobal('ResizeObserver', undefined)
        const bare = stripAtZeroSize()
        expect(() => revealTabInStrip(bare.root, 'bomComponents')).not.toThrow()
        expect(FakeResizeObserver.instances).toHaveLength(0)
        expect(bare.nav.scrollLeft).toBe(0)

        document.body.innerHTML = ''
        vi.stubGlobal('ResizeObserver', FakeResizeObserver)
        const late = stripAtZeroSize()
        revealTabInStrip(late.root, 'bomComponents')
        fireAll()
        expect(FakeResizeObserver.instances[0].disconnected).toBe(false)
        expect(late.nav.scrollLeft).toBe(0)
        late.setRect(late.nav, 66, 375)
        late.setRect(late.tabs.bomComponents, 500, 640)
        fireAll()
        expect(late.nav.scrollLeft).toBe(265)
        expect(FakeResizeObserver.instances[0].disconnected).toBe(true)
    })
})
