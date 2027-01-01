// @vitest-environment happy-dom
//
// The license policy of an internal Dependency-Track, by the name of the instance in System Settings and by the
// organization on its integrations page: what the block says for each state and error, the editor and what it sends,
// when it asks first, and how long the block keeps reading.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NDataTable, NModal, NRadioGroup, NSelect } from 'naive-ui'

// A virtual list draws only the rows that fit its height, and nothing has a height here.
vi.hoisted(() => {
    globalThis.ResizeObserver = class {
        constructor (private readonly changed: (entries: any[]) => void) {}
        observe (target: Element) { this.changed([{ target, contentRect: { height: target.classList.contains('v-vl') ? 400 : 40, width: 600 } }]) }
        unobserve () { /* nothing is kept */ }
        disconnect () { /* nothing is kept */ }
    } as any
})

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))

const { default: InternalDtrackLicensePolicy } = await import('./InternalDtrackLicensePolicy.vue')

const AT = '2026-12-01T10:00:00Z'
const HOSTILE = '<img src=x onerror=alert(1)>'
const EMPTY = { instanceName: 'default', revision: null, policy: null, lastError: null, attempts: 0, nextAttemptAt: null, leftoverLicenses: 0, assignment: null }
const GPL = { kind: 'SPDX', value: 'GPL-3.0-only', disposition: 'DENIED' }
const MIT = { kind: 'SPDX', value: 'MIT', disposition: 'ALLOWED' }
const NAMED = { kind: 'NAME', value: 'Custom', disposition: 'DENIED' }
const POLICY = { status: 'ACTIVE', unlistedLicenses: 'IGNORE', entries: [NAMED, GPL, MIT], lastUpdatedDate: AT, syncState: 'IN_EFFECT', appliedAt: AT }
const stored = (policy: any = {}, view: any = {}) => ({ ...EMPTY, revision: 4, policy: { ...POLICY, ...policy }, ...view })

let served: any
let catalogue: any
let instance: any
const mounted: VueWrapper[] = []
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const reads = (name = 'internalDtrackLicensePolicy') => query.mock.calls.filter(c => operation(c[0]) === name).length
const byId = (w: VueWrapper, id: string) => w.find(`[data-testid="${id}"]`)
/** An element of the editor, which is teleported to the body. */
const inModal = (id: string) => new DOMWrapper(document.body.querySelector(`[data-testid="${id}"]`)!)

async function mountBlock (view: any, props: any = { name: 'default' }, slots: any = {}) {
    served = view
    const w = mount(InternalDtrackLicensePolicy, { props, slots, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    return w
}
async function openEditor (view: any, props?: any) {
    const w = await mountBlock(view, props)
    await byId(w, 'edit-license-policy').trigger('click')
    await flushPromises()
    const select = (id: string) => w.findAllComponents(NSelect).find(s => s.attributes('data-testid') === id)!
    const radio = (id: string) => w.findAllComponents(NRadioGroup).find(r => r.attributes('data-testid') === id)!
    return {
        w,
        choose: async (id: string, value: string) => { select(id).vm.$emit('update:value', value); await flushPromises() },
        pick: async (id: string, value: string) => { await radio(id).find(`input[value="${value}"]`).trigger('change'); await flushPromises() },
        options: () => (select('spdx-select').props('options') as any[]).map(o => o.value),
        rows: () => w.findComponent(NDataTable).props('data') as any[],
        press: async (id: string) => { await inModal(id).trigger('click'); await flushPromises() },
        name: async (value: string) => { await inModal('license-name').find('input').setValue(value) }
    }
}
const sent = () => mutate.mock.calls.map(c => [operation(c[0]), c[0].variables])
const isOpen = () => document.body.querySelector('[data-testid="license-policy-editor"]') !== null

beforeEach(() => {
    vi.useFakeTimers()
    catalogue = ['Apache-2.0', 'GPL-3.0-only', 'MIT']
    query.mockImplementation(async (o: any) => {
        const answer = operation(o) === 'spdxLicenseCatalogue' ? catalogue : operation(o) === 'dependencyTrackInstance' ? instance : served
        if (answer instanceof Error) throw answer
        return { data: { [operation(o)]: answer } }
    })
    mutate.mockImplementation(async (o: any) => ({ data: { [operation(o)]: stored({ syncState: 'PENDING', appliedAt: null }, { revision: 5 }) } }))
    fire.mockResolvedValue({ isConfirmed: true })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    document.body.innerHTML = ''
    vi.useRealTimers()
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire]) m.mockReset()
})

