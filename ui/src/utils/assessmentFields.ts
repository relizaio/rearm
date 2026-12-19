import {
    AnalysisState,
    CONTROL_TYPE_PICKER_VALUES,
    DISCOVERY_METHOD_OPTIONS,
    MAX_CONTROLS,
    PATCH_DISPOSITION_OPTIONS,
    RESIDUAL_RISK_OPTIONS,
    RISK_CONTROL_TYPE_OPTIONS,
    RISK_LEVEL_OPTIONS
} from '@/constants/vulnAnalysis'
import TABLE from '@/constants/assessmentRequirements.json'

/**
 * The typed assessment fields of a finding analysis (discovery method, risk level, risk
 * controls, the residual risk conclusion of FDAW-162 and the update plan of FDAW-218) as the Create and Update
 * dialogs edit them, and the permission check both
 * finding analysis views share. Pure: no store, no GraphQL.
 *
 * The backend reads a missing or null key as "keep what is stored" and an empty controls list
 * as "clear the controls", so the dialogs send a key only for a field the user changed
 * (assessmentInputOf). That also keeps a CE backend, whose input has none of the keys, working.
 */

export interface RiskControlRow {
    type: string | null
    description: string
}

export interface AssessmentForm {
    discoveryMethod: string | null
    riskLevel: string | null
    controls: RiskControlRow[]
    residualRiskAcceptability: string | null
    residualRiskRationale: string
    riskFileReference: string
    /** The update plan the dialog shows: the effective plan of the record (a Not acceptable one reads OUT_OF_CYCLE). */
    patchDisposition: string | null
    /** The update plan as stored (null on a record written before FDAW-218); never edited by the dialogs. */
    storedPatchDisposition: string | null
}

export interface VisibleAssessmentFields {
    discoveryMethod: boolean
    riskLevel: boolean
    controls: boolean
    /** The residual risk conclusion (acceptability, update plan, rationale, risk file reference): Exploitable only. */
    residualRisk: boolean
}

/** The texts the backend refuses a controls list with (AssessmentFields.validated), the ones a form can produce. */
export const CONTROLS_TOO_MANY = `controls: at most ${MAX_CONTROLS} controls per assessment`
export const CONTROL_TYPE_REQUIRED = 'control type is required'
export const CONTROL_DESCRIPTION_REQUIRED = 'control description is required'

export function emptyAssessmentForm (): AssessmentForm {
    return {
        discoveryMethod: null,
        riskLevel: null,
        controls: [],
        residualRiskAcceptability: null,
        residualRiskRationale: '',
        riskFileReference: '',
        patchDisposition: null,
        storedPatchDisposition: null
    }
}

/** The backend's PatchDisposition.effective: OUT_OF_CYCLE for a Not acceptable conclusion, else the stored plan. */
export function effectivePatchDisposition (acceptability: string | null | undefined,
    stored: string | null | undefined): string | null {
    return acceptability === 'NOT_ACCEPTABLE' ? 'OUT_OF_CYCLE' : (stored || null)
}

/** The form of a stored analysis record (or history entry); a record without the fields reads as empty. */
export function assessmentFormOf (record: any): AssessmentForm {
    return {
        discoveryMethod: record?.discoveryMethod || null,
        riskLevel: record?.riskLevel || null,
        controls: (record?.controls || []).map((c: any) => ({ type: c?.type || null, description: c?.description || '' })),
        residualRiskAcceptability: record?.residualRiskAcceptability || null,
        residualRiskRationale: record?.residualRiskRationale || '',
        riskFileReference: record?.riskFileReference || '',
        patchDisposition: effectivePatchDisposition(record?.residualRiskAcceptability, record?.patchDisposition),
        storedPatchDisposition: record?.patchDisposition ?? null
    }
}

/**
 * Does the form (the record as opened) hold a residual risk conclusion to withdraw (FDAW-219 3.7): an acceptability, a
 * non-blank rationale, a non-blank risk file reference or an update plan. The server's check is the same.
 */
export function hasConclusion (form: AssessmentForm | null | undefined): boolean {
    if (!form) return false
    return !!form.residualRiskAcceptability || !!(form.residualRiskRationale || '').trim()
        || !!(form.riskFileReference || '').trim()
        || !!form.patchDisposition || !!form.storedPatchDisposition
}

/** FDAW-222: where a residual risk conclusion is recorded, shown in place of the conclusion fields at ORG scope. */
export const CONCLUSION_SCOPE_NOTE = 'A residual risk conclusion is recorded on the release, branch or component, not organization-wide.'
/** FDAW-222: shown in the Update dialog of an organization-wide record that holds a conclusion recorded before. */
export const ORG_CONCLUSION_KEPT_NOTE = 'This organization-wide assessment keeps its residual risk conclusion as recorded. To change it, withdraw it here, or assess the finding for the release, branch or component.'

/** Is the edition one whose backend has the fields? Unknown is treated as not, so no CE backend is sent them. */
export function assessmentFieldsAvailable (installationType: string | null | undefined): boolean {
    return !!installationType && installationType !== 'OSS'
}

/**
 * Discovery method for every state but In Triage (and none); risk level and controls for Exploitable and Resolved;
 * the residual risk conclusion and the update plan for Exploitable only.
 */
export function visibleAssessmentFields (state: string | null | undefined): VisibleAssessmentFields {
    const assessed = !!state && state !== AnalysisState.IN_TRIAGE
    const risk = state === AnalysisState.EXPLOITABLE || state === AnalysisState.RESOLVED
    return { discoveryMethod: assessed, riskLevel: risk, controls: risk, residualRisk: state === AnalysisState.EXPLOITABLE }
}

/** Descriptions trimmed; a row with neither a type nor a description dropped. */
export function cleanControls (rows: RiskControlRow[] | null | undefined): RiskControlRow[] {
    return (rows || [])
        .map(r => ({ type: r?.type || null, description: (r?.description || '').trim() }))
        .filter(r => r.type !== null || r.description !== '')
}

