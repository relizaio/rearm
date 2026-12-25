// @vitest-environment happy-dom
//
// The release page's Regulatory submissions section (task TEA-30, design 4.6 row 33): one head of two
// versions and a cancelled second kind; the head lines, the version history newest first with the
// reason as text kept in its line breaks, the parts of the newest version with a download per
// generated part through the one URL builder, none for a skipped part or one with no version
// recorded, the manifest download and text, and the cancelled kind's reason and actions. With the
// host's kinds (Release.regulatoryPackageKinds) the rows are those kinds in their order; the catalog
// is read for its parts, and a failed read of it loses nothing but the narrative prompt. The
// assessment-narrative prompt before Create and Resubmit of a kind with a REQUIRED NARRATIVE part:
// its preselection, the organization option without a default, the write it sends (set, clear or
// none) before the act, and no act when the write fails.
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, reactive } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NDataTable, NNotificationProvider, NSelect } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
const fire = vi.fn()
const downloadArtifactBytes = vi.fn(async () => new ArrayBuffer(4))
const saveBlob = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
vi.mock('@/utils/artifactDownload', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/utils/artifactDownload')>()),
    downloadArtifactBytes: (...a: any[]) => (downloadArtifactBytes as any)(...a),
    saveBlob: (...a: any[]) => saveBlob(...a),
}))

const { default: Panel } = await import('./ReleaseSubmissionsPanel.vue')
const { artifactDownloadUrl } = await import('@/utils/artifactDownload')
const { recordSentConsequences, submissionDateText, SUBMISSION_CANCEL_CHANGED_TEXT } = await import('@/utils/submissions')
const { expectSwept } = await import('@/utils/__fixtures__/fdaSweep')
const { REASON_FIXED_START_NOTE } = await import('@/utils/submissions')
const { NARRATIVE_RELEASE_SCOPE, ORG_NARRATIVE_WHERE_ADMIN } = await import('@/utils/submissionNarrative')

const A1 = '11111111-1111-4111-8111-111111111111'
const A2 = '22222222-2222-4222-8222-222222222222'
const M2 = '33333333-3333-4333-8333-333333333333'
const operation = (opts: any) => (opts.query ?? opts.mutation)?.definitions?.[0]?.name?.value

const v = (n: number, changes: Record<string, any> = {}) => ({
    submission: 's1', version: n, kind: 'FDA_PREMARKET', createdDate: '2026-10-0' + n + 'T00:00:00Z', createdBy: 'u1', reason: null,
    settings: { row: null, revision: 0, source: 'DEFAULT' }, sbomProfile: { name: 'default', row: null, revision: 0, source: 'DEFAULT' },
    manifestArtifact: M2, manifestArtifactVersion: '1', manifestSha256: 'c'.repeat(64), manifest: '{"reason":"<script>alert(1)</script>"}',
    parts: [], ...changes,
})
const V2 = v(2, { reason: 'Updated <b>SBOM</b>\nline two', parts: [
    { part: 'AGGREGATE_SBOM', requirement: 'REQUIRED', outcome: 'PRODUCED', artifact: A1, artifactVersion: '1',
        fileName: 'widget-sbom.cdx.json', mediaType: 'application/json', size: 10, sha256: 'a'.repeat(64) },
    { part: 'VEX', requirement: 'OPTIONAL', outcome: 'SKIPPED', skipReason: 'EXCLUDED_BY_SETTINGS', detail: null },
    { part: 'NARRATIVE', requirement: 'REQUIRED', outcome: 'PRODUCED', artifact: A2, artifactVersion: null,
        fileName: 'narrative.md', mediaType: 'text/markdown', size: 5, sha256: 'b'.repeat(64) },
] })
const HEADS = [
    { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2, lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' },
        lastActDate: '2026-10-02T00:00:00Z', lastActBy: 'u1', versions: [v(1), V2] },
    { uuid: 's2', release: 'r1', kind: 'TEST_KIND', state: 'CANCELLED', latestVersion: 1, lastAct: { kind: 'CANCEL', actedAt: '2026-10-03T00:00:00Z', actorName: 'Ann' },
        lastActDate: '2026-10-03T00:00:00Z', lastActBy: 'u1', legacyState: null,
        acts: [
            { uuid: 'a1', kind: 'FINALIZE', cause: 'USER', version: 1, actedAt: '2026-10-01T00:00:00Z', actorName: 'Ann', reasonText: 'first' },
            { uuid: 'a2', kind: 'CANCEL', cause: 'USER', version: 1, actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann', reasonText: 'older' },
            { uuid: 'a3', kind: 'FINALIZE', cause: 'USER', version: 1, actedAt: '2026-10-02T12:00:00Z', actorName: 'Ann', reasonText: 'again' },
            { uuid: 'a4', kind: 'CANCEL', cause: 'USER', version: 1, actedAt: '2026-10-03T00:00:00Z', actorName: 'Bob <b>', reasonText: 'Recalled <i>why</i>' },
        ],
        versions: [v(1, { submission: 's2', kind: 'TEST_KIND' })] },
]

// FDAW-32 3.11: every mount reads the drafts and the second-confirmer setting, and the Start form the
// component's heads; a cell that needs other answers installs them before this helper's line.
function draftReads (opts: any): any {
    switch (operation(opts)) {
    case 'ReleaseDrafts': return { data: { release: { uuid: 'r1', drafts: [] } } }
    case 'OrgSecondConfirmer': return { data: { organizations: [{ uuid: 'o1', settings: { submissionSecondConfirmer: false } }] } }
    case 'SubmissionsOfComponent': return { data: { submissionsOfComponent: [] } }
    default: return undefined
    }
}

function answers () {
    query.mockImplementation(async (opts: any) => {
        const d = draftReads(opts); if (d) return d
        switch (operation(opts)) {
        case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }, { kind: 'TEST_KIND', parts: [] }] } }
        case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: HEADS } }
        default: throw new Error('unexpected query ' + operation(opts))
        }
    })
}

// The modal renders in place, its footer after its body.
const ModalStub = { props: ['show'], template: '<div v-if="show" data-testid="modal-stub"><slot/><slot name="footer"/></div>' }

async function mountPanel (props: Record<string, any> = {}) {
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Panel, { orgUuid: 'o1', releaseUuid: 'r1', releaseVersion: '1.0.0',
            lifecycle: 'ASSEMBLED', componentUuid: 'c1', componentName: 'widget', isWritable: true, installationType: 'SAAS', ...props })),
    }), { attachTo: document.body, global: { stubs: { Modal: ModalStub } } })
    await flushPromises()
    return w
}

