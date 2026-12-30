// @vitest-environment happy-dom
//
// The banner of an organization that no Dependency-Track scans: when it is shown, who asks, and when it asks again.
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { reactive } from 'vue'

const query = vi.fn()
const route = reactive({ fullPath: '/' })
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))
vi.mock('vue-router', () => ({ useRoute: () => route }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const { createStore } = await import('vuex')
const { scanningChanges } = await import('@/utils/internalDtrackApi')
const { default: DtrackUnassignedBanner } = await import('./DtrackUnassignedBanner.vue')

const ORG = 'org-1'
const OTHER = 'org-2'
const TEXT = 'This organization is not scanned for vulnerabilities and license violations. This ReARM installation runs its own '
    + 'Dependency-Track, and none is assigned to this organization. A global administrator can assign one in System Settings; an '
    + 'organization administrator can connect an external Dependency-Track on the Integrations page.'
const grant = (more = {}) => ({ isGlobalAdmin: false, permissions: { permissions: [{ org: ORG, object: ORG, scope: 'ORGANIZATION', type: 'ADMIN', ...more }] } })
const GLOBAL_ADMIN = { isGlobalAdmin: true, permissions: { permissions: [] } }
const NOT_SCANNED = { assignment: 'UNASSIGNED', mode: 'NONE' }

let state: any
let answers: Record<string, any>
const mounted: VueWrapper[] = []
async function mountAs (user: any, org: string | null = ORG) {
    state = reactive({ user, org })
    const store = createStore({ getters: { myuser: () => state.user, myorg: () => state.org && { uuid: state.org } } })
    const w = mount(DtrackUnassignedBanner, { global: { plugins: [store] } })
    mounted.push(w)
    await flushPromises()
    return w
}
const banner = (w: VueWrapper) => w.find('[data-testid="dtrack-unassigned-banner"]')
const asked = () => query.mock.calls.map(c => c[0].variables.org)

let consoleError: any
beforeEach(() => {
    route.fullPath = '/'
    answers = { [ORG]: NOT_SCANNED }
    query.mockReset().mockImplementation(async (o: any) => {
        const a = answers[o.variables.org]
        if (a instanceof Error) throw a
        return { data: { dependencyTrackInstance: a } }
    })
    consoleError = vi.spyOn(console, 'error')
})
afterEach(() => {
    mounted.splice(0).forEach(w => w.unmount())
    expect(consoleError).not.toHaveBeenCalled()
    consoleError.mockRestore()
})

describe('the banner', () => {
    it.each([['a global administrator', GLOBAL_ADMIN], ['an administrator of the organization', grant()]])('is shown to %s', async (_n, user) => {
        const w = await mountAs(user)
        expect(banner(w).text()).toBe(TEXT)
        expect(asked()).toEqual([ORG])
    })

    it.each([
        ['ASSIGNED', 'INTERNAL'], ['AUTOMATIC_PENDING', 'NONE'], ['NO_INTERNAL_INSTANCE', 'NONE'], ['UNASSIGNED', 'EXTERNAL']
    ])('is not shown for %s with %s', async (assignment, mode) => {
        answers[ORG] = { assignment, mode, internalNotUsedSince: null }
        expect(banner(await mountAs(GLOBAL_ADMIN)).exists()).toBe(false)
        expect(asked()).toEqual([ORG])
    })

    it.each([['the query fails', new Error('Validation error')], ['nothing is answered', undefined]])('is not shown, and nothing is logged, when %s', async (_n, answer) => {
        answers[ORG] = answer
        expect(banner(await mountAs(GLOBAL_ADMIN)).exists()).toBe(false)
    })

    it.each([
        ['a reader', grant({ type: 'READ_WRITE' }), ORG], ['an administrator of a component', grant({ scope: 'COMPONENT', object: 'c' }), ORG],
        ['an administrator of another organization', grant({ org: OTHER, object: OTHER }), ORG], ['a user without grants', {}, ORG],
        ['nobody', null, ORG], ['an administrator without a current organization', GLOBAL_ADMIN, null]
    ])('%s: no query is sent', async (_n, user, org) => {
        expect(banner(await mountAs(user, org)).exists()).toBe(false)
        expect(query).not.toHaveBeenCalled()
    })

    it('is shown for an instance that is assigned and not used, to administrators only', async () => {
        answers[ORG] = { assignment: 'ASSIGNED', mode: 'NONE', internalNotUsedSince: '2026-12-01T10:00:00Z' }
        expect(banner(await mountAs(grant())).text()).toContain('An internal Dependency-Track is assigned to it and it does not use it.')
        expect(banner(await mountAs(grant({ type: 'READ_WRITE' }))).exists()).toBe(false)
    })

    it('asks a backend that does not know who has chosen without that, and says what it said before', async () => {
        const served = query.getMockImplementation()!
        query.mockImplementation((o: any) => o.query.loc.source.body.includes('internalNotUsedSince')
            ? Promise.reject(new Error('Validation error: Field \'internalNotUsedSince\' is undefined')) : served(o))
        expect(banner(await mountAs(grant())).text()).toBe(TEXT)
        expect(asked()).toEqual([ORG, ORG])
        answers[ORG] = { assignment: 'ASSIGNED', mode: 'NONE' }
        expect(banner(await mountAs(grant())).exists()).toBe(false)
    })

    it('does not ask twice after a failure of another kind', async () => {
        answers[ORG] = new Error('Failed to fetch')
        await mountAs(GLOBAL_ADMIN)
        expect(asked()).toEqual([ORG])
    })

    it('asks again when a page changed how the organization is scanned', async () => {
        const w = await mountAs(GLOBAL_ADMIN)
        answers[ORG] = { assignment: 'ASSIGNED', mode: 'INTERNAL', internalNotUsedSince: null }
        scanningChanges.value++
        await flushPromises()
        expect(banner(w).exists()).toBe(false)
    })

    it('asks again when the route changes, and follows the answer', async () => {
        const w = await mountAs(GLOBAL_ADMIN)
        answers[ORG] = { assignment: 'ASSIGNED', mode: 'INTERNAL' }
        route.fullPath = '/systemSettings'
        await flushPromises()
        expect(asked()).toEqual([ORG, ORG])
        expect(banner(w).exists()).toBe(false)
    })

    it('goes away at once when the organization changes, and an answer for the one before is not shown', async () => {
        const w = await mountAs(GLOBAL_ADMIN)
        let answerOther!: (v: any) => void
        query.mockImplementation((o: any) => o.variables.org === OTHER ? new Promise(r => { answerOther = r })
            : Promise.resolve({ data: { dependencyTrackInstance: { assignment: 'ASSIGNED', mode: 'INTERNAL' } } }))
        state.org = OTHER
        await flushPromises()
        expect(asked()).toEqual([ORG, OTHER])
        expect(banner(w).exists()).toBe(false)
        state.org = ORG
        await flushPromises()
        answerOther({ data: { dependencyTrackInstance: NOT_SCANNED } })
        await flushPromises()
        expect(banner(w).exists()).toBe(false)
    })

    it('is mounted by AppWrapper beside the other banners, once the user is known', () => {
        const source = readFileSync(resolve(__dirname, 'AppWrapper.vue'), 'utf8')
        const at = source.indexOf('<dtrack-unassigned-banner v-if="myUser && myUser.uuid" />')
        expect(at).toBeGreaterThan(source.indexOf('<no-org-permission-banner'))
        expect(source.indexOf('<left-nav-bar />')).toBeGreaterThan(at)
        expect(source).toContain('import DtrackUnassignedBanner from \'./DtrackUnassignedBanner.vue\'')
    })
})
