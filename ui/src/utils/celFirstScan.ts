// TPF-323: does a guard's expression read scan results without waiting for the release's first
// scan? Until that scan every scan counter reads 0 (or false), so a guard on a counter alone is
// satisfied on a release nothing has scanned yet. The guard form has no builder rows, so the check
// works on the expression text.
//
// The two halves err in opposite directions on purpose: a warning too many is acceptable, a
// missing one is not. Counters are therefore matched widely (a whole word anywhere in the text) and
// the flag narrowly (only as code, and not in a negated or presence-test form). The result is a
// hint for the author, not a check: see the limits named in the spec.

// The release keys that read 0 or false until the release's first scan. This list repeats the
// server's set of scan counter fields; the two are kept in step by hand.
export const SCAN_COUNTER_FIELDS: readonly string[] = Object.freeze([
    'criticalVulns',
    'highVulns',
    'mediumVulns',
    'lowVulns',
    'unassignedVulns',
    'kevCount',
    'hasKevFinding',
    'securityViolations',
    'operationalViolations',
    'licenseViolations',
])

export const FIRST_SCAN_CLAUSE = 'release.firstScanned == true'

const IDENT_CHAR = /[A-Za-z0-9_]/
// CEL's whitespace: space, tab, line feed, carriage return and form feed. Nothing else.
const CEL_WS = ' \t\r\n\f'
const isWs = (c: string | undefined) => c !== undefined && c !== '' && CEL_WS.includes(c)
const isIdent = (c: string | undefined) => c !== undefined && IDENT_CHAR.test(c)
const trimCel = (s: string) => {
    let a = 0
    let b = s.length
    while (a < b && isWs(s[a])) a++
    while (b > a && isWs(s[b - 1])) b--
    return s.slice(a, b)
}

const BACKQUOTED_NAME_CHAR = /[A-Za-z0-9_.\-/ ]/

type Pass = { code: string, unreadable: boolean }

// The end (exclusive) of a string literal whose opening quote is at q, or -1 when it is never
// closed. raw: a backslash escapes nothing. A one-line literal may hold no line feed and no
// carriage return; a triple-quoted one may.
function stringEnd (s: string, q: number, raw: boolean): number {
    const quote = s[q]
    const triple = s[q + 1] === quote && s[q + 2] === quote
    if (triple) {
        const close = quote + quote + quote
        let i = q + 3
        while (i < s.length) {
            if (!raw && s[i] === '\\') { i += 2; continue }
            if (s.startsWith(close, i)) return i + 3
            i++
        }
        // An unclosed triple quote: the lexer takes the longer match at this place, which is now
        // the empty one-line literal of the first two quotes.
    }
    let i = q + 1
    while (i < s.length) {
        const c = s[i]
        if (c === '\n' || c === '\r') return -1
        if (!raw && c === '\\') {
            const next = s[i + 1]
            if (next === undefined || next === '\n' || next === '\r') return -1
            i += 2
            continue
        }
        if (c === quote) return i + 1
        i++
    }
    return -1
}

// A string literal starting at i, with its prefix (bytes b/B, then raw r/R), or null.
function literalAt (s: string, i: number): { end: number } | null {
    let j = i
    if (s[j] === 'b' || s[j] === 'B') j++
    let raw = false
    if (s[j] === 'r' || s[j] === 'R') { raw = true; j++ }
    if (s[j] !== '"' && s[j] !== '\'') return null
    const end = stringEnd(s, j, raw)
    return end < 0 ? null : { end }
}

// The one pass over the text: string literals become "", line comments a space, backquoted names
// two backquotes. A quote no literal takes, or a literal glued to a word, makes the text
// unreadable: then it cannot be said with certainty which parentheses are code.
function codeOnly (s: string): Pass {
    let code = ''
    let unreadable = false
    let i = 0
    while (i < s.length) {
        const c = s[i]
        const lit = literalAt(s, i)
        if (lit) {
            if (isIdent(s[i - 1])) unreadable = true
            code += '""'
            i = lit.end
            continue
        }
        if (c === '/' && s[i + 1] === '/') {
            // A line comment ends at a line feed only: a carriage return or any other line
            // separator does not end it in CEL.
            const lf = s.indexOf('\n', i)
            code += ' '
            i = lf < 0 ? s.length : lf
            continue
        }
        if (c === '`') {
            let j = i + 1
            while (j < s.length && BACKQUOTED_NAME_CHAR.test(s[j])) j++
            if (j > i + 1 && s[j] === '`') {
                code += '``'
                i = j + 1
                continue
            }
        }
        if (c === '"' || c === '\'') unreadable = true
        code += c
        i++
    }
    return { code, unreadable }
}

