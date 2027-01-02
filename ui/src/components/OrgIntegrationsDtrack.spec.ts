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
const { scanningChanges } = await import('../utils/internalDtrackApi')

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
/** the policy as administrators of the organization read it; an Error is a refused query */
let policyForAdmin: any
/** the package rules as those administrators read them */
let rules: any
/** the organization's instance as its administrators read it; an Error is a refused query */
let assigned: any
/** the check before the internal instance is chosen; an Error is a refused query, by default as of a backend without the choice */
let moveCheck: any
/** the kinds of what is wrong with the scanning; an Error is a failed query */
let kinds: any
/** the batches at rest; an Error is a failed query */
let batches: any
/** how many components are not sent; an Error is a failed query, by default as of a backend that does not say it */
let notScanned: any
/** the package exclusions; an Error is a refused query, by default as of a backend without them */
let exclusions: any
/** the entries of that list by package URL, likewise */
let patterns: any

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
    policyForAdmin = new Error('Validation error')
    assigned = new Error('Validation error')
    moveCheck = new Error('Validation error')
    kinds = []
    batches = []
    notScanned = new Error('Validation error')
    exclusions = new Error('Validation error: packageExclusions')
    patterns = new Error('Validation error')
    query.mockImplementation(async (o: any) => {
        switch (operation(o)) {
        case 'dependencyTrackStatus':
            if (status instanceof Error) throw status
            return { data: { dependencyTrackStatus: status } }
        case 'dependencyTrackInstance':
            if (assigned instanceof Error) throw assigned
            return { data: { dependencyTrackInstance: assigned } }
        case 'dependencyTrackMoveCheck':
            if (moveCheck instanceof Error) throw moveCheck
            return { data: { dependencyTrackMoveCheck: moveCheck } }
        case 'dependencyTrackScanProfileAlertKinds':
            if (kinds instanceof Error) throw kinds
            return { data: { dependencyTrackScanProfileAlertKinds: kinds } }
        case 'dependencyTrackBucketsAtRest':
            if (batches instanceof Error) throw batches
            return { data: { dependencyTrackBucketsAtRest: await batches } }
        case 'dependencyTrackComponentsNotScanned':
            if (notScanned instanceof Error) throw notScanned
            return { data: { dependencyTrackComponentsNotScanned: await notScanned } }
        case 'packagePatterns':
            if (patterns instanceof Error) throw patterns
            return { data: { packagePatterns: patterns } }
        case 'packageExclusions':
            if (exclusions instanceof Error) throw exclusions
            return { data: { packageExclusions: exclusions } }
        case 'dependencyTrackLicensePolicy':
            if (policy instanceof Error) throw policy
            return { data: { dependencyTrackLicensePolicy: policy } }
        case 'dependencyTrackLicensePolicyForAdmin':
            if (policyForAdmin instanceof Error) throw policyForAdmin
            return { data: { dependencyTrackLicensePolicyForAdmin: policyForAdmin } }
        case 'dependencyTrackComponentRules':
            return { data: { dependencyTrackComponentRules: rules, dependencyTrackInstance: assigned, dependencyTrackLicensePolicyForAdmin: policyForAdmin } }
        case 'spdxLicenseCatalogue': return { data: { spdxLicenseCatalogue: ['MIT'] } }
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
    const ACTIVE = { status: 'ACTIVE', unlistedLicenses: 'IGNORE', lastUpdatedDate: '2026-12-01T10:00:00Z', syncState: 'IN_EFFECT', appliedAt: null, entries: [
        { kind: 'SPDX', value: 'GPL-3.0-only', disposition: 'DENIED' },
        { kind: 'NAME', value: '<img src=x onerror=alert(1)>', disposition: 'DENIED' },
        { kind: 'SPDX', value: 'MIT', disposition: 'ALLOWED' }] }
    const shown = (l: any) => l.text().replace(/\s+/g, ' ').replace(/2026-12-01[^.]*/, '{time}')
    const policyReads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackLicensePolicy').map(c => c[0].variables)
    async function line (served: any) {
        policy = served
        return (await mountCard(INTERNAL)).card().find(LINE)
    }

    it.each([
        ['none stored', null, 'License policy: none.'],
        ['INACTIVE', { ...ACTIVE, status: 'INACTIVE' }, 'License policy: not enforced. Last changed {time}.'],
        ['switched off and emptied', { ...ACTIVE, status: 'INACTIVE', entries: [] },
            'License policy: none. Last changed {time}.']
    ])('%s: what it says and nothing to view', async (_name, served, text) => {
        const l = await line(served)
        expect(shown(l)).toBe(text)
        expect(l.find(VIEW).exists()).toBe(false)
        expect(policyReads()).toEqual([{ org: ORG }])
    })

    it.each([
        ['IGNORE, in effect', {}, 'License policy: 2 denied, 1 allowed. Last changed {time}. In effect. View'],
        ['FLAG, pending', { unlistedLicenses: 'FLAG', syncState: 'PENDING' },
            'License policy: 2 denied, 1 allowed, everything else is reported. Last changed {time}. Saved. It is applied within a minute. '
                + 'Until it is applied, packages scanned for the first time stay on Scan pending. View']
    ])('ACTIVE, %s: the counts, the state and View', async (_name, change, text) => {
        expect(shown(await line({ ...ACTIVE, ...change }))).toBe(text)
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
            'The license policy is set by the administrators of the organizations that use this Dependency-Track, or of this ReARM installation. To accept a violation for a release, a branch, a '
            + 'component or the organization, use its analysis; to ignore packages by name, use the license violation ignore patterns under Package exclusions.']) {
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

describe('the license policy for administrators of the organization', () => {
    const ASSIGNED = { assignment: 'ASSIGNED', mode: 'INTERNAL', instanceName: 'default', sharing: 'EXCLUSIVE', state: 'READY', health: 'REACHABLE' }
    const POLICY = { status: 'ACTIVE', unlistedLicenses: 'IGNORE', entries: [{ kind: 'SPDX', value: 'MIT', disposition: 'ALLOWED' }],
        lastUpdatedDate: '2026-12-01T10:00:00Z', syncState: 'IN_EFFECT', appliedAt: null }
    const VIEW = { instanceName: 'default', revision: 3, lastError: null, attempts: 0, nextAttemptAt: null, leftoverLicenses: 0, assignment: '17', policy: POLICY }
    const BLOCK = '[data-testid="license-policy"]'
    const EDIT = '[data-testid="edit-license-policy"]'
    const LINE = '[data-testid="dtrack-license-policy"]'
    const HINT = '[data-testid="license-policy-external"]'
    const INSTANCE = '[data-testid="dtrack-instance"]'
    const instanceLine = (card: any) => card().find(INSTANCE).text().replace(/\s+/g, ' ')
    const inEditor = (id: string) => document.body.querySelector<HTMLElement>(`[data-testid="${id}"]`)
    const press = async (id: string) => { inEditor(id)!.click(); await flushPromises() }
    const adminReads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackLicensePolicyForAdmin').map(c => c[0].variables)
    beforeEach(() => { assigned = ASSIGNED; policyForAdmin = VIEW; policy = POLICY })

    it.each(['EXCLUSIVE', 'SHARED'])('%s: the editor in the place of the read-only line', async (sharing) => {
        assigned = { ...ASSIGNED, sharing }
        const { card } = await mountCard(INTERNAL)
        expect(card().find(LINE).exists()).toBe(false)
        expect(card().find(HINT).exists()).toBe(false)
        await card().find(EDIT).trigger('click')
        await flushPromises()
        const editor = document.body.querySelector('[data-testid="license-policy-editor"]')!
        expect(editor.textContent).toContain('MIT')
        expect(editor.querySelector('[data-testid="shared-policy"]') !== null).toBe(sharing === 'SHARED')
        expect(adminReads()).toEqual([{ org: ORG }, { org: ORG }])
    })

    it('a member who is no administrator has the read-only line, and the page does not ask for the editor', async () => {
        const { card } = await mountCard(INTERNAL, { isOrgAdmin: false })
        expect(card().find(LINE).exists()).toBe(true)
        expect(card().find(EDIT).exists()).toBe(false)
        expect(adminReads()).toEqual([])
    })

    it.each([
        ['EXCLUSIVE', 'The license policy is set by the administrators of this organization. To accept'],
        ['SHARED', 'The license policy is set by the administrators of the organizations that use this Dependency-Track, or of this ReARM installation. To accept']
    ])('%s, a policy that cannot be read for editing: the read-only line, no error, and the card works', async (sharing, hint) => {
        assigned = { ...ASSIGNED, sharing }
        policyForAdmin = new Error('Validation error')
        const { card } = await mountCard(INTERNAL)
        expect(card().find(BLOCK).exists()).toBe(false)
        await card().find('[data-testid="view-license-policy"]').trigger('click')
        await flushPromises()
        expect(document.body.querySelector('[data-testid="license-policy-view"]')!.textContent).toContain(hint)
        expect(notify).not.toHaveBeenCalled()
        expect(fire).not.toHaveBeenCalled()
        await card().find(SYNC).trigger('click')
        await flushPromises()
        expect(mutationsSent()).toEqual(['syncDtrackProjects'])
    })

    it('an instance that cannot be read: the read-only line', async () => {
        assigned = new Error('Validation error')
        const { card } = await mountCard(INTERNAL)
        expect(card().find(LINE).exists()).toBe(true)
        expect(card().find(BLOCK).exists()).toBe(false)
        expect(adminReads()).toEqual([])
    })

    it('with an external integration and an assigned instance: the editor, and when the list applies', async () => {
        assigned = { ...ASSIGNED, mode: 'EXTERNAL' }
        const { card } = await mountCard({ ...EXTERNAL, internalState: 'READY' })
        expect(card().find(EDIT).exists()).toBe(true)
        expect(card().find(HINT).text()).toBe('This list applies when the organization uses the internal Dependency-Track. Until then its external Dependency-Track decides.')
        expect(card().find('[data-testid="dtrack-instance"]').exists()).toBe(false)
    })

    it.each([
        ['EXCLUSIVE', 'SHARED', 'Instance default Shared Ready'],
        ['SHARED', 'EXCLUSIVE', 'Instance default Ready']
    ])('%s when the page was opened, %s when Edit is pressed: the editor and the card say so', async (then, now, line) => {
        assigned = { ...ASSIGNED, sharing: then }
        const { card } = await mountCard(INTERNAL)
        assigned = { ...ASSIGNED, sharing: now }
        await card().find(EDIT).trigger('click')
        await flushPromises()
        expect(inEditor('shared-policy') !== null).toBe(now === 'SHARED')
        expect(instanceLine(card)).toBe(line)
    })

    async function refusedSave () {
        const { card } = await mountCard(INTERNAL)
        await card().find(EDIT).trigger('click')
        await flushPromises()
        mutate.mockRejectedValueOnce(new Error('changed'))
        await press('save')
        return card
    }

    it('moved to a shared instance after the refusal: the editor and the card are those of the new one, then the rest of the card', async () => {
        const card = await refusedSave()
        assigned = { ...ASSIGNED, instanceName: 'second', sharing: 'SHARED' }
        policyForAdmin = { ...VIEW, instanceName: 'second' }
        status = { ...INTERNAL, dtrackRelease: '5.3.0' }
        await press('reload-policy')
        expect(document.body.textContent).toContain('License policy of second')
        expect(inEditor('shared-policy')).not.toBeNull()
        expect(instanceLine(card)).toBe('Instance second Shared Ready')
        await press('cancel')
        expect(card().text()).toContain('5.3.0')
        expect(instanceLine(card)).toBe('Instance second Shared Ready')
        expect(card().find(EDIT).exists()).toBe(true)
    })

    it('unassigned after the refusal: the reload closes the editor, and the card names no instance', async () => {
        const card = await refusedSave()
        assigned = { ...ASSIGNED, assignment: 'UNASSIGNED', mode: 'NONE', instanceName: null, sharing: null, state: null }
        policyForAdmin = null
        status = NONE
        await press('reload-policy')
        expect(inEditor('license-policy-editor')).toBeNull()
        for (const x of [BLOCK, LINE, INSTANCE]) expect(card().find(x).exists(), x).toBe(false)
        expect(card().find('.pill').text()).toBe('Available')
    })

    it('the external integration was deleted elsewhere: the card turns into the internal one when the editor is closed', async () => {
        assigned = { ...ASSIGNED, mode: 'EXTERNAL' }
        const { card } = await mountCard({ ...EXTERNAL, internalState: 'READY' })
        assigned = ASSIGNED
        status = INTERNAL
        await card().find(EDIT).trigger('click')
        await flushPromises()
        expect(inEditor('license-policy-editor')).not.toBeNull()
        expect(card().find(HINT).exists()).toBe(false)
        await press('cancel')
        expect(instanceLine(card)).toBe('Instance default Ready')
    })

    it.each([
        ['no instance is assigned', { ...ASSIGNED, assignment: 'UNASSIGNED', mode: 'EXTERNAL', instanceName: null, sharing: null }, VIEW, true],
        ['the instance cannot be read', new Error('down'), VIEW, true],
        ['the policy cannot be read', { ...ASSIGNED, mode: 'EXTERNAL' }, new Error('down'), true],
        ['a member looks', { ...ASSIGNED, mode: 'EXTERNAL' }, VIEW, false]
    ])('with an external integration nothing of it when %s', async (_name, instance, view, isOrgAdmin) => {
        assigned = instance
        policyForAdmin = view
        const { card } = await mountCard(EXTERNAL, { isOrgAdmin })
        for (const x of [BLOCK, LINE, HINT]) expect(card().find(x).exists(), x).toBe(false)
        expect(card().find(DELETE).exists()).toBe(true)
        expect(notify).not.toHaveBeenCalled()
    })

    it('another organization starts with its own policy, and with nothing of the former until its own is known', async () => {
        const { page, card } = await mountCard(INTERNAL)
        policyForAdmin = { ...VIEW, instanceName: 'second', policy: { ...POLICY, entries: [] } }
        assigned = { ...ASSIGNED, instanceName: 'second' }
        const others = query.getMockImplementation()!
        let answer!: (v: any) => void
        query.mockImplementation((o: any) => operation(o) === 'dependencyTrackStatus' ? new Promise(r => { answer = r }) : others(o))
        await page.setProps({ orguuid: 'second' })
        await flushPromises()
        for (const x of [BLOCK, LINE, INSTANCE]) expect(card().find(x).exists(), x).toBe(false)
        answer({ data: { dependencyTrackStatus: INTERNAL } })
        await flushPromises()
        expect(instanceLine(card)).toBe('Instance second Ready')
        expect(card().find('[data-testid="license-policy-summary"]').text()).toBe('License policy: 0 denied, 0 allowed.')
        expect(adminReads().at(-1)).toEqual({ org: 'second' })
    })
})

describe('the package rules for administrators of the organization', () => {
    const ASSIGNED = { assignment: 'ASSIGNED', mode: 'INTERNAL', instanceName: 'default', sharing: 'EXCLUSIVE', state: 'READY', health: 'REACHABLE' }
    const RULES = { revision: null, rules: [], unreadable: false, lastUpdated: null, assignment: '17', maxRules: 100, lastError: null, appliedAt: null, groups: 0,
        groupsNotJudged: 0, groupsFailing: 0, groupsAtRest: 0, dataLoading: false, waitingSince: null, usedWork: 0, maxWork: 1, usedWorkPerVulnerability: 0, maxWorkPerVulnerability: 1 }
    const PRO = { installationType: 'MANAGED_SERVICE' }
    const BLOCK = '[data-testid="package-rules"]'
    const asked = () => query.mock.calls.some(c => operation(c[0]) === 'dependencyTrackComponentRules')
    beforeEach(() => {
        assigned = ASSIGNED
        policyForAdmin = { instanceName: 'default', revision: null, lastError: null, attempts: 0, nextAttemptAt: null, leftoverLicenses: 0, assignment: '17', policy: null }
        rules = RULES
    })

    it.each([['the internal', INTERNAL, 'INTERNAL', false], ['an external', { ...EXTERNAL, internalState: 'READY' }, 'EXTERNAL', true]])(
        'stand on the card of %s Dependency-Track, below the license policy', async (_name, served, mode, isHint) => {
            assigned = { ...ASSIGNED, mode }
            const { card } = await mountCard(served, PRO)
            expect(card().html().indexOf('data-testid="license-policy"')).toBeLessThan(card().html().indexOf('data-testid="package-rules"'))
            expect(card().find('[data-testid="add-rule"]').exists()).toBe(true)
            expect(card().find('[data-testid="package-rules-not-used"]').exists()).toBe(isHint)
        })

    it.each([
        ['a member', () => undefined, { ...PRO, isOrgAdmin: false }],
        ['an organization without an instance', () => { assigned = { ...ASSIGNED, assignment: 'UNASSIGNED', instanceName: null, sharing: null } }, PRO],
        ['the Community Edition', () => undefined, { installationType: 'OSS' }]
    ])('%s: not there and not asked for', async (_name, change, props) => {
        change()
        const { card } = await mountCard(INTERNAL, props)
        expect(card().find(BLOCK).exists()).toBe(false)
        expect(asked()).toBe(false)
        expect(notify).not.toHaveBeenCalled()
    })
})

describe('the delete confirmation where the delete is the move (a backend without the choice)', () => {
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
        // the second is the one that goes with the policy
        expect(instanceReads()).toEqual([{ org: ORG }, { org: ORG }])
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

    it.each(['dependencyTrackStatus', 'dependencyTrackInstance'])('an older answer to %s does not replace a newer one', async (late) => {
        assigned = { ...ASSIGNED, mode: 'EXTERNAL' }
        const { page, card } = await mountCard(EXTERNAL)
        const others = query.getMockImplementation()!
        const answers: any[] = []
        query.mockImplementation((o: any) => operation(o) === late ? new Promise(r => answers.push(r)) : others(o))
        status = INTERNAL
        assigned = ASSIGNED
        // away and back again: both reads are for the same organization
        await page.setProps({ orguuid: 'second' })
        await flushPromises()
        await page.setProps({ orguuid: ORG })
        await flushPromises()
        await page.setProps({ orguuid: 'second' })
        await flushPromises()
        const served = (old: boolean) => ({ data: { [late]: late === 'dependencyTrackStatus' ? (old ? NONE : INTERNAL)
            : { ...ASSIGNED, instanceName: old ? 'old' : 'new' } } })
        answers.at(-1)(served(false))
        await flushPromises()
        for (const answer of answers.slice(0, -1)) answer(served(true))
        await flushPromises()
        expect(text(card().find(LINE))).toBe(`Instance ${late === 'dependencyTrackStatus' ? '<i>default</i>' : 'new'} Ready`)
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

describe('how many components of the organization are not scanned', () => {
    const LINE = '[data-testid="dtrack-components-not-scanned"]'
    const LOAD_ERROR = '[data-testid="dtrack-components-not-scanned-load-error"]'
    const reads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackComponentsNotScanned').map(c => c[0])
    const COUNTS = { notScanned: 3, partlyLookedUp: 1, oldest: '2026-12-20T10:00:00Z' }

    it.each([['the internal', INTERNAL], ['an external', EXTERNAL]])('is said to an administrator with %s Dependency-Track', async (_name, served) => {
        notScanned = COUNTS
        const { card } = await mountCard(served)
        expect(reads()).toMatchObject([{ variables: { org: ORG }, fetchPolicy: 'no-cache' }])
        expect(card().find(LINE).text()).toMatch(/^3 components of this organization are not scanned by Dependency-Track\. 1 component is looked up without part of its data\./)
        expect(card().find(LOAD_ERROR).exists()).toBe(false)
    })

    it('is not said when every component is sent, nor asked for somebody else or without a Dependency-Track', async () => {
        notScanned = { notScanned: 0, partlyLookedUp: 0, oldest: null }
        expect((await mountCard(INTERNAL)).card().find(LINE).exists()).toBe(false)
        query.mockClear()
        notScanned = COUNTS
        expect((await mountCard(INTERNAL, { isOrgAdmin: false })).card().find(LINE).exists()).toBe(false)
        expect((await mountCard(NONE)).card().find(LINE).exists()).toBe(false)
        expect(reads()).toHaveLength(0)
    })

    it('nothing for a backend without it, and an error when it could not be read', async () => {
        notScanned = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
        const older = (await mountCard(INTERNAL)).card()
        expect([older.find(LINE).exists(), older.find(LOAD_ERROR).exists()]).toEqual([false, false])
        notScanned = new Error('down')
        const { card } = await mountCard(INTERNAL)
        expect(card().find(LINE).exists()).toBe(false)
        expect(card().find(LOAD_ERROR).text()).toBe('It could not be read how many components Dependency-Track is not sent.')
    })

    it('an answer for another organization is not shown', async () => {
        let settle: (v: any) => void = () => undefined
        notScanned = new Promise(resolve => { settle = resolve })
        const { page, card } = await mountCard(INTERNAL)
        notScanned = { notScanned: 0, partlyLookedUp: 0, oldest: null }
        await page.setProps({ orguuid: 'second' })
        await flushPromises()
        settle(COUNTS)
        await flushPromises()
        expect(card().find(LINE).exists()).toBe(false)
    })
})

describe('batches of packages at rest, for the administrators of the organization', () => {
    const LIST = '[data-testid="dtrack-batches-at-rest"]'
    const LOAD_ERROR = '[data-testid="dtrack-batches-load-error"]'
    const NOTE = 'Uploading a corrected SBOM does not bring such a batch back, because a package stays in its batch. More memory for the '
        + 'backend and then Synchronize does. Synchronize reads what was uploaded last; if packages have left the batch since, a forced '
        + 're-upload is needed to send the change.'
    const REFUSED_QUERY = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
    const batch = (bucketIndex: number, reason: string, o = {}) =>
        ({ bucketIndex, reason, since: '2026-12-26T14:00:00Z', lastChecked: null, nextAttempt: null, components: 500, ...o })
    const reads = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackBucketsAtRest').map(c => c[0])
    const text = (w: any) => w.text().replace(/\s+/g, ' ')
    const AFTER_STOP_TEXT = '2 batches are at rest because the backend stopped while it processed them. A forced re-upload tries each of them '
        + 'again, and each can stop the backend once more. Use Synchronize first.'
    let confirm: any
    beforeEach(() => { confirm = vi.fn(() => false); vi.stubGlobal('confirm', confirm) })
    afterEach(() => { vi.unstubAllGlobals() })

    it.each([['the internal', INTERNAL], ['an external', EXTERNAL]])('are listed by reason with %s Dependency-Track', async (_name, served) => {
        batches = [batch(9, 'INGEST_FAILED', { components: 1, nextAttempt: '2026-12-26T15:00:00Z' }), batch(3, 'INGEST_ABORTED'), batch(4, 'PASS_ABORTED')]
        const { card } = await mountCard(served)
        expect(reads()).toMatchObject([{ variables: { org: ORG }, fetchPolicy: 'no-cache' }])
        expect(text(card().find(LIST))).toContain('3 batches of packages are at rest')
        expect(card().findAll(LIST + ' section').map((s: any) => s.attributes('data-testid')))
            .toEqual(['dtrack-batches-INGEST_ABORTED', 'dtrack-batches-PASS_ABORTED', 'dtrack-batches-INGEST_FAILED'])
        expect(text(card().find('[data-testid="dtrack-batches-INGEST_ABORTED"]'))).toMatch(/memory.*Synchronize D-Track Projects.*Batch 3: 500 packages/)
        expect(text(card().find('[data-testid="dtrack-batches-INGEST_FAILED"]'))).toMatch(/tries again once an hour.*Batch 9: 1 package,.*next try/)
        expect(text(card().find(LIST)).split(NOTE)).toHaveLength(2)
    })

    it('without one that rests after a stop, the note on corrected SBOMs is not there', async () => {
        batches = [batch(9, 'INGEST_FAILED')]
        const { card } = await mountCard(INTERNAL)
        expect(text(card().find(LIST))).toContain('1 batch of packages is at rest')
        expect(text(card().find(LIST))).not.toContain('corrected SBOM')
    })

    it('one with a reason that this UI does not know is listed with a neutral text', async () => {
        batches = [batch(9, 'A_LATER_REASON')]
        const { card } = await mountCard(INTERNAL)
        expect(text(card().find('[data-testid="dtrack-batches-A_LATER_REASON"]')))
            .toMatch(/^At rest for a reason this page does not describe \(A_LATER_REASON\)\s*The backend log names these batches and says more\.\s*Batch 9:/)
    })

    it('Refresh reads the list again', async () => {
        batches = [batch(9, 'INGEST_FAILED')]
        const { card } = await mountCard(INTERNAL)
        batches = []
        await card().find('[data-testid="dtrack-batches-refresh"]').trigger('click')
        await flushPromises()
        expect(reads()).toHaveLength(2)
        expect(card().find(LIST).exists()).toBe(false)
    })

    it('a refresh that fails says so, and Try again reads the list again', async () => {
        batches = [batch(9, 'INGEST_FAILED')]
        const { card } = await mountCard(INTERNAL)
        batches = new Error('Failed to fetch')
        await card().find('[data-testid="dtrack-batches-refresh"]').trigger('click')
        await flushPromises()
        expect(card().find(LOAD_ERROR).exists()).toBe(true)
        let answer: any
        batches = new Promise(resolve => { answer = resolve })
        await card().find('[data-testid="dtrack-batches-retry"]').trigger('click')
        // the message stays until the answer is there
        expect(card().find(LOAD_ERROR).exists()).toBe(true)
        answer([batch(9, 'INGEST_FAILED')])
        await flushPromises()
        expect(reads()).toHaveLength(3)
        expect(card().find(LOAD_ERROR).exists()).toBe(false)
        expect(text(card().find(LIST))).toContain('1 batch of packages is at rest')
    })

    it.each([
        ['none is at rest', [], false],
        ['a backend does not have the query', REFUSED_QUERY, false],
        ['the query fails', new Error('Failed to fetch'), true]
    ])('nothing is listed when %s', async (_name, served, says) => {
        batches = served
        const { card } = await mountCard(INTERNAL)
        expect(card().find(LIST).exists()).toBe(false)
        expect(card().find(LOAD_ERROR).exists()).toBe(says)
        for (const icon of [SYNC, REUPLOAD]) expect(card().find(icon).exists()).toBe(true)
        expect(notify).not.toHaveBeenCalled()
    })

    it('are not asked for by a member who is no administrator, nor without a Dependency-Track', async () => {
        batches = [batch(3, 'INGEST_ABORTED')]
        const { card } = await mountCard(INTERNAL, { isOrgAdmin: false })
        expect(card().find(LIST).exists()).toBe(false)
        await mountCard(NONE)
        expect(reads()).toEqual([])
    })

    it('those of the organization shown before are not shown', async () => {
        batches = [batch(3, 'INGEST_ABORTED')]
        const { page, card } = await mountCard(INTERNAL)
        batches = new Error('down')
        await page.setProps({ orguuid: '22222222-2222-4222-8222-222222222222' })
        await flushPromises()
        expect(card().find(LIST).exists()).toBe(false)
    })

    it('the question before a forced re-upload says that each batch after a stop is tried again', async () => {
        const { card } = await mountCard(EXTERNAL)
        // they came to rest after the page was opened
        batches = [batch(3, 'INGEST_ABORTED'), batch(4, 'PASS_ABORTED'), batch(9, 'INGEST_FAILED')]
        await Promise.all([card().find(REUPLOAD).trigger('click'), card().find(REUPLOAD).trigger('click')])
        await flushPromises()
        expect(confirm).toHaveBeenCalledTimes(1)
        expect(confirm.mock.calls[0][0]).toContain(AFTER_STOP_TEXT)
        expect(mutationsSent()).toEqual([])
    })

    it.each([['none rests after a stop', () => [batch(9, 'INGEST_FAILED')]], ['the query fails', () => new Error('down')], ['the query is refused', () => REFUSED_QUERY]])(
        'the question is as before when %s, and a yes sends the re-upload', async (_name, served) => {
            batches = served()
            confirm.mockReturnValue(true)
            const { card } = await mountCard(INTERNAL)
            await card().find(REUPLOAD).trigger('click')
            await flushPromises()
            expect(confirm.mock.calls[0][0]).toMatch(/^Force re-upload ALL .* Use for recovery only\.$/)
            expect(mutationsSent()).toEqual(['forceReuploadDtrackData'])
        })
})

describe('moving to the internal Dependency-Track', () => {
    const BUTTON = '[data-testid="dtrack-use-internal"]'
    const AVAILABLE = '[data-testid="dtrack-internal-available"]'
    const NOT_USED = '[data-testid="dtrack-internal-not-used"]'
    const CAN = { canUseInternal: true, targetHasData: true, licenseList: 'IN_EFFECT' }
    const CANNOT = { canUseInternal: false, targetHasData: null, licenseList: null }
    const ASSIGNED = { assignment: 'ASSIGNED', mode: 'NONE', instanceName: 'default', sharing: 'EXCLUSIVE', state: 'READY', health: 'REACHABLE' }
    const BESIDE = { ...EXTERNAL, internalState: 'READY' }
    const DOWN = () => new Error('down')
    const press = async (card: any, selector = BUTTON) => {
        await card().find(selector).trigger('click')
        await flushPromises()
    }
    const checks = () => query.mock.calls.filter(c => operation(c[0]) === 'dependencyTrackMoveCheck').map(c => c[0].variables)

    it('with an external integration: what the delete does not do, and the button', async () => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        expect(card().find(AVAILABLE).text()).toBe('This installation also runs an internal Dependency-Track. This organization does not use it while this '
            + 'integration is set, and deleting the integration does not switch to it: use "Use the internal Dependency-Track".')
        expect(card().find(BUTTON).text()).toBe('Use the internal Dependency-Track')
        expect(card().text()).not.toContain('It is used when no external integration is set')
        expect(checks()).toEqual([{ org: ORG }])
    })

    it.each([
        ['nothing can be chosen', CANNOT, false], ['the check fails', DOWN(), false], ['the backend has no such choice', new Error('Validation error'), true]
    ])('with an external integration, when %s: no button', async (_name, served, isOldLine) => {
        moveCheck = served
        const { card } = await mountCard(BESIDE)
        expect(card().find(BUTTON).exists()).toBe(false)
        expect(card().find(AVAILABLE).exists()).toBe(isOldLine)
        if (isOldLine) expect(card().find(AVAILABLE).text()).toBe(EXTRA_LINE)
    })

    it.each([['OSS', false], ['SAAS', true]])('without an integration, %s: nothing scans, the button, both lists and the form', async (installationType, isPro) => {
        moveCheck = CAN
        assigned = ASSIGNED
        policyForAdmin = { status: 'INACTIVE', unlistedLicenses: 'IGNORE', entries: [], revision: 0, syncState: 'NOT_STORED' }
        rules = { rules: [], revision: 0 }
        const { card } = await mountCard(NONE, { installationType })
        expect(card().find('.pill').text()).toBe('Not scanned')
        expect(card().find(NOT_USED).text()).toBe('An internal Dependency-Track is assigned to this organization and it does not use it. Nothing scans this organization.')
        expect(card().find(BUTTON).exists()).toBe(true)
        expect(card().find('.dtrack-prepared').exists()).toBe(true)
        expect(query.mock.calls.some(c => operation(c[0]) === 'dependencyTrackLicensePolicyForAdmin' || operation(c[0]) === 'dependencyTrackComponentRules')).toBe(true)
        expect(query.mock.calls.some(c => operation(c[0]) === 'dependencyTrackComponentRules')).toBe(isPro)
        expect(card().find('.card-foot').text()).toContain('Or connect an external one')
        await press(card, '[data-testid="add-channel-DEPENDENCYTRACK"]')
        expect(document.body.textContent).toContain('Add Dependency-Track Integration')
        expect(document.body.querySelector('[data-testid="dtrack-leave-internal"]')).toBeNull()
    })

    it.each([['nothing can be chosen', CANNOT], ['the check fails', DOWN()], ['the backend has no such choice', new Error('Validation error')]])('without an integration, when %s: the card as before', async (_name, served) => {
        moveCheck = served
        const { card } = await mountCard(NONE)
        for (const x of [BUTTON, NOT_USED, '.dtrack-prepared']) expect(card().find(x).exists()).toBe(false)
        expect(card().find('.pill').text()).toBe('Available')
        expect(card().find('.card-foot').text()).toContain('Not configured')
    })

    it.each([['NONE', NONE], ['EXTERNAL', BESIDE]])('%s, a member who is no administrator: not asked, no button', async (_name, served) => {
        moveCheck = CAN
        const { card } = await mountCard(served, { isOrgAdmin: false })
        expect(checks()).toEqual([])
        expect(card().find(BUTTON).exists()).toBe(false)
    })

    it('is not asked for by an organization that uses it', async () => {
        moveCheck = CAN
        const { card } = await mountCard(INTERNAL)
        expect(checks()).toEqual([])
        expect(card().find(BUTTON).exists()).toBe(false)
    })

    it('not without the status, which says what would be removed', async () => {
        moveCheck = CAN
        const { card } = await mountCard(DOWN())
        expect(card().find(BUTTON).exists()).toBe(false)
    })

    it('asks first, and cancelling sends nothing', async () => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        await press(card)
        expect(fire).toHaveBeenCalledTimes(1)
        expect(fire.mock.calls[0][0]).toMatchObject({ titleText: 'Use the internal Dependency-Track?', icon: 'warning', showCancelButton: true, confirmButtonText: 'Yes, use it' })
        expect(fire.mock.calls[0][0].text).toContain('The connection to your own Dependency-Track is removed in the same step')
        expect(fire.mock.calls[0][0]).not.toHaveProperty('html')
        expect(mutate).not.toHaveBeenCalled()
        expect(card().find(BUTTON).attributes('disabled')).toBeUndefined()
    })

    it('says what is true when it is pressed: an integration that somebody entered since, a list and data that are not there', async () => {
        moveCheck = CAN
        assigned = ASSIGNED
        const { card } = await mountCard(NONE)
        status = BESIDE
        moveCheck = { ...CAN, targetHasData: false, licenseList: 'NO_LIST' }
        await press(card)
        const text = fire.mock.calls[0][0].text
        for (const part of ['ReARM forgets its address and key', 'has not loaded its vulnerability data yet', 'No license list is in effect']) expect(text).toContain(part)
        // and the card is the one of that integration then
        expect(card().find(DELETE).exists()).toBe(true)
    })

    it.each([['OSS', false], ['SAAS', true]])('%s: package rules are named where there are some', async (installationType, isPro) => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE, { installationType })
        await press(card)
        expect(fire.mock.calls[0][0].text.includes('package rules')).toBe(isPro)
    })

    it('confirming sends one request for the organization, and the card turns into the internal one', async () => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        const before = scanningChanges.value
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockImplementation(async () => { status = INTERNAL; return { data: { useInternalDependencyTrack: true } } })
        await press(card)
        expect(mutationsSent()).toEqual(['useInternalDependencyTrack'])
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG })
        expect(card().text()).toContain('Internal Dependency-Track (managed by ReARM)')
        expect(card().find(BUTTON).exists()).toBe(false)
        expect(scanningChanges.value).toBe(before + 1)
        expect(notify.mock.calls[0][0].content).toBe('This organization uses the internal Dependency-Track now.')
    })

    it('a refusal is shown, and the card is read again', async () => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        const before = scanningChanges.value
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockImplementation(async () => { moveCheck = CANNOT; throw new Error('No instance is assigned') })
        await press(card)
        expect(JSON.stringify(notify.mock.calls)).toContain('No instance is assigned')
        expect(card().find(BUTTON).exists()).toBe(false)
        expect(scanningChanges.value).toBe(before)
    })

    it.each([
        ['it is gone', CANNOT, 'This organization already uses the internal Dependency-Track, or none is assigned to it any more. Nothing was changed.'],
        ['it cannot be read', DOWN(), 'Could not read how this organization is scanned. Nothing was changed.']
    ])('when %s since the page was opened: no question, and why', async (_name, served, why) => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        moveCheck = served
        await press(card)
        expect(fire).not.toHaveBeenCalled()
        expect(mutate).not.toHaveBeenCalled()
        expect(JSON.stringify(notify.mock.calls)).toContain(why)
        expect(card().find(BUTTON).exists()).toBe(false)
    })

    it('when somebody else moved it since the page was opened: says so, asks nothing, and shows the internal card', async () => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        status = INTERNAL
        moveCheck = CANNOT
        await press(card)
        expect(fire).not.toHaveBeenCalled()
        expect(mutate).not.toHaveBeenCalled()
        expect(notify.mock.calls.map(c => c[0].content)).toEqual([
            'This organization already uses the internal Dependency-Track, or none is assigned to it any more. Nothing was changed.'])
        expect(card().text()).toContain('Internal Dependency-Track (managed by ReARM)')
    })

    it('cannot be pressed twice', async () => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        let answer!: (v: any) => void
        fire.mockImplementation(() => new Promise(r => { answer = r }))
        await press(card)
        expect(card().find(BUTTON).attributes('disabled')).toBeDefined()
        answer({ isConfirmed: false })
        await flushPromises()
        expect(card().find(BUTTON).attributes('disabled')).toBeUndefined()
    })

    it('another organization starts without the choice of the former', async () => {
        moveCheck = CAN
        const { page, card } = await mountCard(BESIDE)
        moveCheck = CANNOT
        await page.setProps({ orguuid: '22222222-2222-4222-8222-222222222222' })
        await flushPromises()
        expect(card().find(BUTTON).exists()).toBe(false)
    })

    it('the delete says that scanning stops and names the button, from what is read when it is pressed', async () => {
        moveCheck = CANNOT
        const { card } = await mountCard(BESIDE)
        moveCheck = CAN
        assigned = { ...ASSIGNED, mode: 'EXTERNAL' }
        const before = scanningChanges.value
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockImplementation(async () => { status = NONE; return { data: { deleteBaseIntegration: true } } })
        await press(card, DELETE)
        const { text } = fire.mock.calls[0][0]
        expect(text).toContain('Deleting this integration stops scanning for this organization.')
        expect(text).toContain('Note the address first, and keep the API key')
        expect(text).toContain('To scan on the internal Dependency-Track of this installation instead, cancel and use "Use the internal Dependency-Track".')
        expect(mutationsSent()).toEqual(['deleteBaseIntegration'])
        expect(scanningChanges.value).toBe(before + 1)
        expect(card().find('.pill').text()).toBe('Not scanned')
        expect(card().find(BUTTON).exists()).toBe(true)
    })

    it.each([['the check', () => { moveCheck = DOWN() }], ['the status', () => { status = DOWN() }]])('the delete promises nothing when %s cannot be read', async (_name, fail) => {
        moveCheck = CAN
        const { card } = await mountCard(BESIDE)
        fail()
        await press(card, DELETE)
        expect(fire.mock.calls[0][0].text).toContain('stops scanning for this organization')
        expect(fire.mock.calls[0][0].text).not.toContain('Use the internal')
    })

    it('entering an external one says what it takes the organization off, and the banner is asked to read again', async () => {
        const { card } = await mountCard(INTERNAL)
        const before = scanningChanges.value
        await press(card, '[data-testid="dtrack-use-external"]')
        expect(document.body.querySelector('[data-testid="dtrack-leave-internal"]')!.textContent).toContain('This takes the organization off the internal Dependency-Track.')
        const button = [...document.body.querySelectorAll('button')].find(b => b.textContent?.trim() === 'Submit')!
        button.click()
        await flushPromises()
        expect(mutationsSent()).toEqual(['createIntegration'])
        expect(scanningChanges.value).toBe(before + 1)
    })
})

