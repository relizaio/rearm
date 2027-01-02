// @vitest-environment happy-dom
//
// The window of the package exclusions with both kinds of entries, by namespace or name and by package URL: what each entry
// offers, how a change of either kind is previewed, confirmed, saved and refused, and what the organization's own components
// propose. The texts, case by case, are in packagePatterns.spec.ts and packageExclusions.spec.ts.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NCheckbox, NInput, NModal, NSelect } from 'naive-ui'
import { nextTick } from 'vue'
import PackageExclusionsSource from './PackageExclusions.vue?raw'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
const { default: PackageExclusions } = await import('./PackageExclusions.vue')

const [ENRICHMENT, HASHES, LICENSES] = ['NO_ENRICHMENT_LOOKUP', 'NO_REGISTRY_HASH_LOOKUP', 'NO_LICENSE_VIOLATION']
const name = (value: string) => ({ field: 'NAMESPACE', match: 'EXACT', value, effects: ['NO_OUTSIDE_LOOKUP'] })
const text = (value: string, effects = [ENRICHMENT, HASHES]) => ({ kind: 'SUBSTRING', value, effects })
const regex = (value: string) => ({ kind: 'REGEX', value, effects: [LICENSES] })
const answeredNames = (list: any[], more = {}): any => ({ exclusions: list.map(e => ({ ...e, matchCount: 3 })), revision: 'n1', dependencyTrackState: 'APPLIED',
    dependencyTrackAppliedAt: '2026-12-01T10:00:00Z', packageCount: 40, coveredCount: 3, ...more })
const answeredPatterns = (list: any[], more = {}): any => ({ patterns: list.map(p => ({ matchesEverything: false, missingScopeSpelling: null,
    matchCounts: p.effects.map((effect: string) => ({ effect, matchCount: 2 })), ...p })), revision: 'p1', enrichment: 'READY', registryHashesOn: true, packageCount: 40, ...more })

const STALE = 'The package exclusions changed since this page was opened. Reload the page.'
const UNKNOWN = 'It is not known whether the enrichment skip patterns were saved. Nothing else was saved. Reload the page.'

/** What the server answers by operation; an Error is a refusal. */
let answers: Record<string, any>
let focus: any
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const calls = () => [...query.mock.calls.map((c, i) => [query.mock.invocationCallOrder[i], c[0]]), ...mutate.mock.calls.map((c, i) => [mutate.mock.invocationCallOrder[i], c[0]])]
    .sort((a, b) => a[0] - b[0]).map(c => c[1])
const sent = (op: string) => calls().filter(o => operation(o) === op).map(o => o.variables)
const serve = async (o: any) => {
    const op = operation(o)
    const value = typeof answers[op] === 'function' ? await answers[op](o.variables) : answers[op]
    if (value instanceof Error) throw value
    return { data: { [op]: value } }
}

const mounted: VueWrapper[] = []
async function show (props = {}) {
    const w = mount(PackageExclusions, {
        props: { org: 'o', editable: true, usesInternal: true, hasRegistryHashes: true, ...props }, attachTo: document.body,
        global: { stubs: { RouterLink: { props: ['to'], template: '<a :data-to="JSON.stringify(to)"><slot /></a>' } } }
    })
    mounted.push(w)
    await flushPromises()
    return w
}
async function open (props = {}) {
    const w = await show(props)
    await press('open-package-exclusions')
    return w
}
const inWindow = (id: string, within: ParentNode = document.body) => [...within.querySelectorAll<HTMLElement>(`[data-testid="${id}"]`)]
const textsOf = (id: string, within?: ParentNode) => inWindow(id, within).map(e => e.textContent!.trim())
async function press (id: string, n = 0) {
    inWindow(id)[n].click()
    await flushPromises()
}
const rows = () => inWindow('pattern')
async function emit (w: VueWrapper, component: any, id: string, n: number, event: string, value: any) {
    w.findAllComponents(component).filter((c: any) => c.attributes('data-testid') === id || c.props('dataTestid') === id || c.vm.$attrs['data-testid'] === id)[n].vm.$emit(event, value)
    await flushPromises()
}
const typePattern = (w: VueWrapper, n: number, value: string) => emit(w, NInput, 'pattern-value', n, 'update:value', value)
const typeName = (w: VueWrapper, n: number, value: string) => emit(w, NInput, 'exclusion-value', n, 'update:value', value)
const compareBy = (w: VueWrapper, n: number, kind: string) => emit(w, NSelect, 'pattern-kind', n, 'update:value', kind)
const tick = (w: VueWrapper, n: number, on: boolean) => emit(w, NCheckbox, 'pattern-effect', n, 'update:checked', on)
const boxes = (w: VueWrapper) => w.findAllComponents(NCheckbox).map(b => [b.text(), b.props('checked'), !!b.props('disabled')])
/** What was given the focus last; the focus trap of the window takes it back at once in this DOM, and not in a browser. */
const focused = () => focus.mock.contexts.filter((e: HTMLElement) => e.getAttribute('aria-hidden') !== 'true').at(-1) as HTMLElement
const isOpen = () => inWindow('package-exclusions-editor').length === 1

