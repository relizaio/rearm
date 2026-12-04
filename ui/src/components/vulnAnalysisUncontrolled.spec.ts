// @vitest-environment happy-dom
//
// FDAW-227 T-14 (3.4): the 30/60-day flag of an uncontrolled risk, mounted. The Update dialog shows the badge for a
// stored EXPLOITABLE Not acceptable record (the no-date badge, error tone, without an awareness value), never for
// Acceptable and never on CE; the Finding Analysis page's "Uncontrolled risk only" switch lists only such records,
// counts them (with or without an awareness value), appends four columns, opens with ?uncontrolled=1, and says the
// records could not be read when the record query fails. Mocks as in vulnAnalysisAwareness.spec.ts.
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const records = vi.fn()
const notified = { success: vi.fn(), warning: vi.fn(), error: vi.fn(), create: vi.fn() }
const WRITER = { permissions: { permissions: [{ scope: 'ORGANIZATION', org: 'o1', object: 'o1', type: 'READ_ONLY',
    functions: ['FINDING_ANALYSIS_READ', 'FINDING_ANALYSIS_WRITE'] }] } }
const getters: any = {
    myuser: { installationType: 'SAAS', ...WRITER }, myorg: { uuid: 'o1' }, myperspective: 'default',
    orgById: () => ({ settings: {} }), componentById: () => null, branchById: () => null, releaseById: () => null,
    perspectivesOfOrg: () => [], componentsOfOrg: () => [], productsOfOrg: () => [], branchesOfComponent: () => [],
    releasesOfBranch: () => []
}
const route = reactive({ name: 'VulnerabilityAnalysis', query: {} as Record<string, string> })
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(async (o: any) => {
    const name = o?.query?.definitions?.[0]?.name?.value
    if (name === 'FdaPremarketSwitch') {
        return { data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: 'p' } } }
    }
    if (name === 'getVulnAnalysis') return records()
    if (name === 'findingsPerDay') return { data: { findingsPerDay: { vulnerabilityDetails: [] } } }
    return { data: {} }
}),
mutate: vi.fn() } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => notified }))
vi.mock('vuex', () => ({ useStore: () => ({ getters, dispatch: vi.fn(async () => undefined) }) }))
vi.mock('vue-router', () => ({ useRoute: () => route, useRouter: () => ({ push: vi.fn(), replace: vi.fn() }) }))

const { default: Update } = await import('./UpdateVulnAnalysisModal.vue')
const { default: Page } = await import('./VulnerabilityAnalysis.vue')
const { NSwitch, NTag } = await import('naive-ui')
const { UNCONTROLLED_READ_FAILED } = await import('@/utils/assessmentFields')

const modalStub = { props: ['show', 'title'], template: '<div v-if="show"><div>{{ title }}</div><slot/><slot name="action"/></div>' }
const global = { stubs: { Modal: modalStub } }
const pageGlobal = { stubs: { Modal: modalStub, CreateVulnAnalysisModal: true, UpdateVulnAnalysisModal: true,
    ReleasesByCve: true, KevDetailsModal: true, VulnerabilityDetailsModal: true } }

const AWARENESS = { at: '2026-11-20T00:00:00.000000Z', source: 'FIRST_ATTRIBUTED', reason: null, derived: false,
    firstSeenAt: '2026-11-20T00:00:00.000000Z', firstSeenSource: 'FIRST_ATTRIBUTED', laterThanFirstSeen: false }
const base = (uuid: string, findingId: string, over: Record<string, unknown> = {}) => ({ uuid, org: 'o1', findingId,
    findingType: 'VULNERABILITY', location: 'pkg:npm/a@1', locationType: 'PURL', scope: 'RELEASE', scopeUuid: 'r1',
    findingAliases: [], responses: ['UPDATE'], analysisState: 'EXPLOITABLE', residualRiskAcceptability: 'NOT_ACCEPTABLE',
    residualRiskRationale: 'Open until the patch.', riskFileReference: null, patchDisposition: 'OUT_OF_CYCLE',
    analysisHistory: [{ state: 'EXPLOITABLE', details: 'Reachable.', responses: ['UPDATE'], createdDate: '2026-11-20T00:00:00Z' }],
    awareness: AWARENESS, releaseDetails: { uuid: 'r1', version: '1.0.0' }, ...over })
const U1 = base('a1', 'CVE-2099-0001', { riskFileReference: 'RMF-7' })
const U2 = base('a2', 'CVE-2099-0002')
const U3 = base('a3', 'CVE-2099-0003', { awareness: null })
const ACCEPTABLE = base('a4', 'CVE-2099-0004', { residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'REGULAR_CYCLE' })
const TRIAGE = base('a5', 'CVE-2099-0005', { analysisState: 'IN_TRIAGE', residualRiskAcceptability: null })

const find = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const findAll = (w: any, id: string) => w.findAll(`[data-testid="${id}"]`)

beforeEach(() => {
    records.mockReset()
    records.mockResolvedValue({ data: { getVulnAnalysis: [U1, U2, U3, ACCEPTABLE, TRIAGE] } })
    notified.error.mockReset()
    getters.myuser = { installationType: 'SAAS', ...WRITER }
    route.query = {}
})

