// Regulatory submissions (task TEA-30, the UI of TEA-35): the labels, the table rows of the product
// page's Submissions tab and the release page's section, the label tables of the draft flow (FDAW-32
// 3.3), the Cancel confirmation, the reason check and the History text. Pure logic, so the specs pin
// it. Names and reasons go into the confirmations' `text` only; titles and buttons are constants
// (design 3.8).

import { regulatoryPackagesAvailable, packageKindLabel, packagePartLabel, packageSourceLabel } from './packageSettings'
import { teaActErrorText, teaOneLine, teaShortSha } from './teaPublication'
import { documentInstantText, humanizeEnum, SUBMISSION_STATE_LABELS, submissionHistoryShape } from './fdaLabels'
import { SBOM_DEFAULT_NAME } from './sbomProfile'
import { artifactDownloadRef, ArtifactDownloadRef } from './artifactDownload'

/** One gate, two names: the product and release pages ask this one. */
export const submissionsAvailable = regulatoryPackagesAvailable

/**
 * FDAW-24 3.4: the package page, `/release/show/<release>?tab=regulatory&kind=<kind>&version=<n>`: the release page
 * opened on the Regulatory tab, on one kind's version. A missing kind is left out, and so is a version that is not a
 * positive integer. Every link to a package goes through it; built from served uuids and integers only.
 */
export function packagePageRoute (release: string, kind?: string | null, version?: number | null) {
    const query: Record<string, string> = { tab: 'regulatory' }
    if (kind) query.kind = kind
    if (typeof version === 'number' && Number.isInteger(version) && version > 0) query.version = String(version)
    return { name: 'ReleaseView', params: { uuid: release }, query }
}

/** FDAW-256: the package page of a release: its release page opened on the Regulatory tab (packagePageRoute). */
export function releasePackageRoute (releaseUuid: string) {
    return packagePageRoute(releaseUuid)
}

/** Defined in fdaLabels.ts (the release History parses with it) and read here under its old name. */
export { SUBMISSION_STATE_LABELS }

/** The kind of a submission act (SubmissionActKind), in the Pro enum's order (FDAW-32 3.3). */
export const SUBMISSION_ACT_KIND_LABELS: Record<string, string> = {
    START_DRAFT: 'Draft started',
    DISCARD_DRAFT: 'Draft discarded',
    RETURN_TO_DRAFT: 'Returned to draft',
    CONFIRM: 'Confirmed',
    FINALIZE: 'Finalized',
    RECORD_SENT: 'Recorded as sent',
    FDA_NUMBER_ADDED: 'FDA number added',
    TIMELINE_ENTRY: 'Timeline entry',
    AMENDED: 'Amended',
    SUPERSEDED: 'Superseded',
    WITHDRAW: 'Withdrawn',
    CANCEL: 'Cancelled',
    MIGRATED: 'Migrated',
    CHANGE_DRAFT_REASON: 'Draft reason changed',
    CHANGE_DRAFT_DOCUMENTATION_LEVEL: 'Documentation level changed',
}

/** FDAW-230 3.7: the FDA documentation level a manufacturer states for a draft or version (FdaDocumentationLevel). */
export const DOCUMENTATION_LEVEL_LABELS: Record<string, string> = {
    BASIC: 'Basic',
    ENHANCED: 'Enhanced',
}
/** FDAW-230 3.7: the text of a draft or version with no documentation level stated. */
export const DOCUMENTATION_LEVEL_NOT_STATED = 'Not stated'

/** The reason of a package's first version: offered alone without a head, never over one. */
export const FIRST_VERSION_REASON = 'FIRST_VERSION'
// FDAW-403: a reason the form cannot change is shown as text with a note of what the form does
export const REASON_FIXED_START_NOTE = 'Without an earlier version of this package, this form starts the draft with this reason.'
export const REASON_FIXED_EDIT_NOTE = "Without an earlier version of this package, this form keeps the draft's reason; only the reason text can change here."

/** Why a next version is drafted (NewVersionReason). */
export const NEW_VERSION_REASON_LABELS: Record<string, string> = {
    FIRST_VERSION: 'First version',
    FDA_REQUEST_RESPONSE: 'Response to an FDA request',
    CORRECTION: 'Correction',
    OTHER: 'Other',
}

/** Where a draft stands (SubmissionDraftState). */
export const DRAFT_STATE_LABELS: Record<string, string> = {
    EDITING: 'Editing',
    AWAITING_CONFIRMATION: 'Awaiting second confirmation',
}

/** Where a draft's build job stands (DraftBuildState). */
export const DRAFT_JOB_STATE_LABELS: Record<string, string> = {
    NONE: 'Not built yet',
    REQUESTED: 'Rebuild requested',
    RUNNING: 'Rebuilding',
    BUILT: 'Built',
    FAILED: 'Rebuild failed',
}

export const SUBMISSION_PART_OUTCOME_LABELS: Record<string, string> = {
    PRODUCED: 'Generated',
    REFERENCED: 'Referenced',
    SKIPPED: 'Skipped',
}

export const PART_SKIP_REASON_LABELS: Record<string, string> = {
    NOT_APPLICABLE: 'not applicable',
    NO_CONTENT: 'nothing to generate',
    EXCLUDED_BY_SETTINGS: 'excluded by settings',
}

/** A label from one of the tables; an unknown value renders humanized (FDAW-78 3.1), never as itself. */
export function labelOf (table: Record<string, string>, value: string | null | undefined): string {
    if (!value) return ''
    return table[value] || humanizeEnum(value)
}

/** An instant as the regulatory pages show it: `yyyy-MM-dd HH:mm UTC`, as the documents print it (FDAW-398); '' for none or unreadable. */
export function submissionDateText (d: string | null | undefined): string {
    return documentInstantText(d)
}

/**
 * The version of the head's last act (FDAW-367): the newest act of head.acts with lastAct's kind, cause USER and the
 * same instant, compared in milliseconds; null when lastAct has no readable instant or no act matches.
 */
function lastActVersion (head: any): number | null {
    const last = head?.lastAct
    const at = Date.parse(last?.actedAt ?? '')
    if (!last?.kind || Number.isNaN(at)) return null
    const acts = (head?.acts ?? []).filter((a: any) => a?.kind === last.kind && a?.cause === 'USER'
        && Date.parse(a?.actedAt ?? '') === at)
    const a = acts.length ? acts[acts.length - 1] : null
    return Number.isInteger(a?.version) ? a.version : null
}

/**
 * The head line's word for the last act (FDAW-32 3.3): from lastAct.kind; `Last act` for a head stored before Finalize.
 * FDAW-367: an act on a version other than latestVersion names it, `Withdrawn (v1)`.
 */
export function submissionLastActWord (head: any): string {
    const kind = head?.lastAct?.kind
    if (!kind) return 'Last act'
    const v = lastActVersion(head)
    return labelOf(SUBMISSION_ACT_KIND_LABELS, kind) + (v != null && v !== head?.latestVersion ? ' (v' + v + ')' : '')
}

