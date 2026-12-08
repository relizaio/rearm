// The Sources cell of a finding in the findings list of an instance or cluster. A row of such a
// document has sources a release's row never has: the instance itself (an operational violation of
// the instance), and on a cluster one stamp per child that holds the row. Each entry is a text node
// or a router link built from a uuid; no markup is built from served text.

/** Whose findings document the list shows. */
export enum FindingSubject {
    INSTANCE = 'INSTANCE',
    CLUSTER = 'CLUSTER'
}

/** A child of a cluster as the page lists it: a stamp is named by joining its uuid with this list. */
export interface FindingSourceChild {
    uuid: string
    namespace?: string | null
    uri?: string | null
    name?: string | null
}

export interface FindingSourceContext {
    subject: FindingSubject
    instanceUuid: string
    children: FindingSourceChild[]
}

/** At most this many entries in one list of a cluster's source cell, then `(+N more)`. */
export const SOURCE_LIST_LIMIT = 20

export const SOURCE_THIS_INSTANCE = 'This instance'
export const SOURCE_RELEASE_PREFIX = 'Release '
export const SOURCE_NAMESPACES_LABEL = 'Namespaces:'
export const SOURCE_RELEASES_LABEL = 'Releases:'

const LINK_STYLE = 'text-decoration: none; color: #0066cc;'
const SEPARATOR_STYLE = 'margin: 8px 0; border: none; border-top: 1px solid #eee;'

/** `(+N more)` after a list cut at the limit. */
export function moreText (hidden: number): string {
    return `(+${hidden} more)`
}

function isReleaseSource (source: any): boolean {
    return !!(source && source.release)
}

function isInstanceStamp (source: any): boolean {
    return !!(source && source.instance && !source.release)
}

/** Component name and version of a release source, or `Release <uuid>` when its details did not resolve. */
function releaseText (source: any): string {
    const component = source.releaseDetails?.componentDetails
    if (!component) return SOURCE_RELEASE_PREFIX + source.release
    return `${component.name || 'Unknown'} ${source.releaseDetails.version || ''}`.trimEnd()
}

function releaseEntry (h: any, RouterLink: any, source: any, text: string) {
    if (!RouterLink) return h('span', {}, text)
    return h(RouterLink, { to: { name: 'ReleaseView', params: { uuid: source.release } }, style: LINK_STYLE }, () => text)
}

/** The name of a child stamp: the child's namespace, else its uri, else its name, else the uuid; then its state when the stamp has one. */
export function childStampText (stamp: any, children: FindingSourceChild[]): string {
    const child = (children || []).find((c) => c && c.uuid === stamp.instance)
    const label = child?.namespace || child?.uri || child?.name || stamp.instance
    return stamp.analysisState ? `${label} (${stamp.analysisState})` : label
}

/** One labelled list of a cluster's cell: at most SOURCE_LIST_LIMIT entries separated by commas, then `(+N more)`. */
function labelledList (h: any, label: string, entries: any[]) {
    const shown = entries.slice(0, SOURCE_LIST_LIMIT)
    const children: any[] = [h('span', { style: 'font-weight: 600;' }, label), ' ']
    shown.forEach((entry, i) => {
        if (i > 0) children.push(', ')
        children.push(entry)
    })
    if (entries.length > shown.length) children.push(' ' + moreText(entries.length - shown.length))
    return h('div', {}, children)
}

/** An instance's cell: each release source as a release's cell draws it, the instance's own source as `This instance`. */
function instanceSources (h: any, RouterLink: any, sources: any[]) {
    const elements: any[] = []
    sources.forEach((source, index) => {
        if (isReleaseSource(source)) {
            const type = source.artifactDetails?.type
            elements.push(releaseEntry(h, RouterLink, source, releaseText(source) + (type ? ', ' : '')))
            if (type) elements.push(h('span', {}, `${type}`))
        } else if (isInstanceStamp(source)) {
            elements.push(h('span', {}, SOURCE_THIS_INSTANCE))
        }
        if (index < sources.length - 1) elements.push(h('hr', { style: SEPARATOR_STYLE }))
    })
    return h('div', {}, elements)
}

/** A cluster's cell: the children that hold the row (in served order), then the distinct source releases. */
function clusterSources (h: any, RouterLink: any, sources: any[], children: FindingSourceChild[]) {
    const stamps = sources.filter(isInstanceStamp).map((stamp) => h('span', {}, childStampText(stamp, children)))
    const seen = new Set<string>()
    const releases: any[] = []
    for (const source of sources) {
        if (!isReleaseSource(source) || seen.has(source.release)) continue
        seen.add(source.release)
        releases.push(releaseEntry(h, RouterLink, source, releaseText(source)))
    }
    const lists: any[] = []
    if (stamps.length) lists.push(labelledList(h, SOURCE_NAMESPACES_LABEL, stamps))
    if (releases.length) lists.push(labelledList(h, SOURCE_RELEASES_LABEL, releases))
    return lists.length ? h('div', {}, lists) : '-'
}

/** The Sources cell of a row of an instance's or cluster's document; '-' without sources. */
export function renderFindingSources (h: any, RouterLink: any, sources: any[] | null | undefined, context: FindingSourceContext) {
    if (!sources || sources.length === 0) return '-'
    return context.subject === FindingSubject.CLUSTER
        ? clusterSources(h, RouterLink, sources, context.children)
        : instanceSources(h, RouterLink, sources)
}
