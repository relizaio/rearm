import constants from '@/utils/constants'

/**
 * The namespace filter of the instance view: one control above the tab panels, one selection
 * for the whole page, shown on the tabs whose tables are namespaced and only for a standalone
 * instance (the one type that spans namespaces). It is a view filter over rows the page already
 * holds; nothing is sent to the server or kept in the URL.
 */

/** The option that stands for "no filter"; the empty selection means the same. */
export const ALL_NAMESPACES = 'ALL'
/** Always offered: a row without an explicit namespace runs in it. */
export const DEFAULT_NAMESPACE = 'default'
/** The tab ids of the instance view that show the filter. */
export const NAMESPACE_FILTER_TABS: readonly string[] = ['target-releases', 'deployed-releases', 'cd-failures']
export const NAMESPACE_FILTER_LABEL = 'Filter By Namespace:'
export const ALL_NAMESPACES_LABEL = 'All namespaces'

export interface NamespaceOption {
    key: string
    label: string
}

/** The instance lists the filter applies to; the options are drawn from all of them. */
const FILTERED_LISTS = ['releases', 'targetReleases', 'unmatchedReleases', 'deploymentFailures'] as const

/** True when a namespace is chosen; the empty selection and ALL both mean no filter. */
export function isNamespaceSelected (selected: string | null | undefined): boolean {
    return !!selected && selected !== ALL_NAMESPACES
}

/** All rows when nothing is selected, otherwise the rows whose namespace equals the selection exactly. */
export function filterByNamespace<T extends { namespace?: string | null }> (rows: T[] | null | undefined, selected: string | null | undefined): T[] {
    if (!rows) return []
    if (!isNamespaceSelected(selected)) return rows
    return rows.filter((row) => row?.namespace === selected)
}

/**
 * ALL, then default, then every other distinct non-empty namespace of the four filtered lists of
 * the instance, in ascending code unit order.
 */
export function namespaceOptions (instance: any): NamespaceOption[] {
    const found = new Set<string>()
    for (const list of FILTERED_LISTS) {
        const rows = instance?.[list]
        if (!Array.isArray(rows)) continue
        for (const row of rows) {
            const namespace = row?.namespace
            if (typeof namespace === 'string' && namespace !== '' && namespace !== DEFAULT_NAMESPACE) found.add(namespace)
        }
    }
    const others = [...found].sort((a, b) => (a < b ? -1 : a > b ? 1 : 0))
    return [
        { key: ALL_NAMESPACES, label: ALL_NAMESPACES_LABEL },
        { key: DEFAULT_NAMESPACE, label: DEFAULT_NAMESPACE },
        ...others.map((namespace) => ({ key: namespace, label: namespace }))
    ]
}

/**
 * The selection to keep after the instance shown was replaced by a new read: none for another
 * instance; for the same instance the selection while it is still offered, else none.
 */
export function keptNamespace (selected: string | null | undefined, options: NamespaceOption[], sameInstance: boolean): string {
    if (!sameInstance || !selected) return ''
    return options.some((option) => option.key === selected) ? selected : ''
}

/** The filter is shown for a standalone instance on the namespaced tabs only. */
export function namespaceFilterVisible (instanceType: string | null | undefined, tab: string | null | undefined): boolean {
    return instanceType === constants.InstanceType.STANDALONE_INSTANCE && !!tab && NAMESPACE_FILTER_TABS.includes(tab)
}

/** The text of the control's value. */
export function namespaceFilterLabel (selected: string | null | undefined): string {
    return isNamespaceSelected(selected) ? selected as string : ALL_NAMESPACES_LABEL
}

/** The count after a filtered table's title: the total, or "shown of total" under a filter. */
export function countText (shown: number, total: number, selected: string | null | undefined): string {
    return isNamespaceSelected(selected) ? `${shown} of ${total}` : `${total}`
}
