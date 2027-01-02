// @vitest-environment happy-dom
//
// The package exclusions of an organization: what stands on the card, what the open list says and shows, and how a change is
// checked, confirmed, saved and refused. The backend here knows entries by namespace or name only; PackageExclusionsPatterns.spec.ts
// has one that knows entries by package URL too. The texts, case by case, are in packageExclusions.spec.ts.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NInput, NSelect } from 'naive-ui'
import { exclusionsIntro, exclusionsNotes, exclusionsStateText } from '@/utils/packageExclusions'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
const { default: PackageExclusions } = await import('./PackageExclusions.vue')

const entry = (value: string, matchCount: number | null = 3, more = {}) => ({ field: 'NAMESPACE', match: 'EXACT', value, effects: ['NO_OUTSIDE_LOOKUP'], matchCount, ...more })
const sentEntry = (value: string, more = {}) => ({ field: 'NAMESPACE', match: 'EXACT', value, effects: ['NO_OUTSIDE_LOOKUP'], ...more })
const list = (dependencyTrackState: string, exclusions: any[] = [entry('@acme')], more = {}): any => ({ exclusions, revision: 'r1', dependencyTrackState,
    dependencyTrackAppliedAt: dependencyTrackState === 'APPLIED' ? '2026-12-01T10:00:00Z' : null, packageCount: 40, coveredCount: 3, ...more })
const STATES = ['NOT_ASSIGNED', 'SHARED', 'WAITING', 'IDENTIFYING', 'IDENTIFY_LATE', 'APPLIED']
const STALE = 'The package exclusions changed since this page was opened. Reload the page.'

/** What the server answers; an Error is a refusal. */
let stored: any
let preview: any
let saved: any
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const sent = (name: string) => [...query.mock.calls, ...mutate.mock.calls].map(c => c[0]).filter(o => operation(o) === name).map(o => o.variables)
const answer = (field: string, value: any) => {
    if (value instanceof Error) throw value
    return { data: { [field]: value } }
}

const mounted: VueWrapper[] = []
async function show (props = {}) {
    const w = mount(PackageExclusions, { props: { org: 'o', editable: true, usesInternal: true, ...props }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    return w
}
const inWindow = (id: string) => [...document.body.querySelectorAll<HTMLElement>(`[data-testid="${id}"]`)]
const textsOf = (id: string) => inWindow(id).map(e => e.textContent!.trim())
async function press (id: string, n = 0) {
    inWindow(id)[n].click()
    await flushPromises()
}
async function open (props = {}) {
    const w = await show(props)
    await press('open-package-exclusions')
    return w
}
const rows = () => inWindow('exclusion')
async function type (w: VueWrapper, n: number, value: string) {
    w.findAllComponents(NInput)[n].vm.$emit('update:value', value)
    await flushPromises()
}
async function choose (w: VueWrapper, n: number, which: 0 | 1, value: string) {
    w.findAllComponents(NSelect)[2 * n + which].vm.$emit('update:value', value)
    await flushPromises()
}

beforeEach(() => {
    stored = list('APPLIED')
    preview = undefined
    saved = undefined
    query.mockImplementation(async (o: any) => operation(o) === 'packagePatterns' ? answer('packagePatterns', new Error('Validation error')) : operation(o) === 'packageExclusions' ? answer('packageExclusions', stored)
        : answer('packageExclusionPreview', preview ?? { ...stored, exclusions: o.variables.exclusions.map((e: any) => ({ ...e, matchCount: 3 })), revision: 'of-the-preview' }))
    mutate.mockImplementation(async (o: any) => answer('setPackageExclusions', saved ?? list('WAITING', o.variables.exclusions.map((e: any) => ({ ...e, matchCount: 3 })), { revision: 'r2' })))
    fire.mockResolvedValue({ isConfirmed: true })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    document.body.innerHTML = ''
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire]) m.mockReset()
})

