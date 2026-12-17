// The Map tab of the release page: one picture of a release, what it pins, what describes it, what it
// is derived from and the artifacts of each. Upstream (what the release pins, what describes it, what
// it is derived from) is walked out from the release, one hop per round, and stops at MAP_MAX_DEPTH
// hops or MAP_MAX_RELEASES releases. Downstream (the products that pin the release and the releases
// derived from it) comes with the release's own answer and is drawn as leaves, grouped by component:
// the latest release of each and a summary node for the older ones, until a group is expanded.
// Besides its own artifacts, a release can show the artifacts of its source code entry and of its
// outbound deliverables, each in a box of its own: the opened release always, another on request.
import { isCanonicalUuid } from '@/utils/releaseReferences'

export const MAP_MAX_DEPTH = 3
export const MAP_MAX_RELEASES = 80

export type MapEdgeKind = 'PINS' | 'DESCRIBES' | 'DERIVED_FROM'
export type ReleaseGroup = 'PRODUCT' | 'COMPONENT' | 'DOCUMENT_SET' | 'DOCUMENT' | 'UNAVAILABLE'
export type ArtifactCategory = 'BOM' | 'THREAT_MODEL' | 'ATTESTATION' | 'SECURITY' | 'OTHER'

export type HolderKind = 'SOURCE_CODE' | 'DELIVERABLE'

export interface MapArtifact {
    uuid: string
    name: string
    type: string
    category: ArtifactCategory
    /** What the download file name is made of (see artifactFileName). */
    specVersion?: string | null
    bomFormat?: string | null
    tags?: Array<{ key: string, value: string }>
}
/** A source code entry or an outbound deliverable of a release, drawn as a box holding its artifacts. */
export interface MapHolder { kind: HolderKind, uuid: string, name: string, artifacts: MapArtifact[] }
export interface MapRelease {
    uuid: string
    version: string
    componentUuid: string | null
    componentName: string
    group: ReleaseGroup
    artifacts: MapArtifact[]
    /** Empty when they were not asked for: a release other than the root whose artifacts were not requested. */
    holders: MapHolder[]
    depth: number
    createdDate?: string | null
    /** The key of its downstream group, for a release that pins the root or is derived from it. */
    downstream?: string
}
export interface MapEdge { from: string, to: string, kind: MapEdgeKind }
export type DownstreamKind = 'PINS' | 'DERIVED_FROM'
/** The releases of one component or product downstream of the root, newest first. */
export interface DownstreamGroup {
    key: string
    kind: DownstreamKind
    componentUuid: string | null
    componentName: string
    group: ReleaseGroup
    releases: MapRelease[]
}
export interface ReleaseMap {
    root: string
    /** The root and what was walked upstream from it. */
    releases: MapRelease[]
    edges: MapEdge[]
    /** Whether the upstream walk stopped at a limit. */
    truncated: boolean
    downstream: DownstreamGroup[]
}

/** One answer of ReleaseMapNodeGql. */
export interface MapNodeAnswer {
    release: any
    outgoing?: any[] | null
    describedBy?: any[] | null
    derivedBy?: any[] | null
}
/** Fetches one release; the root's answer also holds its downstream and its source code entry and deliverables. */
export type FetchMapNode = (releaseUuid: string, root: boolean) => Promise<MapNodeAnswer>

/**
 * The variables of ReleaseMapNodeGql. The map fetches up to MAP_MAX_RELEASES releases, one query
 * each, so the downstream lists ($root) and the source code entry and deliverables ($artifacts) are
 * asked only for the root, or ($artifacts) for a release whose artifacts were requested on the map.
 */
export function mapNodeVariables (releaseUuid: string, root: boolean, artifacts = false) {
    return { releaseUuid, root, artifacts: root || artifacts }
}

