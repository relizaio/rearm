import gql from 'graphql-tag'
import { joinParagraphs } from './confirmation'

// The entries by package URL of an organization, the second kind under Package exclusions: its enrichment skip patterns, its
// registry hash skip patterns and its license violation ignore patterns. Each list stays stored where it is read, so an entry
// acts where its text stands and nowhere else, and never on a Dependency-Track.
//
// The three places compare differently, so an entry has a number for each of its effects. A number is null when it was not
// counted, which is not 0; and 0 does not say that the entry is useless, because ReARM stores package URLs in a shorter form.

export type PackagePatternKind = 'SUBSTRING' | 'REGEX'
export type PackagePatternEffect = 'NO_ENRICHMENT_LOOKUP' | 'NO_REGISTRY_HASH_LOOKUP' | 'NO_LICENSE_VIOLATION'
/** READY: there is a connection. NOT_READ: nobody knows, and its entries are missing from the list. */
export type PackagePatternEnrichment = 'READY' | 'NOT_SET_UP' | 'NOT_READ'

/** An entry as it is typed and sent. */
export interface PackagePatternInput {
    kind: PackagePatternKind
    value: string
    effects: PackagePatternEffect[]
}

export interface PackagePattern extends PackagePatternInput {
    matchCounts: { effect: PackagePatternEffect, matchCount: number | null }[]
    /** matches any package URL; known without the numbers */
    matchesEverything: boolean
    /** the text in the other spelling of an npm scope, when enrichment is not stopped for that one */
    missingScopeSpelling: string | null
}

export interface PackagePatterns {
    /** first the texts, then the regular expressions */
    patterns: PackagePattern[]
    /** sent back with a save, so that a list somebody else changed meanwhile is not overwritten; that of a preview is not */
    revision: string
    enrichment: PackagePatternEnrichment
    registryHashesOn: boolean
    packageCount: number | null
}

const PATTERNS_FIELDS = `
    patterns { kind value effects matchCounts { effect matchCount } matchesEverything missingScopeSpelling }
    revision enrichment registryHashesOn packageCount
`

export const PACKAGE_PATTERNS_QUERY = gql`
    query packagePatterns($org: ID!, $counted: Boolean) {
        packagePatterns(orgUuid: $org, counted: $counted) { ${PATTERNS_FIELDS} }
    }`

export const PACKAGE_PATTERN_PREVIEW_QUERY = gql`
    query packagePatternPreview($org: ID!, $patterns: [PackagePatternInput!]!) {
        packagePatternPreview(orgUuid: $org, patterns: $patterns) { ${PATTERNS_FIELDS} }
    }`

export const SET_PACKAGE_PATTERNS = gql`
    mutation setPackagePatterns($org: ID!, $revision: String!, $patterns: [PackagePatternInput!]!) {
        setPackagePatterns(orgUuid: $org, revision: $revision, patterns: $patterns) { ${PATTERNS_FIELDS} }
    }`

export const KIND_OPTIONS: { value: PackagePatternKind, label: string }[] = [
    { value: 'SUBSTRING', label: 'Package URL contains' },
    { value: 'REGEX', label: 'Package URL matches the regular expression' }
]
export const KIND_HINT: Record<PackagePatternKind, string> = {
    SUBSTRING: 'Letter case is ignored.',
    REGEX: 'The whole package URL has to match.'
}

const EFFECTS_OF: Record<PackagePatternKind, PackagePatternEffect[]> = {
    SUBSTRING: ['NO_ENRICHMENT_LOOKUP', 'NO_REGISTRY_HASH_LOOKUP'],
    REGEX: ['NO_LICENSE_VIOLATION']
}
/** The place an entry acts on: in front of a sentence, and within one. */
const PLACE: Record<PackagePatternEffect, { name: string, within: string, all: string }> = {
    NO_ENRICHMENT_LOOKUP: { name: 'Enrichment', within: 'enrichment', all: 'stop all enrichment' },
    NO_REGISTRY_HASH_LOOKUP: { name: 'Registry hashes', within: 'registry hash lookups', all: 'stop all registry hash lookups' },
    NO_LICENSE_VIOLATION: { name: 'License violations', within: 'the report of license violations', all: 'hide all license violations' }
}
export const EFFECT_TEXT: Record<PackagePatternEffect, string> = {
    NO_ENRICHMENT_LOOKUP: 'Enrichment: not sent to the enrichment service',
    NO_REGISTRY_HASH_LOOKUP: 'Registry hashes: not looked up at the package registry',
    NO_LICENSE_VIOLATION: 'License violations: not reported'
}

