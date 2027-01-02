// @vitest-environment happy-dom
//
// The package rules of an internal Dependency-Track in System Settings: what the block shows for each state, how a refused
// rule differs from one that could not be checked, the editor and what it sends, when it asks first, how long the block keeps
// reading, and a backend that does not have the rules.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NRadioGroup, NSelect } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))

const { default: InternalDtrackComponentRules } = await import('./InternalDtrackComponentRules.vue')

const AT = '2026-12-01T10:00:00Z'
const HOSTILE = '<img src=x onerror=alert(1)>'
const rule = (over: any = {}) => ({ id: 'r1', name: 'No left-pad', description: null, expression: 'component.name == "left-pad"',
    violationType: 'OPERATIONAL', status: 'ACTIVE', syncState: 'IN_EFFECT', refusal: null, followsCpe: false, work: 1200,
    workPerVulnerability: 30, workPart: null, ...over })
const set = (rules: any[] = [rule()], over: any = {}) => ({ revision: 3, rules, unreadable: false, maxRules: 50, lastError: null, appliedAt: AT,
    groups: 12, groupsNotJudged: 0, groupsFailing: 0, groupsAtRest: 0, dataLoading: false, waitingSince: null, usedWork: 1200,
    maxWork: 1000000, usedWorkPerVulnerability: 30, maxWorkPerVulnerability: 5000, ...over })
