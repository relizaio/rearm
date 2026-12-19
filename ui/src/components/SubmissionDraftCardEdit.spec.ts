// @vitest-environment happy-dom
//
// FDAW-173 T-14 (ARCHITECTURE round 3, 3.3 to 3.5): the draft card's Edit reason and Edit cover summary while
// Editing, the reason's history as text, and the readiness rows' Review link and no-source line.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NNotificationProvider } from 'naive-ui'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Card } = await import('./SubmissionDraftCard.vue')
const { READINESS_NO_SOURCE } = await import('@/utils/submissionDrafts')

const HOSTILE = '<img src=x onerror="window.__hit=1"><b>b</b>'
const PASSED_SUPPORT = { rule: 'SUPPORT_LEVEL', severity: 'MUST_FIX', outcome: 'PASS', count: 0, justified: null,
    text: 'Level of support: Pass', verb: null }
const AUTHOR = { rule: 'SBOM_AUTHOR', severity: 'MUST_FIX', outcome: 'PASS', count: 0, justified: null, text: 'SBOM author: Pass',
    verb: null }
const DEVICE = { rule: 'DEVICE_DATES', severity: 'REVIEW', outcome: 'FAIL', count: 1, justified: null,
    text: 'Device end-of-support and end-of-life dates are not both declared', verb: null }
const D: any = {
    uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: null, state: 'EDITING', revision: 7,
    plannedVersion: 2, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' }, reasonCategory: 'CORRECTION',
    reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [], diff: null },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '6', rows: [PASSED_SUPPORT, AUTHOR, DEVICE] }, acts: [],
}
const AWAIT = { state: 'AWAITING_CONFIRMATION', confirmation: { actor: 'u1', actorName: 'Ann', capacity: 'AUTHOR',
    confirmedAt: '2026-11-13T06:09:10Z' } }
const with_ = (...over: any[]) => Object.assign({}, D, ...over)

async function mountCard (props: Record<string, any> = {}) {
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Card, { draft: D, secondConfirmer: true, isWritable: true, canWriteOrg: true,
            canWriteFindingAnalysis: true, busy: false, stillRunning: false, names: {}, currentUser: null, lifecycle: 'ASSEMBLED',
            head: null, ...props })),
    }), { attachTo: document.body })
    await flushPromises()
    return { w, card: () => w.findComponent(Card) }
}
const testid = (w: any, id: string) => w.find('[data-testid="' + id + '"]')
const all = (w: any, id: string) => w.findAll('[data-testid="' + id + '"]')

