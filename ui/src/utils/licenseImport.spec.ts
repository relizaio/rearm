import { describe, expect, it } from 'vitest'
import { NOT_A_LICENSE_FILE, importSummary, licenseKey, mergeLicenseFile, newlyAllowedIn, parseLicenseFile } from './licenseImport'
import type { LicenseDisposition, LicenseEntryKind, LicensePolicyContent } from './licensePolicy'

// Which files are a license list, and what one does to the draft of the editor.

const entry = (value: string, disposition: LicenseDisposition = 'DENIED', kind: LicenseEntryKind = 'SPDX') => ({ kind, value, disposition })
const list = (entries: any, unlistedLicenses: any = 'IGNORE') => ({ unlistedLicenses, entries })
const CATALOGUE = ['AGPL-3.0-only', 'GPL-3.0-only', 'MIT', 'SSPL-1.0']
const EMPTY: LicensePolicyContent = { status: 'INACTIVE', unlistedLicenses: 'IGNORE', entries: [] }
/** enforced, and everything but MIT is reported */
const ONLY_MIT: LicensePolicyContent = { status: 'ACTIVE', unlistedLicenses: 'FLAG', entries: [entry('MIT', 'ALLOWED')] }
const merge = (draft: LicensePolicyContent, entries: any[], unlisted: any = 'IGNORE', stored: LicensePolicyContent | null = draft) =>
    mergeLicenseFile(draft, list(entries, unlisted), CATALOGUE, stored)

describe('what is a license list file', () => {
    it('the two keys, and entries with a kind, a value and a disposition', () => {
        const file = list([entry(' Acme Internal License ', 'DENIED', 'NAME'), entry('MIT', 'ALLOWED')], 'FLAG')
        expect(parseLicenseFile(JSON.stringify(file))).toEqual(list([entry('Acme Internal License', 'DENIED', 'NAME'), entry('MIT', 'ALLOWED')], 'FLAG'))
        expect(parseLicenseFile(JSON.stringify(list([])))).toEqual(list([]))
    })
    it.each([
        ['no JSON', 'MIT, GPL'], ['nothing', ''], ['null', 'null'], ['a list', '[]'],
        ['no entries', JSON.stringify({ unlistedLicenses: 'IGNORE' })], ['entries that are no list', JSON.stringify(list({}))],
        ['no rule for the others', JSON.stringify({ entries: [] })], ['an unknown rule', JSON.stringify(list([], 'REPORT'))],
        ['one more key', JSON.stringify({ ...list([]), status: 'ACTIVE' })],
        ['an unknown kind', JSON.stringify(list([entry('MIT'), { ...entry('MIT'), kind: 'GROUP' }]))],
        ['an unknown disposition', JSON.stringify(list([{ ...entry('MIT'), disposition: 'WARN' }]))],
        ['a value that is no text', JSON.stringify(list([{ ...entry('MIT'), value: 5 }]))], ['an empty value', JSON.stringify(list([entry('  ')]))],
        ['a value that is too long', JSON.stringify(list([entry('x'.repeat(256))]))], ['an entry that is null', JSON.stringify(list([null]))],
        ['an entry with one more key', JSON.stringify(list([{ ...entry('MIT'), note: 'x' }]))]
    ])('%s is none', (_name, text) => expect(parseLicenseFile(text)).toBeNull())
    it('says so in one sentence', () => expect(NOT_A_LICENSE_FILE).toBe('This is not a license list file.'))
})

