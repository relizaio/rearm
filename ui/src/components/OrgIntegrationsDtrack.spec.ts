// @vitest-environment happy-dom
//
// The Dependency-Track card of the organization's integrations page: what each routing answer shows and offers, what
// the delete confirmation says about the internal instance, and the optional frontend URL of the form.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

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
const notify = vi.fn()
vi.mock('../utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('naive-ui', async (original) => ({
    ...await original<typeof import('naive-ui')>(),
    useNotification: () => ({ success: notify, error: notify, warning: notify })
}))

const { default: OrgIntegrations } = await import('./OrgIntegrations.vue')

const ORG = '11111111-1111-4111-8111-111111111111'
const NONE = { mode: 'NONE', state: null, internalState: null, version: null, dtrackRelease: null }
const EXTERNAL = { ...NONE, mode: 'EXTERNAL', state: 'READY', version: 'V4' }
const REFUSED = { ...EXTERNAL, state: 'REFUSED' }
const INTERNAL = { mode: 'INTERNAL', state: 'READY', internalState: 'READY', version: 'V5', dtrackRelease: '5.2.3' }
const INTERNAL_NOT_READY = { ...INTERNAL, state: 'NOT_READY', internalState: 'NOT_READY', dtrackRelease: null }

const EXTRA_LINE = 'This installation also runs an internal Dependency-Track. It is used when no external integration is set.'
const REFUSED_LINE = 'This Dependency-Track URL is not allowed. Scanning is stopped until the integration is replaced.'
const NOT_READY_LINE = 'Internal Dependency-Track is not ready. Scanning starts when it is.'
const USE_EXTERNAL = 'Use an external Dependency-Track instead'
const SYNC = '[title="Synchronize D-Track Projects"]'
const REUPLOAD = '[title^="Force re-upload all data"]'
const DELETE = '[title="Delete Dependency-Track integration"]'

const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const mutationsSent = () => mutate.mock.calls.map(c => operation(c[0]))
let status: any
let policy: any
/** the organization's instance as its administrators read it; an Error is a refused query */
let assigned: any
/** the kinds of what is wrong with the scanning; an Error is a failed query */
let kinds: any

const mounted: VueWrapper[] = []
async function mountCard (served: any, props: Record<string, any> = {}) {
    status = served
    const page = mount(OrgIntegrations, {
        props: { orguuid: ORG, isWritable: true, isOrgAdmin: true, isGlobalAdmin: false, installationType: 'OSS', ...props },
        attachTo: document.body
    })
    mounted.push(page)
    await flushPromises()
    const card = () => page.findAll('.card').find(c => c.find('.card-name').text() === 'Dependency-Track')!
    return { page, card }
}

beforeEach(() => {
    policy = null
    assigned = new Error('Validation error')
    kinds = []
    query.mockImplementation(async (o: any) => {
        switch (operation(o)) {
        case 'dependencyTrackStatus':
            if (status instanceof Error) throw status
            return { data: { dependencyTrackStatus: status } }
        case 'dependencyTrackInstance':
            if (assigned instanceof Error) throw assigned
            return { data: { dependencyTrackInstance: assigned } }
        case 'dependencyTrackScanProfileAlertKinds':
            if (kinds instanceof Error) throw kinds
            return { data: { dependencyTrackScanProfileAlertKinds: kinds } }
        case 'dependencyTrackLicensePolicy':
            if (policy instanceof Error) throw policy
            return { data: { dependencyTrackLicensePolicy: policy } }
        case 'configuredBaseIntegrations':
            return { data: { configuredBaseIntegrations: status?.mode === 'NONE' ? [] : ['DEPENDENCYTRACK'] } }
        default: return { data: {} }
        }
    })
    mutate.mockResolvedValue({ data: { deleteBaseIntegration: true, createIntegration: { uuid: 'i' } } })
    fire.mockResolvedValue({ isConfirmed: false })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire, notify]) m.mockReset()
})

