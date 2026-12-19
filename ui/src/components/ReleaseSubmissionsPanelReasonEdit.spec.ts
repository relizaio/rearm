// @vitest-environment happy-dom
//
// FDAW-173 T-15 (ARCHITECTURE round 3, 3.3 and 3.4): the panel's Change reason modal opened from the draft card,
// the Review link's sources going up to the host, and the cover summary prompt when it is opened to edit.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NNotificationProvider, NSelect } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Panel } = await import('./ReleaseSubmissionsPanel.vue')
const { NARRATIVE_EDIT_REBUILD, REASON_UNCHANGED } = await import('@/utils/submissionDrafts')
const { REASON_FIXED_EDIT_NOTE } = await import('@/utils/submissions')

const operation = (opts: any) => (opts.query ?? opts.mutation)?.definitions?.[0]?.name?.value
const PASSED = { rule: 'SBOM_COMPONENT_NAME', severity: 'MUST_FIX', outcome: 'PASS', count: 0, justified: null,
    text: 'Component name: Pass', verb: null }
const COVER = { rule: 'COVER_SUMMARY', severity: 'MUST_FIX', outcome: 'PASS', count: 0, justified: null, text: 'Cover summary: Pass',
    verb: null }
const D: any = { uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: 's1', state: 'EDITING',
    revision: 7, plannedVersion: 3, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' },
    reasonCategory: 'CORRECTION', reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [], diff: null },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '6', rows: [PASSED, COVER] }, acts: [] }
const FINAL_S1 = { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2,
    lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' }, lastActDate: '2026-10-02T00:00:00Z',
    lastActBy: 'u1', versions: [] }

let drafts: any[] = [D]
function install (narrative: boolean) {
    query.mockImplementation(async (opts: any) => {
        switch (operation(opts)) {
        case 'ReleaseDrafts': return { data: { release: { uuid: 'r1', drafts } } }
        case 'OrgSecondConfirmer': return { data: { organizations: [{ uuid: 'o1', settings: { submissionSecondConfirmer: false } }] } }
        case 'SubmissionsOfComponent': return { data: { submissionsOfComponent: [] } }
        case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET',
            parts: narrative ? [{ part: 'NARRATIVE', requirement: 'REQUIRED' }] : [] }] } }
        case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: [FINAL_S1] } }
        default: throw new Error('unexpected query ' + operation(opts))
        }
    })
}

const ModalStub = { props: ['show'], template: '<div v-if="show" data-testid="modal-stub"><slot/><slot name="footer"/></div>' }

async function mountPanel (props: Record<string, any> = {}) {
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Panel, { orgUuid: 'o1', releaseUuid: 'r1', releaseVersion: '1.0.0',
            lifecycle: 'ASSEMBLED', componentUuid: 'c1', componentName: 'widget', isWritable: true, installationType: 'SAAS',
            kinds: ['FDA_PREMARKET'], canWriteOrg: true, canWriteFindingAnalysis: true, ...props })),
    }), { attachTo: document.body, global: { stubs: { Modal: ModalStub } } })
    await flushPromises()
    return w
}
const button = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const isDisabled = (w: any, id: string) => (button(w, id).element as HTMLButtonElement).disabled
const selectOf = (w: any, id: string) => w.findAllComponents(NSelect).find((c: any) => c.attributes('data-testid') === id)
const draftReads = () => query.mock.calls.filter(c => operation(c[0]) === 'ReleaseDrafts').length

