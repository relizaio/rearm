// @vitest-environment happy-dom
//
// FDAW-401 (ARCHITECTURE round 2, 4 UI-5): the draft card's stale readiness rows while a rebuild is requested,
// running or failed, the outdated header, the finish, and the banner's count note.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NNotificationProvider } from 'naive-ui'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Card } = await import('./SubmissionDraftCard.vue')
const { READINESS_STALE_OUTDATED_TEXT, STALE_COUNT_NOTE } = await import('@/utils/submissionDrafts')
// FDAW-537: the grey tag of open must-fix rows while outdated; written out here so the test pins the words
const CHANGED_TAG = 'Changed, rebuild to update'
const noChanged = (w: any) => expect(all(w, 'draft-readiness-changed-tag').length).toBe(0)
const { submissionDateText } = await import('@/utils/submissions')

const BUILT_AT = '2026-11-13T06:07:08.123Z'
const WHEN = submissionDateText(BUILT_AT)
const REBUILDING = 'Rebuilding: the checks below are of the build of ' + WHEN
    + ' and may not show changes made since. They update when the rebuild finishes.'
const FAILED = 'The rebuild failed: the checks below are of the build of ' + WHEN
    + ' and may not show changes made since. Rebuild the draft to check again.'
const SUPPLIER = { rule: 'SBOM_SUPPLIER', severity: 'MUST_FIX', outcome: 'FAIL', count: 5, justified: null,
    text: 'Supplier name: 5 of 6 not met', verb: 'ADD_SUPPLIERS', items: [] }
const SUPPLIER_PASS = { ...SUPPLIER, outcome: 'PASS', count: 0, text: 'Supplier name: Pass', verb: null }
const DEVICE = { rule: 'DEVICE_DATES', severity: 'REVIEW', outcome: 'FAIL', count: 1, justified: null,
    text: 'Device end-of-support and end-of-life dates are not both declared', verb: null, items: [] }
const AUTHOR = { rule: 'SBOM_AUTHOR', severity: 'MUST_FIX', outcome: 'PASS', count: 0, justified: null, text: 'SBOM author: Pass',
    verb: null, items: [] }
const U1 = '11111111-1111-4111-8111-111111111111'
const D: any = {
    uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: null, state: 'EDITING', revision: 7,
    plannedVersion: 2, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' }, reasonCategory: 'CORRECTION',
    reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: BUILT_AT, releaseSbom: { version: 3 }, parts: [], diff: null },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '6', rows: [SUPPLIER, DEVICE, AUTHOR] }, acts: [],
}
const with_ = (...over: any[]) => Object.assign({}, D, ...over)

async function mountCard (draft: any) {
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Card, { draft, secondConfirmer: true, isWritable: true, canWriteOrg: true,
            canWriteFindingAnalysis: true, busy: false, stillRunning: false, names: {}, currentUser: null, lifecycle: 'ASSEMBLED',
            head: null })),
    }), { attachTo: document.body })
    await flushPromises()
    return { w, card: () => w.findComponent(Card) }
}
const testid = (w: any, id: string) => w.find('[data-testid="' + id + '"]')
const all = (w: any, id: string) => w.findAll('[data-testid="' + id + '"]')
const tagStyles = (w: any) => all(w, 'draft-readiness-tag').map((e: any) => e.attributes('style'))

function expectStale (w: any, header: string, tag: string) {
    expect(testid(w, 'draft-readiness-stale').text()).toBe(header)
    const rows = all(w, 'draft-readiness-row')
    expect(rows.length).toBe(3)
    for (const r of rows) expect(r.classes()).toContain('draft-readiness-row-stale')
    const tags = all(w, 'draft-readiness-stale-tag')
    expect(tags.map((e: any) => e.text())).toEqual([tag, tag, tag])
    for (const t of tags) expect(t.attributes('title')).toBe('Result from the build of ' + WHEN)
}

