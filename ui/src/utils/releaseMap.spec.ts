import { describe, expect, it } from 'vitest'
import {
    DEFAULT_MAP_LAYOUT, HOLDER_ELK_PADDING, MAP_LAYOUT_OPTIONS, MAP_MAX_RELEASES, artifactCategory, artifactPlace, cardWidth, glyphUri,
    holderLabel, holdersOf, holdersShown, legendOf, loadReleaseMap, mapElements, mapLayoutOptions, mapNodeVariables, releaseGroup, releaseLabel,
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

function fetcher (answers: Record<string, any>, calls: Array<[string, boolean]> = [], withArtifacts: Array<[string, boolean]> = []) {
    return async (uuid: string, root: boolean, artifacts: boolean) => {
        calls.push([uuid, root])
        withArtifacts.push([uuid, artifacts])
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

// The source code entry and outbound deliverables of a release: boxes holding their artifacts.
const SCE = u(300); const DLV = u(301); const DLV2 = u(302); const LDLV = u(303)
const SCE_DETAILS = { uuid: SCE, commit: '0123456789abcdef', artifactDetails: [{ uuid: u(210), displayIdentifier: 'sast.sarif', type: 'SARIF' }] }
const VARIANTS = [
    { uuid: u(80), outboundDeliverableDetails: [
        { uuid: DLV, displayIdentifier: 'scribe-image', artifactDetails: [{ uuid: u(211), displayIdentifier: 'image.cdx.json', type: 'BOM' }, { uuid: u(212), displayIdentifier: 'image.sig', type: 'SIGNATURE' }] },
        { uuid: DLV2, displayIdentifier: 'no-artifacts', artifactDetails: [] }
    ] },
    // A second variant listing the same deliverable: it is drawn once.
    { uuid: u(81), outboundDeliverableDetails: [{ uuid: DLV, displayIdentifier: 'scribe-image', artifactDetails: [{ uuid: u(211), displayIdentifier: 'image.cdx.json', type: 'BOM' }] }] }
]
// The answers when the source code entry and the deliverables are asked: the root has both, Lib has a deliverable.
const WITH_HOLDERS: Record<string, MapNodeAnswer> = {
    ...ANSWERS,
    [P1]: { ...ANSWERS[P1], release: { ...ANSWERS[P1].release, sourceCodeEntryDetails: SCE_DETAILS, variantDetails: VARIANTS } },
    [L1]: {
        ...ANSWERS[L1],
        release: {
            ...ANSWERS[L1].release,
            sourceCodeEntryDetails: null,
            variantDetails: [{ uuid: u(82), outboundDeliverableDetails: [{ uuid: LDLV, displayIdentifier: 'lib-jar', artifactDetails: [{ uuid: u(213), displayIdentifier: 'lib.vex.json', type: 'VEX' }] }] }]
        }
    }
}

describe('source code entry and deliverable artifacts', () => {
    it('asks for them for the root only, or for every release with Show all artifacts', async () => {
        expect(mapNodeVariables(P1, true, false)).toEqual({ releaseUuid: P1, root: true, artifacts: true })
        expect(mapNodeVariables(L1, false, false)).toEqual({ releaseUuid: L1, root: false, artifacts: false })
        expect(mapNodeVariables(L1, false, true)).toEqual({ releaseUuid: L1, root: false, artifacts: true })

        const asked: Array<[string, boolean]> = []
        const m = await loadReleaseMap(P1, fetcher(ANSWERS, [], asked))
        expect(m.allArtifacts).toBe(false)
        expect(asked.filter((a) => a[1]).map((a) => a[0])).toEqual([P1])

        const askedAll: Array<[string, boolean]> = []
        const all = await loadReleaseMap(P1, fetcher(ANSWERS, [], askedAll), { allArtifacts: true })
        expect(all.allArtifacts).toBe(true)
        expect(askedAll.every((a) => a[1])).toBe(true)
        expect(askedAll).toHaveLength(5)
    })

    it('keeps the source code entry and each deliverable with artifacts once, named by commit and display identifier', () => {
        const holders = holdersOf({ sourceCodeEntryDetails: SCE_DETAILS, variantDetails: VARIANTS })
        expect(holders.map((h) => [h.kind, h.uuid, h.name, h.artifacts.map((a) => a.uuid)])).toEqual([
            ['SOURCE_CODE', SCE, 'Source code 0123456', [u(210)]],
            ['DELIVERABLE', DLV, 'scribe-image', [u(211), u(212)]]
        ])
        expect(holders[1].artifacts.map((a) => a.category)).toEqual(['BOM', 'ATTESTATION'])
        expect(holdersOf({ sourceCodeEntryDetails: { uuid: SCE, artifactDetails: [{ uuid: u(1) }] } })[0].name).toBe('Source code')
        expect(holdersOf({})).toEqual([])
        expect(holdersOf({ sourceCodeEntryDetails: null, variantDetails: null })).toEqual([])
    })

    it('draws each box as a compound node holding its artifacts, linked from its release', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS), { allArtifacts: true })
        const els = mapElements(m, { allArtifacts: true })
        const byId = new Map(els.map((e) => [e.data.id, e]))
        const sceBox = `${P1}/sce/${SCE}`
        const dlvBox = `${P1}/dlv/${DLV}`
        expect(byId.get(sceBox).data).toMatchObject({ kind: 'holder', release: P1, holder: SCE, holderKind: 'SOURCE_CODE', label: 'Source code 0123456' })
        expect(byId.get(dlvBox).data).toMatchObject({ kind: 'holder', holderKind: 'DELIVERABLE', label: 'scribe-image' })
        expect(byId.get(`${sceBox}/${u(210)}`).data).toMatchObject({ kind: 'artifact', parent: sceBox, release: P1, artifact: u(210), holder: SCE })
        expect(byId.get(`${dlvBox}/${u(211)}`).data.parent).toBe(dlvBox)
        expect(byId.get(`${dlvBox}/${u(212)}`).data.parent).toBe(dlvBox)
        expect(byId.get(`${P1}/dlv/${LDLV}/${u(213)}`)).toBeUndefined()
        expect(byId.get(`${L1}/dlv/${LDLV}/${u(213)}`).data.parent).toBe(`${L1}/dlv/${LDLV}`)
        // A box is linked from its release; the artifacts inside it are not.
        expect(byId.get(`has:${dlvBox}`).data).toMatchObject({ source: P1, target: dlvBox, kind: 'HAS' })
        expect(byId.has(`has:${dlvBox}/${u(211)}`)).toBe(false)
        // The release's own artifacts stay as they were: no parent, linked from the release.
        expect(byId.get(`${L1}/${u(200)}`).data.parent).toBeUndefined()
        expect(byId.has(`has:${L1}/${u(200)}`)).toBe(true)
        expect(byId.has(`${P1}/dlv/${DLV2}`)).toBe(false)
        const ids = els.map((e) => e.data.id)
        expect(new Set(ids).size).toBe(ids.length)
    })

    it('without Show all artifacts draws the boxes of the root only', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS), { allArtifacts: true })
        const lib = m.releases.find((r) => r.uuid === L1)!
        const root = m.releases.find((r) => r.uuid === P1)!
        expect(holdersShown(m, lib)).toEqual([])
        expect(holdersShown(m, lib, { allArtifacts: true }).map((h) => h.uuid)).toEqual([LDLV])
        expect(holdersShown(m, root).map((h) => h.uuid)).toEqual([SCE, DLV])
        const holders = mapElements(m).filter((e) => e.data.kind === 'holder').map((e) => e.data.id)
        expect(holders).toEqual([`${P1}/sce/${SCE}`, `${P1}/dlv/${DLV}`])
        expect(mapElements(m).some((e) => e.data.artifact === u(213))).toBe(false)
    })

    it('shortens a long box label to its last two path segments', () => {
        const h = (name: string) => ({ kind: 'DELIVERABLE' as const, uuid: DLV, name, artifacts: [] })
        expect(holderLabel(h('scribe-image'))).toBe('scribe-image')
        expect(holderLabel(h('registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'))).toBe('.../public/mafia-express')
        expect(holderLabel(h('x'.repeat(50)))).toBe(`${'x'.repeat(37)}...`)
        const label = mapElements({ root: P1, releases: [{ uuid: P1, version: '1', componentUuid: null, componentName: 'P', group: 'PRODUCT', artifacts: [], depth: 0,
            holders: [{ ...h('registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'), artifacts: [{ uuid: u(1), name: 'a', type: 'BOM', category: 'BOM' }] }] }],
        edges: [], truncated: false, allArtifacts: false }).find((e) => e.data.kind === 'holder').data.label
        expect(label).toBe('.../public/mafia-express')
    })

    it('sizes a release card to its longest label line', async () => {
        expect(cardWidth('Lib\n1.0.0')).toBe(160)
        expect(cardWidth('card-shuffle-claude-mafia-express\n0.0.3')).toBe(Math.round(33 * 6.8) + 56)
        expect(cardWidth('x'.repeat(200))).toBe(300)
        expect(cardWidth('Lib\n1.0.0', true)).toBe(180)
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        const root = mapElements(m).find((e) => e.data.id === P1)
        expect(root.data.width).toBe(cardWidth(root.data.label, true))
    })

    it('says where an artifact sits', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS))
        const root = m.releases.find((r) => r.uuid === P1)!
        expect(artifactPlace(root, null)).toBe('On Scribe 1.0.0')
        expect(artifactPlace(root, root.holders[0])).toBe('On the source code entry of Scribe 1.0.0')
        expect(artifactPlace(root, root.holders[1])).toBe('On deliverable scribe-image of Scribe 1.0.0')
    })

    it('lists the boxes and their artifact categories in the legend only when they are drawn', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS), { allArtifacts: true })
        expect(legendOf(m).map((l) => l.key)).toEqual([
            'g:PRODUCT', 'g:COMPONENT', 'g:DOCUMENT_SET', 'g:DOCUMENT', 'b:SOURCE_CODE', 'b:DELIVERABLE',
            'a:BOM', 'a:THREAT_MODEL', 'a:ATTESTATION', 'a:SECURITY', 'e:PINS', 'e:DESCRIBES', 'e:DERIVED_FROM'
        ])
        expect(legendOf(m).find((l) => l.key === 'b:DELIVERABLE')).toMatchObject({ label: 'Deliverable', shape: 'box' })
        // Lib's VEX shows only with Show all artifacts; the root's SARIF is a scan result as well, so take it away to see.
        const noSarif = { ...m, releases: m.releases.map((r) => r.uuid === P1 ? { ...r, holders: r.holders.filter((h) => h.kind !== 'SOURCE_CODE') } : r) }
        expect(legendOf(noSarif).map((l) => l.key)).not.toContain('a:SECURITY')
        expect(legendOf(noSarif, { allArtifacts: true }).map((l) => l.key)).toContain('a:SECURITY')
        expect(legendOf(noSarif).map((l) => l.key)).not.toContain('b:SOURCE_CODE')
    })
})

