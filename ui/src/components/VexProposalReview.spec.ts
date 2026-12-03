// @vitest-environment happy-dom
//
// FDAW-175 T-12: the proposal review shows the discovery method, and the risk level and controls when set; Modify
// offers the discovery method and sends it (left out when none is chosen, which keeps the proposal's).
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (q: any) => query(q), mutate: (m: any) => mutate(m) } }))
vi.mock('vuex', () => ({ useStore: () => ({ getters: { myuser: { installationType: 'OSS' } } }) }))
vi.mock('vue-router', () => ({
    useRoute: () => ({ params: { uuid: 'p1', orguuid: 'o1' } }),
    useRouter: () => ({ push: vi.fn(), resolve: () => ({ href: '/x' }) }),
    RouterLink: { props: ['to'], template: '<a><slot/></a>' }
}))
vi.mock('@/utils/userLookup', () => ({ useOrgUsersIndex: () => ({ format: (u: string) => u }) }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any),
    useMessage: () => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }) }))

const { default: Review } = await import('./VexProposalReview.vue')
const { NSelect } = await import('naive-ui')

const PROPOSAL = {
    uuid: 'p1', org: 'o1', sourceArtifact: 'a1', sourceFormat: 'CDX_VEX', sourceStatementJson: '{}', signatureStatus: 'UNSIGNED',
    scope: 'RELEASE', scopeUuid: 'r1', location: 'pkg:npm/a@1', rawLocation: 'pkg:npm/a@1', findingId: 'CVE-2099-0001',
    findingType: 'VULNERABILITY', analysisState: 'EXPLOITABLE', analysisJustification: null, details: 'd', severity: 'HIGH',
    responses: [], recommendation: null, workaround: null, discoveryMethod: 'SUPPLIER_NOTIFICATION', riskLevel: 'MEDIUM',
    controls: [{ type: 'COMPENSATING', description: 'Network segmentation' }], status: 'PENDING', statusReason: null,
    targetVulnAnalysis: null, mitigationAttestation: null, actedAt: null, actedBy: null, translationNotes: [],
    issuerClass: 'SELF', userImportMode: 'STAGE', userIssuerClassOverride: null, demotionReason: null
}
let proposal: any = PROPOSAL
let ceBackend = false

beforeEach(() => {
    proposal = PROPOSAL
    ceBackend = false
    query.mockReset()
    mutate.mockReset()
    query.mockImplementation(async (opts: any) => {
        const op = opts.query.definitions[0].name.value
        if (op === 'GetVexStatementProposal') {
            const full = opts.query.loc.source.body.includes('discoveryMethod')
            if (full && ceBackend) throw { errors: [{ message: 'Validation error (FieldUndefined@[getVexStatementProposal/discoveryMethod])' }] }
            return { data: { getVexStatementProposal: full ? proposal : { ...proposal, discoveryMethod: undefined, riskLevel: undefined, controls: undefined } } }
        }
        if (op === 'GetVulnAnalysisByLocationAndFinding') return { data: { getVulnAnalysisByLocationAndFinding: [] } }
        return { data: {} }
    })
    mutate.mockResolvedValue({ data: { updateVexStatementProposal: { uuid: 'p1' } } })
})

async function opened () {
    const w = mount(Review)
    await flushPromises()
    return w
}
const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)

