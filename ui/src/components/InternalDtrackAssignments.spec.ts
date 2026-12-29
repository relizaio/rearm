// @vitest-environment happy-dom
//
// System Settings, Internal Dependency-Track: which organizations use an instance, and the confirmed changes of that. The
// texts of the confirmations, case by case, are in internalDtrackAssignment.spec.ts.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NSelect } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
const { default: InternalDtrackInstances } = await import('./InternalDtrackInstances.vue')

const AT = '2026-12-01T10:00:00Z'
const ACME = { uuid: 'u-acme', name: 'Acme', assignedAt: AT, origin: 'ADMINISTRATOR' }
const BETA = { uuid: 'u-beta', name: '<b>Beta</b>', assignedAt: AT, origin: 'ADMINISTRATOR' }
const GAMMA = { uuid: 'u-gamma', name: 'Gamma', assignedAt: null, origin: null }
const BUILT_IN = { uuid: '00000000-0000-0000-0000-000000000001', name: 'User Organization' }
const PLACEHOLDER = { uuid: '00000000-0000-0000-0000-000000000000', name: 'External' }
const instance = (name: string, sharing: string, organizations: any[] = [], more = {}) => ({ name, uri: 'http://dt:8080',
    configPresence: 'CONFIGURED', state: 'READY', stateSince: AT, health: 'REACHABLE', dtrackRelease: '5.2.3', failureReason: null,
    failureFindings: null, lastError: null, attempts: 0, nextAttemptAt: null, apiKeyPublicId: 'p', bootstrappedAt: AT, lastVerifiedAt: AT,
    requestedAction: 'NONE', reanalysisRequestedAt: null, reanalysisDoneAt: null, organizationCount: organizations.length, sharing, organizations, ...more })
const REFUSED = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })

/** What the server answers per operation: a value, an Error, or a function. */
let served: Record<string, any>
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const FIELD: Record<string, string> = { AllOrganizations: 'allOrganizations', dependencyTrackAssignment: 'dependencyTrackInstance' }
const reads = (name: string) => query.mock.calls.filter(c => operation(c[0]) === name)
const sent = () => mutate.mock.calls.map(c => [operation(c[0]), c[0].variables])
const mounted: VueWrapper[] = []

async function open (instances: any[]) {
    served.internalDependencyTrackInstances = instances
    const w = mount(InternalDtrackInstances, { attachTo: document.body, global: { stubs: { InternalDtrackLicensePolicy: true } } })
    mounted.push(w)
    await flushPromises()
    return w
}
const block = (w: VueWrapper, name: string) => w.find(`[data-testid="internal-dtrack-${name}"]`)
const inBlock = (w: VueWrapper, name: string, id: string) => block(w, name).find(`[data-testid="${id}"]`)
const inDialog = (id: string) => document.body.querySelector<HTMLElement>(`[data-testid="${id}"]`)
async function press (w: VueWrapper, name: string, id: string) {
    await inBlock(w, name, id).trigger('click')
    await flushPromises()
}
async function choose (w: VueWrapper, uuid: string) {
    w.findComponent(NSelect).vm.$emit('update:value', uuid)
    await flushPromises()
}
async function proceed () {
    inDialog('assign-continue')!.click()
    await flushPromises()
}
const confirmations = () => fire.mock.calls.map(c => c[0]).filter(o => o.showCancelButton)
const errors = () => fire.mock.calls.map(c => c[0]).filter(o => o.icon === 'error').map(o => o.text)

beforeEach(() => {
    served = { internalDtrackUnassignedOrganizations: [], AllOrganizations: [ACME, BETA, GAMMA], dependencyTrackAssignment: { mode: 'NONE' },
        internalDtrackLicensePolicy: { policy: null } }
    query.mockImplementation(async (o: any) => {
        const name = operation(o)
        if (name === 'internalDtrackScanProfileAlerts') return { data: { internalDependencyTrackInstances: [] } }
        const answer = typeof served[name] === 'function' ? await served[name](o.variables) : served[name]
        if (answer instanceof Error) throw answer
        return { data: { [FIELD[name] ?? name]: answer } }
    })
    mutate.mockResolvedValue({ data: {} })
    fire.mockResolvedValue({ isConfirmed: false })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire]) m.mockReset()
})

