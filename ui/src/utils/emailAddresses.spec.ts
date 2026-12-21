import { describe, it, expect } from 'vitest'
import { createHash } from 'node:crypto'
import * as emailAddresses from './emailAddresses'
import { HIDDEN_CHARACTER, HIDDEN_RANGES, hiddenCharacterTextAnyLength, isHidden, visibleAddress } from './emailAddresses'

/**
 * FDAW-360 architecture-3.md 4.6: the UI's copy of the server's hidden-code-point rule (EmailAddresses in rearm-saas,
 * EmailAddressesTest). The range table is a verbatim copy; both suites pin the same count and SHA-256.
 */
const TAIL = '; type the address again without it'
const hex4 = (cp: number): string => cp.toString(16).toUpperCase().padStart(4, '0')
const expected = (cp: number): string => `${HIDDEN_CHARACTER} (U+${hex4(cp)} at code point 2)${TAIL}`
const address = (cp: number): string => 'a' + String.fromCodePoint(cp) + 'b@example.com'

const CLASSES: Record<string, number[]> = {
    bidi: [0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069, 0x200E, 0x200F, 0x061C],
    zeroWidth: [0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF],
    otherFormat: [0x00AD, 0x180E, 0x2061, 0x2064, 0x206A, 0x206F, 0xFFF9, 0xFFFB, 0xE0001, 0xE0020, 0xE0041, 0xE007F, 0x1D173],
    control: [0x0000, 0x0009, 0x000A, 0x000D, 0x001F, 0x007F, 0x0085, 0x009F],
    separators: [0x2028, 0x2029, 0x00A0, 0x1680, 0x2000, 0x200A, 0x202F, 0x205F, 0x3000],
    defaultIgnorable: [0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180F, 0x3164, 0xFE00, 0xFE0F, 0xFFA0, 0xFFF0, 0x1BCA0,
        0xE0100, 0xE01EF, 0xE0FFF, 0x2065, 0xFFF8, 0xE0002, 0xE0080],
    privateUse: [0xE000, 0xF8FF, 0xF0000, 0x10FFFD]
}
const PAD_255 = 'o\u202E' + 'o'.repeat(62) + '@' + 'd'.repeat(63) + '.' + 'd'.repeat(63) + '.' + 'd'.repeat(58) + '.com'
const PAD_318 = 'o\u202E' + 'o'.repeat(62) + '@' + 'd'.repeat(63) + '.' + 'd'.repeat(63) + '.' + 'd'.repeat(63) + '.' + 'd'.repeat(57) + '.com'

describe('emailAddresses hidden code points', () => {
    // 4.6 case 24
    for (const [name, cps] of Object.entries(CLASSES)) {
        it(`${name} code points are hidden and named at code point 2`, () => {
            for (const cp of cps) {
                expect(isHidden(cp), hex4(cp)).toBe(true)
                expect(hiddenCharacterTextAnyLength(address(cp)), hex4(cp)).toBe(expected(cp))
            }
        })
    }

    it('visible code points give null', () => {
        for (const cp of [0x0020, 0x61, 0x00E9, 0x0430, 0x4E2D, 0xFFFC, 0xFFFD, 0x1F600, 0x20000, 0x0378]) {
            expect(isHidden(cp), hex4(cp)).toBe(false)
            expect(hiddenCharacterTextAnyLength(address(cp)), hex4(cp)).toBeNull()
        }
    })

    // 4.6 case 25
    it('gives the literal the server pins', () => {
        expect(hiddenCharacterTextAnyLength('a\u202Eb@example.com')).toBe(
            'The email address contains an invisible, space or text-direction character (U+202E at code point 2); type the address again without it')
    })

    // 4.6 case 26
    it('names a lone surrogate and counts a pair as one code point', () => {
        expect(hiddenCharacterTextAnyLength('a\uD800b@example.com')).toBe(`${HIDDEN_CHARACTER} (U+D800 at code point 2)${TAIL}`)
        expect(hiddenCharacterTextAnyLength('\u{1F600}\u200B@example.com')).toBe(`${HIDDEN_CHARACTER} (U+200B at code point 2)${TAIL}`)
    })

    // 4.6 case 27 and 43
    it('gives null for null, undefined and the empty string, and scans at any length', () => {
        expect(hiddenCharacterTextAnyLength(null)).toBeNull()
        expect(hiddenCharacterTextAnyLength(undefined)).toBeNull()
        expect(hiddenCharacterTextAnyLength('')).toBeNull()
        expect(hiddenCharacterTextAnyLength('a'.repeat(299) + '\u202E')).toBe(`${HIDDEN_CHARACTER} (U+202E at code point 300)${TAIL}`)
    })

    // 4.6 case 28 and 43
    it('visibleAddress marks every hidden code point and leaves the rest', () => {
        expect(visibleAddress('ad\u202Emoc.elpmaxe@x.example')).toBe('ad[U+202E]moc.elpmaxe@x.example')
        expect(visibleAddress('a\u{E0041}b')).toBe('a[U+E0041]b')
        expect(visibleAddress('name@example.com')).toBe('name@example.com')
        expect(visibleAddress(null)).toBe('')
        expect(visibleAddress(undefined)).toBe('')
        expect(visibleAddress('a\uD800b')).toBe('a[U+D800]b')
        expect(visibleAddress('a\u2065b')).toBe('a[U+2065]b')
    })

    // 4.6 case 41
    it('pins the range table: count, SHA-256, sorted and disjoint', () => {
        let count = 0
        let text = ''
        let first = -1
        let last = -1
        for (let cp = 0; cp <= 0x10FFFF; cp++) {
            if (isHidden(cp)) {
                count++
                if (first < 0) first = cp
                last = cp
            } else if (first >= 0) {
                text += `${hex4(first)}-${hex4(last)}\n`
                first = -1
            }
        }
        if (first >= 0) text += `${hex4(first)}-${hex4(last)}\n`
        expect(count).toBe(143805)
        expect(createHash('sha256').update(text, 'ascii').digest('hex')).toBe('856402ad9ed37922b78dc4d101183324f4160055de84ec0b7987107b28217d0e')
        expect(HIDDEN_RANGES.length).toBe(32)
        HIDDEN_RANGES.forEach(([lo, hi], i) => {
            expect(lo).toBeLessThanOrEqual(hi)
            if (i > 0) expect(HIDDEN_RANGES[i - 1][1]).toBeLessThan(lo)
        })
    })

    // 4.6 case 42
    it('drift tripwire: every code point the runtime puts in the hidden classes is hidden', () => {
        const runtime = /[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Zs}\p{Co}\p{Cs}\p{Default_Ignorable_Code_Point}]/u
        const missing: string[] = []
        for (let cp = 0; cp <= 0x10FFFF; cp++) {
            if (cp === 0x20) continue
            if (runtime.test(String.fromCodePoint(cp)) && !isHidden(cp)) missing.push(hex4(cp))
        }
        expect(missing).toEqual([])
    })

    // 4.6 case 50
    it('scans padded library-valid addresses past 254 characters and has one text function', () => {
        expect(PAD_255.length).toBe(255)
        expect(PAD_318.length).toBe(318)
        for (const pad of [PAD_255, PAD_318]) {
            expect(hiddenCharacterTextAnyLength(pad)).toBe(`${HIDDEN_CHARACTER} (U+202E at code point 2)${TAIL}`)
        }
        expect('hiddenCharacterText' in emailAddresses).toBe(false)
    })
})
