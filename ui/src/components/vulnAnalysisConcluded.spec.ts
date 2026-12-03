// @vitest-environment happy-dom
//
// FDAW-220 T-12 (3.8): who concluded, and the confirm of a carried conclusion, in the Update finding analysis dialog,
// mounted. The stamp line shows for a Pro record with a conclusionRecord; the carried notice and its checkbox show when
// the server says the conclusion needs confirming; Save with the box ticked sends residualRiskAcceptability unchanged,
// without it does not; the box resets on reopen; on CE nothing of this shows. The GraphQL client, the store and the
// notification are mocked and the teleporting modals render in place, as in vulnAnalysisWithdrawConclusion.spec.ts.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
const notified = { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
const WRITER = { permissions: { permissions: [{ scope: 'ORGANIZATION', org: 'o1', object: 'o1', type: 'READ_ONLY',
    functions: ['FINDING_ANALYSIS_READ', 'FINDING_ANALYSIS_WRITE'] }] } }
const getters: any = {
    myuser: { installationType: 'SAAS', ...WRITER }, myorg: {}, orgById: () => ({ settings: {} }), componentById: () => null,
    branchById: () => null, releaseById: () => null
}
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(async (o: any) =>
    o?.query?.definitions?.[0]?.name?.value === 'FdaPremarketSwitch'
        ? { data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: 'p' } } } : undefined),
mutate: (m: any) => mutate(m) } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => notified }))
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))

// Module level: the cold SFC and naive-ui transform runs while the file is collected (FDAW-169 round 2, T-1).
const { default: Update } = await import('./UpdateVulnAnalysisModal.vue')

const global = { stubs: { Modal: { props: ['show', 'title'],
    template: '<div v-if="show"><div>{{ title }}</div><slot/><slot name="action"/></div>' } } }
const AT = '2026-12-03T10:15:30.123456Z'
const CONCLUDED = { uuid: 'a1', org: 'o1', findingId: 'CVE-2099-0001', location: 'pkg:npm/a@1', scope: 'RELEASE',
    analysisState: 'EXPLOITABLE', analysisHistory: [{ state: 'EXPLOITABLE', details: 'Reachable.', responses: ['UPDATE'] }],
    findingAliases: [], responses: ['UPDATE'], discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'MEDIUM',
    controls: [{ type: 'COMPENSATING', description: 'Segmentation' }], residualRiskAcceptability: 'ACCEPTABLE',
    residualRiskRationale: 'Isolated network.', riskFileReference: 'SRMR-014 4.2', patchDisposition: 'REGULAR_CYCLE',
    conclusionRecord: { concludedBy: { user: 'u1', name: 'Dana Analyst' }, concludedByKind: 'USER', concludedAt: AT,
        derived: false, reconfirmationNeeded: false } }
const CARRIED = { ...CONCLUDED, conclusionRecord: { ...CONCLUDED.conclusionRecord, reconfirmationNeeded: true } }

const stamp = (w: any) => w.find('[data-testid="conclusion-stamp"]')
const carried = (w: any) => w.find('[data-testid="conclusion-carried"]')
const box = (w: any) => w.find('[data-testid="confirm-carried-conclusion"]')
const sentInput = () => mutate.mock.calls[mutate.mock.calls.length - 1][0].variables.analysis
async function openUpdate (record: any) {
    const w = mount(Update, { props: { show: false, analysisRecord: record }, global })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}
async function save (w: any) {
    await w.findAll('button').find((b: any) => b.text() === 'Update Analysis')!.trigger('click')
    await flushPromises()
}
async function tick (w: any) {
    await box(w).trigger('click')
    await flushPromises()
}

beforeEach(() => {
    mutate.mockReset()
    mutate.mockResolvedValue({ data: { updateVulnAnalysis: CONCLUDED } })
    notified.success.mockReset()
    notified.error.mockReset()
    getters.myuser = { installationType: 'SAAS', ...WRITER }
})

describe('the conclusion stamp and the carried conclusion (FDAW-220 T-12)', () => {
    it('shows the stamp line for a Pro record with a conclusionRecord, and no carried notice when none is needed', async () => {
        const w = await openUpdate(CONCLUDED)
        expect(stamp(w).text()).toBe('Concluded by Dana Analyst, 2026-12-03 10:15 UTC')
        expect(carried(w).exists()).toBe(false)
        expect(box(w).exists()).toBe(false)
        w.unmount()
    })

    it('shows the carried notice and the checkbox when the conclusion needs confirming', async () => {
        const w = await openUpdate(CARRIED)
        expect(carried(w).text()).toBe('Residual risk conclusion carried from 2026-12-03 10:15 UTC (Dana Analyst). The'
            + ' finding became exploitable again after it was recorded: confirm or change it.')
        expect(box(w).text()).toBe('Confirm this residual risk conclusion now')
        w.unmount()
    })

    it('at ORG scope the carried notice shows but the confirm box does not (FDAW-222 conclusionLocked)', async () => {
        const w = await openUpdate({ ...CARRIED, scope: 'ORG' })
        expect(carried(w).exists()).toBe(true)
        expect(box(w).exists()).toBe(false)
        expect(w.find('[data-testid="conclusion-scope-note"]').exists()).toBe(true)
        w.unmount()
    })

    it('Save with the box ticked sends the acceptability unchanged; without it, it is not sent', async () => {
        const w = await openUpdate(CARRIED)
        await save(w)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(sentInput()).not.toHaveProperty('residualRiskAcceptability')
        await w.setProps({ show: false })
        await w.setProps({ show: true })
        await flushPromises()
        await tick(w)
        await save(w)
        expect(mutate).toHaveBeenCalledTimes(2)
        expect(sentInput().residualRiskAcceptability).toBe('ACCEPTABLE')
        w.unmount()
    })

    it('the box resets on reopen', async () => {
        const w = await openUpdate(CARRIED)
        await tick(w)
        expect(box(w).find('.n-checkbox--checked').exists() || box(w).classes().includes('n-checkbox--checked')).toBe(true)
        await w.setProps({ show: false })
        await w.setProps({ show: true })
        await flushPromises()
        expect(box(w).classes().includes('n-checkbox--checked')).toBe(false)
        await save(w)
        expect(sentInput()).not.toHaveProperty('residualRiskAcceptability')
        w.unmount()
    })

    it('on CE nothing of this shows', async () => {
        getters.myuser = { installationType: 'OSS', ...WRITER }
        const w = await openUpdate(CARRIED)
        expect(stamp(w).exists()).toBe(false)
        expect(carried(w).exists()).toBe(false)
        expect(box(w).exists()).toBe(false)
        w.unmount()
    })
})