describe('what is shown', () => {
    it('the mode, the organizations, how one was assigned and how many do not use the instance', async () => {
        const w = await open([
            instance('one', 'EXCLUSIVE', [{ ...ACME, origin: 'AUTOMATIC' }]),
            instance('two', 'SHARED', [BETA, { ...GAMMA, name: null }], { organizationCount: 1 }),
            instance('three', 'SHARED')])
        expect(inBlock(w, 'one', 'sharing').text()).toBe('Exclusive')
        expect(inBlock(w, 'one', 'organizations').text()).toContain('Acme(assigned automatically: the only organization)')
        expect(inBlock(w, 'one', 'not-using').exists()).toBe(false)
        expect(inBlock(w, 'two', 'sharing').text()).toBe('Shared')
        for (const text of ['<b>Beta</b>', 'u-gamma', '(1 of them do not use it: an external Dependency-Track is set, or the organization is archived)']) {
            expect(inBlock(w, 'two', 'organizations').text()).toContain(text)
        }
        expect(inBlock(w, 'two', 'organizations').text()).not.toContain('automatically')
        expect(inBlock(w, 'three', 'organizations').text()).toBe('Shared none')
    })

    it('what an instance costs and who changes its license policy, once', async () => {
        const w = await open([instance('one', 'EXCLUSIVE'), instance('two', 'SHARED')])
        expect(w.findAll('[data-testid="internal-dtrack-hint"]').map(h => h.text())).toEqual(['Instances are created in the deployment '
            + 'configuration (the Helm values or the Compose overlay), not here. One more instance is one more Dependency-Track API server '
            + '(about 2 GB of memory and 4 cores) with its own database (4 GB or more) and its own copy of the vulnerability data. An instance '
            + 'is used by one organization, or, when you set it to shared, by several: they then share its capacity and one license policy, '
            + 'which the administrators of each of these organizations can change.'])
    })

    it('the organizations nobody scans; nothing when there is none or the query fails', async () => {
        const id = '[data-testid="unassigned-organizations"]'
        expect((await open([instance('one', 'SHARED')])).find(id).exists()).toBe(false)
        served.internalDtrackUnassignedOrganizations = [BETA, GAMMA]
        expect((await open([instance('one', 'SHARED')])).find(id).text())
            .toBe('Not scanned by an internal Dependency-Track: <b>Beta</b>, Gamma. Assign each an instance, or leave it so.')
        served.internalDtrackUnassignedOrganizations = REFUSED
        const w = await open([instance('one', 'SHARED')])
        expect(w.find(id).exists()).toBe(false)
        expect(w.find('.text-danger').exists()).toBe(false)
    })

    it('the changes each instance offers', async () => {
        const w = await open([instance('empty', 'EXCLUSIVE'), instance('used', 'EXCLUSIVE', [ACME]), instance('shared', 'SHARED', [BETA]),
            instance('two', 'SHARED', [GAMMA, BUILT_IN]), instance('absent', 'SHARED', [{ ...ACME, uuid: 'x' }], { configPresence: 'ABSENT', organizationCount: 0 })])
        const offered = (name: string) => block(w, name).findAll('button').map(b => b.text()).filter(t => !['Re-analyze', 'Reset'].includes(t))
        expect(offered('empty')).toEqual(['Assign organization', 'Set to shared'])
        expect(offered('used')).toEqual(['Remove', 'Set to shared'])
        expect(offered('shared')).toEqual(['Remove', 'Assign organization', 'Set to exclusive'])
        expect(offered('two')).toEqual(['Remove', 'Remove', 'Assign organization'])
        expect(offered('absent')).toEqual(['Remove'])
        expect(inBlock(w, 'absent', 'not-using').exists()).toBe(false)
    })
})

