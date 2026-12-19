// @vitest-environment happy-dom
//
// FDAW-219 T-9 (3.7): the Withdraw conclusion action of the Update finding analysis dialog, mounted. The button shows
// for a Pro installation, a writer and a record with a conclusion only; the confirm button needs a non-blank reason;
// confirm sends clearVulnAnalysisConclusion with the uuid and the trimmed reason, emits updated and closes; a server
// error keeps the dialog open with the reason and shows the text; the dialog's strings hold none of the banned words.
// The GraphQL client, the store and the notification are mocked and the teleporting modals render in place, as in
// vulnAnalysisUpdatePlan.spec.ts.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
const notified = { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
const WRITER = { permissions: { permissions: [{ scope: 'ORGANIZATION', org: 'o1', object: 'o1', type: 'READ_ONLY',
    functions: ['FINDING_ANALYSIS_READ', 'FINDING_ANALYSIS_WRITE'] }] } }
const READER = { permissions: { permissions: [{ scope: 'ORGANIZATION', org: 'o1', object: 'o1', type: 'READ_ONLY',
    functions: ['FINDING_ANALYSIS_READ'] }] } }
const getters: any = {
    myuser: { installationType: 'SAAS', ...WRITER }, myorg: {}, orgById: () => ({ settings: {} }), componentById: () => null,
    branchById: () => null, releaseById: () => null
}
// FDAW-231: the dialog reads the FDA premarket switch on open; it answers offered, so the regulatory wording stands
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(async (o: any) =>
    o?.query?.definitions?.[0]?.name?.value === 'FdaPremarketSwitch'
        ? { data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: 'p' } } } : undefined),
mutate: (m: any) => mutate(m) } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => notified }))
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))

// Module level: the cold SFC and naive-ui transform runs while the file is collected (FDAW-169 round 2, T-1).
const { default: Update } = await import('./UpdateVulnAnalysisModal.vue')
const { default: FieldLabel } = await import('./FieldLabel.vue')
const { NFormItem, NSelect, NInput } = await import('naive-ui')
const A = await import('@/utils/assessmentFields')

const global = { stubs: { Modal: { props: ['show', 'title'],
    template: '<div v-if="show"><div>{{ title }}</div><slot/><slot name="action"/></div>' } } }
const CONCLUDED = { uuid: 'a1', org: 'o1', findingId: 'CVE-2099-0001', location: 'pkg:npm/a@1', scope: 'RELEASE',
    analysisState: 'EXPLOITABLE', analysisHistory: [{ state: 'EXPLOITABLE', details: 'Reachable.', responses: ['UPDATE'] }],
    findingAliases: [], responses: ['UPDATE'], discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'MEDIUM',
    controls: [{ type: 'COMPENSATING', description: 'Segmentation' }], residualRiskAcceptability: 'ACCEPTABLE',
    residualRiskRationale: 'Isolated network.', riskFileReference: 'SRMR-014 4.2', patchDisposition: 'REGULAR_CYCLE' }
const WITHDRAWN = { ...CONCLUDED, residualRiskAcceptability: null, residualRiskRationale: null, riskFileReference: null,
    patchDisposition: null, analysisHistory: [...CONCLUDED.analysisHistory, { state: 'EXPLOITABLE', details: 'Reachable.',
        responses: ['UPDATE'], discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'MEDIUM',
        controls: CONCLUDED.controls, conclusionWithdrawal: { reason: 'wrong scope', withdrawnBy: 'u1', withdrawnByName: 'Ana' } }] }

const button = (w: any) => w.find('[data-testid="withdraw-conclusion"]')
const dialog = (w: any) => w.find('[data-testid="withdraw-conclusion-dialog"]')
const confirm = (w: any) => w.findAll('button').filter((b: any) => b.text() === 'Withdraw conclusion').pop()
async function openUpdate (record: any) {
    const w = mount(Update, { props: { show: false, analysisRecord: record }, global })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}
async function openDialog (w: any) {
    await button(w).trigger('click')
    await flushPromises()
}
async function typeReason (w: any, reason: string) {
    await w.find('[data-testid="withdraw-conclusion-reason"] textarea').setValue(reason)
    await flushPromises()
}

beforeEach(() => {
    mutate.mockReset()
    mutate.mockResolvedValue({ data: { clearVulnAnalysisConclusion: WITHDRAWN } })
    notified.success.mockReset()
    notified.error.mockReset()
    getters.myuser = { installationType: 'SAAS', ...WRITER }
})

