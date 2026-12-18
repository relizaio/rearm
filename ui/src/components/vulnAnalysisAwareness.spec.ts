// @vitest-environment happy-dom
//
// FDAW-226 T-12 (3.7): the awareness date in the Update finding analysis dialog, mounted. The line, the source tag, the
// later note and the reason show for a Pro record with awareness, never without it or on CE; the change button shows
// for a writer only; the dialog prefills the date, reads the advisory's published date once for a vulnerability (not
// for a violation) and offers it; Save needs a non-blank reason and sends updateVulnAnalysisAwareness with the uuid,
// the date and the trimmed reason; a refusal keeps the dialog open; server text renders literally; the not-acceptable
// line shows beside a Not acceptable conclusion. Mocks as in vulnAnalysisWithdrawConclusion.spec.ts.
import { readFileSync } from 'fs'
import { join } from 'path'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mutate = vi.fn()
const advisory = vi.fn()
const notified = { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
const WRITER = { permissions: { permissions: [{ scope: 'ORGANIZATION', org: 'o1', object: 'o1', type: 'READ_ONLY',
    functions: ['FINDING_ANALYSIS_READ', 'FINDING_ANALYSIS_WRITE'] }] } }
const READER = { permissions: { permissions: [{ scope: 'ORGANIZATION', org: 'o1', object: 'o1', type: 'READ_ONLY',
    functions: ['FINDING_ANALYSIS_READ'] }] } }
const getters: any = {
    myuser: { installationType: 'SAAS', ...WRITER }, myorg: {}, orgById: () => ({ settings: {} }), componentById: () => null,
    branchById: () => null, releaseById: () => null
}
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(async (o: any) => {
    const name = o?.query?.definitions?.[0]?.name?.value
    if (name === 'FdaPremarketSwitch') {
        return { data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: 'p' } } }
    }
    if (name === 'vulnerabilityRecordPublished') return advisory(o)
    return undefined
}),
mutate: (m: any) => mutate(m) } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => notified }))
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))

const { default: Update } = await import('./UpdateVulnAnalysisModal.vue')
const { NDatePicker, NSelect } = await import('naive-ui')

const global = { stubs: { Modal: { props: ['show', 'title'],
    template: '<div v-if="show"><div>{{ title }}</div><slot/><slot name="action"/></div>' } } }
const AWARENESS = { at: '2026-11-20T00:00:00.000000Z', source: 'MANUAL', reason: 'Supplier email', derived: false,
    firstSeenAt: '2026-10-01T08:00:00.000000Z', firstSeenSource: 'FIRST_ATTRIBUTED', laterThanFirstSeen: true }
const RECORD = { uuid: 'a1', org: 'o1', findingId: 'CVE-2099-0001', findingType: 'VULNERABILITY', location: 'pkg:npm/a@1',
    scope: 'RELEASE', analysisState: 'EXPLOITABLE', findingAliases: [], responses: ['UPDATE'],
    analysisHistory: [{ state: 'EXPLOITABLE', details: 'Reachable.', responses: ['UPDATE'] }], awareness: AWARENESS }
const CHANGED = { ...RECORD, awareness: { ...AWARENESS, at: '2026-09-01T00:00:00.000000Z' } }

const find = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
async function openUpdate (record: any) {
    const w = mount(Update, { props: { show: false, analysisRecord: record }, global })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}
async function openDialog (w: any) {
    await find(w, 'awareness-edit').trigger('click')
    await flushPromises()
}
async function typeReason (w: any, reason: string) {
    await w.find('[data-testid="awareness-edit-reason"] input').setValue(reason)
    await flushPromises()
}
const saveButton = (w: any) => w.findAll('button').filter((b: any) => b.text() === 'Save awareness date').pop()
const picker = (w: any) => w.findAllComponents(NDatePicker).find((p: any) => p.attributes('data-testid') === 'awareness-edit-date')
    ?? w.findComponent(NDatePicker)

beforeEach(() => {
    mutate.mockReset()
    mutate.mockResolvedValue({ data: { updateVulnAnalysisAwareness: CHANGED } })
    advisory.mockReset()
    advisory.mockResolvedValue({ data: { vulnerabilityRecordDetails: { published: '2026-09-01T12:00:00Z' } } })
    notified.success.mockReset()
    notified.error.mockReset()
    getters.myuser = { installationType: 'SAAS', ...WRITER }
})

