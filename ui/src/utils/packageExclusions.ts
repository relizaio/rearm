import gql from 'graphql-tag'
import { joinParagraphs } from './confirmation'
import { formatTime } from './licensePolicy'

// The package exclusions of an organization: its private packages, which the internal Dependency-Track neither asks public
// package registries about nor sends to Trivy. Each is a namespace or a name, whole or its beginning. The list on the screen
// also has entries by package URL (packagePatterns.ts), which act elsewhere and have nothing to do with what is said here;
// the texts therefore say which entries they mean.
//
// The state is that of the stored list on the instance the organization is assigned to, whether or not the organization uses
// that instance now. The three numbers are null when the packages were not counted, which is not 0.

export type PackageExclusionField = 'NAMESPACE' | 'NAME'
export type PackageExclusionMatch = 'EXACT' | 'PREFIX'
export type PackageExclusionEffect = 'NO_OUTSIDE_LOOKUP'
export type PackageExclusionDtrackState = 'NOT_ASSIGNED' | 'SHARED' | 'WAITING' | 'IDENTIFYING' | 'IDENTIFY_LATE' | 'APPLIED'

/** An entry as it is typed and sent. */
export interface PackageExclusionInput {
    field: PackageExclusionField
    match: PackageExclusionMatch
    value: string
    effects: PackageExclusionEffect[]
}

export interface PackageExclusion extends PackageExclusionInput {
    /** the organization's packages the entry matches now */
    matchCount: number | null
}

export interface PackageExclusions {
    exclusions: PackageExclusion[]
    /** sent back with a save, so that a list somebody else changed meanwhile is not overwritten; that of a preview is not */
    revision: string
    dependencyTrackState: PackageExclusionDtrackState
    /** when the instance last went through its packages by the list, which it does again every few hours; in APPLIED only */
    dependencyTrackAppliedAt: string | null
    packageCount: number | null
    /** the packages at least one entry matches */
    coveredCount: number | null
}

const EXCLUSIONS_FIELDS = `
    exclusions { field match value effects matchCount }
    revision dependencyTrackState dependencyTrackAppliedAt packageCount coveredCount
`

export const PACKAGE_EXCLUSIONS_QUERY = gql`
    query packageExclusions($org: ID!) {
        packageExclusions(orgUuid: $org) { ${EXCLUSIONS_FIELDS} }
    }`

export const PACKAGE_EXCLUSION_PREVIEW_QUERY = gql`
    query packageExclusionPreview($org: ID!, $exclusions: [PackageExclusionInput!]!) {
        packageExclusionPreview(orgUuid: $org, exclusions: $exclusions) { ${EXCLUSIONS_FIELDS} }
    }`

export const SET_PACKAGE_EXCLUSIONS = gql`
    mutation setPackageExclusions($org: ID!, $revision: String!, $exclusions: [PackageExclusionInput!]!) {
        setPackageExclusions(orgUuid: $org, revision: $revision, exclusions: $exclusions) { ${EXCLUSIONS_FIELDS} }
    }`

export const FIELD_OPTIONS = [{ value: 'NAMESPACE', label: 'Namespace' }, { value: 'NAME', label: 'Name' }]
export const MATCH_OPTIONS = [{ value: 'EXACT', label: 'is exactly' }, { value: 'PREFIX', label: 'begins with' }]

/** A package the organization's own components name, as an entry that somebody can accept. */
export interface PackageExclusionProposal {
    field: PackageExclusionField
    match: PackageExclusionMatch
    value: string
    /** the components and products that name it */
    ownCount: number
    /** some of them */
    components: { uuid: string, name: string | null, type: 'COMPONENT' | 'PRODUCT' }[]
    matchCount: number
}

export interface PackageExclusionProposals {
    /** NOT_COUNTED: they were not worked out, which does not say that there are none */
    state: 'COUNTED' | 'NOT_COUNTED'
    proposals: PackageExclusionProposal[]
}

export const PACKAGE_EXCLUSION_PROPOSALS_QUERY = gql`
    query packageExclusionProposals($org: ID!) {
        packageExclusionProposals(orgUuid: $org) {
            state
            proposals { field match value ownCount components { uuid name type } matchCount }
        }
    }`

