// @vitest-environment happy-dom
//
// TPF-297: the findings dialog a posture circle of the instance tables opens. The dialog itself is
// stubbed by a component that records its props; the findings service and the notifications are mocked.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'

const { fetchReleaseVulnerabilityData, notifyError } = vi.hoisted(() => ({
    fetchReleaseVulnerabilityData: vi.fn(),
    notifyError: vi.fn()
}))
vi.mock('@/utils/releaseVulnerabilityService', () => ({ ReleaseVulnerabilityService: { fetchReleaseVulnerabilityData } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ error: notifyError }) }))
vi.mock('./VulnerabilityModal.vue', () => ({
    default: defineComponent({
        name: 'VulnerabilityModal',
        props: ['show', 'componentName', 'version', 'data', 'loading', 'artifacts', 'orgUuid', 'dtrackProjectUuids', 'releaseUuid',
            'branchUuid', 'branchName', 'componentUuid', 'componentType', 'artifactViewOnly', 'initialSeverityFilter', 'initialTypeFilter'],
        emits: ['update:show', 'refresh-data'],
        render: () => h('div')
    })
}))
const { default: ReleaseFindingsModal } = await import('./ReleaseFindingsModal.vue')

const A = { uuid: 'rel-a', version: '1.0.0', branch: 'branch-a', componentDetails: { uuid: 'comp-a', name: 'api', type: 'COMPONENT' } }
const B = { uuid: 'rel-b', version: '2.0.0', branch: 'branch-b', componentDetails: { uuid: 'comp-b', name: 'web', type: 'COMPONENT' } }
const answerFor = (release: any) => ({
    artifacts: [{ uuid: `${release.uuid}-art` }],
    orgUuid: 'org-of-release',
    dtrackProjectUuids: [`${release.uuid}-dt`],
    vulnerabilityData: [{ id: `${release.uuid}-finding` }]
})

function deferred<T> () {
    let resolve!: (v: T) => void
    let reject!: (e: unknown) => void
    const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
    return { promise, resolve, reject }
}

function mountModal () {
    const wrapper = mount(ReleaseFindingsModal, { props: { orgUuid: 'o1' } })
    const stub = () => wrapper.findComponent({ name: 'VulnerabilityModal' })
    const open = (...args: any[]) => (wrapper.vm as any).open(...args)
    return { wrapper, stub, open }
}

beforeEach(() => {
    fetchReleaseVulnerabilityData.mockReset()
    notifyError.mockReset()
    vi.spyOn(console, 'error').mockImplementation(() => {})
})
afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
})

describe('ReleaseFindingsModal (TPF-297)', () => {
    it('T-1913 open loads the findings of the release and passes the props the branch table passes', async () => {
        const pending = deferred<any>()
        fetchReleaseVulnerabilityData.mockReturnValueOnce(pending.promise)
        const { stub, open } = mountModal()
        open(A, 'HIGH', ['Vulnerability', 'Weakness'])
        await flushPromises()
        expect(fetchReleaseVulnerabilityData).toHaveBeenCalledTimes(1)
        expect(fetchReleaseVulnerabilityData).toHaveBeenCalledWith('rel-a', 'o1')
        expect(stub().html()).toBe('<div></div>')
        let props = stub().props()
        expect(props.show).toBe(true)
        expect(props.loading).toBe(true)
        expect(props.releaseUuid).toBe('rel-a')
        expect(props.version).toBe('1.0.0')
        expect(props.componentName).toBe('api')
        expect(props.componentUuid).toBe('comp-a')
        expect(props.componentType).toBe('COMPONENT')
        expect(props.branchUuid).toBe('branch-a')
        expect(props.initialSeverityFilter).toBe('HIGH')
        expect(props.initialTypeFilter).toEqual(['Vulnerability', 'Weakness'])
        expect(props.artifactViewOnly).toBe(false)

        pending.resolve(answerFor(A))
        await flushPromises()
        props = stub().props()
        expect(props.data).toEqual([{ id: 'rel-a-finding' }])
        expect(props.artifacts).toEqual([{ uuid: 'rel-a-art' }])
        expect(props.dtrackProjectUuids).toEqual(['rel-a-dt'])
        expect(props.orgUuid).toBe('org-of-release')
        expect(props.loading).toBe(false)
        expect(notifyError).not.toHaveBeenCalled()
    })

    it('T-1914 a slow answer for one release does not fill the dialog of the next', async () => {
        const slowA = deferred<any>()
        const fastB = deferred<any>()
        fetchReleaseVulnerabilityData.mockReturnValueOnce(slowA.promise).mockReturnValueOnce(fastB.promise)
        const { stub, open } = mountModal()
        open(A)
        open(B)
        fastB.resolve(answerFor(B))
        await flushPromises()
        slowA.resolve(answerFor(A))
        await flushPromises()
        const props = stub().props()
        expect(props.releaseUuid).toBe('rel-b')
        expect(props.data).toEqual([{ id: 'rel-b-finding' }])
        expect(props.artifacts).toEqual([{ uuid: 'rel-b-art' }])
        expect(props.loading).toBe(false)
    })

    it('T-1915 a refusal closes the dialog, clears it and names the missing permission', async () => {
        const refusal = Object.assign(new Error('Not authorized'), { errors: [{ message: 'Not authorized' }] })
        fetchReleaseVulnerabilityData.mockRejectedValueOnce(refusal)
        const { stub, open } = mountModal()
        open(A, 'HIGH', ['Vulnerability', 'Weakness'])
        await flushPromises()
        const props = stub().props()
        expect(props.show).toBe(false)
        expect(props.data).toEqual([])
        expect(props.loading).toBe(false)
        expect(notifyError).toHaveBeenCalledTimes(1)
        expect(notifyError.mock.calls[0][0].content).toBe('You do not have permission to view the findings of this release.')
    })

    it('T-1916 any other failure closes the dialog with the generic sentence', async () => {
        fetchReleaseVulnerabilityData.mockRejectedValueOnce(new Error('boom'))
        const { stub, open } = mountModal()
        open(A)
        await flushPromises()
        expect(stub().props().show).toBe(false)
        expect(stub().props().data).toEqual([])
        expect(notifyError).toHaveBeenCalledTimes(1)
        expect(notifyError.mock.calls[0][0].content).toBe('Failed to load vulnerability details for release')
    })

    it('T-1917 refresh-data loads the same release again after 3000 ms', async () => {
        vi.useFakeTimers()
        fetchReleaseVulnerabilityData.mockResolvedValue(answerFor(A))
        const { stub, open } = mountModal()
        open(A, 'HIGH', 'Vulnerability')
        await flushPromises()
        expect(fetchReleaseVulnerabilityData).toHaveBeenCalledTimes(1)
        stub().vm.$emit('refresh-data')
        await vi.advanceTimersByTimeAsync(2999)
        expect(fetchReleaseVulnerabilityData).toHaveBeenCalledTimes(1)
        await vi.advanceTimersByTimeAsync(1)
        expect(fetchReleaseVulnerabilityData).toHaveBeenCalledTimes(2)
        expect(fetchReleaseVulnerabilityData.mock.calls[1]).toEqual(['rel-a', 'o1'])
    })
})
