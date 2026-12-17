import { describe, expect, it } from 'vitest'
import {
    DEFAULT_DOWNSTREAM, DEFAULT_MAP_LAYOUT, DOWNSTREAM_OPTIONS, HOLDER_ELK_PADDING, MAP_LAYOUT_OPTIONS, MAP_MAX_RELEASES, artifactCategory,
    artifactPlace, cardWidth, downstreamOf, glyphUri, holderLabel, holdersOf, legendOf, loadReleaseMap, mapElements, mapLayoutOptions,
    mapNodeVariables, mapView, releaseGroup, releaseLabel, releaseOf, summaryId,
    type MapNodeAnswer, type ReleaseMap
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

// What the server answers for the variables: the @include fields only when asked (mapNodeVariables).
function answerFor (a: any, vars: { root: boolean, artifacts: boolean }) {
    const out = JSON.parse(JSON.stringify(a ?? { release: null }))
    if (out.release && !vars.artifacts) {
        delete out.release.sourceCodeEntryDetails
        delete out.release.variantDetails
    }
    if (!vars.root) {
        if (out.release) delete out.release.inProducts
        delete out.derivedBy
        for (const l of out.outgoing ?? []) delete l.scope
    }
    return out
}

function fetcher (answers: Record<string, any>, calls: Array<[string, boolean]> = []) {
    return async (uuid: string, root: boolean) => {
        calls.push([uuid, root])
        const a = answers[uuid]
        if (a instanceof Error) throw a
        return answerFor(a, mapNodeVariables(uuid, root))
    }
}

const view = (m: ReleaseMap, opts: any = {}) => mapView(m, opts)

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
                release: rel(S1, '1.0.0', SET, { inProducts: [{ uuid: u(50), version: '9', componentDetails: PRODUCT }] }),
                outgoing: [{ uuid: u(100), type: 'DESCRIBES', targetRelease: null, scope: { releases: [{ uuid: P1 }, { uuid: P2 }] } }],
                describedBy: [], derivedBy: []
            },
            [P1]: { release: rel(P1, '1.0.0', PRODUCT), outgoing: [], describedBy: [], derivedBy: [] },
            [P2]: { release: rel(P2, '2.0.0', PRODUCT), outgoing: [], describedBy: [], derivedBy: [] },
            [u(50)]: { release: rel(u(50), '9', PRODUCT), outgoing: [], describedBy: [], derivedBy: [] }
        }
        const calls: Array<[string, boolean]> = []
        const m = await loadReleaseMap(S1, fetcher(answers, calls))
        expect(m.edges).toEqual([
            { from: S1, to: P1, kind: 'DESCRIBES' },
            { from: S1, to: P2, kind: 'DESCRIBES' }
        ])
        // The product that pins the root is downstream: read from the root's answer, not fetched.
        expect(calls.map((c) => c[0])).not.toContain(u(50))
        expect(m.downstream.map((g) => g.releases.map((r) => r.uuid))).toEqual([[u(50)]])
        expect(view(m).edges).toContainEqual({ from: u(50), to: S1, kind: 'PINS' })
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
        const els = mapElements(view(m))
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
        expect(legendOf(view(m)).map((l) => l.key)).toEqual([
            'g:PRODUCT', 'g:COMPONENT', 'g:DOCUMENT_SET', 'g:DOCUMENT', 'a:BOM', 'a:THREAT_MODEL', 'e:PINS', 'e:DESCRIBES', 'e:DERIVED_FROM'
        ])
        expect(legendOf(view(m)).find((l) => l.key === 'e:DERIVED_FROM')?.shape).toBe('dashed')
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
    it('asks for them, and for the downstream lists, for the root only, or for a release whose artifacts were requested', async () => {
        expect(mapNodeVariables(P1, true)).toEqual({ releaseUuid: P1, root: true, artifacts: true })
        expect(mapNodeVariables(L1, false)).toEqual({ releaseUuid: L1, root: false, artifacts: false })
        expect(mapNodeVariables(L1, false, true)).toEqual({ releaseUuid: L1, root: false, artifacts: true })
        const calls: Array<[string, boolean]> = []
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS, calls))
        expect(calls.filter((c) => c[1]).map((c) => c[0])).toEqual([P1])
        expect(m.releases.find((r) => r.uuid === P1)!.holders.map((h) => h.uuid)).toEqual([SCE, DLV])
        expect(m.releases.find((r) => r.uuid === L1)!.holders).toEqual([])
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

    it('keeps what names a BOM download on each artifact', () => {
        const r = releaseOf({ uuid: P1, artifactDetails: [{ uuid: u(1), type: 'BOM', bomFormat: 'SPDX', specVersion: 'SPDX_2_3', tags: [{ key: 'fileName', value: 'a.spdx.json' }, null] }] }, 0)
        expect(r.artifacts[0]).toMatchObject({ bomFormat: 'SPDX', specVersion: 'SPDX_2_3', tags: [{ key: 'fileName', value: 'a.spdx.json' }] })
    })

    it('draws each box as a compound node holding its artifacts, linked from its release', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS))
        const extra = releaseOf({ uuid: L1, ...answerFor(WITH_HOLDERS[L1], { root: false, artifacts: true }).release }, 0)
        const els = mapElements(view(m, { artifacts: new Map([[L1, { artifacts: extra.artifacts, holders: extra.holders }]]) }))
        const byId = new Map(els.map((e) => [e.data.id, e]))
        const sceBox = `${P1}/sce/${SCE}`
        const dlvBox = `${P1}/dlv/${DLV}`
        expect(byId.get(sceBox).data).toMatchObject({ kind: 'holder', release: P1, holder: SCE, holderKind: 'SOURCE_CODE', label: 'Source code 0123456' })
        expect(byId.get(dlvBox).data).toMatchObject({ kind: 'holder', holderKind: 'DELIVERABLE', label: 'scribe-image' })
        expect(byId.get(`${sceBox}/${u(210)}`).data).toMatchObject({ kind: 'artifact', parent: sceBox, release: P1, artifact: u(210), holder: SCE })
        expect(byId.get(`${dlvBox}/${u(211)}`).data.parent).toBe(dlvBox)
        expect(byId.get(`${dlvBox}/${u(212)}`).data.parent).toBe(dlvBox)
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

    it('draws the boxes of the root only, until a release has its artifacts requested', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS))
        const holders = (v: any) => mapElements(v).filter((e) => e.data.kind === 'holder').map((e) => e.data.id)
        expect(holders(view(m))).toEqual([`${P1}/sce/${SCE}`, `${P1}/dlv/${DLV}`])
        const extra = releaseOf({ uuid: L1, ...answerFor(WITH_HOLDERS[L1], { root: false, artifacts: true }).release }, 0)
        const shown = view(m, { artifacts: new Map([[L1, { artifacts: extra.artifacts, holders: extra.holders }]]) })
        expect(holders(shown)).toEqual([`${P1}/sce/${SCE}`, `${P1}/dlv/${DLV}`, `${L1}/dlv/${LDLV}`])
        expect(legendOf(shown).map((l) => l.key)).toContain('a:SECURITY')
        // An unavailable release takes no artifacts.
        const gone = { ...m, releases: m.releases.map((r) => r.uuid === L1 ? { ...r, group: 'UNAVAILABLE' as const } : r) }
        expect(holders(view(gone, { artifacts: new Map([[L1, { artifacts: [], holders: extra.holders }]]) }))).toHaveLength(2)
    })

    it('shortens a long box label to its last two path segments', () => {
        const h = (name: string) => ({ kind: 'DELIVERABLE' as const, uuid: DLV, name, artifacts: [] })
        expect(holderLabel(h('scribe-image'))).toBe('scribe-image')
        expect(holderLabel(h('registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'))).toBe('.../public/mafia-express')
        expect(holderLabel(h('x'.repeat(50)))).toBe(`${'x'.repeat(37)}...`)
        const label = mapElements({ root: P1, releases: [{ uuid: P1, version: '1', componentUuid: null, componentName: 'P', group: 'PRODUCT', artifacts: [], depth: 0,
            holders: [{ ...h('registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'), artifacts: [{ uuid: u(1), name: 'a', type: 'BOM', category: 'BOM' }] }] }],
        edges: [], truncated: false, summaries: [] }).find((e) => e.data.kind === 'holder').data.label
        expect(label).toBe('.../public/mafia-express')
    })

    it('sizes a release card to its longest label line', async () => {
        expect(cardWidth('Lib\n1.0.0')).toBe(160)
        expect(cardWidth('card-shuffle-claude-mafia-express\n0.0.3')).toBe(Math.round(33 * 6.8) + 56)
        expect(cardWidth('x'.repeat(200))).toBe(300)
        expect(cardWidth('Lib\n1.0.0', true)).toBe(180)
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        const root = mapElements(view(m)).find((e) => e.data.id === P1)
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
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS))
        expect(legendOf(view(m)).map((l) => l.key)).toEqual([
            'g:PRODUCT', 'g:COMPONENT', 'g:DOCUMENT_SET', 'g:DOCUMENT', 'b:SOURCE_CODE', 'b:DELIVERABLE',
            'a:BOM', 'a:THREAT_MODEL', 'a:ATTESTATION', 'a:SECURITY', 'e:PINS', 'e:DESCRIBES', 'e:DERIVED_FROM'
        ])
        expect(legendOf(view(m)).find((l) => l.key === 'b:DELIVERABLE')).toMatchObject({ label: 'Deliverable', shape: 'box' })
        const plain = await loadReleaseMap(P1, fetcher(ANSWERS))
        expect(legendOf(view(plain)).map((l) => l.key)).not.toContain('b:SOURCE_CODE')
    })
})

