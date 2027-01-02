// @vitest-environment happy-dom
//
// The policy-wide actions and rules of an approval policy are saved as one list. The real page runs here over
// a server that keeps the lists, gives new entries a uuid and checks each document against the schema, so that
// the page can be compared with what is stored after a good save and after a refused one.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ApolloClient, ApolloLink, InMemoryCache, Observable } from '@apollo/client/core'
import { buildSchema, graphql, print } from 'graphql'
import { readdirSync, readFileSync } from 'fs'
import { join } from 'path'
import { NDataTable, NModal, NPopconfirm, NSelect, NSwitch } from 'naive-ui'
import { ref } from 'vue'
import { createStore } from 'vuex'

// Read from the package root: schemaDriftSupport resolves import.meta.url, which is no file URL in a DOM spec.
const schemaDir = join(process.cwd(), '../backend/src/main/resources/schema')
const schema = buildSchema(readdirSync(schemaDir).filter((f) => f.endsWith('.graphqls')).sort()
    .map((f) => readFileSync(join(schemaDir, f), 'utf8')).join('\n'))

const ACTIONS = 'setGlobalOutputEvents'
const RULES = 'setGlobalInputEvents'
const server = vi.hoisted(() => ({
    policies: [] as any[], entries: [] as any[], roles: [] as any[], users: [] as any[], sent: [] as any[], minted: 0, retired: new Set<string>(),
    answer: null as null | ((operation: string, nth: number) => any), lost: null as null | ((operation: string, nth: number) => any),
    calls: {} as Record<string, number>, usersFail: false, release: () => {}
}))
/** One call to the server: `answer` can refuse it or take its place, `lost` drops the answer of a call that was carried out. */
async function call (name: string, run: () => any) {
    const nth = server.calls[name] = (server.calls[name] || 0) + 1
    const answer = await server.answer?.(name, nth) ?? await run()
    if (server.lost?.(name, nth)) throw new Error('connection lost')
    return answer
}
const notification = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }))
const route = vi.hoisted(() => ({ params: { orguuid: 'org-1' }, query: { tab: 'policies' } as any, hash: '' }))

function store (policyUuid: string, field: string, events: any[]) {
    const policy = server.policies.find((p) => p.uuid === policyUuid)
    for (const event of events) {
        if (event.uuid && server.retired.has(event.uuid)) throw new Error(`'${event.name}' was removed from this policy`)
        if (event.uuid && !policy[field].some((e: any) => e.uuid === event.uuid)) throw new Error(`'${event.name}' carries a uuid in use`)
    }
    policy[field].filter((e: any) => !events.some((n) => n.uuid === e.uuid)).forEach((e: any) => server.retired.add(e.uuid))
    policy[field] = events.map((e) => ({ ...e, uuid: e.uuid || `minted-${++server.minted}` }))
    return policy
}
const rootValue = {
    organizations: () => [{ uuid: 'org-0', approvalRoles: [] }, { uuid: 'org-1', approvalRoles: server.roles }],
    approvalPoliciesOfOrg: () => JSON.parse(JSON.stringify(server.policies)),
    approvalEntriesOfOrg: () => server.entries,
    ciIntegrations: () => [],
    environmentTypes: () => ['DEV', 'PROD'],
    users: () => { if (server.usersFail) throw new Error('no users today'); return server.users },
    setGlobalOutputEvents: ({ approvalPolicyUuid, events }: any) => store(approvalPolicyUuid, 'globalOutputEvents', events),
    setGlobalInputEvents: ({ approvalPolicyUuid, events }: any) => store(approvalPolicyUuid, 'globalInputEvents', events),
    createApprovalEntry: ({ approvalEntry }: any) => {
        const entry = { uuid: `entry-${server.entries.length}`, approvalName: approvalEntry.approvalName, approvalRequirements: approvalEntry.approvalRequirements }
        server.entries.push(entry)
        return entry
    },
    createApprovalPolicy: ({ approvalPolicy }: any) => {
        const policy = { uuid: `policy-${server.policies.length}`, policyName: approvalPolicy.policyName, approvalEntryDetails: [], globalOutputEvents: [], globalInputEvents: [] }
        server.policies.push(policy)
        return policy
    }
}

