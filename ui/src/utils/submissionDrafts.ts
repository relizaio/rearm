// The draft of a submission's next version on the release's Regulatory tab (task FDAW-32, the package page):
// the pure helpers of the draft card, the Start form and the draft dialogs. No Vue, no client, no dialog, so
// the specs pin them. Every text is the page's own constant (FDAW-32 3.0, 3.10); a value the page did not
// write (a moved fingerprint line, a name, a reason) is never printed as itself where a label stands, and a
// name enters a dialog's `text` only through teaOneLine (submissionReleaseLabel).
import { documentInstantText } from './fdaLabels'
import { packageKindLabel, packagePartLabel } from './packageSettings'
import { teaOneLine, teaShortSha } from './teaPublication'
import { ARTIFACT_UUID, downloadFileName } from './artifactDownload'
import { orgWriteSentence } from './orgWrite'
import { countNoun } from './countNoun'
import { BULK_DIALOG_TITLES } from './bulkSelectorForm'
import {
    CREATE_LIFECYCLE_REASON, DOCUMENTATION_LEVEL_LABELS, DOCUMENTATION_LEVEL_NOT_STATED, FIRST_VERSION_REASON, NEW_VERSION_REASON_LABELS, SUBMISSION_STATE_LABELS, SubmissionConfirm, canCreateSubmission, labelOf,
    submissionActorText, submissionDateText, submissionReasonError, submissionReleaseLabel,
} from './submissions'

/** The labels of a moved fingerprint line, by its first word (the text before the first `:`), in this order. */
export const MOVED_LINE_LABELS: [string, string][] = [
    ['profile', 'SBOM profile changed'],
    ['settings', 'package settings changed'],
    ['release', 'a release of the package changed'],
    ['artifact', 'files of a release changed'],
    ['parent', 'component releases of the product changed'],
    ['inbound', 'inbound deliverables changed'],
    ['outbound', 'outbound deliverables changed'],
    ['prose', 'organization FDA statements changed'],
    ['narrative', 'cover summary changed'],
    ['displayed', 'displayed version changed'],
    ['doclevel', 'FDA documentation level changed'],
    ['device', 'device support dates changed'],
    ['support', 'support data of a component changed'],
    ['overlay', 'manual or rule overlay changed'],
    ['justifications', 'justifications changed'],
    ['merge', 'SBOM merge version changed'],
    ['documents', 'ReARM changed the documents of this package kind'],
    ['disclosure', 'support disclosure setting changed'],
    // FDAW-401 (walk 2 item 15): the kinds the backend writes that had no label
    ['preview', 'ReARM changed the preview marking of this package kind'],
    ['registryHashOrg', 'package registry lookup setting changed'],
    ['registryHash', 'hashes found in package registries changed'],
    ['assessments', 'findings or finding assessments changed'],
    ['analysis', 'vulnerability scan state of a release changed'],
    ['safety', 'safety levels or the safety impact report changed'],
    ['safetyClass', 'manufacturer safety class changed'],
]
export const MOVED_LINE_OTHER = 'another input changed'
export const STALE_NOT_BUILT = 'Not built yet'
export const STALE_UNCHANGED = 'Inputs unchanged'
export const CONFIRMATION_STATEMENT = 'I reviewed the contents and the accepted items and confirm this package is ready for submission.'
export const STATEMENT_REQUIRED = 'Tick the statement to continue'
export const DIFF_NO_BASELINE = 'No earlier version to compare with'
export const START_NO_CATEGORY = 'Choose a reason'
export const SETTING_UNREAD = 'The second-confirmer setting could not be read; this page reads it again every 30 seconds'
export const STILL_RUNNING = 'Still running; this page checks again every 30 seconds'
export const REPLACES_UNREAD = 'The versions that can be replaced could not be read; the draft can be started without one'
export const DRAFT_POLL_FAST_MS = 5000
export const DRAFT_POLL_SLOW_MS = 30000
export const DRAFT_POLL_FAST_MAX = 180
/** The server's sentence for a draft that no longer exists: a poll that gets it reads the whole panel again. */
export const DRAFT_NOT_FOUND = 'Draft not found'

/** Under the draft's contents table (FDAW-122; FDAW-120 threat model R12): what a file from the table is, and what the zip marks. */
export const DRAFT_FILES_HINT = 'A file downloaded from this table is the stored file, without a draft mark. The draft zip carries _DRAFT in '
    + 'every file name, and marks each HTML document ReARM generated as a draft in its title and at the top of its page.'

/**
 * FDAW-403: the line under the contents table naming what the draft zip holds beyond it: the aggregate SBOM the build
 * pins (a REFERENCED record, not a draft file), attached documents, and the two files made at download.
 */
export function draftZipExtrasText (draft: any): string {
    const v = draft?.build?.releaseSbom?.version
    const tail = 'any attached document the package references, and internal/README_DRAFT.txt and internal/zip-index_DRAFT.json, '
        + 'which describe the zip and are not package parts.'
    return 'The draft zip also holds files this table does not list: '
        + (Number.isInteger(v) ? 'the aggregate SBOM (release SBOM version ' + v + ', which the build pins and does not store as a draft file), ' : '')
        + tail
}

