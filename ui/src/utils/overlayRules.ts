// The organisation's SBOM overlay rules (FDAW-61, FDAW-20 ARCHITECTURE r5 3.11, FDAW-61 ARCHITECTURE r3 3.2 to 3.6):
// the documents, the variables rule, the texts and the write fact of the Org Settings "SBOM Rules" tab, and the
// rule value line of the component overlay editor. Pure helpers, tested here rather than in the components.
//
// CE lag (3.2): every line that selects `classification` ends with #additive-field; a backend without C2b's
// schema answers the core document (withoutAdditiveFields) and the read is `degraded`. A degraded surface offers
// no classification, and its writes send the core document too.

import gql from 'graphql-tag'
import { computed, type ComputedRef, type Ref } from 'vue'
import type { DocumentNode } from 'graphql'
import { loadWithSchemaDriftFallback, withoutAdditiveFields, type DriftFallbackClient } from './graphqlDriftFallback'
import type { MutationClient } from './setSbomComponentSupport'
import { hasOrgWrite, orgWriteSentence } from './orgWrite'
import { levelOfSupportLabel, type LevelOfSupport } from './supportAttestationInput'
import { justifiedUnknownLabel, validateJustifiedUnknown } from './justifiedUnknownLabels'

export const SBOM_OVERLAY_RULES = gql`
    query sbomOverlayRules($orgUuid: ID!) {
        sbomOverlayRules(orgUuid: $orgUuid) {
            uuid
            name
            field
            status
            version
            appliedVersion
            priority
            matcher { form type namespace name }
            supplier
            levelOfSupport
            justification
            endOfSupportUnknown { code text }
            classification #additive-field
            lastUpdatedByName
            lastUpdatedDate
        }
    }`

export const CREATE_SBOM_OVERLAY_RULE = gql`
    mutation createSbomOverlayRule($orgUuid: ID!, $rule: SbomOverlayRuleInput!) {
        createSbomOverlayRule(orgUuid: $orgUuid, rule: $rule) {
            uuid
            name
            field
            status
            version
            appliedVersion
            priority
            matcher { form type namespace name }
            supplier
            levelOfSupport
            justification
            endOfSupportUnknown { code text }
            classification #additive-field
            lastUpdatedByName
            lastUpdatedDate
        }
    }`

export const UPDATE_SBOM_OVERLAY_RULE = gql`
    mutation updateSbomOverlayRule($ruleUuid: ID!, $version: Int!, $rule: SbomOverlayRuleInput!) {
        updateSbomOverlayRule(ruleUuid: $ruleUuid, version: $version, rule: $rule) {
            uuid
            name
            field
            status
            version
            appliedVersion
            priority
            matcher { form type namespace name }
            supplier
            levelOfSupport
            justification
            endOfSupportUnknown { code text }
            classification #additive-field
            lastUpdatedByName
            lastUpdatedDate
        }
    }`

export const SET_SBOM_OVERLAY_RULE_STATUS = gql`
    mutation setSbomOverlayRuleStatus($ruleUuid: ID!, $version: Int!, $status: OverlayRuleStatus!) {
        setSbomOverlayRuleStatus(ruleUuid: $ruleUuid, version: $version, status: $status) {
            uuid
            name
            field
            status
            version
            appliedVersion
            priority
            matcher { form type namespace name }
            supplier
            levelOfSupport
            justification
            endOfSupportUnknown { code text }
            classification #additive-field
            lastUpdatedByName
            lastUpdatedDate
        }
    }`

export type OverlayRuleField = 'SUPPLIER' | 'CLASSIFICATION' | 'SUPPORT'
export type OverlayRuleMatcherForm = 'TYPE' | 'NAMESPACE' | 'NAME'
export type OverlayRuleStatus = 'ACTIVE' | 'DISABLED'
export type ComponentClassification = 'DEV' | 'RUNTIME'

