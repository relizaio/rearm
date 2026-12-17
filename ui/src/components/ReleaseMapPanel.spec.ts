// @vitest-environment happy-dom
//
// The Map tab of the release page. The GraphQL client, Cytoscape and its ELK extension are mocked: the
// spec checks what is asked, what is handed to Cytoscape, the legend, the details of a tapped node,
// expanding and collapsing a release, the Downstream switch, the fit after each layout and the error path.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))

interface FakeCy { elements: any[], layout: any, handlers: Record<string, (evt: any) => void>, destroyed: boolean, layouts: any[], fits: number, level: number, zooms: any[] }
// The layout stops as soon as it runs, as a layout that finished.
const instances: FakeCy[] = []
const used: any[] = []
const elkRegister = vi.fn()
vi.mock('cytoscape-elk', () => ({ default: elkRegister }))
vi.mock('cytoscape', () => ({
    default: Object.assign((opts: any) => {
        const rec: FakeCy = { elements: opts.elements, layout: opts.layout, handlers: {}, destroyed: false, layouts: [], fits: 0, level: 1, zooms: [] }
        instances.push(rec)
        const cy: any = {
            on: (event: string, a: any, b?: any) => { rec.handlers[b ? `${event}:${a}` : event] = b ?? a },
            destroy: () => { rec.destroyed = true },
            layout: (o: any) => {
                const stop: Array<() => void> = []
                return {
                    one: (event: string, fn: () => void) => { if (event === 'layoutstop') stop.push(fn) },
                    run: () => { rec.layouts.push(o); stop.forEach((fn) => fn()) }
                }
            },
            fit: () => { rec.fits++ },
            width: () => 800,
            height: () => 600,
            zoom: (o?: any) => {
                if (o === undefined) return rec.level
                rec.zooms.push(o)
                rec.level = o.level
                rec.handlers.zoom?.({})
            }
        }
        return cy
    }, { use: (ext: any) => { used.push(ext) } })
}))

const downloadArtifactFile = vi.fn()
const saveBlob = vi.fn()
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
vi.mock('@/utils/artifactDownload', async (importOriginal) => ({
    ...(await importOriginal<any>()),
    downloadArtifactFile: (...a: any[]) => downloadArtifactFile(...a),
    saveBlob: (...a: any[]) => saveBlob(...a)
}))

const { default: Panel } = await import('./ReleaseMapPanel.vue')
const { default: graphqlQueries } = await import('@/utils/graphqlQueries')