const DOCUMENT_KINDS = new Set(['DOCUMENT', 'BOARD_DOCUMENT'])
const ATTESTATION_TYPES = new Set(['ATTESTATION', 'SIGNATURE', 'SIGNED_PAYLOAD', 'PUBLIC_KEY', 'CERTIFICATE_X_509', 'CERTIFICATE_PGP', 'CERTIFICATION'])
const SECURITY_TYPES = new Set(['VDR', 'VEX', 'BOV', 'SARIF', 'CODE_SCANNING_RESULT', 'SAFETY_CONTEXT'])

export function releaseGroup (component: any): ReleaseGroup {
    const document = DOCUMENT_KINDS.has(component?.kind)
    if (component?.type === 'PRODUCT') return document ? 'DOCUMENT_SET' : 'PRODUCT'
    return document ? 'DOCUMENT' : 'COMPONENT'
}

export function artifactCategory (type: unknown): ArtifactCategory {
    if (type === 'BOM') return 'BOM'
    if (type === 'THREAT_MODEL') return 'THREAT_MODEL'
    if (ATTESTATION_TYPES.has(type as string)) return 'ATTESTATION'
    if (SECURITY_TYPES.has(type as string)) return 'SECURITY'
    return 'OTHER'
}

function artifactsOf (list: any): MapArtifact[] {
    const seen = new Set<string>()
    return (Array.isArray(list) ? list : []).filter((a: any) => {
        if (!a?.uuid || seen.has(a.uuid)) return false
        seen.add(a.uuid)
        return true
    }).map((a: any) => ({
        uuid: a.uuid, name: a.displayIdentifier || a.type || a.uuid, type: a.type ?? '', category: artifactCategory(a.type),
        specVersion: a.specVersion ?? null, bomFormat: a.bomFormat ?? null,
        tags: (Array.isArray(a.tags) ? a.tags : []).filter((t: any) => t?.key).map((t: any) => ({ key: t.key, value: t.value ?? '' }))
    }))
}

/**
 * The source code entry and the outbound deliverables of a release that hold artifacts, in that order.
 * A deliverable listed by more than one variant is kept once.
 */
export function holdersOf (r: any): MapHolder[] {
    const holders: MapHolder[] = []
    const sce = r?.sourceCodeEntryDetails
    if (sce?.uuid) {
        const artifacts = artifactsOf(sce.artifactDetails)
        const commit = typeof sce.commit === 'string' ? sce.commit.slice(0, 7) : ''
        if (artifacts.length) holders.push({ kind: 'SOURCE_CODE', uuid: sce.uuid, name: commit ? `Source code ${commit}` : 'Source code', artifacts })
    }
    const seen = new Set<string>()
    for (const v of Array.isArray(r?.variantDetails) ? r.variantDetails : []) {
        for (const d of Array.isArray(v?.outboundDeliverableDetails) ? v.outboundDeliverableDetails : []) {
            if (!d?.uuid || seen.has(d.uuid)) continue
            seen.add(d.uuid)
            const artifacts = artifactsOf(d.artifactDetails)
            if (artifacts.length) holders.push({ kind: 'DELIVERABLE', uuid: d.uuid, name: d.displayIdentifier || 'Deliverable', artifacts })
        }
    }
    return holders
}

export function releaseOf (r: any, depth: number): MapRelease {
    return {
        uuid: r.uuid,
        version: r.version ?? '',
        componentUuid: r.componentDetails?.uuid ?? null,
        componentName: r.componentDetails?.name ?? '',
        group: releaseGroup(r.componentDetails),
        artifacts: artifactsOf(r.artifactDetails),
        holders: holdersOf(r),
        depth
    }
}

function unavailableRelease (uuid: string, depth: number): MapRelease {
    return { uuid, version: '', componentUuid: null, componentName: '', group: 'UNAVAILABLE', artifacts: [], holders: [], depth }
}

function releaseTime (r: MapRelease): number {
    const t = r.createdDate ? Date.parse(r.createdDate) : NaN
    return Number.isNaN(t) ? -Infinity : t
}

