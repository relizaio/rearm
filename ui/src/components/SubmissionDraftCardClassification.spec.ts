// @vitest-environment happy-dom
//
// FDAW-385 (ARCHITECTURE round 5, 3.4 item 6): the draft card's warning on a build made without the component
// classifications.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NNotificationProvider } from 'naive-ui'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Card } = await import('./SubmissionDraftCard.vue')
const { draftClassificationWarning } = await import('@/utils/submissionDrafts')

const draft = (classificationUnavailable: boolean | null, state = 'EDITING'): any => ({
    uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: null, state, revision: 7,
    plannedVersion: 1, startedAt: '2026-12-21T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' }, reasonCategory: 'CORRECTION',
    reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: '2026-12-21T06:07:08.123Z', releaseSbom: { version: 1 }, parts: [], diff: null, classificationUnavailable },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '6', rows: [] }, acts: [],
})

async function mountCard (d: any, isWritable: boolean) {
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Card, { draft: d, secondConfirmer: true, isWritable, canWriteOrg: isWritable,
            canWriteFindingAnalysis: isWritable, busy: false, stillRunning: false, names: {}, currentUser: null, lifecycle: 'ASSEMBLED',
            head: null })),
    }), { attachTo: document.body })
    await flushPromises()
    return w
}
const ALERT = '[data-testid="draft-classification-unavailable"]'

describe('SubmissionDraftCard: a build made without the component classifications', () => {
    it.each([[true, 'EDITING'], [false, 'EDITING'], [true, 'AWAITING_CONFIRMATION'], [false, 'AWAITING_CONFIRMATION']])(
        'shows the warning right under the stale banner (writable %s, %s)', async (writable, state) => {
            const d = draft(true, state)
            const w = await mountCard(d, writable)
            const alert = w.find(ALERT)
            expect(alert.text()).toBe(draftClassificationWarning(d))
            const ids = w.findAll('[data-testid]').map((e: any) => e.attributes('data-testid')).filter((id: string) => /^draft-(stale$|classification|readiness$)/.test(id))
            expect(ids).toEqual(['draft-stale', 'draft-classification-unavailable', 'draft-readiness'])
            w.unmount()
        })
    it('shows none for a build without the mark', async () => {
        const w = await mountCard(draft(null), true)
        expect(w.find('[data-testid="draft-stale"]').exists()).toBe(true)
        expect(w.find(ALERT).exists()).toBe(false)
        w.unmount()
    })
})
