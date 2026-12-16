// The Map tab of the release page: one picture of a release, what it pins, what describes it, what it
// is derived from and the artifacts of each. The map is walked out from the release, one hop per
// round, and stops at MAP_MAX_DEPTH hops or MAP_MAX_RELEASES releases.
import { isCanonicalUuid } from '@/utils/releaseReferences'

export const MAP_MAX_DEPTH = 3
export const MAP_MAX_RELEASES = 80

export type MapEdgeKind = 'PINS' | 'DESCRIBES' | 'DERIVED_FROM'
export type ReleaseGroup = 'PRODUCT' | 'COMPONENT' | 'DOCUMENT_SET' | 'DOCUMENT' | 'UNAVAILABLE'
export type ArtifactCategory = 'BOM' | 'THREAT_MODEL' | 'ATTESTATION' | 'SECURITY' | 'OTHER'

export interface MapArtifact { uuid: string, name: string, type: string, category: ArtifactCategory }
export interface MapRelease {
    uuid: string
    version: string
    componentUuid: string | null
    componentName: string
    group: ReleaseGroup
    artifacts: MapArtifact[]
    depth: number
}
export interface MapEdge { from: string, to: string, kind: MapEdgeKind }
export interface ReleaseMap { root: string, releases: MapRelease[], edges: MapEdge[], truncated: boolean }

/** One answer of ReleaseMapNodeGql. */
export interface MapNodeAnswer {
    release: any
    outgoing?: any[] | null
    describedBy?: any[] | null
    derivedBy?: any[] | null
}
export type FetchMapNode = (releaseUuid: string, root: boolean) => Promise<MapNodeAnswer>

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

function releaseOf (r: any, depth: number): MapRelease {
    return {
        uuid: r.uuid,
        version: r.version ?? '',
        componentUuid: r.componentDetails?.uuid ?? null,
        componentName: r.componentDetails?.name ?? '',
        group: releaseGroup(r.componentDetails),
        artifacts: (r.artifactDetails ?? []).filter((a: any) => a?.uuid).map((a: any) => ({
            uuid: a.uuid, name: a.displayIdentifier || a.type || a.uuid, type: a.type ?? '', category: artifactCategory(a.type)
        })),
        depth
    }
}

function unavailableRelease (uuid: string, depth: number): MapRelease {
    return { uuid, version: '', componentUuid: null, componentName: '', group: 'UNAVAILABLE', artifacts: [], depth }
}

/**
 * Walks the map out from root. From every release: the releases it pins, the releases that describe
 * it or are derived from it, and the releases it is derived from. From the root only, also the
 * releases its own links point at (a range through its scope) and the products that pin it. A
 * release that cannot be read stays on the map as unavailable; the root that cannot be read throws.
 */
export async function loadReleaseMap (root: string, fetchNode: FetchMapNode,
    limits: { maxDepth?: number, maxReleases?: number } = {}): Promise<ReleaseMap> {
    const maxDepth = limits.maxDepth ?? MAP_MAX_DEPTH
    const maxReleases = limits.maxReleases ?? MAP_MAX_RELEASES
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
    return { root, releases: [...releases.values()], edges, truncated }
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
export const EDGE_STYLE: Record<MapEdgeKind, { label: string, color: string, dashed: boolean }> = {
    PINS: { label: 'pins', color: '#94a3b8', dashed: false },
    DESCRIBES: { label: 'describes', color: '#2563eb', dashed: false },
    DERIVED_FROM: { label: 'derived from', color: '#a855f7', dashed: true }
}

export interface LegendEntry { key: string, label: string, color: string, shape: 'dot' | 'line' | 'dashed' }

/** The legend of the map: only what is on it, releases first, then artifacts, then links. */
export function legendOf (map: ReleaseMap): LegendEntry[] {
    const groups = new Set(map.releases.map((r) => r.group))
    const categories = new Set(map.releases.flatMap((r) => r.artifacts.map((a) => a.category)))
    const kinds = new Set(map.edges.map((e) => e.kind))
    return [
        ...(Object.keys(GROUP_STYLE) as ReleaseGroup[]).filter((g) => groups.has(g))
            .map((g) => ({ key: `g:${g}`, label: GROUP_STYLE[g].label, color: GROUP_STYLE[g].color, shape: 'dot' as const })),
        ...(Object.keys(ARTIFACT_STYLE) as ArtifactCategory[]).filter((c) => categories.has(c))
            .map((c) => ({ key: `a:${c}`, label: ARTIFACT_STYLE[c].label, color: ARTIFACT_STYLE[c].color, shape: 'dot' as const })),
        ...(Object.keys(EDGE_STYLE) as MapEdgeKind[]).filter((k) => kinds.has(k))
            .map((k) => ({ key: `e:${k}`, label: EDGE_STYLE[k].label, color: EDGE_STYLE[k].color, shape: EDGE_STYLE[k].dashed ? 'dashed' as const : 'line' as const }))
    ]
}

// White line glyphs drawn on the coloured disc of a node (24x24).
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

export function glyphUri (key: ReleaseGroup | ArtifactCategory): string {
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">${GLYPHS[key]}</svg>`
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

/** The Cytoscape elements of the map: a node per release and per artifact, an edge per link. */
export function mapElements (map: ReleaseMap): any[] {
    const nodes: any[] = []
    const edges: any[] = []
    const productNames = [...new Set(map.releases.filter((r) => r.group === 'PRODUCT').map((r) => r.componentName))]
        .sort((a, b) => b.length - a.length)
    for (const r of map.releases) {
        nodes.push({
            group: 'nodes',
            data: {
                id: r.uuid, kind: 'release', label: releaseLabel(r, productNames), group: r.group, root: r.uuid === map.root,
                color: GROUP_STYLE[r.group].color, icon: glyphUri(r.group)
            }
        })
        for (const a of r.artifacts) {
            const id = `${r.uuid}/${a.uuid}`
            nodes.push({
                group: 'nodes',
                data: {
                    id, kind: 'artifact', release: r.uuid, artifact: a.uuid, label: a.type.replace(/_/g, ' '),
                    category: a.category, color: ARTIFACT_STYLE[a.category].color, icon: glyphUri(a.category)
                }
            })
            edges.push({ group: 'edges', data: { id: `has:${id}`, source: r.uuid, target: id, kind: 'HAS' } })
        }
    }
    for (const e of map.edges) {
        const style = EDGE_STYLE[e.kind]
        edges.push({
            group: 'edges',
            data: { id: `${e.kind}:${e.from}>${e.to}`, source: e.from, target: e.to, kind: e.kind, label: style.label, color: style.color }
        })
    }
    return [...nodes, ...edges]
}