/** Newest first by createdDate; the same or no date keeps the order the server gave. */
function newestFirst<T> (items: T[], dateOf: (t: T) => MapRelease): T[] {
    const cmp = (a: number, b: number) => a === b ? 0 : (a > b ? -1 : 1)
    return items.map((t, i) => ({ t, i })).sort((a, b) => cmp(releaseTime(dateOf(a.t)), releaseTime(dateOf(b.t))) || (a.i - b.i)).map((x) => x.t)
}

/**
 * The downstream of the root, grouped by component: the products that pin it (inProducts) and the
 * releases derived from it (its DERIVED_FROM links). Each group holds its releases newest first;
 * groups come newest latest release first.
 */
export function downstreamOf (answer: MapNodeAnswer, root: string): DownstreamGroup[] {
    const groups = new Map<string, DownstreamGroup>()
    const seen = new Set<string>([root])
    const add = (kind: DownstreamKind, rel: MapRelease) => {
        if (!isCanonicalUuid(rel.uuid) || seen.has(rel.uuid)) return
        seen.add(rel.uuid)
        const key = `${kind}:${rel.componentUuid ?? rel.uuid}`
        let g = groups.get(key)
        if (!g) {
            g = { key, kind, componentUuid: rel.componentUuid, componentName: rel.componentName, group: rel.group, releases: [] }
            groups.set(key, g)
        }
        g.releases.push({ ...rel, downstream: key })
    }
    for (const p of answer.release?.inProducts ?? []) {
        if (p?.uuid) add('PINS', { ...releaseOf(p, 1), createdDate: p.createdDate ?? null })
    }
    for (const l of answer.derivedBy ?? []) {
        const src = l?.source
        if (!src?.uuid) continue
        const c = l.sourceComponent
        // A link names its component without a kind: one that carries a document identifier is a document.
        const kind = Array.isArray(c?.documentIdentifiers) && c.documentIdentifiers.length ? 'DOCUMENT' : undefined
        add('DERIVED_FROM', {
            uuid: src.uuid, version: src.version ?? '', componentUuid: c?.uuid ?? null, componentName: c?.name ?? '',
            group: releaseGroup({ type: c?.type, kind }), artifacts: [], holders: [], depth: 1, createdDate: src.createdDate ?? null
        })
    }
    const list = [...groups.values()].map((g) => ({ ...g, releases: newestFirst(g.releases, (r) => r) }))
    return newestFirst(list, (g) => g.releases[0])
}

/**
 * Walks the map upstream from root: from every release the releases it pins, the releases that
 * describe it and the releases it is derived from; from the root only, also the releases its own
 * DESCRIBES links point at (a range through its scope). The root's downstream is read from its own
 * answer and not walked. A release that cannot be read stays on the map as unavailable; the root
 * that cannot be read throws. Room is kept for the latest release of each downstream group: the walk
 * stops early by up to half of maxReleases.
 */