describe('FDAW-173 T-15: Change reason and the Review links in the panel', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        drafts = [D]
        install(false)
    })

    it('edit-reason opens the modal seeded with the draft; Save is off while nothing changed', async () => {
        const w = await mountPanel()
        expect(w.find('[data-testid="draft-reason-modal"]').exists()).toBe(false)
        await button(w, 'draft-edit-reason').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="draft-reason-form"]').exists()).toBe(true)
        const category = selectOf(w, 'draft-reason-edit-category')!
        expect(category.props('value')).toBe('CORRECTION')
        expect(category.props('options').map((o: any) => o.value)).toEqual(['FDA_REQUEST_RESPONSE', 'CORRECTION', 'OTHER'])
        expect((w.find('[data-testid="draft-reason-edit-text"] textarea').element as HTMLTextAreaElement).value).toBe('fix')
        expect(w.find('[data-testid="draft-reason-edit-problem"]').text()).toBe(REASON_UNCHANGED)
        expect(isDisabled(w, 'draft-reason-edit-save')).toBe(true)
        w.unmount()
    })

    it('Save sends changeDraftReason at the revision read when the modal opened, trimmed; success closes and reads again', async () => {
        mutate.mockResolvedValue({ data: { changeDraftReason: { draft: { uuid: 'd1', state: 'EDITING', revision: 9 } } } })
        const w = await mountPanel()
        await button(w, 'draft-edit-reason').trigger('click')
        await flushPromises()
        // the draft moves underneath (a poll): the modal keeps the revision it read
        drafts = [{ ...D, revision: 8 }]
        selectOf(w, 'draft-reason-edit-category')!.vm.$emit('update:value', 'OTHER')
        await w.find('[data-testid="draft-reason-edit-text"] textarea').setValue('  better words  ')
        await flushPromises()
        expect(w.find('[data-testid="draft-reason-edit-problem"]').exists()).toBe(false)
        const before = draftReads()
        await button(w, 'draft-reason-edit-save').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => operation(c[0]))).toEqual(['ChangeDraftReason'])
        expect(mutate.mock.calls[0][0].variables).toEqual({ draft: 'd1', expectedRevision: 7, reasonCategory: 'OTHER',
            reasonText: 'better words' })
        expect(w.find('[data-testid="draft-reason-form"]').exists()).toBe(false)
        expect(draftReads()).toBe(before + 1)
        expect(fire).not.toHaveBeenCalled()
        w.unmount()
    })

    it('a refusal keeps the modal and its text and shows the server sentence; no dialog', async () => {
        const refusal = 'Release widget 1.0.0: The draft changed since you opened it; reload and review it again'
        mutate.mockImplementation(async () => { throw { graphQLErrors: [{ message: refusal }] } })
        const w = await mountPanel()
        await button(w, 'draft-edit-reason').trigger('click')
        await flushPromises()
        await w.find('[data-testid="draft-reason-edit-text"] textarea').setValue('other words')
        await flushPromises()
        await button(w, 'draft-reason-edit-save').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="draft-reason-form"]').exists()).toBe(true)
        expect(w.find('[data-testid="draft-reason-edit-error"]').text()).toContain('The draft changed since you opened it')
        expect((w.find('[data-testid="draft-reason-edit-text"] textarea').element as HTMLTextAreaElement).value).toBe('other words')
        expect(fire).not.toHaveBeenCalled()
        w.unmount()
    })

    it('a SOURCE_* Review link goes up to the host as fix', async () => {
        const w = await mountPanel()
        const links = w.findAll('[data-testid="draft-readiness-review"]')
        await links[0].trigger('click')
        await flushPromises()
        expect(w.findComponent(Panel).emitted('fix')).toEqual([['SOURCE_SBOM_COMPONENTS', [], false, 'SBOM_COMPONENT_NAME', null]])
        w.unmount()
    })

    it('the cover summary: Edit cover summary for a NARRATIVE kind; the prompt for edit says Save and the Rebuild line', async () => {
        install(true)
        const w = await mountPanel({ orgNarrative: 'Org text' })
        await button(w, 'draft-edit-cover-summary').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="narrative-form"]').exists()).toBe(true)
        expect(button(w, 'narrative-confirm').text()).toBe('Save')
        expect(w.find('[data-testid="narrative-edit-rebuild"]').text()).toBe(NARRATIVE_EDIT_REBUILD)
        expect(w.findComponent(Panel).emitted('fix')).toBeUndefined()
        w.unmount()
        // the passing COVER_SUMMARY row's Review link opens the same prompt
        const second = await mountPanel({ orgNarrative: 'Org text' })
        const links = second.findAll('[data-testid="draft-readiness-review"]')
        await links[1].trigger('click')
        await flushPromises()
        expect(second.find('[data-testid="narrative-edit-rebuild"]').exists()).toBe(true)
        second.unmount()
    })

    it('Start keeps Continue and no Rebuild line; a kind without a cover summary has no Edit cover summary', async () => {
        const w = await mountPanel()
        expect(w.find('[data-testid="draft-edit-cover-summary"]').exists()).toBe(false)
        w.unmount()
        install(true)
        drafts = []
        const start = await mountPanel({ orgNarrative: 'Org text' })
        await button(start, 'draft-start').trigger('click')
        await flushPromises()
        expect(button(start, 'narrative-confirm').text()).toBe('Continue')
        expect(start.find('[data-testid="narrative-edit-rebuild"]').exists()).toBe(false)
        start.unmount()
    })
})