describe('VexProposalReview discovery method, risk level and controls (T-12)', () => {
    it('the detail shows the method, the risk level and the controls', async () => {
        const w = await opened()
        expect(tid(w, 'vex-proposal-method').text()).toBe('Supplier notification')
        expect(tid(w, 'vex-proposal-risk-level').text()).toBe('Medium')
        expect(w.findAll('[data-testid="vex-proposal-control"]').map((e: any) => e.text()))
            .toEqual(['Compensating: Network segmentation'])
        w.unmount()
    })

    it('without them: a dash for the method, no risk level or controls items', async () => {
        proposal = { ...PROPOSAL, discoveryMethod: null, riskLevel: null, controls: null }
        const w = await opened()
        expect(tid(w, 'vex-proposal-method').text()).toBe('—')
        expect(tid(w, 'vex-proposal-risk-level').exists()).toBe(false)
        expect(tid(w, 'vex-proposal-control').exists()).toBe(false)
        w.unmount()
    })

    it('Modify offers the method, starting from the proposal\'s, and sends the one chosen', async () => {
        const w = await opened()
        await w.findAll('button').find((b: any) => b.text() === 'Modify')!.trigger('click')
        await flushPromises()
        const select = w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === 'vex-proposal-method-select')!
        expect(select.props('value')).toBe('SUPPLIER_NOTIFICATION')
        expect(select.props('options').map((o: any) => o.value))
            .toEqual(['SBOM_ANALYSIS', 'SECURITY_TESTING', 'SUPPLIER_NOTIFICATION', 'EXTERNAL_REPORT', 'INTERNAL_REVIEW'])
        select.vm.$emit('update:value', 'INTERNAL_REVIEW')
        await flushPromises()
        await w.findAll('button').find((b: any) => b.text() === 'Save changes')!.trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.updates.discoveryMethod).toBe('INTERNAL_REVIEW')
        w.unmount()
    })

    it('Modify with no method chosen leaves the key out', async () => {
        proposal = { ...PROPOSAL, discoveryMethod: null }
        const w = await opened()
        await w.findAll('button').find((b: any) => b.text() === 'Modify')!.trigger('click')
        await flushPromises()
        await w.findAll('button').find((b: any) => b.text() === 'Save changes')!.trigger('click')
        await flushPromises()
        const updates = mutate.mock.calls[0][0].variables.updates
        expect(Object.prototype.hasOwnProperty.call(updates, 'discoveryMethod')).toBe(false)
        expect(updates.analysisState).toBe('EXPLOITABLE')
        w.unmount()
    })

    it('a backend without the fields (the CE mirror): the review loads without them, and Modify offers no method', async () => {
        ceBackend = true
        const w = await opened()
        expect(w.text()).toContain('VEX Proposal')
        expect(tid(w, 'vex-proposal-method').exists()).toBe(false)
        await w.findAll('button').find((b: any) => b.text() === 'Modify')!.trigger('click')
        await flushPromises()
        expect(w.findAllComponents(NSelect).some((s: any) => s.attributes('data-testid') === 'vex-proposal-method-select')).toBe(false)
        await w.findAll('button').find((b: any) => b.text() === 'Save changes')!.trigger('click')
        await flushPromises()
        expect(Object.prototype.hasOwnProperty.call(mutate.mock.calls[0][0].variables.updates, 'discoveryMethod')).toBe(false)
        w.unmount()
    })
})

// FDAW-212 T-1: the new v-if items in the proposal's n-descriptions and the Modify form, read and edited, with and
// without the fields and on a backend without them, log no duplicate-key warning.
describe('VexProposalReview: no duplicate-key warnings (FDAW-212 T-1)', () => {
    it.each([
        ['all fields', () => { proposal = PROPOSAL }],
        ['no method, risk level or controls', () => { proposal = { ...PROPOSAL, discoveryMethod: null, riskLevel: null, controls: null } }],
        ['the CE mirror', () => { ceBackend = true }]
    ])('%s: read, Modify, Cancel', async (_name, arrange) => {
        arrange()
        const warnings: string[] = []
        const w = mount(Review, { global: { config: { warnHandler: (msg: string) => { warnings.push(msg) } } } })
        await flushPromises()
        await w.findAll('button').find((b: any) => b.text() === 'Modify')!.trigger('click')
        await flushPromises()
        await w.findAll('button').find((b: any) => b.text() === 'Cancel')!.trigger('click')
        await flushPromises()
        expect(w.text()).toContain('VEX Proposal')
        expect(warnings.filter(m => m.includes('Duplicate keys'))).toEqual([])
        w.unmount()
    })
})
