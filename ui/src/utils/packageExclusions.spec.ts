import { describe, expect, it } from 'vitest'
import { formatTime } from './licensePolicy'
import {
    EXCLUSIONS_HELP, coveredText, entryRefusal, exclusionsAtMoveText, exclusionsIntro, exclusionsNotes, exclusionsStateText, isSameList,
    matchCountIn, matchesText, nameEntryEffect, proposalText, proposalsNotAppliedText, saveExclusionsText, type PackageExclusion, type PackageExclusionDtrackState, type PackageExclusions
} from './packageExclusions'

// Whole texts, written out here: an administrator decides by them what leaves the installation.

const AT = '2026-12-01T10:00:00Z'
const entry = (value: string, matchCount: number | null = 3, more: Partial<PackageExclusion> = {}): PackageExclusion =>
    ({ field: 'NAMESPACE', match: 'EXACT', value, effects: ['NO_OUTSIDE_LOOKUP'], matchCount, ...more })
const view = (dependencyTrackState: PackageExclusionDtrackState, exclusions = [entry('@acme')], more: Partial<PackageExclusions> = {}): PackageExclusions =>
    ({ exclusions, revision: 'r', dependencyTrackState, dependencyTrackAppliedAt: dependencyTrackState === 'APPLIED' ? AT : null, packageCount: 40, coveredCount: exclusions.length ? 3 : 0, ...more })

const ONCE_ASSIGNED = ' When one is assigned and this organization is alone on it, they are put on it before anything of this organization is uploaded there.'
const NOT_ASSIGNED = 'No internal Dependency-Track is assigned to this organization. The entries by namespace or name are kept.' + ONCE_ASSIGNED
const NOT_ASSIGNED_EMPTY = 'No internal Dependency-Track is assigned to this organization. Entries by namespace or name can be made now and are kept.' + ONCE_ASSIGNED
const ON_SHARED = 'Entries by namespace or name are not applied: this organization is on a shared internal Dependency-Track, and Dependency-Track keeps one '
    + 'set of patterns for all organizations on it. '
const STILL_SENT = 'The names of all packages of this organization are still sent to public package registries and, if a Trivy server is configured, to that '
    + 'server. '
const SENT_LATER = 'Once this organization uses it, the names of all its packages are sent to public package registries and, if a Trivy server is '
    + 'configured, to that server. '
const OWN_NEEDED = 'For these entries to be applied, this organization needs an internal Dependency-Track of its own: ask a global administrator. '
const KEPT = 'The entries are kept.'
const DOES_NOTHING = 'An entry by namespace or name made here is kept and does nothing there.'
const IDENTIFYING = 'The list of entries by namespace or name is on the internal Dependency-Track. Packages uploaded earlier are being marked. Until that is '
    + 'done, newly listed ones can still be sent to Trivy, and ones taken off the list are still not checked by Trivy.'
const IDENTIFY_LATE = 'The list of entries by namespace or name is on the internal Dependency-Track, but marking the packages uploaded earlier does not succeed. '
    + 'Newly listed ones are still sent to Trivy, and ones taken off the list are still not checked by Trivy. A global administrator sees the reason in '
    + 'System Settings.'
const NOT_YET = 'The entries by namespace or name are not yet in effect on the internal Dependency-Track assigned to this organization.'
const NOT_YET_EMPTY = 'No entries by namespace or name; the internal Dependency-Track assigned to this organization is not in line with that yet.'
const APPLIED = `The entries by namespace or name are applied on the internal Dependency-Track. Its packages were last marked by them ${formatTime(AT)}.`

