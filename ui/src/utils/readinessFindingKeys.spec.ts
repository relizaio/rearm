import { describe, it, expect } from 'vitest'
import { findingKeyMatches, findingKeysLine, parseFindingKey, unmatchedFindingKeys } from './readinessFindingKeys'

/** FDAW-169 T-12: the item keys of a readiness row (`<vulnId>|<purl>|<group>`) as a filter on the findings list. */
describe('findingKeyMatches', () => {
    const row = (id: string, purl: string | null | undefined) => ({ id, purl })

    it('a key with a purl matches the row of that id and purl; the group part is ignored', () => {
        expect(findingKeyMatches(row('CVE-2024-0001', 'pkg:npm/vite@5.4.8'), ['CVE-2024-0001|pkg:npm/vite@5.4.8|none'])).toBe(true)
        expect(findingKeyMatches(row('CVE-2024-0001', 'pkg:npm/vite@5.4.8'), ['CVE-2024-0001|pkg:npm/vite@5.4.8|EXPLOITABLE'])).toBe(true)
    })

    it('a key with an empty purl matches a row without a purl', () => {
        expect(findingKeyMatches(row('CVE-1', null), ['CVE-1||none'])).toBe(true)
        expect(findingKeyMatches(row('CVE-1', undefined), ['CVE-1||none'])).toBe(true)
        expect(findingKeyMatches(row('CVE-1', ''), ['CVE-1||none'])).toBe(true)
        expect(findingKeyMatches(row('CVE-1', 'pkg:npm/a@1'), ['CVE-1||none'])).toBe(false)
        expect(parseFindingKey('CVE-1||none')).toEqual({ vulnId: 'CVE-1', purl: '' })
    })

    it('a purl holding @ and ? (qualifiers) is matched whole', () => {
        const purl = 'pkg:maven/org.apache/log4j-core@2.14.1?type=jar&classifier=x'
        expect(findingKeyMatches(row('CVE-2021-44228', purl), [`CVE-2021-44228|${purl}|none`])).toBe(true)
        expect(parseFindingKey(`CVE-2021-44228|${purl}|none`)).toEqual({ vulnId: 'CVE-2021-44228', purl })
    })

    it('no match on a different purl, a different id, or a malformed key', () => {
        expect(findingKeyMatches(row('CVE-1', 'pkg:npm/a@2'), ['CVE-1|pkg:npm/a@1|none'])).toBe(false)
        expect(findingKeyMatches(row('CVE-2', 'pkg:npm/a@1'), ['CVE-1|pkg:npm/a@1|none'])).toBe(false)
        expect(findingKeyMatches(row('CVE-1', 'pkg:npm/a@1'), ['CVE-1'])).toBe(false)
        expect(findingKeyMatches(row('CVE-1', 'pkg:npm/a@1'), [])).toBe(false)
        expect(parseFindingKey('CVE-1|x')).toBeNull()
    })

    it('counts the keys that match no row, and words the line', () => {
        const rows = [row('CVE-1', 'pkg:npm/a@1'), row('CVE-2', null)]
        expect(unmatchedFindingKeys(rows, ['CVE-1|pkg:npm/a@1|none', 'CVE-2||none', 'CVE-3||none'])).toBe(1)
        expect(findingKeysLine(2, 0, false)).toBe('Showing the 2 findings the readiness row names.')
        expect(findingKeysLine(3, 1, false)).toBe('Showing the 3 findings the readiness row names. 1 of them is not in this list.')
        expect(findingKeysLine(1, 0, false)).toBe('Showing the 1 finding the readiness row names.')
        expect(findingKeysLine(1, 1, false)).toBe('Showing the 1 finding the readiness row names. It is not in this list.')
        expect(findingKeysLine(3, 2, false)).toBe('Showing the 3 findings the readiness row names. 2 of them are not in this list.')
        expect(findingKeysLine(2, 1, true)).toBe('Showing the 2 findings the readiness row names. The row lists the first 100; fix these and rebuild to see the rest.'
            + ' 1 of them is not in this list.')
        expect(findingKeysLine(100, 0, true)).toBe('Showing the 100 findings the readiness row names. The row lists the first 100;'
            + ' fix these and rebuild to see the rest.')
    })
})
