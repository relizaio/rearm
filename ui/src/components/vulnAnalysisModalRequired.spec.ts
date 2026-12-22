// @vitest-environment happy-dom
//
// FDAW-169 T-7 (3.2, 3.3), FDAW-231 T-8, FDAW-223 T-12: the Create and Update finding analysis dialogs mark, per state, the fields a regulatory
// package needs, show one legend line and the list of what is missing, never block Save, and say after Save what is
// still missing. Mounted with a Pro or an OSS user; the GraphQL client and the notification are mocked and the
// teleporting modal renders in place.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
// FDAW-231 T-8: the dialogs read the FDA premarket switch on open; by default it answers offered, so the regulatory
// wording of FDAW-169 stands
const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (q: any) => query(q), mutate: (m: any) => mutate(m) } }))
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
// the legend sentences the requirement table builds (FDAW-169 texts, FDAW-231 derivation)
const ASSESSMENT_PAIR_NOTE = ' For Justification and Details, one of the two is enough.'
const ASSESSMENT_RESPONSE_NOTE = ' For Responses, Recommendation and Workaround, one of the three is enough.'
const ASSESSMENT_KEV_NOTE = ' A known exploited finding needs Details in every state but In triage.'
const { FDA_PREMARKET_SWITCH_QUERY } = await import('@/utils/fdaPremarketSwitch')
const OFFERED = { data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: 'p' } } }
const NOT_OFFERED = { data: { fdaPremarketSwitch: { available: true, on: false, offered: false, previewText: null } } }
let switchAnswer: () => Promise<any> = async () => OFFERED
const switchCalls = () => query.mock.calls.filter(c => c[0]?.query === FDA_PREMARKET_SWITCH_QUERY)

const global = { stubs: { Modal: { props: ['show'], template: '<div v-if="show"><slot/><slot name="action"/></div>' } } }
const ROW = { id: 'CVE-2099-0001', type: 'Vulnerability', purl: 'pkg:npm/a@1', location: 'pkg:npm/a@1', aliases: [], severity: 'HIGH' }
const RECORD = { uuid: 'a1', org: 'o1', findingId: 'CVE-2099-0001', location: 'pkg:npm/a@1', scope: 'RELEASE',
    analysisState: 'IN_TRIAGE', analysisHistory: [], findingAliases: [] }
const MISSING = 'Needed before a regulatory package can be confirmed or finalized: '