describe('the block (UI-10)', () => {
    it('no policy stored: says so and offers Edit', async () => {
        const w = await mountBlock(EMPTY)
        expect(byId(w, 'no-license-policy').text()).toBe('No license policy. Dependency-Track reports license violations only for package rules of type LICENSE.')
        expect(byId(w, 'edit-license-policy').exists()).toBe(true)
        for (const id of ['license-policy-state', 'license-policy-error', 'license-policy-leftover']) expect(byId(w, id).exists(), id).toBe(false)
    })

    it.each([
        ['INSTANCE_NOT_READY', null, /^INSTANCE_NOT_READY\s*The internal Dependency-Track is not ready. The policy is applied when it is. Until it is applied, packages scanned for the first time stay on Scan pending\.$/],
        ['PENDING', null, /^PENDING\s*Saved. It is applied within a minute. Until it is applied, packages scanned for the first time stay on Scan pending\.$/],
        ['FAILED', null, /^FAILED\s*The policy could not be applied yet. ReARM keeps trying. Until it is applied, packages scanned for the first time stay on Scan pending\.$/],
        ['REEVALUATING', AT, /^REEVALUATING\s*Applied. Dependency-Track is checking every component again; violations shown may be out of date.$/],
        ['IN_EFFECT', AT, /^IN_EFFECT\s*In effect since 2026-12-01.*\.$/],
        ['IN_EFFECT', null, /^IN_EFFECT\s*In effect.$/],
        ['A_LATER_STATE', null, /^A_LATER_STATE\s*A_LATER_STATE$/]
    ])('state %s, applied at %s', async (syncState, appliedAt, text) => {
        expect(byId(await mountBlock(stored({ syncState, appliedAt })), 'license-policy-state').text()).toMatch(text)
    })

    it.each(['INSTANCE_NOT_READY', 'PENDING', 'FAILED'])('%s on a shared instance: packages of all its organizations wait', async (syncState) => {
        const ALL = /stay on Scan pending in all organizations on this instance\.$/
        expect(byId(await mountBlock(stored({ syncState }), { name: 'default', shared: true }), 'license-policy-state').text()).toMatch(ALL)
        instance = { assignment: 'ASSIGNED', mode: 'INTERNAL', instanceName: 'default', sharing: 'SHARED', state: 'READY', health: 'HEALTHY' }
        expect(byId(await mountBlock(stored({ syncState }), { org: 'o1' }), 'license-policy-state').text()).toMatch(ALL)
        instance = { ...instance, sharing: 'EXCLUSIVE' }
        expect(byId(await mountBlock(stored({ syncState }), { org: 'o1' }), 'license-policy-state').text()).toMatch(/stay on Scan pending\.$/)
    })

    it('nothing waits for a policy that is applied or not enforced', async () => {
        for (const p of [{ syncState: 'IN_EFFECT' }, { syncState: 'REEVALUATING' }, { syncState: 'PENDING', status: 'INACTIVE' }]) {
            expect(byId(await mountBlock(stored(p), { name: 'default', shared: true }), 'license-policy-state').text()).not.toContain('Scan pending')
        }
    })

    it('says what is stored, also that it is not enforced', async () => {
        expect(byId(await mountBlock(stored()), 'license-policy-summary').text()).toBe('License policy: 2 denied, 1 allowed.')
        expect(byId(await mountBlock(stored({ status: 'INACTIVE' })), 'license-policy-summary').text()).toBe('License policy: not enforced.')
    })

    it('says when it was last changed', async () => {
        expect(byId(await mountBlock(stored()), 'license-policy-changed').text()).toMatch(/^Last changed 2026-12-01.*\.$/)
        expect(byId(await mountBlock(EMPTY), 'license-policy-changed').exists()).toBe(false)
    })

    it('a policy without entries that is not enforced, as an organization leaves it behind, reads as none and keeps its revision', async () => {
        const e = await openEditor(stored({ status: 'INACTIVE', entries: [] }))
        expect(byId(e.w, 'license-policy-summary').text()).toBe('License policy: none.')
        await e.press('save')
        expect(sent()[0][1].policy.expectedRevision).toBe(4)
    })

    const ERRORS = [
        ['UNREACHABLE', 'Dependency-Track did not answer. ReARM keeps trying.'],
        ['UNEXPECTED_RESPONSE', 'Dependency-Track gave an answer ReARM does not expect. ReARM keeps trying; the backend log has the request.'],
        ['POLICY_TOO_LARGE', 'The list is too long for Dependency-Track. Remove entries and save again.'],
        ['LICENSE_UNKNOWN_TO_DTRACK', 'Dependency-Track does not know one of the SPDX licenses of the list. The backend log names it. Remove it and save again.']
    ]
    it.each(ERRORS)('error %s, with attempts and the next attempt', async (lastError, text) => {
        const w = await mountBlock(stored({ syncState: 'FAILED', appliedAt: null }, { lastError, attempts: 21, nextAttemptAt: AT }))
        const shown = byId(w, 'license-policy-error').text()
        expect(shown.startsWith(text)).toBe(true)
        expect(shown).toMatch(/Attempts: 21, next attempt: 2026-12-01/)
    })

    it.each(['IN_EFFECT', 'REEVALUATING'])('an error beside %s is a check that failed', async (syncState) => {
        const w = await mountBlock(stored({ syncState }, { lastError: 'UNREACHABLE', attempts: 1 }))
        expect(byId(w, 'license-policy-error').text()).toContain('The last check failed: Dependency-Track did not answer. ReARM keeps trying.')
    })

    it('names left over licenses only when there are some', async () => {
        expect(byId(await mountBlock(stored({}, { leftoverLicenses: 2 })), 'license-policy-leftover').text()).toBe(
            '2 license name(s) that were removed from the list are still known to Dependency-Track as licenses, because components use '
            + 'them. A component that declares one of them is treated as having a license that is on neither list.')
        expect(byId(await mountBlock(stored()), 'license-policy-leftover').exists()).toBe(false)
    })

    it('an error that is no validation error is shown', async () => {
        const w = await mountBlock(new Error('down'))
        expect(byId(w, 'license-policy-load-error').text()).toBe('Could not load the license policy.')
        expect(byId(w, 'edit-license-policy').exists()).toBe(false)
    })
})

