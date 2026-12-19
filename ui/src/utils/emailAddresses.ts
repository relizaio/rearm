/**
 * FDAW-360: every code point no new e-mail address may carry, as sorted inclusive ranges (Unicode 17.0: Cc, Cf, Zl, Zp,
 * Zs except U+0020, Co, Cs and Default_Ignorable_Code_Point, assigned or not). A verbatim copy of the server's
 * EmailAddresses.HIDDEN_RANGES (rearm-saas); both test suites pin the same count and SHA-256. Change both together.
 */
export const HIDDEN_RANGES: ReadonlyArray<readonly [number, number]> = [
    [0x0000, 0x001F], [0x007F, 0x00A0], [0x00AD, 0x00AD], [0x034F, 0x034F], [0x0600, 0x0605], [0x061C, 0x061C],
    [0x06DD, 0x06DD], [0x070F, 0x070F], [0x0890, 0x0891], [0x08E2, 0x08E2], [0x115F, 0x1160], [0x1680, 0x1680],
    [0x17B4, 0x17B5], [0x180B, 0x180F], [0x2000, 0x200F], [0x2028, 0x202F], [0x205F, 0x206F], [0x3000, 0x3000],
    [0x3164, 0x3164], [0xD800, 0xF8FF], [0xFE00, 0xFE0F], [0xFEFF, 0xFEFF], [0xFFA0, 0xFFA0], [0xFFF0, 0xFFFB],
    [0x110BD, 0x110BD], [0x110CD, 0x110CD], [0x13430, 0x1343F], [0x1BCA0, 0x1BCA3], [0x1D173, 0x1D17A],
    [0xE0000, 0xE0FFF], [0xF0000, 0xFFFFD], [0x100000, 0x10FFFD]]

export const HIDDEN_CHARACTER = 'The email address contains an invisible, space or text-direction character'

/** True for a code point no new address may carry; mirror of the server's EmailAddresses.isHidden. */
export function isHidden (cp: number): boolean {
    for (const [lo, hi] of HIDDEN_RANGES) {
        if (cp < lo) return false
        if (cp <= hi) return true
    }
    return false
}

function hex (cp: number): string { return cp.toString(16).toUpperCase().padStart(4, '0') }

/** The server's refusal for the first hidden code point, at ANY length, or null (null/undefined: null). The only
 *  hidden-character text function (no capped variant; architecture-3.md 3.3.1). */
export function hiddenCharacterTextAnyLength (address: string | null | undefined): string | null {
    if (address == null) return null
    const cps = Array.from(address)
    for (let i = 0; i < cps.length; i++) {
        const cp = cps[i].codePointAt(0)!
        if (isHidden(cp)) {
            return `${HIDDEN_CHARACTER} (U+${hex(cp)} at code point ${i + 1}); type the address again without it`
        }
    }
    return null
}

/** For display only: every hidden code point as [U+XXXX]; null/undefined as ''. Actions keep the raw value. */
export function visibleAddress (address: string | null | undefined): string {
    if (address == null) return ''
    return Array.from(address).map(c => {
        const cp = c.codePointAt(0)!
        return isHidden(cp) ? `[U+${hex(cp)}]` : c
    }).join('')
}
