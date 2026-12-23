// SAFE-74: the release page's tab names and the helpers its tab strip uses. VEX and Safety Context are sub-tabs of
// BOM Components, beside SBOM and HBOM; `?tab=vex` and `?tab=safety` open them on the routed page. The outer strip
// scrolls inside its own nav at narrow width, and the active tab is scrolled into the strip's view by the strip's own
// scrollLeft only (never scrollIntoView or focus, which would also move the page's layout container).

import { isRoutedReleaseView } from '@/utils/packageRoute'

/** The sub-tabs of BOM Components; the values are the pane names in ReleaseView.vue. */
export enum BomSubTab {
    SBOM = 'sbomSub',
    HBOM = 'hbomSub',
    VEX = 'vexSub',
    SAFETY = 'safetySub'
}

/** The outer pane that holds the BOM sub-tabs. */
export const BOM_COMPONENTS_TAB = 'bomComponents'

const SUB_TAB_BY_QUERY: Record<string, BomSubTab> = {
    vex: BomSubTab.VEX,
    safety: BomSubTab.SAFETY
}

/**
 * The sub-tab the route's `tab` query names: `vex` or `safety`, on the routed release page only (an embedded release
 * view sits under another page's own `tab` key). Any other value, an array or no value gives null.
 */
export function bomSubTabFromQuery (route: any, uuidprop?: string | null): BomSubTab | null {
    if (!isRoutedReleaseView(route, uuidprop)) return null
    const tab = route?.query?.tab
    if (typeof tab !== 'string') return null
    return Object.prototype.hasOwnProperty.call(SUB_TAB_BY_QUERY, tab) ? SUB_TAB_BY_QUERY[tab] : null
}

/** The sub-tab a newly loaded release opens on: HBOM for a hardware release, else SBOM. */
export function defaultBomSubTab (isHardware: boolean): BomSubTab {
    return isHardware ? BomSubTab.HBOM : BomSubTab.SBOM
}

interface Span { left: number, right: number }

/**
 * How far to move the container's scrollLeft so the target is fully visible: 0 when it already is; its left edge when
 * it starts before the container or is wider than it; else its right edge.
 */
export function stripScrollDelta (container: Span, target: Span): number {
    const startsBefore = target.left < container.left
    const endsAfter = target.right > container.right
    if (!startsBefore && !endsAfter) return 0
    const widerThanContainer = target.right - target.left > container.right - container.left
    if (startsBefore || widerThanContainer) return target.left - container.left
    return target.right - container.right
}

interface PendingReveal { observer: ResizeObserver, name: string }

/** SAFE-93: the reveal waiting for a strip nav that had no layout when it was asked, one per nav. */
const pendingReveals = new WeakMap<Element, PendingReveal>()

function stripNav (tabsRoot: Element | null | undefined): HTMLElement | undefined {
    if (!tabsRoot || typeof tabsRoot.querySelectorAll !== 'function') return undefined
    return Array.from(tabsRoot.children).find(child => child.classList.contains('n-tabs-nav')) as HTMLElement | undefined
}

function dropPendingReveal (nav: Element): void {
    const pending = pendingReveals.get(nav)
    if (!pending) return
    pending.observer.disconnect()
    pendingReveals.delete(nav)
}

function revealInLaidOutNav (nav: HTMLElement, name: string): void {
    const tab = Array.from(nav.querySelectorAll('.n-tabs-tab')).find(el => el.getAttribute('data-name') === name)
    if (!tab) return
    const delta = stripScrollDelta(nav.getBoundingClientRect(), tab.getBoundingClientRect())
    if (delta !== 0) nav.scrollLeft += delta
}

/**
 * Scrolls the tab strip under `tabsRoot` (a rendered naive n-tabs) so the tab named `name` is fully visible. Only the
 * nav's own scrollLeft changes. Does nothing when the root, its nav or the tab is missing.
 *
 * SAFE-93: when the nav has no layout yet (zero width, e.g. the page body is still hidden while it loads), the reveal
 * waits for the nav's first non-zero size through one ResizeObserver per nav, for the tab asked last. A reveal made
 * with layout drops any waiting one. Without a ResizeObserver global it does nothing.
 */
export function revealTabInStrip (tabsRoot: Element | null | undefined, name: string): void {
    const nav = stripNav(tabsRoot)
    if (!nav) return
    if (nav.getBoundingClientRect().width === 0) {
        const pending = pendingReveals.get(nav)
        if (pending) {
            pending.name = name
            return
        }
        if (typeof globalThis.ResizeObserver !== 'function') return
        const observer = new ResizeObserver(() => {
            const waiting = pendingReveals.get(nav)
            if (waiting?.observer !== observer || nav.getBoundingClientRect().width === 0) return
            dropPendingReveal(nav)
            revealInLaidOutNav(nav, waiting.name)
        })
        pendingReveals.set(nav, { observer, name })
        observer.observe(nav)
        return
    }
    dropPendingReveal(nav)
    revealInLaidOutNav(nav, name)
}

/** SAFE-93: drops the reveal waiting for the strip under `tabsRoot`, if any (call before the strip unmounts). */
export function cancelStripReveal (tabsRoot: Element | null | undefined): void {
    const nav = stripNav(tabsRoot)
    if (nav) dropPendingReveal(nav)
}
