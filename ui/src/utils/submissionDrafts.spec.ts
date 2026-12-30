// The pure helpers of the draft card, the Start form and the draft dialogs (task FDAW-32 architecture-2
// section 4 row 2): the moved-line labels, the stale banner, the five buttons and the reasons they are
// disabled for, the poll delays, the diff, the parts and their file names, the Start form helpers, the
// record and confirmation lines, and the dialog objects with every name on one line.
import { describe, expect, it, vi } from 'vitest'
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import * as D from './submissionDrafts'
import { expectSwept } from './__fixtures__/fdaSweep'
import { submissionDateText } from './submissions'
import { bulkDialogTitle } from './bulkSelectorForm'

const U1 = '11111111-1111-4111-8111-111111111111'
const HOSTILE = '<img src=x onerror="window.__hit=1"><b>b</b>'
const A64 = 'a'.repeat(64)
const draft = (c: any = {}) => ({ uuid: 'd1', org: 'o1', release: 'r1', component: 'c1', kind: 'FDA_PREMARKET', submission: null,
    state: 'EDITING', revision: 7, plannedVersion: 2, startedAt: '2026-11-13T05:00:00Z', startedBy: { actor: 'u1', actorName: 'Ann' },
    reasonCategory: 'CORRECTION', reasonText: 'fix', replaces: null, job: { state: 'BUILT', attempt: 1 },
    build: { builtAt: '2026-11-13T06:07:08.123Z', releaseSbom: { version: 3 }, parts: [
        { part: 'AGGREGATE_SBOM', artifact: U1, sha256: A64, sizeBytes: 10, documentVersion: 3 },
        { part: 'VDR', artifact: 'not-a-uuid', sha256: null, sizeBytes: null, documentVersion: null }], diff: null },
    confirmation: null, changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '1', rows: [] }, ...c })
const CHANGED = { count: 3, fingerprintEqual: false, movedLines: ['narrative:' + U1] }
const AWAIT = { state: 'AWAITING_CONFIRMATION', confirmation: { actor: 'u1', actorName: 'Ann', capacity: 'AUTHOR', confirmedAt: '2026-11-13T06:09:10Z' } }
const b = (d: any, o: any) => {
    const r: any = D.draftButtons(d, { writable: true, busy: false, lifecycle: 'ASSEMBLED', ...o })
    return ['rebuild', 'discard', 'confirm', 'returnToEditing', 'finalize']
        .map(k => (r[k].shown ? (r[k].disabled ? 'off' : 'on') : '-') + (r[k].title ? '(' + r[k].title + ')' : '')).join(' ')
}
const T16 = 'Rebuild first'
const T27 = 'A rebuild of this draft is in progress; wait for it to finish'
const T29 = 'The second confirmation must come from a different person than the first; ask another member to finalize'
const T28 = 'Return the draft to editing and rebuild; the inputs changed since this build'
const LIFE = 'The release must be Assembled or later'
const PLAN = 'This draft was planned as version 2, but the package already has version 2; discard this draft and start a new one'

describe('row 2 (c) draftButtons', () => {
    it('round 1 cells', () => {
        expect(b(draft(), { secondConfirmer: false })).toBe('on on - - on')
        expect(b(draft(), { secondConfirmer: null })).toBe('on on - - on')
        expect(b(draft(), { secondConfirmer: true })).toBe('on on on - -')
        expect(b(draft(AWAIT), { secondConfirmer: true })).toBe('- - - on on')
        expect(b(draft(AWAIT), { secondConfirmer: false })).toBe('- - - on on')
        expect(b(draft({ job: { state: 'FAILED' } }), { secondConfirmer: true })).toBe('on on off(' + T16 + ') - -')
        expect(b(draft({ job: { state: 'NONE' }, build: null }), { secondConfirmer: false })).toBe('on on - - off(' + T16 + ')')
        expect(b(draft(), { busy: true, secondConfirmer: false })).toBe('off off - - off')
        expect(b(draft(), { writable: false, secondConfirmer: true })).toBe('- - - - -')
        expect(b(draft({ state: 'SOMETHING_NEW' }), { secondConfirmer: true })).toBe('- - - - -')
    })
    it('a job in flight (F-6)', () => {
        expect(b(draft({ job: { state: 'REQUESTED' } }), { secondConfirmer: false })).toBe('on off(' + T27 + ') - - off(' + T27 + ')')
        expect(b(draft({ job: { state: 'RUNNING' } }), { secondConfirmer: false })).toBe('on on - - off(' + T27 + ')')
        expect(b(draft({ job: { state: 'RUNNING' } }), { secondConfirmer: true })).toBe('on on off(' + T27 + ') - -')
        expect(b(draft({ job: { state: 'REQUESTED' }, build: null }), { secondConfirmer: true })).toBe('on off(' + T27 + ') off(' + T27 + ') - -')
    })
    it('a changed banner (F-4)', () => {
        expect(b(draft({ changesSinceBuild: CHANGED }), { secondConfirmer: false })).toBe('on on - - off(' + T16 + ')')
        expect(b(draft({ changesSinceBuild: CHANGED }), { secondConfirmer: true })).toBe('on on off(' + T16 + ') - -')
        expect(b(draft({ ...AWAIT, changesSinceBuild: CHANGED }), { secondConfirmer: true, currentUser: 'u2' })).toBe('- - - on off(' + T28 + ')')
        expect(b(draft({ ...AWAIT, changesSinceBuild: CHANGED }), { secondConfirmer: false })).toBe('- - - on off(' + T28 + ')')
        // equal fingerprint with a count is not a change
        expect(b(draft({ changesSinceBuild: { count: 4, fingerprintEqual: true, movedLines: [] } }), { secondConfirmer: false })).toBe('on on - - on')
    })
    it('the confirmer (F-7)', () => {
        expect(b(draft(AWAIT), { secondConfirmer: true, currentUser: 'u1' })).toBe('- - - on off(' + T29 + ')')
        expect(b(draft(AWAIT), { secondConfirmer: true, currentUser: 'u2' })).toBe('- - - on on')
        expect(b(draft(AWAIT), { secondConfirmer: true, currentUser: null })).toBe('- - - on on')
        expect(b(draft(AWAIT), { secondConfirmer: false, currentUser: 'u1' })).toBe('- - - on on')
        expect(b(draft(AWAIT), { secondConfirmer: null, currentUser: 'u1' })).toBe('- - - on on')
        expect(b(draft({ ...AWAIT, confirmation: { actor: null, actorName: null } }), { secondConfirmer: true, currentUser: null })).toBe('- - - on on')
    })
    it('lifecycle and plan (self-found)', () => {
        expect(b(draft(), { secondConfirmer: false, lifecycle: 'DRAFT' })).toBe('on on - - off(' + LIFE + ')')
        expect(b(draft(), { secondConfirmer: true, lifecycle: 'DRAFT' })).toBe('on on on - -')
        expect(b(draft(), { secondConfirmer: false, head: { uuid: 's1', latestVersion: 2 } })).toBe('on on - - off(' + PLAN + ')')
        expect(b(draft({ submission: 's1' }), { secondConfirmer: false, head: { uuid: 's1', latestVersion: 1 } })).toBe('on on - - on')
        expect(b(draft({ submission: 's1' }), { secondConfirmer: false, head: { uuid: 's1', latestVersion: 2 } })).toBe('on on - - off(' + PLAN + ')')
        expect(b(draft({ submission: 's1', plannedVersion: 4 }), { secondConfirmer: false, head: { uuid: 's1', latestVersion: 1 } })).toBe('on on - - on')
        expect(b(draft({ submission: 's0' }), { secondConfirmer: false, head: { uuid: 's1', latestVersion: 1 } }))
            .toBe('on on - - off(This draft was planned as version 2, but the package already has version 1; discard this draft and start a new one)')
        expect(b(draft({ submission: 's1' }), { secondConfirmer: false, head: null })).toBe('on on - - on')
        expect(b(draft(), { secondConfirmer: false, head: { uuid: 's1', latestVersion: 1 } }))
            .toBe('on on - - off(This draft was planned as version 2, but the package already has version 1; discard this draft and start a new one)')
    })
    it('order of the reasons', () => {
        // job, then confirmer, then lifecycle, then plan, then changed
        const all = draft({ ...AWAIT, job: { state: 'RUNNING' }, changesSinceBuild: CHANGED })
        const facts = { secondConfirmer: true, currentUser: 'u1', lifecycle: 'DRAFT', head: { uuid: 's1', latestVersion: 2 } }
        expect(b(all, facts)).toBe('- - - on off(' + T27 + ')')
        expect(b({ ...all, job: { state: 'BUILT' } }, facts)).toBe('- - - on off(' + T29 + ')')
        expect(b({ ...all, job: { state: 'BUILT' } }, { ...facts, currentUser: 'u2' })).toBe('- - - on off(' + LIFE + ')')
        expect(b({ ...all, job: { state: 'BUILT' } }, { ...facts, currentUser: 'u2', lifecycle: 'ASSEMBLED' })).toBe('- - - on off(' + PLAN + ')')
        expect(b({ ...all, job: { state: 'BUILT' } }, { ...facts, currentUser: 'u2', lifecycle: 'ASSEMBLED', head: null })).toBe('- - - on off(' + T28 + ')')
    })
})

