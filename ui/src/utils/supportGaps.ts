// FDAW-22, the gap editor (ARCHITECTURE round 2, 3.6 and 3.7): the release's three support facts as the server
// counts them (releaseSupportGaps), and every text the Gaps view renders. Pure helpers, each tested in
// supportGaps.spec.ts; the component only lays them out. No text here says what a write does: the actions open
// the existing dialogs and the SBOM Rules tab, which keep their own texts (3.6 item 6).

import gql from 'graphql-tag'
import type { DriftFallbackClient } from './graphqlDriftFallback'
import { justifiedUnknownLabel } from './justifiedUnknownLabels'
import { orgWriteSentence } from './orgWrite'

export type SupportGapFact = 'SUPPORT_DATA' | 'END_OF_SUPPORT' | 'SUPPLIER'
export type SupportGapGroupKind = 'RULE' | 'BULK' | 'MANUAL' | 'STATED' | 'WITHDRAWN' | 'MISSING_DEV' | 'MISSING'
export type SupportGapBasis = 'DATE' | 'UNKNOWN'
export type SupportGapNamespaceForm = 'TYPE' | 'NAMESPACE' | 'NO_NAMESPACE'
export type SupportGapRuleState = 'CURRENT' | 'APPLYING' | 'OLDER_VERSION' | 'DISABLED'

export const SUPPORT_GAP_FACTS: SupportGapFact[] = ['SUPPORT_DATA', 'END_OF_SUPPORT', 'SUPPLIER']

export interface SupportGapRuleRef {
    uuid: string
    name: string | null
    version: number
    currentVersion: number | null
    state: SupportGapRuleState
}

export interface SupportGapBulkActRef {
    uuid: string
    kind: string
    form: string
    type: string | null
    namespace: string | null
    assertedByName: string | null
    assertedDate: string | null
}

export interface SupportGapGroup {
    kind: SupportGapGroupKind
    count: number
    rule?: SupportGapRuleRef | null
    bulkAct?: SupportGapBulkActRef | null
    basis?: SupportGapBasis | null
    reason?: string | null
    namespaceForm?: SupportGapNamespaceForm | null
    type?: string | null
    namespace?: string | null
    namespaceKey?: string | null
}

export interface SupportGapFactSummary {
    fact: SupportGapFact
    total: number
    filled: number
    missing: number
    missingDev: number
    withdrawn: number
    sources: SupportGapGroup[]
    sourcesTruncated: boolean
    sourcesRest: number
    withdrawnGroups: SupportGapGroup[]
    missingByType: SupportGapGroup[]
    missingByTypeTruncated: boolean
    missingByNamespace: SupportGapGroup[]
    missingByNamespaceTruncated: boolean
    missingByNamespaceRest: number
    missingByNamespaceRestGroups: number
}

export interface ReleaseSupportGaps {
    release: string
    facts: SupportGapFactSummary[]
}

/** The wire's SupportGapFilterInput: exactly the members one group requires (3.4). */
export interface SupportGapFilterInput {
    fact: SupportGapFact
    kind: SupportGapGroupKind
    rule?: string
    ruleVersion?: number
    bulkAct?: string
    basis?: SupportGapBasis
    reason?: string
    namespaceForm?: SupportGapNamespaceForm
    type?: string
    namespaceKey?: string
}

export const RELEASE_SUPPORT_GAPS_QUERY = gql`
    query releaseSupportGaps($releaseUuid: ID!) {
        releaseSupportGaps(releaseUuid: $releaseUuid) {
            release
            facts {
                fact total filled missing missingDev withdrawn
                sources { kind count
                    rule { uuid name version currentVersion state }
                    bulkAct { uuid kind form type namespace assertedByName assertedDate }
                    basis reason }
                sourcesTruncated sourcesRest
                withdrawnGroups { kind count basis }
                missingByType { kind count namespaceForm type }
                missingByTypeTruncated
                missingByNamespace { kind count namespaceForm type namespace namespaceKey }
                missingByNamespaceTruncated missingByNamespaceRest missingByNamespaceRestGroups
            }
        }
    }`

/**
 * The release's gaps. An absent answer is an error, never zeros (the loadReleaseSupportCoverage rule): a backend
 * without the read (the CE backend until the end-of-feature sync) fails here and the view shows the load error.
 */
export async function loadReleaseSupportGaps (client: DriftFallbackClient, releaseUuid: string): Promise<ReleaseSupportGaps> {
    const resp = await client.query({
        query: RELEASE_SUPPORT_GAPS_QUERY,
        variables: { releaseUuid },
        fetchPolicy: 'network-only'
    })
    const gaps = (resp.data as any)?.releaseSupportGaps
    if (!gaps || !Array.isArray(gaps.facts)) throw new Error('the server returned no support gaps for this release')
    return gaps as ReleaseSupportGaps
}