export async function loadReleaseMap (root: string, fetchNode: FetchMapNode,
    limits: { maxDepth?: number, maxReleases?: number } = {}): Promise<ReleaseMap> {
    const maxDepth = limits.maxDepth ?? MAP_MAX_DEPTH
    const maxReleases = limits.maxReleases ?? MAP_MAX_RELEASES
    let upstreamCap = maxReleases
    const releases = new Map<string, MapRelease>()
    const queued = new Set<string>([root])
    const candidates: MapEdge[] = []
    let downstream: DownstreamGroup[] = []
    let truncated = false
    let frontier = [root]
    for (let depth = 0; frontier.length; depth++) {
        const next: string[] = []
        const enqueue = (uuid: unknown) => {
            if (!isCanonicalUuid(uuid) || queued.has(uuid as string)) return
            if (depth + 1 > maxDepth || queued.size >= upstreamCap) {
                truncated = true
                return
            }
            queued.add(uuid as string)
            next.push(uuid as string)
        }
        const answers = await Promise.all(frontier.map((uuid) => fetchNode(uuid, uuid === root).then(
            (answer) => ({ uuid, answer, error: null as unknown }),
            (error) => ({ uuid, answer: null as MapNodeAnswer | null, error }))))
        for (const { uuid, answer, error } of answers) {
            const isRoot = uuid === root
            if (error || !answer?.release) {
                if (isRoot) throw (error ?? new Error('The release could not be read.'))
                releases.set(uuid, unavailableRelease(uuid, depth))
                continue
            }
            const r = answer.release
            releases.set(uuid, releaseOf({ ...r, uuid }, depth))
            if (isRoot) {
                downstream = downstreamOf(answer, root)
                upstreamCap = maxReleases - Math.min(downstream.length, Math.floor(maxReleases / 2))
            }
            for (const p of r.parentReleases ?? []) {
                candidates.push({ from: uuid, to: p?.release, kind: 'PINS' })
                enqueue(p?.release)
            }
            for (const l of answer.describedBy ?? []) {
                candidates.push({ from: l?.source?.uuid, to: uuid, kind: 'DESCRIBES' })
                enqueue(l?.source?.uuid)
            }
            for (const l of answer.outgoing ?? []) {
                if (l?.type !== 'DESCRIBES' && l?.type !== 'DERIVED_FROM') continue
                const targets = l.targetRelease?.uuid ? [l.targetRelease.uuid] : (l.scope?.releases ?? []).map((t: any) => t?.uuid)
                for (const t of targets) {
                    candidates.push({ from: uuid, to: t, kind: l.type })
                    if (isRoot || l.type === 'DERIVED_FROM') enqueue(t)
                }
            }
        }
        frontier = next
    }
    const seen = new Set<string>()
    const edges = candidates.filter((e) => {
        const key = `${e.kind}:${e.from}>${e.to}`
        if (e.from === e.to || !releases.has(e.from) || !releases.has(e.to) || seen.has(key)) return false
        seen.add(key)
        return true
    })
    // A release walked upstream is drawn there, not again downstream.
    downstream = downstream.map((g) => ({ ...g, releases: g.releases.filter((r) => !releases.has(r.uuid)) })).filter((g) => g.releases.length)
    return { root, releases: [...releases.values()], edges, truncated, downstream }
}

export type DownstreamMode = 'LATEST' | 'ALL'
export const DEFAULT_DOWNSTREAM: DownstreamMode = 'LATEST'
/** The Downstream switch of the toolbar. */
export const DOWNSTREAM_OPTIONS: Array<{ label: string, value: DownstreamMode }> = [
    { label: 'Latest per product', value: 'LATEST' },
    { label: 'All', value: 'ALL' }
]

/** A node standing for the releases of a downstream group that are not drawn. */
export interface MapSummary { key: string, kind: DownstreamKind, componentName: string, count: number, label: string }

/** What is drawn: the map's releases and links, the downstream releases shown, and the summaries of the rest. */
export interface MapView {
    root: string
    releases: MapRelease[]
    edges: MapEdge[]
    summaries: MapSummary[]
    truncated: boolean
}

export interface MapViewOptions {
    layout?: MapLayoutKind
    downstream?: DownstreamMode
    /** Downstream groups opened to all their releases. */
    expanded?: Iterable<string>
    /** The artifacts fetched on request, by release uuid: drawn with their release. */
    artifacts?: Map<string, { artifacts: MapArtifact[], holders: MapHolder[] }>
    maxReleases?: number
}

/**
 * What the map draws. Downstream: the latest release of every group first, then the other releases
 * of the groups that are expanded (or all groups with All), newest first, within maxReleases; what is
 * left out of a group is one summary node. Requested artifacts replace a release's own.
 */
