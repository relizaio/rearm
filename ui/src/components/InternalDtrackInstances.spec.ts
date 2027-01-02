// @vitest-environment happy-dom
//
// System Settings, Internal Dependency-Track: hidden without an instance, what a quarantined or failing instance
// says, which actions it offers, how long the page keeps
// reading, where the license policy stands, and what is wrong with the scanning of an instance.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { print } from 'graphql'
import * as internalDtrack from '@/utils/internalDtrack'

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
/** what the query of the alerts answers: by the name of the instance, or a function that throws */
let serveAlerts: () => any
let servePolicy: () => any
let serveRules: () => any
const mounted: VueWrapper[] = []
async function mountSection (instances: any, props: any = {}) {
    served = instances
    const w = mount(InternalDtrackInstances, { props })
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
    serveRules = () => { throw NO_SUCH_FIELD }
    serveAlerts = () => ({})
    query.mockImplementation(async (o: any) => {
        if (o.query.definitions[0].name.value === 'internalDependencyTrackInstances') {
            if (served instanceof Error) throw served
            return { data: { internalDependencyTrackInstances: served } }
        }
        if (o.query.definitions[0].name.value === 'internalDtrackScanProfileAlerts') {
            const alerts = await serveAlerts()
            return { data: { internalDependencyTrackInstances: served.map((i: any) => ({ name: i.name, scanProfileAlerts: alerts[i.name] ?? [] })) } }
        }
        if (o.query.definitions[0].name.value === 'internalDtrackLicensePolicy') return servePolicy()
        if (o.query.definitions[0].name.value === 'internalDtrackComponentRules') return serveRules()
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

    it('leaves no button behind when Retry goes away and Assign organization comes in one read', async () => {
        const w = await mountSection([{ ...READY, lastError: 'UNREACHABLE', attempts: 1, nextAttemptAt: AT }])
        served = [{ ...READY, sharing: 'SHARED' }]
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(w.findAll('button').map(b => [b.text(), b.attributes('disabled')])).toEqual(
            ['Remove', 'Re-analyze', 'Reset', 'Assign organization', 'Set to exclusive'].map(text => [text, undefined]))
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
        expect(query).toHaveBeenCalledTimes(4)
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

    it.each([['SHARED', 'in all organizations on this instance.'], ['EXCLUSIVE', 'stay on Scan pending.']])('%s, not applied yet: who waits', async (sharing, end) => {
        servePolicy = () => ({ data: { internalDtrackLicensePolicy: { ...POLICY, policy: { status: 'ACTIVE', unlistedLicenses: 'FLAG', entries: [],
            lastUpdatedDate: AT, syncState: 'FAILED', appliedAt: null } } } })
        const text = byId(await mountSection([{ ...READY, sharing }]), 'license-policy-state').text()
        expect(text.endsWith(end), text).toBe(true)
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
        expect(byId(w, 'license-policy-summary').text()).toBe('License policy: none.')
        served = [{ ...READY, sharing: 'SHARED', organizations: [], organizationCount: 0 }]
        servePolicy = () => policy(2, 'ACTIVE')
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(byId(w, 'license-policy-summary').text()).toBe('License policy: 0 denied, 0 allowed.')
    })
})

describe('what is wrong with the scanning of an instance', () => {
    const alert = (kind: string, more = {}) => ({ kind, problem: null, step: null, error: null, httpStatus: null, source: null,
        extension: null, configKey: null, timeBudgetUsedUp: null, tokenSent: null, ...more })
    const NO_FIELD = Object.assign(new Error('Validation error (FieldUndefined@[internalDependencyTrackInstances/scanProfileAlerts]) : Field '
        + '\'scanProfileAlerts\' in type \'InternalDtrackInstance\' is undefined'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
    const LOAD_ERROR = 'scan-profile-alerts-load-error'
    const shown = (w: any) => w.findAll('[data-testid^="scan-profile-alert-"]').map((a: any) => a.attributes('data-testid'))
    const alertReads = () => query.mock.calls.map(c => c[0]).filter(o => o.query.definitions[0].name.value === 'internalDtrackScanProfileAlerts')

    it('stands under the instance it belongs to, one element for each; nothing is there for one without', async () => {
        serveAlerts = () => ({ default: [alert('TRIVY_UNREACHABLE'), alert('DOWNLOAD_FAILED', { source: 'nvd' })], third: [
            alert('DOWNLOAD_FAILED', { source: 'nvd' }), alert('DOWNLOAD_FAILED', { source: 'osv' })] })
        const w = await mountSection([READY, { ...READY, name: 'second' }, { ...READY, name: 'third' }])
        expect(shown(byId(w, 'internal-dtrack-default'))).toEqual(['scan-profile-alert-TRIVY_UNREACHABLE', 'scan-profile-alert-DOWNLOAD_FAILED'])
        expect(byId(w, 'scan-profile-alert-TRIVY_UNREACHABLE').text()).toBe('The backend cannot reach the configured Trivy server.')
        expect(shown(byId(w, 'internal-dtrack-second'))).toEqual([])
        expect(byId(w, 'internal-dtrack-second').find('.n-alert').exists()).toBe(false)
        const downloads = byId(w, 'internal-dtrack-third').findAll('.n-alert').map(a => a.text())
        expect(downloads).toHaveLength(2)
        expect(downloads[0]).toContain('from NVD')
        expect(downloads[1]).toContain('from OSV')
        expect(byId(w, LOAD_ERROR).exists()).toBe(false)
    })

    it('is read by a query of its own, past the cache; the list and the actions do not ask for it', async () => {
        await mountSection([READY])
        expect(alertReads()).toHaveLength(1)
        const root = alertReads()[0].query.definitions[0].selectionSet.selections[0]
        expect(root.name.value).toBe('internalDependencyTrackInstances')
        expect(root.selectionSet.selections.map((s: any) => s.name.value)).toEqual(['name', 'scanProfileAlerts'])
        expect(alertReads()[0].fetchPolicy).toBe('no-cache')
        for (const document of [internalDtrack.INTERNAL_DTRACK_INSTANCES_QUERY, internalDtrack.REQUEST_INTERNAL_DTRACK_ACTION,
            internalDtrack.REQUEST_INTERNAL_DTRACK_REANALYSIS]) expect(print(document)).not.toContain('scanProfileAlerts')
    })

    it.each([
        ['a backend that does not have the field', NO_FIELD, false],
        ['a network error', new Error('Failed to fetch'), true],
        ['a server error', new Error('Internal server error (ref 3f9a1c2e)'), true]
    ])('%s: the list and its buttons work as before', async (_name, failure, says) => {
        serveAlerts = () => { throw failure }
        fire.mockResolvedValue({ isConfirmed: true })
        const w = await mountSection([{ ...READY, lastError: 'UNREACHABLE' }])
        expect(shown(byId(w, 'internal-dtrack-default'))).toEqual([])
        expect(byId(w, LOAD_ERROR).exists()).toBe(says)
        if (says) expect(byId(w, LOAD_ERROR).text()).toBe('Could not load the alerts.')
        expect(byId(w, 'internal-dtrack-load-error').exists()).toBe(false)
        expect(console.error).toHaveBeenCalledTimes(says ? 1 : 0)
        for (const id of ['retry', 'reanalyze', 'reset']) {
            await byId(w, id).trigger('click')
            await flushPromises()
        }
        expect(sent()).toEqual([['requestInternalDtrackAction', { name: 'default', action: 'RETRY' }],
            ['requestInternalDtrackReanalysis', { name: 'default' }], ['requestInternalDtrackAction', { name: 'default', action: 'RESET' }]])
        expect(alertReads()).toHaveLength(4)
    })

    it('does not hold up the buttons while it is read', async () => {
        serveAlerts = () => new Promise(() => undefined)
        const w = await mountSection([READY])
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(sent()).toHaveLength(1)
        expect(byId(w, 'reanalyze').attributes('disabled')).toBeUndefined()
    })

    it('is read again after an action and with the list, and never on a timer of its own', async () => {
        serveAlerts = () => ({ default: [alert('PASS_FAILING')] })
        const w = await mountSection([READY])
        await vi.advanceTimersByTimeAsync(60_000)
        expect(alertReads()).toHaveLength(1)
        serveAlerts = () => ({})
        served = [{ ...READY, state: 'PENDING' }]
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        expect(alertReads()).toHaveLength(2)
        expect(shown(w)).toEqual([])
        await vi.advanceTimersByTimeAsync(10_000)
        expect(alertReads()).toHaveLength(3)
    })

    it('a later read that fails keeps the last answer and says so, until one succeeds or the backend does not know the field', async () => {
        serveAlerts = () => ({ default: [alert('DOWNLOAD_LATE')] })
        const w = await mountSection([{ ...READY, state: 'PENDING' }])
        for (const next of [() => ({ default: [alert('DOWNLOAD_LATE')] }), () => { throw NO_FIELD }]) {
            serveAlerts = () => { throw new Error('Failed to fetch') }
            await vi.advanceTimersByTimeAsync(10_000)
            expect(byId(w, LOAD_ERROR).exists()).toBe(true)
            expect(shown(byId(w, 'internal-dtrack-default'))).toEqual(['scan-profile-alert-DOWNLOAD_LATE'])
            serveAlerts = next
            await vi.advanceTimersByTimeAsync(10_000)
            expect(byId(w, LOAD_ERROR).exists()).toBe(false)
        }
    })

    it('an answer that a later read overtook is not shown', async () => {
        const answers: ((v: any) => void)[] = []
        serveAlerts = () => new Promise(r => answers.push(r))
        const w = await mountSection([READY])
        await byId(w, 'reanalyze').trigger('click')
        await flushPromises()
        answers[1]({})
        await flushPromises()
        answers[0]({ default: [alert('DOWNLOAD_LATE')] })
        await flushPromises()
        expect(shown(w)).toEqual([])
    })

    it('is not asked for without an instance', async () => {
        await mountSection([])
        expect(alertReads()).toEqual([])
    })
})

describe('the package rules of an instance', () => {
    const RULES = { revision: 1, rules: [], unreadable: false, maxRules: 50, lastError: null, appliedAt: null, groups: 0, groupsNotJudged: 0, groupsFailing: 0,
        groupsAtRest: 0, dataLoading: false, waitingSince: null, usedWork: 0, maxWork: 1, usedWorkPerVulnerability: 0, maxWorkPerVulnerability: 1 }
    const reads = (name: string) => query.mock.calls.filter(c => c[0].query.definitions[0].name.value === name).length
    const settings = async (installationType: string) => {
        served = [READY]
        vi.spyOn(store, 'dispatch').mockResolvedValue(undefined as any)
        store.commit('SET_MY_USER', { uuid: 'u', installationType, isGlobalAdmin: true })
        const w = mount(SystemSettings, { global: { plugins: [store] } })
        mounted.push(w)
        await flushPromises()
        return w
    }

    it('stand on System Settings where the edition has them, and are not asked for elsewhere', async () => {
        serveRules = () => ({ data: { internalDtrackComponentRules: RULES } })
        expect(byId(await settings('OSS'), 'package-rules').exists()).toBe(false)
        expect(reads('internalDtrackComponentRules')).toBe(0)
        expect(byId(await settings('MANAGED_SERVICE'), 'package-rules').exists()).toBe(true)
    })

    it('are absent on an older backend, and the rest of the section stands', async () => {
        const w = await settings('MANAGED_SERVICE')
        // with and without the field of a later version
        expect(reads('internalDtrackComponentRules')).toBe(2)
        expect(byId(w, 'package-rules').exists()).toBe(false)
        expect(byId(w, 'internal-dtrack').text()).toContain('READY')
        expect(byId(w, 'reanalyze').exists()).toBe(true)
    })

    it('are read again after the license policy was saved, and the other way round', async () => {
        serveRules = () => ({ data: { internalDtrackComponentRules: RULES } })
        const w = await mountSection([READY], { packageRules: true })
        const [policy, rules] = ['InternalDtrackLicensePolicy', 'InternalDtrackComponentRules'].map(name => w.findComponent({ name }))
        expect([reads('internalDtrackLicensePolicy'), reads('internalDtrackComponentRules')]).toEqual([1, 1])
        policy.vm.$emit('saved')
        await flushPromises()
        expect([reads('internalDtrackLicensePolicy'), reads('internalDtrackComponentRules')]).toEqual([1, 2])
        rules.vm.$emit('saved')
        await flushPromises()
        expect([reads('internalDtrackLicensePolicy'), reads('internalDtrackComponentRules')]).toEqual([2, 2])
    })

    it('cannot be changed on an exclusive instance without an organization, and the page says why', async () => {
        serveRules = () => ({ data: { internalDtrackComponentRules: RULES } })
        const blocked = async (instance: any) => {
            const w = await mountSection([{ ...READY, ...instance }], { packageRules: true })
            return [byId(w, 'add-rule').attributes('disabled') !== undefined, byId(w, 'package-rules-blocked').exists() && byId(w, 'package-rules-blocked').text()]
        }
        expect(await blocked({ sharing: 'EXCLUSIVE', organizations: [] })).toEqual([true, 'Assign the instance to an organization, or set it to shared, first.'])
        expect(await blocked({ sharing: 'SHARED', organizations: [] })).toEqual([false, false])
        expect(await blocked({ sharing: 'EXCLUSIVE', organizations: [{ uuid: 'o', name: 'Org', origin: 'MANUAL' }] })).toEqual([false, false])
    })

    it('are not there for an instance that left the deployment configuration', async () => {
        serveRules = () => ({ data: { internalDtrackComponentRules: RULES } })
        expect(byId(await mountSection([{ ...READY, configPresence: 'MISSING' }], { packageRules: true }), 'package-rules').exists()).toBe(false)
    })
})