vi.mock('../utils/graphql', () => ({
    default: new ApolloClient({
        cache: new InMemoryCache({}),
        link: new ApolloLink((operation) => new Observable((observer) => {
            (async () => {
                const name = operation.operationName!
                if (name === ACTIONS || name === RULES) server.sent.push({ name, ...JSON.parse(JSON.stringify(operation.variables)) })
                observer.next(await call(name, () => graphql({ schema, source: print(operation.query), rootValue, variableValues: operation.variables })))
                observer.complete()
            })().catch((e) => observer.error(e))
        }))
    })
}))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))
vi.mock('vue-router', async (original) => ({
    ...await original<any>(), useRoute: () => route, useRouter: () => ({ push: vi.fn(), replace: vi.fn() })
}))
vi.mock('naive-ui', async (original) => ({ ...await original<any>(), useNotification: () => notification }))

const { default: OrgSettings } = await import('./OrgSettings.vue')
const { default: CelExpressionBuilder } = await import('./CelExpressionBuilder.vue')

const email = (uuid: string, name: string, users: string[] | null = ['user-1']) => ({ uuid, name, type: 'EMAIL_NOTIFICATION', users, notificationMessage: 'message' })
const reject = (uuid: string, name: string) => ({ uuid, name, type: 'RELEASE_LIFECYCLE_CHANGE', toReleaseLifecycle: 'REJECTED', users: [] })
const rule = (uuid: string, name: string, more: any = {}) => ({ uuid, name, celExpression: 'release.version == "1"', outputEvents: [], outputEventsOnFalse: [], enabled: true, ...more })