/** The head's newest version: `latest` when read, else the entry of `versions` at latestVersion. */
function newestVersionOf (head: any): any {
    if (head?.latest) return head.latest
    return (head?.versions ?? []).find((v: any) => v?.version === head?.latestVersion) ?? null
}

/** The FDA submission type a version was recorded as sent under (FdaSubmissionType), in the Pro enum's order (FDAW-10 3.7). */
export const FDA_SUBMISSION_TYPE_LABELS: Record<string, string> = {
    K510_TRADITIONAL: '510(k) Traditional',
    K510_SPECIAL: '510(k) Special',
    K510_ABBREVIATED: '510(k) Abbreviated',
    DE_NOVO: 'De Novo',
    PMA: 'PMA',
    PMA_SUPPLEMENT: 'PMA supplement',
    PDP: 'PDP',
    HDE: 'HDE',
    PRE_SUBMISSION: 'Pre-Submission',
}

const FDA_510K_HELP = { text: "FDA's page on the Premarket Notification 510(k), with its Special and Abbreviated programs",
    url: 'https://www.fda.gov/medical-devices/premarket-submissions-selecting-and-preparing-correct-submission/premarket-notification-510k' }
const FDA_PMA_HELP = { text: "FDA's page on Premarket Approval (PMA)",
    url: 'https://www.fda.gov/medical-devices/premarket-submissions-selecting-and-preparing-correct-submission/premarket-approval-pma' }
const FDA_OVERVIEW_HELP = { text: "FDA's overview of premarket submissions",
    url: 'https://www.fda.gov/medical-devices/how-study-and-market-your-device/premarket-submissions-selecting-and-preparing-correct-submission' }

/**
 * FDAW-172 3.3: per submission type, a link to FDA's own page and a one-line hint that names the page only; ReARM
 * makes no statement of its own about a pathway. Keyed like FDA_SUBMISSION_TYPE_LABELS, in the same order.
 */
export const FDA_SUBMISSION_TYPE_HELP: Record<string, { text: string, url: string }> = {
    K510_TRADITIONAL: FDA_510K_HELP,
    K510_SPECIAL: FDA_510K_HELP,
    K510_ABBREVIATED: FDA_510K_HELP,
    DE_NOVO: { text: "FDA's page on the De Novo classification request",
        url: 'https://www.fda.gov/medical-devices/premarket-submissions-selecting-and-preparing-correct-submission/de-novo-classification-request' },
    PMA: FDA_PMA_HELP,
    PMA_SUPPLEMENT: FDA_PMA_HELP,
    PDP: FDA_OVERVIEW_HELP,
    HDE: { text: "FDA's page on the Humanitarian Device Exemption",
        url: 'https://www.fda.gov/medical-devices/premarket-submissions-selecting-and-preparing-correct-submission/humanitarian-device-exemption' },
    PRE_SUBMISSION: FDA_OVERVIEW_HELP,
}

/** FDAW-172 3.3: the help line under Record as sent's submission type. */
export const RECORD_SENT_TYPE_HELP = 'The FDA submission type this version was sent under, as your regulatory team filed it. ReARM records it and does not check it.'

/** FDAW-172 3.3: the labels (and placeholders) of a draft's reason fields, the same in every form that shows them. */
export const DRAFT_REASON_LABEL = 'Reason'
export const DRAFT_REASON_TEXT_LABEL = 'Reason text'

/** What a timeline entry on a Sent version records (TimelineEntryKind). */
export const TIMELINE_ENTRY_KIND_LABELS: Record<string, string> = {
    AI_REQUEST_RECEIVED: 'AI request received',
    RESPONSE_SENT: 'Response sent',
    DECISION: 'Decision',
}

/** FDA's decision on a DECISION timeline entry (FdaDecision). */
export const FDA_DECISION_LABELS: Record<string, string> = {
    CLEARED: 'Cleared',
    NOT_CLEARED: 'Not cleared',
}

/**
 * A declared date (a calendar day the person entered, `yyyy-MM-dd` on the wire) as the card prints it: the
 * day itself, never through `Date`, which reads a date-only string as UTC midnight and prints the day before
 * west of UTC (FDAW-10 3.7, functional F-1). Anything else is the empty string.
 */
export function submissionDayText (d: string | null | undefined): string {
    return typeof d === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(d) ? d : ''
}

/** The browser's local day of an instant, `yyyy-MM-dd` (never the UTC day of toISOString). */
export function localDayOf (instant: number | string | Date): string {
    const d = new Date(instant)
    const pad = (n: number) => String(n).padStart(2, '0')
    return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate())
}

/** The UTC day of an instant, `yyyy-MM-dd`, as submissionDateText prints it (FDAW-398); '' when unreadable. */
export function utcDayOf (instant: string | null | undefined): string {
    return submissionDateText(instant).slice(0, 10)
}

/** The head's versionStates entry of version n, or null. */
export function submissionVersionStateOf (head: any, n: number | null | undefined): any {
    if (n == null) return null
    return (head?.versionStates ?? []).find((e: any) => e?.version === n) ?? null
}

/** " (K263456)" when the head holds an FDA number, else ''. */
function fdaNumberSuffix (head: any): string {
    return head?.fdaNumber ? ' (' + head.fdaNumber + ')' : ''
}

/** "Superseded by 2.4.1 v1" from replacedBy, else "Superseded by v<byVersion>"; the label alone without either. */
function supersededText (entry: any): string {
    const r = entry?.replacedBy
    if (r && r.version != null) return 'Superseded by ' + (r.releaseVersion ? r.releaseVersion + ' ' : '') + 'v' + r.version
    if (entry?.byVersion != null) return 'Superseded by v' + entry.byVersion
    return labelOf(SUBMISSION_STATE_LABELS, 'SUPERSEDED')
}

/**
 * The text of one version's state from its versionStates entry (FDAW-10 3.7): SENT "Sent to FDA <sentDate>"
 * with the head's FDA number, WITHDRAWN "Withdrawn at FDA <withdrawnDate>", AMENDED "Amended by v<n>",
 * SUPERSEDED as supersededText; null for any other state (the caller keeps its own text). Every date is a
 * declared day through submissionDayText.
 */
function versionEntryText (head: any, entry: any, state: string | null | undefined): string | null {
    if (state === 'SENT') {
        const day = submissionDayText(entry?.sentDate)
        return 'Sent to FDA' + (day ? ' ' + day : '') + fdaNumberSuffix(head)
    }
    if (state === 'WITHDRAWN') {
        const day = submissionDayText(entry?.withdrawnDate)
        return 'Withdrawn at FDA' + (day ? ' ' + day : '')
    }
    if (state === 'AMENDED') {
        return entry?.byVersion != null ? 'Amended by v' + entry.byVersion : labelOf(SUBMISSION_STATE_LABELS, state)
    }
    if (state === 'SUPERSEDED') return supersededText(entry)
    return null
}

