// Regulatory submissions (task TEA-30, design 4.6 rows 30, 31 and 35): the product page's rows, the
// lifecycle rule, the version and part rows, the reason check, the confirmations with names in text
// only, the act error text and the History text over the four shapes the server writes.
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest'

vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const {
    canCreateSubmission, manifestDownloadRef, manifestFileName, submissionActErrorText,
    submissionHistoryText, submissionOtherRows, submissionPartRows, submissionReasonError, submissionReleaseRows,
    submissionVersionRows, submissionStateText,
    submissionStateTagType, submissionStateNote, submissionDateText, SUBMISSION_STATE_LABELS,
    submissionActorText, submissionProfileLabel, submissionInStateFilter,
    SUBMISSION_FILTERED_OUT_TEXT, submissionRefLabel, submissionWrittenText, CREATE_LIFECYCLE_REASON,
    SUBMISSION_ACT_KIND_LABELS, DOCUMENTATION_LEVEL_LABELS, DOCUMENTATION_LEVEL_NOT_STATED, NEW_VERSION_REASON_LABELS, DRAFT_STATE_LABELS, DRAFT_JOB_STATE_LABELS,
    submissionLastActWord, submissionCancelConfirm, submissionCancelLabel, submissionCancelHint, submissionCancelKeepText,
    SUBMISSION_CANCEL_CHANGED_TEXT, submissionCancelStillNamed, submissionCancelledDialog, recordSentShownProblem,
    recordSentConsequences, RECORD_SENT_WHAT_HAPPENS_HEADING, submissionReleaseLabel, releasePackageRoute,
    recordSentNumberOf, recordSentNumberHelp, fdaNumberActLabel, zipLeafName,
} = await import('./submissions')
const submissionsModule = await import('./submissions')
const { historyActionLabel } = await import('./fdaLabels')
const { expectSwept, UUID_RE } = await import('./__fixtures__/fdaSweep')
const { TEA_ACT_GATEWAY_TEXT } = await import('./teaPublication')

const A1 = '11111111-1111-4111-8111-111111111111'
const A2 = '22222222-2222-4222-8222-222222222222'
const M1 = '33333333-3333-4333-8333-333333333333'
const releases = [
    { uuid: 'r1', version: '1.0.0', lifecycle: 'ASSEMBLED', createdDate: '2026-10-01T00:00:00Z' },
    { uuid: 'r2', version: '1.1.0', lifecycle: 'DRAFT', createdDate: '2026-10-05T00:00:00Z' },
]
const heads = [
    { uuid: 's1', release: 'r1', kind: 'FDA_PREMARKET', state: 'FINAL', latestVersion: 2 },
    { uuid: 's9', release: 'r-other', releaseVersion: '0.9.0', kind: 'FDA_PREMARKET', state: 'CANCELLED', latestVersion: 1,
        lastActDate: '2026-09-01T00:00:00Z' },
]

describe('the product page rows (row 30)', () => {
    it('joins releases and heads per kind, newest release first, null where none', () => {
        const rows = submissionReleaseRows(releases, heads, ['FDA_PREMARKET', 'TEST_KIND'])
        expect(rows.map(r => r.release)).toEqual(['r2', 'r1'])
        expect(rows[1].byKind.FDA_PREMARKET.uuid).toBe('s1')
        expect(rows[1].byKind.TEST_KIND).toBeNull()
        expect(rows[0].byKind.FDA_PREMARKET).toBeNull()
        expect(rows[1]).toMatchObject({ version: '1.0.0', lifecycle: 'ASSEMBLED' })
    })

    it('lists heads of releases outside the list with their releaseVersion', () => {
        expect(submissionOtherRows(releases, heads)).toEqual([{ uuid: 's9', release: 'r-other', releaseVersion: '0.9.0',
            kind: 'FDA_PREMARKET', state: 'CANCELLED', latestVersion: 1, lastActDate: '2026-09-01T00:00:00Z' }])
    })

    it('allows a create at ASSEMBLED and above only', () => {
        for (const l of ['ASSEMBLED', 'READY_TO_SHIP', 'GENERAL_AVAILABILITY', 'END_OF_SUPPORT']) expect(canCreateSubmission(l), l).toBe(true)
        for (const l of ['DRAFT', 'PENDING', 'REJECTED', 'CANCELLED', null]) expect(canCreateSubmission(l as any), String(l)).toBe(false)
    })
})

// FDAW-63 row 1 (REQ-1): the product panel's client-side state filter and its marker text.
describe('the product panel state filter (FDAW-63)', () => {
    it('passes every head with no filter, and a head in the filtered state only', () => {
        const s1 = heads[0]
        expect(submissionInStateFilter(s1, null)).toBe(true)
        expect(submissionInStateFilter(s1, '')).toBe(true)
        expect(submissionInStateFilter(s1, undefined)).toBe(true)
        expect(submissionInStateFilter(s1, 'FINAL')).toBe(true)
        expect(submissionInStateFilter(s1, 'CANCELLED')).toBe(false)
        expect(submissionInStateFilter(null, 'FINAL')).toBe(false)
    })

    it('names the marker Not in filter', () => {
        expect(SUBMISSION_FILTERED_OUT_TEXT).toBe('Not in filter')
    })
})

const version = (n: number, changes: Record<string, any> = {}) => ({
    submission: 's1', version: n, createdDate: '2026-10-0' + n + 'T00:00:00Z', createdBy: 'u1', reason: null,
    settings: { row: 'set1', revision: 3, source: 'ORGANIZATION', sourceObject: null },
    sbomProfile: { name: 'default', row: null, revision: 0, source: 'DEFAULT', sourceObject: null },
    manifestArtifact: M1, manifestArtifactVersion: '1', manifestSha256: 'a'.repeat(64), manifest: '{}',
    parts: [
        { part: 'AGGREGATE_SBOM', requirement: 'REQUIRED', outcome: 'PRODUCED', artifact: A1, artifactVersion: '1',
            fileName: 'widget-1.0.0-sbom.cdx.json', mediaType: 'application/json', size: 10, sha256: 'b'.repeat(64) },
        { part: 'VEX', requirement: 'OPTIONAL', outcome: 'SKIPPED', skipReason: 'EXCLUDED_BY_SETTINGS', detail: 'VEX excluded' },
        { part: 'RAW_ARTIFACTS', requirement: 'OPTIONAL', outcome: 'REFERENCED', artifact: A2, artifactVersion: null,
            fileName: 'doc.pdf' },
    ],
    ...changes,
})

describe('the version and part rows (row 30)', () => {
    it('versions newest first with their labels and counts', () => {
        const rows = submissionVersionRows({ versions: [version(1), version(2, { reason: 'second' })] })
        expect(rows.map(r => r.version)).toEqual([2, 1])
        expect(rows[0].reason).toBe('second')
        expect(rows[0].settingsLabel).toBe('Organization settings, revision 3')
        expect(rows[0].profileLabel).toBe('default (built-in defaults)')
        // FDAW-24 3.7: Produced counts PRODUCED only; the attached document is REFERENCED
        expect([rows[0].partCount, rows[0].producedCount, rows[0].skippedCount, rows[0].referencedCount]).toEqual([3, 1, 1, 1])
        expect(rows[0].manifestSha256Short).toBe('a'.repeat(12))
    })

    it('parts in manifest order; a SKIPPED part has its reason and detail and no download; PRODUCED has a ref', () => {
        const parts = submissionPartRows(version(1))
        expect(parts.map(p => p.part)).toEqual(['AGGREGATE_SBOM', 'VEX', 'RAW_ARTIFACTS'])
        expect(parts[0].download).toEqual({ uuid: A1, version: 1, fileName: 'widget-1.0.0-sbom.cdx.json' })
        expect(parts[0].outcomeLabel).toBe('Generated')
        expect(parts[1].download).toBeNull()
        expect(parts[1].skipText).toBe('excluded by settings: VEX excluded')
        expect(parts[2].download).toBeNull()
    })

    it('FDAW-318: a generated or referenced file is named and sized as the zip has it; an attached document keeps its stored name', () => {
        expect(zipLeafName('fda/a-b.cdx.json')).toBe('a-b.cdx.json')
        expect(zipLeafName('x.json')).toBe('x.json')
        expect(zipLeafName(null)).toBe('')
        expect(zipLeafName(undefined)).toBe('')
        const zipName = 'GlucoSense-Hub-1.0.0-fda-premarket-v2-aggregate.cdx.json'
        const rows = submissionPartRows({ parts: [
            { part: 'AGGREGATE_SBOM', requirement: 'REQUIRED', outcome: 'REFERENCED', artifact: A1, artifactVersion: '3',
                fileName: 'GlucoSense Hub-1.0.0-fda-tea-aggregate.cdx.json', size: null,
                zipEntryName: 'fda/' + zipName, pinnedSize: 48213 },
            { part: 'VDR', requirement: 'REQUIRED', outcome: 'PRODUCED', artifact: A1, artifactVersion: '1',
                fileName: 'GlucoSense-Hub-1.0.0-fda-premarket-v2-vdr.cdx.json', size: 56331 },
            { part: 'RAW_ARTIFACTS', requirement: 'OPTIONAL', outcome: 'REFERENCED', artifact: A1, artifactVersion: '1',
                fileName: 'report.pdf', size: null,
                zipEntryName: 'fda/GlucoSense-Hub-1.0.0-fda-premarket-v2-raw-001-report.pdf', pinnedSize: 77 },
        ] })
        expect(rows[0].fileName).toBe(zipName)
        expect(rows[0].size).toBe(48213)
        expect(rows[0].download).toEqual({ uuid: A1, version: 3, fileName: zipName })
        // a part without the two fields keeps its recorded name and size
        expect(rows[1].fileName).toBe('GlucoSense-Hub-1.0.0-fda-premarket-v2-vdr.cdx.json')
        expect(rows[1].size).toBe(56331)
        expect(rows[2].fileName).toBe('report.pdf')
        expect(rows[2].size).toBeNull()
        expect(rows[2].download.fileName).toBe('report.pdf')
    })

    it('names the manifest file after the submission and version (D7)', () => {
        expect(manifestFileName(version(2))).toBe('submission-s1-v2-manifest.json')
        expect(manifestDownloadRef(version(2))).toEqual({ uuid: M1, version: 1, fileName: 'submission-s1-v2-manifest.json' })
        expect(manifestDownloadRef(version(2, { manifestArtifactVersion: null }))).toBeNull()
    })
})