let page: any
const org = ref<any>()
async function open (policy: string | null = 'policy-A') {
    org.value = { uuid: 'org-1', name: 'Org', approvalRoles: [...server.roles] }
    page = mount(OrgSettings, {
        global: {
            plugins: [createStore({
                getters: {
                    myuser: () => ({ uuid: 'user-1', installationType: 'SAAS', permissions: { permissions: [{ org: 'org-1', object: 'org-1', scope: 'ORGANIZATION', type: 'ADMIN' }] } }),
                    orgById: () => () => org.value, componentsOfOrg: () => () => [], productsOfOrg: () => () => [],
                    allResourceGroups: () => []
                },
                mutations: { UPDATE_ORGANIZATION: (_: any, updated: any) => { org.value = updated } },
                actions: {
                    fetchComponents: () => [], fetchProducts: () => [],
                    addApprovalRole: async ({ commit }: any, { approvalRole }: any) => {
                        commit('UPDATE_ORGANIZATION', { ...org.value, approvalRoles: await call('addApprovalRole', () => {
                            if (server.roles.some((r) => r.id.toUpperCase() === approvalRole.id.toUpperCase())) throw new Error('A role with this id already exists!')
                            return server.roles = [...server.roles, approvalRole]
                        }) })
                    },
                    fetchUsers: () => { if (server.usersFail) throw new Error('no users today'); server.calls.users = (server.calls.users || 0) + 1; return server.users }
                }
            })]
        },
        attachTo: document.body
    })
    await settled()
    if (policy) await select(policy)
}
const settled = async () => { for (let i = 0; i < 6; i++) { await new Promise((done) => setTimeout(done)); await flushPromises() } }
const tables = () => page.findAllComponents(NDataTable)
const rows = (table: number) => (tables()[table]?.props('data') || []) as any[]
/** What the page lists: the names of the actions and of the rules. */
const actions = () => rows(1).map((r) => r.name)
const rules = () => rows(2).map((r) => r.name)
const stored = (policy = 'policy-A') => server.policies.find((p) => p.uuid === policy)
const select = async (policy: string) => { tables()[0].props('rowProps')(rows(0).find((r) => r.uuid === policy)).onClick(); await settled() }
const icon = (title: string, nth = 0) => page.findAll(`[title="${title}"]`)[nth]
const click = async (title: string, nth = 0) => { await icon(title, nth).trigger('click'); await settled() }
/** The nth popconfirm of the page that belongs to this icon, confirmed as its button does it. */
const confirm = (title: string, nth = 0) => {
    const all = page.findAllComponents(NPopconfirm).filter((p: any) => p.find(`[title="${title}"]`).exists())
    return all[nth].props('onPositiveClick')()
}
const remove = async (title: string, nth = 0) => { confirm(title, nth); await settled() }
const shown = (title: string) => [...document.querySelectorAll('.n-modal')].find((m) => m.querySelector('h2')?.textContent === title) as HTMLElement | undefined
/** How many forms are open; one that closes stays in the document for a moment. */
const openForms = () => page.findAllComponents(NModal).filter((m: any) => m.props('show')).length
const input = (title: string, placeholder: string) => shown(title)!.querySelector(`input[placeholder="${placeholder}"]`) as HTMLInputElement
const fill = async (title: string, placeholder: string, text: string) => {
    const field = input(title, placeholder)
    field.value = text
    field.dispatchEvent(new Event('input'))
    await settled()
}
const press = (title: string, label: string, nth = 0) => {
    ([...shown(title)!.querySelectorAll('button')].filter((b) => b.textContent?.trim() === label)[nth] as HTMLButtonElement).click()
}
const save = async (title: string) => { press(title, 'Save'); await settled() }
const [NEW_ACTION, OLD_ACTION, NEW_RULE, OLD_RULE] = ['Add Policy-Wide Action', 'Edit Policy-Wide Action', 'Add Policy-Wide Rule', 'Edit Policy-Wide Rule']
const messages = () => ({ success: notification.success.mock.calls.map((c) => c[0].content), error: notification.error.mock.calls.map((c) => c[0].content) })
const [CHANGED, NOT_READ] = ['The lists have changed. Look at them before you try again. ', 'The lists could not be read again. Reload the page to see what is stored. ']
/** The server carries the operation out, but its answer does not arrive. */
const lose = (...operations: [string, number][]) => { server.lost = (name, n) => operations.some(([o, nth]) => o === name && nth === n) }
const refuse = (operation: string, nth?: number) => { server.answer = (name, n) => { if (name === operation && (!nth || n === nth)) throw new Error('refused by the server') } }
const SAVED = (what: string) => ({ success: [`Policy-wide ${what}`], error: [] })
const REFUSED = { success: [], error: ['refused by the server'] }

const type = async (value: string) => {
    page.findAllComponents(NSelect).find((s: any) => s.props('options')?.some((o: any) => o.value === 'EMAIL_NOTIFICATION'))!.vm.$emit('update:value', value)
    await settled()
}
/** Opens the form for a new action and fills it; the caller saves. */
async function newAction (name: string, kind = 'RELEASE_LIFECYCLE_CHANGE') {
    await click('Add Policy-Wide Action')
    await fill(NEW_ACTION, 'Enter name', name)
    await type(kind)
}
async function newRule (name: string) {
    await click('Add Policy-Wide Rule')
    await fill(NEW_RULE, 'Enter name', name)
    page.findAllComponents(CelExpressionBuilder)[1].vm.$emit('update:modelValue', 'release.version == "2"')
    attachedLists()[0].vm.$emit('update:value', ['a-2'])
    await settled()
}
/** The two lists of actions in the rule form: fired when the condition is met, and when it is not. */
const attachedLists = () => page.findAllComponents(NSelect).filter((s: any) => /^(Fired when|Optional)/.test(s.props('placeholder')))
const attached = () => attachedLists().map((s: any) => s.props('value'))
const switches = () => tables()[2].findAllComponents(NSwitch).map((s: any) => s.props('value'))
const turn = async (row: number, on: boolean) => { tables()[2].findAllComponents(NSwitch)[row].vm.$emit('update:value', on); await settled() }
/** Keeps the answers of an operation back until the returned function is called; the server has stored by then. */
const hold = (operation: string) => {
    let go!: () => void
    const wait = new Promise<void>((done) => { go = done })
    server.answer = async (name) => { if (name === operation) await wait }
    server.release = () => { server.answer = null; go() }
    return async () => { server.release(); await settled() }
}
const close = () => page.findAllComponents(NModal).filter((m: any) => m.props('show')).at(-1).vm.$emit('update:show', false)

