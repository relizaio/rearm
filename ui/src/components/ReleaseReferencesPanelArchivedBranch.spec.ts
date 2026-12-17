// @vitest-environment happy-dom
//
// TPF-378 (TPF-352 child 3, live check L7): a link whose branch or feature set is archived still shows,
// and its row says so, next to the kind tag. The GraphQL client is mocked; the form is a stub that records its props.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount, RouterLinkStub, type VueWrapper } from '@vue/test-utils'
import { A_RANGE, FS, ORG, P, P2, Q, Q1, TM_DETAILS, outgoing, incoming, uuidOf } from '@/utils/__fixtures__/releaseReferences/fixtures'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))

const { default: Panel } = await import('./ReleaseReferencesPanel.vue')
const { default: graphqlQueries } = await import('@/utils/graphqlQueries')

const clone = <T>(x: T): T => JSON.parse(JSON.stringify(x))
const answer = (x: any) => ({ data: clone(x) })

const FS_X = { uuid: uuidOf(703), name: 'X', type: 'FEATURE', status: 'ACTIVE' }
const R10 = { uuid: uuidOf(150), version: '1.0.0', lifecycle: 'GENERAL_AVAILABILITY', createdDate: '2026-11-10T10:00:00Z' }
const R11 = { uuid: uuidOf(151), version: '1.1.0', lifecycle: 'ASSEMBLED', createdDate: '2026-11-20T10:00:00Z' }
const scope = { state: 'RESOLVED', tested: 1, total: 1, noOrder: 0, releases: [P2] }

const branchLink = (n: number, over: Record<string, any> = {}, component: any = FS, branch: any = FS_X) => outgoing({
    n, type: 'DESCRIBES', source: R10, sourceComponent: component, sourceBranch: branch, targetComponent: P, targetRelease: P2,
    minLifecycle: 'GENERAL_AVAILABILITY', supersession: 'CURRENT', ...over
}, scope)
const releaseLink = (n: number, over: Record<string, any> = {}) => outgoing({
    n, type: 'DESCRIBES', source: R10, sourceComponent: FS, targetComponent: P, targetRelease: P2, ...over
}, scope)

const forms: Array<{ props: any }> = []
const FormStub = defineComponent({
    name: 'ReleaseReferenceForm',
    props: ['orgUuid', 'sourceRelease', 'sourceBranch', 'sourceComponent', 'outgoing', 'preset'],
    emits: ['saved', 'stale'],
    setup (props) {
        forms.push({ props })
        return () => h('div', { 'data-testid': 'form-stub' })
    }
})
const ModalStub = defineComponent({
    props: { show: Boolean },
    setup (props, { slots }) { return () => props.show ? h('div', { 'data-testid': 'modal-stub' }, slots.default?.()) : null }
})
const ConfirmStub = defineComponent({
    emits: ['positive-click'],
    setup (_p, { slots }) { return () => h('div', { class: 'pc' }, [slots.trigger?.(), slots.default?.()]) }
})
const stubs = {
    RouterLink: RouterLinkStub,
    NModal: ModalStub, Modal: ModalStub,
    NPopconfirm: ConfirmStub, Popconfirm: ConfirmStub,
    ReleaseReferenceForm: FormStub
}

const FS_DETAILS = { uuid: FS.uuid, name: FS.name, type: 'PRODUCT', identifiers: TM_DETAILS.identifiers }
const mounted: VueWrapper[] = []
function mountPanel (props: Record<string, any> = {}) {
    const w = mount(Panel, {
        props: { releaseUuid: R10.uuid, orgUuid: ORG, component: FS_DETAILS, writable: true, ...props },
        global: { stubs }
    })
    mounted.push(w)
    return w
}
const rows = (w: VueWrapper, section: string) => w.findAll(`[data-testid="${section}-row"]`)

beforeEach(() => {
    query.mockReset()
    mutate.mockReset()
    forms.length = 0
})
afterEach(() => {
    while (mounted.length) mounted.pop()?.unmount()
})

const ARCHIVED_FS_X = { ...FS_X, status: 'ARCHIVED' }

describe('a link from an archived feature set (L7)', () => {
    it('tags the kind of a Describes row on a release page, and only an archived branch', async () => {
        const live = branchLink(1)
        const archived = branchLink(2, {}, FS, ARCHIVED_FS_X)
        const releaseKind = releaseLink(3)
        query.mockResolvedValue(answer({ outgoing: [live, archived, releaseKind], describedBy: [], derivedBy: [] }))
        const w = mountPanel()
        await flushPromises()
        const r = rows(w, 'describes')
        expect(r[0].find('[data-testid="reference-archived-branch"]').exists()).toBe(false)
        expect(r[1].find('[data-testid="reference-archived-branch"]').text()).toBe('archived')
        expect(r[2].find('[data-testid="reference-archived-branch"]').exists()).toBe(false)
    })

    it('tags the row under Described by', async () => {
        const live = incoming({ n: 10, type: 'DESCRIBES', source: R10, sourceComponent: FS, sourceBranch: FS_X, targetComponent: P, targetRelease: P2, minLifecycle: 'ASSEMBLED' })
        const archived = incoming({ n: 11, type: 'DESCRIBES', source: R10, sourceComponent: FS, sourceBranch: ARCHIVED_FS_X, targetComponent: P, targetRelease: P2, minLifecycle: 'ASSEMBLED' })
        query.mockResolvedValue(answer({ outgoing: [], describedBy: [live, archived], derivedBy: [] }))
        const w = mountPanel({ releaseUuid: P2.uuid, component: { uuid: P.uuid, type: 'PRODUCT', identifiers: [] } })
        await flushPromises()
        const r = rows(w, 'described-by')
        expect(r[0].find('[data-testid="reference-archived-branch"]').exists()).toBe(false)
        expect(r[1].find('[data-testid="reference-archived-branch"]').text()).toBe('archived')
        expect(r[1].find('[data-testid="reference-via"]').text()).toBe('via feature set X')
    })
})