/** Where an entry by namespace or name acts, beside the entries that act elsewhere. */
export function nameEntryEffect (state: PackageExclusionDtrackState): string {
    return state === 'SHARED' ? 'Internal Dependency-Track: not applied on a shared one' : 'Internal Dependency-Track: not looked up outside'
}

const ON_SHARED = 'on a shared internal Dependency-Track'

/**
 * Why the list does nothing on a shared instance and what leaves the installation all the same. The first thing that is said
 * there, also of an empty list: nobody is to type entries and believe that they keep something back.
 */
function sharedWarning (hasEntries: boolean, usesInternal: boolean): string {
    return `Entries by namespace or name are not applied: this organization is ${ON_SHARED}, and Dependency-Track keeps one set of patterns for all organizations on it. `
        + (usesInternal ? 'The names of all packages of this organization are still sent to public package registries'
            : 'Once this organization uses it, the names of all its packages are sent to public package registries')
        + ' and, if a Trivy server is configured, to that server. For these entries to be applied, this organization needs an internal '
        + 'Dependency-Track of its own: ask a global administrator. '
        + (hasEntries ? 'The entries are kept.' : 'An entry by namespace or name made here is kept and does nothing there.')
}

function waitingText (hasEntries: boolean, usesInternal: boolean): string {
    // the uploads of an organization that does not use the instance go elsewhere and do not wait
    if (!usesInternal) {
        return hasEntries ? 'The entries by namespace or name are not yet in effect on the internal Dependency-Track assigned to this organization.'
            : 'No entries by namespace or name; the internal Dependency-Track assigned to this organization is not in line with that yet.'
    }
    return hasEntries
        ? 'The entries by namespace or name are not yet on the internal Dependency-Track. Uploads of this organization wait until they are, SBOM checks in '
            + 'pipelines are refused, and releases with new packages read "scan pending" until then. If this lasts longer than five minutes, a global '
            + 'administrator sees the reason in System Settings.'
        : 'No entries by namespace or name; the internal Dependency-Track is not in line with that yet. If it still holds other package exclusions, '
            + 'uploads of this organization wait, and SBOM checks are refused, until they are removed.'
}

/** @param usesInternal whether the internal Dependency-Track scans the organization now; true also while that is not known */
export function exclusionsStateText (view: PackageExclusions, usesInternal: boolean): string {
    const hasEntries = view.exclusions.length > 0
    switch (view.dependencyTrackState) {
    case 'NOT_ASSIGNED':
        return `No internal Dependency-Track is assigned to this organization. ${hasEntries ? 'The entries by namespace or name are kept.'
            : 'Entries by namespace or name can be made now and are kept.'} When one is assigned and this organization is alone on it, they are put `
            + 'on it before anything of this organization is uploaded there.'
    case 'SHARED': return sharedWarning(hasEntries, usesInternal)
    case 'WAITING': return waitingText(hasEntries, usesInternal)
    // both follow a removed entry as well as an added one
    case 'IDENTIFYING':
        return usesInternal
            ? 'The list of entries by namespace or name is on the internal Dependency-Track. Packages uploaded earlier are being marked. Until that is '
                + 'done, newly listed ones can still be sent to Trivy, and ones taken off the list are still not checked by Trivy.'
            : waitingText(hasEntries, usesInternal)
    case 'IDENTIFY_LATE':
        return usesInternal
            ? 'The list of entries by namespace or name is on the internal Dependency-Track, but marking the packages uploaded earlier does not succeed. '
                + 'Newly listed ones are still sent to Trivy, and ones taken off the list are still not checked by Trivy. A global administrator sees '
                + 'the reason in System Settings.'
            : waitingText(hasEntries, usesInternal)
    case 'APPLIED':
        return hasEntries ? 'The entries by namespace or name are applied on the internal Dependency-Track. Its packages were last marked by them '
            + `${formatTime(view.dependencyTrackAppliedAt)}.` : 'No entries by namespace or name.'
    default: return view.dependencyTrackState
    }
}

/** null in the state SHARED, where none of it holds */
export function exclusionsIntro (state: PackageExclusionDtrackState): string | null {
    return state === 'SHARED' ? null
        : 'Private packages of this organization. The internal Dependency-Track does not ask public package registries about a package that an '
            + 'entry by namespace or name matches, and does not send it to Trivy.'
}

/**
 * What the open list says before the entries by namespace or name, a paragraph each.
 * @param withPatterns whether the list has entries by package URL too; without them the other places have lists of their own
 */
