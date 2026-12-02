// @vitest-environment happy-dom
//
// FDAW-169 T-7 (3.2, 3.3): the Create and Update finding analysis dialogs mark, per state, the fields a regulatory
// package needs, show one legend line and the list of what is missing, never block Save, and say after Save what is
// still missing. Mounted with a Pro or an OSS user; the GraphQL client and the notification are mocked and the
// teleporting modal renders in place.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: (m: any) => mutate(m) } }))
const success = vi.fn()
const warning = vi.fn()
const error = vi.fn()
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ success, warning, error }) }))
const user = { installationType: 'SAAS' as string }
vi.mock('vuex', () => ({ useStore: () => ({ getters: {
    myuser: user, myorg: {}, orgById: () => ({ settings: {} }), componentById: () => null, branchById: () => null,
    releaseById: () => null
} }) }))

const { default: Create } = await import('./CreateVulnAnalysisModal.vue')
const { default: Update } = await import('./UpdateVulnAnalysisModal.vue')
const { default: FieldLabel } = await import('./FieldLabel.vue')
const { NFormItem, NSelect, NInput } = await import('naive-ui')
const A = await import('@/utils/assessmentFields')

const global = { stubs: { Modal: { props: ['show'], template: '<div v-if="show"><slot/><slot name="action"/></div>' } } }
const ROW = { id: 'CVE-2099-0001', type: 'Vulnerability', purl: 'pkg:npm/a@1', location: 'pkg:npm/a@1', aliases: [], severity: 'HIGH' }
const RECORD = { uuid: 'a1', org: 'o1', findingId: 'CVE-2099-0001', location: 'pkg:npm/a@1', scope: 'ORG',
    analysisState: 'IN_TRIAGE', analysisHistory: [], findingAliases: [] }
const MISSING = 'Needed before a regulatory package can be confirmed or finalized: '

type Kind = 'create' | 'update'
async function open (kind: Kind, kev = false) {
    const w = kind === 'create'
        ? mount(Create, { props: { show: false, findingRow: { ...ROW, knownExploited: kev }, orgUuid: 'o1' }, global })
        : mount(Update, { props: { show: false, analysisRecord: RECORD, knownExploited: kev }, global })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}
const selectBy = (w: any, placeholder: string) =>
    w.findAllComponents(NSelect).find((s: any) => String(s.props('placeholder') || '').startsWith(placeholder))
async function choose (w: any, placeholder: string, value: any) {
    selectBy(w, placeholder)!.vm.$emit('update:value', value)
    await flushPromises()
}
async function type (w: any, placeholder: string, value: string) {
    w.findAllComponents(NInput).find((i: any) => String(i.props('placeholder') || '').startsWith(placeholder))!
        .vm.$emit('update:value', value)
    await flushPromises()
}
const state = (w: any, s: string) => choose(w, 'Select analysis state', s)
const labelOf = (item: any) => item.findComponent(FieldLabel).exists() ? item.findComponent(FieldLabel).props('label') : item.props('label')
const marked = (w: any): string[] => w.findAllComponents(NFormItem).filter((i: any) => i.props('showRequireMark') === true).map(labelOf)
const shown = (w: any): string[] => w.findAllComponents(NFormItem).map(labelOf)
const legend = (w: any) => w.find('[data-testid="assessment-required-legend"]')
const alert = (w: any) => w.find('[data-testid="assessment-missing"]')
const placeholderOf = (w: any, label: string) =>
    w.findAllComponents(NFormItem).find((i: any) => labelOf(i) === label)!.findComponent(NInput).props('placeholder')
async function save (w: any, kind: Kind) {
    const label = kind === 'create' ? 'Create Analysis' : 'Update Analysis'
    await w.findAll('button').find((b: any) => b.text() === label)!.trigger('click')
    await flushPromises()
}

const EIGHT = ['Discovery method', 'Risk level', 'Risk controls', 'Responses', 'Recommendation', 'Workaround',
    'Residual risk conclusion', 'Residual risk rationale']

beforeEach(() => {
    user.installationType = 'SAAS'
    mutate.mockReset()
    mutate.mockResolvedValue({ data: { createVulnAnalysis: { uuid: 'a1' }, updateVulnAnalysis: { uuid: 'a1' } } })
    success.mockReset()
    warning.mockReset()
    error.mockReset()
})

