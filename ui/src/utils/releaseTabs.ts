// SAFE-74: the release page's BOM sub-tab names and their route mapping. VEX and Safety Context are sub-tabs of
// BOM Components, beside SBOM and HBOM; `?tab=vex` and `?tab=safety` open them on the routed page, and a newly
// loaded release opens on HBOM for a hardware release, else SBOM. Keeping the active tab in view is not done here:
// useTabsActiveInView does it (FDAW-362), and vTabsA11y scrolls a tab that a person's arrow, Home or End key
// focuses (FDAW-445).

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