export function exclusionsNotes (state: PackageExclusionDtrackState, withPatterns: boolean): string[] {
    const where = state === 'SHARED' || state === 'NOT_ASSIGNED' ? 'Where the list is applied: ' : ''
    const applied = (text: string) => where ? where + text[0].toLowerCase() + text.slice(1) : text
    return [
        applied('A package that an entry by namespace or name matches is checked only against the Dependency-Track\'s own vulnerability data. Findings '
            + 'that only Trivy reports for it are no longer shown. This holds for a namespace entry as for a name entry, and for a public package that '
            + 'an entry matches. Enter private packages only. The license list still applies.'),
        'An entry by namespace or name is compared with the namespace or the name of the package URL, exactly or as a prefix, without regard to case '
            + 'and whatever the package type. A group or a name that only the SBOM states is not read.',
        withPatterns
            ? 'An entry by namespace or name acts on the internal Dependency-Track only. It does not stop enrichment or registry hash lookups.'
            : 'This list acts on the internal Dependency-Track only. It does not change BEAR enrichment or registry hash lookups, which have their own '
                + 'skip patterns. Both send package names outside this installation when they are turned on. The list does nothing on a Dependency-Track '
                + 'of your own.',
        // begins with a name, so it keeps its capital
        where + 'Dependency-Track does not look up the latest version or the publication date of a package that an entry by namespace or name matches: '
            + 'the latest version shown stays at the last one known, and a package rule on the age of a package has no date for one that was covered '
            + 'from the start.',
        applied('Every change of the entries by namespace or name has all packages of this organization analyzed again on the internal Dependency-Track.')
    ]
}

/** What to enter, for each kind of private packages; between backticks is what is typed. The documentation page has the same table. */
export const EXCLUSIONS_HELP: { packages: string, entry: string }[] = [
    { packages: 'an npm scope `@acme`', entry: 'Namespace is exactly `@acme`. Typed as in the decoded package URL: not `%40acme`, not `@acme/`' },
    { packages: 'a Maven group `com.acme` and the groups below it', entry: 'Namespace is exactly `com.acme`, and namespace begins with `com.acme.`' },
    { packages: 'Go modules of an own host', entry: 'Namespace is exactly `git.acme.example`, and namespace begins with `git.acme.example/`' },
    { packages: 'Go modules of an own organization on a public host', entry: 'Namespace is exactly `github.com/acme`, and namespace begins with '
        + '`github.com/acme/`. Never the host alone: `github.com` covers nearly every Go module' },
    { packages: 'types without a namespace (PyPI, NuGet, RubyGems, Cargo) and npm packages without a scope', entry: 'Name, exactly or its beginning. '
        + 'For PyPI as the package URL has it: `-` in place of `_`. A name entry matches every package type. A group that only the SBOM states is '
        + 'not read: a namespace entry does nothing for these' },
    { packages: 'Debian, RPM, Alpine packages', entry: 'Name (their namespace is the distribution). Only Trivy receives them; no registry is asked' },
    { packages: 'packages known by a CPE only', entry: 'Nothing to enter: they are sent nowhere' },
    { packages: 'a name with another character than letters, digits and `@ . _ ~ + / -`', entry: 'Cannot be entered' }
]

export function entryCountText (n: number): string {
    return n === 1 ? '1 entry' : `${n} entries`
}

/** One entry in words, for a confirmation. */
export function entryText (e: PackageExclusionInput): string {
    return `${e.field === 'NAMESPACE' ? 'namespace' : 'name'} ${e.match === 'PREFIX' ? 'beginning with ' : ''}"${e.value}"`
}

const plural = (n: number) => (n === 1 ? '1 package' : `${n} packages`)
const CHECK_SPELLING = 'Check the field and the spelling, or no such package has been uploaded yet.'

export interface EntryMatches {
    text: string
    /** whether the entry matches nothing, and so keeps nothing back */
    isWarning: boolean
}

/** What stands beside an entry; null for nothing to say. */
export function matchesText (matchCount: number | null, packageCount: number | null): EntryMatches | null {
    if (packageCount === 0) return null
    if (packageCount === null || matchCount === null) return { text: 'Not counted.', isWarning: false }
    return matchCount === 0
        ? { text: `Matches none of the ${plural(packageCount)} of this organization. ${CHECK_SPELLING}`, isWarning: true }
        : { text: `Matches ${matchCount} of ${plural(packageCount)}.`, isWarning: false }
}