describe('the profile label of a named built-in (FDAW-46 row 23)', () => {
    it('reads <name> (built-in) for a built-in ref of any name but default', () => {
        expect(submissionProfileLabel({ name: 'fda', row: null, revision: 0, source: 'DEFAULT', sourceObject: null }))
            .toBe('fda (built-in)')
        expect(submissionProfileLabel({ name: 'fda', row: 'p1', revision: 2, source: null })).toBe('fda (built-in)')
        expect(submissionProfileLabel({ name: 'fda', row: 'p1', revision: 2, source: 'DEFAULT' })).toBe('fda (built-in)')
        expect(submissionProfileLabel({ name: 'fda', row: 'p1', revision: 3, source: 'ORGANIZATION' }))
            .toBe('fda (organization settings, revision 3)')
        expect(submissionProfileLabel({ name: 'default', row: null, revision: 0, source: 'DEFAULT' }))
            .toBe('default (built-in defaults)')
        expect(submissionProfileLabel({ name: null, row: null, source: 'DEFAULT' })).toBe(' (built-in defaults)')
    })

    it('a ref naming no stored row reads built-in whatever its source (mutation)', () => {
        expect(submissionProfileLabel({ name: 'fda', row: null, revision: 0, source: 'ORGANIZATION' })).toBe('fda (built-in)')
        expect(submissionProfileLabel({ name: 'default', row: null, revision: 0, source: 'ORGANIZATION' }))
            .toBe('default (built-in defaults)')
    })

    it('a version that applied the built-in fda labels it built-in; the settings label is unchanged', () => {
        const rows = submissionVersionRows({ versions: [version(1, { sbomProfile: { name: 'fda', row: null, revision: 0,
            source: 'DEFAULT', sourceObject: null } })] })
        expect(rows[0].profileLabel).toBe('fda (built-in)')
        expect(rows[0].settingsLabel).toBe('Organization settings, revision 3')
    })
})

describe('the reason check (row 30)', () => {
    it('requires a reason where asked, bounds it at 2048, and refuses control characters but TAB, LF and CR', () => {
        expect(submissionReasonError('', true)).toBe('A reason is required')
        expect(submissionReasonError('   ', true)).toBe('A reason is required')
        expect(submissionReasonError('', false)).toBeNull()
        expect(submissionReasonError('x'.repeat(2049), false)).toBe('At most 2048 characters')
        expect(submissionReasonError('x'.repeat(2048), true)).toBeNull()
        expect(submissionReasonError('a\u0001b', false)).toBe('Control characters are not allowed')
        expect(submissionReasonError('a\tb\nc\rd', true)).toBeNull()
    })

    // FDAW-173 T-13a (F-3): the server's shared rule: DEL, C1 and format characters too, on the untrimmed value
    it('refuses DEL, C1 and format characters, and keeps accented text and a no-break space', () => {
        for (const t of ['a\u007fb', 'a\u0085b', 'a\u202eb', 'a\u200bb', '\ufeffabc']) {
            expect(submissionReasonError(t, true), JSON.stringify(t)).toBe('Control characters are not allowed')
        }
        expect(submissionReasonError('caf\u00e9 a\u00a0b', true)).toBeNull()
    })
})

describe('the confirmations and the act error text (row 31)', () => {
    const preview = { nextVersion: 3, plan: [{ part: 'AGGREGATE_SBOM', selection: 'INCLUDE' }, { part: 'VEX', selection: 'EXCLUDE' }],
        sbomProfile: { name: 'top', row: 'p', revision: 1, source: 'ORGANIZATION' },
        settings: { row: 'set1', revision: 3, source: 'ORGANIZATION' } }
    const names = { componentName: '<b>x</b>', releaseVersion: '1.2.0' }

    it('answers the gateway sentence for a 503 and the parsed message otherwise', () => {
        expect(submissionActErrorText({ networkError: { statusCode: 503 }, message: 'x' })).toBe(TEA_ACT_GATEWAY_TEXT)
        expect(submissionActErrorText(new Error('Release widget 1.2.0 (u): the submission is at v3, not v2; reload it before resubmitting')))
            .toBe('Release widget 1.2.0 (u): the submission is at v3, not v2; reload it before resubmitting')
    })

    it('answers the refusal alone for the two-entry rejection of a non-null act (round 4, 3.7.1)', () => {
        const refusal = 'Release widget 1.2.0 (u): the submission is at v3, not v2; reload it before resubmitting'
        const NULL_TEXT = "The field at path '/finalizeDraft' was declared as a non null type, but the code involved "
            + 'in retrieving data has wrongly returned a null value.  The graphql specification requires that the parent '
            + 'field be set to null, or if that is non nullable that it bubble up null to its parent and so on. The '
            + "non-nullable type is 'SubmissionActResult' within parent type 'Mutation'"
        const err = Object.assign(new Error(refusal + '\n' + NULL_TEXT), { errors: [
            { message: refusal, extensions: { classification: 'BAD_REQUEST' } },
            { message: NULL_TEXT, path: ['finalizeDraft'], extensions: { classification: 'NullValueInNonNullableField' } },
        ] })
        expect(submissionActErrorText(err)).toBe(refusal)
    })
})

describe('the History text (row 35)', () => {
    // FDAW-78 row 12 (REQ-66): the Action word and the details in words, from the unchanged stored values.
    const row = (rua: string | null, oldValue: string | null, newValue: string | null, objectId = A1) =>
        ({ rus: 'SUBMISSION', rua, oldValue, newValue, objectId })
    const both = (r: any) => [historyActionLabel(r), submissionHistoryText(r)]

    it('the eight shapes of the table in 3.4, in order', () => {
        const outs = [
            both(row('ADDED', null, 'FDA_PREMARKET v1')),
            both(row('CHANGED', 'FDA_PREMARKET v1', 'FDA_PREMARKET v2')),
            both(row('CHANGED', 'CANCELLED', 'FINAL v3')),
            both(row('REMOVED', 'FINAL v2', 'CANCELLED')),
            both(row('REMOVED', 'ACTIVE v1', 'WITHDRAWN')),
            both(row('ADDED', null, 'FDA_PREMARKET draft')),
            both(row('REMOVED', 'FDA_PREMARKET draft', null)),
            both(row('CHANGED', 'x y z', 'q')),
        ]
        expect(outs).toEqual([
            ['Created', 'FDA premarket submission: version 1 created'],
            ['Created', 'FDA premarket submission: version 2 created, replacing version 1'],
            ['Created', 'Regulatory submission: version 3 created after a cancellation'],
            ['Cancelled', 'Regulatory submission: version 2 cancelled'],
            ['Withdrawn', 'Regulatory submission: version 1 withdrawn'],
            ['Draft started', 'FDA premarket submission: draft started'],
            ['Draft discarded', 'FDA premarket submission: draft discarded'],
            ['Changed', 'Regulatory submission updated'],
        ])
        expectSwept(outs.flat().join('\n'))
    })

    // FDAW-101 C12: the reason the server wrote on a draft event (its message) follows the started and discarded texts
    it('the message of a draft started or discarded follows its text; a blank one and other rows add nothing', () => {
        const m = (r: any, message: any) => ({ ...r, message })
        expect(submissionHistoryText(m(row('ADDED', null, 'FDA_PREMARKET draft'), 'First <b>cut</b>')))
            .toBe('FDA premarket submission: draft started: First <b>cut</b>')
        expect(submissionHistoryText(m(row('REMOVED', 'FDA_PREMARKET draft', null), ' typo ')))
            .toBe('FDA premarket submission: draft discarded: typo')
        expect(submissionHistoryText(m(row('REMOVED', 'FDA_PREMARKET draft', null), '   ')))
            .toBe('FDA premarket submission: draft discarded')
        expect(submissionHistoryText(m(row('ADDED', null, 'FDA_PREMARKET v1'), 'why'))).toBe('FDA premarket submission: version 1 created')
        expect(submissionHistoryText(m(row('ADDED', null, 'FDA_PREMARKET draft'), null))).toBe('FDA premarket submission: draft started')
    })

    it('an unknown kind humanized; an empty value never the uuid; null rows do not throw', () => {
        expect(submissionHistoryText(row('ADDED', null, 'EU_MDR v1'))).toBe('Eu mdr submission: version 1 created')
        const empty = row('ADDED', null, '', '3bef7cde-2edb-47cb-aa4e-94487c2cdced')
        expect(both(empty)).toEqual(['Added', 'Regulatory submission updated'])
        expect(submissionHistoryText({ rua: 'CHANGED', oldValue: 'x y z', newValue: 'q' })).toBe('Regulatory submission updated')
        expect(historyActionLabel(null)).toBe('')
        expect(historyActionLabel(undefined)).toBe('')
        expect(submissionHistoryText(null)).toBe('Regulatory submission updated')
        expect(submissionHistoryText(undefined)).toBe('Regulatory submission updated')
        expect(submissionHistoryText(empty)).not.toMatch(UUID_RE)
        expect(empty.objectId).toMatch(UUID_RE)
    })

    // FDAW-10 row 20 (REQ-200): a version recorded as sent, superseded by a replacement, withdrawn at FDA.
    it('FDAW-10 row 20: Sent, Superseded and Withdrawn in words; an unknown shape still falls back', () => {
        const outs = [
            both(row('CHANGED', 'FINAL v1', 'SENT v1')),
            both(row('CHANGED', 'SENT v1', 'SUPERSEDED v1')),
            both(row('REMOVED', 'SENT v1', 'WITHDRAWN')),
        ]
        expect(outs).toEqual([
            ['Sent', 'Regulatory submission: version 1 sent'],
            ['Superseded', 'Regulatory submission: version 1 superseded'],
            ['Withdrawn', 'Regulatory submission: version 1 withdrawn'],
        ])
        expectSwept(outs.flat().join('\n'))
        // two states of different versions is not this shape
        expect(both(row('CHANGED', 'SENT v1', 'SUPERSEDED v2'))).toEqual(['Changed', 'Regulatory submission updated'])
        expect(both(row('CHANGED', 'x y z', 'q'))).toEqual(['Changed', 'Regulatory submission updated'])
    })

    it('other scopes: the action label, an unknown action humanized', () => {
        expect(historyActionLabel({ rus: 'LIFECYCLE', rua: 'CHANGED' })).toBe('Changed')
        expect(historyActionLabel({ rus: 'ARTIFACT', rua: 'UPDATED' })).toBe('Updated')
        expect(historyActionLabel({ rus: 'NOTES', rua: 'ARCHIVED' })).toBe('Archived')
        expectSwept(['Changed', 'Updated', 'Archived', submissionHistoryText(row('ADDED', null, 'EU_MDR v1'))].join('\n'))
    })
})