describe('on the card', () => {
    it.each(STATES)('%s: title, number of entries, state and the button, and nothing else', async state => {
        stored = list(state)
        const w = await show()
        expect(w.text().replace(/\s+/g, ' ')).toBe(`Package exclusions (1 entry)${exclusionsStateText(stored, true)}Edit`)
    })

    it('a backend without them: nothing, and no error', async () => {
        stored = new Error('Validation error of type (FieldUndefined): Field \'packageExclusions\' in type \'Query\' is undefined')
        const w = await show()
        expect(w.find('*').exists()).toBe(false)
        expect(console.error).not.toHaveBeenCalled()
    })

    it('a read that fails says so', async () => {
        stored = new Error('down')
        expect((await show()).text()).toContain('Could not load the package exclusions.')
    })

    it('is read again when the page is, and an older answer does not replace a later one', async () => {
        const w = await show({ follows: 0 })
        let late: (v: any) => void = () => undefined
        const others = query.getMockImplementation()!
        let isHeld = false
        query.mockImplementation((o: any) => operation(o) === 'packageExclusions' && !isHeld ? new Promise(resolve => { isHeld = true; late = resolve }) : others(o))
        await w.setProps({ follows: 1 })
        stored = list('WAITING')
        await w.setProps({ follows: 2 })
        await flushPromises()
        late({ data: { packageExclusions: list('SHARED') } })
        await flushPromises()
        expect(w.text()).toContain('not yet on the internal Dependency-Track.')
    })
})

describe('on a shared instance', () => {
    const isWarning = (id: string) => inWindow(id).length === 1 && inWindow(id)[0].classList.contains('n-alert')
    it.each([['with entries', [entry('@acme')], 'The entries are kept.'], ['with an empty list', [], 'An entry by namespace or name made here is kept and does nothing there.']])('%s: a warning on the card and at the top of the open list', async (_name, entries, end) => {
        stored = list('SHARED', entries)
        await open()
        for (const id of ['package-exclusions-state', 'editor-state']) {
            expect(isWarning(id), id).toBe(true)
            const text = textsOf(id)[0]
            expect(text).toContain('Entries by namespace or name are not applied: this organization is on a shared internal Dependency-Track')
            expect(text).toContain('The names of all packages of this organization are still sent to public package registries and, if a Trivy server is configured, to that server.')
            expect(text).toContain('needs an internal Dependency-Track of its own: ask a global administrator.')
            expect(text.endsWith(end)).toBe(true)
        }
        expect(inWindow('package-exclusions-editor')[0].querySelector('[data-testid]')).toBe(inWindow('editor-state')[0])
        expect(inWindow('editor-intro')).toEqual([])
    })

    it.each(STATES.filter(s => s !== 'SHARED'))('%s: no such warning, with entries and with an empty list', async state => {
        for (const entries of [[entry('@acme')], []]) {
            stored = list(state, entries)
            await open()
            for (const id of ['package-exclusions-state', 'editor-state']) expect(isWarning(id), id).toBe(false)
            expect(document.body.textContent).not.toContain('not applied')
            mounted.splice(0).forEach(w => w.unmount())
            document.body.innerHTML = ''
        }
    })
})