// FDAW-230 T-16: the FDA documentation level of a draft: its text, the mutation's variables, and its moved line
describe('the documentation level (FDAW-230)', () => {
    it('reads Not stated for none or a value the page does not know, else the label', () => {
        expect(D.documentationLevelText(null)).toBe('Not stated')
        expect(D.documentationLevelText(undefined)).toBe('Not stated')
        expect(D.documentationLevelText('BASIC')).toBe('Basic')
        expect(D.documentationLevelText('ENHANCED')).toBe('Enhanced')
        expect(D.documentationLevelText('MODERATE')).toBe('Not stated')
        expect(D.documentationLevelText('toString')).toBe('Not stated')
        expect(D.documentationLevelText(1)).toBe('Not stated')
    })
    it('sends the revision the modal read and null for Not stated', () => {
        expect(D.draftDocumentationLevelVariables(draft(), 4, 'ENHANCED')).toEqual({ draft: 'd1', expectedRevision: 4, documentationLevel: 'ENHANCED' })
        expect(D.draftDocumentationLevelVariables(draft(), 7, null)).toEqual({ draft: 'd1', expectedRevision: 7, documentationLevel: null })
        expect(D.draftDocumentationLevelVariables(draft(), 7, undefined)).toEqual({ draft: 'd1', expectedRevision: 7, documentationLevel: null })
    })
    it('names a moved doclevel line, after the displayed version', () => {
        expect(D.draftStaleBanner(draft({ changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: ['doclevel:' + U1] } })))
            .toEqual({ kind: 'changed', text: '1 change since this build', labels: ['FDA documentation level changed'] })
        expect(D.MOVED_LINE_LABELS.findIndex(([p]) => p === 'doclevel'))
            .toBe(D.MOVED_LINE_LABELS.findIndex(([p]) => p === 'displayed') + 1)
    })
    it('the help says what ReARM does with the level and that it does not check it', () => {
        expect(D.DOCUMENTATION_LEVEL_HELP).toBe("The Documentation Level of FDA's premarket guidance for device software functions (2023), "
            + 'Basic or Enhanced, as your own risk assessment sets it. ReARM records it and prints it under the title of the cover summary '
            + 'and the missing-information justification; it does not check it. Changing it needs a rebuild.')
        expectSwept(D.DOCUMENTATION_LEVEL_HELP)
    })
})

