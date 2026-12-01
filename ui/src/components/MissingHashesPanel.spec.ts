// @vitest-environment happy-dom
//
// FDAW-171 T-8: the Missing hashes half. The GraphQL client is mocked by operation name; the panel mounts as is.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (q: any) => query(q), mutate: (m: any) => mutate(m) } }))

const { default: Panel } = await import('./MissingHashesPanel.vue')
const { NRadioGroup, NSelect, NCheckbox, NAlert } = await import('naive-ui')
const { HASH_SELECTOR_SKIP_NOTE } = await import('@/utils/releaseSbomHashJustification')

const HEAD = { uuid: 'h1', profileName: 'fda', latestVersion: 2, hashlessCount: 4 }
const HEAD2 = { uuid: 'h2', profileName: 'other', latestVersion: 1, hashlessCount: 1 }
const COMPONENTS = [
    { key: 'pkg:npm/a@1', name: 'a', version: '1', justification: null },
    { key: 'pkg:npm/b@1', name: 'b', version: '1', justification: null },
    { key: 'pkg:deb/debian/c@1', name: 'c', version: '1', justification: null },
    { key: 'pkg:npm/d@1', name: 'd', version: '1', justification: { code: 'OTHER', text: 'x', bulkAct: null } },
]

function answer (heads: any[], count = 3) {
    query.mockImplementation(async (opts: any) => {
        const op = opts.query.definitions[0].name.value
        if (op === 'releaseSboms') return { data: { releaseSboms: heads } }
        if (op === 'releaseSbomHashlessComponents') return { data: { releaseSbomHashlessComponents: COMPONENTS } }
        if (op === 'releaseSbomHashlessSelectorCount') return { data: { releaseSbomHashlessSelectorCount: count } }
        throw new Error('unexpected ' + op)
    })
}
async function open (heads: any[] = [HEAD], count = 3) {
    answer(heads, count)
    const w = mount(Panel, { props: { releaseUuid: 'r1' } })
    await flushPromises()
    return w
}
const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
async function chooseForm (w: any, form: string) {
    w.findComponent(NRadioGroup).vm.$emit('update:value', form)
    await flushPromises()
}
async function chooseType (w: any, type: string) {
    const sel = w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === 'bulk-ecosystem')
    sel.vm.$emit('update:value', type)
    await flushPromises()
}
const errorAlerts = (w: any) => w.findAllComponents(NAlert).filter((a: any) => a.props('type') === 'error')

beforeEach(() => { query.mockReset(); mutate.mockReset() })

describe('MissingHashesPanel (FDAW-171 T-8)', () => {
    it('one head: a line without the profile name, no select', async () => {
        const w = await open()
        expect(tid(w, 'missing-hashes-head').exists()).toBe(false)
        expect(tid(w, 'missing-hashes-head-line').text()).toBe('Release SBOM version 2: 4 components without a hash')
        expect(tid(w, 'missing-hashes-head-line').text()).not.toContain('fda')
    })

    it('two heads: the select with both labels', async () => {
        const w = await open([HEAD, HEAD2])
        const sel = w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === 'missing-hashes-head')
        expect(sel).toBeTruthy()
        expect(sel.props('options').map((o: any) => o.label)).toEqual([
            'SBOM profile fda: version 2, 4 without a hash', 'SBOM profile other: version 1, 1 without a hash'])
    })

    it('the needs heading counts the unjustified rows', async () => {
        const w = await open()
        expect(tid(w, 'bulk-needs-heading').text()).toBe('3 components in this release SBOM have no hash and no justification')
    })

    it('By ecosystem offers npm (n); typing acme says no such ecosystem', async () => {
        const w = await open()
        await chooseForm(w, 'TYPE')
        const sel = w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === 'bulk-ecosystem')
        expect(sel.props('options')).toEqual([{ label: 'npm (3)', value: 'npm' }, { label: 'deb (1)', value: 'deb' }])
        await chooseType(w, 'acme')
        expect(tid(w, 'bulk-ecosystem-unknown').exists()).toBe(true)
    })

    it('right after choosing By ecosystem, before a type: no match clause, the pending line, every row (round 3, T-1)',
        async () => {
            const w = await open()
            await chooseForm(w, 'TYPE')
            const heading = tid(w, 'bulk-needs-heading').text()
            expect(heading).toBe('3 components in this release SBOM have no hash and no justification')
            expect(heading).not.toContain('match')
            expect(tid(w, 'bulk-needs-pending').text()).toBe('Choose an ecosystem above to see which of them match.')
            expect(w.findAll('[data-testid="bulk-needs-row"]')).toHaveLength(3)
            await chooseType(w, 'npm')
            expect(tid(w, 'bulk-needs-heading').text())
                .toBe('3 components in this release SBOM have no hash and no justification; 2 of them match npm')
            expect(tid(w, 'bulk-needs-pending').exists()).toBe(false)
            expect(w.findAll('[data-testid="bulk-needs-row"]')).toHaveLength(2)
        })

    it('no error alert before Justify; after a click with no code the error shows', async () => {
        const w = await open()
        expect(errorAlerts(w)).toHaveLength(0)
        w.findAllComponents(NCheckbox)[0].vm.$emit('update:checked', true)
        await flushPromises()
        await tid(w, 'missing-hashes-confirm').trigger('click')
        await flushPromises()
        expect(errorAlerts(w).map((a: any) => a.text())).toContain('Choose why the hash cannot be given.')
        expect(mutate).not.toHaveBeenCalled()
    })

    it('checked npm rows show the regenerate hint; deb rows only do not', async () => {
        const w = await open()
        const boxes = w.findAllComponents(NCheckbox)
        boxes[2].vm.$emit('update:checked', true)
        await flushPromises()
        expect(tid(w, 'missing-hashes-ecosystem-hint').exists()).toBe(false)
        boxes[0].vm.$emit('update:checked', true)
        await flushPromises()
        expect(tid(w, 'missing-hashes-ecosystem-hint').text()).toMatch(/^npm \(1\): these registries publish a hash/)
    })

    it('the Explanation and Audit note labels carry Exported and Audit log only', async () => {
        const w = await open()
        const tags = w.findAll('[data-testid="bulk-text-kind"]').map((t: any) => t.text())
        expect(tags).toEqual(['Exported', 'Audit log only'])
        expect(w.text()).toContain('Explanation (required for Other)')
        expect(w.text()).toContain('Audit note (required to clear)')
    })

    it('after Count matches answers 3: the skip note and the heading clause', async () => {
        const w = await open([HEAD], 3)
        await chooseForm(w, 'TYPE')
        await chooseType(w, 'npm')
        await tid(w, 'missing-hashes-preview').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-skip-note').text()).toBe(HASH_SELECTOR_SKIP_NOTE)
        expect(tid(w, 'bulk-needs-heading').text())
            .toBe('3 components in this release SBOM have no hash and no justification; 2 of them match npm')
    })

    it('Count matches at zero names the selector, never Matches 0', async () => {
        const w = await open([HEAD], 0)
        await chooseForm(w, 'TYPE')
        await chooseType(w, 'deb')
        await tid(w, 'missing-hashes-preview').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-count').text()).toBe('No component without a hash matches deb in this release SBOM.')
        expect(tid(w, 'missing-hashes-skip-note').exists()).toBe(false)
    })
})
