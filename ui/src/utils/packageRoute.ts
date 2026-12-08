// FDAW-24 3.4: the package URL on the release page, `/release/show/<release>?tab=regulatory&kind=<kind>&version=<n>`.
// The release page reads and writes the query only when it is the route's own component (not mounted with a uuidprop
// inside another view). Opening: `tab=regulatory` opens the Regulatory tab once the tab shows, and again whenever the
// query changes on the mounted page (a same-path link does not remount it, LeftNavBar keys the view on the path).
// Following: entering Regulatory sets `tab=regulatory`, leaving it drops tab, kind and version, other keys are kept, and
// every write is a replace, so Back leaves the release. `kind` and `version` reach the panel through its props.

import { watch, type Ref } from 'vue'

export const PACKAGE_TAB = 'regulatory'

/** The route's own ReleaseView: named ReleaseView and not mounted with a uuidprop inside another view. */
export function isRoutedReleaseView (route: any, uuidprop?: string | null): boolean {
    return route?.name === 'ReleaseView' && !uuidprop
}

/** Whether the route asks for the Regulatory tab: only on the routed page, and only `tab=regulatory`. */
export function regulatoryTabFromQuery (route: any, uuidprop?: string | null): boolean {
    return isRoutedReleaseView(route, uuidprop) && route?.query?.tab === PACKAGE_TAB
}

/**
 * The query after a switch to `tab`: entering Regulatory sets `tab=regulatory` (kind and version kept); leaving it
 * drops kind and version, and tab when it named Regulatory (another page's tab key, such as `tab=vex`, is not this
 * composable's). Every other key is kept.
 */
export function packageQueryAfterTabSwitch (query: Record<string, any> | null | undefined, tab: string): Record<string, any> {
    const next: Record<string, any> = { ...(query ?? {}) }
    if (tab === PACKAGE_TAB) {
        next.tab = PACKAGE_TAB
    } else {
        if (next.tab === PACKAGE_TAB) delete next.tab
        delete next.kind
        delete next.version
    }
    return next
}

/** The kind the route names, or null. */
export function selectedKindOf (route: any): string | null {
    const k = route?.query?.kind
    return typeof k === 'string' && k ? k : null
}

/** The version the route names when it is a positive integer, else null. */
export function selectedVersionOf (route: any): number | null {
    const raw = route?.query?.version
    if (typeof raw !== 'string' || !/^\d+$/.test(raw)) return null
    const n = Number(raw)
    return Number.isInteger(n) && n > 0 ? n : null
}

/** The query of a picked version of a kind: Regulatory, that kind and that version, other keys kept. */
export function packageQueryOfVersion (query: Record<string, any> | null | undefined, kind: string, version: number): Record<string, any> {
    return { ...(query ?? {}), tab: PACKAGE_TAB, kind, version: String(version) }
}

export interface PackageRouteOptions {
    route: any
    router: any
    uuidprop?: string | null
    regulatoryTabShown: Ref<boolean>
    activeTab: Ref<string>
    /** Opens the Regulatory tab: the host's handleTabSwitch('regulatory'). */
    open: () => void
}

/**
 * The opening and following of 3.4 for the release page. Opening runs once the tab shows (it may show after the
 * page's reads), and again on every query change on the mounted page while the tab shows; it never fights a tab
 * already active. Returns the tab-switch follower and the version-pick writer the host calls.
 */
export function usePackageRoute (o: PackageRouteOptions) {
    const routed = () => isRoutedReleaseView(o.route, o.uuidprop)
    let pending = regulatoryTabFromQuery(o.route, o.uuidprop)

    function openIfAsked () {
        if (!pending || !o.regulatoryTabShown.value) return
        pending = false
        if (o.activeTab.value !== PACKAGE_TAB) {
            o.activeTab.value = PACKAGE_TAB
            o.open()
        }
    }

    watch(o.regulatoryTabShown, () => openIfAsked(), { immediate: true })
    watch(() => [o.route?.query?.tab, o.route?.query?.kind, o.route?.query?.version], () => {
        if (!regulatoryTabFromQuery(o.route, o.uuidprop)) return
        pending = true
        openIfAsked()
    })

    /** After a user switch of tab: enter or leave the package query, by replace. */
    function followTab (tab: string) {
        // a tab the user picked wins over a request still waiting for the tab to show
        if (tab !== PACKAGE_TAB) pending = false
        if (!routed()) return
        const current = o.route?.query ?? {}
        const next = packageQueryAfterTabSwitch(current, tab)
        if (sameQuery(current, next)) return
        o.router.replace({ query: next })
    }

    /** The panel's version pick: the query names that kind and version, by replace. */
    function selectVersion (kind: string, version: number) {
        if (!routed()) return
        o.router.replace({ query: packageQueryOfVersion(o.route?.query, kind, version) })
    }

    return { followTab, selectVersion, routed }
}

function sameQuery (a: Record<string, any>, b: Record<string, any>): boolean {
    const ka = Object.keys(a)
    const kb = Object.keys(b)
    return ka.length === kb.length && ka.every(k => String(a[k]) === String(b[k]))
}
