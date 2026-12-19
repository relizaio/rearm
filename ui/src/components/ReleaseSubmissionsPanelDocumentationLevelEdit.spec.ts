// @vitest-environment happy-dom
//
// FDAW-230 T-19 (ARCHITECTURE round 1, 3.7): the panel's Edit documentation level modal opened from the draft card, and
// the version table's Documentation level column.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NNotificationProvider, NRadioGroup } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Panel } = await import('./ReleaseSubmissionsPanel.vue')
const { DOCUMENTATION_LEVEL_HELP } = await import('@/utils/submissionDrafts')

const operation = (opts: any) => (opts.query ?? opts.mutation)?.definitions?.[0]?.name?.value
const D: any = { uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: 's1', state: 'EDITING',
    revision: 7, plannedVersion: 3, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' },
    reasonCategory: 'CORRECTION', reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [], diff: null },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '10', rows: [] }, acts: [], documentationLevel: null }
const version = (n: number, level: string | null) => ({ submission: 's1', version: n, org: 'o1', release: 'r1', kind: 'FDA_PREMARKET',
    createdDate: '2026-10-0' + n + 'T00:00:00Z', createdBy: 'u1', createdByName: 'Ann', reason: 'r' + n, documentationLevel: level,
    settings: null, sbomProfile: null, parts: [], manifestArtifact: null, manifestArtifactVersion: null, manifestSha256: null,
    confirmations: [] })
const FINAL_S1 = { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2,
    lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' }, lastActDate: '2026-10-02T00:00:00Z',
    lastActBy: 'u1', versions: [version(1, null), version(2, 'ENHANCED')] }

let drafts: any[] = [D]
function install () {
    query.mockImplementation(async (opts: any) => {
        switch (operation(opts)) {
        case 'ReleaseDrafts': return { data: { release: { uuid: 'r1', drafts } } }
        case 'OrgSecondConfirmer': return { data: { organizations: [{ uuid: 'o1', settings: { submissionSecondConfirmer: false } }] } }
        case 'SubmissionsOfComponent': return { data: { submissionsOfComponent: [] } }
        case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }] } }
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
const choice = (w: any) => w.findAllComponents(NRadioGroup).find((c: any) => c.attributes('data-testid') === 'documentation-level-choice')
const draftReads = () => query.mock.calls.filter(c => operation(c[0]) === 'ReleaseDrafts').length

describe('FDAW-230 T-19: Edit documentation level in the panel', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        drafts = [D]
        install()
    })

    it('edit-documentation-level opens the modal seeded with the draft, with Not stated, Basic, Enhanced and the help', async () => {
        const w = await mountPanel()
        expect(w.find('[data-testid="documentation-level-form"]').exists()).toBe(false)
        await button(w, 'draft-edit-documentation-level').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="documentation-level-form"]').exists()).toBe(true)
        expect(choice(w)!.props('value')).toBe('')
        expect(w.findAll('[data-testid^="documentation-level-option-"]').map((o: any) => o.text())).toEqual(['Not stated', 'Basic', 'Enhanced'])
        expect(w.find('[data-testid="documentation-level-help"]').text()).toBe(DOCUMENTATION_LEVEL_HELP)
        expect(w.find('[data-testid="documentation-level-error"]').exists()).toBe(false)
        w.unmount()
    })

    it('Save sends ChangeDraftDocumentationLevel at the revision read when the modal opened; success closes and reads again', async () => {
        mutate.mockResolvedValue({ data: { changeDraftDocumentationLevel: { draft: { uuid: 'd1', state: 'EDITING', revision: 9 } } } })
        const w = await mountPanel()
        await button(w, 'draft-edit-documentation-level').trigger('click')
        await flushPromises()
        // the draft moves underneath (a poll): the modal keeps the revision it read
        drafts = [{ ...D, revision: 8 }]
        choice(w)!.vm.$emit('update:value', 'ENHANCED')
        await flushPromises()
        const before = draftReads()
        await button(w, 'documentation-level-save').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => operation(c[0]))).toEqual(['ChangeDraftDocumentationLevel'])
        expect(mutate.mock.calls[0][0].variables).toEqual({ draft: 'd1', expectedRevision: 7, documentationLevel: 'ENHANCED' })
        expect(w.find('[data-testid="documentation-level-form"]').exists()).toBe(false)
        expect(draftReads()).toBe(before + 1)
        expect(fire).not.toHaveBeenCalled()
        w.unmount()
    })

    it('Not stated is sent as null to clear a stated level', async () => {
        drafts = [{ ...D, documentationLevel: 'BASIC' }]
        mutate.mockResolvedValue({ data: { changeDraftDocumentationLevel: { draft: { uuid: 'd1', state: 'EDITING', revision: 8 } } } })
        const w = await mountPanel()
        await button(w, 'draft-edit-documentation-level').trigger('click')
        await flushPromises()
        expect(choice(w)!.props('value')).toBe('BASIC')
        choice(w)!.vm.$emit('update:value', '')
        await flushPromises()
        await button(w, 'documentation-level-save').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ draft: 'd1', expectedRevision: 7, documentationLevel: null })
        w.unmount()
    })

    it('a refusal keeps the modal and its choice and shows the server sentence; no dialog', async () => {
        const refusal = 'Release widget 1.0.0: Return to draft first'
        mutate.mockImplementation(async () => { throw { graphQLErrors: [{ message: refusal }] } })
        const w = await mountPanel()
        await button(w, 'draft-edit-documentation-level').trigger('click')
        await flushPromises()
        choice(w)!.vm.$emit('update:value', 'BASIC')
        await flushPromises()
        await button(w, 'documentation-level-save').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="documentation-level-form"]').exists()).toBe(true)
        expect(w.find('[data-testid="documentation-level-error"]').text()).toContain('Return to draft first')
        expect(choice(w)!.props('value')).toBe('BASIC')
        expect(fire).not.toHaveBeenCalled()
        w.unmount()
    })

    it('the version table has a Documentation level column after Reason: Not stated or the label', async () => {
        const w = await mountPanel()
        const titles = w.findAll('th').map((t: any) => t.text().trim())
        expect(titles).toContain('Documentation level')
        expect(titles.indexOf('Documentation level')).toBe(titles.indexOf('Reason') + 1)
        expect(w.findAll('[data-testid="submission-documentation-level"]').map((c: any) => c.text())).toEqual(['Enhanced', 'Not stated'])
        w.unmount()
    })
})