describe('row 2 others', () => {
    it('(a) moved lines', () => {
        const lines = ['support:pkg:npm/' + HOSTILE + '@1?a=b', 'disclosure:' + U1, 'artifact:' + U1 + ':' + U1,
            'support:pkg:npm/x@2', 'overlay:pkg:npm/x@2', 'merge:version', 'assessments:' + U1, 'zzz']
        expect(D.movedLineLabels(lines)).toEqual(['files of a release changed', 'support data of a component changed',
            'manual or rule overlay changed', 'SBOM merge version changed', 'support disclosure setting changed',
            'findings or finding assessments changed', 'another input changed'])
        expect(D.movedLineLabels(D.MOVED_LINE_LABELS.map(([p]) => p + ':x'))).toEqual(D.MOVED_LINE_LABELS.map(([, l]) => l))
        // FDAW-154 T-12a: the documents line, after merge, and the narrative line's new name
        expect(D.movedLineLabels(['documents:FDA_PREMARKET=2', 'narrative:' + U1])).toEqual(['cover summary changed',
            'ReARM changed the documents of this package kind'])
        expect(D.MOVED_LINE_LABELS.findIndex(([p]) => p === 'documents'))
            .toBe(D.MOVED_LINE_LABELS.findIndex(([p]) => p === 'merge') + 1)
        expect(D.movedLineLabels([])).toEqual([])
        expect(D.movedLineLabels(null)).toEqual([])
        expectSwept(D.movedLineLabels(lines).join('\n'))
        expect(D.movedLineLabels(lines).join('\n')).not.toContain('img')
    })
    it('(b) banner', () => {
        expect(D.draftStaleBanner(draft({ build: null }))).toEqual({ kind: 'not-built', text: 'Not built yet', labels: [] })
        expect(D.draftStaleBanner(draft())).toEqual({ kind: 'unchanged', text: 'Inputs unchanged', labels: [] })
        expect(D.draftStaleBanner(draft({ changesSinceBuild: { count: 4, fingerprintEqual: true, movedLines: [] } }))).toEqual({ kind: 'unchanged', text: 'Inputs unchanged', labels: [] })
        expect(D.draftStaleBanner(draft({ changesSinceBuild: { count: 3, fingerprintEqual: false, movedLines: ['narrative:' + U1, 'displayed:' + U1] } })))
            .toEqual({ kind: 'changed', text: '3 changes since this build, in 2 inputs:', labels: ['cover summary changed', 'displayed version changed'] })
        // FDAW-101 P1: one change reads in the singular
        expect(D.draftStaleBanner(draft({ changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: [] } })))
            .toEqual({ kind: 'changed', text: '1 change since this build', labels: [] })
        // a changed banner with no usable count (0, or not an integer) falls back to 1, never 0 or -1
        expect(D.draftStaleBanner(draft({ changesSinceBuild: { count: 0, fingerprintEqual: false, movedLines: [] } })))
            .toEqual({ kind: 'changed', text: '1 change since this build', labels: [] })
        expect(D.draftStaleBanner(draft({ changesSinceBuild: { count: -1, fingerprintEqual: false, movedLines: [] } })))
            .toEqual({ kind: 'changed', text: '1 change since this build', labels: [] })
        expect(D.draftStaleBanner(draft({ changesSinceBuild: null })).kind).toBe('changed')
    })
    it('(d) poll', () => {
        expect(D.draftPollDelay(draft({ job: { state: 'REQUESTED' } }), 0)).toBe(5000)
        expect(D.draftPollDelay(draft({ job: { state: 'RUNNING' } }), 179)).toBe(5000)
        expect(D.draftPollDelay(draft({ job: { state: 'RUNNING' } }), 180)).toBe(30000)
        expect(D.draftPollDelay(draft(), 0)).toBe(30000)
        expect(D.draftPollDelay(draft({ job: { state: 'FAILED' } }), 0)).toBe(30000)
        expect(D.draftStillRunning(draft({ job: { state: 'RUNNING' } }), 179)).toBe(false)
        expect(D.draftStillRunning(draft({ job: { state: 'RUNNING' } }), 180)).toBe(true)
        expect(D.draftStillRunning(draft(), 180)).toBe(false)
    })
    it('(e) diff', () => {
        expect(D.draftDiffSummary(null)).toBe('No earlier version to compare with')
        const DIFF = { baseline: { submission: 's0', version: 1 }, added: [{ identity: 'pkg:npm/a', name: 'a', version: '1.0' }, { identity: 'pkg:npm/' + HOSTILE, name: null, version: '2' }],
            addedCount: 600, removed: [], removedCount: 0, changed: [{ identity: 'pkg:npm/c', name: 'c', fromVersion: '1', toVersion: '2' }], changedCount: 1,
            supportChanged: [{ key: 'pkg:npm/c@2', property: 'reliza:support:level' }], supportChangedCount: 1,
            findingsCompared: true, findingsAdded: [{ vulnerabilityId: 'CVE-2026-0001', affectedRef: 'pkg:npm/c@2' }, { vulnerabilityId: 'CVE-2026-0002', affectedRef: null }],
            findingsAddedCount: 2, findingsRemoved: [], findingsRemovedCount: 3 }
        expect(D.draftDiffSummary(DIFF)).toBe('Compared with version 1: 600 added, 0 removed, 1 with a changed version, 1 support change, 5 findings changed, values not compared')
        expect(D.draftDiffSummary({ ...DIFF, findingsCompared: false })).toBe('Compared with version 1: 600 added, 0 removed, 1 with a changed version, 1 support change, findings not compared, values not compared')
        expect(D.draftDiffSections(DIFF)).toEqual([
            { key: 'added', title: 'Added', count: 600, rows: ['a 1.0', 'pkg:npm/' + HOSTILE + ' 2'], more: 598 },
            { key: 'removed', title: 'Removed', count: 0, rows: [], more: 0 },
            { key: 'changed', title: 'Changed version', count: 1, rows: ['c: 1 to 2'], more: 0 },
            { key: 'support', title: 'Support changes', count: 1, rows: ['pkg:npm/c@2: reliza:support:level'], more: 0 },
            { key: 'findings-added', title: 'Findings added', count: 2, rows: ['CVE-2026-0001 in pkg:npm/c@2', 'CVE-2026-0002'], more: 0 },
            { key: 'findings-removed', title: 'Findings removed', count: 3, rows: [], more: 3 },
        ])
        expect(D.draftDiffSections({ ...DIFF, findingsCompared: false }).map(s => s.key)).toEqual(['added', 'removed', 'changed', 'support'])
        // F-9: more rows served than the count says
        expect(D.draftDiffSections({ ...DIFF, removed: [{ identity: 'pkg:npm/r', name: 'r', version: '9' }], removedCount: 0 })[1])
            .toEqual({ key: 'removed', title: 'Removed', count: 0, rows: ['r 9'], more: 0 })
        expect(D.draftDiffSections(null)).toEqual([])
    })
    it('(e2) value changes (FDAW-21 3.5)', () => {
        const BASE = { baseline: { submission: 's0', version: 2 }, added: [], addedCount: 0, removed: [], removedCount: 0,
            changed: [], changedCount: 0, supportChanged: [], supportChangedCount: 0, findingsCompared: true,
            findingsAdded: [], findingsAddedCount: 0, findingsRemoved: [], findingsRemovedCount: 0 }
        const VALUES = { ...BASE, valuesCompared: true, valuesChangedCount: 5, summaryValuesChangedCount: 1, valuesChanged: [
            { key: 'pkg:npm/n@1', field: 'component', before: null, after: 'applied' },
            { key: 'pkg:npm/g@1', field: 'component', before: 'applied', after: null },
            { key: 'pkg:npm/a@1', field: 'supplier', before: null, after: 'Acme [manual]' },
            { key: 'pkg:npm/a@1', field: 'description', before: null, after: null }] }
        expect(D.draftDiffSummary(VALUES)).toBe('Compared with version 2: 0 added, 0 removed, 0 with a changed version, 0 support changes, 0 findings changed, 1 value change')
        expect(D.draftDiffSummary({ ...BASE, valuesCompared: false })).toMatch(/, values not compared$/)
        expect(D.draftDiffSummary({ ...VALUES, supportChangedCount: 1, findingsAddedCount: 1, valuesChangedCount: 1, summaryValuesChangedCount: 2 })).toBe('Compared with version 2: 0 added, 0 removed, 0 with a changed version, 1 support change, 1 finding changed, 2 value changes')
        // FDAW-372: a build made before ReARM counted value changes
        expect(D.draftDiffSummary({ ...VALUES, summaryValuesChangedCount: undefined })).toBe('Compared with version 2: 0 added, 0 removed, 0 with a changed version, 0 support changes, 0 findings changed, value changes not counted (rebuild to count them)')
        expect(D.draftDiffSummary({ ...VALUES, summaryValuesChangedCount: null })).toMatch(/, value changes not counted \(rebuild to count them\)$/)
        const sections = D.draftDiffSections(VALUES)
        expect(sections.map(s => s.key)).toEqual(['added', 'removed', 'changed', 'support', 'values', 'findings-added', 'findings-removed'])
        expect(sections[4]).toEqual({ key: 'values', title: 'Values from ReARM', count: 5, more: 1, rows: [
            'pkg:npm/n@1: values from ReARM, new in this version',
            'pkg:npm/g@1: values from ReARM, not in this version',
            'pkg:npm/a@1: supplier (none to Acme [manual])',
            'pkg:npm/a@1: description'] })
        expect(D.draftDiffSections({ ...VALUES, valuesCompared: false }).map(s => s.key)).not.toContain('values')
    })
    it('(e3) both draft queries select the four value fields the summary and the section read (FDAW-21 3.5, FDAW-372)', async () => {
        const { print } = await import('graphql')
        const { default: Q } = await import('./submissionQueries')
        for (const q of [Q.DraftGql, Q.ReleaseDraftsGql]) {
            const text = print(q).replace(/\s+/g, ' ')
            expect(text).toContain('findingsRemovedCount valuesCompared valuesChanged { key field before after } valuesChangedCount summaryValuesChangedCount }')
        }
    })
    it('(f) parts', () => {
        expect(D.draftPartRows(draft())).toEqual([
            { key: 'AGGREGATE_SBOM', label: 'Aggregate SBOM', size: 10, sha256: A64, sha256Short: 'aaaaaaaaaaaa', download: { uuid: U1, fallbackName: 'draft-v2-aggregate-sbom' } },
            { key: 'VDR', label: 'VDR', size: null, sha256: '', sha256Short: '', download: null }])
        expect(D.contentDispositionFileName('attachment; filename="widget-sbom.cdx.json"', 'f')).toBe('widget-sbom.cdx.json')
        expect(D.contentDispositionFileName('attachment; filename="../..\\a/b\u0001.json"', 'f')).toBe('....ab.json')
        for (const h of ['attachment', null, 'attachment; filename=""']) expect(D.contentDispositionFileName(h, 'draft-v2-vdr')).toBe('draft-v2-vdr')
    })
    it('(g) start form', () => {
        expect(D.draftReasonOptions(false)).toEqual([{ label: 'First version', value: 'FIRST_VERSION' }])
        expect(D.draftReasonOptions(true)).toEqual([{ label: 'Response to an FDA request', value: 'FDA_REQUEST_RESPONSE' }, { label: 'Correction', value: 'CORRECTION' }, { label: 'Other', value: 'OTHER' }])
        expect(D.draftStartProblem(null, 'x')).toBe('Choose a reason')
        expect(D.draftStartProblem('CORRECTION', '  ')).toBe('A reason is required')
        expect(D.draftStartProblem('FIRST_VERSION', '')).toBeNull()
        expect(D.draftStartProblem('CORRECTION', 'x')).toBeNull()
        const heads = [
            { uuid: 's2', release: 'r2', releaseVersion: '2.0', versionStates: [{ version: 1, state: 'SUPERSEDED' }, { version: 2, state: 'FINAL' }, { version: 3, state: 'CANCELLED' }] },
            { uuid: 's1', release: 'r1', releaseVersion: '1.0', versionStates: [{ version: 1, state: 'FINAL' }] },
            { uuid: 's3', release: 'r3', releaseVersion: HOSTILE, versionStates: [{ version: 1, state: 'SENT' }, { version: 2, state: 'FINAL' }] },
            { uuid: 's4', release: 'r4', releaseVersion: null, versionStates: [{ version: 1, state: 'AMENDED' }] }]
        expect(D.draftReplacesOptions(heads, 'r1')).toEqual([
            { value: 's2:2', label: 'Release 2.0, version 2 (Final)' },
            { value: 's3:2', label: 'Release ' + HOSTILE + ', version 2 (Final)' },
            { value: 's3:1', label: 'Release ' + HOSTILE + ', version 1 (Sent)' }])
        expect(D.draftStartVariables('r1', 'FDA_PREMARKET', { reasonCategory: 'CORRECTION', reasonText: '  fix \n', replaces: 's3:2' }))
            .toEqual({ release: 'r1', kind: 'FDA_PREMARKET', reasonCategory: 'CORRECTION', reasonText: 'fix', replacesSubmission: 's3', replacesVersion: 2 })
        expect(D.draftStartVariables('r1', 'FDA_PREMARKET', { reasonCategory: 'FIRST_VERSION', reasonText: '   ', replaces: null }))
            .toEqual({ release: 'r1', kind: 'FDA_PREMARKET', reasonCategory: 'FIRST_VERSION', reasonText: null, replacesSubmission: null, replacesVersion: null })
    })
    it('(h) record and confirmation lines (F-5)', () => {
        const c = { actor: U1, actorName: 'Ann', confirmedAt: '2026-11-13T06:07:59.999Z' }
        expect(D.confirmationRecordLine(c)).toBe('Reviewed and confirmed ready for submission by Ann on 2026-11-13 06:07 UTC')
        expect(D.confirmationRecordLine({ ...c, actorName: null })).toBe('Reviewed and confirmed ready for submission by removed user on 2026-11-13 06:07 UTC')
        expect(D.draftConfirmationLine(draft({ confirmation: c }), true)).toBe('Confirmed by Ann on 2026-11-13 06:07 UTC; a different person finalizes')
        expect(D.draftConfirmationLine(draft({ confirmation: c }), false)).toBe('Confirmed by Ann on 2026-11-13 06:07 UTC. The organization no longer requires a second confirmer: this confirmation will not be recorded, and anyone who may write can finalize')
        expect(D.draftConfirmationLine(draft({ confirmation: c }), null)).toBe('Confirmed by Ann on 2026-11-13 06:07 UTC')
        expect(D.draftConfirmationLine(draft(), true)).toBeNull()
    })
    it('(i) dialog objects, names one line', () => {
        const N = { componentName: 'Pump', releaseVersion: '1.2.0' }
        const BAD = { componentName: 'Pu\nmp\u202E', releaseVersion: ' 1.2.0\t' }
        const held = draft({ ...AWAIT, confirmation: { actor: 'u1', actorName: 'Bo\u202E\nB', confirmedAt: '2026-11-13T06:09:10Z' } })
        const base = 'Writes v2 of the FDA premarket submission of Pump 1.2.0 from the build of 2026-11-13 06:07 UTC. Nothing is generated again, and a Final version cannot be changed.'
        expect(D.draftFinalizeConfirm(draft(), N, false)).toEqual({ titleText: 'Finalize draft?', text: base, confirmButtonText: 'Finalize' })
        expect(D.draftFinalizeConfirm(draft(), N, true).text).toBe(base)
        expect(D.draftFinalizeConfirm(held, N, true).text).toBe(base + ' The confirmation by Bo B is recorded first, then yours.')
        expect(D.draftFinalizeConfirm(held, N, false).text).toBe(base + ' The organization no longer requires a second confirmer: the confirmation by Bo B will not be recorded, and you are recorded alone.')
        expect(D.draftFinalizeConfirm(held, N, null).text).toBe(base + ' The second-confirmer setting could not be read: whether the confirmation by Bo B is recorded follows the setting as it is now.')
        expect(D.draftFinalizeConfirm(draft(), BAD, false).text).toBe('Writes v2 of the FDA premarket submission of Pu mp 1.2.0 from the build of 2026-11-13 06:07 UTC. Nothing is generated again, and a Final version cannot be changed.')
        expect(D.draftConfirmConfirm(draft(), N)).toEqual({ titleText: 'Confirm draft?', text: 'Confirms the draft of v2 of the FDA premarket submission of Pump 1.2.0 as built on 2026-11-13 06:07 UTC. A different person then finalizes it.', confirmButtonText: 'Confirm' })
        expect(D.draftDiscardConfirm(draft(), N)).toEqual({ titleText: 'Discard draft?', text: 'Discards the draft of v2 of the FDA premarket submission of Pump 1.2.0. Its generated documents are archived; the reason stays in the release history.', confirmButtonText: 'Discard draft' })
        expect(D.draftReturnConfirm(held, N)).toEqual({ titleText: 'Return to draft?', text: 'Returns the draft of v2 of the FDA premarket submission of Pump 1.2.0 to editing. The confirmation by Bo B is dropped.', confirmButtonText: 'Return to draft' })
        expect(D.draftReturnConfirm(draft({ confirmation: { actor: 'u1', actorName: null } }), N).text).toContain('The confirmation by removed user is dropped.')
        const long = D.draftDiscardConfirm(draft(), { componentName: 'x'.repeat(150), releaseVersion: '1.2.0' }).text
        expect(long).toContain('of ' + 'x'.repeat(99) + '\u2026 1.2.0.')
    })
})

