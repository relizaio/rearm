// @vitest-environment happy-dom
//
// The dialog of the connection to the enrichment service: the skip patterns are entered with the first connection and sent
// in the same request; afterwards the dialog neither shows nor sends them; and nothing is sent while it is not known which of
// the two it is, or when that has changed.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NDynamicInput, NInput } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const notify = { success: vi.fn(), error: vi.fn() }
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('naive-ui', async original => ({ ...await original<any>(), useNotification: () => notify }))
const { default: BearIntegrationDialog } = await import('./BearIntegrationDialog.vue')

/** What the server says of the connection; an Error is a refused query. */
let enrichment: string | Error
const OLDER = new Error('Validation error')
const CONNECTED = { uri: 'https://bear.example', configured: true, skipPatterns: ['@stored/'] }

const mounted: VueWrapper[] = []
async function open (connection: any = null) {
    const w = mount(BearIntegrationDialog, { props: { org: 'o', connection, show: true }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    return w
}
const has = (id: string) => !!document.body.querySelector(`[data-testid="${id}"]`)
const textOf = (id: string) => document.body.querySelector(`[data-testid="${id}"]`)?.textContent?.trim()
const isOff = (id: string) => document.body.querySelector(`[data-testid="${id}"]`)!.hasAttribute('disabled')
async function press (id: string) {
    document.body.querySelector<HTMLElement>(`[data-testid="${id}"]`)!.click()
    await flushPromises()
}
async function type (w: VueWrapper, n: number, value: string) {
    w.findAllComponents(NInput)[n].vm.$emit('update:value', value)
    await flushPromises()
}
async function typePatterns (w: VueWrapper, value: (string | null)[]) {
    w.findComponent(NDynamicInput).vm.$emit('update:value', value)
    await flushPromises()
}
async function fill (w: VueWrapper) {
    await type(w, 0, 'https://bear.example')
    await type(w, 1, 'key')
}
const sent = () => mutate.mock.calls.map(c => [c[0].mutation.definitions[0].name.value, c[0].variables])

beforeEach(() => {
    enrichment = 'NOT_SET_UP'
    query.mockImplementation(async () => {
        if (enrichment instanceof Error) throw enrichment
        return { data: { packagePatterns: { enrichment, patterns: [] } } }
    })
    mutate.mockResolvedValue({ data: { setBearIntegration: CONNECTED, updateBearSkipPatterns: CONNECTED } })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    document.body.innerHTML = ''
    vi.restoreAllMocks()
    for (const m of [query, mutate, notify.success, notify.error]) m.mockReset()
})

describe('the first connection', () => {
    it('sends the patterns in the same request, so that nothing is enriched before they hold', async () => {
        const w = await open()
        expect(textOf('bear-dialog')).toContain('Add BEAR Integration')
        expect(textOf('bear-patterns-hint')).toContain('enter both @acme/ and %40acme/. Enter your private packages now: enrichment begins with the connection')
        await fill(w)
        await typePatterns(w, ['@acme/', '', null, '%40acme/'])
        await press('bear-submit')
        expect(sent()).toEqual([['setBearIntegration', { org: 'o', uri: 'https://bear.example', apiKey: 'key', skipPatterns: ['@acme/', '%40acme/'] }]])
        expect(w.emitted('saved')).toEqual([[CONNECTED]])
        expect(w.emitted('update:show')).toEqual([[false]])
        expect(notify.success.mock.calls[0][0]).toMatchObject({ meta: 'Success', content: 'BEAR integration configured.' })
    })

    it('without patterns sends none, which is no empty list', async () => {
        const w = await open()
        await fill(w)
        await press('bear-submit')
        expect(sent()).toEqual([['setBearIntegration', { org: 'o', uri: 'https://bear.example', apiKey: 'key' }]])
    })

    it('needs an address and a key', async () => {
        const w = await open()
        expect(isOff('bear-submit')).toBe(true)
        await type(w, 0, 'https://bear.example')
        expect(isOff('bear-submit')).toBe(true)
        await type(w, 1, 'key')
        expect(isOff('bear-submit')).toBe(false)
    })
})

describe('a connection that is there', () => {
    beforeEach(() => { enrichment = 'READY' })

    it('shows no patterns, says where they are, and sends none', async () => {
        const w = await open(CONNECTED)
        expect(textOf('bear-dialog')).toContain('Edit BEAR Integration')
        expect(textOf('bear-patterns-moved')).toBe('Skip patterns are edited under Package exclusions. This list is on the Dependency-Track card of the organization\'s integrations.')
        expect(has('bear-patterns') || has('bear-patterns-only')).toBe(false)
        expect(document.body.textContent).not.toContain('@stored/')
        await type(w, 1, 'new key')
        await press('bear-submit')
        expect(sent()).toEqual([['setBearIntegration', { org: 'o', uri: 'https://bear.example', apiKey: 'new key' }]])
    })
})

describe('what the page has read can be wrong', () => {
    it.each([['the server does not know either', () => 'NOT_READ'], ['the question fails', () => new Error('down')]])('%s: nothing can be saved until it is known', async (_name, answer) => {
        enrichment = answer()
        await open()
        expect(textOf('bear-unread')).toContain('could not be read, so nothing can be saved here now.')
        expect(has('bear-submit') || has('bear-patterns')).toBe(false)
        enrichment = 'READY'
        await press('bear-retry')
        expect(has('bear-submit')).toBe(true)
    })

    it('a connection the page did not see is treated as there, and the page is asked to read again', async () => {
        enrichment = 'READY'
        const w = await open(null)
        expect(has('bear-patterns')).toBe(false)
        expect(w.emitted('outdated')).toHaveLength(1)
        await w.setProps({ connection: CONNECTED })
        expect(w.findAllComponents(NInput)[0].props('value')).toBe('https://bear.example')
    })

    it('made by somebody else meanwhile: nothing is sent, and the typed patterns do not replace the stored ones', async () => {
        const w = await open()
        await fill(w)
        await typePatterns(w, ['@mine/'])
        enrichment = 'READY'
        await press('bear-submit')
        expect(mutate).not.toHaveBeenCalled()
        expect(textOf('bear-changed')).toContain('was connected by somebody else since this dialog was opened. Nothing was saved.')
        await press('bear-submit')
        expect(sent()).toEqual([['setBearIntegration', { org: 'o', uri: 'https://bear.example', apiKey: 'key' }]])
    })

    it('deleted meanwhile: nothing is sent, and the patterns are asked for first', async () => {
        enrichment = 'READY'
        const w = await open(CONNECTED)
        await type(w, 1, 'key')
        enrichment = 'NOT_SET_UP'
        await press('bear-submit')
        expect(mutate).not.toHaveBeenCalled()
        expect(textOf('bear-changed')).toContain('Enter the skip patterns before you submit.')
        expect(has('bear-patterns')).toBe(true)
    })

    it('a refusal keeps the dialog and what is typed', async () => {
        mutate.mockRejectedValue(new Error('Not reachable'))
        const w = await open()
        await fill(w)
        await press('bear-submit')
        expect(notify.error.mock.calls[0][0]).toMatchObject({ meta: 'Error', content: 'Not reachable' })
        expect(w.emitted('update:show')).toBeUndefined()
        expect(isOff('bear-submit')).toBe(false)
    })
})

describe('a backend without entries by package URL', () => {
    beforeEach(() => { enrichment = OLDER })

    it('has the patterns here: alone by default, or with the connection', async () => {
        const w = await open(CONNECTED)
        expect(w.findComponent(NDynamicInput).props('value')).toEqual(['@stored/'])
        expect(has('bear-uri')).toBe(false)
        await typePatterns(w, ['@stored/', '@more/'])
        await press('bear-submit')
        expect(sent()).toEqual([['updateBearSkipPatterns', { org: 'o', skipPatterns: ['@stored/', '@more/'] }]])
    })

    it('a first connection sends its list', async () => {
        const w = await open(null)
        await fill(w)
        await typePatterns(w, ['@acme/'])
        await press('bear-submit')
        expect(sent()).toEqual([['setBearIntegration', { org: 'o', uri: 'https://bear.example', apiKey: 'key', skipPatterns: ['@acme/'] }]])
    })
})