/** The FINAL text from one version's confirmations (written by Finalize) and the head's legacy state. */
function finalText (head: any, version: any): string {
    const confirmations = version?.confirmations
    if (Array.isArray(confirmations) && confirmations.length > 0) return 'Final - not sent'
    return head?.legacyState === 'ACTIVE' ? 'Final (legacy, no confirmation record) - not sent'
        : 'Final (no confirmation record) - not sent'
}

/**
 * The head's state as its tag reads (FDAW-8). A FINAL head whose newest version holds a confirmation
 * (written by Finalize) is `Final - not sent` (FDAW-32 3.3); one without is said to have no confirmation
 * record; a head the FINAL/CANCELLED migration moved says so. SENT, WITHDRAWN, AMENDED and SUPERSEDED read
 * their date, number and replacement from the versionStates entry of latestVersion (FDAW-10 3.7), never from
 * the legacy head fields.
 */
export function submissionStateText (head: any): string {
    const state = head?.state
    if (state === 'FINAL') return finalText(head, newestVersionOf(head))
    if (state === 'CANCELLED' && head?.legacyState === 'WITHDRAWN') {
        return 'Cancelled (legacy: withdrawn ' + submissionDateText(head?.withdrawnDate) + ')'
    }
    const text = versionEntryText(head, submissionVersionStateOf(head, head?.latestVersion), state)
    return text ?? labelOf(SUBMISSION_STATE_LABELS, state)
}

/**
 * The State cell of one row of the version history (FDAW-10 3.7): the version's versionStates entry with the
 * texts of the head's tag; FINAL from that version's own confirmations; nothing when the head lists no entry.
 */
export function submissionVersionStateText (head: any, version: any): string {
    const entry = submissionVersionStateOf(head, version?.version)
    if (!entry) return ''
    if (entry.state === 'FINAL') return finalText(head, version)
    return versionEntryText(head, entry, entry.state) ?? labelOf(SUBMISSION_STATE_LABELS, entry.state)
}

/**
 * The line under a head whose current Sent version is an earlier one (FDAW-10 3.7, functional F-4):
 * "v<m> sent to FDA <sentDate>" with the FDA number; null when no version is Sent or the latest is the Sent one.
 */
export function submissionSentLine (head: any): string | null {
    const m = head?.currentSentVersion
    if (m == null || m === head?.latestVersion) return null
    const day = submissionDayText(submissionVersionStateOf(head, m)?.sentDate)
    return 'v' + m + ' sent to FDA' + (day ? ' ' + day : '') + fdaNumberSuffix(head)
}

/** The tag type of a head's state: settled states green, cancelled or withdrawn ones amber. */
export function submissionStateTagType (state: string | null | undefined): 'success' | 'warning' | 'default' {
    if (state === 'FINAL' || state === 'SENT') return 'success'
    if (state === 'CANCELLED' || state === 'WITHDRAWN') return 'warning'
    return 'default'
}

/** The name of an act's actor by the one rule of the package screens (FDAW-4, B14, D8). */
function actNameOf (head: any, act: any): string {
    // The act's snapshot name; for a member with no stored name who is also the head's last actor, the
    // head's server-resolved name (functional F-3); else 'removed user'. Never the uuid.
    const name = act?.actorName || (act?.actor && act.actor === head?.lastActBy ? head?.lastActByName : null)
    return submissionActorText(name, act?.actor)
}

/** The newest act of a kind whose version is the head's latestVersion (a strict comparison), or null. */
function newestActOnLatest (head: any, kind: string): any {
    const acts = (head?.acts ?? []).filter((a: any) => a?.kind === kind && a?.version === head?.latestVersion)
    return acts.length ? acts[acts.length - 1] : null
}

/**
 * The note under a head (FDAW-10 3.7, functional F-2): the act that made the head's current state, on the
 * latest version. CANCELLED: the newest CANCEL act of latestVersion, or, for a head cancelled before the
 * migration (no such act), the read-only withdrawal triple; WITHDRAWN: the newest WITHDRAW act of
 * latestVersion with its declared day. Null otherwise. A WITHDRAWN head never reads the legacy triple: V107
 * moved every legacy withdrawal to CANCELLED.
 */
export function submissionStateNote (head: any): { lead: string, reason: string } | null {
    if (head?.state === 'CANCELLED') {
        const last = newestActOnLatest(head, 'CANCEL')
        if (last) {
            return { lead: 'Cancelled on ' + submissionDateText(last.actedAt) + ' by ' + actNameOf(head, last) + ':',
                reason: last.reasonText ?? '' }
        }
        if (head?.withdrawnDate || head?.withdrawReason) {
            return { lead: 'Withdrawn on ' + submissionDateText(head.withdrawnDate) + ':', reason: head.withdrawReason ?? '' }
        }
        return null
    }
    if (head?.state === 'WITHDRAWN') {
        const last = newestActOnLatest(head, 'WITHDRAW')
        if (!last) return null
        return { lead: 'Withdrawn at FDA on ' + submissionDayText(last.declaredDate) + ' by ' + actNameOf(head, last) + ':',
            reason: last.reasonText ?? '' }
    }
    return null
}

/** The acts the card's timeline shows (FDAW-10 3.7). */
export const SUBMISSION_TIMELINE_KINDS = ['RECORD_SENT', 'FDA_NUMBER_ADDED', 'TIMELINE_ENTRY', 'AMENDED', 'SUPERSEDED', 'WITHDRAW', 'CANCEL']

export interface SubmissionTimelineLine {
    key: string
    when: string
    label: string
    details: string
    by: string
    actor: string | null
    /** FDAW-399 3.7: a "While drafting" line (not an act; not part of the record of review). */
    activity?: boolean
}

/** The details of one timeline act: type and number, old and new number, entry kind, decision, note, replacement, reason. */
function timelineDetails (a: any): string {
    switch (a?.kind) {
    case 'RECORD_SENT':
        return ['v' + (a.version ?? ''), labelOf(FDA_SUBMISSION_TYPE_LABELS, a.submissionType), a.fdaNumber ?? ''].filter(Boolean).join(', ')
    case 'FDA_NUMBER_ADDED':
        return [(a.previousFdaNumber ? a.previousFdaNumber + ' -> ' : '') + (a.fdaNumber ?? ''), a.reasonText ?? ''].filter(Boolean).join(': ')
    case 'TIMELINE_ENTRY':
        return [labelOf(TIMELINE_ENTRY_KIND_LABELS, a.entryKind), labelOf(FDA_DECISION_LABELS, a.decision), a.reasonText ?? '']
            .filter(Boolean).join(': ')
    case 'AMENDED':
        return 'v' + (a.version ?? '') + (a.byVersion != null ? ' by v' + a.byVersion : '')
    case 'SUPERSEDED': {
        const r = a.replacedBy
        const by = r && r.version != null ? ' by ' + (r.releaseVersion ? r.releaseVersion + ' ' : '') + 'v' + r.version
            : (a.byVersion != null ? ' by v' + a.byVersion : '')
        return 'v' + (a.version ?? '') + by
    }
    case 'WITHDRAW':
    case 'CANCEL':
        return ['v' + (a.version ?? ''), a.reasonText ?? ''].filter(Boolean).join(': ')
    // FDAW-24 3.6: the draft acts and Finalize
    case 'START_DRAFT':
    case 'DISCARD_DRAFT':
    case 'RETURN_TO_DRAFT':
    case 'CHANGE_DRAFT_REASON':
        return a.reasonText ?? ''
    case 'CONFIRM':
        // FDAW-306: the Confirm is the first confirmation (AUTHOR); the second one is the Finalize
        return ''
    case 'FINALIZE': {
        // FDAW-306 (FDAW-31 3.4): the Finalize of a different person is the second confirmation
        const v = a.version != null ? 'v' + a.version : ''
        if (a.capacity !== 'SECOND_CONFIRMER') return v
        return v ? v + ' (second confirmation)' : 'second confirmation'
    }
    case 'MIGRATED':
        return a.version != null ? 'v' + a.version : ''
    default:
        return ''
    }
}

