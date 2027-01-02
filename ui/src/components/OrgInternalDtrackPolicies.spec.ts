// @vitest-environment happy-dom
//
// The package rules of the internal Dependency-Track of an organization, for its administrators, beside the license policy:
// what they are told on an instance of their own and on a shared one, what is sent, what stays after a refused save, answers
// that are out of date, and a backend that does not have the rules.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NRadioGroup } from 'naive-ui'
import { formatTime } from '@/utils/licensePolicy'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))

const { default: OrgInternalDtrackPolicies } = await import('./OrgInternalDtrackPolicies.vue')

const ORG = '11111111-1111-4111-8111-111111111111'
// longer than a JavaScript number is exact
const ASSIGNMENT = '1798272000123456789'
const AT = '2026-12-01T10:00:00Z'
const CHANGED = 'The Dependency-Track assignment of this organization changed since this page was opened. Reload the page.'
const NOT_ASSIGNED = 'This organization does not use an internal Dependency-Track.'
const NOT_USED = 'These rules apply when the organization uses the internal Dependency-Track.'
const LATER = ' For this organization it takes effect when it uses the internal Dependency-Track.'
const MEMBERS = ' Members of all these organizations can see the name of the rule.'
const INSTANCE = { assignment: 'ASSIGNED', mode: 'INTERNAL', instanceName: 'default', sharing: 'EXCLUSIVE', state: 'READY', health: 'REACHABLE' }
const UNASSIGNED = { assignment: 'UNASSIGNED', mode: 'NONE', instanceName: null, sharing: null, state: null, health: null }
const RULE = { id: 'r1', name: 'No left-pad', description: null, expression: 'component.name == "left-pad"', violationType: 'OPERATIONAL',
    status: 'ACTIVE', syncState: 'IN_EFFECT', refusal: null, followsCpe: false, work: 1200, workPerVulnerability: 30, workPart: null }
const rule = (over: any = {}) => ({ ...RULE, ...over })
const set = (rules: any[] = [rule()], over: any = {}): any => ({ revision: 3, rules, unreadable: false, lastUpdated: AT, assignment: ASSIGNMENT, maxRules: 100,
    lastError: null, appliedAt: AT, groups: 12, groupsNotJudged: 0, groupsFailing: 0, groupsAtRest: 0, dataLoading: false, waitingSince: null,
    usedWork: 1200, maxWork: 600000, usedWorkPerVulnerability: 30, maxWorkPerVulnerability: 20000, ...over })
const input = ({ id, name, description, expression, violationType, status }: any) => ({ id, name, description, expression, violationType, status })
const refusal = (message: string) => ({ errors: [{ message }] })
const POLICY = { status: 'ACTIVE', unlistedLicenses: 'IGNORE', entries: [], lastUpdatedDate: AT, syncState: 'IN_EFFECT', appliedAt: null }

let rules: any
let instance: any
/** the instance and the assignment the license policy is read with; those of the rules unless a test says otherwise */
let policyOf: any
const mounted: VueWrapper[] = []
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const calls = (name: string) => [...query.mock.calls, ...mutate.mock.calls].filter(c => operation(c[0]) === name).map(c => c[0].variables)
const READ = 'dependencyTrackComponentRules'
const SAVE = 'saveDependencyTrackComponentRules'
const byId = (w: VueWrapper, id: string) => w.find(`[data-testid="${id}"]`)
const isIn = (id: string) => document.body.querySelector(`[data-testid="${id}"]`) !== null
const inModal = (id: string) => new DOMWrapper(document.body.querySelector(`[data-testid="${id}"]`)!)
const press = async (id: string) => { await inModal(id).trigger('click'); await flushPromises() }
const type = async (id: string, value: string) => { await inModal(id).find('input, textarea').setValue(value); await flushPromises() }
const typed = () => (inModal('rule-expression').find('textarea').element as HTMLTextAreaElement).value

async function answer (o: any): Promise<any> {
    const policy = policyOf ?? { instanceName: instance.instanceName, assignment: rules?.assignment }
    const view = { ...policy, revision: 1, policy: POLICY, lastError: null, attempts: 0, nextAttemptAt: null, leftoverLicenses: 0 }
    const forAdmin = instance.assignment === 'ASSIGNED' ? view : null
    if (instance instanceof Error) throw instance
    switch (operation(o)) {
    case READ:
        if (rules instanceof Error) throw rules
        return { data: { dependencyTrackComponentRules: rules, dependencyTrackInstance: instance, dependencyTrackLicensePolicyForAdmin: forAdmin } }
    case 'dependencyTrackLicensePolicyForAdmin': return { data: { dependencyTrackLicensePolicyForAdmin: forAdmin } }
    case 'dependencyTrackInstance': return { data: { dependencyTrackInstance: instance } }
    default: return { data: { spdxLicenseCatalogue: [] } }
    }
}