/** Whether the page offers the draft zip: the server makes one only of a draft whose job stands at BUILT (FDAW-120 3.8). */
export function draftZipOffered (draft: any): boolean {
    return draft?.job?.state === 'BUILT' && Boolean(draft?.build) && typeof draft?.uuid === 'string' && ARTIFACT_UUID.test(draft.uuid)
}

/** The job states of a rebuild in flight (DraftBuildState). */
export const DRAFT_JOB_IN_FLIGHT = ['REQUESTED', 'RUNNING']

/** Whether the draft's rebuild is requested or running. */
export function draftJobInFlight (draft: any): boolean {
    return DRAFT_JOB_IN_FLIGHT.includes(draft?.job?.state)
}

/** The second-confirmer setting of one organization in an OrgSecondConfirmer answer: on only for exactly true; null when absent. */
export function secondConfirmerOf (resp: any, orgUuid: string | null | undefined): boolean | null {
    const org = (resp?.data?.organizations ?? []).find((o: any) => o?.uuid === orgUuid)
    return org ? org.settings?.submissionSecondConfirmer === true : null
}

/** What the Start form collected. */
export interface DraftStartForm { reasonCategory: string, reasonText?: string | null, replaces?: string | null }

/** A draft part's download: the artifact uuid and the name used when the server sends none. */
export interface DraftPartDownload { uuid: string, fallbackName: string }

export function movedLineLabels (movedLines: unknown): string[] {
    const lines: unknown[] = Array.isArray(movedLines) ? movedLines : []
    const seen = new Set<string>()
    let other = false
    for (const l of lines) {
        if (typeof l !== 'string') { other = true; continue }
        const i = l.indexOf(':')
        const prefix = i < 0 ? l : l.slice(0, i)
        if (MOVED_LINE_LABELS.some(([p]) => p === prefix)) seen.add(prefix)
        else other = true
    }
    const out = MOVED_LINE_LABELS.filter(([p]) => seen.has(p)).map(([, label]) => label)
    if (other) out.push(MOVED_LINE_OTHER)
    return out
}

export interface StaleBanner { kind: 'not-built' | 'unchanged' | 'changed', text: string, labels: string[] }

const CLASSIFICATION_WARNING = "ReARM could not read or apply your organization's component classifications when it made this build. Its SBOM also lists any component classified Dev, and has none of the suppliers, licences and descriptions set in ReARM. "

/** The warning of a build made without the component classifications (FDAW-385 3.4), which Finalize refuses; null otherwise. */
export function draftClassificationWarning (draft: any): string | null {
    if (draft?.build?.classificationUnavailable !== true) return null
    return CLASSIFICATION_WARNING + (draft.state === 'AWAITING_CONFIRMATION' ? 'Return the draft to editing and rebuild it' : 'Rebuild the draft')
        + ': it cannot be finalized until a rebuild can read and apply them.'
}

export function draftStaleBanner (draft: any): StaleBanner {
    if (!draft?.build) return { kind: 'not-built', text: STALE_NOT_BUILT, labels: [] }
    const c = draft.changesSinceBuild
    if (c?.fingerprintEqual === true) return { kind: 'unchanged', text: STALE_UNCHANGED, labels: [] }
    const count = staleCount(c)
    const labels = movedLineLabels(c?.movedLines)
    // FDAW-101 P1: one change, two changes
    const counted = count === 1 ? '1 change since this build' : count + ' changes since this build'
    // FDAW-401 (walk 2 item 8): the count is of changes, the list of kinds of input; say both when they differ
    const text = labels.length > 0 && labels.length !== count
        ? counted + ', in ' + (labels.length === 1 ? '1 input' : labels.length + ' inputs') + ':' : counted
    return { kind: 'changed', text, labels }
}

function staleCount (c: any): number {
    return Number.isInteger(c?.count) && c.count > 0 ? c.count : 1
}

// FDAW-401 round 4 (F-2): the count is of changes, the list of kinds of input; no per-kind rule
export const STALE_COUNT_NOTE = 'The count is of changes since the build and the list is of the kinds of input that '
    + 'differ from it, so the two can differ. One input can carry several changes: Assign suppliers counts one per '
    + 'component. An input can also be listed without being counted, for example a variant\'s outbound deliverables, '
    + 'or findings after a catalog update.'

/** The note under the banner's list when the count and the number of inputs differ (FDAW-401); null otherwise. */
export function draftStaleCountNote (draft: any): string | null {
    const b = draftStaleBanner(draft)
    if (b.kind !== 'changed' || b.labels.length === 0) return null
    return staleCount(draft?.changesSinceBuild) !== b.labels.length ? STALE_COUNT_NOTE : null
}

export interface DraftButton { shown: boolean, disabled: boolean, title: string }
export interface DraftButtons { rebuild: DraftButton, discard: DraftButton, confirm: DraftButton, returnToEditing: DraftButton, finalize: DraftButton }
export interface DraftButtonFacts {
    secondConfirmer?: boolean | null, writable?: boolean, busy?: boolean, currentUser?: string | null,
    lifecycle?: string | null, head?: any
}
export const REBUILD_FIRST_TITLE = 'Rebuild first'
export const REBUILD_IN_PROGRESS_TITLE = 'A rebuild of this draft is in progress; wait for it to finish'
export const RETURN_AND_REBUILD_TITLE = 'Return the draft to editing and rebuild; the inputs changed since this build'
export const RETURN_AND_REBUILD_CLASSIFICATION_TITLE = 'Return the draft to editing and rebuild; the component classifications could not be read or applied for this build'
export const SAME_CONFIRMER_TITLE = 'The second confirmation must come from a different person than the first; ask another member to finalize'