describe('the Dependency-Track card by routing answer', () => {
    it('NONE: offers to add an integration', async () => {
        const { card } = await mountCard(NONE)
        expect(card().find('.pill').text()).toBe('Available')
        expect(card().find('[data-testid="add-channel-DEPENDENCYTRACK"]').text()).toBe('Add')
        for (const icon of [SYNC, REUPLOAD, DELETE]) expect(card().find(icon).exists()).toBe(false)
    })

    it('EXTERNAL and READY, no internal instance: version, sync, re-upload and delete, no other line', async () => {
        const { card } = await mountCard(EXTERNAL)
        expect(card().find('.pill').text()).toBe('Active')
        expect(card().find('.instance-name').text()).toMatch(/^Configured\s*v4$/)
        for (const icon of [SYNC, REUPLOAD, DELETE]) expect(card().find(icon).exists()).toBe(true)
        expect(card().text()).not.toContain('internal')
        expect(card().text()).not.toContain('not allowed')
    })

    it.each(['READY', 'NOT_READY'])('EXTERNAL beside an internal instance that is %s: says that there is one', async (internalState) => {
        const { card } = await mountCard({ ...EXTERNAL, internalState })
        expect(card().text()).toContain(EXTRA_LINE)
        expect(card().find(DELETE).exists()).toBe(true)
    })

    it('EXTERNAL and REFUSED: warns, stays deletable and does not read as active', async () => {
        const { card } = await mountCard(REFUSED)
        expect(card().text()).toContain(REFUSED_LINE)
        expect(card().find('.pill').text()).toBe('Stopped')
        for (const icon of [SYNC, REUPLOAD, DELETE]) expect(card().find(icon).exists()).toBe(true)
    })

    it('INTERNAL and READY: release, sync and re-upload, the external form, no delete', async () => {
        const { card } = await mountCard(INTERNAL)
        expect(card().text()).toContain('Internal Dependency-Track (managed by ReARM)')
        expect(card().text()).toContain('5.2.3')
        expect(card().find(SYNC).exists()).toBe(true)
        expect(card().find(REUPLOAD).exists()).toBe(true)
        expect(card().find(DELETE).exists()).toBe(false)
        await card().find('[data-testid="dtrack-use-external"]').trigger('click')
        await flushPromises()
        expect(card().text()).toContain(USE_EXTERNAL)
        expect(document.body.textContent).toContain('Add Dependency-Track Integration')
    })

    it('INTERNAL and READY for a member who is no administrator: neither sync nor re-upload', async () => {
        const { card } = await mountCard(INTERNAL, { isOrgAdmin: false })
        for (const icon of [SYNC, REUPLOAD, DELETE]) expect(card().find(icon).exists()).toBe(false)
    })

    it('INTERNAL and NOT_READY: says so and offers the external form only', async () => {
        const { card } = await mountCard(INTERNAL_NOT_READY)
        expect(card().text()).toContain(NOT_READY_LINE)
        expect(card().text()).toContain(USE_EXTERNAL)
        expect(card().find('.pill').text()).toBe('Not ready')
        for (const icon of [SYNC, REUPLOAD, DELETE]) expect(card().find(icon).exists()).toBe(false)
    })
})