export function mapView (map: ReleaseMap, opts: MapViewOptions = {}): MapView {
    const all = (opts.downstream ?? DEFAULT_DOWNSTREAM) === 'ALL'
    const expanded = new Set(opts.expanded ?? [])
    let left = Math.max(0, (opts.maxReleases ?? MAP_MAX_RELEASES) - map.releases.length)
    const shown = new Map<string, MapRelease[]>()
    for (const g of map.downstream) {
        shown.set(g.key, left > 0 ? [g.releases[0]] : [])
        if (left > 0) left--
    }
    let cut = map.downstream.some((g) => !shown.get(g.key)!.length)
    for (const g of map.downstream) {
        if (!all && !expanded.has(g.key)) continue
        const list = shown.get(g.key)!
        for (const r of g.releases.slice(list.length)) {
            if (left <= 0) {
                cut = true
                break
            }
            list.push(r)
            left--
        }
    }
    const withArtifacts = (r: MapRelease): MapRelease => {
        const extra = opts.artifacts?.get(r.uuid)
        return extra && r.group !== 'UNAVAILABLE' ? { ...r, artifacts: extra.artifacts, holders: extra.holders } : r
    }
    const releases = map.releases.map(withArtifacts)
    const edges = [...map.edges]
    const summaries: MapSummary[] = []
    for (const g of map.downstream) {
        const list = shown.get(g.key)!
        for (const r of list) {
            releases.push(withArtifacts(r))
            edges.push({ from: r.uuid, to: map.root, kind: g.kind })
        }
        const count = g.releases.length - list.length
        if (count > 0) {
            summaries.push({
                key: g.key, kind: g.kind, componentName: g.componentName, count,
                label: list.length ? `+${count} older` : `${count} release${count === 1 ? '' : 's'}`
            })
        }
    }
    return { root: map.root, releases, edges, summaries, truncated: map.truncated || cut }
}

export const GROUP_STYLE: Record<ReleaseGroup, { label: string, color: string }> = {
    PRODUCT: { label: 'Product release', color: '#1d4ed8' },
    COMPONENT: { label: 'Component release', color: '#0ea5e9' },
    DOCUMENT_SET: { label: 'Document set release', color: '#6d28d9' },
    DOCUMENT: { label: 'Document release', color: '#a855f7' },
    UNAVAILABLE: { label: 'Release you cannot read', color: '#9ca3af' }
}
export const ARTIFACT_STYLE: Record<ArtifactCategory, { label: string, color: string }> = {
    BOM: { label: 'BOM', color: '#f97316' },
    THREAT_MODEL: { label: 'Threat model', color: '#dc2626' },
    ATTESTATION: { label: 'Attestation / signature', color: '#111827' },
    SECURITY: { label: 'VEX / VDR / scan result', color: '#eab308' },
    OTHER: { label: 'Other artifact', color: '#6b7280' }
}
// The boxes take the colours of the boards' PERT tab: green as its completed tasks, amber as its assigned ones.
export const HOLDER_STYLE: Record<HolderKind, { label: string, color: string }> = {
    SOURCE_CODE: { label: 'Source code entry', color: '#4a9d6e' },
    DELIVERABLE: { label: 'Deliverable', color: '#d9a24a' }
}
export const EDGE_STYLE: Record<MapEdgeKind, { label: string, color: string, dashed: boolean }> = {
    PINS: { label: 'pins', color: '#b0b0b0', dashed: false },
    DESCRIBES: { label: 'describes', color: '#2563eb', dashed: false },
    DERIVED_FROM: { label: 'derived from', color: '#a855f7', dashed: true }
}

export type MapLayoutKind = 'LAYERED' | 'FREE'
export const DEFAULT_MAP_LAYOUT: MapLayoutKind = 'LAYERED'
/** The layouts of the toolbar switch. Layered draws its links as rounded right-angle (taxi) lines. */
export const MAP_LAYOUTS: Record<MapLayoutKind, { label: string, taxi: boolean }> = {
    LAYERED: { label: 'Layered', taxi: true },
    FREE: { label: 'Free', taxi: false }
}
export const MAP_LAYOUT_OPTIONS: Array<{ label: string, value: MapLayoutKind }> =
    (Object.keys(MAP_LAYOUTS) as MapLayoutKind[]).map((k) => ({ label: MAP_LAYOUTS[k].label, value: k }))

/** Room ELK keeps inside a box: its label sits in the top band. */
export const HOLDER_ELK_PADDING = '[top=34,left=12,bottom=12,right=12]'

