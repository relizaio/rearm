// @vitest-environment happy-dom
//
// TPF-333 (design TPF-308 4.2): the add form of the References tab. The GraphQL client and the store
// are mocked; fields are set through the naive-ui components' update:value, as a user's choice would.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NInput, NRadioGroup, NSelect } from 'naive-ui'
import { A_RANGE, DOC, LIB, ORG, P, P1, P2, P3, Q, Q1, TM, TM_DETAILS, uuidOf } from '@/utils/__fixtures__/releaseReferences/fixtures'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))

const OTHER_ORG = uuidOf(78)
const ELSEWHERE = { uuid: uuidOf(77), name: 'Elsewhere', org: OTHER_ORG, type: 'PRODUCT', status: 'ACTIVE' }
const PRODUCTS = [{ ...P, org: ORG }, { ...Q, org: ORG }, ELSEWHERE]
const COMPONENTS = [{ ...TM, org: ORG }, { ...LIB, org: ORG }]
const B1 = uuidOf(501)
const B2 = uuidOf(502)
const BQ = uuidOf(503)
const BRANCHES: Record<string, any[]> = {
    [P.uuid]: [{ uuid: B1, name: 'main', component: P.uuid }, { uuid: B2, name: 'next', component: P.uuid }],
    [Q.uuid]: [{ uuid: BQ, name: 'main', component: Q.uuid }],
    [TM.uuid]: [], [LIB.uuid]: []
}
const dispatch = vi.fn(async () => [])
const getters = {
    productsOfOrg: () => PRODUCTS,
    componentsOfOrg: () => COMPONENTS,
    branchesOfComponent: (uuid: string) => BRANCHES[uuid] ?? []
}
vi.mock('vuex', () => ({ useStore: () => ({ dispatch, getters }) }))

const { default: Form } = await import('./ReleaseReferenceForm.vue')
const { default: graphqlQueries } = await import('@/utils/graphqlQueries')

interface Pending { resolve: (v: any) => void, reject: (e: any) => void }
let pending: Pending[] = []
const refusal = (message: string, extensions?: any) => Object.assign(new Error(message), { errors: [{ message, ...(extensions ? { extensions } : {}) }] })
const RANGE_INVALID = 'The range does not fit the version scheme of the target component: write one that starts with vers:semver/ and has no != constraint.'

const mounted: VueWrapper[] = []
function mountForm (props: Record<string, any> = {}) {
    const w = mount(Form, {
        props: { orgUuid: ORG, sourceRelease: DOC.uuid, sourceComponent: TM_DETAILS, outgoing: [], preset: null, ...props }
    })
    mounted.push(w)
    return w
}

const radio = (w: VueWrapper, id: string) => w.findAllComponents(NRadioGroup).find(c => c.attributes('data-testid') === id)
const select = (w: VueWrapper, id: string) => w.findAllComponents(NSelect).find(c => c.attributes('data-testid') === id)
const input = (w: VueWrapper, id: string) => w.findAllComponents(NInput).find(c => c.attributes('data-testid') === id)
async function choose (w: VueWrapper, kind: 'radio' | 'select' | 'input', id: string, value: any) {
    const c = kind === 'radio' ? radio(w, id) : kind === 'select' ? select(w, id) : input(w, id)
    expect(c, id).toBeTruthy()
    c!.vm.$emit('update:value', value)
    await flushPromises()
}
const submitButton = (w: VueWrapper) => w.find('[data-testid="reference-submit"]')
const optionValues = (w: VueWrapper, id: string) => (select(w, id)!.props('options') as any[]).map(o => o.value)

/** Product P, its branch B1, and release P2 out of the answered candidates. */
async function choosePinOnP2 (w: VueWrapper) {
    await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
    await choose(w, 'select', 'reference-target-component', P.uuid)
    await choose(w, 'select', 'reference-branch', B1)
    await choose(w, 'select', 'reference-release', P2.uuid)
}

beforeEach(() => {
    query.mockReset()
    mutate.mockReset()
    dispatch.mockClear()
    pending = []
    query.mockImplementation(async (opts: any) => ({ data: { releases: opts.variables.branchUuid === BQ ? [Q1] : [P1, P2, P3] } }))
})
afterEach(() => {
    while (mounted.length) mounted.pop()?.unmount()
})

