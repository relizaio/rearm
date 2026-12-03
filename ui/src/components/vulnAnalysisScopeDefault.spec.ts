// @vitest-environment happy-dom
//
// FDAW-222 T-10 (3.3): the Create finding analysis dialog starts at the component scope when a component is in view,
// else at the release, else at the branch, else organization-wide; at ORG it offers no residual risk conclusion field,
// says where a conclusion is recorded, and never sends a conclusion key. Mounted with a Pro user as in
// vulnAnalysisModalRequired.spec.ts; the GraphQL client and the notification are mocked and the modal renders in place.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (q: any) => query(q), mutate: (m: any) => mutate(m) } }))
const notified = { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => notified }))
vi.mock('vuex', () => ({ useStore: () => ({ getters: {
    myuser: { installationType: 'SAAS' }, myorg: {}, orgById: () => ({ settings: {} }), componentById: () => null,
    branchById: () => null, releaseById: () => null
} }) }))

// Module level: the cold SFC and naive-ui transform runs while the file is collected (FDAW-169 round 2, T-1).
const { default: Create } = await import('./CreateVulnAnalysisModal.vue')
const { default: FieldLabel } = await import('./FieldLabel.vue')
const { NFormItem, NSelect } = await import('naive-ui')
const A = await import('@/utils/assessmentFields')
const { FDA_PREMARKET_SWITCH_QUERY } = await import('@/utils/fdaPremarketSwitch')
const OFFERED = { data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: 'p' } } }

const global = { stubs: { Modal: { props: ['show'], template: '<div v-if="show"><slot/><slot name="action"/></div>' } } }
const ROW = { id: 'CVE-2099-0001', type: 'Vulnerability', purl: 'pkg:npm/a@1', location: 'pkg:npm/a@1', aliases: [], severity: 'HIGH' }
const COMPONENT = { componentUuid: 'c1', componentName: 'api', componentType: 'COMPONENT' }
const BRANCH = { branchUuid: 'b1', branchName: 'main' }
const RELEASE = { releaseUuid: 'r1', releaseVersion: '1.0.0' }
const RESIDUAL_ITEMS = ['Residual risk conclusion', 'Update plan', 'Residual risk rationale', 'Risk file reference (optional)']
const SIX = ['Discovery method', 'Risk level', 'Risk controls', 'Responses', 'Recommendation', 'Workaround']
const CONCLUSION_KEYS = ['residualRiskAcceptability', 'residualRiskRationale', 'riskFileReference', 'patchDisposition']

async function open (context: Record<string, unknown>) {
    const w = mount(Create, { props: { show: false, findingRow: ROW, orgUuid: 'o1', ...context }, global })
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
const scopeOf = (w: any) => selectBy(w, 'Select analysis scope')!.props('value')
const labelOf = (item: any) => item.findComponent(FieldLabel).exists() ? item.findComponent(FieldLabel).props('label') : item.props('label')
const shown = (w: any): string[] => w.findAllComponents(NFormItem).map(labelOf)
const marked = (w: any): string[] => w.findAllComponents(NFormItem).filter((i: any) => i.props('showRequireMark') === true).map(labelOf)
const note = (w: any) => w.find('[data-testid="conclusion-scope-note"]')
async function save (w: any) {
    await w.findAll('button').find((b: any) => b.text() === 'Create Analysis')!.trigger('click')
    await flushPromises()
}
const sent = () => mutate.mock.calls[mutate.mock.calls.length - 1][0].variables.analysis

beforeEach(() => {
    query.mockReset()
    query.mockImplementation((q: any) => q?.query === FDA_PREMARKET_SWITCH_QUERY ? Promise.resolve(OFFERED) : undefined)
    mutate.mockReset()
    mutate.mockResolvedValue({ data: { createVulnAnalysis: { uuid: 'a1' } } })
})

describe('the Create dialog default scope (FDAW-222 T-10)', () => {
    it('(a) component, branch and release context: COMPONENT, on the component', async () => {
        const w = await open({ ...COMPONENT, ...BRANCH, ...RELEASE })
        expect(scopeOf(w)).toBe('COMPONENT')
        await save(w)
        expect(sent().scope).toBe('COMPONENT')
        expect(sent().scopeUuid).toBe('c1')
        w.unmount()
    })

    it('(b) release and branch context only: RELEASE', async () => {
        const w = await open({ ...BRANCH, ...RELEASE })
        expect(scopeOf(w)).toBe('RELEASE')
        await save(w)
        expect(sent().scopeUuid).toBe('r1')
        w.unmount()
    })

    it('(c) the artifact view: ORG', async () => {
        const w = await open({ ...COMPONENT, ...RELEASE, artifactViewOnly: true })
        expect(scopeOf(w)).toBe('ORG')
        w.unmount()
    })

    it('(d) no context: ORG, Exploitable offers no conclusion item, shows the note, six marks, the missing list unchanged', async () => {
        const w = await open({})
        expect(scopeOf(w)).toBe('ORG')
        await choose(w, 'Select analysis state', 'EXPLOITABLE')
        for (const label of RESIDUAL_ITEMS) expect(shown(w)).not.toContain(label)
        expect(note(w).text()).toBe(A.CONCLUSION_SCOPE_NOTE)
        expect(marked(w).sort()).toEqual([...SIX].sort())
        expect(w.find('[data-testid="assessment-missing"]').text()).toMatch(/residual risk conclusion, residual risk rationale$/)
        w.unmount()
    })

    it('(e) a conclusion filled at COMPONENT and hidden by switching to ORG is not sent', async () => {
        const w = await open({ ...COMPONENT, ...RELEASE })
        await choose(w, 'Select analysis state', 'EXPLOITABLE')
        await choose(w, 'Select acceptable or not acceptable', 'ACCEPTABLE')
        await choose(w, 'Select analysis scope', 'ORG')
        await save(w)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(sent().scope).toBe('ORG')
        for (const key of CONCLUSION_KEYS) expect(sent()).not.toHaveProperty(key)
        w.unmount()
    })

    it('(f) switching back from ORG to COMPONENT brings the items back and drops the note', async () => {
        const w = await open({ ...COMPONENT })
        await choose(w, 'Select analysis state', 'EXPLOITABLE')
        await choose(w, 'Select analysis scope', 'ORG')
        expect(note(w).exists()).toBe(true)
        await choose(w, 'Select analysis scope', 'COMPONENT')
        for (const label of RESIDUAL_ITEMS) expect(shown(w)).toContain(label)
        expect(note(w).exists()).toBe(false)
        w.unmount()
    })
})
