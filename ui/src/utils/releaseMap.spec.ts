import { describe, expect, it } from 'vitest'
import {
    MAP_MAX_RELEASES, artifactCategory, glyphUri, legendOf, loadReleaseMap, mapElements, releaseGroup, releaseLabel,
    type MapNodeAnswer
} from './releaseMap'

// The Map tab of the release page: walking the map out from a release, and the elements it draws.

const u = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`
const PRODUCT = { uuid: u(900), name: 'Scribe', type: 'PRODUCT', kind: 'GENERIC' }
const LIB = { uuid: u(901), name: 'Lib', type: 'COMPONENT', kind: 'GENERIC' }
const SET = { uuid: u(902), name: 'Threat Modeling', type: 'PRODUCT', kind: 'DOCUMENT' }
const SM = { uuid: u(903), name: 'System Model', type: 'COMPONENT', kind: 'DOCUMENT' }
const TM = { uuid: u(904), name: 'Threat Model', type: 'COMPONENT', kind: 'DOCUMENT' }

const P1 = u(1); const P2 = u(2); const L1 = u(3); const S1 = u(4); const SM2 = u(5); const TM2 = u(6)

function rel (uuid: string, version: string, componentDetails: any, extra: any = {}) {
    return { uuid, version, componentDetails, artifactDetails: [], parentReleases: [], ...extra }
}
const ANSWERS: Record<string, MapNodeAnswer> = {
    [P1]: {
        release: rel(P1, '1.0.0', PRODUCT, { parentReleases: [{ release: L1 }], inProducts: [] }),
        outgoing: [], describedBy: [{ uuid: u(100), source: { uuid: S1 } }], derivedBy: []
    },
    [L1]: { release: rel(L1, '1.0.0', LIB, { artifactDetails: [{ uuid: u(200), displayIdentifier: 'lib.cdx.json', type: 'BOM' }] }), outgoing: [], describedBy: [], derivedBy: [] },
    [S1]: {
        release: rel(S1, '1.0.0', SET, { parentReleases: [{ release: SM2 }, { release: TM2 }] }),
        outgoing: [{ uuid: u(100), type: 'DESCRIBES', targetRelease: null }], describedBy: [], derivedBy: []
    },
    [SM2]: {
        release: rel(SM2, '2', SM, { artifactDetails: [{ uuid: u(201), displayIdentifier: 'system.json', type: 'BOM' }] }),
        outgoing: [], describedBy: [], derivedBy: [{ uuid: u(101), source: { uuid: TM2 } }]
    },
    [TM2]: {
        release: rel(TM2, '2', TM, { artifactDetails: [{ uuid: u(202), displayIdentifier: 'tm.json', type: 'THREAT_MODEL' }] }),
        outgoing: [{ uuid: u(101), type: 'DERIVED_FROM', targetRelease: { uuid: SM2 } }], describedBy: [], derivedBy: []
    }
}

function fetcher (answers: Record<string, any>, calls: Array<[string, boolean]> = []) {
    return async (uuid: string, root: boolean) => {
        calls.push([uuid, root])
        const a = answers[uuid]
        if (a instanceof Error) throw a
        return JSON.parse(JSON.stringify(a ?? { release: null }))
    }
}

describe('loadReleaseMap', () => {
    it('reaches the pins, the describing set, its documents and the derivation, each release fetched once', async () => {
        const calls: Array<[string, boolean]> = []
        const m = await loadReleaseMap(P1, fetcher(ANSWERS, calls))
        expect(calls.map((c) => c[0]).sort()).toEqual([P1, L1, S1, SM2, TM2].sort())
        expect(calls.filter((c) => c[1]).map((c) => c[0])).toEqual([P1])
        expect(m.truncated).toBe(false)
        expect(Object.fromEntries(m.releases.map((r) => [r.uuid, r.depth]))).toEqual({ [P1]: 0, [L1]: 1, [S1]: 1, [SM2]: 2, [TM2]: 2 })
        expect(m.edges).toEqual(expect.arrayContaining([
            { from: P1, to: L1, kind: 'PINS' },
            { from: S1, to: P1, kind: 'DESCRIBES' },
            { from: S1, to: SM2, kind: 'PINS' },
            { from: S1, to: TM2, kind: 'PINS' },
            { from: TM2, to: SM2, kind: 'DERIVED_FROM' }
        ]))
        // The derivation is seen from both ends and drawn once.
        expect(m.edges.filter((e) => e.kind === 'DERIVED_FROM')).toHaveLength(1)
        expect(m.edges).toHaveLength(5)
    })

    it('follows a range of the root through its scope, and the products that pin the root', async () => {
        const answers = {
            [S1]: {
                release: rel(S1, '1.0.0', SET, { inProducts: [{ uuid: u(50) }] }),
                outgoing: [{ uuid: u(100), type: 'DESCRIBES', targetRelease: null, scope: { releases: [{ uuid: P1 }, { uuid: P2 }] } }],
                describedBy: [], derivedBy: []
            },
            [P1]: { release: rel(P1, '1.0.0', PRODUCT), outgoing: [], describedBy: [], derivedBy: [] },
            [P2]: { release: rel(P2, '2.0.0', PRODUCT), outgoing: [], describedBy: [], derivedBy: [] },
            [u(50)]: { release: rel(u(50), '9', PRODUCT), outgoing: [], describedBy: [], derivedBy: [] }
        }
        const m = await loadReleaseMap(S1, fetcher(answers))
        expect(m.edges).toEqual([
            { from: S1, to: P1, kind: 'DESCRIBES' },
            { from: S1, to: P2, kind: 'DESCRIBES' },
            { from: u(50), to: S1, kind: 'PINS' }
        ])
    })

    it('does not walk a describes link of a release other than the root', async () => {
        const answers = {
            [P1]: { release: rel(P1, '1.0.0', PRODUCT, { parentReleases: [{ release: S1 }] }), outgoing: [], describedBy: [], derivedBy: [] },
            [S1]: {
                release: rel(S1, '1.0.0', SET),
                outgoing: [{ uuid: u(100), type: 'DESCRIBES', targetRelease: { uuid: P2 } }], describedBy: [], derivedBy: []
            }
        }
        const calls: Array<[string, boolean]> = []
        const m = await loadReleaseMap(P1, fetcher(answers, calls))
        expect(calls.map((c) => c[0])).toEqual([P1, S1])
        expect(m.edges).toEqual([{ from: P1, to: S1, kind: 'PINS' }])
    })

    it('keeps a release it cannot read as unavailable, and throws only for the root', async () => {
        const answers = {
            [P1]: { release: rel(P1, '1.0.0', PRODUCT, { parentReleases: [{ release: L1 }] }), outgoing: [], describedBy: [], derivedBy: [] },
            [L1]: new Error('Not authorized')
        }
        const m = await loadReleaseMap(P1, fetcher(answers))
        expect(m.releases.find((r) => r.uuid === L1)?.group).toBe('UNAVAILABLE')
        expect(m.edges).toEqual([{ from: P1, to: L1, kind: 'PINS' }])
        await expect(loadReleaseMap(L1, fetcher(answers))).rejects.toThrow('Not authorized')
        await expect(loadReleaseMap(P2, fetcher(answers))).rejects.toThrow('could not be read')
    })

    it('stops at the depth and release limits and says so', async () => {
        const chain: Record<string, any> = {}
        for (let i = 1; i <= 6; i++) {
            chain[u(i)] = { release: rel(u(i), String(i), PRODUCT, { parentReleases: [{ release: u(i + 1) }] }), outgoing: [], describedBy: [], derivedBy: [] }
        }
        const deep = await loadReleaseMap(u(1), fetcher(chain))
        expect(deep.releases.map((r) => r.uuid)).toEqual([u(1), u(2), u(3), u(4)])
        expect(deep.truncated).toBe(true)

        const wide = { [P1]: { release: rel(P1, '1', PRODUCT, { parentReleases: Array.from({ length: MAP_MAX_RELEASES + 5 }, (_, i) => ({ release: u(1000 + i) })) }) } }
        const m = await loadReleaseMap(P1, fetcher(wide))
        expect(m.releases).toHaveLength(MAP_MAX_RELEASES)
        expect(m.truncated).toBe(true)
    })

    it('ignores what is not a canonical uuid', async () => {
        const answers = { [P1]: { release: rel(P1, '1', PRODUCT, { parentReleases: [{ release: 'nope' }, null] }), outgoing: null, describedBy: null, derivedBy: null } }
        const m = await loadReleaseMap(P1, fetcher(answers))
        expect(m.releases).toHaveLength(1)
        expect(m.edges).toEqual([])
    })
})

describe('groups, categories and labels', () => {
    it('tells products, document sets, documents and components apart', () => {
        expect(releaseGroup(PRODUCT)).toBe('PRODUCT')
        expect(releaseGroup(SET)).toBe('DOCUMENT_SET')
        expect(releaseGroup(SM)).toBe('DOCUMENT')
        expect(releaseGroup({ type: 'COMPONENT', kind: 'BOARD_DOCUMENT' })).toBe('DOCUMENT')
        expect(releaseGroup(LIB)).toBe('COMPONENT')
        expect(releaseGroup(null)).toBe('COMPONENT')
    })

    it('puts every artifact type in a category', () => {
        expect(artifactCategory('BOM')).toBe('BOM')
        expect(artifactCategory('THREAT_MODEL')).toBe('THREAT_MODEL')
        expect(artifactCategory('SIGNATURE')).toBe('ATTESTATION')
        expect(artifactCategory('VEX')).toBe('SECURITY')
        expect(artifactCategory('USER_DOCUMENT')).toBe('OTHER')
        expect(artifactCategory(undefined)).toBe('OTHER')
    })

    it('labels a release by component and version', async () => {
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        expect(releaseLabel(m.releases[0])).toBe('Scribe\n1.0.0')
        expect(releaseLabel({ ...m.releases[0], group: 'UNAVAILABLE' })).toBe('Not available')
        const doc = { ...m.releases[0], componentName: 'Scribe - System Model', version: '2', group: 'DOCUMENT' as const }
        expect(releaseLabel(doc, ['Scribe'])).toBe('System Model\n2')
        expect(releaseLabel(doc, ['Other'])).toBe('Scribe - System Model\n2')
        expect(releaseLabel({ ...doc, componentName: 'Scribe - ' }, ['Scribe'])).toBe('Scribe - \n2')
    })

    it('draws a glyph as an svg data uri', () => {
        expect(decodeURIComponent(glyphUri('BOM'))).toMatch(/^data:image\/svg\+xml;utf8,<svg /)
    })
})

describe('mapElements and legendOf', () => {
    it('draws a node per release and per artifact, an edge per link and per artifact', async () => {
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        const els = mapElements(m)
        const nodes = els.filter((e) => e.group === 'nodes')
        const edges = els.filter((e) => e.group === 'edges')
        expect(nodes.filter((n) => n.data.kind === 'release')).toHaveLength(5)
        expect(nodes.filter((n) => n.data.kind === 'artifact').map((n) => n.data.label).sort()).toEqual(['BOM', 'BOM', 'THREAT MODEL'])
        expect(nodes.find((n) => n.data.id === P1).data.root).toBe(true)
        expect(edges.filter((e) => e.data.kind === 'HAS')).toHaveLength(3)
        expect(edges.find((e) => e.data.kind === 'DESCRIBES').data).toMatchObject({ source: S1, target: P1, label: 'describes' })
        const ids = els.map((e) => e.data.id)
        expect(new Set(ids).size).toBe(ids.length)
    })

    it('lists only what is on the map', async () => {
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        expect(legendOf(m).map((l) => l.key)).toEqual([
            'g:PRODUCT', 'g:COMPONENT', 'g:DOCUMENT_SET', 'g:DOCUMENT', 'a:BOM', 'a:THREAT_MODEL', 'e:PINS', 'e:DESCRIBES', 'e:DERIVED_FROM'
        ])
        expect(legendOf(m).find((l) => l.key === 'e:DERIVED_FROM')?.shape).toBe('dashed')
    })
})