describe('the merge into the draft', () => {
    it('the export of the policies of a Dependency-Track into an empty draft', () => {
        const file = [entry('Acme Internal License', 'DENIED', 'NAME'), ...['AGPL-3.0-only', 'GPL-3.0-only', 'MIT', 'SSPL-1.0'].map(v => entry(v))]
        const merged = merge(EMPTY, file)
        expect(merged.entries).toEqual(file)
        expect(importSummary(merged)).toBe('5 added as denied, 0 added as allowed, 0 already on the list, 0 conflicts set to denied, 0 taken as names.')
        expect(merged.marks).toEqual({})
    })
    it('an id takes the spelling of the catalogue, one that is not in it is a name', () => {
        const merged = merge(EMPTY, [entry('gpl-3.0-ONLY'), entry('LicenseRef-Acme')])
        expect(merged.entries).toEqual([entry('GPL-3.0-only'), entry('LicenseRef-Acme', 'DENIED', 'NAME')])
        expect(merged.takenAsNames).toBe(1)
    })
    it('a name that is an id becomes one, and is marked when it is allowed', () => {
        const merged = merge(EMPTY, [entry('mit', 'ALLOWED', 'NAME'), entry('SSPL-1.0', 'DENIED', 'NAME')])
        expect(merged.entries).toEqual([entry('MIT', 'ALLOWED'), entry('SSPL-1.0')])
        expect(merged.marks).toEqual({ 'SPDX:MIT': 'TAKEN_AS_ID' })
    })
    it('an id that the catalogue lost and the list still has stays one', () => {
        const merged = merge({ ...EMPTY, entries: [entry('Old-1.0')] }, [entry('old-1.0')])
        expect(merged.entries).toEqual([entry('Old-1.0')])
        expect(merged.alreadyListed).toBe(1)
    })
    it('a conflict is denied and marked, whichever side the list had, and the draft is left as it is', () => {
        const draft = { ...EMPTY, entries: [entry('MIT', 'ALLOWED'), entry('GPL-3.0-only'), entry('SSPL-1.0')] }
        const merged = merge(draft, [entry('MIT'), entry('GPL-3.0-only', 'ALLOWED'), entry('SSPL-1.0')])
        expect(merged.entries).toEqual([entry('MIT'), entry('GPL-3.0-only'), entry('SSPL-1.0')])
        expect(merged.marks).toEqual({ 'SPDX:MIT': 'CONFLICT', 'SPDX:GPL-3.0-only': 'CONFLICT' })
        expect(importSummary(merged)).toBe('0 added as denied, 0 added as allowed, 1 already on the list, 2 conflicts set to denied, 0 taken as names.')
        expect(draft.entries[0].disposition).toBe('ALLOWED')
    })
    it('a file that contradicts itself is denied too, and not counted as allowed', () => {
        const merged = merge(ONLY_MIT, [entry('SSPL-1.0', 'ALLOWED'), entry('sspl-1.0'), entry('SSPL-1.0', 'ALLOWED')])
        expect(merged.entries[0]).toEqual(entry('SSPL-1.0'))
        expect(merged).toMatchObject({ addedAllowed: 0, addedDenied: 0, conflicts: 1, alreadyListed: 1, newlyAllowed: 0 })
    })
    it('the rule for the others is only ever made stricter, and the status is not touched', () => {
        expect(merge(EMPTY, [], 'FLAG').unlistedLicenses).toBe('FLAG')
        expect(merge(ONLY_MIT, [], 'IGNORE').unlistedLicenses).toBe('FLAG')
        expect(merge(EMPTY, [])).not.toHaveProperty('status')
    })
    it('says when the list is too long to be saved', () => {
        const many = (n: number) => Array.from({ length: n }, (_, i) => entry(`License ${i}`, 'DENIED', 'NAME'))
        expect(importSummary(merge(EMPTY, many(2000)))).not.toContain('too long')
        expect(importSummary(merge(EMPTY, many(2001)))).toContain('The list is too long: it has 2001 entries, and a save with more than 2000 is refused.')
    })
})

describe('licenses that are reported today and allowed by the import', () => {
    const FILE = [entry('MIT', 'ALLOWED'), entry('GPL-3.0-only', 'ALLOWED')]
    it('are counted and marked where the stored list is enforced and reports the others', () => {
        const merged = merge(ONLY_MIT, FILE)
        expect(importSummary(merged)).toBe('0 added as denied, 1 added as allowed, 1 already on the list, 0 conflicts set to denied, 0 taken as names. '
            + '1 license that is reported today will be allowed.')
        expect(merged.marks).toEqual({ 'SPDX:GPL-3.0-only': 'NEWLY_ALLOWED' })
    })
    it('a name taken as an id is one of them', () => {
        expect(merge(ONLY_MIT, [entry('GPL-3.0-only', 'ALLOWED', 'NAME')])).toMatchObject({ newlyAllowed: 1, marks: { 'SPDX:GPL-3.0-only': 'NEWLY_ALLOWED' } })
    })
    it.each([
        ['none is stored', EMPTY, null], ['it is not enforced', EMPTY, { ...ONLY_MIT, status: 'INACTIVE' as const }],
        ['it ignores the others', EMPTY, { ...ONLY_MIT, unlistedLicenses: 'IGNORE' as const }],
        ['it allows them, and they were taken off the draft', EMPTY, { ...ONLY_MIT, entries: FILE }]
    ])('there are none when %s', (_name, draft, stored) => {
        const merged = merge(draft, FILE, 'IGNORE', stored)
        expect(merged).toMatchObject({ addedAllowed: 2, newlyAllowed: 0, marks: {} })
        expect(importSummary(merged)).not.toContain('reported today')
    })
    it('a save asks for those the draft still allows, and for none when the list is no longer enforced', () => {
        const { entries, marks } = merge(ONLY_MIT, [...FILE, entry('SSPL-1.0', 'ALLOWED')])
        const draft = { ...ONLY_MIT, entries }
        expect(newlyAllowedIn(draft, marks)).toBe(2)
        expect(newlyAllowedIn({ ...draft, entries: entries.map(e => e.value === 'MIT' ? e : { ...e, disposition: 'DENIED' as const }) }, marks)).toBe(0)
        expect(newlyAllowedIn({ ...draft, status: 'INACTIVE' }, marks)).toBe(0)
        expect(newlyAllowedIn(ONLY_MIT, marks)).toBe(0)
        expect(licenseKey(entry('MIT'))).toBe('SPDX:MIT')
    })
})
