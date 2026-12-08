import { describe, expect, it } from 'vitest'
import {
    FIRST_SCAN_CLAUSE, SCAN_COUNTER_FIELDS, asksForFirstScan, canAddFirstScanFlag, needsFirstScanFlag, scanCountersRead,
    withFirstScanFlag,
} from './celFirstScan'

// TPF-323. The rows below are written out as literals: a table taken from the constant would pass
// for an empty constant. BS is one backslash, so that no row needs an escape a reader must decode.
const TEN = ['criticalVulns', 'highVulns', 'mediumVulns', 'lowVulns', 'unassignedVulns', 'kevCount', 'hasKevFinding',
    'securityViolations', 'operationalViolations', 'licenseViolations']
const BS = '\\'
const CLAUSE = 'release.firstScanned == true'

// C1: the six forms of one read.
const forms = (n: string) => [
    `release.${n} == 0`,
    `release["${n}"] == 0`,
    `release['${n}'] == 0`,
    `release . ${n} == 0`,
    `release\n    .${n} == 0`,
    `release[ "${n}" ] == 0`,
]

// C2: no counter.
const C2: (string | null | undefined)[] = [
    'release.dependencies.all(d, d.maturity >= 3)',
    'action.actor.kind == "USER"',
    'release.lifecycle == "DRAFT"',
    'release.criticalVulnsExtra == 0',
    'release.myhighVulns == 0',
    'release.bomScanState == "ALL_SCANNABLE"',
    'release.scannableBoms >= 1',
    'release.firstScanned == true',
    'release.kevcount == 0',
    null,
    undefined,
    '',
]

// C3: a warning too many, on the acceptable side.
const C3 = [
    'release.version == "criticalVulns"',
    'release.lifecycle == "DRAFT" // kevCount later',
    'has(release.criticalVulns)',
    '[release].all(r, r.criticalVulns == 0)',
    '["criticalVulns", "highVulns"].all(k, release[k] == 0)',
    'release // the count\n    .criticalVulns == 0',
    '.release.criticalVulns == 0',
    'release.dependencies.all(d, d.criticalVulns == 0)',
    'release[r"lowVulns"] == 0',
]

// C4: limit L1, a key that is never written as a word.
const C4 = [
    'release["critical" + "Vulns"] == 0',
    'release["critical' + BS + 'u0056ulns"] == 0',
]

// C5: the flag counts.
const C5 = [
    'release.firstScanned',
    'release.firstScanned == true',
    'release . firstScanned',
    'release\n.firstScanned',
    'true == release.firstScanned',
    '(release.criticalVulns == 0) && release.firstScanned == true',
    'release.firstScanned && release.criticalVulns == 0',
    'release.version != "a//b" && release.firstScanned',
    'release.firstScanned // why',
    '!release.anyDisapproved && release.firstScanned',
    // a test of the pass on text: the server's compiler refuses this literal
    'release.version == r"' + BS + '" && release.firstScanned == true && "x" == "x"',
    'release.version == r"' + BS + 'x" && release.firstScanned == true',
]

// C6: the flag does not count, so the warning stays.
const C6 = [
    '!release.firstScanned',
    '! ( release.firstScanned )',
    '!(release.firstScanned && release.criticalVulns == 0)',
    'release.firstScanned == false',
    'release.firstScanned != true',
    'has(release.firstScanned)',
    '// release.firstScanned == true',
    'release.criticalVulns == 0\n// && release.firstScanned == true',
    'release.version == "release.firstScanned"',
    'release.version == """release.firstScanned"""',
    'release.criticalVulns == 0 && x.`release.firstScanned`',
    'release["firstScanned"] == true',
    'release.firstScannedAt',
    'prerelease.firstScanned',
    'x.release.firstScanned',
    'x . release.firstScanned',
    '[release].all(r, r.firstScanned)',
    '!!release.firstScanned',
    '!(release.firstScanned == false)',
]

// A line comment ends at a line feed only: a carriage return or another line separator continues
// it, so a flag after one is still inside the comment.
const COMMENT_CONTINUES = [
    ['carriage return', '\r'],
    ['line separator', String.fromCharCode(0x2028)],
    ['paragraph separator', String.fromCharCode(0x2029)],
    ['next line', String.fromCharCode(0x85)],
].map(([what, sep]) => [what, 'release.criticalVulns == 0 // x' + sep + '&& release.firstScanned == true'])

// C7: limits L2 and L3, the flag counts although the guard does not wait.
const C7 = [
    'release.firstScanned || release.criticalVulns == 0',
    'release.firstScanned ? true : release.criticalVulns == 0',
    'release.criticalVulns == 0 || (release.kevCount == 0 && release.firstScanned == true)',
    'false == release.firstScanned',
    '(release.firstScanned) == false',
    'release.firstScanned in [false]',
]