describe('the editor (UI-11)', () => {
    it('adds by id and by name, removes, changes a disposition, and saves the whole policy with the revision it read', async () => {
        const e = await openEditor(stored())
        expect(e.options()).toEqual(['Apache-2.0'])
        await e.choose('spdx-select', 'Apache-2.0')
        await e.choose('spdx-disposition', 'ALLOWED')
        await e.press('add-spdx')
        expect(e.options()).toEqual([])
        await e.name('  My License ')
        await e.press('add-name')
        const table = new DOMWrapper(document.body.querySelector('[data-testid="license-entries"]')!)
        await table.find('[aria-label="Remove Custom"]').trigger('click')
        const mit = table.findAll('tbody tr').findIndex(r => r.text().includes('MIT'))
        await e.w.findComponent(NDataTable).findAllComponents(NSelect)[mit].vm.$emit('update:value', 'DENIED')
        await flushPromises()
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
        expect(sent()).toEqual([['saveInternalDtrackLicensePolicy', { name: 'default', policy: {
            status: 'ACTIVE', unlistedLicenses: 'IGNORE', expectedRevision: 4, entries: [
                { kind: 'NAME', value: 'My License', disposition: 'DENIED' },
                { kind: 'SPDX', value: 'Apache-2.0', disposition: 'ALLOWED' },
                GPL, { ...MIT, disposition: 'DENIED' }] } }]])
        expect(isOpen()).toBe(false)
        expect(byId(e.w, 'license-policy-state').text()).toContain('PENDING')
    })

    it('says how licenses are judged, and an expression with an exception can be added as a name', async () => {
        const e = await openEditor(stored({ entries: [] }))
        const text = inModal('license-policy-editor').text().replace(/\s+/g, ' ')
        for (const said of [
            'Ignore themAlso ignores every component that has no license information.',
            'Report them as violationsComponents without license information are reported too.',
            'A component with a denied license is reported as one violation, not two.',
            'For a license without an SPDX id. Enter the name exactly as the violation shows it.',
            'If a name and an SPDX entry mean the same license and one of them is denied, the license is denied.',
            'An entry for a license does not cover the same license with an exception, such as GPL-2.0-only WITH Classpath-exception-2.0. '
                + 'Add the whole expression as a name.'
        ]) expect(text).toContain(said)
        await e.name('GPL-2.0-only WITH Classpath-exception-2.0')
        await e.press('add-name')
        expect(e.rows()).toEqual([{ kind: 'NAME', value: 'GPL-2.0-only WITH Classpath-exception-2.0', disposition: 'DENIED' }])
    })

    it('a first policy starts not enforced and is saved with no revision', async () => {
        const e = await openEditor(EMPTY)
        await e.press('save')
        expect(sent()[0][1]).toEqual({ name: 'default', policy: { status: 'INACTIVE', unlistedLicenses: 'IGNORE', entries: [], expectedRevision: null } })
    })

    it('starts from what is stored when it opens, and keeps that revision while the page reads on', async () => {
        const w = await mountBlock(stored({ syncState: 'PENDING' }))
        served = stored({ syncState: 'PENDING', entries: [GPL] }, { revision: 7 })
        await byId(w, 'edit-license-policy').trigger('click')
        await flushPromises()
        served = stored({ entries: [] }, { revision: 8 })
        await vi.advanceTimersByTimeAsync(10_000)
        await inModal('save').trigger('click')
        await flushPromises()
        expect(sent()[0][1].policy).toMatchObject({ entries: [GPL], expectedRevision: 7 })
    })

    it('does not add a name twice', async () => {
        const e = await openEditor(stored())
        await e.name('Custom ')
        expect(inModal('name-listed').exists()).toBe(true)
        await e.press('add-name')
        expect(e.rows()).toHaveLength(3)
    })

    it('filters the entries, and removing a filtered one removes that one', async () => {
        const e = await openEditor(stored())
        await inModal('license-entries-filter').find('input').setValue('gpl')
        expect(e.rows().map(r => r.value)).toEqual(['GPL-3.0-only'])
        await e.press('remove-entry')
        await inModal('license-entries-filter').find('input').setValue('')
        expect(e.rows().map(r => r.value)).toEqual(['Custom', 'MIT'])
    })

    it('Cancel sends nothing and drops the edits', async () => {
        const e = await openEditor(stored())
        await e.press('remove-entry')
        await e.press('cancel')
        expect(isOpen()).toBe(false)
        expect(mutate).not.toHaveBeenCalled()
        await byId(e.w, 'edit-license-policy').trigger('click')
        await flushPromises()
        expect(e.rows()).toHaveLength(3)
    })

    it('a catalogue that cannot be read leaves the rest usable', async () => {
        catalogue = new Error('down')
        const e = await openEditor(stored())
        expect(inModal('catalogue-error').text()).toBe('Could not load the SPDX license ids.')
        await e.press('save')
        expect(mutate).toHaveBeenCalledTimes(1)
    })

    it('UI-16: an entry is rendered as text', async () => {
        await openEditor(stored({ entries: [{ ...NAMED, value: HOSTILE }] }))
        expect(inModal('license-policy-editor').text()).toContain(HOSTILE)
        expect(document.body.querySelector('img')).toBeNull()
    })
})