beforeEach(() => {
    Object.assign(server, {
        policies: [
            { uuid: 'policy-A', policyName: 'A', approvalEntryDetails: [], globalOutputEvents: [email('a-1', 'mail'), reject('a-2', 'reject')],
                globalInputEvents: [rule('ra-1', 'first', { outputEvents: ['a-2'] }), rule('ra-2', 'second')] },
            { uuid: 'policy-B', policyName: 'B', approvalEntryDetails: [], globalOutputEvents: [reject('b-1', 'of B')], globalInputEvents: [] }
        ],
        entries: [{ uuid: 'entry-x', approvalName: 'x', approvalRequirements: [] }],
        roles: [{ id: 'DEV', displayView: 'Developer' }],
        users: [
            { uuid: 'user-1', name: 'One', email: 'one@example.test', status: 'ACTIVE' },
            { uuid: 'user-2', name: '', email: 'two@example.test', status: 'ACTIVE' },
            { uuid: 'user-3', name: 'Three', email: 'three@example.test', status: 'INACTIVE' }
        ],
        sent: [], minted: 0, retired: new Set(), answer: null, lost: null, calls: {}, usersFail: false
    })
    route.query = { tab: 'policies' }
    Object.values(notification).forEach((f) => f.mockClear())
})
afterEach(() => { server.release(); page?.unmount(); document.body.innerHTML = '' })

