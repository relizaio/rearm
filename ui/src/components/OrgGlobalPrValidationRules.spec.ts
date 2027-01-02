// @vitest-environment happy-dom
//
// The PR validation rules of an organization are saved as one list: every save sends the stored rules
// again. The real page, store and client run here over a server that keeps the list it is sent and
// checks each document against the schema.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ApolloClient, ApolloLink, InMemoryCache, Observable } from '@apollo/client/core'
import { buildSchema, graphql, print } from 'graphql'
import { readdirSync, readFileSync } from 'fs'
import { join } from 'path'
import { NInput, NModal } from 'naive-ui'
import { OUTPUT_EVENT_FIELDS } from '../utils/outputEventFields'

// Read from the package root: schemaDriftSupport resolves import.meta.url, which is no file URL in a DOM spec.
const schemaDir = join(process.cwd(), '../backend/src/main/resources/schema')
const schema = buildSchema(readdirSync(schemaDir).filter((f) => f.endsWith('.graphqls')).sort()
    .map((f) => readFileSync(join(schemaDir, f), 'utf8')).join('\n'))

const server = vi.hoisted(() => ({ integrations: [] as any[], rules: [] as any[], sent: [] as any[], fail: null as string | null, wait: null as Promise<void> | null }))
const notification = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))

const rootValue = {
    ciIntegrations: () => server.integrations,
    organizations: () => [
        { uuid: 'org-0', globalPrValidationTriggerRules: [] },
        { uuid: 'org-1', globalPrValidationTriggerRules: server.rules }
    ],
    setGlobalPrValidationTriggerRules: ({ orgUuid, rules }: any) => {
        server.rules = rules.map((r: any, i: number) => ({ ...r, trigger: { ...r.trigger, uuid: r.trigger.uuid || `new-${i}` } }))
        return { uuid: orgUuid, globalPrValidationTriggerRules: server.rules }
    }
}

vi.mock('@/utils/graphql', () => ({
    default: new ApolloClient({
        cache: new InMemoryCache({}),
        link: new ApolloLink((operation) => new Observable((observer) => {
            (async () => {
                if (operation.variables.rules) server.sent.push(JSON.parse(JSON.stringify(operation.variables.rules)))
                if (server.wait) await server.wait
                if (server.fail === 'all' || server.fail === operation.operationName) throw new Error('refused by the server')
                observer.next(await graphql({
                    schema, source: print(operation.query), rootValue, variableValues: operation.variables
                }) as any)
                observer.complete()
            })().catch((e) => observer.error(e))
        }))
    })
}))
vi.mock('naive-ui', async (original) => ({ ...await original<any>(), useNotification: () => notification }))

const { default: Store } = await import('../store')
const { default: OrgGlobalPrValidationRules } = await import('./OrgGlobalPrValidationRules.vue')

/** An integration that can validate pull requests, unless told otherwise. */
const integration = (uuid: string, note: string, other = {}) =>
    ({ uuid, identifier: `TRIGGER_${uuid}`, org: 'org-1', isEnabled: true, type: 'GITHUB', note, capabilities: ['PR_VALIDATE'], ...other })

/** A rule with every field of its trigger set. */
const rule = (name: string) => ({
    name, uriPattern: `github.com/${name}/.*`,
    trigger: {
        uuid: `trigger-${name}`, name, type: 'EXTERNAL_VALIDATION', toReleaseLifecycle: 'DRAFT', integration: 'integration-1',
        users: ['user-1'], notificationMessage: 'message', vcs: 'vcs-1', eventType: 'success', clientPayload: '{"a":1}',
        celClientPayload: 'release.version', schedule: '42', includeSuppressed: false, snapshotApprovalEntry: 'entry-1',
        snapshotLifecycle: 'ASSEMBLED', approvedEnvironment: 'PRODUCTION', checkName: 'check', lockScope: 'COMPONENT',
        lockUnlockLevel: 'ADMIN', lockAttestationRequirement: 'ANY', lockReason: 'reason'
    }
})