describe('the awareness line (FDAW-226 T-12)', () => {
    it('shows the date, the source tag, the later note and the reason for a Pro record with awareness', async () => {
        const w = await openUpdate(RECORD)
        expect(find(w, 'awareness-line').text()).toBe('Aware since 2026-11-20')
        expect(find(w, 'awareness-source').text()).toBe('Edited')
        expect(find(w, 'awareness-later').text()).toBe('Later than ReARM first saw this finding (2026-10-01)')
        expect(find(w, 'awareness-reason').text()).toContain('Supplier email')
        expect(find(w, 'awareness-edit').text()).toBe('Change awareness date')
        w.unmount()
    })

    it('shows nothing without awareness', async () => {
        const w = await openUpdate({ ...RECORD, awareness: null })
        expect(find(w, 'awareness-line').exists()).toBe(false)
        expect(find(w, 'awareness-edit').exists()).toBe(false)
        w.unmount()
    })

    it('shows nothing on CE', async () => {
        getters.myuser = { installationType: 'OSS', ...WRITER }
        const w = await openUpdate(RECORD)
        expect(find(w, 'awareness-line').exists()).toBe(false)
        w.unmount()
    })

    it('shows no change button without write permission', async () => {
        getters.myuser = { installationType: 'SAAS', ...READER }
        const w = await openUpdate(RECORD)
        expect(find(w, 'awareness-line').exists()).toBe(true)
        expect(find(w, 'awareness-edit').exists()).toBe(false)
        w.unmount()
    })

    it('renders a reason from the server as literal text, and the component holds no v-html', async () => {
        const reason = '<img src=x onerror=alert(1)>'
        const w = await openUpdate({ ...RECORD, awareness: { ...AWARENESS, reason } })
        expect(find(w, 'awareness-reason').text()).toContain(reason)
        expect(w.find('[data-testid="awareness-reason"] img').exists()).toBe(false)
        const source = readFileSync(join(process.cwd(), 'src/components/UpdateVulnAnalysisModal.vue'), 'utf8')
        expect(source).not.toContain('v-html')
        w.unmount()
    })

    it('shows the not-acceptable line beside a Not acceptable conclusion', async () => {
        const w = await openUpdate({ ...RECORD, residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: 'Open.' })
        expect(find(w, 'awareness-not-acceptable').text())
            .toBe('Aware since 2026-11-20. Correct it if you learned of this earlier.')
        w.unmount()
        const a = await openUpdate({ ...RECORD, residualRiskAcceptability: 'ACCEPTABLE', residualRiskRationale: 'Closed.' })
        expect(find(a, 'awareness-not-acceptable').exists()).toBe(false)
        a.unmount()
    })
})

describe('the change dialog (FDAW-226 T-12)', () => {
    it('prefills the date, reads the advisory once and Use this date sets the picker', async () => {
        const w = await openUpdate(RECORD)
        await openDialog(w)
        expect(find(w, 'awareness-edit-dialog').exists()).toBe(true)
        expect(picker(w).props('formattedValue')).toBe('2026-11-20')
        expect(advisory).toHaveBeenCalledTimes(1)
        expect(advisory.mock.calls[0][0].variables).toEqual({ orgUuid: 'o1', vulnId: 'CVE-2099-0001' })
        expect(find(w, 'awareness-advisory-text').text()).toBe('Advisory published 2026-09-01, 80 days earlier')
        expect(find(w, 'awareness-advisory-disclosed').text())
            .toBe('Publicly disclosed 2026-09-01; an auditor may ask why awareness is later.')
        await find(w, 'awareness-use-advisory').trigger('click')
        await flushPromises()
        expect(picker(w).props('formattedValue')).toBe('2026-09-01')
        w.unmount()
    })

    it('does not read an advisory for a violation', async () => {
        const w = await openUpdate({ ...RECORD, findingType: 'VIOLATION' })
        await openDialog(w)
        expect(advisory).not.toHaveBeenCalled()
        expect(find(w, 'awareness-advisory').exists()).toBe(false)
        w.unmount()
    })

    it('keeps Save disabled with a blank reason, then sends the uuid, the date and the trimmed reason', async () => {
        const w = await openUpdate(RECORD)
        await openDialog(w)
        expect(saveButton(w).attributes('disabled')).toBeDefined()
        await typeReason(w, '   ')
        expect(saveButton(w).attributes('disabled')).toBeDefined()
        await find(w, 'awareness-use-advisory').trigger('click')
        await typeReason(w, '  Board minutes  ')
        expect(saveButton(w).attributes('disabled')).toBeUndefined()
        await saveButton(w).trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        const m = mutate.mock.calls[0][0]
        expect(m.variables).toEqual({ analysisUuid: 'a1', date: '2026-09-01', reason: 'Board minutes' })
        expect(m.mutation.definitions[0].name.value).toBe('updateVulnAnalysisAwareness')
        expect(w.emitted('updated')?.[0]).toEqual([CHANGED])
        expect(w.emitted('update:show')?.pop()).toEqual([false])
        w.unmount()
    })

    it('keeps the dialog open and shows the server text on a refusal', async () => {
        mutate.mockRejectedValue(new Error('The awareness date cannot be in the future.'))
        const w = await openUpdate(RECORD)
        await openDialog(w)
        await typeReason(w, 'Minutes')
        await saveButton(w).trigger('click')
        await flushPromises()
        expect(notified.error).toHaveBeenCalledTimes(1)
        expect(notified.error.mock.calls[0][0].meta).toBe('The awareness date cannot be in the future.')
        expect(find(w, 'awareness-edit-dialog').exists()).toBe(true)
        expect(w.emitted('updated')).toBeUndefined()
        w.unmount()
    })

    it('uses awarenessDateDisabled for the picker', async () => {
        const w = await openUpdate(RECORD)
        await openDialog(w)
        const disabled = picker(w).props('isDateDisabled') as (ts: number) => boolean
        expect(disabled(Date.now() + 3 * 24 * 60 * 60 * 1000)).toBe(true)
        expect(disabled(new Date(2026, 0, 1).getTime())).toBe(false)
        expect(w.findAllComponents(NSelect).length).toBeGreaterThan(0)
        w.unmount()
    })
})