describe('ReleaseSubmissionsPanel', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        downloadArtifactBytes.mockClear()
        saveBlob.mockClear()
        answers()
    })

    it('reads the release submissions behind the gate and shows the head lines', async () => {
        const w = await mountPanel()
        expect(query.mock.calls.find(c => operation(c[0]) === 'SubmissionsOfRelease')![0].variables).toEqual({ release: 'r1' })
        const head = w.find('[data-testid="submission-head-FDA_PREMARKET"]')
        expect(head.text()).toContain('FDA premarket')
        expect(head.find('[data-testid="submission-state"]').text()).toBe('Final (no confirmation record) - not sent')
        expect(head.text()).toContain('v2')
        expect(head.text()).toContain('Finalized on')
        expect(head.find('[data-testid="draft-start"]').exists()).toBe(true)
        expect(head.find('[data-testid="submission-cancel"]').exists()).toBe(true)
        w.unmount()
    })

    it('lists the versions newest first, the reason as text with its line breaks kept', async () => {
        const w = await mountPanel()
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        // FDAW-24 3.4: no expand column; the Version cell is the first, a button that picks the version
        const rows = table.findAll('tbody tr.n-data-table-tr')
            .filter((r: any) => /^v\d/.test(r.findAll('td')[0]?.text() ?? ''))
        expect(rows.map((r: any) => r.findAll('td')[0].text())).toEqual(['v2', 'v1'])
        const reason = table.find('[data-testid="submission-reason"]')
        expect(reason.text()).toContain('Updated <b>SBOM</b>')
        expect(reason.html()).toContain('&lt;b&gt;')
        expect(reason.find('b').exists()).toBe(false)
        expect(reason.attributes('style')).toContain('white-space: pre-wrap')
        w.unmount()
    })

    it('the newest version v2 is in the open: a download per generated part with a version, none for SKIPPED or no version recorded', async () => {
        const w = await mountPanel()
        const parts = w.find('[data-testid="submission-latest-FDA_PREMARKET"] [data-testid="submission-parts-FDA_PREMARKET-2"]')
        expect(parts.exists()).toBe(true)
        const buttons = parts.findAll('[data-testid="submission-download"]')
        expect(buttons).toHaveLength(1)
        expect(buttons[0].attributes('aria-label')).toBe('Download widget-sbom.cdx.json')
        expect(parts.findAll('[data-testid="submission-not-downloadable"]')).toHaveLength(1)
        expect(parts.find('[data-testid="submission-not-downloadable"]').attributes('title'))
            .toBe('not downloadable: no artifact version recorded')
        expect(parts.text()).toContain('Skipped: excluded by settings')
        await buttons[0].trigger('click')
        await flushPromises()
        expect(downloadArtifactBytes).toHaveBeenCalledWith(artifactDownloadUrl(A1, true, 1))
        expect(saveBlob.mock.calls[0][1]).toBe('widget-sbom.cdx.json')
        w.unmount()
    })

    // FDAW-4 (B13, T2), FDAW-24 3.4: the switcher replaced the chevrons; the Version cell of v1 shows v1's parts.
    it('the Version cell of v1 in the history shows v1\'s parts in the version block', async () => {
        const w = await mountPanel()
        expect(w.find('[data-testid="submission-parts-FDA_PREMARKET-1"]').exists()).toBe(false)
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        expect(table.find('.n-data-table-expand-trigger').exists()).toBe(false)
        const v1 = table.findAll('tbody tr').find((r: any) => r.findAll('td')[0]?.text() === 'v1')!
        await v1.find('[data-testid="submission-version-pick"]').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="submission-latest-FDA_PREMARKET"] [data-testid="submission-parts-FDA_PREMARKET-1"]').exists()).toBe(true)
        w.unmount()
    })

    it('downloads the manifest under the D7 name and shows its text as text', async () => {
        const w = await mountPanel()
        const download = w.findAll('[data-testid="submission-manifest-download"]')[0]
        await download.trigger('click')
        await flushPromises()
        expect(downloadArtifactBytes).toHaveBeenCalledWith(artifactDownloadUrl(M2, true, 1))
        expect(saveBlob.mock.calls[0][1]).toBe('submission-s1-v2-manifest.json')
        expect(w.find('[data-testid="submission-manifest"]').exists()).toBe(false)
        await w.findAll('[data-testid="submission-manifest-show"]')[0].trigger('click')
        await flushPromises()
        const pre = w.find('[data-testid="submission-manifest"]')
        expect(pre.text()).toContain('<script>alert(1)</script>')
        expect(pre.find('script').exists()).toBe(false)
        expect(pre.element.tagName).toBe('PRE')
        w.unmount()
    })

    it('shows the cancelled kind with its newest CANCEL act as text, offering Start draft and not Cancel', async () => {
        const w = await mountPanel()
        const head = w.find('[data-testid="submission-head-TEST_KIND"]')
        expect(head.find('[data-testid="submission-state"]').text()).toBe('Cancelled')
        expect(head.find('.submission-withdrawn').text())
            .toContain('Cancelled on ' + '2026-10-03 00:00 UTC' + ' by Bob <b>:')
        expect(head.find('.submission-withdrawn').find('b').exists()).toBe(false)
        expect(head.text()).not.toContain('older')
        const reason = head.find('[data-testid="submission-withdraw-reason"]')
        expect(reason.text()).toBe('Recalled <i>why</i>')
        expect(reason.find('i').exists()).toBe(false)
        expect(reason.attributes('style')).toContain('white-space: pre-wrap')
        expect(head.find('[data-testid="draft-start"]').exists()).toBe(true)
        expect(head.find('[data-testid="submission-cancel"]').exists()).toBe(false)
        w.unmount()
    })

    it('offers Cancel v2 on the FINAL head', async () => {
        const w = await mountPanel()
        const button = w.find('[data-testid="submission-head-FDA_PREMARKET"]').find('[data-testid="submission-cancel"]')
        expect(button.text()).toBe('Cancel v2')
        expect(button.attributes('title')).toBe('Marks v2 Cancelled. Nothing is sent to FDA or withdrawn there.')
        w.unmount()
    })

    it('a legacy cancelled head reads its withdrawal triple and says it was migrated', async () => {
        const legacy = { uuid: 's3', release: 'r1', kind: 'TEST_KIND', state: 'CANCELLED', latestVersion: 1,
            lastAct: { kind: 'CANCEL', actedAt: '2026-09-03T00:00:00Z', actorName: 'Ann' }, lastActDate: '2026-09-03T00:00:00Z', lastActBy: 'u1', legacyState: 'WITHDRAWN',
            withdrawnDate: '2026-09-03T00:00:00Z', withdrawReason: 'Old <i>reason</i>', acts: [],
            versions: [v(1, { submission: 's3', kind: 'TEST_KIND' })] }
        query.mockImplementation(async (opts: any) => {
            const d = draftReads(opts); if (d) return d
            switch (operation(opts)) {
            case 'PackageKinds': return { data: { packageKinds: [{ kind: 'TEST_KIND', parts: [] }] } }
            case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: [legacy] } }
            default: throw new Error('unexpected query ' + operation(opts))
            }
        })
        const w = await mountPanel()
        const head = w.find('[data-testid="submission-head-TEST_KIND"]')
        const date = '2026-09-03 00:00 UTC'
        expect(head.find('[data-testid="submission-state"]').text()).toBe('Cancelled (legacy: withdrawn ' + date + ')')
        expect(head.find('.submission-withdrawn').text()).toContain('Withdrawn on ' + date + ':')
        expect(head.find('[data-testid="submission-withdraw-reason"]').text()).toBe('Old <i>reason</i>')
        expect(head.find('[data-testid="submission-cancel"]').exists()).toBe(false)
        w.unmount()
    })

    it('a reader sees no action; an empty release says so', async () => {
        const reader = await mountPanel({ isWritable: false })
        for (const id of ['draft-start', 'submission-cancel']) {
            expect(reader.find(`[data-testid="${id}"]`).exists(), id).toBe(false)
        }
        reader.unmount()
        query.mockImplementation(async (opts: any) => draftReads(opts) ?? (operation(opts) === 'PackageKinds'
            ? { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }] } }
            : { data: { submissionsOfRelease: [] } }))
        const empty = await mountPanel({ lifecycle: 'DRAFT' })
        expect(empty.find('[data-testid="submissions-empty"]').text()).toBe('No submission of this release yet')
        const create = empty.find('[data-testid="draft-start"]')
        expect(create.attributes('disabled')).toBeDefined()
        expect(create.attributes('title')).toBe('The release must be Assembled or later')
        empty.unmount()
    })

    it('renders one row per kind the host passes, in that order, a failed catalog read changing nothing', async () => {
        query.mockImplementation(async (opts: any) => {
            const d = draftReads(opts); if (d) return d
            if (operation(opts) === 'SubmissionsOfRelease') return { data: { submissionsOfRelease: [] } }
            throw new Error('unexpected query ' + operation(opts))
        })
        const w = await mountPanel({ kinds: ['TEST_KIND', 'FDA_PREMARKET'] })
        const rows = w.findAll('.submission-kind').map((r: any) => r.attributes('data-testid'))
        expect(rows).toEqual(['submission-kind-TEST_KIND', 'submission-kind-FDA_PREMARKET'])
        expect(w.find('[data-testid="submissions-load-error"]').exists()).toBe(false)
        w.unmount()

        // A kind switched off for the component is not passed and gets no row.
        const one = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(one.findAll('.submission-kind').map((r: any) => r.attributes('data-testid'))).toEqual(['submission-kind-FDA_PREMARKET'])
        expect(one.find('[data-testid="submission-kind-TEST_KIND"]').exists()).toBe(false)
        one.unmount()
    })

    it('keeps a kind the release holds a submission of after the passed kinds; the catalog is read for its parts only', async () => {
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.findAll('.submission-kind').map((r: any) => r.attributes('data-testid')))
            .toEqual(['submission-kind-FDA_PREMARKET', 'submission-kind-TEST_KIND'])
        expect(query.mock.calls.some(c => operation(c[0]) === 'PackageKinds')).toBe(true)
        w.unmount()
    })

    it('without kinds from the host, reads the catalog for its rows', async () => {
        const w = await mountPanel()
        expect(query.mock.calls.some(c => operation(c[0]) === 'PackageKinds')).toBe(true)
        expect(w.findAll('.submission-kind')).toHaveLength(2)
        w.unmount()
    })

    describe('the assessment-narrative prompt', () => {
        const NARRATIVE_KINDS = [
            { kind: 'FDA_PREMARKET', parts: [{ part: 'AGGREGATE_SBOM', requirement: 'REQUIRED' }, { part: 'NARRATIVE', requirement: 'REQUIRED' }] },
            { kind: 'TEST_KIND', parts: [{ part: 'AGGREGATE_SBOM', requirement: 'REQUIRED' }, { part: 'NARRATIVE', requirement: 'OPTIONAL' }] },
        ]
        const ACTIVE = { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2, lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' },
            lastActDate: '2026-10-02T00:00:00Z', lastActBy: 'u1', versions: [v(1), v(2)] }

        function narrativeAnswers (heads: any[] = []) {
            query.mockImplementation(async (opts: any) => {
                const d = draftReads(opts); if (d) return d
                switch (operation(opts)) {
                case 'PackageKinds': return { data: { packageKinds: NARRATIVE_KINDS } }
                case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: heads } }
                default: throw new Error('unexpected query ' + operation(opts))
                }
            })
            mutate.mockImplementation(async (opts: any) => {
                switch (operation(opts)) {
                case 'updateReleaseNarrative':
                    return { data: { updateRelease: { uuid: 'r1', fdaAssessmentNarrative: opts.variables.release.fdaAssessmentNarrative || null } } }
                default: throw new Error('unexpected mutation ' + operation(opts))
                }
            })
            fire.mockResolvedValue({ isConfirmed: true, value: 'Updated narrative' })
        }

        const mutations = () => mutate.mock.calls.map(c => operation(c[0]))
        const ops = () => [...query.mock.calls.map(c => operation(c[0])), ...mutations()]

        async function openCreate (props: Record<string, any> = {}) {
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'], ...props })
            await w.find('[data-testid="draft-start"]').trigger('click')
            await flushPromises()
            return w
        }

        beforeEach(() => narrativeAnswers())

        it('Create of a kind with a REQUIRED NARRATIVE part opens the prompt first, nothing sent yet', async () => {
            const w = await openCreate({ orgNarrative: 'Org text' })
            expect(w.find('[data-testid="narrative-form"]').exists()).toBe(true)
            expect(w.find('[data-testid="narrative-choice"]').exists()).toBe(false)
            expect(w.find('[data-testid="narrative-text"]').exists()).toBe(true)
            expect(ops()).not.toContain('SubmissionsOfComponent')
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
            expect(mutate).not.toHaveBeenCalled()
            w.unmount()
        })

        it('a kind whose NARRATIVE part is not REQUIRED gets no prompt: Create goes straight to the preview', async () => {
            const w = await mountPanel({ kinds: ['TEST_KIND'], orgNarrative: 'Org text' })
            await w.find('[data-testid="draft-start"]').trigger('click')
            await flushPromises()
            expect(w.find('[data-testid="narrative-form"]').exists()).toBe(false)
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
            expect(mutations()).toEqual([])
            w.unmount()
        })

        it('preselects the override when the release has one, the text pre-filled with it', async () => {
            const w = await openCreate({ narrativeOverride: 'Release text', orgNarrative: 'Org text' })
            expect((w.find('[data-testid="narrative-text"] textarea').element as HTMLTextAreaElement).value).toBe('Release text')
            w.unmount()
        })

        it('starts from the organization default when there is no override, and cannot continue on it unchanged', async () => {
            const w = await openCreate({ narrativeOverride: '  ', orgNarrative: 'Org text' })
            const org = w.find('[data-testid="narrative-org-default"]')
            expect(org.element.tagName).toBe('DIV')
            expect(org.text()).toBe('Org text')
            expect(w.find('[data-testid="narrative-org-default"] textarea').exists()).toBe(false)
            expect((w.find('[data-testid="narrative-text"] textarea').element as HTMLTextAreaElement).value).toBe('Org text')
            // FDAW-16 3.9 text 14: the default unchanged is not a cover summary of this release.
            expect(w.find('[data-testid="narrative-confirm"]').attributes('disabled')).toBeDefined()
            expect(w.find('[data-testid="narrative-problem"]').text())
                .toBe("Write this release's own cover summary; the organization default is only a starting point")
            await w.find('[data-testid="narrative-text"] textarea').setValue('Org text, and more')
            await flushPromises()
            expect(w.find('[data-testid="narrative-confirm"]').attributes('disabled')).toBeUndefined()
            expect(w.find('[data-testid="narrative-problem"]').exists()).toBe(false)
            w.unmount()
        })

        it('without an organization default, says so, and the empty text cannot confirm until written', async () => {
            const w = await openCreate({ narrativeOverride: null, orgNarrative: '' })
            expect(w.find('[data-testid="narrative-no-org-default"]').text()).toBe('No organization default is set')
            // An empty narrative cannot confirm.
            expect(w.find('[data-testid="narrative-confirm"]').attributes('disabled')).toBeDefined()
            await w.find('[data-testid="narrative-text"] textarea').setValue('  Written here  ')
            await flushPromises()
            expect(w.find('[data-testid="narrative-confirm"]').attributes('disabled')).toBeUndefined()
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            expect(mutate.mock.calls[0][0].variables).toEqual({ release: { uuid: 'r1', org: 'o1', fdaAssessmentNarrative: 'Written here' } })
            expect(mutations()).toEqual(['updateReleaseNarrative'])
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
            w.unmount()
        })

        it('Write one with a changed text saves it, emits narrative-saved, then previews and creates', async () => {
            const w = await openCreate({ narrativeOverride: 'Release text', orgNarrative: 'Org text' })
            await w.find('[data-testid="narrative-text"] textarea').setValue('New release text')
            let resolveWrite!: () => void
            mutate.mockImplementationOnce((opts: any) => new Promise(resolve => {
                resolveWrite = () => resolve({ data: { updateRelease: { uuid: 'r1', fdaAssessmentNarrative: opts.variables.release.fdaAssessmentNarrative } } })
            }))
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            expect(mutate.mock.calls[0][0].variables).toEqual({ release: { uuid: 'r1', org: 'o1', fdaAssessmentNarrative: 'New release text' } })
            const order = ops()
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
            resolveWrite(); await flushPromises(); expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
            expect(mutations()).toEqual(['updateReleaseNarrative'])
            expect(order).toContain('updateReleaseNarrative')
            expect(w.findComponent(Panel).emitted('narrative-saved')).toEqual([['New release text']])
            expect(w.find('[data-testid="narrative-form"]').exists()).toBe(false)
            w.unmount()
        })

        it('Write one unchanged omits the write and goes on to the act', async () => {
            const w = await openCreate({ narrativeOverride: 'Release text', orgNarrative: 'Org text' })
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            expect(mutations()).toEqual([])
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
            expect(w.findComponent(Panel).emitted('narrative-saved')).toBeUndefined()
            w.unmount()
        })

        it('a failed narrative write shows the error in the prompt, which stays open, and submits nothing', async () => {
            const w = await openCreate({ narrativeOverride: 'Release text', orgNarrative: 'Org text' })
            mutate.mockRejectedValueOnce(new Error('fdaAssessmentNarrative must not exceed 8000 characters'))
            await w.find('[data-testid="narrative-text"] textarea').setValue('Changed')
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            expect(w.find('[data-testid="narrative-save-error"]').text()).toContain('fdaAssessmentNarrative must not exceed 8000 characters')
            expect(w.find('[data-testid="narrative-form"]').exists()).toBe(true)
            expect(mutations()).toEqual(['updateReleaseNarrative'])
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
            expect(ops()).not.toContain('SubmissionsOfComponent')
            expect(fire).not.toHaveBeenCalled()
            expect(w.findComponent(Panel).emitted('narrative-saved')).toBeUndefined()
            w.unmount()
        })

        it('Cancel closes the prompt and sends nothing', async () => {
            const w = await openCreate({ narrativeOverride: 'Release text', orgNarrative: 'Org text' })
            await w.find('[data-testid="narrative-cancel"]').trigger('click')
            await flushPromises()
            expect(w.find('[data-testid="narrative-form"]').exists()).toBe(false)
            expect(mutate).not.toHaveBeenCalled()
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
            expect(ops()).not.toContain('SubmissionsOfComponent')
            w.unmount()
        })

        it('Start draft over a FINAL head asks too, writes first, then the form shows with no category chosen', async () => {
            narrativeAnswers([ACTIVE])
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'], narrativeOverride: 'Release text', orgNarrative: 'Org text' })
            await w.find('[data-testid="draft-start"]').trigger('click')
            await flushPromises()
            expect(w.find('[data-testid="narrative-form"]').exists()).toBe(true)
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
            await w.find('[data-testid="narrative-text"] textarea').setValue('New release text')
            await flushPromises()
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            expect(mutations()).toEqual(['updateReleaseNarrative'])
            expect(mutate.mock.calls[0][0].variables.release.fdaAssessmentNarrative).toBe('New release text')
            expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
            const category = w.findAllComponents(NSelect).find((c: any) => c.attributes('data-testid') === 'draft-reason-category')!
            expect(category.props('value')).toBeNull()
            expect(w.find('[data-testid="draft-start-problem"]').text()).toBe('Choose a reason')
            w.unmount()
        })

        it('a second act after a write starts from the stored override before the host refreshes', async () => {
            narrativeAnswers([ACTIVE])
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'], narrativeOverride: null, orgNarrative: 'Org text' })
            await w.find('[data-testid="draft-start"]').trigger('click')
            await flushPromises()
            await w.find('[data-testid="narrative-text"] textarea').setValue('Own text')
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            await w.find('[data-testid="draft-start-cancel"]').trigger('click')
            await flushPromises()
            await w.find('[data-testid="draft-start"]').trigger('click')
            await flushPromises()
            expect((w.find('[data-testid="narrative-text"] textarea').element as HTMLTextAreaElement).value).toBe('Own text')
            w.unmount()
        })

        // FDAW-403: the organization default is text, and the dialog says what it writes
        const ORG_UUID = '3bef7cde-2edb-47cb-aa4e-94487c2cdced'

        it('the heading says read-only', async () => {
            const w = await openCreate({ orgNarrative: 'Org text' })
            expect(w.find('.narrative-heading').text()).toBe('Organization default (read-only)')
            w.unmount()
        })

        it('an org writer gets the settings link in a new tab', async () => {
            const w = await openCreate({ orgNarrative: 'Org text', canWriteOrg: true, orgUuid: ORG_UUID })
            const link = w.find('[data-testid="narrative-org-default-link"]')
            expect(link.attributes('href')).toBe('/orgSettings/' + ORG_UUID + '?tab=adminSettings&adminTab=regulatory#submission-labeling-text')
            expect(link.attributes('target')).toBe('_blank')
            expect(link.attributes('rel')).toBe('noopener')
            expect(w.find('[data-testid="narrative-org-default-where"]').text()).toBe('Change it in Organization Settings > Admin Settings > Regulatory.')
            w.unmount()
        })

        it('a member without org write gets the sentence, no link', async () => {
            const w = await openCreate({ orgNarrative: 'Org text', canWriteOrg: false, orgUuid: ORG_UUID })
            expect(w.find('[data-testid="narrative-org-default-link"]').exists()).toBe(false)
            expect(w.find('[data-testid="narrative-org-default-where"]').text()).toBe(ORG_NARRATIVE_WHERE_ADMIN)
            w.unmount()
        })

        it('no org default: still says where it is set', async () => {
            const w = await openCreate({ orgNarrative: '', canWriteOrg: true, orgUuid: ORG_UUID })
            expect(w.find('[data-testid="narrative-no-org-default"]').exists()).toBe(true)
            expect(w.find('[data-testid="narrative-org-default-link"]').exists()).toBe(true)
            w.unmount()
        })

        it('the release box says what saving writes', async () => {
            const w = await openCreate({ orgNarrative: 'Org text' })
            expect(w.find('[data-testid="narrative-release-scope"]').text()).toBe(NARRATIVE_RELEASE_SCOPE)
            await w.find('[data-testid="narrative-text"] textarea').setValue('Own text')
            await w.find('[data-testid="narrative-confirm"]').trigger('click')
            await flushPromises()
            expect(mutations()).toEqual(['updateReleaseNarrative'])
            w.unmount()
        })

        it('the default is text, not markup', async () => {
            const w = await openCreate({ orgNarrative: '<b>x</b>' })
            const org = w.find('[data-testid="narrative-org-default"]')
            expect(org.text()).toBe('<b>x</b>')
            expect(org.find('b').exists()).toBe(false)
            w.unmount()
        })
    })
})

// Task FDAW-4: the newest version in the open (B13, T2, T3) and the actors as names (B14, T4).
describe('ReleaseSubmissionsPanel: the newest version and the actors (FDAW-4)', () => {
    const U = 'd961c662-0000-4000-8000-000000000001'
    let heads: any[] = []

    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        heads = HEADS
        query.mockImplementation(async (opts: any) => {
            const d = draftReads(opts); if (d) return d
            switch (operation(opts)) {
            case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }] } }
            case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: heads } }
            default: throw new Error('unexpected query ' + operation(opts))
            }
        })
        mutate.mockImplementation(async (opts: any) => {
            switch (operation(opts)) {
            case 'FinalizeDraft': return { data: { finalizeDraft: { draft: null, submission: { uuid: 's1', state: 'FINAL', latestVersion: 1 },
                version: { version: 1 } } } }
            default: throw new Error('unexpected mutation ' + operation(opts))
            }
        })
        fire.mockResolvedValue({ isConfirmed: true, value: 'why' })
    })

    // FDAW-24 3.4 (F-5): the block is the selected version's now, its heading the switcher showing v2 (a head with no version states names the version alone)
    it('T2: the version block renders before the history, showing v2, with parts, downloads and the manifest; no expand column', async () => {
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const kind = w.find('[data-testid="submission-kind-FDA_PREMARKET"]')
        const latest = kind.find('[data-testid="submission-latest-FDA_PREMARKET"]')
        expect(latest.exists()).toBe(true)
        const html = kind.html()
        expect(html.indexOf('submission-latest-FDA_PREMARKET')).toBeLessThan(html.indexOf('submission-versions-FDA_PREMARKET'))
        expect(latest.find('[data-testid="submission-version-select-FDA_PREMARKET"]').text().trim()).toBe('v2')
        expect(latest.find('[data-testid="submission-parts-FDA_PREMARKET-2"]').exists()).toBe(true)
        expect(latest.findAll('[data-testid="submission-download"]')).toHaveLength(1)
        expect(latest.find('[data-testid="submission-manifest-download"]').exists()).toBe(true)
        expect(latest.find('[data-testid="submission-manifest-show"]').exists()).toBe(true)
        expect(kind.find('[data-testid="submission-versions-FDA_PREMARKET"] .n-data-table-expand-trigger').exists()).toBe(false)
        expect(kind.findAll('[data-testid="submission-versions-FDA_PREMARKET"] [data-testid^="submission-parts-FDA_PREMARKET"]')).toHaveLength(0)
        w.unmount()
    })

    it('T2: without a version at latestVersion, the block shows the highest version the head lists', async () => {
        heads = [{ ...HEADS[0], latestVersion: 7 }]
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.find('[data-testid="submission-version-select-FDA_PREMARKET"]').text().trim()).toBe('v2')
        w.unmount()
    })

    it('T3: after a Finalize the re-read shows the new version without a click', async () => {
        const built = { uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: null, state: 'EDITING',
            revision: 7, plannedVersion: 1, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' },
            reasonCategory: 'FIRST_VERSION', reasonText: null, replaces: null, job: { state: 'BUILT', attempt: 1 },
            build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [], diff: null }, confirmation: null,
            changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] }, readiness: { ruleSetVersion: '1', rows: [] } }
        let drafts: any[] = [built]
        heads = []
        query.mockImplementation(async (opts: any) => {
            if (operation(opts) === 'ReleaseDrafts') return { data: { release: { uuid: 'r1', drafts } } }
            const d = draftReads(opts); if (d) return d
            switch (operation(opts)) {
            case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }] } }
            case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: heads } }
            default: throw new Error('unexpected query ' + operation(opts))
            }
        })
        fire.mockResolvedValue({ isConfirmed: true, value: 1 })
        // FDAW-316: the mutation answers the version it wrote (the draft's planned version), which the page now follows
        let written = 1
        mutate.mockImplementation(async () => ({ data: { finalizeDraft: { draft: null,
            submission: { uuid: 's1', state: 'FINAL', latestVersion: written }, version: { version: written } } } }))
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.find('[data-testid="submission-latest-FDA_PREMARKET"]').exists()).toBe(false)
        heads = [{ ...HEADS[0], latestVersion: 1, versions: [v(1)] }]
        drafts = []
        await w.find('[data-testid="draft-finalize"]').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => operation(c[0]))).toEqual(['FinalizeDraft'])
        let latest = w.find('[data-testid="submission-latest-FDA_PREMARKET"]')
        expect(latest.find('[data-testid="submission-version-select-FDA_PREMARKET"]').text().trim()).toBe('v1')
        expect(latest.find('[data-testid="submission-parts-FDA_PREMARKET-1"]').exists()).toBe(true)
        drafts = [{ ...built, uuid: 'd2', submission: 's1', plannedVersion: 2 }]
        written = 2
        await (w.findComponent(Panel).vm as any).read()
        await flushPromises()
        heads = [{ ...HEADS[0], latestVersion: 2, versions: [v(1), v(2)] }]
        drafts = []
        await w.find('[data-testid="draft-finalize"]').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => operation(c[0]))).toEqual(['FinalizeDraft', 'FinalizeDraft'])
        latest = w.find('[data-testid="submission-latest-FDA_PREMARKET"]')
        expect(latest.find('[data-testid="submission-version-select-FDA_PREMARKET"]').text().trim()).toBe('v2')
        expect(latest.find('[data-testid="submission-parts-FDA_PREMARKET-2"]').exists()).toBe(true)
        w.unmount()
    })

    it('T4: the head line names the actor, the uuid only in the title; a version without a name reads removed user', async () => {
        heads = [{ ...HEADS[0], lastActBy: U, lastActByName: 'Ada Lovelace',
            versions: [v(1, { createdBy: U, createdByName: null }), { ...V2, createdBy: U, createdByName: 'Ada Lovelace' }] }]
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const head = w.find('[data-testid="submission-head-FDA_PREMARKET"]')
        expect(head.text().replace(/\s+/g, ' ')).toContain('by Ada Lovelace')
        const actor = head.find('[data-testid="submission-actor"]')
        expect(actor.text()).toBe('Ada Lovelace')
        expect(actor.attributes('title')).toBe(U)
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        const byCells = table.findAll('[data-testid="submission-actor"]')
        expect(byCells.map((c: any) => c.text())).toEqual(['Ada Lovelace', 'removed user'])
        expect(byCells.every((c: any) => c.attributes('title') === U)).toBe(true)
        expect(w.text()).not.toContain(U)
        w.unmount()
    })

    it('T4: the panel takes no userLabel prop any more', () => {
        expect(Object.keys((Panel as any).props ?? {})).not.toContain('userLabel')
    })
})

