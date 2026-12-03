// The words and rules of the release VEX import dialog (FDAW-175 3.9, ImportReleaseVexModal.vue). Pure: no store, no
// GraphQL. Every text that comes from the VEX (ids, purls, details, messages) is returned as a plain string for the
// dialog to interpolate; nothing here builds markup.

import {
    DISCOVERY_METHOD_OPTIONS,
    RISK_CONTROL_TYPE_OPTIONS,
    RISK_LEVEL_OPTIONS
} from '@/constants/vulnAnalysis'
import { ASSESSMENT_GAP_LABELS } from './assessmentFields'
import { analysisJustificationLabel, analysisStateLabel } from './findingAnalysisLabels'
import { DEMOTION_TEXT, type ImportDemotionReason } from './importOutcome'
import { labelOrHumanized } from './fdaLabels'

type Maybe = string | null | undefined

export type ImportModeChoice = 'AUTO_ACCEPT' | 'STAGE'

/** The Scope select (Release by default). The target object is the release's own, never chosen. */
export const IMPORT_SCOPE_OPTIONS = [
    { label: 'Release', value: 'RELEASE' },
    { label: 'Branch', value: 'BRANCH' },
    { label: 'Component', value: 'COMPONENT' },
    { label: 'Organization', value: 'ORG' }
]

export const ORG_SCOPE_HELP = 'An organization-wide assessment must be confirmed for each release before an FDA '
    + 'package can be finalized'

/** Who wrote it (This organization by default): the issuer class. */
export const IMPORT_ISSUER_OPTIONS = [
    { label: 'This organization', value: 'SELF' },
    { label: 'The supplier of the component', value: 'VENDOR' },
    { label: 'Someone else', value: 'THIRD_PARTY' }
]

export const IMPORT_MODE_OPTIONS: Array<{ label: string, value: ImportModeChoice }> = [
    { label: 'Apply what the rules allow', value: 'AUTO_ACCEPT' },
    { label: 'Stage everything for review', value: 'STAGE' }
]

const SCOPE_WORDS: Record<string, string> = {
    RELEASE: 'release',
    BRANCH: 'branch',
    COMPONENT: 'component',
    ORG: 'organization',
    RESOURCE_GROUP: 'resource group'
}

/** The scope in words, lower case ("organization"). */
export function scopeWords (scope: Maybe): string {
    return scope ? (SCOPE_WORDS[scope] ?? scope.toLowerCase()) : ''
}

const withArticle = (word: string) => (/^[aeiou]/i.test(word) ? 'an ' : 'a ') + word

export const SEVERITY_SOURCE_TEXT: Record<string, string> = {
    STATEMENT: 'from the VEX',
    ANALYSIS: 'from the current assessment',
    FINDING: 'from the finding',
    RECORD: 'from the vulnerability record',
    NONE: 'none'
}

export const METHOD_SOURCE_TEXT: Record<string, string> = {
    STATEMENT: 'from the VEX',
    IMPORT: 'chosen here',
    NONE: 'none'
}

export const UNMATCHED_REASON_TEXT: Record<string, string> = {
    INVALID_STATEMENT: 'not a valid statement',
    NO_ANALYSIS: 'has no analysis',
    NO_REFERENCE_MATCHED: 'matches no finding of this release'
}

export const REF_REASON_TEXT: Record<string, string> = {
    NO_REFERENCE: 'names no product',
    NO_PRODUCT_PURL: 'not a package URL',
    BOM_LINK: 'a CycloneDX BOM-Link (not matched)',
    RELEASE_ITSELF: 'names this release, not a package',
    OTHER_RELEASE: 'names another release of this component (or a release this one is built from), not a package',
    PRODUCT_WITHOUT_VERSION: 'no version',
    NO_MATCHING_FINDING: 'not reported for this package'
}

export const PACKAGE_HAS_OTHER_FINDINGS_TEXT = 'The package is in this release; this vulnerability is not reported for it'

export const SKIP_REASON_TEXT: Record<string, string> = {
    CHANGED_SINCE_PREVIEW: 'changed since the preview',
    REFUSED: 'refused'
}

export const DETAILS_SUFFIX_REMOVED_TEXT = 'ReARM\'s assessment summary was taken off the details'
export const DETAILS_TRUNCATED_TEXT = 'Shortened for the preview; the whole text is applied.'
export const METHOD_CHANGED_TEXT = 'The discovery method changed since the preview. Apply uses the new one; preview '
    + 'again to see it in each row.'

/** Entries are numbered from 1 in the order the document lists them (statementIndex is 0-based). */
export const entryNumber = (statementIndex: number): number => statementIndex + 1

/** What a staged row says after "Staged for review": the demotion reasons in words, each without "staged: ". */
export function demotionWords (demotionReason: Maybe): string {
    if (!demotionReason) return ''
    return demotionReason.split(';').map(s => s.trim()).filter(Boolean)
        .map(r => (DEMOTION_TEXT[r as ImportDemotionReason] ?? r).replace(/^staged: /, ''))
        .join('; ')
}

/**
 * What happens to the row on apply. The mode is read on the client: with Stage everything for review every row is
 * staged; with Apply what the rules allow it is the row's verdict. A refusal, a superseding entry and a narrower
 * assessment that keeps answering override both.
 */
