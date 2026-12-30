import { describe, expect, it } from 'vitest'
import { formatTime } from './licensePolicy'
import {
    EXCLUSIONS_HELP, EXCLUSIONS_NOTES, coveredText, entryRefusal, exclusionsAtMoveText, exclusionsIntro, exclusionsStateText, isSameList,
    matchCountIn, matchesText, saveExclusionsText, type PackageExclusion, type PackageExclusionDtrackState, type PackageExclusions
} from './packageExclusions'

// Whole texts, written out here: an administrator decides by them what leaves the installation.

const AT = '2026-12-01T10:00:00Z'
const entry = (value: string, matchCount: number | null = 3, more: Partial<PackageExclusion> = {}): PackageExclusion =>
    ({ field: 'NAMESPACE', match: 'EXACT', value, effects: ['NO_OUTSIDE_LOOKUP'], matchCount, ...more })
const view = (dependencyTrackState: PackageExclusionDtrackState, exclusions = [entry('@acme')], more: Partial<PackageExclusions> = {}): PackageExclusions =>
    ({ exclusions, revision: 'r', dependencyTrackState, dependencyTrackAppliedAt: dependencyTrackState === 'APPLIED' ? AT : null, packageCount: 40, coveredCount: exclusions.length ? 3 : 0, ...more })

const NOT_ASSIGNED = 'No internal Dependency-Track is assigned to this organization. The entries are kept. When one is assigned and this organization '
    + 'is alone on it, the entries are put on it before anything of this organization is uploaded there.'
const ON_SHARED = 'Not applied: this organization is on a shared internal Dependency-Track, and Dependency-Track keeps one set of patterns for all '
    + 'organizations on it. '
const STILL_SENT = 'The names of all packages of this organization are still sent to public package registries and, if a Trivy server is configured, to that '
    + 'server. '
const SENT_LATER = 'Once this organization uses it, the names of all its packages are sent to public package registries and, if a Trivy server is '
    + 'configured, to that server. '
const OWN_NEEDED = 'For a list to be applied, this organization needs an internal Dependency-Track of its own: ask a global administrator. '
const KEPT = 'The entries are kept.'
const DOES_NOTHING = 'An entry made here is kept and does nothing there.'
const IDENTIFYING = 'On the internal Dependency-Track. Packages uploaded earlier are being marked. Until that is done, newly listed ones can still be '
    + 'sent to Trivy, and ones taken off the list are still not checked by Trivy.'
const IDENTIFY_LATE = 'On the internal Dependency-Track, but marking the packages uploaded earlier does not succeed. Newly listed ones are still sent '
    + 'to Trivy, and ones taken off the list are still not checked by Trivy. A global administrator sees the reason in System Settings.'
const NOT_YET = 'The entries are not yet in effect on the internal Dependency-Track assigned to this organization.'
const NOT_YET_EMPTY = 'No entries; the internal Dependency-Track assigned to this organization is not in line with that yet.'

describe('how far the list is on the internal Dependency-Track', () => {
    it.each<[PackageExclusionDtrackState, string, string]>([
        ['NOT_ASSIGNED', NOT_ASSIGNED, NOT_ASSIGNED],
        ['SHARED', ON_SHARED + STILL_SENT + OWN_NEEDED + KEPT, ON_SHARED + STILL_SENT + OWN_NEEDED + DOES_NOTHING],
        ['WAITING', 'Not yet on the internal Dependency-Track. Uploads of this organization wait until it is, SBOM checks in pipelines are refused, and '
            + 'releases with new packages read "scan pending" until then. A global administrator sees the reason in System Settings.',
        'No entries; the internal Dependency-Track is not in line with that yet. If it still holds other package exclusions, uploads of this '
            + 'organization wait, and SBOM checks are refused, until they are removed.'],
        ['IDENTIFYING', IDENTIFYING, IDENTIFYING],
        ['IDENTIFY_LATE', IDENTIFY_LATE, IDENTIFY_LATE],
        ['APPLIED', `Applied on the internal Dependency-Track. Its packages were last marked by this list ${formatTime(AT)}.`, 'No entries.']
    ])('%s, for an organization that uses it: with entries and with an empty list', (state, withEntries, empty) => {
        expect(exclusionsStateText(view(state), true)).toBe(withEntries)
        expect(exclusionsStateText(view(state, []), true)).toBe(empty)
    })

    it.each<[PackageExclusionDtrackState, string, string]>([
        ['NOT_ASSIGNED', NOT_ASSIGNED, NOT_ASSIGNED],
        ['SHARED', ON_SHARED + SENT_LATER + OWN_NEEDED + KEPT, ON_SHARED + SENT_LATER + OWN_NEEDED + DOES_NOTHING],
        ['WAITING', NOT_YET, NOT_YET_EMPTY],
        ['IDENTIFYING', NOT_YET, NOT_YET_EMPTY],
        ['IDENTIFY_LATE', NOT_YET, NOT_YET_EMPTY],
        ['APPLIED', `Applied on the internal Dependency-Track. Its packages were last marked by this list ${formatTime(AT)}.`, 'No entries.']
    ])('%s, for one that does not: nothing of its uploads waits there', (state, withEntries, empty) => {
        expect(exclusionsStateText(view(state), false)).toBe(withEntries)
        expect(exclusionsStateText(view(state, []), false)).toBe(empty)
    })

    it('a state this build does not know is shown by its name', () => {
        expect(exclusionsStateText(view('LATER' as PackageExclusionDtrackState), true)).toBe('LATER')
    })
})

