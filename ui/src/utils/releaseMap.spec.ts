import { describe, expect, it } from 'vitest'
import {
    DEFAULT_DOWNSTREAM, DOWNSTREAM_OPTIONS, HOLDER_ELK_PADDING, MAP_MAX_RELEASES, artifactCategory,
    artifactPlace, capNotice, cardSize, downstreamOf, emptyExpansionText, expandRelease, glyphUri, holderLabel, holdersOf, legendOf, loadReleaseMap, mapElements, mapLayoutOptions,
    mapNodeVariables, mapView, releaseGroup, releaseLabel, releaseOf, summaryId, summaryText, wrappedLines,
    type MapExpansion, type MapNodeAnswer, type ReleaseMap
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

function fetcher (answers: Record<string, any>, calls: Array<[string, boolean, boolean?]> = []) {
    return async (uuid: string, root: boolean, artifacts?: boolean) => {
        calls.push(artifacts ? [uuid, root, true] : [uuid, root])
        const a = answers[uuid]
        if (a instanceof Error) throw a
        return answerFor(a, mapNodeVariables(uuid, root, artifacts))
    }
}

const view = (m: ReleaseMap, opts: any = {}) => mapView(m, opts)
// Expands a release of the map as the panel does: with room up to the cap.
async function expand (m: ReleaseMap, uuid: string, answers: Record<string, any>, opts: any = {}, calls?: Array<[string, boolean, boolean?]>) {
    const v = view(m, opts)
    const max = opts.maxReleases ?? MAP_MAX_RELEASES
    return expandRelease(uuid, fetcher(answers, calls), new Map(v.releases.map((r) => [r.uuid, r])), max - v.releases.length)
}
const expansionsOf = (...xs: MapExpansion[]) => new Map(xs.map((x) => [x.uuid, x]))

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
        expect([deep.depthCut, deep.skipped]).toEqual([true, []])

        const wide = { [P1]: { release: rel(P1, '1', PRODUCT, { parentReleases: Array.from({ length: MAP_MAX_RELEASES + 5 }, (_, i) => ({ release: u(1000 + i) })) }) } }
        const m = await loadReleaseMap(P1, fetcher(wide))
        expect(m.releases).toHaveLength(MAP_MAX_RELEASES)
        expect(m.truncated).toBe(true)
        // The releases left out for room are known: the map tells how many exist.
        expect([m.depthCut, m.skipped.length]).toEqual([false, 6])
        const v = view(m)
        expect([v.capped, v.total, v.atLeast]).toEqual([true, MAP_MAX_RELEASES + 6, true])
        expect(capNotice(v)).toBe(`Showing ${MAP_MAX_RELEASES} of at least ${MAP_MAX_RELEASES + 6} releases (the map is capped at ${MAP_MAX_RELEASES}). Open a release on the map to map from there.`)
        expect(capNotice(view(deep))).toBe('The map stops 3 links away from this release. Open a release on the map to map from there.')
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
    it('asks for them, and for the downstream lists, for the root only, or for a release expanded on the map', async () => {
        expect(mapNodeVariables(P1, true)).toEqual({ releaseUuid: P1, root: true, artifacts: true })
        expect(mapNodeVariables(L1, false)).toEqual({ releaseUuid: L1, root: false, artifacts: false })
        expect(mapNodeVariables(L1, false, true)).toEqual({ releaseUuid: L1, root: false, artifacts: true })
        const calls: Array<[string, boolean]> = []
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS, calls))
        expect(calls.filter((c) => c[1]).map((c) => c[0])).toEqual([P1])
        expect(m.releases.find((r) => r.uuid === P1)!.holders.map((h) => h.uuid)).toEqual([SCE, DLV, DLV2])
        expect(m.releases.find((r) => r.uuid === L1)!.holders).toEqual([])
    })

    it('keeps the source code entry and each deliverable once, with or without artifacts, named by commit and display identifier', () => {
        const holders = holdersOf({ sourceCodeEntryDetails: SCE_DETAILS, variantDetails: VARIANTS })
        expect(holders.map((h) => [h.kind, h.uuid, h.name, h.artifacts.map((a) => a.uuid)])).toEqual([
            ['SOURCE_CODE', SCE, 'Source code 0123456', [u(210)]],
            ['DELIVERABLE', DLV, 'scribe-image', [u(211), u(212)]],
            ['DELIVERABLE', DLV2, 'no-artifacts', []]
        ])
        expect(holdersOf({ sourceCodeEntryDetails: { uuid: SCE, commit: 'abc', artifactDetails: [] } })).toEqual([
            { kind: 'SOURCE_CODE', uuid: SCE, name: 'Source code abc', artifacts: [] }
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
        const els = mapElements(view(m, { expansions: expansionsOf(await expand(m, L1, WITH_HOLDERS)) }))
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
        // A deliverable with no artifacts is a box holding a muted hint.
        expect(byId.get(`${P1}/dlv/${DLV2}`).data).toMatchObject({ kind: 'holder', label: 'no-artifacts' })
        expect(byId.get(`${P1}/dlv/${DLV2}/empty`).data).toMatchObject({ kind: 'empty', parent: `${P1}/dlv/${DLV2}`, label: 'no artifacts' })
        expect(byId.has(`${dlvBox}/empty`)).toBe(false)
        const ids = els.map((e) => e.data.id)
        expect(new Set(ids).size).toBe(ids.length)
    })

    it('draws the boxes of the root only, until a release is expanded', async () => {
        const m = await loadReleaseMap(P1, fetcher(WITH_HOLDERS))
        const holders = (v: any) => mapElements(v).filter((e) => e.data.kind === 'holder').map((e) => e.data.id)
        expect(holders(view(m))).toEqual([`${P1}/sce/${SCE}`, `${P1}/dlv/${DLV}`, `${P1}/dlv/${DLV2}`])
        const x = await expand(m, L1, WITH_HOLDERS)
        const shown = view(m, { expansions: expansionsOf(x) })
        expect(holders(shown)).toEqual([`${P1}/sce/${SCE}`, `${P1}/dlv/${DLV}`, `${P1}/dlv/${DLV2}`, `${L1}/dlv/${LDLV}`])
        expect(shown.expanded).toEqual([L1])
        expect(legendOf(shown).map((l) => l.key)).toContain('a:SECURITY')
        // An unavailable release takes no artifacts.
        const gone = { ...m, releases: m.releases.map((r) => r.uuid === L1 ? { ...r, group: 'UNAVAILABLE' as const } : r) }
        expect(holders(view(gone, { expansions: expansionsOf(x) }))).toHaveLength(3)
    })

    it('shortens a long box label to its last two path segments', () => {
        const h = (name: string) => ({ kind: 'DELIVERABLE' as const, uuid: DLV, name, artifacts: [] })
        expect(holderLabel(h('scribe-image'))).toBe('scribe-image')
        expect(holderLabel(h('registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'))).toBe('.../public/mafia-express')
        expect(holderLabel(h('x'.repeat(50)))).toBe(`${'x'.repeat(37)}...`)
        // Two segments too long together: the last one.
        expect(holderLabel(h('registry.test.example.com/fd4383f4-bdef-488e-9578-cd2e4a6b48bc-public/mafia-express'))).toBe('.../mafia-express')
        const label = mapElements({ root: P1, releases: [{ uuid: P1, version: '1', componentUuid: null, componentName: 'P', group: 'PRODUCT', artifacts: [], depth: 0,
            holders: [{ ...h('registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'), artifacts: [{ uuid: u(1), name: 'a', type: 'BOM', category: 'BOM' }] }] }],
        edges: [], truncated: false, summaries: [], expanded: [], capped: false, depthCut: false, total: 1, atLeast: false }).find((e) => e.data.kind === 'holder').data.label
        expect(label).toBe('.../public/mafia-express')
    })

    it('sizes a release card so its label sits beside the glyph, wrapping a long one', async () => {
        // Glyph space 42, right padding 12, 7px a character; at least 160 wide and 50 tall.
        expect(cardSize('Lib\n1.0.0')).toEqual({ width: 160, height: 50, textWidth: 106 })
        const mid = cardSize('card-shuffle-claude-mafia-express\n0.0.3')
        expect(mid.width).toBe(Math.ceil(33 * 7) + 54)
        expect(mid.textWidth).toBe(mid.width - 54)
        expect(mid.height).toBe(50)
        // Past the maximum width the label wraps, and the card grows to hold its lines.
        const long = cardSize('registry.example.com-team-platform-postgresql-aws-cli-backup-image-builder\n25.11.3-build.1234567890')
        expect(long.width).toBe(320)
        expect(long.textWidth).toBe(266)
        expect(long.height).toBe(wrappedLines('registry.example.com-team-platform-postgresql-aws-cli-backup-image-builder\n25.11.3-build.1234567890', 266, 7) * 15 + 20)
        expect(long.height).toBeGreaterThan(50)
        expect(cardSize('Lib\n1.0.0', true).height).toBe(58)
        const m = await loadReleaseMap(P1, fetcher(ANSWERS))
        const root = mapElements(view(m)).find((e) => e.data.id === P1)
        expect(root.data).toMatchObject(cardSize(root.data.label, true))
    })

    it('counts the lines a label wraps to, word by word', () => {
        expect(wrappedLines('PostgreSQL AWS CLI\n25.11.3', 106, 7)).toBe(3)
        expect(wrappedLines('Lib\n1.0.0', 106, 7)).toBe(2)
        expect(wrappedLines('x'.repeat(40), 70, 7)).toBe(4)
        expect(wrappedLines('', 70, 7)).toBe(1)
    })

    it('gives the full name to a shortened label, and no label to a pins link', async () => {
        const m = view(await loadReleaseMap(P1, fetcher(WITH_HOLDERS)))
        const els = mapElements(m)
        expect(els.find((e) => e.data.kind === 'PINS').data.label).toBe('')
        expect(els.find((e) => e.data.kind === 'DESCRIBES').data.label).toBe('describes')
        expect(els.find((e) => e.data.kind === 'DERIVED_FROM').data.label).toBe('derived from')
        expect(els.find((e) => e.data.id === `${P1}/dlv/${DLV}/${u(211)}`).data.title).toBe('image.cdx.json')
        expect(els.find((e) => e.data.id === `${P1}/dlv/${DLV}`).data.title).toBeUndefined()
        expect(els.find((e) => e.data.id === P1).data.title).toBeUndefined()
        const long = 'registry.example.com/0000-1111-2222-3333-4444/public/mafia-express'
        const box = mapElements({ ...m, releases: m.releases.map((r) => r.uuid === P1 ? { ...r, holders: [{ kind: 'DELIVERABLE' as const, uuid: DLV, name: long, artifacts: [] }] } : r) })
            .find((e) => e.data.kind === 'holder')
        expect(box.data).toMatchObject({ label: '.../public/mafia-express', title: long })
        // A release named after a product on the map drops the prefix; its full name is the title.
        const sm = mapElements({ ...m, releases: [...m.releases, { uuid: u(99), version: '7', componentUuid: null, componentName: 'Scribe - System Model', group: 'DOCUMENT', artifacts: [], holders: [], depth: 1 }] })
            .find((e) => e.data.id === u(99))
        expect(sm.data).toMatchObject({ label: 'System Model\n7', title: 'Scribe - System Model 7' })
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

    it('draws every downstream release with All, and says what a summary node stands for', async () => {
        const m = await loadReleaseMap(C1, fetcher(DOWN))
        const latest = view(m)
        expect(latest.summaries.map(summaryText)).toEqual(['1 older release of Product B', '3 older releases of Product A'])
        expect(summaryText({ key: 'k', kind: 'PINS', componentName: 'Product A', count: 4, label: '4 releases' })).toBe('4 releases of Product A')
        const all = view(m, { downstream: 'ALL' })
        expect(all.releases.map((r) => r.version)).toEqual(['1.0.0', 'D1', 'B2', 'A4', 'B1', 'A3', 'A2', 'A1'])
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

    it('offers Latest product release, the default, and All', () => {
        expect(DOWNSTREAM_OPTIONS).toEqual([{ label: 'Latest product release', value: 'LATEST' }, { label: 'All', value: 'ALL' }])
        expect(DEFAULT_DOWNSTREAM).toBe('LATEST')
    })
})

// Expanding a release other than the root: its artifacts and what it pins or what describes it, one hop out.
const PO = { uuid: u(912), name: 'Other', type: 'COMPONENT', kind: 'GENERIC' }
const DEEP = u(71); const DOC = u(72)
const EXP: Record<string, any> = {
    ...DOWN,
    // Product A 4 pins C1 and Other, and a document describes it; product B 2 pins Other too.
    [u(404)]: { ...DOWN[u(404)], describedBy: [{ uuid: u(130), source: { uuid: DOC } }] },
    [u(412)]: { release: rel(u(412), 'B2', PB, { parentReleases: [{ release: C1 }, { release: OTHER }] }), outgoing: [], describedBy: [], derivedBy: [] },
    [u(403)]: { release: rel(u(403), 'A3', PA, { parentReleases: [{ release: C1 }, { release: DEEP }] }), outgoing: [], describedBy: [], derivedBy: [] },
    [OTHER]: {
        release: rel(OTHER, '9.0', PO, {
            parentReleases: [{ release: DEEP }],
            artifactDetails: [{ uuid: u(230), displayIdentifier: 'other.cdx.json', type: 'BOM' }],
            variantDetails: [{ uuid: u(83), outboundDeliverableDetails: [{ uuid: u(304), displayIdentifier: 'other-image', artifactDetails: [{ uuid: u(231), type: 'SIGNATURE' }] }] }]
        }),
        outgoing: [], describedBy: [], derivedBy: []
    },
    [DEEP]: { release: rel(DEEP, '0.1', { uuid: u(913), name: 'Deep', type: 'COMPONENT', kind: 'GENERIC' }), outgoing: [], describedBy: [], derivedBy: [] },
    [DOC]: { release: rel(DOC, '3', TM), outgoing: [{ uuid: u(130), type: 'DESCRIBES', targetRelease: { uuid: u(404) } }], describedBy: [], derivedBy: [] }
}

describe('expanding a release', () => {
    it('draws what a product release pins and what describes it, with their release artifacts, fetching each once', async () => {
        const m = await loadReleaseMap(C1, fetcher(EXP))
        const calls: Array<[string, boolean, boolean?]> = []
        const x = await expand(m, u(404), EXP, {}, calls)
        // The expanded release with its source code entry and deliverables; each new neighbour plain; C1 is on the map already.
        expect(calls).toEqual([[u(404), false, true], [OTHER, false], [DOC, false]])
        // C1, on the map already, is named by the expansion too.
        expect(x.releases.map((r) => [r.uuid, r.componentName])).toEqual([[C1, 'Lib'], [OTHER, 'Other'], [DOC, 'Threat Model']])
        expect(x.releases[1].holders).toEqual([])
        expect(x.truncated).toBe(false)
        const v = view(m, { expansions: expansionsOf(x) })
        expect(v.releases.map((r) => r.uuid)).toEqual(expect.arrayContaining([OTHER, DOC]))
        expect(v.releases.map((r) => r.uuid)).not.toContain(DEEP)
        expect(v.edges).toEqual(expect.arrayContaining([
            { from: u(404), to: OTHER, kind: 'PINS' }, { from: DOC, to: u(404), kind: 'DESCRIBES' }, { from: u(404), to: C1, kind: 'PINS' }
        ]))
        const ids = mapElements(v).map((e) => e.data.id)
        expect(ids).toContain(`${OTHER}/${u(230)}`)
        expect(new Set(ids).size).toBe(ids.length)
        expect(v.expanded).toEqual([u(404)])
    })

    it('keeps a release two expansions name until both collapse, and drops the expansions of what leaves the map', async () => {
        const m = await loadReleaseMap(C1, fetcher(EXP))
        const a4 = await expand(m, u(404), EXP)
        const calls: Array<[string, boolean, boolean?]> = []
        const b2 = await expand(m, u(412), EXP, { expansions: expansionsOf(a4) }, calls)
        // Other is on the map already: Product B 2 names it too, without fetching it again; C1 is the root.
        expect(calls).toEqual([[u(412), false, true]])
        expect(b2.releases.map((r) => r.uuid)).toEqual([C1, OTHER])
        expect(b2.releases.find((r) => r.uuid === OTHER)!.holders).toEqual([])
        const other = await expand(m, OTHER, EXP, { expansions: expansionsOf(a4, b2) })
        expect(other.releases.map((r) => r.uuid)).toEqual([DEEP])
        const uuids = (v: any) => v.releases.map((r: any) => r.uuid)
        const all = view(m, { expansions: expansionsOf(a4, b2, other) })
        expect(uuids(all)).toEqual(expect.arrayContaining([OTHER, DOC, DEEP]))
        expect(all.releases.find((r) => r.uuid === OTHER)!.holders.map((h) => h.name)).toEqual(['other-image'])
        // Collapse Product A 4: its document leaves; Other stays for Product B 2, and so does its expansion.
        const noA4 = view(m, { expansions: expansionsOf(b2, other) })
        expect(uuids(noA4)).not.toContain(DOC)
        expect(uuids(noA4)).toEqual(expect.arrayContaining([OTHER, DEEP]))
        // Collapse Product B 2 as well: Other leaves, and its expansion is no longer drawn.
        const none = view(m, { expansions: expansionsOf(other) })
        expect(uuids(none)).not.toContain(OTHER)
        expect(uuids(none)).not.toContain(DEEP)
        expect(none.expanded).toEqual([])
        expect(uuids(none)).toEqual(uuids(view(m)))
    })

    it('stops at the release cap and says so', async () => {
        const m = await loadReleaseMap(C1, fetcher(EXP))
        const calls: Array<[string, boolean, boolean?]> = []
        // Room for one more release: Other is fetched, the document is left out.
        const x = await expand(m, u(404), EXP, { maxReleases: 5 }, calls)
        expect(calls.map((c) => c[0])).toEqual([u(404), OTHER])
        expect(x.truncated).toBe(true)
        expect(view(m, { maxReleases: 5, expansions: expansionsOf(x) }).truncated).toBe(true)
        expect(view(m, { maxReleases: 5, expansions: expansionsOf(x) }).releases).toHaveLength(5)
        // The document left out is known: 5 drawn of the 10 there are (C1, 7 downstream, Other, the document), exactly.
        const capped = view(m, { maxReleases: 5, expansions: expansionsOf(x) })
        expect([capped.capped, capped.total, capped.atLeast]).toEqual([true, 10, false])
        expect(capNotice(capped, 5)).toBe('Showing 5 of 10 releases (the map is capped at 5). Open a release on the map to map from there.')
        // An expansion comes before the older downstream releases of All.
        const all = view(m, { maxReleases: 6, downstream: 'ALL', expansions: expansionsOf(x) })
        expect(all.releases.map((r) => r.uuid)).toEqual(expect.arrayContaining([OTHER]))
        expect(all.releases).toHaveLength(6)
        expect(all.truncated).toBe(true)
    })

    it('draws the expansion of an older downstream release only while All draws it', async () => {
        const m = await loadReleaseMap(C1, fetcher(EXP))
        const a3 = await expand(m, u(403), EXP, { downstream: 'ALL' })
        expect(a3.releases.map((r) => r.uuid)).toEqual([C1, DEEP])
        expect(view(m, { downstream: 'ALL', expansions: expansionsOf(a3) }).releases.map((r) => r.uuid)).toContain(DEEP)
        const latest = view(m, { expansions: expansionsOf(a3) })
        expect(latest.releases.map((r) => r.uuid)).not.toContain(DEEP)
        expect(latest.expanded).toEqual([])
    })

    it('says when expanding draws nothing new, and why', async () => {
        const m = await loadReleaseMap(C1, fetcher(EXP))
        const before = view(m)
        const lone = { ...EXP, [u(411)]: { release: rel(u(411), 'B1', PB), outgoing: [], describedBy: [], derivedBy: [] } }
        const all = view(m, { downstream: 'ALL' })
        const b1 = await expand(m, u(411), lone, { downstream: 'ALL' })
        const b1Release = all.releases.find((r) => r.uuid === u(411))!
        expect(emptyExpansionText(b1, b1Release, all, view(m, { downstream: 'ALL', expansions: expansionsOf(b1) })))
            .toBe('This release has no artifacts, source code entry or deliverables registered, and pins no other releases and nothing describes it.')
        // Everything it pins is on the map, with its link: nothing to add.
        const answers = { ...EXP, [u(412)]: { release: rel(u(412), 'B2', PB, { parentReleases: [{ release: C1 }] }), outgoing: [], describedBy: [], derivedBy: [] } }
        const b2 = await expand(m, u(412), answers)
        const b2Release = before.releases.find((r) => r.uuid === u(412))!
        expect(emptyExpansionText(b2, b2Release, before, view(m, { expansions: expansionsOf(b2) })))
            .toBe('Nothing to add: this release has no artifacts, source code entry or deliverables registered, and what it pins or what describes it is on the map already.')
        expect(emptyExpansionText(b2, { ...b2Release, artifacts: [{ uuid: u(1), name: 'a', type: 'BOM', category: 'BOM' }] }, before, view(m, { expansions: expansionsOf(b2) })))
            .toContain('has no source code entry or deliverables registered')
        // A new release, a new link, a box or a cut by the cap is something.
        const a4 = await expand(m, u(404), EXP)
        expect(emptyExpansionText(a4, before.releases.find((r) => r.uuid === u(404))!, before, view(m, { expansions: expansionsOf(a4) }))).toBeNull()
        expect(emptyExpansionText({ ...b2, holders: [{ kind: 'SOURCE_CODE', uuid: SCE, name: 'Source code', artifacts: [] }] }, b2Release, before, before)).toBeNull()
        expect(emptyExpansionText({ ...b2, omitted: [DOC], truncated: true }, b2Release, before, before)).toBeNull()
    })

    it('draws a neighbour it cannot read as unavailable, and throws for the release it cannot read', async () => {
        const m = await loadReleaseMap(C1, fetcher(EXP))
        const x = await expand(m, u(404), { ...EXP, [OTHER]: new Error('denied') })
        expect(x.releases.find((r) => r.uuid === OTHER)!.group).toBe('UNAVAILABLE')
        await expect(expand(m, u(404), { ...EXP, [u(404)]: new Error('denied') })).rejects.toThrow('denied')
        await expect(expand(m, u(404), { ...EXP, [u(404)]: { release: null } })).rejects.toThrow()
    })
})

describe('layout', () => {
    it('lays the map out with ELK layered, left to right, the opened release first and room for box labels', () => {
        const l = mapLayoutOptions()
        expect(l.name).toBe('elk')
        expect(l.elk).toMatchObject({ algorithm: 'layered', 'elk.direction': 'RIGHT', 'elk.edgeRouting': 'ORTHOGONAL' })
        const node = (data: any) => ({ data: (k: string) => data[k] })
        expect(l.nodeLayoutOptions(node({ root: true, kind: 'release' }))).toEqual({ 'elk.layered.layering.layerConstraint': 'FIRST' })
        expect(l.nodeLayoutOptions(node({ kind: 'holder' }))).toEqual({ 'elk.padding': HOLDER_ELK_PADDING })
        expect(l.nodeLayoutOptions(node({ kind: 'release' }))).toEqual({})
    })

    it('draws links as taxi lines, and no unseen links', async () => {
        const m = view(await loadReleaseMap(P1, fetcher(WITH_HOLDERS)))
        const els = mapElements(m)
        expect(els.filter((e) => e.group === 'edges').every((e) => e.classes === 'taxi')).toBe(true)
        expect(els.filter((e) => e.group === 'nodes').some((e) => e.classes)).toBe(false)
        expect(els.some((e) => e.data.kind === 'TIE')).toBe(false)
    })

    it('colours the glyph of a release card in its group colour', () => {
        expect(decodeURIComponent(glyphUri('PRODUCT', '#1d4ed8'))).toContain('stroke="#1d4ed8"')
        expect(decodeURIComponent(glyphUri('BOM'))).toContain('stroke="#ffffff"')
    })
})