describe('policy-wide actions and rules: what a save leaves on the page', () => {
    const operations: [string, string, string, () => Promise<void>, string | null, () => any[]][] = [
        ['create an action', ACTIONS, 'actions saved.', async () => { await newAction('new'); await save(NEW_ACTION) }, NEW_ACTION, () => ['mail', 'reject', 'new']],
        ['edit an action', ACTIONS, 'actions saved.', async () => { await click('Edit Action', 0); await fill(OLD_ACTION, 'Enter name', 'renamed'); await save(OLD_ACTION) }, OLD_ACTION, () => ['renamed', 'reject']],
        ['delete an action', ACTIONS, 'action deleted.', () => remove('Delete Action', 0), null, () => ['reject']],
        ['create a rule', RULES, 'rules saved.', async () => { await newRule('new'); await save(NEW_RULE) }, NEW_RULE, () => ['first', 'second', 'new']],
        ['edit a rule', RULES, 'rules saved.', async () => { await click('Edit Rule', 0); await fill(OLD_RULE, 'Enter name', 'renamed'); await save(OLD_RULE) }, OLD_RULE, () => ['renamed', 'second']],
        ['delete a rule', RULES, 'rule deleted.', () => remove('Delete Rule', 0), null, () => ['second']],
        ['switch a rule off', RULES, 'rules saved.', () => turn(0, false), null, () => ['first', 'second']]
    ]
    const before = { actions: ['mail', 'reject'], rules: ['first', 'second'], on: [true, true] }
    const now = () => ({ actions: actions(), rules: rules(), on: switches() })

    it.each(operations)('%s, refused', async (_name, operation, _done, run, form) => {
        await open()
        refuse(operation)
        await run()
        expect(messages()).toEqual(REFUSED)
        expect(now()).toEqual(before)
        expect(openForms()).toBe(form ? 1 : 0)
        if (form) expect(input(form, 'Enter name').value).toBe(form.startsWith('Add') ? 'new' : 'renamed')
        // what is listed after choosing the policy again is still what is stored
        await select('policy-A')
        await select('policy-A')
        expect(now()).toEqual(before)
    })

    it.each(operations)('%s, stored', async (name, operation, done, run, _form, names) => {
        await open()
        await run()
        expect(messages()).toEqual(SAVED(done))
        expect(operation === ACTIONS ? actions() : rules()).toEqual(names())
        expect(rows(operation === ACTIONS ? 1 : 2).map((r) => r.uuid)).toEqual(stored()[operation === ACTIONS ? 'globalOutputEvents' : 'globalInputEvents'].map((e: any) => e.uuid))
        expect(openForms()).toBe(0)
        expect(switches()[0]).toBe(name !== 'switch a rule off')
        // the answer is enough: nothing is read again after a good save
        expect(server.calls.approvalPoliciesOfOrg).toBe(1)
    })

    it('an answer without data is a failure', async () => {
        await open()
        server.answer = (name) => name === ACTIONS ? { data: { [ACTIONS]: null } } : undefined
        await remove('Delete Action', 0)
        expect(messages()).toEqual({ success: [], error: ['The server did not confirm the change.'] })
        expect(actions()).toEqual(['mail', 'reject'])
    })

    it('a refused entry is not part of a later save', async () => {
        await open()
        refuse(ACTIONS, 1)
        await newAction('refused')
        await save(NEW_ACTION)
        await newAction('later')
        await save(NEW_ACTION)
        expect(server.sent[1].events.map((e: any) => e.name)).toEqual(['mail', 'reject', 'later'])
        refuse(RULES, 1)
        await newRule('refused')
        await save(NEW_RULE)
        await turn(1, false)
        expect(server.sent[3].events.map((e: any) => e.name)).toEqual(['first', 'second'])
        expect(stored().globalInputEvents.map((e: any) => e.enabled)).toEqual([true, false])
    })

    it('after a failure the page shows what somebody else stored in the meantime', async () => {
        await open()
        stored().globalOutputEvents = [reject('a-9', 'of somebody else')]
        await remove('Delete Action', 0)
        expect(messages()).toEqual({ success: [], error: [CHANGED + `'reject' carries a uuid in use`] })
        expect(actions()).toEqual(['of somebody else'])
    })

    it('a change that was stored although its answer was lost is on the page, and the message says that the lists have changed', async () => {
        await open()
        lose([ACTIONS, 1], [RULES, 1])
        await newAction('new')
        await save(NEW_ACTION)
        expect(actions()).toEqual(['mail', 'reject', 'new'])
        // the form stays: the person decides whether to save a second one
        expect(openForms()).toBe(1)
        await turn(0, false)
        expect(switches()).toEqual([false, true])
        expect(messages()).toEqual({ success: [], error: [CHANGED + 'connection lost', CHANGED + 'connection lost'] })
    })

    it.each<[string, string, () => Promise<void>, () => Promise<void>]>([
        ['an action', ACTIONS, async () => { await newAction('new'); await save(NEW_ACTION) }, () => remove('Delete Action', 0)],
        ['a rule', RULES, () => turn(0, false), () => remove('Delete Rule', 0)]
    ])('%s is stored and the next change refused: the message does not say that the lists have changed', async (_what, operation, saved, refused) => {
        await open()
        await saved()
        const lists = now()
        refuse(operation)
        await refused()
        expect(messages().error).toEqual(REFUSED.error)
        expect(now()).toEqual(lists)
    })

    it.each([['refused', ['mail', 'reject']], ['its answer lost', ['reject']]])('a delete, %s, and the lists cannot be read again: one message says to reload', async (how, inStore) => {
        await open()
        server.answer = (name) => { if (name === 'approvalPoliciesOfOrg' || (name === ACTIONS && how === 'refused')) throw new Error('connection lost') }
        lose([ACTIONS, 1])
        await remove('Delete Action', 0)
        expect(messages()).toEqual({ success: [], error: [NOT_READ + 'connection lost'] })
        expect(stored().globalOutputEvents.map((e: any) => e.name)).toEqual(inStore)
        // and the next change works again
        server.answer = null
        await turn(0, false)
        expect(messages().success).toEqual(['Policy-wide rules saved.'])
    })
})