/** The first text the backend would refuse these rows with, or null when it accepts them. */
export function validateControls (rows: RiskControlRow[] | null | undefined): string | null {
    const cleaned = cleanControls(rows)
    if (cleaned.length > MAX_CONTROLS) return CONTROLS_TOO_MANY
    for (const row of cleaned) {
        if (!row.type) return CONTROL_TYPE_REQUIRED
        if (!row.description) return CONTROL_DESCRIPTION_REQUIRED
    }
    return null
}

function sameControls (a: RiskControlRow[], b: RiskControlRow[]): boolean {
    return a.length === b.length && a.every((r, i) => r.type === b[i].type && r.description === b[i].description)
}

/**
 * The form as it is to be sent for this state: a field the state hides keeps its initial value,
 * so a value typed before the state changed is not sent.
 */
export function shownAssessmentForm (initial: AssessmentForm, form: AssessmentForm, state: string | null | undefined): AssessmentForm {
    const visible = visibleAssessmentFields(state)
    return {
        discoveryMethod: visible.discoveryMethod ? form.discoveryMethod : initial.discoveryMethod,
        riskLevel: visible.riskLevel ? form.riskLevel : initial.riskLevel,
        controls: visible.controls ? form.controls : initial.controls,
        residualRiskAcceptability: visible.residualRisk ? form.residualRiskAcceptability : initial.residualRiskAcceptability,
        residualRiskRationale: visible.residualRisk ? form.residualRiskRationale : initial.residualRiskRationale,
        riskFileReference: visible.residualRisk ? form.riskFileReference : initial.riskFileReference,
        patchDisposition: visible.residualRisk ? form.patchDisposition : initial.patchDisposition,
        storedPatchDisposition: initial.storedPatchDisposition
    }
}

/**
 * The input keys to send, only for a field the user changed: discoveryMethod and riskLevel when
 * set and different from the initial value; controls (cleaned, [] to clear) when they differ
 * from the initial ones in order or content; residualRiskAcceptability when set and different; the residual risk
 * rationale and the risk file reference, trimmed, when their trimmed value differs from the trimmed initial one
 * ('' to clear a stored text). patchDisposition (FDAW-218 3.8) when set, different from the stored plan
 * (initial.storedPatchDisposition, not the shown one), and not Not acceptable both before and now: so the save sends
 * the plan the user sees whenever the server would otherwise keep another, and an untouched Not acceptable record
 * sends none. For a create, initial is emptyAssessmentForm(). FDAW-220 3.8: with reconfirm true and an acceptability set,
 * the acceptability is sent even when unchanged, so the save stamps the conclusion (the confirm of a carried one).
 */
export function assessmentInputOf (initial: AssessmentForm, form: AssessmentForm, reconfirm = false): Record<string, unknown> {
    const input: Record<string, unknown> = {}
    if (form.discoveryMethod && form.discoveryMethod !== initial.discoveryMethod) {
        input.discoveryMethod = form.discoveryMethod
    }
    if (form.riskLevel && form.riskLevel !== initial.riskLevel) {
        input.riskLevel = form.riskLevel
    }
    const controls = cleanControls(form.controls)
    if (!sameControls(controls, cleanControls(initial.controls))) {
        input.controls = controls.map(c => ({ type: c.type, description: c.description }))
    }
    if (form.residualRiskAcceptability
        && (reconfirm || form.residualRiskAcceptability !== initial.residualRiskAcceptability)) {
        input.residualRiskAcceptability = form.residualRiskAcceptability
    }
    const rationale = (form.residualRiskRationale || '').trim()
    if (rationale !== (initial.residualRiskRationale || '').trim()) input.residualRiskRationale = rationale
    const reference = (form.riskFileReference || '').trim()
    if (reference !== (initial.riskFileReference || '').trim()) input.riskFileReference = reference
    const keptNotAcceptable = initial.residualRiskAcceptability === 'NOT_ACCEPTABLE'
        && form.residualRiskAcceptability === 'NOT_ACCEPTABLE'
    if (form.patchDisposition && form.patchDisposition !== initial.storedPatchDisposition && !keptNotAcceptable) {
        input.patchDisposition = form.patchDisposition
    }
    return input
}

/**
 * FDAW-220 3.8: the conclusionRecord of a finding analysis (Pro): who concluded (null without a user; see
 * concludedByKind), when (RFC 3339, UTC), whether derived from the history, and whether it must be confirmed.
 */
export interface ConclusionRecord {
    concludedBy?: { user?: string | null, name?: string | null } | null
    concludedByKind: string
    concludedAt: string
    derived: boolean
    reconfirmationNeeded: boolean
}

/** `2026-12-03T10:15:30.123456Z` -> `2026-12-03 10:15 UTC` (minute precision, as the documents print it). */
export function formatConcludedAt (s: string): string {
    return s.slice(0, 16).replace('T', ' ') + ' UTC'
}

/**
 * Who concluded, by concludedByKind (FDAW-220 3.8, F-2): an API key, automation, an unknown user; for a user the
 * stored name, else "a user" for a stored stamp and null for a derived one (the API does no name lookup).
 */
export function concluderText (rec: ConclusionRecord | null | undefined): string | null {
    if (!rec) return null
    switch (rec.concludedByKind) {
    case 'API_KEY': return 'an API key'
    case 'AUTOMATED': return 'automation'
    case 'UNKNOWN': return 'an unknown user'
    default: {
        const name = rec.concludedBy?.name
        if (name) return name
        return rec.derived ? null : 'a user'
    }
    }
}

/** The stamp line of the Update dialog (FDAW-220 3.8); null without a conclusionRecord. */
export function conclusionStampText (rec: ConclusionRecord | null | undefined): string | null {
    if (!rec) return null
    const at = formatConcludedAt(rec.concludedAt)
    const by = concluderText(rec)
    if (!rec.derived) return `Concluded by ${by}, ${at}`
    return by !== null ? `Concluded by ${by}, ${at} (derived from history)` : `Concluded ${at} (derived from history)`
}

/**
 * Is the conclusion carried into a new exploitable period (FDAW-220 3.8): the server says it needs confirming, or the
 * record is not exploitable now and this save would make it exploitable with its conclusion.
 */
