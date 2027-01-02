import { describe, expect, it } from 'vitest'
import {
    effectsOffered, isEffectOpen, isUnknownSave, patternIn, patternInputs, patternMatchesTexts, patternNotes, patternRefusal, patternStateTexts, patternText,
    patternWarnings, savePatternsText, type PackagePattern, type PackagePatternEffect, type PackagePatterns
} from './packagePatterns'

// Whole texts, written out here: an administrator decides by them what leaves the installation and what is no longer reported.

const ENRICHMENT = 'NO_ENRICHMENT_LOOKUP' as const
const HASHES = 'NO_REGISTRY_HASH_LOOKUP' as const
const LICENSES = 'NO_LICENSE_VIOLATION' as const
type Counts = Partial<Record<PackagePatternEffect, number | null>>
const pattern = (kind: 'SUBSTRING' | 'REGEX', value: string, counts: Counts, more: Partial<PackagePattern> = {}): PackagePattern => ({
    kind, value, effects: Object.keys(counts) as PackagePatternEffect[], matchesEverything: false, missingScopeSpelling: null,
    matchCounts: Object.entries(counts).map(([effect, matchCount]) => ({ effect: effect as PackagePatternEffect, matchCount })), ...more
})
const text = (value: string, counts: Counts = { [ENRICHMENT]: 3, [HASHES]: 4 }, more = {}) => pattern('SUBSTRING', value, counts, more)
const regex = (value: string, count: number | null = 2, more = {}) => pattern('REGEX', value, { [LICENSES]: count }, more)
const view = (patterns: PackagePattern[], more: Partial<PackagePatterns> = {}): PackagePatterns =>
    ({ patterns, revision: 'r', enrichment: 'READY', registryHashesOn: true, packageCount: 40, ...more })

const STORED = 'in the package URLs ReARM has stored.'
const QUALIFIERS = 'ReARM stores package URLs without most qualifiers, such as repository_url: an entry on one of them can act although it matches none here.'

describe('what an entry can act on', () => {
    it('by its comparison, and registry hashes only where they are offered', () => {
        expect(effectsOffered('SUBSTRING', true)).toEqual([ENRICHMENT, HASHES])
        expect(effectsOffered('SUBSTRING', false)).toEqual([ENRICHMENT])
        expect(effectsOffered('REGEX', true)).toEqual([LICENSES])
    })

    it('enrichment only while there is a connection that could be read', () => {
        expect((['READY', 'NOT_SET_UP', 'NOT_READ'] as const).map(e => isEffectOpen(ENRICHMENT, e))).toEqual([true, false, false])
        expect(isEffectOpen(HASHES, 'NOT_SET_UP')).toBe(true)
        expect(isEffectOpen(LICENSES, 'NOT_READ')).toBe(true)
    })
})

describe('what is sent, and what is the same entry', () => {
    it('a text without the spaces around it, a regular expression to the character, the places in one order', () => {
        expect(patternInputs([{ kind: 'SUBSTRING', value: ' @acme/ ', effects: [HASHES, ENRICHMENT] }, { kind: 'REGEX', value: 'pkg:npm/a.* ', effects: [LICENSES] }])).toEqual([
            { kind: 'SUBSTRING', value: '@acme/', effects: [ENRICHMENT, HASHES] }, { kind: 'REGEX', value: 'pkg:npm/a.* ', effects: [LICENSES] }])
    })

    it('two regular expressions, or two texts, that differ in case are two entries', () => {
        const list = view([text('@Acme/'), regex('pkg:npm/\\d+', 1), regex('pkg:npm/\\D+', 30)])
        expect(patternIn(list, regex('pkg:npm/\\D+'))!.matchCounts[0].matchCount).toBe(30)
        expect(patternIn(list, text('@acme/'))).toBeUndefined()
        expect(patternIn(list, text(' @Acme/ '))).toBeDefined()
        expect(patternIn(list, regex('pkg:npm/\\d+ '))).toBeUndefined()
        expect(patternIn(list, pattern('REGEX', '@Acme/', {}))).toBeUndefined()
    })

    it('in words', () => {
        expect(patternText(text('@acme/'))).toBe('package URL contains "@acme/"')
        expect(patternText(regex('.*'))).toBe('package URL matches the regular expression ".*"')
    })
})