describe('the open list', () => {
    it('state, intro, notes, entries and help, in this order, and not what the confirmation says', async () => {
        await open()
        const parts = [...inWindow('package-exclusions-editor')[0].querySelectorAll('[data-testid]')].map(e => e.getAttribute('data-testid'))
        const first = (id: string) => parts.indexOf(id)
        const order = ['editor-state', 'editor-intro', 'editor-note', 'exclusion', 'exclusions-covered', 'add-exclusion', 'exclusions-help'].map(first)
        expect(order).toEqual([...order].sort((a, b) => a - b))
        expect(order).not.toContain(-1)
        expect(textsOf('editor-intro')).toEqual([exclusionsIntro('APPLIED')])
        expect(textsOf('editor-note')).toEqual(exclusionsNotes('APPLIED', false))
        expect(textsOf('exclusions-help')[0]).toContain('Never the host alone: github.com covers nearly every Go module')
        expect(document.body.textContent).not.toContain('After an entry by namespace or name is added')
        // nothing of the other kind, and no headings for one kind alone
        for (const id of ['exclusions-part', 'add-pattern', 'exclusion-acts-on', 'exclusion-proposals']) expect(inWindow(id), id).toEqual([])
    })

    it('shows beside each entry how many packages it matches, a warning for none, and what the list covers', async () => {
        stored = list('APPLIED', [entry('@acme', 3), entry('@beta', 0)])
        await open()
        expect(textsOf('exclusion-matches')).toEqual(['Matches 3 of 40 packages.', 'Matches none of the 40 packages of this organization. Check the field and the '
            + 'spelling, or no such package has been uploaded yet.'])
        expect(inWindow('exclusion-matches').map(e => e.classList.contains('n-alert'))).toEqual([false, true])
        expect(textsOf('exclusions-covered')).toEqual(['The entries by namespace or name cover 3 of the 40 packages of this organization.'])
    })

    it.each([['no packages', 0, 0, []], ['packages that were not counted', null, null, ['Not counted.']]])('with %s', async (_name, matchCount, packageCount, texts) => {
        stored = list('APPLIED', [entry('@acme', matchCount)], { packageCount, coveredCount: packageCount })
        await open()
        expect(textsOf('exclusion-matches')).toEqual(texts)
        expect(inWindow('exclusions-covered')).toEqual([])
    })

    it('is read when it is opened', async () => {
        await show()
        stored = list('APPLIED', [entry('@acme'), entry('@later')])
        await press('open-package-exclusions')
        expect(rows()).toHaveLength(2)
    })

    it('does not open on a list that cannot be read', async () => {
        await show()
        stored = new Error('down')
        await press('open-package-exclusions')
        expect(inWindow('package-exclusions-editor')).toEqual([])
        expect(textsOf('package-exclusions-load-error')).toEqual(['Could not load the package exclusions.'])
    })

    it('a member reads the entries with their numbers, and has no control', async () => {
        stored = list('APPLIED', [entry('com.acme.', 3, { match: 'PREFIX' })])
        await open({ editable: false })
        expect(textsOf('open-package-exclusions')).toEqual(['Show'])
        expect(textsOf('exclusion-text')).toEqual(['namespace beginning with "com.acme."'])
        expect(textsOf('exclusion-matches')).toEqual(['Matches 3 of 40 packages.'])
        for (const id of ['add-exclusion', 'remove-exclusion', 'save-exclusions', 'exclusion-value', 'exclusion-field']) expect(inWindow(id), id).toEqual([])
        await press('close-exclusions')
        expect(inWindow('package-exclusions-editor')).toEqual([])
    })
})

