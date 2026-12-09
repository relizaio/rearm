import { describe, it, expect } from 'vitest'
import { renderFindingSources, FindingSubject, SOURCE_LIST_LIMIT, type FindingSourceContext } from './findingSources'

// TPF-325: the Sources cell of a row of an instance's or cluster's findings document. h() is a
// stand-in that records tag, props and children, so every node and text of the cell can be read.
const h = (tag: any, props: any, children: any) => ({ tag, props, children })
const RouterLink = { name: 'RouterLink' }

type Node = { tag: any, props: any, children: any }
const isNode = (x: any): x is Node => !!x && typeof x === 'object' && 'tag' in x
const kids = (n: Node): any[] => {
    const c = typeof n.children === 'function' ? n.children() : n.children
    return Array.isArray(c) ? c : (c === undefined || c === null ? [] : [c])
}
/** Every node of a tree, depth first. */
const nodes = (root: any): Node[] => isNode(root) ? [root, ...kids(root).flatMap(nodes)] : []
/** The whole text of a tree. */
const text = (root: any): string => isNode(root) ? kids(root).map(text).join('') : (root === undefined || root === null ? '' : String(root))
const links = (root: any) => nodes(root).filter((n) => n.tag === RouterLink)
/** The labelled lists of a cluster cell: the label and the text of each entry span. */
const lists = (root: any) => kids(root).map((list: Node) => {
    const [label, ...rest] = kids(list)
    return { label: text(label), entries: rest.filter(isNode).map(text), tail: rest.filter((x) => typeof x === 'string').join('') }
})

const instanceContext: FindingSourceContext = { subject: FindingSubject.INSTANCE, instanceUuid: 'i1', children: [] }
const r1 = { release: 'r1', artifact: 'a1', releaseDetails: { version: '1.2.3', componentDetails: { name: 'api' } }, artifactDetails: { type: 'CONTAINER' } }
const r2 = { release: 'r2', artifact: 'a2' }

describe('renderFindingSources (TPF-325)', () => {
    it('T-3025 an instance subject: a release link, a release without details by its uuid, and the instance itself', () => {
        const cell = renderFindingSources(h, RouterLink, [r1, r2, { instance: 'i1' }], instanceContext)
        const [link] = links(cell)
        expect(link.props.to).toEqual({ name: 'ReleaseView', params: { uuid: 'r1' } })
        expect(text(link)).toBe('api 1.2.3, ')
        const all = text(cell)
        expect(all).toContain('api 1.2.3, CONTAINER')
        expect(all).toContain('Release r2')
        expect(all).toContain('This instance')
        expect(links(cell)).toHaveLength(2)
        expect(links(cell)[1].props.to.params.uuid).toBe('r2')
        expect(nodes(cell).filter((n) => n.tag === 'hr')).toHaveLength(2)
    })

    it('T-3025 without sources the cell is a dash', () => {
        expect(renderFindingSources(h, RouterLink, [], instanceContext)).toBe('-')
        expect(renderFindingSources(h, RouterLink, null, instanceContext)).toBe('-')
    })

    it('T-3026 a cluster subject: the children by namespace, uri or uuid in served order with their state, then each release once', () => {
        const context: FindingSourceContext = {
            subject: FindingSubject.CLUSTER,
            instanceUuid: 'cl1',
            children: [{ uuid: 'c1', namespace: 'ns-a', uri: 'c1.example.com', name: 'one' }, { uuid: 'c2', namespace: 'ns-b' }, { uuid: 'c3', uri: 'c3.example.com' }]
        }
        const sources = [r1, r2, { ...r1, artifact: 'a9' }, { instance: 'c1' }, { instance: 'c2', analysisState: 'FALSE_POSITIVE' },
            { instance: 'c9' }, { instance: 'c3' }]
        const cell = renderFindingSources(h, RouterLink, sources, context)
        const [namespaces, releases] = lists(cell)
        expect(namespaces.label).toBe('Namespaces:')
        expect(namespaces.entries).toEqual(['ns-a', 'ns-b (FALSE_POSITIVE)', 'c9', 'c3.example.com'])
        expect(releases.label).toBe('Releases:')
        expect(releases.entries).toEqual(['api 1.2.3', 'Release r2'])
        expect(links(cell).map((l) => l.props.to.params.uuid)).toEqual(['r1', 'r2'])
    })

    it('T-3026 a cluster row without stamps has no Namespaces list, and without releases no Releases list', () => {
        const context: FindingSourceContext = { subject: FindingSubject.CLUSTER, instanceUuid: 'cl1', children: [] }
        expect(lists(renderFindingSources(h, RouterLink, [r1], context)).map((l) => l.label)).toEqual(['Releases:'])
        expect(lists(renderFindingSources(h, RouterLink, [{ instance: 'c1' }], context)).map((l) => l.label)).toEqual(['Namespaces:'])
        expect(text(renderFindingSources(h, RouterLink, [r1], context))).not.toContain('Namespaces:')
    })

    it('T-3027 a list is cut at the limit with the count of the rest', () => {
        const context: FindingSourceContext = { subject: FindingSubject.CLUSTER, instanceUuid: 'cl1', children: [] }
        const stamps = (n: number) => Array.from({ length: n }, (_, i) => ({ instance: `c${i}` }))
        const [over] = lists(renderFindingSources(h, RouterLink, stamps(SOURCE_LIST_LIMIT + 3), context))
        expect(SOURCE_LIST_LIMIT).toBe(20)
        expect(over.entries).toHaveLength(20)
        expect(over.entries[19]).toBe('c19')
        expect(over.tail.trim().endsWith('(+3 more)')).toBe(true)
        const [exact] = lists(renderFindingSources(h, RouterLink, stamps(SOURCE_LIST_LIMIT), context))
        expect(exact.entries).toHaveLength(20)
        expect(text(renderFindingSources(h, RouterLink, stamps(SOURCE_LIST_LIMIT), context))).not.toContain('more)')
    })

    it('T-3028 served text with markup comes out as literal text, never as HTML', () => {
        const markup = ['<img src=x onerror=1>', '<script>alert(1)</script>', '<a href="javascript:alert(1)">x</a>', 'line one\nline two']
        for (const served of markup) {
            const release = { release: 'r1', releaseDetails: { version: '1', componentDetails: { name: served } } }
            const context: FindingSourceContext = { subject: FindingSubject.CLUSTER, instanceUuid: 'cl1', children: [{ uuid: 'c1', namespace: served }] }
            for (const cell of [renderFindingSources(h, RouterLink, [release, { instance: 'c1' }], context),
                renderFindingSources(h, RouterLink, [release], instanceContext)]) {
                const all = nodes(cell)
                expect(all.some((n) => n.props && ('innerHTML' in n.props || 'href' in n.props))).toBe(false)
                expect(all.some((n) => typeof n.tag === 'string' && !['div', 'span', 'hr'].includes(n.tag))).toBe(false)
                const strings = all.flatMap((n) => kids(n)).filter((c) => typeof c === 'string')
                expect(strings.some((s) => s.includes(served))).toBe(true)
            }
            const [namespaces] = lists(renderFindingSources(h, RouterLink, [{ instance: 'c1' }], { subject: FindingSubject.CLUSTER, instanceUuid: 'cl1', children: [{ uuid: 'c1', namespace: served }] }))
            expect(namespaces.entries).toEqual([served])
        }
    })
})