describe('the assign dialog', () => {
    it('offers every organization but the placeholder and those already on the instance, and says where the others are', async () => {
        served.AllOrganizations = [PLACEHOLDER, GAMMA, BETA, ACME]
        const w = await open([instance('one', 'SHARED', [BETA]), instance('two', 'EXCLUSIVE', [ACME])])
        await press(w, 'one', 'assign')
        expect(w.findComponent(NSelect).props('options')).toEqual([
            { value: 'u-acme', label: 'Acme (on two)' }, { value: 'u-gamma', label: 'Gamma' }])
    })

    it('says why an organization it offers is not listed as unscanned', async () => {
        served.AllOrganizations = [ACME, BETA, GAMMA, BUILT_IN]
        served.internalDtrackUnassignedOrganizations = [GAMMA]
        const w = await open([instance('one', 'SHARED', [ACME])])
        await press(w, 'one', 'assign')
        expect(inDialog('assign-not-listed')!.textContent).toBe('Also offered: <b>Beta</b>, User Organization. They are not listed as '
            + 'unscanned because each of them uses an external Dependency-Track, is the built-in organization without users and components, '
            + 'or is waiting for the automatic first assignment.')
    })

    it('says nothing of the kind when all are listed, or when the list is not known', async () => {
        served.internalDtrackUnassignedOrganizations = [ACME, BETA, GAMMA]
        await press(await open([instance('one', 'SHARED')]), 'one', 'assign')
        expect(inDialog('assign-not-listed')).toBeNull()
        mounted.splice(0).forEach(w => w.unmount())
        served.internalDtrackUnassignedOrganizations = new Error('down')
        await press(await open([instance('one', 'SHARED')]), 'one', 'assign')
        expect(inDialog('assign-not-listed')).toBeNull()
    })

    it.each([['an empty list', []], ['null', null], ['a backend that does not serve them', REFUSED], ['only the placeholder', [PLACEHOLDER]]])(
        'no organization to offer: %s', async (_n, answer) => {
            served.AllOrganizations = answer
            const w = await open([instance('one', 'SHARED')])
            await press(w, 'one', 'assign')
            expect(inDialog('assign-none')!.textContent).toBe('No organization can be listed here.')
            expect(w.findComponent(NSelect).exists()).toBe(false)
            expect(inDialog('assign-continue')!.hasAttribute('disabled')).toBe(true)
        })

    it('a failed read of the organizations is an error, not an empty list', async () => {
        served.AllOrganizations = new Error('down')
        await press(await open([instance('one', 'SHARED')]), 'one', 'assign')
        expect(inDialog('assign-load-error')!.textContent).toBe('down')
        expect(inDialog('assign-none')).toBeNull()
    })

    it('cancel closes it and sends nothing', async () => {
        const w = await open([instance('one', 'SHARED')])
        await press(w, 'one', 'assign')
        await choose(w, 'u-acme')
        inDialog('assign-cancel')!.click()
        await flushPromises()
        expect(w.findComponent(NSelect).exists()).toBe(false)
        expect(fire).not.toHaveBeenCalled()
        expect(mutate).not.toHaveBeenCalled()
    })
})