// FDAW-16 architecture round 3, section 4 row 13: the readiness rows of the card and the two button terms
// that mirror the gate (3.8, 3.9 texts 8, 9, 15 and 16; F-30). Every title and sentence is compared whole.
describe('FDAW-16 row 13: readinessRows and the readiness terms of draftButtons', () => {
    const T8 = 'Fix the must-fix items, then rebuild the draft'
    const T9 = 'Readiness was not checked for this build; rebuild the draft'
    const T15 = 'Return the draft to editing, fix the must-fix items and rebuild'
    const T16R = 'Readiness was not checked for this build; return the draft to editing and rebuild it'
    const ORG_SENTENCE = 'Assign suppliers changes organization-wide data and needs organization write access, which an'
        + ' organization administrator grants in Organization Settings > Users'
    const row = (rule: string, severity: string, outcome: string, count: number, text: string, verb: string | null) =>
        ({ rule, severity, outcome, count, justified: null, text, verb })
    const SUPPLIER = row('SBOM_SUPPLIER', 'MUST_FIX', 'FAIL', 5, 'Supplier name: 5 of 10 not met', 'ADD_SUPPLIERS')
    const HASH = row('SBOM_HASH', 'MUST_FIX', 'FAIL', 2, 'Component hash: 2 of 3 not met', 'JUSTIFY_HASHES')
    const PASSED = row('SBOM_AUTHOR', 'MUST_FIX', 'PASS', 0, 'SBOM author: Pass', null)
    const VENDORED_M = row('VENDORED_UNDESCRIBED', 'MUST_FIX', 'FAIL', 1, '1 component without an identifier cannot be described in ReARM', null)
    const DEVICE = row('DEVICE_DATES', 'REVIEW', 'FAIL', 1, 'Device end-of-support and end-of-life dates are not both declared', null)
    const withRows = (...rows: any[]) => draft({ readiness: { ruleSetVersion: '1', rows } })
    const one = (r: any, facts: any) => D.readinessRows(withRows(r), facts)[0]

    it('readinessRows: an organization-wide verb by the two facts', () => {
        expect(one(SUPPLIER, { writable: true, canWriteOrg: false })).toEqual({ rule: 'SBOM_SUPPLIER', text: 'Supplier name: 5 of 10 not met',
            tag: 'Must fix', count: 5, verb: 'ADD_SUPPLIERS', verbLabel: 'Assign suppliers', verbDisabled: true, sentence: ORG_SENTENCE, items: [], itemsTruncated: false,
            itemKeys: [], itemKeysTruncated: false, review: null, noSource: null }) // FDAW-173: the verb button, no link
        const writer = one(SUPPLIER, { writable: true, canWriteOrg: true })
        expect([writer.verb, writer.verbDisabled, writer.sentence]).toEqual(['ADD_SUPPLIERS', false, null])
        const reader = one(SUPPLIER, { writable: false, canWriteOrg: false })
        expect([reader.verb, reader.verbLabel, reader.verbDisabled, reader.sentence, reader.count]).toEqual([null, null, false, null, 5])
    })
    it('readinessRows: a component verb, a PASS row and a row without a verb', () => {
        const hash = one(HASH, { writable: true, canWriteOrg: false })
        expect([hash.verb, hash.verbLabel, hash.verbDisabled, hash.sentence]).toEqual(['JUSTIFY_HASHES', 'Justify missing hashes', false, null])
        const passed = one({ ...PASSED, verb: 'ADD_SUPPLIERS' }, { writable: true, canWriteOrg: true })
        expect([passed.verb, passed.tag]).toEqual([null, null])
        const m = one(VENDORED_M, { writable: true, canWriteOrg: true })
        expect([m.verb, m.verbLabel, m.tag]).toEqual([null, null, 'Must fix'])
        expect(one(DEVICE, { writable: true, canWriteOrg: true }).tag).toBe('Review')
        // the verbs and their labels of 3.8, and the three organization-wide ones
        expect(D.READINESS_VERB_LABELS).toEqual({ ADD_SUPPLIERS: 'Assign suppliers', ASSESS_SUPPORT: 'Assess support',
            DESCRIBE_VENDORED: 'Describe vendored code', JUSTIFY_HASHES: 'Justify missing hashes', EDIT_COVER_SUMMARY: 'Edit cover summary',
            ASSESS_FINDINGS: 'Assess findings', CONFIRM_ORG_ASSESSMENTS: 'Confirm for this release' }) // FDAW-165 3.9
        expect(D.ORG_WIDE_VERBS).toEqual(['ADD_SUPPLIERS', 'ASSESS_SUPPORT', 'DESCRIBE_VENDORED'])
        expect(D.readinessRows(draft({ readiness: null }), { writable: true, canWriteOrg: true })).toEqual([])
    })
    it('mustFixOpen and readinessUnchecked', () => {
        expect(D.mustFixOpen(withRows(SUPPLIER, HASH, PASSED, DEVICE))).toBe(2)
        expect(D.mustFixOpen(withRows({ ...PASSED, outcome: 'ERROR' }))).toBe(1)
        expect(D.mustFixOpen(withRows(DEVICE, PASSED))).toBe(0)
        expect(D.readinessUnchecked(draft({ readiness: null }))).toBe(true)
        // readiness absent (not only set to null) also counts as unchecked: `== null` catches undefined too
        expect(D.readinessUnchecked(draft({ readiness: undefined }))).toBe(true)
        expect(D.readinessUnchecked(withRows())).toBe(false)
        expect(D.readinessUnchecked(draft({ readiness: null, job: { state: 'RUNNING' } }))).toBe(false)
        expect(D.readinessUnchecked(draft({ readiness: null, build: null }))).toBe(false)
    })
    it('draftButtons: an open must-fix row disables Finalize and Confirm with text 8, text 15 awaiting', () => {
        expect(b(withRows(SUPPLIER, PASSED), { secondConfirmer: false })).toBe('on on - - off(' + T8 + ')')
        expect(b(withRows(SUPPLIER, PASSED), { secondConfirmer: true })).toBe('on on off(' + T8 + ') - -')
        expect(b(draft({ ...AWAIT, readiness: { ruleSetVersion: '1', rows: [SUPPLIER] } }), { secondConfirmer: true, currentUser: 'u2' }))
            .toBe('- - - on off(' + T15 + ')')
    })
    it('draftButtons: only a REVIEW row failing leaves both enabled', () => {
        expect(b(withRows(DEVICE, PASSED), { secondConfirmer: false })).toBe('on on - - on')
        expect(b(withRows(DEVICE, PASSED), { secondConfirmer: true })).toBe('on on on - -')
    })
    it('FDAW-227 T-18: an open uncontrolled risks row is a review row: it lists its items and refuses nothing', () => {
        const UNCONTROLLED = { rule: 'VULN_UNCONTROLLED', severity: 'REVIEW', outcome: 'FAIL', count: 1, justified: null,
            text: 'Uncontrolled risks in this release: 1 finding assessed as exploitable with the residual risk conclusion'
                + ' not acceptable (uncontrolled risk)', verb: 'ASSESS_FINDINGS',
            items: [{ key: 'CVE-2024-0001|pkg:npm/a@1|EXPLOITABLE', label: 'CVE-2024-0001 on pkg:npm/a@1',
                detail: 'uncontrolled risk, aware since 2026-11-20 (UTC)' }] }
        expect(D.mustFixOpen(withRows(UNCONTROLLED, PASSED))).toBe(0)
        const v = one(UNCONTROLLED, { writable: true, canWriteOrg: true, canWriteFindingAnalysis: true })
        expect(v.tag).toBe('Review')
        expect(v.items).toEqual(['CVE-2024-0001 on pkg:npm/a@1 (uncontrolled risk, aware since 2026-11-20 (UTC))'])
        expect(b(withRows(UNCONTROLLED, PASSED), { secondConfirmer: false })).toBe('on on - - on')
        expect(b(withRows(UNCONTROLLED, PASSED), { secondConfirmer: true })).toBe('on on on - -')
    })
    it('draftButtons: a build without readiness gives text 9, text 16 awaiting', () => {
        expect(b(draft({ readiness: null }), { secondConfirmer: false })).toBe('on on - - off(' + T9 + ')')
        expect(b(draft({ readiness: null }), { secondConfirmer: true })).toBe('on on off(' + T9 + ') - -')
        expect(b(draft({ ...AWAIT, readiness: null }), { secondConfirmer: true, currentUser: 'u2' })).toBe('- - - on off(' + T16R + ')')
        // unchecked is the first of the two terms (the server's order)
        expect(b(draft({ readiness: null }), { secondConfirmer: false })).not.toContain(T8)
    })
    it('draftButtons: the earlier terms win over the readiness terms', () => {
        expect(b({ ...withRows(SUPPLIER), changesSinceBuild: CHANGED }, { secondConfirmer: false })).toBe('on on - - off(' + T16 + ')')
        expect(b({ ...withRows(SUPPLIER), changesSinceBuild: CHANGED }, { secondConfirmer: true })).toBe('on on off(' + T16 + ') - -')
        expect(b(draft({ readiness: null, job: { state: 'NONE' }, build: null }), { secondConfirmer: false })).toBe('on on - - off(' + T16 + ')')
    })
})

