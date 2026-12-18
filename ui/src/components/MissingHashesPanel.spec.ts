// @vitest-environment happy-dom
//
// FDAW-171 T-8: the Missing hashes half. The GraphQL client is mocked by operation name; the panel mounts as is.
// FDAW-168 T-14: the package registry lookup (button, OFF tooltip, rebuild line), over the same mount helper. Without
// registry rows the registry list query is refused, as on a backend without the field, and the panel falls back.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (q: any) => query(q), mutate: (m: any) => mutate(m) } }))

const { default: Panel } = await import('./MissingHashesPanel.vue')
const { NRadioGroup, NSelect, NCheckbox, NAlert, NTooltip, NInput } = await import('naive-ui')
const { HASH_SELECTOR_SKIP_NOTE } = await import('@/utils/releaseSbomHashJustification')
const { REGISTRY_LOOKUP_HINT_CLAUSE } = await import('@/utils/bulkNeeds')

const HEAD = { uuid: 'h1', profileName: 'fda', latestVersion: 2, hashlessCount: 4 }
const HEAD2 = { uuid: 'h2', profileName: 'other', latestVersion: 1, hashlessCount: 1 }
const COMPONENTS = [
    { key: 'pkg:npm/a@1', name: 'a', version: '1', justification: null },
    { key: 'pkg:npm/b@1', name: 'b', version: '1', justification: null },
    { key: 'pkg:deb/debian/c@1', name: 'c', version: '1', justification: null },
    { key: 'pkg:npm/d@1', name: 'd', version: '1', justification: { code: 'OTHER', text: 'x', bulkAct: null } },
]

/** The rows the registry list query answers (FDAW-168); null: the query is refused, as by a backend without it. */
let registryRows: any[] | null = null
const lookup = (state: string, detail = `detail of ${state}`) =>
    ({ state, registry: null, file: null, fetchedAt: null, detail })
const withRegistry = (states: string[]) => COMPONENTS.map((c, i) => ({ ...c, registryHash: lookup(states[i]) }))