beforeEach(() => {
    answers = {
        packageExclusions: answeredNames([name('@acme')]),
        packagePatterns: answeredPatterns([text('@acme/'), regex('pkg:npm/@acme/.*')]),
        packageExclusionPreview: (v: any) => answeredNames(v.exclusions),
        packagePatternPreview: (v: any) => answeredPatterns(v.patterns),
        setPackageExclusions: (v: any) => answeredNames(v.exclusions, { revision: 'n2' }),
        setPackagePatterns: (v: any) => answeredPatterns(v.patterns, { revision: 'p2' })
    }
    query.mockImplementation(serve)
    mutate.mockImplementation(serve)
    fire.mockResolvedValue({ isConfirmed: true })
    focus = vi.spyOn(HTMLElement.prototype, 'focus')
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    document.body.innerHTML = ''
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire]) m.mockReset()
})

describe('on the card', () => {
    it('counts the entries of both kinds, and does not ask for numbers that it does not show', async () => {
        const w = await show()
        expect(w.find('[data-testid="package-exclusions-count"]').text()).toBe('(3 entries)')
        expect(sent('packagePatterns')).toEqual([{ org: 'o', counted: false }])
    })

    it('entries by package URL that cannot be read: the card says so, gives no number, and the window does not open', async () => {
        answers.packagePatterns = new Error('down')
        const w = await open()
        expect(textsOf('package-exclusions-load-error')).toEqual(['Could not load the package exclusions.'])
        expect(w.find('[data-testid="package-exclusions-count"]').exists()).toBe(false)
        expect(isOpen()).toBe(false)
    })
})

describe('the open window', () => {
    it('has a part with a heading for each kind, and every entry says where it acts', async () => {
        const w = await open()
        expect(textsOf('exclusions-part')).toEqual(['Entries by namespace or name, for the internal Dependency-Track',
            'Entries by package URL, for enrichment, registry hashes and license violations'])
        expect(textsOf('exclusion-acts-on')).toEqual(['Internal Dependency-Track: not looked up outside'])
        expect(boxes(w)).toEqual([['Enrichment: not sent to the enrichment service', true, false], ['Registry hashes: not looked up at the package registry', true, false]])
        // a regular expression has one place, so there is nothing to tick
        expect(textsOf('pattern-acts-on', rows()[1])).toEqual(['License violations: not reported'])
        expect(textsOf('pattern-hint')).toEqual(['Letter case is ignored.', 'The whole package URL has to match.'])
        expect(sent('packagePatterns').at(-1)).toEqual({ org: 'o', counted: true })
        expect(inWindow('add-exclusion')[0].getAttribute('aria-label')).toBe('Add entry by namespace or name')
        expect(inWindow('add-pattern')[0].getAttribute('aria-label')).toBe('Add entry by package URL')
    })

    it('a value is text, never markup', async () => {
        const hostile = '<img src=x onerror=alert(1)>'
        answers.packagePatterns = answeredPatterns([{ ...text(hostile), missingScopeSpelling: hostile }])
        await open({ editable: false })
        expect(textsOf('pattern-text')).toEqual([`package URL contains "${hostile}"`])
        expect(textsOf('pattern-warning')[0]).toContain(hostile)
        expect(document.body.querySelector('img')).toBeNull()
    })

    it('a member reads both kinds and has no control', async () => {
        await open({ editable: false })
        expect(textsOf('pattern-text')).toEqual(['package URL contains "@acme/"', 'package URL matches the regular expression "pkg:npm/@acme/.*"'])
        expect(textsOf('pattern-acts-on')).toEqual(['Enrichment: not sent to the enrichment service', 'Registry hashes: not looked up at the package registry',
            'License violations: not reported'])
        for (const id of ['add-pattern', 'remove-pattern', 'pattern-value', 'pattern-kind', 'pattern-effect', 'exclusion-proposals', 'save-exclusions']) expect(inWindow(id), id).toEqual([])
    })

    it.each(['NOT_SET_UP', 'NOT_READ'])('%s: the box for enrichment cannot be changed, and a new entry does not have it', async enrichment => {
        answers.packagePatterns = answeredPatterns([text('@acme/', [HASHES])], { enrichment })
        const w = await open()
        expect(textsOf('pattern-state')).toHaveLength(1)
        await press('add-pattern')
        expect(boxes(w).map(b => b.slice(1))).toEqual([[false, true], [true, false], [false, true], [true, false]])
    })

    it('an edition without registry hash lookups does not offer them, unless an entry has them', async () => {
        answers.packagePatterns = answeredPatterns([text('@acme/', [ENRICHMENT])], { registryHashesOn: false })
        const w = await open({ hasRegistryHashes: false })
        expect(boxes(w)).toHaveLength(1)
        expect(textsOf('exclusions-part')[1]).toBe('Entries by package URL, for enrichment and license violations')
        expect(textsOf('pattern-state')).toEqual([])
        expect(textsOf('pattern-note').join()).not.toContain('Registry hash')
        mounted.splice(0).forEach(m => m.unmount())
        answers.packagePatterns = answeredPatterns([text('@acme/', [HASHES])])
        expect(boxes(await open({ hasRegistryHashes: false }))).toHaveLength(2)
    })
})