export function whatHappens (row: any, mode: ImportModeChoice): string {
    if (row?.refusal) return `Would be refused: ${row.refusal}`
    if (row?.supersededBy !== null && row?.supersededBy !== undefined) {
        return `Superseded by entry ${entryNumber(row.supersededBy)}`
    }
    if (row?.shadowedBy) {
        return `${withArticle(scopeWords(row.shadowedBy)).replace(/^./, c => c.toUpperCase())} assessment keeps `
            + `answering for this release; this writes ${withArticle(scopeWords(row.targetScope))} assessment that `
            + 'applies to other releases only'
    }
    const attestationNote = row?.needsAttestation ? ' (a mitigation attestation is asked at accept)' : ''
    if (mode === 'STAGE' || row?.verdict !== 'AUTO_ACCEPT') {
        const why = mode === 'STAGE' ? '' : demotionWords(row?.demotionReason)
        return 'Staged for review' + (why ? `: ${why}` : '') + attestationNote
    }
    return row?.needsAttestation ? 'Needs a mitigation attestation first' : 'Applied'
}

/** A row can be checked unless it is refused or superseded. */
export function rowCheckable (row: any): boolean {
    return !row?.refusal && (row?.supersededBy === null || row?.supersededBy === undefined)
}

/** Checked by default: checkable, not shadowed, and it changes something. */
export function rowCheckedByDefault (row: any): boolean {
    return rowCheckable(row) && !row?.shadowedBy && row?.change !== 'SAME'
}

/** The row's identity, as apply takes it. */
export function rowKey (row: { statementIndex: number, findingKey: string }): string {
    return `${row.statementIndex}|${row.findingKey}`
}

const optionLabel = (options: Array<{ label: string, value: string }>, value: Maybe) =>
    (value ? (options.find(o => o.value === value)?.label ?? value) : '')

export const discoveryMethodLabel = (v: Maybe): string => optionLabel(DISCOVERY_METHOD_OPTIONS, v)
export const riskLevelLabel = (v: Maybe): string => optionLabel(RISK_LEVEL_OPTIONS, v)
export const controlTypeLabel = (v: Maybe): string => optionLabel(RISK_CONTROL_TYPE_OPTIONS, v)

/** "Not Affected (Organization)", or "None" when no assessment answers today. */
export function currentText (current: any): string {
    if (!current) return 'None'
    const scope = scopeWords(current.scope)
    const just = current.justification ? `, ${analysisJustificationLabel(current.justification)}` : ''
    return `${analysisStateLabel(current.state)}${just} (${scope.charAt(0).toUpperCase()}${scope.slice(1)})`
}

/** "Not Affected, Code Not Reachable". */
export function newStateText (row: any): string {
    const just = row?.justification ? `, ${analysisJustificationLabel(row.justification)}` : ''
    return `${analysisStateLabel(row?.state)}${just}`
}

export function severityText (row: any): string {
    const sev = row?.severity ? labelOrHumanized({}, row.severity) : 'None'
    return `${sev} (${SEVERITY_SOURCE_TEXT[row?.severityFrom] ?? row?.severityFrom ?? 'none'})`
}

export function methodText (row: any): string {
    const method = row?.discoveryMethod ? discoveryMethodLabel(row.discoveryMethod) : 'None'
    return `${method} (${METHOD_SOURCE_TEXT[row?.discoveryMethodFrom] ?? row?.discoveryMethodFrom ?? 'none'})`
}

/** The risk level and controls the row sets, one line each; [] when it sets neither (what is stored is kept). */
export function riskLines (row: any): string[] {
    const lines: string[] = []
    if (row?.riskLevel) lines.push(`Risk level: ${riskLevelLabel(row.riskLevel)}`)
    for (const c of row?.controls || []) lines.push(`Risk control: ${controlTypeLabel(c?.type)}: ${c?.description ?? ''}`)
    return lines
}

/** The gaps the release keeps after apply, in the table's words; '' when none. */
export function gapsText (gaps: string[] | null | undefined): string {
    return (gaps || []).map(g => ASSESSMENT_GAP_LABELS[g] || g).join(', ')
}

/** One reference of an unmatched statement, in words. */
export function refReasonText (ref: any): string {
    if (ref?.reason === 'NO_MATCHING_FINDING' && ref?.packageHasOtherFindings) return PACKAGE_HAS_OTHER_FINDINGS_TEXT
    return REF_REASON_TEXT[ref?.reason] ?? ref?.reason ?? ''
}

/** The reference as named, with its OpenVEX product above it when there is one. */
export function refLabel (ref: any): string {
    const name = ref?.productRef || '(no product)'
    return ref?.topProduct ? `${name} in ${ref.topProduct}` : name
}

/** The reason of an unmatched statement, in words (with the validator's message for an invalid one). */
export function unmatchedReasonText (entry: any): string {
    const base = UNMATCHED_REASON_TEXT[entry?.reason] ?? entry?.reason ?? ''
    return entry?.message ? `${base}: ${entry.message}` : base
}

/** A skipped row of the apply result, in words. */
export function skipText (skip: any): string {
    const base = SKIP_REASON_TEXT[skip?.reason] ?? skip?.reason ?? ''
    return skip?.reason === 'REFUSED' && skip?.message ? `${base}: ${skip.message}` : base
}

/** The apply result's counts as lines. */
export function resultLines (result: any): string[] {
    if (!result) return []
    return [
        `Applied: ${result.applied ?? 0}`,
        `Staged for review: ${result.staged ?? 0}`,
        `Waiting for a mitigation attestation: ${result.attestationsDeferred ?? 0}`,
        `Errors: ${result.errored ?? 0}`
    ]
}

/** The history column's mark on an entry a VEX import wrote (FDAW-175 3.4, importedFromArtifact). */
export const IMPORTED_FROM_VEX_TEXT = 'Imported from a VEX'

/** The release page with its VEX tab open, or null without a release. */
export function releaseVexTabRoute (releaseUuid: Maybe): { name: string, params: { uuid: string }, query: { tab: string } } | null {
    return releaseUuid ? { name: 'ReleaseView', params: { uuid: releaseUuid }, query: { tab: 'vex' } } : null
}