/** The effects an entry of this kind can have. @param withRegistryHashes whether registry hashes are offered at all */
export function effectsOffered (kind: PackagePatternKind, withRegistryHashes: boolean): PackagePatternEffect[] {
    return EFFECTS_OF[kind].filter(e => withRegistryHashes || e !== 'NO_REGISTRY_HASH_LOOKUP')
}

/** Whether somebody can switch the effect on now. */
export function isEffectOpen (effect: PackagePatternEffect, enrichment: PackagePatternEnrichment): boolean {
    return effect !== 'NO_ENRICHMENT_LOOKUP' || enrichment === 'READY'
}

export function hasRegistryHashEntry (view: PackagePatterns): boolean {
    return view.patterns.some(p => p.effects.includes('NO_REGISTRY_HASH_LOOKUP'))
}

/**
 * The entries as they are sent. A text is compared without the spaces around it; a regular expression is sent to the
 * character, because one that is stored with a space at its end would otherwise come back as another one.
 */
export function patternInputs (entries: PackagePatternInput[]): PackagePatternInput[] {
    return entries.map(({ kind, value, effects }) =>
        ({ kind, value: kind === 'SUBSTRING' ? value.trim() : value, effects: EFFECTS_OF[kind].filter(e => effects.includes(e)) }))
}

/** An entry of the open window. */
export interface DraftPattern extends PackagePatternInput {
    id: number
    /** why the server refused the entry, and the entry as it was then: the text goes once the entry is changed */
    refused?: { text: string, entry: string }
}

export function patternAsSent (e: PackagePatternInput): string {
    return JSON.stringify(patternInputs([e]))
}

/** Whether both are the same entry for the server: by the exact text, the letter case included. */
const keyOf = (e: PackagePatternInput) => JSON.stringify([e.kind, e.kind === 'SUBSTRING' ? e.value.trim() : e.value])

export function patternIn (view: PackagePatterns, e: PackagePatternInput): PackagePattern | undefined {
    return view.patterns.find(p => keyOf(p) === keyOf(e))
}

/** One entry in words, for a confirmation and for who can only read. */
export function patternText (e: PackagePatternInput): string {
    return `package URL ${e.kind === 'SUBSTRING' ? 'contains' : 'matches the regular expression'} "${e.value}"`
}

/** What holds for the whole part now, a paragraph each. */
export function patternStateTexts (view: PackagePatterns, withRegistryHashes: boolean): string[] {
    const texts: string[] = []
    if (view.enrichment === 'NOT_SET_UP') {
        texts.push('Enrichment is not set up for this organization. An entry cannot act on it. The skip patterns for enrichment are entered '
            + 'together with the connection, in the dialog of the BEAR integration.')
    }
    if (view.enrichment === 'NOT_READ') {
        texts.push('The enrichment skip patterns could not be read. They are not shown here and are not changed by a save.')
    }
    if (!view.registryHashesOn && withRegistryHashes) {
        texts.push('Registry hash lookups are off for this organization. An entry for them is kept and acts when they are on.')
    }
    return texts
}

/** What the part says before its entries, a paragraph each; between backticks is what is typed. */
export function patternNotes (withRegistryHashes: boolean): string[] {
    return [
        withRegistryHashes
            ? 'Enrichment compares with the package URL as the SBOM writes it. Registry hash lookups also compare with the decoded package URL. '
                + 'For an npm scope, `@acme/` stops registry hash lookups for both spellings and enrichment only where the SBOM writes `@`; add '
                + '`%40acme/` for the other.'
            : 'Enrichment compares with the package URL as the SBOM writes it. For an npm scope, `@acme/` stops enrichment only where the SBOM '
                + 'writes `@`; add `%40acme/` for the other.',
        'A regular expression must match the whole package URL. It hides license violations only; security and operational violations have '
            + 'ignore patterns of their own in the organization settings. Write `@` where ReARM shows `%40`, and in a name or a version `%3A` '
            + 'for `:` and `%2B` for `+`.'
    ]
}