export function conclusionCarried (record: any, formState: string | null | undefined): boolean {
    if (record?.conclusionRecord?.reconfirmationNeeded) return true
    return !!record?.conclusionRecord && record?.analysisState !== 'EXPLOITABLE' && formState === 'EXPLOITABLE'
}

/** The carried-conclusion notice of the Update dialog (FDAW-220 3.8). */
export function conclusionCarriedText (rec: ConclusionRecord | null | undefined): string {
    const at = rec ? formatConcludedAt(rec.concludedAt) : ''
    const by = concluderText(rec) ?? 'derived from history'
    return `Residual risk conclusion carried from ${at} (${by}). The finding became exploitable again after it was`
        + ' recorded: confirm or change it.'
}

/**
 * FDAW-226 3.5: the awareness date of a finding analysis (Pro): the current value (RFC 3339, UTC), its source and the
 * reason of a person's value; whether it is estimated from the history; and the value ReARM first stored, with
 * whether the current one is later than it.
 */
export interface AwarenessRecord {
    at: string
    source: string
    reason?: string | null
    derived: boolean
    firstSeenAt?: string | null
    firstSeenSource?: string | null
    laterThanFirstSeen: boolean
}

/** FDAW-226 3.7: the label of each awareness source. */
export const AWARENESS_SOURCE_LABELS: Record<string, string> = {
    FIRST_ATTRIBUTED: 'First seen on this device',
    SUPPLIER_VEX_RECEIVED: 'Supplier VEX received',
    OWN_VEX_RECEIVED: 'Own VEX received',
    FIRST_RECORDED: 'First recorded in ReARM',
    ADVISORY_PUBLISHED: 'Advisory published',
    MANUAL: 'Edited',
    LEGACY_ESTIMATED: 'Estimated (recorded before awareness tracking)'
}

export const AWARENESS_EDIT_TITLE = 'Change awareness date'
export const AWARENESS_EDIT_TEXT = 'The awareness date is when your organization became aware of this vulnerability.'
    + ' ReARM set it when the finding was first recorded as exploitable. A changed date is kept in the history with'
    + ' your reason.'
export const MAX_AWARENESS_REASON_LENGTH = 512

/** `2026-12-03T10:15:30.123456Z` -> `2026-12-03`. */
export function awarenessDate (at: string): string {
    return at.slice(0, 10)
}

/** `Aware since <date>`; null without an awareness value. */
export function awarenessText (rec: AwarenessRecord | null | undefined): string | null {
    if (!rec?.at) return null
    return `Aware since ${awarenessDate(rec.at)}`
}

/** The note shown when a person set a date later than the one ReARM first stored; null otherwise. */
export function awarenessLaterText (rec: AwarenessRecord | null | undefined): string | null {
    if (!rec?.laterThanFirstSeen || !rec.firstSeenAt) return null
    return `Later than ReARM first saw this finding (${awarenessDate(rec.firstSeenAt)})`
}

/** The line beside a Not acceptable conclusion (panel 3 "Display"); null without an awareness value. */
export function awarenessNotAcceptableText (rec: AwarenessRecord | null | undefined): string | null {
    if (!rec?.at) return null
    return `Aware since ${awarenessDate(rec.at)}. Correct it if you learned of this earlier.`
}

const DAY_MS = 24 * 60 * 60 * 1000

/**
 * The advisory hint of the change dialog: null unless the advisory's UTC date is before the awareness date; else the
 * hint text, a disclosure line when it is more than 30 days earlier, and the advisory's date.
 */
export function advisoryHint (rec: AwarenessRecord | null | undefined, publishedIso: string | null | undefined):
    { text: string, disclosed: string | null, date: string } | null {
    if (!rec?.at || !publishedIso) return null
    const published = new Date(publishedIso)
    if (isNaN(published.getTime())) return null
    const date = published.toISOString().slice(0, 10)
    const aware = awarenessDate(rec.at)
    if (!(date < aware)) return null
    const n = Math.round((Date.parse(aware + 'T00:00:00Z') - Date.parse(date + 'T00:00:00Z')) / DAY_MS)
    return {
        text: `Advisory published ${date}, ${n} days earlier`,
        disclosed: n > 30 ? `Publicly disclosed ${date}; an auditor may ask why awareness is later.` : null,
        date
    }
}

const pad2 = (n: number) => String(n).padStart(2, '0')

/**
 * The date picker's is-date-disabled (FDAW-226 round 2, F-5): `ts` is the cell's local midnight, so the cell's date is
 * its local calendar date; today is the UTC date of `nowMs` (the server's rule). Disabled when the cell is after today.
 */
export function awarenessDateDisabled (ts: number, nowMs: number = Date.now()): boolean {
    const d = new Date(ts)
    const cell = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
    const today = new Date(nowMs).toISOString().slice(0, 10)
    return cell > today
}

// ---- FDAW-227 3.4: the 30/60-day flag of an uncontrolled risk (Pro) ------------------------------------------------

/** An uncontrolled risk: the record's mirror is EXPLOITABLE with the residual risk conclusion Not acceptable. */
export function isUncontrolledRisk (rec: any): boolean {
    return rec?.analysisState === 'EXPLOITABLE' && rec?.residualRiskAcceptability === 'NOT_ACCEPTABLE'
}

/** `2026-12-03T10:15:30.123456Z` -> `2026-12-03`: the UTC date of an RFC 3339 UTC value. */
export function utcDay (iso: string): string {
    return iso.slice(0, 10)
}

const DAY_RE = /^\d{4}-\d{2}-\d{2}$/

/** The UTC date of a readable awareness value, else null. */
function readableAwarenessDay (at: string | null | undefined): string | null {
    if (typeof at !== 'string') return null
    const d = utcDay(at)
    if (!DAY_RE.test(d) || isNaN(Date.parse(d + 'T00:00:00Z'))) return null
    return d
}