describe('the license policy line of the internal instance (UI-15)', () => {
    const LINE = '[data-testid="dtrack-license-policy"]'
    const VIEW = '[data-testid="view-license-policy"]'
    const ACTIVE = { status: 'ACTIVE', unlistedLicenses: 'IGNORE', syncState: 'IN_EFFECT', appliedAt: null, entries: [
        { kind: 'SPDX', value: 'GPL-3.0-only', disposition: 'DENIED' },
        { kind: 'NAME', value: '<img src=x onerror=alert(1)>', disposition: 'DENIED' },
        { kind: 'SPDX', value: 'MIT', disposition: 'ALLOWED' }] }
    const policyReads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackLicensePolicy').map(c => c[0].variables)
    async function line (served: any) {
        policy = served
        return (await mountCard(INTERNAL)).card().find(LINE)
    }

    it.each([
        ['none stored', null, 'License policy: none. License violations are not reported.'],
        ['INACTIVE', { ...ACTIVE, status: 'INACTIVE' }, 'License policy: not enforced.']
    ])('%s: one sentence and nothing to view', async (_name, served, text) => {
        const l = await line(served)
        expect(l.text()).toBe(text)
        expect(l.find(VIEW).exists()).toBe(false)
        expect(policyReads()).toEqual([{ org: ORG }])
    })

    it.each([
        ['IGNORE, in effect', {}, 'License policy: 2 denied, 1 allowed. In effect. View'],
        ['FLAG, pending', { unlistedLicenses: 'FLAG', syncState: 'PENDING' },
            'License policy: 2 denied, 1 allowed, everything else is reported. Saved. It is applied within a minute. View']
    ])('ACTIVE, %s: the counts, the state and View', async (_name, change, text) => {
        expect((await line({ ...ACTIVE, ...change })).text().replace(/\s+/g, ' ')).toBe(text)
    })

    it('is shown to a member who may change nothing, and while the instance is not ready', async () => {
        policy = { ...ACTIVE, syncState: 'INSTANCE_NOT_READY' }
        const { card } = await mountCard(INTERNAL_NOT_READY, { isOrgAdmin: false, isWritable: false })
        expect(card().find(LINE).text()).toContain('The internal Dependency-Track is not ready. The policy is applied when it is.')
    })

    it('UI-15, UI-16: View lists rule and entries as text, with no control that edits', async () => {
        const l = await line({ ...ACTIVE, unlistedLicenses: 'FLAG' })
        await l.find(VIEW).trigger('click')
        await flushPromises()
        const modal = document.body.querySelector('[data-testid="license-policy-view"]')!
        for (const text of ['GPL-3.0-only', '<img src=x onerror=alert(1)>', 'MIT', 'Denied', 'Allowed',
            'Licenses that are not on the list, and components without license information, are reported as violations.',
            'An entry for a license does not cover the same license with an exception, such as GPL-2.0-only WITH Classpath-exception-2.0.',
            'The license policy is set by the administrators of this ReARM installation. To accept a violation for a release, a branch, a '
            + 'component or the organization, use its analysis; to ignore packages by name, use the violation ignore patterns in the organization settings.']) {
            expect(modal.textContent).toContain(text)
        }
        expect(modal.textContent).not.toContain('Add the whole expression')
        expect(modal.querySelector('img')).toBeNull()
        expect(modal.querySelectorAll('button, .n-select, .n-radio, textarea')).toHaveLength(0)
        expect([...modal.querySelectorAll('input')].map(i => i.placeholder)).toEqual(['Filter licenses'])
        expect(mutate).not.toHaveBeenCalled()
    })

    it('View states the rule of a policy that ignores what is not listed', async () => {
        await (await line(ACTIVE)).find(VIEW).trigger('click')
        await flushPromises()
        expect(document.body.querySelector('[data-testid="license-policy-view"]')!.textContent)
            .toContain('Licenses that are not on the list, and components without license information, are ignored.')
    })

    it.each([['EXTERNAL', EXTERNAL], ['EXTERNAL beside an internal instance', { ...EXTERNAL, internalState: 'READY' }], ['no Dependency-Track', NONE],
        ['a status that cannot be read', new Error('down')]])(
        '%s: not asked for and not shown', async (_name, served) => {
            policy = ACTIVE
            const { card } = await mountCard(served)
            expect(policyReads()).toEqual([])
            expect(card().find(LINE).exists()).toBe(false)
        })

    it('UI-17: a refused query, as by a backend without the schema, shows no line, no error and the card as before', async () => {
        policy = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
        const { card } = await mountCard(INTERNAL)
        expect(policyReads()).toHaveLength(1)
        expect(card().find(LINE).exists()).toBe(false)
        expect(card().text()).toContain('Internal Dependency-Track (managed by ReARM)')
        expect(card().find(SYNC).exists()).toBe(true)
        expect(notify).not.toHaveBeenCalled()
        expect(fire).not.toHaveBeenCalled()
    })
})

