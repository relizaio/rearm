// @vitest-environment happy-dom
//
// TPF-378 (TPF-352 child 3, tests T-4554 to T-4556 and T-4583): the References panel with links that start
// at a branch or feature set: the kind tag and the mark on a release page, and the panel on the page of
// the branch itself. The GraphQL client is mocked; the form is a stub that records its props.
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

describe('the References tab of a release: branch links and the mark (T-4554)', () => {
    it('draws a release link, a superseded one, and branch links in the three cases', async () => {
        const plain = releaseLink(1, { source: R11 })
        const superseded = releaseLink(2, { supersession: 'SUPERSEDED', supersededBy: R11 })
        const branchCurrent = branchLink(3, { minLifecycle: 'ASSEMBLED' })
        const branchSuperseded = branchLink(4, { minLifecycle: 'ASSEMBLED', supersession: 'SUPERSEDED', supersededBy: R11, targetRange: 'vers:semver/>=1.0.0', targetRelease: undefined, rangeExtent: 'BOUNDED' })
        const branchNotInEffect = branchLink(5, { source: R10, supersession: 'NOT_IN_EFFECT' })
        query.mockResolvedValue(answer({ outgoing: [plain, superseded, branchCurrent, branchSuperseded, branchNotInEffect], describedBy: [], derivedBy: [] }))
        const w = mountPanel()
        await flushPromises()
        const r = rows(w, 'describes')
        expect(r).toHaveLength(5)

        expect(r[0].find('[data-testid="reference-supersession"]').exists()).toBe(false)
        expect(r[0].find('[data-testid="reference-kind-branch"]').exists()).toBe(false)

        const mark = r[1].find('[data-testid="reference-supersession"]')
        expect(mark.text()).toBe('superseded by release 1.1.0')
        expect(mark.attributes('title')).toBe('Release 1.1.0 is a newer release of the same feature set and has reached Assembled. This link stays with its own release.')
        expect(mark.findComponent(RouterLinkStub).props('to')).toEqual({ name: 'ReleaseView', params: { uuid: R11.uuid } })

        const tag = r[2].find('[data-testid="reference-kind-branch"]')
        expect(tag.text()).toBe('feature set')
        expect(tag.attributes('title')).toBe('Follows the newest release of feature set X that has reached Assembled')
        expect(r[2].find('[data-testid="reference-supersession"]').exists()).toBe(false)
        expect(r[2].findAllComponents(RouterLinkStub).map(l => l.props('to'))).toContainEqual(
            { name: 'ProductsOfOrg', params: { orguuid: ORG, compuuid: FS.uuid, branchuuid: FS_X.uuid } })

        const m4 = r[3].find('[data-testid="reference-supersession"]')
        expect(m4.text()).toBe('superseded by release 1.1.0')
        expect(m4.attributes('title')).toBe('Follows the newest release of feature set X that has reached Assembled: that is release 1.1.0 now.')

        const m5 = r[4].find('[data-testid="reference-supersession"]')
        expect(m5.text()).toBe('not in effect for this release: the feature set follows release 1.0.0')
        expect(m5.attributes('title')).toBe('Follows the newest release of feature set X that has reached General availability: that is release 1.0.0 now.')
    })

    it('keeps the open-range tag under its own test id, and Change range on release-kind range rows only', async () => {
        const releaseRange = { ...A_RANGE, rangeExtent: 'STANDING' }
        const branchRange = branchLink(6, { targetRange: 'vers:semver/>=1.0.0', targetRelease: undefined, rangeExtent: 'STANDING', minLifecycle: 'ASSEMBLED' })
        query.mockResolvedValue(answer({ outgoing: [releaseRange, branchRange], describedBy: [], derivedBy: [] }))
        const w = mountPanel()
        await flushPromises()
        const r = rows(w, 'describes')
        for (const row of r) expect(row.find('[data-testid="reference-standing"]').exists()).toBe(true)
        expect(r[0].find('[data-testid="reference-change-range"]').exists()).toBe(true)
        expect(r[1].find('[data-testid="reference-change-range"]').exists()).toBe(false)
        expect(r[1].find('[data-testid="reference-change"]').exists()).toBe(false)
        expect(r[0].find('[data-testid="reference-supersession"]').exists()).toBe(false)
        // Archive stays on every row and words the confirmation of its own kind.
        expect(r[1].find('[data-testid="reference-archive"]').exists()).toBe(true)
        expect(r[1].find('[data-testid="archive-confirm-text"]').text())
            .toContain('the newest release of feature set X that has reached Assembled')
    })
})