// C8: what the button writes.
const C8: [string | null | undefined, string][] = [
    ['a || b', '(a || b) && release.firstScanned == true'],
    ['  release.criticalVulns == 0 \n', '(release.criticalVulns == 0) && release.firstScanned == true'],
    ['a ? b : c', '(a ? b : c) && release.firstScanned == true'],
    ['release.criticalVulns == 0 // none', '(release.criticalVulns == 0 // none\n) && release.firstScanned == true'],
    ['release.version != "a//b"', '(release.version != "a//b"\n) && release.firstScanned == true'],
    ['!release.firstScanned || release.kevCount == 0',
        '(!release.firstScanned || release.kevCount == 0) && release.firstScanned == true'],
    ['release.firstScanned && release.kevCount == 0', 'release.firstScanned && release.kevCount == 0'],
    ['', 'release.firstScanned == true'],
    ['   ', 'release.firstScanned == true'],
    [null, 'release.firstScanned == true'],
    [undefined, 'release.firstScanned == true'],
]

// C9: pressed once is enough.
const C9 = [
    'a || b',
    'release.criticalVulns == 0 // none',
    '!release.firstScanned',
    'release.criticalVulns == 0 &&',
    'release.criticalVulns == 0\n// && release.firstScanned == true',
    'release["firstScanned"] && release.lowVulns == 0',
]

// C10: not wrapped, because the parentheses or quotes of the code do not pair.
const C10: [string, string][] = [
    ['1 closes before it opens', 'release.criticalVulns == 0) || (release.kevCount == 0'],
    ['2 the same with a line comment', 'release.criticalVulns == 0) || (release.kevCount == 0 // x'],
    ['3 parentheses in the comment do not count', 'release.criticalVulns == 0) || (release.kevCount == 0 // )('],
    ['4 never closed', '(release.criticalVulns == 0'],
    ['5 closes what was never opened', 'release.criticalVulns == 0)'],
    ['6 one of each, in the wrong order', ')release.criticalVulns == 0('],
    ['7 ends inside a macro call', 'release.dependencies.all(d, d.criticalVulns == 0'],
    ['8 a ) in a double-quoted string does not close', '(release.criticalVulns == 0 && release.version == ")"'],
    ['9 a ) in a single-quoted string does not close', '(release.criticalVulns == 0 && release.version == \')\''],
    ['10 a ) in a comment does not close', '(release.criticalVulns == 0 // )'],
    ['11 a double quote never closed', 'release.kevCount == 0 && release.version == "x'],
    ['12 a single quote never closed', 'release.kevCount == 0 && release.version == \'x'],
    ['13 a triple quote never closed', 'release.kevCount == 0 && release.version == """x'],
    ['14 a one-line string broken by a line break', 'release.kevCount == 0 && release.version == "x\ny"'],
    ['15 the // inside a backquoted name', 'release.criticalVulns == 0 || release.`a//b` == 0) || (release.kevCount == 0'],
    ['16 row 1 with spaces around it', '  release.criticalVulns == 0) || (release.kevCount == 0  '],
    ['17 a string literal glued to a word', 'release.lowVulns == 0 && xr"a' + BS + '"b" ) || ( "c' + BS + '"d"'],
]

// C11: wrapped; parentheses that are not code do not count.
const C11: [string, string][] = [
    ['release.version == ")" && release.lowVulns == 0',
        '(release.version == ")" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == \')\' && release.lowVulns == 0',
        '(release.version == \')\' && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == r")" && release.lowVulns == 0',
        '(release.version == r")" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == r\')\' && release.lowVulns == 0',
        '(release.version == r\')\' && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == """)""" && release.lowVulns == 0',
        '(release.version == """)""" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == \'\'\')\'\'\' && release.lowVulns == 0',
        '(release.version == \'\'\')\'\'\' && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == r""")""" && release.lowVulns == 0',
        '(release.version == r""")""" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == R\'\'\')\'\'\' && release.lowVulns == 0',
        '(release.version == R\'\'\')\'\'\' && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == "' + BS + '")" && release.lowVulns == 0',
        '(release.version == "' + BS + '")" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == ")(" && release.lowVulns == 0',
        '(release.version == ")(" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.version == "it\'s" && release.lowVulns == 0',
        '(release.version == "it\'s" && release.lowVulns == 0) && release.firstScanned == true'],
    ['b")" != b"" && release.lowVulns == 0',
        '(b")" != b"" && release.lowVulns == 0) && release.firstScanned == true'],
    ['bR")" != b"" && release.lowVulns == 0',
        '(bR")" != b"" && release.lowVulns == 0) && release.firstScanned == true'],
    ['release.lowVulns == 0 // )',
        '(release.lowVulns == 0 // )\n) && release.firstScanned == true'],
    ['release.lowVulns == 0 // it\'s',
        '(release.lowVulns == 0 // it\'s\n) && release.firstScanned == true'],
    ['(release.criticalVulns == 0) || (release.kevCount == 0)',
        '((release.criticalVulns == 0) || (release.kevCount == 0)) && release.firstScanned == true'],
    ['((release.criticalVulns == 0) || (release.kevCount == 0))',
        '(((release.criticalVulns == 0) || (release.kevCount == 0))) && release.firstScanned == true'],
    ['release.dependencies.all(d, (d.maturity >= 3)) && release.kevCount == 0',
        '(release.dependencies.all(d, (d.maturity >= 3)) && release.kevCount == 0) && release.firstScanned == true'],
    ['release.criticalVulns == 0] || [release.kevCount == 0',
        '(release.criticalVulns == 0] || [release.kevCount == 0) && release.firstScanned == true'],
    ['release.`a//b` == 0 && release.lowVulns == 0',
        '(release.`a//b` == 0 && release.lowVulns == 0\n) && release.firstScanned == true'],
]

