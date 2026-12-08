// @vitest-environment happy-dom
//
// FDAW-218 T-13 (3.8): the Update plan item of the Create and Update finding analysis dialogs, mounted. Not acceptable
// sets and locks Out-of-cycle with the server's text under it; No update needed asks for the reason; a new control row
// offers no planned update while a stored one keeps it under its new label; Save sends patchDisposition only by the
// rule of assessmentInputOf, including the legacy Not acceptable record moved to Acceptable (round 2, F-2). The GraphQL
// client and the notification are mocked and the teleporting modal renders in place, as in vulnAnalysisModalRequired.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: (m: any) => mutate(m) } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any),
    useNotification: () => ({ success: vi.fn(), warning: vi.fn(), error: vi.fn() }) }))
vi.mock('vuex', () => ({ useStore: () => ({ getters: {
    myuser: { installationType: 'SAAS' }, myorg: {}, orgById: () => ({ settings: {} }), componentById: () => null,
    branchById: () => null, releaseById: () => null
} }) }))

// Module level: the cold SFC and naive-ui transform runs while the file is collected (FDAW-169 round 2, T-1).
const { default: Create } = await import('./CreateVulnAnalysisModal.vue')
const { default: Update } = await import('./UpdateVulnAnalysisModal.vue')
const { NSelect } = await import('naive-ui')

const global = { stubs: { Modal: { props: ['show'], template: '<div v-if="show"><slot/><slot name="action"/></div>' } } }
const ROW = { id: 'CVE-2099-0001', type: 'Vulnerability', purl: 'pkg:npm/a@1', location: 'pkg:npm/a@1', aliases: [], severity: 'HIGH' }
const RECORD = { uuid: 'a1', org: 'o1', findingId: 'CVE-2099-0001', location: 'pkg:npm/a@1', scope: 'RELEASE',
    analysisState: 'EXPLOITABLE', analysisHistory: [], findingAliases: [], responses: ['UPDATE'],
    discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'MEDIUM', controls: [{ type: 'PLANNED_UPDATE', description: 'Upgrade in 2.1' }],
    residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: 'why' }
const LOCKED = 'An uncontrolled residual risk needs an out-of-cycle update.'

const selectBy = (w: any, placeholder: string) =>
    w.findAllComponents(NSelect).find((s: any) => String(s.props('placeholder') || '').startsWith(placeholder))
async function choose (w: any, placeholder: string, value: any) {
    selectBy(w, placeholder)!.vm.$emit('update:value', value)
    await flushPromises()
}
const plan = (w: any) => selectBy(w, 'Select how the fix reaches devices')
const note = (w: any) => w.find('[data-testid="update-plan-note"]')
const sentInput = () => mutate.mock.calls[mutate.mock.calls.length - 1][0].variables.analysis
async function save (w: any, label: string) {
    await w.findAll('button').find((b: any) => b.text() === label)!.trigger('click')
    await flushPromises()
}
async function openCreate () {
    // FDAW-222 T-12: release context, so Create defaults to RELEASE and offers the update plan
    const w = mount(Create, { props: { show: false, findingRow: ROW, orgUuid: 'o1', releaseUuid: 'r1',
        releaseVersion: '1.0.0' }, global })
    await w.setProps({ show: true })
    await flushPromises()
    await choose(w, 'Select analysis state', 'EXPLOITABLE')
    return w
}
async function openUpdate (record: any) {
    const w = mount(Update, { props: { show: false, analysisRecord: record }, global })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}

beforeEach(() => {
    mutate.mockReset()
    mutate.mockResolvedValue({ data: { createVulnAnalysis: { uuid: 'a1' }, updateVulnAnalysis: { uuid: 'a1' } } })
})