let page: any
async function open () {
    page = mount(OrgGlobalPrValidationRules, {
        props: { orgUuid: 'org-1', isWritable: true }, global: { plugins: [(Store as any).store] }, attachTo: document.body
    })
    await flushPromises()
    await settled()
}
const settled = async () => { for (let i = 0; i < 5; i++) { await new Promise((done) => setTimeout(done)); await flushPromises() } }
const names = () => page.findAll('tbody tr').map((row: any) => row.findAll('td')[1]?.text()).filter(Boolean)
const icon = async (row: number, title: string) => { await page.findAll(`[title="${title}"]`)[row].trigger('click'); await settled() }
const button = (label: string) => [...document.querySelectorAll('button')].find((b) => b.textContent?.trim() === label) as HTMLButtonElement
const press = async (label: string) => { button(label).click(); await settled() }
const editorShown = () => page.findComponent(NModal).props('show')
const type = async (field: number, text: string) => { page.findAllComponents(NInput)[field].vm.$emit('update:value', text); await settled() }
const [NAME, URI, INSTALLATION, CHECK_NAME] = [0, 1, 2, 3]

beforeEach(() => {
    Object.assign(server, { integrations: [integration('integration-1', 'GitHub')], rules: [rule('first'), rule('second'), rule('third')], sent: [], fail: null, wait: null })
    notification.success.mockClear()
    notification.error.mockClear()
})
afterEach(() => { page?.unmount(); document.body.innerHTML = '' })

describe('PR validation rules: a save sends the stored rules as they are', () => {
    it('the fixture sets every field of a trigger', () => {
        expect(Object.keys(rule('first').trigger).sort()).toEqual([...OUTPUT_EVENT_FIELDS].sort())
    })

    it('move', async () => {
        await open()
        expect(names()).toEqual(['first', 'second', 'third'])
        await icon(1, 'Move up')
        expect(notification.error.mock.calls).toEqual([])
        expect(server.sent).toEqual([[rule('second'), rule('first'), rule('third')]])
        expect(names()).toEqual(['second', 'first', 'third'])
        await icon(0, 'Move down')
        expect(server.sent[1]).toEqual([rule('first'), rule('second'), rule('third')])
    })

    it('delete', async () => {
        await open()
        await icon(1, 'Delete')
        expect(notification.error.mock.calls).toEqual([])
        expect(server.sent).toEqual([[rule('first'), rule('third')]])
        expect(names()).toEqual(['first', 'third'])
    })

    it('edit changes the fields of the form and keeps the others', async () => {
        await open()
        await icon(1, 'Edit')
        await type(NAME, 'renamed')
        await type(INSTALLATION, '43')
        await type(CHECK_NAME, '')
        await press('Save')
        expect(notification.error.mock.calls).toEqual([])
        const { checkName, ...kept } = rule('second').trigger
        const edited = { ...rule('second'), name: 'renamed', trigger: { ...kept, name: 'renamed', schedule: '43' } }
        expect(server.sent).toEqual([[rule('first'), edited, rule('third')]])
        expect(names()).toEqual(['first', 'renamed', 'third'])
        expect(editorShown()).toBe(false)
    })

    it('add', async () => {
        await open()
        await press('Add rule')
        await type(NAME, 'fourth')
        await type(URI, 'github.com/fourth/.*')
        page.findComponent({ name: 'Select' }).vm.$emit('update:value', 'integration-1')
        await type(INSTALLATION, '44')
        await press('Save')
        expect(notification.error.mock.calls).toEqual([])
        expect(server.sent).toEqual([[rule('first'), rule('second'), rule('third'), {
            name: 'fourth', uriPattern: 'github.com/fourth/.*',
            trigger: { users: [], type: 'EXTERNAL_VALIDATION', name: 'fourth', integration: 'integration-1', schedule: '44' }
        }]])
        expect(names()).toEqual(['first', 'second', 'third', 'fourth'])
    })
})

