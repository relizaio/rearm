import commonFunctions from './commonFunctions'

/**
 * Feature-set dependency patterns that match repository properties (matchTarget PROPERTY), next to the
 * name patterns that match a component name with a regex (matchTarget NAME, null or absent).
 *
 * Every rule the UI applies to property patterns lives here, so the drawer, the store and the save check
 * share one copy and the specs run it without mounting a view. The server stays the check: these rules
 * give early, specific feedback with the server's limits and wording, and every refusal the server sends
 * is shown as it comes.
 */

export type PropertySource = 'ORG_SYNC' | 'CI_KEY' | 'CI_FEDERATED'

export interface PropertyConditionDraft {
    key: string
    values: string[]
}

/** A dependency pattern as the branch query returns it; extra fields are ignored. */
export type PatternLike = any

export interface PropertySourceInfo {
    value: PropertySource
    label: string
    trusts: string
}

/** The accepted sources in the schema's order, each with its plain label and what accepting it trusts. */
export const PROPERTY_SOURCES: readonly PropertySourceInfo[] = [
    {
        value: 'ORG_SYNC',
        label: 'Org-wide sync',
        trusts: 'Any job holding a key with organization-wide write. Keep that key to the one sync job.'
    },
    {
        value: 'CI_KEY',
        label: 'Repository CI key',
        trusts: 'Any job holding an API key that may write the repository, and any federated CI run that a trust rule ' +
            'lets write the repository\'s components but that is not Federated CI from the base branch: runs from ' +
            'other branches, from pull requests, or from other repositories.'
    },
    {
        value: 'CI_FEDERATED',
        label: 'Federated CI from the base branch',
        trusts: 'Any writer who can land on the repository\'s base branch, and anyone who may change which branch is ' +
            'the base branch in ReARM.'
    }
]

export const REQUIRED_CI_WARNING = 'Required with a CI source: a matched component that has no Assembled release holds ' +
    'back auto-integrate of this feature set. Any job holding a key that may write the repository, any federated CI ' +
    'run a trust rule lets write its components (from any branch, pull request or repository), or anyone who can ' +
    'land on its base branch, can then stop new product releases by giving the property to such a repository. To ' +
    'release again, add a manual dependency for that component with status Ignored, or with Include in ' +
    'Auto-Integrate set to No.'
export const READ_ONLY_CONDITIONS_NOTE = 'Changing conditions or accepted sources needs read access to every component ' +
    'of the organization.'
export const VALUES_NOT_SHOWN = 'values not shown'
export const NEAR_MISSES_TRUNCATED = 'More near misses exist; only the first 25 are shown.'
export const ENTRIES_TRUNCATED = 'more entries not shown'
export const SPACE_NOTE = 'Has a leading or trailing space; it matches only a property with the same spaces.'
export const NOT_READABLE = 'You cannot read this repository\'s properties.'
export const NO_PROPERTIES = 'No properties.'
export const KEYS_TRUNCATED = 'The key list is incomplete: the organization has more than 2000 key and source pairs.'
export const AUTO_INTEGRATE_PROMPT = 'Dependency patterns changed. At the next auto-integrate of this feature set, ' +
    'components that now match join and components that no longer match leave. Trigger auto-integrate now?'
export const AUTO_INTEGRATE_PROMPT_REMOVED = 'Dependency patterns were removed, so no new component matches. At the ' +
    'next auto-integrate of this feature set, components that only the removed patterns placed leave, and the others ' +
    'follow the remaining patterns. Trigger auto-integrate now?'
export const AUTO_INTEGRATE_PROMPT_STATUS = 'Only the requirement type of dependency patterns changed: the same ' +
    'components match. The next auto-integrate of this feature set uses the new requirement types; components set to ' +
    'Ignored are left out. Trigger auto-integrate now?'

export const MAX_CONDITIONS = 8
export const MAX_VALUES = 200
export const MAX_KEY_LENGTH = 75
export const MAX_VALUE_LENGTH = 256
export const MATCH_COUNT_LIMIT = 25
export const MATCH_SHARE_DIVISOR = 5