/**
 * The Cytoscape layout of a kind. Layered is ELK layered, left to right, with the opened release in
 * the first layer (ELK turns the links into it around for the layering only). Free is the force
 * layout (cose).
 */
export function mapLayoutOptions (kind: MapLayoutKind): any {
    if (kind === 'FREE') {
        return {
            name: 'cose',
            animate: false,
            randomize: true,
            padding: 30,
            componentSpacing: 80,
            nodeOverlap: 20,
            nodeRepulsion: (n: any) => n.data('kind') === 'artifact' ? 8000 : 40000,
            idealEdgeLength: (e: any) => e.data('kind') === 'HAS' || e.data('kind') === 'TIE' ? 50 : 160,
            edgeElasticity: (e: any) => e.data('kind') === 'HAS' || e.data('kind') === 'TIE' ? 200 : 60,
            gravity: 0.25,
            numIter: 3000
        }
    }
    return {
        name: 'elk',
        animate: false,
        fit: true,
        padding: 30,
        nodeDimensionsIncludeLabels: true,
        nodeLayoutOptions: (n: any) => {
            if (n.data('root')) return { 'elk.layered.layering.layerConstraint': 'FIRST' }
            if (n.data('kind') === 'holder') return { 'elk.padding': HOLDER_ELK_PADDING }
            return {}
        },
        elk: {
            algorithm: 'layered',
            'elk.direction': 'RIGHT',
            'elk.edgeRouting': 'ORTHOGONAL',
            'elk.layered.spacing.nodeNodeBetweenLayers': 70,
            'elk.spacing.nodeNode': 28,
            'elk.spacing.componentComponent': 60,
            'elk.layered.nodePlacement.strategy': 'BRANDES_KOEPF',
            'elk.layered.considerModelOrder.strategy': 'NODES_AND_EDGES'
        }
    }
}

export interface LegendEntry { key: string, label: string, color: string, shape: 'dot' | 'line' | 'dashed' | 'box' | 'pill' }

// A summary node: a small grey pill, as the PERT tab's blocked tasks.
export const SUMMARY_STYLE = { label: 'Older releases (tap to show)', color: '#b0b0b0' }

/** The legend of the map: only what is on it, releases first, then summaries, boxes, artifacts and links. */
export function legendOf (view: MapView): LegendEntry[] {
    const groups = new Set(view.releases.map((r) => r.group))
    const shown = view.releases.flatMap((r) => r.holders)
    const holderKinds = new Set(shown.map((h) => h.kind))
    const categories = new Set([...view.releases.flatMap((r) => r.artifacts), ...shown.flatMap((h) => h.artifacts)].map((a) => a.category))
    const kinds = new Set(view.edges.map((e) => e.kind))
    return [
        ...(Object.keys(GROUP_STYLE) as ReleaseGroup[]).filter((g) => groups.has(g))
            .map((g) => ({ key: `g:${g}`, label: GROUP_STYLE[g].label, color: GROUP_STYLE[g].color, shape: 'dot' as const })),
        ...(view.summaries.length ? [{ key: 's:SUMMARY', label: SUMMARY_STYLE.label, color: SUMMARY_STYLE.color, shape: 'pill' as const }] : []),
        ...(Object.keys(HOLDER_STYLE) as HolderKind[]).filter((h) => holderKinds.has(h))
            .map((h) => ({ key: `b:${h}`, label: HOLDER_STYLE[h].label, color: HOLDER_STYLE[h].color, shape: 'box' as const })),
        ...(Object.keys(ARTIFACT_STYLE) as ArtifactCategory[]).filter((c) => categories.has(c))
            .map((c) => ({ key: `a:${c}`, label: ARTIFACT_STYLE[c].label, color: ARTIFACT_STYLE[c].color, shape: 'dot' as const })),
        ...(Object.keys(EDGE_STYLE) as MapEdgeKind[]).filter((k) => kinds.has(k))
            .map((k) => ({ key: `e:${k}`, label: EDGE_STYLE[k].label, color: EDGE_STYLE[k].color, shape: EDGE_STYLE[k].dashed ? 'dashed' as const : 'line' as const }))
    ]
}