/** FDAW-78 row 14 (REQ-67): the settings reference, the act result and the lifecycle reason in words. */
describe('the Create dialogs in words (FDAW-78 row 14)', () => {
    it('submissionRefLabel names the source and the revision in words', () => {
        expect(submissionRefLabel({ source: 'COMPONENT', row: 'x', revision: 0 }, {}, 'product')).toBe('this product\'s own settings, revision 0')
        expect(submissionRefLabel(null)).toBe('built-in defaults')
        expect(submissionProfileLabel({ name: 'fda', row: 'p1', revision: 2, source: 'ORGANIZATION' })).toBe('fda (organization settings, revision 2)')
    })

    it('the act result, the lifecycle reason and the Settings cell', () => {
        expect(submissionWrittenText({ version: { version: 1 }, outcome: 'CREATED' })).toBe('Version 1 created.')
        expect(submissionWrittenText({ version: { version: 2 }, outcome: 'RESUBMITTED' })).toBe('Version 2 created.')
        expect(submissionWrittenText({})).toBe('Submission created.')
        expect(submissionWrittenText(null)).toBe('Submission created.')
        expect(CREATE_LIFECYCLE_REASON).toBe('The release must be Assembled or later')
        const rows = submissionVersionRows({ versions: [version(1, { settings: { row: 'r', revision: 0, source: 'COMPONENT' } })] }, {}, 'product')
        expect(rows[0].settingsLabel).toBe('This product\'s own settings, revision 0')
    })
})

describe('the head state texts (FDAW-8)', () => {
    it('labels the six states and the CANCELLED outcome', () => {
        expect(SUBMISSION_STATE_LABELS).toEqual({ FINAL: 'Final', SENT: 'Sent', AMENDED: 'Amended', SUPERSEDED: 'Superseded',
            WITHDRAWN: 'Withdrawn', CANCELLED: 'Cancelled' })
        // FDAW-32 row 3 (a): the four label tables of the draft flow, as whole objects
        expect(SUBMISSION_ACT_KIND_LABELS).toEqual({ START_DRAFT: 'Draft started', DISCARD_DRAFT: 'Draft discarded',
            RETURN_TO_DRAFT: 'Returned to draft', CONFIRM: 'Confirmed', FINALIZE: 'Finalized', RECORD_SENT: 'Recorded as sent',
            FDA_NUMBER_ADDED: 'FDA number added', TIMELINE_ENTRY: 'Timeline entry', AMENDED: 'Amended', SUPERSEDED: 'Superseded',
            WITHDRAW: 'Withdrawn', CANCEL: 'Cancelled', MIGRATED: 'Migrated', CHANGE_DRAFT_REASON: 'Draft reason changed',
            CHANGE_DRAFT_DOCUMENTATION_LEVEL: 'Documentation level changed' })
        // FDAW-230 T-17: the documentation level labels and the text of none stated
        expect(DOCUMENTATION_LEVEL_LABELS).toEqual({ BASIC: 'Basic', ENHANCED: 'Enhanced' })
        expect(DOCUMENTATION_LEVEL_NOT_STATED).toBe('Not stated')
        expect(NEW_VERSION_REASON_LABELS).toEqual({ FIRST_VERSION: 'First version', FDA_REQUEST_RESPONSE: 'Response to an FDA request',
            CORRECTION: 'Correction', OTHER: 'Other' })
        expect(DRAFT_STATE_LABELS).toEqual({ EDITING: 'Editing', AWAITING_CONFIRMATION: 'Awaiting second confirmation' })
        expect(DRAFT_JOB_STATE_LABELS).toEqual({ NONE: 'Not built yet', REQUESTED: 'Rebuild requested', RUNNING: 'Rebuilding',
            BUILT: 'Built', FAILED: 'Rebuild failed' })
    })

    it('reads FINAL without a confirmation record, a migrated head as legacy, and any other state as its label', () => {
        expect(submissionStateText({ state: 'FINAL', legacyState: null })).toBe('Final (no confirmation record) - not sent')
        expect(submissionStateText({ state: 'FINAL', legacyState: 'ACTIVE' })).toBe('Final (legacy, no confirmation record) - not sent')
        const d = '2026-09-03T00:00:00Z'
        expect(submissionStateText({ state: 'CANCELLED', legacyState: 'WITHDRAWN', withdrawnDate: d }))
            .toBe('Cancelled (legacy: withdrawn ' + submissionDateText(d) + ')')
        expect(submissionStateText({ state: 'CANCELLED', legacyState: null })).toBe('Cancelled')
        expect(submissionStateText({ state: 'SUPERSEDED' })).toBe('Superseded')
        // FDAW-78 X1: an unknown state reads humanized
        expect(submissionStateText({ state: 'SOMETHING_NEW' })).toBe('Something new')
        // FDAW-32 row 3 (b): Final - not sent from the newest version's confirmations only
        expect(submissionStateText({ state: 'FINAL', latestVersion: 2, versions: [{ version: 1, confirmations: [] },
            { version: 2, confirmations: [{ confirmedAt: 'x' }] }] })).toBe('Final - not sent')
        expect(submissionStateText({ state: 'FINAL', latestVersion: 2, versions: [{ version: 1, confirmations: [{ confirmedAt: 'x' }] },
            { version: 2, confirmations: [] }] })).toBe('Final (no confirmation record) - not sent')
        const latest = { version: 2, confirmations: [{ confirmedAt: 'x' }] }
        expect(submissionStateText({ state: 'FINAL', latestVersion: 2, latest })).toBe('Final - not sent')
        expect(submissionStateText({ state: 'FINAL', latestVersion: 2, legacyState: 'ACTIVE', latest })).toBe('Final - not sent')
        expect(submissionStateText({ state: 'FINAL', latestVersion: 2, legacyState: 'ACTIVE', latest: { version: 2, confirmations: [] } }))
            .toBe('Final (legacy, no confirmation record) - not sent')
    })

    it('colours FINAL and SENT green, CANCELLED and WITHDRAWN amber, the rest plain', () => {
        for (const s of ['FINAL', 'SENT']) expect(submissionStateTagType(s), s).toBe('success')
        for (const s of ['CANCELLED', 'WITHDRAWN']) expect(submissionStateTagType(s), s).toBe('warning')
        for (const s of ['AMENDED', 'SUPERSEDED', null]) expect(submissionStateTagType(s as any), String(s)).toBe('default')
    })

    it('notes a cancelled head from its newest CANCEL act, a legacy one from the triple, and nothing otherwise', () => {
        const acts = [
            { kind: 'CANCEL', actedAt: '2026-10-01T00:00:00Z', actorName: 'Ann', reasonText: 'older' },
            { kind: 'FINALIZE', actedAt: '2026-10-02T00:00:00Z', actorName: 'Ann', reasonText: 'again' },
            { kind: 'CANCEL', actedAt: '2026-10-03T00:00:00Z', actorName: 'Bob', reasonText: 'newest' },
        ]
        expect(submissionStateNote({ state: 'CANCELLED', acts })).toEqual({
            lead: 'Cancelled on ' + submissionDateText('2026-10-03T00:00:00Z') + ' by Bob:', reason: 'newest' })
        expect(submissionStateNote({ state: 'CANCELLED', legacyState: 'WITHDRAWN', acts: [],
            withdrawnDate: '2026-09-03T00:00:00Z', withdrawReason: 'old' }))
            .toEqual({ lead: 'Withdrawn on ' + submissionDateText('2026-09-03T00:00:00Z') + ':', reason: 'old' })
        expect(submissionStateNote({ state: 'FINAL', acts })).toBeNull()
        expect(submissionStateNote({ state: 'CANCELLED', acts: [] })).toBeNull()
        // a WITHDRAWN head never reads the legacy triple: V107 moved every legacy withdrawal to CANCELLED
        expect(submissionStateNote({ state: 'WITHDRAWN', acts: [], withdrawnDate: '2026-09-03T00:00:00Z', withdrawReason: null }))
            .toBeNull()
        expect(submissionStateNote({ state: 'WITHDRAWN', acts: [], withdrawnDate: null, withdrawReason: 'old, no date' }))
            .toBeNull()
    })
})

// Task FDAW-4 (T5): the actor as the page shows it (B14) and the KIND_DISABLED explanation (B18).
describe('the actor text and the switched-off kind sentence (FDAW-4)', () => {
    const U = 'd961c662-0000-4000-8000-000000000001'

    it('submissionActorText: the name; removed user for a uuid without one; nothing for neither', () => {
        expect(submissionActorText('Ada Lovelace', U)).toBe('Ada Lovelace')
        expect(submissionActorText(null, U)).toBe('removed user')
        expect(submissionActorText('', U)).toBe('removed user')
        expect(submissionActorText(null, null)).toBe('')
        expect(submissionActorText(undefined, undefined)).toBe('')
    })

    // Round 4 (D8, T5) and functional F-3: the cancelled block names the canceller by the same rule.
    it('submissionStateNote names the canceller through submissionActorText, never the uuid', () => {
        const at = '2026-10-03T00:00:00Z'
        const other = 'aaaaaaaa-0000-4000-8000-000000000002'
        const noName = submissionStateNote({ state: 'CANCELLED', lastActBy: other, lastActByName: 'Someone Else',
            acts: [{ kind: 'CANCEL', actedAt: at, actor: U, actorName: null, reasonText: 'recalled' }] })
        expect(noName).toEqual({ lead: 'Cancelled on ' + submissionDateText(at) + ' by removed user:', reason: 'recalled' })
        expect(noName!.lead).not.toContain(U)
        const named = submissionStateNote({ state: 'CANCELLED',
            acts: [{ kind: 'CANCEL', actedAt: at, actor: U, actorName: 'Bob', reasonText: 'r' }] })
        expect(named!.lead).toBe('Cancelled on ' + submissionDateText(at) + ' by Bob:')
        const legacy = submissionStateNote({ state: 'CANCELLED', legacyState: 'WITHDRAWN', acts: [],
            withdrawnDate: '2026-09-03T00:00:00Z', withdrawReason: 'old' })
        expect(legacy).toEqual({ lead: 'Withdrawn on ' + submissionDateText('2026-09-03T00:00:00Z') + ':', reason: 'old' })
    })

    it('F-3: a canceller with no stored name who is the head\'s last actor reads as the head\'s resolved name', () => {
        const at = '2026-10-03T00:00:00Z'
        const note = submissionStateNote({ state: 'CANCELLED', lastActBy: U, lastActByName: 'ada@org.example',
            acts: [{ kind: 'CANCEL', actedAt: at, actor: U, actorName: '', reasonText: 'r' }] })
        expect(note!.lead).toBe('Cancelled on ' + submissionDateText(at) + ' by ada@org.example:')
        expect(note!.lead).not.toContain(U)
    })

    it('submissionVersionRows carries createdByName', () => {
        const rows = submissionVersionRows({ versions: [version(1, { createdBy: U, createdByName: 'Ada Lovelace' }),
            version(2, { createdBy: U })] })
        expect(rows.map(r => r.createdByName)).toEqual([null, 'Ada Lovelace'])
        expect(rows.map(r => r.createdBy)).toEqual([U, U])
    })
})