/** FDAW-398: a timeline line's `when`: a dated act's declared day with the instant it was entered, else the act's instant. */
function timelineWhen (a: any): string {
    const day = submissionDayText(a?.declaredDate)
    if (!day) return submissionDateText(a?.actedAt)
    const entered = submissionDateText(a?.actedAt)
    return entered ? day + ' (entered ' + entered + ')' : day
}

/**
 * The card's timeline (FDAW-10 3.7, functional F-10): the head's acts of SUBMISSION_TIMELINE_KINDS, one line
 * each, by the act's day, oldest first, ties in the served order (a stable sort). The day of an act is its
 * declaredDate; for a SYSTEM act caused by an act in the list, that act's day; else the UTC day of actedAt (FDAW-398).
 * A dated act prints its declared day, an undated one its actedAt; a USER act names its actor from the
 * act's snapshot, a SYSTEM act no one.
 */
export function submissionTimelineLines (head: any): SubmissionTimelineLine[] {
    const acts: any[] = (head?.acts ?? []).filter((a: any) => SUBMISSION_TIMELINE_KINDS.includes(a?.kind))
    const byUuid = new Map(acts.filter(a => a?.uuid).map(a => [a.uuid, a]))
    const ownDay = (a: any): string => submissionDayText(a?.declaredDate)
    const dayOf = (a: any): string => {
        const own = ownDay(a)
        if (own) return own
        const cause = a?.causedBy ? byUuid.get(a.causedBy) : null
        if (cause) return ownDay(cause) || (cause.actedAt ? utcDayOf(cause.actedAt) : '')
        return a?.actedAt ? utcDayOf(a.actedAt) : ''
    }
    const days = new Map(acts.map(a => [a, dayOf(a)]))
    return [...acts].sort((x, y) => (days.get(x)! < days.get(y)! ? -1 : days.get(x)! > days.get(y)! ? 1 : 0)).map((a, i) => ({
        key: a?.uuid ?? String(i),
        when: timelineWhen(a),
        label: labelOf(SUBMISSION_ACT_KIND_LABELS, a?.kind),
        details: timelineDetails(a),
        by: a?.cause === 'USER' ? submissionActorText(a?.actorName, a?.actor) : '',
        actor: a?.cause === 'USER' ? (a?.actor ?? null) : null,
    }))
}

/** FDAW-24 3.6: the suffix of a discarded draft's act on the package Timeline. */
export const DISCARDED_DRAFT_SUFFIX = ' (discarded draft)'
/** FDAW-24 3.6: the TEA share line's label (FDAW-25 3.9); it names no person. */
export const TEA_SHARE_TIMELINE_LABEL = 'Shared with customers (TEA), last published'
/** FDAW-399: the fixed note under the Timeline heading. */
export const TIMELINE_NOTE = 'The timeline lists the acts on this package, those of discarded drafts included. The '
    + 'record of review of each version lists the acts of that version and of the draft it was finalized from, not '
    + 'those of discarded drafts. Suppliers, hash justifications and finding assessments saved while drafting are in '
    + 'the documents of the version.'
/** FDAW-399, option (a): appended to the note when a "While drafting" line is shown. */
export const TIMELINE_ACTIVITY_NOTE = ' A "While drafting" line is not part of the record of review. It counts these '
    + 'kinds of work saved while that draft was open: supplier sweeps, supplier, licence and description edits, '
    + 'support entries, hash justifications, hashes found in package registries, finding assessment changes, '
    + 'organization-wide assessments confirmed for this release, release content changes, edits of the cover '
    + 'summary, the displayed version, the device support dates, the organization FDA statements, the package '
    + 'settings and the SBOM profile, changes of the support disclosure and package registry lookup settings, and '
    + 'builds. Other changes, such as a variant\'s outbound deliverables, new BOMs of deliverables or source code '
    + 'entries, settings that no longer apply, or scan results, are not counted here. While a draft is open, the '
    + 'banner on its card lists the inputs that changed since its last build.'
/** FDAW-399 3.7: the label of a draft's activity line, before its version. */
export const DRAFT_ACTIVITY_LABEL = 'While drafting v'

/** A count of the activity, 0 when the field is missing (an older server) or not a number. */
function activityCount (a: any, field: string): number {
    const n = a?.[field]
    return typeof n === 'number' && Number.isFinite(n) ? n : 0
}

function counted (n: number, one: string, many: string): string {
    return n === 1 ? '1 ' + one : n + ' ' + many
}

/** FDAW-399 3.7: the activity groups, in order: field, text for 1, text for n. */
const DRAFT_ACTIVITY_GROUPS: [string, string, string][] = [
    ['componentEdits', 'supplier, licence or description edit', 'supplier, licence or description edits'],
    ['supportEntries', 'support entry', 'support entries'],
    ['hashJustifications', 'hash justification', 'hash justifications'],
    ['registryHashesFound', 'hash found in package registries', 'hashes found in package registries'],
    ['assessmentChanges', 'finding assessment change', 'finding assessment changes'],
    ['confirmations', 'organization-wide assessment confirmed for this release', 'organization-wide assessments confirmed for this release'],
    ['releaseEdits', 'release content change', 'release content changes'],
    ['coverSummaryEdits', 'cover summary edit', 'cover summary edits'],
    ['displayedVersionEdits', 'displayed version edit', 'displayed version edits'],
    ['deviceSupportEdits', 'device support dates edit', 'device support dates edits'],
    ['orgStatementEdits', 'organization FDA statements edit', 'organization FDA statements edits'],
    ['packageSettingsEdits', 'package settings edit', 'package settings edits'],
    ['sbomProfileEdits', 'SBOM profile edit', 'SBOM profile edits'],
    ['disclosureChanges', 'support disclosure setting change', 'support disclosure setting changes'],
    ['registryLookupChanges', 'package registry lookup setting change', 'package registry lookup setting changes'],
    ['builds', 'build', 'builds'],
]

