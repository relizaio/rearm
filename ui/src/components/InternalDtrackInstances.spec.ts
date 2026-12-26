// @vitest-environment happy-dom
//
// System Settings, Internal Dependency-Track: hidden without an instance, what a quarantined or failing instance
// says, which actions it offers, how long the page keeps
// reading, and where the license policy stands.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))

const store = (await import('@/store')).default.store
const { default: InternalDtrackInstances } = await import('./InternalDtrackInstances.vue')
const { default: SystemSettings } = await import('./SystemSettings.vue')

const AT = '2026-12-01T10:00:00Z'
const LATER = '2026-12-01T11:00:00Z'
const READY = { name: 'default', uri: 'http://dt:8080', configPresence: 'CONFIGURED', state: 'READY', stateSince: AT, health: 'REACHABLE',
    dtrackRelease: '5.2.3', failureReason: null, failureFindings: null, lastError: null, attempts: 0, nextAttemptAt: null,
    apiKeyPublicId: 'pub1', bootstrappedAt: AT, lastVerifiedAt: AT, requestedAction: 'NONE', reanalysisRequestedAt: null,
    reanalysisDoneAt: null, organizationCount: 1, sharing: 'EXCLUSIVE',
    organizations: [{ uuid: 'u-acme', name: 'Acme', assignedAt: AT, origin: 'ADMINISTRATOR' }] }
const QUARANTINED = { ...READY, state: 'QUARANTINED', apiKeyPublicId: null, organizationCount: 0, organizations: [] }
const INSTRUCTION = 'Reset the instance as described in the deployment guide (this deletes its database), then press Reset.'
const RESET_TEXT = 'ReARM forgets its credentials for this instance and bootstraps it again. Unless the instance\'s database was '
    + 'deleted first, the instance will be refused.'

// A backend without the license policy: every test but the ones about the policy block runs against it.
const NO_SUCH_FIELD = Object.assign(new Error('Validation error (FieldUndefined@[internalDtrackLicensePolicy]) : Field '
    + '\'internalDtrackLicensePolicy\' in type \'Query\' is undefined'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })

let served: any
let servePolicy: () => any
const mounted: VueWrapper[] = []
async function mountSection (instances: any) {
    served = instances
    const w = mount(InternalDtrackInstances)
    mounted.push(w)
    await flushPromises()
    return w
}
const byId = (w: VueWrapper, id: string) => w.find(`[data-testid="${id}"]`)
const listReads = () => query.mock.calls.filter(c => c[0].query.definitions[0].name.value === 'internalDependencyTrackInstances').length
const sent = () => mutate.mock.calls.map(c => [c[0].mutation.definitions[0].name.value, c[0].variables])

beforeEach(() => {
    vi.useFakeTimers()
    servePolicy = () => { throw NO_SUCH_FIELD }
    query.mockImplementation(async (o: any) => {
        if (o.query.definitions[0].name.value === 'internalDependencyTrackInstances') {
            if (served instanceof Error) throw served
            return { data: { internalDependencyTrackInstances: served } }
        }
        if (o.query.definitions[0].name.value === 'internalDtrackLicensePolicy') return servePolicy()
        return { data: { getSystemInfoIsSet: {}, license: null } }
    })
    mutate.mockResolvedValue({ data: {} })
    fire.mockResolvedValue({ isConfirmed: false })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    vi.useRealTimers()
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire]) m.mockReset()
})