/** Whole days from the UTC date of `awarenessAt` to the UTC date of `nowMs`, never below 0: the awareness day is day 0. */
export function uncontrolledDay (awarenessAt: string, nowMs: number = Date.now()): number {
    const d1 = utcDay(awarenessAt)
    const d2 = new Date(nowMs).toISOString().slice(0, 10)
    const n = Math.round((Date.parse(d2 + 'T00:00:00Z') - Date.parse(d1 + 'T00:00:00Z')) / DAY_MS)
    return n > 0 ? n : 0
}

/** The UTC date `k` days after the awareness date, `yyyy-MM-dd`. */
export function uncontrolledDayDate (awarenessAt: string, k: number): string {
    return new Date(Date.parse(utcDay(awarenessAt) + 'T00:00:00Z') + k * DAY_MS).toISOString().slice(0, 10)
}

/** Neutral before day 20, warning from day 20 to 30, error from day 31. */
export function uncontrolledTone (day: number): 'default' | 'warning' | 'error' {
    if (day < 20) return 'default'
    if (day <= 30) return 'warning'
    return 'error'
}

/** Row 21's detail words, for an uncontrolled risk whose awareness date cannot be read. */
export const UNCONTROLLED_NO_AWARENESS_TEXT = 'Uncontrolled risk: no awareness date'

/**
 * The badge of an uncontrolled risk; null unless {@link isUncontrolledRisk}. Fails closed: an uncontrolled risk always
 * gets a badge, the no-date text when its awareness value cannot be read.
 */
export function uncontrolledBadgeText (rec: any, nowMs: number = Date.now()): string | null {
    if (!isUncontrolledRisk(rec)) return null
    const reference = correctionReferenceOf(rec)
    const tracked = reference ? ` - tracked in ${reference}` : ''
    const day = readableAwarenessDay(rec?.awareness?.at)
    if (!day) return UNCONTROLLED_NO_AWARENESS_TEXT + tracked
    const n = uncontrolledDay(day, nowMs)
    return `Uncontrolled risk: day ${n} since awareness (day 30: ${uncontrolledDayDate(day, 30)},`
        + ` day 60: ${uncontrolledDayDate(day, 60)})${tracked}`
}

/** The badge's tone: by the day with a readable awareness value, else error (a missing date never reads as day 0). */
export function uncontrolledBadgeTone (rec: any, nowMs: number = Date.now()): 'default' | 'warning' | 'error' {
    const day = readableAwarenessDay(rec?.awareness?.at)
    if (!day) return 'error'
    return uncontrolledTone(uncontrolledDay(day, nowMs))
}

export const UNCONTROLLED_BADGE_HELP = 'Days since the awareness date (UTC) of a finding assessed as exploitable with the'
    + ' residual risk conclusion Not acceptable (uncontrolled risk). FDA postmarket cybersecurity guidance (section'
    + ' VIII.B) describes conditions at 30 and 60 days after awareness. ReARM counts the days only; it does not track or'
    + ' decide those conditions.'
export const UNCONTROLLED_ESTIMATED_HELP = 'The awareness date is estimated from the analysis history.'
export const UNCONTROLLED_NO_AWARENESS_HELP = 'No awareness date can be read for this finding, so no day is counted.'
    + ' The readiness row Uncontrolled risks in this release lists it.'

/** The help of the badge: the no-date help, or the badge help with the estimated note when the date is derived. */
export function uncontrolledBadgeHelp (rec: any): string {
    if (!readableAwarenessDay(rec?.awareness?.at)) return UNCONTROLLED_NO_AWARENESS_HELP
    return rec?.awareness?.derived ? `${UNCONTROLLED_BADGE_HELP} ${UNCONTROLLED_ESTIMATED_HELP}` : UNCONTROLLED_BADGE_HELP
}

export const UNCONTROLLED_READ_FAILED = 'Uncontrolled risks could not be read. This does not mean there are none.'
export const UNCONTROLLED_FILTER_LABEL = 'Uncontrolled risk only'
export const UNCONTROLLED_DECIDED_IN_NONE = 'not referenced'
export const UNCONTROLLED_NO_AWARENESS_CELL = 'no awareness date'

/** The list's "Aware since" cell: the UTC date and the awareness source's label, else "no awareness date". */
export function uncontrolledAwareSinceText (rec: any): string {
    const day = readableAwarenessDay(rec?.awareness?.at)
    if (!day) return UNCONTROLLED_NO_AWARENESS_CELL
    const label = AWARENESS_SOURCE_LABELS[rec?.awareness?.source]
    return label ? `${day} (${label})` : day
}

/** The list's "Day" cell: the day number, else "-". */
export function uncontrolledDayText (rec: any, nowMs: number = Date.now()): string {
    const day = readableAwarenessDay(rec?.awareness?.at)
    return day ? String(uncontrolledDay(day, nowMs)) : '-'
}

/** The list's "Update plan" cell: the dialog's label of the effective update plan, else "-". */
export function uncontrolledUpdatePlanText (rec: any): string {
    const plan = effectivePatchDisposition(rec?.residualRiskAcceptability, rec?.patchDisposition)
    return plan ? labelOf(PATCH_DISPOSITION_OPTIONS, plan) : '-'
}

/** The list's "Decided in" cell: the risk file reference, else "not referenced". */
export function uncontrolledDecidedInText (rec: any): string {
    return rec?.riskFileReference || UNCONTROLLED_DECIDED_IN_NONE
}

// ---- FDAW-227 3.5: the release's findings view (Pro) ---------------------------------------------------------------

/** One answer of uncontrolledRisksOfRelease: the record that answers for the finding, its key and its awareness. */
export interface UncontrolledRiskOfRelease {
    analysis: string
    findingId: string
    location?: string | null
    awarenessAt?: string | null
    awarenessSource?: string | null
    awarenessDerived: boolean
    correctionReference?: string | null
}

/** The key that matches an answered risk to a findings row: the finding id and its location. */
export function uncontrolledRiskKey (findingId: string | null | undefined, location: string | null | undefined): string {
    return `${findingId ?? ''}|${location ?? ''}`
}

/** The findings row's key: its id and its purl (or location). */
export function uncontrolledRowKey (row: any): string {
    return uncontrolledRiskKey(row?.id, row?.purl ?? row?.location)
}