describe('the delete confirmation says what happens to scanning', () => {
    const NOT_REMOVED = 'Projects on the external Dependency-Track are not removed.'
    it.each([
        ['no internal instance', EXTERNAL, 'This will remove the integration configuration.'],
        ['READY', { ...EXTERNAL, internalState: 'READY' }, 'Deleting this integration does not stop scanning. This organization will then use the '
            + 'internal Dependency-Track that ReARM manages for this installation, and its SBOM data will be uploaded there. ' + NOT_REMOVED],
        ['NOT_READY', { ...EXTERNAL, internalState: 'NOT_READY' }, 'Deleting this integration stops scanning for now. This installation runs an '
            + 'internal Dependency-Track that is not ready; when it is, this organization will use it and its SBOM data will be uploaded there. ' + NOT_REMOVED]
    ])('%s; cancelling sends nothing', async (_name, served, text) => {
        const { card } = await mountCard(served)
        await card().find(DELETE).trigger('click')
        await flushPromises()
        expect(fire).toHaveBeenCalledTimes(1)
        expect(fire.mock.calls[0][0]).toMatchObject({ text, showCancelButton: true, confirmButtonText: 'Yes, delete' })
        expect(mutate).not.toHaveBeenCalled()
    })

    it('reads the state again when delete is pressed', async () => {
        const { card } = await mountCard(EXTERNAL)
        status = { ...EXTERNAL, internalState: 'READY' }
        await card().find(DELETE).trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0].text).toContain('will be uploaded there')
    })

    it('warns when the state cannot be read', async () => {
        const { card } = await mountCard(new Error('down'))
        expect(card().find('.instance-name').text()).toBe('Configured')
        await card().find(DELETE).trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0].text).toContain('could not check whether this installation runs an internal Dependency-Track')
    })

    it('confirming deletes, and the card turns into the internal one', async () => {
        const { card } = await mountCard({ ...EXTERNAL, internalState: 'READY' })
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockImplementation(async () => { status = INTERNAL; return { data: { deleteBaseIntegration: true } } })
        await card().find(DELETE).trigger('click')
        await flushPromises()
        expect(mutationsSent()).toEqual(['deleteBaseIntegration'])
        expect(card().text()).toContain('Internal Dependency-Track (managed by ReARM)')
        expect(card().find(DELETE).exists()).toBe(false)
    })
})