/** The plan a Finalize would be refused for: the package already has the planned version. Null without a head. */
export function draftPlanProblem (draft: any, head: any): string | null {
    if (!draft || !head) return null
    const planned = draft.plannedVersion
    const stale = head.uuid !== (draft.submission ?? null)
        || (Number.isInteger(head.latestVersion) && Number.isInteger(planned) && head.latestVersion >= planned)
    return stale ? 'This draft was planned as version ' + planned + ', but the package already has version '
        + head.latestVersion + '; discard this draft and start a new one' : null
}

// The readiness rows on the draft card and the two button terms that mirror the server's gate (FDAW-16 3.8, 3.9
// texts 8, 9, 13, 15 and 16). The rows are the server's; the page offers, and the server decides.
export const READINESS_FIX_TITLE = 'Fix the must-fix items, then rebuild the draft'
export const READINESS_FIX_AWAITING_TITLE = 'Return the draft to editing, fix the must-fix items and rebuild'
export const READINESS_UNCHECKED = 'Readiness was not checked for this build; rebuild the draft'
export const READINESS_UNCHECKED_AWAITING = 'Readiness was not checked for this build; return the draft to editing and rebuild it'
export const READINESS_FIX_TEXT = 'Fix these items, then rebuild the draft. A must-fix item without a button, or an entry a button does not '
    + 'list, is corrected in the SBOM uploaded to the release, or to the component release that carries the entry, unless its text names another place.'

/** The button label of each verb a readiness row may carry (FDAW-16 3.8); a verb not listed here gets no button. */
export const READINESS_VERB_LABELS: Record<string, string> = {
    // FDAW-489: one name with the bulk dialog's supplier half it opens
    ADD_SUPPLIERS: BULK_DIALOG_TITLES.supplier,
    ASSESS_SUPPORT: 'Assess support',
    DESCRIBE_VENDORED: 'Describe vendored code',
    JUSTIFY_HASHES: 'Justify missing hashes',
    EDIT_COVER_SUMMARY: 'Edit cover summary',
    ASSESS_FINDINGS: 'Assess findings',
    CONFIRM_ORG_ASSESSMENTS: 'Confirm for this release',
}
/** The verbs that write organization-wide data: their button needs organization write (F-30). */
export const ORG_WIDE_VERBS = ['ADD_SUPPLIERS', 'ASSESS_SUPPORT', 'DESCRIBE_VENDORED']
/**
 * FDAW-17 3.10: the verbs that write finding analyses need the Finding Analysis Write permission, not organization
 * write; FDAW-165 3.9 adds the confirmation of organization-wide assessments for the release.
 */
export const FINDING_ANALYSIS_VERBS = ['ASSESS_FINDINGS', 'CONFIRM_ORG_ASSESSMENTS']
export const FINDING_ANALYSIS_WRITE_SENTENCE = 'Assessing findings needs the Finding Analysis Write permission on the organization; '
    + 'an organization administrator grants it.'
export const READINESS_TAGS: Record<string, string> = { MUST_FIX: 'Must fix', REVIEW: 'Review' }

export interface ReadinessFacts { writable?: boolean, canWriteOrg?: boolean, canWriteFindingAnalysis?: boolean }
export interface ReadinessRowView {
    rule: string, text: string, tag: string | null, count: number,
    verb: string | null, verbLabel: string | null, verbDisabled: boolean, sentence: string | null,
    /** FDAW-161 3.8: the items an open REVIEW row lists, `label (detail)`; none otherwise. */
    items: string[], itemsTruncated: boolean,
    /**
     * FDAW-169 3.5: the keys of the items of an open row whose verb writes finding analyses, so the verb opens only
     * those findings; [] otherwise. itemKeysTruncated: the row lists only the first 100.
     */
    itemKeys: string[], itemKeysTruncated: boolean,
    /**
     * FDAW-173 3.4: the quiet Open link to where the row's data is kept, for a writer while the draft is EDITING and
     * the row shows no verb button; null otherwise, and for a rule this UI does not know.
     */
    review: ReadinessReview | null,
    /** FDAW-173 F-1: under the same conditions, the line of a rule whose value ReARM sets itself (no Open link). */
    noSource: string | null,
}
export interface ReadinessReview { source: string, disabled: boolean, title: string }