describe('how far the list is on the internal Dependency-Track', () => {
    it.each<[PackageExclusionDtrackState, string, string]>([
        ['NOT_ASSIGNED', NOT_ASSIGNED, NOT_ASSIGNED_EMPTY],
        ['SHARED', ON_SHARED + STILL_SENT + OWN_NEEDED + KEPT, ON_SHARED + STILL_SENT + OWN_NEEDED + DOES_NOTHING],
        ['WAITING', 'The entries by namespace or name are not yet on the internal Dependency-Track. Uploads of this organization wait until they are, '
            + 'SBOM checks in pipelines are refused, and releases with new packages read "scan pending" until then. If this lasts longer than five '
            + 'minutes, a global administrator sees the reason in System Settings.',
        'No entries by namespace or name; the internal Dependency-Track is not in line with that yet. If it still holds other package exclusions, uploads of this '
            + 'organization wait, and SBOM checks are refused, until they are removed.'],
        ['IDENTIFYING', IDENTIFYING, IDENTIFYING],
        ['IDENTIFY_LATE', IDENTIFY_LATE, IDENTIFY_LATE],
        ['APPLIED', APPLIED, 'No entries by namespace or name.']
    ])('%s, for an organization that uses it: with entries and with an empty list', (state, withEntries, empty) => {
        expect(exclusionsStateText(view(state), true)).toBe(withEntries)
        expect(exclusionsStateText(view(state, []), true)).toBe(empty)
    })

    it.each<[PackageExclusionDtrackState, string, string]>([
        ['NOT_ASSIGNED', NOT_ASSIGNED, NOT_ASSIGNED_EMPTY],
        ['SHARED', ON_SHARED + SENT_LATER + OWN_NEEDED + KEPT, ON_SHARED + SENT_LATER + OWN_NEEDED + DOES_NOTHING],
        ['WAITING', NOT_YET, NOT_YET_EMPTY],
        ['IDENTIFYING', NOT_YET, NOT_YET_EMPTY],
        ['IDENTIFY_LATE', NOT_YET, NOT_YET_EMPTY],
        ['APPLIED', APPLIED, 'No entries by namespace or name.']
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
            + 'registries about a package that an entry by namespace or name matches, and does not send it to Trivy.')
        expect(exclusionsIntro('SHARED')).toBeNull()
    })

    const COST = 'package that an entry by namespace or name matches is checked only against the Dependency-Track\'s own vulnerability data. Findings that only '
        + 'Trivy reports for it are no longer shown. This holds for a namespace entry as for a name entry, and for a public package that an entry matches. '
        + 'Enter private packages only. The license list still applies.'
    const COMPARED = 'An entry by namespace or name is compared with the namespace or the name of the package URL, exactly or as a prefix, without regard to '
        + 'case and whatever the package type. A group or a name that only the SBOM states is not read.'
    const HERE_ONLY = 'An entry by namespace or name acts on the internal Dependency-Track only. It does not stop enrichment or registry hash lookups.'
    const AGE = 'Dependency-Track does not look up the latest version or the publication date of a package that an entry by namespace or name matches: the '
        + 'latest version shown stays at the last one known, and a package rule on the age of a package has no date for one that was covered from the start.'
    const AGAIN = 'very change of the entries by namespace or name has all packages of this organization analyzed again on the internal Dependency-Track.'

    it('what an entry costs, what it is compared with, where it acts, and what a change does', () => {
        expect(exclusionsNotes('APPLIED', true)).toEqual(['A ' + COST, COMPARED, HERE_ONLY, AGE, 'E' + AGAIN])
    })

    it.each<PackageExclusionDtrackState>(['SHARED', 'NOT_ASSIGNED'])('%s: what holds only where the list is applied says so', state => {
        const where = 'Where the list is applied: '
        expect(exclusionsNotes(state, true)).toEqual([where + 'a ' + COST, COMPARED, HERE_ONLY, where + AGE, where + 'e' + AGAIN])
    })

    it('without entries by package URL: that the other places have patterns of their own', () => {
        expect(exclusionsNotes('APPLIED', false)[2]).toBe('This list acts on the internal Dependency-Track only. It does not change BEAR enrichment or registry '
            + 'hash lookups, which have their own skip patterns. Both send package names outside this installation when they are turned on. The list does '
            + 'nothing on a Dependency-Track of your own.')
    })

    it('where an entry acts', () => {
        expect(nameEntryEffect('APPLIED')).toBe('Internal Dependency-Track: not looked up outside')
        expect(nameEntryEffect('SHARED')).toBe('Internal Dependency-Track: not applied on a shared one')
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
        expect(coveredText(view('APPLIED'))).toBe('The entries by namespace or name cover 3 of the 40 packages of this organization.')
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

const COVERED = 'The entries by namespace or name cover 3 of the 40 packages of this organization.'
const EFFECTS = 'fter an entry by namespace or name is added, a finding that only Trivy reports for a covered package is no longer shown, and a release it held '
    + 'back can pass. After one is removed, such findings come back as new: rules run again and notifications can be sent. What was sent before an entry '
    + 'existed stays sent.'
const LATER = 'Once the list is applied on an internal Dependency-Track: a' + EFFECTS
const REMOVAL = 'The internal Dependency-Track can then ask public package registries about the packages that are no longer covered by name and, if a Trivy '
    + 'server is configured, send them to it. This cannot be undone.'

describe('the confirmation of a save', () => {
    const before = view('APPLIED')

    it('the number covered, the entries that match none, and what follows', () => {
        const preview = view('APPLIED', [entry('@acme'), entry('com.acme.', 0, { match: 'PREFIX' }), entry('widget', 0, { field: 'NAME' })])
        expect(saveExclusionsText(before, preview, true)).toBe(COVERED + '\n\n'
            + 'Matches none of the 40 packages of this organization: namespace beginning with "com.acme."; name "widget". Check the field and the '
            + 'spelling, or no such package has been uploaded yet.\n\nA' + EFFECTS)
    })

    it('an emptied list: what was removed, and where its packages can then be sent', () => {
        expect(saveExclusionsText(before, view('APPLIED', []), true)).toBe('The list will have no entries by namespace or name.\n\n'
            + 'Removed: namespace "@acme".\n\nA' + EFFECTS + '\n\n' + REMOVAL)
    })

    it('an entry written in another case is not a removed one', () => {
        expect(saveExclusionsText(before, view('APPLIED', [entry('@ACME')]), true)).toBe(COVERED + '\n\nA' + EFFECTS)
    })

    it('packages that were not counted', () => {
        expect(saveExclusionsText(before, view('APPLIED', [entry('@acme', null)], { packageCount: null, coveredCount: null }), true))
            .toBe('It was not counted how many packages of this organization the entries by namespace or name cover.\n\nA' + EFFECTS)
    })

    it('where the list is not applied yet: what follows is said of then', () => {
        expect(saveExclusionsText(before, view('NOT_ASSIGNED'), true)).toBe(COVERED + '\n\n' + LATER)
        expect(saveExclusionsText(before, view('APPLIED'), false)).toBe(COVERED + '\n\n' + LATER)
    })

    it('on a shared instance: that nothing is applied, and none of what would follow', () => {
        expect(saveExclusionsText(before, view('SHARED', [entry('@beta')]), true)).toBe(ON_SHARED + STILL_SENT + OWN_NEEDED + KEPT
            + '\n\n' + COVERED + '\n\nRemoved: namespace "@acme".')
    })
})

describe('a proposal', () => {
    const proposal = { field: 'NAMESPACE' as const, match: 'EXACT' as const, value: '@acme', ownCount: 2, components: [], matchCount: 7 }

    it('says who names it and how many packages it matches, and of a name that it is wide', () => {
        expect(proposalText(proposal)).toBe('Named by 2 of your components and products, matches 7 of your packages.')
        expect(proposalText({ ...proposal, field: 'NAME' })).toBe('Named by 2 of your components and products, matches 7 of your packages. This covers the '
            + 'name in every namespace and package type.')
    })

    it('does nothing yet where the list is not applied', () => {
        const text = 'The list is not applied for this organization now: an entry you add is kept and does nothing until it is.'
        expect(proposalsNotAppliedText('APPLIED', true)).toBeNull()
        expect(proposalsNotAppliedText('WAITING', true)).toBeNull()
        for (const [state, uses] of [['SHARED', true], ['NOT_ASSIGNED', true], ['APPLIED', false]] as const) expect(proposalsNotAppliedText(state, uses)).toBe(text)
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
        const text = 'This organization has no entries by namespace or name under Package exclusions. Enter the namespaces and names of your private '
            + 'packages there before you switch.'
        expect(exclusionsAtMoveText(view('APPLIED', []))).toBe(text)
        expect(exclusionsAtMoveText(view('WAITING', []))).toBe(text)
    })

    it('entries that match nothing, before the state is told', () => {
        const text = exclusionsAtMoveText(view('APPLIED', [entry('@acme'), useless, entry('x', 0)], { packageCount: 5 }))
        expect(text).toBe('2 of the 3 entries by namespace or name under Package exclusions match none of this organization\'s 5 packages and keep nothing back, unless '
            + 'such packages have not been uploaded yet. Check them under Package exclusions before you switch.')
        expect(text).not.toContain('left out')
        expect(exclusionsAtMoveText(view('WAITING', [useless]))).toBe('The entry by namespace or name under Package exclusions matches none of this organization\'s 40 '
            + 'packages and keeps nothing back, unless such packages have not been uploaded yet. Check it under Package exclusions before you switch.')
    })

    it.each<PackageExclusionDtrackState>(['WAITING', 'IDENTIFYING', 'IDENTIFY_LATE'])('%s: to wait', state => {
        expect(exclusionsAtMoveText(view(state, [entry('@acme'), entry('x')]))).toBe('The 2 entries by namespace or name under Package exclusions are' + wait)
        expect(exclusionsAtMoveText(view(state))).toBe('The entry by namespace or name under Package exclusions is' + wait)
    })

    it('APPLIED: with the numbers of now, and without them when there are none', () => {
        const two = [entry('@acme'), entry('x')]
        const text = 'Packages whose package URL matches one of the 2 entries by namespace or name under Package exclusions are left out of both.'
        expect(exclusionsAtMoveText(view('APPLIED', two))).toBe(text + ' They are 3 of this organization\'s 40 packages now.')
        expect(exclusionsAtMoveText(view('APPLIED', [entry('@acme', 0), entry('x', 0)], { packageCount: 0, coveredCount: 0 }))).toBe(text)
        expect(exclusionsAtMoveText(view('APPLIED', [entry('@acme', null), entry('x', null)], { packageCount: null, coveredCount: null }))).toBe(text)
    })
})
