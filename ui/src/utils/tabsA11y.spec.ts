// @vitest-environment happy-dom
//
// FDAW-410: v-tabs-a11y puts the WAI-ARIA tabs pattern (manual activation) on naive n-tabs: roles, aria-selected, a
// roving tabindex, Arrow/Home/End to move focus and Enter/Space to select. Pinned on naive's rendering, then on every
// n-tabs in ui/src carrying the directive as its last attribute.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, ref, withDirectives } from 'vue'
import { mount, VueWrapper } from '@vue/test-utils'
import { NTab, NTabPane, NTabs } from 'naive-ui'
import { readdirSync, readFileSync, statSync } from 'fs'
import { join, relative, resolve } from 'path'
import { vTabsA11y } from './tabsA11y'

const LABELS: Array<[string, string]> = [['one', 'One'], ['two', 'Two'], ['three', 'Three'], ['four', 'Four']]

/**
 * @vue/test-utils stubs Transition and TransitionGroup by default. An animated NTabs would then render its panes inside
 * a <transition-group-stub> element; naive's TransitionGroup has no tag, so in a browser they are the pane wrapper's own
 * children. Mount with the real components.
 */
const GLOBAL = { stubs: { transition: false, 'transition-group': false } }

interface Opts { type?: 'line' | 'segment', controlled?: boolean, disabled?: string, nested?: 'directive' | 'bare' }

let mounted: VueWrapper | null = null
afterEach(() => {
    mounted?.unmount()
    mounted = null
    document.body.innerHTML = ''
})

/** Lets naive re-render and the directive's MutationObserver deliver. */
async function settle () {
    await nextTick()
    await new Promise(r => setTimeout(r, 0))
    await nextTick()
}

function mountStrip (opts: Opts = {}) {
    const picked = vi.fn()
    const tab = ref('one')
    const inner = () => {
        const strip = h(NTabs, { type: 'line', defaultValue: 'x', 'data-testid': 'inner' }, () => [
            h(NTabPane, { name: 'x', tab: 'X' }, () => h('div', 'X pane')),
            h(NTabPane, { name: 'y', tab: 'Y' }, () => h('div', 'Y pane')),
        ])
        return opts.nested === 'bare' ? strip : withDirectives(strip, [[vTabsA11y]])
    }
    // Built inside the render function, so a controlled strip gets the new value on every render.
    const value = () => opts.controlled === false
        ? { defaultValue: 'one', 'onUpdate:value': (v: string) => picked(v) }
        : { value: tab.value, 'onUpdate:value': (v: string) => { picked(v); tab.value = v } }
    const Host = defineComponent({
        setup: () => () => withDirectives(h(NTabs, { type: opts.type ?? 'line', animated: true, 'data-testid': 'outer', ...value() },
            () => LABELS.map(([name, label]) => h(NTabPane, { key: name, name, tab: label, disabled: name === opts.disabled },
                () => (opts.nested && name === 'one') ? inner() : h('div', `${label} pane`)))), [[vTabsA11y]]),
    })
    mounted = mount(Host, { attachTo: document.body, global: GLOBAL })
    return { tab, picked }
}

/**
 * A strip of <n-tab> children and no panes, uncontrolled. naive's NTabs root reads the value only to pick panes, so a
 * pick re-renders the Tab components and never the root (naive-ui 2.45.3 Tabs.mjs 859-864): the directive's updated
 * hook does not run. rootUpdates counts the root's re-renders.
 */
function mountTabBar () {
    const picked = vi.fn()
    const rootUpdates = vi.fn()
    const Host = defineComponent({
        setup: () => () => withDirectives(h(NTabs, {
            type: 'line', defaultValue: 'one', 'data-testid': 'bar',
            'onUpdate:value': (v: string) => picked(v), onVnodeUpdated: rootUpdates,
        }, () => LABELS.map(([name, label]) => h(NTab, { key: name, name, tab: label }))), [[vTabsA11y]]),
    })
    mounted = mount(Host, { attachTo: document.body, global: GLOBAL })
    return { picked, rootUpdates }
}