describe('the add form', () => {
    it('sends a pin and reports the save (T-2649)', async () => {
        const w = mountForm()
        await flushPromises()
        expect(submitButton(w).attributes('disabled')).toBeDefined()
        await choosePinOnP2(w)
        expect(query).toHaveBeenCalledWith({
            query: graphqlQueries.ReleaseReferencePinCandidatesGql,
            variables: { branchUuid: B1, numRecords: 500 },
            fetchPolicy: 'no-cache'
        })
        expect(optionValues(w, 'reference-release')).toEqual([P3.uuid, P2.uuid, P1.uuid])
        mutate.mockResolvedValueOnce({ data: { createReleaseReference: { uuid: uuidOf(9999) } } })
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(mutate).toHaveBeenCalledWith({
            mutation: graphqlQueries.CreateReleaseReferenceGql,
            variables: { input: { sourceRelease: DOC.uuid, type: 'DESCRIBES', targetComponent: P.uuid, targetRelease: P2.uuid } }
        })
        expect(w.emitted('saved')).toHaveLength(1)
        expect(w.emitted('stale')).toBeUndefined()
    })

    it('offers targets of this organization only, and not the source component for Describes', async () => {
        const w = mountForm()
        await flushPromises()
        expect(dispatch).toHaveBeenCalledWith('fetchComponents', ORG)
        expect(optionValues(w, 'reference-target-component')).toEqual([LIB.uuid])
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        expect(dispatch).toHaveBeenCalledWith('fetchProducts', ORG)
        expect(optionValues(w, 'reference-target-component')).toEqual([P.uuid, Q.uuid])
        expect(optionValues(w, 'reference-target-component')).not.toContain(ELSEWHERE.uuid)
    })

    it('sends a range trimmed, and a pin for Derived from (T-2650)', async () => {
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        await choose(w, 'select', 'reference-target-component', P.uuid)
        await choose(w, 'radio', 'reference-mode', 'RANGE')
        expect(select(w, 'reference-branch')).toBeUndefined()
        expect(w.find('[data-testid="reference-range-help"]').text()).toContain('it is a standing range')
        await choose(w, 'input', 'reference-range-input', '  vers:semver/>=1.0.0|<2.0.0  ')
        mutate.mockResolvedValue({ data: { createReleaseReference: { uuid: uuidOf(9998) } } })
        await submitButton(w).trigger('click')
        await flushPromises()
        const sent = mutate.mock.calls[0][0].variables.input
        expect(sent.targetRange).toBe('vers:semver/>=1.0.0|<2.0.0')
        expect(Object.prototype.hasOwnProperty.call(sent, 'targetRelease')).toBe(false)
        expect(sent.type).toBe('DESCRIBES')

        const d = mountForm()
        await flushPromises()
        await choose(d, 'radio', 'reference-type', 'DERIVED_FROM')
        expect(radio(d, 'reference-mode')).toBeUndefined()
        await choosePinOnP2(d)
        await submitButton(d).trigger('click')
        await flushPromises()
        const derived = mutate.mock.calls[1][0].variables.input
        expect(derived).toEqual({ sourceRelease: DOC.uuid, type: 'DERIVED_FROM', targetComponent: P.uuid, targetRelease: P2.uuid })
    })

    it('replaces the live range to the same target in one step (T-2651)', async () => {
        const w = mountForm({ outgoing: [A_RANGE] })
        await flushPromises()
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        await choose(w, 'radio', 'reference-mode', 'RANGE')
        await choose(w, 'select', 'reference-target-component', P.uuid)
        const notice = w.find('[data-testid="reference-replace-notice"]')
        expect(notice.exists()).toBe(true)
        expect(notice.text()).toContain(A_RANGE.targetRange)
        expect(notice.text()).toContain('A release the new range does not hold is then no longer described by this release.')
        expect(submitButton(w).text()).toBe('Replace range')
        await choose(w, 'input', 'reference-range-input', 'vers:generic/>=3.0')
        mutate.mockResolvedValue({ data: { createReleaseReference: { uuid: uuidOf(9997) } } })
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.input.replaces).toBe(A_RANGE.uuid)

        await choose(w, 'select', 'reference-target-component', Q.uuid)
        expect(w.find('[data-testid="reference-replace-notice"]').exists()).toBe(false)
        expect(submitButton(w).text()).toBe('Add link')
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(Object.prototype.hasOwnProperty.call(mutate.mock.calls[1][0].variables.input, 'replaces')).toBe(false)
    })

    it('opens a Change range on the row it came from', async () => {
        const w = mountForm({ outgoing: [A_RANGE], preset: { targetComponent: A_RANGE.targetComponent, targetRange: A_RANGE.targetRange } })
        await flushPromises()
        expect(radio(w, 'reference-mode')!.props('value')).toBe('RANGE')
        expect(radio(w, 'reference-target-kind')!.props('value')).toBe('PRODUCT')
        expect(select(w, 'reference-target-component')!.props('value')).toBe(P.uuid)
        expect(input(w, 'reference-range-input')!.props('value')).toBe(A_RANGE.targetRange)
        expect(w.find('[data-testid="reference-replace-notice"]').exists()).toBe(true)
    })

    it('shows a refusal as it comes and keeps its input (T-2652)', async () => {
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        await choose(w, 'select', 'reference-target-component', P.uuid)
        await choose(w, 'radio', 'reference-mode', 'RANGE')
        await choose(w, 'input', 'reference-range-input', 'vers:semver/>=1.0.0|!=1.2.0')

        mutate.mockRejectedValueOnce(refusal(RANGE_INVALID, { code: 'RELEASE_REFERENCE_REFUSED', reason: 'RANGE_INVALID' }))
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="reference-form-error"]').text()).toBe(RANGE_INVALID)
        expect(input(w, 'reference-range-input')!.props('value')).toBe('vers:semver/>=1.0.0|!=1.2.0')
        expect(w.emitted('saved')).toBeUndefined()
        expect(w.emitted('stale')).toBeUndefined()

        mutate.mockRejectedValueOnce(refusal('<b>x</b>'))
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="reference-form-error"]').text()).toBe('<b>x</b>')
        expect(w.find('[data-testid="reference-form-error"] b').exists()).toBe(false)

        mutate.mockRejectedValueOnce(refusal('A live link of this source release, type and target already exists.',
            { code: 'RELEASE_REFERENCE_REFUSED', reason: 'DUPLICATE' }))
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(w.emitted('stale')).toHaveLength(1)
        expect(w.emitted('saved')).toBeUndefined()
    })
})

