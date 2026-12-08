// @vitest-environment happy-dom
//
// TPF-308 (T-2606 to T-2608): the create dialog offers the kind. DOCUMENT can be chosen only at creation;
// the input carries a kind only when Document is chosen, and a reset returns the choice to Generic.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const dispatch = vi.fn(async (action: string, _payload?: unknown) => (action === 'createComponent' ? { uuid: 'new-component' } : null))
vi.mock('vuex', () => ({
    useStore: () => ({
        dispatch,
        getters: {
            myuser: { installationType: 'OSS' },
            myorg: { terminology: null },
            vcsReposByOrg: () => []
        }
    })
}))
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))
vi.mock('naive-ui', async (importOriginal) => {
    const actual: any = await importOriginal()
    return { ...actual, useNotification: () => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }) }
})

const { default: CreateComponent } = await import('./CreateComponent.vue')
const { NSelect, NInput, NButton } = await import('naive-ui')
const constants = (await import('@/utils/constants')).default

const ORG = '00000000-0000-4000-8000-000000000001'
const mounted: VueWrapper[] = []

function mountForm (isProduct: boolean): VueWrapper {
    const w = mount(CreateComponent, { props: { orgProp: ORG, isProduct, isHideTitle: true } })
    mounted.push(w)
    return w
}

function kindSelect (w: VueWrapper) {
    const found = w.findAllComponents(NSelect).filter((s) => s.attributes('data-testid') === 'component-kind-select')
    expect(found).toHaveLength(1)
    return found[0]
}

function selectWithOptions (w: VueWrapper, options: unknown) {
    const found = w.findAllComponents(NSelect).filter((s) => s.props('options') === options)
    expect(found.length).toBeGreaterThan(0)
    return found[0]
}

// Fills the required fields of the form and presses Submit; returns the input the dialog dispatched.
async function fillAndSubmit (w: VueWrapper, isProduct: boolean, kind?: string): Promise<Record<string, unknown>> {
    const name = w.findAllComponents(NInput).find((i) => i.props('placeholder') === 'Enter component name'
        || i.props('placeholder') === 'Enter product name')
    expect(name).toBeTruthy()
    await name!.vm.$emit('update:value', 'doc-component')
    await selectWithOptions(w, constants.VersionTypes).vm.$emit('update:value', 'semver')
    if (!isProduct) await selectWithOptions(w, constants.BranchVersionTypes).vm.$emit('update:value', constants.BranchVersionTypes[0].value)
    if (kind) await kindSelect(w).vm.$emit('update:value', kind)
    const before = dispatch.mock.calls.length
    const submit = w.findAllComponents(NButton).find((b) => b.text() === 'Submit')
    expect(submit).toBeTruthy()
    await submit!.trigger('click')
    for (let i = 0; i < 5; i++) await flushPromises()
    const creates = dispatch.mock.calls.slice(before).filter((c) => c[0] === 'createComponent')
    expect(creates).toHaveLength(1)
    return creates[0][1] as unknown as Record<string, unknown>
}

describe('the kind in the create dialog', () => {
    beforeEach(() => {
        dispatch.mockClear()
    })
    afterEach(() => {
        while (mounted.length) mounted.pop()?.unmount()
    })

    // T-2606
    it('offers Generic and Document, starts on Generic, and sends no kind for Generic', async () => {
        const w = mountForm(false)
        const s = kindSelect(w)
        expect(s.props('options')).toEqual([{ label: 'Generic', value: 'GENERIC' }, { label: 'Document', value: 'DOCUMENT' }])
        expect(s.props('value')).toBe('GENERIC')
        const input = await fillAndSubmit(w, false)
        expect(Object.prototype.hasOwnProperty.call(input, 'kind')).toBe(false)
        expect(input.type).toBe('COMPONENT')
    })

    // T-2607
    it('sends kind DOCUMENT when Document is chosen, and no kind on the next submit after the reset', async () => {
        const w = mountForm(false)
        const first = await fillAndSubmit(w, false, 'DOCUMENT')
        expect(first.kind).toBe('DOCUMENT')
        expect(first.type).toBe('COMPONENT')
        expect(kindSelect(w).props('value')).toBe('GENERIC')
        const second = await fillAndSubmit(w, false)
        expect(Object.prototype.hasOwnProperty.call(second, 'kind')).toBe(false)
    })

    // T-2608
    it('is drawn in the product form and sends kind DOCUMENT for a product', async () => {
        const w = mountForm(true)
        expect(kindSelect(w).props('options')).toEqual([{ label: 'Generic', value: 'GENERIC' }, { label: 'Document', value: 'DOCUMENT' }])
        const input = await fillAndSubmit(w, true, 'DOCUMENT')
        expect(input.kind).toBe('DOCUMENT')
        expect(input.type).toBe('PRODUCT')
    })

    it('says what the Document kind means', () => {
        const w = mountForm(false)
        expect(w.text()).toContain('the files of its releases are not scanned. The kind cannot be changed afterwards.')
    })
})