function present (cel: string | null | undefined): string {
    return typeof cel === 'string' ? cel : ''
}

function wordAt (s: string, name: string, at: number): boolean {
    return s.startsWith(name, at) && !isIdent(s[at - 1]) && !isIdent(s[at + name.length])
}

// The counters the text names as a whole word, anywhere: in code, strings and comments alike.
export function scanCountersRead (cel: string | null | undefined): string[] {
    const s = present(cel)
    return SCAN_COUNTER_FIELDS.filter(name => {
        let at = s.indexOf(name)
        while (at >= 0) {
            if (wordAt(s, name, at)) return true
            at = s.indexOf(name, at + 1)
        }
        return false
    })
}

function skipWsBack (s: string, i: number): number {
    while (i >= 0 && isWs(s[i])) i--
    return i
}

function skipWsForward (s: string, i: number): number {
    while (i < s.length && isWs(s[i])) i++
    return i
}

// One occurrence of the flag, release . firstScanned, counts unless it is a member of something
// else, negated, the argument of has(), or compared to false.
function flagCounts (code: string, start: number, end: number): boolean {
    const before = skipWsBack(code, start - 1)
    if (code[before] === '.') return false
    let k = before
    let parens = 0
    while (k >= 0 && (isWs(code[k]) || code[k] === '(')) {
        if (code[k] === '(') parens++
        k--
    }
    if (code[k] === '!') return false
    if (parens > 0 && k >= 2 && code.slice(k - 2, k + 1) === 'has' && !isIdent(code[k - 3])) return false
    const after = skipWsForward(code, end)
    const op = code.slice(after, after + 2)
    if (op === '==' || op === '!=') {
        const lit = skipWsForward(code, after + 2)
        if (op === '==' && code.startsWith('false', lit)) return false
        if (op === '!=' && code.startsWith('true', lit)) return false
    }
    return true
}

const WS_CLASS = '[ \\t\\r\\n\\f]*'
const FLAG = new RegExp(`release${WS_CLASS}\\.${WS_CLASS}firstScanned`, 'g')

// Does the expression wait for the first scan: does the flag stand in code in a form that counts?
export function asksForFirstScan (cel: string | null | undefined): boolean {
    const { code } = codeOnly(present(cel))
    for (const m of code.matchAll(FLAG)) {
        const start = m.index as number
        const end = start + m[0].length
        if (isIdent(code[start - 1]) || isIdent(code[end])) continue
        if (flagCounts(code, start, end)) return true
    }
    return false
}

export function needsFirstScanFlag (cel: string | null | undefined): boolean {
    return scanCountersRead(cel).length > 0 && !asksForFirstScan(cel)
}

// Can the text be put in parentheses as one operand: the pass could read its strings, and in its
// code no parenthesis closes before it opens or is left open. Brackets and braces are not counted.
export function canAddFirstScanFlag (cel: string | null | undefined): boolean {
    const t = trimCel(present(cel))
    if (!t) return true
    const { code, unreadable } = codeOnly(t)
    if (unreadable) return false
    let depth = 0
    for (const c of code) {
        if (c === '(') depth++
        else if (c === ')') depth--
        if (depth < 0) return false
    }
    return depth === 0
}

// What the form's button writes: the whole expression in parentheses and the flag after it. The
// parenthesis closes on a new line when the text holds a line comment, so the comment cannot
// swallow it. A text that already waits for the flag, or that cannot be wrapped as one operand,
// is returned as it is.
export function withFirstScanFlag (cel: string | null | undefined): string {
    const original = present(cel)
    const t = trimCel(original)
    if (!t) return FIRST_SCAN_CLAUSE
    if (asksForFirstScan(t)) return original
    if (!canAddFirstScanFlag(t)) return original
    if (!t.includes('//')) return `(${t}) && ${FIRST_SCAN_CLAUSE}`
    return `(${t}\n) && ${FIRST_SCAN_CLAUSE}`
}
