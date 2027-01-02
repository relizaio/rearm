// @vitest-environment happy-dom
//
// A failed save of the CI integration edit dialog stays readable in the dialog. The real page and client
// run here over a server that checks each document against the schema and can refuse a save, or not answer.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ApolloClient, ApolloLink, InMemoryCache, Observable } from '@apollo/client/core'
import { buildSchema, graphql, print } from 'graphql'
import { readdirSync, readFileSync } from 'fs'
import { join } from 'path'
import { NCheckbox, NCheckboxGroup, NRadioGroup } from 'naive-ui'

// Read from the package root: schemaDriftSupport resolves import.meta.url, which is no file URL in a DOM spec.
const schemaDir = join(process.cwd(), '../backend/src/main/resources/schema')
const schema = buildSchema(readdirSync(schemaDir).filter((f) => f.endsWith('.graphqls')).sort()
    .map((f) => readFileSync(join(schemaDir, f), 'utf8')).join('\n'))

const server = vi.hoisted(() => ({
    integrations: [] as any[], saves: [] as any[], refuse: {} as Record<string, string>,
    silent: null as string | null, wait: null as Promise<void> | null
}))
const notification = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))

const save = (name: string, apply: (row: any, args: any) => void) => (args: any) => {
    server.saves.push(name)
    if (server.refuse[name]) throw new Error(server.refuse[name])
    const row = server.integrations.find((i) => i.uuid === args.uuid)
    apply(row, args)
    return row
}
const rootValue = {
    notificationChannels: () => [],
    ciIntegrations: () => server.integrations.map((i) => ({ ...i })),
    updateIntegrationCapabilities: save('updateIntegrationCapabilities', (row, args) => { row.capabilities = args.capabilities }),
    updateGithubAppCredentials: save('updateGithubAppCredentials', () => {})
}

vi.mock('../utils/graphql', () => ({
    default: new ApolloClient({
        cache: new InMemoryCache({}),
        link: new ApolloLink((operation) => new Observable((observer) => {
            (async () => {
                const isSave = !!operation.operationName?.startsWith('update')
                if (isSave && server.wait) await server.wait
                if (server.silent === operation.operationName) throw new TypeError('Failed to fetch')
                observer.next(await graphql({
                    schema, source: print(operation.query), rootValue, variableValues: operation.variables
                }) as any)
                observer.complete()
            })().catch((e) => observer.error(e))
        }))
    })
}))
vi.mock('naive-ui', async (original) => ({ ...await original<any>(), useNotification: () => notification }))
vi.mock('vue-router', async (original) => ({
    ...await original<any>(), useRoute: () => ({ query: {}, params: {} }), useRouter: () => ({ push: vi.fn(), replace: vi.fn() })
}))

const { default: OrgIntegrations } = await import('./OrgIntegrations.vue')

const REFUSAL = 'PR Validate cannot be removed: this integration is used by 2 PR validation rules (<b>first</b>, second). Change them first.'
const CAPABILITIES = 'updateIntegrationCapabilities'
const CREDENTIALS = 'updateGithubAppCredentials'

let page: any
const settled = async () => { for (let i = 0; i < 5; i++) { await new Promise((done) => setTimeout(done)); await flushPromises() } }
const alert = () => document.querySelector('[data-testid="ci-edit-save-error"]')
const title = () => alert()?.querySelector('.n-alert-body__title')?.textContent?.trim()
const text = () => alert()?.querySelector('.n-alert-body__content')?.textContent?.trim()
const button = (label: string) => [...document.querySelectorAll('button')].find((b) => b.textContent?.trim() === label) as HTMLButtonElement
const press = async (label: string) => { button(label).click(); await settled() }
const dialogFor = () => [...document.querySelectorAll('.n-card-header__main')].map((h) => h.textContent?.trim())
    .find((t) => t?.startsWith('Edit CI Integration'))
const edit = async (row: number) => { await page.findAll('[title="Edit integration"]')[row].trigger('click'); await settled() }
const choose = async (capabilities: string[]) => { page.findComponent(NCheckboxGroup).vm.$emit('update:value', capabilities); await settled() }
const newCredentials = async () => {
    page.findAllComponents(NCheckbox).find((c: any) => c.text().startsWith('Update capabilities only')).vm.$emit('update:checked', false)
    await settled()
    page.findComponent(NRadioGroup).vm.$emit('update:value', 'paste')
    await settled()
    const key = document.querySelector('textarea') as HTMLTextAreaElement
    key.value = 'a key'
    key.dispatchEvent(new Event('input'))
    await settled()
}