/** FDAW-399 3.7: the details of a draft's activity line: its non-zero groups in order, joined by ', '; '' when none. */
export function draftActivityDetails (a: any): string {
    const parts: string[] = []
    const sweeps = activityCount(a, 'supplierSweeps')
    if (sweeps > 0) {
        const m = activityCount(a, 'supplierSweepComponents')
        parts.push(counted(sweeps, 'supplier sweep', 'supplier sweeps') + ' (' + m + (m === 1 ? ' component)' : ' components)'))
    }
    for (const [field, one, many] of DRAFT_ACTIVITY_GROUPS) {
        const n = activityCount(a, field)
        if (n > 0) parts.push(counted(n, one, many))
    }
    return parts.join(', ')
}

/**
 * The package's whole Timeline (FDAW-24 3.6, F-1): every act of the head (all kinds) and every act of the kind's
 * discarded drafts, one line per act uuid, by the day rule of submissionTimelineLines, oldest first and stable. An act
 * of a discarded draft (its draft is one of `discarded`) has its label suffixed; a SUPERSEDED act never follows its
 * cause to another head (the cause is looked up among these acts only). With the head shown and a TEA publication
 * date, one last line says when the release was last published to customers, naming no one.
 */
export function packageTimelineLines (head: any, discarded: any[] | null | undefined, teaShare?: any,
    activities?: any[] | null): SubmissionTimelineLine[] {
    const seen = new Set<string>()
    const acts: any[] = []
    const add = (a: any) => {
        if (!a) return
        if (a.uuid) {
            if (seen.has(a.uuid)) return
            seen.add(a.uuid)
        }
        acts.push(a)
    }
    for (const a of head?.acts ?? []) add(a)
    for (const d of discarded ?? []) for (const a of d?.acts ?? []) add(a)
    const discardedDrafts = new Set((discarded ?? []).map((d: any) => d?.draft).filter(Boolean))
    const byUuid = new Map(acts.filter(a => a?.uuid).map(a => [a.uuid, a]))
    const ownDay = (a: any): string => submissionDayText(a?.declaredDate)
    const dayOf = (a: any): string => {
        const own = ownDay(a)
        if (own) return own
        const cause = a?.causedBy ? byUuid.get(a.causedBy) : null
        if (cause) return ownDay(cause) || (cause.actedAt ? utcDayOf(cause.actedAt) : '')
        return a?.actedAt ? utcDayOf(a.actedAt) : ''
    }
    const days = new Map(acts.map(a => [a, dayOf(a)]))
    const sorted = [...acts].sort((x, y) => (days.get(x)! < days.get(y)! ? -1 : days.get(x)! > days.get(y)! ? 1 : 0))
    const lines: SubmissionTimelineLine[] = sorted.map((a, i) => ({
        key: a?.uuid ?? 'act-' + i,
        when: timelineWhen(a),
        label: labelOf(SUBMISSION_ACT_KIND_LABELS, a?.kind) + (a?.draft && discardedDrafts.has(a.draft) ? DISCARDED_DRAFT_SUFFIX : ''),
        details: timelineDetails(a),
        by: a?.cause === 'USER' ? submissionActorText(a?.actorName, a?.actor) : '',
        actor: a?.cause === 'USER' ? (a?.actor ?? null) : null,
    }))
    // FDAW-399 3.7: one "While drafting" line per draft's activity, only with a head; the day sort is not re-run
    if (head) {
        const sources: any[] = [...sorted]
        for (const activity of activities ?? []) {
            const details = draftActivityDetails(activity)
            if (!activity || !details) continue
            let at = -1
            if (activity.to) {
                at = sources.findIndex(a => a?.kind === 'FINALIZE' && a?.draft && a.draft === activity.draft)
            } else {
                for (let i = sources.length - 1; i >= 0; i--) {
                    if (sources[i]?.draft && sources[i].draft === activity.draft) {
                        at = i + 1
                        break
                    }
                }
            }
            if (at < 0) at = lines.length
            lines.splice(at, 0, {
                key: 'activity-' + activity.draft,
                when: timelineWhen({ actedAt: activity.from }) + ' to ' + (activity.to ? timelineWhen({ actedAt: activity.to }) : 'now'),
                label: DRAFT_ACTIVITY_LABEL + (activity.version ?? ''),
                details,
                by: '',
                actor: null,
                activity: true,
            })
            sources.splice(at, 0, null)
        }
    }
    const published = teaShare?.publication?.lastPublishedDate
    if (head && published) {
        lines.push({ key: 'tea-share', when: submissionDateText(published), label: TEA_SHARE_TIMELINE_LABEL, details: '', by: '', actor: null })
    }
    return lines
}

export const SUBMISSION_FDA_NUMBER_MAX = 32

/** The Record as sent form (FDAW-10 3.7). */
export interface RecordSentForm { sentDate: string | null, submissionType: string | null, fdaNumber: string }
/** The Add timeline entry form. */
export interface TimelineEntryForm { entryKind: string | null, entryDate: string | null, decision: string | null, note: string }
/** The Withdraw form. */
export interface WithdrawSentForm { withdrawnDate: string | null, reason: string }

function trimmed (s: string | null | undefined): string {
    return (s ?? '').trim()
}

/** The client's check of an FDA number: its length only; the server decides the characters. */
export function fdaNumberError (n: string | null | undefined, required: boolean): string | null {
    const v = trimmed(n)
    if (required && !v) return 'An FDA number is required'
    if (v.length > SUBMISSION_FDA_NUMBER_MAX) return 'At most 32 characters'
    return null
}

/** What stops the Record as sent form from sending: presence and lengths only (the server decides the rest). */
export function recordSentProblem (f: RecordSentForm | null | undefined): string | null {
    if (!f) return null
    if (!f.sentDate) return 'A sent date is required'
    if (!f.submissionType) return 'A submission type is required'
    return fdaNumberError(f.fdaNumber, false)
}

/** FDAW-402: the Record as sent problem the form shows; null until a field was changed or Record was pressed. */
export function recordSentShownProblem (f: RecordSentForm | null | undefined, shown: boolean): string | null {
    return shown ? recordSentProblem(f) : null
}

export const RECORD_SENT_WHAT_HAPPENS_HEADING = 'What happens'

/** FDAW-402 (from the Pro backend's record-as-sent commit and the archive rule): what Record as sent changes, one line per entry. */
export function recordSentConsequences (head: any): string[] {
    const n = head?.latestVersion ?? ''
    const m = head?.currentSentVersion
    const lines = [
        'v' + n + ' is marked Sent to FDA with this sent date and submission type, and with the FDA number if one is given. '
            + 'Its files do not change: they were fixed when v' + n + ' was finalized.',
        'This cannot be undone. v' + n + ' can no longer be cancelled, and its sent date and submission type cannot be changed. '
            + 'Afterwards you can add or change the FDA number, add timeline entries, and record a withdrawal at FDA (More > Withdraw).',
    ]
    if (typeof m === 'number' && m !== head?.latestVersion) lines.push('v' + m + ', Sent now, becomes Amended by v' + n + '.')
    lines.push('If v' + n + ' replaces a Sent version of another release, that version becomes Superseded.',
        'The record of review of each version this changes will list the new act, so a zip of that version downloaded before then no longer counts for archiving.')
    return lines
}