/** FDAW-78 row 15 (REQ-67): the release panel's Requirement and Settings cells in words, swept. */
describe('ReleaseSubmissionsPanel in words (FDAW-78 row 15)', () => {
    const HEAD = { uuid: 's9', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2, lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' },
        lastActDate: '2026-10-02T00:00:00Z', lastActBy: 'u1', versions: [
            v(1, { submission: 's9' }),
            v(2, { submission: 's9', settings: { row: 'row-1', revision: 0, source: 'COMPONENT' }, parts: [
                { part: 'NARRATIVE', requirement: 'REQUIRED', outcome: 'PRODUCED', artifact: A1, artifactVersion: '1',
                    fileName: 'narrative.txt', mediaType: 'text/plain', size: 5, sha256: 'd'.repeat(64) },
                { part: 'VEX', requirement: 'OPTIONAL', outcome: 'SKIPPED', skipReason: 'EXCLUDED_BY_SETTINGS', detail: null },
            ] }),
        ] }

    beforeEach(() => {
        query.mockReset()
        query.mockImplementation(async (opts: any) => {
            const d = draftReads(opts); if (d) return d
            switch (operation(opts)) {
            case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }] } }
            case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: [HEAD] } }
            default: throw new Error('unexpected query ' + operation(opts))
            }
        })
    })

    it('Required and Optional in the parts table, the settings in words, and the panel swept', async () => {
        const w = await mountPanel({ componentType: 'PRODUCT' })
        const parts = w.find('[data-testid="submission-parts-FDA_PREMARKET-2"]')
        const reqCells = parts.findAll('tbody tr').map((r: any) => r.findAll('td')[1].text())
        expect(reqCells).toEqual(['Required', 'Optional'])
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        const text = table.text()
        expect(text).toContain('This product\'s own settings, revision 0')
        expect(text).toContain('Built-in defaults')
        // the sweep reads the panel's text with the sha256 cells removed by their test id
        const root = w.find('[data-testid="submission-head-FDA_PREMARKET"]').element.closest('div')!.parentElement!.cloneNode(true) as HTMLElement
        root.querySelectorAll('[data-testid="submission-sha256"]').forEach(e => e.remove())
        const swept = root.textContent ?? ''
        expect(swept).toContain('Required')
        expect(swept).toContain('This product\'s own settings, revision 0')
        expectSwept(swept, 'release panel')
        w.unmount()
    })
})

// FDAW-39 row 51 (d) and row 53 (e): Share with customers on the package head.
describe('ReleaseSubmissionsPanel: Share with customers (FDAW-39 row 51 (d))', () => {
    const LIFECYCLE_TEXT = 'This release has not reached the lifecycle its TEA settings require.'
    const ENABLED = { publishing: 'ENABLED', canPublish: true, publication: null, refusal: null }
    const BLOCKED = { publishing: 'ENABLED', canPublish: false, publication: null, refusal: 'LIFECYCLE_TOO_LOW',
        refusalMessage: 'Release Pump 1.2.0 is ASSEMBLED; the TEA profile\'s minimum lifecycle is GENERAL_AVAILABILITY' }
    const fdaHead = { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2, lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' },
        lastActDate: '2026-10-02T00:00:00Z', lastActBy: 'u1',
        versions: [v(1), v(2, { sbomProfile: { name: 'fda', row: null, revision: 0, source: 'DEFAULT' } })] }
    const testHead = (state: string, changes: Record<string, any> = {}) => ({ uuid: 's2', release: 'r1', kind: 'TEST_KIND', state,
        latestVersion: 1, lastAct: { kind: 'FINALIZE', actedAt: '2026-10-03T00:00:00Z', actorName: 'Ann' }, lastActDate: '2026-10-03T00:00:00Z', lastActBy: 'u1', legacyState: null,
        versions: [v(1, { submission: 's2', kind: 'TEST_KIND' })], ...changes })
    let heads: any[] = []
    const shareIn = (w: any, kind: string) => w.find(`[data-testid="submission-head-${kind}"] [data-testid="submission-share"]`)
    const panel = (w: any) => w.findComponent(Panel)

    beforeEach(() => {
        query.mockReset()
        fire.mockReset()
        heads = [fdaHead, testHead('SENT')]
        query.mockImplementation(async (opts: any) => {
            const d = draftReads(opts); if (d) return d
            switch (operation(opts)) {
            case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }, { kind: 'TEST_KIND', parts: [] }] } }
            case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: heads } }
            default: throw new Error('unexpected query ' + operation(opts))
            }
        })
    })

    it('the button on a Final head, last in its actions, enabled with no title', async () => {
        const w = await mountPanel({ teaView: ENABLED })
        const b = shareIn(w, 'FDA_PREMARKET')
        expect(b.exists()).toBe(true)
        expect(b.text()).toBe('Share with customers')
        expect((b.element as HTMLButtonElement).disabled).toBe(false)
        expect(b.attributes('title') ?? '').toBe('')
        const actions = w.find('[data-testid="submission-head-FDA_PREMARKET"] .submission-actions')
        expect(actions.findAll('button[data-testid]').map((e: any) => e.attributes('data-testid')))
            .toEqual(['draft-start', 'submission-record-sent', 'submission-cancel', 'submission-share'])
        w.unmount()
    })

    it('Sent and Amended heads have it; Superseded, Withdrawn and Cancelled do not, while the Final head keeps its own', async () => {
        for (const [state, has] of [['SENT', true], ['AMENDED', true], ['SUPERSEDED', false], ['WITHDRAWN', false], ['CANCELLED', false]] as const) {
            heads = [fdaHead, testHead(state)]
            const w = await mountPanel({ teaView: ENABLED })
            expect(shareIn(w, 'TEST_KIND').exists(), state).toBe(has)
            expect(shareIn(w, 'FDA_PREMARKET').exists(), state).toBe(true)
            w.unmount()
        }
        heads = [fdaHead]
        const none = await mountPanel({ teaView: ENABLED })
        expect(none.find('[data-testid="submission-head-TEST_KIND"]').exists()).toBe(true)
        expect(shareIn(none, 'TEST_KIND').exists()).toBe(false)
        expect(shareIn(none, 'FDA_PREMARKET').exists()).toBe(true)
        none.unmount()
    })

    it('no button without a view, with publishing off, or for a reader; the head still renders', async () => {
        for (const props of [{ teaView: null }, { teaView: { ...ENABLED, publishing: 'DISABLED' } }, { teaView: ENABLED, isWritable: false }]) {
            const w = await mountPanel(props)
            expect(w.find('[data-testid="submission-share"]').exists(), JSON.stringify(props)).toBe(false)
            expect(w.find('[data-testid="submission-head-FDA_PREMARKET"] [data-testid="submission-state"]').text())
                .toBe('Final (no confirmation record) - not sent')
            w.unmount()
        }
    })

    it('disabled with the refusal in words when nothing is published and it cannot be; enabled with a publication; disabled while an act runs', async () => {
        const blocked = await mountPanel({ teaView: BLOCKED })
        const b = shareIn(blocked, 'FDA_PREMARKET')
        expect((b.element as HTMLButtonElement).disabled).toBe(true)
        expect(b.attributes('title')).toBe(LIFECYCLE_TEXT)
        blocked.unmount()

        const published = await mountPanel({ teaView: { ...ENABLED, canPublish: false, publication: { state: 'PUBLISHED' },
            refusal: 'ALREADY_PUBLISHED' } })
        expect((shareIn(published, 'FDA_PREMARKET').element as HTMLButtonElement).disabled).toBe(false)
        published.unmount()

        const acting = await mountPanel({ teaView: ENABLED, teaActing: true })
        expect((shareIn(acting, 'FDA_PREMARKET').element as HTMLButtonElement).disabled).toBe(true)
        acting.unmount()
    })

    it('a click emits share once with the head\'s kind, version, state and package profile; a disabled one emits nothing', async () => {
        const w = await mountPanel({ teaView: ENABLED })
        await shareIn(w, 'FDA_PREMARKET').trigger('click')
        expect(panel(w).emitted('share')).toEqual([[{ kind: 'FDA_PREMARKET', latestVersion: 2, state: 'FINAL', profileName: 'fda' }]])
        await shareIn(w, 'TEST_KIND').trigger('click')
        expect(panel(w).emitted('share')![1]).toEqual([{ kind: 'TEST_KIND', latestVersion: 1, state: 'SENT', profileName: 'default' }])
        w.unmount()

        heads = [fdaHead, testHead('SENT', { versions: [v(1, { submission: 's2', kind: 'TEST_KIND', sbomProfile: null })] })]
        const noProfile = await mountPanel({ teaView: ENABLED })
        await shareIn(noProfile, 'TEST_KIND').trigger('click')
        expect(panel(noProfile).emitted('share')).toEqual([[{ kind: 'TEST_KIND', latestVersion: 1, state: 'SENT', profileName: null }]])
        noProfile.unmount()

        const blocked = await mountPanel({ teaView: BLOCKED })
        await shareIn(blocked, 'FDA_PREMARKET').trigger('click')
        expect(panel(blocked).emitted('share')).toBeUndefined()
        blocked.unmount()
    })

    it('row 53 (e): the panel with the share button and its title swept, with the refusalMessage\'s words as the positive control', async () => {
        expect(BLOCKED.refusalMessage).toMatch(/\b[A-Z][A-Z0-9]+(_[A-Z0-9]+)+\b/)
        const w = await mountPanel({ teaView: BLOCKED })
        const b = shareIn(w, 'FDA_PREMARKET')
        expect(b.exists()).toBe(true)
        const root = w.find('[data-testid="submission-head-FDA_PREMARKET"]').element.closest('div')!.parentElement!.cloneNode(true) as HTMLElement
        root.querySelectorAll('[data-testid="submission-sha256"]').forEach(e => e.remove())
        const swept = (root.textContent ?? '') + ' ' + (b.attributes('title') ?? '')
        expect(swept).toContain('Share with customers')
        expect(swept).toContain(LIFECYCLE_TEXT)
        expectSwept(swept, 'release panel with share')
        w.unmount()
    })
})

// FDAW-32 (architecture-2 section 4): the draft of a kind's next version on the release's Regulatory tab.
const { default: submissionQueries } = await import('@/utils/submissionQueries')
const U1 = A1
const D: any = { uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: null, state: 'EDITING',
    revision: 7, plannedVersion: 2, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' },
    reasonCategory: 'CORRECTION', reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [
        { part: 'AGGREGATE_SBOM', artifact: U1, sha256: 'a'.repeat(64), sizeBytes: 10, documentVersion: 3 },
        { part: 'VDR', artifact: 'not-a-uuid', sha256: null, sizeBytes: null, documentVersion: null }], diff: null },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] }, readiness: { ruleSetVersion: '1', rows: [] } }
const DH = { ...D, submission: 's1', plannedVersion: 3 }
const AWAIT = { state: 'AWAITING_CONFIRMATION', confirmation: { actor: 'u1', actorName: 'Ann', capacity: 'AUTHOR',
    confirmedAt: '2026-11-13T06:09:10Z' } }
const FINAL_S1 = { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2,
    lastAct: { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann' }, lastActDate: '2026-10-02T00:00:00Z',
    lastActBy: 'u1', versions: [v(1), v(2)] }
const TEA_ENABLED = { publishing: 'ENABLED', canPublish: true, publication: null, refusal: null }
const DRAFTS = (d: any) => ({ data: { release: { uuid: 'r1', drafts: [d] } } })
const SETTING = (val: any) => ({ data: { organizations: [{ uuid: 'o1', settings: { submissionSecondConfirmer: val } }] } })
const FIVE = ['draft-rebuild', 'draft-discard', 'draft-confirm', 'draft-return', 'draft-finalize']
const T16 = 'Rebuild first'
const T29 = 'The second confirmation must come from a different person than the first; ask another member to finalize'
const LIFE = 'The release must be Assembled or later'
const PLAN = (p: number, l: number) => 'This draft was planned as version ' + p + ', but the package already has version ' + l
    + '; discard this draft and start a new one'
const T32 = 'The second-confirmer setting could not be read; this page reads it again every 30 seconds'
const T17_BASE = 'Writes v2 of the FDA premarket submission of widget 1.0.0 from the build of 2026-11-13 06:07 UTC. Nothing is generated '
    + 'again, and a Final version cannot be changed.'

// Each answer by operation name: a value, a function of the options, or an Error (rejected); the rest through draftReads.
let replies: Record<string, any> = {}
function install (map: Record<string, any>) {
    replies = { PackageKinds: { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }, { kind: 'TEST_KIND', parts: [] }] } },
        SubmissionsOfRelease: { data: { submissionsOfRelease: [] } }, ...map }
    query.mockImplementation(async (opts: any) => {
        const op = operation(opts)
        if (op in replies) {
            const r = typeof replies[op] === 'function' ? replies[op](opts) : replies[op]
            if (r instanceof Error || (r && r.errors)) throw r
            return r
        }
        const d = draftReads(opts); if (d) return d
        throw new Error('unexpected query ' + op)
    })
}
const opsOf = (calls: any[]) => calls.map(c => operation(c[0]))
const callsOf = (name: string) => query.mock.calls.filter(c => operation(c[0]) === name).map(c => c[0])
const draftButtonIds = (w: any) => w.findAll('[data-testid="draft-card"] button[data-testid]')
    .map((b: any) => b.attributes('data-testid')).filter((id: string) => FIVE.includes(id))
const button = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const isDisabled = (w: any, id: string) => (button(w, id).element as HTMLButtonElement).disabled
const titleOf = (w: any, id: string) => button(w, id).attributes('title') ?? ''
const selectOf = (w: any, id: string) => w.findAllComponents(NSelect).find((c: any) => c.attributes('data-testid') === id)

function resetMocks () {
    query.mockReset()
    mutate.mockReset()
    fire.mockReset()
    mutate.mockImplementation(async (opts: any) => {
        const field = (opts.mutation.definitions[0].selectionSet.selections[0].name.value)
        return { data: { [field]: { draft: { uuid: 'd9', state: 'EDITING', revision: 1 }, submission: null, version: { version: 2 } } } }
    })
}