describe('a change', () => {
    it('of the entries by package URL sends those alone, each place as it is ticked, and a regular expression to the character', async () => {
        const w = await open()
        expect(inWindow('save-exclusions')[0].hasAttribute('disabled')).toBe(true)
        await tick(w, 1, false)
        await press('add-pattern')
        await typePattern(w, 2, ' %40acme/ ')
        await press('add-pattern')
        await compareBy(w, 3, 'REGEX')
        await typePattern(w, 3, 'pkg:npm/\\D+ ')
        await press('save-exclusions')
        const now = [text('@acme/', [ENRICHMENT]), regex('pkg:npm/@acme/.*'), text('%40acme/'), regex('pkg:npm/\\D+ ')]
        expect(sent('packagePatternPreview')).toEqual([{ org: 'o', patterns: now }])
        expect(sent('setPackagePatterns')).toEqual([{ org: 'o', revision: 'p1', patterns: now }])
        expect([...sent('packageExclusionPreview'), ...sent('setPackageExclusions')]).toEqual([])
        expect(isOpen()).toBe(false)
        expect(w.find('[data-testid="package-exclusions-count"]').text()).toBe('(5 entries)')
    })

    it('of the entries by namespace or name sends those alone', async () => {
        const w = await open()
        await typeName(w, 0, '@beta')
        await press('save-exclusions')
        expect(sent('setPackageExclusions')).toEqual([{ org: 'o', revision: 'n1', exclusions: [name('@beta')] }])
        expect([...sent('packagePatternPreview'), ...sent('setPackagePatterns')]).toEqual([])
    })

    it('of both is asked about once, and the entries by package URL are saved first', async () => {
        const w = await open()
        await typeName(w, 0, '@beta')
        await press('remove-pattern', 0)
        await press('save-exclusions')
        expect(fire).toHaveBeenCalledTimes(1)
        const asked = fire.mock.calls[0][0]
        expect(asked).not.toHaveProperty('html')
        expect(asked.text).toContain('Removed: package URL contains "@acme/". It acted on enrichment and registry hash lookups.')
        expect(asked.text).toContain('Removed: namespace "@acme".')
        expect(asked.text.match(/This cannot be undone\./g)).toHaveLength(2)
        expect(calls().map(operation).filter(op => op.startsWith('set'))).toEqual(['setPackagePatterns', 'setPackageExclusions'])
    })

    it('that is not confirmed stays typed, with the numbers of the list as it would be', async () => {
        fire.mockResolvedValue({ isConfirmed: false })
        answers.packagePatternPreview = (v: any) => answeredPatterns(v.patterns.map((p: any) => ({ ...p, matchesEverything: p.value === '.*' })))
        const w = await open()
        await press('add-pattern')
        await compareBy(w, 2, 'REGEX')
        await typePattern(w, 2, '.*')
        expect(textsOf('pattern-matches', rows()[2])).toEqual([])
        await press('save-exclusions')
        expect(mutate).not.toHaveBeenCalled()
        expect(textsOf('pattern-warning', rows()[2])).toEqual(['This entry matches every package. It can hide all license violations.'])
        expect(textsOf('pattern-matches', rows()[2])).toEqual(['License violations: matches 2 of 40 packages in the package URLs ReARM has stored.'])
    })

    it('another comparison starts with what can be switched on for it', async () => {
        const w = await open()
        await compareBy(w, 0, 'REGEX')
        expect(boxes(w)).toEqual([])
        await compareBy(w, 1, 'SUBSTRING')
        expect(boxes(w).map(b => b[1])).toEqual([true, true])
    })

    it('puts the focus on the first field of a new entry, back on Save after the question, and on the button of the card at the end', async () => {
        const w = await open()
        await press('add-pattern')
        expect(inWindow('pattern-kind', rows()[2])[0].contains(focused())).toBe(true)
        await typePattern(w, 2, '%40acme/')
        fire.mockResolvedValue({ isConfirmed: false })
        await press('save-exclusions')
        expect(fire.mock.calls[0][0].returnFocus).toBe(false)
        expect(focused()).toBe(inWindow('save-exclusions')[0])
        await press('close-exclusions')
        expect(focused()).toBe(inWindow('open-package-exclusions')[0])
    })
})