describe('the Withdraw conclusion button (FDAW-219 T-9 a)', () => {
    it('shows for a Pro installation, a writer and an Exploitable record with a conclusion', async () => {
        const w = await openUpdate(CONCLUDED)
        expect(button(w).exists()).toBe(true)
        expect(button(w).text()).toBe('Withdraw conclusion')
        expect(dialog(w).exists()).toBe(false)
        w.unmount()
    })

    it('is hidden on a CE installation', async () => {
        getters.myuser = { installationType: 'OSS', ...WRITER }
        const w = await openUpdate(CONCLUDED)
        expect(button(w).exists()).toBe(false)
        w.unmount()
    })

    it('is hidden without write permission', async () => {
        getters.myuser = { installationType: 'SAAS', ...READER }
        const w = await openUpdate(CONCLUDED)
        expect(button(w).exists()).toBe(false)
        w.unmount()
    })

    it('is hidden for a record with no conclusion', async () => {
        const w = await openUpdate({ ...CONCLUDED, residualRiskAcceptability: null, residualRiskRationale: null,
            riskFileReference: null, patchDisposition: null })
        expect(button(w).exists()).toBe(false)
        w.unmount()
    })
})

describe('an organization-wide record (FDAW-222 T-11)', () => {
    const ORG_CONCLUDED = { ...CONCLUDED, scope: 'ORG' }
    const ORG_PLAIN = { ...CONCLUDED, scope: 'ORG', residualRiskAcceptability: null, residualRiskRationale: null,
        riskFileReference: null, patchDisposition: null }
    const EIGHT = ['Discovery method', 'Risk level', 'Risk controls', 'Responses', 'Recommendation', 'Workaround',
        'Residual risk conclusion', 'Residual risk rationale']
    const CONCLUSION_KEYS = ['residualRiskAcceptability', 'residualRiskRationale', 'riskFileReference', 'patchDisposition']
    const labelOf = (item: any) => item.findComponent(FieldLabel).exists() ? item.findComponent(FieldLabel).props('label') : item.props('label')
    const item = (w: any, label: string) => w.findAllComponents(NFormItem).find((i: any) => labelOf(i) === label)
    const conclusionInputs = (w: any) => [
        item(w, 'Residual risk conclusion').findComponent(NSelect),
        item(w, 'Update plan').findComponent(NSelect),
        item(w, 'Residual risk rationale').findComponent(NInput),
        item(w, 'Risk file reference (optional)').findComponent(NInput)
    ]
    const note = (w: any) => w.find('[data-testid="conclusion-scope-note"]')

    it('holding a conclusion: the four inputs are disabled and show it, keep their marks, with the kept note and Withdraw', async () => {
        const w = await openUpdate(ORG_CONCLUDED)
        const inputs = conclusionInputs(w)
        for (const i of inputs) expect(i.props('disabled')).toBe(true)
        expect(inputs.map((i: any) => i.props('value'))).toEqual(['ACCEPTABLE', 'REGULAR_CYCLE', 'Isolated network.', 'SRMR-014 4.2'])
        const marked = w.findAllComponents(NFormItem).filter((i: any) => i.props('showRequireMark') === true).map(labelOf)
        // FDAW-223: the record's Acceptable conclusion also marks Update plan (the UPDATE_PLAN row)
        expect(marked.sort()).toEqual([...EIGHT, 'Update plan'].sort())
        expect(note(w).text()).toBe(A.ORG_CONCLUSION_KEPT_NOTE)
        expect(button(w).exists()).toBe(true)
        w.unmount()
    })

    it('holding a conclusion: Save sends none of the four keys, even when a locked input reports a change', async () => {
        mutate.mockResolvedValue({ data: { updateVulnAnalysis: { uuid: 'a1' } } })
        const w = await openUpdate(ORG_CONCLUDED)
        item(w, 'Residual risk rationale').findComponent(NInput).vm.$emit('update:value', 'Changed at ORG.')
        item(w, 'Details (Impact Statement)').findComponent(NInput).vm.$emit('update:value', 'Still reachable.')
        await flushPromises()
        await w.findAll('button').find((b: any) => b.text() === 'Update Analysis')!.trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        const sent = mutate.mock.calls[0][0].variables.analysis
        expect(sent.details).toBe('Still reachable.')
        for (const key of CONCLUSION_KEYS) expect(sent).not.toHaveProperty(key)
        w.unmount()
    })

    it('without a conclusion: the inputs are disabled, the scope note shows, no Withdraw', async () => {
        const w = await openUpdate(ORG_PLAIN)
        for (const i of conclusionInputs(w)) expect(i.props('disabled')).toBe(true)
        expect(note(w).text()).toBe(A.CONCLUSION_SCOPE_NOTE)
        expect(button(w).exists()).toBe(false)
        w.unmount()
    })

    it('a release record is unchanged: the inputs are enabled and there is no note', async () => {
        const w = await openUpdate(CONCLUDED)
        const [acceptability, , rationale, reference] = conclusionInputs(w)
        for (const i of [acceptability, rationale, reference]) expect(i.props('disabled')).toBeFalsy()
        expect(note(w).exists()).toBe(false)
        w.unmount()
    })
})