describe('policy-wide actions and rules: while a save runs', () => {
    it('the answer goes to the policy it names, also when another one is chosen', async () => {
        await open()
        const release = hold(ACTIONS)
        confirm('Delete Action', 0)
        await settled()
        await select('policy-B')
        expect(actions()).toEqual(['of B'])
        await release()
        expect(actions()).toEqual(['of B'])
        await newAction('added')
        await save(NEW_ACTION)
        expect(server.sent[1]).toMatchObject({ approvalPolicyUuid: 'policy-B', events: [{ uuid: 'b-1' }, { name: 'added' }] })
        await select('policy-A')
        expect(actions()).toEqual(['reject'])
    })

    it('a second change waits for the first one', async () => {
        await open()
        const release = hold(RULES)
        turn(0, false)
        await settled()
        // the switches and the delete icons do nothing, the save buttons are busy
        expect(page.findAllComponents(NSwitch).map((s: any) => s.props('disabled'))).toEqual([true, true])
        expect(tables().slice(1).flatMap((t: any) => t.findAllComponents(NPopconfirm)).map((p: any) => p.props('disabled'))).toEqual([true, true, true, true])
        confirm('Delete Rule', 1)
        await settled()
        await newAction('double')
        press(NEW_ACTION, 'Save')
        await release()
        expect(server.sent).toHaveLength(1)
        expect(switches()).toEqual([false, true])
        expect(page.findAllComponents(NSwitch).map((s: any) => s.props('disabled'))).toEqual([false, false])
        await save(NEW_ACTION)
        expect(actions()).toEqual(['mail', 'reject', 'double'])
    })

    it('a double click on Save makes one action', async () => {
        await open()
        const release = hold(ACTIONS)
        await newAction('once')
        press(NEW_ACTION, 'Save')
        press(NEW_ACTION, 'Save')
        await settled()
        press(NEW_ACTION, 'Save')
        await release()
        expect(stored().globalOutputEvents.map((e: any) => e.name)).toEqual(['mail', 'reject', 'once'])
        expect(server.sent).toHaveLength(1)
    })

    it('a form that was opened in the meantime stays open', async () => {
        await open()
        const release = hold(ACTIONS)
        await newAction('first')
        press(NEW_ACTION, 'Save')
        await settled()
        await click('Add Policy-Wide Action')
        await fill(NEW_ACTION, 'Enter name', 'next')
        await release()
        expect(actions()).toEqual(['mail', 'reject', 'first'])
        expect(openForms()).toBe(1)
        expect(input(NEW_ACTION, 'Enter name').value).toBe('next')
    })

    it('a link to a policy shows its lists only when they are read', async () => {
        route.query = { tab: 'policies', policy: 'policy-A' }
        const release = hold('approvalPoliciesOfOrg')
        await open(null)
        expect(icon('Add Policy-Wide Action')).toBeUndefined()
        await release()
        expect(actions()).toEqual(['mail', 'reject'])
    })
})