/** The record shape the badge reads, built from an answered risk (the server answered it as uncontrolled). */
export function uncontrolledRecordOf (risk: UncontrolledRiskOfRelease): any {
    return {
        analysisState: 'EXPLOITABLE',
        residualRiskAcceptability: 'NOT_ACCEPTABLE',
        awareness: { at: risk.awarenessAt ?? null, derived: risk.awarenessDerived === true },
        correctionReference: risk.correctionReference ?? null
    }
}

/** The release view's summary line: "1 uncontrolled risk in this release", "2 uncontrolled risks in this release". */
export function uncontrolledSummaryText (n: number): string {
    return `${n} uncontrolled risk${n === 1 ? '' : 's'} in this release`
}

/** An answered risk whose key matches no row of the table, named in the summary rather than dropped. */
export function uncontrolledNotInTableText (risk: UncontrolledRiskOfRelease): string {
    return `not in the table: ${risk.findingId} on ${risk.location ?? 'no location'}`
}

/** The list's "Correction/CAPA reference" cell: the stored reference, else "-". */
export function uncontrolledCorrectionReferenceText (rec: any): string {
    return correctionReferenceOf(rec) || '-'
}

// ---- FDAW-227 3.6: the correction/CAPA reference (Pro) ------------------------------------------------------------

export const CORRECTION_REFERENCE_LABEL = 'Correction/CAPA reference'
export const CORRECTION_REFERENCE_TEXT = 'Where your organization tracks the correction of this uncontrolled risk, for'
    + ' example a CAPA number. It is shown with the day count and does not end it.'
export const MAX_CORRECTION_REFERENCE_LENGTH = 512

/** A correction/CAPA reference shape: the record's `{ reference, setByName, setAt }` (VulnAnalysisWebDto). */
export interface CorrectionReferenceRecord {
    reference: string
    setByName?: string | null
    setAt: string
}

/**
 * The stored correction/CAPA reference of a record, else null: the record's `correctionReference.reference`, or the
 * plain string of a release view's UncontrolledRisk (FDAW-227 3.5).
 */
export function correctionReferenceOf (rec: any): string | null {
    const c = rec?.correctionReference
    if (typeof c === 'string') return c || null
    return typeof c?.reference === 'string' && c.reference ? c.reference : null
}

/** `<reference> (set by <name, else "a user">, <UTC date>)`; null without a stored reference. */
export function correctionReferenceText (rec: any): string | null {
    const c = rec?.correctionReference
    const reference = correctionReferenceOf(rec)
    if (!reference) return null
    const setAt = typeof c?.setAt === 'string' && c.setAt ? `, ${utcDay(c.setAt)}` : ''
    return `${reference} (set by ${c?.setByName || 'a user'}${setAt})`
}

/** The update plan options for a conclusion (FDAW-218 3.8): No update needed only with Acceptable; Not acceptable: Out-of-cycle. */
export function updatePlanOptions (acceptability: string | null | undefined): Array<{ label: string, value: string }> {
    if (acceptability === 'NOT_ACCEPTABLE') return PATCH_DISPOSITION_OPTIONS.filter(o => o.value === 'OUT_OF_CYCLE')
    if (acceptability === 'ACCEPTABLE') return PATCH_DISPOSITION_OPTIONS.slice()
    return PATCH_DISPOSITION_OPTIONS.filter(o => o.value !== 'NOT_NEEDED')
}

/** The update plan after the conclusion changed: Not acceptable sets Out-of-cycle; only Acceptable keeps No update needed. */
export function applyUpdatePlanRule (form: AssessmentForm): void {
    if (form.residualRiskAcceptability === 'NOT_ACCEPTABLE') form.patchDisposition = 'OUT_OF_CYCLE'
    else if (form.residualRiskAcceptability !== 'ACCEPTABLE' && form.patchDisposition === 'NOT_NEEDED') {
        form.patchDisposition = null
    }
}

/** Is the update plan locked (a Not acceptable conclusion always has an out-of-cycle update). */
export function updatePlanLocked (form: AssessmentForm): boolean {
    return form.residualRiskAcceptability === 'NOT_ACCEPTABLE'
}

/**
 * The control kinds a row offers: the picker's kinds, plus PLANNED_UPDATE only when the row already holds it, so a
 * stored planned update is never lost or renamed and a new row cannot pick it.
 */
export function controlTypeOptions (current: string | null | undefined): Array<{ label: string, value: string }> {
    return RISK_CONTROL_TYPE_OPTIONS.filter(o => CONTROL_TYPE_PICKER_VALUES.includes(o.value)
        || (o.value === 'PLANNED_UPDATE' && current === 'PLANNED_UPDATE'))
}

/** The text before the missing labels (FDAW-162's RESIDUAL_RISK_MISSING_PREFIX, renamed by FDAW-169). */
export const ASSESSMENT_MISSING_PREFIX = 'Needed before a regulatory package can be confirmed or finalized: '
/** FDAW-231 3.5: the prefix while FDA premarket is not offered to the organization. */
export const ASSESSMENT_MISSING_PREFIX_NEUTRAL = 'Still missing for a complete assessment: '

/**
 * The requirement table (FDAW-231 3.3): ui/src/constants/assessmentRequirements.json is a byte copy of the file
 * the backend generates from AssessmentRequirements and pins in AssessmentRequirementsTest; never edit it by hand.
 */
export interface AssessmentRequirement {
    gap: string, states: string[], kevOnly: boolean,
    /** FDAW-223: the row applies only with this residual risk conclusion; null: whatever the conclusion. */
    conclusion: string | null,
    anyOf: string[]
}
export interface AssessmentRequirementTable {
    version: number, fields: string[], gaps: Array<{ gap: string, label: string }>, requirements: AssessmentRequirement[]
}
export const ASSESSMENT_REQUIREMENTS: AssessmentRequirementTable = TABLE

/** The fields a requirement can ask for (AssessmentRequirements.Field). */
export type AssessmentFieldId = 'DISCOVERY_METHOD' | 'JUSTIFICATION' | 'DETAILS' | 'RISK_LEVEL' | 'CONTROLS'
    | 'RESPONSES' | 'RECOMMENDATION' | 'WORKAROUND' | 'RESIDUAL_RISK_ACCEPTABILITY' | 'RESIDUAL_RISK_RATIONALE'
    | 'PATCH_DISPOSITION' | 'CONTROLS_IN_PLACE'