describe('FDAW-401 3.1: stale readiness rows', () => {
    it('(a) job REQUESTED: header, grey rows, Rebuilding tags, no red or orange, verb still works', async () => {
        const { w, card } = await mountCard(with_({ job: { state: 'REQUESTED', attempt: 2 } }))
        expectStale(w, REBUILDING, 'Rebuilding')
        expect(all(w, 'draft-readiness-tag').map((e: any) => e.text())).toEqual(['Must fix', 'Review'])
        for (const s of tagStyles(w)) { expect(s).not.toContain('#d03050'); expect(s).not.toContain('#f0a020') }
        const verb = testid(w, 'draft-readiness-verb')
        expect(verb.text()).toBe('Assign suppliers')
        expect((verb.element as HTMLButtonElement).disabled).toBe(false)
        await verb.trigger('click')
        expect(card().emitted('fix')?.[0]?.[0]).toBe('ADD_SUPPLIERS')
        noChanged(w)
        w.unmount()
    })
    it('(b) job RUNNING: the same header and tags', async () => {
        const { w } = await mountCard(with_({ job: { state: 'RUNNING', attempt: 2, startedAt: '2026-11-13T07:00:00Z' } }))
        expectStale(w, REBUILDING, 'Rebuilding')
        noChanged(w)
        w.unmount()
    })
    it('(c) job FAILED: the failed header, Not rechecked, draft-failure still shown', async () => {
        const { w } = await mountCard(with_({ job: { state: 'FAILED', attempt: 2, failureText: 'boom' } }))
        expectStale(w, FAILED, 'Not rechecked')
        expect(testid(w, 'draft-failure').exists()).toBe(true)
        noChanged(w)
        w.unmount()
    })
    it('(d) job BUILT, unchanged: nothing stale, red and orange tags', async () => {
        const { w } = await mountCard(with_({ job: { state: 'BUILT', attempt: 1, startedAt: '2026-11-13T06:00:00Z' } }))
        expect(testid(w, 'draft-readiness-stale').exists()).toBe(false)
        expect(all(w, 'draft-readiness-stale-tag').length).toBe(0)
        for (const r of all(w, 'draft-readiness-row')) expect(r.classes()).not.toContain('draft-readiness-row-stale')
        const styles = tagStyles(w)
        expect(styles[0]).toContain('#d03050')
        expect(styles[1]).toContain('#f0a020')
        noChanged(w)
        w.unmount()
    })
    it('(e) job BUILT, inputs changed: the outdated header, red kept, open must-fix row tagged Changed (FDAW-537)', async () => {
        const { w } = await mountCard(with_({ job: { state: 'BUILT', attempt: 1, startedAt: '2026-11-13T06:00:00Z' },
            changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: ['doclevel:' + U1] } }))
        expect(testid(w, 'draft-readiness-stale').text()).toBe(READINESS_STALE_OUTDATED_TEXT)
        expect(all(w, 'draft-readiness-stale-tag').length).toBe(0)
        for (const r of all(w, 'draft-readiness-row')) expect(r.classes()).not.toContain('draft-readiness-row-stale')
        const styles = tagStyles(w)
        expect(styles[0]).toContain('#d03050')
        expect(styles[1]).toContain('#f0a020')
        // FDAW-537: one tag, on the open must-fix row (SUPPLIER) only, beside the red Must fix tag
        const changed = all(w, 'draft-readiness-changed-tag')
        expect(changed.length).toBe(1)
        expect(changed[0].text()).toBe(CHANGED_TAG)
        expect(changed[0].attributes('title')).toBe('Result from the build of ' + WHEN)
        const rows = all(w, 'draft-readiness-row')
        expect(rows[0].find('[data-testid="draft-readiness-changed-tag"]').exists()).toBe(true)
        expect(rows[0].find('[data-testid="draft-readiness-tag"]').attributes('style')).toContain('#d03050')
        expect(rows[1].find('[data-testid="draft-readiness-changed-tag"]').exists()).toBe(false)
        expect(rows[2].find('[data-testid="draft-readiness-changed-tag"]').exists()).toBe(false)
        expect(w.text()).not.toMatch(/\bfixed\b/i)
        w.unmount()
    })
    it('(e2) outdated with no open must-fix row: no Changed tag (FDAW-537)', async () => {
        const { w } = await mountCard(with_({ job: { state: 'BUILT', attempt: 1, startedAt: '2026-11-13T06:00:00Z' },
            changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: ['doclevel:' + U1] },
            readiness: { ruleSetVersion: '6', rows: [SUPPLIER_PASS, DEVICE, AUTHOR] } }))
        expect(testid(w, 'draft-readiness-stale').text()).toBe(READINESS_STALE_OUTDATED_TEXT)
        noChanged(w)
        w.unmount()
    })
    it('(f) finish: the new build brings normal rows (mounted twice, not setProps)', async () => {
        const before = await mountCard(with_({ job: { state: 'BUILT', attempt: 2, startedAt: '2026-11-13T07:00:00Z' } }))
        expect(testid(before.w, 'draft-readiness-stale').text()).toBe(REBUILDING)
        noChanged(before.w)
        before.w.unmount()
        const after = await mountCard(with_({ job: { state: 'BUILT', attempt: 2, startedAt: '2026-11-13T07:00:00Z' },
            build: { ...D.build, builtAt: '2026-11-13T07:01:00.000Z' },
            readiness: { ruleSetVersion: '6', rows: [SUPPLIER_PASS, DEVICE, AUTHOR] } }))
        expect(testid(after.w, 'draft-readiness-stale').exists()).toBe(false)
        expect(all(after.w, 'draft-readiness-stale-tag').length).toBe(0)
        expect(all(after.w, 'draft-readiness-text')[0].text()).toBe('Supplier name: Pass')
        noChanged(after.w)
        after.w.unmount()
    })
    it('(h) readiness null while REQUESTED: unchecked line, no stale header', async () => {
        const { w } = await mountCard(with_({ job: { state: 'REQUESTED', attempt: 2 }, readiness: null }))
        expect(testid(w, 'draft-readiness-unchecked').exists()).toBe(true)
        expect(testid(w, 'draft-readiness-stale').exists()).toBe(false)
        noChanged(w)
        w.unmount()
    })
})

describe('FDAW-401 3.2: the banner count note', () => {
    it('(g) count 6 with 2 kinds shows the text and the note; count 1 with 1 kind shows no note', async () => {
        const six = await mountCard(with_({ changesSinceBuild: { count: 6, fingerprintEqual: false,
            movedLines: ['doclevel:' + U1, 'overlay:pkg:npm/a@1', 'overlay:pkg:npm/b@1'] } }))
        expect(testid(six.w, 'draft-stale').text()).toContain('6 changes since this build, in 2 inputs:')
        expect(testid(six.w, 'draft-stale-count-note').text()).toBe(STALE_COUNT_NOTE)
        six.w.unmount()
        const one = await mountCard(with_({ changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: ['doclevel:' + U1] } }))
        expect(testid(one.w, 'draft-stale-count-note').exists()).toBe(false)
        one.w.unmount()
    })
})