type Kind = 'create' | 'update'
async function open (kind: Kind, kev = false) {
    const w = kind === 'create'
        // FDAW-222 T-12: release context, so Create defaults to RELEASE and offers the residual risk items
        ? mount(Create, { props: { show: false, findingRow: { ...ROW, knownExploited: kev }, orgUuid: 'o1',
            releaseUuid: 'r1', releaseVersion: '1.0.0' }, global })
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
    switchAnswer = async () => OFFERED
    query.mockReset()
    query.mockImplementation((q: any) => q?.query === FDA_PREMARKET_SWITCH_QUERY ? switchAnswer() : undefined)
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
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND + ASSESSMENT_RESPONSE_NOTE)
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
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND + ASSESSMENT_PAIR_NOTE)
        w.unmount()
    })

    it('Not affected, known exploited: Details marked, Justification not, no pair sentence, the KEV sentence', async () => {
        const w = await open(kind, true)
        await state(w, 'NOT_AFFECTED')
        expect(marked(w).sort()).toEqual(['Details (Impact Statement)', 'Discovery method'])
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND + ASSESSMENT_KEV_NOTE)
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

describe.each(['create', 'update'] as Kind[])('%s dialog: a control in place and an update plan (FDAW-223 T-12)', (kind) => {
    const conclude = (w: any, value: string | null) => choose(w, 'Select acceptable or not acceptable', value)
    async function addControl (w: any, type: string, description: string) {
        await w.findAll('button').find((b: any) => b.text() === 'Add risk control')!.trigger('click')
        await flushPromises()
        const kinds = w.findAllComponents(NSelect).filter((s: any) => s.props('placeholder') === 'Kind')
        kinds[kinds.length - 1].vm.$emit('update:value', type)
        const texts = w.findAllComponents(NInput).filter((i: any) => i.props('placeholder') === 'One-line description')
        texts[texts.length - 1].vm.$emit('update:value', description)
        await flushPromises()
    }
    const warned = (w: any) => w.find('[data-testid="controls-not-in-place"]')
    const prompted = (w: any) => w.find('[data-testid="labeling-only"]')
    const NOT_IN_PLACE = 'control in place (a planned update is not one)'

    it('Exploitable with Acceptable chosen marks Update plan; with Not acceptable or none it does not', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(marked(w)).not.toContain('Update plan')
        await conclude(w, 'ACCEPTABLE')
        expect(marked(w)).toContain('Update plan')
        expect(alert(w).text()).toContain('update plan')
        await conclude(w, 'NOT_ACCEPTABLE')
        expect(marked(w)).not.toContain('Update plan')
        await conclude(w, null)
        expect(marked(w)).not.toContain('Update plan')
        w.unmount()
    })

    it('Acceptable with only a planned update: the warning, and the label in the missing text; Save is sent', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        await conclude(w, 'ACCEPTABLE')
        await addControl(w, 'PLANNED_UPDATE', 'Upgrade in the next release')
        expect(warned(w).exists()).toBe(true)
        expect(warned(w).text()).toBe(A.CONTROLS_NOT_IN_PLACE_NOTE)
        expect(prompted(w).exists()).toBe(false)
        expect(alert(w).text()).toContain(NOT_IN_PLACE)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(warning.mock.calls[0][0].content).toContain(NOT_IN_PLACE)
        // a control in place beside it clears the warning
        await addControl(w, 'DESIGN', 'Port closed by default')
        expect(warned(w).exists()).toBe(false)
        w.unmount()
    })

    it('Acceptable with only labeling: the prompt and no warning; Save is sent', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        await conclude(w, 'ACCEPTABLE')
        await addControl(w, 'LABELING', 'Warning in the instructions for use')
        expect(prompted(w).exists()).toBe(true)
        expect(prompted(w).text()).toBe(A.LABELING_ONLY_NOTE)
        expect(warned(w).exists()).toBe(false)
        expect(alert(w).text()).not.toContain(NOT_IN_PLACE)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        w.unmount()
    })

    it('Not acceptable with only a planned update: neither note; Save is sent', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        await conclude(w, 'NOT_ACCEPTABLE')
        await addControl(w, 'PLANNED_UPDATE', 'Upgrade in the next release')
        expect(warned(w).exists()).toBe(false)
        expect(prompted(w).exists()).toBe(false)
        expect(alert(w).text()).not.toContain(NOT_IN_PLACE)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        w.unmount()
    })

    it('an OSS user: neither note', async () => {
        user.installationType = 'OSS'
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(warned(w).exists()).toBe(false)
        expect(prompted(w).exists()).toBe(false)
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

describe.each(['create', 'update'] as Kind[])('%s dialog: wording follows the FDA premarket switch (FDAW-231 T-8)', (kind) => {
    const NEUTRAL = 'Still missing for a complete assessment: '
    const EXPLOITABLE_GAPS = 'discovery method, risk level, controls, response, residual risk conclusion, residual risk rationale'

    it('the Update plan item is not marked by today\'s table', async () => {
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(marked(w)).not.toContain('Update plan')
        expect(shown(w)).toContain('Update plan')
        w.unmount()
    })

    it('not offered: the neutral legend, alert and save warning; the marks are the same', async () => {
        switchAnswer = async () => NOT_OFFERED
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(marked(w).sort()).toEqual([...EIGHT].sort())
        expect(legend(w).text().startsWith('Fields marked * complete the assessment.')).toBe(true)
        expect(legend(w).text()).toBe(A.ASSESSMENT_REQUIRED_LEGEND_NEUTRAL + ASSESSMENT_RESPONSE_NOTE)
        expect(alert(w).text()).toBe(NEUTRAL + EXPLOITABLE_GAPS)
        await save(w, kind)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(warning).toHaveBeenCalledWith({ title: 'Analysis saved', content: NEUTRAL + EXPLOITABLE_GAPS, duration: 8000 })
        w.unmount()
    })

    it('not offered, In triage: the neutral note', async () => {
        switchAnswer = async () => NOT_OFFERED
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        await state(w, 'IN_TRIAGE')
        expect(legend(w).text()).toBe(A.ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL)
        await save(w, kind)
        expect(warning).toHaveBeenCalledWith({ title: 'Analysis saved', content: A.ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL, duration: 8000 })
        w.unmount()
    })

    it('the switch query failing: neutral', async () => {
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        switchAnswer = async () => { throw new Error('network') }
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(legend(w).text().startsWith(A.ASSESSMENT_REQUIRED_LEGEND_NEUTRAL)).toBe(true)
        expect(alert(w).text().startsWith(NEUTRAL)).toBe(true)
        w.unmount()
        warn.mockRestore()
    })

    it('read once per open, for the dialog\'s organization', async () => {
        const w = await open(kind)
        expect(switchCalls()).toEqual([[{ query: FDA_PREMARKET_SWITCH_QUERY, variables: { org: 'o1' }, fetchPolicy: 'no-cache' }]])
        await w.setProps({ show: false })
        await flushPromises()
        await w.setProps({ show: true })
        await flushPromises()
        expect(switchCalls().length).toBe(2)
        w.unmount()
    })

    it('an OSS user: no switch query', async () => {
        user.installationType = 'OSS'
        const w = await open(kind)
        await state(w, 'EXPLOITABLE')
        expect(switchCalls()).toEqual([])
        w.unmount()
    })
})