describe('the Internal Dependency-Track section', () => {
    it('is absent for an empty list', async () => {
        expect(byId(await mountSection([]), 'internal-dtrack').exists()).toBe(false)
    })

    it('says that the state could not be read', async () => {
        expect(byId(await mountSection(new Error('down')), 'internal-dtrack-load-error').exists()).toBe(true)
    })

    it('is on the System Settings page of a global administrator only', async () => {
        served = [READY]
        for (const isGlobalAdmin of [true, false]) {
            vi.spyOn(store, 'dispatch').mockResolvedValue(undefined as any)
            store.commit('SET_MY_USER', { uuid: 'u', installationType: 'OSS', isGlobalAdmin })
            const w = mount(SystemSettings, { global: { plugins: [store] } })
            mounted.push(w)
            await flushPromises()
            expect(byId(w, 'internal-dtrack').exists()).toBe(isGlobalAdmin)
        }
    })

    it('shows a READY instance, with Re-analyze and Reset and no warning', async () => {
        const w = await mountSection([READY])
        for (const text of ['default', 'READY', 'http://dt:8080', 'REACHABLE', '5.2.3', 'pub1']) expect(w.text()).toContain(text)
        expect(byId(w, 'organizations').text()).toContain('Acme')
        expect(byId(w, 'reanalyze').exists()).toBe(true)
        expect(byId(w, 'reset').exists()).toBe(true)
        for (const id of ['retry', 'quarantine', 'transient-error', 'requested-action', 'reanalysis-pending']) expect(byId(w, id).exists(), id).toBe(false)
    })

    it.each([
        ['NOT_FRESH_NO_CREDENTIALS', 'The instance did not accept the initial administrator account and ReARM holds no credentials for it.'],
        ['CREDENTIALS_REJECTED', 'The instance no longer accepts the credentials ReARM created.'],
        ['CREDENTIALS_UNREADABLE', 'The stored credentials cannot be decrypted.'],
        ['A_LATER_REASON', 'A_LATER_REASON']
    ])('a quarantined instance says why: %s', async (failureReason, text) => {
        const w = await mountSection([{ ...QUARANTINED, failureReason }])
        expect(byId(w, 'quarantine').text()).toContain(text)
        expect(byId(w, 'quarantine').text()).toContain(INSTRUCTION)
        expect(byId(w, 'reanalyze').exists()).toBe(false)
        expect(byId(w, 'reset').exists()).toBe(true)
    })

    it('lists the findings of the freshness check, an unknown one by its name', async () => {
        const w = await mountSection([{ ...QUARANTINED, failureReason: 'FRESHNESS_CHECK_FAILED',
            failureFindings: ['VULN_POLICY_PRESENT', 'REPOSITORY_CHANGED', 'A_LATER_FINDING'] }])
        expect(byId(w, 'quarantine').text()).toContain('The instance was not empty when ReARM first connected:')
        expect(byId(w, 'quarantine').findAll('li').map(l => l.text())).toEqual([
            'a vulnerability policy exists', 'the package repositories differ from a new installation\'s', 'A_LATER_FINDING'])
    })

    it('shows a transient error with Retry, which sends RETRY', async () => {
        const w = await mountSection([{ ...READY, state: 'PENDING', lastError: 'UNREACHABLE', attempts: 7, nextAttemptAt: AT }])
        expect(byId(w, 'transient-error').text()).toMatch(/UNREACHABLE, attempts: 7, next attempt: 2026/)
        expect(byId(w, 'reanalyze').exists()).toBe(false)
        await byId(w, 'retry').trigger('click')
        await flushPromises()
        expect(sent()).toEqual([['requestInternalDtrackAction', { name: 'default', action: 'RETRY' }]])
    })

    it('Reset asks first: cancelling sends nothing, confirming sends RESET and reads again', async () => {
        const w = await mountSection([READY])
        await byId(w, 'reset').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0]).toMatchObject({ text: RESET_TEXT, showCancelButton: true })
        expect(mutate).not.toHaveBeenCalled()

        fire.mockResolvedValue({ isConfirmed: true })
        served = [{ ...READY, requestedAction: 'RESET' }]
        await byId(w, 'reset').trigger('click')
        await flushPromises()
        expect(sent()).toEqual([['requestInternalDtrackAction', { name: 'default', action: 'RESET' }]])
        expect(byId(w, 'requested-action').text()).toBe('RESET requested')
    })

    it('Re-analyze sends the request and shows it until it is served', async () => {
        const w = await mountSection([READY])
        served = [{ ...READY, reanalysisRequestedAt: LATER, reanalysisDoneAt: AT }]
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(sent()).toEqual([['requestInternalDtrackReanalysis', { name: 'default' }]])
        expect(byId(w, 'reanalysis-pending').exists()).toBe(true)
        served = [{ ...READY, reanalysisRequestedAt: LATER, reanalysisDoneAt: LATER }]
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'reanalysis-pending').exists()).toBe(false)
    })

    it('shows the server\'s refusal of an action', async () => {
        const w = await mountSection([READY])
        mutate.mockRejectedValue(new Error('refused'))
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0]).toMatchObject({ icon: 'error' })
        expect(byId(w, 'reanalyze').attributes('disabled')).toBeUndefined()
    })

    it('an instance that left the configuration offers no action', async () => {
        const w = await mountSection([{ ...QUARANTINED, configPresence: 'ABSENT', uri: null }])
        expect(w.text()).toContain('not in the deployment configuration')
        expect(w.findAll('button')).toHaveLength(0)
    })
})

describe('reading again', () => {
    it.each([
        ['an instance is not READY', { ...READY, state: 'PASSWORD_SET' }],
        ['an action is pending', { ...READY, requestedAction: 'RETRY' }]
    ])('every 10 seconds while %s, and no longer', async (_name, instance) => {
        await mountSection([READY, { ...instance, name: 'second' }])
        expect(listReads()).toBe(1)
        await vi.advanceTimersByTimeAsync(9_999)
        expect(listReads()).toBe(1)
        await vi.advanceTimersByTimeAsync(1)
        expect(listReads()).toBe(2)
        served = [READY]
        await vi.advanceTimersByTimeAsync(10_000)
        expect(listReads()).toBe(3)
        await vi.advanceTimersByTimeAsync(60_000)
        expect(listReads()).toBe(3)
    })

    it('keeps the rows and keeps reading when one read fails', async () => {
        const w = await mountSection([{ ...READY, state: 'PENDING' }])
        served = new Error('down')
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'state').text()).toBe('PENDING')
        expect(byId(w, 'internal-dtrack-load-error').exists()).toBe(true)
        served = [READY]
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'state').text()).toBe('READY')
        expect(byId(w, 'internal-dtrack-load-error').exists()).toBe(false)
    })

    it('stops when the page is left', async () => {
        const w = await mountSection([{ ...READY, state: 'PENDING' }])
        w.unmount()
        await vi.advanceTimersByTimeAsync(30_000)
        expect(listReads()).toBe(1)
    })
})

