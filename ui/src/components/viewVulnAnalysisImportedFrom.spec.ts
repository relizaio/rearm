// @vitest-environment happy-dom
//
// FDAW-175 T-13: in the Finding Analysis Records dialog's history column, an entry a VEX import wrote
// (importedFromArtifact) reads "Imported from a VEX", linked to the release's VEX tab when a release is known; other
// entries carry no such mark. The modal renders in place and its child dialogs are stubbed.
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const RECORD = {
    uuid: 'va1', org: 'o1', location: 'pkg:npm/a@1', locationType: 'PURL', findingId: 'CVE-2099-0001', findingAliases: [],
    findingType: 'VULNERABILITY', scope: 'RELEASE', scopeUuid: 'r1', analysisState: 'NOT_AFFECTED',
    analysisJustification: 'CODE_NOT_REACHABLE', severity: 'HIGH', responses: [], recommendation: null, workaround: null,
    controls: [], analysisHistory: [
        { state: 'IN_TRIAGE', createdDate: '2026-11-01T10:00:00Z', responses: [], controls: [], importedFromArtifact: null },
        { state: 'NOT_AFFECTED', justification: 'CODE_NOT_REACHABLE', createdDate: '2026-11-02T10:00:00Z', responses: [],
            controls: [], discoveryMethod: 'SUPPLIER_NOTIFICATION', importedFromArtifact: 'art1', importedFromProposal: 'p1' }
    ],
    releaseDetails: { uuid: 'r1', version: '1.0.0' }, branchDetails: null, componentDetails: null
}
let record: any = RECORD
const query = vi.fn(async () => ({ data: { getVulnAnalysisByLocationAndFinding: [record] } }))
vi.mock('@/utils/graphql', () => ({ default: { query: () => query(), mutate: vi.fn() } }))
vi.mock('vuex', () => ({ useStore: () => ({ getters: { myorg: { uuid: 'o1' }, myuser: { installationType: 'SAAS',
    permissions: { permissions: [] } } } }) }))
vi.mock('vue-router', () => ({
    RouterLink: { props: ['to'], template: '<a :data-to="JSON.stringify(to)"><slot/></a>' },
    useRouter: () => ({ push: vi.fn() }), useRoute: () => ({ params: {}, query: {} })
}))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ error: vi.fn(), success: vi.fn() }) }))

const { default: View } = await import('./ViewVulnAnalysisModal.vue')

const global = { stubs: { Modal: { props: ['show'], template: '<div v-if="show"><slot/></div>' },
    UpdateVulnAnalysisModal: true, CreateVulnAnalysisModal: true } }

async function opened (props: any = {}) {
    const w = mount(View, { props: { show: false, orgUuid: 'o1', location: 'pkg:npm/a@1', findingId: 'CVE-2099-0001',
        findingType: 'VULNERABILITY', ...props }, global })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}

describe('ViewVulnAnalysisModal history: Imported from a VEX (T-13)', () => {
    it('marks the imported entry only, linked to the release VEX tab', async () => {
        record = RECORD
        const w = await opened({ releaseUuid: 'r9' })
        const marks = w.findAll('[data-testid="history-imported-from-vex"]')
        expect(marks).toHaveLength(1)
        expect(marks[0].text()).toBe('Imported from a VEX')
        expect(JSON.parse(marks[0].attributes('data-to')!)).toEqual({ name: 'ReleaseView', params: { uuid: 'r9' }, query: { tab: 'vex' } })
        w.unmount()
    })

    it('without a release from the host, links the record\'s release; with none, plain text', async () => {
        record = RECORD
        const w = await opened()
        expect(JSON.parse(w.find('[data-testid="history-imported-from-vex"]').attributes('data-to')!).params.uuid).toBe('r1')
        w.unmount()
        record = { ...RECORD, scope: 'ORG', releaseDetails: null }
        const plain = await opened()
        const mark = plain.find('[data-testid="history-imported-from-vex"]')
        expect(mark.text()).toBe('Imported from a VEX')
        expect(mark.element.tagName).toBe('SPAN')
        plain.unmount()
    })
})

// FDAW-212 T-1: the history column with and without the imported mark, and the host release changing, logs no
// duplicate-key warning.
describe('ViewVulnAnalysisModal history: no duplicate-key warnings (FDAW-212 T-1)', () => {
    it('the imported mark rendered, re-rendered and gone', async () => {
        record = RECORD
        const warnings: string[] = []
        const config = { warnHandler: (msg: string) => { warnings.push(msg) } }
        const w = mount(View, { props: { show: false, orgUuid: 'o1', location: 'pkg:npm/a@1', findingId: 'CVE-2099-0001',
            findingType: 'VULNERABILITY', releaseUuid: 'r9' }, global: { ...global, config } })
        await w.setProps({ show: true })
        await flushPromises()
        expect(w.findAll('[data-testid="history-imported-from-vex"]')).toHaveLength(1)
        await w.setProps({ releaseUuid: 'r8' })
        await flushPromises()
        await w.setProps({ show: false })
        await flushPromises()
        record = { ...RECORD, analysisHistory: RECORD.analysisHistory.map((e: any) => ({ ...e, importedFromArtifact: null })) }
        await w.setProps({ show: true })
        await flushPromises()
        expect(warnings.filter(m => m.includes('Duplicate keys'))).toEqual([])
        w.unmount()
    })
})