// FDAW-172 U-5 (ARCHITECTURE r3 3.3, FDAW-173 merged first): the Change reason modal carries the Start draft form's two
// labels, and (FDAW-172 T-1) keeps one of each field when the error alert goes and the problem line comes in one update.
describe('FDAW-172 U-5: Change reason labels', () => {
    const labels = (w: any) => w.find('[data-testid="draft-reason-form"]').findAll('.n-form-item-label').map((l: any) => l.text().trim())
    const order = (w: any) => w.find('[data-testid="draft-reason-form"]').findAll('[data-testid^="draft-reason-edit-"]')
        .map((e: any) => e.attributes('data-testid'))
        .filter((id: string, i: number, all: string[]) => id !== 'draft-reason-edit-fields' && all.indexOf(id) === i)

    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        drafts = [D]
        install(false)
    })

    it('labels Reason and Reason text, placeholders the same words; one of each field through a refusal and an edit back', async () => {
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        mutate.mockImplementation(async () => { throw { graphQLErrors: [{ message: 'The draft changed since you opened it' }] } })
        const w = await mountPanel()
        await button(w, 'draft-edit-reason').trigger('click')
        await flushPromises()
        expect(labels(w)).toEqual(['Reason', 'Reason text'])
        expect(selectOf(w, 'draft-reason-edit-category')!.props('placeholder')).toBe('Reason')
        expect(w.find('[data-testid="draft-reason-edit-text"] textarea').attributes('placeholder')).toBe('Reason text')
        expect(order(w)).toEqual(['draft-reason-edit-category', 'draft-reason-edit-text', 'draft-reason-edit-problem'])
        await w.find('[data-testid="draft-reason-edit-text"] textarea').setValue('other words')
        await flushPromises()
        await button(w, 'draft-reason-edit-save').trigger('click')
        await flushPromises()
        expect(order(w)).toEqual(['draft-reason-edit-category', 'draft-reason-edit-text', 'draft-reason-edit-error'])
        // back to the draft's own text: the error goes and the unchanged problem comes in the same update
        await w.find('[data-testid="draft-reason-edit-text"] textarea').setValue('fix')
        await flushPromises()
        expect(labels(w)).toEqual(['Reason', 'Reason text'])
        expect(w.find('[data-testid="draft-reason-form"]').findAll('[data-testid="draft-reason-edit-text"]').length).toBe(1)
        expect(order(w)).toEqual(['draft-reason-edit-category', 'draft-reason-edit-text', 'draft-reason-edit-problem'])
        expect(warn.mock.calls.map(c => c.map(String).join(' ')).filter(m => m.includes('Duplicate keys') && m.includes('<Form'))).toEqual([])
        warn.mockRestore()
        w.unmount()
    })
})

// FDAW-403 F-3: Change reason of a draft with no earlier version: the reason is text, the draft's own, never a greyed select.
describe('FDAW-403: Change reason without a head shows the draft\'s stored reason as text', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        install(false)
        const base = query.getMockImplementation()!
        query.mockImplementation(async (opts: any) => operation(opts) === 'SubmissionsOfRelease'
            ? { data: { submissionsOfRelease: [] } } : base(opts))
        mutate.mockResolvedValue({ data: { changeDraftReason: { draft: { uuid: 'd1', state: 'EDITING', revision: 8 } } } })
    })

    it('Change reason of a first draft shows its First version as text', async () => {
        drafts = [{ ...D, submission: null, reasonCategory: 'FIRST_VERSION', reasonText: null }]
        const w = await mountPanel()
        await button(w, 'draft-edit-reason').trigger('click')
        await flushPromises()
        expect(selectOf(w, 'draft-reason-edit-category')).toBeUndefined()
        expect(w.find('[data-testid="draft-reason-edit-category-value"]').text()).toBe('First version')
        expect(w.find('[data-testid="draft-reason-edit-category-fixed"]').text()).toBe('First version' + REASON_FIXED_EDIT_NOTE)
        expect(w.find('[data-testid="draft-reason-edit-problem"]').text()).toBe(REASON_UNCHANGED)
        expect(isDisabled(w, 'draft-reason-edit-save')).toBe(true)
        await w.find('[data-testid="draft-reason-edit-text"] textarea').setValue('Note')
        await flushPromises()
        expect(isDisabled(w, 'draft-reason-edit-save')).toBe(false)
        await button(w, 'draft-reason-edit-save').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ draft: 'd1', expectedRevision: 7, reasonCategory: 'FIRST_VERSION', reasonText: 'Note' })
        w.unmount()
    })

    it('Change reason of a first draft started with another reason shows that reason, not First version', async () => {
        drafts = [{ ...D, submission: null, reasonCategory: 'CORRECTION', reasonText: 'fix' }]
        const w = await mountPanel()
        await button(w, 'draft-edit-reason').trigger('click')
        await flushPromises()
        expect(selectOf(w, 'draft-reason-edit-category')).toBeUndefined()
        expect(w.find('[data-testid="draft-reason-edit-category-value"]').text()).toBe('Correction')
        expect(w.find('[data-testid="draft-reason-edit-category-fixed"]').text()).not.toContain('First version')
        await w.find('[data-testid="draft-reason-edit-text"] textarea').setValue('better')
        await flushPromises()
        await button(w, 'draft-reason-edit-save').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ draft: 'd1', expectedRevision: 7, reasonCategory: 'CORRECTION', reasonText: 'better' })
        w.unmount()
    })
})
