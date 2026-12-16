// @vitest-environment happy-dom
//
// FDAW-24 rows 9 and 17: the organization's Submissions page (3.5). One no-cache query of 50 from offset 0; the
// pagination only past 50 rows, page 2 asking offset 50; the release links are the package page's; the empty and
// error texts with Retry; no query on OSS; a discarded draft's reason is text under pre-wrap; no v-html in the page
// nor in the release page's panel.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive } from 'vue'
import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { routeLocationKey } from 'vue-router'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const query = vi.fn()
const getters: any = { myuser: { installationType: 'SAAS' } }
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a) } }))
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Page } = await import('./SubmissionsOfOrg.vue')
const { packagePageRoute } = await import('@/utils/submissions')

const operation = (opts: any) => opts.query?.definitions?.[0]?.name?.value
const ORG = 'o1'
const R1 = '11111111-1111-4111-8111-111111111111'
const headRow = (i: number) => ({ release: 'r' + i, releaseVersion: '1.0.' + i, component: 'c1', componentName: 'widget',
    componentType: 'PRODUCT', kind: 'FDA_PREMARKET', lastActivity: '2026-11-20T10:00:00Z',
    head: { uuid: 's' + i, kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 1, currentSentVersion: null, fdaNumber: null,
        legacyState: null, versionStates: [{ version: 1, state: 'FINAL' }],
        latest: { version: 1, confirmations: [{ confirmedAt: '2026-11-12T10:00:00Z' }] } }, draft: null, discarded: null })

function serve (rows: any[], total: number) {
    query.mockImplementation(async (opts: any) => {
        if (operation(opts) !== 'SubmissionsOfOrg') throw new Error('unexpected query ' + operation(opts))
        return { data: { submissionsOfOrg: { rows, total } } }
    })
}

async function mountPage () {
    const route = reactive({ name: 'SubmissionsOfOrg', params: { orguuid: ORG }, query: {}, path: '/submissionsOfOrg/' + ORG })
    const w = mount(Page, { attachTo: document.body,
        global: { stubs: { RouterLink: RouterLinkStub }, provide: { [routeLocationKey as symbol]: route } } })
    await flushPromises()
    return w
}