describe('a license list from a file', () => {
    const ALLOWS_ONLY_MIT = { unlistedLicenses: 'FLAG', entries: [MIT] }
    const file = (entries: any[], unlistedLicenses = 'IGNORE') => JSON.stringify({ unlistedLicenses, entries })
    async function importText (text: string, size?: number) {
        const input = inModal('import-file')
        const chosen = new File([text], 'list.json', { type: 'application/json' })
        if (size) Object.defineProperty(chosen, 'size', { value: size })
        Object.defineProperty(input.element, 'files', { value: [chosen], configurable: true })
        await input.trigger('change')
        await flushPromises()
    }
    const summary = () => inModal('import-summary').text()
    const marked = () => [...document.body.querySelectorAll('[data-testid="entry-mark"]')].map(m => m.textContent)

    it('is merged into the draft and sends nothing; the save sends the whole list and none of the marks', async () => {
        const e = await openEditor(stored())
        await importText(file([{ ...GPL, disposition: 'ALLOWED' }, { kind: 'SPDX', value: 'apache-2.0', disposition: 'DENIED' }, NAMED]))
        expect(summary()).toBe('1 added as denied, 0 added as allowed, 1 already on the list, 1 conflicts set to denied, 0 taken as names.')
        expect(marked()).toEqual(['set to denied: list and file differ'])
        expect(mutate).not.toHaveBeenCalled()
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
        expect(sent()[0][1].policy).toEqual({ status: 'ACTIVE', unlistedLicenses: 'IGNORE', expectedRevision: 4,
            entries: [{ kind: 'SPDX', value: 'Apache-2.0', disposition: 'DENIED' }, NAMED, GPL, MIT] })
    })

    it('waits for the license ids, without which it cannot be read', async () => {
        const others = query.getMockImplementation()!
        let answer!: (v: any) => void
        query.mockImplementation((o: any) => operation(o) === 'spdxLicenseCatalogue' ? new Promise(r => { answer = r }) : others(o))
        await openEditor(stored())
        expect(inModal('import-licenses').attributes('disabled')).toBeDefined()
        answer({ data: { spdxLicenseCatalogue: catalogue } })
        await flushPromises()
        expect(inModal('import-licenses').attributes('disabled')).toBeUndefined()
        const input = inModal('import-file').element as HTMLInputElement
        const opened = vi.spyOn(input, 'click').mockImplementation(() => undefined)
        await inModal('import-licenses').trigger('click')
        expect(opened).toHaveBeenCalledTimes(1)
    })

    it('stays closed when the license ids cannot be read', async () => {
        catalogue = new Error('down')
        await openEditor(stored())
        expect(inModal('import-licenses').attributes('disabled')).toBeDefined()
    })

    it.each([['another file', '{"a": 1}', undefined], ['one of more than 1 MiB', file([MIT]), 1024 * 1024 + 1]])('%s changes nothing and says so', async (_name, text, size) => {
        const e = await openEditor(stored())
        await importText(file([NAMED]))
        await importText(text, size)
        expect(inModal('import-error').text()).toBe('This is not a license list file.')
        expect(document.body.querySelector('[data-testid="import-summary"]')).toBeNull()
        expect(e.rows()).toHaveLength(3)
        await importText(file([NAMED]))
        expect(document.body.querySelector('[data-testid="import-error"]')).toBeNull()
    })

    it('its values are text', async () => {
        await openEditor(EMPTY)
        await importText(file([{ kind: 'NAME', value: HOSTILE, disposition: 'ALLOWED' }]))
        expect(inModal('license-policy-editor').text()).toContain(HOSTILE)
        expect(document.body.querySelector('img')).toBeNull()
    })

    it('an enforced list that starts to allow what it reports: named, marked and asked about', async () => {
        const e = await openEditor(stored(ALLOWS_ONLY_MIT))
        await importText(file([MIT, { ...GPL, disposition: 'ALLOWED' }]))
        expect(summary()).toContain('1 added as allowed')
        expect(summary()).toContain('1 license that is reported today will be allowed.')
        expect(marked()).toEqual(['reported today'])
        fire.mockResolvedValue({ isConfirmed: false })
        await e.press('save')
        expect(fire.mock.calls[0][0].text).toBe('This changes the license violations of every organization that uses this Dependency-Track.\n\n'
            + '1 license that is reported today will be allowed.')
        expect(mutate).not.toHaveBeenCalled()
        fire.mockResolvedValue({ isConfirmed: true })
        await e.press('save')
        expect(mutate).toHaveBeenCalledTimes(1)
    })

    it('the same file into an empty list: neither the line nor that question', async () => {
        const e = await openEditor(EMPTY)
        await importText(file([MIT, { ...GPL, disposition: 'ALLOWED' }]))
        expect(summary()).toBe('0 added as denied, 2 added as allowed, 0 already on the list, 0 conflicts set to denied, 0 taken as names.')
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
    })

    it('one that is taken off the list and added by hand is no longer marked, and not asked about', async () => {
        const e = await openEditor(stored(ALLOWS_ONLY_MIT))
        await importText(file([{ ...GPL, disposition: 'ALLOWED' }]))
        await e.press('remove-entry')
        await e.choose('spdx-disposition', 'ALLOWED')
        await e.choose('spdx-select', 'GPL-3.0-only')
        await e.press('add-spdx')
        expect(e.rows()[0]).toMatchObject({ value: 'GPL-3.0-only', disposition: 'ALLOWED' })
        expect(marked()).toEqual([])
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
    })

    it('both questions stand in one confirmation', async () => {
        const e = await openEditor(stored(ALLOWS_ONLY_MIT))
        await importText(file([{ ...GPL, disposition: 'ALLOWED' }]))
        await e.pick('policy-status', 'INACTIVE')
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
        const again = await openEditor(stored({ ...ALLOWS_ONLY_MIT, status: 'INACTIVE' }))
        await importText(file([{ ...GPL, disposition: 'ALLOWED' }]))
        await again.pick('policy-status', 'ACTIVE')
        await again.press('save')
        expect(fire.mock.calls[0][0].text).toContain('Releases can start to fail rules')
        expect(fire.mock.calls[0][0].text).not.toContain('reported today')
    })
})

