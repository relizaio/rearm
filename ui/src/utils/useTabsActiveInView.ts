import { onBeforeUnmount, watch } from 'vue'
import type { Ref, WatchSource } from 'vue'

/**
 * What useTabsActiveInView needs of a naive-ui NTabs instance: its root element and its exposed
 * scrollToCurrentTab and syncBarPosition (naive-ui 2.45.3 TabsInst; es/tabs/src/Tabs.mjs 549-556,
 * interface.d.ts 35-36). A real NTabs instance has both; syncBarPosition is optional so a hand-made
 * wrapper (the specs' fakes) may leave it out.
 */
export interface TabsScrollInst {
    $el?: unknown
    scrollToCurrentTab: () => void
    syncBarPosition?: () => void
}

/** A person moving the strip. After one of these, a late width change no longer scrolls the strip. */
export const TABS_USER_SCROLL_EVENTS = ['wheel', 'pointerdown', 'touchstart', 'keydown'] as const

/**
 * FDAW-409 round 4: the end of a transition or animation on an element that holds the strip. A cancel counts: Vue's
 * Transition removes its classes on a timer, and naive's dialog transition then reports transitioncancel, not
 * transitionend (measured at 420 px), with the element already at its final size.
 */
export const TABS_MOTION_END_EVENTS = ['transitionend', 'transitioncancel', 'animationend', 'animationcancel'] as const

/**
 * FDAW-362 round 3: keeps the active tab of a line (bar, card) n-tabs strip in view when the strip
 * reaches its final width late.
 *
 * naive scrolls the chosen tab into view once, on the tick after the value changes (Tabs.mjs
 * 125-131, 222-237), against the strip as it is then. Its resize handler (395-406) re-derives the
 * edge shadows and the scroll buttons but never scrolls again. So a value set while the strip is
 * 0 px wide, or before its scroll buttons, its last tabs or its late labels have their width,
 * leaves the tab outside the strip (FDAW-412 Finding 1).
 *
 * This observes the strip's scroll box (.v-x-scroll) and its row of tabs (.n-tabs-wrapper) and,
 * while armed, asks naive to scroll the current tab into view again after each resize, once the
 * box is wider than 0. naive scrolls only by the overflow, so this is a no-op while the tab is in
 * view. Armed on mount and on every value change; disarmed by the first wheel, pointer, touch or
 * key event in the strip's nav, so a person's own scrolling is never undone.
 *
 * FDAW-423: on the same resizes it also asks naive to re-place the line bar under the current tab
 * (syncBarPosition), armed or not, because naive does not follow a tab that joins or grows before
 * the active one (FDAW-421 Finding 1).
 *
 * FDAW-409 round 4: on the same resizes, armed or not, it fires a scroll event on the box, so naive's
 * own scroll handler re-derives whether the row overflows (its scroll buttons) and the edge shadows
 * (Tabs.mjs 478-512); naive does that only on the nav's resize and on a scroll, so a tab or label
 * that arrives after the strip has its width left it without buttons (tester T-2). And when a
 * transition or animation of an element that holds the strip ends (a modal opening scaled from 0.5),
 * it settles once more: naive measures the scroll with getBoundingClientRect, which a running scale
 * shrinks, so a tab picked while the modal opens is scrolled only part of the way (tester T-3).
 * TABS_MOTION_END_EVENTS lists the events; a cancel counts too.
 */
export function useTabsActiveInView (tabs: Ref<TabsScrollInst | null>, value?: WatchSource<unknown>) {
    let armed = true
    let boxWidth = 0
    let observer: ResizeObserver | null = null
    let nav: Element | null = null
    let root: Element | null = null
    let box: Element | null = null

    function disarm () {
        armed = false
    }

    function settle () {
        const inst = tabs.value
        if (!inst || boxWidth <= 0) return
        // FDAW-423: naive writes the line bar's left from the active tab's offsetLeft only on a value change and on the
        // strip's first width (Tabs.mjs 125-131, 395-406), so a tab that joins or grows before it later leaves the bar
        // behind. Re-place it on every box or row resize, armed or not: it never scrolls anything.
        // FDAW-409 round 4 (T-2): naive's handleScroll re-derives isOverflow and the shadows from the box itself.
        box?.dispatchEvent(new Event('scroll'))
        inst.syncBarPosition?.()
        if (armed) inst.scrollToCurrentTab()
    }

    /** FDAW-409 round 4 (T-3): a transition or animation that moved or scaled the strip has ended. */
    function onMotionEnd (event: Event) {
        const target = event.target
        if (root && target instanceof Element && target !== root && target.contains(root)) settle()
    }

    function detach () {
        observer?.disconnect()
        observer = null
        if (nav) for (const type of TABS_USER_SCROLL_EVENTS) nav.removeEventListener(type, disarm, true)
        nav = null
        root = null
        box = null
        boxWidth = 0
        for (const type of TABS_MOTION_END_EVENTS) document.removeEventListener(type, onMotionEnd, true)
    }

    function attach (inst: TabsScrollInst | null) {
        detach()
        const el = inst?.$el
        if (!(el instanceof Element) || typeof ResizeObserver === 'undefined') return
        const strip = el.querySelector('.n-tabs-nav') ?? el
        const scrollBox = strip.querySelector('.n-tabs-nav-scroll-wrapper .v-x-scroll')
        const row = scrollBox?.querySelector('.n-tabs-wrapper')
        if (!scrollBox || !row) return
        nav = strip
        root = el
        box = scrollBox
        for (const type of TABS_MOTION_END_EVENTS) document.addEventListener(type, onMotionEnd, true)
        for (const type of TABS_USER_SCROLL_EVENTS) strip.addEventListener(type, disarm, { capture: true, passive: true })
        observer = new ResizeObserver((entries) => {
            for (const entry of entries) if (entry.target === scrollBox) boxWidth = entry.contentRect.width
            settle()
        })
        observer.observe(scrollBox)
        observer.observe(row)
    }

    watch(tabs, attach, { immediate: true, flush: 'post' })
    if (value) {
        watch(value, () => {
            armed = true
        })
    }
    onBeforeUnmount(detach)
}
