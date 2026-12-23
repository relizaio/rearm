// @vitest-environment happy-dom
//
// System Settings, the license policy of an internal Dependency-Track: what the block says for each state and error,
// the editor and what it sends, when it asks first, and how long the block keeps reading.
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
const EMPTY = { instanceName: 'default', revision: null, policy: null, lastError: null, attempts: 0, nextAttemptAt: null, leftoverLicenses: 0 }
const GPL = { kind: 'SPDX', value: 'GPL-3.0-only', disposition: 'DENIED' }
const MIT = { kind: 'SPDX', value: 'MIT', disposition: 'ALLOWED' }
const NAMED = { kind: 'NAME', value: 'Custom', disposition: 'DENIED' }
const POLICY = { status: 'ACTIVE', unlistedLicenses: 'IGNORE', entries: [NAMED, GPL, MIT], syncState: 'IN_EFFECT', appliedAt: AT }
const stored = (policy: any = {}, view: any = {}) => ({ ...EMPTY, revision: 4, policy: { ...POLICY, ...policy }, ...view })

let served: any
let catalogue: any
const mounted: VueWrapper[] = []
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const reads = () => query.mock.calls.filter(c => operation(c[0]) === 'internalDtrackLicensePolicy').length
const byId = (w: VueWrapper, id: string) => w.find(`[data-testid="${id}"]`)
/** An element of the editor, which is teleported to the body. */
const inModal = (id: string) => new DOMWrapper(document.body.querySelector(`[data-testid="${id}"]`)!)

async function mountBlock (view: any) {
    served = view
    const w = mount(InternalDtrackLicensePolicy, { props: { name: 'default' }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    return w
}
async function openEditor (view: any) {
    const w = await mountBlock(view)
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
        const answer = operation(o) === 'spdxLicenseCatalogue' ? catalogue : served
        if (answer instanceof Error) throw answer
        return { data: { [operation(o)]: answer } }
    })
    mutate.mockImplementation(async () => ({ data: { saveInternalDtrackLicensePolicy: stored({ syncState: 'PENDING', appliedAt: null }, { revision: 5 }) } }))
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
        expect(byId(w, 'no-license-policy').text()).toBe('No license policy. Dependency-Track reports no license violations.')
        expect(byId(w, 'edit-license-policy').exists()).toBe(true)
        for (const id of ['license-policy-state', 'license-policy-error', 'license-policy-leftover']) expect(byId(w, id).exists(), id).toBe(false)
    })

    it.each([
        ['INSTANCE_NOT_READY', null, /^INSTANCE_NOT_READY\s*The internal Dependency-Track is not ready. The policy is applied when it is.$/],
        ['PENDING', null, /^PENDING\s*Saved. It is applied within a minute.$/],
        ['FAILED', null, /^FAILED\s*The policy could not be applied yet. ReARM keeps trying.$/],
        ['REEVALUATING', AT, /^REEVALUATING\s*Applied. Dependency-Track is checking every component again; violations shown may be out of date.$/],
        ['IN_EFFECT', AT, /^IN_EFFECT\s*In effect since 2026-12-01.*\.$/],
        ['IN_EFFECT', null, /^IN_EFFECT\s*In effect.$/],
        ['A_LATER_STATE', null, /^A_LATER_STATE\s*A_LATER_STATE$/]
    ])('state %s, applied at %s', async (syncState, appliedAt, text) => {
        expect(byId(await mountBlock(stored({ syncState, appliedAt })), 'license-policy-state').text()).toMatch(text)
    })

    it('says what is stored, also that it is not enforced', async () => {
        expect(byId(await mountBlock(stored()), 'license-policy-summary').text()).toBe('License policy: 2 denied, 1 allowed.')
        expect(byId(await mountBlock(stored({ status: 'INACTIVE' })), 'license-policy-summary').text()).toBe('License policy: not enforced.')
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
            'Report them as violationsAlso reports every component that has no license information.',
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
    expect(inModal('save-error').text()).toBe('The license policy was changed in the meantime. Reload it.')
    expect(e.rows()).toHaveLength(4)
    expect(inModal('save').attributes('disabled')).toBeUndefined()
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