describe('assigning', () => {
    async function chosen (instances: any[], name: string, org: string) {
        const w = await open(instances)
        await press(w, name, 'assign')
        await choose(w, org)
        return w
    }

    it('asks first: cancelling sends nothing, confirming assigns and reads the list again', async () => {
        const w = await chosen([instance('one', 'EXCLUSIVE')], 'one', 'u-acme')
        await proceed()
        expect(confirmations()).toEqual([{ titleText: 'Assign Acme to one?', icon: 'warning', showCancelButton: true, confirmButtonText: 'Yes, assign',
            text: 'Acme will be scanned by one: its SBOM data is uploaded there. It starts with the license policy it had when it last used an '
                + 'internal Dependency-Track, if any; its administrators can change it.' }])
        expect(w.findComponent(NSelect).exists()).toBe(false)
        expect(mutate).not.toHaveBeenCalled()

        fire.mockResolvedValue({ isConfirmed: true })
        await press(w, 'one', 'assign')
        await choose(w, 'u-acme')
        mutate.mockImplementation(async () => { served.internalDependencyTrackInstances = [instance('one', 'EXCLUSIVE', [ACME])]; return { data: {} } })
        await proceed()
        expect(sent()).toEqual([['assignInternalDtrackInstance', { name: 'one', org: 'u-acme' }]])
        expect(inBlock(w, 'one', 'organizations').text()).toContain('Acme')
    })

    it('warns that a kept license policy is removed when an organization joins a shared instance', async () => {
        await chosen([instance('one', 'SHARED', [ACME])], 'one', 'u-beta')
        await proceed()
        expect(confirmations()[0].titleText).toBe('Assign <b>Beta</b> to one?')
        expect(confirmations()[0].text).toBe('<b>Beta</b> will be scanned by one, together with Acme: its SBOM data is uploaded there. '
            + 'The license policy of one applies to it. Its administrators can change that policy, for every organization on one. '
            + 'A license policy kept for <b>Beta</b> from earlier is removed.')
        expect(confirmations()[0].html).toBeUndefined()
    })

    it('a move names the instance left', async () => {
        await chosen([instance('one', 'EXCLUSIVE', [ACME]), instance('two', 'EXCLUSIVE')], 'two', 'u-acme')
        await proceed()
        expect(confirmations()[0]).toMatchObject({ titleText: 'Move Acme from one to two?', confirmButtonText: 'Yes, move' })
        expect(confirmations()[0].text).toContain('Its license policy moves to two and is removed from one.')
    })

    it('reads the external integration of the organization and the state of the license policy of the instance', async () => {
        served.dependencyTrackAssignment = (v: any) => ({ mode: v.org === 'u-gamma' ? 'EXTERNAL' : 'NONE' })
        served.internalDtrackLicensePolicy = (v: any) => ({ policy: { syncState: v.name === 'two' ? 'FAILED' : 'IN_EFFECT' } })
        await chosen([instance('one', 'SHARED'), instance('two', 'SHARED')], 'two', 'u-gamma')
        await proceed()
        expect(confirmations()[0].text).toContain('Gamma is assigned to two. It uses an external Dependency-Track now; two is used only if that integration is deleted.')
        expect(confirmations()[0].text).toContain('could not be applied in its Dependency-Track (FAILED)')
    })

    it('follows the list read for the confirmation, not the one the page or the dialog had', async () => {
        await chosen([instance('one', 'EXCLUSIVE', [ACME]), instance('two', 'EXCLUSIVE')], 'two', 'u-acme')
        served.internalDependencyTrackInstances = [instance('one', 'EXCLUSIVE', [ACME]), instance('two', 'SHARED', [GAMMA])]
        const before = reads('internalDependencyTrackInstances').length
        await proceed()
        expect(reads('internalDependencyTrackInstances')).toHaveLength(before + 1)
        expect(confirmations()[0].text).toContain('The license policy of two will apply to it. Its own license policy on one stops applying and is removed.')
    })

    it.each([
        ['the instance got an organization', [instance('one', 'EXCLUSIVE', [GAMMA])],
            'This instance is used by another organization. Set it to shared before assigning a second organization.'],
        ['the organization is there already', [instance('one', 'SHARED', [ACME])], 'Acme is already assigned to one.'],
        ['the instance left the configuration', [instance('one', 'EXCLUSIVE', [], { configPresence: 'ABSENT' })], 'one is not in the deployment configuration any more.']
    ])('meanwhile %s: says so and asks nothing', async (_n, now, text) => {
        await chosen([instance('one', 'EXCLUSIVE')], 'one', 'u-acme')
        served.internalDependencyTrackInstances = now
        await proceed()
        expect(inDialog('assign-error')!.textContent).toBe(text)
        expect(fire).not.toHaveBeenCalled()
    })

    it.each(['internalDependencyTrackInstances', 'dependencyTrackAssignment', 'internalDtrackLicensePolicy'])(
        'a failed read of %s: the error, no confirmation, and it can be tried again', async (name) => {
            const w = await chosen([instance('one', 'EXCLUSIVE')], 'one', 'u-acme')
            const before = served[name]
            served[name] = new Error('down')
            await proceed()
            expect(inDialog('assign-error')!.textContent).toBe('down')
            expect(fire).not.toHaveBeenCalled()
            expect(w.findComponent(NSelect).props('value')).toBe('u-acme')
            served[name] = before
            await proceed()
            expect(confirmations()).toHaveLength(1)
        })

    it('a slow read: the choice is locked, and closing the dialog drops the confirmation', async () => {
        const w = await chosen([instance('one', 'EXCLUSIVE')], 'one', 'u-acme')
        let answer!: (v: any) => void
        served.dependencyTrackAssignment = () => new Promise(r => { answer = r })
        await proceed()
        expect(w.findComponent(NSelect).props('disabled')).toBe(true)
        expect(fire).not.toHaveBeenCalled()
        inDialog('assign-cancel')!.click()
        await flushPromises()
        answer({ mode: 'NONE' })
        await flushPromises()
        expect(fire).not.toHaveBeenCalled()
        expect(mutate).not.toHaveBeenCalled()
    })

    it.each(['The assignment changed in the meantime. Reload.', 'Organization not found'])('shows the refusal of the server as it is: %s', async (message) => {
        await chosen([instance('one', 'EXCLUSIVE')], 'one', 'u-acme')
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockRejectedValue(new Error(message))
        await proceed()
        expect(errors()).toEqual([message])
    })

    it('reads the list again after a refusal: it was out of date', async () => {
        const w = await chosen([instance('one', 'EXCLUSIVE')], 'one', 'u-acme')
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockImplementation(async () => {
            served.internalDependencyTrackInstances = [instance('one', 'EXCLUSIVE', [BETA])]
            throw new Error('refused')
        })
        await proceed()
        await flushPromises()
        expect(errors()).toEqual(['refused'])
        expect(inBlock(w, 'one', 'organizations').text()).toContain('<b>Beta</b>')
    })
})