describe('the References tab of a release: Described by (T-4555)', () => {
    it('shows a resolved branch link with its release and "via", an unresolved one without a release, and two rows for two kinds', async () => {
        const resolved = branchLink(10, { source: R10, sourceComponent: FS, targetComponent: P, minLifecycle: 'ASSEMBLED' })
        const unresolved = incoming({ n: 11, type: 'DESCRIBES', source: null, sourceComponent: FS, sourceBranch: FS_X, targetComponent: P,
            targetRelease: P2, minLifecycle: 'READY_TO_SHIP', supersession: 'NOT_IN_EFFECT' })
        const release = incoming({ n: 12, type: 'DESCRIBES', source: R10, sourceComponent: FS, targetComponent: P, targetRelease: P2 })
        const supersededRelease = incoming({ n: 13, type: 'DESCRIBES', source: R10, sourceComponent: FS, targetComponent: P, targetRelease: P2,
            supersession: 'SUPERSEDED', supersededBy: R11 })
        query.mockResolvedValue(answer({ outgoing: [], describedBy: [{ ...resolved, scope: undefined }, unresolved, release, supersededRelease], derivedBy: [] }))
        const w = mountPanel({ releaseUuid: P2.uuid, component: { uuid: P.uuid, type: 'PRODUCT', identifiers: [] } })
        await flushPromises()
        const r = rows(w, 'described-by')
        expect(r).toHaveLength(4)
        expect(r[0].find('[data-testid="reference-release-link"]').text()).toBe('1.0.0')
        expect(r[0].find('[data-testid="reference-via"]').text()).toBe('via feature set X')
        expect(r[0].find('[data-testid="reference-kind-branch"]').exists()).toBe(true)
        expect(r[1].find('[data-testid="reference-release-link"]').exists()).toBe(false)
        expect(r[1].find('[data-testid="reference-nothing-yet"]').text()).toBe('no release has reached Ready to ship yet')
        expect(r[2].find('[data-testid="reference-kind-branch"]').exists()).toBe(false)
        expect(r[2].find('[data-testid="reference-release-link"]').exists()).toBe(true)
        expect(r[3].find('[data-testid="reference-supersession"]').text()).toBe('superseded by release 1.1.0')
        expect(r[0].find('[data-testid="reference-supersession"]').exists()).toBe(false)
    })
})