function answer (heads: any[], count = 3) {
    query.mockImplementation(async (opts: any) => {
        const op = opts.query.definitions[0].name.value
        if (op === 'releaseSboms') return { data: { releaseSboms: heads } }
        if (op === 'releaseSbomHashlessComponentsWithRegistry') {
            if (registryRows) return { data: { releaseSbomHashlessComponents: registryRows } }
            throw new Error('Validation error: Field registryHash is undefined')
        }
        if (op === 'releaseSbomHashlessComponents') return { data: { releaseSbomHashlessComponents: COMPONENTS } }
        if (op === 'releaseSbomHashlessSelectorCount') return { data: { releaseSbomHashlessSelectorCount: count } }
        throw new Error('unexpected ' + op)
    })
}
async function open (heads: any[] = [HEAD], count = 3, preferredHead?: string | null) {
    answer(heads, count)
    const w = mount(Panel, { props: { releaseUuid: 'r1', preferredHead } })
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

beforeEach(() => { query.mockReset(); mutate.mockReset(); registryRows = null })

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

describe('MissingHashesPanel package registry lookups (FDAW-168 T-14)', () => {
    const ops = () => query.mock.calls.map((c: any) => c[0].query.definitions[0].name.value)

    it('a backend without the lookup: the list still loads, no button, no row text, no hint clause', async () => {
        const w = await open()
        expect(w.findAll('[data-testid="missing-hashes-justified"]')).toHaveLength(1)
        expect(ops()).toEqual(['releaseSboms', 'releaseSbomHashlessComponentsWithRegistry',
            'releaseSbomHashlessComponents'])
        expect(tid(w, 'missing-hashes-registry').exists()).toBe(false)
        expect(tid(w, 'missing-hashes-registry-lookup').exists()).toBe(false)
        expect(w.findAll('[data-testid="missing-hashes-registry-state"]')).toHaveLength(0)
        w.findAllComponents(NCheckbox)[0].vm.$emit('update:checked', true)
        await flushPromises()
        expect(tid(w, 'missing-hashes-ecosystem-hint').text()).not.toContain('Look up in package registries')
    })

    it('each row shows Package registry: its label and the server sentence', async () => {
        registryRows = withRegistry(['PENDING', 'NOT_FOUND', 'NOT_APPLICABLE', 'MISMATCH'])
        const w = await open()
        expect(ops()).toEqual(['releaseSboms', 'releaseSbomHashlessComponentsWithRegistry'])
        expect(w.findAll('[data-testid="missing-hashes-registry-state"]').map((r: any) => r.text())).toEqual([
            'Package registry: Pending \u2014 detail of PENDING',
            'Package registry: Not found \u2014 detail of NOT_FOUND',
            'Package registry: Not looked up \u2014 detail of NOT_APPLICABLE',
            'Package registry: Digest mismatch \u2014 detail of MISMATCH'])
    })

    it('the button calls the mutation for the head and reloads the list', async () => {
        registryRows = withRegistry(['NOT_REQUESTED', 'NOT_REQUESTED', 'NOT_APPLICABLE', 'NOT_REQUESTED'])
        const w = await open()
        const button = tid(w, 'missing-hashes-registry-lookup')
        expect(button.text()).toBe('Look up in package registries')
        expect(button.attributes('disabled')).toBeUndefined()
        expect(w.findAllComponents(NTooltip).find((t: any) =>
            t.find('[data-testid="missing-hashes-registry-lookup"]').exists()).props('disabled')).toBe(true)
        mutate.mockImplementation(async (opts: any) => {
            expect(opts.mutation.definitions[0].name.value).toBe('lookUpRegistryHashes')
            registryRows = withRegistry(['PENDING', 'PENDING', 'NOT_APPLICABLE', 'PENDING'])
            return { data: { lookUpRegistryHashes: registryRows } }
        })
        query.mockClear()
        await button.trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(mutate.mock.calls[0][0].variables).toEqual({ releaseSbom: 'h1' })
        expect(ops()).toEqual(['releaseSbomHashlessComponentsWithRegistry'])
        expect(w.findAll('[data-testid="missing-hashes-registry-state"]')[0].text())
            .toBe('Package registry: Pending \u2014 detail of PENDING')
    })

    it('a refused lookup shows the server sentence as an error', async () => {
        registryRows = withRegistry(['NOT_REQUESTED', 'NOT_REQUESTED', 'NOT_APPLICABLE', 'NOT_REQUESTED'])
        const w = await open()
        mutate.mockRejectedValue({ graphQLErrors: [{ message: 'Package registry lookups are not available on this installation' }] })
        await tid(w, 'missing-hashes-registry-lookup').trigger('click')
        await flushPromises()
        expect(errorAlerts(w).map((a: any) => a.text()))
            .toContain('Package registry lookups are not available on this installation')
    })

    it('OFF: the button is disabled with the OFF detail as its tooltip, and the hint has no lookup clause', async () => {
        registryRows = withRegistry(['OFF', 'OFF', 'OFF', 'OFF'])
        const w = await open()
        const button = tid(w, 'missing-hashes-registry-lookup')
        expect(button.attributes('disabled')).toBeDefined()
        const tip = w.findAllComponents(NTooltip).find((t: any) =>
            t.find('[data-testid="missing-hashes-registry-lookup"]').exists())
        expect(tip.props('disabled')).toBe(false)
        const content = (tip.vm.$slots as any).default()
        expect(content[0].props['data-testid']).toBe('missing-hashes-registry-off')
        expect(content[0].children).toBe('detail of OFF')
        await button.trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
        w.findAllComponents(NCheckbox)[0].vm.$emit('update:checked', true)
        await flushPromises()
        expect(tid(w, 'missing-hashes-ecosystem-hint').text()).not.toContain(REGISTRY_LOOKUP_HINT_CLAUSE.slice(2))
    })

    it('the rebuild line shows only with a FOUND row; the hint gains the lookup clause while lookups are on',
        async () => {
            registryRows = withRegistry(['PENDING', 'NOT_FOUND', 'NOT_APPLICABLE', 'PENDING'])
            let w = await open()
            expect(tid(w, 'missing-hashes-registry-rebuild').exists()).toBe(false)
            w.findAllComponents(NCheckbox)[0].vm.$emit('update:checked', true)
            await flushPromises()
            expect(tid(w, 'missing-hashes-ecosystem-hint').text()).toContain(
                'upload it again, or use Look up in package registries below for npm, PyPI and Maven Central;'
                + ' justify only what still has no hash.')
            w.unmount()

            registryRows = withRegistry(['FOUND', 'NOT_FOUND', 'NOT_APPLICABLE', 'PENDING'])
            w = await open()
            expect(tid(w, 'missing-hashes-registry-rebuild').text()).toBe('Rebuild the draft to add the hashes found')
        })
})

describe('MissingHashesPanel draft head (FDAW-394)', () => {
    const headSelect = (w: any) => w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === 'missing-hashes-head')
    const labels = (w: any) => headSelect(w).props('options').map((o: any) => o.label)

    it('opens on the head the draft builds and marks it; the lists are asked for that head', async () => {
        const w = await open([HEAD, HEAD2], 3, 'h2')
        expect(headSelect(w).props('value')).toBe('h2')
        expect(labels(w)).toEqual(['SBOM profile fda: version 2, 4 without a hash',
            'SBOM profile other: version 1, 1 without a hash (the draft uses this one)'])
        const asked = query.mock.calls.map(c => c[0]).filter((o: any) => o.query.definitions[0].name.value.startsWith('releaseSbomHashlessComponents'))
        expect(asked.length).toBeGreaterThan(0)
        for (const o of asked) expect(o.variables.releaseSbom).toBe('h2')
    })

    it('no preferred head: the first head, no suffix', async () => {
        const w = await open([HEAD, HEAD2])
        expect(headSelect(w).props('value')).toBe('h1')
        expect(labels(w).join('|')).not.toContain('(the draft uses this one)')
    })

    it('a preferred head that is not in the list falls back to the first', async () => {
        const w = await open([HEAD, HEAD2], 3, 'nope')
        expect(headSelect(w).props('value')).toBe('h1')
        expect(labels(w).join('|')).not.toContain('(the draft uses this one)')
    })

    it('one head: the single line, no select, no suffix', async () => {
        const w = await open([HEAD], 3, 'h1')
        expect(tid(w, 'missing-hashes-head').exists()).toBe(false)
        expect(tid(w, 'missing-hashes-head-line').text()).toBe('Release SBOM version 2: 4 components without a hash')
    })
})