describe('asking first (UI-12)', () => {
    it('lets go of the focus before it asks, so that the question can be answered from the keyboard', async () => {
        const e = await openEditor(EMPTY)
        await e.pick('policy-status', 'ACTIVE')
        const trap = () => e.w.findComponent(NModal).props('trapFocus')
        expect(trap()).toBe(true)
        let whenAsked: any
        fire.mockImplementation(async () => { whenAsked = trap(); return { isConfirmed: false } })
        await e.press('save')
        expect(whenAsked).toBe(false)
        expect(trap()).toBe(true)
    })

    const TEXT = 'This changes the license violations of every organization that uses this Dependency-Track. Releases can start to '
        + 'fail rules that read the number of license violations. Under \'Report them as violations\', components without license '
        + 'information are reported too.'
    it.each([
        ['activates a stored policy', stored({ status: 'INACTIVE' }), 'policy-status', 'ACTIVE'],
        ['activates a first policy', EMPTY, 'policy-status', 'ACTIVE'],
        ['reports unlisted licenses while active', stored(), 'policy-unlisted', 'FLAG']
    ])('a save that %s asks; cancelling sends nothing and keeps the editor', async (_name, view, control, value) => {
        const e = await openEditor(view)
        await e.pick(control, value)
        fire.mockResolvedValue({ isConfirmed: false })
        await e.press('save')
        expect(fire.mock.calls[0][0]).toMatchObject({ text: TEXT, showCancelButton: true })
        expect(mutate).not.toHaveBeenCalled()
        expect(isOpen()).toBe(true)
        fire.mockResolvedValue({ isConfirmed: true })
        await e.press('save')
        expect(mutate).toHaveBeenCalledTimes(1)
    })

    it.each([
        ['adds a denied entry to an active policy', stored({ unlistedLicenses: 'FLAG' }), undefined, ''],
        ['switches a policy off', stored(), 'policy-status', 'INACTIVE'],
        ['stops reporting unlisted licenses', stored({ unlistedLicenses: 'FLAG' }), 'policy-unlisted', 'IGNORE'],
        ['changes the rule of a policy that is not enforced', stored({ status: 'INACTIVE' }), 'policy-unlisted', 'FLAG']
    ])('a save that %s does not ask', async (_name, view, control, value) => {
        const e = await openEditor(view)
        if (control) await e.pick(control, value)
        await e.name('Another')
        await e.press('add-name')
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
        expect(mutate).toHaveBeenCalledTimes(1)
    })
})

it('UI-13: a refusal is shown as it is and the editor stays open with the edits', async () => {
    const e = await openEditor(stored())
    await e.name('Another')
    await e.press('add-name')
    mutate.mockRejectedValue({ errors: [{ message: 'The license policy was changed in the meantime. Reload it.' }] })
    await e.press('save')
    expect(inModal('save-error').text()).toContain('The license policy was changed in the meantime. Reload it.')
    expect(e.rows()).toHaveLength(4)
    expect(inModal('save').attributes('disabled')).toBeUndefined()
})

it('Edit opens on the newest answer when a read overtakes its own', async () => {
    const w = await mountBlock(stored())
    const answers: any[] = []
    const others = query.getMockImplementation()!
    query.mockImplementation((o: any) => operation(o) === 'internalDtrackLicensePolicy' ? new Promise(resolve => answers.push(resolve)) : others(o))
    await byId(w, 'edit-license-policy').trigger('click')
    await w.setProps({ usedBy: 'SHARED' })
    answers[1]({ data: { internalDtrackLicensePolicy: stored({ entries: [GPL] }, { revision: 7 }) } })
    await flushPromises()
    answers[0]({ data: { internalDtrackLicensePolicy: stored() } })
    await flushPromises()
    await inModal('save').trigger('click')
    await flushPromises()
    expect(sent()[0][1].policy).toMatchObject({ entries: [GPL], expectedRevision: 7 })
})

describe('reading again (UI-14)', () => {
    it.each(['PENDING', 'REEVALUATING', 'INSTANCE_NOT_READY', 'FAILED'])('every 10 seconds in %s, and no longer once in effect', async (syncState) => {
        const w = await mountBlock(stored({ syncState }))
        await vi.advanceTimersByTimeAsync(9_999)
        expect(reads()).toBe(1)
        await vi.advanceTimersByTimeAsync(1)
        expect(reads()).toBe(2)
        served = stored()
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'license-policy-state').text()).toContain('IN_EFFECT')
        await vi.advanceTimersByTimeAsync(60_000)
        expect(reads()).toBe(3)
    })

    it.each([['in effect', stored()], ['nothing is stored', EMPTY]])('not while %s', async (_name, view) => {
        await mountBlock(view)
        await vi.advanceTimersByTimeAsync(60_000)
        expect(reads()).toBe(1)
    })

    it('goes on after a read that failed, with the last answer still shown', async () => {
        const w = await mountBlock(stored({ syncState: 'PENDING' }))
        served = new Error('down')
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'license-policy-load-error').exists()).toBe(true)
        expect(byId(w, 'license-policy-state').text()).toContain('PENDING')
        served = stored()
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'license-policy-load-error').exists()).toBe(false)
    })

    it('after a save, and an answer read before the save does not replace it', async () => {
        const e = await openEditor(stored({ syncState: 'PENDING' }))
        let late: (v: any) => void = () => undefined
        query.mockImplementationOnce(() => new Promise(resolve => { late = resolve }))
        await vi.advanceTimersByTimeAsync(10_000)
        mutate.mockResolvedValue({ data: { saveInternalDtrackLicensePolicy: stored({ syncState: 'PENDING', entries: [] }, { revision: 5 }) } })
        await e.press('save')
        late({ data: { internalDtrackLicensePolicy: stored() } })
        await flushPromises()
        expect(byId(e.w, 'license-policy-summary').text()).toBe('License policy: 0 denied, 0 allowed.')
        const before = reads()
        await vi.advanceTimersByTimeAsync(10_000)
        expect(reads()).toBe(before + 1)
    })

    it('stops when the page is left, also with a read on its way', async () => {
        const w = await mountBlock(stored({ syncState: 'PENDING' }))
        w.unmount()
        await vi.advanceTimersByTimeAsync(30_000)
        expect(reads()).toBe(1)
        served = stored({ syncState: 'PENDING' })
        const early = mount(InternalDtrackLicensePolicy, { props: { name: 'default' } })
        early.unmount()
        await vi.advanceTimersByTimeAsync(30_000)
        expect(reads()).toBe(2)
    })
})