describe('the panel on the page of a branch (T-4556)', () => {
    const branchAnswer = {
        outgoing: [
            branchLink(20, { minLifecycle: 'ASSEMBLED', targetRange: 'vers:semver/>=1.0.0', targetRelease: undefined, rangeExtent: 'BOUNDED' }),
            branchLink(21, { source: null, targetComponent: Q, targetRelease: Q1, minLifecycle: 'READY_TO_SHIP', supersession: 'NOT_IN_EFFECT' })
        ]
    }
    const mountBranch = (props: Record<string, any> = {}) => mountPanel({ releaseUuid: undefined, branchUuid: FS_X.uuid, ...props })

    it('sends the branch document with the branch uuid and nothing else, and draws one section with the hint', async () => {
        query.mockResolvedValue(answer(branchAnswer))
        const w = mountBranch()
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0]).toEqual({
            query: graphqlQueries.ReleaseReferencesOfBranchGql,
            variables: { branchUuid: FS_X.uuid },
            fetchPolicy: 'no-cache'
        })
        for (const s of ['derived-from', 'derived-by', 'described-by']) expect(w.find(`[data-testid="${s}-section"]`).exists()).toBe(false)
        expect(w.find('[data-testid="describes-heading"]').text()).toBe('Describes')
        expect(w.find('[data-testid="reference-branch-hint"]').text())
            .toBe('Each link follows the newest release of this feature set that has reached the lifecycle shown on its row.')
        const r = rows(w, 'describes')
        expect(r).toHaveLength(2)
        expect(r[0].find('[data-testid="reference-threshold"]').text()).toBe('Assembled')
        expect(r[0].find('[data-testid="reference-resolved-release"]').text()).toBe('1.0.0')
        expect(r[1].find('[data-testid="reference-threshold"]').text()).toBe('Ready to ship')
        expect(r[1].find('[data-testid="reference-resolved-release"]').exists()).toBe(false)
        expect(r[1].find('[data-testid="reference-nothing-yet"]').text()).toBe('no release has reached Ready to ship yet')
        for (const row of r) {
            expect(row.find('[data-testid="reference-change"]').exists()).toBe(true)
            expect(row.find('[data-testid="reference-archive"]').exists()).toBe(true)
        }
    })

    it('draws Add link by the write hint and the document rule', async () => {
        query.mockResolvedValue(answer({ outgoing: [] }))
        const w = mountBranch()
        await flushPromises()
        expect(w.find('[data-testid="reference-add"]').exists()).toBe(true)
        expect(w.find('[data-testid="describes-empty"]').text()).toBe('No link follows this feature set yet.')
        await w.setProps({ writable: false })
        expect(w.find('[data-testid="reference-add"]').exists()).toBe(false)
        await w.setProps({ writable: true, component: { ...FS_DETAILS, identifiers: [] } })
        expect(w.find('[data-testid="reference-add"]').exists()).toBe(false)
    })

    it('opens the form for the branch, and Change with the row\'s target, pin and lifecycle', async () => {
        query.mockResolvedValue(answer(branchAnswer))
        const w = mountBranch()
        await flushPromises()
        await w.find('[data-testid="reference-add"]').trigger('click')
        expect(forms).toHaveLength(1)
        expect(forms[0].props.sourceBranch).toBe(FS_X.uuid)
        expect(forms[0].props.sourceRelease).toBe('')
        expect(forms[0].props.preset).toBeNull()
        ;(w.findComponent(ModalStub).vm as any).$emit('update:show', false)
        await flushPromises()

        await rows(w, 'describes')[0].find('[data-testid="reference-change"]').trigger('click')
        expect(forms[1].props.preset).toEqual({
            targetComponent: P, targetRange: 'vers:semver/>=1.0.0', targetRelease: null, minLifecycle: 'ASSEMBLED' })
        ;(w.findComponent(ModalStub).vm as any).$emit('update:show', false)
        await flushPromises()
        await rows(w, 'describes')[1].find('[data-testid="reference-change"]').trigger('click')
        expect(forms[2].props.preset).toEqual({
            targetComponent: Q, targetRange: '', targetRelease: Q1, minLifecycle: 'READY_TO_SHIP' })
    })

    it('puts everything back on a change of branchUuid and applies only the answer of the latest load', async () => {
        const pending: Array<(v: any) => void> = []
        query.mockImplementation(() => new Promise(resolve => { pending.push(resolve) }))
        const w = mountBranch()
        await flushPromises()
        pending[0](answer(branchAnswer))
        await flushPromises()
        expect(rows(w, 'describes')).toHaveLength(2)
        await w.find('[data-testid="reference-add"]').trigger('click')
        expect(forms).toHaveLength(1)

        await w.setProps({ branchUuid: uuidOf(704) })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(query.mock.calls[1][0].variables).toEqual({ branchUuid: uuidOf(704) })
        expect(rows(w, 'describes')).toHaveLength(0)
        expect(w.find('[data-testid="form-stub"]').exists()).toBe(false)
        expect(w.find('[data-testid="references-loading"]').exists()).toBe(true)

        await w.setProps({ branchUuid: uuidOf(705) })
        await flushPromises()
        pending[2](answer({ outgoing: [branchAnswer.outgoing[1]] }))
        await flushPromises()
        pending[1](answer(branchAnswer))
        await flushPromises()
        expect(rows(w, 'describes')).toHaveLength(1)
    })
})

describe('the case of two kinds with another lifecycle (T-4583)', () => {
    const branch = (over: Record<string, any>) => branchLink(30, { minLifecycle: 'GENERAL_AVAILABILITY', ...over })
    const release = (over: Record<string, any>) => releaseLink(31, over)
    const on = async (releaseUuid: string, links: any[]) => {
        query.mockResolvedValue(answer({ outgoing: links, describedBy: [], derivedBy: [] }))
        const w = mountPanel({ releaseUuid })
        await flushPromises()
        return rows(w, 'describes')
    }

    it('on release 1.0.0 the branch link has no mark and the release link is superseded', async () => {
        const r = await on(R10.uuid, [branch({ supersession: 'CURRENT' }), release({ supersession: 'SUPERSEDED', supersededBy: R11 })])
        expect(r[0].find('[data-testid="reference-supersession"]').exists()).toBe(false)
        const tag = r[0].find('[data-testid="reference-kind-branch"]')
        expect(tag.attributes('title')).toBe('Follows the newest release of feature set X that has reached General availability')
        const mark = r[1].find('[data-testid="reference-supersession"]')
        expect(mark.text()).toBe('superseded by release 1.1.0')
        expect(mark.attributes('title')).toBe('Release 1.1.0 is a newer release of the same feature set and has reached Assembled. This link stays with its own release.')
        expect(r[0].html()).not.toContain('Assembled')
    })

    it('on release 1.1.0 the branch link is not in effect and names release 1.0.0', async () => {
        const r = await on(R11.uuid, [branch({ supersession: 'NOT_IN_EFFECT', source: R10 })])
        const mark = r[0].find('[data-testid="reference-supersession"]')
        expect(mark.text()).toBe('not in effect for this release: the feature set follows release 1.0.0')
        expect(mark.attributes('title')).toBe('Follows the newest release of feature set X that has reached General availability: that is release 1.0.0 now.')
        expect(r[0].html()).not.toContain('Assembled')
    })
})