describe('the Withdraw conclusion dialog (FDAW-219 T-9 b to e)', () => {
    it('(b) the confirm button is disabled for an empty or blank reason', async () => {
        const w = await openUpdate(CONCLUDED)
        await openDialog(w)
        expect(dialog(w).exists()).toBe(true)
        expect(confirm(w)!.attributes('disabled')).toBeDefined()
        await typeReason(w, '   \n ')
        expect(confirm(w)!.attributes('disabled')).toBeDefined()
        await typeReason(w, 'wrong scope')
        expect(confirm(w)!.attributes('disabled')).toBeUndefined()
        w.unmount()
    })

    it('(c) confirm sends the uuid and the trimmed reason, emits updated with the result and closes', async () => {
        const w = await openUpdate(CONCLUDED)
        await openDialog(w)
        await typeReason(w, '  wrong scope \n')
        await confirm(w)!.trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        const call = mutate.mock.calls[0][0]
        expect(call.variables).toEqual({ analysisUuid: 'a1', reason: 'wrong scope' })
        expect(call.mutation.definitions[0].name.value).toBe('clearVulnAnalysisConclusion')
        expect(w.emitted('updated')).toEqual([[WITHDRAWN]])
        expect(w.emitted('update:show')).toEqual([[false]])
        expect(dialog(w).exists()).toBe(false)
        expect(notified.success).toHaveBeenCalledTimes(1)
        const shown = notified.success.mock.calls[0][0]
        expect(shown.content).toBe('Residual risk conclusion withdrawn')
        // FDAW-169: the record is Exploitable, so the notice names the gaps a regulatory package now has
        expect(shown.meta).toBe('Needed before a regulatory package can be confirmed or finalized: residual risk conclusion,'
            + ' residual risk rationale')
        w.unmount()
    })

    it('(d) a server error keeps the dialog open with the reason and shows the text', async () => {
        mutate.mockRejectedValue(new Error('This analysis has no residual risk conclusion to withdraw.'))
        const w = await openUpdate(CONCLUDED)
        await openDialog(w)
        await typeReason(w, 'wrong scope')
        await confirm(w)!.trigger('click')
        await flushPromises()
        expect(dialog(w).exists()).toBe(true)
        expect((w.find('[data-testid="withdraw-conclusion-reason"] textarea').element as HTMLTextAreaElement).value)
            .toBe('wrong scope')
        expect(notified.error).toHaveBeenCalledTimes(1)
        expect(notified.error.mock.calls[0][0].meta).toBe('This analysis has no residual risk conclusion to withdraw.')
        expect(w.emitted('updated')).toBeUndefined()
        w.unmount()
    })

    it('(e) the dialog strings hold none of the banned words', async () => {
        const w = await openUpdate(CONCLUDED)
        await openDialog(w)
        const reason = w.find('[data-testid="withdraw-conclusion-reason"] textarea')
        const text = [dialog(w).text(), button(w).text(), reason.attributes('placeholder')].join(' ')
        expect(text).toContain('Withdraw residual risk conclusion')
        expect(text).toContain('This clears the residual risk conclusion, its rationale, the risk file reference and the'
            + ' update plan of this record. Discovery method, risk level, risk controls and the VEX statement are kept.'
            + ' The withdrawn conclusion stays in the history with your reason. Unsaved changes in the Update dialog are'
            + ' discarded.')
        expect(text).toContain('Why the conclusion no longer stands')
        for (const banned of ['signed', 'approved', 'authorized', 'sign', 'critical', 'known unacceptable']) {
            expect(new RegExp(`\\b${banned}\\b`, 'i').test(text), banned).toBe(false)
        }
        w.unmount()
    })
})