// ---- texts (3.7) ----

function n (count: number, one: string, many: string): string {
    return `${count} ${count === 1 ? one : many}`
}

function verb (count: number, one: string, many: string): string {
    return count === 1 ? one : many
}

function sum (groups: SupportGapGroup[], pred: (g: SupportGapGroup) => boolean): number {
    return groups.filter(pred).reduce((a, g) => a + g.count, 0)
}

/** The parts of a headline with the zero ones left out, joined. */
function parts (list: Array<[number, string]>): string {
    return list.filter(([c]) => c > 0).map(([c, t]) => `${c} ${t}`).join(', ')
}

export const TAB_NAMES: Record<SupportGapFact, string> = {
    SUPPORT_DATA: 'Support assessment',
    END_OF_SUPPORT: 'End of support',
    SUPPLIER: 'Supplier held in ReARM'
}

export const MISSING_HEADINGS: Record<SupportGapFact, string> = {
    SUPPORT_DATA: 'No support assessment',
    END_OF_SUPPORT: 'No end of support',
    SUPPLIER: 'No supplier held in ReARM'
}

export const EMPTY_FACT_TEXT = 'This release has no components to assess.'
export const SUPPLIER_PRECEDENCE = 'A supplier entered in ReARM (one by one or by bulk) replaces the SBOM\'s; a rule\'s'
    + ' supplier is used only where the SBOM names none. The check on the draft counts the suppliers the SBOM itself names.'
export const SUPPLIER_EACH_NOTE = 'Each component here needs its own supplier: open the components, or make a rule by'
    + ' name in SBOM Rules.'
export const GAP_EMPTY_LIST_TEXT = 'The group may have changed since the Gaps view loaded; reload the Gaps view for the'
    + ' current counts.'
export const GAP_ORG_WRITE_SENTENCE = orgWriteSentence('Making a rule or a bulk assessment from a gap')

export function loadErrorText (message: string): string {
    return `Could not load the gaps: ${message}`
}

/** The tab's first line (3.7). */
export function headline (f: SupportGapFactSummary): string {
    if (f.total === 0) return EMPTY_FACT_TEXT
    const r = sum(f.sources, g => g.kind === 'RULE')
    const b = sum(f.sources, g => g.kind === 'BULK')
    const m = sum(f.sources, g => g.kind === 'MANUAL')
    const of = `${f.filled} of ${n(f.total, 'component', 'components')}`
    if (f.fact === 'SUPPORT_DATA') {
        const base = f.filled === 0
            ? `None of the ${n(f.total, 'component', 'components')} has a support assessment yet.`
            : `${of} ${verb(f.filled, 'has', 'have')} a support assessment: `
                + `${parts([[r, 'by rule'], [b, 'by bulk assessment'], [m, 'entered one by one']])}. `
                + `${f.missing} ${verb(f.missing, 'has', 'have')} none.`
        return f.missingDev > 0 ? base + ' ' + devClause(f.missingDev) : base
    }
    if (f.fact === 'END_OF_SUPPORT') {
        const dd = sum(f.sources, g => g.basis === 'DATE')
        const u = sum(f.sources, g => g.basis === 'UNKNOWN')
        const ub = sum(f.sources, g => g.basis === 'UNKNOWN' && g.kind === 'BULK')
        const ur = sum(f.sources, g => g.basis === 'UNKNOWN' && g.kind === 'RULE')
        const inner = parts([[ub, 'by bulk assessment'], [ur, 'by rule']])
        const unknowns = u > 0 ? `${n(u, 'justified unknown', 'justified unknowns')}${inner ? ` (${inner})` : ''}` : ''
        const list = [dd > 0 ? `${dd} dated` : '', unknowns].filter(Boolean).join(', ')
        return `${of} ${verb(f.filled, 'has', 'have')} an end of support${list ? ': ' + list : ''}. `
            + `${f.missing} ${verb(f.missing, 'has', 'have')} neither.`
    }
    const base = f.filled === 0
        ? `None of the ${n(f.total, 'component', 'components')} has a supplier held in ReARM.`
        : `${of} ${verb(f.filled, 'has', 'have')} a supplier held in ReARM: `
            + `${parts([[r, 'by rule'], [b, 'by bulk'], [m, 'entered one by one']])}.`
    return `${base} ${SUPPLIER_PRECEDENCE}`
}