/** FDAW-173: where each readiness rule's data is kept (ReadinessService.REQUIRED_RULES ids). */
export const READINESS_SOURCES: Record<string, string> = {
    SBOM_SUPPLIER: 'ADD_SUPPLIERS',
    SBOM_COMPONENT_NAME: 'SOURCE_SBOM_COMPONENTS',
    SBOM_VERSION: 'SOURCE_SBOM_COMPONENTS',
    SBOM_HASH: 'JUSTIFY_HASHES',
    SBOM_IDENTIFIER: 'DESCRIBE_VENDORED',
    SBOM_RELATIONSHIP: 'SOURCE_SBOM_COMPONENTS',
    SUPPORT_LEVEL: 'ASSESS_SUPPORT',
    SUPPORT_END_DATE: 'ASSESS_SUPPORT',
    SUPPORT_CLAIM_CONFLICT: 'ASSESS_SUPPORT',
    VENDORED_UNDESCRIBED: 'DESCRIBE_VENDORED',
    COVER_SUMMARY: 'EDIT_COVER_SUMMARY',
    DEVICE_DATES: 'SOURCE_DEVICE_DATES',
    OPTIONAL_PARTS_OFF: 'SOURCE_PACKAGE_SETTINGS',
    VULN_KEV_UNASSESSED: 'ASSESS_FINDINGS',
    VULN_FINDING_UNASSESSED: 'ASSESS_FINDINGS',
    VULN_KEV_AFFECTS_DEVICE: 'ASSESS_FINDINGS',
    VULN_ORG_SCOPED_UNCONFIRMED: 'ASSESS_FINDINGS', // FDAW-165 row 19
    VULN_SBOM_NOT_ANALYSED: 'SOURCE_SBOM_COMPONENTS', // FDAW-224 row 20
    VULN_UNCONTROLLED: 'ASSESS_FINDINGS', // FDAW-227 row 21
}
/** FDAW-173 F-1: rules whose value ReARM sets itself; no Open link, this line instead. */
export const READINESS_NO_SOURCE: Record<string, string> = {
    SBOM_AUTHOR: "Set by ReARM from the organization's name when the release SBOM is pinned; nothing to edit",
    SBOM_TIMESTAMP: 'Set by ReARM when the release SBOM is pinned; nothing to edit',
}
export const READINESS_REVIEW_LABEL = 'Open'

/** FDAW-173 3.4: a row's Open link, by the verbs' permission rule; null when the rule has no known source. */
function readinessReview (r: any, facts: ReadinessFacts): ReadinessReview | null {
    const verb = typeof r?.verb === 'string' && Object.hasOwn(READINESS_VERB_LABELS, r.verb) ? r.verb : null
    const rule = String(r?.rule ?? '')
    const source = verb ?? (Object.hasOwn(READINESS_SOURCES, rule) ? READINESS_SOURCES[rule] : null)
    if (!source) return null
    if (ORG_WIDE_VERBS.includes(source) && !facts?.canWriteOrg) {
        return { source, disabled: true, title: orgWriteSentence(READINESS_VERB_LABELS[source]) }
    }
    if (FINDING_ANALYSIS_VERBS.includes(source) && !facts?.canWriteFindingAnalysis) {
        return { source, disabled: true, title: FINDING_ANALYSIS_WRITE_SENTENCE }
    }
    return { source, disabled: false, title: '' }
}

function readinessRowList (draft: any): any[] {
    return Array.isArray(draft?.readiness?.rows) ? draft.readiness.rows : []
}

/** A build the job finished whose readiness the server did not answer: made before the check, so the gate refuses it. */
export function readinessUnchecked (draft: any): boolean {
    return Boolean(draft?.build) && draft?.job?.state === 'BUILT' && draft?.readiness == null
}

/** The number of MUST_FIX rows whose outcome is not PASS. */
export function mustFixOpen (draft: any): number {
    return readinessRowList(draft).filter(r => r?.severity === 'MUST_FIX' && r?.outcome !== 'PASS').length
}

/**
 * The card's rows: the text, a tag when the outcome is not PASS, and the verb's button for a writer. An
 * organization-wide verb is disabled with the sentence for a writer without organization write; the findings verb
 * for a writer without the Finding Analysis Write permission (FDAW-17 3.10).
 */
export function readinessRows (draft: any, facts: ReadinessFacts): ReadinessRowView[] {
    const linkable = Boolean(facts?.writable) && draft?.state === 'EDITING'
    return readinessRowList(draft).map(r => {
        const open = r?.outcome !== 'PASS'
        const review = open && r?.severity === 'REVIEW'
        const label = open && facts?.writable && typeof r?.verb === 'string' ? (READINESS_VERB_LABELS[r.verb] ?? null) : null
        const orgWide = label !== null && ORG_WIDE_VERBS.includes(r.verb)
        const findings = label !== null && FINDING_ANALYSIS_VERBS.includes(r.verb)
        const disabled = (orgWide && !facts?.canWriteOrg) || (findings && !facts?.canWriteFindingAnalysis)
        return {
            rule: String(r?.rule ?? ''),
            text: String(r?.text ?? ''),
            tag: open ? (READINESS_TAGS[r?.severity] ?? null) : null,
            count: Number.isInteger(r?.count) ? r.count : 0,
            verb: label !== null ? r.verb : null,
            verbLabel: label,
            verbDisabled: disabled,
            sentence: !disabled ? null : findings ? FINDING_ANALYSIS_WRITE_SENTENCE : orgWriteSentence(label as string),
            items: review ? reviewItems(r) : [],
            itemsTruncated: review && r?.itemsTruncated === true,
            itemKeys: open && FINDING_ANALYSIS_VERBS.includes(r?.verb) ? itemKeysOf(r) : [],
            itemKeysTruncated: open && FINDING_ANALYSIS_VERBS.includes(r?.verb) && r?.itemsTruncated === true,
            // FDAW-173 3.4: every row, passing or not, links to its source while Editing, unless its verb button shows
            review: linkable && label === null && !Object.hasOwn(READINESS_NO_SOURCE, String(r?.rule ?? ''))
                ? readinessReview(r, facts) : null,
            noSource: linkable && label === null && Object.hasOwn(READINESS_NO_SOURCE, String(r?.rule ?? ''))
                ? READINESS_NO_SOURCE[String(r?.rule)] : null,
        }
    })
}