describe('ReleaseSubmissionsPanel: the draft (FDAW-32 row 6)', () => {
    beforeEach(() => {
        resetMocks()
        install({})
    })

    it('(a) reads the drafts and the setting with no-cache; a failed drafts read is the load error, a failed setting read is not', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const w = await mountPanel()
        expect(opsOf(query.mock.calls).sort()).toEqual(['DraftActivityOfRelease', 'OrgSecondConfirmer', 'PackageKinds', 'ReleaseDrafts',
            'SubmissionsOfRelease'])
        expect(callsOf('ReleaseDrafts')[0].variables).toEqual({ releaseID: 'r1', orgID: 'o1' })
        expect(query.mock.calls.every(c => c[0].fetchPolicy === 'no-cache')).toBe(true)
        w.unmount()

        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } }, ReleaseDrafts: new Error('drafts down') })
        const failed = await mountPanel()
        expect(failed.find('[data-testid="submissions-load-error"]').exists()).toBe(true)
        failed.unmount()

        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } }, OrgSecondConfirmer: new Error('setting down') })
        const noSetting = await mountPanel()
        expect(noSetting.find('[data-testid="submissions-load-error"]').exists()).toBe(false)
        expect(noSetting.find('[data-testid="submission-head-FDA_PREMARKET"] [data-testid="submission-state"]').exists()).toBe(true)
        noSetting.unmount()

        install({ ReleaseDrafts: DRAFTS(D), OrgSecondConfirmer: new Error('setting down') })
        const unread = await mountPanel()
        expect(draftButtonIds(unread)).toEqual(['draft-rebuild', 'draft-discard', 'draft-finalize'])
        expect(unread.find('[data-testid="draft-setting-unread"]').text()).toBe(T32)
        unread.unmount()

        install({ ReleaseDrafts: DRAFTS(D), OrgSecondConfirmer: SETTING(false) })
        const read = await mountPanel()
        expect(read.find('[data-testid="draft-setting-unread"]').exists()).toBe(false)
        read.unmount()

        install({ ReleaseDrafts: DRAFTS(D),
            OrgSecondConfirmer: { data: { organizations: [{ uuid: 'o2', settings: { submissionSecondConfirmer: true } }] } } })
        const other = await mountPanel()
        expect(draftButtonIds(other)).toEqual(['draft-rebuild', 'draft-discard', 'draft-finalize'])
        expect(other.find('[data-testid="draft-setting-unread"]').text()).toBe(T32)
        other.unmount()
    })

    it('(b) no head, no draft: Start draft alone, and none of the one-click buttons; below Assembled it is disabled with the reason', async () => {
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const actions = w.find('[data-testid="submission-kind-FDA_PREMARKET"] .submission-actions')
        expect(actions.findAll('button[data-testid]').map((b: any) => b.attributes('data-testid'))).toEqual(['draft-start'])
        for (const id of ['submission-create', 'submission-resubmit', 'submission-withdraw']) {
            expect(w.find(`[data-testid="${id}"]`).exists(), id).toBe(false)
        }
        w.unmount()
        const low = await mountPanel({ kinds: ['FDA_PREMARKET'], lifecycle: 'DRAFT' })
        expect(isDisabled(low, 'draft-start')).toBe(true)
        expect(titleOf(low, 'draft-start')).toBe(LIFE)
        low.unmount()
    })

    it('(c) the head actions with and without a draft; a reader sees the card without actions', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const ids = (w: any) => w.findAll('[data-testid="submission-kind-FDA_PREMARKET"] .submission-actions button[data-testid]')
            .map((b: any) => b.attributes('data-testid'))
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], teaView: TEA_ENABLED })
        expect(ids(w)).toEqual(['draft-start', 'submission-record-sent', 'submission-cancel', 'submission-share'])
        w.unmount()

        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } }, ReleaseDrafts: DRAFTS(DH) })
        const withDraft = await mountPanel({ kinds: ['FDA_PREMARKET'], teaView: TEA_ENABLED })
        expect(ids(withDraft)).toEqual(['submission-record-sent', 'submission-cancel', 'submission-share'])
        expect(withDraft.findAll('[data-testid="draft-card"]')).toHaveLength(1)
        withDraft.unmount()

        install({ ReleaseDrafts: DRAFTS(D), OrgSecondConfirmer: new Error('setting down') })
        const reader = await mountPanel({ kinds: ['FDA_PREMARKET'], isWritable: false })
        expect(reader.find('.submission-actions').exists()).toBe(false)
        expect(reader.find('[data-testid="draft-card"]').exists()).toBe(true)
        expect(draftButtonIds(reader)).toEqual([])
        expect(reader.find('[data-testid="draft-setting-unread"]').exists()).toBe(false)
        reader.unmount()
    })

    it('(d) a draft of a kind the host did not pass and with no head renders its kind block with the card', async () => {
        install({ ReleaseDrafts: DRAFTS(D) })
        const w = await mountPanel({ kinds: ['TEST_KIND'] })
        expect(w.find('[data-testid="submission-kind-FDA_PREMARKET"] [data-testid="draft-card"]').exists()).toBe(true)
        w.unmount()
    })

    it('(e) without a head: the Start form with First version alone, then StartDraft and RebuildDraft', async () => {
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'draft-start').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
        expect(mutate.mock.calls).toEqual([])
        // FDAW-403: no head, nothing to choose: the reason is text with a note, not a greyed select
        expect(selectOf(w, 'draft-reason-category')).toBeUndefined()
        expect(w.find('[data-testid="draft-reason-category-value"]').text()).toBe('First version')
        expect(w.find('[data-testid="draft-reason-category-fixed"]').text()).toBe('First version' + REASON_FIXED_START_NOTE)
        expect(callsOf('SubmissionsOfComponent').map(c => c.variables)).toEqual([{ component: 'c1', kind: 'FDA_PREMARKET', state: null }])
        await button(w, 'draft-start-confirm').trigger('click')
        await flushPromises()
        expect(opsOf(mutate.mock.calls)).toEqual(['StartDraft', 'RebuildDraft'])
        expect(mutate.mock.calls[0][0].variables).toEqual({ release: 'r1', kind: 'FDA_PREMARKET', reasonCategory: 'FIRST_VERSION',
            reasonText: null, replacesSubmission: null, replacesVersion: null })
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
        w.unmount()
    })

    it('(f) with a FINAL head: three reasons, a required reason text, and the replaced version sent', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } },
            SubmissionsOfComponent: { data: { submissionsOfComponent: [{ uuid: 's3', release: 'r3',
                releaseVersion: '<img src=x onerror="window.__hit=1"><b>b</b>',
                versionStates: [{ version: 1, state: 'SENT' }, { version: 2, state: 'FINAL' }] }] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'draft-start').trigger('click')
        await flushPromises()
        const category = selectOf(w, 'draft-reason-category')!
        expect(category.props('options').map((o: any) => o.value)).toEqual(['FDA_REQUEST_RESPONSE', 'CORRECTION', 'OTHER'])
        expect(category.props('value')).toBeNull()
        expect(w.find('[data-testid="draft-start-problem"]').text()).toBe('Choose a reason')
        expect(isDisabled(w, 'draft-start-confirm')).toBe(true)
        category.vm.$emit('update:value', 'CORRECTION')
        await flushPromises()
        expect(w.find('[data-testid="draft-start-problem"]').text()).toBe('A reason is required')
        await w.find('[data-testid="draft-reason-text"] textarea').setValue('fix')
        await flushPromises()
        expect(w.find('[data-testid="draft-start-problem"]').exists()).toBe(false)
        expect(isDisabled(w, 'draft-start-confirm')).toBe(false)
        selectOf(w, 'draft-replaces')!.vm.$emit('update:value', 's3:2')
        await flushPromises()
        await button(w, 'draft-start-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ release: 'r1', kind: 'FDA_PREMARKET', reasonCategory: 'CORRECTION',
            reasonText: 'fix', replacesSubmission: 's3', replacesVersion: 2 })
        w.unmount()
    })

    it('(g) the replaceable versions could not be read: no select, text 13, and Start still sent without one', async () => {
        install({ SubmissionsOfComponent: new Error('heads down') })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'draft-start').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="draft-replaces"]').exists()).toBe(false)
        expect(w.find('[data-testid="draft-replaces-error"]').text())
            .toBe('The versions that can be replaced could not be read; the draft can be started without one')
        await button(w, 'draft-start-confirm').trigger('click')
        await flushPromises()
        expect(opsOf(mutate.mock.calls)[0]).toBe('StartDraft')
        expect(mutate.mock.calls[0][0].variables.replacesSubmission).toBeNull()
        expect(mutate.mock.calls[0][0].variables.replacesVersion).toBeNull()
        w.unmount()
    })

    it('(h) a refused Start keeps the form and its text, sends nothing further and shows the server\'s sentence', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const refusal = 'Release widget 1.0.0: A draft already exists for this release and kind'
        mutate.mockImplementation(async () => { throw { errors: [{ message: refusal }] } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'draft-start').trigger('click')
        await flushPromises()
        selectOf(w, 'draft-reason-category')!.vm.$emit('update:value', 'CORRECTION')
        await w.find('[data-testid="draft-reason-text"] textarea').setValue('fix')
        await flushPromises()
        await button(w, 'draft-start-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toHaveLength(1)
        expect(fire.mock.calls).toEqual([[{ titleText: 'Not done', text: refusal, icon: 'warning' }]])
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
        expect((w.find('[data-testid="draft-reason-text"] textarea').element as HTMLTextAreaElement).value).toBe('fix')
        w.unmount()
    })

    it('(i) a kind with a REQUIRED NARRATIVE part: the prompt first, its write, then the form; no StartDraft', async () => {
        install({ PackageKinds: { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [{ part: 'NARRATIVE', requirement: 'REQUIRED' }] }] } } })
        mutate.mockImplementation(async (opts: any) => ({ data: { updateRelease: { uuid: 'r1',
            fdaAssessmentNarrative: opts.variables.release.fdaAssessmentNarrative } } }))
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], narrativeOverride: 'Release text', orgNarrative: 'Org text' })
        await button(w, 'draft-start').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="narrative-prompt"]').exists()).toBe(true)
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
        expect(mutate.mock.calls).toEqual([])
        await w.find('[data-testid="narrative-text"] textarea').setValue('Changed text')
        await button(w, 'narrative-confirm').trigger('click')
        await flushPromises()
        expect(opsOf(mutate.mock.calls)).toEqual(['updateReleaseNarrative'])
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
        expect(opsOf(mutate.mock.calls)).not.toContain('StartDraft')
        w.unmount()
    })

    it('(j) the last act from lastAct, the state from the newest version\'s confirmations, and one record line per confirmation', async () => {
        const confirmed = { ...FINAL_S1, versions: [v(1), v(2, { confirmations: [
            { actor: 'u1', actorName: 'Ann', capacity: 'AUTHOR', confirmedAt: '2026-11-13T06:07:59.999Z' },
            { actor: 'u2', actorName: 'Bo', capacity: 'REVIEWER', confirmedAt: '2026-11-13T06:09:10Z' }] })] }
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [confirmed] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const head = w.find('[data-testid="submission-head-FDA_PREMARKET"]')
        expect(head.text()).toContain('Finalized on')
        expect(head.find('[data-testid="submission-state"]').text()).toBe('Final - not sent')
        const lines = () => w.findAll('[data-testid="submission-latest-FDA_PREMARKET"] [data-testid="submission-confirmation"]')
            .map((e: any) => e.text())
        expect(lines()).toEqual(['Reviewed and confirmed ready for submission by Ann on 2026-11-13 06:07 UTC',
            'Reviewed and confirmed ready for submission by Bo on 2026-11-13 06:09 UTC'])
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        const v1 = table.findAll('tbody tr').find((r: any) => r.findAll('td')[0]?.text() === 'v1')!
        await v1.find('[data-testid="submission-version-pick"]').trigger('click')
        await flushPromises()
        // FDAW-24 3.4: v1 replaces v2 in the version block; v1 has no confirmation
        expect(w.find('[data-testid="submission-parts-FDA_PREMARKET-1"]').exists()).toBe(true)
        expect(w.findAll('[data-testid="submission-confirmation"]')).toHaveLength(0)
        w.unmount()

        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [{ ...FINAL_S1, lastAct: null }] } } })
        const old = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(old.find('[data-testid="submission-head-FDA_PREMARKET"]').text()).toContain('Last act on')
        old.unmount()
    })

    it('(j2) FDAW-367: the head line names the version of a last act that is not the latest', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [{ ...FINAL_S1,
            latestVersion: 2, lastAct: { kind: 'WITHDRAW', actedAt: '2026-12-18T10:46:22.123Z', actorName: 'Ann' }, lastActDate: '2026-12-18T10:46:22.123Z', lastActByName: 'Ann',
            acts: [ { kind: 'RECORD_SENT', cause: 'USER', version: 1, actedAt: '2026-11-15T09:00:00Z' }, { kind: 'FINALIZE', cause: 'USER', version: 2, actedAt: '2026-12-01T09:00:00Z' }, { kind: 'WITHDRAW', cause: 'USER', version: 1, actedAt: '2026-12-18T10:46:22.123Z' } ] }] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const text = w.find('[data-testid="submission-head-FDA_PREMARKET"]').text()
        expect(text).toContain('Withdrawn (v1) on ' + submissionDateText('2026-12-18T10:46:22.123Z'))
        expect(text).not.toContain('v2 Withdrawn')
        w.unmount()
    })

    it('(k) Cancel sends cancelSubmission with the reason; dismissed, nothing', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        fire.mockResolvedValue({ isConfirmed: true, value: 'why' })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-cancel').trigger('click')
        await flushPromises()
        expect(opsOf(mutate.mock.calls)).toEqual(['CancelSubmission'])
        expect(mutate.mock.calls.map(c => c[0].variables)).toEqual([{ submission: 's1', reason: 'why' }])
        mutate.mockClear()
        fire.mockReset()
        fire.mockResolvedValue({ isConfirmed: false })
        await button(w, 'submission-cancel').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([])
        w.unmount()
    })

    it('(k2) Cancel: the head changed after the page was read, nothing is sent and the page reloads', async () => {
        let reads = 0
        install({ SubmissionsOfRelease: () => ({ data: { submissionsOfRelease: [reads++ === 0 ? FINAL_S1 : { ...FINAL_S1, latestVersion: 3 }] } }) })
        fire.mockResolvedValue({ isConfirmed: true, value: 'why' })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-cancel').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([])
        expect(fire.mock.calls[fire.mock.calls.length - 1][0]).toEqual({ titleText: 'Not done', text: SUBMISSION_CANCEL_CHANGED_TEXT, icon: 'warning' })
        expect(button(w, 'submission-cancel').text()).toBe('Cancel v3')
        w.unmount()
    })

    it('(l) Finalize sends the revision of the card clicked; Rebuild sends the draft with no dialog', async () => {
        let held: any = D
        install({ ReleaseDrafts: () => DRAFTS(held) })
        fire.mockResolvedValue({ isConfirmed: true, value: 1 })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        held = { ...D, revision: 9 }
        await button(w, 'draft-finalize').trigger('click')
        await flushPromises()
        const finalizes = () => mutate.mock.calls.filter(c => operation(c[0]) === 'FinalizeDraft').map(c => c[0].variables)
        expect(finalizes()).toEqual([{ draft: 'd1', expectedRevision: 7 }])
        await button(w, 'draft-finalize').trigger('click')
        await flushPromises()
        expect(finalizes()).toEqual([{ draft: 'd1', expectedRevision: 7 }, { draft: 'd1', expectedRevision: 9 }])
        mutate.mockClear()
        fire.mockReset()
        await button(w, 'draft-rebuild').trigger('click')
        await flushPromises()
        expect(opsOf(mutate.mock.calls)).toEqual(['RebuildDraft'])
        expect(mutate.mock.calls[0][0].variables).toEqual({ draft: 'd1' })
        expect(fire).not.toHaveBeenCalled()
        w.unmount()
    })

    it('(m) the panel hands the card the user, the lifecycle, the head and the setting', async () => {
        install({ ReleaseDrafts: DRAFTS({ ...D, ...AWAIT }), OrgSecondConfirmer: SETTING(true) })
        const u1 = await mountPanel({ kinds: ['FDA_PREMARKET'], currentUser: 'u1' })
        expect(isDisabled(u1, 'draft-finalize')).toBe(true)
        expect(titleOf(u1, 'draft-finalize')).toBe(T29)
        u1.unmount()
        const u2 = await mountPanel({ kinds: ['FDA_PREMARKET'], currentUser: 'u2' })
        expect(isDisabled(u2, 'draft-finalize')).toBe(false)
        expect(titleOf(u2, 'draft-finalize')).toBe('')
        u2.unmount()
        const nobody = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(isDisabled(nobody, 'draft-finalize')).toBe(false)
        nobody.unmount()

        install({ ReleaseDrafts: DRAFTS(D) })
        const low = await mountPanel({ kinds: ['FDA_PREMARKET'], lifecycle: 'DRAFT' })
        expect(isDisabled(low, 'draft-finalize')).toBe(true)
        expect(titleOf(low, 'draft-finalize')).toBe(LIFE)
        low.unmount()

        install({ ReleaseDrafts: DRAFTS(D), SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const stale = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(isDisabled(stale, 'draft-finalize')).toBe(true)
        expect(titleOf(stale, 'draft-finalize')).toBe(PLAN(2, 2))
        stale.unmount()

        install({ ReleaseDrafts: DRAFTS(DH), SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const next = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(isDisabled(next, 'draft-finalize')).toBe(false)
        next.unmount()
    })

    it('(n) the setting the panel holds words the Finalize dialog', async () => {
        const ending = (setting: any) => {
            install({ ReleaseDrafts: DRAFTS({ ...D, ...AWAIT }), OrgSecondConfirmer: setting })
        }
        const cases: [any, string][] = [
            [SETTING(true), ' The confirmation by Ann is recorded first, then yours.'],
            [SETTING(false), ' The organization no longer requires a second confirmer: the confirmation by Ann will not be recorded, and you are recorded alone.'],
            [new Error('setting down'), ' The second-confirmer setting could not be read: whether the confirmation by Ann is recorded follows the setting as it is now.'],
        ]
        for (const [setting, tail] of cases) {
            ending(setting)
            fire.mockReset()
            fire.mockResolvedValue({ isConfirmed: false })
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'], currentUser: 'u2' })
            await button(w, 'draft-finalize').trigger('click')
            await flushPromises()
            expect(fire.mock.calls).toHaveLength(1)
            expect(fire.mock.calls[0][0].text).toBe(T17_BASE + tail)
            expect(mutate.mock.calls).toEqual([])
            w.unmount()
        }
    })
})

// FDAW-16 architecture round 3, section 4 row 21 (the edit cell, part 5) and 3.8: the card's verbs through the
// panel. Edit cover summary opens the panel's prompt for the act `edit`, which saves and closes without the Start
// form; every other verb goes up to the release page as fix. The control for the act `start` is the cell
// `Write one with a changed text saves it, emits narrative-saved, then previews and creates` above.
describe('ReleaseSubmissionsPanel: the readiness verbs (FDAW-16 row 21, 3.8)', () => {
    const COVER = { rule: 'COVER_SUMMARY', severity: 'MUST_FIX', outcome: 'FAIL', count: 1, justified: null,
        text: 'Cover summary is the organization default, unchanged; write one for this release', verb: 'EDIT_COVER_SUMMARY' }
    const SUPPLIER = { rule: 'SBOM_SUPPLIER', severity: 'MUST_FIX', outcome: 'FAIL', count: 5, justified: null,
        text: 'Supplier name: 5 of 10 not met', verb: 'ADD_SUPPLIERS' }
    const withRows = (...rows: any[]) => ({ ...D, readiness: { ruleSetVersion: '1', rows } })

    beforeEach(() => {
        resetMocks()
        install({ PackageKinds: { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [{ part: 'NARRATIVE', requirement: 'REQUIRED' }] }] } },
            ReleaseDrafts: DRAFTS(withRows(COVER, SUPPLIER)) })
        mutate.mockImplementation(async (opts: any) => ({ data: { updateRelease: { uuid: 'r1',
            fdaAssessmentNarrative: opts.variables.release.fdaAssessmentNarrative } } }))
    })

    it('Edit cover summary opens the prompt for edit; a save closes it, the Start form does not open, and the drafts are read again', async () => {
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], orgNarrative: 'Org text', canWriteOrg: false })
        const cover = w.findAll('[data-testid="draft-readiness-verb"]').find((b: any) => b.text() === 'Edit cover summary')
        expect((cover!.element as HTMLButtonElement).disabled).toBe(false)
        await cover!.trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="narrative-form"]').exists()).toBe(true)
        expect((w.find('[data-testid="narrative-text"] textarea').element as HTMLTextAreaElement).value).toBe('Org text')
        expect(isDisabled(w, 'narrative-confirm')).toBe(true)
        await w.find('[data-testid="narrative-text"] textarea').setValue('Our own summary')
        const readsBefore = callsOf('ReleaseDrafts').length
        await button(w, 'narrative-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => c[0].variables)).toEqual([{ release: { uuid: 'r1', org: 'o1', fdaAssessmentNarrative: 'Our own summary' } }])
        expect(w.find('[data-testid="narrative-form"]').exists()).toBe(false)
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(false)
        expect(opsOf(query.mock.calls)).not.toContain('SubmissionsOfComponent')
        expect(callsOf('ReleaseDrafts').length).toBe(readsBefore + 1)
        expect(w.findComponent(Panel).emitted('narrative-saved')).toEqual([['Our own summary']])
        expect(w.findComponent(Panel).emitted('fix')).toBeUndefined()
        w.unmount()
    })

    it('another verb goes up as fix; the panel hands the card the organization-write fact', async () => {
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], orgNarrative: 'Org text', canWriteOrg: true })
        const supplier = w.findAll('[data-testid="draft-readiness-verb"]').find((b: any) => b.text() === 'Assign suppliers')
        expect((supplier!.element as HTMLButtonElement).disabled).toBe(false)
        await supplier!.trigger('click')
        await flushPromises()
        expect(w.findComponent(Panel).emitted('fix')).toEqual([['ADD_SUPPLIERS', [], false, 'SBOM_SUPPLIER', null]])
        // FDAW-169 T-10: the keys and the truncation the card sends come up with the verb
        w.findComponent({ name: 'SubmissionDraftCard' }).vm.$emit('fix', 'ASSESS_FINDINGS', ['CVE-1|pkg:npm/a@1|none'], true)
        await flushPromises()
        expect(w.findComponent(Panel).emitted('fix')?.[1]).toEqual(['ASSESS_FINDINGS', ['CVE-1|pkg:npm/a@1|none'], true, undefined, null])
        // FDAW-22 3.6 item 3b: the card's rule goes up with the verb
        w.findComponent({ name: 'SubmissionDraftCard' }).vm.$emit('fix', 'ASSESS_SUPPORT', [], false, 'SUPPORT_END_DATE')
        await flushPromises()
        expect(w.findComponent(Panel).emitted('fix')?.[2]).toEqual(['ASSESS_SUPPORT', [], false, 'SUPPORT_END_DATE', null])
        expect(w.find('[data-testid="narrative-form"]').exists()).toBe(false)
        w.unmount()
        const product = await mountPanel({ kinds: ['FDA_PREMARKET'], orgNarrative: 'Org text' })
        const off = product.findAll('[data-testid="draft-readiness-verb"]').find((b: any) => b.text() === 'Assign suppliers')
        expect((off!.element as HTMLButtonElement).disabled).toBe(true)
        product.unmount()
    })

    it('Justify missing hashes sends the head the draft builds up with the verb; no build sends null (FDAW-394)', async () => {
        const HASH = { rule: 'SBOM_HASH', severity: 'MUST_FIX', outcome: 'FAIL', count: 6, justified: null,
            text: 'Component hash: 6 of 6 not met', verb: 'JUSTIFY_HASHES' }
        install({ ReleaseDrafts: DRAFTS({ ...withRows(HASH), build: { ...D.build, releaseSbom: { serial: 'h-fda', version: 3 } } }) })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], orgNarrative: 'Org text', canWriteOrg: true })
        const hashes = w.findAll('[data-testid="draft-readiness-verb"]').find((b: any) => b.text() === 'Justify missing hashes')
        await hashes!.trigger('click')
        await flushPromises()
        expect(w.findComponent(Panel).emitted('fix')).toEqual([['JUSTIFY_HASHES', [], false, 'SBOM_HASH', 'h-fda']])
        w.unmount()
        install({ ReleaseDrafts: DRAFTS({ ...withRows(HASH), build: null }) })
        const bare = await mountPanel({ kinds: ['FDA_PREMARKET'], orgNarrative: 'Org text', canWriteOrg: true })
        bare.findComponent({ name: 'SubmissionDraftCard' }).vm.$emit('fix', 'JUSTIFY_HASHES', [], false, 'SBOM_HASH')
        await flushPromises()
        expect(bare.findComponent(Panel).emitted('fix')).toEqual([['JUSTIFY_HASHES', [], false, 'SBOM_HASH', null]])
        bare.unmount()
    })

    it('both draft documents ask for the serial of the pinned head (FDAW-394)', async () => {
        const { print } = await import('graphql')
        for (const q of [submissionQueries.DraftGql, submissionQueries.ReleaseDraftsGql]) {
            expect(print(q).replace(/\s+/g, ' ')).toContain('releaseSbom { serial version }')
        }
    })
})