/** Appended to the SUPPORT_DATA headline when the dev share is not zero (F-1). */
export function devClause (d: number): string {
    return `${d} of them ${verb(d, 'is', 'are')} classified Dev: out of the SBOM of TEA publications and FDA packages,`
        + ' and of the release SBOM export unless it includes components classified Dev; the VDR lists them.'
}

/** The missing section's dev line (F-1). */
export function devLine (d: number): string {
    return `classified Dev (out of the SBOM of TEA publications and FDA packages, and by default of the release SBOM export): ${d}`
}

export function withdrawnLine (w: number): string {
    const it = w === 1 ? 'it' : 'them'
    return `${n(w, 'component holds', 'components hold')} an end of support on a withdrawn assessment. A bulk`
        + ` assessment that records only a justified unknown skips ${it}. Any other bulk assessment attests ${it} again`
        + ` as a whole: what ${w === 1 ? 'it' : 'they'} held becomes current again, except what the assessment gives,`
        + ` and one that gives a justified unknown fails on ${w === 1 ? 'it if it holds' : 'each that holds'} a date.`
        + ` To change ${w === 1 ? 'it' : 'one'} alone, edit it.`
}

/**
 * The END_OF_SUPPORT basis prefix of an UNKNOWN group with no reason (3.7, round 3 T-2): always so for WITHDRAWN,
 * whose rows carry no reason. No prefix is ever empty before its comma.
 */
const UNKNOWN_BASIS_TEXT = 'justified unknown'

function basisPrefix (g: SupportGapGroup): string {
    if (g.basis === 'DATE') return 'dated, '
    if (g.basis === 'UNKNOWN') return `${justifiedUnknownLabel(g.reason) || UNKNOWN_BASIS_TEXT}, `
    return ''
}

function selectorText (a: SupportGapBulkActRef): string {
    if (a.form === 'TYPE') return `ecosystem ${a.type}`
    if (a.form === 'NAMESPACE') return `${a.type}/${a.namespace}`
    return 'selected components'
}

/** A source without its state suffix, basis prefix or count: the part a chip names. */
function sourceCore (g: SupportGapGroup): string {
    if (g.kind === 'RULE') {
        if (!g.rule || g.rule.name === null || g.rule.name === undefined) return 'a rule that no longer exists'
        return `rule ${g.rule.name} v${g.rule.version}`
    }
    if (g.kind === 'BULK') {
        const a = g.bulkAct
        if (!a) return 'bulk assessment'
        const date = (a.assertedDate || '').slice(0, 10)
        return `bulk assessment of ${selectorText(a)} on ${date}` + (a.assertedByName ? ` by ${a.assertedByName}` : '')
    }
    if (g.kind === 'MANUAL') return 'entered one by one'
    if (g.kind === 'STATED') return 'from the supplier\'s SBOM or enrichment, not attested'
    if (g.kind === 'WITHDRAWN') return 'on a withdrawn assessment'
    return ''
}

function stateSuffix (r: SupportGapRuleRef | null | undefined): string {
    if (!r || r.name === null || r.name === undefined) return ''
    if (r.state === 'APPLYING') return ' (applying)'
    if (r.state === 'OLDER_VERSION') {
        return ` (written by v${r.version}; the rule is now v${r.currentVersion ?? '?'} and no longer updates these)`
    }
    if (r.state === 'DISABLED') return ' (rule disabled)'
    return ''
}

/** A source row's label (3.7), with the END_OF_SUPPORT basis prefix and the rule's state. */
export function sourceLabel (g: SupportGapGroup): string {
    return basisPrefix(g) + sourceCore(g) + (g.kind === 'RULE' ? stateSuffix(g.rule) : '')
}

/** A missing row's label with its count (3.7). */
export function missingLabel (g: SupportGapGroup): string {
    if (g.kind === 'MISSING_DEV') return devLine(g.count)
    if (g.namespaceForm === 'NAMESPACE') return `${g.type}/${g.namespace}: ${g.count}`
    if (g.namespaceForm === 'NO_NAMESPACE') return `${g.type}, no namespace: ${g.count}`
    return g.type ? `${g.type}: ${g.count}` : `not a package URL: ${g.count}`
}

/** The namespace list's truncation line, or null when nothing was cut. */
export function truncationLine (f: SupportGapFactSummary): string | null {
    if (!f.missingByNamespaceTruncated) return null
    return `and ${n(f.missingByNamespaceRest, 'more component', 'more components')} in`
        + ` ${n(f.missingByNamespaceRestGroups, 'more namespace', 'more namespaces')}; show an ecosystem to page through them`
}