describe('the license policy of an instance', () => {
    const POLICY = { instanceName: 'default', revision: null, policy: null, lastError: null, attempts: 0, nextAttemptAt: null, leftoverLicenses: 0, assignment: null }

    it('UI-17: a backend without the schema shows the list as before, no policy block and no error', async () => {
        const w = await mountSection([READY])
        expect(byId(w, 'internal-dtrack-default').text()).toContain('READY')
        expect(w.findAll('button').map(b => b.text())).toEqual(['Remove', 'Re-analyze', 'Reset', 'Set to shared'])
        expect(w.text()).not.toContain('License policy')
        expect(w.find('.text-danger').exists()).toBe(false)
        expect(console.error).not.toHaveBeenCalled()
        expect(fire).not.toHaveBeenCalled()
        await vi.advanceTimersByTimeAsync(60_000)
        expect(query).toHaveBeenCalledTimes(3)
    })

    it('is asked for by name and shown for each configured instance only', async () => {
        servePolicy = () => ({ data: { internalDtrackLicensePolicy: POLICY } })
        const w = await mountSection([READY, { ...QUARANTINED, name: 'gone', configPresence: 'ABSENT', uri: null }])
        expect(byId(w, 'internal-dtrack-default').text()).toContain('License policy')
        expect(byId(w, 'internal-dtrack-gone').text()).not.toContain('License policy')
        const asked = query.mock.calls.map(c => c[0].variables).filter(Boolean)
        expect(asked).toEqual([{ name: 'default' }])
    })

    it.each([
        ['an exclusive instance without an organization', 'EXCLUSIVE', [], 'Assign the instance to an organization, or set it to shared, first'],
        ['an exclusive instance with one', 'EXCLUSIVE', READY.organizations, undefined],
        ['a shared instance without an organization', 'SHARED', [], undefined]
    ])('Edit of %s: the reason when it is disabled', async (_name, sharing, organizations, reason) => {
        servePolicy = () => ({ data: { internalDtrackLicensePolicy: POLICY } })
        const edit = byId(await mountSection([{ ...READY, sharing, organizations }]), 'edit-license-policy')
        expect(edit.attributes('disabled') !== undefined).toBe(!!reason)
        expect(edit.attributes('title') || undefined).toBe(reason)
    })

    it('is read again when the state of the instance changes', async () => {
        const policy = (syncState: string) => ({ data: { internalDtrackLicensePolicy: { ...POLICY, revision: 0,
            policy: { status: 'ACTIVE', unlistedLicenses: 'IGNORE', entries: [], lastUpdatedDate: AT, syncState, appliedAt: null } } } })
        servePolicy = () => policy('IN_EFFECT')
        const w = await mountSection([READY])
        expect(byId(w, 'license-policy-state').text()).toContain('IN_EFFECT')
        fire.mockResolvedValue({ isConfirmed: true })
        served = [{ ...READY, state: 'PENDING' }]
        servePolicy = () => policy('INSTANCE_NOT_READY')
        await byId(w, 'reset').trigger('click')
        await flushPromises()
        expect(byId(w, 'license-policy-state').text()).toContain('INSTANCE_NOT_READY')
    })

    it('is read again when the organizations of the instance or its mode change', async () => {
        const policy = (revision: number, status: string) => ({ data: { internalDtrackLicensePolicy: { ...POLICY, revision,
            policy: { status, unlistedLicenses: 'IGNORE', entries: [], lastUpdatedDate: AT, syncState: 'IN_EFFECT', appliedAt: null } } } })
        servePolicy = () => policy(0, 'ACTIVE')
        const w = await mountSection([READY])
        fire.mockResolvedValue({ isConfirmed: true })
        served = [{ ...READY, organizations: [], organizationCount: 0 }]
        servePolicy = () => policy(1, 'INACTIVE')
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(byId(w, 'license-policy-summary').text()).toBe('License policy: none. License violations are not reported.')
        served = [{ ...READY, sharing: 'SHARED', organizations: [], organizationCount: 0 }]
        servePolicy = () => policy(2, 'ACTIVE')
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(byId(w, 'license-policy-summary').text()).toBe('License policy: 0 denied, 0 allowed.')
    })
})