describe('what the part says', () => {
    it('nothing while everything is there', () => expect(patternStateTexts(view([]), true)).toEqual([]))

    it('what is missing for an entry to act', () => {
        expect(patternStateTexts(view([], { enrichment: 'NOT_SET_UP', registryHashesOn: false }), true)).toEqual([
            'Enrichment is not set up for this organization. An entry cannot act on it. The skip patterns for enrichment are entered together with the connection, in '
                + 'the dialog of the BEAR integration.',
            'Registry hash lookups are off for this organization. An entry for them is kept and acts when they are on.'])
        expect(patternStateTexts(view([], { enrichment: 'NOT_READ', registryHashesOn: false }), false)).toEqual([
            'The enrichment skip patterns could not be read. They are not shown here and are not changed by a save.'])
    })

    it('how it is compared: with the two spellings of an npm scope, and without registry hashes where there are none', () => {
        const [withHashes, regular] = patternNotes(true)
        expect(withHashes).toBe('Enrichment compares with the package URL as the SBOM writes it. Registry hash lookups also compare with the decoded package URL. For an npm '
            + 'scope, `@acme/` stops registry hash lookups for both spellings and enrichment only where the SBOM writes `@`; add `%40acme/` for the other.')
        expect(regular).toBe('A regular expression must match the whole package URL. It hides license violations only; security and operational violations have ignore '
            + 'patterns of their own in the organization settings. Write `@` where ReARM shows `%40`, and in a name or a version `%3A` for `:` and `%2B` for `+`.')
        expect(patternNotes(false)).toEqual(['Enrichment compares with the package URL as the SBOM writes it. For an npm scope, `@acme/` stops enrichment only where the '
            + 'SBOM writes `@`; add `%40acme/` for the other.', regular])
    })
})

describe('the numbers beside an entry', () => {
    it('one for each place it acts on', () => {
        const list = view([text('@acme/'), regex('pkg:.*', 1)])
        expect(patternMatchesTexts(list, list.patterns[0])).toEqual([`Enrichment: matches 3 of 40 packages ${STORED}`, `Registry hashes: matches 4 of 40 packages ${STORED}`])
        expect(patternMatchesTexts(list, list.patterns[1])).toEqual([`License violations: matches 1 of 40 packages ${STORED}`])
    })

    it('none is not a warning: what is stored is shorter than what an SBOM writes', () => {
        const list = view([text('repository_url=x', { [ENRICHMENT]: 0 })])
        expect(patternMatchesTexts(list, list.patterns[0])).toEqual([`Enrichment: matches none of the 40 packages ${STORED}`, QUALIFIERS])
        expect(patternWarnings(list, list.patterns[0])).toEqual([])
    })

    it('not counted is not none, for the whole list and for one entry', () => {
        const all = view([text('@acme/', { [ENRICHMENT]: null })], { packageCount: null })
        expect(patternMatchesTexts(all, all.patterns[0])).toEqual(['Not counted.'])
        const one = view([regex('(a+)+', null)])
        expect(patternMatchesTexts(one, one.patterns[0])).toEqual(['License violations: Not counted.'])
    })

    it('nothing without packages, for an entry typed since, and for a place switched on since', () => {
        expect(patternMatchesTexts(view([text('@acme/')], { packageCount: 0 }), text('@acme/'))).toEqual([])
        expect(patternMatchesTexts(view([text('@acme/')]), text('@acm'))).toEqual([])
        expect(patternMatchesTexts(view([text('@acme/', { [HASHES]: 4 })]), text('@acme/'))).toEqual([`Registry hashes: matches 4 of 40 packages ${STORED}`])
    })
})

describe('the warnings beside an entry', () => {
    it('an entry that matches any package URL, also where nothing was counted', () => {
        const list = view([text('pkg:', { [ENRICHMENT]: null, [HASHES]: null }, { matchesEverything: true }), regex('.*', null, { matchesEverything: true })], { packageCount: null })
        expect(patternWarnings(list, list.patterns[0])).toEqual(['This entry matches every package. It can stop all enrichment and stop all registry hash lookups.'])
        expect(patternWarnings(list, list.patterns[1])).toEqual(['This entry matches every package. It can hide all license violations.'])
    })

    it('an entry that matches all packages there are, for the places where it does', () => {
        const all = view([text('pkg:npm/', { [ENRICHMENT]: 39, [HASHES]: 40 })])
        expect(patternWarnings(all, all.patterns[0])).toEqual(['This entry matches all 40 packages of this organization. It can stop all registry hash lookups.'])
        const only = view([regex('pkg:npm/a', 1)], { packageCount: 1 })
        expect(patternWarnings(only, only.patterns[0])).toEqual(['This entry matches the only package of this organization. It can hide all license violations.'])
        const nothing = view([regex('pkg:npm/a', 0)], { packageCount: 0 })
        expect(patternWarnings(nothing, nothing.patterns[0])).toEqual([])
    })

    it('a scope in one spelling only, while the entry acts on enrichment', () => {
        const list = view([text('@acme/', { [ENRICHMENT]: 3, [HASHES]: 3 }, { missingScopeSpelling: '%40acme/' })])
        expect(patternWarnings(list, list.patterns[0])).toEqual(['Where an SBOM writes "%40acme/" instead, as it can for an npm scope, this entry does not stop enrichment. '
            + 'Add an entry "%40acme/" for that.'])
        expect(patternWarnings(list, { ...list.patterns[0], effects: [HASHES] })).toEqual([])
    })
})

const COUNTED = 'The packages are counted by the package URLs ReARM has stored.'
const ENRICHMENT_WHEN = 'Enrichment: the change holds from the next SBOM on. An SBOM whose enrichment has begun is finished with the old patterns.'
const ENRICHMENT_ADDED = ' What was sent before stays sent, and licenses filled in before stay.'
const ENRICHMENT_REMOVED = ' SBOMs enriched in the meantime keep their gaps until somebody has them enriched again.'
const HASHES_ADDED = ' a package that already waits for its lookup can still be asked for after the save. What was sent before stays sent. Hashes found earlier for a package '
    + 'that matches are left out of the SBOMs ReARM serves from then on.'