describe('removing an organization', () => {
    const KEPT = ' Its license policy is kept and applies again when it is assigned an instance of its own; one is left without one.'

    it('asks first, then removes', async () => {
        const w = await open([instance('one', 'EXCLUSIVE', [ACME])])
        await press(w, 'one', 'remove')
        expect(confirmations()).toEqual([{ titleText: 'Remove Acme from one?', icon: 'warning', showCancelButton: true, confirmButtonText: 'Yes, remove',
            text: 'Acme will no longer be scanned by an internal Dependency-Track, and will see a warning that says so. Findings already stored '
                + 'stay and are no longer updated.' + KEPT }])
        expect(mutate).not.toHaveBeenCalled()
        fire.mockResolvedValue({ isConfirmed: true })
        await press(w, 'one', 'remove')
        expect(sent()).toEqual([['unassignInternalDtrackOrganization', { org: 'u-acme' }]])
    })

    it.each([
        ['external', [ACME], 'EXTERNAL', 'CONFIGURED', 'Acme is no longer assigned to one. It uses an external Dependency-Track now and nothing changes for it until that integration is deleted.'],
        ['external, on an instance that left the configuration', [ACME], 'EXTERNAL', 'ABSENT', 'Acme is no longer assigned to one. It uses an external Dependency-Track now and nothing changes for it until that integration is deleted.'],
        ['archived', [BETA], 'NONE', 'CONFIGURED', 'Acme is archived and is no longer assigned to one.'],
        ['archived with an external integration', [BETA], 'EXTERNAL', 'CONFIGURED', 'Acme is archived and is no longer assigned to one.'],
        ['archived, on an instance that left the configuration', [BETA], 'NONE', 'ABSENT', 'Acme is archived and is no longer assigned to one.'],
        ['on an instance that left the configuration', [ACME], 'NONE', 'ABSENT', 'Acme is no longer assigned to one, which is not in the deployment configuration any more. Findings already stored stay and are no longer updated.'],
        ['a backend that does not list the organizations', REFUSED, 'EXTERNAL', 'CONFIGURED', 'Acme is no longer assigned to one, which it did not use. Nothing else changes for it.']
    ])('%s', async (_n, all, mode, configPresence, text) => {
        served.AllOrganizations = all
        served.dependencyTrackAssignment = { mode }
        const w = await open([instance('one', 'EXCLUSIVE', [ACME], { configPresence, organizationCount: 0 })])
        await press(w, 'one', 'remove')
        expect(confirmations()[0].text).toBe(text + KEPT)
    })

    it('follows the mode read for the confirmation', async () => {
        const w = await open([instance('one', 'EXCLUSIVE', [ACME])])
        served.internalDependencyTrackInstances = [instance('one', 'SHARED', [ACME])]
        await press(w, 'one', 'remove')
        expect(confirmations()[0].text).toContain('The license policy of one stays for the organizations that use it. A copy is kept for Acme.')
    })

    it.each([['moved', [instance('one', 'EXCLUSIVE'), instance('two', 'SHARED', [ACME])]], ['removed', [instance('one', 'EXCLUSIVE')]]])(
        'an organization that was %s meanwhile is not removed', async (_n, now) => {
            const w = await open([instance('one', 'EXCLUSIVE', [ACME])])
            served.internalDependencyTrackInstances = now
            await press(w, 'one', 'remove')
            expect(errors()).toEqual(['The assignment changed in the meantime. The list shows it as it is now.'])
            expect(confirmations()).toEqual([])
            expect(inBlock(w, 'one', 'organizations').text()).toBe('Exclusive none')
        })

    it.each(['internalDependencyTrackInstances', 'AllOrganizations', 'dependencyTrackAssignment'])('a failed read of %s: the error and no confirmation', async (name) => {
        const w = await open([instance('one', 'EXCLUSIVE', [ACME])])
        served[name] = new Error('down')
        await press(w, 'one', 'remove')
        expect(errors()).toEqual(['down'])
        expect(confirmations()).toEqual([])
        expect(mutate).not.toHaveBeenCalled()
        expect(inBlock(w, 'one', 'remove').attributes('disabled')).toBeUndefined()
    })

    it('a slow read: nothing else can be pressed, and leaving the page drops the confirmation', async () => {
        const w = await open([instance('one', 'EXCLUSIVE', [ACME])])
        let answer!: (v: any) => void
        served.dependencyTrackAssignment = () => new Promise(r => { answer = r })
        await press(w, 'one', 'remove')
        expect(block(w, 'one').findAll('button').every(b => b.attributes('disabled') !== undefined)).toBe(true)
        mounted.splice(0).forEach(x => x.unmount())
        answer({ mode: 'NONE' })
        await flushPromises()
        expect(fire).not.toHaveBeenCalled()
    })
})