/** Below the list; null for nothing to say. */
export function coveredText (view: PackageExclusions): string | null {
    return view.coveredCount && view.packageCount
        ? `The entries by namespace or name cover ${view.coveredCount} of the ${plural(view.packageCount)} of this organization.` : null
}

/** Whether both are the same entry for the server, which ignores the case and the blanks around a value. */
const entryKey = (e: PackageExclusionInput) => [e.field, e.match, e.value.trim().toLowerCase()].join(' ')

export function isSameEntry (a: PackageExclusionInput, b: PackageExclusionInput): boolean {
    return entryKey(a) === entryKey(b)
}

/** The number of an entry in an answer; undefined for one that was not in it. */
export function matchCountIn (view: PackageExclusions, e: PackageExclusionInput): number | null | undefined {
    return view.exclusions.find(x => isSameEntry(x, e))?.matchCount
}

/** Whether what is typed is the list of an answer, so that the numbers of that answer are about it. */
export function isSameList (view: PackageExclusions, typed: PackageExclusionInput[]): boolean {
    const [answered, now] = [view.exclusions, typed].map(l => [...new Set(l.map(entryKey))].sort().join('\n'))
    return answered === now
}

const SAVE_EFFECTS = 'After an entry by namespace or name is added, a finding that only Trivy reports for a covered package is no longer shown, and a '
    + 'release it held back can pass. After one is removed, such findings come back as new: rules run again and notifications can be sent. What was '
    + 'sent before an entry existed stays sent.'
const REMOVAL_EFFECT = 'The internal Dependency-Track can then ask public package registries about the packages that are no longer covered by name and, if '
    + 'a Trivy server is configured, send them to it. This cannot be undone.'

/** The entries of an answer that match none of the packages that were counted. */
function uselessEntries (view: PackageExclusions): PackageExclusion[] {
    return view.packageCount ? view.exclusions.filter(e => e.matchCount === 0) : []
}

/**
 * What the confirmation of a save says about the entries by namespace or name.
 * @param from the list the changes were made to
 * @param preview the server's answer about the list that would be saved
 */
export function saveExclusionsText (from: PackageExclusions, preview: PackageExclusions, usesInternal: boolean): string {
    const useless = uselessEntries(preview)
    const removed = from.exclusions.filter(e => matchCountIn(preview, e) === undefined)
    const isCounted = preview.packageCount !== null
    const isShared = preview.dependencyTrackState === 'SHARED'
    const isLater = !usesInternal || preview.dependencyTrackState === 'NOT_ASSIGNED'
    return joinParagraphs(
        isShared && sharedWarning(preview.exclusions.length > 0, usesInternal),
        !preview.exclusions.length && 'The list will have no entries by namespace or name.',
        coveredText(preview),
        preview.exclusions.length > 0 && !isCounted && 'It was not counted how many packages of this organization the entries by namespace or name cover.',
        useless.length > 0 && `Matches none of the ${plural(preview.packageCount!)} of this organization: ${useless.map(entryText).join('; ')}. ${CHECK_SPELLING}`,
        removed.length > 0 && `Removed: ${removed.map(entryText).join('; ')}.`,
        // nothing of it happens where the list is not applied
        !isShared && (isLater ? 'Once the list is applied on an internal Dependency-Track: a' + SAVE_EFFECTS.slice(1) : SAVE_EFFECTS),
        !isShared && removed.length > 0 && REMOVAL_EFFECT)
}

/** The refusal of a save of a list that somebody else has changed. The server has this one text for it. */
export function isStaleRefusal (text: string): boolean {
    return text.startsWith('The package exclusions changed since this page was opened.')
}

/**
 * Why the server refuses this entry, in its words; null for one it takes. The server decides: this only finds the entries
 * that a refusal is about, which names none.
 */
export function entryRefusal (e: PackageExclusionInput): string | null {
    const value = e.value.trim()
    if (!value) return 'An entry needs a value.'
    if (value.length > 255) return 'An entry is at most 255 characters long.'
    if (!/^[A-Za-z0-9@._~+/-]+$/.test(value)) return 'An entry may hold letters, digits and @ . _ ~ + / - only.'
    if (value.startsWith('/')) return 'An entry does not begin with a slash.'
    if (e.field === 'NAME' && (value.includes('/') || value.startsWith('@'))) {
        return 'A name has no slash and no scope. For @acme/widget enter the namespace @acme, or the name widget.'
    }
    if (value.endsWith('/') && (e.match !== 'PREFIX' || value.startsWith('@'))) {
        return 'A namespace is typed without the slash at its end: @acme, not @acme/.'
    }
    return e.match === 'PREFIX' && value.length < 3 ? 'A prefix needs at least 3 characters.' : null
}