// Downstream of a component: product releases that pin it (inProducts) and releases derived from it.
const C1 = u(60)
const PA = { uuid: u(910), name: 'Product A', type: 'PRODUCT', kind: 'GENERIC' }
const PB = { uuid: u(911), name: 'Product B', type: 'PRODUCT', kind: 'GENERIC' }
const OTHER = u(70)
const day = (d: number) => `2026-12-${String(d).padStart(2, '0')}T10:00:00Z`
// Product A: 4 releases, out of date order; product B: 2 releases; and a document derived from C1.
const IN_PRODUCTS = [
    { uuid: u(401), version: 'A1', createdDate: day(1), componentDetails: PA },
    { uuid: u(403), version: 'A3', createdDate: day(3), componentDetails: PA },
    { uuid: u(402), version: 'A2', createdDate: day(2), componentDetails: PA },
    { uuid: u(404), version: 'A4', createdDate: day(4), componentDetails: PA },
    { uuid: u(411), version: 'B1', createdDate: day(5), componentDetails: PB },
    { uuid: u(412), version: 'B2', createdDate: day(6), componentDetails: PB }
]
const DERIVED = [
    { uuid: u(120), source: { uuid: u(421), version: 'D1', createdDate: day(7) },
        sourceComponent: { uuid: u(920), name: 'Threat Model', type: 'COMPONENT', documentIdentifiers: [{ idType: 'SPECIFICATION' }] } }
]
const DOWN: Record<string, any> = {
    [C1]: {
        release: rel(C1, '1.0.0', LIB, { parentReleases: [], inProducts: IN_PRODUCTS }),
        outgoing: [], describedBy: [], derivedBy: DERIVED
    },
    // A product release pins another component too: that one is not on the map.
    [u(404)]: { release: rel(u(404), 'A4', PA, { parentReleases: [{ release: C1 }, { release: OTHER }] }), outgoing: [], describedBy: [], derivedBy: [] }
}

