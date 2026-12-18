import { describe, it, expect, vi } from 'vitest'
import { FindingSubject } from './findingSources'

// TPF-325: the Sources and Details columns of the findings table, without and with a source
// context. metrics.ts reaches the GraphQL client, which starts Keycloak on import; these column
// builders never query, so a stub client is enough.
vi.mock('@/utils/graphql', () => ({ default: {} }))
const { buildVulnerabilityColumns } = await import('./metrics')

const h = (tag: any, props: any, children: any) => ({ tag, props, children })
const Stub = {}
const RouterLink = { name: 'RouterLink' }

type Node = { tag: any, props: any, children: any }
const isNode = (x: any): x is Node => !!x && typeof x === 'object' && 'tag' in x
const kids = (n: Node): any[] => {
    const c = typeof n.children === 'function' ? n.children() : n.children
    return Array.isArray(c) ? c : (c === undefined || c === null ? [] : [c])
}
const nodes = (root: any): Node[] => isNode(root) ? [root, ...kids(root).flatMap(nodes)] : []
const text = (root: any): string => isNode(root) ? kids(root).map(text).join('') : (root === undefined || root === null ? '' : String(root))

const column = (columns: any[], key: string) => columns.find((c) => c.key === key)
const releaseRow = { type: 'Vulnerability', id: 'CVE-1', purl: 'pkg:npm/a@1', severity: 'HIGH', details: '-',
    sources: [{ release: 'r1', releaseDetails: { version: '1.0.0', componentDetails: { name: 'api' } }, artifactDetails: { type: 'BOM' } }] }
const OPERATIONAL = 'OPERATIONAL: Unmatched deployed image. Digest: sha256:abc. Image: <script>alert(1)</script>. Namespaces: ns-a. Likely a Helm chart archive: a sender named helmsender* reported this digest without an image name (not verified).'
const ownRow = { type: 'Violation', id: 'OPERATIONAL', purl: 'pkg:oci/unknown@sha256:abc', severity: '-', details: OPERATIONAL, sources: [{ instance: 'i1' }] }

describe('the Sources and Details columns (TPF-325)', () => {
    it('T-3029 without a source context both columns are cut to one line and an own source draws nothing', () => {
        const columns = buildVulnerabilityColumns(h, Stub, Stub, Stub, RouterLink, { data: [] }) as any[]
        expect(column(columns, 'sources').ellipsis).toEqual({ tooltip: true })
        expect(column(columns, 'details').ellipsis).toEqual({ tooltip: true })
        const releaseCell = column(columns, 'sources').render(releaseRow)
        const [link] = nodes(releaseCell).filter((n) => n.tag === RouterLink)
        expect(link.props.to).toEqual({ name: 'ReleaseView', params: { uuid: 'r1' } })
        expect(text(releaseCell)).toBe('api 1.0.0, BOM')
        expect(text(column(columns, 'sources').render(ownRow))).toBe('')
        // the details cell is the bare span it always was
        expect(column(columns, 'details').render(ownRow).tag).toBe('span')
    })

    it('T-3029 with a source context neither column is cut, the own source reads This instance, and the whole text wraps', () => {
        const context = { subject: FindingSubject.INSTANCE, instanceUuid: 'i1', children: [] }
        const columns = buildVulnerabilityColumns(h, Stub, Stub, Stub, RouterLink, { data: [], sourceContext: () => context }) as any[]
        expect(column(columns, 'sources').ellipsis).toBeUndefined()
        expect(column(columns, 'details').ellipsis).toBeUndefined()
        const own = column(columns, 'sources').render(ownRow)
        expect(text(own)).toBe('This instance')
        expect(own.props.style).toContain('white-space: normal')
        expect(text(column(columns, 'sources').render(releaseRow))).toBe('api 1.0.0, BOM')
        const details = column(columns, 'details').render(ownRow)
        expect(details.props.style).toContain('white-space: normal')
        // the served text whole, as one literal string child
        expect(nodes(details).flatMap((n) => kids(n)).filter((c) => typeof c === 'string')).toContain(OPERATIONAL)
        expect(nodes(details).some((n) => n.props && 'innerHTML' in n.props)).toBe(false)
    })

    it('T-3029 a source context that yields nothing keeps the release columns', () => {
        const columns = buildVulnerabilityColumns(h, Stub, Stub, Stub, RouterLink, { data: [], sourceContext: () => undefined }) as any[]
        expect(column(columns, 'sources').ellipsis).toEqual({ tooltip: true })
        expect(text(column(columns, 'sources').render(ownRow))).toBe('')
    })
})