describe('FDAW-173 T-14: the draft card while Editing', () => {
    it('a writer while Editing gets Edit reason; Edit cover summary only for a kind with a cover summary', async () => {
        const { w, card } = await mountCard()
        expect(testid(w, 'draft-edit-reason').exists()).toBe(true)
        expect(testid(w, 'draft-edit-cover-summary').exists()).toBe(false)
        await testid(w, 'draft-edit-reason').trigger('click')
        expect(card().emitted('edit-reason')).toEqual([[]])
        w.unmount()

        const second = await mountCard({ coverSummaryEditable: true })
        expect(testid(second.w, 'draft-edit-cover-summary').text()).toBe('Edit cover summary')
        await testid(second.w, 'draft-edit-cover-summary').trigger('click')
        expect(second.card().emitted('fix')).toEqual([['EDIT_COVER_SUMMARY', [], false]])
        second.w.unmount()
    })

    it('busy: both buttons disabled', async () => {
        const { w } = await mountCard({ coverSummaryEditable: true, busy: true })
        expect((testid(w, 'draft-edit-reason').element as HTMLButtonElement).disabled).toBe(true)
        expect((testid(w, 'draft-edit-cover-summary').element as HTMLButtonElement).disabled).toBe(true)
        w.unmount()
    })

    it('awaiting confirmation, or a reader: no edit button, no Review link and no no-source line', async () => {
        for (const props of [{ draft: with_(AWAIT) }, { isWritable: false }]) {
            const { w } = await mountCard({ coverSummaryEditable: true, ...props })
            expect(testid(w, 'draft-edit-actions').exists()).toBe(false)
            expect(testid(w, 'draft-edit-reason').exists()).toBe(false)
            expect(testid(w, 'draft-edit-cover-summary').exists()).toBe(false)
            expect(all(w, 'draft-readiness-review').length).toBe(0)
            expect(all(w, 'draft-readiness-no-source').length).toBe(0)
            w.unmount()
        }
    })

    it('a passing row links to its source; a disabled link emits nothing', async () => {
        const { w, card } = await mountCard()
        const rows = all(w, 'draft-readiness-row')
        const link = rows[0].find('[data-testid="draft-readiness-review"]')
        expect(link.text()).toBe('Open')
        expect(link.attributes('aria-label')).toBe('Open: ' + PASSED_SUPPORT.text)
        await link.trigger('click')
        // FDAW-22: the rule goes up with the verb, so the release page lands the support row on its fact
        expect(card().emitted('fix')).toEqual([['ASSESS_SUPPORT', [], false, 'SUPPORT_LEVEL']])
        // the open DEVICE_DATES row without a verb links to the component's settings
        await rows[2].find('[data-testid="draft-readiness-review"]').trigger('click')
        expect(card().emitted('fix')?.[1]).toEqual(['SOURCE_DEVICE_DATES', [], false, 'DEVICE_DATES'])
        w.unmount()

        const noOrg = await mountCard({ canWriteOrg: false })
        const disabled = all(noOrg.w, 'draft-readiness-row')[0].find('[data-testid="draft-readiness-review"]')
        expect((disabled.element as HTMLButtonElement).disabled).toBe(true)
        expect(disabled.attributes('title')).toContain('Assess support')
        await disabled.trigger('click')
        expect(noOrg.card().emitted('fix')).toBeUndefined()
        expect(all(noOrg.w, 'draft-readiness-org-write').length).toBe(0)
        noOrg.w.unmount()
    })

    it('SBOM author: the no-source sentence as text and no Review link in that row', async () => {
        const { w } = await mountCard()
        const row = all(w, 'draft-readiness-row')[1]
        expect(row.find('[data-testid="draft-readiness-review"]').exists()).toBe(false)
        expect(row.find('[data-testid="draft-readiness-no-source"]').text()).toBe(READINESS_NO_SOURCE.SBOM_AUTHOR)
        w.unmount()
    })

    it('the reason history lists each change, a hostile earlier text as text only, in every state', async () => {
        const acts = [{ uuid: 'a1', kind: 'CHANGE_DRAFT_REASON', actedAt: '2026-11-13T05:30:00Z', actor: 'u1', actorName: 'Ann',
            reasonText: 'fix', reasonCategory: 'CORRECTION', previousReasonCategory: 'OTHER', previousReasonText: HOSTILE },
        { uuid: 's1', kind: 'START_DRAFT', actedAt: '2026-11-13T05:00:00Z', actor: 'u1', actorName: 'Ann', reasonText: HOSTILE }]
        for (const over of [{}, AWAIT]) {
            const { w } = await mountCard({ draft: with_({ acts }, over) })
            const history = testid(w, 'draft-reason-history')
            expect(history.find('summary').text()).toBe('Reason changed (1)')
            const lines = all(w, 'draft-reason-change')
            expect(lines.length).toBe(1)
            expect(lines[0].text()).toContain('by Ann; was: Other - ' + HOSTILE)
            expect(history.find('img').exists()).toBe(false)
            expect(history.find('b').exists()).toBe(false)
            expect((window as any).__hit).toBeUndefined()
            w.unmount()
        }
        const none = await mountCard()
        expect(testid(none.w, 'draft-reason-history').exists()).toBe(false)
        none.w.unmount()
    })

    it('the started line is as FDAW-170 left it: category, " - ", the reason text alone in its span', async () => {
        const { w } = await mountCard()
        expect(testid(w, 'draft-started').text()).toContain(': Correction - fix')
        expect(testid(w, 'draft-reason').text()).toBe('fix')
        w.unmount()
    })

    it('an open REVIEW row without a verb shows the Review tag and one Open link', async () => {
        const rel = { rule: 'SBOM_RELATIONSHIP', severity: 'REVIEW', outcome: 'FAIL', count: 1, justified: null,
            text: 'Dependency relationships are missing', verb: null }
        const { w } = await mountCard({ draft: with_({ readiness: { ruleSetVersion: '6', rows: [rel] } }) })
        const row = all(w, 'draft-readiness-row')[0]
        expect(row.find('[data-testid="draft-readiness-tag"]').text()).toBe('Review')
        expect(row.find('[data-testid="draft-readiness-review"]').text()).toBe('Open')
        expect(row.find('[data-testid="draft-readiness-verb"]').exists()).toBe(false)
        const reviews = row.findAll('*').filter((e: any) => e.text() === 'Review' && e.element.children.length === 0)
        expect(reviews.length).toBe(1)
        w.unmount()
    })
})
