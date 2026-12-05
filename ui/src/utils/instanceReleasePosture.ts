// The posture circles of the instance view's Product Releases table (TPF-297): which releases a
// plan row shows, the pairs the deferred product document answers, and the two-line cell that holds
// a version above its circles. Pure: no store and no client, so the logic is tested without
// mounting the view. The scan state itself is the shared helpers' (getReleaseScanStatus and the
// release scan cells), exactly as the branch release table draws it.
import { h } from 'vue'
import { getReleaseScanStatus } from '@/utils/releaseScanStatus'
import { renderPostureLine, type OpenVulnDetails } from '@/utils/releaseScanCells'

/** The load state of the product releases' details, as the cells read it. */
export type PostureLoad = 'READY' | 'LOADING' | 'FAILED'

/** A release uuid the view caches details for. */
export interface ReleaseRef {
    release: string
}

/** A release uuid with the details the server answered for it; null is a resolved answer (no such release). */
export interface ReleaseDetailsPair {
    release: string
    releaseDetails: any | null
}

/** The release the Actual cell shows: the matched release the view merged onto the plan row, or null. */
export function matchedReleaseUuid (planRow: any): string | null {
    return planRow?.matchedRelease || null
}

/**
 * The release the Target cell shows a version for: the plan's target release when the plan is not an
 * INTEGRATE one and the target's version is known, else null. The cell asks this one function for
 * both the version and the circles, so the two cannot disagree.
 */
export function shownTargetReleaseUuid (planRow: any): string | null {
    if (!planRow || planRow.type === 'INTEGRATE') return null
    if (!planRow.targetRelease || !planRow.targetReleaseDetails?.version) return null
    return planRow.targetRelease
}

/** The distinct releases the Product Releases table shows, in row order (Actual, then Target, per row). */
export function productReleaseRefs (plans: any[] | null | undefined): ReleaseRef[] {
    const seen = new Set<string>()
    const refs: ReleaseRef[] = []
    for (const row of Array.isArray(plans) ? plans : []) {
        for (const uuid of [matchedReleaseUuid(row), shownTargetReleaseUuid(row)]) {
            if (uuid && !seen.has(uuid)) {
                seen.add(uuid)
                refs.push({ release: uuid })
            }
        }
    }
    return refs
}

/**
 * The answer of the product release document as release and details pairs: one per plan with a
 * target release and one per actual with a matched release. A details value the server answered null
 * stays null; an entry without a uuid is dropped; missing lists give no pairs.
 */
export function productReleasePairs (instance: any): ReleaseDetailsPair[] {
    const pairs: ReleaseDetailsPair[] = []
    const plans: any[] = Array.isArray(instance?.productPlans) ? instance.productPlans : []
    const actuals: any[] = Array.isArray(instance?.productActuals) ? instance.productActuals : []
    for (const plan of plans) {
        if (plan?.targetRelease) pairs.push({ release: plan.targetRelease, releaseDetails: plan.targetReleaseDetails ?? null })
    }
    for (const actual of actuals) {
        if (actual?.matchedRelease) pairs.push({ release: actual.matchedRelease, releaseDetails: actual.matchedReleaseDetails ?? null })
    }
    return pairs
}

/**
 * The circles of one product release: the shared posture line for a loaded release; for a release
 * whose details are not in the cache, nothing while loading and a muted note after a failed load;
 * nothing for a release the server resolved to null. A release that was not loaded is never drawn
 * as Scan pending: that badge is a statement about the release, not about the page.
 */
export function renderProductReleasePosture (release: any, load: PostureLoad, dtrackConfigured: boolean, open: OpenVulnDetails) {
    if (release === undefined) {
        if (load !== 'FAILED') return []
        return [h('span', {
            'data-testid': 'release-posture-unavailable',
            title: 'The scan state of this release could not be loaded. Refresh the instance data to try again.',
            style: 'color: #9e9e9e; font-size: 0.8em; white-space: nowrap;'
        }, 'scan state unavailable')]
    }
    if (release === null) return []
    return renderPostureLine(release, getReleaseScanStatus(release, dtrackConfigured), open)
}

/**
 * The two-line cell: the version line as given, and under it the posture. The second line keeps the
 * height of a circle while it is empty, so the rows do not jump when the circles arrive.
 */
export function renderVersionWithPosture (versionLine: any, posture: any) {
    return h('div', { style: 'display: flex; flex-direction: column; gap: 2px;' }, [
        h('div', { 'data-testid': 'release-version-line' }, versionLine),
        h('div', { 'data-testid': 'release-posture', style: 'min-height: 1.8em; display: flex; align-items: center;' }, posture)
    ])
}