describe('the Update dialog (FDAW-227 T-14)', () => {
    async function openUpdate (record: any) {
        const w = mount(Update, { props: { show: false, analysisRecord: record }, global })
        await w.setProps({ show: true })
        await flushPromises()
        return w
    }

    it('shows the badge for a stored uncontrolled risk with an awareness date', async () => {
        const w = await openUpdate(U1)
        expect(find(w, 'uncontrolled-badge').text()).toMatch(/^Uncontrolled risk: day \d+ since awareness \(day 30: 2026-12-20, day 60: 2027-01-19\)$/)
        expect(find(w, 'uncontrolled-gate-note').exists()).toBe(false)
        w.unmount()
    })

    it('shows no badge for an Acceptable conclusion', async () => {
        const w = await openUpdate(ACCEPTABLE)
        expect(find(w, 'uncontrolled-badge').exists()).toBe(false)
        expect(find(w, 'uncontrolled-gate-note').exists()).toBe(false)
        w.unmount()
    })

    it('shows the no-date badge, in the error tone, without an awareness value', async () => {
        const w = await openUpdate(U3)
        const badge = w.findAllComponents(NTag).find((t: any) => t.attributes('data-testid') === 'uncontrolled-badge')
        expect(badge.text()).toBe('Uncontrolled risk: no awareness date')
        expect(badge.props('type')).toBe('error')
        w.unmount()
    })

    it('shows no badge on CE', async () => {
        getters.myuser = { installationType: 'OSS', ...WRITER }
        const w = await openUpdate(U1)
        expect(find(w, 'uncontrolled-badge').exists()).toBe(false)
        w.unmount()
    })
})

describe('the Finding Analysis page (FDAW-227 T-14)', () => {
    async function openPage () {
        const w = mount(Page, { global: pageGlobal, attachTo: document.body })
        await flushPromises()
        return w
    }
    const uncontrolledSwitch = (w: any) => w.findAllComponents(NSwitch)
        .find((s: any) => s.attributes('data-testid') === 'uncontrolled-only')
    const headers = (w: any) => w.findAll('th').map((t: any) => t.text())
    const cellsOf = (w: any) => w.findAll('tbody tr').map((r: any) => r.findAll('td').map((c: any) => c.text()))

    it('counts every uncontrolled risk, with or without an awareness date, and badges them', async () => {
        const w = await openPage()
        expect(find(w, 'uncontrolled-count').text()).toBe('3 records')
        expect(findAll(w, 'uncontrolled-badge').length).toBe(3)
        expect(headers(w)).not.toContain('Aware since')
        w.unmount()
    })

    it('the switch lists only uncontrolled risks, with the four columns', async () => {
        const w = await openPage()
        await uncontrolledSwitch(w).vm.$emit('update:value', true)
        await flushPromises()
        const h = headers(w)
        for (const c of ['Aware since', 'Day', 'Update plan', 'Decided in']) expect(h).toContain(c)
        expect(h.indexOf('Decided in')).toBeLessThan(h.indexOf('Actions'))
        const text = w.find('tbody').text()
        expect(text).toContain('CVE-2099-0001')
        expect(text).toContain('CVE-2099-0002')
        expect(text).toContain('CVE-2099-0003')
        expect(text).not.toContain('CVE-2099-0004')
        expect(text).not.toContain('CVE-2099-0005')
        expect(text).toContain('2026-11-20 (First seen on this device)')
        expect(text).toContain('RMF-7')
        expect(text).toContain('not referenced')
        expect(text).toContain('Out-of-cycle update, as soon as possible')
        const noDate = cellsOf(w).find((r: string[]) => r.some(c => c.includes('CVE-2099-0003')))!
        const at = h.indexOf('Aware since')
        expect(noDate[at]).toBe('no awareness date')
        expect(noDate[at + 1]).toBe('-')
        await uncontrolledSwitch(w).vm.$emit('update:value', false)
        await flushPromises()
        expect(headers(w)).not.toContain('Aware since')
        w.unmount()
    })

    it('?uncontrolled=1 opens the list', async () => {
        route.query = { uncontrolled: '1' }
        const w = await openPage()
        expect(uncontrolledSwitch(w).props('value')).toBe(true)
        expect(headers(w)).toContain('Aware since')
        expect(w.find('tbody').text()).not.toContain('CVE-2099-0004')
        w.unmount()
    })

    it('says the records could not be read when the query fails, until a later load succeeds', async () => {
        records.mockRejectedValueOnce(new Error('boom'))
        route.query = { uncontrolled: '1' }
        const w = await openPage()
        expect(find(w, 'uncontrolled-count').text()).toBe(UNCONTROLLED_READ_FAILED)
        expect(find(w, 'uncontrolled-read-failed').text()).toBe(UNCONTROLLED_READ_FAILED)
        expect(w.text()).not.toContain('0 records')
        // a later successful load: the Update dialog's updated event refetches
        w.findComponent({ name: 'UpdateVulnAnalysisModal' }).vm.$emit('updated')
        await flushPromises()
        expect(find(w, 'uncontrolled-count').text()).toBe('3 records')
        expect(find(w, 'uncontrolled-read-failed').exists()).toBe(false)
        w.unmount()
    })

    it('shows neither switch nor badge on CE', async () => {
        getters.myuser = { installationType: 'OSS', ...WRITER }
        const w = await openPage()
        expect(uncontrolledSwitch(w)).toBeUndefined()
        expect(find(w, 'uncontrolled-count').exists()).toBe(false)
        expect(findAll(w, 'uncontrolled-badge').length).toBe(0)
        w.unmount()
    })
})