function root (testid: string): HTMLElement {
    return document.querySelector(`[data-testid="${testid}"]`) as HTMLElement
}

/** The strip's own tabs, found as the directive must: under the root's direct nav child. */
function tabsOf (el: HTMLElement): HTMLElement[] {
    const nav = Array.from(el.children).find(c => c.classList.contains('n-tabs-nav')) as HTMLElement
    return Array.from(nav.querySelectorAll<HTMLElement>('.n-tabs-tab[data-name]'))
}

function press (el: HTMLElement, key: string, init: KeyboardEventInit = {}): KeyboardEvent {
    const e = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...init })
    el.dispatchEvent(e)
    return e
}

const attr = (els: HTMLElement[], name: string) => els.map(e => e.getAttribute(name))

/** A tab id without its "-tab-<index>" end: the same for every tab of one strip. */
const stem = (t: HTMLElement) => t.id.replace(/-tab-\d+$/, '')

describe('v-tabs-a11y on naive n-tabs (FDAW-410)', () => {
    it.each(['line', 'segment'] as const)('a %s strip is a tablist of tabs with one selected tab and its panel', async (type) => {
        mountStrip({ type })
        await settle()
        const tabs = tabsOf(root('outer'))
        expect(tabs.map(t => t.dataset.name)).toEqual(['one', 'two', 'three', 'four'])
        const lists = root('outer').querySelectorAll('[role="tablist"]')
        expect(lists).toHaveLength(1)
        expect(tabs.every(t => t.parentElement?.parentElement === lists[0])).toBe(true)
        expect(lists[0].getAttribute('aria-orientation')).toBe('horizontal')
        expect(attr(tabs, 'role')).toEqual(['tab', 'tab', 'tab', 'tab'])
        expect(attr(tabs, 'aria-selected')).toEqual(['true', 'false', 'false', 'false'])
        expect(attr(tabs, 'tabindex')).toEqual(['0', '-1', '-1', '-1'])
        expect(new Set(tabs.map(t => t.id)).size).toBe(4)
        const panel = root('outer').querySelector('[role="tabpanel"][aria-labelledby]') as HTMLElement
        expect(panel.textContent).toContain('One pane')
        expect(panel.getAttribute('aria-labelledby')).toBe(tabs[0].id)
        expect(tabs[0].getAttribute('aria-controls')).toBe(panel.id)
        expect(attr(tabs.slice(1), 'aria-controls')).toEqual([null, null, null])
    })

    it('arrows, Home and End move focus, wrap at the ends and select nothing', async () => {
        const { tab, picked } = mountStrip()
        await settle()
        const tabs = tabsOf(root('outer'))
        tabs[0].focus()
        expect(document.activeElement).toBe(tabs[0])
        expect(press(tabs[0], 'ArrowRight').defaultPrevented).toBe(true)
        expect(document.activeElement).toBe(tabs[1])
        press(tabs[1], 'ArrowRight')
        press(tabs[2], 'ArrowRight')
        expect(document.activeElement).toBe(tabs[3])
        press(tabs[3], 'ArrowRight')
        expect(document.activeElement).toBe(tabs[0])
        press(tabs[0], 'ArrowLeft')
        expect(document.activeElement).toBe(tabs[3])
        press(tabs[3], 'Home')
        expect(document.activeElement).toBe(tabs[0])
        press(tabs[0], 'End')
        expect(document.activeElement).toBe(tabs[3])
        expect(press(tabs[3], 'a').defaultPrevented).toBe(false)
        await settle()
        expect(picked).not.toHaveBeenCalled()
        expect(tab.value).toBe('one')
        expect(attr(tabs, 'aria-selected')).toEqual(['true', 'false', 'false', 'false'])
    })

    it.each(['Enter', ' '])('%j selects the focused tab through naive and moves selection, tabindex and panel', async (key) => {
        const { tab, picked } = mountStrip()
        await settle()
        const tabs = tabsOf(root('outer'))
        tabs[0].focus()
        press(tabs[0], 'ArrowRight')
        press(tabs[1], 'ArrowRight')
        expect(press(tabs[2], key).defaultPrevented).toBe(true)
        await settle()
        expect(picked).toHaveBeenCalledTimes(1)
        expect(picked).toHaveBeenCalledWith('three')
        expect(tab.value).toBe('three')
        const now = tabsOf(root('outer'))
        expect(now[2]).toBe(tabs[2])
        expect(document.activeElement).toBe(tabs[2])
        expect(attr(now, 'aria-selected')).toEqual(['false', 'false', 'true', 'false'])
        expect(attr(now, 'tabindex')).toEqual(['-1', '-1', '0', '-1'])
        const panel = root('outer').querySelector('[role="tabpanel"][aria-labelledby]') as HTMLElement
        expect(panel.textContent).toContain('Three pane')
        expect(panel.getAttribute('aria-labelledby')).toBe(now[2].id)
        expect(now[2].getAttribute('aria-controls')).toBe(panel.id)
    })

    it('a key another handler already took, or one with Alt, Ctrl or Meta held, is left alone', async () => {
        const { picked } = mountStrip()
        await settle()
        const tabs = tabsOf(root('outer'))
        tabs[0].focus()
        for (const held of [{ altKey: true }, { ctrlKey: true }, { metaKey: true }]) {
            expect(press(tabs[0], 'End', held).defaultPrevented).toBe(false)
            expect(document.activeElement).toBe(tabs[0])
        }
        tabs[0].addEventListener('keydown', e => e.preventDefault(), { once: true })
        press(tabs[0], 'End')
        expect(document.activeElement).toBe(tabs[0])
        press(tabs[0], 'End')
        expect(document.activeElement).toBe(tabs[3])
        await settle()
        expect(picked).not.toHaveBeenCalled()
    })

    it('an uncontrolled strip with panes is kept current when naive re-renders its root', async () => {
        const { picked } = mountStrip({ controlled: false })
        await settle()
        const tabs = tabsOf(root('outer'))
        tabs[0].focus()
        press(tabs[0], 'ArrowRight')
        press(tabs[1], 'Enter')
        await settle()
        expect(picked).toHaveBeenCalledWith('two')
        expect(attr(tabsOf(root('outer')), 'aria-selected')).toEqual(['false', 'true', 'false', 'false'])
        expect(attr(tabsOf(root('outer')), 'tabindex')).toEqual(['-1', '0', '-1', '-1'])
    })

    it('a strip of n-tab children, whose root never re-renders on a pick, is kept current by the MutationObserver', async () => {
        const { picked, rootUpdates } = mountTabBar()
        await settle()
        const tabs = tabsOf(root('bar'))
        expect(tabs.map(t => t.dataset.name)).toEqual(['one', 'two', 'three', 'four'])
        expect(attr(tabs, 'aria-selected')).toEqual(['true', 'false', 'false', 'false'])
        rootUpdates.mockClear()
        tabs[0].focus()
        press(tabs[0], 'ArrowRight')
        press(tabs[1], 'Enter')
        await settle()
        expect(picked).toHaveBeenCalledWith('two')
        // naive moved its active class on the tab elements without re-rendering the NTabs root, so the directive's
        // updated hook did not run: only the observer can have moved the attributes below.
        expect(attr(tabs, 'class').map(c => (c ?? '').split(/\s+/).includes('n-tabs-tab--active')))
            .toEqual([false, true, false, false])
        expect(rootUpdates).not.toHaveBeenCalled()
        expect(attr(tabsOf(root('bar')), 'aria-selected')).toEqual(['false', 'true', 'false', 'false'])
        expect(attr(tabsOf(root('bar')), 'tabindex')).toEqual(['-1', '0', '-1', '-1'])
    })

    it('a disabled tab is marked and skipped by the arrows', async () => {
        const { picked } = mountStrip({ disabled: 'two' })
        await settle()
        const tabs = tabsOf(root('outer'))
        expect(attr(tabs, 'aria-disabled')).toEqual([null, 'true', null, null])
        tabs[0].focus()
        press(tabs[0], 'ArrowRight')
        expect(document.activeElement).toBe(tabs[2])
        press(tabs[2], 'ArrowLeft')
        expect(document.activeElement).toBe(tabs[0])
        await settle()
        expect(picked).not.toHaveBeenCalled()
    })

    it('a strip nested in a pane is its own tablist: its own ids and tabindex, and each strip\'s keys stay on its own tabs', async () => {
        const { tab, picked } = mountStrip({ nested: 'directive' })
        await settle()
        const outer = tabsOf(root('outer'))
        const inner = tabsOf(root('inner'))
        expect(outer.map(t => t.dataset.name)).toEqual(['one', 'two', 'three', 'four'])
        expect(inner.map(t => t.dataset.name)).toEqual(['x', 'y'])
        expect(root('outer').querySelectorAll('[role="tablist"]')).toHaveLength(2)
        // Each strip numbers its own tabs from 0 under one stem of its own.
        expect(outer.map(t => t.id.slice(stem(t).length))).toEqual(['-tab-0', '-tab-1', '-tab-2', '-tab-3'])
        expect(inner.map(t => t.id.slice(stem(t).length))).toEqual(['-tab-0', '-tab-1'])
        expect(new Set(outer.map(stem)).size).toBe(1)
        expect(new Set(inner.map(stem)).size).toBe(1)
        expect(stem(inner[0])).not.toBe(stem(outer[0]))
        expect(attr(inner, 'aria-selected')).toEqual(['true', 'false'])
        expect(attr(inner, 'tabindex')).toEqual(['0', '-1'])
        // The outer strip's keys move among its own four tabs only, never into the inner strip.
        outer[0].focus()
        press(outer[0], 'End')
        expect(document.activeElement).toBe(outer[3])
        press(outer[3], 'ArrowRight')
        expect(document.activeElement).toBe(outer[0])
        press(outer[0], 'ArrowLeft')
        expect(document.activeElement).toBe(outer[3])
        // The inner strip's keys move and select inside it only.
        inner[0].focus()
        press(inner[0], 'ArrowRight')
        expect(document.activeElement).toBe(inner[1])
        press(inner[1], 'Enter')
        await settle()
        expect(attr(tabsOf(root('inner')), 'aria-selected')).toEqual(['false', 'true'])
        expect(attr(tabsOf(root('inner')), 'tabindex')).toEqual(['-1', '0'])
        expect(picked).not.toHaveBeenCalled()
        expect(tab.value).toBe('one')
        expect(attr(outer, 'aria-selected')).toEqual(['true', 'false', 'false', 'false'])
        expect(attr(outer, 'tabindex')).toEqual(['0', '-1', '-1', '-1'])
    })

    it('keys on a tab that is not this strip\'s own never move or select in this strip', async () => {
        const { tab, picked } = mountStrip({ nested: 'bare' })
        await settle()
        const outer = tabsOf(root('outer'))
        const inner = tabsOf(root('inner'))
        expect(inner.map(t => t.dataset.name)).toEqual(['x', 'y'])
        expect(attr(inner, 'role')).toEqual([null, null])
        outer[0].focus()
        for (const key of ['ArrowRight', 'ArrowLeft', 'Home', 'End', 'Enter', ' ']) {
            expect(press(inner[0], key).defaultPrevented).toBe(false)
            expect(document.activeElement).toBe(outer[0])
        }
        await settle()
        expect(picked).not.toHaveBeenCalled()
        expect(tab.value).toBe('one')
        expect(attr(outer, 'aria-selected')).toEqual(['true', 'false', 'false', 'false'])
        expect(attr(tabsOf(root('inner')), 'aria-selected')).toEqual([null, null])
    })
})