describe('FDAW-489 C: one action, one name', () => {
    it('the ADD_SUPPLIERS readiness verb reads as the title of the bulk dialog half it opens', () => {
        expect(D.READINESS_VERB_LABELS.ADD_SUPPLIERS).toBe(bulkDialogTitle('supplier'))
        expect(D.READINESS_VERB_LABELS.ADD_SUPPLIERS).toBe('Assign suppliers')
        expect(D.STALE_COUNT_NOTE).toContain('Assign suppliers counts one per component')
        expect(D.STALE_COUNT_NOTE).not.toContain('Add suppliers')
    })
})

describe('FDAW-172 U-1: draftBlockedLine, the reason a disabled Finalize or Confirm is off, as text', () => {
    const SUPPLIER = { rule: 'SBOM_SUPPLIER', severity: 'MUST_FIX', outcome: 'FAIL', count: 5, justified: null,
        text: 'Supplier name: 5 of 10 not met', verb: 'ADD_SUPPLIERS' }
    const line = (d: any, o: any) => D.draftBlockedLine(D.draftButtons(d, { writable: true, busy: false, lifecycle: 'ASSEMBLED', ...o }))

    it('Finalize off for an open must-fix row', () => {
        expect(line(draft({ readiness: { ruleSetVersion: '1', rows: [SUPPLIER] } }), { secondConfirmer: false }))
            .toBe('Finalize is not available: Fix the must-fix items, then rebuild the draft')
        expect(D.BLOCKED_LINE_SUFFIX).toBe(' is not available: ')
    })
    it('FDAW-224 T-10: Finalize off when the only open row is the SBOM analysis row', () => {
        const SBOM = { rule: 'VULN_SBOM_NOT_ANALYSED', severity: 'MUST_FIX', outcome: 'FAIL', verb: null }
        const d = draft({ readiness: { ruleSetVersion: '10', rows: [SBOM] } })
        expect(D.mustFixOpen(d)).toBe(1)
        expect(line(d, { secondConfirmer: false })).toBe('Finalize is not available: Fix the must-fix items, then rebuild the draft')
    })
    it('Confirm off in EDITING with the second confirmer on and the job not built', () => {
        expect(line(draft({ job: { state: 'NONE' }, build: null }), { secondConfirmer: true })).toBe('Confirm is not available: ' + T16)
    })
    it('Finalize off awaiting confirmation for the same confirmer', () => {
        expect(line(draft(AWAIT), { secondConfirmer: true, currentUser: 'u1' })).toBe('Finalize is not available: ' + T29)
        expect(T29).toBe(D.SAME_CONFIRMER_TITLE)
    })
    it('no line when busy only, when everything is enabled, or when nothing is shown', () => {
        expect(line(draft(), { secondConfirmer: false, busy: true })).toBeNull()
        expect(D.draftButtons(draft(), { writable: true, busy: true, lifecycle: 'ASSEMBLED', secondConfirmer: false }).finalize.disabled).toBe(true)
        expect(line(draft(), { secondConfirmer: false })).toBeNull()
        expect(line(draft(), { secondConfirmer: true })).toBeNull()
        expect(D.draftBlockedLine(D.draftButtons(draft({ readiness: { ruleSetVersion: '1', rows: [SUPPLIER] } }),
            { writable: false, secondConfirmer: false }))).toBeNull()
    })
})