describe('downstream: grouped, latest per product, not walked', () => {
    it('groups the products that pin the root and the releases derived from it, newest first', async () => {
        const groups = downstreamOf(answerFor(DOWN[C1], { root: true, artifacts: true }), C1)
        expect(groups.map((g) => [g.key, g.kind, g.componentName, g.group, g.releases.map((r) => r.version)])).toEqual([
            [`DERIVED_FROM:${u(920)}`, 'DERIVED_FROM', 'Threat Model', 'DOCUMENT', ['D1']],
            [`PINS:${PB.uuid}`, 'PINS', 'Product B', 'PRODUCT', ['B2', 'B1']],
            [`PINS:${PA.uuid}`, 'PINS', 'Product A', 'PRODUCT', ['A4', 'A3', 'A2', 'A1']]
        ])
        expect(groups[1].releases.every((r) => r.downstream === `PINS:${PB.uuid}`)).toBe(true)
        // Without dates the order the server gave stands.
        const undated = downstreamOf({ release: { inProducts: IN_PRODUCTS.map((p) => ({ ...p, createdDate: null })) } }, C1)
        expect(undated.find((g) => g.componentName === 'Product A')!.releases.map((r) => r.version)).toEqual(['A1', 'A3', 'A2', 'A4'])
    })

    it('does not fetch or walk a downstream release', async () => {
        const calls: Array<[string, boolean]> = []
        const m = await loadReleaseMap(C1, fetcher(DOWN, calls))
        expect(calls).toEqual([[C1, true]])
        const v = view(m)
        expect(v.releases.map((r) => r.uuid)).not.toContain(OTHER)
        expect(v.edges.filter((e) => e.to !== C1)).toEqual([])
    })

    it('draws the latest release of each group and one summary node for the older ones', async () => {
        const m = await loadReleaseMap(C1, fetcher(DOWN))
        const v = view(m)
        expect(v.releases.map((r) => r.version)).toEqual(['1.0.0', 'D1', 'B2', 'A4'])
        expect(v.edges).toEqual([
            { from: u(421), to: C1, kind: 'DERIVED_FROM' },
            { from: u(412), to: C1, kind: 'PINS' },
            { from: u(404), to: C1, kind: 'PINS' }
        ])
        expect(v.summaries.map((sm) => [sm.componentName, sm.count, sm.label])).toEqual([['Product B', 1, '+1 older'], ['Product A', 3, '+3 older']])
        expect(v.truncated).toBe(false)
        const els = mapElements(v)
        const summary = els.find((e) => e.data.id === summaryId(`PINS:${PA.uuid}`))
        expect(summary.data).toMatchObject({ kind: 'summary', summary: `PINS:${PA.uuid}`, label: '+3 older' })
        expect(els.find((e) => e.data.id === `MORE:${summary.data.id}>${C1}`).data).toMatchObject({ source: summary.data.id, target: C1, kind: 'MORE' })
        expect(legendOf(v).map((l) => l.key)).toEqual(['g:PRODUCT', 'g:COMPONENT', 'g:DOCUMENT', 's:SUMMARY', 'e:PINS', 'e:DERIVED_FROM'])
        expect(legendOf(v).find((l) => l.key === 's:SUMMARY')!.shape).toBe('pill')
    })

    it('expands one group to all its releases, and All expands every group', async () => {
        const m = await loadReleaseMap(C1, fetcher(DOWN))
        const one = view(m, { expanded: [`PINS:${PA.uuid}`] })
        expect(one.releases.map((r) => r.version)).toEqual(['1.0.0', 'D1', 'B2', 'A4', 'A3', 'A2', 'A1'])
        expect(one.summaries.map((sm) => sm.componentName)).toEqual(['Product B'])
        const all = view(m, { downstream: 'ALL' })
        expect(all.releases).toHaveLength(1 + 7)
        const ids = mapElements(all).map((e) => e.data.id)
        expect(new Set(ids).size).toBe(ids.length)
        expect(all.summaries).toEqual([])
        expect(legendOf(all).map((l) => l.key)).not.toContain('s:SUMMARY')
    })

    it('stops at the release cap, keeps a summary of what is left out and says it was cut', async () => {
        const m = await loadReleaseMap(C1, fetcher(DOWN))
        // Room for the root and three more: the latest of each group fills it.
        const capped = view(m, { downstream: 'ALL', maxReleases: 4 })
        expect(capped.releases.map((r) => r.version)).toEqual(['1.0.0', 'D1', 'B2', 'A4'])
        expect(capped.summaries.map((sm) => sm.count)).toEqual([1, 3])
        expect(capped.truncated).toBe(true)
        // Less room than groups: a group with nothing drawn is a summary of all its releases.
        const tight = view(m, { maxReleases: 2 })
        expect(tight.releases.map((r) => r.version)).toEqual(['1.0.0', 'D1'])
        expect(tight.summaries.map((sm) => sm.label)).toEqual(['2 releases', '4 releases'])
        expect(tight.truncated).toBe(true)
        // Within the cap, the default view is not cut.
        expect(view(m, { maxReleases: 5 }).truncated).toBe(false)
    })

    it('keeps room for the downstream groups in the upstream walk', async () => {
        const wide: Record<string, any> = {
            [C1]: {
                release: rel(C1, '1', LIB, { parentReleases: Array.from({ length: 20 }, (_, i) => ({ release: u(1000 + i) })), inProducts: IN_PRODUCTS }),
                outgoing: [], describedBy: [], derivedBy: DERIVED
            }
        }
        const m = await loadReleaseMap(C1, fetcher(wide), { maxReleases: 10 })
        expect(m.releases).toHaveLength(10 - 3)
        expect(m.truncated).toBe(true)
        expect(view(m, { maxReleases: 10 }).releases).toHaveLength(10)
    })

    it('draws a release walked upstream there, not again downstream', async () => {
        const answers = {
            ...DOWN,
            [C1]: { ...DOWN[C1], release: { ...DOWN[C1].release, parentReleases: [{ release: u(404) }] } }
        }
        const m = await loadReleaseMap(C1, fetcher(answers))
        expect(m.releases.map((r) => r.uuid)).toContain(u(404))
        expect(m.downstream.find((g) => g.componentName === 'Product A')!.releases.map((r) => r.version)).toEqual(['A3', 'A2', 'A1'])
    })

    it('offers Latest per product, the default, and All', () => {
        expect(DOWNSTREAM_OPTIONS).toEqual([{ label: 'Latest per product', value: 'LATEST' }, { label: 'All', value: 'ALL' }])
        expect(DEFAULT_DOWNSTREAM).toBe('LATEST')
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
        const m = view(await loadReleaseMap(P1, fetcher(ANSWERS)))
        const edgesOf = (els: any[]) => els.filter((e) => e.group === 'edges')
        expect(edgesOf(mapElements(m)).every((e) => e.classes === 'taxi')).toBe(true)
        expect(edgesOf(mapElements(m, { layout: 'LAYERED' })).every((e) => e.classes === 'taxi')).toBe(true)
        expect(edgesOf(mapElements(m, { layout: 'FREE' })).some((e) => e.classes)).toBe(false)
        expect(mapElements(m).filter((e) => e.group === 'nodes').some((e) => e.classes)).toBe(false)
    })

    it('ties the artifacts of a box to its release with unseen links in Free only', async () => {
        const m = view(await loadReleaseMap(P1, fetcher(WITH_HOLDERS)))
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