describe('a change of the list', () => {
    it('adds, changes and removes entries, and saves them with the revision that was read', async () => {
        stored = list('APPLIED', [entry('@acme'), entry('@old'), entry('widget', 3, { field: 'NAME' })])
        const w = await open()
        expect(inWindow('save-exclusions')[0].hasAttribute('disabled')).toBe(true)
        await press('remove-exclusion', 1)
        await choose(w, 1, 1, 'PREFIX')
        await press('add-exclusion')
        await type(w, 2, ' git.acme.example/ ')
        await choose(w, 2, 1, 'PREFIX')
        await press('save-exclusions')
        const now = [sentEntry('@acme'), sentEntry('widget', { field: 'NAME', match: 'PREFIX' }), sentEntry('git.acme.example/', { match: 'PREFIX' })]
        expect(sent('packageExclusionPreview')).toEqual([{ org: 'o', exclusions: now }])
        expect(sent('setPackageExclusions')).toEqual([{ org: 'o', revision: 'r1', exclusions: now }])
        // the window is closed, and the card shows what the save answered
        expect(inWindow('package-exclusions-editor')).toEqual([])
        expect(w.text()).toContain('(3 entries)')
        expect(w.text()).toContain('not yet on the internal Dependency-Track.')
    })

    it('without an assigned instance: an entry can be made, and the state says that it is kept and waits', async () => {
        stored = list('NOT_ASSIGNED', [])
        saved = list('NOT_ASSIGNED')
        const w = await open({ usesInternal: false })
        await press('add-exclusion')
        await type(w, 0, '@acme')
        await press('save-exclusions')
        expect(sent('setPackageExclusions')).toHaveLength(1)
        expect(w.text()).toContain('(1 entry)')
        expect(w.text()).toContain('The entries by namespace or name are kept. When one is assigned')
    })

    it('asks with the numbers of the list as it would be; cancelled, nothing is sent and the entries stay with their numbers', async () => {
        const w = await open()
        await press('add-exclusion')
        await type(w, 1, '@beta')
        expect(textsOf('exclusion-matches')).toHaveLength(1)
        expect(inWindow('exclusions-covered')).toEqual([])
        preview = list('APPLIED', [entry('@acme'), entry('@beta', 0)], { packageCount: 41 })
        fire.mockResolvedValue({ isConfirmed: false })
        await press('save-exclusions')
        expect(fire.mock.calls[0][0]).toMatchObject({ titleText: 'Save the package exclusions?', showCancelButton: true, confirmButtonText: 'Yes, save' })
        expect(fire.mock.calls[0][0]).not.toHaveProperty('html')
        const text = fire.mock.calls[0][0].text
        for (const part of ['The entries by namespace or name cover 3 of the 41 packages', 'Matches none of the 41 packages of this organization: namespace "@beta".', 'After an entry by namespace or name is added',
            'After one is removed', 'What was sent before an entry existed stays sent.']) expect(text).toContain(part)
        expect(mutate).not.toHaveBeenCalled()
        expect(rows()).toHaveLength(2)
        expect(textsOf('exclusion-matches')).toHaveLength(2)
        expect(textsOf('exclusions-covered')).toEqual(['The entries by namespace or name cover 3 of the 41 packages of this organization.'])
    })

    it('a refusal stands at the entry it is about until that is corrected', async () => {
        const w = await open()
        await press('add-exclusion')
        await type(w, 1, '@beta/')
        preview = new Error('A namespace is typed without the slash at its end: @acme, not @acme/.')
        await press('save-exclusions')
        expect(rows()[1].querySelector('[data-testid="exclusion-refusal"]')!.textContent).toBe('A namespace is typed without the slash at its end: @acme, not @acme/.')
        expect(inWindow('exclusion-refusal')).toHaveLength(1)
        expect(inWindow('save-error')).toEqual([])
        expect(fire).not.toHaveBeenCalled()
        await type(w, 1, '@beta')
        expect(inWindow('exclusion-refusal')).toEqual([])
    })

    it.each(['At most 100 package exclusions.', 'This list holds entries written by a newer version of ReARM and cannot be changed by this one.'])('a refusal about no entry stands above the list: %s', async text => {
        const w = await open()
        await type(w, 0, '')
        preview = new Error(text)
        await press('save-exclusions')
        expect(textsOf('save-error')).toEqual([text])
        expect(inWindow('exclusion-refusal')).toEqual([])
        expect(inWindow('reload-exclusions')).toEqual([])
        expect(inWindow('save-error')[0].compareDocumentPosition(rows()[0]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    })

    it('a list that somebody else changed: it is read again, and what is typed stays until it is discarded', async () => {
        const w = await open()
        await press('add-exclusion')
        await type(w, 1, '@mine')
        saved = new Error(STALE)
        stored = list('WAITING', [entry('@theirs'), entry('@acme'), entry('@third')], { revision: 'r9' })
        await press('save-exclusions')
        expect(textsOf('save-error')[0]).toContain(STALE)
        expect(sent('packageExclusions')).toHaveLength(3)
        expect(w.text()).toContain('(3 entries)')
        expect(rows()).toHaveLength(2)
        // it was changed from the old list, so it is still refused
        await press('save-exclusions')
        expect(sent('setPackageExclusions').map(v => v.revision)).toEqual(['r1', 'r1'])
        await press('reload-exclusions')
        expect(rows()).toHaveLength(3)
        expect(inWindow('save-error')).toEqual([])
        saved = undefined
        await press('remove-exclusion')
        await press('save-exclusions')
        expect(sent('setPackageExclusions').at(-1)).toMatchObject({ revision: 'r9' })
    })
})