describe('package exclusions on the card', () => {
    const BLOCK = '[data-testid="package-exclusions"]'
    const LIST = { exclusions: [{ field: 'NAMESPACE', match: 'EXACT', value: '@acme', effects: ['NO_OUTSIDE_LOOKUP'], matchCount: 2 }], revision: 'r1',
        dependencyTrackState: 'APPLIED', dependencyTrackAppliedAt: '2026-12-01T10:00:00Z', packageCount: 5, coveredCount: 2 }
    const CAN = { canUseInternal: true, targetHasData: true, licenseList: 'IN_EFFECT' }
    const reads = () => query.mock.calls.filter(c => operation(c[0]) === 'packageExclusions').map(c => c[0].variables)
    const FORMS: [string, any][] = [['internal', INTERNAL], ['external', EXTERNAL], ['none', NONE], ['without the status', new Error('down')]]

    it.each(FORMS)('%s: are there in every state, once, read once', async (_name, served) => {
        for (const state of ['NOT_ASSIGNED', 'SHARED', 'WAITING', 'IDENTIFYING', 'IDENTIFY_LATE', 'APPLIED']) {
            query.mockClear()
            exclusions = { ...LIST, dependencyTrackState: state }
            const { card } = await mountCard(served)
            expect(card().findAll(BLOCK), state).toHaveLength(1)
            expect(reads(), state).toEqual([{ org: ORG }])
            mounted.splice(0).forEach(w => w.unmount())
        }
    })

    it.each(FORMS)('%s: nothing from a backend without them, and no error', async (_name, served) => {
        const { card } = await mountCard(served)
        expect(card().find(BLOCK).exists()).toBe(false)
        expect(vi.mocked(console.error).mock.calls.filter(c => String(c[0]).includes('packageExclusions'))).toEqual([])
    })

    it('only an organization that uses the internal one reads that its uploads wait', async () => {
        exclusions = { ...LIST, dependencyTrackState: 'WAITING' }
        for (const [served, isWaiting] of [[INTERNAL, true], [EXTERNAL, false], [NONE, false]] as const) {
            const { card } = await mountCard(served)
            expect(card().find(BLOCK).text().includes('Uploads of this organization wait')).toBe(isWaiting)
            mounted.splice(0).forEach(w => w.unmount())
        }
    })

    it('a member who is no administrator sees the list and cannot change it', async () => {
        exclusions = LIST
        const { card } = await mountCard(INTERNAL, { isOrgAdmin: false })
        expect(card().find('[data-testid="open-package-exclusions"]').text()).toBe('Show')
    })

    describe('with entries by package URL', () => {
        const PATTERNS = { patterns: [{ kind: 'SUBSTRING', value: '@acme/', effects: ['NO_ENRICHMENT_LOOKUP'], matchCounts: [], matchesEverything: false, missingScopeSpelling: null }],
            revision: 'p1', enrichment: 'READY', registryHashesOn: false, packageCount: null }
        const COUNT = '[data-testid="package-exclusions-count"]'
        const bearCard = (page: VueWrapper) => page.findAll('.card').find(c => c.find('.card-name').text().includes('BEAR'))!
        async function withConnection () {
            exclusions = LIST
            patterns = PATTERNS
            const others = query.getMockImplementation()!
            query.mockImplementation(async (o: any) => operation(o) === 'getBearIntegration'
                ? { data: { getBearIntegration: { uri: 'https://bear.example', configured: true, skipPatterns: [] } } } : others(o))
            return mountCard(INTERNAL)
        }

        it('deleting the enrichment connection says that its skip patterns go with it, and the list is read again', async () => {
            const { page, card } = await withConnection()
            expect(card().find(COUNT).text()).toBe('(2 entries)')
            fire.mockResolvedValue({ isConfirmed: true })
            patterns = { ...PATTERNS, patterns: [], enrichment: 'NOT_SET_UP' }
            await bearCard(page).find('[title^="Delete BEAR"]').trigger('click')
            await flushPromises()
            expect(fire.mock.calls[0][0].text).toBe('This will remove the BEAR integration configuration. The enrichment skip patterns of this organization are removed with it.')
            expect(mutationsSent()).toEqual(['deleteBearIntegration'])
            expect(card().find(COUNT).text()).toBe('(1 entry)')
        })

        it('on a backend without them the question stays as it was', async () => {
            const { page } = await withConnection()
            patterns = new Error('Validation error')
            await bearCard(page).find('[title^="Delete BEAR"]').trigger('click')
            await flushPromises()
            expect(fire.mock.calls[0][0].text).toBe('This will remove the BEAR integration configuration.')
        })
    })

    it('another organization starts with its own', async () => {
        exclusions = LIST
        const { page, card } = await mountCard(INTERNAL)
        exclusions = new Error('Validation error')
        await page.setProps({ orguuid: '22222222-2222-4222-8222-222222222222' })
        await flushPromises()
        expect(card().find(BLOCK).exists()).toBe(false)
    })

    it('the question before the move is asked with the list of that moment, and the list is read again after it', async () => {
        moveCheck = CAN
        exclusions = LIST
        const { card } = await mountCard({ ...EXTERNAL, internalState: 'READY' })
        exclusions = { ...LIST, dependencyTrackState: 'WAITING' }
        fire.mockResolvedValue({ isConfirmed: true })
        mutate.mockImplementation(async () => { status = INTERNAL; return { data: { useInternalDependencyTrack: true } } })
        await card().find('[data-testid="dtrack-use-internal"]').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0].text).toMatch(/are not carried over\. The entry by namespace or name under Package exclusions is not yet in effect on the internal Dependency-Track\. Wait until that block reads applied before you switch\.$/)
        expect(reads()).toHaveLength(3)
        expect(card().find(BLOCK).text()).toContain('Uploads of this organization wait')
    })

    it.each([['the backend has none', new Error('Validation error')], ['they cannot be read', new Error('down')]])('the question before the move without a word on them when %s', async (_name, served) => {
        moveCheck = CAN
        exclusions = served
        const { card } = await mountCard({ ...EXTERNAL, internalState: 'READY' })
        await card().find('[data-testid="dtrack-use-internal"]').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0].text).toMatch(/are not carried over\.$/)
    })
})