describe('layouts', () => {
    it('offers Layered, the default, and Free', () => {
        expect(MAP_LAYOUT_OPTIONS).toEqual([{ label: 'Layered', value: 'LAYERED' }, { label: 'Free', value: 'FREE' }])
        expect(DEFAULT_MAP_LAYOUT).toBe('LAYERED')
    })

    it('lays Layered out with ELK layered, left to right, the opened release first and room for box labels', () => {
        const l = mapLayoutOptions('LAYERED')
        expect(l.name).toBe('elk')
        expect(l.elk).toMatchObject({ algorithm: 'layered', 'elk.direction': 'RIGHT', 'elk.edgeRouting': 'ORTHOGONAL' })
        const node = (data: any) => ({ data: (k: string) => data[k] })
        expect(l.nodeLayoutOptions(node({ root: true, kind: 'release' }))).toEqual({ 'elk.layered.layering.layerConstraint': 'FIRST' })
        expect(l.nodeLayoutOptions(node({ kind: 'holder' }))).toEqual({ 'elk.padding': HOLDER_ELK_PADDING })
        expect(l.nodeLayoutOptions(node({ kind: 'release' }))).toEqual({})
    })

    it('lays Free out with the force layout', () => {
        const l = mapLayoutOptions('FREE')
        expect(l.name).toBe('cose')
        expect(l.nodeRepulsion({ data: () => 'artifact' })).toBeLessThan(l.nodeRepulsion({ data: () => 'release' }))
    })

    it('draws links as taxi lines in Layered only', async () => {
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        const edgesOf = (els: any[]) => els.filter((e) => e.group === 'edges')
        expect(edgesOf(mapElements(m)).every((e) => e.classes === 'taxi')).toBe(true)
        expect(edgesOf(mapElements(m, { layout: 'LAYERED' })).every((e) => e.classes === 'taxi')).toBe(true)
        expect(edgesOf(mapElements(m, { layout: 'FREE' })).some((e) => e.classes)).toBe(false)
        expect(mapElements(m).filter((e) => e.group === 'nodes').some((e) => e.classes)).toBe(false)
    })

    it('ties the artifacts of a box to its release with unseen links in Free only', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS))
        const ties = (layout: 'LAYERED' | 'FREE') => mapElements(m, { layout }).filter((e) => e.data.kind === 'TIE').map((e) => [e.data.source, e.data.target])
        expect(ties('LAYERED')).toEqual([])
        expect(ties('FREE')).toEqual([
            [P1, `${P1}/sce/${SCE}/${u(210)}`],
            [P1, `${P1}/dlv/${DLV}/${u(211)}`],
            [P1, `${P1}/dlv/${DLV}/${u(212)}`]
        ])
        const l = mapLayoutOptions('FREE')
        expect(l.idealEdgeLength({ data: () => 'TIE' })).toBe(l.idealEdgeLength({ data: () => 'HAS' }))
    })

    it('colours the glyph of a release card in its group colour', () => {
        expect(decodeURIComponent(glyphUri('PRODUCT', '#1d4ed8'))).toContain('stroke="#1d4ed8"')
        expect(decodeURIComponent(glyphUri('BOM'))).toContain('stroke="#ffffff"')
    })
})