export interface OverlayRuleMatcher {
    form: OverlayRuleMatcherForm | string
    type: string
    namespace?: string | null
    name?: string | null
}

/** One rule as SBOM_OVERLAY_RULES answers it (`classification` absent on a degraded read). */
export interface OverlayRule {
    uuid: string
    name: string
    field: OverlayRuleField | string
    status: OverlayRuleStatus | string
    version: number
    appliedVersion: number
    priority: number
    matcher: OverlayRuleMatcher
    supplier?: string | null
    levelOfSupport?: LevelOfSupport | string | null
    justification?: string | null
    endOfSupportUnknown?: { code: string, text?: string | null } | null
    classification?: string | null
    lastUpdatedByName?: string | null
    lastUpdatedDate?: string | null
}

/** The rules tab's create and edit form. */
export interface RuleForm {
    name: string
    field: OverlayRuleField
    priority: number | null
    matcherForm: OverlayRuleMatcherForm
    matcherType: string
    matcherNamespace: string
    matcherName: string
    supplier: string
    classification: '' | ComponentClassification
    levelOfSupport: LevelOfSupport | null
    justification: string
    endOfSupportCode: string | null
    endOfSupportText: string
}

// ---- texts (3.6) ----

/** The tab's intro, three paragraphs (3.5, 3.6). */
export const OVERLAY_RULES_INTRO: readonly string[] = [
    'A rule states one fact for every component that matches it: a supplier, whether the component is a development'
        + ' tool or shipped code, or its level of support. Match by package type, by namespace, or by package name'
        + ' (every version). A value someone enters on one component always wins over a rule\'s value.',
    'In the FDA support addendum, a component reads "not assessed" until a person or a SUPPORT rule records its level'
        + ' of support. The count "Components of the aggregate SBOM without a row of this release" is different: those'
        + ' components are in the release\'s aggregate SBOM but ReARM holds no component of this release for them, so no'
        + ' rule can fill them.',
    'A saved rule reaches matching components within about a minute; the list shows "applying" until then. A Dev'
        + ' classification leaves the component out of the release SBOM that ReARM merges: the SBOM export in CycloneDX'
        + ' JSON, CSV and EXCEL (unless the export asks to include such components), and the SBOM of TEA publications and FDA'
        + ' packages. The vulnerability report (VDR), also an FDA package\'s VDR part, and the download of a single uploaded'
        + ' SBOM still list it.'
]

/** The classification choices, as the overlay editor's select and the rule form offer them. */
export const CLASSIFICATION_LABELS: Readonly<Record<ComponentClassification, string>> = {
    DEV: 'Dev (left out of merged release SBOMs)',
    RUNTIME: 'Runtime'
}

/** The short form of a classification: the rules table and the rule value line. */
export const CLASSIFICATION_SHORT_LABELS: Readonly<Record<ComponentClassification, string>> = {
    DEV: 'Dev',
    RUNTIME: 'Runtime'
}

/** The overlay editor's empty choice. */
export const CLASSIFICATION_NOT_SET = 'Not set'

export const RULE_FIELD_LABELS: Readonly<Record<OverlayRuleField, string>> = {
    SUPPLIER: 'Supplier',
    CLASSIFICATION: 'Classification',
    SUPPORT: 'Level of support'
}

export const RULES_APPLYING = 'applying'
export const RULES_EMPTY_TEXT = 'No SBOM rules yet.'
export const RULES_ORG_WRITE_SENTENCE = orgWriteSentence('Managing SBOM rules')

/** The server's refusal of an update or status change sent with an old version (SbomOverlayRuleService.RULE_STALE). */
export const RULE_STALE_TEXT = 'the rule changed since it was read; reload it'

/** The rule form's classification options (no empty choice: a CLASSIFICATION rule needs a value). */
export const RULE_CLASSIFICATION_OPTIONS: ReadonlyArray<{ label: string, value: ComponentClassification }> = [
    { label: CLASSIFICATION_LABELS.DEV, value: 'DEV' },
    { label: CLASSIFICATION_LABELS.RUNTIME, value: 'RUNTIME' }
]