describe('for the administrators of an organization', () => {
    const ORG = '11111111-1111-4111-8111-111111111111'
    // longer than a JavaScript number is exact
    const ASSIGNMENT = '1798272000123456789'
    const CHANGED = 'The Dependency-Track assignment of this organization changed since this page was opened. Reload the page.'
    const REST = ' Releases can start to fail rules that read the number of license violations. Under \'Report them as violations\', components '
        + 'without license information are reported too.'
    const ONE = 'This changes the license violations of the organization that uses this Dependency-Track.' + REST
    const EVERY = 'This changes the license violations of every organization that uses this Dependency-Track.' + REST
    const UNASSIGNED = { assignment: 'UNASSIGNED', mode: 'NONE', instanceName: null, sharing: null, state: null, health: null }
    const LATER = ' For this organization it takes effect when it uses the internal Dependency-Track.'
    const own = (policy: any = {}, view: any = {}) => stored(policy, { assignment: ASSIGNMENT, ...view })
    const ofOrg = { org: ORG }
    const instanceReads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackInstance').map(c => c[0].variables)
    const operations = () => [...query.mock.calls, ...mutate.mock.calls].map(c => operation(c[0]))
    const variables = () => [...query.mock.calls, ...mutate.mock.calls].map(c => c[0].variables)
    beforeEach(() => { instance = { assignment: 'ASSIGNED', mode: 'INTERNAL', instanceName: 'default', sharing: 'EXCLUSIVE', state: 'READY', health: 'REACHABLE' } })

    it.each(['EXCLUSIVE', 'SHARED'])('%s: reads and saves by the organization, sends the assignment back as it was read, and never names the instance', async (sharing) => {
        instance = { ...instance, sharing }
        const e = await openEditor(own(), ofOrg)
        await e.press('remove-entry')
        await e.press('save')
        expect(fire).not.toHaveBeenCalled()
        expect(sent()).toEqual([['saveDependencyTrackLicensePolicy', { org: ORG, assignment: ASSIGNMENT, policy: {
            status: 'ACTIVE', unlistedLicenses: 'IGNORE', expectedRevision: 4, entries: [GPL, MIT] } }]])
        expect(new Set(operations())).toEqual(new Set(['dependencyTrackLicensePolicyForAdmin', 'dependencyTrackInstance', 'spdxLicenseCatalogue', 'saveDependencyTrackLicensePolicy']))
        expect(JSON.stringify(variables())).not.toContain('default')
        expect(isOpen()).toBe(false)
        expect(byId(e.w, 'license-policy-state').text()).toContain('PENDING')
    })

    it('the editor of a shared instance says that others are concerned and can change the policy too', async () => {
        instance = { ...instance, sharing: 'SHARED' }
        await openEditor(own(), ofOrg)
        expect(inModal('shared-policy').text()).toBe('This Dependency-Track is shared. The policy applies to every organization that uses it, and '
            + 'administrators of other organizations can change it too.')
    })

    it('that of an exclusive one does not', async () => {
        await openEditor(own(), ofOrg)
        expect(document.body.querySelector('[data-testid="shared-policy"]')).toBeNull()
    })

    it.each([
        ['exclusive', 'EXCLUSIVE', 'INTERNAL', ONE],
        ['shared', 'SHARED', 'INTERNAL', EVERY],
        ['exclusive, not used yet', 'EXCLUSIVE', 'EXTERNAL', ONE + LATER],
        ['shared, not used yet', 'SHARED', 'EXTERNAL', EVERY + LATER],
        ['used by an organization that has not chosen it', 'EXCLUSIVE', 'NONE', ONE + LATER]
    ])('asks by how the instance is used now, not when the editor was opened: %s', async (_name, sharing, mode, text) => {
        instance = { ...instance, sharing: sharing === 'SHARED' ? 'EXCLUSIVE' : 'SHARED' }
        const e = await openEditor(own({ status: 'INACTIVE' }), ofOrg)
        instance = { ...instance, sharing, mode }
        const before = instanceReads().length
        fire.mockResolvedValue({ isConfirmed: false })
        await e.pick('policy-status', 'ACTIVE')
        await e.press('save')
        expect(fire.mock.calls.map(c => c[0].text)).toEqual([text])
        expect(instanceReads().slice(before)).toEqual([{ org: ORG }])
        expect(mutate).not.toHaveBeenCalled()
        expect(isOpen()).toBe(true)
    })

    it.each([
        ['cannot be read', () => new Error('down'), 'down'],
        ['is gone', () => ({ assignment: 'UNASSIGNED', mode: 'NONE', sharing: null }), 'This organization does not use an internal Dependency-Track.']
    ])('when the instance %s it shows that and asks nothing', async (_name, answer, text) => {
        const e = await openEditor(own({ status: 'INACTIVE' }), ofOrg)
        instance = answer()
        await e.pick('policy-status', 'ACTIVE')
        await e.press('save')
        expect(inModal('save-error').text()).toBe(text)
        expect(fire).not.toHaveBeenCalled()
        expect(mutate).not.toHaveBeenCalled()
        expect(e.rows()).toHaveLength(3)
    })

    describe('what the editor says is true of the instance it shows', () => {
        const says = () => document.body.querySelector('[data-testid="shared-policy"]') !== null
        const title = () => document.body.querySelector('.n-card-header__main')!.textContent
        const SECOND = { instanceName: 'second', sharing: 'SHARED' }
        const press = async (w: VueWrapper, id = 'edit-license-policy') => { await byId(w, id).trigger('click'); await flushPromises() }
        /** The next answers of these two operations are given by hand, in any order. */
        function byHand () {
            const others = query.getMockImplementation()!
            const waiting: any[] = []
            query.mockImplementation((o: any) => operation(o) === 'spdxLicenseCatalogue' ? others(o)
                : new Promise((resolve, reject) => waiting.push({ name: operation(o), resolve, reject })))
            return async (from: number, policy: any, used: any) => {
                for (const x of waiting.slice(from, from + 2)) {
                    if (policy instanceof Error) x.reject(policy)
                    else x.resolve({ data: { [x.name]: x.name === 'dependencyTrackInstance' ? used : policy } })
                }
                await flushPromises()
            }
        }

        it.each([['EXCLUSIVE', 'SHARED'], ['SHARED', 'EXCLUSIVE']])('%s when the page was opened, %s when Edit is pressed', async (then, now) => {
            instance = { ...instance, sharing: then }
            const w = await mountBlock(own(), ofOrg)
            instance = { ...instance, sharing: now }
            await press(w)
            expect(isOpen()).toBe(true)
            expect(says()).toBe(now === 'SHARED')
            expect(w.emitted('instance')!.at(-1)).toEqual([instance])
            expect(w.emitted('outdated')).toBeUndefined()
        })

        it.each([['EXCLUSIVE', 'SHARED'], ['SHARED', 'EXCLUSIVE']])('from an %s to a %s instance between the refusal and the reload', async (then, now) => {
            instance = { ...instance, sharing: then }
            const e = await openEditor(own(), ofOrg)
            mutate.mockRejectedValueOnce({ errors: [{ message: CHANGED }] })
            await e.press('save')
            instance = { ...instance, instanceName: 'second', sharing: now }
            served = own({}, { instanceName: 'second', assignment: '42' })
            await e.press('reload-policy')
            expect(title()).toBe('License policy of second')
            expect(says()).toBe(now === 'SHARED')
            expect(e.w.emitted('instance')!.at(-1)).toEqual([instance])
            // the page around it can only be read anew when the editor is closed
            expect(e.w.emitted('outdated')).toBeUndefined()
            await e.press('cancel')
            expect(e.w.emitted('outdated')).toHaveLength(1)
        })

        it('an unassignment before the reload closes the editor and tells the page', async () => {
            const e = await openEditor(own(), ofOrg)
            mutate.mockRejectedValueOnce({ errors: [{ message: 'This organization does not use an internal Dependency-Track.' }] })
            await e.press('save')
            served = null
            instance = UNASSIGNED
            await e.press('reload-policy')
            expect(isOpen()).toBe(false)
            expect(e.w.emitted('outdated')).toHaveLength(1)
        })

        it.each([['fails', () => new Error('down')], ['does not say it', () => ({ ...instance, sharing: null })]])(
            'when the read of how the instance is used %s, the editor does not open, and says why', async (_name, answer) => {
                const w = await mountBlock(own(), ofOrg)
                const before = instance
                instance = answer()
                await press(w)
                expect(isOpen()).toBe(false)
                expect(byId(w, 'license-policy-load-error').text()).toBe('Could not load the license policy.')
                instance = before
                await press(w)
                expect(isOpen()).toBe(true)
                expect(byId(w, 'license-policy-load-error').exists()).toBe(false)
            })

        it('a reload that cannot read it keeps the editor and what was typed', async () => {
            const e = await openEditor(own(), ofOrg)
            await e.press('remove-entry')
            mutate.mockRejectedValueOnce({ errors: [{ message: CHANGED }] })
            await e.press('save')
            instance = new Error('down')
            await e.press('reload-policy')
            expect(inModal('reload-error').text()).toBe('Could not load the license policy.')
            expect(e.rows()).toHaveLength(2)
        })

        it.each([[0, 1], [1, 0]])('a move between the two reads: both are read again (%i, %i)', async (oldPolicy, oldInstance) => {
            const w = await mountBlock(own(), ofOrg)
            const moved = { ...instance, ...SECOND }
            const movedPolicy = own({ entries: [GPL] }, { instanceName: 'second' })
            const answer = byHand()
            await press(w)
            await answer(0, oldPolicy ? own() : movedPolicy, oldInstance ? instance : moved)
            expect(isOpen()).toBe(false)
            await answer(2, movedPolicy, moved)
            expect(title()).toBe('License policy of second')
            expect(says()).toBe(true)
            expect(byId(w, 'license-policy-summary').text()).toBe('License policy: 1 denied, 0 allowed.')
        })

        it('two answers that never belong together end in the error', async () => {
            const w = await mountBlock(own(), ofOrg)
            instance = { ...instance, ...SECOND }
            const before = instanceReads().length
            await press(w)
            expect(isOpen()).toBe(false)
            expect(byId(w, 'license-policy-load-error').exists()).toBe(true)
            expect(instanceReads().length - before).toBe(3)
        })

        it.each([['an answer', () => own({ entries: [] })], ['a failure', () => new Error('down')]])('%s that a later answer overtook changes nothing', async (_name, late) => {
            const w = await mountBlock(own({ syncState: 'PENDING' }), ofOrg)
            const answer = byHand()
            await vi.advanceTimersByTimeAsync(10_000)
            await press(w)
            const now = { ...instance, ...SECOND }
            await answer(2, own({}, { instanceName: 'second' }), now)
            await answer(0, late(), instance)
            expect(byId(w, 'license-policy-load-error').exists()).toBe(false)
            expect(title()).toBe('License policy of second')
            expect(says()).toBe(true)
            expect(byId(w, 'license-policy-summary').text()).toBe('License policy: 2 denied, 1 allowed.')
            expect(w.emitted('instance')!.at(-1)).toEqual([now])
        })

        it('an open editor follows a change of its own instance, and not one of another', async () => {
            const e = await openEditor(own({ syncState: 'PENDING' }), ofOrg)
            instance = { ...instance, sharing: 'SHARED' }
            await vi.advanceTimersByTimeAsync(10_000)
            expect(says()).toBe(true)
            instance = { ...instance, instanceName: 'second', sharing: 'EXCLUSIVE' }
            served = own({ syncState: 'PENDING' }, { instanceName: 'second' })
            await vi.advanceTimersByTimeAsync(10_000)
            expect(title()).toBe('License policy of default')
            expect(says()).toBe(true)
            expect(e.w.emitted('instance')!.at(-1)).toEqual([instance])
        })

        it.each([['moved', () => { instance = { ...instance, ...SECOND }; served = own({}, { instanceName: 'second' }) }],
            ['unassigned', () => { instance = UNASSIGNED; served = null }],
            ['using the instance now', () => { instance = { ...instance, mode: 'EXTERNAL' } }]])(
            'the page is told once when a read finds the organization %s', async (_name, change) => {
                const w = await mountBlock(own({ syncState: 'PENDING' }), ofOrg)
                expect(w.emitted('outdated')).toBeUndefined()
                change()
                await vi.advanceTimersByTimeAsync(10_000)
                expect(w.emitted('outdated')).toHaveLength(1)
                await vi.advanceTimersByTimeAsync(30_000)
                expect(w.emitted('outdated')).toHaveLength(1)
            })
    })

    it('by the name of an instance nothing is asked about an organization', async () => {
        await openEditor(stored())
        expect(instanceReads()).toEqual([])
        expect(document.body.querySelector('[data-testid="shared-policy"]')).toBeNull()
    })

    describe('a refused save', () => {
        async function refusedSave (message: string) {
            const e = await openEditor(own(), ofOrg)
            await e.name('Another')
            await e.press('add-name')
            mutate.mockRejectedValueOnce({ errors: [{ message }] })
            const before = reads('dependencyTrackLicensePolicyForAdmin')
            served = own({ entries: [GPL] }, { revision: 9, assignment: '42' })
            await e.press('save')
            return { e, before }
        }

        it.each([CHANGED, 'The license policy was changed in the meantime. Reload it.', 'This organization does not use an internal Dependency-Track.'])(
            '"%s" is shown as it is, what was typed stays, and nothing is read again by itself', async (message) => {
                const { e, before } = await refusedSave(message)
                await vi.advanceTimersByTimeAsync(60_000)
                expect(inModal('save-error').text()).toContain(message)
                expect(e.rows().map(r => r.value)).toEqual(['Another', 'Custom', 'GPL-3.0-only', 'MIT'])
                expect(reads('dependencyTrackLicensePolicyForAdmin')).toBe(before)
            })

        it('the reload it offers starts again from what is stored, with its revision and assignment', async () => {
            const { e } = await refusedSave(CHANGED)
            await e.press('reload-policy')
            expect(e.rows().map(r => r.value)).toEqual(['GPL-3.0-only'])
            expect(document.body.querySelector('[data-testid="save-error"]')).toBeNull()
            await e.press('save')
            expect(sent()[1][1]).toMatchObject({ assignment: '42', policy: { expectedRevision: 9 } })
        })

        it('a reload that fails says so and keeps what was typed', async () => {
            const { e } = await refusedSave(CHANGED)
            served = new Error('down')
            await e.press('reload-policy')
            expect(inModal('reload-error').text()).toBe('Could not load the license policy.')
            expect(e.rows()).toHaveLength(4)
        })

        it('an editor that is closed while it reloads stays closed', async () => {
            const { e } = await refusedSave(CHANGED)
            let answer: (v: any) => void = () => undefined
            query.mockImplementationOnce(() => new Promise(resolve => { answer = resolve }))
            await e.press('reload-policy')
            await e.press('cancel')
            answer({ data: { dependencyTrackLicensePolicyForAdmin: served } })
            await flushPromises()
            expect(isOpen()).toBe(false)
        })
    })

    it('a later read that finds no instance does not take away what was typed', async () => {
        const e = await openEditor(own({ syncState: 'PENDING' }), ofOrg)
        await e.name('Another')
        await e.press('add-name')
        served = null
        instance = UNASSIGNED
        await vi.advanceTimersByTimeAsync(10_000)
        expect(isOpen()).toBe(true)
        expect(e.rows()).toHaveLength(4)
        await e.press('cancel')
        expect(e.w.find('[data-testid="license-policy"]').exists()).toBe(false)
    })

    it.each([['is refused', new Error('Validation error')], ['fails', new Error('down')], ['finds no instance', null]])(
        'a first read that %s shows the slot, no error and no editor', async (_name, answer) => {
            if (!answer) instance = UNASSIGNED
            const w = await mountBlock(answer, ofOrg, { default: '<i>read only</i>' })
            expect(w.html()).toContain('<i>read only</i>')
            expect(byId(w, 'license-policy').exists()).toBe(false)
        })

    it('before the organization uses the instance, the state is followed by when the list applies', async () => {
        instance = { ...instance, mode: 'EXTERNAL' }
        const w = await mountBlock(own(), ofOrg)
        expect(w.text().replace(/\s+/g, ' ')).toMatch(/In effect since [^.]*\. ?This list applies when the organization uses the internal Dependency-Track\. Until then its external Dependency-Track decides\./)
        instance = { ...instance, mode: 'NONE' }
        expect(byId(await mountBlock(own(), ofOrg), 'license-policy-external').text())
            .toBe('This list applies when the organization uses the internal Dependency-Track. Until then nothing scans this organization.')
        instance = { ...instance, mode: 'INTERNAL' }
        expect(byId(await mountBlock(own(), ofOrg), 'license-policy-external').exists()).toBe(false)
    })
})