export function sourcesTruncationLine (f: SupportGapFactSummary): string | null {
    if (!f.sourcesTruncated) return null
    return `and ${n(f.sourcesRest, 'more component', 'more components')} filled in other ways`
}

/** The list's `Showing:` label of a group (F-3). */
export function chipLabel (fact: SupportGapFact, g: SupportGapGroup): string {
    let part: string
    if (g.kind === 'RULE' || g.kind === 'BULK' || g.kind === 'MANUAL' || g.kind === 'STATED' || g.kind === 'WITHDRAWN') {
        part = basisPrefix(g) + sourceCore(g)
    } else if (g.kind === 'MISSING_DEV') {
        part = 'none, classified Dev'
    } else if (g.namespaceForm === 'NAMESPACE') {
        part = `none, ${g.type}/${g.namespace}`
    } else if (g.namespaceForm === 'NO_NAMESPACE') {
        part = `none, ${g.type} without a namespace`
    } else {
        part = g.type ? `none, ${g.type}` : 'none, not a package URL'
    }
    return `${TAB_NAMES[fact]}: ${part}`
}

/** The SupportGapFilterInput of a group: exactly the members its kind requires, no other (3.4, 3.6 item 1). */
export function filterOf (fact: SupportGapFact, g: SupportGapGroup): SupportGapFilterInput {
    const f: SupportGapFilterInput = { fact, kind: g.kind }
    if (g.kind === 'RULE' && g.rule) {
        f.rule = g.rule.uuid
        f.ruleVersion = g.rule.version
    } else if (g.kind === 'BULK' && g.bulkAct) {
        f.bulkAct = g.bulkAct.uuid
    } else if (g.kind === 'MISSING') {
        f.namespaceForm = g.namespaceForm || 'TYPE'
        if (g.type) f.type = g.type
        if (g.namespaceForm === 'NAMESPACE' && g.namespaceKey) f.namespaceKey = g.namespaceKey
    }
    if (fact === 'END_OF_SUPPORT' && g.kind !== 'MISSING' && g.kind !== 'MISSING_DEV' && g.basis) {
        f.basis = g.basis
        if (g.basis === 'UNKNOWN' && g.kind !== 'WITHDRAWN' && g.reason) f.reason = g.reason
    }
    return f
}

/** The MISSING_DEV group of a fact, built from its count (the read serves the count, not a group). */
export function devGroup (f: SupportGapFactSummary): SupportGapGroup {
    return { kind: 'MISSING_DEV', count: f.missingDev }
}

export type GapAction = 'SHOW' | 'OPEN_RULES' | 'MAKE_RULE' | 'BULK_SUPPORT' | 'BULK_SUPPLIER'

export interface GapActionView {
    action: GapAction
    label: string
    disabled: boolean
    title: string
}

export interface GapActions {
    actions: GapActionView[]
    note: string | null
}

export interface RulePrefill { field: 'SUPPORT' | 'SUPPLIER', form: 'TYPE' | 'NAMESPACE', type: string, namespace: string }
export interface BulkPrefill { half: 'support' | 'supplier', selector: { form: 'TYPE' | 'NAMESPACE', type: string, namespace: string } }

function typeMissingCount (f: SupportGapFactSummary | null | undefined, type: string | null | undefined): number | null {
    if (!f || !type) return null
    const t = f.missingByType.find(g => g.type === type)
    return t ? t.count : null
}

/**
 * The actions of a group (3.6 item 4): Show components always (release READ); every other action writes
 * organization-wide rows and is disabled with the sentence without organization write (F-30).
 */
export function actionsOf (fact: SupportGapFact, g: SupportGapGroup, canWriteOrg: boolean,
    summary?: SupportGapFactSummary | null): GapActions {
    const show: GapActionView = { action: 'SHOW', label: 'Show components', disabled: false, title: '' }
    const write = (action: GapAction, label: string): GapActionView =>
        ({ action, label, disabled: !canWriteOrg, title: canWriteOrg ? '' : GAP_ORG_WRITE_SENTENCE })
    const out: GapActions = { actions: [show], note: null }
    if (g.kind === 'RULE') {
        out.actions.push(write('OPEN_RULES', 'Open SBOM rules'))
        return out
    }
    if (g.kind !== 'MISSING' || !g.type) return out
    const form = g.namespaceForm
    if (fact === 'SUPPORT_DATA') {
        if (form === 'NAMESPACE') {
            out.actions.push(write('MAKE_RULE', 'Make a rule'))
        } else if (form === 'NO_NAMESPACE') {
            const whole = typeMissingCount(summary, g.type) ?? g.count
            out.actions.push(write('MAKE_RULE', `Make a rule for all ${g.type} (${whole} without a support assessment)`))
        } else {
            out.actions.push(write('MAKE_RULE', `Make a rule for all ${g.type}`))
        }
        out.actions.push(write('BULK_SUPPORT', 'Bulk assessment'))
    } else if (fact === 'END_OF_SUPPORT') {
        out.actions.push(write('BULK_SUPPORT', 'Bulk assessment'))
    } else if (form === 'NAMESPACE') {
        out.actions.push(write('MAKE_RULE', 'Make a rule'))
        out.actions.push(write('BULK_SUPPLIER', 'Set supplier for this release'))
    } else {
        out.note = SUPPLIER_EACH_NOTE
    }
    return out
}