// FDAW-396 (design 4 UI-2, walk items 9 and 11): the justified line, the result screen after Justify, Justify more,
// and the Clear line that names no count.
describe('MissingHashesPanel after Justify (FDAW-396)', () => {
    const J = (code = 'DISTRIBUTION_PUBLISHES_NO_HASH') => ({ code, text: null, bulkAct: null })
    const rowsOf = (justified: string[], prior: Record<string, any> = {}) => COMPONENTS.map(c => ({
        ...c, justification: justified.includes(c.name) ? (prior[c.name] ?? J()) : null }))
    /** The list the hashless query answers now; a test moves it to the rows after the write. */
    let listNow: any[] = []

    function answerList (count = 3) {
        query.mockImplementation(async (opts: any) => {
            const op = opts.query.definitions[0].name.value
            if (op === 'releaseSboms') return { data: { releaseSboms: [HEAD] } }
            if (op === 'releaseSbomHashlessComponentsWithRegistry') throw new Error('Validation error')
            if (op === 'releaseSbomHashlessComponents') return { data: { releaseSbomHashlessComponents: listNow } }
            if (op === 'releaseSbomHashlessSelectorCount') return { data: { releaseSbomHashlessSelectorCount: count } }
            throw new Error('unexpected ' + op)
        })
    }
    async function mountWith (rows: any[], count = 3) {
        listNow = rows
        answerList(count)
        const w = mount(Panel, { props: { releaseUuid: 'r1' } })
        await flushPromises()
        return w
    }
    const codeSelect = (w: any) => w.findAllComponents(NSelect).find((s: any) => s.props('placeholder') === 'Choose a reason')
    async function chooseCode (w: any, code = 'DISTRIBUTION_PUBLISHES_NO_HASH') {
        codeSelect(w).vm.$emit('update:value', code)
        await flushPromises()
    }
    async function tick (w: any, ...names: string[]) {
        const boxes = w.findAllComponents(NCheckbox)
        for (const n of names) boxes[COMPONENTS.findIndex(c => c.name === n)].vm.$emit('update:checked', true)
        await flushPromises()
    }
    /** mutate answers the write with `revision` and moves the list to `after`. */
    function answerWrite (op: string, revision: number, after: any[], skippedKeys: string[] = [], hashes: any[] = []) {
        mutate.mockImplementation(async (opts: any) => {
            expect(opts.mutation.definitions[0].name.value).toBe(op)
            listNow = after
            return { data: { [op]: { releaseSbom: 'h1', revision, hashes, skippedKeys } } }
        })
    }
    const doneEvents = (w: any) => (w.emitted('done') ?? []).map((e: any[]) => e[0])

    it('1. Shown, nothing ticked: Justify is disabled', async () => {
        const w = await mountWith(rowsOf(['d']))
        await chooseCode(w)
        expect(tid(w, 'missing-hashes-confirm').attributes('disabled')).toBeDefined()
        await tick(w, 'a')
        expect(tid(w, 'missing-hashes-confirm').attributes('disabled')).toBeUndefined()
    })

    it('2 and 3. Justify shows the result screen; Justify more returns to the form with the code kept', async () => {
        const w = await mountWith(rowsOf(['d']))
        await tick(w, 'a', 'b')
        await chooseCode(w)
        answerWrite('setReleaseSbomHashJustification', 2, rowsOf(['a', 'b', 'd']))
        await tid(w, 'missing-hashes-confirm').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-done').exists()).toBe(true)
        expect(tid(w, 'missing-hashes-done-counts').text()).toBe('Saved as revision 2: 2 newly justified.')
        expect(tid(w, 'missing-hashes-done-rebuild').exists()).toBe(true)
        expect(tid(w, 'missing-hashes-done-state').text())
            .toBe('3 of 4 components without a hash in this release SBOM are justified.')
        expect(errorAlerts(w)).toHaveLength(0)
        expect(w.text()).not.toContain('Select at least one component.')
        expect(tid(w, 'missing-hashes-confirm').exists()).toBe(false)
        expect(doneEvents(w)).toEqual([true])

        await tid(w, 'missing-hashes-more').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-done').exists()).toBe(false)
        expect(tid(w, 'missing-hashes-confirm').exists()).toBe(true)
        expect(w.findAllComponents(NCheckbox).some((b: any) => b.props('checked'))).toBe(false)
        expect(errorAlerts(w)).toHaveLength(0)
        expect(codeSelect(w).props('value')).toBe('DISTRIBUTION_PUBLISHES_NO_HASH')
        expect(doneEvents(w)).toEqual([true, false])
    })

    it('4. ticking a row justified before re-justifies it', async () => {
        const w = await mountWith(rowsOf(['d']))
        await tick(w, 'd')
        await chooseCode(w)
        answerWrite('setReleaseSbomHashJustification', 2, rowsOf(['d']))
        await tid(w, 'missing-hashes-confirm').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-done-counts').text())
            .toBe('Saved as revision 2: 1 re-justified (the new reason replaces the earlier one).')
    })

    it('5. a refused write keeps the form and shows the error; done is not emitted', async () => {
        const w = await mountWith(rowsOf(['d']))
        await tick(w, 'a')
        await chooseCode(w)
        mutate.mockRejectedValue(new Error('component pkg:npm/a@1 has a hash in release SBOM version 2 and cannot be justified'))
        await tid(w, 'missing-hashes-confirm').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-done').exists()).toBe(false)
        expect(errorAlerts(w).map((a: any) => a.text()))
            .toContain('component pkg:npm/a@1 has a hash in release SBOM version 2 and cannot be justified')
        expect(w.emitted('done')).toBeUndefined()
    })

    it('6. a selector sweep names what it added and what it left, and lists the skipped key', async () => {
        const w = await mountWith(rowsOf(['d']), 3)
        await chooseForm(w, 'TYPE')
        await chooseType(w, 'npm')
        await chooseCode(w)
        await tid(w, 'missing-hashes-preview').trigger('click')
        await flushPromises()
        answerWrite('bulkSetReleaseSbomHashJustificationBySelector', 3, rowsOf(['a', 'b', 'd']), ['pkg:npm/d@1'])
        await tid(w, 'missing-hashes-confirm').trigger('click')
        await flushPromises()
        expect(tid(w, 'missing-hashes-done-counts').text())
            .toBe('Saved as revision 3: 2 newly justified; 1 already justified, left as they were.')
        expect(tid(w, 'missing-hashes-done').text()).toContain('pkg:npm/d@1: left as justified')
    })

    it('7. the form shows how many listed rows are justified', async () => {
        const w = await mountWith(COMPONENTS)
        expect(tid(w, 'missing-hashes-justified-state').text())
            .toBe('1 of 4 components without a hash in this release SBOM is justified.')
    })

    it('8. Clear: the result line names no count; the justified line reads the reloaded list (round 2, F-3)',
        async () => {
            const w = await mountWith(rowsOf(['a', 'b']))
            expect(tid(w, 'missing-hashes-justified-state').text())
                .toBe('2 of 4 components without a hash in this release SBOM are justified.')
            w.findAllComponents(NInput)[1].vm.$emit('update:value', 'gone')
            await flushPromises()
            answerWrite('clearReleaseSbomHashJustification', 4, rowsOf(['b']), [], [
                { key: 'pkg:npm/b@1', ...J() }, { key: 'pkg:generic/acme/device@1.0.0', ...J() }])
            await w.findAll('[data-testid="missing-hashes-clear"]')[0].trigger('click')
            await flushPromises()
            expect(mutate.mock.calls[0][0].variables.keys).toEqual(['pkg:npm/a@1'])
            const line = tid(w, 'missing-hashes-result').text().trim()
            expect(line).toBe('Saved as revision 4: justification cleared.')
            expect(line).not.toMatch(/\d+ justified/)
            expect(tid(w, 'missing-hashes-justified-state').text())
                .toBe('1 of 4 components without a hash in this release SBOM is justified.')
            expect(tid(w, 'missing-hashes-done').exists()).toBe(false)
        })
})