/** The overlay editor's classification options: unset, Dev, Runtime. */
export const OVERLAY_CLASSIFICATION_OPTIONS: ReadonlyArray<{ label: string, value: '' | ComponentClassification }> = [
    { label: CLASSIFICATION_NOT_SET, value: '' },
    ...RULE_CLASSIFICATION_OPTIONS
]

export const RULE_MATCHER_FORM_OPTIONS: ReadonlyArray<{ label: string, value: OverlayRuleMatcherForm }> = [
    { label: 'Package type', value: 'TYPE' },
    { label: 'Namespace', value: 'NAMESPACE' },
    { label: 'Package name', value: 'NAME' }
]

/** The field select's options: CLASSIFICATION only when the read was full (3.2). */
export function ruleFieldOptions (degraded: boolean): Array<{ label: string, value: OverlayRuleField }> {
    const fields: OverlayRuleField[] = degraded ? ['SUPPLIER', 'SUPPORT'] : ['SUPPLIER', 'CLASSIFICATION', 'SUPPORT']
    return fields.map((f) => ({ label: RULE_FIELD_LABELS[f], value: f }))
}

function own<T> (map: Readonly<Record<string, T>>, key: string | null | undefined): T | undefined {
    return key != null && Object.prototype.hasOwnProperty.call(map, key) ? map[key] : undefined
}

/** A field's label; a field the UI does not know prints as the server sent it. */
export function ruleFieldLabel (field: string | null | undefined): string {
    return own(RULE_FIELD_LABELS, field) ?? (field ?? '')
}

/** `Dev` / `Runtime`; a value the UI does not know prints as the server sent it. */
export function classificationShortLabel (value: string | null | undefined): string {
    return own(CLASSIFICATION_SHORT_LABELS, value) ?? (value ?? '')
}

/** The matcher as `<form> <type>[/<namespace>][/<name>]`, the form lower-case (`namespace npm/@acme`). */
export function matcherLabel (matcher: OverlayRuleMatcher | null | undefined): string {
    if (!matcher) return ''
    let out = `${String(matcher.form ?? '').toLowerCase()} ${matcher.type ?? ''}`
    if (matcher.namespace) out += `/${matcher.namespace}`
    if (matcher.name) out += `/${matcher.name}`
    return out
}

/** The value column: the supplier, Dev or Runtime, or the level's text with its justification and unknown. */
export function ruleValueText (rule: OverlayRule): string {
    if (rule.field === 'SUPPLIER') return rule.supplier ?? ''
    if (rule.field === 'CLASSIFICATION') return classificationShortLabel(rule.classification)
    if (rule.field === 'SUPPORT') {
        let out = levelOfSupportLabel(rule.levelOfSupport as LevelOfSupport | null)
        if (rule.justification) out += `: ${rule.justification}`
        const eos = rule.endOfSupportUnknown
        if (eos?.code) {
            out += `; end of support unknown: ${justifiedUnknownLabel(eos.code)}`
            if (eos.text) out += ` (${eos.text})`
        }
        return out
    }
    return ''
}

/** True while the server has not yet applied the rule's newest version. */
export function ruleApplying (rule: Pick<OverlayRule, 'appliedVersion' | 'version'>): boolean {
    return rule.appliedVersion < rule.version
}

// ---- the form ----

