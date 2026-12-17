// The Map tab of the release page: one picture of a release, what it pins, what describes it, what it
// is derived from and the artifacts of each. The map is walked out from the release, one hop per
// round, and stops at MAP_MAX_DEPTH hops or MAP_MAX_RELEASES releases. Besides its own artifacts, a
// release can show the artifacts of its source code entry and of its outbound deliverables, each in a
// box of its own: for the opened release always, for the others only with Show all artifacts.
import { isCanonicalUuid } from '@/utils/releaseReferences'

export const MAP_MAX_DEPTH = 3
export const MAP_MAX_RELEASES = 80

export type MapEdgeKind = 'PINS' | 'DESCRIBES' | 'DERIVED_FROM'
export type ReleaseGroup = 'PRODUCT' | 'COMPONENT' | 'DOCUMENT_SET' | 'DOCUMENT' | 'UNAVAILABLE'
export type ArtifactCategory = 'BOM' | 'THREAT_MODEL' | 'ATTESTATION' | 'SECURITY' | 'OTHER'

export type HolderKind = 'SOURCE_CODE' | 'DELIVERABLE'

export interface MapArtifact { uuid: string, name: string, type: string, category: ArtifactCategory }
/** A source code entry or an outbound deliverable of a release, drawn as a box holding its artifacts. */
export interface MapHolder { kind: HolderKind, uuid: string, name: string, artifacts: MapArtifact[] }
export interface MapRelease {
    uuid: string
    version: string
    componentUuid: string | null
    componentName: string
    group: ReleaseGroup
    artifacts: MapArtifact[]
    /** Empty when they were not asked for (a release other than the root without Show all artifacts). */
    holders: MapHolder[]
    depth: number
}
export interface MapEdge { from: string, to: string, kind: MapEdgeKind }
export interface ReleaseMap {
    root: string
    releases: MapRelease[]
    edges: MapEdge[]
    truncated: boolean
    /** Whether the source code entry and deliverable artifacts were asked for every release, not only the root. */
    allArtifacts: boolean
}

/** One answer of ReleaseMapNodeGql. */
export interface MapNodeAnswer {
    release: any
    outgoing?: any[] | null
    describedBy?: any[] | null
    derivedBy?: any[] | null
}
/** Fetches one release; withArtifacts asks for its source code entry and deliverable artifacts too. */
export type FetchMapNode = (releaseUuid: string, root: boolean, withArtifacts: boolean) => Promise<MapNodeAnswer>

/**
 * The variables of ReleaseMapNodeGql. The source code entry and deliverables of a release are asked
 * only for the root, or for every release with Show all artifacts: the map fetches up to
 * MAP_MAX_RELEASES releases, one query each.
 */
export function mapNodeVariables (releaseUuid: string, root: boolean, allArtifacts: boolean) {
    return { releaseUuid, root, artifacts: root || allArtifacts }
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
        uuid: a.uuid, name: a.displayIdentifier || a.type || a.uuid, type: a.type ?? '', category: artifactCategory(a.type)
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

function releaseOf (r: any, depth: number): MapRelease {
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

/**
 * Walks the map out from root. From every release: the releases it pins, the releases that describe
 * it or are derived from it, and the releases it is derived from. From the root only, also the
 * releases its own links point at (a range through its scope) and the products that pin it. A
 * release that cannot be read stays on the map as unavailable; the root that cannot be read throws.
 */
export async function loadReleaseMap (root: string, fetchNode: FetchMapNode,
    limits: { maxDepth?: number, maxReleases?: number, allArtifacts?: boolean } = {}): Promise<ReleaseMap> {
    const maxDepth = limits.maxDepth ?? MAP_MAX_DEPTH
    const maxReleases = limits.maxReleases ?? MAP_MAX_RELEASES
    const allArtifacts = limits.allArtifacts ?? false
    const releases = new Map<string, MapRelease>()
    const queued = new Set<string>([root])
    const candidates: MapEdge[] = []
    let truncated = false
    let frontier = [root]
    for (let depth = 0; frontier.length; depth++) {
        const next: string[] = []
        const enqueue = (uuid: unknown) => {
            if (!isCanonicalUuid(uuid) || queued.has(uuid as string)) return
            if (depth + 1 > maxDepth || queued.size >= maxReleases) {
                truncated = true
                return
            }
            queued.add(uuid as string)
            next.push(uuid as string)
        }
        const answers = await Promise.all(frontier.map((uuid) => fetchNode(uuid, uuid === root, uuid === root || allArtifacts).then(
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
            for (const p of r.parentReleases ?? []) {
                candidates.push({ from: uuid, to: p?.release, kind: 'PINS' })
                enqueue(p?.release)
            }
            for (const l of answer.describedBy ?? []) {
                candidates.push({ from: l?.source?.uuid, to: uuid, kind: 'DESCRIBES' })
                enqueue(l?.source?.uuid)
            }
            for (const l of answer.derivedBy ?? []) {
                candidates.push({ from: l?.source?.uuid, to: uuid, kind: 'DERIVED_FROM' })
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
            if (isRoot) {
                for (const p of r.inProducts ?? []) {
                    candidates.push({ from: p?.uuid, to: uuid, kind: 'PINS' })
                    enqueue(p?.uuid)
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
    return { root, releases: [...releases.values()], edges, truncated, allArtifacts }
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

export interface MapViewOptions { allArtifacts?: boolean, layout?: MapLayoutKind }

/** The boxes drawn for a release: always for the root, for the others only with Show all artifacts. */
export function holdersShown (map: ReleaseMap, r: MapRelease, opts: MapViewOptions = {}): MapHolder[] {
    return r.uuid === map.root || opts.allArtifacts ? r.holders : []
}

export interface LegendEntry { key: string, label: string, color: string, shape: 'dot' | 'line' | 'dashed' | 'box' }

/** The legend of the map: only what is on it, releases first, then boxes, artifacts and links. */
export function legendOf (map: ReleaseMap, opts: MapViewOptions = {}): LegendEntry[] {
    const groups = new Set(map.releases.map((r) => r.group))
    const shown = map.releases.flatMap((r) => holdersShown(map, r, opts))
    const holderKinds = new Set(shown.map((h) => h.kind))
    const categories = new Set([...map.releases.flatMap((r) => r.artifacts), ...shown.flatMap((h) => h.artifacts)].map((a) => a.category))
    const kinds = new Set(map.edges.map((e) => e.kind))
    return [
        ...(Object.keys(GROUP_STYLE) as ReleaseGroup[]).filter((g) => groups.has(g))
            .map((g) => ({ key: `g:${g}`, label: GROUP_STYLE[g].label, color: GROUP_STYLE[g].color, shape: 'dot' as const })),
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

export function holderId (r: MapRelease, h: MapHolder): string {
    return `${r.uuid}/${h.kind === 'SOURCE_CODE' ? 'sce' : 'dlv'}/${h.uuid}`
}

/**
 * The Cytoscape elements of the map: a node per release and per artifact, an edge per link. The
 * source code entry and each deliverable shown are a compound node (a box) holding their artifacts,
 * linked from their release. With the Layered layout, links are drawn as taxi lines.
 */
export function mapElements (map: ReleaseMap, opts: MapViewOptions = {}): any[] {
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
        for (const h of holdersShown(map, r, opts)) {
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
    if (taxi) for (const e of edges) e.classes = 'taxi'
    return [...nodes, ...edges]
}
