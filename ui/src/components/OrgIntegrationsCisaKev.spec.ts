// @vitest-environment happy-dom
//
// The CISA KEV card of the organization's integrations page: the card and the question before it is turned off say that
// findings Dependency-Track 5 reports as known exploited are marked either way.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('../utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('naive-ui', async (original) => ({
    ...await original<typeof import('naive-ui')>(),
    useNotification: () => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() })
}))

const { default: OrgIntegrations } = await import('./OrgIntegrations.vue')

async function mountCard(enabled: boolean) {
    query.mockImplementation(async (o: any) => {
        const name = o.query.definitions[0].name?.value
        return { data: name === 'configuredBaseIntegrations' ? { configuredBaseIntegrations: enabled ? ['CISA_KEV'] : [] } : {} }
    })
    fire.mockResolvedValue({ isConfirmed: false })
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
    const page = mount(OrgIntegrations, {
        props: { orguuid: 'o1', isWritable: true, isOrgAdmin: true, isGlobalAdmin: false, installationType: 'OSS' },
        attachTo: document.body
    })
    await flushPromises()
    return { page, card: page.findAll('.card').find(c => c.find('.card-name').text() === 'CISA KEV')! }
}

afterEach(() => {
    vi.restoreAllMocks()
    for (const m of [query, mutate, fire]) m.mockReset()
})

describe('the CISA KEV card', () => {
    it('says that Dependency-Track 5 marks findings whether it is on or off', async () => {
        const { page, card } = await mountCard(false)
        expect(card.text()).toContain('Dependency-Track 5 marks known exploited CVEs on its own, whether this is on or off.')
        page.unmount()
    })

    it('the question before it is turned off says that those findings are still marked, and Cancel changes nothing', async () => {
        const { page, card } = await mountCard(true)
        for (const b of card.findAll('button, .n-switch, [title]')) {
            await b.trigger('click')
            await flushPromises()
            if (fire.mock.calls.length) break
        }
        expect(fire).toHaveBeenCalledTimes(1)
        expect(fire.mock.calls[0][0].titleText).toBe('Disable CISA KEV for this organization?')
        expect(fire.mock.calls[0][0].text).toContain('Findings that Dependency-Track 5 reports as known exploited are still marked.')
        expect(mutate).not.toHaveBeenCalled()
        page.unmount()
    })
})