const KINDS = ['profile', 'settings', 'release', 'artifact', 'parent', 'inbound', 'outbound', 'prose', 'narrative', 'displayed', 'doclevel',
    'device', 'support', 'overlay', 'justifications', 'merge', 'documents', 'disclosure', 'preview', 'registryHashOrg', 'registryHash',
    'assessments', 'analysis', 'safety', 'safetyClass'] // FDAW-228: safety; FDAW-456: safetyClass

describe('FDAW-401 moved line kinds', () => {
    it('(a) the table is the 25 kinds, in order', () => {
        expect(D.MOVED_LINE_LABELS.map(([p]) => p)).toEqual(KINDS)
    })
    it('(b) each new kind alone gives its label', () => {
        const cases: [string, string][] = [
            ['preview:FDA_PREMARKET', 'ReARM changed the preview marking of this package kind'],
            ['registryHashOrg:' + U1, 'package registry lookup setting changed'],
            ['registryHash:npm/a@1', 'hashes found in package registries changed'],
            ['assessments:' + U1, 'findings or finding assessments changed'],
            ['analysis:' + U1, 'vulnerability scan state of a release changed'],
            ['safety:x', 'safety levels or the safety impact report changed'],
            // FDAW-456 4.3 item 14: the manufacturer safety class line
            ['safetyClass:' + U1, 'manufacturer safety class changed'],
        ]
        for (const [line, label] of cases) expect(D.movedLineLabels([line])).toEqual([label])
    })
    it('(c) registryHash and registryHashOrg are told apart, in table order', () => {
        expect(D.movedLineLabels(['registryHash:k', 'registryHashOrg:' + U1]))
            .toEqual(['package registry lookup setting changed', 'hashes found in package registries changed'])
    })
    it('(d) the new labels are swept', () => {
        expectSwept(D.movedLineLabels(['preview:x', 'registryHashOrg:x', 'registryHash:x', 'assessments:x', 'analysis:x']).join('\n'))
    })
})