// FDAW-32 row 3 (c) to (e): the last act's word, the Cancel dialog and the release label with every name on
// one line, and the one-click names gone from the module.
describe('the draft flow words (FDAW-32 row 3)', () => {
    const NAMES = { componentName: 'Pump', releaseVersion: '1.2.0' }
    const BAD = { componentName: 'Pu\nmp\u202E', releaseVersion: ' 1.2.0\t' }

    it('(c) submissionLastActWord from lastAct, Last act without one, an unknown kind humanized', () => {
        expect(submissionLastActWord({ lastAct: { kind: 'FINALIZE' } })).toBe('Finalized')
        expect(submissionLastActWord({ lastAct: { kind: 'CANCEL' } })).toBe('Cancelled')
        expect(submissionLastActWord({ lastAct: null })).toBe('Last act')
        expect(submissionLastActWord({})).toBe('Last act')
        expect(submissionLastActWord({ lastAct: { kind: 'SOMETHING_NEW' } })).toBe('Something new')
    })

    it('(c2) FDAW-367: the last act names its version when it is not the latest', () => {
        const T = '2026-12-18T10:46:22.123Z'
        const acts = (kind: string, extra: any = {}) => [
            { kind: 'RECORD_SENT', cause: 'USER', version: 1, actedAt: '2026-11-15T09:00:00Z' },
            { kind: 'FINALIZE', cause: 'USER', version: 2, actedAt: '2026-12-01T09:00:00Z' },
            { kind, cause: 'USER', version: 1, actedAt: T, ...extra }]
        const head = (kind: string, extra: any = {}, over: any = {}) =>
            ({ latestVersion: 2, lastAct: { kind, actedAt: T }, acts: acts(kind, extra), ...over })
        expect(submissionLastActWord(head('WITHDRAW'))).toBe('Withdrawn (v1)')
        expect(submissionLastActWord(head('FDA_NUMBER_ADDED'))).toBe('FDA number added (v1)')
        expect(submissionLastActWord(head('TIMELINE_ENTRY'))).toBe('Timeline entry (v1)')
        // an act on the latest version names none
        expect(submissionLastActWord({ ...head('FINALIZE'), lastAct: { kind: 'FINALIZE', actedAt: '2026-12-01T09:00:00Z' } })).toBe('Finalized')
        // microseconds on the act against milliseconds on lastAct still match
        expect(submissionLastActWord(head('WITHDRAW', { actedAt: '2026-12-18T10:46:22.123456Z' }))).toBe('Withdrawn (v1)')
        // no match: other instant, no acts, SYSTEM cause, null version
        expect(submissionLastActWord(head('WITHDRAW', { actedAt: '2026-12-18T10:46:23Z' }))).toBe('Withdrawn')
        expect(submissionLastActWord(head('WITHDRAW', {}, { acts: undefined }))).toBe('Withdrawn')
        expect(submissionLastActWord(head('WITHDRAW', { cause: 'SYSTEM' }))).toBe('Withdrawn')
        expect(submissionLastActWord(head('WITHDRAW', { version: null }))).toBe('Withdrawn')
        // two acts at the same instant: the newest in served order wins
        expect(submissionLastActWord({ latestVersion: 4, lastAct: { kind: 'WITHDRAW', actedAt: T }, acts: [
            { kind: 'WITHDRAW', cause: 'USER', version: 1, actedAt: T },
            { kind: 'WITHDRAW', cause: 'USER', version: 3, actedAt: T }] })).toBe('Withdrawn (v3)')
        // an unreadable instant
        expect(submissionLastActWord(head('WITHDRAW', {}, { lastAct: { kind: 'WITHDRAW', actedAt: 'garbage' } }))).toBe('Withdrawn')
    })

    it('(d) submissionCancelConfirm and submissionReleaseLabel, names on one line', () => {
        const base = 'Marks v2 of the FDA premarket submission of Pump 1.2.0 as Cancelled. Nothing is sent to FDA or withdrawn there, '
            + 'and no version or file is deleted. This cannot be undone: v2 can no longer be recorded as sent; a draft finalized '
            + 'as v3 can be sent instead. The record of review of v2 will list the cancellation, so a zip of v2 downloaded '
            + 'before then no longer counts for archiving.'
        const head = { kind: 'FDA_PREMARKET', latestVersion: 2 }
        expect(submissionCancelConfirm(head, NAMES)).toEqual({ titleText: 'Cancel v2?', text: base, confirmButtonText: 'Cancel v2' })
        expect(submissionCancelConfirm({ ...head, currentSentVersion: 1 }, NAMES).text).toBe(base + ' v1 stays Sent to FDA.')
        expect(submissionCancelConfirm({ ...head, currentSentVersion: 2 }, NAMES).text).toBe(base)
        expect(submissionCancelConfirm(head, BAD).text)
            .toMatch(/^Marks v2 of the FDA premarket submission of Pu mp 1\.2\.0 as Cancelled\./)
        expect(submissionCancelConfirm(head, NAMES).text).not.toContain('every version and document is kept')
        expect(submissionReleaseLabel({ componentName: null, releaseVersion: '1.2.0' })).toBe('1.2.0')
    })

    it('(e) the one-click names are not exported', () => {
        const keys = Object.keys(submissionsModule)
        expect(keys).toContain('submissionCancelConfirm')
        for (const k of ['SUBMISSION_ACT_LABELS', 'submissionCreateConfirm', 'submissionResubmitConfirm', 'submissionWithdrawConfirm',
            'submissionKindDisabledText']) expect(keys, k).not.toContain(k)
    })
})