/**
 * A gap of the table (AssessmentGap). A dialog never produces NO_PACKAGE_IDENTIFIER (it asks no purl question), but
 * the table labels it as the record does.
 */
export type AssessmentGapCode = string

/** The backend's AssessmentLabels.of(AssessmentGap), from the table: every gap, in enum order. */
export const ASSESSMENT_GAP_LABELS: Record<string, string> = Object.fromEntries(
    ASSESSMENT_REQUIREMENTS.gaps.map(g => [g.gap, g.label]))

/** The answers of a dialog that are not assessment fields. */
export interface AnalysisAnswers {
    justification: string | null
    details: string
    responses: string[]
    recommendation: string
    workaround: string
}

const blank = (v: string | null | undefined) => !(v || '').trim()

/** The answers of a dialog's form data (state-hidden answers are already cleared by the dialogs). */
export function answersOf (formData: any): AnalysisAnswers {
    return {
        justification: formData?.justification || null,
        details: formData?.details || '',
        responses: formData?.responses || [],
        recommendation: formData?.recommendation || '',
        workaround: formData?.workaround || ''
    }
}

/** Which dialog items carry the * mark (true = mark it), whatever they hold now: one key per field of the table. */
export interface RequiredAssessmentFields {
    discoveryMethod: boolean
    justification: boolean
    details: boolean
    riskLevel: boolean
    controls: boolean
    responses: boolean
    recommendation: boolean
    workaround: boolean
    residualRiskAcceptability: boolean
    residualRiskRationale: boolean
    /** The Update plan item. */
    patchDisposition: boolean
}

/**
 * The dialog item of each field: its key in RequiredAssessmentFields and the name the legend sentences use (the
 * dialog's field label; Details keeps the short name its item's "Details (Impact Statement)" starts with).
 */
export const ASSESSMENT_FIELD_ITEMS: Record<AssessmentFieldId, { key: keyof RequiredAssessmentFields, label: string }> = {
    DISCOVERY_METHOD: { key: 'discoveryMethod', label: 'Discovery method' },
    JUSTIFICATION: { key: 'justification', label: 'Justification' },
    DETAILS: { key: 'details', label: 'Details' },
    RISK_LEVEL: { key: 'riskLevel', label: 'Risk level' },
    CONTROLS: { key: 'controls', label: 'Risk controls' },
    RESPONSES: { key: 'responses', label: 'Responses' },
    RECOMMENDATION: { key: 'recommendation', label: 'Recommendation' },
    WORKAROUND: { key: 'workaround', label: 'Workaround' },
    RESIDUAL_RISK_ACCEPTABILITY: { key: 'residualRiskAcceptability', label: 'Residual risk conclusion' },
    RESIDUAL_RISK_RATIONALE: { key: 'residualRiskRationale', label: 'Residual risk rationale' },
    PATCH_DISPOSITION: { key: 'patchDisposition', label: 'Update plan' },
    /** FDAW-223: a control other than a planned update; the same dialog item as CONTROLS. */
    CONTROLS_IN_PLACE: { key: 'controls', label: 'Risk controls' }
}

const itemOf = (field: string) => (ASSESSMENT_FIELD_ITEMS as Record<string, { key: keyof RequiredAssessmentFields,
    label: string } | undefined>)[field]

/**
 * The backend's Field.presentIn on a dialog's values: the same presence tests. The form holds the effective update
 * plan (assessmentFormOf). A field id this UI does not know is absent, so its gap stays listed.
 */
function fieldPresent (field: string, answers: AnalysisAnswers, form: AssessmentForm): boolean {
    switch (field) {
    case 'DISCOVERY_METHOD': return !!form.discoveryMethod
    case 'JUSTIFICATION': return !!answers.justification
    case 'DETAILS': return !blank(answers.details)
    case 'RISK_LEVEL': return !!form.riskLevel
    case 'CONTROLS': return cleanControls(form.controls).length > 0
    case 'RESPONSES': return (answers.responses || []).length > 0
    case 'RECOMMENDATION': return !blank(answers.recommendation)
    case 'WORKAROUND': return !blank(answers.workaround)
    case 'RESIDUAL_RISK_ACCEPTABILITY': return !!form.residualRiskAcceptability
    case 'RESIDUAL_RISK_RATIONALE': return !blank(form.residualRiskRationale)
    case 'PATCH_DISPOSITION': return !!form.patchDisposition
    case 'CONTROLS_IN_PLACE': {
        // an empty list is the CONTROLS gap, not this one
        const c = cleanControls(form.controls)
        return c.length === 0 || c.some(x => x.type !== 'PLANNED_UPDATE')
    }
    default: return false
    }
}

/**
 * The rows of the table that apply in this state: the state listed, a kevOnly row only for a known exploited one, and
 * a row with a conclusion only with that residual risk conclusion (FDAW-223).
 */
function applicableRows (state: string, knownExploited: boolean, table: AssessmentRequirementTable,
    conclusion: string | null = null): AssessmentRequirement[] {
    return table.requirements.filter(r => r.states.includes(state) && (!r.kevOnly || knownExploited)
        && (r.conclusion == null || r.conclusion === conclusion))
}

/**
 * The backend's AssessmentCompleteness.gapsOf for one dialog's values, in the table's gap order; [] = the gate accepts
 * it. Both sides evaluate the same table (AssessmentRequirements.ROWS). Pass the shownAssessmentForm, so a value typed
 * under a hidden state does not count.
 */
export function assessmentGapsOf (state: string | null | undefined, answers: AnalysisAnswers,
    form: AssessmentForm, knownExploited: boolean, table: AssessmentRequirementTable = ASSESSMENT_REQUIREMENTS): AssessmentGapCode[] {
    if (!state) return ['NO_ASSESSMENT']
    if (state === AnalysisState.IN_TRIAGE) return ['IN_TRIAGE']
    const gaps = new Set<string>()
    for (const r of applicableRows(state, knownExploited, table, form.residualRiskAcceptability)) {
        if (!r.anyOf.some(f => fieldPresent(f, answers, form))) gaps.add(r.gap)
    }
    return table.gaps.map(g => g.gap).filter(g => gaps.has(g))
}