// FDAW-401 (walk 2 item 7): whether the readiness rows on the card are of a build that is being, or failed to be,
// replaced, or whose inputs changed. Reads the job and the build the card already holds; no new field.
export type ReadinessStaleness = 'rebuilding' | 'failed' | 'outdated' | null

export function readinessStaleness (draft: any): ReadinessStaleness {
    if (!draft?.build) return null
    if (draftJobInFlight(draft)) return 'rebuilding'
    const job = draft.job ?? {}
    if (job.state === 'FAILED') return 'failed'
    if (job.state !== 'BUILT') return null
    // the job poll saw BUILT, the full read of the new build has not arrived yet: the held build is older than the job
    const started = Date.parse(job.startedAt ?? '')
    const built = Date.parse(draft.build.builtAt ?? '')
    if (Number.isFinite(started) && Number.isFinite(built) && built < started) return 'rebuilding'
    return draftStaleBanner(draft).kind === 'changed' ? 'outdated' : null
}

export const READINESS_STALE_REBUILDING_TAG = 'Rebuilding'
export const READINESS_STALE_FAILED_TAG = 'Not rechecked'
export const READINESS_STALE_OUTDATED_TEXT = 'Inputs changed since this build: the checks below may not show those changes until the draft is rebuilt.'

/** The line over the readiness rows (FDAW-401), or null when the rows are of the current build. */
export function readinessStaleText (draft: any): string | null {
    const when = submissionDateText(draft?.build?.builtAt)
    switch (readinessStaleness(draft)) {
    case 'rebuilding': return 'Rebuilding: the checks below are of the build of ' + when
        + ' and may not show changes made since. They update when the rebuild finishes.'
    case 'failed': return 'The rebuild failed: the checks below are of the build of ' + when
        + ' and may not show changes made since. Rebuild the draft to check again.'
    case 'outdated': return READINESS_STALE_OUTDATED_TEXT
    default: return null
    }
}

/** The grey tag of each row while the rows are of an earlier build (FDAW-401); null otherwise ('outdated' has none: FDAW-537 tags its open must-fix rows with readinessChangedTag). */
export function readinessStaleTag (draft: any): string | null {
    const s = readinessStaleness(draft)
    return s === 'rebuilding' ? READINESS_STALE_REBUILDING_TAG : (s === 'failed' ? READINESS_STALE_FAILED_TAG : null)
}

export function readinessStaleTagTitle (draft: any): string {
    return 'Result from the build of ' + submissionDateText(draft?.build?.builtAt)
}

// FDAW-537 (A4): while the inputs changed since the build ('outdated'), each open must-fix row is tagged so the user sees a
// change may have dealt with it. The server does not say which row a change is for, so every open must-fix row gets it.
// It never says fixed: only a rebuild checks the row again.
export const READINESS_CHANGED_TAG = 'Changed, rebuild to update'

/** The tag of each open must-fix row while the draft is outdated (FDAW-537); null in every other state. */
export function readinessChangedTag (draft: any): string | null {
    return readinessStaleness(draft) === 'outdated' ? READINESS_CHANGED_TAG : null
}

/** The keys of a row's items, in the row's order (FDAW-169 3.5). */
function itemKeysOf (r: any): string[] {
    if (!Array.isArray(r?.items)) return []
    return r.items.filter((i: any) => i && typeof i.key === 'string' && i.key).map((i: any) => i.key as string)
}

/** The items of a row as the card lists them: the label, with the detail in parentheses when there is one. */
function reviewItems (r: any): string[] {
    if (!Array.isArray(r?.items)) return []
    return r.items.filter((i: any) => i && i.label).map((i: any) => i.detail ? `${i.label} (${i.detail})` : String(i.label))
}

/** The card's line under a truncated item list (FDAW-161 3.8). */
export const READINESS_ITEMS_TRUNCATED = 'and more; the row\'s count is the total'

/** The readiness reason of Finalize and Confirm, in the server's order: unchecked first, then an open must-fix row. */
function readinessReason (draft: any, awaiting: boolean): string | null {
    if (readinessUnchecked(draft)) return awaiting ? READINESS_UNCHECKED_AWAITING : READINESS_UNCHECKED
    if (mustFixOpen(draft) > 0) return awaiting ? READINESS_FIX_AWAITING_TITLE : READINESS_FIX_TITLE
    return null
}