// Line glyphs drawn on a node (24x24): white on the coloured disc of an artifact, in the group colour on a release card.
const GLYPHS: Record<ReleaseGroup | ArtifactCategory, string> = {
    PRODUCT: '<path d="M12 3l8 4.5v9L12 21l-8-4.5v-9z"/><path d="M4 7.5l8 4.5 8-4.5M12 12v9"/>',
    COMPONENT: '<rect x="7" y="7" width="10" height="10" rx="1"/><path d="M10 4v3M14 4v3M10 17v3M14 17v3M4 10h3M4 14h3M17 10h3M17 14h3"/>',
    DOCUMENT_SET: '<path d="M9 3h7l3 3v12H9z"/><path d="M16 3v3h3M6 6v15h10"/>',
    DOCUMENT: '<path d="M7 3h7l4 4v14H7z"/><path d="M14 3v4h4M9.5 12h6M9.5 15.5h6"/>',
    UNAVAILABLE: '<circle cx="12" cy="12" r="8"/><path d="M6.5 17.5l11-11"/>',
    BOM: '<path d="M9 6h11M9 12h11M9 18h11"/><path d="M4 6h1M4 12h1M4 18h1"/>',
    THREAT_MODEL: '<path d="M12 3l8 3v6c0 4.5-3.4 8-8 9-4.6-1-8-4.5-8-9V6z"/><path d="M12 8v5M12 16v.5"/>',
    ATTESTATION: '<circle cx="12" cy="10" r="6"/><path d="M9.5 10l2 2 3.5-3.5M9 15.5L8 21l4-2 4 2-1-5.5"/>',
    SECURITY: '<rect x="8" y="7" width="8" height="12" rx="4"/><path d="M12 7v12M4 11h4M16 11h4M4 16h4M16 16h4M9 4l1.5 2M15 4l-1.5 2"/>',
    OTHER: '<path d="M7 3h7l4 4v14H7z"/><path d="M14 3v4h4"/>'
}

