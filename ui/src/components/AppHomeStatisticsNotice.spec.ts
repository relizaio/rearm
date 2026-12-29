// @vitest-environment happy-dom
//
// The notice at the list of the most vulnerable components of the home page, with the status query answered by the test.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import {
    FIELD_UNKNOWN, HOME_TEXT, HOME_TEXT_NEXT_TRY, NEXT_TRY, NOT_COMPUTED, OTHER_ERROR, SINCE, UNCHECKED, answeringClient, status
} from './findingsStatisticsTestSupport'

const NOTHING = 'No vulnerable components found.'
const METRICS = { __typename: 'M', critical: 1, high: 0, medium: 0, low: 0, unassigned: 0, policyViolationsLicenseTotal: 0,
    policyViolationsSecurityTotal: 0, policyViolationsOperationalTotal: 0 }
const LIST = [{ __typename: 'C', componentuuid: 'c1', componentname: 'billing', metrics: METRICS }]

const answers = { status: null as any, list: [] as any[] }
const { client, requests, asked } = answeringClient(name => {
    if (name === 'findingsStatisticsStatus') return answers.status
    if (name === 'mostVulnerableComponentsPerOrg') return { data: { [name]: answers.list } }
    return { data: {} }
})
const notified = { success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }
vi.mock('@/utils/graphql', () => ({ default: client }))
vi.mock('@/utils/keycloak', () => ({ default: {} }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => notified }))
vi.mock('vue-router', () => ({
    useRouter: () => ({ push: vi.fn() }),
    useRoute: () => ({ params: {}, query: {} }),
    RouterLink: { name: 'RouterLink', render (this: any) { return this.$slots.default?.() } },
}))
const stub = (name: string) => ({ default: { name, render: () => null } })
vi.mock('./InstanceHistory.vue', () => stub('InstanceHistory'))
vi.mock('./FindingsOverTimeChart.vue', () => stub('FindingsOverTimeChart'))
vi.mock('./ReleasesPerDayChart.vue', () => stub('ReleasesPerDayChart'))
vi.mock('./MostActiveChart.vue', () => stub('MostActiveChart'))
vi.mock('./ReleasesByCve.vue', () => stub('ReleasesByCve'))
vi.mock('./VulnerabilityModal.vue', () => stub('VulnerabilityModal'))
vi.mock('./MostRecentReleasesWidget.vue', () => stub('MostRecentReleasesWidget'))
vi.mock('./InstanceStatusWidget.vue', () => stub('InstanceStatusWidget'))
vi.mock('./AiAgentBoardsPanel.vue', () => stub('AiAgentBoardsPanel'))
vi.mock('./VcsReposOfOrg.vue', () => stub('VcsReposOfOrg'))
vi.mock('./ComponentBranchesTable.vue', () => stub('ComponentBranchesTable'))

const { default: storeModule } = await import('@/store')
const { default: AppHome } = await import('./AppHome.vue')
const store = storeModule.store
store.commit('SET_MY_USER', { uuid: 'u1', name: 'User', email: 'u@x.io', installationType: 'SAAS',
    permissions: { permissions: [] }, organizations: ['o1'] })
store.commit('SET_ORGANIZATIONS', [{ uuid: 'o1', name: 'Org', terminology: {}, settings: {} }])
store.commit('UPDATE_MY_ORG', 'o1')

async function open () {
    const w: any = mount(AppHome, { global: { plugins: [store], stubs: { RouterLink: false } } })
    await flushPromises()
    return w
}
const notice = (w: any) => w.find('[data-testid="vulnerable-statistics-notice"]')

enableAutoUnmount(afterEach)
beforeEach(() => {
    requests.length = 0
    Object.values(notified).forEach(f => f.mockReset())
    Object.assign(answers, { status: status('CURRENT'), list: [] })
    vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe.each([
    ['the organization', 'default', { orgUuid: 'o1' }],
    ['a perspective', 'p1', { orgUuid: 'o1', perspectiveUuid: 'p1' }]
])('the list of the most vulnerable components of %s', (_name, perspective, variables) => {
    beforeEach(() => store.commit('UPDATE_MY_PERSPECTIVE', perspective))

    it('asks for its status, with the three fields', async () => {
        const w = await open()
        expect(asked('findingsStatisticsStatus')).toEqual([{ name: 'findingsStatisticsStatus', variables,
            fields: ['freshness', 'notCurrentSince', 'nextTry'] }])
    })

    it.each([
        ['CURRENT', status('CURRENT'), '', ''],
        ['NOT_CURRENT', status('NOT_CURRENT', { notCurrentSince: SINCE }), HOME_TEXT, HOME_TEXT],
        ['NOT_CURRENT with a next attempt', status('NOT_CURRENT', { notCurrentSince: SINCE, nextTry: NEXT_TRY }), HOME_TEXT_NEXT_TRY, HOME_TEXT_NEXT_TRY],
        ['NOT_COMPUTED', status('NOT_COMPUTED'), NOT_COMPUTED, ''],
        ['a backend without the query', FIELD_UNKNOWN, '', ''],
        ['another error', OTHER_ERROR, UNCHECKED, '']
    ])('%s', async (_state, answer, whenEmpty, withList) => {
        answers.status = answer
        const empty = await open()
        expect(notice(empty).exists() ? notice(empty).text() : '').toBe(whenEmpty)
        expect(empty.text().includes(NOTHING)).toBe(whenEmpty === '')

        answers.list = LIST
        const filled = await open()
        expect(notice(filled).exists() ? notice(filled).text() : '').toBe(withList)
        expect(filled.text()).toContain('billing')
        expect(filled.text()).not.toContain(NOTHING)
        expect(notified.error).not.toHaveBeenCalled()
    })
})

describe('the list of the most vulnerable components', () => {
    it('does not say that nothing was found before the status is known', async () => {
        let resolve: (v: any) => void = () => {}
        answers.status = new Promise(r => { resolve = r })
        const w = await open()
        expect(w.text()).not.toContain(NOTHING)
        const spinners = w.findAll('.n-spin').length
        expect(spinners).toBeGreaterThan(0)
        resolve(status('CURRENT'))
        await flushPromises()
        expect(w.text()).toContain(NOTHING)
        expect(w.findAll('.n-spin').length).toBeLessThan(spinners)
    })
})