describe('what the list says of itself', () => {
    it('the intro, which does not hold on a shared instance', () => {
        expect(exclusionsIntro('APPLIED')).toBe('Private packages of this organization. The internal Dependency-Track does not ask public package '
            + 'registries about a package whose package URL matches an entry, and does not send it to Trivy.')
        expect(exclusionsIntro('SHARED')).toBeNull()
    })

    it('what an entry costs, what it is compared with, where the list acts, and what a change does', () => {
        expect(EXCLUSIONS_NOTES).toEqual([
            'A package that an entry matches is checked only against the Dependency-Track\'s own vulnerability data. Findings that only Trivy reports '
                + 'for it are no longer shown. This holds for a namespace entry as for a name entry, and for a public package that an entry matches. '
                + 'Enter private packages only. The license list still applies.',
            'An entry is compared with the namespace or the name of the package URL, exactly or as a prefix, without regard to case and whatever the '
                + 'package type. A group or a name that only the SBOM states is not read.',
            'This list acts on the internal Dependency-Track only. It does not change BEAR enrichment or registry hash lookups, which have their own '
                + 'skip patterns. Both send package names outside this installation when they are turned on. The list does nothing on a '
                + 'Dependency-Track of your own.',
            'Dependency-Track does not look up the latest version or the publication date of a covered package: the latest version shown stays at the '
                + 'last one known, and a package rule on the age of a package has no date for one that was covered from the start.',
            'Every change of this list has all packages of this organization analyzed again on the internal Dependency-Track.'
        ])
    })

    it('every entry the help names is one the server takes', () => {
        const named = EXCLUSIONS_HELP.flatMap(h => [...h.entry.matchAll(/Namespace is exactly `([^`]+)`(?:, and namespace begins with `([^`]+)`)?/gi)])
        expect(named).toHaveLength(4)
        for (const [, exact, prefix] of named) {
            expect(entryRefusal(entry(exact))).toBeNull()
            if (prefix) expect(entryRefusal(entry(prefix, 0, { match: 'PREFIX' }))).toBeNull()
        }
    })
})

describe('the numbers', () => {
    it.each([
        [0, 40, 'Matches none of the 40 packages of this organization. Check the field and the spelling, or no such package has been uploaded yet.', true],
        [3, 40, 'Matches 3 of 40 packages.', false],
        [null, null, 'Not counted.', false]
    ])('an entry with %s of %s', (matches, packages, text, isWarning) => {
        expect(matchesText(matches, packages)).toEqual({ text, isWarning })
    })

    it('nothing for an organization without packages', () => expect(matchesText(0, 0)).toBeNull())

    it('below the list, when it covers any', () => {
        expect(coveredText(view('APPLIED'))).toBe('The list covers 3 of the 40 packages of this organization.')
        expect(coveredText(view('APPLIED', [entry('@acme', 0)], { coveredCount: 0 }))).toBeNull()
        expect(coveredText(view('APPLIED', [entry('@acme', null)], { packageCount: null, coveredCount: null }))).toBeNull()
    })

    it('belong to the entry as the server reads it, and not to one that was typed since', () => {
        expect(matchCountIn(view('APPLIED'), entry(' @ACME '))).toBe(3)
        expect(matchCountIn(view('APPLIED'), entry('@acme', 0, { match: 'PREFIX' }))).toBeUndefined()
        expect(isSameList(view('APPLIED'), [entry('@Acme'), entry('@acme')])).toBe(true)
        expect(isSameList(view('APPLIED'), [entry('@acme'), entry('@beta')])).toBe(false)
    })
})

const EFFECTS = 'After an entry is added, a finding that only Trivy reports for a covered package is no longer shown, and a release it held back can '
    + 'pass. After an entry is removed, such findings come back as new: rules run again and notifications can be sent. What was sent before an entry '
    + 'existed stays sent.'

describe('the confirmation of a save', () => {
    it('the number covered, the entries that match none, and what follows', () => {
        const preview = view('APPLIED', [entry('@acme'), entry('com.acme.', 0, { match: 'PREFIX' }), entry('widget', 0, { field: 'NAME' })])
        expect(saveExclusionsText(preview, true)).toBe('The list covers 3 of the 40 packages of this organization.\n\n'
            + 'Matches none of the 40 packages of this organization: namespace beginning with "com.acme."; name "widget". Check the field and the '
            + 'spelling, or no such package has been uploaded yet.\n\n' + EFFECTS)
    })

    it('an emptied list, and one that was not counted', () => {
        expect(saveExclusionsText(view('APPLIED', []), true)).toBe('The list will have no entries.\n\n' + EFFECTS)
        expect(saveExclusionsText(view('APPLIED', [entry('@acme', null)], { packageCount: null, coveredCount: null }), true))
            .toBe('It was not counted how many packages of this organization the list covers.\n\n' + EFFECTS)
    })

    it('on a shared instance: that nothing is applied, and none of what would follow', () => {
        expect(saveExclusionsText(view('SHARED'), true)).toBe(ON_SHARED + STILL_SENT + OWN_NEEDED + KEPT
            + '\n\nThe list covers 3 of the 40 packages of this organization.')
    })
})