const PROPERTY = 'PROPERTY'
const KEY_SHAPE = /^[A-Za-z0-9_.$#-]+$/
const VALUE_SHAPE = /^[\x20-\x7E]+$/

export function isPropertyPattern (p: PatternLike): boolean {
    return p?.matchTarget === PROPERTY
}

export function newPropertyPatternDraft (): PatternLike {
    return {
        uuid: crypto.randomUUID(),
        matchTarget: PROPERTY,
        pattern: null,
        propertyConditions: [{ key: '', values: [''] }],
        acceptedSources: [],
        defaultStatus: 'TRANSIENT',
        fallbackToBase: 'ENABLED',
        targetBranchName: null
    }
}

function validKey (key: any): boolean {
    return typeof key === 'string' && key.length >= 1 && key.length <= MAX_KEY_LENGTH && KEY_SHAPE.test(key)
}

function validValue (value: any): boolean {
    return typeof value === 'string' && value.length >= 1 && value.length <= MAX_VALUE_LENGTH && VALUE_SHAPE.test(value)
}

/** The first rule a property pattern breaks, in the server's order, or null. Nothing is trimmed or case-folded. */
export function validatePropertyDraft (p: PatternLike): string | null {
    const conditions = p?.propertyConditions
    if (!Array.isArray(conditions) || conditions.length === 0 || conditions.length > MAX_CONDITIONS) {
        return 'A property pattern needs 1 to 8 conditions'
    }
    for (let i = 0; i < conditions.length; i++) {
        const c = conditions[i]
        const n = i + 1
        if (!validKey(c?.key)) {
            return `Condition ${n}: the key is not a valid property key (1 to 75 characters of A-Z, a-z, 0-9 and _ . $ # -)`
        }
        const values = c?.values
        if (!Array.isArray(values) || values.length === 0 || values.length > MAX_VALUES) {
            return `Condition ${n}: a condition needs 1 to 200 values`
        }
        for (let j = 0; j < values.length; j++) {
            if (!validValue(values[j])) {
                return `Condition ${n} value ${j + 1}: not a valid property value (1 to 256 printable ASCII characters)`
            }
            if (values.slice(0, j).some((v: string) => v === values[j])) {
                return `Condition ${n} value ${j + 1} repeats an earlier value`
            }
        }
    }
    if (!Array.isArray(p.acceptedSources) || p.acceptedSources.length === 0) {
        return 'A property pattern needs at least one accepted source'
    }
    return null
}

/**
 * The server's identity of a property pattern: target, pattern text, conditions in list order with sorted values,
 * sorted distinct sources. Status, target branch and fallback are not part of it.
 */
export function propertyPatternIdentity (p: PatternLike): string {
    const conditions = (p?.propertyConditions || []).map((c: any) => [c.key, [...(c.values || [])].sort()])
    const sources = [...new Set<string>(p?.acceptedSources || [])].sort()
    return JSON.stringify([PROPERTY, null, conditions, sources])
}

function storedPropertyIdentities (stored: PatternLike[]): string[] {
    return (stored || []).filter(isPropertyPattern).map(propertyPatternIdentity)
}

/** Whether some stored property pattern has the same identity as `p`. */
export function identityAmongStored (p: PatternLike, stored: PatternLike[]): boolean {
    const identity = propertyPatternIdentity(p)
    return storedPropertyIdentities(stored).includes(identity)
}

/**
 * The 0-based indexes, ascending, of the property patterns of `modified` that are new or changed: each stored
 * identity can be used up once, in list order, so a second copy of one stored pattern counts as new.
 */
export function newOrChangedPropertyIndexes (modified: PatternLike[], stored: PatternLike[]): number[] {
    const left = new Map<string, number>()
    for (const identity of storedPropertyIdentities(stored)) left.set(identity, (left.get(identity) || 0) + 1)
    const out: number[] = []
    ;(modified || []).forEach((p: PatternLike, i: number) => {
        if (!isPropertyPattern(p)) return
        const identity = propertyPatternIdentity(p)
        const count = left.get(identity) || 0
        if (count > 0) {
            left.set(identity, count - 1)
        } else {
            out.push(i)
        }
    })
    return out
}

/** The DependencyPatternInput the store sends: exact keys, copied arrays, no __typename. */
export function toPatternInput (p: PatternLike): any {
    const base = {
        uuid: p.uuid,
        pattern: p.pattern,
        targetBranchName: p.targetBranchName,
        defaultStatus: p.defaultStatus,
        fallbackToBase: p.fallbackToBase
    }
    if (!isPropertyPattern(p)) return base
    return {
        ...base,
        pattern: null,
        matchTarget: PROPERTY,
        propertyConditions: (p.propertyConditions || []).map((c: any) => ({ key: c.key, values: [...(c.values || [])] })),
        acceptedSources: [...(p.acceptedSources || [])]
    }
}

export function sourceLabel (source: string): string {
    return PROPERTY_SOURCES.find(s => s.value === source)?.label ?? source
}

/** The chip text of a property pattern: every value written with JSON.stringify so spaces and quotes show. */
export function summaryText (p: PatternLike): string {
    const conditions = (p?.propertyConditions || []).map((c: any) => {
        const values: string[] = c.values || []
        const shown = values.slice(0, 3).map(v => JSON.stringify(v))
        if (values.length > 3) shown.push(`+${values.length - 3} more`)
        return `${c.key}: ${shown.join(' | ')}`
    })
    const sources = (p?.acceptedSources || []).map(sourceLabel)
    return `${conditions.join(' AND ')} -- accepts ${sources.join(', ')}`
}

export function needsMatchCountConfirmation (matches: number, inScope: number): boolean {
    return matches > MATCH_COUNT_LIMIT || matches * MATCH_SHARE_DIVISOR > inScope
}

export function matchCountQuestion (matches: number, inScope: number): string {
    return `This pattern places ${matches} of the ${inScope} components you can read. Apply it?`
}

/** REQUIRED with a CI source accepted. A null status is TRANSIENT for a property pattern. */
export function requiredWithCiSource (p: PatternLike): boolean {
    const sources: string[] = p?.acceptedSources || []
    return p?.defaultStatus === 'REQUIRED' && (sources.includes('CI_KEY') || sources.includes('CI_FEDERATED'))
}

/** The distinct keys of the key list, in the server's order. */
export function keyOptions (keys: any[] | null | undefined): string[] {
    return [...new Set<string>((keys || []).map((k: any) => k.key))]
}

/** For each source, the repository count of each distinct non-empty condition key; 0 where the server lists none. */
export function sourceCounts (keys: any[] | null | undefined, conditionKeys: string[]): Record<PropertySource, Array<{ key: string, repositories: number }>> {
    const distinct = [...new Set<string>((conditionKeys || []).filter(k => !!k))]
    const out: any = {}
    for (const s of PROPERTY_SOURCES) {
        out[s.value] = distinct.map(key => ({
            key,
            repositories: (keys || []).find((k: any) => k.key === key && k.source === s.value)?.repositories ?? 0
        }))
    }
    return out
}

/**
 * The first pattern problem that blocks a save, or null. Name patterns keep their two checks; a property pattern is
 * checked only when it is new or changed, so an unchanged stored one is never refused here.
 */
export function firstPatternError (modified: PatternLike[], stored: PatternLike[]): string | null {
    const changed = new Set(newOrChangedPropertyIndexes(modified, stored))
    const list = modified || []
    for (let i = 0; i < list.length; i++) {
        const p = list[i]
        if (isPropertyPattern(p)) {
            if (!changed.has(i)) continue
            const problem = validatePropertyDraft(p)
            if (problem) return `Property pattern ${i + 1}: ${problem}`
            continue
        }
        if (!p.pattern || p.pattern.trim() === '') return 'Pattern cannot be empty'
        try {
            new RegExp(p.pattern)
        } catch (e: any) {
            return `Invalid regex pattern: ${p.pattern} - ${e.message}`
        }
    }
    return null
}

function comparable (list: PatternLike[]): string {
    return JSON.stringify((list || []).map(p => toPatternInput({ ...p, fallbackToBase: p.fallbackToBase ?? 'ENABLED' })))
}

export function patternsChanged (before: PatternLike[], after: PatternLike[]): boolean {
    return comparable(before) !== comparable(after)
}

export function autoIntegratePromptNeeded (before: PatternLike[], after: PatternLike[], savedAutoIntegrate: string | null | undefined): boolean {
    return patternsChanged(before, after) && savedAutoIntegrate === 'ENABLED'
}

/** What a save did to the pattern list, as far as the auto-integrate prompt text needs it. */
export enum PatternChangeKind {
    NONE = 'NONE',
    CHANGED = 'CHANGED',
    REMOVED_ONLY = 'REMOVED_ONLY',
    STATUS_ONLY = 'STATUS_ONLY'
}

function norm (p: PatternLike): string {
    return JSON.stringify(toPatternInput({ ...p, fallbackToBase: p.fallbackToBase ?? 'ENABLED' }))
}

function normNoStatus (p: PatternLike): string {
    return norm({ ...p, defaultStatus: null })
}

/** True when every entry of sub appears in list, in the same order. */
function isSubsequence (sub: string[], list: string[]): boolean {
    let i = 0
    for (const item of list) {
        if (i < sub.length && sub[i] === item) i++
    }
    return i === sub.length
}

/**
 * Classifies a save on pattern uuids and content, in list order: a strict in-order subsequence is a removal, the
 * same patterns differing only in requirement type is a status change, anything else (added, edited, reordered,
 * mixed) is CHANGED.
 */
export function patternChangeKind (before: PatternLike[] | null | undefined, after: PatternLike[] | null | undefined): PatternChangeKind {
    const b = before || []
    const a = after || []
    if (!patternsChanged(b, a)) return PatternChangeKind.NONE
    if (a.length < b.length && isSubsequence(a.map(norm), b.map(norm))) return PatternChangeKind.REMOVED_ONLY
    if (a.length === b.length && b.every((p, i) => normNoStatus(p) === normNoStatus(a[i]))) return PatternChangeKind.STATUS_ONLY
    return PatternChangeKind.CHANGED
}

export function autoIntegratePromptText (kind: PatternChangeKind): string {
    if (kind === PatternChangeKind.REMOVED_ONLY) return AUTO_INTEGRATE_PROMPT_REMOVED
    if (kind === PatternChangeKind.STATUS_ONLY) return AUTO_INTEGRATE_PROMPT_STATUS
    return AUTO_INTEGRATE_PROMPT
}

/** The matched-by facts of an effective dependency or preview row, as text. */
export function matchedByText (row: any): string {
    if (Array.isArray(row?.matchedBy) && row.matchedBy.length) {
        return row.matchedBy.map((m: any) => `${m.key} = ${m.value} (${sourceLabel(m.source)})`).join('; ')
    }
    if (row?.matchedBy == null && row?.sourcePattern?.matchTarget === PROPERTY) return 'property pattern (values not shown)'
    return ''
}

/** Who sees "Clear source": an org admin or a global admin. The server checks it again. */
export function canClearRepositoryProperties (org: string, myUser: any): boolean {
    return commonFunctions.isAdmin(org, myUser) || !!myUser?.isGlobalAdmin
}
