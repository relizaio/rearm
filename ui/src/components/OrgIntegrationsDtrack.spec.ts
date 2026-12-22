// @vitest-environment happy-dom
//
// The Dependency-Track card of the organization's integrations page: what each routing answer shows and offers, what
// the delete confirmation says about the internal instance, and the optional frontend URL of the form.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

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
    query.mockImplementation(async (o: any) => {
        switch (operation(o)) {
        case 'dependencyTrackStatus':
            if (status instanceof Error) throw status
            return { data: { dependencyTrackStatus: status } }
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

describe('the delete confirmation says what happens to scanning', () => {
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