beforeEach(async () => {
    const row = (uuid: string, note: string) =>
        ({ uuid, identifier: uuid, org: 'org-1', isEnabled: true, type: 'GITHUB', note, capabilities: ['PR_VALIDATE', 'WEBHOOK'] })
    Object.assign(server, { integrations: [row('one', 'First'), row('two', 'Second')], saves: [], refuse: {}, silent: null, wait: null })
    notification.success.mockClear()
    notification.error.mockClear()
    vi.spyOn(console, 'error').mockImplementation(() => {})
    page = mount(OrgIntegrations, {
        props: { orguuid: 'org-1', isWritable: true, isOrgAdmin: true, isGlobalAdmin: false, installationType: 'SAAS' },
        attachTo: document.body
    })
    await settled()
})
afterEach(() => { page.unmount(); document.body.innerHTML = ''; vi.restoreAllMocks() })

describe('CI integration edit dialog: a failed save stays readable', () => {
    it('the whole refusal stands in the open dialog as plain text, and is gone at the next save', async () => {
        server.refuse[CAPABILITIES] = REFUSAL
        await edit(0)
        expect(alert()).toBeNull()
        await choose(['WEBHOOK'])
        await press('Save')
        expect(title()).toBe('Failed to save integration')
        expect(text()).toBe(REFUSAL)
        expect(dialogFor()).toBe('Edit CI Integration - First')
        expect(notification.error).not.toHaveBeenCalled()

        let go = () => {}
        server.refuse = {}
        server.wait = new Promise((done) => { go = done })
        await press('Save')
        expect(alert()).toBeNull()
        expect(dialogFor()).toBe('Edit CI Integration - First')
        go()
        await settled()
        expect(page.vm.$.setupState.showCiEditModal).toBe(false)
        expect(server.integrations[0].capabilities).toEqual(['WEBHOOK'])
        expect(notification.success).toHaveBeenCalledTimes(1)
    })

    it('it can be closed, and the dialog opens without the text of the last time', async () => {
        server.refuse[CAPABILITIES] = REFUSAL
        await edit(0)
        await press('Save')
        ;(alert()!.querySelector('.n-base-close') as HTMLElement).click()
        await settled()
        expect(alert()).toBeNull()
        await press('Save')
        expect(text()).toBe(REFUSAL)
        await press('Cancel')
        await edit(1)
        expect(dialogFor()).toBe('Edit CI Integration - Second')
        expect(alert()).toBeNull()
    })

    it.each([
        ['the capabilities are refused', { refuse: { [CAPABILITIES]: REFUSAL } }, 'Credentials saved, capabilities not changed', REFUSAL, 2],
        ['the capabilities get no answer', { silent: CAPABILITIES }, 'Credentials saved, capabilities not confirmed', 'Failed to fetch', 1],
        ['the credentials are refused', { refuse: { [CREDENTIALS]: 'Not a key' } }, 'Failed to save integration', 'Not a key', 1],
        ['the credentials get no answer', { silent: CREDENTIALS }, 'Failed to save integration', 'Failed to fetch', 0]
    ])('new credentials in the same save: %s', async (_, state, expectedTitle, expectedText, saves) => {
        Object.assign(server, state)
        await edit(0)
        await newCredentials()
        await press('Save')
        expect(title()).toBe(expectedTitle)
        expect(text()).toBe(expectedText)
        expect(server.saves).toEqual([CREDENTIALS, CAPABILITIES].slice(0, saves))
        expect(notification.error).not.toHaveBeenCalled()
    })

    it.each([['refused', true], ['stored', false]])('a save that is %s after another integration was opened leaves that dialog alone', async (_, refused) => {
        let go = () => {}
        server.wait = new Promise((done) => { go = done })
        if (refused) server.refuse[CAPABILITIES] = REFUSAL
        await edit(0)
        await choose(['WEBHOOK'])
        await press('Save')
        await press('Cancel')
        await edit(1)
        go()
        await settled()
        expect(dialogFor()).toBe('Edit CI Integration - Second')
        expect(page.vm.$.setupState.showCiEditModal).toBe(true)
        expect(alert()).toBeNull()
        expect(notification.error.mock.calls.map((c: any[]) => c[0].content)).toEqual(refused ? [REFUSAL] : [])
        expect(server.integrations.map((i) => i.capabilities.length)).toEqual([refused ? 2 : 1, 2])
    })
})