describe('SubmissionsOfOrg (FDAW-24 row 9)', () => {
    beforeEach(() => {
        query.mockReset()
        getters.myuser = { installationType: 'SAAS' }
    })
    afterEach(() => { document.body.innerHTML = '' })

    it('one no-cache query of 50 from offset 0; the release link is the package page of its kind and version', async () => {
        serve([headRow(1)], 1)
        const w = await mountPage()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].fetchPolicy).toBe('no-cache')
        expect(query.mock.calls[0][0].variables).toEqual({ org: ORG, limit: 50, offset: 0 })
        const table = w.find('[data-testid="org-submissions"]')
        expect(table.exists()).toBe(true)
        const release = w.findAllComponents(RouterLinkStub).find((l: any) => l.attributes('data-testid') === 'org-submission-release-link')!
        expect(release.props('to')).toEqual(packagePageRoute('r1', 'FDA_PREMARKET', 1))
        expect(table.text()).toContain('widget')
        expect(table.text()).toContain('FDA premarket')
        expect(w.find('[data-testid="org-submissions-pagination"]').exists()).toBe(false)
        w.unmount()
    })

    it('FDAW-317: a Final v2 over a Sent v1 names v1 in the Sent and FDA number cells; after a withdrawal the number says withdrawn', async () => {
        const over = (i: number, sent: number | null, v1: any) => { const r: any = headRow(i); r.head = { ...r.head, latestVersion: 2, currentSentVersion: sent,
            fdaNumber: 'K263140', latest: { version: 2, confirmations: [{ confirmedAt: '2026-12-16T10:00:00Z' }] },
            versionStates: [{ version: 1, sentDate: '2026-12-16', ...v1 }, { version: 2, state: 'FINAL' }] }; return r }
        serve([over(1, 1, { state: 'SENT' }), over(2, null, { state: 'WITHDRAWN', withdrawnDate: '2026-12-17' })], 2)
        const w = await mountPage()
        const rows = w.findAll('[data-testid="org-submissions"] tbody tr')
        const cell = (tr: any, key: string) => tr.find('td[data-col-key="' + key + '"]').text()
        expect(cell(rows[0], 'sent')).toBe('2026-12-16 (v1)')
        expect(cell(rows[0], 'fdaNumber')).toBe('K263140 (v1)')
        expect(rows[0].find('[data-testid="org-submission-state"]').text()).toBe('Final - not sent')
        expect(cell(rows[1], 'sent')).toBe('')
        expect(cell(rows[1], 'fdaNumber')).toBe('K263140 (v1, withdrawn)')
        w.unmount()
    })

    it('FDAW-306: the query selects the newest version\'s confirmations and a confirmed Final head never reads no confirmation record', async () => {
        serve([headRow(1)], 1)
        const w = await mountPage()
        const text = query.mock.calls[0][0].query.loc.source.body.replace(/\s+/g, ' ')
        expect(text).toContain('latest { version confirmations { confirmedAt } }')
        const table = w.find('[data-testid="org-submissions"]')
        expect(table.text()).toContain('Final - not sent')
        expect(table.text()).not.toContain('no confirmation record')
        w.unmount()
    })

    it('no pagination at a total of 50; shown at 51, and page 2 asks offset 50', async () => {
        serve(Array.from({ length: 50 }, (_, i) => headRow(i)), 50)
        let w = await mountPage()
        expect(w.find('[data-testid="org-submissions-pagination"]').exists()).toBe(false)
        w.unmount()
        query.mockReset()
        serve(Array.from({ length: 50 }, (_, i) => headRow(i)), 51)
        w = await mountPage()
        const pagination = w.findComponent({ name: 'Pagination' })
        expect(w.find('[data-testid="org-submissions-pagination"]').exists()).toBe(true)
        pagination.vm.$emit('update:page', 2)
        await flushPromises()
        expect(query.mock.calls.map(c => c[0].variables.offset)).toEqual([0, 50])
        w.unmount()
    })

    it('the empty page says so, with no table', async () => {
        serve([], 0)
        const w = await mountPage()
        expect(w.find('[data-testid="org-submissions-empty"]').text()).toBe('No package on a release you can read')
        expect(w.find('[data-testid="org-submissions"]').exists()).toBe(false)
        w.unmount()
    })

    it('a refused read shows the server sentence and Retry, which reads again', async () => {
        query.mockRejectedValueOnce({ graphQLErrors: [{ message: 'Organization not found' }], message: 'Organization not found' })
        const w = await mountPage()
        expect(w.find('[data-testid="org-submissions-error"]').text()).toContain('Organization not found')
        expect(w.find('[data-testid="org-submissions"]').exists()).toBe(false)
        serve([headRow(1)], 1)
        await w.find('[data-testid="org-submissions-retry"]').trigger('click')
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(w.find('[data-testid="org-submissions-error"]').exists()).toBe(false)
        expect(w.find('[data-testid="org-submissions"]').exists()).toBe(true)
        w.unmount()
    })

    it('on OSS one line and no query', async () => {
        getters.myuser = { installationType: 'OSS' }
        serve([], 0)
        const w = await mountPage()
        expect(query).not.toHaveBeenCalled()
        expect(w.find('[data-testid="org-submissions-pro-only"]').text()).toBe('Regulatory submissions are a ReARM Pro feature')
        w.unmount()
    })

    it('a discarded draft reason renders as text with its line break, under pre-wrap, and no element of its own', async () => {
        serve([{ ...headRow(1), release: R1, head: null, discarded: { draft: 'd1', kind: 'FDA_PREMARKET',
            acts: [{ kind: 'DISCARD_DRAFT', actedAt: '2026-11-02T00:00:00Z', actorName: 'Bo', reasonText: '<b>x</b>\nline', cause: 'USER' }] } }], 1)
        const w = await mountPage()
        const state = w.find('[data-testid="org-submission-state"]')
        expect(state.text()).toBe('Draft discarded by Bo: <b>x</b>\nline')
        expect(state.find('b').exists()).toBe(false)
        expect(state.html()).toContain('&lt;b&gt;')
        expect(state.attributes('style')).toContain('white-space: pre-wrap')
        w.unmount()
    })
})

describe('no v-html (FDAW-24 row 17)', () => {
    it('the page and the release page panel hold no v-html', () => {
        for (const f of ['SubmissionsOfOrg.vue', 'ReleaseSubmissionsPanel.vue']) {
            expect([f, readFileSync(resolve(__dirname, f), 'utf8').includes('v-html')]).toEqual([f, false])
        }
    })
})