export function glyphUri (key: ReleaseGroup | ArtifactCategory, stroke = '#ffffff'): string {
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="${stroke}" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">${GLYPHS[key]}</svg>`
    return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`
}

/**
 * The release's label on the map. A name that starts with the name of a product on the map and a
 * dash ("Scribe - System Model") drops that prefix: the map already shows the product.
 */
export function releaseLabel (r: MapRelease, productNames: string[] = []): string {
    if (r.group === 'UNAVAILABLE') return 'Not available'
    let name = r.componentName
    for (const p of productNames) {
        const prefix = `${p} - `
        if (p && name.startsWith(prefix) && name.length > prefix.length) {
            name = name.slice(prefix.length)
            break
        }
    }
    return r.version ? `${name}\n${r.version}` : name
}

/** Where an artifact sits, for the details card: on the release, its source code entry or a deliverable. */
export function artifactPlace (r: MapRelease, holder: MapHolder | null): string {
    const release = [r.componentName, r.version].filter(Boolean).join(' ')
    if (!holder) return `On ${release}`
    if (holder.kind === 'SOURCE_CODE') return `On the source code entry of ${release}`
    return `On deliverable ${holder.name} of ${release}`
}

/** The label of a box: a long name (a registry path, say) keeps its last two segments; the details card shows it whole. */
export function holderLabel (h: MapHolder, max = 40): string {
    if (h.name.length <= max) return h.name
    const parts = h.name.split('/').filter(Boolean)
    const tail = parts.slice(-2).join('/')
    const short = parts.length > 1 && tail.length <= max ? `.../${tail}` : `${h.name.slice(0, max - 3)}...`
    return short.length < h.name.length ? short : h.name
}

/** The width of a release card, from its longest label line, so a long component name fits beside the glyph. */
export function cardWidth (label: string, root = false): number {
    const longest = Math.max(0, ...label.split('\n').map((l) => l.length))
    const width = Math.min(300, Math.max(160, Math.round(longest * 6.8) + 56))
    return root ? width + 20 : width
}

export function summaryId (key: string): string {
    return `more:${key}`
}

export function holderId (r: MapRelease, h: MapHolder): string {
    return `${r.uuid}/${h.kind === 'SOURCE_CODE' ? 'sce' : 'dlv'}/${h.uuid}`
}

/**
 * The Cytoscape elements of the map: a node per release and per artifact, an edge per link. The
 * source code entry and each deliverable shown are a compound node (a box) holding their artifacts,
 * linked from their release. With the Layered layout, links are drawn as taxi lines.
 */
export function mapElements (map: MapView, opts: MapViewOptions = {}): any[] {
    const nodes: any[] = []
    const edges: any[] = []
    const productNames = [...new Set(map.releases.filter((r) => r.group === 'PRODUCT').map((r) => r.componentName))]
        .sort((a, b) => b.length - a.length)
    const taxi = MAP_LAYOUTS[opts.layout ?? DEFAULT_MAP_LAYOUT].taxi
    const pushArtifact = (r: MapRelease, owner: string, a: MapArtifact, holder: MapHolder | null) => {
        const id = `${owner}/${a.uuid}`
        nodes.push({
            group: 'nodes',
            data: {
                id, kind: 'artifact', release: r.uuid, artifact: a.uuid, label: a.type.replace(/_/g, ' '),
                category: a.category, color: ARTIFACT_STYLE[a.category].color, icon: glyphUri(a.category),
                ...(holder ? { parent: owner, holder: holder.uuid, holderKind: holder.kind } : {})
            }
        })
        if (!holder) edges.push({ group: 'edges', data: { id: `has:${id}`, source: r.uuid, target: id, kind: 'HAS' } })
    }
    for (const r of map.releases) {
        const color = GROUP_STYLE[r.group].color
        const label = releaseLabel(r, productNames)
        const root = r.uuid === map.root
        nodes.push({
            group: 'nodes',
            data: { id: r.uuid, kind: 'release', label, group: r.group, root, color, icon: glyphUri(r.group, color), width: cardWidth(label, root) }
        })
        for (const a of r.artifacts) pushArtifact(r, r.uuid, a, null)
        for (const h of r.holders) {
            const id = holderId(r, h)
            nodes.push({
                group: 'nodes',
                data: { id, kind: 'holder', release: r.uuid, holder: h.uuid, holderKind: h.kind, label: holderLabel(h), color: HOLDER_STYLE[h.kind].color }
            })
            edges.push({ group: 'edges', data: { id: `has:${id}`, source: r.uuid, target: id, kind: 'HAS' } })
            for (const a of h.artifacts) {
                pushArtifact(r, id, a, h)
                // The force layout does not pull on a link to a box, so in Free an unseen link from the
                // release to each artifact in the box keeps the box next to its release.
                if (!taxi) edges.push({ group: 'edges', data: { id: `tie:${id}/${a.uuid}`, source: r.uuid, target: `${id}/${a.uuid}`, kind: 'TIE' } })
            }
        }
    }
    for (const e of map.edges) {
        const style = EDGE_STYLE[e.kind]
        edges.push({
            group: 'edges',
            data: { id: `${e.kind}:${e.from}>${e.to}`, source: e.from, target: e.to, kind: e.kind, label: style.label, color: style.color }
        })
    }
    for (const sm of map.summaries) {
        const id = summaryId(sm.key)
        nodes.push({ group: 'nodes', data: { id, kind: 'summary', summary: sm.key, label: sm.label, color: SUMMARY_STYLE.color } })
        edges.push({ group: 'edges', data: { id: `MORE:${id}>${map.root}`, source: id, target: map.root, kind: 'MORE' } })
    }
    if (taxi) for (const e of edges) e.classes = 'taxi'
    return [...nodes, ...edges]
}