describe('the mode', () => {
    it.each([
        ['EXCLUSIVE', [ACME], 'SHARED', 'Set one to shared?', 'Yes, set to shared', 'can then change its license policy, and each change applies to all of them. The members of'],
        ['SHARED', [ACME], 'EXCLUSIVE', 'Set one to exclusive?', 'Yes, set to exclusive', 'Only Acme can then use one.'],
        ['SHARED', [], 'EXCLUSIVE', 'Set one to exclusive?', 'Yes, set to exclusive', 'Only one organization can then use one.']
    ])('%s with %o to %s, after the confirmation', async (from, orgs, to, titleText, confirmButtonText, text) => {
        const w = await open([instance('one', from, orgs)])
        await press(w, 'one', 'set-sharing')
        expect(confirmations()[0]).toMatchObject({ titleText, confirmButtonText })
        expect(confirmations()[0].text).toContain(text)
        expect(mutate).not.toHaveBeenCalled()
        fire.mockResolvedValue({ isConfirmed: true })
        await press(w, 'one', 'set-sharing')
        expect(sent()).toEqual([['setInternalDtrackInstanceSharing', { name: 'one', sharing: to }]])
    })

    it.each([
        ['it has the mode already', 'SHARED', [instance('one', 'EXCLUSIVE', [ACME])], 'The assignment changed in the meantime. The list shows it as it is now.'],
        ['a second organization came', 'SHARED', [instance('one', 'SHARED', [ACME, BETA])], 'More than one organization uses this instance. Remove assignments until one is left.'],
        ['the read fails', 'SHARED', new Error('down'), 'down']
    ])('meanwhile %s: the error and no confirmation', async (_n, from, now, text) => {
        const w = await open([instance('one', from, [ACME])])
        served.internalDependencyTrackInstances = now
        await press(w, 'one', 'set-sharing')
        expect(errors()).toEqual([text])
        expect(confirmations()).toEqual([])
    })

    it('shows the refusal of the server', async () => {
        const w = await open([instance('one', 'SHARED', [ACME])])
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockRejectedValue(new Error('More than one organization uses this instance. Remove assignments until one is left.'))
        await press(w, 'one', 'set-sharing')
        expect(errors()).toEqual(['More than one organization uses this instance. Remove assignments until one is left.'])
    })
})