describe('a refusal', () => {
    it('stands at the entry by package URL it names, until that is changed', async () => {
        const w = await open()
        await press('add-pattern')
        await typePattern(w, 2, '@acme/')
        answers.packagePatternPreview = new Error('Entry 3: This text is in the list twice.')
        await press('save-exclusions')
        expect(rows().map(r => textsOf('pattern-refusal', r))).toEqual([[], [], ['This text is in the list twice.']])
        expect(inWindow('save-error')).toEqual([])
        expect(fire).not.toHaveBeenCalled()
        await typePattern(w, 2, '%40acme/')
        expect(inWindow('pattern-refusal')).toEqual([])
    })

    it('stays with its entry when one before it is removed', async () => {
        const w = await open()
        await typePattern(w, 1, '(')
        answers.packagePatternPreview = new Error('Entry 2: The pattern is not valid.')
        await press('save-exclusions')
        await press('remove-pattern', 0)
        expect(rows().map(r => textsOf('pattern-refusal', r))).toEqual([['The pattern is not valid.']])
    })

    it('of each kind is shown when both are refused', async () => {
        const w = await open()
        await typeName(w, 0, '@acme/')
        await typePattern(w, 1, '(')
        answers.packageExclusionPreview = new Error('A namespace is typed without the slash at its end: @acme, not @acme/.')
        answers.packagePatternPreview = new Error('Entry 2: The pattern is not valid.')
        await press('save-exclusions')
        expect(textsOf('exclusion-refusal')).toEqual(['A namespace is typed without the slash at its end: @acme, not @acme/.'])
        expect(textsOf('pattern-refusal')).toEqual(['The pattern is not valid.'])
    })

    it('of the second save says that the first was made, and a further Save sends the second alone', async () => {
        const w = await open()
        await typeName(w, 0, '@beta')
        await press('remove-pattern', 0)
        answers.setPackageExclusions = new Error(STALE)
        await press('save-exclusions')
        expect(textsOf('save-error')[0]).toContain(`The entries by package URL were saved. The entries by namespace or name were not: ${STALE}`)
        expect(inWindow('reload-exclusions')).toHaveLength(1)
        expect(rows()).toHaveLength(1)
        await press('save-exclusions')
        expect(sent('setPackagePatterns')).toHaveLength(1)
        expect(sent('setPackageExclusions')).toHaveLength(2)
    })

    it('of the first save sends nothing of the second', async () => {
        const w = await open()
        await typeName(w, 0, '@beta')
        await press('remove-pattern', 0)
        answers.setPackagePatterns = new Error(STALE)
        await press('save-exclusions')
        expect(textsOf('save-error')[0]).toContain(STALE)
        expect(sent('setPackageExclusions')).toEqual([])
        expect(isOpen()).toBe(true)
    })

    it('is brought into view, and the window does not build its content anew before the question', async () => {
        const into = vi.spyOn(HTMLElement.prototype, 'scrollIntoView').mockImplementation(() => undefined)
        const w = await open()
        const modal = w.findComponent(NModal)
        const traps: boolean[] = []
        const look = (answer: () => any) => async () => { await nextTick(); traps.push(modal.props('trapFocus') as boolean); return answer() }
        await typePattern(w, 1, '(')
        answers.packagePatternPreview = look(() => new Error('Entry 2: The pattern is not valid.'))
        await press('save-exclusions')
        expect(traps).toEqual([true])
        expect(into.mock.contexts.map((e: any) => e.dataset.testid)).toEqual(['pattern-refusal'])

        // after the question the content opens anew, and the refusal is somewhere else than when it came
        answers.packagePatternPreview = (v: any) => answeredPatterns(v.patterns)
        fire.mockImplementation(look(() => ({ isConfirmed: true })))
        answers.setPackagePatterns = look(() => new Error(STALE))
        await press('save-exclusions')
        expect(traps).toEqual([true, false, true])
        into.mockClear()
        modal.vm.$emit('after-enter')
        await flushPromises()
        expect(into.mock.contexts.map((e: any) => e.dataset.testid)).toEqual(['save-error'])
    })

    it('that leaves open what is stored offers to read the list again', async () => {
        await open()
        await press('remove-pattern', 0)
        answers.setPackagePatterns = new Error(UNKNOWN)
        answers.packagePatterns = answeredPatterns([], { revision: 'p9' })
        await press('save-exclusions')
        expect(textsOf('save-error')[0]).toContain(UNKNOWN)
        expect(rows()).toHaveLength(1)
        await press('reload-exclusions')
        expect(inWindow('save-error')).toEqual([])
        expect(textsOf('no-patterns')).toEqual(['No entries by package URL.'])
    })
})