describe('the add form: dependent fields (T-2658)', () => {
    function deferred () {
        query.mockImplementation(() => new Promise((resolve, reject) => { pending.push({ resolve, reject }) }))
    }
    const Y1 = { uuid: uuidOf(701), version: 'y1', lifecycle: 'DRAFT', createdDate: '2026-11-20T00:00:00Z' }
    const Y2 = { uuid: uuidOf(702), version: 'y2', lifecycle: 'DRAFT', createdDate: '2026-11-21T00:00:00Z' }
    const X1 = { uuid: uuidOf(703), version: 'x1', lifecycle: 'DRAFT', createdDate: '2026-11-22T00:00:00Z' }

    it('(a) offers the candidates of the branch chosen last only', async () => {
        deferred()
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        await choose(w, 'select', 'reference-target-component', P.uuid)
        await choose(w, 'select', 'reference-branch', B1)
        await choose(w, 'select', 'reference-branch', B2)
        expect(pending).toHaveLength(2)
        pending[1].resolve({ data: { releases: [Y1, Y2] } })
        await flushPromises()
        pending[0].resolve({ data: { releases: [X1] } })
        await flushPromises()
        expect(optionValues(w, 'reference-release').sort()).toEqual([Y1.uuid, Y2.uuid].sort())
    })

    it('(b) clears the branch and the release when the target changes', async () => {
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-mode', 'RANGE')
        await choose(w, 'input', 'reference-range-input', 'vers:semver/>=4.0.0')
        await choose(w, 'radio', 'reference-mode', 'PIN')
        await choosePinOnP2(w)
        expect(submitButton(w).attributes('disabled')).toBeUndefined()
        await choose(w, 'select', 'reference-target-component', Q.uuid)
        expect(select(w, 'reference-branch')!.props('value')).toBeNull()
        expect(select(w, 'reference-release')!.props('value')).toBeNull()
        expect(select(w, 'reference-release')!.props('options')).toEqual([])
        expect(submitButton(w).attributes('disabled')).toBeDefined()
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
        await choose(w, 'radio', 'reference-mode', 'RANGE')
        expect(input(w, 'reference-range-input')!.props('value')).toBe('vers:semver/>=4.0.0')
    })

    it('(c) clears a target that is the source component when the type becomes Describes', async () => {
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-type', 'DERIVED_FROM')
        expect(optionValues(w, 'reference-target-component')).toContain(TM.uuid)
        await choose(w, 'select', 'reference-target-component', TM.uuid)
        await choose(w, 'input', 'reference-note', 'kept')
        await choose(w, 'radio', 'reference-type', 'DESCRIBES')
        expect(select(w, 'reference-target-component')!.props('value')).toBeNull()
        expect(optionValues(w, 'reference-target-component')).not.toContain(TM.uuid)
        expect(input(w, 'reference-note')!.props('value')).toBe('kept')
    })
})