export function draftButtons (draft: any, o: DraftButtonFacts): DraftButtons {
    const hidden: DraftButton = { shown: false, disabled: true, title: '' }
    const all = { rebuild: hidden, discard: hidden, confirm: hidden, returnToEditing: hidden, finalize: hidden }
    if (!o?.writable || !draft) return all
    const busy = Boolean(o.busy)
    const on = o.secondConfirmer === true
    const job = draft.job?.state
    const inFlight = draftJobInFlight(draft)
    const built = job === 'BUILT' && Boolean(draft.build)
    const changed = draftStaleBanner(draft).kind === 'changed'
    const awaiting = draft.state === 'AWAITING_CONFIRMATION'
    const button = (reason: string | null): DraftButton => ({ shown: true, disabled: busy || reason !== null, title: reason ?? '' })
    const buildReason = inFlight ? REBUILD_IN_PROGRESS_TITLE : (built ? null : REBUILD_FIRST_TITLE)
    const sameConfirmer = awaiting && on && Boolean(o.currentUser) && draft.confirmation?.actor === o.currentUser
    const classificationReason = draft.build?.classificationUnavailable === true
        ? (awaiting ? RETURN_AND_REBUILD_CLASSIFICATION_TITLE : REBUILD_FIRST_TITLE) : null
    const finalizeReason = buildReason
        ?? classificationReason
        ?? (sameConfirmer ? SAME_CONFIRMER_TITLE : null)
        ?? (canCreateSubmission(o.lifecycle) ? null : CREATE_LIFECYCLE_REASON)
        ?? draftPlanProblem(draft, o.head)
        ?? (changed ? (awaiting ? RETURN_AND_REBUILD_TITLE : REBUILD_FIRST_TITLE) : null)
        ?? readinessReason(draft, awaiting)
    if (draft.state === 'EDITING') {
        return { ...all, rebuild: button(null), discard: button(job === 'REQUESTED' ? REBUILD_IN_PROGRESS_TITLE : null),
            confirm: on ? button(buildReason ?? (changed ? REBUILD_FIRST_TITLE : null) ?? readinessReason(draft, false)) : hidden,
            finalize: on ? hidden : button(finalizeReason) }
    }
    if (awaiting) return { ...all, returnToEditing: button(null), finalize: button(finalizeReason) }
    return all
}

export const BLOCKED_LINE_SUFFIX = ' is not available: '

/**
 * FDAW-172 3.1: the reason a shown, disabled Finalize (else Confirm) is off, as one text line for the card; a
 * browser often shows no tooltip on a disabled button. Null when neither is off for a reason: a button disabled
 * only because the card is busy has an empty title and gives no line.
 */
export function draftBlockedLine (b: DraftButtons): string | null {
    const named: Array<[string, DraftButton | undefined]> = [['Finalize', b?.finalize], ['Confirm', b?.confirm]]
    for (const [name, button] of named) {
        if (button?.shown && button.disabled && button.title !== '') return name + BLOCKED_LINE_SUFFIX + button.title
    }
    return null
}

export function draftPollDelay (draft: any, fastPollsDone: number): number {
    return draftJobInFlight(draft) && fastPollsDone < DRAFT_POLL_FAST_MAX ? DRAFT_POLL_FAST_MS : DRAFT_POLL_SLOW_MS
}

export function draftStillRunning (draft: any, fastPollsDone: number): boolean {
    return draftJobInFlight(draft) && fastPollsDone >= DRAFT_POLL_FAST_MAX
}

export function draftDiffSummary (diff: any): string {
    if (!diff) return DIFF_NO_BASELINE
    const n = (v: any) => (Number.isInteger(v) ? v : 0)
    const findings = diff.findingsCompared === true
        ? countNoun(n(diff.findingsAddedCount) + n(diff.findingsRemovedCount), 'finding') + ' changed' : 'findings not compared'
    return 'Compared with version ' + n(diff.baseline?.version) + ': ' + n(diff.addedCount) + ' added, ' + n(diff.removedCount)
        + ' removed, ' + n(diff.changedCount) + ' with a changed version, ' + countNoun(n(diff.supportChangedCount), 'support change')
        + ', ' + findings
        + (diff.valuesCompared !== true ? ', values not compared'
            : Number.isInteger(diff.summaryValuesChangedCount) ? ', ' + countNoun(diff.summaryValuesChangedCount, 'value change')
                : ', value changes not counted (rebuild to count them)')
}

/** FDAW-21 3.5: one value change of the snapshot comparison, as its row reads. */
export function valueChangeRow (c: any): string {
    const key = String(c?.key ?? '')
    const field = String(c?.field ?? '')
    const before = c?.before ?? null
    const after = c?.after ?? null
    if (field === 'component' && before === null && after === 'applied') return key + ': values from ReARM, new in this version'
    if (field === 'component' && before === 'applied' && after === null) return key + ': values from ReARM, not in this version'
    if (before !== null || after !== null) {
        return key + ': ' + field + ' (' + (before ?? 'none') + ' to ' + (after ?? 'none') + ')'
    }
    return key + ': ' + field
}

export interface DiffSection { key: string, title: string, count: number, rows: string[], more: number }

export function draftDiffSections (diff: any): DiffSection[] {
    if (!diff) return []
    const list = (v: any): any[] => (Array.isArray(v) ? v : [])
    const named = (c: any) => String(c?.name || c?.identity || '')
    const section = (key: string, title: string, count: any, rows: string[]): DiffSection => {
        const total = Number.isInteger(count) ? count : rows.length
        return { key, title, count: total, rows, more: Math.max(0, total - rows.length) }
    }
    const out = [
        section('added', 'Added', diff.addedCount, list(diff.added).map(c => named(c) + ' ' + String(c?.version ?? ''))),
        section('removed', 'Removed', diff.removedCount, list(diff.removed).map(c => named(c) + ' ' + String(c?.version ?? ''))),
        section('changed', 'Changed version', diff.changedCount, list(diff.changed).map(c => named(c) + ': '
            + String(c?.fromVersion ?? '') + ' to ' + String(c?.toVersion ?? ''))),
        section('support', 'Support changes', diff.supportChangedCount,
            list(diff.supportChanged).map(c => String(c?.key ?? '') + ': ' + String(c?.property ?? ''))),
    ]
    if (diff.valuesCompared === true) {
        out.push(section('values', 'Values from ReARM', diff.valuesChangedCount, list(diff.valuesChanged).map(valueChangeRow)))
    }
    if (diff.findingsCompared === true) {
        const finding = (f: any) => String(f?.vulnerabilityId ?? '') + (f?.affectedRef ? ' in ' + String(f.affectedRef) : '')
        out.push(section('findings-added', 'Findings added', diff.findingsAddedCount, list(diff.findingsAdded).map(finding)))
        out.push(section('findings-removed', 'Findings removed', diff.findingsRemovedCount, list(diff.findingsRemoved).map(finding)))
    }
    return out
}