describe('FDAW-401 count and list', () => {
    const NOTE = "The count is of changes since the build and the list is of the kinds of input that differ from it, so the two can differ. "
        + "One input can carry several changes: Assign suppliers counts one per component. "
        + "An input can also be listed without being counted, for example a variant's outbound deliverables, or findings after a catalog update."
    const OV = (n: number) => Array.from({ length: n }, (_, i) => 'overlay:pkg:npm/c' + i + '@1')
    const row = (count: number, movedLines: string[]) => draft({ changesSinceBuild: { count, fingerprintEqual: false, movedLines } })
    it('each row of the texts table', () => {
        const cases: [number, string[], string, string[], string | null][] = [
            [1, ['doclevel:' + U1], '1 change since this build', ['FDA documentation level changed'], null],
            [3, ['doclevel:' + U1, 'overlay:a', 'merge:v'], '3 changes since this build',
                ['FDA documentation level changed', 'manual or rule overlay changed', 'SBOM merge version changed'], null],
            [6, ['doclevel:' + U1, ...OV(2)], '6 changes since this build, in 2 inputs:',
                ['FDA documentation level changed', 'manual or rule overlay changed'], NOTE],
            [3, OV(2), '3 changes since this build, in 1 input:', ['manual or rule overlay changed'], NOTE],
            [1, ['doclevel:' + U1, 'overlay:a'], '1 change since this build, in 2 inputs:',
                ['FDA documentation level changed', 'manual or rule overlay changed'], NOTE],
            [3, ['doclevel:' + U1, 'overlay:pkg:pypi/a@1'], '3 changes since this build, in 2 inputs:',
                ['FDA documentation level changed', 'manual or rule overlay changed'], NOTE],
            [1, ['doclevel:' + U1, 'outbound:' + U1], '1 change since this build, in 2 inputs:',
                ['outbound deliverables changed', 'FDA documentation level changed'], NOTE],
            [2, [], '2 changes since this build', [], null],
        ]
        for (const [count, lines, text, labels, note] of cases) {
            expect(D.draftStaleBanner(row(count, lines))).toEqual({ kind: 'changed', text, labels })
            expect(D.draftStaleCountNote(row(count, lines))).toBe(note)
        }
    })
    it('unchanged, equal fingerprint and not built give no note', () => {
        expect(D.draftStaleCountNote(draft())).toBeNull()
        expect(D.draftStaleCountNote(draft({ changesSinceBuild: { count: 6, fingerprintEqual: true, movedLines: OV(2) } }))).toBeNull()
        expect(D.draftStaleCountNote(draft({ build: null }))).toBeNull()
    })
    it('the note is swept', () => { expectSwept(D.STALE_COUNT_NOTE) })
})