async function mountBlocks (props: any = {}) {
    const w = mount(OrgInternalDtrackPolicies, { props: { org: ORG, packageRules: true, ...props }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    return w
}
async function openEditor (button = 'edit-rule') {
    const w = await mountBlocks()
    await byId(w, button).trigger('click')
    await flushPromises()
    return w
}
const saves = (result: any) => mutate.mockImplementationOnce(async () => ({ data: { [SAVE]: result } }))

beforeEach(() => {
    vi.useFakeTimers()
    rules = set()
    instance = INSTANCE
    policyOf = undefined
    query.mockImplementation(answer)
    mutate.mockImplementation(async () => ({ data: { [SAVE]: { ruleSet: set([rule({ syncState: 'PENDING' })], { revision: 4 }), errors: [] } } }))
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

describe('what stands above the rules', () => {
    it('on a shared instance: whom they concern, who reads and changes them, and what a change does to the others', async () => {
        instance = { ...INSTANCE, sharing: 'SHARED' }
        const text = byId(await mountBlocks(), 'package-rules-shared').text()
        for (const part of ['This Dependency-Track is shared. These rules are evaluated on the packages of every organization that uses it',
            'Administrators of the other organizations can read and change these rules too.',
            'The limit of rules and the limit of work are shared.',
            'The names of the rules appear on violations and can be read by the members of all these organizations.',
            'its violations disappear from the releases of all these organizations, and release rules that rely on them can pass.',
            'a rejected release, is not taken back when the rule is changed or removed.',
            'the packages of every organization are checked again, which can take hours on a large installation.']) expect(text).toContain(part)
        expect(text).toMatch(/stays on Scan pending, in all organizations on this instance\.$/)
    })

    it('on an own instance: only what a change does to its packages', async () => {
        const w = await mountBlocks()
        expect(byId(w, 'package-rules-shared').exists()).toBe(false)
        expect(byId(w, 'package-rules-own').text()).toContain('the packages of this organization are checked again, which can take hours')
        expect(byId(w, 'package-rules-own').text()).toMatch(/stays on Scan pending\.$/)
        expect(byId(w, 'package-rules').text()).not.toContain('every organization')
    })

    it.each([['has an external Dependency-Track', 'EXTERNAL'], ['has none and does not use the internal one', 'NONE']])(
        'an organization that %s: when the rules apply, and nothing about packages the instance does not have', async (_name, mode) => {
            instance = { ...INSTANCE, mode }
            const w = await mountBlocks()
            expect(byId(w, 'package-rules-not-used').text()).toBe(NOT_USED)
            expect(byId(w, 'package-rules-own').exists()).toBe(false)
            expect(byId(w, 'add-rule').attributes('disabled')).toBeUndefined()
        })

    it('when the rules were changed last, also when the last one was deleted, and nothing when none were ever saved', async () => {
        expect(byId(await mountBlocks(), 'package-rules-changed').text()).toBe(`Last changed ${formatTime(AT)}.`)
        rules = set([])
        expect(byId(await mountBlocks(), 'package-rules-changed').exists()).toBe(true)
        rules = set([], { revision: null, lastUpdated: null })
        expect(byId(await mountBlocks(), 'package-rules-changed').exists()).toBe(false)
    })

    it('waiting packages are those of all organizations only on a shared instance', async () => {
        rules = set([rule({ syncState: 'PENDING' })])
        expect(byId(await mountBlocks(), 'package-rules-state').text()).toMatch(/stay on Scan pending\.$/)
        instance = { ...INSTANCE, sharing: 'SHARED' }
        expect(byId(await mountBlocks(), 'package-rules-state').text()).toContain('stay on Scan pending in all organizations on this instance.')
    })
})

describe('who sees no rules', () => {
    it.each([['Community Edition', { packageRules: false }]])('%s: the rules are not asked for', async (_name, props) => {
        const w = await mountBlocks(props)
        expect(byId(w, 'license-policy').exists()).toBe(true)
        expect(byId(w, 'package-rules').exists()).toBe(false)
        expect(calls(READ)).toEqual([])
    })

    it('a backend that does not know the operation: no rules and no error, and the license policy stands', async () => {
        rules = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
        const w = await mountBlocks()
        expect(byId(w, 'license-policy').exists()).toBe(true)
        expect(byId(w, 'package-rules').exists()).toBe(false)
        await vi.advanceTimersByTimeAsync(60_000)
        // with and without the field of a later version, and not again
        expect(calls(READ)).toHaveLength(2)
        expect(fire).not.toHaveBeenCalled()
    })

    it('an organization without an instance', async () => {
        instance = UNASSIGNED
        rules = null
        expect((await mountBlocks()).text()).toBe('')
    })
})

describe('a save', () => {
    it.each(['EXCLUSIVE', 'SHARED'])('%s: names the organization, sends the assignment back as it was read, and never names the instance', async (sharing) => {
        instance = { ...INSTANCE, sharing }
        const other = rule({ id: 'r2', name: 'Second' })
        rules = set([rule(), other])
        const w = await openEditor()
        expect(document.body.textContent).toContain('Package rule of default')
        await type('rule-name', 'Renamed')
        await press('save-rule')
        expect(calls(SAVE)).toEqual([{ org: ORG, assignment: ASSIGNMENT, rules: { expectedRevision: 3, rules: [{ ...input(rule()), name: 'Renamed' }, input(other)] } }])
        expect(JSON.stringify([...query.mock.calls, ...mutate.mock.calls].map(c => c[0].variables))).not.toContain('default')
        expect([...calls('internalDtrackComponentRules'), ...calls('internalDependencyTrackInstances')]).toEqual([])
        expect(isIn('rule-editor')).toBe(false)
        expect(byId(w, 'package-rules-state').text()).toContain('Saved.')
    })

    it('the next one goes on from the answer, without a read between them that it depends on', async () => {
        const w = await openEditor()
        saves({ ruleSet: set([rule()], { revision: 4 }), errors: [] })
        await press('save-rule')
        rules = set([rule()], { revision: 4 })
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(calls(SAVE)[1]).toEqual({ org: ORG, assignment: ASSIGNMENT, rules: { expectedRevision: 4, rules: [] } })
    })

    it.each([
        ['an own instance', 'EXCLUSIVE', 'INTERNAL', 'every package of this organization.', ''],
        ['a shared one', 'SHARED', 'INTERNAL', 'every package of all organizations that use this Dependency-Track.', MEMBERS],
        ['an own one that is not used', 'EXCLUSIVE', 'EXTERNAL', 'every package of this organization.', LATER],
        ['a shared one that is not used', 'SHARED', 'EXTERNAL', 'every package of all organizations that use this Dependency-Track.', MEMBERS + LATER]
    ])('asks by how the instance is used now, not when the editor was opened, and gives no number: %s', async (_name, sharing, mode, whose, rest) => {
        instance = { ...INSTANCE, sharing: sharing === 'SHARED' ? 'EXCLUSIVE' : 'SHARED' }
        await openEditor('add-rule')
        await type('rule-expression', 'true')
        instance = { ...INSTANCE, sharing, mode }
        fire.mockResolvedValue({ isConfirmed: false })
        await press('save-rule')
        const { text } = fire.mock.lastCall![0]
        expect(text.startsWith(`This rule will be evaluated for ${whose} ReARM cannot say beforehand`)).toBe(true)
        expect(text.endsWith(`then change the type.${rest}`)).toBe(true)
        expect(text).not.toMatch(/\d/)
        expect(calls('dependencyTrackInstance').at(-1)).toEqual({ org: ORG })
        expect(mutate).not.toHaveBeenCalled()
        expect(typed()).toBe('true')
    })

    it.each([['cannot be read', new Error('down'), 'down'], ['is gone', UNASSIGNED, NOT_ASSIGNED]])(
        'when the instance %s before the question: says so, asks nothing, and what was typed stays', async (_name, now, text) => {
            await openEditor('add-rule')
            await type('rule-expression', 'true')
            instance = now
            await press('save-rule')
            expect(inModal('rule-not-saved').text()).toContain(text)
            expect([fire, mutate].map(m => m.mock.calls.length)).toEqual([0, 0])
            expect(typed()).toBe('true')
        })

    it.each([CHANGED, NOT_ASSIGNED, 'The rules were changed in the meantime. Reload them.', 'Another change of package rules is being checked. Try again in a moment.',
        'Dependency-Track could not check the expression now. Try again when the instance is ready.'])(
        'refused with "%s": it is shown as it is, what was typed stays, and the same save can be sent again', async (message) => {
            const w = await openEditor()
            await type('rule-expression', 'vulns.exists(v, v.is_kev)')
            mutate.mockRejectedValueOnce(refusal(message))
            await press('save-rule')
            await vi.advanceTimersByTimeAsync(60_000)
            expect(inModal('rule-not-saved').text()).toContain(message)
            expect(typed()).toBe('vulns.exists(v, v.is_kev)')
            await press('save-rule')
            expect(calls(SAVE)[1]).toEqual(calls(SAVE)[0])
            expect(isIn('rule-editor')).toBe(false)
            expect(byId(w, 'package-rules').exists()).toBe(true)
        })

    it('a second check of the license expression is refused at the expression, and what was typed stays', async () => {
        const message = 'This rule alone needs more work than one rule may. A rule can check the license expression once. Put all licenses into one list.'
        saves({ ruleSet: null, errors: [{ ruleIndex: 0, field: 'expression', line: null, column: null, message }] })
        await openEditor()
        await type('rule-expression', 'spdx_expr_allows(a) || spdx_expr_allows(b)')
        await press('save-rule')
        expect(inModal('rule-error-expression').text()).toBe(message)
        expect(typed()).toBe('spdx_expr_allows(a) || spdx_expr_allows(b)')
    })

    it('after a refusal the reload starts again from what is stored, with its revision and assignment', async () => {
        const w = await openEditor()
        mutate.mockRejectedValueOnce(refusal(CHANGED))
        await press('save-rule')
        rules = set([rule({ name: 'Of the new one' })], { revision: 9, assignment: '42' })
        instance = { ...INSTANCE, instanceName: 'second' }
        await press('reload-rules')
        expect(isIn('rule-editor')).toBe(false)
        await byId(w, 'edit-rule').trigger('click')
        await flushPromises()
        expect(document.body.textContent).toContain('Package rule of second')
        await press('save-rule')
        expect(calls(SAVE)[1]).toMatchObject({ assignment: '42', rules: { expectedRevision: 9 } })
    })
})

describe('delete', () => {
    it.each([['SHARED', true], ['EXCLUSIVE', false]])('on an instance that is %s now, says whose releases lose the violations', async (sharing, ofAll) => {
        instance = { ...INSTANCE, sharing: ofAll ? 'EXCLUSIVE' : 'SHARED' }
        const w = await mountBlocks()
        instance = { ...INSTANCE, sharing }
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0].text.includes('from releases of all organizations that use this Dependency-Track')).toBe(ofAll)
        expect(calls(SAVE)).toEqual([{ org: ORG, assignment: ASSIGNMENT, rules: { expectedRevision: 3, rules: [] } }])
    })

    it('does not ask about a rule that somebody else deleted, nor when the rules cannot be read', async () => {
        const w = await mountBlocks()
        rules = new Error('down')
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(fire).not.toHaveBeenCalled()
        expect(byId(w, 'package-rules-load-error').text()).toBe('Could not load the package rules.')
        rules = set([], { revision: 5 })
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(fire.mock.calls.map(c => c[0].text)).toEqual(['Somebody else deleted this rule.'])
        expect(mutate).not.toHaveBeenCalled()
    })
})

describe('answers that do not belong together, or are out of date', () => {
    it.each([['another instance', { instanceName: 'second', assignment: ASSIGNMENT }], ['another assignment', { instanceName: 'default', assignment: '42' }]])(
        'rules read with %s than the rest are read again', async (_name, other) => {
            policyOf = other
            query.mockImplementation(async (o: any) => {
                const given = await answer(o)
                if (operation(o) === READ) policyOf = undefined
                return given
            })
            const w = await mountBlocks()
            expect(calls(READ)).toHaveLength(2)
            expect(byId(w, 'package-rule-r1').exists()).toBe(true)
        })

    it('parts that never belong together end in the error', async () => {
        policyOf = { instanceName: 'second', assignment: '42' }
        const w = await mountBlocks()
        expect(calls(READ)).toHaveLength(3)
        expect(byId(w, 'package-rules-load-error').exists()).toBe(true)
        expect(byId(w, 'package-rule-r1').exists()).toBe(false)
    })

    it('without knowing how the instance is used no rules are shown', async () => {
        instance = { ...INSTANCE, sharing: null }
        expect(byId(await mountBlocks(), 'package-rules-load-error').exists()).toBe(true)
    })

    it('the answer to a save does not replace the rules of an instance the organization went to meanwhile', async () => {
        rules = set([rule({ syncState: 'PENDING' })])
        const w = await openEditor()
        let done!: (v: any) => void
        mutate.mockImplementationOnce(() => new Promise(resolve => { done = resolve }))
        await press('save-rule')
        rules = set([rule({ name: 'Of the new one' })], { revision: 1, assignment: '42' })
        instance = { ...INSTANCE, instanceName: 'second' }
        await vi.advanceTimersByTimeAsync(10_000)
        done({ data: { [SAVE]: { ruleSet: set([rule({ name: 'Of the old one' })], { revision: 4 }), errors: [] } } })
        await flushPromises()
        expect(isIn('rule-editor')).toBe(false)
        expect(w.text()).toContain('Of the new one')
        expect(w.text()).not.toContain('Of the old one')
        expect(w.emitted('outdated')).toBeDefined()
    })

    it('nor those of a later save that was read already', async () => {
        rules = set([rule({ syncState: 'PENDING' })])
        const w = await openEditor()
        let done!: (v: any) => void
        mutate.mockImplementationOnce(() => new Promise(resolve => { done = resolve }))
        await press('save-rule')
        rules = set([rule({ name: 'Later' })], { revision: 5 })
        await vi.advanceTimersByTimeAsync(10_000)
        done({ data: { [SAVE]: { ruleSet: set([rule({ name: 'Mine' })], { revision: 4 }), errors: [] } } })
        await flushPromises()
        expect(byId(w, 'package-rule-r1').text()).toContain('Later')
    })
})

describe('the page around', () => {
    it('is told of the instance that was read', async () => {
        const w = await mountBlocks()
        instance = { ...INSTANCE, sharing: 'SHARED' }
        await byId(w, 'edit-rule').trigger('click')
        await flushPromises()
        expect(w.emitted('instance')!.at(-1)).toEqual([instance])
        expect(w.emitted('outdated')).toBeUndefined()
    })

    it.each([['moved', () => { instance = { ...INSTANCE, instanceName: 'second' }; rules = set([rule()], { assignment: '42' }) }],
        ['unassigned', () => { instance = UNASSIGNED; rules = null }],
        ['using an external one', () => { instance = { ...INSTANCE, mode: 'EXTERNAL' } }]])(
        'is read again once when the organization is %s, and only after the editor is closed, with what was typed', async (_name, change) => {
            rules = set([rule({ syncState: 'PENDING' })])
            const w = await openEditor()
            await type('rule-expression', 'true')
            change()
            await vi.advanceTimersByTimeAsync(10_000)
            expect(w.emitted('outdated')).toBeUndefined()
            expect(typed()).toBe('true')
            await press('cancel-rule')
            expect(w.emitted('outdated')).toHaveLength(1)
        })

    it('is not read again under the editor of rules when the license policy finds the change', async () => {
        const w = await openEditor()
        w.findComponent({ name: 'InternalDtrackLicensePolicy' }).vm.$emit('outdated')
        await flushPromises()
        expect(w.emitted('outdated')).toBeUndefined()
        await press('cancel-rule')
        expect(w.emitted('outdated')).toHaveLength(1)
    })

    it('nor under the editor of the license policy when the rules find it', async () => {
        const w = await mountBlocks()
        await byId(w, 'edit-license-policy').trigger('click')
        await flushPromises()
        w.findComponent({ name: 'InternalDtrackComponentRules' }).vm.$emit('outdated')
        await flushPromises()
        expect(w.emitted('outdated')).toBeUndefined()
        await press('cancel')
        expect(w.emitted('outdated')).toHaveLength(1)
    })
})

it('each of the two is read again after a save of the other', async () => {
    const w = await mountBlocks()
    const before = () => [calls(READ).length, calls('dependencyTrackLicensePolicyForAdmin').length]
    expect(before()).toEqual([1, 1])
    w.findComponent({ name: 'InternalDtrackLicensePolicy' }).vm.$emit('saved')
    await flushPromises()
    expect(before()).toEqual([2, 1])
    w.findComponent({ name: 'InternalDtrackComponentRules' }).vm.$emit('saved')
    await flushPromises()
    expect(before()).toEqual([2, 2])
})

it('the rules are read again until the instance is ready', async () => {
    rules = set([rule({ syncState: 'INSTANCE_NOT_READY' })])
    const w = await mountBlocks()
    rules = set()
    await vi.advanceTimersByTimeAsync(10_000)
    expect(byId(w, 'package-rules-state').text()).toContain('In effect.')
})

it('switching a rule off asks nothing', async () => {
    const w = await openEditor()
    await w.findComponent(NRadioGroup).find('input[value="DISABLED"]').trigger('change')
    await press('save-rule')
    expect(fire).not.toHaveBeenCalled()
    expect(calls(SAVE)[0].rules.rules[0].status).toBe('DISABLED')
})