describe('policy-wide rules: a new action made in the rule form', () => {
    const fromRule = async (nth: number, name: string) => {
        press(shown(NEW_RULE) ? NEW_RULE : OLD_RULE, '+ Create new action', nth)
        await settled()
        await fill(NEW_ACTION, 'Enter name', name)
        await type('RELEASE_LIFECYCLE_CHANGE')
    }

    it.each([[0, [['a-2', 'minted-1'], []]], [1, [['a-2'], ['minted-1']]]])('is attached once it is stored (branch %i)', async (nth, expected) => {
        await open()
        await newRule('with an action')
        await fromRule(nth, 'new')
        await save(NEW_ACTION)
        expect(attached()).toEqual(expected)
    })

    it('a second try after a refusal is attached, a refused one is not', async () => {
        await open()
        await newRule('with an action')
        refuse(ACTIONS, 1)
        await fromRule(1, 'new')
        await save(NEW_ACTION)
        expect(attached()).toEqual([['a-2'], []])
        await save(NEW_ACTION)
        expect(attached()).toEqual([['a-2'], ['minted-1']])
    })

    it('a cancelled form leaves nothing for the next action', async () => {
        await open()
        await click('Edit Rule', 1)
        await fromRule(0, 'given up')
        close()
        await settled()
        await newAction('on its own')
        await save(NEW_ACTION)
        expect(actions()).toEqual(['mail', 'reject', 'on its own'])
        expect(attached()).toEqual([[], []])
    })

    it('an action that only the else branch of a rule uses is not deleted', async () => {
        stored().globalInputEvents = [rule('ra-1', 'else', { outputEventsOnFalse: ['a-1'] })]
        await open()
        await remove('Delete Action', 0)
        expect(messages()).toEqual({ success: [], error: ['Cannot delete: this action is referenced by a policy-wide rule.'] })
        expect(server.sent).toEqual([])
    })
})

describe('default approval setup', () => {
    beforeEach(() => { server.policies = []; server.entries = []; server.roles = [] })
    const button = (label: string) => [...document.querySelectorAll('button')].find((b) => b.textContent?.trim() === label) as HTMLButtonElement | undefined
    const create = async () => { button('Create Defaults')!.click(); for (let i = 0; i < 12; i++) await settled() }
    const openWindow = async () => { await open(null); button('Populate Default Approval Setup')!.click(); await settled() }
    const start = async () => { await openWindow(); await create() }
    const lists = () => server.policies.map((p) => [p.globalOutputEvents.length, p.globalInputEvents.map((r: any) => r.outputEvents.length)])
    const DONE = { success: ['Default approval setup populated successfully.'], error: [] }
    const STOPPED = (why: string) => ({ success: [], error: ['The default approval setup did not finish. Keep this window open and press Create Defaults again to add what is missing. ' + why] })
    const ids = (roles: any[]) => roles.map((r) => r.id).sort()
    const ROLES = ['APPSEC', 'AUTO_QA', 'DEV', 'LEGAL', 'PRODSEC', 'QA', 'RLZ_MGR']
    /** Everything is there once, and the page lists what is stored. */
    const complete = (roles = ROLES) => {
        expect(ids(server.roles)).toEqual([...roles].sort())
        expect(ids(org.value.approvalRoles)).toEqual([...roles].sort())
        expect(new Set(server.entries.map((e) => e.approvalName)).size).toBe(server.entries.length)
        expect(server.entries.length).toBeGreaterThan(2)
        expect(server.policies.map((p) => p.policyName)).toHaveLength(2)
        expect(lists()).toEqual([[2, [1, 1]], [2, [1, 1]]])
    }

    it('fills both policies', async () => {
        await start()
        expect(messages()).toEqual(DONE)
        complete()
    })

    it.each([[ACTIONS, 1, [[0, []]]], [RULES, 1, [[2, []]]], [ACTIONS, 2, [[2, [1, 1]], [0, []]]]])('%s refused at save %i: it stops, says so, and a second press completes it', async (operation, nth, left) => {
        refuse(operation, nth)
        await start()
        expect(messages()).toEqual(STOPPED('refused by the server'))
        expect(lists()).toEqual(left)
        notification.error.mockClear()
        await create()
        expect(messages()).toEqual(DONE)
        complete()
    })

    it.each([['addApprovalRole', 1], ['addApprovalRole', 7], ['createApprovalEntry', 1], ['createApprovalPolicy', 1], [ACTIONS, 1], [RULES, 2]])('%s, answer %i lost: a second press completes it', async (operation, nth) => {
        lose([operation, nth])
        await start()
        expect(messages()).toEqual(STOPPED('connection lost'))
        notification.error.mockClear()
        await create()
        expect(messages()).toEqual(DONE)
        complete()
    })

    it('uses a role that somebody else added in the meantime, also in other letters', async () => {
        await openWindow()
        server.roles = [{ id: 'qa', displayView: 'Testers' }]
        await create()
        expect(messages()).toEqual(DONE)
        complete([...ROLES.filter((id) => id !== 'QA'), 'qa'])
        const named = server.entries.flatMap((e) => e.approvalRequirements.flatMap((r: any) => r.allowedApprovalRoleIds))
        expect([named.includes('qa'), named.includes('QA')]).toEqual([true, false])
    })

    it('stores nothing when the roles cannot be read', async () => {
        refuse('approvalRolesOfOrg', 1)
        await start()
        expect(messages()).toEqual(STOPPED('refused by the server'))
        expect([server.roles, server.entries, server.policies]).toEqual([[], [], []])
        notification.error.mockClear()
        await create()
        expect(messages()).toEqual(DONE)
    })

    it('opens its window again after a failure when it was closed in the meantime', async () => {
        await openWindow()
        const release = hold(RULES)
        server.lost = (name, nth) => name === RULES && nth === 1
        await create()
        close()
        await settled()
        expect(openForms()).toBe(0)
        await release()
        await settled()
        expect(messages()).toEqual(STOPPED('connection lost'))
        expect(openForms()).toBe(1)
        notification.error.mockClear()
        await create()
        expect(messages()).toEqual(DONE)
        complete()
    })
})