describe('PR validation rules: no save without the stored rules, no change without an answer', () => {
    it('rules that were not loaded cannot be overwritten', async () => {
        server.fail = 'orgValidationTriggerRules'
        await open()
        expect(notification.error).toHaveBeenCalledTimes(1)
        expect(button('Add rule').disabled).toBe(true)
    })

    it('nothing can be added while the rules are loading', async () => {
        let go = () => {}
        server.wait = new Promise((done) => { go = done })
        await open()
        expect(button('Add rule').disabled).toBe(true)
        go()
        await settled()
        expect(button('Add rule').disabled).toBe(false)
    })

    it('a failed save keeps the table, the editor and the typed text; the next try sends it again', async () => {
        await open()
        await icon(0, 'Edit')
        await type(NAME, 'renamed')
        server.fail = 'setGlobalPrValidationTriggerRules'
        await press('Save')
        expect(notification.error).toHaveBeenCalledTimes(1)
        expect(notification.success).not.toHaveBeenCalled()
        expect(names()).toEqual(['first', 'second', 'third'])
        expect(editorShown()).toBe(true)
        expect(page.findAllComponents(NInput)[NAME].props('value')).toBe('renamed')
        server.fail = null
        await press('Save')
        expect(editorShown()).toBe(false)
        expect(names()).toEqual(['renamed', 'second', 'third'])
    })

    it.each([['Delete', 2], ['Move up', 2]])('a failed save without an editor shows the rules of the server: %s', async (title, row) => {
        await open()
        server.rules = [rule('first'), rule('third'), rule('fourth')]
        server.fail = 'setGlobalPrValidationTriggerRules'
        await icon(row, title)
        expect(notification.error).toHaveBeenCalledTimes(1)
        expect(names()).toEqual(['first', 'third', 'fourth'])
        server.fail = null
        await icon(0, 'Delete')
        expect(server.sent[1]).toEqual([rule('third'), rule('fourth')])
    })

    it('when that read fails too, a message asks to reload and nothing more is sent', async () => {
        await open()
        server.fail = 'all'
        await icon(0, 'Delete')
        expect(notification.error.mock.calls.map((c: any[]) => c[0].title)).toEqual(['Save failed', 'Rules not loaded'])
        expect(button('Add rule').disabled).toBe(true)
        await icon(0, 'Delete')
        expect(server.sent).toHaveLength(1)
    })

    it('a second click while a save is running sends nothing and the first change stays', async () => {
        await open()
        let go = () => {}
        server.wait = new Promise((done) => { go = done })
        await icon(0, 'Delete')
        await icon(1, 'Delete')
        go()
        await settled()
        expect(server.sent).toHaveLength(1)
        expect(names()).toEqual(['second', 'third'])
    })
})

describe('PR validation rules: a rule that is skipped says so', () => {
    const on = (name: string, uuid: string) => ({ ...rule(name), trigger: { ...rule(name).trigger, integration: uuid } })
    const MARK = ' (no PR Validate, rule is skipped)'
    const labels = () => page.findAll('tbody tr').map((row: any) => row.findAll('td')[3].text())

    it('the integration without PR Validate is marked, a good one is not, an unknown one is missing', async () => {
        server.integrations = [
            integration('no-validate', 'Webhook only', { capabilities: ['WEBHOOK'] }),
            integration('good', 'Good', { capabilities: ['WEBHOOK', 'PR_VALIDATE'] }),
            integration('none', '', { capabilities: null }),
            integration('other-type', 'Jenkins', { type: 'JENKINS' })
        ]
        server.rules = [on('a', 'no-validate'), on('b', 'good'), on('c', 'unknown'), on('d', 'none'), on('e', 'other-type')]
        await open()
        expect(labels()).toEqual(['Webhook only' + MARK, 'Good', 'unknown (missing)', 'TRIGGER_none' + MARK, 'Jenkins' + MARK])
    })

    it('the editor offers exactly the integrations that are not marked', async () => {
        server.integrations = [integration('no-validate', 'Webhook only', { capabilities: [] }), integration('good', 'Good')]
        await open()
        await press('Add rule')
        expect(page.findComponent({ name: 'Select' }).props('options')).toEqual([{ label: 'Good', value: 'good' }])
    })
})
