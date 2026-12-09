// @vitest-environment happy-dom
//
// TPF-325: the findings list of an instance's or cluster's document, opened from a header circle.
// The list is stubbed by a component that records its props; the read and the notifications are mocked.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'

const { fetchInstanceFindings, notifyError, notifyWarning } = vi.hoisted(() => ({
    fetchInstanceFindings: vi.fn(),
    notifyError: vi.fn(),
    notifyWarning: vi.fn()
}))
vi.mock('@/utils/instanceFindingsService', () => ({ fetchInstanceFindings }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ error: notifyError, warning: notifyWarning }) }))
vi.mock('@/components/VulnerabilityModal.vue', () => ({
    default: defineComponent({
        name: 'VulnerabilityModal',
        props: ['show', 'componentName', 'version', 'data', 'loading', 'artifacts', 'orgUuid', 'dtrackProjectUuids', 'releaseUuid',
            'branchUuid', 'branchName', 'componentUuid', 'componentType', 'artifactViewOnly', 'artifactDisplayId', 'initialSeverityFilter',
            'initialTypeFilter', 'initialKevOnly', 'sourceContext', 'notice', 'analysisScopeNote', 'showRefreshAction', 'onRefreshAction',
            'refreshActionTitle'],
        emits: ['update:show', 'refresh-data'],
        render: () => h('div')
    })
}))
const { default: InstanceFindingsModal } = await import('./InstanceFindingsModal.vue')
const { InstanceMetricsKind, FINDINGS_ORG_SCOPE_NOTE, FINDINGS_TRIAGE_NOTICE, FINDINGS_STALE_NOTICE } = await import('@/constants/instanceMetrics')
const { FindingSubject } = await import('@/utils/findingSources')

const OPERATIONAL_TEXT = 'OPERATIONAL: Deployed outside requested products. Component: api. Version: 1.0.0. Release: r9. Namespaces: ns-a. No digest of a deployed deliverable is on record for this release.'
const actualRows = [
    { type: 'Vulnerability', id: 'CVE-1', purl: 'pkg:npm/a@1', severity: 'HIGH' },
    { type: 'Violation', id: 'OPERATIONAL', purl: 'pkg:generic/rearm-release@r9', severity: '-', details: OPERATIONAL_TEXT, sources: [{ instance: 'i1' }] }
]
const planRows = [{ type: 'Vulnerability', id: 'CVE-2', purl: 'pkg:npm/b@2', severity: 'LOW' }]
const answer = (state: string, revision: number, rows: any[], critical = 1) => ({ state, revision, totals: { critical }, rows })
const CONTEXT = { subject: FindingSubject.INSTANCE, instanceUuid: 'i1', children: [] }

function deferred<T> () {
    let resolve!: (v: T) => void
    let reject!: (e: unknown) => void
    const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
    return { promise, resolve, reject }
}

function mountModal () {
    const wrapper = mount(InstanceFindingsModal, {
        props: { instanceUuid: 'i1', orgUuid: 'o1', subjectTitle: 'instance prod.example.com', sourceContext: CONTEXT }
    })
    const list = () => wrapper.findComponent({ name: 'VulnerabilityModal' })
    const open = (...args: any[]) => (wrapper.vm as any).open(...args)
    return { wrapper, list, open }
}

beforeEach(() => {
    fetchInstanceFindings.mockReset()
    notifyError.mockReset()
    notifyWarning.mockReset()
    vi.spyOn(console, 'error').mockImplementation(() => {})
})
afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
})