describe('recipients of a policy-wide email action', () => {
    const recipients = () => page.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === 'email-recipients')
    const labels = () => recipients().findAll('.n-tag').map((t: any) => t.text())
    const choose = async (value: string[]) => { recipients().vm.$emit('update:value', value); await settled() }

    it('are chosen among the active members, sent, and shown again', async () => {
        await open()
        await newAction('to people', 'EMAIL_NOTIFICATION')
        expect(recipients().props('options')).toEqual([{ label: 'One', value: 'user-1' }, { label: 'two@example.test', value: 'user-2' }])
        expect(shown(NEW_ACTION)!.textContent).toContain('Without recipients nobody gets this email.')
        await choose(['user-2'])
        expect(shown(NEW_ACTION)!.textContent).not.toContain('Without recipients')
        await save(NEW_ACTION)
        expect(server.sent[0].events[2]).toMatchObject({ name: 'to people', type: 'EMAIL_NOTIFICATION', users: ['user-2'] })
        await click('Edit Action', 2)
        expect(labels()).toEqual(['two@example.test'])
    })

    it('a stored recipient who gets no email is named, and stays until somebody takes them out', async () => {
        stored().globalOutputEvents = [email('a-1', 'mail', ['user-1', 'user-3', 'user-9'])]
        await open()
        await click('Edit Action', 0)
        expect(labels()).toEqual(['One', 'Three (inactive)', 'No longer a member'])
        await save(OLD_ACTION)
        expect(server.sent[0].events[0].users).toEqual(['user-1', 'user-3', 'user-9'])
    })

    it('a failed read of the members is said, and the stored recipients stay', async () => {
        server.usersFail = true
        await open()
        await click('Edit Action', 0)
        expect(messages().error).toEqual(['Could not read the members of this organization: no users today'])
        expect(labels()).toEqual(['Name not loaded'])
        await save(OLD_ACTION)
        expect(server.sent[0].events[0].users).toEqual(['user-1'])
    })

    it('the members are read only for an email action', async () => {
        await open()
        await newAction('no mail')
        expect(server.calls.users).toBeUndefined()
        expect(recipients()).toBeUndefined()
    })

    it('an email action without recipients can be told from the others', async () => {
        stored().globalOutputEvents = [email('a-1', 'to one'), email('a-2', 'to nobody', []), email('a-3', 'old', null), reject('a-4', 'no mail')]
        await open()
        const tags = tables()[1].findAll('tbody tr').map((row: any) => row.find('[data-testid="no-recipients-tag"]').exists())
        expect(tags).toEqual([false, true, true, false])
    })
})