describe('the proposals', () => {
    const HOSTILE = '<img src=x onerror=alert(1)>'
    const proposal = (value: string, more = {}) => ({ field: 'NAMESPACE', match: 'EXACT', value, ownCount: 1, matchCount: 7,
        components: [{ uuid: 'c1', name: HOSTILE, type: 'COMPONENT' }], ...more })

    it('are worked out on request only, and name the components as text, each in a page of its own', async () => {
        answers.packageExclusionProposals = { state: 'COUNTED', proposals: [proposal('@beta', { ownCount: 12, components: [{ uuid: 'c1', name: HOSTILE, type: 'COMPONENT' },
            { uuid: 'p1', name: 'Shop', type: 'PRODUCT' }] })] }
        await open()
        expect(sent('packageExclusionProposals')).toEqual([])
        await press('read-proposals')
        expect(textsOf('proposal-entry')).toEqual(['namespace "@beta"'])
        expect(textsOf('proposal')[0]).toContain('Named by 12 of your components and products, matches 7 of your packages.')
        expect(textsOf('proposal')[0]).toContain('Some of them: ')
        expect(textsOf('proposal-component')).toEqual([HOSTILE, 'Shop'])
        expect(document.body.querySelector('img')).toBeNull()
        expect(inWindow('proposal-component').map(a => [JSON.parse(a.dataset.to!), a.getAttribute('target')])).toEqual([
            [{ name: 'ComponentsOfOrg', params: { orguuid: 'o', compuuid: 'c1' } }, '_blank'], [{ name: 'ProductsOfOrg', params: { orguuid: 'o', compuuid: 'p1' } }, '_blank']])
    })

    it('an accepted one is an entry that is not saved, and is not proposed any more', async () => {
        answers.packageExclusionProposals = { state: 'COUNTED', proposals: [proposal('@beta'), proposal('@ACME'), proposal('@gamma')] }
        const w = await open()
        await press('read-proposals')
        // what the window has already, in any case, is not proposed
        expect(textsOf('proposal-entry')).toEqual(['namespace "@beta"', 'namespace "@gamma"'])
        await press('add-proposal')
        expect(textsOf('proposal-entry')).toEqual(['namespace "@gamma"'])
        expect(focused()).toBe(inWindow('add-proposal')[0])
        expect(mutate).not.toHaveBeenCalled()
        expect(inWindow('exclusion')).toHaveLength(2)
        await press('save-exclusions')
        expect(sent('setPackageExclusions')).toEqual([{ org: 'o', revision: 'n1', exclusions: [name('@acme'), name('@beta')] }])
        expect(w.find('[data-testid="package-exclusions-count"]').text()).toBe('(4 entries)')
    })

    it('say when there are none, when they could not be worked out, and when they could not be read', async () => {
        await open()
        for (const [answer, id] of [[{ state: 'COUNTED', proposals: [] }, 'no-proposals'], [{ state: 'NOT_COUNTED', proposals: [] }, 'proposals-not-counted'],
            [new Error('down'), 'proposals-error']] as const) {
            answers.packageExclusionProposals = answer
            await press('read-proposals')
            expect(['no-proposals', 'proposals-not-counted', 'proposals-error'].filter(i => inWindow(i).length)).toEqual([id])
        }
    })

    it('say beforehand that an entry does nothing yet where the list is not applied', async () => {
        answers.packageExclusions = answeredNames([], { dependencyTrackState: 'SHARED' })
        await open()
        expect(inWindow('proposals-not-applied')).toHaveLength(1)
        expect(inWindow('exclusion-proposals')[0].textContent).toContain('It does not mean that the package is private.')
    })
})

it('no part of the window renders markup', () => expect(PackageExclusionsSource).not.toContain('v-html'))