/** The Record as sent variables: the version shown (the head's latestVersion as read), a blank number as null. */
export function recordSentVariables (head: any, f: RecordSentForm): Record<string, any> {
    return { submission: head?.uuid, version: head?.latestVersion, sentDate: f.sentDate, submissionType: f.submissionType,
        fdaNumber: trimmed(f.fdaNumber) || null }
}

/** What stops the Add timeline entry form: the kind, the date, a decision only for DECISION, the note's length. */
export function timelineEntryProblem (f: TimelineEntryForm | null | undefined): string | null {
    if (!f) return null
    if (!f.entryKind) return 'An entry kind is required'
    if (!f.entryDate) return 'An entry date is required'
    if (f.entryKind === 'DECISION' && !f.decision) return 'A decision is required'
    return submissionReasonError(f.note, false)
}

/** The Add timeline entry variables: a decision only for DECISION, a blank note as null. */
export function timelineEntryVariables (head: any, f: TimelineEntryForm): Record<string, any> {
    return { submission: head?.uuid, entryKind: f.entryKind, entryDate: f.entryDate,
        decision: f.entryKind === 'DECISION' ? f.decision : null, note: trimmed(f.note) || null }
}

/** What stops the Withdraw form: the date and the required reason. */
export function withdrawSentProblem (f: WithdrawSentForm | null | undefined): string | null {
    if (!f) return null
    if (!f.withdrawnDate) return 'A withdrawal date is required'
    return submissionReasonError(f.reason, true)
}

/** The Withdraw variables. */
export function withdrawSentVariables (head: any, f: WithdrawSentForm): Record<string, any> {
    return { submission: head?.uuid, withdrawnDate: f.withdrawnDate, reason: trimmed(f.reason) }
}

/** What the head offers once Final (FDAW-10 3.7): Record as sent on a FINAL head; the Sent acts while a version is Sent. */
export function submissionSentActs (head: any): { recordSent: boolean, sentActs: boolean } {
    return { recordSent: head?.state === 'FINAL', sentActs: head?.currentSentVersion != null }
}

/** FDAW-320: the head's recorded FDA number, trimmed; '' when none. */
export function recordedFdaNumber (head: any): string {
    return trimmed(head?.fdaNumber)
}

/** FDAW-320 3.1: the FDA number Record as sent starts with: the Sent version's, which a blank send keeps (server rule); '' when no version is Sent. */
export function recordSentNumberOf (head: any): string {
    return head?.currentSentVersion != null ? recordedFdaNumber(head) : ''
}

/** FDAW-320 3.1: the line under a prefilled FDA number field; null when nothing is prefilled. */
export function recordSentNumberHelp (head: any): string | null {
    const n = recordSentNumberOf(head)
    if (!n) return null
    return 'Recorded on v' + head.currentSentVersion + '. Keep it when FDA filed this version under the same number; a blank field also keeps it.'
}

/** FDAW-320 3.2: the label of the FDA number act: Change once a number is recorded. */
export function fdaNumberActLabel (head: any): 'Add FDA number' | 'Change FDA number' {
    return recordedFdaNumber(head) ? 'Change FDA number' : 'Add FDA number'
}

/** The lifecycles a submission may be created at: ASSEMBLED and above (the server decides again). */
export const SUBMITTABLE_LIFECYCLES = ['ASSEMBLED', 'READY_TO_SHIP', 'GENERAL_AVAILABILITY', 'END_OF_MARKETING',
    'END_OF_DISTRIBUTION', 'END_OF_SUPPORT', 'END_OF_LIFE']

export const CREATE_LIFECYCLE_REASON = 'The release must be Assembled or later'

export function canCreateSubmission (lifecycle: string | null | undefined): boolean {
    return !!lifecycle && SUBMITTABLE_LIFECYCLES.includes(lifecycle)
}

export interface SubmissionReleaseRow {
    release: string
    version: string
    lifecycle: string
    createdDate: string | null
    byKind: Record<string, any | null>
}

function newestFirst (a: any, b: any): number {
    const ta = a?.createdDate ? Date.parse(a.createdDate) : 0
    const tb = b?.createdDate ? Date.parse(b.createdDate) : 0
    return tb - ta
}

/** One row per release of the selected feature set, newest first, with its head per kind (or null). */
export function submissionReleaseRows (releases: any[] | null | undefined, heads: any[] | null | undefined,
    kinds: string[]): SubmissionReleaseRow[] {
    const byRelease = new Map<string, Record<string, any>>()
    for (const h of heads ?? []) {
        if (!h?.release) continue
        const m = byRelease.get(h.release) ?? {}
        m[h.kind] = h
        byRelease.set(h.release, m)
    }
    return [...(releases ?? [])].filter(r => r?.uuid).sort(newestFirst).map(r => {
        const m = byRelease.get(r.uuid) ?? {}
        const byKind: Record<string, any | null> = {}
        for (const k of kinds) byKind[k] = m[k] ?? null
        return { release: r.uuid, version: r.version ?? '', lifecycle: r.lifecycle ?? '', createdDate: r.createdDate ?? null, byKind }
    })
}

/** The product panel's marker for a head its state filter hides (FDAW-63); fixed text, never the hidden state. */
export const SUBMISSION_FILTERED_OUT_TEXT = 'Not in filter'

/** Whether a head passes the product panel's state filter (FDAW-63): no filter passes every head, as the server's rule. */
export function submissionInStateFilter (head: any, state: string | null | undefined): boolean {
    return !state || head?.state === state
}

/** The heads whose release is not in the list: submissions on releases of other feature sets. */
export function submissionOtherRows (releases: any[] | null | undefined, heads: any[] | null | undefined): any[] {
    const listed = new Set((releases ?? []).map(r => r?.uuid))
    return (heads ?? []).filter(h => h?.release && !listed.has(h.release)).map(h => ({
        uuid: h.uuid,
        release: h.release,
        releaseVersion: h.releaseVersion ?? '',
        kind: h.kind,
        state: h.state,
        latestVersion: h.latestVersion,
        lastActDate: h.lastActDate ?? null,
    }))
}

/** Whether a submission ref names no stored row: the server's built-in (source DEFAULT, row null). */
export function submissionRefBuiltIn (ref: any): boolean {
    return !ref || !ref.row || !ref.source || ref.source === 'DEFAULT'
}

/**
 * "<source label>, revision <n>" (FDAW-78 3.5, L5: `this product's own settings, revision 0`), or the built-in
 * defaults when the ref names no row. `typeWord` words a COMPONENT source: `product` or `component`.
 */
export function submissionRefLabel (ref: any, names: Record<string, string> = {}, typeWord?: string | null): string {
    if (submissionRefBuiltIn(ref)) return 'built-in defaults'
    return packageSourceLabel(ref, names, typeWord) + ', revision ' + (ref.revision ?? 0)
}