describe('InstanceFindingsModal (TPF-325)', () => {
    it('T-3030 open passes the list the instance title, no release context, the filters, the rows as served and the organization note', async () => {
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 3, actualRows))
        const { list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL, 'HIGH', ['Vulnerability', 'Weakness'])
        await flushPromises()
        const props = list().props()
        expect(props.show).toBe(true)
        expect(props.componentName).toBe('Findings for instance prod.example.com (Actual)')
        expect(props.releaseUuid).toBeFalsy()
        expect(props.branchUuid).toBeFalsy()
        expect(props.componentUuid).toBeFalsy()
        expect(props.artifactDisplayId).toBeFalsy()
        expect(props.orgUuid).toBe('o1')
        expect(props.initialSeverityFilter).toBe('HIGH')
        expect(props.initialTypeFilter).toEqual(['Vulnerability', 'Weakness'])
        expect(props.initialKevOnly).toBe(false)
        expect(props.data).toEqual(actualRows)
        expect(props.data[1].details).toBe(OPERATIONAL_TEXT)
        expect(props.sourceContext).toEqual(CONTEXT)
        expect(props.analysisScopeNote).toBe(FINDINGS_ORG_SCOPE_NOTE)
        expect(props.showRefreshAction).toBe(true)
        expect(typeof props.onRefreshAction).toBe('function')
        expect(props.refreshActionTitle).toBe('Reload this list')
        expect(props.notice).toBe('')
        expect(props.loading).toBe(false)
    })

    it('T-3030 the known exploited circle opens the list with KEV only', async () => {
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 3, planRows))
        const { list, open } = mountModal()
        open(InstanceMetricsKind.PLAN, '', '', { kevOnly: true })
        await flushPromises()
        expect(list().props().initialKevOnly).toBe(true)
        expect(list().props().componentName).toBe('Findings for instance prod.example.com (Plan)')
    })

    it('T-3031 nothing is read at mount; one open reads the document once', async () => {
        vi.useFakeTimers()
        fetchInstanceFindings.mockResolvedValue(answer('CURRENT', 3, actualRows))
        const { open } = mountModal()
        await flushPromises()
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(0)
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(1)
        expect(fetchInstanceFindings).toHaveBeenCalledWith('i1', 'ACTUAL')
        await vi.advanceTimersByTimeAsync(60000)
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(1)
    })

    it('T-3032 a slow Actual answer does not fill the list of the Plan opened after it', async () => {
        const slowActual = deferred<any>()
        const fastPlan = deferred<any>()
        fetchInstanceFindings.mockReturnValueOnce(slowActual.promise).mockReturnValueOnce(fastPlan.promise)
        const { wrapper, list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL)
        open(InstanceMetricsKind.PLAN)
        fastPlan.resolve(answer('CURRENT', 5, planRows))
        await flushPromises()
        slowActual.resolve(answer('CURRENT', 3, actualRows))
        await flushPromises()
        expect(list().props().data).toEqual(planRows)
        expect(list().props().componentName).toBe('Findings for instance prod.example.com (Plan)')
        expect(list().props().loading).toBe(false)
        expect(wrapper.emitted('loaded')!.map((e: any) => e[0].kind)).toEqual(['PLAN'])
    })

    it('T-3033 another instance closes and empties the list, and an answer still on its way for the first fills nothing', async () => {
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 3, actualRows))
        const { wrapper, list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(list().props().data).toEqual(actualRows)
        const pending = deferred<any>()
        fetchInstanceFindings.mockReturnValueOnce(pending.promise)
        open(InstanceMetricsKind.PLAN)
        await wrapper.setProps({ instanceUuid: 'i2' })
        expect(list().props().show).toBe(false)
        expect(list().props().data).toEqual([])
        pending.resolve(answer('CURRENT', 5, planRows))
        await flushPromises()
        expect(list().props().show).toBe(false)
        expect(list().props().data).toEqual([])
        expect(wrapper.emitted('loaded')).toHaveLength(1)
    })

    it('T-3033 the same instance string again changes nothing', async () => {
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 3, actualRows))
        const { wrapper, list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        await wrapper.setProps({ instanceUuid: 'i1', subjectTitle: 'instance prod.example.com' })
        expect(list().props().show).toBe(true)
        expect(list().props().data).toEqual(actualRows)
    })

    it('T-3034 a refusal closes the list with the permission sentence, another failure with the generic one', async () => {
        const refusal = Object.assign(new Error('Not authorized'), { errors: [{ message: 'Not authorized' }] })
        fetchInstanceFindings.mockRejectedValueOnce(refusal)
        const { list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(list().props().show).toBe(false)
        expect(list().props().data).toEqual([])
        expect(notifyError.mock.calls.map((c) => c[0].content)).toEqual(['You do not have permission to view these findings.'])
        fetchInstanceFindings.mockRejectedValueOnce(new Error('boom'))
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(list().props().show).toBe(false)
        expect(list().props().data).toEqual([])
        expect(notifyError.mock.calls.map((c) => c[0].content)).toEqual(['You do not have permission to view these findings.', 'Failed to load the findings.'])
    })

    it('T-3035 a document not computed yet closes the list with the warning and is reported to the header', async () => {
        fetchInstanceFindings.mockResolvedValueOnce({ state: 'NOT_COMPUTED', revision: 0, totals: null, rows: [] })
        const { wrapper, list, open } = mountModal()
        open(InstanceMetricsKind.PLAN)
        await flushPromises()
        expect(list().props().show).toBe(false)
        expect(notifyWarning.mock.calls.map((c) => c[0].content)).toEqual(['These findings have not been computed yet.'])
        expect(notifyError).not.toHaveBeenCalled()
        expect(wrapper.emitted('loaded')).toEqual([[{ kind: 'PLAN', state: 'NOT_COMPUTED', revision: 0, totals: null }]])
    })

    it('T-3036 after a triage: one read at 3000 ms, and the triage notice until an answer of a higher revision', async () => {
        vi.useFakeTimers()
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 4, actualRows))
        const { list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(list().props().notice).toBe('')
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 4, actualRows))
        list().vm.$emit('refresh-data')
        await flushPromises()
        expect(list().props().notice).toBe(FINDINGS_TRIAGE_NOTICE)
        await vi.advanceTimersByTimeAsync(2999)
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(1)
        await vi.advanceTimersByTimeAsync(1)
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(2)
        expect(fetchInstanceFindings.mock.calls[1]).toEqual(['i1', 'ACTUAL'])
        await flushPromises()
        expect(list().props().notice).toBe(FINDINGS_TRIAGE_NOTICE)
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 5, actualRows, 0))
        list().props().onRefreshAction()
        await flushPromises()
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(3)
        expect(list().props().notice).toBe('')
    })

    it('T-3037 a stale document shows the stale notice; a current one none', async () => {
        fetchInstanceFindings.mockResolvedValueOnce(answer('STALE', 2, actualRows))
        const { list, open } = mountModal()
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(list().props().show).toBe(true)
        expect(list().props().data).toEqual(actualRows)
        expect(list().props().notice).toBe(FINDINGS_STALE_NOTICE)
        fetchInstanceFindings.mockResolvedValueOnce(answer('CURRENT', 3, actualRows))
        open(InstanceMetricsKind.ACTUAL)
        await flushPromises()
        expect(list().props().notice).toBe('')
    })

    it('T-3038 the reload icon reads the same kind again and keeps the filters', async () => {
        fetchInstanceFindings.mockResolvedValue(answer('CURRENT', 3, planRows))
        const { list, open } = mountModal()
        open(InstanceMetricsKind.PLAN, '', 'Violation')
        await flushPromises()
        list().props().onRefreshAction()
        await flushPromises()
        expect(fetchInstanceFindings).toHaveBeenCalledTimes(2)
        expect(fetchInstanceFindings.mock.calls[1]).toEqual(['i1', 'PLAN'])
        expect(list().props().initialSeverityFilter).toBe('')
        expect(list().props().initialTypeFilter).toBe('Violation')
        expect(list().props().show).toBe(true)
    })
})