/** An empty create form, or the form seeded from a rule to edit. */
export function ruleFormOf (rule?: OverlayRule | null): RuleForm {
    return {
        name: rule?.name ?? '',
        field: (rule?.field as OverlayRuleField) ?? 'SUPPLIER',
        priority: rule?.priority ?? 0,
        matcherForm: (rule?.matcher?.form as OverlayRuleMatcherForm) ?? 'TYPE',
        matcherType: rule?.matcher?.type ?? '',
        matcherNamespace: rule?.matcher?.namespace ?? '',
        matcherName: rule?.matcher?.name ?? '',
        supplier: rule?.supplier ?? '',
        classification: (rule?.classification as ComponentClassification) ?? '',
        levelOfSupport: (rule?.levelOfSupport as LevelOfSupport) ?? null,
        justification: rule?.justification ?? '',
        endOfSupportCode: rule?.endOfSupportUnknown?.code ?? null,
        endOfSupportText: rule?.endOfSupportUnknown?.text ?? ''
    }
}

function strip (v: string | null | undefined): string {
    return (v ?? '').trim()
}

/**
 * The `rule` input (SbomOverlayRuleInput) of a create or update: name, field, priority, the matcher with the
 * chosen form's members only, and exactly the members of the chosen field (3.2). Strings are stripped.
 */
export function ruleVariables (form: RuleForm): Record<string, any> {
    const matcher: Record<string, any> = { form: form.matcherForm, type: strip(form.matcherType) }
    const namespace = strip(form.matcherNamespace)
    if (form.matcherForm === 'NAMESPACE') matcher.namespace = namespace
    if (form.matcherForm === 'NAME') {
        if (namespace) matcher.namespace = namespace
        matcher.name = strip(form.matcherName)
    }
    const rule: Record<string, any> = {
        name: strip(form.name),
        field: form.field,
        priority: form.priority ?? 0,
        matcher
    }
    if (form.field === 'SUPPLIER') rule.supplier = strip(form.supplier)
    if (form.field === 'CLASSIFICATION') rule.classification = form.classification
    if (form.field === 'SUPPORT') {
        rule.levelOfSupport = form.levelOfSupport
        const justification = strip(form.justification)
        if (justification) rule.justification = justification
        if (form.endOfSupportCode) {
            rule.endOfSupportUnknown = form.endOfSupportCode === 'OTHER'
                ? { code: form.endOfSupportCode, text: strip(form.endOfSupportText) }
                : { code: form.endOfSupportCode }
        }
    }
    return rule
}

/** The server's text for a SUPPORT rule whose level needs a basis and has none, else null (3.6). */
export function supportJustificationMissing (form: Pick<RuleForm, 'field' | 'levelOfSupport' | 'justification'>): string | null {
    if (form.field !== 'SUPPORT') return null
    if (form.levelOfSupport !== 'NO_LONGER_MAINTAINED' && form.levelOfSupport !== 'ABANDONED') return null
    return strip(form.justification) ? null : `a SUPPORT rule with levelOfSupport ${form.levelOfSupport} needs a justification`
}

/** Why Save stays disabled, phrased for the user; empty when the form can be sent. The server stays the authority. */
export function ruleFormProblems (form: RuleForm): string[] {
    const out: string[] = []
    if (!strip(form.name)) out.push('rule name is required')
    if (!strip(form.matcherType)) out.push('rule matcher: a package type is required')
    if (form.matcherForm === 'NAMESPACE' && !strip(form.matcherNamespace)) out.push('rule matcher: a namespace is required')
    if (form.matcherForm === 'NAME' && !strip(form.matcherName)) out.push('rule matcher: a package name is required')
    if (form.field === 'SUPPLIER' && !strip(form.supplier)) out.push('a rule value is required')
    if (form.field === 'CLASSIFICATION' && !form.classification) out.push('a rule value is required')
    if (form.field === 'SUPPORT') {
        if (!form.levelOfSupport) out.push('a rule value is required')
        const basis = supportJustificationMissing(form)
        if (basis) out.push(basis)
        if (form.endOfSupportCode) out.push(...validateJustifiedUnknown(form.endOfSupportCode, form.endOfSupportText))
    }
    return out
}

// ---- reads and writes ----