const u = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`
const ROOT = u(1); const LIB = u(2)
const SCE = u(300); const DLV = u(301); const LIB_DLV = u(302)
// Two releases of one product pin the root: the newer is drawn, the older is a summary node.
const SUITE = { uuid: u(95), name: 'Suite', type: 'PRODUCT', kind: 'GENERIC' }
const OLD = u(5); const NEW = u(6)
const SUITE_KEY = `PINS:${u(95)}`
// The newer Suite release pins the root and Engine, which has a BOM of its own: expanding it draws Engine.
const ENGINE = u(7)
// Another product pins the root and nothing else: expanding it adds nothing.
const SOLO = u(8)
const EMPTY_DLV = u(303)
// A root pinned by 85 releases of one product: All stops at the cap.
const WIDE = u(9)
const ANSWERS: Record<string, any> = {
    [ROOT]: {
        release: {
            uuid: ROOT, version: '1.0.0', componentDetails: { uuid: u(90), name: 'Scribe', type: 'PRODUCT', kind: 'GENERIC' },
            artifactDetails: [], parentReleases: [{ release: LIB }],
            inProducts: [
                { uuid: OLD, version: '1.0', createdDate: '2026-12-01T00:00:00Z', componentDetails: SUITE },
                { uuid: NEW, version: '2.0', createdDate: '2026-12-02T00:00:00Z', componentDetails: SUITE },
                { uuid: SOLO, version: '0.1', createdDate: '2026-11-01T00:00:00Z', componentDetails: { uuid: u(96), name: 'Solo', type: 'PRODUCT', kind: 'GENERIC' } }
            ],
            sourceCodeEntryDetails: { uuid: SCE, commit: 'abcdef0123', artifactDetails: [{ uuid: u(210), displayIdentifier: 'sast.sarif', type: 'SARIF' }] },
            variantDetails: [{ uuid: u(80), outboundDeliverableDetails: [
                { uuid: DLV, displayIdentifier: 'scribe-image', artifactDetails: [{ uuid: u(211), displayIdentifier: 'image.cdx.json', type: 'BOM', bomFormat: 'CYCLONEDX', tags: [{ key: 'mediaType', value: 'application/json' }] }] },
                { uuid: EMPTY_DLV, displayIdentifier: 'scribe-chart', artifactDetails: [] }
            ] }]
        },
        outgoing: [], describedBy: [], derivedBy: []
    },
    [NEW]: {
        release: {
            uuid: NEW, version: '2.0', componentDetails: SUITE, artifactDetails: [], parentReleases: [{ release: ROOT }, { release: ENGINE }],
            sourceCodeEntryDetails: null, variantDetails: []
        },
        outgoing: [], describedBy: [], derivedBy: []
    },
    [SOLO]: {
        release: { uuid: SOLO, version: '0.1', componentDetails: { uuid: u(96), name: 'Solo', type: 'PRODUCT', kind: 'GENERIC' }, artifactDetails: [], parentReleases: [{ release: ROOT }] },
        outgoing: [], describedBy: [], derivedBy: []
    },
    [WIDE]: {
        release: {
            uuid: WIDE, version: '1', componentDetails: { uuid: u(97), name: 'Base', type: 'COMPONENT', kind: 'GENERIC' }, artifactDetails: [], parentReleases: [],
            inProducts: Array.from({ length: 85 }, (_, i) => ({ uuid: u(500 + i), version: `${i}`, createdDate: null, componentDetails: SUITE }))
        },
        outgoing: [], describedBy: [], derivedBy: []
    },
    [ENGINE]: {
        release: {
            uuid: ENGINE, version: '4.2', componentDetails: { uuid: u(92), name: 'Engine', type: 'COMPONENT', kind: 'GENERIC' },
            artifactDetails: [{ uuid: u(220), displayIdentifier: 'engine.cdx.json', type: 'BOM' }], parentReleases: []
        },
        outgoing: [], describedBy: [], derivedBy: []
    },
    [LIB]: {
        release: {
            uuid: LIB, version: '2.1.0', componentDetails: { uuid: u(91), name: 'Lib', type: 'COMPONENT', kind: 'GENERIC' },
            artifactDetails: [{ uuid: u(200), displayIdentifier: 'lib.vex.json', type: 'VEX' }], parentReleases: []
        },
        outgoing: [], describedBy: [], derivedBy: []
    }
}
// What a release other than the root answers when its source code entry and deliverables are asked.
const LIB_ALL = {
    ...ANSWERS[LIB],
    release: {
        ...ANSWERS[LIB].release,
        sourceCodeEntryDetails: null,
        variantDetails: [{ uuid: u(81), outboundDeliverableDetails: [{ uuid: LIB_DLV, displayIdentifier: 'lib-jar', artifactDetails: [{ uuid: u(212), displayIdentifier: 'lib.sig', type: 'SIGNATURE' }] }] }]
    }
}

function mountPanel (releaseUuid = ROOT) {
    return mount(Panel, { props: { releaseUuid }, global: { stubs: { RouterLink: RouterLinkStub } } })
}

beforeEach(() => {
    instances.length = 0
    query.mockReset()
    query.mockImplementation(async (opts: any) => {
        const v = opts.variables
        const answer = JSON.parse(JSON.stringify((v.releaseUuid === LIB && v.artifacts ? LIB_ALL : ANSWERS[v.releaseUuid]) ?? { release: null }))
        if (answer.release && !v.root) delete answer.release.inProducts
        if (answer.release && !v.artifacts) {
            delete answer.release.sourceCodeEntryDetails
            delete answer.release.variantDetails
        }
        return { data: answer }
    })
})
afterEach(() => { vi.clearAllMocks() })

describe('ReleaseMapPanel', () => {
    it('asks for each release once, the root with its scope, and draws the map', async () => {
        const w = mountPanel()
        await flushPromises()
        expect(query.mock.calls.map((c) => c[0].variables)).toEqual([
            { releaseUuid: ROOT, root: true, artifacts: true },
            { releaseUuid: LIB, root: false, artifacts: false }
        ])
        expect(query.mock.calls.every((c) => c[0].query === graphqlQueries.ReleaseMapNodeGql && c[0].fetchPolicy === 'no-cache')).toBe(true)
        expect(instances).toHaveLength(1)
        const ids = instances[0].elements.map((e: any) => e.data.id)
        expect(ids).toEqual(expect.arrayContaining([ROOT, LIB, `${LIB}/${u(200)}`, `PINS:${ROOT}>${LIB}`,
            `${ROOT}/sce/${SCE}`, `${ROOT}/sce/${SCE}/${u(210)}`, `${ROOT}/dlv/${DLV}`, `${ROOT}/dlv/${DLV}/${u(211)}`]))
        // Cytoscape is drawn with the ELK extension registered once, laid out with ELK layered and fit once it stops.
        expect(used).toEqual([elkRegister])
        expect(instances[0].layout.name).toBe('preset')
        expect(instances[0].layouts.map((l) => l.name)).toEqual(['elk'])
        expect(instances[0].fits).toBe(1)
        // Layered only: no layout switch, no Re-arrange, no Fit.
        for (const id of ['release-map-layout-free', 'release-map-layout-layered', 'release-map-arrange', 'release-map-fit']) {
            expect(w.find(`[data-testid="${id}"]`).exists()).toBe(false)
        }
        expect(instances[0].elements.filter((e: any) => e.group === 'edges').every((e: any) => e.classes === 'taxi')).toBe(true)
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('Product release')
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('BOM')
        expect(w.find('[data-testid="release-map-error"]').exists()).toBe(false)
        expect(w.find('[data-testid="release-map-truncated"]').exists()).toBe(false)
    })

    it('shows the details of a tapped release, its version a link to it, and of a tapped artifact', async () => {
        const w = mountPanel()
        await flushPromises()
        const tap = instances[0].handlers['tap:node']
        tap({ target: { data: () => ({ id: LIB, kind: 'release' }) } })
        await flushPromises()
        const details = w.get('[data-testid="release-map-details"]')
        expect(details.text()).toContain('Lib')
        expect(details.text()).toContain('Version 2.1.0')
        expect(details.text()).toContain('1 artifact')
        expect(w.findComponent(RouterLinkStub).props('to')).toEqual({ name: 'ReleaseView', params: { uuid: LIB } })
        expect(w.get('[data-testid="release-map-open"]').text()).toBe('2.1.0')
        expect(details.text()).not.toContain('Open release')

        tap({ target: { data: () => ({ id: `${LIB}/${u(200)}`, kind: 'artifact', release: LIB, artifact: u(200) }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('lib.vex.json')
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('On Lib 2.1.0')

        // The opened release: its version is plain text, and it is expanded already.
        tap({ target: { data: () => ({ id: ROOT, kind: 'release' }) } })
        await flushPromises()
        expect(w.find('[data-testid="release-map-open"]').exists()).toBe(false)
        expect(w.get('[data-testid="release-map-version"]').text()).toBe('Version 1.0.0')
        expect(w.find('[data-testid="release-map-expand"]').exists()).toBe(false)
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('2 artifacts on its source code entry and deliverables')
    })

    it('shows where an artifact of a deliverable or of the source code entry sits, and downloads it by its uuid', async () => {
        downloadArtifactFile.mockResolvedValue({ bytes: new ArrayBuffer(1), disposition: null, mediaType: null })
        const w = mountPanel()
        await flushPromises()
        const tap = instances[0].handlers['tap:node']
        const box = `${ROOT}/dlv/${DLV}`
        tap({ target: { data: () => ({ id: box, kind: 'holder', release: ROOT, holder: DLV, holderKind: 'DELIVERABLE' }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('scribe-image')
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('1 artifact')

        tap({ target: { data: () => ({ id: `${box}/${u(211)}`, kind: 'artifact', release: ROOT, artifact: u(211), holder: DLV, holderKind: 'DELIVERABLE' }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-artifact-place"]').text()).toBe('On deliverable scribe-image of Scribe 1.0.0')
        // A BOM: two links, augmented (CycloneDX 1.6) and as uploaded, named as on the release page.
        expect(w.find('[data-testid="release-map-download"]').exists()).toBe(false)
        expect(w.get('[data-testid="release-map-download-augmented"]').text()).toBe('Augmented (CycloneDX 1.6)')
        await w.get('[data-testid="release-map-download-augmented"]').trigger('click')
        await flushPromises()
        expect(downloadArtifactFile).toHaveBeenLastCalledWith(`/api/manual/v1/artifact/${u(211)}/download`)
        expect(saveBlob).toHaveBeenLastCalledWith(expect.anything(), `${u(211)}-BOM-augmented.cdx.json`, 'application/json')
        await w.get('[data-testid="release-map-download-raw"]').trigger('click')
        await flushPromises()
        expect(downloadArtifactFile).toHaveBeenLastCalledWith(`/api/manual/v1/artifact/${u(211)}/rawdownload`)
        expect(saveBlob).toHaveBeenLastCalledWith(expect.anything(), `${u(211)}-BOM.cdx.json`, 'application/json')

        tap({ target: { data: () => ({ id: `${ROOT}/sce/${SCE}/${u(210)}`, kind: 'artifact', release: ROOT, artifact: u(210), holder: SCE, holderKind: 'SOURCE_CODE' }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-artifact-place"]').text()).toBe('On the source code entry of Scribe 1.0.0')
    })

    it('expands a component release to its boxes and collapses it, fetching only that release', async () => {
        const w = mountPanel()
        await flushPromises()
        expect(instances[0].elements.some((e: any) => e.data.id === `${LIB}/dlv/${LIB_DLV}`)).toBe(false)
        expect(w.get('[data-testid="release-map-legend"]').text()).not.toContain('Attestation')
        query.mockClear()
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: LIB, kind: 'release' }) } })
        await flushPromises()
        expect(w.find('[data-testid="release-map-artifacts"]').exists()).toBe(false)
        expect(w.get('[data-testid="release-map-expand"]').text()).toBe('Expand release')
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await flushPromises()
        expect(query.mock.calls.map((c) => c[0].variables)).toEqual([{ releaseUuid: LIB, root: false, artifacts: true }])
        const shown = instances[instances.length - 1]
        expect(shown.elements.find((e: any) => e.data.id === `${LIB}/dlv/${LIB_DLV}/${u(212)}`).data.parent).toBe(`${LIB}/dlv/${LIB_DLV}`)
        expect(shown.fits).toBe(1)
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('Attestation')
        // The card stays on the release after the redraw, now offering to collapse it.
        expect(w.get('[data-testid="release-map-expand"]').text()).toBe('Collapse release')
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('1 artifact on its source code entry and deliverables')

        query.mockClear()
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await flushPromises()
        expect(query).not.toHaveBeenCalled()
        expect(instances[instances.length - 1].elements.some((e: any) => e.data.id === `${LIB}/dlv/${LIB_DLV}`)).toBe(false)
        expect(instances[instances.length - 1].elements.some((e: any) => e.data.id === `${ROOT}/dlv/${DLV}`)).toBe(true)
        expect(w.get('[data-testid="release-map-expand"]').text()).toBe('Expand release')
    })

    it('expands a product release to the components it pins, with their artifacts, and collapses it', async () => {
        const w = mountPanel()
        await flushPromises()
        query.mockClear()
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: NEW, kind: 'release' }) } })
        await flushPromises()
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await flushPromises()
        // The product itself, then Engine; the root is on the map already.
        expect(query.mock.calls.map((c) => c[0].variables)).toEqual([
            { releaseUuid: NEW, root: false, artifacts: true },
            { releaseUuid: ENGINE, root: false, artifacts: false }
        ])
        const ids = instances[instances.length - 1].elements.map((e: any) => e.data.id)
        expect(ids).toEqual(expect.arrayContaining([ENGINE, `PINS:${NEW}>${ENGINE}`, `${ENGINE}/${u(220)}`, `PINS:${NEW}>${ROOT}`]))
        expect(w.get('[data-testid="release-map-expand"]').text()).toBe('Collapse release')

        query.mockClear()
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await flushPromises()
        expect(query).not.toHaveBeenCalled()
        const after = instances[instances.length - 1].elements.map((e: any) => e.data.id)
        expect(after).not.toContain(ENGINE)
        expect(after).toEqual(expect.arrayContaining([NEW, ROOT, LIB]))
    })

    it('drops an expansion that arrives after the map moved to another release', async () => {
        const w = mountPanel()
        await flushPromises()
        let answer: (v: any) => void = () => {}
        query.mockImplementationOnce(() => new Promise((resolve) => { answer = resolve }))
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: LIB, kind: 'release' }) } })
        await flushPromises()
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await w.setProps({ releaseUuid: LIB })
        await flushPromises()
        const drawn = instances.length
        answer({ data: JSON.parse(JSON.stringify(LIB_ALL)) })
        await flushPromises()
        // No redraw for the old answer, and nothing of it kept for the new map.
        expect(instances).toHaveLength(drawn)
        expect(instances[drawn - 1].destroyed).toBe(false)
        expect(w.find('[data-testid="release-map-expand-error"]').exists()).toBe(false)
    })

    it('says when a release cannot be expanded', async () => {
        const w = mountPanel()
        await flushPromises()
        query.mockImplementationOnce(async () => { throw Object.assign(new Error('x'), { graphQLErrors: [{ message: 'Not authorized' }] }) })
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: LIB, kind: 'release' }) } })
        await flushPromises()
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await flushPromises()
        expect(w.get('[data-testid="release-map-expand-error"]').text()).toBe('The release could not be expanded: Not authorized')
        expect(w.get('[data-testid="release-map-expand"]').text()).toBe('Expand release')
    })

    it('draws the latest release of a downstream product and a summary node; tapping it says what it stands for', async () => {
        const w = mountPanel()
        await flushPromises()
        const els = instances[0].elements
        const ids = els.map((e: any) => e.data.id)
        expect(ids).toContain(NEW)
        expect(ids).not.toContain(OLD)
        const summary = els.find((e: any) => e.data.kind === 'summary')
        expect(summary.data).toMatchObject({ summary: SUITE_KEY, label: '+1 older' })
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('Older releases')
        // The downstream release is not fetched.
        expect(query.mock.calls.map((c) => c[0].variables.releaseUuid)).toEqual([ROOT, LIB])

        query.mockClear()
        instances[0].handlers['tap:node']({ target: { data: () => summary.data } })
        await flushPromises()
        // Nothing is drawn or fetched: the card points to the Downstream switch.
        expect(instances).toHaveLength(1)
        expect(query).not.toHaveBeenCalled()
        expect(w.get('[data-testid="release-map-summary"]').text()).toBe('1 older release of Suite')
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('Switch Downstream to All')
        expect(w.find('[data-testid="release-map-expand"]').exists()).toBe(false)
        // A downstream release's card offers no per-group expansion.
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: NEW, kind: 'release' }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-details"]').text()).not.toContain('Show all')
        expect(w.find('[data-testid="release-map-collapse"]').exists()).toBe(false)
    })

    it('draws every downstream release with Downstream All, without fetching again', async () => {
        const v = mountPanel()
        await flushPromises()
        query.mockClear()
        const before = instances.length
        await v.get('[data-testid="release-map-downstream-all"]').trigger('click')
        await flushPromises()
        expect(instances.length).toBe(before + 1)
        expect(instances[instances.length - 1].elements.map((e: any) => e.data.id)).toContain(OLD)
        expect(instances[instances.length - 1].elements.some((e: any) => e.data.kind === 'summary')).toBe(false)
        expect(instances[instances.length - 1].fits).toBe(1)
        expect(query).not.toHaveBeenCalled()
        await v.get('[data-testid="release-map-downstream-latest"]').trigger('click')
        await flushPromises()
        expect(instances[instances.length - 1].elements.map((e: any) => e.data.id)).not.toContain(OLD)
    })

    it('says on the card when expanding a release draws nothing new, and leaves it as it was', async () => {
        const w = mountPanel()
        await flushPromises()
        const drawn = instances.length
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: SOLO, kind: 'release' }) } })
        await flushPromises()
        await w.get('[data-testid="release-map-expand"]').trigger('click')
        await flushPromises()
        expect(w.get('[data-testid="release-map-expand-note"]').text())
            .toBe('Nothing to add: this release has no artifacts, source code entry or deliverables registered, and what it pins or what describes it is on the map already.')
        expect(instances).toHaveLength(drawn)
        expect(w.get('[data-testid="release-map-expand"]').text()).toBe('Expand release')
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: LIB, kind: 'release' }) } })
        await flushPromises()
        expect(w.find('[data-testid="release-map-expand-note"]').exists()).toBe(false)
    })

    it('draws a deliverable with no artifacts as a box with a hint', async () => {
        const w = mountPanel()
        await flushPromises()
        const box = `${ROOT}/dlv/${EMPTY_DLV}`
        const els = instances[0].elements
        expect(els.find((e: any) => e.data.id === box).data).toMatchObject({ kind: 'holder', label: 'scribe-chart' })
        expect(els.find((e: any) => e.data.id === `${box}/empty`).data).toMatchObject({ kind: 'empty', parent: box, label: 'no artifacts' })
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: box, kind: 'holder', release: ROOT, holder: EMPTY_DLV, holderKind: 'DELIVERABLE' }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('No artifacts')
    })

    it('shows the full name of a node with a shortened label while the pointer is on it', async () => {
        const w = mountPanel()
        await flushPromises()
        const h = instances[0].handlers
        h['mouseover:node']({ target: { data: (k: string) => (k === 'title' ? 'registry.example.com/team/scribe-image' : undefined) }, renderedPosition: { x: 100, y: 40 } })
        await flushPromises()
        const tip = w.get('[data-testid="release-map-tip"]')
        expect(tip.text()).toBe('registry.example.com/team/scribe-image')
        expect(tip.attributes('style')).toContain('left: 114px')
        h['mouseout:node']({})
        await flushPromises()
        expect(w.find('[data-testid="release-map-tip"]').exists()).toBe(false)
        h['mouseover:node']({ target: { data: () => undefined }, renderedPosition: { x: 1, y: 1 } })
        await flushPromises()
        expect(w.find('[data-testid="release-map-tip"]').exists()).toBe(false)
    })

    it('says above the map how many releases it draws of how many there are when the cap cuts it', async () => {
        const w = mountPanel(WIDE)
        await flushPromises()
        expect(w.get('[data-testid="release-map-downstream-latest"]').text()).toBe('Latest product release')
        expect(w.find('[data-testid="release-map-truncated"]').exists()).toBe(false)
        await w.get('[data-testid="release-map-downstream-all"]').trigger('click')
        await flushPromises()
        expect(w.get('[data-testid="release-map-truncated"]').text())
            .toBe('Showing 80 of 86 releases (the map is capped at 80). Open a release on the map to map from there.')
        expect(instances[instances.length - 1].elements.filter((e: any) => e.data.kind === 'release')).toHaveLength(80)
    })

    it('downloads a tapped artifact as uploaded when its name is clicked, named after its display identifier', async () => {
        const bytes = new ArrayBuffer(3)
        downloadArtifactFile.mockResolvedValue({ bytes, disposition: null, mediaType: 'application/json' })
        const w = mountPanel()
        await flushPromises()
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: `${LIB}/${u(200)}`, kind: 'artifact', release: LIB, artifact: u(200) }) } })
        await flushPromises()
        const link = w.get('[data-testid="release-map-download"]')
        expect(link.text()).toBe('lib.vex.json')
        await link.trigger('click')
        await flushPromises()
        expect(downloadArtifactFile).toHaveBeenCalledWith(`/api/manual/v1/artifact/${u(200)}/rawdownload`)
        expect(saveBlob).toHaveBeenCalledWith(bytes, 'lib.vex.json', 'application/json')
    })

    it('says when a download is refused, and forgets it on the next selection', async () => {
        downloadArtifactFile.mockRejectedValue(new Error('HTTP 403: Forbidden'))
        const w = mountPanel()
        await flushPromises()
        const tap = instances[0].handlers['tap:node']
        tap({ target: { data: () => ({ id: `${LIB}/${u(200)}`, kind: 'artifact', release: LIB, artifact: u(200) }) } })
        await flushPromises()
        await w.get('[data-testid="release-map-download"]').trigger('click')
        await flushPromises()
        expect(w.get('[data-testid="release-map-download-error"]').text()).toBe('Download failed: HTTP 403: Forbidden')
        expect(saveBlob).not.toHaveBeenCalled()
        tap({ target: { data: () => ({ id: LIB, kind: 'release' }) } })
        await flushPromises()
        expect(w.find('[data-testid="release-map-download-error"]').exists()).toBe(false)
    })

    it('zooms in and out about the centre by a step, within the limits, and only with a map drawn', async () => {
        let answer: (v: any) => void = () => {}
        query.mockImplementationOnce(() => new Promise((resolve) => { answer = resolve }))
        const w = mountPanel()
        await flushPromises()
        const zoomIn = () => w.get('[data-testid="release-map-zoom-in"]')
        const zoomOut = () => w.get('[data-testid="release-map-zoom-out"]')
        expect(zoomIn().attributes('disabled')).toBeDefined()
        expect(zoomOut().attributes('disabled')).toBeDefined()
        expect(zoomIn().attributes('aria-label')).toBe('Zoom in')
        expect(zoomOut().attributes('title')).toBe('Zoom out')
        answer({ data: JSON.parse(JSON.stringify(ANSWERS[ROOT])) })
        await flushPromises()
        expect(zoomIn().attributes('disabled')).toBeUndefined()
        await zoomIn().trigger('click')
        await flushPromises()
        expect(instances[0].zooms).toEqual([{ level: 1.25, renderedPosition: { x: 400, y: 300 } }])
        await zoomOut().trigger('click')
        await zoomOut().trigger('click')
        expect(instances[0].zooms.map((z) => z.level)).toEqual([1.25, 1, 0.8])
        // At the limits: the level stays within them and the button is disabled.
        instances[0].level = 2.9
        await zoomIn().trigger('click')
        await flushPromises()
        expect(instances[0].zooms[instances[0].zooms.length - 1].level).toBe(3)
        expect(zoomIn().attributes('disabled')).toBeDefined()
        instances[0].level = 0.08
        instances[0].handlers.zoom({})
        await flushPromises()
        expect(zoomOut().attributes('disabled')).toBeDefined()
        expect(zoomIn().attributes('disabled')).toBeUndefined()
    })

    it('shows the refusal of the root and loads again on retry', async () => {
        query.mockImplementationOnce(async () => { throw Object.assign(new Error('x'), { graphQLErrors: [{ message: 'Not authorized' }] }) })
        const w = mountPanel()
        await flushPromises()
        expect(w.get('[data-testid="release-map-error"]').text()).toContain('Not authorized')
        expect(instances).toHaveLength(0)
        expect(w.get('[data-testid="release-map-zoom-in"]').attributes('disabled')).toBeDefined()
        await w.get('[data-testid="release-map-retry"]').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="release-map-error"]').exists()).toBe(false)
        expect(instances).toHaveLength(1)
    })

    it('draws again for another release and drops the old graph', async () => {
        const w = mountPanel()
        await flushPromises()
        await w.setProps({ releaseUuid: LIB })
        await flushPromises()
        expect(instances).toHaveLength(2)
        expect(instances[0].destroyed).toBe(true)
        expect(instances[1].elements.find((e: any) => e.data.root).data.id).toBe(LIB)
        w.unmount()
        expect(instances[1].destroyed).toBe(true)
    })
})