// FDAW-10 row 17 (REQ-200): the Regulatory card's texts after Record as sent, the label maps of the four
// acts, the note under a head and the line of an earlier Sent version.
describe('the Regulatory card texts (FDAW-10 row 17)', () => {
    const {
        FDA_SUBMISSION_TYPE_LABELS, TIMELINE_ENTRY_KIND_LABELS, FDA_DECISION_LABELS, submissionDayText, localDayOf,
        submissionSentLine, submissionVersionStateText,
    } = submissionsModule
    const W = 'aaaaaaaa-0000-4000-8000-00000000000a'
    const sent = (changes: Record<string, any> = {}) => ({ state: 'SENT', latestVersion: 1, currentSentVersion: 1,
        versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-15' }], ...changes })

    it('the three label maps cover their Pro enums exactly, in order', async () => {
        const { enumValuesOf, proSchema } = await import('./schemaDriftSupport')
        expect(FDA_SUBMISSION_TYPE_LABELS).toEqual({ K510_TRADITIONAL: '510(k) Traditional', K510_SPECIAL: '510(k) Special',
            K510_ABBREVIATED: '510(k) Abbreviated', DE_NOVO: 'De Novo', PMA: 'PMA', PMA_SUPPLEMENT: 'PMA supplement', PDP: 'PDP',
            HDE: 'HDE', PRE_SUBMISSION: 'Pre-Submission' })
        expect(TIMELINE_ENTRY_KIND_LABELS).toEqual({ AI_REQUEST_RECEIVED: 'AI request received', RESPONSE_SENT: 'Response sent',
            DECISION: 'Decision' })
        expect(FDA_DECISION_LABELS).toEqual({ CLEARED: 'Cleared', NOT_CLEARED: 'Not cleared' })
        if (proSchema) {
            expect(Object.keys(FDA_SUBMISSION_TYPE_LABELS)).toEqual(enumValuesOf(proSchema, 'FdaSubmissionType'))
            expect(Object.keys(TIMELINE_ENTRY_KIND_LABELS)).toEqual(enumValuesOf(proSchema, 'TimelineEntryKind'))
            expect(Object.keys(FDA_DECISION_LABELS)).toEqual(enumValuesOf(proSchema, 'FdaDecision'))
        }
    })

    it('each state text from the entry of latestVersion: SENT with and without a number, WITHDRAWN, AMENDED, SUPERSEDED', () => {
        expect(submissionStateText(sent())).toBe('Sent to FDA 2026-11-15')
        expect(submissionStateText(sent({ fdaNumber: 'K263456' }))).toBe('Sent to FDA 2026-11-15 (K263456)')
        expect(submissionStateText({ state: 'WITHDRAWN', latestVersion: 1,
            versionStates: [{ version: 1, state: 'WITHDRAWN', sentDate: '2026-11-15', withdrawnDate: '2026-11-20' }] }))
            .toBe('Withdrawn at FDA 2026-11-20')
        expect(submissionStateText({ state: 'AMENDED', latestVersion: 1, versionStates: [{ version: 1, state: 'AMENDED', byVersion: 2 }] }))
            .toBe('Amended by v2')
        expect(submissionStateText({ state: 'SUPERSEDED', latestVersion: 1,
            versionStates: [{ version: 1, state: 'SUPERSEDED', replacedBy: { releaseVersion: '2.4.1', version: 1 } }] }))
            .toBe('Superseded by 2.4.1 v1')
        expect(submissionStateText({ state: 'SUPERSEDED', latestVersion: 1, versionStates: [{ version: 1, state: 'SUPERSEDED', byVersion: 3 }] }))
            .toBe('Superseded by v3')
        // the dates of another version are never the head's
        expect(submissionStateText({ state: 'SENT', latestVersion: 2, currentSentVersion: 2,
            versionStates: [{ version: 1, state: 'AMENDED', sentDate: '2026-11-01', byVersion: 2 }, { version: 2, state: 'SENT', sentDate: '2026-11-15' }] }))
            .toBe('Sent to FDA 2026-11-15')
        for (const s of ['AMENDED', 'SUPERSEDED']) expect(submissionStateTagType(s), s).toBe('default')
    })

    it('the version history State cell: each entry by the texts of the tag, FINAL by that version\'s confirmations', () => {
        const head = { state: 'FINAL', latestVersion: 2, currentSentVersion: 1, fdaNumber: 'K263456',
            versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-15' }, { version: 2, state: 'FINAL' }] }
        expect(submissionVersionStateText(head, { version: 1 })).toBe('Sent to FDA 2026-11-15 (K263456)')
        expect(submissionVersionStateText(head, { version: 2, confirmations: [{ confirmedAt: 'x' }] })).toBe('Final - not sent')
        expect(submissionVersionStateText(head, { version: 3 })).toBe('')
    })

    it('F-4: the line of an earlier Sent version, on a FINAL and on a CANCELLED head; none on a SENT head or without one', () => {
        const states = [{ version: 1, state: 'SENT', sentDate: '2026-11-15' }, { version: 2, state: 'FINAL' }]
        expect(submissionSentLine({ state: 'FINAL', latestVersion: 2, currentSentVersion: 1, fdaNumber: 'K263456', versionStates: states }))
            .toBe('v1 sent to FDA 2026-11-15 (K263456)')
        expect(submissionSentLine({ state: 'CANCELLED', latestVersion: 2, currentSentVersion: 1, fdaNumber: 'K263456',
            versionStates: [states[0], { version: 2, state: 'CANCELLED' }] })).toBe('v1 sent to FDA 2026-11-15 (K263456)')
        expect(submissionSentLine(sent({ fdaNumber: 'K263456' }))).toBeNull()
        expect(submissionSentLine({ state: 'FINAL', latestVersion: 2, currentSentVersion: null, versionStates: states })).toBeNull()
    })

    it('F-2: the note is the act that made the state, on the latest version only', () => {
        const withdraw = { uuid: 'w1', kind: 'WITHDRAW', cause: 'USER', version: 1, declaredDate: '2026-11-20', actor: W, actorName: 'Ann',
            actedAt: '2026-11-21T10:00:00Z', reasonText: 'pulled' }
        const plain = { state: 'WITHDRAWN', latestVersion: 1, withdrawnDate: '2026-01-01T00:00:00Z', withdrawReason: 'legacy',
            acts: [{ uuid: 's1', kind: 'RECORD_SENT', cause: 'USER', version: 1 }, withdraw] }
        expect(submissionStateNote(plain)).toEqual({ lead: 'Withdrawn at FDA on 2026-11-20 by Ann:', reason: 'pulled' })
        // v1 cancelled, v2 finalized, sent and withdrawn: the WITHDRAW of v2, never v1's CANCEL
        const twice = { state: 'WITHDRAWN', latestVersion: 2, acts: [
            { uuid: 'c1', kind: 'CANCEL', cause: 'USER', version: 1, actedAt: '2026-11-02T00:00:00Z', actorName: 'Bob', reasonText: 'v1 off' },
            { ...withdraw, version: 2 }] }
        expect(submissionStateNote(twice)).toEqual({ lead: 'Withdrawn at FDA on 2026-11-20 by Ann:', reason: 'pulled' })
        // a CANCELLED head: the CANCEL of latestVersion, the older CANCEL of v1 ignored though it is newer in the list
        const cancelled = { state: 'CANCELLED', latestVersion: 2, acts: [
            { uuid: 'c2', kind: 'CANCEL', cause: 'USER', version: 2, actedAt: '2026-11-03T00:00:00Z', actorName: 'Cy', reasonText: 'v2 off' },
            { uuid: 'c1', kind: 'CANCEL', cause: 'USER', version: 1, actedAt: '2026-11-04T00:00:00Z', actorName: 'Bob', reasonText: 'v1 off' }] }
        expect(submissionStateNote(cancelled)).toEqual({ lead: 'Cancelled on ' + submissionDateText('2026-11-03T00:00:00Z') + ' by Cy:',
            reason: 'v2 off' })
        // a legacy CANCELLED head with no CANCEL act: the triple, as today
        expect(submissionStateNote({ state: 'CANCELLED', latestVersion: 1, legacyState: 'WITHDRAWN', acts: [],
            withdrawnDate: '2026-09-03T00:00:00Z', withdrawReason: 'old' }))
            .toEqual({ lead: 'Withdrawn on ' + submissionDateText('2026-09-03T00:00:00Z') + ':', reason: 'old' })
        expect(submissionStateNote(sent({ acts: [withdraw] }))).toBeNull()
        expect(submissionStateNote({ state: 'FINAL', latestVersion: 1, acts: [withdraw] })).toBeNull()
    })

    it('F-12: submissionCancelNote is no longer exported', () => {
        const keys = Object.keys(submissionsModule)
        expect(keys).toContain('submissionStateNote')
        expect(keys).not.toContain('submissionCancelNote')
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
            vi.useRealTimers()
        })

        it('the zone took effect: a date-only string reads as the day before', () => {
            expect(new Date('2026-11-15').getDate()).toBe(14)
        })

        it('a declared day prints as itself, never through Date', () => {
            expect(submissionStateText(sent())).toBe('Sent to FDA 2026-11-15')
            expect(submissionDayText('2026-11-15')).toBe('2026-11-15')
            for (const d of ['2026-11-15T00:00:00Z', '', null, '15/11/2026']) expect(submissionDayText(d as any), String(d)).toBe('')
        })

        it('localDayOf is the local day at the fake clock, not the UTC day', () => {
            vi.useFakeTimers()
            vi.setSystemTime(new Date('2026-11-16T03:30:00Z'))
            expect(localDayOf(Date.now())).toBe('2026-11-15')
            vi.useRealTimers()
        })

        // FDAW-398 test 2: the same instant prints and sorts on its UTC day, never the New York one
        it('FDAW-398: an instant prints in UTC and has the UTC day, while localDayOf stays local', () => {
            const text = submissionDateText('2026-11-16T03:30:00Z')
            expect(text).toBe('2026-11-16 03:30 UTC')
            expect(text).not.toMatch(/a\.m\.|p\.m\./)
            expect(submissionsModule.utcDayOf('2026-11-16T03:30:00Z')).toBe('2026-11-16')
            expect(localDayOf('2026-11-16T03:30:00Z')).toBe('2026-11-15')
        })

        // FDAW-398 test 4: the sort day follows the printed day
        describe.each(['packageTimelineLines', 'submissionTimelineLines'])('FDAW-398: %s sorts by the UTC day', (name) => {
            const build = (acts: any[]): string[] => {
                const m = submissionsModule as any
                const lines = name === 'packageTimelineLines' ? m.packageTimelineLines({ acts }, []) : m.submissionTimelineLines({ acts })
                return lines.map((l: any) => l.key)
            }
            const act = (uuid: string, kind: string, actedAt: string, extra: Record<string, any> = {}) =>
                ({ uuid, kind, cause: 'USER', version: 1, actedAt, ...extra })

            it('an act at 03:30Z on the 16th sorts after a day-15 entry served after it', () => {
                const FN4 = act('FN4', 'FDA_NUMBER_ADDED', '2026-11-16T03:30:00Z')
                const TE4 = act('TE4', 'TIMELINE_ENTRY', '2026-11-15T12:00:00Z', { declaredDate: '2026-11-15' })
                expect(build([FN4, TE4])).toEqual(['TE4', 'FN4'])
            })

            it('a SYSTEM act still takes its cause\'s declared day', () => {
                const RS4 = act('RS4', 'RECORD_SENT', '2026-11-16T03:30:00Z', { version: 2, declaredDate: '2026-11-14' })
                const AM4 = { uuid: 'AM4', kind: 'AMENDED', cause: 'SYSTEM', causedBy: 'RS4', actedAt: '2026-11-16T03:30:00Z' }
                const FN5 = act('FN5', 'FDA_NUMBER_ADDED', '2026-11-15T12:00:00Z')
                expect(build([FN5, AM4, RS4])).toEqual(['AM4', 'RS4', 'FN5'])
            })
        })

        it('FDAW-398: packageTimelineLines sorts an undated FINALIZE by its UTC day', () => {
            const FI4 = { uuid: 'FI4', kind: 'FINALIZE', cause: 'USER', version: 1, actedAt: '2026-11-16T03:30:00Z' }
            const TE4 = { uuid: 'TE4', kind: 'TIMELINE_ENTRY', cause: 'USER', version: 1, actedAt: '2026-11-15T12:00:00Z', declaredDate: '2026-11-15' }
            expect((submissionsModule as any).packageTimelineLines({ acts: [FI4, TE4] }, []).map((l: any) => l.key)).toEqual(['TE4', 'FI4'])
        })
    })
})

// FDAW-172 U-4 (3.3): Record as sent's submission-type help, a link to FDA's own page and a hint naming the page only.
const { enumValuesOf: enumValuesOf172, proSchema: proSchema172 } = await import('./schemaDriftSupport')
describe('FDAW-172 U-4: FDA_SUBMISSION_TYPE_HELP', () => {
    const { FDA_SUBMISSION_TYPE_HELP, FDA_SUBMISSION_TYPE_LABELS, RECORD_SENT_TYPE_HELP, DRAFT_REASON_LABEL, DRAFT_REASON_TEXT_LABEL } = submissionsModule as any
    it('is keyed like the labels, in the same order', () => {
        expect(Object.keys(FDA_SUBMISSION_TYPE_HELP)).toEqual(Object.keys(FDA_SUBMISSION_TYPE_LABELS))
    })
    it.runIf(proSchema172)('covers the Pro enum FdaSubmissionType exactly, in order', () => {
        expect(Object.keys(FDA_SUBMISSION_TYPE_HELP)).toEqual(enumValuesOf172(proSchema172!, 'FdaSubmissionType'))
    })
    it('every url is on www.fda.gov over https, every text one non-empty line', () => {
        for (const [k, v] of Object.entries(FDA_SUBMISSION_TYPE_HELP) as Array<[string, { text: string, url: string }]>) {
            expect(v.url.startsWith('https://www.fda.gov/'), k).toBe(true)
            expect(v.text.trim().length, k).toBeGreaterThan(0)
            expect(/[\r\n]/.test(v.text), k).toBe(false)
        }
        expect(FDA_SUBMISSION_TYPE_HELP.K510_SPECIAL.url)
            .toBe('https://www.fda.gov/medical-devices/premarket-submissions-selecting-and-preparing-correct-submission/premarket-notification-510k')
    })
    it('the help line and the two reason labels', () => {
        expect(RECORD_SENT_TYPE_HELP).toBe('The FDA submission type this version was sent under, as your regulatory team filed it.'
            + ' ReARM records it and does not check it.')
        expect([DRAFT_REASON_LABEL, DRAFT_REASON_TEXT_LABEL]).toEqual(['Reason', 'Reason text'])
    })
})

describe('FDAW-256 T-1: releasePackageRoute', () => {
    it('is the release page opened on its Regulatory tab (the package page)', () => {
        expect(releasePackageRoute('r1')).toEqual({ name: 'ReleaseView', params: { uuid: 'r1' }, query: { tab: 'regulatory' } })
    })
})

// FDAW-24 row 10: the package URL, the version switcher's options, the whole Timeline, the parts split and the C11
// counts and reason.
describe('the package page (FDAW-24 row 10)', () => {
    const M = submissionsModule as any

    it('packagePageRoute leaves out a missing kind and a version that is not a positive integer', () => {
        expect(M.packagePageRoute('r1')).toEqual({ name: 'ReleaseView', params: { uuid: 'r1' }, query: { tab: 'regulatory' } })
        expect(M.packagePageRoute('r1', 'FDA_PREMARKET', 2))
            .toEqual({ name: 'ReleaseView', params: { uuid: 'r1' }, query: { tab: 'regulatory', kind: 'FDA_PREMARKET', version: '2' } })
        for (const v of [0, -1, 1.5, NaN, null, undefined]) {
            expect([v, M.packagePageRoute('r1', 'FDA_PREMARKET', v).query]).toEqual([v, { tab: 'regulatory', kind: 'FDA_PREMARKET' }])
        }
        expect(M.packagePageRoute('r1', null, 2).query).toEqual({ tab: 'regulatory', version: '2' })
        expect(releasePackageRoute('r1')).toEqual(M.packagePageRoute('r1'))
    })

    it('submissionVersionOptions: newest first, the state of each version, the current Sent version marked', () => {
        const head = { state: 'FINAL', latestVersion: 2, currentSentVersion: 1, versions: [{ version: 1 }, { version: 2 }],
            versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-03' }, { version: 2, state: 'FINAL' }] }
        const options = M.submissionVersionOptions(head)
        expect(options.map((o: any) => o.value)).toEqual([2, 1])
        expect(options[0].label).toMatch(/^v2 · Final/)
        expect(options[0].label).not.toContain('(current)')
        expect(options[0].label).not.toContain('(on file with FDA)')
        expect(options[1].label).toBe('v1 · Sent to FDA 2026-11-03 (on file with FDA)')
        // FDAW-316 3.3: no option of any fixture says (current)
        for (const o of [...options, ...M.submissionVersionOptions({ versions: [{ version: 1 }], currentSentVersion: 1 })]) {
            expect(o.label).not.toContain('(current)')
        }
        // a head that lists no state of a version names the version alone
        expect(M.submissionVersionOptions({ versions: [{ version: 1 }] })[0].label).toMatch(/^v1/)
        expect(M.submissionVersionOptions(null)).toEqual([])
    })

    describe('submissionNewerVersionText (FDAW-316 3.2)', () => {
        const conf = [{ confirmedAt: '2026-11-13T06:07:08Z', confirmedBy: 'u1' }]
        const head = { state: 'FINAL', latestVersion: 2, currentSentVersion: 1,
            latest: { version: 2, confirmations: conf },
            versions: [{ version: 1 }, { version: 2, confirmations: conf }],
            versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-03' }, { version: 2, state: 'FINAL' }] }
        it('names the newest version and its state while an older one is shown', () => {
            // v2 holds confirmations: the line carries the same text as the switcher option, never the no-record text
            expect(M.submissionNewerVersionText(head, 1)).toBe('Showing v1. The newest version is v2 (Final - not sent).')
            expect(M.submissionVersionOptions(head)[0].label).toBe('v2 \u00b7 Final - not sent')
            expect(M.submissionNewerVersionText(head, 1)).not.toContain('no confirmation record')
        })
        it('is null for the newest version, a missing shown version or a missing head', () => {
            expect(M.submissionNewerVersionText(head, 2)).toBeNull()
            expect(M.submissionNewerVersionText(head, null)).toBeNull()
            expect(M.submissionNewerVersionText(null, 1)).toBeNull()
        })
        it('leaves the parentheses out when the head lists no state, and uses the highest listed version when latestVersion is not listed', () => {
            expect(M.submissionNewerVersionText({ latestVersion: 2, versions: [{ version: 1 }, { version: 2 }] }, 1))
                .toBe('Showing v1. The newest version is v2.')
            expect(M.submissionNewerVersionText({ ...head, latestVersion: 7 }, 1)).toMatch(/^Showing v1\. The newest version is v2 \(/)
            expect(M.submissionNewerVersionText({ ...head, latestVersion: 7 }, 2)).toBeNull()
        })
    })

    describe('packageTimelineLines (3.6, F-1)', () => {
        const D_GONE = 'dd000000-0000-4000-8000-000000000001'
        const D_OPEN = 'dd000000-0000-4000-8000-000000000002'
        const act = (uuid: string, kind: string, actedAt: string, extra: Record<string, any> = {}) =>
            ({ uuid, kind, cause: 'USER', version: 2, actedAt, actor: 'u1', actorName: 'Ann', ...extra })
        const START = act('a1', 'START_DRAFT', '2026-11-01T10:00:00Z', { draft: D_GONE, reasonText: 'fix the SBOM' })
        const CONFIRM = act('a2', 'CONFIRM', '2026-11-02T10:00:00Z', { draft: D_GONE, capacity: 'AUTHOR' })
        const DISCARD = act('a3', 'DISCARD_DRAFT', '2026-11-03T10:00:00Z', { draft: D_GONE, reasonText: 'typo' })
        const OPEN = act('a4', 'START_DRAFT', '2026-11-04T10:00:00Z', { draft: D_OPEN, reasonText: 'again' })
        const FIN = act('a0', 'FINALIZE', '2026-10-30T10:00:00Z', { version: 1, capacity: 'SECOND_CONFIRMER' })
        const head = { acts: [FIN, START, CONFIRM, DISCARD, OPEN] }
        const discarded = [{ draft: D_GONE, kind: 'FDA_PREMARKET', acts: [START, CONFIRM, DISCARD] }]

        it('an act in both the head and its discarded draft is one line, suffixed; an open draft\'s act is not; keys unique', () => {
            const lines = M.packageTimelineLines(head, discarded)
            expect(lines.map((l: any) => l.label)).toEqual(['Finalized', 'Draft started (discarded draft)', 'Confirmed (discarded draft)',
                'Draft discarded (discarded draft)', 'Draft started'])
            expect(lines.map((l: any) => l.details)).toEqual(['v1 (second confirmation)', 'fix the SBOM', '', 'typo', 'again'])
            expect(new Set(lines.map((l: any) => l.key)).size).toBe(5)
            expect(lines.every((l: any) => l.by.startsWith('Ann'))).toBe(true)
        })

        it('FDAW-306: the second confirmation is on FINALIZE with SECOND_CONFIRMER only, never on CONFIRM', () => {
            const detail = (a: any) => M.packageTimelineLines({ acts: [a] }, [])[0].details
            expect(detail({ ...FIN, capacity: 'AUTHOR' })).toBe('v1')
            expect(detail({ ...FIN, capacity: null })).toBe('v1')
            expect(detail({ ...FIN, version: null })).toBe('second confirmation')
            expect(detail({ ...CONFIRM, capacity: 'SECOND_CONFIRMER' })).toBe('')
        })

        it('FDAW-366: a MIGRATED act reads its version as the detail, names no one even with an actor on the row, and never reads a capacity', () => {
            const mig = { uuid: 'm1', kind: 'MIGRATED', cause: 'MIGRATION', version: 3, actedAt: '2026-11-06T10:00:00Z',
                actor: 'u1', actorName: 'Ann' }
            const [line] = M.packageTimelineLines({ acts: [mig] }, [])
            expect(line.label).toBe('Migrated')
            expect(line.details).toBe('v3')
            expect(line.by).toBe('')
            expect(line.actor).toBeNull()
            // positive control: the same row as a USER act names Ann, so the two lines above pin the cause rule
            const [asUser] = M.packageTimelineLines({ acts: [{ ...mig, cause: 'USER' }] }, [])
            expect(asUser.by).toBe('Ann')
            expect(asUser.actor).toBe('u1')
            expect(asUser.details).toBe('v3')
            expect(M.packageTimelineLines({ acts: [{ ...mig, version: null }] }, [])[0].details).toBe('')
            expect(M.packageTimelineLines({ acts: [{ ...mig, capacity: 'SECOND_CONFIRMER' }] }, [])[0].details).toBe('v3')
        })
        it('a discarded first draft (no head) gives its lines with the suffix; a first confirmation has no detail', () => {
            const lines = M.packageTimelineLines(null, [{ draft: D_GONE, kind: 'FDA_PREMARKET',
                acts: [START, { ...CONFIRM, capacity: 'AUTHOR' }, DISCARD] }])
            expect(lines.map((l: any) => l.label)).toEqual(['Draft started (discarded draft)', 'Confirmed (discarded draft)',
                'Draft discarded (discarded draft)'])
            expect(lines[1].details).toBe('')
        })

        it('the TEA share line comes last, names no one, and only with the head shown', () => {
            const tea = { publication: { lastPublishedDate: '2026-11-20T00:00:00Z' } }
            const lines = M.packageTimelineLines(head, discarded, tea)
            const last = lines[lines.length - 1]
            expect(last).toEqual({ key: 'tea-share', when: submissionDateText('2026-11-20T00:00:00Z'),
                label: 'Shared with customers (TEA), last published', details: '', by: '', actor: null })
            expect(M.packageTimelineLines(null, discarded, tea).some((l: any) => l.key === 'tea-share')).toBe(false)
            expect(M.packageTimelineLines(head, discarded, { publication: null }).some((l: any) => l.key === 'tea-share')).toBe(false)
        })

        it('a SUPERSEDED act with no cause in the list and a replacement uses its own day and names the replacement', () => {
            const sup = { uuid: 's1', kind: 'SUPERSEDED', cause: 'SYSTEM', causedBy: null, version: 1, actedAt: '2026-11-05T12:00:00Z',
                replacedBy: { releaseVersion: '2.0.0', version: 1 } }
            const lines = M.packageTimelineLines({ acts: [sup, FIN] }, [])
            expect(lines.map((l: any) => l.label)).toEqual(['Finalized', 'Superseded'])
            expect(lines[1].when).toBe(submissionDateText('2026-11-05T12:00:00Z'))
            expect(lines[1].details).toBe('v1 by 2.0.0 v1')
            expect(lines[1].by).toBe('')
        })
    })

    it('submissionPartGroups: two attached documents with distinct keys; a skipped one says why; none says so', () => {
        const raw = (fileName: string) => ({ part: 'RAW_ARTIFACTS', requirement: 'OPTIONAL', outcome: 'REFERENCED', artifact: A2,
            artifactVersion: '1', fileName })
        const two = M.submissionPartGroups({ parts: [version(1).parts[0], raw('a.pdf'), raw('b.pdf')] })
        expect(two.files.map((r: any) => r.part)).toEqual(['AGGREGATE_SBOM'])
        expect(two.attached.map((r: any) => r.fileName)).toEqual(['a.pdf', 'b.pdf'])
        expect(new Set(two.attached.map((r: any) => r.key)).size).toBe(2)
        expect(two.attachedSkipText).toBe('')
        const skipped = M.submissionPartGroups({ parts: [{ part: 'RAW_ARTIFACTS', requirement: 'OPTIONAL', outcome: 'SKIPPED',
            skipReason: 'EXCLUDED_BY_SETTINGS' }] })
        expect(skipped.attached).toEqual([])
        expect(skipped.attachedSkipText).toMatch(/^No attached documents: /)
        expect(M.submissionPartGroups({ parts: [] }).attachedSkipText).toBe('No attached documents in this version')
    })

    it('C11: the parts summary of three counts, a 0 printed; the reason falls back to its category', () => {
        const [row] = submissionVersionRows({ versions: [version(1)] })
        expect(M.submissionPartsSummary(row)).toBe('1 generated, 1 referenced, 1 skipped')
        const [noSkip] = submissionVersionRows({ versions: [version(1, { parts: version(1).parts.filter((p: any) => p.outcome !== 'SKIPPED') })] })
        expect(M.submissionPartsSummary(noSkip)).toBe('1 generated, 1 referenced, 0 skipped')
        expect(submissionVersionRows({ versions: [version(1, { reason: '  ', newVersionReason: 'CORRECTION' })] })[0].reason).toBe('Correction')
        expect(submissionVersionRows({ versions: [version(1, { reason: 'mine', newVersionReason: 'CORRECTION' })] })[0].reason).toBe('mine')
        expect(submissionVersionRows({ versions: [version(1, { reason: null, newVersionReason: null })] })[0].reason).toBe('')
    })
})

// FDAW-399 4.2 (i): the "While drafting" line of option (a)
describe('FDAW-399: packageTimelineLines with the draft activity', () => {
    const M = submissionsModule as any
    const DV1 = 'dd000000-0000-4000-8000-000000000391'
    const DV2 = 'dd000000-0000-4000-8000-000000000392'
    const act = (uuid: string, kind: string, actedAt: string, draft: string, extra: Record<string, any> = {}) =>
        ({ uuid, kind, cause: 'USER', version: 1, actedAt, actor: 'u1', actorName: 'Ann', draft, ...extra })
    const S1 = act('s1', 'START_DRAFT', '2026-12-18T10:12:00Z', DV1, { reasonText: 'first' })
    const L1 = act('l1', 'CHANGE_DRAFT_DOCUMENTATION_LEVEL', '2026-12-18T10:20:00Z', DV1)
    const F1 = act('f1', 'FINALIZE', '2026-12-18T10:46:00Z', DV1)
    const S2 = act('s2', 'START_DRAFT', '2026-12-19T09:00:00Z', DV2, { version: 2, reasonText: 'v2' })
    const R2 = act('r2', 'CHANGE_DRAFT_REASON', '2026-12-19T09:30:00Z', DV2, { version: 2, reasonText: 'why' })
    const head = { acts: [S1, L1, F1, S2, R2] }
    const ZERO = { supplierSweeps: 0, supplierSweepComponents: 0, componentEdits: 0, supportEntries: 0, hashJustifications: 0,
        registryHashesFound: 0, assessmentChanges: 0, confirmations: 0, releaseEdits: 0, coverSummaryEdits: 0,
        displayedVersionEdits: 0, deviceSupportEdits: 0, orgStatementEdits: 0, packageSettingsEdits: 0, sbomProfileEdits: 0,
        disclosureChanges: 0, registryLookupChanges: 0, builds: 0 }
    const done = (extra: Record<string, any> = {}) => ({ ...ZERO, draft: DV1, kind: 'FDA_PREMARKET', version: 1,
        from: '2026-12-18T10:12:00Z', to: '2026-12-18T10:46:00Z', ...extra })
    const open = (extra: Record<string, any> = {}) => ({ ...ZERO, draft: DV2, kind: 'FDA_PREMARKET', version: 2,
        from: '2026-12-19T09:00:00Z', to: null, ...extra })
    const keys = (lines: any[]) => lines.map((l: any) => l.key)
    const details = (a: any) => M.draftActivityDetails(a)

    it('a finalized draft\'s line sits right before its Finalized line; an open one right after its draft\'s last act', () => {
        const lines = M.packageTimelineLines(head, [], null, [done({ builds: 4 }), open({ coverSummaryEdits: 1, builds: 1 })])
        expect(keys(lines)).toEqual(['s1', 'l1', 'activity-' + DV1, 'f1', 's2', 'r2', 'activity-' + DV2])
        const [finalized, current] = lines.filter((l: any) => l.activity)
        expect(finalized).toEqual({ key: 'activity-' + DV1, when: '2026-12-18 10:12 UTC to 2026-12-18 10:46 UTC',
            label: 'While drafting v1', details: '4 builds', by: '', actor: null, activity: true })
        expect(current.when).toBe('2026-12-19 09:00 UTC to now')
        expect(current.label).toBe('While drafting v2')
        expect(current.details).toBe('1 cover summary edit, 1 build')
    })

    it('an activity whose draft has no act here comes before the TEA share line, else last', () => {
        const stray = done({ draft: 'dd000000-0000-4000-8000-0000000003ff', builds: 1 })
        const tea = { publication: { lastPublishedDate: '2026-12-20T00:00:00Z' } }
        expect(keys(M.packageTimelineLines(head, [], tea, [stray])).slice(-2)).toEqual(['activity-' + stray.draft, 'tea-share'])
        expect(keys(M.packageTimelineLines(head, [], null, [stray])).slice(-1)).toEqual(['activity-' + stray.draft])
    })

    it('every group in order, for 1 and for 2 (5 components and 1 component)', () => {
        const ones = details({ supplierSweeps: 1, supplierSweepComponents: 1, componentEdits: 1, supportEntries: 1,
            hashJustifications: 1, registryHashesFound: 1, assessmentChanges: 1, confirmations: 1, releaseEdits: 1,
            coverSummaryEdits: 1, displayedVersionEdits: 1, deviceSupportEdits: 1, orgStatementEdits: 1, packageSettingsEdits: 1,
            sbomProfileEdits: 1, disclosureChanges: 1, registryLookupChanges: 1, builds: 1 })
        expect(ones.split(', ')).toEqual(['1 supplier sweep (1 component)', '1 supplier', 'licence or description edit',
            '1 support entry', '1 hash justification', '1 hash found in package registries', '1 finding assessment change',
            '1 organization-wide assessment confirmed for this release', '1 release content change', '1 cover summary edit',
            '1 displayed version edit', '1 device support dates edit', '1 organization FDA statements edit',
            '1 package settings edit', '1 SBOM profile edit', '1 support disclosure setting change',
            '1 package registry lookup setting change', '1 build'])
        const twos = details({ supplierSweeps: 2, supplierSweepComponents: 5, componentEdits: 2, supportEntries: 2,
            hashJustifications: 2, registryHashesFound: 2, assessmentChanges: 2, confirmations: 2, releaseEdits: 2,
            coverSummaryEdits: 2, displayedVersionEdits: 2, deviceSupportEdits: 2, orgStatementEdits: 2, packageSettingsEdits: 2,
            sbomProfileEdits: 2, disclosureChanges: 2, registryLookupChanges: 2, builds: 2 })
        expect(twos).toBe('2 supplier sweeps (5 components), 2 supplier, licence or description edits, 2 support entries, '
            + '2 hash justifications, 2 hashes found in package registries, 2 finding assessment changes, '
            + '2 organization-wide assessments confirmed for this release, 2 release content changes, 2 cover summary edits, '
            + '2 displayed version edits, 2 device support dates edits, 2 organization FDA statements edits, '
            + '2 package settings edits, 2 SBOM profile edits, 2 support disclosure setting changes, '
            + '2 package registry lookup setting changes, 2 builds')
        expect(details({ supplierSweeps: 1, supplierSweepComponents: 5 })).toBe('1 supplier sweep (5 components)')
        expect(details({ supplierSweeps: 2, supplierSweepComponents: 1 })).toBe('2 supplier sweeps (1 component)')
    })

    it('no line when every count is 0; builds null is no group; a missing field is no group and no undefined or NaN', () => {
        expect(keys(M.packageTimelineLines(head, [], null, [done()]))).toEqual(['s1', 'l1', 'f1', 's2', 'r2'])
        expect(keys(M.packageTimelineLines(head, [], null, [done({ builds: null })]))).toEqual(['s1', 'l1', 'f1', 's2', 'r2'])
        expect(details(done({ builds: null, hashJustifications: 3 }))).toBe('3 hash justifications')
        const partial = { draft: DV1, version: 1, from: '2026-12-18T10:12:00Z', to: '2026-12-18T10:46:00Z', confirmations: 2 }
        const text = details(partial)
        expect(text).toBe('2 organization-wide assessments confirmed for this release')
        expect(text).not.toMatch(/undefined|NaN/)
        expect(details({ supplierSweeps: 1 })).toBe('1 supplier sweep (0 components)')
    })

    it('no head: an activity never makes a Timeline; a discarded draft keeps only its own lines', () => {
        expect(M.packageTimelineLines(null, [], null, [open({ builds: 2 })])).toEqual([])
        const gone = 'dd000000-0000-4000-8000-0000000003dd'
        const discarded = [{ draft: gone, kind: 'FDA_PREMARKET', acts: [act('g1', 'START_DRAFT', '2026-12-17T10:00:00Z', gone),
            act('g2', 'DISCARD_DRAFT', '2026-12-17T11:00:00Z', gone)] }]
        expect(keys(M.packageTimelineLines(null, discarded, null, [open({ builds: 2 })]))).toEqual(['g1', 'g2'])
    })

    it('without the fourth argument the lines are today\'s', () => {
        const before = M.packageTimelineLines(head, [])
        expect(M.packageTimelineLines(head, [], undefined, [])).toEqual(before)
        expect(M.packageTimelineLines(head, [], undefined, null)).toEqual(before)
        expect(before.some((l: any) => 'activity' in l)).toBe(false)
    })

    it('walk item 19 reads as the design says', () => {
        const lines = M.packageTimelineLines(head, [], null, [done({ supplierSweeps: 1, supplierSweepComponents: 5,
            hashJustifications: 7, assessmentChanges: 1, confirmations: 29, coverSummaryEdits: 1, builds: 4 })])
        const line = lines.find((l: any) => l.activity)
        expect(line.when + ' · ' + line.label + ': ' + line.details).toBe('2026-12-18 10:12 UTC to 2026-12-18 10:46 UTC · '
            + 'While drafting v1: 1 supplier sweep (5 components), 7 hash justifications, 1 finding assessment change, 29 '
            + 'organization-wide assessments confirmed for this release, 1 cover summary edit, 4 builds')
    })
})

describe('FDAW-320: the FDA number prefill and act label', () => {
    it('recordSentNumberOf prefills the Sent version number only while a version is Sent', () => {
        expect(recordSentNumberOf({ currentSentVersion: 1, fdaNumber: ' K263140 ' })).toBe('K263140')
        expect(recordSentNumberOf({ currentSentVersion: 1, fdaNumber: null })).toBe('')
        expect(recordSentNumberOf({ currentSentVersion: null, fdaNumber: 'K263140' })).toBe('')
        expect(recordSentNumberOf(null)).toBe('')
    })

    it('recordSentNumberHelp reads only on a prefilled number', () => {
        expect(recordSentNumberHelp({ currentSentVersion: 1, fdaNumber: 'K263140' }))
            .toBe('Recorded on v1. Keep it when FDA filed this version under the same number; a blank field also keeps it.')
        expect(recordSentNumberHelp({ currentSentVersion: 1, fdaNumber: null })).toBeNull()
        expect(recordSentNumberHelp({ currentSentVersion: null, fdaNumber: 'K263140' })).toBeNull()
        expect(recordSentNumberHelp(null)).toBeNull()
    })

    it('fdaNumberActLabel is Change once a number is recorded', () => {
        expect(fdaNumberActLabel({ fdaNumber: 'K1' })).toBe('Change FDA number')
        for (const n of [null, '', '   ']) expect(fdaNumberActLabel({ fdaNumber: n })).toBe('Add FDA number')
    })
})

describe('FDAW-398: one time format', () => {
    it('submissionDateText prints what documentInstantText prints', () => {
        expect(submissionDateText('2026-12-18T10:46:22.123Z')).toBe('2026-12-18 10:46 UTC')
        expect(submissionDateText('2026-12-18T10:41:59.999Z')).toBe('2026-12-18 10:41 UTC')
        expect(submissionDateText('2026-11-16T03:30:00+00:00')).toBe('2026-11-16 03:30 UTC')
        for (const d of [null, undefined, '', 'garbage']) expect(submissionDateText(d as any), String(d)).toBe('')
    })

    const act = (uuid: string, kind: string, extra: Record<string, any>) => ({ uuid, kind, cause: 'USER', version: 1, ...extra })
    const RS = act('RS', 'RECORD_SENT', { declaredDate: '2026-12-18', actedAt: '2026-12-18T10:48:05Z' })
    const TE = act('TE', 'TIMELINE_ENTRY', { declaredDate: '2026-11-15', actedAt: '2026-11-16T03:30:00Z' })
    const WD = act('WD', 'WITHDRAW', { declaredDate: '2026-11-20' })
    const FN = act('FN', 'FDA_NUMBER_ADDED', { actedAt: '2026-12-18T10:46:22Z' })
    const FI = act('FI', 'FINALIZE', { actedAt: '2026-12-18T10:46:22Z' })
    const head = { acts: [RS, TE, WD, FN, FI] }
    const whenOf = (lines: any[], key: string) => lines.find(l => l.key === key)?.when

    describe.each(['packageTimelineLines', 'submissionTimelineLines'])('the when of %s', (name) => {
        const lines = (): any[] => {
            const m = submissionsModule as any
            return name === 'packageTimelineLines' ? m.packageTimelineLines(head, []) : m.submissionTimelineLines(head)
        }
        it('a dated act reads its declared day, then when it was entered; an undated act its instant', () => {
            expect(whenOf(lines(), 'RS')).toBe('2026-12-18 (entered 2026-12-18 10:48 UTC)')
            expect(whenOf(lines(), 'TE')).toBe('2026-11-15 (entered 2026-11-16 03:30 UTC)')
            expect(whenOf(lines(), 'WD')).toBe('2026-11-20')
            expect(whenOf(lines(), 'FN')).toBe('2026-12-18 10:46 UTC')
        })
    })

    it('packageTimelineLines prints the Finalize line in UTC', () => {
        expect(whenOf((submissionsModule as any).packageTimelineLines(head, []), 'FI')).toBe('2026-12-18 10:46 UTC')
    })

    it('submissionTimelineLines builds no Finalize line (not a card kind): 4 lines', () => {
        const lines = (submissionsModule as any).submissionTimelineLines(head)
        expect(lines).toHaveLength(4)
        expect(lines.map((l: any) => l.key)).not.toContain('FI')
    })

    it('a cancel note reads its instant in UTC', () => {
        const note = submissionStateNote({ state: 'CANCELLED', acts: [
            { kind: 'CANCEL', actedAt: '2026-10-03T00:00:00Z', actorName: 'Bob', reasonText: 'newest' }] })
        expect(note!.lead).toBe('Cancelled on 2026-10-03 00:00 UTC by Bob:')
    })
})

describe('FDAW-402', () => {
    it('the Cancel label, hint, keep text and changed text', () => {
        expect(submissionCancelLabel({ latestVersion: 2 })).toBe('Cancel v2')
        expect(submissionCancelHint({ latestVersion: 2 })).toBe('Marks v2 Cancelled. Nothing is sent to FDA or withdrawn there.')
        expect(submissionCancelKeepText({ latestVersion: 2 })).toBe('Keep v2')
        expect(SUBMISSION_CANCEL_CHANGED_TEXT).toBe('Nothing was cancelled: this submission changed since the page was read. Review it again.')
    })

    it('recordSentShownProblem holds the problem back until shown', () => {
        const f = { sentDate: '2026-11-14', submissionType: null, fdaNumber: '' }
        expect(recordSentShownProblem(f, false)).toBeNull()
        expect(recordSentShownProblem(f, true)).toBe('A submission type is required')
        expect(recordSentShownProblem({ ...f, submissionType: 'PMA' } as any, true)).toBeNull()
    })

    it('(c) recordSentConsequences', () => {
        const l1 = 'v2 is marked Sent to FDA with this sent date and submission type, and with the FDA number if one is given. '
            + 'Its files do not change: they were fixed when v2 was finalized.'
        const l2 = 'This cannot be undone. v2 can no longer be cancelled, and its sent date and submission type cannot be changed. '
            + 'Afterwards you can add or change the FDA number, add timeline entries, and record a withdrawal at FDA (More > Withdraw).'
        const l3 = 'v1, Sent now, becomes Amended by v2.'
        const l4 = 'If v2 replaces a Sent version of another release, that version becomes Superseded.'
        const l5 = 'The record of review of each version this changes will list the new act, so a zip of that version downloaded '
            + 'before then no longer counts for archiving.'
        expect(recordSentConsequences({ latestVersion: 2 })).toEqual([l1, l2, l4, l5])
        expect(recordSentConsequences({ latestVersion: 2, currentSentVersion: 1 })).toEqual([l1, l2, l3, l4, l5])
        expect(recordSentConsequences({ latestVersion: 2, currentSentVersion: 2 })).toEqual([l1, l2, l4, l5])
        for (const h of [{ latestVersion: 2 }, { latestVersion: 2, currentSentVersion: 1 }]) {
            for (const l of recordSentConsequences(h)) expect(l).not.toContain('documents do not change')
        }
        expect(RECORD_SENT_WHAT_HAPPENS_HEADING).toBe('What happens')
    })

    it('(d) submissionCancelStillNamed', () => {
        const SHOWN = { uuid: 's1', state: 'FINAL', latestVersion: 2, currentSentVersion: 1 }
        expect(submissionCancelStillNamed(SHOWN, { ...SHOWN })).toBe(true)
        expect(submissionCancelStillNamed({ uuid: 's1', state: 'FINAL', latestVersion: 2 },
            { uuid: 's1', state: 'FINAL', latestVersion: 2, currentSentVersion: null })).toBe(true)
        expect(submissionCancelStillNamed({ uuid: 's1', state: 'FINAL', latestVersion: 2, currentSentVersion: null },
            { uuid: 's1', state: 'FINAL', latestVersion: 2 })).toBe(true)
        for (const change of [{ latestVersion: 3 }, { state: 'SENT' }, { state: 'CANCELLED' }, { currentSentVersion: null }, { uuid: 's2' }]) {
            expect(submissionCancelStillNamed(SHOWN, { ...SHOWN, ...change }), JSON.stringify(change)).toBe(false)
        }
        expect(submissionCancelStillNamed(SHOWN, undefined)).toBe(false)
    })

    it('(e) submissionCancelledDialog', () => {
        const ok = { titleText: 'Submission', text: 'v2 cancelled.', icon: 'success' }
        expect(submissionCancelledDialog({ latestVersion: 2 }, { submission: { latestVersion: 2 } })).toEqual(ok)
        expect(submissionCancelledDialog({ latestVersion: 2 }, {})).toEqual(ok)
        expect(submissionCancelledDialog({ latestVersion: 2 }, { submission: { latestVersion: 3 } })).toEqual({ titleText: 'Submission',
            text: 'v3 cancelled, not v2: v3 was finalized after the check.', icon: 'warning' })
    })
})