describe('ReleaseSubmissionsPanel: polling (FDAW-32 row 8)', () => {
    const T = '2026-11-13T06:00:00Z'
    const RUNNING = { ...D, job: { state: 'RUNNING', startedAt: T, attempt: 1 } }
    const jobAnswer = (state: string) => ({ data: { draft: { uuid: 'd1', state: 'EDITING', revision: 7,
        job: { state, startedAt: T, attempt: 1 } } } })
    const jobCalls = () => callsOf('DraftJob')
    const draftCalls = () => callsOf('Draft')
    const settingCalls = () => callsOf('OrgSecondConfirmer')
    let w: any = null

    async function advance (ms: number) {
        await vi.advanceTimersByTimeAsync(ms)
        await flushPromises()
    }

    beforeEach(() => {
        resetMocks()
        vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] })
    })

    afterEach(() => {
        w?.unmount()
        w = null
        delete (document as any).hidden
        vi.useRealTimers()
    })

    it('(a) a job in flight is read alone every 5 seconds, and its end re-reads the panel', async () => {
        let state = 'RUNNING'
        install({ ReleaseDrafts: () => DRAFTS(state === 'RUNNING' ? RUNNING : D), DraftJob: () => jobAnswer(state) })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await advance(4999)
        expect(jobCalls()).toEqual([])
        await advance(1)
        expect(jobCalls()).toEqual([{ query: submissionQueries.DraftJobGql, variables: { uuid: 'd1' }, fetchPolicy: 'no-cache' }])
        await advance(5000)
        expect(jobCalls()).toHaveLength(2)
        state = 'BUILT'
        const heads = callsOf('SubmissionsOfRelease').length
        const drafts = callsOf('ReleaseDrafts').length
        await advance(5000)
        expect(jobCalls()).toHaveLength(3)
        expect(callsOf('SubmissionsOfRelease')).toHaveLength(heads + 1)
        expect(callsOf('ReleaseDrafts')).toHaveLength(drafts + 1)
        await advance(5000)
        expect(jobCalls()).toHaveLength(3)
        expect(draftCalls()).toEqual([])
    })

    it('(b) a built draft is read in full every 30 seconds, and the answer turns its banner', async () => {
        install({ ReleaseDrafts: DRAFTS(D),
            Draft: { data: { draft: { ...D, changesSinceBuild: { count: 2, fingerprintEqual: false, movedLines: [] } } } } })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.find('[data-testid="draft-stale"]').text()).toContain('Inputs unchanged')
        await advance(29999)
        expect(draftCalls()).toEqual([])
        await advance(1)
        expect(draftCalls()).toEqual([{ query: submissionQueries.DraftGql, variables: { uuid: 'd1' }, fetchPolicy: 'no-cache' }])
        expect(w.find('[data-testid="draft-stale"]').text()).toContain('2 changes since this build')
        expect(isDisabled(w, 'draft-finalize')).toBe(true)
        expect(titleOf(w, 'draft-finalize')).toBe(T16)
    })

    it('(c) nothing is read while the tab is hidden, a form is open or an act waits on its dialog', async () => {
        install({ ReleaseDrafts: DRAFTS(D), Draft: { data: { draft: D } } })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => true })
        await advance(60000)
        expect(draftCalls()).toEqual([])
        expect(settingCalls()).toHaveLength(1)
        delete (document as any).hidden
        await advance(30000)
        expect(draftCalls()).toHaveLength(1)
        w.unmount()

        query.mockClear()
        w = await mountPanel({ kinds: ['FDA_PREMARKET', 'TEST_KIND'] })
        await button(w.find('[data-testid="submission-kind-TEST_KIND"]'), 'draft-start').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="draft-start-form"]').exists()).toBe(true)
        await advance(60000)
        expect(draftCalls()).toEqual([])
        await button(w, 'draft-start-cancel').trigger('click')
        await advance(30000)
        expect(draftCalls()).toHaveLength(1)
        w.unmount()

        query.mockClear()
        fire.mockImplementation(() => new Promise(() => {}))
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'draft-discard').trigger('click')
        await flushPromises()
        expect(fire).toHaveBeenCalledTimes(1)
        await advance(60000)
        expect(draftCalls()).toEqual([])
    })

    it('(d) a draft not found re-reads the panel; any other failed poll is logged and the poll goes on', async () => {
        install({ ReleaseDrafts: DRAFTS(D), Draft: { errors: [{ message: 'Draft not found' }] } })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const heads = callsOf('SubmissionsOfRelease').length
        const drafts = callsOf('ReleaseDrafts').length
        await advance(30000)
        expect(callsOf('SubmissionsOfRelease')).toHaveLength(heads + 1)
        expect(callsOf('ReleaseDrafts')).toHaveLength(drafts + 1)
        w.unmount()

        query.mockClear()
        install({ ReleaseDrafts: DRAFTS(D), Draft: new Error('boom') })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await advance(30000)
        expect(draftCalls()).toHaveLength(1)
        expect(fire).not.toHaveBeenCalled()
        expect(w.find('[data-testid="submissions-load-error"]').exists()).toBe(false)
        await advance(30000)
        expect(draftCalls()).toHaveLength(2)
    })

    it('(e) nothing after the unmount, and no timer on a panel without a draft', async () => {
        install({ ReleaseDrafts: DRAFTS(D), Draft: { data: { draft: D } } })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await advance(30000)
        expect(draftCalls()).toHaveLength(1)
        w.unmount()
        w = null
        await advance(120000)
        expect(draftCalls()).toHaveLength(1)
        expect(vi.getTimerCount()).toBe(0)

        query.mockClear()
        install({})
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const atMount = query.mock.calls.length
        await advance(120000)
        expect(query.mock.calls).toHaveLength(atMount)
    })

    it('(f) the cap: 180 fast polls, then the 30 second read and text 11; Refresh starts again', async () => {
        install({ ReleaseDrafts: DRAFTS(RUNNING), DraftJob: jobAnswer('RUNNING'), Draft: { data: { draft: RUNNING } } })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await advance(899999)
        expect(jobCalls()).toHaveLength(179)
        await advance(1)
        expect(jobCalls()).toHaveLength(180)
        expect(w.find('[data-testid="draft-still-running"]').text()).toContain('Still running; this page checks again every 30 seconds')
        await advance(30000)
        expect(jobCalls()).toHaveLength(180)
        expect(draftCalls()).toHaveLength(1)
        await button(w, 'draft-refresh').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="draft-still-running"]').exists()).toBe(false)
        await advance(5000)
        expect(jobCalls()).toHaveLength(181)
    })

    it('(g) the setting is read again every 30 seconds, and a failed re-read keeps the held value', async () => {
        let setting: any = SETTING(false)
        install({ ReleaseDrafts: DRAFTS(D), Draft: { data: { draft: D } }, OrgSecondConfirmer: () => setting })
        w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(draftButtonIds(w)).toEqual(['draft-rebuild', 'draft-discard', 'draft-finalize'])
        expect(settingCalls()).toHaveLength(1)
        setting = SETTING(true)
        await advance(29999)
        expect(settingCalls()).toHaveLength(1)
        await advance(1)
        expect(settingCalls()).toEqual([{ query: submissionQueries.OrgSecondConfirmerGql, fetchPolicy: 'no-cache' },
            { query: submissionQueries.OrgSecondConfirmerGql, fetchPolicy: 'no-cache' }])
        expect(draftButtonIds(w)).toEqual(['draft-rebuild', 'draft-discard', 'draft-confirm'])
        setting = new Error('setting down')
        await advance(30000)
        expect(settingCalls()).toHaveLength(3)
        expect(draftButtonIds(w)).toEqual(['draft-rebuild', 'draft-discard', 'draft-confirm'])
    })
})

