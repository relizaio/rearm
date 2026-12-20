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

/**
 * Scrolls the tab strip under `tabsRoot` (a rendered naive n-tabs) so the tab named `name` is fully visible. Only the
 * nav's own scrollLeft changes. Does nothing when the root, its nav or the tab is missing.
 */
export function revealTabInStrip (tabsRoot: Element | null | undefined, name: string): void {
    if (!tabsRoot || typeof tabsRoot.querySelectorAll !== 'function') return
    const nav = Array.from(tabsRoot.children).find(child => child.classList.contains('n-tabs-nav')) as HTMLElement | undefined
    if (!nav) return
    const tab = Array.from(nav.querySelectorAll('.n-tabs-tab')).find(el => el.getAttribute('data-name') === name)
    if (!tab) return
    const delta = stripScrollDelta(nav.getBoundingClientRect(), tab.getBoundingClientRect())
    if (delta !== 0) nav.scrollLeft += delta
}
