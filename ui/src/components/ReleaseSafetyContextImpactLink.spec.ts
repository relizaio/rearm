// @vitest-environment happy-dom
//
// SAFE-77 u4 (SAFE-73 architecture 3.6; REQ-7316): the Safety tab links the Safety impact report, carrying ?org=
// with the tab's org, only on an edition that has it (installationType known and Pro) and when the tab may read.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a) } }))
const getters: any = { myuser: null }
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))
vi.mock('vue-router', () => ({
    useRoute: () => ({ params: {} }),
    RouterLink: { name: 'RouterLink', props: ['to'], template: '<a :data-to="JSON.stringify(to)"><slot/></a>' }
}))

enableAutoUnmount(afterEach)

const { default: ReleaseSafetyContext } = await import('./ReleaseSafetyContext.vue')

const ORG = '11111111-2222-4333-8444-555555555555'
const REL = 'aaaaaaaa-0000-4000-8000-000000000001'

function docName (doc: any): string {
    return doc?.definitions?.[0]?.name?.value ?? ''
}

async function tab (canRead: boolean) {
    query.mockImplementation(({ query: doc }: any) => Promise.resolve(docName(doc) === 'GetSafetyContextReleaseSummary'
        ? { data: { getSafetyContextReleaseSummary: { canRead, pending: 0 } } }
        : { data: { getSafetyContextReleaseView: {
            release: REL, productView: false, rows: [], totalRows: 0, summary: [], constituentReleaseCount: 1,
            evaluatedReleaseCount: 1, hiddenReleaseCount: 0, hiddenLevelCount: 0, pendingInventoryReleaseCount: 0,
            complete: true, incompleteReasons: []
        } } }))
    const w = mount(ReleaseSafetyContext, {
        props: { orgUuid: ORG, releaseUuid: REL },
        global: { stubs: { SafetyContextProposals: true, SafetyContextSourceModal: true, SafetyClassComparison: true } }
    })
    await flushPromises()
    return w
}

const link = (w: any) => w.find('[data-testid="safety-impact-report-link"]')

describe('SAFE-77 u4 Safety impact report link on the Safety tab', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = null })

    it('present for SAAS with canRead, right after the heading, carrying ?org= with the tab org', async () => {
        getters.myuser = { installationType: 'SAAS' }
        const w = await tab(true)
        expect(link(w).exists()).toBe(true)
        expect(link(w).text()).toBe('Safety impact report')
        expect(JSON.parse(link(w).attributes('data-to') as string)).toEqual({
            name: 'SafetyImpactReport', params: { releaseUuid: REL }, query: { org: ORG }
        })
        const h3 = w.find('h3')
        expect(h3.text()).toBe('Safety integrity levels')
        // n-space wraps each child in an item: the link's item is the one right after the heading's.
        const item = h3.element.parentElement as Element
        expect(item.nextElementSibling?.contains(link(w).element)).toBe(true)
    })

    it('absent for OSS', async () => {
        getters.myuser = { installationType: 'OSS' }
        expect(link(await tab(true)).exists()).toBe(false)
    })

    it('absent for an unset installationType', async () => {
        getters.myuser = { installationType: undefined }
        expect(link(await tab(true)).exists()).toBe(false)
        getters.myuser = null
        expect(link(await tab(true)).exists()).toBe(false)
    })

    it('absent when canRead is false', async () => {
        getters.myuser = { installationType: 'SAAS' }
        const w = await tab(false)
        expect(w.find('[data-testid="safety-tab-no-read"]').exists()).toBe(true)
        expect(link(w).exists()).toBe(false)
    })
})