describe('the instance of the organization, for its administrators', () => {
    const ASSIGNED = { assignment: 'ASSIGNED', mode: 'INTERNAL', instanceName: '<i>default</i>', sharing: 'EXCLUSIVE', state: 'READY', health: 'REACHABLE' }
    const NONE_ASSIGNED = { assignment: 'UNASSIGNED', mode: 'EXTERNAL', instanceName: null, sharing: null, state: null, health: null }
    const LINE = '[data-testid="dtrack-instance"]'
    const REANALYZE = '[title="Ask Dependency-Track to check this organization\'s components again"]'
    const instanceReads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackInstance').map(c => c[0].variables)
    const STOPS = 'Deleting this integration stops scanning. This ReARM installation runs its own Dependency-Track, and none is assigned to this organization.'
    const text = (w: any) => w.text().replace(/\s+/g, ' ')

    it.each([
        ['READY', {}, 'Instance <i>default</i> Ready'],
        ['READY', { sharing: 'SHARED' }, 'Instance <i>default</i> Shared Ready'],
        ['READY', { health: 'UNREACHABLE' }, 'Instance <i>default</i> Ready, not reachable'],
        ['READY', { health: 'UNKNOWN' }, 'Instance <i>default</i> Ready'],
        ['PENDING', {}, 'Instance <i>default</i> Being set up'],
        ['PASSWORD_STAGED', {}, 'Instance <i>default</i> Being set up'],
        ['PASSWORD_SET', {}, 'Instance <i>default</i> Being set up'],
        ['FRESH_VERIFIED', {}, 'Instance <i>default</i> Being set up'],
        ['QUARANTINED', {}, 'Instance <i>default</i> Refused. Ask an administrator of this ReARM installation.']
    ])('%s, %o', async (state, more, line) => {
        assigned = { ...ASSIGNED, state, ...more }
        const { card } = await mountCard(INTERNAL)
        expect(text(card().find(LINE))).toBe(line)
        expect(card().find(REANALYZE).exists()).toBe(state === 'READY')
        expect(instanceReads()).toEqual([{ org: ORG }])
    })

    it('Re-analyze sends the organization and says that it was requested', async () => {
        assigned = ASSIGNED
        const { card } = await mountCard(INTERNAL)
        await card().find(REANALYZE).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => [operation(c[0]), c[0].variables])).toEqual([['requestDependencyTrackReanalysis', { org: ORG }]])
        expect(notify.mock.calls[0][0]).toMatchObject({ meta: 'Re-analysis requested.' })
        mutate.mockRejectedValue(new Error('This organization does not use an internal Dependency-Track that is ready.'))
        await card().find(REANALYZE).trigger('click')
        await flushPromises()
        expect(notify.mock.calls[1][0].content).toBe('This organization does not use an internal Dependency-Track that is ready.')
    })

    it('a member who is no administrator: not asked for, no status, no icon', async () => {
        assigned = ASSIGNED
        const { card } = await mountCard(INTERNAL, { isOrgAdmin: false })
        expect(instanceReads()).toEqual([])
        for (const x of [LINE, REANALYZE]) expect(card().find(x).exists()).toBe(false)
        expect(card().find('[data-testid="dtrack-license-policy"]').exists()).toBe(true)
    })

    it('is not asked for without a Dependency-Track', async () => {
        await mountCard(NONE)
        expect(instanceReads()).toEqual([])
    })

    it('a failed query shows nothing new and no error, and the rest of the card works', async () => {
        const { card } = await mountCard(INTERNAL)
        expect(instanceReads()).toHaveLength(1)
        for (const x of [LINE, REANALYZE]) expect(card().find(x).exists()).toBe(false)
        for (const x of [SYNC, REUPLOAD]) expect(card().find(x).exists()).toBe(true)
        expect(fire).not.toHaveBeenCalled()
        expect(notify).not.toHaveBeenCalled()
        await card().find(SYNC).trigger('click')
        await flushPromises()
        expect(mutationsSent()).toEqual(['syncDtrackProjects'])
    })

    it('an answer for the organization shown before is not shown', async () => {
        let answer!: (v: any) => void
        const { page, card } = await mountCard(NONE)
        status = INTERNAL
        const others = query.getMockImplementation()!
        query.mockImplementation((o: any) => operation(o) !== 'dependencyTrackInstance' ? others(o)
            : o.variables.org === 'second' ? new Promise(r => { answer = r }) : Promise.resolve({ data: { dependencyTrackInstance: ASSIGNED } }))
        await page.setProps({ orguuid: 'second' })
        await flushPromises()
        await page.setProps({ orguuid: 'third' })
        await flushPromises()
        answer({ data: { dependencyTrackInstance: { ...ASSIGNED, instanceName: 'other' } } })
        await flushPromises()
        expect(text(card().find(LINE))).toBe('Instance <i>default</i> Ready')
    })

    async function deleteText (card: any) {
        await card().find(DELETE).trigger('click')
        await flushPromises()
        return fire.mock.calls[0][0].text
    }

    it('with an external integration nothing of it is rendered, and the delete dialog says that scanning stops', async () => {
        assigned = NONE_ASSIGNED
        const { card } = await mountCard(EXTERNAL)
        for (const x of [LINE, REANALYZE]) expect(card().find(x).exists()).toBe(false)
        expect(await deleteText(card)).toBe(STOPS)
    })

    it('also not when an instance is assigned, whose texts stay', async () => {
        assigned = { ...ASSIGNED, mode: 'EXTERNAL' }
        const { card } = await mountCard({ ...EXTERNAL, internalState: 'READY' })
        for (const x of [LINE, REANALYZE]) expect(card().find(x).exists()).toBe(false)
        expect(await deleteText(card)).toContain('Deleting this integration does not stop scanning.')
    })

    it.each(['ASSIGNED', 'AUTOMATIC_PENDING', 'NO_INTERNAL_INSTANCE'])('%s keeps the text', async (assignment) => {
        assigned = { ...NONE_ASSIGNED, assignment }
        expect(await deleteText((await mountCard(EXTERNAL)).card)).toBe('This will remove the integration configuration.')
    })

    it('the assignment is read again when delete is pressed, and a failure then gives the text without it', async () => {
        assigned = { ...ASSIGNED, mode: 'EXTERNAL' }
        const { card } = await mountCard(EXTERNAL)
        assigned = NONE_ASSIGNED
        expect(await deleteText(card)).toBe(STOPS)
        assigned = new Error('down')
        fire.mockClear()
        expect(await deleteText(card)).toBe('This will remove the integration configuration.')
    })
})