/** The product-or-component word of a component type: PRODUCT reads `product`, anything else `component`. */
export function componentTypeWord (componentType: string | null | undefined): string {
    return componentType === 'PRODUCT' ? 'product' : 'component'
}

/** A text with its first letter capital, for a table cell. */
export function capitalFirst (s: string | null | undefined): string {
    return s ? s.charAt(0).toUpperCase() + s.slice(1) : ''
}

/**
 * "<name> (<source label>, revision <n>)" for the SBOM profile a version applied; a built-in other than
 * `default` (the server's `fda`) reads "<name> (built-in)".
 */
export function submissionProfileLabel (ref: any, names: Record<string, string> = {}, typeWord?: string | null): string {
    if (!ref) return ''
    if (submissionRefBuiltIn(ref) && ref.name && ref.name !== SBOM_DEFAULT_NAME) return ref.name + ' (built-in)'
    return (ref.name ?? '') + ' (' + submissionRefLabel(ref, names, typeWord) + ')'
}

/** The manifest's download name (no field carries one; decision D7). */
export function manifestFileName (version: any): string {
    return 'submission-' + (version?.submission ?? '') + '-v' + (version?.version ?? '') + '-manifest.json'
}

/** The manifest's download, or null when no integer version of it is recorded. */
export function manifestDownloadRef (version: any): ArtifactDownloadRef | null {
    return artifactDownloadRef(version?.manifestArtifact, version?.manifestArtifactVersion, manifestFileName(version))
}

/** A head's versions, newest first, with the table's labels. */
export function submissionVersionRows (head: any, names: Record<string, string> = {}, typeWord?: string | null): any[] {
    const versions: any[] = [...(head?.versions ?? [])].sort((a, b) => (b?.version ?? 0) - (a?.version ?? 0))
    return versions.map(v => {
        const parts: any[] = v.parts ?? []
        return {
            key: v.version,
            version: v.version,
            createdDate: v.createdDate ?? null,
            createdBy: v.createdBy ?? null,
            createdByName: v.createdByName ?? null,
            // FDAW-101 C11: the version's own reason text, else its reason category's label
            reason: (typeof v.reason === 'string' && v.reason.trim()) ? v.reason : labelOf(NEW_VERSION_REASON_LABELS, v.newVersionReason),
            settingsLabel: capitalFirst(submissionRefLabel(v.settings, names, typeWord)),
            profileLabel: submissionProfileLabel(v.sbomProfile, names, typeWord),
            partCount: parts.length,
            // FDAW-24 C11 (F-8): generated means PRODUCED only; referenced files are counted on their own
            producedCount: parts.filter(p => p?.outcome === 'PRODUCED').length,
            referencedCount: parts.filter(p => p?.outcome === 'REFERENCED').length,
            skippedCount: parts.filter(p => p?.outcome === 'SKIPPED').length,
            manifestSha256: v.manifestSha256 ?? '',
            manifestSha256Short: teaShortSha(v.manifestSha256),
            versionObject: v,
        }
    })
}

/** FDAW-24 C11: the versions table's Parts cell, `<g> generated, <r> referenced, <s> skipped`, a 0 printed too. */
export function submissionPartsSummary (row: any): string {
    return (row?.producedCount ?? 0) + ' generated, ' + (row?.referencedCount ?? 0) + ' referenced, '
        + (row?.skippedCount ?? 0) + ' skipped'
}

/**
 * The version switcher's options (FDAW-24 3.4), newest first: `v<n> · <state text>`, and ` (on file with FDA)` on the
 * head's current Sent version (FDAW-316 3.3).
 */
export function submissionVersionOptions (head: any): { label: string, value: number }[] {
    const versions: any[] = [...(head?.versions ?? [])].filter((v: any) => Number.isInteger(v?.version))
        .sort((a, b) => b.version - a.version)
    return versions.map((v: any) => {
        // a head that lists no state of the version (a legacy head) names the version alone
        const state = submissionVersionStateText(head, v)
        return {
            value: v.version,
            label: 'v' + v.version + (state ? ' \u00b7 ' + state : '') + (v.version === head?.currentSentVersion ? ' (on file with FDA)' : ''),
        }
    })
}

/**
 * FDAW-316 3.2: the line under the switcher while an older version is shown, `Showing v<s>. The newest version is
 * v<n> (<state text>).`, the parentheses left out when the head lists no state of v<n>; null when the shown version
 * is the newest, or either is missing. The newest is the version at `head.latestVersion` when the head lists it, else
 * the highest integer version listed.
 */
export function submissionNewerVersionText (head: any, shown: number | null | undefined): string | null {
    if (shown == null) return null
    const versions: any[] = (head?.versions ?? []).filter((v: any) => Number.isInteger(v?.version))
    if (!versions.length) return null
    const newest = versions.find((v: any) => v.version === head?.latestVersion)
        ?? versions.reduce((a: any, b: any) => (b.version > a.version ? b : a))
    if (newest.version === shown) return null
    const state = submissionVersionStateText(head, newest)
    return 'Showing v' + shown + '. The newest version is v' + newest.version + (state ? ' (' + state + ')' : '') + '.'
}

/**
 * The parts of a version split for the package page (FDAW-24 3.7): `files`, every part but RAW_ARTIFACTS, for the
 * parts table; `attached`, the RAW_ARTIFACTS rows that are not SKIPPED, for Attached documents; and the line shown when
 * there is none: the skip text of a SKIPPED RAW_ARTIFACTS row, or that the version has none.
 */
export function submissionPartGroups (version: any): { files: any[], attached: any[], attachedSkipText: string } {
    const rows = submissionPartRows(version)
    const raw = rows.filter(r => r.part === 'RAW_ARTIFACTS')
    const attached = raw.filter(r => r.outcome !== 'SKIPPED')
    const skipped = raw.find(r => r.outcome === 'SKIPPED')
    let attachedSkipText = ''
    if (!attached.length) {
        attachedSkipText = skipped ? 'No attached documents: ' + (skipped.skipText || skipped.outcomeLabel)
            : 'No attached documents in this version'
    }
    return { files: rows.filter(r => r.part !== 'RAW_ARTIFACTS'), attached, attachedSkipText }
}

/** FDAW-318: the leaf of a package zip entry name (after its last '/'), or '' when there is none. */
export function zipLeafName (entry: string | null | undefined): string {
    return typeof entry === 'string' ? entry.slice(entry.lastIndexOf('/') + 1) : ''
}

/**
 * The parts of one version, in manifest order; a SKIPPED part and one with no integer version have no download.
 * File name and size are the zip's (`zipEntryName`, `pinnedSize`) for a generated or referenced file, falling back
 * to the recorded ones; an attached document keeps its stored name.
 */