const SRC = resolve(__dirname, '..')

// FDAW-489 E (FDAW-445), 4.5 items 12-14: after an arrow, Home or End moves focus, the focused tab is scrolled into
// view with 'nearest' on both axes, once and after it has focus; Enter and Space scroll nothing; a DOM without
// scrollIntoView still moves focus.
describe('v-tabs-a11y scrolls the tab a key focuses into view (FDAW-445)', () => {
    /** Gives each tab its own scrollIntoView spy that records the element holding focus when it is called. */
    function spyScroll (tabs: HTMLElement[]) {
        const focusedAtCall: Array<Element | null> = []
        const spies = tabs.map(t => {
            const spy = vi.fn(() => { focusedAtCall.push(document.activeElement) })
            Object.defineProperty(t, 'scrollIntoView', { configurable: true, value: spy })
            return spy
        })
        return { spies, focusedAtCall }
    }

    it.each([
        ['ArrowRight', 0, 1],
        ['ArrowLeft', 0, 3],
        ['Home', 2, 0],
        ['End', 0, 3],
    ] as const)('%s scrolls the tab that received focus, once, after it received focus', async (key, from, to) => {
        mountStrip()
        await settle()
        const tabs = tabsOf(root('outer'))
        tabs[from].focus()
        const { spies, focusedAtCall } = spyScroll(tabs)
        press(tabs[from], key)
        expect(document.activeElement).toBe(tabs[to])
        expect(spies[to]).toHaveBeenCalledTimes(1)
        expect(spies[to]).toHaveBeenCalledWith({ block: 'nearest', inline: 'nearest' })
        expect(focusedAtCall).toEqual([tabs[to]])
        spies.forEach((s, i) => { if (i !== to) expect(s, 'tab ' + i).not.toHaveBeenCalled() })
    })

    it.each(['Enter', ' '])('%j scrolls nothing', async (key) => {
        mountStrip()
        await settle()
        const tabs = tabsOf(root('outer'))
        tabs[1].focus()
        const { spies } = spyScroll(tabs)
        expect(press(tabs[1], key).defaultPrevented).toBe(true)
        await settle()
        spies.forEach((s, i) => expect(s, 'tab ' + i).not.toHaveBeenCalled())
    })

    it('without scrollIntoView on the tabs, ArrowRight still moves focus and throws nothing', async () => {
        mountStrip()
        await settle()
        const tabs = tabsOf(root('outer'))
        for (const t of tabs) Object.defineProperty(t, 'scrollIntoView', { configurable: true, value: undefined })
        tabs[0].focus()
        expect(() => press(tabs[0], 'ArrowRight')).not.toThrow()
        expect(document.activeElement).toBe(tabs[1])
    })
})

