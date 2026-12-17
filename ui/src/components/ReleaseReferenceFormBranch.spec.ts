// @vitest-environment happy-dom
//
// TPF-378 (TPF-352 child 3, test T-4557): the add form on the page of a branch or feature set. The GraphQL
// client and the store are mocked, as in ReleaseReferenceForm.spec.ts; fields are set through the
// naive-ui components' update:value, as a user's choice would.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NInput, NRadioGroup, NSelect } from 'naive-ui'
import { BRANCH_RANGE, FS, FS_BRANCH, LIB, ORG, P, P1, P2, P3, Q, TM, TM_DETAILS, uuidOf } from '@/utils/__fixtures__/releaseReferences/fixtures'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))

const B1 = uuidOf(501)
const PRODUCTS = [{ ...P, org: ORG }, { ...Q, org: ORG }]
const COMPONENTS = [{ ...TM, org: ORG }, { ...LIB, org: ORG }]
const dispatch = vi.fn(async () => [])
const getters = {
    productsOfOrg: () => PRODUCTS,
    componentsOfOrg: () => COMPONENTS,
    branchesOfComponent: (uuid: string) => uuid === P.uuid ? [{ uuid: B1, name: 'main', component: P.uuid }] : []
}
vi.mock('vuex', () => ({ useStore: () => ({ dispatch, getters }) }))

const { default: Form } = await import('./ReleaseReferenceForm.vue')

const refusal = (message: string, extensions?: any) => Object.assign(new Error(message), { errors: [{ message, ...(extensions ? { extensions } : {}) }] })
const FS_COMPONENT = { uuid: FS.uuid, name: FS.name, type: 'PRODUCT', identifiers: TM_DETAILS.identifiers }