export function submissionPartRows (version: any): any[] {
    return (version?.parts ?? []).map((p: any, index: number) => {
        const skipped = p?.outcome === 'SKIPPED'
        const reason = labelOf(PART_SKIP_REASON_LABELS, p?.skipReason)
        const attachedDocument = p?.part === 'RAW_ARTIFACTS'
        const fileName = attachedDocument ? (p.fileName ?? '') : (zipLeafName(p.zipEntryName) || (p.fileName ?? ''))
        const size = attachedDocument ? (p.size ?? null) : (p.size ?? p.pinnedSize ?? null)
        return {
            // FDAW-24 3.7: one RAW_ARTIFACTS row per attached document, so the part alone is no key
            key: p.part + ':' + index,
            part: p.part,
            label: packagePartLabel(p.part),
            requirement: p.requirement ?? '',
            outcome: p.outcome ?? '',
            outcomeLabel: labelOf(SUBMISSION_PART_OUTCOME_LABELS, p.outcome),
            fileName,
            mediaType: p.mediaType ?? '',
            size,
            sha256: p.sha256 ?? '',
            sha256Short: teaShortSha(p.sha256),
            skipText: skipped ? [reason, p.detail].filter(Boolean).join(': ') : '',
            download: skipped ? null : artifactDownloadRef(p.artifact, p.artifactVersion, fileName),
        }
    })
}

/** A Swal confirmation: constant title (titleText) and button, the names in `text` only. */
export interface SubmissionConfirm { titleText: string, text: string, confirmButtonText: string }

/** The release an act names. */
export interface SubmissionNames {
    componentName?: string | null
    releaseVersion?: string | null
    componentType?: string | null
}

/**
 * Who acted, as the page shows it (task FDAW-4, B14): the server-resolved name (a name, or a current
 * member's email), else 'removed user' when the record names someone the server could not resolve.
 * The uuid itself is never the text; the panel puts it in a title attribute.
 */
export function submissionActorText (name: string | null | undefined, uuid: string | null | undefined): string {
    if (name) return name
    return uuid ? 'removed user' : ''
}

/**
 * The `<release>` of every dialog (FDAW-32 3.3): the component name and the release version, each one line
 * with no bidirectional control (teaOneLine), joined by one space.
 */
export function submissionReleaseLabel (n: SubmissionNames | null | undefined): string {
    return [teaOneLine(n?.componentName), teaOneLine(n?.releaseVersion)].filter(Boolean).join(' ')
}

export function submissionCancelConfirm (head: any, n: SubmissionNames): SubmissionConfirm {
    const v = head?.latestVersion ?? ''
    const m = head?.currentSentVersion
    return {
        titleText: 'Cancel v' + v + '?',
        text: 'Marks v' + v + ' of the ' + packageKindLabel(head?.kind) + ' submission of ' + submissionReleaseLabel(n)
            + ' as Cancelled. Nothing is sent to FDA or withdrawn there, and no version or file is deleted. This cannot be '
            + 'undone: v' + v + ' can no longer be recorded as sent; a draft finalized as v' + (Number(head?.latestVersion) + 1)
            + ' can be sent instead. The record of review of v' + v + ' will list the cancellation, so a zip of v' + v
            + ' downloaded before then no longer counts for archiving.'
            + (typeof m === 'number' && m !== head?.latestVersion ? ' v' + m + ' stays Sent to FDA.' : ''),
        confirmButtonText: 'Cancel v' + v,
    }
}

/** FDAW-402: the label of the red button on a Final head; it names the version the act cancels. */
export function submissionCancelLabel (head: any): string {
    return 'Cancel v' + (head?.latestVersion ?? '')
}

/** FDAW-402: the tooltip of the Cancel button. */
export function submissionCancelHint (head: any): string {
    return 'Marks v' + (head?.latestVersion ?? '') + ' Cancelled. Nothing is sent to FDA or withdrawn there.'
}

/** FDAW-402: the dialog's keep button. */
export function submissionCancelKeepText (head: any): string {
    return 'Keep v' + (head?.latestVersion ?? '')
}

export const SUBMISSION_CANCEL_CHANGED_TEXT = 'Nothing was cancelled: this submission changed since the page was read. Review it again.'

/** FDAW-402 F-1: the head as re-read still shows what the Cancel dialog named: FINAL, same latest and Sent version. */
export function submissionCancelStillNamed (shown: any, fresh: any): boolean {
    return Boolean(shown && fresh) && fresh.uuid === shown.uuid && fresh.state === 'FINAL'
        && fresh.latestVersion === shown.latestVersion
        && (fresh.currentSentVersion ?? null) === (shown.currentSentVersion ?? null)
}

/** FDAW-402 F-1: the dialog after Cancel, from the server's answer; a warning when it cancelled another version. */
export function submissionCancelledDialog (head: any, result: any): { titleText: string, text: string, icon: 'success' | 'warning' } {
    const shown = head?.latestVersion
    const done = result?.submission?.latestVersion ?? shown
    if (done === shown) return { titleText: 'Submission', text: 'v' + (done ?? '') + ' cancelled.', icon: 'success' }
    return { titleText: 'Submission', text: 'v' + done + ' cancelled, not v' + (shown ?? '') + ': v' + done
        + ' was finalized after the check.', icon: 'warning' }
}

export const SUBMISSION_REASON_MAX = 2048

/** The client copy of the server's REASON_REQUIRED and REASON_INVALID rules; null when the reason may be sent. */
export function submissionReasonError (reason: string | null | undefined, required: boolean): string | null {
    // The server strips the reason first (SubmissionService.normalizedReason): so does the check.
    const r = (reason ?? '').trim()
    if (required && !r) return 'A reason is required'
    if (r.length > SUBMISSION_REASON_MAX) return 'At most 2048 characters'
    // FDAW-173 F-3: the server's rule (SupportTextBounds' multi-line one): C0 but TAB/LF/CR, DEL, C1 and every format
    // character (\p{Cf}: bidirectional controls, zero-width characters, the byte order mark), on the untrimmed value
    // because trim() removes U+FEFF and Java's strip() does not. The server stays the authority.
    // eslint-disable-next-line no-control-regex
    if (/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f-\u009f\p{Cf}]/u.test(reason ?? '')) return 'Control characters are not allowed'
    return null
}

/** The error dialog's text for a failed act: the TEA gateway sentence, else the server's message. */
export function submissionActErrorText (err: any): string {
    return teaActErrorText(err)
}

/**
 * The History text of a SUBMISSION release event, in words, from the unchanged stored values (FDAW-78 3.4):
 * `FDA premarket submission: version 1 created`; a shape this build does not know reads `Regulatory
 * submission updated`. Never the submission's uuid. The Action word is fdaLabels.ts historyActionLabel.
 */
export function submissionHistoryText (row: any): string {
    return submissionHistoryShape(row).text
}

/**
 * The text of a Finalize result (FDAW-78 3.5, L11): `Version 1 created.`; with no version number
 * `Submission created.`. The act's outcome is not echoed.
 */
export function submissionWrittenText (result: any): string {
    const n = result?.version?.version
    return n == null ? 'Submission created.' : 'Version ' + n + ' created.'
}
