import { describe, expect, it } from 'vitest'
import { validate, print } from 'graphql'
import { proSchema } from './schemaDriftSupport'
import {
    FDA_CHECK_NOT_OFFERED_TEXT, RELEASE_FDA_CHECK, fdaCheckErrorText, fdaCheckHeadline, fdaCheckRows,
    type ReleaseFdaCheck, type ReleaseFdaCheckRow,
} from './releaseFdaCheck'

// FDAW-197 4.6: the FDA check's document and its pure helpers.

const row = (rule: string, severity: 'MUST_FIX' | 'REVIEW', outcome: 'PASS' | 'FAIL' | 'ERROR'): ReleaseFdaCheckRow =>
    ({ rule, severity, outcome, count: outcome === 'PASS' ? 0 : 1, justified: null, text: rule + ' text' })

const CHECKED: ReleaseFdaCheck = {
    release: 'r1', profileName: 'default', profiles: ['default'], state: 'CHECKED', message: null,
    releaseSbom: { serial: 's1', version: 3, sha256: 'a'.repeat(64), artifact: 'a1' },
    checker: 'rearm-cli 26.10.17', ranAt: '2026-12-01T10:00:00Z', verdict: 'NOT_READY', score: 66,
    readiness: { ruleSetVersion: '7', rows: [
        row('SBOM_AUTHOR', 'MUST_FIX', 'PASS'),
        row('SBOM_SUPPLIER', 'MUST_FIX', 'FAIL'),
        row('SBOM_RELATIONSHIP', 'REVIEW', 'FAIL'),
        row('SBOM_VERSION', 'MUST_FIX', 'ERROR'),
        row('SBOM_HASH', 'REVIEW', 'PASS'),
        row('SUPPORT_LEVEL', 'MUST_FIX', 'FAIL'),
    ] },
    notes: [],
}

describe('fdaCheckHeadline', () => {
    it('names the version, profile, time, checker, verdict and score of a CHECKED check', () => {
        expect(fdaCheckHeadline(CHECKED)).toBe('Release SBOM version 3 (profile default), checked 2026-12-01 10:00 UTC'
            + ' by rearm-cli 26.10.17: NOT_READY, score 66')
    })

    it('is empty for a check that did not run', () => {
        expect(fdaCheckHeadline({ ...CHECKED, state: 'NO_RELEASE_SBOM', releaseSbom: null, message: 'm' })).toBe('')
    })
})

describe('fdaCheckRows', () => {
    it('groups the rows, keeping the server order inside each group', () => {
        const g = fdaCheckRows(CHECKED)
        expect(g.mustFix.map(r => r.rule)).toEqual(['SBOM_SUPPLIER', 'SBOM_VERSION', 'SUPPORT_LEVEL'])
        expect(g.review.map(r => r.rule)).toEqual(['SBOM_RELATIONSHIP'])
        expect(g.passed.map(r => r.rule)).toEqual(['SBOM_AUTHOR', 'SBOM_HASH'])
    })

    it('puts a REVIEW FAIL row under Review, a PASS row under Passed and an ERROR row under Must fix', () => {
        expect(fdaCheckRows({ ...CHECKED, readiness: { ruleSetVersion: '7', rows: [row('X', 'REVIEW', 'FAIL')] } }).review).toHaveLength(1)
        expect(fdaCheckRows({ ...CHECKED, readiness: { ruleSetVersion: '7', rows: [row('X', 'MUST_FIX', 'PASS')] } }).passed).toHaveLength(1)
        expect(fdaCheckRows({ ...CHECKED, readiness: { ruleSetVersion: '7', rows: [row('X', 'MUST_FIX', 'ERROR')] } }).mustFix).toHaveLength(1)
    })

    it('answers empty groups without readiness', () => {
        expect(fdaCheckRows({ ...CHECKED, readiness: null })).toEqual({ mustFix: [], review: [], passed: [] })
        expect(fdaCheckRows(null)).toEqual({ mustFix: [], review: [], passed: [] })
    })
})

describe('fdaCheckErrorText', () => {
    it('a backend without the field says it does not offer the check', () => {
        const err = { message: 'Validation error (FieldUndefined@[releaseFdaCheck]) : Field \'releaseFdaCheck\' in type \'Query\' is undefined',
            errors: [{ message: 'Validation error (FieldUndefined@[releaseFdaCheck]) : Field \'releaseFdaCheck\' in type \'Query\' is undefined',
                extensions: { classification: 'ValidationError' } }] }
        expect(fdaCheckErrorText(err)).toBe(FDA_CHECK_NOT_OFFERED_TEXT)
        expect(FDA_CHECK_NOT_OFFERED_TEXT).toBe('This ReARM backend does not offer the FDA check yet')
    })

    it('another error gives its message as served', () => {
        expect(fdaCheckErrorText({ message: 'Not authorized', errors: [{ message: 'Not authorized' }] })).toBe('Not authorized')
        // a validation error about another field is not the missing field
        const other = { message: 'x', errors: [{ message: 'Field \'other\' in type \'Query\' is undefined',
            extensions: { classification: 'ValidationError' } }] }
        expect(fdaCheckErrorText(other)).toBe('Field \'other\' in type \'Query\' is undefined')
    })
})

describe('RELEASE_FDA_CHECK', () => {
    it.runIf(proSchema)('is valid against the Pro schema', () => {
        expect(validate(proSchema as any, RELEASE_FDA_CHECK).map(e => e.message)).toEqual([])
    })

    it('is a query and selects neither verb nor items', () => {
        expect((RELEASE_FDA_CHECK.definitions[0] as any).operation).toBe('query')
        const text = print(RELEASE_FDA_CHECK)
        expect(text).not.toMatch(/\bverb\b/)
        expect(text).not.toMatch(/\bitems\b/)
        expect(text).toMatch(/\brows \{/)
    })
})