describe('the Create dialog (FDAW-218 T-13)', () => {
    it('Not acceptable sets and locks Out-of-cycle with the server text; Save sends both keys', async () => {
        const w = await openCreate()
        expect(plan(w)!.props('disabled')).toBe(false)
        expect(plan(w)!.props('options').map((o: any) => o.value)).toEqual(['REGULAR_CYCLE', 'OUT_OF_CYCLE'])
        await choose(w, 'Select acceptable or not acceptable', 'NOT_ACCEPTABLE')
        expect(plan(w)!.props('value')).toBe('OUT_OF_CYCLE')
        expect(plan(w)!.props('disabled')).toBe(true)
        expect(plan(w)!.props('options')).toEqual([{ label: 'Out-of-cycle update, as soon as possible', value: 'OUT_OF_CYCLE' }])
        expect(note(w).text()).toBe(LOCKED)
        await save(w, 'Create Analysis')
        expect(sentInput().residualRiskAcceptability).toBe('NOT_ACCEPTABLE')
        expect(sentInput().patchDisposition).toBe('OUT_OF_CYCLE')
        w.unmount()
    })

    it('Acceptable offers all three; No update needed asks for the reason and is sent; back to Not acceptable relocks', async () => {
        const w = await openCreate()
        await choose(w, 'Select acceptable or not acceptable', 'ACCEPTABLE')
        expect(plan(w)!.props('options').map((o: any) => o.value)).toEqual(['NOT_NEEDED', 'REGULAR_CYCLE', 'OUT_OF_CYCLE'])
        expect(note(w).exists()).toBe(false)
        await choose(w, 'Select how the fix reaches devices', 'NOT_NEEDED')
        expect(note(w).text()).toBe('Say why in the rationale.')
        await save(w, 'Create Analysis')
        expect(sentInput().patchDisposition).toBe('NOT_NEEDED')
        await choose(w, 'Select acceptable or not acceptable', 'NOT_ACCEPTABLE')
        expect(plan(w)!.props('value')).toBe('OUT_OF_CYCLE')
        expect(note(w).text()).toBe(LOCKED)
        w.unmount()
    })

    it('no update plan chosen sends no key', async () => {
        const w = await openCreate()
        await choose(w, 'Select acceptable or not acceptable', 'ACCEPTABLE')
        await save(w, 'Create Analysis')
        expect('patchDisposition' in sentInput()).toBe(false)
        w.unmount()
    })

    it('a new control row offers no planned update', async () => {
        const w = await openCreate()
        await w.findAll('button').find((b: any) => b.text() === 'Add risk control')!.trigger('click')
        await flushPromises()
        expect(selectBy(w, 'Kind')!.props('options').map((o: any) => o.value)).toEqual(['DESIGN', 'COMPENSATING', 'LABELING'])
        w.unmount()
    })
})

describe('the Update dialog (FDAW-218 T-13)', () => {
    it('a legacy Not acceptable record shows Out-of-cycle, locked; an untouched Save sends no plan', async () => {
        const w = await openUpdate(RECORD)
        expect(plan(w)!.props('value')).toBe('OUT_OF_CYCLE')
        expect(plan(w)!.props('disabled')).toBe(true)
        expect(note(w).text()).toBe(LOCKED)
        await save(w, 'Update Analysis')
        expect('patchDisposition' in sentInput()).toBe(false)
        expect('residualRiskAcceptability' in sentInput()).toBe(false)
        w.unmount()
    })

    it('F-2: the legacy record changed to Acceptable with the shown plan kept sends patchDisposition OUT_OF_CYCLE', async () => {
        const w = await openUpdate(RECORD)
        await choose(w, 'Select acceptable or not acceptable', 'ACCEPTABLE')
        expect(plan(w)!.props('value')).toBe('OUT_OF_CYCLE')
        expect(plan(w)!.props('disabled')).toBe(false)
        await save(w, 'Update Analysis')
        expect(sentInput().residualRiskAcceptability).toBe('ACCEPTABLE')
        expect(sentInput().patchDisposition).toBe('OUT_OF_CYCLE')
        w.unmount()
    })

    it('a stored plan equal to the shown one sends nothing; a changed one is sent', async () => {
        const w = await openUpdate({ ...RECORD, residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'REGULAR_CYCLE' })
        expect(plan(w)!.props('value')).toBe('REGULAR_CYCLE')
        await save(w, 'Update Analysis')
        expect('patchDisposition' in sentInput()).toBe(false)
        await choose(w, 'Select how the fix reaches devices', 'OUT_OF_CYCLE')
        await save(w, 'Update Analysis')
        expect(sentInput().patchDisposition).toBe('OUT_OF_CYCLE')
        w.unmount()
    })

    it('a stored planned-update control keeps its kind, shown as not yet in place; a new row cannot pick it', async () => {
        const w = await openUpdate(RECORD)
        const rows = w.findAllComponents(NSelect).filter((s: any) => s.props('placeholder') === 'Kind')
        expect(rows[0].props('value')).toBe('PLANNED_UPDATE')
        expect(rows[0].props('options')).toContainEqual({ label: 'Planned update (not yet in place)', value: 'PLANNED_UPDATE' })
        await w.findAll('button').find((b: any) => b.text() === 'Add risk control')!.trigger('click')
        await flushPromises()
        const added = w.findAllComponents(NSelect).filter((s: any) => s.props('placeholder') === 'Kind')[1]
        expect(added.props('options').map((o: any) => o.value)).toEqual(['DESIGN', 'COMPENSATING', 'LABELING'])
        w.unmount()
    })
})
