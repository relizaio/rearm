import { describe, expect, it } from 'vitest'
import * as A from './assessmentFields'

// FDAW-356: eight timestamps of the user schema are DateTime (three fraction digits, truncated, UTC). Every reader here
// slices a prefix of the text, so the stored six-digit text and the wire's three-digit text must read the same.
const NOW = Date.parse('2026-09-20T12:00:00Z')
const PLAIN = ['2026-08-01T10:20:30.123456Z', '2026-08-01T10:20:30.123Z']
const BOUNDARY = ['2026-08-31T23:59:59.999999Z', '2026-08-31T23:59:59.999Z']

const uncontrolled = (at: string) => ({
    analysisState: 'EXPLOITABLE',
    residualRiskAcceptability: 'NOT_ACCEPTABLE',
    awareness: { at, source: 'FIRST_ATTRIBUTED', derived: false }
})
const referenced = (setAt: string | null) => ({
    correctionReference: { reference: 'CAPA-2026-014', setByName: 'Dana', setAt }
})

const READERS: Array<[string, (at: string) => unknown]> = [
    ['formatConcludedAt', A.formatConcludedAt],
    ['awarenessDate', A.awarenessDate],
    ['utcDay', A.utcDay],
    ['uncontrolledDay', at => A.uncontrolledDay(at, NOW)],
    ['uncontrolledDayDate', at => A.uncontrolledDayDate(at, 30)],
    ['uncontrolledBadgeText', at => A.uncontrolledBadgeText(uncontrolled(at), NOW)],
    ['correctionReferenceText', at => A.correctionReferenceText(referenced(at))]
]

describe('the six-digit and the three-digit text of one instant', () => {
    for (const [name, read] of READERS) {
        it(`read the same through ${name}`, () => {
            for (const [stored, wire] of [PLAIN, BOUNDARY]) {
                expect(read(wire)).toBeTruthy()
                expect(read(wire)).toBe(read(stored))
            }
        })
    }

    it('keep the UTC day and minute of the last microsecond of a day', () => {
        for (const at of BOUNDARY) {
            expect(A.awarenessDate(at)).toBe('2026-08-31')
            expect(A.utcDay(at)).toBe('2026-08-31')
            expect(A.formatConcludedAt(at)).toBe('2026-08-31 23:59 UTC')
        }
    })
})

describe('a correction/CAPA reference without a date', () => {
    it('has no date suffix', () => {
        expect(A.correctionReferenceText(referenced(null))).toBe('CAPA-2026-014 (set by Dana)')
        expect(A.correctionReferenceText(referenced(BOUNDARY[1]))).toBe('CAPA-2026-014 (set by Dana, 2026-08-31)')
    })
})