const plural = (n: number) => (n === 1 ? '1 package' : `${n} packages`)
const QUALIFIERS = 'ReARM stores package URLs without most qualifiers, such as repository_url: an entry on one of them can act although it '
    + 'matches none here.'

function countText (matchCount: number | null, packageCount: number): string {
    if (matchCount === null) return 'not counted'
    return matchCount === 0 ? `matches none of the ${plural(packageCount)}` : `matches ${matchCount} of ${plural(packageCount)}`
}

const countOf = (p: PackagePattern, effect: PackagePatternEffect) => p.matchCounts.find(c => c.effect === effect)?.matchCount ?? null

/** What stands beside an entry: a number for each place it acts on. Nothing for one that was typed since the packages were counted. */
export function patternMatchesTexts (view: PackagePatterns, e: PackagePatternInput): string[] {
    const counted = patternIn(view, e)
    if (!counted || view.packageCount === 0) return []
    if (view.packageCount === null) return ['Not counted.']
    const total = view.packageCount
    const effects = counted.effects.filter(x => e.effects.includes(x))
    const texts = effects.map(x => countOf(counted, x) === null ? `${PLACE[x].name}: Not counted.`
        : `${PLACE[x].name}: ${countText(countOf(counted, x), total)} in the package URLs ReARM has stored.`)
    return effects.some(x => countOf(counted, x) === 0) ? [...texts, QUALIFIERS] : texts
}

function missingSpellingText (p: PackagePattern): string {
    return `Where an SBOM writes "${p.missingScopeSpelling}" instead, as it can for an npm scope, this entry does not stop enrichment. Add `
        + `an entry "${p.missingScopeSpelling}" for that.`
}

function everythingText (view: PackagePatterns, p: PackagePattern): string | null {
    const total = view.packageCount
    const effects = p.effects.filter(x => p.matchesEverything || (!!total && countOf(p, x) === total))
    if (!effects.length) return null
    const what = p.matchesEverything ? 'every package' : total === 1 ? 'the only package of this organization' : `all ${total} packages of this organization`
    return `This entry matches ${what}. It can ${effects.map(x => PLACE[x].all).join(' and ')}.`
}

/** What an administrator should see before a save: too wide an entry, and one that covers a scope in one spelling only. */
export function patternWarnings (view: PackagePatterns, e: PackagePatternInput): string[] {
    const counted = patternIn(view, e)
    if (!counted) return []
    const p = { ...counted, effects: counted.effects.filter(x => e.effects.includes(x)) }
    return [everythingText(view, p), p.missingScopeSpelling && p.effects.includes('NO_ENRICHMENT_LOOKUP') ? missingSpellingText(p) : null]
        .filter((t): t is string => !!t)
}

interface PatternChange {
    entry: PackagePattern
    kind: 'NEW' | 'CHANGED' | 'REMOVED'
    added: PackagePatternEffect[]
    removed: PackagePatternEffect[]
}

function changesBetween (from: PackagePatterns, to: PackagePatterns): PatternChange[] {
    const kept = to.patterns.map((entry): PatternChange => {
        const before = patternIn(from, entry)
        return {
            entry,
            kind: before ? 'CHANGED' : 'NEW',
            added: entry.effects.filter(e => !before?.effects.includes(e)),
            removed: before?.effects.filter(e => !entry.effects.includes(e)) ?? []
        }
    })
    const gone = from.patterns.filter(p => !patternIn(to, p)).map((entry): PatternChange => ({ entry, kind: 'REMOVED', added: [], removed: entry.effects }))
    return [...kept, ...gone].filter(c => c.added.length || c.removed.length)
}

const places = (effects: PackagePatternEffect[]) => effects.map(e => PLACE[e].within).join(' and ')

function changeText (c: PatternChange, to: PackagePatterns): string {
    const text = patternText(c.entry)
    if (c.kind === 'REMOVED') return `Removed: ${text}. It acted on ${places(c.removed)}.`
    const acts = c.entry.effects.map(e => PLACE[e].within + (to.packageCount ? ` (${countText(countOf(c.entry, e), to.packageCount)})` : '')).join(' and ')
    return [`${c.kind === 'NEW' ? 'New' : 'Changed'}: ${text}. It acts on ${acts}.`, c.removed.length > 0 && `It no longer acts on ${places(c.removed)}.`,
        ...patternWarnings(to, c.entry).map(w => `Warning: ${w}`)].filter(Boolean).join(' ')
}