describe('celFirstScan: does a guard read scan counters without waiting for the first scan', () => {
    it('T-2900 the list is the ten names, in order', () => {
        expect([...SCAN_COUNTER_FIELDS]).toEqual(TEN)
        expect(FIRST_SCAN_CLAUSE).toBe(CLAUSE)
    })

    it('T-2901 each of the ten, in each form, warns without the flag and not with it', () => {
        for (const name of TEN) {
            for (const f of forms(name)) {
                expect(scanCountersRead(f), f).toEqual([name])
                expect(needsFirstScanFlag(f), f).toBe(true)
                const flagged = `release.firstScanned == true && ${f}`
                expect(scanCountersRead(flagged), flagged).toEqual([name])
                expect(needsFirstScanFlag(flagged), flagged).toBe(false)
            }
        }
    })

    it('T-2902 no counter, no warning', () => {
        for (const x of C2) {
            expect(scanCountersRead(x), String(x)).toEqual([])
            expect(needsFirstScanFlag(x), String(x)).toBe(false)
        }
    })

    it('T-2903 a warning too many is accepted', () => {
        for (const x of C3) expect(needsFirstScanFlag(x), x).toBe(true)
        expect(scanCountersRead('["criticalVulns", "highVulns"].all(k, release[k] == 0)')).toEqual(['criticalVulns', 'highVulns'])
        expect(scanCountersRead('release.kevCount == 0 && release.criticalVulns == 0')).toEqual(['criticalVulns', 'kevCount'])
    })

    it('T-2904 limit L1: a key never written as a word is not found', () => {
        for (const x of C4) expect(scanCountersRead(x), x).toEqual([])
    })

    it('T-2905 the flag counts', () => {
        for (const x of C5) expect(asksForFirstScan(x), x).toBe(true)
    })

    it('T-2906 the flag does not count', () => {
        for (const x of [...C6, null, '']) {
            expect(asksForFirstScan(x), String(x)).toBe(false)
            if (x && scanCountersRead(x).length) expect(needsFirstScanFlag(x), x).toBe(true)
        }
        for (const [what, x] of COMMENT_CONTINUES) {
            expect(asksForFirstScan(x), what).toBe(false)
            expect(needsFirstScanFlag(x), what).toBe(true)
        }
    })

    it('T-2907 limits L2 and L3: the flag counts although the guard does not wait', () => {
        for (const x of C7) expect(asksForFirstScan(x), x).toBe(true)
    })

    it('T-2908 what the button writes', () => {
        for (const [x, want] of C8) expect(withFirstScanFlag(x), String(x)).toBe(want)
    })

    it('T-2909 pressed once is enough', () => {
        for (const x of C9) {
            const y = withFirstScanFlag(x)
            expect(y, x).not.toBe(x)
            expect(asksForFirstScan(y), x).toBe(true)
            expect(needsFirstScanFlag(y), x).toBe(false)
            expect(withFirstScanFlag(y), x).toBe(y)
        }
    })

    it('T-2921 a text whose parentheses or quotes do not pair is not wrapped', () => {
        for (const [name, x] of C10) {
            expect(canAddFirstScanFlag(x), name).toBe(false)
            expect(withFirstScanFlag(x) === x, name).toBe(true)
            expect(needsFirstScanFlag(x), name).toBe(true)
            expect(needsFirstScanFlag(withFirstScanFlag(x)), name).toBe(true)
        }
        for (const x of [null, undefined, '', '   ', 'a || b']) expect(canAddFirstScanFlag(x), String(x)).toBe(true)
    })

    it('T-2922 parentheses that are not code do not count, and nested ones are wrapped', () => {
        C11.forEach(([input, result], i) => {
            const row = `row ${i + 1}: ${input}`
            expect(withFirstScanFlag(input), row).toBe(result)
            expect(canAddFirstScanFlag(input), row).toBe(true)
            expect(needsFirstScanFlag(input), row).toBe(true)
            expect(needsFirstScanFlag(result), row).toBe(false)
            expect(withFirstScanFlag(result), row).toBe(result)
        })
    })
})