describe('what is wrong with the scanning, for the administrators of the organization', () => {
    const LOAD_ERROR = '[data-testid="dtrack-scan-alerts-load-error"]'
    const kindReads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackScanProfileAlertKinds').map(c => c[0])
    const shown = (card: any) => card().findAll('[data-testid^="dtrack-scan-alert-"]').map((a: any) => a.attributes('data-testid'))
    function expectTheRest (card: any) {
        expect(card().text()).toContain('Internal Dependency-Track (managed by ReARM)')
        for (const x of [SYNC, REUPLOAD, '[data-testid="dtrack-use-external"]', '[data-testid="dtrack-license-policy"]']) expect(card().find(x).exists(), x).toBe(true)
        expect(notify).not.toHaveBeenCalled()
        expect(fire).not.toHaveBeenCalled()
    }

    it('asks for the organization, past the cache, and shows one element for each kind', async () => {
        kinds = ['SETTINGS_INVALID', 'GITHUB_TOKEN_MISSING', 'TRIVY_UNREACHABLE', 'PASS_FAILING', 'DOWNLOAD_LATE']
        const { card } = await mountCard(INTERNAL)
        expect(kindReads()).toMatchObject([{ variables: { org: ORG }, fetchPolicy: 'no-cache' }])
        expect(shown(card)).toEqual(kinds.map((k: string) => 'dtrack-scan-alert-' + k))
        expect(card().find('[data-testid="dtrack-scan-alert-GITHUB_TOKEN_MISSING"]').text())
            .toBe('GitHub advisories are read in part only. Contact the administrator of this ReARM installation.')
        expect(card().find(LOAD_ERROR).exists()).toBe(false)
        expectTheRest(card)
    })

    it('shows kinds with the same sentence once', async () => {
        kinds = ['DOWNLOAD_FAILED', 'DOWNLOAD_LATE']
        expect(shown((await mountCard(INTERNAL)).card)).toEqual(['dtrack-scan-alert-DOWNLOAD_FAILED'])
    })

    it.each([[['NEWER_VERSION']], [[]]])('%j: shows nothing', async (served) => {
        kinds = served
        const { card } = await mountCard(INTERNAL)
        expect(kindReads()).toHaveLength(1)
        expect(card().find('.n-alert').exists()).toBe(false)
        expect(card().find(LOAD_ERROR).exists()).toBe(false)
    })

    it('is also shown while the instance is not ready', async () => {
        kinds = ['GITHUB_TOKEN_MISSING']
        expect(shown((await mountCard(INTERNAL_NOT_READY)).card)).toHaveLength(1)
    })

    it('a member who is no administrator: not asked for', async () => {
        kinds = ['PASS_FAILING']
        const { card } = await mountCard(INTERNAL, { isOrgAdmin: false })
        expect(kindReads()).toEqual([])
        expect(shown(card)).toEqual([])
    })

    it.each([['an external one', EXTERNAL], ['none', NONE]])('not asked for with %s', async (_name, served) => {
        await mountCard(served)
        expect(kindReads()).toEqual([])
    })

    it.each([
        ['a backend that does not have the query', Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] }), false],
        ['a network error', new Error('Failed to fetch'), true],
        ['a refusal', new Error('Not authorized'), true]
    ])('%s: the rest of the card is as before', async (_name, failure, says) => {
        kinds = failure
        const { card } = await mountCard(INTERNAL)
        expect(shown(card)).toEqual([])
        expect(card().find(LOAD_ERROR).exists()).toBe(says)
        if (says) expect(card().find(LOAD_ERROR).text()).toBe('Could not load the alerts.')
        expectTheRest(card)
    })

    it.each([['an answer', () => ({ data: { dependencyTrackScanProfileAlertKinds: ['PASS_FAILING'] } })],
        ['a failure', () => Promise.reject(new Error('Failed to fetch'))]])('%s for the organization shown before is not shown', async (_name, late) => {
        let settle!: (v: any) => void
        const { page, card } = await mountCard(INTERNAL)
        const others = query.getMockImplementation()!
        query.mockImplementation((o: any) => operation(o) === 'dependencyTrackScanProfileAlertKinds' && o.variables.org === 'second'
            ? new Promise(r => { settle = r }) : others(o))
        await page.setProps({ orguuid: 'second' })
        await flushPromises()
        await page.setProps({ orguuid: 'third' })
        await flushPromises()
        settle(late())
        await flushPromises()
        expect(shown(card)).toEqual([])
        expect(card().find(LOAD_ERROR).exists()).toBe(false)
    })
})

