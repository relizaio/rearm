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
 */
export function useTabsActiveInView (tabs: Ref<TabsScrollInst | null>, value?: WatchSource<unknown>) {
    let armed = true
    let boxWidth = 0
    let observer: ResizeObserver | null = null
    let nav: Element | null = null

    function disarm () {
        armed = false
    }

    function settle () {
        const inst = tabs.value
        if (!inst || boxWidth <= 0) return
        // FDAW-423: naive writes the line bar's left from the active tab's offsetLeft only on a value change and on the
        // strip's first width (Tabs.mjs 125-131, 395-406), so a tab that joins or grows before it later leaves the bar
        // behind. Re-place it on every box or row resize, armed or not: it never scrolls anything.
        inst.syncBarPosition?.()
        if (armed) inst.scrollToCurrentTab()
    }

    function detach () {
        observer?.disconnect()
        observer = null
        if (nav) for (const type of TABS_USER_SCROLL_EVENTS) nav.removeEventListener(type, disarm, true)
        nav = null
        boxWidth = 0
    }

    function attach (inst: TabsScrollInst | null) {
        detach()
        const root = inst?.$el
        if (!(root instanceof Element) || typeof ResizeObserver === 'undefined') return
        const strip = root.querySelector('.n-tabs-nav') ?? root
        const box = strip.querySelector('.n-tabs-nav-scroll-wrapper .v-x-scroll')
        const row = box?.querySelector('.n-tabs-wrapper')
        if (!box || !row) return
        nav = strip
        for (const type of TABS_USER_SCROLL_EVENTS) strip.addEventListener(type, disarm, { capture: true, passive: true })
        observer = new ResizeObserver((entries) => {
            for (const entry of entries) if (entry.target === box) boxWidth = entry.contentRect.width
            settle()
        })
        observer.observe(box)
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
