// FDAW-410: the WAI-ARIA tabs pattern on a naive-ui n-tabs. naive renders each tab as a plain div with no role,
// tabindex or key handler (naive-ui 2.45.3, es/tabs/src/Tab.mjs:104-113). Put v-tabs-a11y on every <n-tabs>, as its
// last attribute:
//     <n-tabs v-model:value="tab" type="line" v-tabs-a11y>
// Manual activation (https://www.w3.org/WAI/ARIA/apg/patterns/tabs/): Arrow keys, Home and End move focus between this
// strip's tabs; Enter or Space selects the focused tab by clicking it, so naive's own selection runs (v-model,
// @update:value, before-leave, disabled). The directive adds DOM attributes and one keydown listener; it reads and
// writes no props. FDAW-445: after an arrow, Home or End key moves focus, the focused tab is also scrolled into view with
// scrollIntoView({ block: 'nearest', inline: 'nearest' }): focus() alone leaves a tab partly past the strip's edge half
// clipped in Chromium. 'nearest' moves a container only when it clips the tab, and only by the overflow (SAFE-74 d8).
import type { Directive } from 'vue'

const ID_PREFIX = 'tabs-a11y-'
const LEAVING = /-leave-(from|active|to)\b/

interface StripState {
    uid: number
    nextPane: number
    observer: MutationObserver | null
    onKeydown: (e: KeyboardEvent) => void
}

const strips = new WeakMap<HTMLElement, StripState>()
let lastUid = 0

function setAttr (el: Element, name: string, value: string): void {
    if (el.getAttribute(name) !== value) el.setAttribute(name, value)
}

function dropAttr (el: Element, name: string): void {
    if (el.hasAttribute(name)) el.removeAttribute(name)
}

function directChild (parent: Element, cls: string): HTMLElement | null {
    for (const child of Array.from(parent.children)) {
        if (child.classList.contains(cls)) return child as HTMLElement
    }
    return null
}

/** This strip's tabs, in order. A nested strip's tabs sit in a pane, never in this strip's nav. */
export function stripTabs (root: HTMLElement): HTMLElement[] {
    const nav = directChild(root, 'n-tabs-nav')
    return nav ? Array.from(nav.querySelectorAll<HTMLElement>('.n-tabs-tab[data-name]')) : []
}

/** This strip's panes: children of the root, or of the pane wrapper when the strip is animated. */
function stripPanes (root: HTMLElement): HTMLElement[] {
    const holder = directChild(root, 'n-tabs-pane-wrapper') ?? root
    return (Array.from(holder.children) as HTMLElement[]).filter(c => c.classList.contains('n-tab-pane'))
}

function isVertical (root: HTMLElement): boolean {
    return root.classList.contains('n-tabs--left') || root.classList.contains('n-tabs--right')
}

function isDisabled (tab: HTMLElement): boolean {
    return tab.hasAttribute('data-disabled')
}

function sync (root: HTMLElement, state: StripState): void {
    const tabs = stripTabs(root)
    if (tabs.length === 0) return
    const list = tabs[0].closest('.n-tabs-wrapper, .n-tabs-rail')
    if (list && root.contains(list)) {
        setAttr(list, 'role', 'tablist')
        setAttr(list, 'aria-orientation', isVertical(root) ? 'vertical' : 'horizontal')
    }
    const active = tabs.find(t => t.classList.contains('n-tabs-tab--active'))
    const entry = active ?? tabs.find(t => !isDisabled(t))
    const panes = stripPanes(root)
    const panel = panes.find(p => p.style.display !== 'none' && !LEAVING.test(p.className))
    for (const p of panes) {
        setAttr(p, 'role', 'tabpanel')
        if (!p.id) p.id = `${ID_PREFIX}${state.uid}-panel-${state.nextPane++}`
        if (p !== panel) dropAttr(p, 'aria-labelledby')
    }
    tabs.forEach((t, i) => {
        if (!t.id || t.id.startsWith(ID_PREFIX)) setAttr(t, 'id', `${ID_PREFIX}${state.uid}-tab-${i}`)
        setAttr(t, 'role', 'tab')
        setAttr(t, 'aria-selected', t === active ? 'true' : 'false')
        setAttr(t, 'tabindex', t === entry ? '0' : '-1')
        if (isDisabled(t)) setAttr(t, 'aria-disabled', 'true')
        else dropAttr(t, 'aria-disabled')
        if (t === active && panel) setAttr(t, 'aria-controls', panel.id)
        else dropAttr(t, 'aria-controls')
    })
    if (active && panel) setAttr(panel, 'aria-labelledby', active.id)
}

function onKeydown (root: HTMLElement, e: KeyboardEvent): void {
    if (e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return
    const tabs = stripTabs(root)
    const current = e.target as HTMLElement
    if (!tabs.includes(current)) return
    if (e.key === 'Enter' || e.key === ' ') {
        e.preventDefault()
        if (!isDisabled(current)) current.click()
        return
    }
    const enabled = tabs.filter(t => !isDisabled(t))
    if (enabled.length === 0) return
    const n = enabled.length
    const at = enabled.indexOf(current)
    const vertical = isVertical(root)
    let next: HTMLElement
    if (e.key === (vertical ? 'ArrowDown' : 'ArrowRight')) next = enabled[(at + 1) % n]
    else if (e.key === (vertical ? 'ArrowUp' : 'ArrowLeft')) next = enabled[at < 0 ? n - 1 : (at - 1 + n) % n]
    else if (e.key === 'Home') next = enabled[0]
    else if (e.key === 'End') next = enabled[n - 1]
    else return
    e.preventDefault()
    next.focus()
    if (typeof next.scrollIntoView === 'function') next.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}

export const vTabsA11y: Directive<HTMLElement, void> = {
    mounted (el) {
        const state: StripState = { uid: ++lastUid, nextPane: 0, observer: null, onKeydown: e => onKeydown(el, e) }
        strips.set(el, state)
        el.addEventListener('keydown', state.onKeydown)
        if (typeof MutationObserver !== 'undefined') {
            state.observer = new MutationObserver(() => sync(el, state))
            const nav = directChild(el, 'n-tabs-nav')
            if (nav) {
                state.observer.observe(nav, {
                    subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'data-disabled'],
                })
            }
            state.observer.observe(el, { childList: true })
            const wrapper = directChild(el, 'n-tabs-pane-wrapper')
            if (wrapper) state.observer.observe(wrapper, { childList: true })
        }
        sync(el, state)
    },
    updated (el) {
        const state = strips.get(el)
        if (state) sync(el, state)
    },
    beforeUnmount (el) {
        const state = strips.get(el)
        if (!state) return
        el.removeEventListener('keydown', state.onKeydown)
        state.observer?.disconnect()
        strips.delete(el)
    },
}