function noMarks (): RequiredAssessmentFields {
    return {
        discoveryMethod: false,
        justification: false,
        details: false,
        riskLevel: false,
        controls: false,
        responses: false,
        recommendation: false,
        workaround: false,
        residualRiskAcceptability: false,
        residualRiskRationale: false,
        patchDisposition: false
    }
}

/**
 * The marks of the applicable rows and the several-field rows that marked their fields (for the legend's choice
 * sentences): every field of a one-field row is marked; a several-field row marks all its fields unless one of them
 * is already marked by a one-field row, which then meets it.
 */
function marksOf (state: string, knownExploited: boolean, table: AssessmentRequirementTable,
    conclusion: string | null = null):
    { marks: RequiredAssessmentFields, choices: AssessmentRequirement[], rows: AssessmentRequirement[] } {
    const marks = noMarks()
    const rows = applicableRows(state, knownExploited, table, conclusion)
    const single = new Set<string>()
    for (const r of rows) {
        if (r.anyOf.length !== 1) continue
        single.add(r.anyOf[0])
        const item = itemOf(r.anyOf[0])
        if (item) marks[item.key] = true
    }
    const choices: AssessmentRequirement[] = []
    for (const r of rows) {
        if (r.anyOf.length < 2 || r.anyOf.some(f => single.has(f))) continue
        const items = r.anyOf.map(itemOf).filter(i => !!i)
        items.forEach(i => { marks[i!.key] = true })
        if (items.length) choices.push(r)
    }
    return { marks, choices, rows }
}

/**
 * The table's marks on the dialog's items, without the values; nothing for no state and In triage. A row with a
 * conclusion marks its item only when that conclusion is chosen (FDAW-223: Update plan with Acceptable).
 */
export function requiredAssessmentFields (state: string | null | undefined, knownExploited: boolean,
    table: AssessmentRequirementTable = ASSESSMENT_REQUIREMENTS, conclusion: string | null = null): RequiredAssessmentFields {
    if (!state || state === AnalysisState.IN_TRIAGE) return noMarks()
    return marksOf(state, knownExploited, table, conclusion).marks
}

/** FDAW-223 (panel 3 T1a): the dialog's warning when every listed control of an Acceptable conclusion is a planned update. */
export const CONTROLS_NOT_IN_PLACE_NOTE = 'A planned update does not control the risk until it ships. Add a design,'
    + ' compensating or labeling control, or conclude Not acceptable (uncontrolled risk).'
/** FDAW-223: the dialog's prompt when labeling is the only control in place under an Acceptable conclusion; no gap. */
export const LABELING_ONLY_NOTE = 'Labeling is the only risk control in place. Check that your risk management file'
    + ' supports Acceptable (controlled risk) with labeling alone.'

/**
 * FDAW-223 (panel 3 count A'): Exploitable, concluded Acceptable, and the controls in place are labeling only: at least
 * one labeling control and every control labeling or a planned update.
 */
export function labelingOnly (state: string | null | undefined, form: AssessmentForm): boolean {
    if (state !== AnalysisState.EXPLOITABLE || form.residualRiskAcceptability !== 'ACCEPTABLE') return false
    const types = cleanControls(form.controls).map(c => c.type)
    return types.includes('LABELING') && types.every(t => t === 'LABELING' || t === 'PLANNED_UPDATE')
}

export const ASSESSMENT_REQUIRED_LEGEND = 'Fields marked * are needed before a regulatory package can be confirmed or'
    + ' finalized. Save is not blocked.'
/** FDAW-231 3.5: the legend while FDA premarket is not offered to the organization. */
export const ASSESSMENT_REQUIRED_LEGEND_NEUTRAL = 'Fields marked * complete the assessment. Save is not blocked.'
export const ASSESSMENT_PAIR_NOTE = ' For Justification and Details, one of the two is enough.'
export const ASSESSMENT_RESPONSE_NOTE = ' For Responses, Recommendation and Workaround, one of the three is enough.'
export const ASSESSMENT_KEV_NOTE = ' A known exploited finding needs Details in every state but In triage.'
export const ASSESSMENT_IN_TRIAGE_NOTE = 'A finding in triage is not assessed for a regulatory package.'
/** FDAW-231 3.5: the in-triage note while FDA premarket is not offered to the organization. */
export const ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL = 'A finding in triage is not yet assessed.'

const COUNT_WORDS: Record<number, string> = { 2: 'one of the two', 3: 'one of the three' }

/** "A", "A and B", "A, B and C". */
function joinLabels (labels: string[]): string {
    return labels.length < 2 ? (labels[0] || '') : labels.slice(0, -1).join(', ') + ' and ' + labels[labels.length - 1]
}

/** The choice sentence of a several-field row: ' For <A> and <B>, one of the two is enough.' (three, or "one of them"). */
function choiceSentence (labels: string[]): string {
    return ` For ${joinLabels(labels)}, ${COUNT_WORDS[labels.length] || 'one of them'} is enough.`
}

/**
 * The legend line for these marks: the base legend (regulatory or neutral), a choice sentence per several-field row
 * that marked its fields, in row order, then the known exploited sentence when a kevOnly row applies; the in-triage
 * note for In triage; null for no state.
 */
export function assessmentRequiredLegend (state: string | null | undefined, knownExploited: boolean, regulatory: boolean,
    table: AssessmentRequirementTable = ASSESSMENT_REQUIREMENTS): string | null {
    if (!state) return null
    if (state === AnalysisState.IN_TRIAGE) return regulatory ? ASSESSMENT_IN_TRIAGE_NOTE : ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL
    const { choices, rows } = marksOf(state, knownExploited, table)
    let text = regulatory ? ASSESSMENT_REQUIRED_LEGEND : ASSESSMENT_REQUIRED_LEGEND_NEUTRAL
    for (const r of choices) {
        text += choiceSentence(r.anyOf.map(itemOf).filter(i => !!i).map(i => i!.label))
    }
    const kevLabels: string[] = []
    for (const r of rows) {
        if (!r.kevOnly) continue
        for (const f of r.anyOf) {
            const label = itemOf(f)?.label
            if (label && !kevLabels.includes(label)) kevLabels.push(label)
        }
    }
    if (kevLabels.length) text += ` A known exploited finding needs ${kevLabels.join(' or ')} in every state but In triage.`
    return text
}