/** What is sent out, or reported, once an entry or one of its effects is gone. */
function removalText (removed: PackagePatternEffect[], registryHashesOn: boolean): string | null {
    const to = [removed.includes('NO_ENRICHMENT_LOOKUP') && 'the enrichment service', removed.includes('NO_REGISTRY_HASH_LOOKUP')
        && `public package registries${registryHashesOn ? '' : ', once registry hash lookups are on'}`].filter(Boolean)
    return [to.length > 0 && `The names of the packages that are no longer held back can then be sent to ${to.join(' and to ')}. This cannot be undone.`,
        removed.includes('NO_LICENSE_VIOLATION') && 'License violations that are no longer hidden are reported again.'].filter(Boolean).join(' ') || null
}

/** From when a change holds, and what stays as it is; for each place that is concerned. */
function whenText (effect: PackagePatternEffect, isAdded: boolean, isRemoved: boolean): string {
    switch (effect) {
    case 'NO_ENRICHMENT_LOOKUP':
        return 'Enrichment: the change holds from the next SBOM on. An SBOM whose enrichment has begun is finished with the old patterns.'
            + (isAdded ? ' What was sent before stays sent, and licenses filled in before stay.' : '')
            + (isRemoved ? ' SBOMs enriched in the meantime keep their gaps until somebody has them enriched again.' : '')
    case 'NO_REGISTRY_HASH_LOOKUP':
        return 'Registry hashes:' + (isAdded ? ' a package that already waits for its lookup can still be asked for after the save. What was sent before '
            + 'stays sent. Hashes found earlier for a package that matches are left out of the SBOMs ReARM serves from then on.' : '')
            + (isRemoved ? (isAdded ? ' Packages' : ' packages') + ' that are no longer held back can be looked up with the next release SBOM, or when somebody starts a lookup.' : '')
    default:
        return 'License violations: the change shows when ReARM next reads the results from Dependency-Track. Until then the violations stay as they are.'
    }
}

/**
 * What the confirmation of a save says about the entries by package URL.
 * @param from the list the changes were made to
 * @param to the server's answer about the list that would be saved
 */
export function savePatternsText (from: PackagePatterns, to: PackagePatterns): string {
    const changes = changesBetween(from, to)
    const [added, removed] = [changes.flatMap(c => c.added), changes.flatMap(c => c.removed)]
    const counted = changes.filter(c => c.kind !== 'REMOVED').map(c => c.entry)
    const touched = [...EFFECTS_OF.SUBSTRING, ...EFFECTS_OF.REGEX].filter(e => added.includes(e) || removed.includes(e))
    return joinParagraphs(
        ...changes.map(c => changeText(c, to)),
        counted.length > 0 && (to.packageCount === null ? 'It was not counted how many packages of this organization the entries match.'
            : to.packageCount > 0 && ['The packages are counted by the package URLs ReARM has stored.',
                counted.some(p => p.effects.some(e => countOf(p, e) === 0)) && QUALIFIERS].filter(Boolean).join(' ')),
        removalText(removed, to.registryHashesOn),
        ...touched.map(e => whenText(e, added.includes(e), removed.includes(e))))
}

/** The entry a refusal is about, by its place in the list that was sent, and the text without that place; null for no entry. */
export function patternRefusal (text: string): { index: number, text: string } | null {
    const m = /^Entry (\d+): ([\s\S]*)$/.exec(text)
    return m && { index: Number(m[1]) - 1, text: m[2] }
}

/** Whether the patterns may have been saved although the save failed, so that the list has to be read again. */
export function isUnknownSave (text: string): boolean {
    return text.startsWith('It is not known whether the enrichment skip patterns were saved.')
}

/** Where the list is, for the screens that held these patterns before. */
export const EXCLUSIONS_PLACE = 'This list is on the Dependency-Track card of the organization\'s integrations.'
export const SKIP_PATTERNS_MOVED = 'Skip patterns are edited under Package exclusions.'
export const LICENSE_PATTERNS_MOVED = 'License violation ignore patterns are edited under Package exclusions.'