// FDAW-10 row 18 (REQ-200): the Regulatory card after Final. The acts by state, the line of an earlier Sent
// version, the three forms and what they send, the State column of the version history, the timeline in the
// order of the regulatory story, and the dates west of UTC.
describe('ReleaseSubmissionsPanel: the Regulatory card (FDAW-10 row 18)', () => {
    const SENT_ACTS = ['submission-add-fda-number', 'submission-add-timeline', 'submission-more']
    const actionIds = (w: any) => w.findAll('[data-testid="submission-head-FDA_PREMARKET"] .submission-actions button[data-testid]')
        .map((b: any) => b.attributes('data-testid'))
    const head = (w: any) => w.find('[data-testid="submission-head-FDA_PREMARKET"]')
    const ENTRY_1 = { version: 1, state: 'SENT', byVersion: null, sentDate: '2026-11-15', withdrawnDate: null, replacedBy: null }
    const SENT_S1 = { ...FINAL_S1, state: 'SENT', latestVersion: 1, currentSentVersion: 1, fdaNumber: null, versions: [v(1)],
        versionStates: [ENTRY_1], acts: [] }
    const FINAL_OVER_SENT = { ...FINAL_S1, currentSentVersion: 1, fdaNumber: 'K263456',
        versionStates: [ENTRY_1, { version: 2, state: 'FINAL' }], acts: [] }
    const CANCELLED_OVER_SENT = { ...FINAL_OVER_SENT, state: 'CANCELLED',
        versionStates: [ENTRY_1, { version: 2, state: 'CANCELLED' }],
        acts: [{ uuid: 'c2', kind: 'CANCEL', cause: 'USER', version: 2, actedAt: '2026-11-16T10:00:00Z', actor: 'u1', actorName: 'Ann',
            reasonText: 'v2 off' }] }
    const withHeads = (...heads: any[]) => install({ SubmissionsOfRelease: { data: { submissionsOfRelease: heads } } })
    const datePicker = (w: any, id: string) => w.findAllComponents({ name: 'DatePicker' }).find((c: any) => c.attributes('data-testid') === id)

    beforeEach(() => {
        resetMocks()
        install({})
    })

    it('acts by state: FINAL offers Record as sent before Cancel; SENT the FDA number, timeline and More with Withdraw', async () => {
        withHeads(FINAL_S1)
        const fin = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(actionIds(fin)).toEqual(['draft-start', 'submission-record-sent', 'submission-cancel'])
        expect(head(fin).find('[data-testid="submission-sent-line"]').exists()).toBe(false)
        fin.unmount()

        withHeads(SENT_S1)
        const sent = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(actionIds(sent)).toEqual(['draft-start', ...SENT_ACTS])
        expect(button(sent, 'submission-add-fda-number').text()).toBe('Add FDA number')
        const more = sent.findAllComponents({ name: 'Dropdown' }).find((c: any) => c.find('[data-testid="submission-more"]').exists())!
        expect(more.props('options')).toEqual([{ label: 'Withdraw', key: 'withdraw' }])
        expect(head(sent).find('[data-testid="submission-sent-line"]').exists()).toBe(false)
        expect(sent.find('[data-testid="submission-withdraw"]').exists()).toBe(false)
        sent.unmount()
    })

    it('FINAL over an earlier Sent version: both sets and the sent line; CANCELLED over one: the Sent acts and the line only', async () => {
        withHeads(FINAL_OVER_SENT)
        const fin = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(actionIds(fin)).toEqual(['draft-start', 'submission-record-sent', 'submission-cancel', ...SENT_ACTS])
        expect(button(fin, 'submission-add-fda-number').text()).toBe('Change FDA number')
        expect(head(fin).find('[data-testid="submission-sent-line"]').text()).toBe('v1 sent to FDA 2026-11-15 (K263456)')
        fin.unmount()

        withHeads(CANCELLED_OVER_SENT)
        const can = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(actionIds(can)).toEqual(['draft-start', ...SENT_ACTS])
        expect(button(can, 'submission-add-fda-number').text()).toBe('Change FDA number')
        expect(head(can).find('[data-testid="submission-sent-line"]').text()).toBe('v1 sent to FDA 2026-11-15 (K263456)')
        can.unmount()
    })

    it('a reader sees no act', async () => {
        withHeads(FINAL_OVER_SENT)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], isWritable: false })
        expect(w.find('.submission-actions').exists()).toBe(false)
        expect(head(w).find('[data-testid="submission-sent-line"]').exists()).toBe(true)
        w.unmount()
    })

    it('Record as sent sends the version shown, the day as yyyy-MM-dd, the type and a blank number as null', async () => {
        withHeads(FINAL_S1)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="submission-record-sent-form"]').exists()).toBe(true)
        expect(mutate.mock.calls).toEqual([])
        expect(w.find('[data-testid="record-sent-problem"]').exists()).toBe(false)
        expect(isDisabled(w, 'record-sent-confirm')).toBe(false)
        await button(w, 'record-sent-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([])
        expect(w.find('[data-testid="record-sent-problem"]').text()).toBe('A submission type is required')
        expect(button(w, 'record-sent-problem').attributes('role')).toBe('alert')
        expect(isDisabled(w, 'record-sent-confirm')).toBe(false)
        await button(w, 'record-sent-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([])
        expect(selectOf(w, 'record-sent-type')!.props('options').map((o: any) => o.value)).toEqual(['K510_TRADITIONAL', 'K510_SPECIAL',
            'K510_ABBREVIATED', 'DE_NOVO', 'PMA', 'PMA_SUPPLEMENT', 'PDP', 'HDE', 'PRE_SUBMISSION'])
        expect(datePicker(w, 'record-sent-date')!.props('valueFormat')).toBe('yyyy-MM-dd')
        datePicker(w, 'record-sent-date')!.vm.$emit('update:formatted-value', '2026-11-14')
        selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'DE_NOVO')
        await w.find('[data-testid="record-sent-number"] input').setValue('   ')
        await flushPromises()
        expect(w.find('[data-testid="record-sent-problem"]').exists()).toBe(false)
        await button(w, 'record-sent-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => [operation(c[0]), c[0].variables])).toEqual([['RecordSubmissionSent',
            { submission: 's1', version: 2, sentDate: '2026-11-14', submissionType: 'DE_NOVO', fdaNumber: null }]])
        expect(w.find('[data-testid="submission-record-sent-form"]').exists()).toBe(false)
        w.unmount()
    })

    it('FDAW-402: a blur of the type shows the problem line, announced, and sends nothing', async () => {
        withHeads(FINAL_S1)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="record-sent-problem"]').exists()).toBe(false)
        selectOf(w, 'record-sent-type')!.vm.$emit('blur')
        await flushPromises()
        expect(w.find('[data-testid="record-sent-problem"]').text()).toBe('A submission type is required')
        expect(button(w, 'record-sent-problem').attributes('role')).toBe('alert')
        expect(mutate.mock.calls).toEqual([])
        w.unmount()
    })

    it('FDAW-402: choosing a type shows no problem line and leaves Record as sent enabled', async () => {
        withHeads(FINAL_S1)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'PMA')
        await flushPromises()
        expect(w.find('[data-testid="record-sent-problem"]').exists()).toBe(false)
        expect(isDisabled(w, 'record-sent-confirm')).toBe(false)
        w.unmount()
    })

    it('FDAW-402: the What happens block lists the consequences, the Amended line only over a Sent version', async () => {
        for (const [h, n] of [[FINAL_S1, 4], [FINAL_OVER_SENT, 5]] as [any, number][]) {
            withHeads(h)
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
            await button(w, 'submission-record-sent').trigger('click')
            await flushPromises()
            const block = w.find('[data-testid="submission-record-sent-what-happens"]')
            expect(block.exists()).toBe(true)
            expect(block.text()).toContain('What happens')
            const lines = block.findAll('[data-testid="submission-record-sent-what-happens-line"]').map((e: any) => e.text())
            expect(lines).toEqual(recordSentConsequences(h))
            expect(lines.length).toBe(n)
            if (n === 5) expect(lines[2]).toBe('v1, Sent now, becomes Amended by v2.')
            expect(w.find('[data-testid="submission-record-sent-form"]').findAll('[data-testid^="record-sent-what"]')).toEqual([])
            w.unmount()
        }
    })

    it('FDAW-320: Record as sent over an earlier Sent version starts with its FDA number and a blank clears to null', async () => {
        withHeads(FINAL_OVER_SENT)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        expect((w.find('[data-testid="record-sent-number"] input').element as HTMLInputElement).value).toBe('K263456')
        expect(w.find('[data-testid="record-sent-number-help"]').text())
            .toBe('Recorded on v1. Keep it when FDA filed this version under the same number; a blank field also keeps it.')
        selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'K510_TRADITIONAL')
        await flushPromises()
        await button(w, 'record-sent-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => [operation(c[0]), c[0].variables.fdaNumber, c[0].variables.version]))
            .toEqual([['RecordSubmissionSent', 'K263456', 2]])
        w.unmount()

        mutate.mockClear()
        const w2 = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w2, 'submission-record-sent').trigger('click')
        await flushPromises()
        selectOf(w2, 'record-sent-type')!.vm.$emit('update:value', 'K510_TRADITIONAL')
        await w2.find('[data-testid="record-sent-number"] input').setValue('')
        await flushPromises()
        await button(w2, 'record-sent-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => [operation(c[0]), c[0].variables.fdaNumber, c[0].variables.version]))
            .toEqual([['RecordSubmissionSent', null, 2]])
        w2.unmount()
    })

    it('FDAW-320: Record as sent with no Sent version (first send, or a withdrawn one) starts empty with no help line', async () => {
        const withdrawn = { ...FINAL_S1, currentSentVersion: null, fdaNumber: 'K263456',
            versionStates: [{ ...ENTRY_1, state: 'WITHDRAWN', withdrawnDate: '2026-11-20' }, { version: 2, state: 'FINAL' }] }
        for (const h of [FINAL_S1, withdrawn]) {
            withHeads(h)
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
            await button(w, 'submission-record-sent').trigger('click')
            await flushPromises()
            expect((w.find('[data-testid="record-sent-number"] input').element as HTMLInputElement).value).toBe('')
            expect(w.find('[data-testid="record-sent-number-help"]').exists()).toBe(false)
            w.unmount()
        }
    })

    it('a refused Record as sent keeps the form open', async () => {
        withHeads(FINAL_S1)
        mutate.mockRejectedValueOnce({ errors: [{ message: 'The submission changed since you opened it; reload and review it again' }] })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'PMA')
        await flushPromises()
        await button(w, 'record-sent-confirm').trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(w.find('[data-testid="submission-record-sent-form"]').exists()).toBe(true)
        w.unmount()
    })

    it('Add timeline entry: the decision select only for DECISION, and a decision only sent with it', async () => {
        withHeads(SENT_S1)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-add-timeline').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="submission-timeline-form"]').exists()).toBe(true)
        expect(selectOf(w, 'timeline-decision')).toBeUndefined()
        selectOf(w, 'timeline-kind')!.vm.$emit('update:value', 'DECISION')
        await flushPromises()
        expect(selectOf(w, 'timeline-decision')!.props('options').map((o: any) => o.value)).toEqual(['CLEARED', 'NOT_CLEARED'])
        expect(w.find('[data-testid="timeline-problem"]').text()).toBe('A decision is required')
        selectOf(w, 'timeline-decision')!.vm.$emit('update:value', 'CLEARED')
        selectOf(w, 'timeline-kind')!.vm.$emit('update:value', 'AI_REQUEST_RECEIVED')
        await flushPromises()
        expect(selectOf(w, 'timeline-decision')).toBeUndefined()
        datePicker(w, 'timeline-date')!.vm.$emit('update:formatted-value', '2026-11-15')
        await w.find('[data-testid="timeline-note"] textarea').setValue(' asked for a test report ')
        await flushPromises()
        await button(w, 'timeline-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => [operation(c[0]), c[0].variables])).toEqual([['AddTimelineEntry',
            { submission: 's1', entryKind: 'AI_REQUEST_RECEIVED', entryDate: '2026-11-15', decision: null, note: 'asked for a test report' }]])
        w.unmount()
    })

    it('More > Withdraw opens the form, which needs a reason, and sends the date and the reason', async () => {
        withHeads(SENT_S1)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const more = w.findAllComponents({ name: 'Dropdown' }).find((c: any) => c.find('[data-testid="submission-more"]').exists())!
        more.vm.$emit('select', 'withdraw')
        await flushPromises()
        expect(w.find('[data-testid="submission-withdraw-form"]').exists()).toBe(true)
        expect(w.find('[data-testid="withdraw-problem"]').text()).toBe('A reason is required')
        datePicker(w, 'withdraw-date')!.vm.$emit('update:formatted-value', '2026-11-20')
        await w.find('[data-testid="withdraw-reason"] textarea').setValue('pulled')
        await flushPromises()
        await button(w, 'withdraw-confirm').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls.map(c => [operation(c[0]), c[0].variables])).toEqual([['WithdrawSubmission',
            { submission: 's1', withdrawnDate: '2026-11-20', reason: 'pulled' }]])
        w.unmount()
    })

    it('the State column after Version, from each version\'s entry', async () => {
        withHeads(FINAL_OVER_SENT)
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        expect(table.findAll('thead th').map((t: any) => t.text()).slice(0, 3)).toEqual(['Version', 'State', 'Created'])
        const rows = table.findAll('tbody tr.n-data-table-tr')
            .filter((r: any) => /^v\d/.test(r.findAll('td')[0]?.text() ?? ''))
        expect(rows.map((r: any) => r.findAll('td')[1].text())).toEqual(['Final (no confirmation record) - not sent',
            'Sent to FDA 2026-11-15 (K263456)'])
        w.unmount()
    })

    it('F-2: the note under a head whose v1 was cancelled and v2 withdrawn is the WITHDRAW note', async () => {
        withHeads({ ...FINAL_S1, state: 'WITHDRAWN', currentSentVersion: null, versionStates: [{ version: 1, state: 'CANCELLED' },
            { version: 2, state: 'WITHDRAWN', sentDate: '2026-11-15', withdrawnDate: '2026-11-20' }],
        acts: [{ uuid: 'c1', kind: 'CANCEL', cause: 'USER', version: 1, actedAt: '2026-11-02T00:00:00Z', actor: 'u1', actorName: 'Bob', reasonText: 'v1 off' },
            { uuid: 'w2', kind: 'WITHDRAW', cause: 'USER', version: 2, declaredDate: '2026-11-20', actedAt: '2026-11-21T00:00:00Z',
                actor: 'u1', actorName: 'Ann', reasonText: 'pulled <b>x</b>' }] })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(head(w).find('[data-testid="submission-state"]').text()).toBe('Withdrawn at FDA 2026-11-20')
        expect(head(w).find('.submission-withdrawn').text()).toBe('Withdrawn at FDA on 2026-11-20 by Ann: pulled <b>x</b>')
        expect(head(w).find('.submission-withdrawn b').exists()).toBe(false)
        w.unmount()
    })

    // FDAW-24 3.4: the timeline lists every act, the Finalize too
    it('F-10: the timeline by the day of each act, ties in the served order, snapshots only', async () => {
        const acts = [
            { uuid: 'a1', kind: 'RECORD_SENT', cause: 'USER', version: 1, declaredDate: '2026-11-10', actedAt: '2026-11-10T12:00:00Z',
                actor: 'u1', actorName: 'Ann', submissionType: 'K510_TRADITIONAL' },
            { uuid: 'a2', kind: 'FDA_NUMBER_ADDED', cause: 'USER', version: 1, actedAt: '2026-11-12T15:00:00Z', actor: 'u2', actorName: 'Bo',
                fdaNumber: 'K263456' },
            { uuid: 'a3', kind: 'TIMELINE_ENTRY', cause: 'USER', version: 1, declaredDate: '2026-11-11', actedAt: '2026-11-13T12:00:00Z',
                actor: 'u1', actorName: 'Ann', entryKind: 'AI_REQUEST_RECEIVED', reasonText: 'test report' },
            { uuid: 'a4', kind: 'RECORD_SENT', cause: 'USER', version: 2, declaredDate: '2026-11-09', actedAt: '2026-11-14T12:00:00Z',
                actor: 'u1', actorName: 'Ann', submissionType: 'K510_TRADITIONAL' },
            { uuid: 'a5', kind: 'AMENDED', cause: 'SYSTEM', causedBy: 'a4', version: 1, byVersion: 2, actedAt: '2026-11-14T12:00:00Z' },
            { uuid: 'a6', kind: 'FINALIZE', cause: 'USER', version: 2, actedAt: '2026-11-13T00:00:00Z', actor: 'u1', actorName: 'Ann' },
        ]
        withHeads({ ...FINAL_S1, state: 'SENT', currentSentVersion: 2, fdaNumber: 'K263456', lastActBy: 'u2', lastActByName: 'Live Name',
            versionStates: [{ version: 1, state: 'AMENDED', byVersion: 2, sentDate: '2026-11-10' }, { version: 2, state: 'SENT', sentDate: '2026-11-09' }],
            acts })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const lines = w.findAll('[data-testid="submission-timeline-FDA_PREMARKET"] [data-testid="submission-timeline-line"]')
            .map((l: any) => l.text().replace(/\s+/g, ' '))
        expect(lines.map((l: string) => l.split(' \u00b7 ')[1].split(':')[0])).toEqual(['Recorded as sent', 'Amended', 'Recorded as sent',
            'Timeline entry', 'FDA number added', 'Finalized'])
        expect(lines[0]).toBe('2026-11-09 (entered 2026-11-14 12:00 UTC) \u00b7 Recorded as sent: v2, 510(k) Traditional by Ann')
        expect(lines[1]).toMatch(/\u00b7 Amended: v1 by v2$/)
        expect(lines[3]).toBe('2026-11-11 (entered 2026-11-13 12:00 UTC) \u00b7 Timeline entry: AI request received: test report by Ann')
        // the FDA number line: the snapshot name, never the head's live last-actor name
        expect(lines[4]).toMatch(/\u00b7 FDA number added: K263456 by Bo$/)
        expect(lines.join('\n')).not.toContain('Live Name')
        w.unmount()
    })

    it('F-10: two acts of one day keep the served order', async () => {
        withHeads({ ...SENT_S1, acts: [
            { uuid: 'b1', kind: 'TIMELINE_ENTRY', cause: 'USER', version: 1, declaredDate: '2026-11-15', actedAt: '2026-11-15T10:00:00Z',
                actorName: 'Ann', entryKind: 'RESPONSE_SENT' },
            { uuid: 'b2', kind: 'TIMELINE_ENTRY', cause: 'USER', version: 1, declaredDate: '2026-11-15', actedAt: '2026-11-15T11:00:00Z',
                actorName: 'Ann', entryKind: 'AI_REQUEST_RECEIVED' }] })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const lines = w.findAll('[data-testid="submission-timeline-line"]').map((l: any) => l.text())
        expect(lines.map((l: string) => /Response sent|AI request received/.exec(l)![0])).toEqual(['Response sent', 'AI request received'])
        w.unmount()
    })

    // FDAW-398 test 10: the head line and the versions table print UTC, never the browser's local time
    it('FDAW-398: the head line and the Created cell read yyyy-MM-dd HH:mm UTC', async () => {
        withHeads({ ...FINAL_S1, lastActDate: '2026-12-18T10:46:22Z', lastAct: { kind: 'FINALIZE', actedAt: '2026-12-18T10:46:22Z', actorName: 'Ann' },
            versions: [v(1, { createdDate: '2026-12-18T10:41:00Z' })], latestVersion: 1 })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.find('[data-testid="submission-head-FDA_PREMARKET"]').text().replace(/\s+/g, ' ')).toContain('Finalized on 2026-12-18 10:46 UTC')
        const table = w.find('[data-testid="submission-versions-FDA_PREMARKET"]')
        expect(table.text()).toContain('2026-12-18 10:41 UTC')
        expect(table.text()).not.toMatch(/a\.m\.|p\.m\./)
        w.unmount()
    })

    describe('in America/New_York, west of UTC (F-1)', () => {
        let zone: string | undefined
        beforeAll(() => {
            zone = process.env.TZ
            process.env.TZ = 'America/New_York'
        })
        afterAll(() => {
            if (zone === undefined) delete process.env.TZ
            else process.env.TZ = zone
        })
        afterEach(() => { vi.useRealTimers() })

        it('the zone took effect: a date-only string reads as the day before', () => {
            expect(new Date('2026-11-15').getDate()).toBe(14)
        })

        it('the tag reads the declared day; a timeline entry line starts with its day, then when it was entered in UTC (FDAW-398)', async () => {
            withHeads({ ...SENT_S1, acts: [{ uuid: 't1', kind: 'TIMELINE_ENTRY', cause: 'USER', version: 1, declaredDate: '2026-11-15',
                actedAt: '2026-11-16T03:30:00Z', actorName: 'Ann', entryKind: 'RESPONSE_SENT' }] })
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
            expect(head(w).find('[data-testid="submission-state"]').text()).toBe('Sent to FDA 2026-11-15')
            const line = w.find('[data-testid="submission-timeline-line"]').text()
            expect(line.startsWith('2026-11-15 (entered 2026-11-16 03:30 UTC) \u00b7 ')).toBe(true)
            expect(line).not.toMatch(/a\.m\.|p\.m\./)
            expect(line).not.toMatch(/\d:\d{2}:\d{2}/)
            w.unmount()
        })

        it('the Record as sent form\'s default day at the fake clock is the local day', async () => {
            vi.useFakeTimers({ toFake: ['Date'] })
            vi.setSystemTime(new Date('2026-11-16T03:30:00Z'))
            withHeads(FINAL_S1)
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
            await button(w, 'submission-record-sent').trigger('click')
            await flushPromises()
            expect(datePicker(w, 'record-sent-date')!.props('formattedValue')).toBe('2026-11-15')
            w.unmount()
        })
    })
})