describe('the entry a refusal is about', () => {
    const NAMESPACE_SLASH = 'A namespace is typed without the slash at its end: @acme, not @acme/.'
    const NAME_SCOPE = 'A name has no slash and no scope. For @acme/widget enter the namespace @acme, or the name widget.'
    it.each<[string, Partial<PackageExclusion>, string | null]>([
        ['  ', {}, 'An entry needs a value.'],
        ['a'.repeat(256), {}, 'An entry is at most 255 characters long.'],
        ['a'.repeat(255), {}, null],
        ['acme*', {}, 'An entry may hold letters, digits and @ . _ ~ + / - only.'],
        ['/acme', {}, 'An entry does not begin with a slash.'],
        ['@acme/', {}, NAMESPACE_SLASH],
        ['@acme/', { match: 'PREFIX' }, NAMESPACE_SLASH],
        ['git.acme.example/', {}, NAMESPACE_SLASH],
        ['git.acme.example/', { match: 'PREFIX' }, null],
        ['@acme/widget', { field: 'NAME' }, NAME_SCOPE],
        ['@acme', { field: 'NAME' }, NAME_SCOPE],
        ['ac', { match: 'PREFIX' }, 'A prefix needs at least 3 characters.'],
        ['ac', {}, null],
        [' @acme ', {}, null]
    ])('%s %o', (value, more, text) => expect(entryRefusal(entry(value, 0, more))).toBe(text))
})

describe('what the question before the move says of the list', () => {
    const useless = entry('@beta', 0)
    const wait = ' not yet in effect on the internal Dependency-Track. Wait until that block reads applied before you switch.'

    it('nothing when it could not be read, nor without an assignment', () => {
        expect(exclusionsAtMoveText(undefined)).toBe('')
        expect(exclusionsAtMoveText(view('NOT_ASSIGNED'))).toBe('')
    })

    it('a shared instance goes before everything else', () => {
        const text = 'This organization is on a shared internal Dependency-Track: package exclusions are not applied there, so this holds for all its packages.'
        expect(exclusionsAtMoveText(view('SHARED'))).toBe(text)
        expect(exclusionsAtMoveText(view('SHARED', []))).toBe(text)
        expect(exclusionsAtMoveText(view('SHARED', [useless]))).toBe(text)
    })

    it('no entry, in any other state', () => {
        const text = 'This organization has no package exclusions. Enter the namespaces and names of your private packages under Package exclusions '
            + 'before you switch.'
        expect(exclusionsAtMoveText(view('APPLIED', []))).toBe(text)
        expect(exclusionsAtMoveText(view('WAITING', []))).toBe(text)
    })

    it('entries that match nothing, before the state is told', () => {
        const text = exclusionsAtMoveText(view('APPLIED', [entry('@acme'), useless, entry('x', 0)], { packageCount: 5 }))
        expect(text).toBe('2 of the 3 entries under Package exclusions match none of this organization\'s 5 packages and keep nothing back, unless '
            + 'such packages have not been uploaded yet. Check them under Package exclusions before you switch.')
        expect(text).not.toContain('left out')
        expect(exclusionsAtMoveText(view('WAITING', [useless]))).toBe('The entry under Package exclusions matches none of this organization\'s 40 '
            + 'packages and keeps nothing back, unless such packages have not been uploaded yet. Check it under Package exclusions before you switch.')
    })

    it.each<PackageExclusionDtrackState>(['WAITING', 'IDENTIFYING', 'IDENTIFY_LATE'])('%s: to wait', state => {
        expect(exclusionsAtMoveText(view(state, [entry('@acme'), entry('x')]))).toBe('The 2 entries under Package exclusions are' + wait)
        expect(exclusionsAtMoveText(view(state))).toBe('The entry under Package exclusions is' + wait)
    })

    it('APPLIED: with the numbers of now, and without them when there are none', () => {
        const two = [entry('@acme'), entry('x')]
        const text = 'Packages whose package URL matches one of the 2 entries under Package exclusions are left out of both.'
        expect(exclusionsAtMoveText(view('APPLIED', two))).toBe(text + ' They are 3 of this organization\'s 40 packages now.')
        expect(exclusionsAtMoveText(view('APPLIED', [entry('@acme', 0), entry('x', 0)], { packageCount: 0, coveredCount: 0 }))).toBe(text)
        expect(exclusionsAtMoveText(view('APPLIED', [entry('@acme', null), entry('x', null)], { packageCount: null, coveredCount: null }))).toBe(text)
    })
})