const mounted: VueWrapper[] = []
function mountForm (props: Record<string, any> = {}) {
    const w = mount(Form, {
        props: { orgUuid: ORG, sourceBranch: FS_BRANCH.uuid, sourceComponent: FS_COMPONENT, outgoing: [], preset: null, ...props }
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

beforeEach(() => {
    query.mockReset()
    mutate.mockReset()
    dispatch.mockClear()
    query.mockImplementation(async () => ({ data: { releases: [P1, P2, P3] } }))
})
afterEach(() => {
    while (mounted.length) mounted.pop()?.unmount()
})

describe('the add form of a branch link (T-4557)', () => {
    it('has no Type choice and a lifecycle select with the four options and Assembled chosen', async () => {
        const w = mountForm()
        await flushPromises()
        expect(radio(w, 'reference-type')).toBeUndefined()
        const lifecycle = select(w, 'reference-min-lifecycle')!
        expect(lifecycle.props('options').map((o: any) => o.value)).toEqual(['DRAFT', 'ASSEMBLED', 'READY_TO_SHIP', 'GENERAL_AVAILABILITY'])
        expect(lifecycle.props('options').map((o: any) => o.label)).toEqual(['Draft', 'Assembled', 'Ready to ship', 'General availability'])
        expect(lifecycle.props('value')).toBe('ASSEMBLED')
        expect(w.text()).toContain('Follows the newest release that has reached')
    })

    it('sends the literal input of a branch pin with the lifecycle chosen', async () => {
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        await choose(w, 'select', 'reference-target-component', P.uuid)
        await choose(w, 'select', 'reference-branch', B1)
        await choose(w, 'select', 'reference-release', P2.uuid)
        await choose(w, 'select', 'reference-min-lifecycle', 'GENERAL_AVAILABILITY')
        mutate.mockResolvedValueOnce({ data: { createReleaseReference: { uuid: uuidOf(9999) } } })
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(mutate.mock.calls[0][0].variables).toEqual({ input: {
            sourceBranch: FS_BRANCH.uuid, minLifecycle: 'GENERAL_AVAILABILITY', type: 'DESCRIBES', targetComponent: P.uuid, targetRelease: P2.uuid
        } })
        expect(w.emitted('saved')).toHaveLength(1)
    })

    it('shows the replace notice and sends replaces when a live link of the same target exists', async () => {
        const w = mountForm({ outgoing: [BRANCH_RANGE], preset: {
            targetComponent: P, targetRange: 'vers:semver/>=1.0.0', targetRelease: null, minLifecycle: 'READY_TO_SHIP' } })
        await flushPromises()
        expect(select(w, 'reference-min-lifecycle')!.props('value')).toBe('READY_TO_SHIP')
        expect(input(w, 'reference-range-input')!.props('value')).toBe('vers:semver/>=1.0.0')
        expect(w.find('[data-testid="reference-replace-notice"]').text())
            .toContain('This feature set already describes Payments by the range vers:semver/>=1.0.0|<2.0.0, following Assembled.')
        expect(submitButton(w).text()).toBe('Replace link')
        mutate.mockResolvedValueOnce({ data: { createReleaseReference: { uuid: uuidOf(9998) } } })
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.input).toEqual({
            sourceBranch: FS_BRANCH.uuid, minLifecycle: 'READY_TO_SHIP', type: 'DESCRIBES', targetComponent: P.uuid,
            targetRange: 'vers:semver/>=1.0.0', replaces: BRANCH_RANGE.uuid
        })
    })

    it('opens a pin preset with the pinned release as the choice and replaces the pin to the same release', async () => {
        const pin = { ...BRANCH_RANGE, uuid: uuidOf(4010), targetMode: 'PIN', targetRange: null, targetRelease: P2, rangeExtent: null }
        const w = mountForm({ outgoing: [pin], preset: { targetComponent: P, targetRange: '', targetRelease: P2, minLifecycle: 'ASSEMBLED' } })
        await flushPromises()
        expect(select(w, 'reference-release')!.props('value')).toBe(P2.uuid)
        expect(select(w, 'reference-release')!.props('options')).toEqual([{ label: P2.version, value: P2.uuid }])
        expect(w.find('[data-testid="reference-replace-notice"]').text()).toContain(`by release ${P2.version}`)
        expect(submitButton(w).text()).toBe('Replace link')
        await choose(w, 'select', 'reference-min-lifecycle', 'READY_TO_SHIP')
        mutate.mockResolvedValueOnce({ data: { createReleaseReference: { uuid: uuidOf(9997) } } })
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables.input).toEqual({
            sourceBranch: FS_BRANCH.uuid, minLifecycle: 'READY_TO_SHIP', type: 'DESCRIBES', targetComponent: P.uuid,
            targetRelease: P2.uuid, replaces: pin.uuid
        })
    })

    it('shows a refusal as it comes and keeps the input', async () => {
        const w = mountForm()
        await flushPromises()
        await choose(w, 'radio', 'reference-target-kind', 'PRODUCT')
        await choose(w, 'select', 'reference-target-component', P.uuid)
        await choose(w, 'radio', 'reference-mode', 'RANGE')
        await choose(w, 'input', 'reference-range-input', 'vers:semver/>=1.0.0')
        await choose(w, 'select', 'reference-min-lifecycle', 'READY_TO_SHIP')
        mutate.mockRejectedValueOnce(refusal('The feature set is archived: no new link can start at it.', { code: 'RELEASE_REFERENCE_REFUSED' }))
        await submitButton(w).trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="reference-form-error"]').text()).toBe('The feature set is archived: no new link can start at it.')
        expect(input(w, 'reference-range-input')!.props('value')).toBe('vers:semver/>=1.0.0')
        expect(select(w, 'reference-min-lifecycle')!.props('value')).toBe('READY_TO_SHIP')
        expect(w.emitted('saved')).toBeUndefined()
        expect(w.emitted('stale')).toBeUndefined()
    })

    it('a release form has no lifecycle select and its Type choice, as before (T-4558)', async () => {
        const w = mountForm({ sourceBranch: null, sourceRelease: uuidOf(101) })
        await flushPromises()
        expect(select(w, 'reference-min-lifecycle')).toBeUndefined()
        expect(radio(w, 'reference-type')).toBeTruthy()
    })
})