const HASHES_REMOVED = ' packages that are no longer held back can be looked up with the next release SBOM, or when somebody starts a lookup.'
const LICENSES_WHEN = 'License violations: the change shows when ReARM next reads the results from Dependency-Track. Until then the violations stay as they are.'

describe('the confirmation of a save', () => {
    it('a new entry: where it acts, its numbers, and from when', () => {
        expect(savePatternsText(view([]), view([text('@acme/')])).split('\n\n')).toEqual([
            'New: package URL contains "@acme/". It acts on enrichment (matches 3 of 40 packages) and registry hash lookups (matches 4 of 40 packages).',
            COUNTED, ENRICHMENT_WHEN + ENRICHMENT_ADDED, 'Registry hashes:' + HASHES_ADDED])
    })

    it('a new regular expression that matches everything is warned of', () => {
        expect(savePatternsText(view([]), view([regex('.*', 40, { matchesEverything: true })])).split('\n\n')).toEqual([
            'New: package URL matches the regular expression ".*". It acts on the report of license violations (matches 40 of 40 packages). Warning: This entry matches every '
                + 'package. It can hide all license violations.', COUNTED, LICENSES_WHEN])
    })

    it('a removed entry: what is sent again, and that it cannot be undone', () => {
        expect(savePatternsText(view([text('@acme/'), text('@beta/')]), view([text('@beta/')])).split('\n\n')).toEqual([
            'Removed: package URL contains "@acme/". It acted on enrichment and registry hash lookups.',
            'The names of the packages that are no longer held back can then be sent to the enrichment service and to public package registries. This cannot be undone.',
            ENRICHMENT_WHEN + ENRICHMENT_REMOVED, 'Registry hashes:' + HASHES_REMOVED])
    })

    it('a place taken from an entry that stays says the same of that place, and one while the lookups are off says when', () => {
        expect(savePatternsText(view([text('@acme/')]), view([text('@acme/', { [ENRICHMENT]: 3 })], { registryHashesOn: false })).split('\n\n')).toEqual([
            'Changed: package URL contains "@acme/". It acts on enrichment (matches 3 of 40 packages). It no longer acts on registry hash lookups.', COUNTED,
            'The names of the packages that are no longer held back can then be sent to public package registries, once registry hash lookups are on. This cannot be undone.',
            'Registry hashes:' + HASHES_REMOVED])
    })

    it('a text moved from one place to another says both of each', () => {
        const paragraphs = savePatternsText(view([text('@a/', { [HASHES]: 1 })]), view([text('@b/', { [HASHES]: 1 })])).split('\n\n')
        expect(paragraphs.at(-1)).toBe('Registry hashes:' + HASHES_ADDED + HASHES_REMOVED.replace(' packages', ' Packages'))
    })

    it('a removed regular expression reveals violations and sends nothing', () => {
        expect(savePatternsText(view([regex('a')]), view([])).split('\n\n')).toEqual([
            'Removed: package URL matches the regular expression "a". It acted on the report of license violations.',
            'License violations that are no longer hidden are reported again.', LICENSES_WHEN])
    })

    it('a text that was changed is one removed and one new; an entry as it was is not named', () => {
        const paragraphs = savePatternsText(view([text('@keep/'), regex('a')]), view([text('@keep/'), regex('b', 0)])).split('\n\n')
        expect(paragraphs.slice(0, 3)).toEqual(['New: package URL matches the regular expression "b". It acts on the report of license violations (matches none of the 40 packages).',
            'Removed: package URL matches the regular expression "a". It acted on the report of license violations.', `${COUNTED} ${QUALIFIERS}`])
        expect(paragraphs.join()).not.toContain('@keep/')
    })

    it('packages that were not counted, and an organization without any', () => {
        const not = savePatternsText(view([]), view([text('@acme/', { [HASHES]: null })], { packageCount: null })).split('\n\n')
        expect(not.slice(0, 2)).toEqual(['New: package URL contains "@acme/". It acts on registry hash lookups.',
            'It was not counted how many packages of this organization the entries match.'])
        expect(savePatternsText(view([]), view([text('@acme/', { [HASHES]: 0 })], { packageCount: 0 }))).not.toContain('counted')
    })
})

describe('a refusal', () => {
    it('is about the entry at that place of the list that was sent', () => {
        expect(patternRefusal('Entry 2: The pattern is not valid: Dangling meta character \'*\'\nat 0')).toEqual({ index: 1,
            text: 'The pattern is not valid: Dangling meta character \'*\'\nat 0' })
        expect(patternRefusal('The package exclusions changed since this page was opened. Reload the page.')).toBeNull()
    })

    it('can leave open what is stored', () => {
        expect(isUnknownSave('It is not known whether the enrichment skip patterns were saved. Nothing else was saved. Reload the page.')).toBe(true)
        expect(isUnknownSave('Nothing was saved.')).toBe(false)
    })
})