// FDAW-172 U-5 (3.3, ux.md T3): the Record as sent and Start draft fields carry labels, Record as sent shows the
// type's help line, and once a type is chosen a link to FDA's page that opens in a new tab without an opener.
// FDAW-399 4.2 (j): the fixed note under the Timeline heading and the "While drafting" line of option (a)
describe('ReleaseSubmissionsPanel: the Timeline note and the While drafting line (FDAW-399)', () => {
    // the 3.6 texts, written out
    const NOTE = 'The timeline lists the acts on this package, those of discarded drafts included. The record of review of each '
        + 'version lists the acts of that version and of the draft it was finalized from, not those of discarded drafts. '
        + 'Suppliers, hash justifications and finding assessments saved while drafting are in the documents of the version.'
    const ACTIVITY_NOTE = ' A "While drafting" line is not part of the record of review. It counts these kinds of work saved '
        + 'while that draft was open: supplier sweeps, supplier, licence and description edits, support entries, hash '
        + 'justifications, hashes found in package registries, finding assessment changes, organization-wide assessments '
        + 'confirmed for this release, release content changes, edits of the cover summary, the displayed version, the device '
        + 'support dates, the organization FDA statements, the package settings and the SBOM profile, changes of the support '
        + 'disclosure and package registry lookup settings, and builds. Other changes, such as a variant\'s outbound '
        + 'deliverables, new BOMs of deliverables or source code entries, settings that no longer apply, or scan results, are '
        + 'not counted here. While a draft is open, the banner on its card lists the inputs that changed since its last build.'
    const DV1 = 'dd000000-0000-4000-8000-0000000003a1'
    const ACTS = [
        { uuid: 'x1', kind: 'START_DRAFT', cause: 'USER', version: 1, actedAt: '2026-12-18T10:12:00Z', actor: 'u1', actorName: 'Ann',
            draft: DV1, reasonText: 'first' },
        { uuid: 'x2', kind: 'FINALIZE', cause: 'USER', version: 1, actedAt: '2026-12-18T10:46:00Z', actor: 'u1', actorName: 'Ann',
            draft: DV1 }]
    const HEAD = { ...FINAL_S1, latestVersion: 1, versions: [v(1)], acts: ACTS }
    const ACTIVITY = { draft: DV1, kind: 'FDA_PREMARKET', version: 1, from: '2026-12-18T10:12:00Z', to: '2026-12-18T10:46:00Z',
        supplierSweeps: 1, supplierSweepComponents: 5, componentEdits: 0, supportEntries: 0, hashJustifications: 7,
        registryHashesFound: 0, assessmentChanges: 1, confirmations: 29, releaseEdits: 0, coverSummaryEdits: 1,
        displayedVersionEdits: 0, deviceSupportEdits: 0, orgStatementEdits: 0, packageSettingsEdits: 0, sbomProfileEdits: 0,
        disclosureChanges: 0, registryLookupChanges: 0, builds: 4 }
    const note = (w: any) => w.find('[data-testid="submission-timeline-FDA_PREMARKET"] [data-testid="submission-timeline-note"]')

    beforeEach(() => {
        resetMocks()
    })

    it('the note under the heading; the activity sentences only with a While drafting line', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [HEAD] } },
            DraftActivityOfRelease: { data: { draftActivityOfRelease: [] } } })
        const plain = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(note(plain).text()).toBe(NOTE)
        expect(plain.find('[data-testid="submission-timeline-activity"]').exists()).toBe(false)
        plain.unmount()

        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [HEAD] } },
            DraftActivityOfRelease: { data: { draftActivityOfRelease: [ACTIVITY] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(note(w).text()).toBe(NOTE + ACTIVITY_NOTE)
        for (const gone of ['Two changes', 'only two', 'lists only']) expect(note(w).text()).not.toContain(gone)
        w.unmount()
    })

    it('the activity read is its own no-cache request for the release; the line has its testid and class, just before Finalized', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [HEAD] } },
            DraftActivityOfRelease: { data: { draftActivityOfRelease: [ACTIVITY] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        const calls = callsOf('DraftActivityOfRelease')
        expect(calls.length).toBe(1)
        expect(calls[0].variables).toEqual({ release: 'r1' })
        expect(calls[0].fetchPolicy).toBe('no-cache')
        const block = w.find('[data-testid="submission-timeline-FDA_PREMARKET"]')
        const line = block.find('[data-testid="submission-timeline-activity"]')
        expect(line.classes()).toContain('submission-timeline-activity')
        expect(line.text().replace(/\s+/g, ' ')).toBe('2026-12-18 10:12 UTC to 2026-12-18 10:46 UTC · While drafting v1: 1 supplier '
            + 'sweep (5 components), 7 hash justifications, 1 finding assessment change, 29 organization-wide assessments confirmed '
            + 'for this release, 1 cover summary edit, 4 builds')
        const order = block.findAll('.submission-timeline-line').map((l: any) => l.attributes('data-testid'))
        expect(order).toEqual(['submission-timeline-line', 'submission-timeline-activity', 'submission-timeline-line'])
        w.unmount()
    })

    it('a failed activity read leaves the Timeline as it was and the panel without an error', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [HEAD] } },
            DraftActivityOfRelease: new Error('Validation error: FieldUndefined draftActivityOfRelease') })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.find('[data-testid="submissions-load-error"]').exists()).toBe(false)
        const lines = w.findAll('[data-testid="submission-timeline-FDA_PREMARKET"] .submission-timeline-line')
        expect(lines.map((l: any) => l.attributes('data-testid'))).toEqual(['submission-timeline-line', 'submission-timeline-line'])
        expect(note(w).text()).toBe(NOTE)
        w.unmount()
    })

    it('a kind with only an open first draft and an activity shows no Timeline block', async () => {
        const open = { ...D, uuid: DV1, submission: null, plannedVersion: 1 }
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [] } }, ReleaseDrafts: DRAFTS(open),
            DraftActivityOfRelease: { data: { draftActivityOfRelease: [{ ...ACTIVITY, to: null }] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        expect(w.find('[data-testid="submission-timeline-FDA_PREMARKET"]').exists()).toBe(false)
        expect(w.find('[data-testid="submission-timeline-activity"]').exists()).toBe(false)
        w.unmount()
    })
})

describe('ReleaseSubmissionsPanel: form labels and the submission-type help (FDAW-172 U-5)', () => {
    const labels = (w: any, formId: string) => w.find(`[data-testid="${formId}"]`).findAll('.n-form-item-label')
        .map((l: any) => l.text().trim())
    const K510 = 'https://www.fda.gov/medical-devices/premarket-submissions-selecting-and-preparing-correct-submission/premarket-notification-510k'

    beforeEach(() => {
        resetMocks()
        install({})
    })

    it('Record as sent: three labels and the help line; no link before a type is chosen, FDA page link after', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        expect(labels(w, 'submission-record-sent-form')).toEqual(['Sent date', 'Submission type', 'FDA number (optional)'])
        expect(w.find('[data-testid="record-sent-type-help"]').text()).toBe('The FDA submission type this version was sent under,'
            + ' as your regulatory team filed it. ReARM records it and does not check it.')
        expect(w.find('[data-testid="record-sent-type-link"]').exists()).toBe(false)
        for (const id of ['record-sent-date', 'record-sent-type', 'record-sent-number', 'record-sent-cancel',
            'record-sent-confirm']) expect(w.find(`[data-testid="${id}"]`).exists(), id).toBe(true)
        expect(w.find('[data-testid="record-sent-problem"]').exists()).toBe(false)
        selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'K510_SPECIAL')
        await flushPromises()
        const link = w.find('[data-testid="record-sent-type-link"]')
        expect(link.exists()).toBe(true)
        expect(link.attributes('href')).toBe(K510)
        expect(link.attributes('target')).toBe('_blank')
        expect(link.attributes('rel')).toBe('noopener noreferrer')
        expect(link.text()).toBe("FDA's page on the Premarket Notification 510(k), with its Special and Abbreviated programs")
        w.unmount()
    })

    // FDAW-172 T-1 (tester run 1): choosing a type adds the link while the problem line goes; under NSpace (every item
    // wrapper keyed 1) that update duplicated the FDA number field. The fields keep one of each through every change.
    it('Record as sent: one of each field, in order, after a type is chosen, changed, a number typed and the date cleared', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'submission-record-sent').trigger('click')
        await flushPromises()
        const form = () => w.find('[data-testid="submission-record-sent-form"]')
        const order = () => form().findAll('[data-testid^="record-sent-"]').map((e: any) => e.attributes('data-testid'))
            .filter((id: string, i: number, all: string[]) => id !== 'record-sent-fields' && (all.indexOf(id) === i || id === 'record-sent-number'))
        const fieldIds = ['record-sent-date', 'record-sent-type', 'record-sent-type-help']
        const numberInputs = () => form().findAll('[data-testid="record-sent-number"]').length
        const datePickerOf = (id: string) => w.findAllComponents({ name: 'DatePicker' }).find((c: any) => c.attributes('data-testid') === id)
        expect(order()).toEqual([...fieldIds, 'record-sent-number'])
        const steps: [string, () => unknown, string[]][] = [
            ['type chosen', () => selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'K510_SPECIAL'),
                [...fieldIds, 'record-sent-type-link', 'record-sent-number']],
            ['type changed', () => selectOf(w, 'record-sent-type')!.vm.$emit('update:value', 'PMA'),
                [...fieldIds, 'record-sent-type-link', 'record-sent-number']],
            ['number typed', () => form().find('[data-testid="record-sent-number"] input').setValue('K261234'),
                [...fieldIds, 'record-sent-type-link', 'record-sent-number']],
            ['date cleared', () => datePickerOf('record-sent-date')!.vm.$emit('update:formatted-value', null),
                [...fieldIds, 'record-sent-type-link', 'record-sent-number', 'record-sent-problem']],
        ]
        for (const [step, act, want] of steps) {
            await act()
            await flushPromises()
            expect(labels(w, 'submission-record-sent-form'), step).toEqual(['Sent date', 'Submission type', 'FDA number (optional)'])
            expect(numberInputs(), step).toBe(1)
            expect(order(), step).toEqual(want)
        }
        // FDAW-240 widened this from the form to the whole panel: the head's action row is a flex div now too.
        expect(warn.mock.calls.map(c => c.map(String).join(' ')).filter(m => m.includes('Duplicate keys'))).toEqual([])
        warn.mockRestore()
        w.unmount()
    })

    it('Start draft: the labels Reason, Reason text and Replaces (optional), every field still found', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } } })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
        await button(w, 'draft-start').trigger('click')
        await flushPromises()
        expect(labels(w, 'draft-start-form')).toEqual(['Reason', 'Reason text', 'Replaces (optional)'])
        for (const id of ['draft-reason-category', 'draft-reason-text', 'draft-replaces', 'draft-start-cancel', 'draft-start-confirm']) {
            expect(w.find(`[data-testid="${id}"]`).exists(), id).toBe(true)
        }
        expect(selectOf(w, 'draft-reason-category')!.props('placeholder')).toBe('Reason')
        w.unmount()
    })
})

// FDAW-214 C-12 and C-13 (T-15): the VDR and VEX part names hover their expansion; the Requirement header fits.
describe('the parts table words (FDAW-214 C-12, C-13)', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        answers()
    })

    it('the VEX part cell has the VEX title, a part without help has none, and Requirement has minWidth 120', async () => {
        const { PACKAGE_PART_HELP } = await import('@/utils/packageSettings')
        const w = await mountPanel()
        const parts = w.find('[data-testid="submission-parts-FDA_PREMARKET-2"]')
        const partCell = (label: string) => parts.findAll('tbody tr').map((r: any) => r.findAll('td')[0])
            .find((td: any) => td.text() === label)!
        expect(partCell('VEX').find('span').attributes('title')).toBe(PACKAGE_PART_HELP.VEX)
        expect(partCell('Aggregate SBOM').find('span').attributes('title')).toBeUndefined()
        const table = w.findAllComponents(NDataTable).find((t: any) => t.attributes('data-testid') === 'submission-parts-FDA_PREMARKET-2')!
        const requirement = table.props('columns').find((c: any) => c.key === 'requirement')
        expect(requirement.minWidth).toBe(120)
        expect(requirement.title).toBe('Requirement')
        w.unmount()
    })
})

// FDAW-318 (architecture round 2, case 9): the parts table names the release SBOM as the zip does, with its size.
describe('the parts table names each file as the zip does (FDAW-318)', () => {
    const ZIP_NAME = 'GlucoSense-Hub-1.0.0-fda-premarket-v2-aggregate.cdx.json'
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        fire.mockReset()
        const v2 = v(2, { parts: [
            { part: 'AGGREGATE_SBOM', requirement: 'REQUIRED', outcome: 'REFERENCED', artifact: A1, artifactVersion: '3',
                fileName: 'GlucoSense Hub-1.0.0-fda-tea-aggregate.cdx.json', mediaType: 'application/vnd.cyclonedx+json',
                size: null, sha256: 'a'.repeat(64), zipEntryName: 'fda/' + ZIP_NAME, pinnedSize: 48213 },
        ] })
        query.mockImplementation(async (opts: any) => {
            const d = draftReads(opts); if (d) return d
            switch (operation(opts)) {
            case 'PackageKinds': return { data: { packageKinds: [{ kind: 'FDA_PREMARKET', parts: [] }] } }
            case 'SubmissionsOfRelease': return { data: { submissionsOfRelease: [{ ...HEADS[0], versions: [v(1), v2] }] } }
            default: throw new Error('unexpected query ' + operation(opts))
            }
        })
    })

    it('the aggregate row reads the zip leaf name and the pinned size, and its download is named the same', async () => {
        const w = await mountPanel()
        const parts = w.find('[data-testid="submission-parts-FDA_PREMARKET-2"]')
        expect(parts.exists()).toBe(true)
        const row = parts.findAll('tbody tr').find((r: any) => r.findAll('td')[0]?.text() === 'Aggregate SBOM')!
        const cells = row.findAll('td').map((td: any) => td.text())
        expect(cells).toContain(ZIP_NAME)
        expect(cells).toContain('48213')
        expect(row.find('[data-testid="submission-download"]').attributes('aria-label')).toBe('Download ' + ZIP_NAME)
        expect(parts.text()).not.toContain('tea-aggregate')
        w.unmount()
    })
})