describe.each(['create', 'update'] as Kind[])('%s dialog: required marks (FDAW-169 T-7)', (kind) => {
    it('Exploitable: the eight items carry the mark, Details does not, the legend has the three-way sentence', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(marked(w).sort()).toEqual([...EIGHT].sort())
        expect(marked(w)).not.toContain('Details (Impact Statement)')
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND + A.ASSESSMENT_RESPONSE_NOTE)
        // 3.3: Workaround is marked, so its placeholder drops (optional)
        expect(placeholderOf(w, 'Workaround')).toBe('Workaround description')
        w.unmount()
    })

    it('Resolved: Details marked, Risk level visible and unmarked', async () => {
        const w = await open(kind)
        await state(w, 'RESOLVED')
        expect(marked(w).sort()).toEqual(['Details (Impact Statement)', 'Discovery method'])
        expect(shown(w)).toContain('Risk level')
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND)
        expect(placeholderOf(w, 'Details (Impact Statement)')).toBe('Additional details')
        w.unmount()
    })

    it('Not affected: Justification and Details marked, the pair sentence', async () => {
        const w = await open(kind)
        await state(w, 'NOT_AFFECTED')
        expect(marked(w).sort()).toEqual(['Details (Impact Statement)', 'Discovery method', 'Justification'])
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND + A.ASSESSMENT_PAIR_NOTE)
        w.unmount()
    })

    it('Not affected, known exploited: Details marked, Justification not, no pair sentence, the KEV sentence', async () => {
        const w = await open(kind, true)
        await state(w, 'NOT_AFFECTED')
        expect(marked(w).sort()).toEqual(['Details (Impact Statement)', 'Discovery method'])
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND + A.ASSESSMENT_KEV_NOTE)
        w.unmount()
    })

    it('In triage: no mark, the note in the legend slot, no alert; Save sends and warns with the note', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        await state(w, 'IN_TRIAGE')
        expect(marked(w)).toEqual([])
        expect(legend(w).text()).toBe(A.ASSESSMENT_IN_TRIAGE_NOTE)
        expect(alert(w).exists()).toBe(false)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(warning).toHaveBeenCalledWith({ title: 'Analysis saved', content: A.ASSESSMENT_IN_TRIAGE_NOTE, duration: 8000 })
        expect(success).not.toHaveBeenCalled()
        w.unmount()
    })

    it('Not affected with a justification: no alert once a discovery method is chosen; Save says success', async () => {
        const w = await open(kind)
        await state(w, 'NOT_AFFECTED')
        await choose(w, 'Select justification', 'CODE_NOT_PRESENT')
        expect(alert(w).text()).toBe(MISSING + 'discovery method')
        await choose(w, 'Select how the finding was found', 'SBOM_ANALYSIS')
        expect(alert(w).exists()).toBe(false)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(success).toHaveBeenCalledTimes(1)
        expect(warning).not.toHaveBeenCalled()
        w.unmount()
    })

    it('Save with gaps is not blocked: the mutation is sent, then the warning names what is missing', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        const text = MISSING + 'discovery method, risk level, controls, response, residual risk conclusion, residual risk rationale'
        expect(alert(w).text()).toBe(text)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(warning).toHaveBeenCalledWith({ title: 'Analysis saved', content: text, duration: 8000 })
        expect(success).not.toHaveBeenCalled()
        w.unmount()
    })

    it('an OSS user: no mark, no legend, no alert, and the success notification', async () => {
        user.installationType = 'OSS'
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(marked(w)).toEqual([])
        expect(legend(w).exists()).toBe(false)
        expect(alert(w).exists()).toBe(false)
        expect(placeholderOf(w, 'Workaround')).toBe('Workaround description (optional)')
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(success).toHaveBeenCalledTimes(1)
        expect(warning).not.toHaveBeenCalled()
        w.unmount()
    })
})

describe('the Create dialog reads the KEV flag of its finding row (FDAW-169 T-7, T-8)', () => {
    it('known exploited, Resolved with a method and details: no gap', async () => {
        const w = await open('create', true)
        await state(w, 'RESOLVED')
        await choose(w, 'Select how the finding was found', 'SBOM_ANALYSIS')
        await type(w, 'Additional details', 'Fixed in 1.2.')
        expect(alert(w).exists()).toBe(false)
        w.unmount()
    })

    it('known exploited, Not affected with a method and a justification but no details: explanation is listed', async () => {
        const w = await open('create', true)
        await state(w, 'NOT_AFFECTED')
        await choose(w, 'Select how the finding was found', 'SBOM_ANALYSIS')
        await choose(w, 'Select justification', 'CODE_NOT_PRESENT')
        expect(alert(w).text()).toBe(MISSING + 'explanation')
        w.unmount()
    })
})