describe('the Dependency-Track form', () => {
    async function submit (frontendUri?: string) {
        const { card } = await mountCard(NONE)
        await card().find('[data-testid="add-channel-DEPENDENCYTRACK"]').trigger('click')
        await flushPromises()
        const field = (placeholder: string) => document.body.querySelector<HTMLInputElement>(`input[placeholder="${placeholder}"]`)!
        const type = (placeholder: string, value: string) => {
            field(placeholder).value = value
            field(placeholder).dispatchEvent(new Event('input'))
        }
        type('Enter Dependency-Track API Server URI', 'https://dt.example')
        type('Enter Dependency-Track API Key', 'k')
        if (frontendUri !== undefined) type('Enter Dependency-Track Frontend URI', frontendUri)
        expect(document.body.textContent).toContain('Dependency-Track Frontend URI (optional)')
        const button = [...document.body.querySelectorAll('button')].find(b => b.textContent?.trim() === 'Submit')!
        button.click()
        await flushPromises()
        return mutate.mock.calls[0][0].variables.integration
    }

    it.each([[undefined], ['  ']])('sends null for an empty frontend URL (%o)', async (typed) => {
        expect(await submit(typed)).toMatchObject({ type: 'DEPENDENCYTRACK', uri: 'https://dt.example', secret: 'k', frontendUri: null })
    })

    it('sends the frontend URL when there is one', async () => {
        expect((await submit('https://dt-ui.example')).frontendUri).toBe('https://dt-ui.example')
    })
})