export function draftPartRows (draft: any): any[] {
    const parts: any[] = Array.isArray(draft?.build?.parts) ? draft.build.parts : []
    return parts.map(p => ({
        key: p.part,
        label: packagePartLabel(p.part),
        size: p.sizeBytes ?? null,
        sha256: p.sha256 ?? '',
        sha256Short: teaShortSha(p.sha256),
        download: typeof p.artifact === 'string' && ARTIFACT_UUID.test(p.artifact)
            ? { uuid: p.artifact, fallbackName: 'draft-v' + (draft?.plannedVersion ?? '') + '-' + String(p.part ?? '').toLowerCase().replace(/_/g, '-') }
            : null,
    }))
}

/** The file name of a Content-Disposition header, cleaned; the fallback when it names none. */
export function contentDispositionFileName (header: string | null | undefined, fallback: string): string {
    const m = /filename="([^"]*)"/i.exec(String(header ?? ''))
    return downloadFileName(m ? m[1] : '', fallback)
}

export function draftReasonOptions (hasHead: boolean): { label: string, value: string }[] {
    return Object.entries(NEW_VERSION_REASON_LABELS)
        .filter(([value]) => (value === FIRST_VERSION_REASON) !== hasHead)
        .map(([value, label]) => ({ label, value }))
}

/** FDAW-173 3.3: the reason and the cover summary are edited from the card only by a writer while the draft is EDITING. */
export function draftEditable (draft: any, writable: boolean | null | undefined): boolean {
    return Boolean(writable) && draft?.state === 'EDITING'
}

export interface DraftReasonChange { key: string, when: string, by: string, actor: string | null, was: string }

/** FDAW-173 3.3: the draft's Change reason acts, oldest first, each with the reason it replaced. */
export function draftReasonChanges (draft: any): DraftReasonChange[] {
    const acts: any[] = Array.isArray(draft?.acts) ? draft.acts : []
    return acts.filter(a => a?.kind === 'CHANGE_DRAFT_REASON')
        .map((a, i) => ({ a, i }))
        .sort((x, y) => (String(x.a.actedAt ?? '').localeCompare(String(y.a.actedAt ?? ''))) || (x.i - y.i))
        .map(({ a, i }) => ({
            key: String(a.uuid ?? i),
            when: submissionDateText(a.actedAt),
            by: submissionActorText(a.actorName, a.actor),
            actor: a.actor ?? null,
            was: labelOf(NEW_VERSION_REASON_LABELS, a.previousReasonCategory)
                + (a.previousReasonText ? ' - ' + a.previousReasonText : ''),
        }))
}

export const REASON_UNCHANGED = 'Change the reason or the text to save'
/** FDAW-173 3.3: the narrative prompt's line when it was opened from the draft card (act `edit`). */
export const NARRATIVE_EDIT_REBUILD = "Saving changes the release's cover summary; the draft then shows it changed and needs a Rebuild."

export interface DraftReasonEditForm { reasonCategory: string | null, reasonText: string | null }

/** FDAW-173 3.3: why the Change reason form cannot be saved yet; null when it can. */
export function draftReasonEditProblem (form: DraftReasonEditForm, draft: any): string | null {
    const p = draftStartProblem(form?.reasonCategory, form?.reasonText)
    if (p) return p
    const text = (form?.reasonText ?? '').trim()
    if (form?.reasonCategory === draft?.reasonCategory && text === (draft?.reasonText ?? '')) return REASON_UNCHANGED
    return null
}

/** FDAW-173 3.3: the variables of changeDraftReason, with the revision the form read when it opened. */
export function draftReasonEditVariables (draft: any, revision: number, form: DraftReasonEditForm) {
    const text = (form?.reasonText ?? '').trim()
    return { draft: draft?.uuid, expectedRevision: revision, reasonCategory: form?.reasonCategory, reasonText: text || null }
}

/** FDAW-230 3.7: under the Edit documentation level choice. */
export const DOCUMENTATION_LEVEL_HELP = 'The Documentation Level of FDA\'s premarket guidance for device software functions (2023), '
    + 'Basic or Enhanced, as your own risk assessment sets it. ReARM records it and prints it under the title of the cover summary '
    + 'and the missing-information justification; it does not check it. Changing it needs a rebuild.'

/** FDAW-230 3.7: a stated documentation level's label; Not stated for null or a value this page does not know. */
export function documentationLevelText (level: unknown): string {
    return typeof level === 'string' && Object.prototype.hasOwnProperty.call(DOCUMENTATION_LEVEL_LABELS, level)
        ? DOCUMENTATION_LEVEL_LABELS[level]
        : DOCUMENTATION_LEVEL_NOT_STATED
}