/**
 * What the confirmation of the move to the internal Dependency-Track says after the sentence on what leaves the
 * installation; empty when the list could not be read, as from a backend without it.
 */
export function exclusionsAtMoveText (view: PackageExclusions | undefined): string {
    if (!view) return ''
    const n = view.exclusions.length
    if (view.dependencyTrackState === 'SHARED') {
        return `This organization is ${ON_SHARED}: package exclusions are not applied there, so this holds for all its packages.`
    }
    if (!n) {
        return 'This organization has no entries by namespace or name under Package exclusions. Enter the namespaces and names of your private '
            + 'packages there before you switch.'
    }
    const useless = uselessEntries(view).length
    if (useless) {
        const [match, keep] = useless === 1 ? ['matches', 'keeps'] : ['match', 'keep']
        return `${n === 1 ? 'The entry' : `${useless} of the ${n} entries`} by namespace or name under Package exclusions ${match} none of this organization's ${plural(view.packageCount!)} and `
            + `${keep} nothing back, unless such packages have not been uploaded yet. Check ${useless === 1 ? 'it' : 'them'} under Package exclusions `
            + 'before you switch.'
    }
    switch (view.dependencyTrackState) {
    case 'WAITING':
    case 'IDENTIFYING':
    case 'IDENTIFY_LATE':
        return `The ${n === 1 ? 'entry' : `${n} entries`} by namespace or name under Package exclusions ${n === 1 ? 'is' : 'are'} not yet in effect on the internal Dependency-Track. Wait until `
            + 'that block reads applied before you switch.'
    case 'APPLIED':
        return `Packages whose package URL matches ${n === 1 ? 'the entry' : `one of the ${n} entries`} by namespace or name under Package exclusions are left out of both.`
            + (view.packageCount ? ` They are ${view.coveredCount} of this organization's ${plural(view.packageCount)} now.` : '')
    default: return ''
    }
}

/** What a global administrator reads before an organization is on a shared instance; the same whether or not it has entries. */
export function exclusionsNotAppliedText (org: string): string {
    return `Package exclusions of ${org} are not applied on a shared Dependency-Track: all its packages, private ones included, are then asked `
        + 'about at public registries by name and, if a Trivy server is configured, sent to it.'
}

/** What follows for the packages an earlier organization left on an instance, once somebody else gets it or it is set to shared. */
export const EXCLUSIONS_LEFT_BEHIND = 'This Dependency-Track still holds packages and package exclusions of an organization that used it before. '
    + 'After this step the exclusions are replaced or removed, and Dependency-Track then asks public registries about the packages left there by '
    + 'name and, if a Trivy server is configured, sends them to it. To prevent this, have the instance reset first by whoever deploys ReARM '
    + '(documentation: To reset an instance). This text no longer appears once ReARM has noticed the new instance, after about ten minutes.'

export const PROPOSALS_TEXT = 'A proposal means that your organization names the package as its own. It does not mean that the package is private. A listed '
    + 'package is no longer checked by Trivy.'
export const PROPOSALS_NOT_COUNTED = 'The proposals could not be worked out now. That does not mean that there are none. Try again later.'
export const NO_PROPOSALS = 'Nothing to propose: none of the packages of this organization has the namespace or name of a component or product of your own, or '
    + 'the list covers them already.'

/** Said above the proposals where an accepted one does nothing yet. */
export function proposalsNotAppliedText (state: PackageExclusionDtrackState, usesInternal: boolean): string | null {
    return state === 'SHARED' || state === 'NOT_ASSIGNED' || !usesInternal
        ? 'The list is not applied for this organization now: an entry you add is kept and does nothing until it is.' : null
}

export function proposalText (p: PackageExclusionProposal): string {
    return `Named by ${p.ownCount} of your components and products, matches ${p.matchCount} of your packages.`
        + (p.field === 'NAME' ? ' This covers the name in every namespace and package type.' : '')
}
