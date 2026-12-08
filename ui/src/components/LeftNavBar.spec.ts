// @vitest-environment happy-dom
//
// FDAW-24 row 16: the Submissions entry of the left navigation (3.5, F-7): shown while FDA premarket is offered to the
// organization, hidden when it is not, when the switch read fails and on OSS (no read); a switch of organization reads
// the switch again for the new one.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive } from 'vue'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { routeLocationKey } from 'vue-router'
import { NMenu } from 'naive-ui'

const query = vi.fn()
const getters: any = reactive({ myorg: { uuid: 'orgA' }, myuser: { installationType: 'SAAS' } })
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a) } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))

const { default: LeftNavBar } = await import('./LeftNavBar.vue')

const offeredBy: Record<string, boolean | Error> = {}
function serve () {
    query.mockImplementation(async (opts: any) => {
        const org = opts.variables?.org
        const v = offeredBy[org]
        if (v instanceof Error) throw v
        return { data: { fdaPremarketSwitch: { available: true, on: v === true, offered: v === true, previewText: null } } }
    })
}

async function mountNav () {
    const route = reactive({ name: 'home', params: {}, query: {}, path: '/', meta: {} })
    const w = mount(LeftNavBar, { global: { stubs: { RouterLink: RouterLinkStub, 'router-view': true },
        provide: { [routeLocationKey as symbol]: route } } })
    await flushPromises()
    return w
}
const keys = (w: any): string[] => w.findComponent(NMenu).props('options').map((o: any) => o.key)

describe('LeftNavBar: the Submissions entry (FDAW-24 row 16)', () => {
    beforeEach(() => {
        query.mockReset()
        getters.myorg = { uuid: 'orgA' }
        getters.myuser = { installationType: 'SAAS' }
        for (const k of Object.keys(offeredBy)) delete offeredBy[k]
        serve()
    })

    it('shown after Distribution while FDA premarket is offered', async () => {
        offeredBy.orgA = true
        const w = await mountNav()
        const k = keys(w)
        expect(k).toContain('submissions')
        expect(k.indexOf('submissions')).toBe(k.indexOf('distribution') + 1)
        expect(query.mock.calls[0][0].variables).toEqual({ org: 'orgA' })
        w.unmount()
    })

    it('hidden when not offered, and when the switch read fails', async () => {
        offeredBy.orgA = false
        let w = await mountNav()
        expect(keys(w)).not.toContain('submissions')
        w.unmount()
        offeredBy.orgA = new Error('refused')
        w = await mountNav()
        expect(keys(w)).not.toContain('submissions')
        w.unmount()
    })

    it('hidden on OSS, where the switch is never read', async () => {
        getters.myuser = { installationType: 'OSS' }
        offeredBy.orgA = true
        const w = await mountNav()
        expect(keys(w)).not.toContain('submissions')
        expect(query).not.toHaveBeenCalled()
        w.unmount()
    })

    it('F-7: a switch from an offered organization to one not offered reads the switch again and hides the entry', async () => {
        offeredBy.orgA = true
        offeredBy.orgB = false
        const w = await mountNav()
        expect(keys(w)).toContain('submissions')
        getters.myorg = { uuid: 'orgB' }
        await flushPromises()
        expect(query.mock.calls.map(c => c[0].variables.org)).toEqual(['orgA', 'orgB'])
        expect(keys(w)).not.toContain('submissions')
        w.unmount()
    })
})