/** null when gaps is empty or is [IN_TRIAGE] (the note says it), else the prefix (regulatory or neutral) + the labels. */
export function assessmentMissingText (gaps: AssessmentGapCode[], regulatory: boolean): string | null {
    if (!gaps.length || (gaps.length === 1 && gaps[0] === 'IN_TRIAGE')) return null
    return (regulatory ? ASSESSMENT_MISSING_PREFIX : ASSESSMENT_MISSING_PREFIX_NEUTRAL)
        + gaps.map(g => ASSESSMENT_GAP_LABELS[g] || g).join(', ')
}

/**
 * What Save says after a successful save: null when gaps is empty (the success notification), the in-triage note for
 * [IN_TRIAGE], else assessmentMissingText(gaps). A warning only: Save is never blocked by it.
 */
export function assessmentSaveNotice (gaps: AssessmentGapCode[], regulatory: boolean): string | null {
    if (!gaps.length) return null
    if (gaps.length === 1 && gaps[0] === 'IN_TRIAGE') return regulatory ? ASSESSMENT_IN_TRIAGE_NOTE : ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL
    return assessmentMissingText(gaps, regulatory)
}

/**
 * May the user write finding analyses in this organization: an ORGANIZATION permission row of
 * the organization with type ADMIN or the FINDING_ANALYSIS_WRITE function (the server's gate).
 */
export function canWriteFindingAnalysis (permissions: any[] | null | undefined, orgUuid: string | null | undefined): boolean {
    if (!permissions || !orgUuid) return false
    const orgPermission = permissions.find((p: any) =>
        p?.scope === 'ORGANIZATION' && p.org === orgUuid && p.object === orgUuid)
    return !!(orgPermission?.type === 'ADMIN' || orgPermission?.functions?.includes('FINDING_ANALYSIS_WRITE'))
}

const labelOf = (options: Array<{ label: string, value: string }>, value: string) =>
    options.find(o => o.value === value)?.label || value

/**
 * The typed fields of a record or history entry as tooltip lines, by their labels: first, on an entry that records a
 * withdrawal (FDAW-219), `Residual risk conclusion withdrawn by <name, else "a user">: <reason>`; then, on an entry
 * that records a person's change of the awareness date (FDAW-226),
 * `Awareness date changed to <date> by <name, else "a user">: <reason>`; then, on an entry that records a person's
 * change of the correction/CAPA reference (FDAW-227), `Correction/CAPA reference set to <reference> by <name, else "a
 * user">` or `Correction/CAPA reference cleared by <name, else "a user">`; then
 * `Discovery method: <label>`, `Risk level: <label>`, one `Risk control: <kind>: <description>` per control, then
 * `Residual risk conclusion: <label>`, `Update plan: <label>` (the effective plan), `Residual risk rationale: <text>`
 * and `Risk file reference: <text>` when present. A typed field the entry's state hides (visibleAssessmentFields) is
 * not listed (FDAW-400).
 */
export function assessmentSummaryLines (entry: any): string[] {
    const lines: string[] = []
    const withdrawal = entry?.conclusionWithdrawal
    if (withdrawal) {
        lines.push(`Residual risk conclusion withdrawn by ${withdrawal.withdrawnByName || 'a user'}: ${withdrawal.reason || ''}`)
    }
    const awarenessEdit = entry?.awarenessEdit
    if (awarenessEdit) {
        lines.push(`Awareness date changed to ${awarenessDate(entry?.awarenessAt || '')} by`
            + ` ${awarenessEdit.editedByName || 'a user'}: ${entry?.awarenessReason || ''}`)
    }
    const referenceEdit = entry?.correctionReferenceEdit
    if (referenceEdit) {
        const name = referenceEdit.editedByName || 'a user'
        lines.push(entry?.correctionReference
            ? `Correction/CAPA reference set to ${entry.correctionReference} by ${name}`
            : `Correction/CAPA reference cleared by ${name}`)
    }
    // FDAW-400: with a state, only the fields the dialog shows for it; without one, every field as before
    const shown: VisibleAssessmentFields = typeof entry?.state === 'string' && entry.state
        ? visibleAssessmentFields(entry.state)
        : { discoveryMethod: true, riskLevel: true, controls: true, residualRisk: true }
    if (shown.discoveryMethod && entry?.discoveryMethod) {
        lines.push(`Discovery method: ${labelOf(DISCOVERY_METHOD_OPTIONS, entry.discoveryMethod)}`)
    }
    if (shown.riskLevel && entry?.riskLevel) lines.push(`Risk level: ${labelOf(RISK_LEVEL_OPTIONS, entry.riskLevel)}`)
    for (const c of shown.controls ? entry?.controls || [] : []) {
        lines.push(`Risk control: ${labelOf(RISK_CONTROL_TYPE_OPTIONS, c?.type)}: ${c?.description || ''}`)
    }
    if (!shown.residualRisk) return lines
    if (entry?.residualRiskAcceptability) {
        lines.push(`Residual risk conclusion: ${labelOf(RESIDUAL_RISK_OPTIONS, entry.residualRiskAcceptability)}`)
    }
    const plan = effectivePatchDisposition(entry?.residualRiskAcceptability, entry?.patchDisposition)
    if (plan) lines.push(`Update plan: ${labelOf(PATCH_DISPOSITION_OPTIONS, plan)}`)
    if (entry?.residualRiskRationale) lines.push(`Residual risk rationale: ${entry.residualRiskRationale}`)
    if (entry?.riskFileReference) lines.push(`Risk file reference: ${entry.riskFileReference}`)
    return lines
}