/** The full document, or the core one (no classification) when the surface's read was degraded. */
export function ruleDocument (doc: DocumentNode, degraded: boolean): DocumentNode {
    return degraded ? withoutAdditiveFields(doc) : doc
}

/** The organisation's rules, never cached: full first, the core document on a schema-validation refusal only. */
export async function loadOverlayRules (
    client: DriftFallbackClient,
    orgUuid: string
): Promise<{ rules: OverlayRule[], degraded: boolean }> {
    const r = await loadWithSchemaDriftFallback(client, {
        fullQuery: SBOM_OVERLAY_RULES,
        coreQuery: withoutAdditiveFields(SBOM_OVERLAY_RULES),
        variables: { orgUuid },
        extractPath: (d: any) => d?.sbomOverlayRules ?? [],
        fetchPolicy: 'network-only'
    })
    return { rules: r.data ?? [], degraded: r.degraded }
}

export type SaveRuleTarget =
    | { orgUuid: string }
    | { ruleUuid: string, version: number }

/** One create (target `{ orgUuid }`) or update (target `{ ruleUuid, version }`). Throws on refusal. */
export async function saveRule (
    client: MutationClient,
    mode: 'create' | 'update',
    degraded: boolean,
    target: SaveRuleTarget,
    rule: Record<string, any>
): Promise<OverlayRule | null> {
    const doc = ruleDocument(mode === 'create' ? CREATE_SBOM_OVERLAY_RULE : UPDATE_SBOM_OVERLAY_RULE, degraded)
    const resp = await client.mutate({ mutation: doc, variables: { ...target, rule } })
    const data = (resp.data as any)
    return (mode === 'create' ? data?.createSbomOverlayRule : data?.updateSbomOverlayRule) ?? null
}

/** Enable or disable a rule at the version the list showed. Throws on refusal (the stale text included). */
export async function setRuleStatus (
    client: MutationClient,
    degraded: boolean,
    ruleUuid: string,
    version: number,
    status: OverlayRuleStatus
): Promise<OverlayRule | null> {
    const resp = await client.mutate({
        mutation: ruleDocument(SET_SBOM_OVERLAY_RULE_STATUS, degraded),
        variables: { ruleUuid, version, status }
    })
    return (resp.data as any)?.setSbomOverlayRuleStatus ?? null
}

// ---- access ----

/**
 * The rules tab's organisation write fact (3.3, F-2): takes OrgSettings' refs as declared and unwraps them here,
 * so the spec runs the one place that reads them. Only decides what is offered; the server's gate decides.
 */
export function orgRulesWrite (user: Ref<any>, orgUuid: Ref<string | null | undefined>): ComputedRef<boolean> {
    return computed((): boolean =>
        hasOrgWrite(Object.values(user.value?.permissions?.permissions || {}), orgUuid.value))
}

// ---- the overlay editor's rule value line (3.4, F-3) ----

export interface RuleOverlayView {
    supplier?: string | null
    classification?: string | null
    rules?: Array<{ field: string, name: string, version: number }> | null
}

/**
 * The text of the rule value line beside a manual field, or null: when the manual value is non-blank (a manual
 * value wins), when the rule value is absent, or when no rule of that field is named. Concatenates strings only and
 * escapes nothing: RuleValueLine.vue binds it as text, which is what keeps markup inert.
 */
export function ruleValueLine (
    ruleOverlay: RuleOverlayView | null | undefined,
    field: 'SUPPLIER' | 'CLASSIFICATION',
    manual: string | null | undefined
): string | null {
    if (strip(manual)) return null
    const value = field === 'SUPPLIER' ? ruleOverlay?.supplier : ruleOverlay?.classification
    if (value == null || value === '') return null
    const ref = (ruleOverlay?.rules ?? []).find((r) => r?.field === field)
    if (!ref) return null
    const shown = field === 'CLASSIFICATION' ? classificationShortLabel(value) : value
    return `Rule value: ${shown}, from rule ${ref.name} v${ref.version}`
}