// FDAW-240 C-2, C-3 (FDAW-239 Finding 3): the draft card's row and the head's action row change in place after an act's
// re-read, without a remount. Under n-space either kept or misplaced buttons, with Vue's duplicate-key warning.
describe('ReleaseSubmissionsPanel: the action rows after an act, without a remount (FDAW-240)', () => {
    const inRow = (w: any, testid: string) => w.findAll(`[data-testid="${testid}"] button[data-testid]`)
        .map((b: any) => b.attributes('data-testid'))
    let warn: any
    const duplicateKeys = () => warn.mock.calls.map((c: any[]) => c.map(String).join(' ')).filter((m: string) => m.includes('Duplicate keys'))

    beforeEach(() => {
        resetMocks()
        install({})
        warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    })
    afterEach(() => warn.mockRestore())

    it('C-2: second confirmer on, another member clicks Confirm; the re-read turns the card row into Return to draft, Finalize', async () => {
        let confirmed = false
        install({ OrgSecondConfirmer: SETTING(true), ReleaseDrafts: () => DRAFTS(confirmed ? { ...D, ...AWAIT } : D) })
        fire.mockResolvedValue({ isConfirmed: true, value: 1 })
        mutate.mockImplementation(async (opts: any) => {
            const field = opts.mutation.definitions[0].selectionSet.selections[0].name.value
            if (field === 'confirmDraft') confirmed = true
            return { data: { [field]: { draft: { uuid: 'd1', state: 'AWAITING_CONFIRMATION', revision: 8 } } } }
        })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], currentUser: 'u2' })
        const card = w.find('[data-testid="draft-card"]').element
        expect(inRow(w, 'draft-actions')).toEqual(['draft-rebuild', 'draft-discard', 'draft-confirm'])
        await button(w, 'draft-confirm').trigger('click')
        await flushPromises()
        expect(confirmed).toBe(true)
        expect(w.find('[data-testid="draft-card"]').element).toBe(card)
        expect(inRow(w, 'draft-actions')).toEqual(['draft-return', 'draft-finalize'])
        expect(w.findAll('[data-testid="draft-actions"] button')).toHaveLength(2)
        expect(duplicateKeys()).toEqual([])
        w.unmount()
    })

    it('C-3: the FINAL head row with a draft, then the re-read with no draft (after Finalize or Discard): each act once', async () => {
        let draft: any = DH
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [FINAL_S1] } },
            ReleaseDrafts: () => ({ data: { release: { uuid: 'r1', drafts: draft ? [draft] : [] } } }) })
        const w = await mountPanel({ kinds: ['FDA_PREMARKET'], teaView: TEA_ENABLED })
        expect(inRow(w, 'submission-actions')).toEqual(['submission-record-sent', 'submission-cancel', 'submission-share'])
        draft = null
        await (w.findComponent(Panel).vm as any).read()
        await flushPromises()
        expect(w.find('[data-testid="draft-card"]').exists()).toBe(false)
        expect(inRow(w, 'submission-actions')).toEqual(['draft-start', 'submission-record-sent', 'submission-cancel', 'submission-share'])
        expect(duplicateKeys()).toEqual([])
        w.unmount()
    })
})

// FDAW-24 row 11: the version switcher and the package URL's props (3.4, F-4), Attached documents (3.7), a kind with
// only a discarded draft, the second confirmation on the Timeline's Finalize line (3.6, F-3; FDAW-306) and the parts summary (C11, F-8).
describe('ReleaseSubmissionsPanel: the package page (FDAW-24 row 11)', () => {
    const D_GONE = 'dd000000-0000-4000-8000-000000000001'
    const SENT_OVER = { ...FINAL_S1, state: 'FINAL', currentSentVersion: 1, fdaNumber: 'K263456',
        versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-03' }, { version: 2, state: 'FINAL' }] }
    // T5: the same head with a confirmation on v2, so the line reads the confirmed text
    const SENT_OVER_CONF = { ...SENT_OVER, versions: SENT_OVER.versions.map((x: any) => x.version === 2
        ? { ...x, confirmations: [{ confirmedAt: '2026-11-13T06:07:08Z', confirmedBy: 'u1' }] } : x) }

    async function mountRouted (props: Record<string, any>) {
        const state = reactive({ routed: true, selectedKind: null as string | null, selectedVersion: null as number | null, ...props })
        const w = mount(defineComponent({
            render: () => h(NNotificationProvider, () => h(Panel, { orgUuid: 'o1', releaseUuid: 'r1', releaseVersion: '1.0.0',
                lifecycle: 'ASSEMBLED', componentUuid: 'c1', componentName: 'widget', isWritable: true, installationType: 'SAAS',
                kinds: ['FDA_PREMARKET'], ...state })),
        }), { attachTo: document.body, global: { stubs: { Modal: ModalStub } } })
        await flushPromises()
        return { w, state }
    }
    const shown = (w: any) => selectOf(w, 'submission-version-select-FDA_PREMARKET')!.props('value')
    const block = (w: any) => w.find('[data-testid="submission-latest-FDA_PREMARKET"]')

    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [SENT_OVER] } } })
    })

    it('the switcher shows the latest by default, newest first, the current Sent version marked', async () => {
        const { w } = await mountRouted({})
        expect(shown(w)).toBe(2)
        const labels = selectOf(w, 'submission-version-select-FDA_PREMARKET')!.props('options').map((o: any) => o.label)
        expect(labels[0]).toMatch(/^v2 · Final/)
        expect(labels[1]).toBe('v1 · Sent to FDA 2026-11-03 (K263456) (on file with FDA)')
        expect(w.find('[data-testid="submission-newer-version-FDA_PREMARKET"]').exists()).toBe(false)
        expect(block(w).find('[data-testid="submission-parts-FDA_PREMARKET-2"]').exists()).toBe(true)
        w.unmount()
    })

    it('the URL\'s version of this kind (or of no kind) is shown; another kind\'s or a version the head lacks shows the latest', async () => {
        for (const [selectedKind, selectedVersion, expected] of [['FDA_PREMARKET', 1, 1], [null, 1, 1], ['TEST_KIND', 1, 2],
            ['FDA_PREMARKET', 9, 2]] as const) {
            const { w } = await mountRouted({ selectedKind, selectedVersion })
            expect([selectedKind, selectedVersion, shown(w)]).toEqual([selectedKind, selectedVersion, expected])
            w.unmount()
        }
    })

    it('a pick shows the version and emits select-version; the Version cell button picks too', async () => {
        const { w } = await mountRouted({})
        selectOf(w, 'submission-version-select-FDA_PREMARKET')!.vm.$emit('update:value', 1)
        await flushPromises()
        expect(shown(w)).toBe(1)
        expect(block(w).find('[data-testid="submission-parts-FDA_PREMARKET-1"]').exists()).toBe(true)
        const panel = w.findComponent(Panel)
        expect(panel.emitted('select-version')).toEqual([['FDA_PREMARKET', 1]])
        const v2 = w.findAll('[data-testid="submission-versions-FDA_PREMARKET"] tbody tr').find((r: any) => r.findAll('td')[0]?.text() === 'v2')!
        await v2.find('[data-testid="submission-version-pick"]').trigger('click')
        await flushPromises()
        expect(shown(w)).toBe(2)
        expect(panel.emitted('select-version')).toEqual([['FDA_PREMARKET', 1], ['FDA_PREMARKET', 2]])
        w.unmount()
    })

    it('FDAW-316 T5: a URL naming v1 shows the newest-version line and Show v2, which picks v2; the line is gone on v2', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [SENT_OVER_CONF] } } })
        const { w, state } = await mountRouted({ selectedKind: 'FDA_PREMARKET', selectedVersion: 1 })
        expect(shown(w)).toBe(1)
        const state2 = selectOf(w, 'submission-version-select-FDA_PREMARKET')!.props('options')[0].label.replace('v2 · ', '')
        expect(state2).toBe('Final - not sent')
        const line = w.find('[data-testid="submission-newer-version-FDA_PREMARKET"]')
        expect(line.text().replace(/\s+/g, ' ')).toBe('Showing v1. The newest version is v2 (Final - not sent). Show v2')
        await w.find('[data-testid="submission-show-newest-FDA_PREMARKET"]').trigger('click')
        await flushPromises()
        expect(w.findComponent(Panel).emitted('select-version')).toEqual([['FDA_PREMARKET', 2]])
        state.selectedVersion = 2
        await flushPromises()
        expect(shown(w)).toBe(2)
        expect(w.find('[data-testid="submission-newer-version-FDA_PREMARKET"]').exists()).toBe(false)
        w.unmount()
    })

    describe('FDAW-316: Finalize follows the new version', () => {
        const BUILT = { uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: 's1', state: 'EDITING',
            revision: 7, plannedVersion: 2, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' },
            reasonCategory: 'FIRST_VERSION', reasonText: null, replaces: null, job: { state: 'BUILT', attempt: 1 },
            build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [], diff: null }, confirmation: null,
            changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] }, readiness: { ruleSetVersion: '1', rows: [] } }
        let drafts: any[] = []
        let head: any = null
        const setup = () => {
            drafts = [BUILT]
            head = { ...FINAL_S1, latestVersion: 1, versions: [v(1)], currentSentVersion: 1,
                versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-03' }] }
            fire.mockReset()
            fire.mockResolvedValue({ isConfirmed: true, value: 1 })
            install({ SubmissionsOfRelease: () => ({ data: { submissionsOfRelease: [head] } }),
                ReleaseDrafts: () => ({ data: { release: { uuid: 'r1', drafts } } }) })
        }
        const reread = () => {
            head = { ...FINAL_S1, latestVersion: 2, versions: [v(1), v(2)], currentSentVersion: 1,
                versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-03' }, { version: 2, state: 'FINAL' }] }
            drafts = []
        }

        it('T6: from a URL on v1, a Finalize that wrote v2 emits select-version v2 and the page shows v2 once the URL follows', async () => {
            setup()
            mutate.mockImplementation(async () => {
                reread()
                return { data: { finalizeDraft: { draft: null, submission: { uuid: 's1', state: 'FINAL', latestVersion: 2 }, version: { version: 2 } } } }
            })
            const { w, state } = await mountRouted({ selectedKind: 'FDA_PREMARKET', selectedVersion: 1 })
            expect(shown(w)).toBe(1)
            await w.find('[data-testid="draft-finalize"]').trigger('click')
            await flushPromises()
            expect(w.findComponent(Panel).emitted('select-version')).toEqual([['FDA_PREMARKET', 2]])
            state.selectedVersion = 2
            await flushPromises()
            expect(shown(w)).toBe(2)
            expect(block(w).find('[data-testid="submission-parts-FDA_PREMARKET-2"]').exists()).toBe(true)
            w.unmount()
        })

        it('T6: unrouted, after a Finalize v2 is shown', async () => {
            setup()
            mutate.mockImplementation(async () => {
                reread()
                return { data: { finalizeDraft: { draft: null, submission: { uuid: 's1', state: 'FINAL', latestVersion: 2 }, version: { version: 2 } } } }
            })
            const w = await mountPanel({ kinds: ['FDA_PREMARKET'] })
            await w.find('[data-testid="draft-finalize"]').trigger('click')
            await flushPromises()
            expect(selectOf(w, 'submission-version-select-FDA_PREMARKET')!.props('value')).toBe(2)
            w.unmount()
        })

        it('T7: a dismissed dialog or a refused mutation emits no select-version and v1 stays shown', async () => {
            setup()
            fire.mockResolvedValue({ isConfirmed: false })
            const a = await mountRouted({ selectedKind: 'FDA_PREMARKET', selectedVersion: 1 })
            await a.w.find('[data-testid="draft-finalize"]').trigger('click')
            await flushPromises()
            expect(a.w.findComponent(Panel).emitted('select-version')).toBeUndefined()
            expect(shown(a.w)).toBe(1)
            a.w.unmount()
            fire.mockResolvedValue({ isConfirmed: true, value: 1 })
            mutate.mockRejectedValue(new Error('refused'))
            const b = await mountRouted({ selectedKind: 'FDA_PREMARKET', selectedVersion: 1 })
            await b.w.find('[data-testid="draft-finalize"]').trigger('click')
            await flushPromises()
            expect(b.w.findComponent(Panel).emitted('select-version')).toBeUndefined()
            expect(shown(b.w)).toBe(1)
            b.w.unmount()
        })
    })

    it('F-4: after a local pick of v1, a URL naming v2 shows v2', async () => {
        const { w, state } = await mountRouted({ selectedKind: 'FDA_PREMARKET', selectedVersion: null })
        selectOf(w, 'submission-version-select-FDA_PREMARKET')!.vm.$emit('update:value', 1)
        await flushPromises()
        expect(shown(w)).toBe(1)
        state.selectedVersion = 2
        await flushPromises()
        expect(shown(w)).toBe(2)
        w.unmount()
    })

    it('Attached documents: their heading and table, a download each and no print; the parts table holds the files only', async () => {
        const withDocs = { ...SENT_OVER, versions: [v(1), v(2, { parts: [
            { part: 'AGGREGATE_SBOM', requirement: 'REQUIRED', outcome: 'PRODUCED', artifact: A1, artifactVersion: '1',
                fileName: 'widget-sbom.cdx.json', mediaType: 'application/json', size: 10, sha256: 'a'.repeat(64) },
            { part: 'RAW_ARTIFACTS', requirement: 'OPTIONAL', outcome: 'REFERENCED', artifact: A2, artifactVersion: '1',
                fileName: 'ifu.pdf', mediaType: 'application/pdf', size: 7, sha256: 'b'.repeat(64) },
            { part: 'RAW_ARTIFACTS', requirement: 'OPTIONAL', outcome: 'REFERENCED', artifact: M2, artifactVersion: '1',
                fileName: 'label.pdf', mediaType: 'application/pdf', size: 8, sha256: 'c'.repeat(64) },
        ] })] }
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [withDocs] } } })
        const { w } = await mountRouted({})
        expect(block(w).text()).toContain('Attached documents')
        const attached = block(w).find('[data-testid="submission-attached-FDA_PREMARKET-2"]')
        const rows = attached.findAll('tbody tr')
        expect(rows.map((r: any) => r.findAll('td')[0].text())).toEqual(['ifu.pdf', 'label.pdf'])
        expect(attached.findAll('[data-testid="submission-download"]')).toHaveLength(2)
        expect(attached.find('[data-testid="submission-print"]').exists()).toBe(false)
        expect(block(w).find('[data-testid="submission-parts-FDA_PREMARKET-2"]').text()).not.toContain('ifu.pdf')
        // F-8: the parts summary of the versions table
        const summary = w.findAll('[data-testid="submission-parts-summary"]').map((s: any) => s.text())
        expect(summary[0]).toBe('1 generated, 2 referenced, 0 skipped')
        // a version with none says so
        selectOf(w, 'submission-version-select-FDA_PREMARKET')!.vm.$emit('update:value', 1)
        await flushPromises()
        expect(block(w).find('[data-testid="submission-attached-none"]').text()).toBe('No attached documents in this version')
        w.unmount()
    })

    it('F-8: one generated, one referenced and one skipped part read so in the parts summary', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [{ ...SENT_OVER, versions: [v(1), v(2, { parts: [
            V2.parts[0], { ...V2.parts[2], outcome: 'REFERENCED' }, V2.parts[1]] })] }] } } })
        const { w } = await mountRouted({})
        expect(w.findAll('[data-testid="submission-parts-summary"]').map((s: any) => s.text())[0]).toBe('1 generated, 1 referenced, 1 skipped')
        w.unmount()
    })

    it('a kind whose only draft was discarded keeps its section, with No submission and its Timeline', async () => {
        const acts = [
            { uuid: 'g1', kind: 'START_DRAFT', cause: 'USER', version: 1, actedAt: '2026-11-01T10:00:00Z', actor: 'u1', actorName: 'Ann',
                draft: D_GONE, reasonText: 'first' },
            { uuid: 'g2', kind: 'DISCARD_DRAFT', cause: 'USER', version: 1, actedAt: '2026-11-02T10:00:00Z', actor: 'u1', actorName: 'Ann',
                draft: D_GONE, reasonText: 'typo' }]
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [] } },
            ReleaseDrafts: { data: { release: { uuid: 'r1', drafts: [], discardedDrafts: [{ draft: D_GONE, kind: 'TEST_KIND', acts }] } } } })
        const { w } = await mountRouted({ kinds: ['FDA_PREMARKET'] })
        const kind = w.find('[data-testid="submission-kind-TEST_KIND"]')
        expect(kind.exists()).toBe(true)
        expect(kind.text()).toContain('No submission')
        const lines = kind.findAll('[data-testid="submission-timeline-TEST_KIND"] [data-testid="submission-timeline-line"]')
            .map((l: any) => l.text().replace(/\s+/g, ' '))
        expect(lines.map((l: string) => l.split(' · ')[1])).toEqual(['Draft started (discarded draft): first by Ann',
            'Draft discarded (discarded draft): typo by Ann'])
        w.unmount()
    })

    it('F-3 (FDAW-306): the second confirmation reads on the Finalize line, the Confirm line has no detail', async () => {
        install({ SubmissionsOfRelease: { data: { submissionsOfRelease: [{ ...SENT_OVER, acts: [
            { uuid: 'c1', kind: 'CONFIRM', cause: 'USER', version: 2, actedAt: '2026-11-05T10:00:00Z', actor: 'u1', actorName: 'Ann',
                capacity: 'AUTHOR' },
            { uuid: 'c2', kind: 'FINALIZE', cause: 'USER', version: 2, actedAt: '2026-11-05T11:00:00Z', actor: 'u2', actorName: 'Bo',
                capacity: 'SECOND_CONFIRMER' }] }] } } })
        const { w } = await mountRouted({})
        const lines = w.findAll('[data-testid="submission-timeline-FDA_PREMARKET"] [data-testid="submission-timeline-line"]')
            .map((l: any) => l.text().replace(/\s+/g, ' '))
        expect(lines.some((l: string) => /· Finalized: v2 \(second confirmation\) by Bo$/.test(l))).toBe(true)
        expect(lines.some((l: string) => /· Confirmed by Ann$/.test(l))).toBe(true)
        w.unmount()
    })
})