function vueFiles (dir: string): string[] {
    return readdirSync(dir).flatMap((name) => {
        const p = join(dir, name)
        if (statSync(p).isDirectory()) return vueFiles(p)
        return p.endsWith('.vue') ? [p] : []
    })
}

function code (p: string): string {
    return readFileSync(p, 'utf8').replace(/<!--[\s\S]*?-->/g, '')
}

const OPEN_TAG = /<n-tabs\b(?:[^>"]|"[^"]*")*>/g
const STRIP_FILES = vueFiles(SRC).filter(p => /<n-tabs\b/.test(code(p))).map(p => relative(SRC, p))

describe('every n-tabs in ui/src carries v-tabs-a11y (FDAW-410)', () => {
    it('the walk finds the strips', () => {
        expect(STRIP_FILES.length).toBeGreaterThanOrEqual(24)
        const tags = STRIP_FILES.flatMap(f => code(resolve(SRC, f)).match(OPEN_TAG) ?? [])
        expect(tags.length).toBeGreaterThanOrEqual(32)
    })

    it.each(STRIP_FILES)('%s: each n-tabs ends with v-tabs-a11y and the file imports the directive', (file) => {
        const src = code(resolve(SRC, file))
        const tags = src.match(OPEN_TAG) ?? []
        expect(tags.length).toBeGreaterThan(0)
        for (const tag of tags) expect(tag).toMatch(/\sv-tabs-a11y\s*>$/)
        expect(src).toMatch(/^import \{ vTabsA11y \} from '@\/utils\/tabsA11y'$/m)
    })
})