describe('with package rules', () => {
    const RULE = { id: 'r1', name: 'No left-pad', status: 'ACTIVE' }
    const rules = (syncState: string) => ({ rules: [{ ...RULE, syncState }] })
    async function openWithRules (instances: any[]) {
        served.internalDependencyTrackInstances = instances
        const w = mount(InternalDtrackInstances, { props: { packageRules: true }, attachTo: document.body,
            global: { stubs: { InternalDtrackLicensePolicy: true, InternalDtrackComponentRules: true } } })
        mounted.push(w)
        await flushPromises()
        return w
    }
    async function assignTo (instances: any[], name: string, org: string) {
        const w = await openWithRules(instances)
        await press(w, name, 'assign')
        await choose(w, org)
        await proceed()
    }

    beforeEach(() => { served.internalDtrackComponentRules = rules('IN_EFFECT') })

    it('the hint and every confirmation speak of them', async () => {
        const w = await openWithRules([instance('one', 'SHARED', [ACME]), instance('two', 'EXCLUSIVE')])
        expect(w.find('[data-testid="internal-dtrack-hint"]').text()).toContain('one license policy and one set of package rules')
        await press(w, 'one', 'remove')
        await press(w, 'one', 'set-sharing')
        await press(w, 'two', 'set-sharing')
        await press(w, 'two', 'assign')
        await choose(w, 'u-acme')
        await proceed()
        const texts = ['A copy of both is kept for Acme.', 'Its license policy and package rules stay', 'change and delete all of its package rules',
            'a copy of the license policy and package rules of one']
        expect(confirmations()).toHaveLength(texts.length)
        texts.forEach((text, n) => expect(confirmations()[n].text).toContain(text))
    })

    it.each(['PENDING', 'FAILED'])('rules that read %s are told where no license policy is stored', async (state) => {
        served.internalDtrackComponentRules = (v: any) => rules(v.name === 'two' ? state : 'IN_EFFECT')
        await assignTo([instance('one', 'SHARED'), instance('two', 'SHARED')], 'two', 'u-acme')
        expect(confirmations()[0].text).toContain(`(${state})`)
        expect(confirmations()[0].text).toContain('violations of earlier package rules.')
    })

    it.each([
        ['rules that are applied', rules('IN_EFFECT')],
        ['no rules', { rules: [] }],
        ['only rules that are switched off', rules('DISABLED')],
        ['an instance without an answer', null],
        ['a backend without package rules', REFUSED]
    ])('%s: nothing is said about an earlier change', async (_n, answer) => {
        served.internalDtrackComponentRules = answer
        await assignTo([instance('two', 'SHARED')], 'two', 'u-acme')
        expect(confirmations()[0].text).toMatch(/release rules that read them can act on them\.$/)
    })

    it('a failed read of the rules: the error and no confirmation', async () => {
        served.internalDtrackComponentRules = new Error('down')
        await assignTo([instance('two', 'SHARED')], 'two', 'u-acme')
        expect(inDialog('assign-error')!.textContent).toBe('down')
        expect(fire).not.toHaveBeenCalled()
    })

    it('an edition without them does not ask for them', async () => {
        const w = await open([instance('one', 'SHARED')])
        await press(w, 'one', 'assign')
        await choose(w, 'u-acme')
        await proceed()
        expect(confirmations()[0].text).not.toContain('package rules')
        expect(reads('internalDtrackComponentRules')).toHaveLength(0)
    })
})