const NONE = set([], { revision: null, appliedAt: null, usedWork: 0, usedWorkPerVulnerability: 0 })
const input = (r: any) => ({ id: r.id, name: r.name, description: r.description, expression: r.expression, violationType: r.violationType, status: r.status })
const NO_SUCH_FIELD = Object.assign(new Error('Validation error (FieldUndefined@[internalDtrackComponentRules]) : Field '
    + '\'internalDtrackComponentRules\' in type \'Query\' is undefined'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
const refusal = (message: string) => Object.assign(new Error(message), { errors: [{ message }] })

let served: any
let organizations: number
/** what the save answers */
let answered: any
const mounted: VueWrapper[] = []
const operation = (o: any) => (o.query ?? o.mutation).definitions[0].name.value
const reads = () => query.mock.calls.filter(c => operation(c[0]) === 'internalDtrackComponentRules').length
const byId = (w: VueWrapper, id: string) => w.find(`[data-testid="${id}"]`)
/** An element of the editor, which is teleported to the body. */
const inModal = (id: string) => new DOMWrapper(document.body.querySelector(`[data-testid="${id}"]`)!)
const isIn = (id: string) => document.body.querySelector(`[data-testid="${id}"]`) !== null
const press = async (id: string) => { await inModal(id).trigger('click'); await flushPromises() }
const type = async (id: string, value: string) => { await inModal(id).find('input, textarea').setValue(value); await flushPromises() }
const sent = () => mutate.mock.calls.map(c => c[0].variables)

async function mountBlock (rules: any, props: any = {}) {
    served = rules
    const w = mount(InternalDtrackComponentRules, { props: { name: 'default', ...props }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    return w
}
async function openEditor (rules: any, button = 'edit-rule', props?: any) {
    const w = await mountBlock(rules, props)
    await byId(w, button).trigger('click')
    await flushPromises()
    return w
}

beforeEach(() => {
    vi.useFakeTimers()
    organizations = 1
    answered = { ruleSet: set([rule({ syncState: 'PENDING' })], { revision: 4 }), errors: [] }
    query.mockImplementation(async (o: any) => {
        if (operation(o) === 'internalDependencyTrackInstances') {
            return { data: { internalDependencyTrackInstances: [{ name: 'default', organizationCount: organizations }] } }
        }
        const answer = await served
        if (answer instanceof Error) throw answer
        return { data: { internalDtrackComponentRules: answer } }
    })
    mutate.mockImplementation(async () => {
        const answer = await answered
        if (answer instanceof Error) throw answer
        return { data: { saveInternalDtrackComponentRules: answer } }
    })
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

describe('the block', () => {
    it('without rules says so and offers to add one', async () => {
        const w = await mountBlock(NONE)
        expect(byId(w, 'no-package-rules').text()).toBe('No package rules.')
        expect(byId(w, 'add-rule').exists()).toBe(true)
        expect(byId(w, 'package-rules-state').exists()).toBe(false)
    })

    // one that does not know it is asked once more, without the field of a later version
    it.each([['does not know the operation', NO_SUCH_FIELD, 2], ['answers it with nothing', null, 1]])('is absent on a backend that %s', async (_name, answer, asked) => {
        const w = await mountBlock(answer)
        expect(w.text()).toBe('')
        expect(byId(w, 'package-rules').exists()).toBe(false)
        await vi.advanceTimersByTimeAsync(60_000)
        expect(reads()).toBe(asked)
    })

    it('says that the rules could not be loaded', async () => {
        const w = await mountBlock(new Error('down'))
        expect(byId(w, 'package-rules-load-error').text()).toBe('Could not load the package rules.')
        expect(byId(w, 'add-rule').exists()).toBe(false)
    })

    it('shows the shared state once, and what each rule is', async () => {
        const w = await mountBlock(set([rule(), rule({ id: 'r2', name: 'Second', description: 'why', violationType: 'SECURITY', workPart: 'a loop' }),
            rule({ id: 'r3', name: 'Off', status: 'DISABLED', syncState: 'DISABLED', work: null })]))
        expect(w.findAll('[data-testid="package-rules-state"]')).toHaveLength(1)
        expect(byId(w, 'package-rules-state').text()).toContain('In effect.')
        expect(byId(w, 'package-rule-r1').text()).toContain('Operational violation, switched on')
        expect(byId(w, 'package-rule-r2').text()).toContain('Security violation, switched on')
        expect(byId(w, 'package-rule-r2').text()).toContain('costliest: a loop')
        expect(byId(w, 'package-rule-r2').text()).toContain('why')
        expect(byId(w, 'package-rule-r3').text()).toContain('Switched off. Dependency-Track does not evaluate it.')
        expect(byId(w, 'package-rules-work').text()).toContain('3 of at most 50 rules.')
        expect(byId(w, 'package-rules-not-counted').exists()).toBe(false)
    })

    it('a refused rule has its reasons and its own text; one that could not be checked has neither', async () => {
        const refused = await mountBlock(set([rule({ syncState: 'REFUSED', refusal: 'Line 1, column 3: unknown field\nLine 2, column 1: other' })]))
        expect(byId(refused, 'rule-refusal-reason').text()).toBe('Line 1, column 3: unknown field\nLine 2, column 1: other')
        expect(byId(refused, 'rule-refusal').text()).toContain('The rule is refused and not applied.')
        expect(byId(refused, 'rule-state').text()).toBe('REFUSED')
        expect(byId(refused, 'package-rules-state').exists()).toBe(false)
        expect(byId(refused, 'package-rules-not-counted').exists()).toBe(true)

        const failed = await mountBlock(set([rule({ syncState: 'FAILED' })], { lastError: 'UNREACHABLE' }))
        expect(byId(failed, 'rule-refusal').exists()).toBe(false)
        expect(byId(failed, 'rule-state').text()).toBe('FAILED')
        expect(byId(failed, 'package-rules-state').text()).toContain('Dependency-Track did not answer. ReARM keeps trying.')
        expect(failed.text()).not.toContain('refused')
    })

    it('shows the advice when the check takes long', async () => {
        const w = await mountBlock(set([rule({ syncState: 'EVALUATION_FAILING' })], { groupsFailing: 1 }))
        expect(byId(w, 'package-rules-advice').text()).toContain('restart Dependency-Track')
    })

    it('shows texts of users and of Dependency-Track as text', async () => {
        const w = await mountBlock(set([rule({ name: HOSTILE, description: HOSTILE, workPart: HOSTILE, syncState: 'REFUSED', refusal: HOSTILE })]))
        expect(w.find('img').exists()).toBe(false)
        expect(w.text().split(HOSTILE)).toHaveLength(5)
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(fire.mock.calls[0][0].titleText).toContain(HOSTILE)
        expect(fire.mock.calls[0][0]).not.toHaveProperty('html')
        expect(fire.mock.calls[0][0]).not.toHaveProperty('title')
    })

    it('keeps reading until the rules are in effect, and again when the instance or the license policy changed', async () => {
        const w = await mountBlock(set([rule({ syncState: 'PENDING' })]))
        await vi.advanceTimersByTimeAsync(10_000)
        expect(reads()).toBe(2)
        served = set()
        await vi.advanceTimersByTimeAsync(10_000)
        expect(byId(w, 'package-rules-state').text()).toContain('In effect.')
        await vi.advanceTimersByTimeAsync(60_000)
        expect(reads()).toBe(3)
        await w.setProps({ instanceState: 'READY' })
        await w.setProps({ follows: 'x' })
        await flushPromises()
        expect(reads()).toBe(5)
    })

    it('while they cannot be changed it says why, and no button changes them', async () => {
        const w = await mountBlock(set(), { editBlocked: 'Assign it first' })
        expect(byId(w, 'package-rules-blocked').text()).toBe('Assign it first.')
        for (const id of ['add-rule', 'edit-rule', 'delete-rule']) expect(byId(w, id).attributes('disabled'), id).toBeDefined()
        expect(byId(await mountBlock(set()), 'package-rules-blocked').exists()).toBe(false)
    })

    it('says when the rules were changed last, and nothing that is meant for the administrators of an organization', async () => {
        const w = await mountBlock(set([rule()], { lastUpdated: AT }), { shared: true })
        expect(byId(w, 'package-rules-changed').text()).toMatch(/^Last changed 2026-12-01/)
        for (const id of ['package-rules-shared', 'package-rules-own', 'package-rules-not-used']) expect(byId(w, id).exists(), id).toBe(false)
    })

    it('offers no further rule when the list is full', async () => {
        const w = await mountBlock(set([rule()], { maxRules: 1 }))
        expect(byId(w, 'add-rule').attributes('disabled')).toBeDefined()
    })
})

describe('delete', () => {
    it('asks, then sends the list without the rule', async () => {
        const other = rule({ id: 'r2', name: 'Second' })
        const w = await mountBlock(set([rule(), other]))
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(sent()).toEqual([{ name: 'default', rules: { rules: [input(other)], expectedRevision: 3 } }])
        expect(w.emitted('saved')).toHaveLength(1)
        expect(byId(w, 'package-rules-state').text()).toContain('Saved.')
    })

    it('does nothing without a yes, and says why the server said no', async () => {
        fire.mockResolvedValueOnce({ isConfirmed: false })
        const w = await mountBlock(set())
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
        answered = refusal('The rules were changed in the meantime. Reload them.')
        await byId(w, 'delete-rule').trigger('click')
        await flushPromises()
        expect(fire.mock.lastCall![0].text).toBe('The rules were changed in the meantime. Reload them.')
        // when the page opens, before each question, and after the refusal
        expect(reads()).toBe(4)
    })
})

describe('the editor', () => {
    it('adds a rule: operational and switched on by default, asked about first', async () => {
        const w = await openEditor(set(), 'add-rule')
        expect(w.findComponent(NSelect).props('value')).toBe('OPERATIONAL')
        expect(w.findComponent(NRadioGroup).props('value')).toBe('ACTIVE')
        await type('rule-name', 'New one')
        await type('rule-expression', 'vulns.exists(v, v.is_kev)')
        organizations = 3
        await press('save-rule')
        expect(fire.mock.calls[0][0].titleText).toBe('Save the package rule "New one"?')
        expect(fire.mock.calls[0][0].text).toContain('3 organizations')
        expect(sent()).toEqual([{ name: 'default', rules: { expectedRevision: 3, rules: [input(rule()),
            { id: null, name: 'New one', description: null, expression: 'vulns.exists(v, v.is_kev)', violationType: 'OPERATIONAL', status: 'ACTIVE' }] } }])
        expect(isIn('rule-editor')).toBe(false)
        expect(w.emitted('saved')).toHaveLength(1)
    })

    it('renames without a question, and keeps the other rules as they are', async () => {
        const other = rule({ id: 'r2', name: 'Second', syncState: 'REFUSED', refusal: 'no' })
        await openEditor(set([rule(), other]))
        await type('rule-name', 'Renamed')
        await press('save-rule')
        expect(fire).not.toHaveBeenCalled()
        expect(sent()[0].rules).toEqual({ expectedRevision: 3, rules: [{ ...input(rule()), name: 'Renamed' }, input(other)] })
    })

    it('switches a rule off without a question', async () => {
        const w = await openEditor(set())
        await w.findComponent(NRadioGroup).find('input[value="DISABLED"]').trigger('change')
        await press('save-rule')
        expect(fire).not.toHaveBeenCalled()
        expect(sent()[0].rules.rules[0].status).toBe('DISABLED')
    })

    it('a no to the question sends nothing and keeps the text', async () => {
        fire.mockResolvedValue({ isConfirmed: false })
        await openEditor(set())
        await type('rule-expression', 'true')
        await press('save-rule')
        expect(mutate).not.toHaveBeenCalled()
        expect((inModal('rule-expression').find('textarea').element as HTMLTextAreaElement).value).toBe('true')
    })

    it('a refusal stands at its field and says that nothing was saved', async () => {
        answered = { ruleSet: null, errors: [
            { ruleIndex: 1, field: 'expression', line: 2, column: 5, message: HOSTILE },
            { ruleIndex: 0, field: 'expression', line: null, column: null, message: 'too much work' },
            { ruleIndex: 100, field: 'rules', line: null, column: null, message: 'too many rules' }] }
        await openEditor(set(), 'add-rule')
        await press('save-rule')
        expect(inModal('rule-error-expression').text()).toBe(`Line 2, column 5: ${HOSTILE}`)
        expect(document.body.querySelector('img')).toBeNull()
        expect(inModal('rule-refused').text()).toContain('Refused. Nothing was saved.')
        expect(inModal('rule-refused').text()).toContain('Rule "No left-pad": too much work')
        expect(inModal('rule-refused').text()).toContain('too many rules')
        expect(isIn('rule-not-saved')).toBe(false)
    })

    it('a check that could not be made is not a refusal, and the text stays', async () => {
        answered = refusal('Dependency-Track could not check the expression now. Try again when the instance is ready.')
        const w = await openEditor(set())
        await type('rule-expression', 'true')
        await press('save-rule')
        expect(inModal('rule-not-saved').text()).toContain('The save did not go through.')
        expect(inModal('rule-not-saved').text()).toContain('Dependency-Track could not check the expression now. Try again when the instance is ready.')
        expect(isIn('rule-refused')).toBe(false)
        expect((inModal('rule-expression').find('textarea').element as HTMLTextAreaElement).value).toBe('true')
        expect(w.emitted('saved')).toBeUndefined()
    })

    it('a conflict offers to reload, which closes the editor and reads again', async () => {
        answered = refusal('The rules were changed in the meantime. Reload them.')
        const w = await openEditor(set())
        await press('save-rule')
        served = set([rule({ name: 'Of somebody else' })], { revision: 9 })
        await press('reload-rules')
        expect(isIn('rule-editor')).toBe(false)
        expect(byId(w, 'package-rule-r1').text()).toContain('Of somebody else')
    })

    it('says that Dependency-Track checks, as long as the save is on its way', async () => {
        let answer!: (value: any) => void
        answered = new Promise(resolve => { answer = resolve })
        await openEditor(set())
        await press('save-rule')
        expect(isIn('rule-checking')).toBe(true)
        expect(inModal('cancel-rule').attributes('disabled')).toBeDefined()
        answer({ ruleSet: set(), errors: [] })
        await flushPromises()
        expect(isIn('rule-editor')).toBe(false)
    })

    it('opens on what is stored now, and not for a rule somebody else deleted', async () => {
        const w = await mountBlock(set())
        served = set([rule({ name: 'Newer' })], { revision: 8 })
        await byId(w, 'edit-rule').trigger('click')
        await flushPromises()
        expect((inModal('rule-name').find('input').element as HTMLInputElement).value).toBe('Newer')
        await press('cancel-rule')
        served = set([], { revision: 9 })
        await byId(w, 'edit-rule').trigger('click')
        await flushPromises()
        expect(fire.mock.lastCall![0].text).toBe('Somebody else deleted this rule.')
        expect(isIn('rule-editor')).toBe(false)
    })

    it('stored rules that cannot be read are replaced only after saying so', async () => {
        const w = await openEditor(set([], { unreadable: true }), 'add-rule')
        expect(byId(w, 'package-rules-unreadable').text()).toContain('Saving replaces them.')
        expect(isIn('editor-unreadable')).toBe(true)
    })

    it('an example fills an empty expression only', async () => {
        await openEditor(NONE, 'add-rule')
        await press('use-example')
        expect((inModal('rule-expression').find('textarea').element as HTMLTextAreaElement).value).toContain('component.name in [')
        expect(inModal('use-example').attributes('disabled')).toBeDefined()
    })

    it('says who sees the name', async () => {
        await openEditor(NONE, 'add-rule', { shared: true })
        expect(inModal('rule-editor').text()).toContain('in every organization that uses this Dependency-Track')
    })
})
