// @vitest-environment happy-dom
//
// The Map tab of the release page. The GraphQL client, Cytoscape and its ELK extension are mocked: the
// spec checks what is asked, what is handed to Cytoscape, the legend, the details of a tapped node, the
// Show all artifacts toggle, the layout switch and the error path.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))

interface FakeCy { elements: any[], layout: any, handlers: Record<string, (evt: any) => void>, destroyed: boolean, layouts: any[], fits: number }
const instances: FakeCy[] = []
const used: any[] = []
const elkRegister = vi.fn()
vi.mock('cytoscape-elk', () => ({ default: elkRegister }))
vi.mock('cytoscape', () => ({
    default: Object.assign((opts: any) => {
        const rec: FakeCy = { elements: opts.elements, layout: opts.layout, handlers: {}, destroyed: false, layouts: [], fits: 0 }
        instances.push(rec)
        const cy: any = {
            on: (event: string, a: any, b?: any) => { rec.handlers[b ? `${event}:${a}` : event] = b ?? a },
            destroy: () => { rec.destroyed = true },
            layout: (o: any) => ({ run: () => { rec.layouts.push(o) } }),
            fit: () => { rec.fits++ }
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
const ANSWERS: Record<string, any> = {
    [ROOT]: {
        release: {
            uuid: ROOT, version: '1.0.0', componentDetails: { uuid: u(90), name: 'Scribe', type: 'PRODUCT', kind: 'GENERIC' },
            artifactDetails: [], parentReleases: [{ release: LIB }], inProducts: [],
            sourceCodeEntryDetails: { uuid: SCE, commit: 'abcdef0123', artifactDetails: [{ uuid: u(210), displayIdentifier: 'sast.sarif', type: 'SARIF' }] },
            variantDetails: [{ uuid: u(80), outboundDeliverableDetails: [{ uuid: DLV, displayIdentifier: 'scribe-image', artifactDetails: [{ uuid: u(211), displayIdentifier: 'image.cdx.json', type: 'BOM' }] }] }]
        },
        outgoing: [], describedBy: [], derivedBy: []
    },
    [LIB]: {
        release: {
            uuid: LIB, version: '2.1.0', componentDetails: { uuid: u(91), name: 'Lib', type: 'COMPONENT', kind: 'GENERIC' },
            artifactDetails: [{ uuid: u(200), displayIdentifier: 'lib.cdx.json', type: 'BOM' }], parentReleases: []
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
        const answer = v.releaseUuid === LIB && v.artifacts ? LIB_ALL : ANSWERS[v.releaseUuid]
        return { data: JSON.parse(JSON.stringify(answer ?? { release: null })) }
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
        // Cytoscape is drawn with the ELK extension registered once, in the Layered layout.
        expect(used).toEqual([elkRegister])
        expect(instances[0].layout.name).toBe('elk')
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('Product release')
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('BOM')
        expect(w.find('[data-testid="release-map-error"]').exists()).toBe(false)
        expect(w.find('[data-testid="release-map-truncated"]').exists()).toBe(false)
    })

    it('shows the details of a tapped release with a link to it, and of a tapped artifact', async () => {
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

        tap({ target: { data: () => ({ id: `${LIB}/${u(200)}`, kind: 'artifact', release: LIB, artifact: u(200) }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('lib.cdx.json')
        expect(w.get('[data-testid="release-map-details"]').text()).toContain('On Lib 2.1.0')

        tap({ target: { data: () => ({ id: ROOT, kind: 'release' }) } })
        await flushPromises()
        expect(w.find('[data-testid="release-map-open"]').exists()).toBe(false)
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
        await w.get('[data-testid="release-map-download"]').trigger('click')
        await flushPromises()
        expect(downloadArtifactFile).toHaveBeenCalledWith(`/api/manual/v1/artifact/${u(211)}/rawdownload`)
        expect(saveBlob).toHaveBeenCalledWith(expect.anything(), 'image.cdx.json', undefined)

        tap({ target: { data: () => ({ id: `${ROOT}/sce/${SCE}/${u(210)}`, kind: 'artifact', release: ROOT, artifact: u(210), holder: SCE, holderKind: 'SOURCE_CODE' }) } })
        await flushPromises()
        expect(w.get('[data-testid="release-map-artifact-place"]').text()).toBe('On the source code entry of Scribe 1.0.0')
    })

    it('Show all artifacts fetches the other releases with their artifacts and draws their boxes; off draws without them', async () => {
        const w = mountPanel()
        await flushPromises()
        expect(instances[0].elements.some((e: any) => e.data.id === `${LIB}/dlv/${LIB_DLV}`)).toBe(false)
        expect(w.get('[data-testid="release-map-legend"]').text()).not.toContain('Attestation')
        query.mockClear()

        await w.get('[data-testid="release-map-all-artifacts"]').trigger('click')
        await flushPromises()
        expect(query.mock.calls.map((c) => c[0].variables)).toEqual([
            { releaseUuid: ROOT, root: true, artifacts: true },
            { releaseUuid: LIB, root: false, artifacts: true }
        ])
        const all = instances[instances.length - 1].elements
        expect(all.find((e: any) => e.data.id === `${LIB}/dlv/${LIB_DLV}/${u(212)}`).data.parent).toBe(`${LIB}/dlv/${LIB_DLV}`)
        expect(w.get('[data-testid="release-map-legend"]').text()).toContain('Attestation')

        query.mockClear()
        await w.get('[data-testid="release-map-all-artifacts"]').trigger('click')
        await flushPromises()
        expect(query).not.toHaveBeenCalled()
        expect(instances[instances.length - 1].elements.some((e: any) => e.data.id === `${LIB}/dlv/${LIB_DLV}`)).toBe(false)
        expect(instances[instances.length - 1].elements.some((e: any) => e.data.id === `${ROOT}/dlv/${DLV}`)).toBe(true)
        expect(w.get('[data-testid="release-map-legend"]').text()).not.toContain('Attestation')
    })

    it('switches between the Layered and the Free layout without fetching again', async () => {
        const w = mountPanel()
        await flushPromises()
        query.mockClear()
        expect(instances[0].elements.filter((e: any) => e.group === 'edges').every((e: any) => e.classes === 'taxi')).toBe(true)
        await w.get('[data-testid="release-map-layout-free"]').trigger('click')
        await flushPromises()
        const free = instances[instances.length - 1]
        expect(free.layout.name).toBe('cose')
        expect(free.elements.some((e: any) => e.classes)).toBe(false)
        await w.get('[data-testid="release-map-arrange"]').trigger('click')
        expect(free.layouts.map((l) => l.name)).toEqual(['cose'])
        await w.get('[data-testid="release-map-layout-layered"]').trigger('click')
        await flushPromises()
        expect(instances[instances.length - 1].layout.name).toBe('elk')
        expect(query).not.toHaveBeenCalled()
        expect(used).toHaveLength(1)
    })

    it('downloads a tapped artifact as uploaded when its name is clicked, named after its display identifier', async () => {
        const bytes = new ArrayBuffer(3)
        downloadArtifactFile.mockResolvedValue({ bytes, disposition: null, mediaType: 'application/json' })
        const w = mountPanel()
        await flushPromises()
        instances[0].handlers['tap:node']({ target: { data: () => ({ id: `${LIB}/${u(200)}`, kind: 'artifact', release: LIB, artifact: u(200) }) } })
        await flushPromises()
        const link = w.get('[data-testid="release-map-download"]')
        expect(link.text()).toBe('lib.cdx.json')
        await link.trigger('click')
        await flushPromises()
        expect(downloadArtifactFile).toHaveBeenCalledWith(`/api/manual/v1/artifact/${u(200)}/rawdownload`)
        expect(saveBlob).toHaveBeenCalledWith(bytes, 'lib.cdx.json', 'application/json')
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

    it('re-arranges and fits on request', async () => {
        const w = mountPanel()
        await flushPromises()
        await w.get('[data-testid="release-map-arrange"]').trigger('click')
        await w.get('[data-testid="release-map-fit"]').trigger('click')
        expect(instances[0].layouts.map((l) => l.name)).toEqual(['elk'])
        expect(instances[0].fits).toBe(1)
    })

    it('shows the refusal of the root and loads again on retry', async () => {
        query.mockImplementationOnce(async () => { throw Object.assign(new Error('x'), { graphQLErrors: [{ message: 'Not authorized' }] }) })
        const w = mountPanel()
        await flushPromises()
        expect(w.get('[data-testid="release-map-error"]').text()).toContain('Not authorized')
        expect(instances).toHaveLength(0)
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