/** FDAW-230 3.7: the variables of changeDraftDocumentationLevel, with the revision the modal read when it opened; null clears. */
export function draftDocumentationLevelVariables (draft: any, revision: number, level: string | null | undefined) {
    return { draft: draft?.uuid, expectedRevision: revision, documentationLevel: level ?? null }
}

export function draftStartProblem (category: string | null | undefined, text: string | null | undefined): string | null {
    if (!category) return START_NO_CATEGORY
    return submissionReasonError(text, category !== FIRST_VERSION_REASON)
}

export function draftReplacesOptions (heads: any[] | null | undefined, thisRelease: string): { label: string, value: string }[] {
    const out: { label: string, value: string }[] = []
    for (const h of heads ?? []) {
        if (!h?.uuid || h.release === thisRelease) continue
        const states: any[] = [...(h.versionStates ?? [])].filter(v => v?.state === 'FINAL' || v?.state === 'SENT')
            .sort((a, b) => b.version - a.version)
        for (const v of states) {
            out.push({ value: h.uuid + ':' + v.version, label: 'Release ' + (h.releaseVersion || '(no version)') + ', version ' + v.version
                + ' (' + labelOf(SUBMISSION_STATE_LABELS, v.state) + ')' })
        }
    }
    return out
}

export function draftStartVariables (release: string, kind: string, form: DraftStartForm) {
    const text = (form.reasonText ?? '').trim()
    const r = form.replaces ? /^(.+):(\d+)$/.exec(form.replaces) : null
    return { release, kind, reasonCategory: form.reasonCategory, reasonText: text || null,
        replacesSubmission: r ? r[1] : null, replacesVersion: r ? Number(r[2]) : null }
}

export function confirmationRecordLine (c: any): string {
    return 'Reviewed and confirmed ready for submission by ' + submissionActorText(c?.actorName, c?.actor)
        + ' on ' + documentInstantText(c?.confirmedAt)
}

/** The card's line for a held confirmation, by the organization's setting as the page read it; null without one. */
export function draftConfirmationLine (draft: any, secondConfirmer: boolean | null | undefined): string | null {
    const c = draft?.confirmation
    if (!c) return null
    const lead = 'Confirmed by ' + submissionActorText(c.actorName, c.actor) + ' on ' + documentInstantText(c.confirmedAt)
    if (secondConfirmer === true) return lead + '; a different person finalizes'
    if (secondConfirmer === false) {
        return lead + '. The organization no longer requires a second confirmer: this confirmation will not be '
            + 'recorded, and anyone who may write can finalize'
    }
    return lead
}

/** The confirmer's name in a dialog: one line (teaOneLine); `removed user` when the record has none. */
function confirmerName (draft: any): string {
    return teaOneLine(draft?.confirmation?.actorName) || 'removed user'
}

function draftOf (draft: any, n: any): string {
    return 'the draft of v' + (draft?.plannedVersion ?? '') + ' of the ' + packageKindLabel(draft?.kind) + ' submission of '
        + submissionReleaseLabel(n)
}

/** Text 17, with 17a, 17b or 17c for a held confirmation by the setting as the page read it. */
export function draftFinalizeConfirm (draft: any, n: any, secondConfirmer?: boolean | null): SubmissionConfirm {
    let text = 'Writes v' + (draft?.plannedVersion ?? '') + ' of the ' + packageKindLabel(draft?.kind)
        + ' submission of ' + submissionReleaseLabel(n) + ' from the build of ' + documentInstantText(draft?.build?.builtAt)
        + '. Nothing is generated again, and a Final version cannot be changed.'
    if (draft?.confirmation) {
        if (secondConfirmer === true) text += ' The confirmation by ' + confirmerName(draft) + ' is recorded first, then yours.'
        else if (secondConfirmer === false) {
            text += ' The organization no longer requires a second confirmer: the confirmation by ' + confirmerName(draft)
                + ' will not be recorded, and you are recorded alone.'
        } else {
            text += ' The second-confirmer setting could not be read: whether the confirmation by ' + confirmerName(draft)
                + ' is recorded follows the setting as it is now.'
        }
    }
    return { titleText: 'Finalize draft?', text, confirmButtonText: 'Finalize' }
}
export function draftConfirmConfirm (draft: any, n: any): SubmissionConfirm {
    return { titleText: 'Confirm draft?', text: 'Confirms ' + draftOf(draft, n) + ' as built on ' + documentInstantText(draft?.build?.builtAt)
        + '. A different person then finalizes it.', confirmButtonText: 'Confirm' }
}
export function draftDiscardConfirm (draft: any, n: any): SubmissionConfirm {
    return { titleText: 'Discard draft?', text: 'Discards ' + draftOf(draft, n)
        + '. Its generated documents are archived; the reason stays in the release history.', confirmButtonText: 'Discard draft' }
}
export function draftReturnConfirm (draft: any, n: any): SubmissionConfirm {
    return { titleText: 'Return to draft?', text: 'Returns ' + draftOf(draft, n) + ' to editing. The confirmation by '
        + confirmerName(draft) + ' is dropped.', confirmButtonText: 'Return to draft' }
}