/** The SBOM Rules create form's prefill for a group's Make a rule (3.6 item 7). */
export function rulePrefillOf (fact: SupportGapFact, g: SupportGapGroup): RulePrefill | null {
    if (g.kind !== 'MISSING' || !g.type || fact === 'END_OF_SUPPORT') return null
    const field = fact === 'SUPPLIER' ? 'SUPPLIER' : 'SUPPORT'
    if (g.namespaceForm === 'NAMESPACE') return { field, form: 'NAMESPACE', type: g.type, namespace: g.namespace || '' }
    if (fact === 'SUPPLIER') return null
    return { field, form: 'TYPE', type: g.type, namespace: '' }
}

/** The bulk dialog's half and selector for a group's Bulk assessment or Set supplier (3.6 item 3). */
export function bulkPrefillOf (fact: SupportGapFact, g: SupportGapGroup): BulkPrefill | null {
    if (g.kind !== 'MISSING' || !g.type) return null
    const half = fact === 'SUPPLIER' ? 'supplier' : 'support'
    if (g.namespaceForm === 'NAMESPACE') {
        return { half, selector: { form: 'NAMESPACE', type: g.type, namespace: g.namespace || '' } }
    }
    if (fact === 'SUPPLIER') return null
    return { half, selector: { form: 'TYPE', type: g.type, namespace: '' } }
}

/** The attestation filter Show components sets (3.6 item 3a): UNATTESTED for a SUPPORT_DATA missing group. */
export function attestationOf (fact: SupportGapFact, g: SupportGapGroup): 'ALL' | 'UNATTESTED' {
    return fact === 'SUPPORT_DATA' && (g.kind === 'MISSING' || g.kind === 'MISSING_DEV') ? 'UNATTESTED' : 'ALL'
}

/** Where a support readiness rule's verb lands (F-5, 3.6 item 3b). */
export function supportFixLanding (rule: string | null | undefined): SupportGapFact | 'DIALOG' {
    if (rule === 'SUPPORT_LEVEL') return 'SUPPORT_DATA'
    if (rule === 'SUPPORT_END_DATE') return 'END_OF_SUPPORT'
    return 'DIALOG'
}

/** The SBOM Rules panel's prefill from a route query (3.6 item 7). */
export interface RuleRoutePrefill { field: 'SUPPLIER' | 'CLASSIFICATION' | 'SUPPORT', form: 'TYPE' | 'NAMESPACE', type: string, namespace: string }

/** OrgSettings' route query to a prefill: only a known field and form pass; any other value passes none. */
export function rulePrefillFromQuery (query: Record<string, unknown> | null | undefined): RuleRoutePrefill | null {
    const str = (v: unknown): string => (typeof v === 'string' ? v : '')
    const field = str(query?.ruleField)
    const form = str(query?.ruleForm)
    if (field !== 'SUPPLIER' && field !== 'CLASSIFICATION' && field !== 'SUPPORT') return null
    if (form !== 'TYPE' && form !== 'NAMESPACE') return null
    return { field, form, type: str(query?.ruleType), namespace: form === 'NAMESPACE' ? str(query?.ruleNamespace) : '' }
}

/** The OrgSettings route of a group's Make a rule (3.6 item 3); without a prefill (Open SBOM rules) the tab only. */
export function ruleRouteOf (orgUuid: string, p: RulePrefill | null) {
    return {
        name: 'OrgSettings',
        params: { orguuid: orgUuid },
        query: p ? { tab: 'sbomRules', ruleField: p.field, ruleForm: p.form, ruleType: p.type, ruleNamespace: p.namespace }
            : { tab: 'sbomRules' }
    }
}

/** A source row with its count, as the missing rows carry theirs. */
export function sourceRowText (g: SupportGapGroup): string {
    return `${sourceLabel(g)}: ${g.count}`
}
