import { DeployedReleaseGroup } from '@/constants/deployedReleaseGroup'
import { filterByNamespace, isNamespaceSelected } from '@/utils/instanceNamespaceFilter'

/**
 * The three groups of the Deployed tab of the instance view. The server marks each deployed row
 * with its group; the view only reads that mark and classifies nothing. A row is in Deployed
 * Outside Requested Products exactly when the server marked it so; every other row, a missing or
 * unknown mark included, is in Deployed Component Releases, the group defined as the rest. The
 * unmatched images are another list of the instance and form the third group.
 */

/** The line under the title of Deployed Outside Requested Products, always drawn. */
export const OUTSIDE_GROUP_NOTE = 'Known releases that run in a namespace with a product plan and are requested by none of its products or individual target releases. Each entry is an operational violation of this instance.'
/** Drawn in Deployed Outside Requested Products instead of its "none" line when a row has no known mark. */
export const GROUP_NOT_DETERMINED_TEXT = 'Not determined. The server could not work out this group for this instance, so every deployed release is listed under Deployed Component Releases.'
export const NONE_TEXT = 'None.'
export const NONE_IN_NAMESPACE_PREFIX = 'None in namespace '

/** The rows a group draws under the selection, and how many it holds with no namespace selected. */
export interface DeployedGroup<T> {
    rows: T[]
    total: number
}

export interface DeployedTabView<R, U> {
    componentReleases: DeployedGroup<R>
    outsideRequestedProducts: DeployedGroup<R>
    unmatchedImages: DeployedGroup<U>
    /** False when at least one deployed row carries no known mark. */
    determined: boolean
}

type NamespacedRow = { namespace?: string | null }
type MarkedRow = NamespacedRow & { group?: string | null }

const KNOWN_GROUPS: readonly string[] = Object.values(DeployedReleaseGroup)

function isKnownGroup (mark: string | null | undefined): boolean {
    return typeof mark === 'string' && KNOWN_GROUPS.includes(mark)
}

/** The group of one deployed row: the outside group only on that exact mark, else the first group. */
export function groupOfRow (row: MarkedRow | null | undefined): DeployedReleaseGroup {
    return row?.group === DeployedReleaseGroup.OUTSIDE_REQUESTED_PRODUCTS
        ? DeployedReleaseGroup.OUTSIDE_REQUESTED_PRODUCTS
        : DeployedReleaseGroup.COMPONENT_RELEASES
}

function groupOf<T extends NamespacedRow> (all: T[], selected: string | null | undefined): DeployedGroup<T> {
    return { rows: filterByNamespace(all, selected), total: all.length }
}

/**
 * The Deployed tab: every deployed row in exactly one of the two release groups, in input order,
 * and the unmatched images in the third; each group filtered by the selected namespace, with its
 * total counted before the filter.
 */
export function deployedTabView<R extends MarkedRow, U extends NamespacedRow> (
    rows: R[] | null | undefined,
    unmatchedRows: U[] | null | undefined,
    selected: string | null | undefined
): DeployedTabView<R, U> {
    const deployed = rows || []
    const component: R[] = []
    const outside: R[] = []
    for (const row of deployed) {
        if (groupOfRow(row) === DeployedReleaseGroup.OUTSIDE_REQUESTED_PRODUCTS) outside.push(row)
        else component.push(row)
    }
    return {
        componentReleases: groupOf(component, selected),
        outsideRequestedProducts: groupOf(outside, selected),
        unmatchedImages: groupOf(unmatchedRows || [], selected),
        determined: deployed.every((row) => isKnownGroup(row?.group))
    }
}

/** The line of an empty group: "None.", or "None in namespace <name>." under a filter. */
export function noneText (selected: string | null | undefined): string {
    return isNamespaceSelected(selected) ? `${NONE_IN_NAMESPACE_PREFIX}${selected}.` : NONE_TEXT
}