describe('FDAW-401 readiness staleness', () => {
    const T0 = '2026-11-13T06:07:08.123Z'
    const when = submissionDateText(T0)
    const REB = 'Rebuilding: the checks below are of the build of ' + when + ' and may not show changes made since. They update when the rebuild finishes.'
    const FAIL = 'The rebuild failed: the checks below are of the build of ' + when + ' and may not show changes made since. Rebuild the draft to check again.'
    const OUT = 'Inputs changed since this build: the checks below may not show those changes until the draft is rebuilt.'
    const d = (job: any, extra: any = {}) => draft({ job, ...extra })
    const r = (x: any) => [D.readinessStaleness(x), D.readinessStaleText(x), D.readinessStaleTag(x)]
    it('each state', () => {
        expect(r(draft({ build: null, job: { state: 'REQUESTED' } }))).toEqual([null, null, null])
        expect(r(d({ state: 'REQUESTED' }))).toEqual(['rebuilding', REB, 'Rebuilding'])
        expect(r(d({ state: 'RUNNING', startedAt: '2026-11-13T07:00:00Z' }))).toEqual(['rebuilding', REB, 'Rebuilding'])
        expect(r(d({ state: 'FAILED' }))).toEqual(['failed', FAIL, 'Not rechecked'])
        expect(r(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:09.123Z' }))).toEqual(['rebuilding', REB, 'Rebuilding'])
        expect(r(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:07.123Z' }))).toEqual([null, null, null])
        expect(r(d({ state: 'BUILT' }))).toEqual([null, null, null])
        expect(r(d({ state: 'BUILT', startedAt: 'x' }))).toEqual([null, null, null])
        expect(r(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:07.123Z' }, { changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: [] } })))
            .toEqual(['outdated', D.READINESS_STALE_OUTDATED_TEXT, null])
        expect(D.READINESS_STALE_OUTDATED_TEXT).toBe(OUT)
        expect(r(d({ state: 'NONE' }))).toEqual([null, null, null])
    })
    it('the tag hover and the sweep', () => {
        expect(D.readinessStaleTagTitle(draft())).toBe('Result from the build of ' + when)
        expectSwept([REB, FAIL, OUT, 'Rebuilding', 'Not rechecked'].join('\n'))
    })
})

describe('FDAW-537 readiness changed tag', () => {
    const d = (job: any, extra: any = {}) => draft({ job, ...extra })
    const CHANGED1 = { changesSinceBuild: { count: 1, fingerprintEqual: false, movedLines: [] } }
    it('null in every state but outdated', () => {
        expect(D.readinessChangedTag(draft({ build: null, job: { state: 'REQUESTED' } }))).toBeNull()
        expect(D.readinessChangedTag(d({ state: 'REQUESTED' }, CHANGED1))).toBeNull()
        expect(D.readinessChangedTag(d({ state: 'RUNNING', startedAt: '2026-11-13T07:00:00Z' }, CHANGED1))).toBeNull()
        expect(D.readinessChangedTag(d({ state: 'FAILED' }, CHANGED1))).toBeNull()
        expect(D.readinessChangedTag(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:09.123Z' }, CHANGED1))).toBeNull()
        expect(D.readinessChangedTag(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:07.123Z' }))).toBeNull()
        expect(D.readinessChangedTag(d({ state: 'NONE' }, CHANGED1))).toBeNull()
    })
    it('the tag when the inputs changed since the build', () => {
        expect(D.readinessChangedTag(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:07.123Z' }, CHANGED1))).toBe('Changed, rebuild to update')
        // the FDAW-401 grey tag stays null in this state: the row is not greyed
        expect(D.readinessStaleTag(d({ state: 'BUILT', startedAt: '2026-11-13T06:07:07.123Z' }, CHANGED1))).toBeNull()
    })
    it('never says fix or fixed, and is swept', () => {
        expect(D.READINESS_CHANGED_TAG).toBe('Changed, rebuild to update')
        expect(D.READINESS_CHANGED_TAG).not.toMatch(/fix/i)
        expectSwept(D.READINESS_CHANGED_TAG)
    })
})
