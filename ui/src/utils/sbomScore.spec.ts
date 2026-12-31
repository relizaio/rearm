import { describe, it, expect, vi } from 'vitest'

// commonFunctions pulls in the Apollo client and Keycloak; only its message extractor is used here.
vi.mock('./commonFunctions', () => ({
    default: {
        extractGraphQLErrorMessage: (err: any) => (Array.isArray(err?.errors) && err.errors.length
            ? err.errors.map((e: any) => e.message).join('; ') : err?.message || 'Unknown error')
    }
}))

import {
    SBOM_SCORE_TIMEOUT_MESSAGE,
    SbomScoreParseError,
    buildReleaseScoreVariables,
    checkRerunHeader,
    classifySbomScoreError,
    fdaRuleSetOf,
    orderChecks,
    parseSbomScoreReport,
    rawReportFileName,
    releaseScoreUsesDevSwitch,
    summaryLine,
    type ReleaseScoreForm,
} from './sbomScore'
import { GOLDENS, fixtureText } from './__fixtures__/sbomScore/fixtures'

// The goldens come from rearm-cli internal/bomscore/testdata/golden/ at 9ead33a (see fixtures.ts).

function parseError (raw: string): SbomScoreParseError {
    try {
        parseSbomScoreReport(raw)
    } catch (e) {
        return e as SbomScoreParseError
    }
    throw new Error('expected a parse error')
}

describe('parseSbomScoreReport', () => {
    // T-1
    it.each(GOLDENS)('parses the golden %s, without the SCORE-10 fields', (name) => {
        const report = parseSbomScoreReport(fixtureText(name))
        expect(report.reportVersion).toBe(1)
        expect(report.profiles[0].key).toBe(name.split('.')[0])
        expect(report.options).toBeUndefined()
        expect(report.input.componentsSkipped).toBeUndefined()
        expect(Array.isArray(report.structure.checks)).toBe(true)
    })

    // T-2
    it('keeps the SCORE-10 fields', () => {
        const report = parseSbomScoreReport(fixtureText('skip-files'))
        expect(report.options?.skipFiles).toBe(true)
        expect(report.input.componentsSkipped).toBe(3)
    })

    // T-27 (SCORE-35): rearm-cli SCORE-34's input.signature, absent from older reports.
    it('keepsTheInputSignatureField', () => {
        expect(parseSbomScoreReport(fixtureText('signature')).input.signature).toEqual({
            present: true, wellFormed: true, algorithm: 'Ed25519', keyId: '00000000-0000-4000-8000-000000000001',
            verification: 'NOT_REQUESTED', detail: '',
        })
        expect(parseSbomScoreReport(fixtureText('fda.cdx')).input.signature).toBeUndefined()
    })

    it('keeps unknown extra fields and ignores them', () => {
        const raw = JSON.parse(fixtureText('fda.cdx'))
        raw.futureField = { a: 1 }
        const report: any = parseSbomScoreReport(JSON.stringify(raw))
        expect(report.futureField).toEqual({ a: 1 })
        expect(report.profiles).toHaveLength(1)
    })

    // T-3
    it('refuses a report version it does not know', () => {
        const e = parseError(fixtureText('version-2'))
        expect(e).toBeInstanceOf(SbomScoreParseError)
        expect(e.kind).toBe('UNSUPPORTED_VERSION')
        expect(e.message).toContain('unsupported report version 2')
    })

    it('refuses text that is not JSON', () => {
        expect(parseError('not json').kind).toBe('NOT_JSON')
    })

    it('refuses a version-1 report without profiles or input', () => {
        expect(parseError('{"reportVersion":1}').kind).toBe('MALFORMED')
        expect(parseError('{"reportVersion":1,"profiles":[]}').kind).toBe('MALFORMED')
    })

    it('refuses a report that has its input section but no profiles array (D-1)', () => {
        // Each half of the guard on its own: the report view reads profiles[0] and input.format.
        const input = '"input":{"format":"CycloneDX","specVersion":"1.6","serialization":"json","components":1,"sha256":""}'
        expect(parseError(`{"reportVersion":1,${input}}`).kind).toBe('MALFORMED')
        expect(parseError(`{"reportVersion":1,${input},"profiles":{}}`).kind).toBe('MALFORMED')
        expect(parseError(`{"reportVersion":1,${input},"profiles":null}`).kind).toBe('MALFORMED')
        expect(parseError('{"reportVersion":1,"profiles":[],"input":null}').kind).toBe('MALFORMED')
    })
})

describe('orderChecks', () => {
    // T-4
    it('puts FAIL, ERROR, NOT_ASSESSED, PASS in that order, REQUIRED before INFO, else stable', () => {
        const report = parseSbomScoreReport(fixtureText('two-profiles'))
        expect(orderChecks(report.profiles[0].checks).map(c => c.id)).toEqual([
            'cisa.component.hash',              // FAIL REQUIRED
            'cisa.component.license',           // FAIL INFO
            'cisa.component.supplier',          // ERROR
            'cisa.document.generation-context', // NOT_ASSESSED
            'cisa.component.name',              // PASS REQUIRED
            'cisa.document.author',             // PASS INFO
        ])
    })

    it('keeps the report order inside a status and level, and does not touch its input', () => {
        const report = parseSbomScoreReport(fixtureText('cisa-2026.spdx'))
        const checks = report.profiles[0].checks
        const before = checks.map(c => c.id)
        const ordered = orderChecks(checks)
        expect(checks.map(c => c.id)).toEqual(before)
        const fails = before.filter(id => checks.find(c => c.id === id)!.status === 'FAIL')
        expect(ordered.slice(0, fails.length).map(c => c.id)).toEqual(fails)
        expect(ordered.at(-1)!.status).toBe('PASS')
    })
})

// SCORE-61 (design ADR-4, ADR-5): the per-check skip fields of a real engine report (rearm-cli
// fda.self.cdx.json golden at e0ee130, SCORE-59), kept out of GOLDENS on purpose.
describe('the per-check skip fields', () => {
    const SUPPORT = ['fda.component.support-level', 'fda.component.end-of-support']

    it('reads componentsSkipped, skippedTypes and selfComponentsSkipped on the support checks only', () => {
        const report = parseSbomScoreReport(fixtureText('self'))
        expect(report.reportVersion).toBe(1)
        expect(report.options?.skipFiles).toBe(false)
        expect(report.input.componentsSkipped).toBe(0)
        const checks = report.profiles[0].checks
        for (const id of SUPPORT) {
            const c = checks.find(x => x.id === id)!
            expect(c.componentsSkipped, id).toBe(2)
            expect(c.skippedTypes, id).toEqual(['cryptographic-asset', 'file'])
            expect(c.selfComponentsSkipped, id).toBe(1)
        }
        const vulns = checks.find(c => c.id === 'fda.document.vulnerabilities')!
        expect(vulns.componentsSkipped).toBeUndefined()
        expect(vulns.skippedTypes).toBeUndefined()
        expect(vulns.selfComponentsSkipped).toBeUndefined()
    })

    it('does not move a check in the order', () => {
        const ordered = orderChecks(parseSbomScoreReport(fixtureText('self')).profiles[0].checks)
        const lastFail = ordered.map(c => c.status).lastIndexOf('FAIL')
        expect(lastFail).toBeGreaterThanOrEqual(0)
        for (const id of SUPPORT) {
            const i = ordered.findIndex(c => c.id === id)
            expect(ordered[i].status, id).toBe('PASS')
            expect(i, id).toBeGreaterThan(lastFail)
        }
    })

    it('is not one of the pre-SCORE-10 goldens', () => {
        expect(GOLDENS).not.toContain('self')
    })
})

// CBOM-29 (CBOM-6 4.4 test 1): since FDA checker rule set 4 every component check of a profile carries the
// skip fields for components of type cryptographic-asset (rearm-cli 2026-12-cbom at 476f406 on full.types.cdx.json).
describe('the per-check skip fields of an FDA checker rule set 4 report', () => {
    const SUPPORT = ['fda.component.support-level', 'fda.component.end-of-support']
    const raw = fixtureText('crypto-assets')
    const report = parseSbomScoreReport(raw)
    const checksOf = (key: string) => report.profiles.find(p => p.key === key)!.checks
    const check = (key: string, id: string) => checksOf(key).find(c => c.id === id)!

    it('reads 1 cryptographic-asset on the completeness checks and 2 on the support checks', () => {
        expect(report.profiles.map(p => p.key)).toEqual(['cisa-2026', 'fda-premarket'])
        for (const [key, id] of [['fda-premarket', 'fda.baseline.supplier-name'], ['cisa-2026', 'cisa-2026.component-name']]) {
            const c = check(key, id)
            expect(c.componentsSkipped, id).toBe(1)
            expect(c.skippedTypes, id).toEqual(['cryptographic-asset'])
        }
        for (const id of SUPPORT) {
            const c = check('fda-premarket', id)
            expect(c.componentsSkipped, id).toBe(2)
            expect(c.skippedTypes, id).toEqual(['cryptographic-asset', 'file'])
        }
    })

    it('carries no skip field on a DOCUMENT check', () => {
        const documentChecks = report.profiles.flatMap(p => p.checks).filter(c => c.scope === 'DOCUMENT')
        expect(documentChecks.length).toBeGreaterThan(0)
        for (const c of documentChecks) {
            expect(c.componentsSkipped, c.id).toBeUndefined()
            expect(c.skippedTypes, c.id).toBeUndefined()
        }
    })

    it('names FDA checker rule set 4', () => {
        expect(fdaRuleSetOf(raw)).toBe('4')
    })

    it('is not one of the pre-SCORE-10 goldens', () => {
        expect(GOLDENS).not.toContain('crypto-assets')
    })
})

// FDAW-126 3.4 (row 10): the FDA checker rule set a report's one fda profile names, and the re-run dialog's
// headers built from it.
describe('fdaRuleSetOf and checkRerunHeader', () => {
    const fda = (extra: object) => ({ key: 'fda', verdict: 'READY', checks: [], ...extra })
    const cisa = (extra: object) => ({ key: 'cisa-2026', verdict: 'READY', checks: [], ...extra })
    const report = (...profiles: object[]) => JSON.stringify({ reportVersion: 1, engine: { name: 'rearm-cli', version: '26.11.7' }, profiles })

    it('(a) one fda profile with 1: first, and last after cisa-2026', () => {
        expect(fdaRuleSetOf(report(fda({ ruleSetVersion: '1' }), cisa({})))).toBe('1')
        expect(fdaRuleSetOf(report(cisa({}), fda({ ruleSetVersion: '1' })))).toBe('1')
    })
    it('(b) no key', () => expect(fdaRuleSetOf(report(cisa({}), fda({})))).toBeNull())
    it('(c) empty string', () => expect(fdaRuleSetOf(report(fda({ ruleSetVersion: '' })))).toBeNull())
    it('(d) a number', () => expect(fdaRuleSetOf(report(fda({ ruleSetVersion: 1 })))).toBeNull())
    it('(e) two fda entries, both 1', () => expect(fdaRuleSetOf(report(fda({ ruleSetVersion: '1' }), fda({ ruleSetVersion: '1' })))).toBeNull())
    it('reads both names of the profile, and refuses one entry under each', () => {
        expect(fdaRuleSetOf(report(fda({ key: 'fda-premarket', ruleSetVersion: '3' }), cisa({})))).toBe('3')
        expect(fdaRuleSetOf(report(fda({ ruleSetVersion: '2' }), cisa({})))).toBe('2')
        expect(fdaRuleSetOf(report(fda({ key: 'fda-premarket', ruleSetVersion: '3' }), fda({ ruleSetVersion: '3' })))).toBeNull()
    })
    it('(f) cisa-2026 with 9, fda without', () => expect(fdaRuleSetOf(report(cisa({ ruleSetVersion: '9' }), fda({})))).toBeNull())
    it('(g) not JSON, null JSON, a JSON string, profiles not an array: null, no throw; a null profile entry is skipped', () => {
        expect(fdaRuleSetOf('not json')).toBeNull()
        expect(fdaRuleSetOf('null')).toBeNull()
        expect(fdaRuleSetOf('"text"')).toBeNull()
        expect(fdaRuleSetOf('{"profiles":{"key":"fda","ruleSetVersion":"1"}}')).toBeNull()
        expect(fdaRuleSetOf('{"profiles":[null,{"key":"fda","ruleSetVersion":"1"}]}')).toBe('1')
    })
    it('headers', () => {
        expect(checkRerunHeader('Stored', 'rearm-cli 26.11.7', report(fda({ ruleSetVersion: '1' }))))
            .toBe('Stored (rearm-cli 26.11.7, FDA checker rule set 1)')
        expect(checkRerunHeader('Now', 'x', report(fda({})))).toBe('Now (x)')
    })
})

describe('summaryLine', () => {
    const profile = (pass: number, fail: number, notAssessed: number, errors: number): any =>
        ({ summary: { pass, fail, notAssessed, errors } })

    // T-5
    it('leaves zero groups out except passed', () => {
        expect(summaryLine(profile(0, 0, 0, 0))).toBe('0 passed')
        expect(summaryLine(profile(9, 1, 0, 0))).toBe('9 passed, 1 failed')
    })

    it('names all four groups when none is zero', () => {
        expect(summaryLine(profile(2, 2, 1, 1))).toBe('2 passed, 2 failed, 1 not assessed, 1 errors')
    })
})

describe('buildReleaseScoreVariables', () => {
    const defaults: ReleaseScoreForm = {
        release: 'r-1',
        tldOnly: true,
        ignoreDev: false,
        selectedBomStructureType: 'FLAT',
        selectedRebomType: '',
        computedExcludeCoverageTypes: [],
        exportMetadataArgsUnsupported: true,
        excludeFileComponents: false,
        includeDevClassified: false,
    }

    // T-6
    it('maps the default form as exportReleaseSbom does, with both profiles and no mediaType', () => {
        const v = buildReleaseScoreVariables(defaults)
        expect(v).toEqual({
            release: 'r-1',
            tldOnly: true,
            ignoreDev: false,
            structure: 'FLAT',
            belongsTo: null,
            excludeCoverageTypes: null,
            excludeFileComponents: null,
            profiles: ['cisa-2026', 'fda-premarket'],
        })
        expect('mediaType' in v).toBe(false)
    })

    it('maps a full form, the two metadata flags null when the server takes them', () => {
        const v = buildReleaseScoreVariables({
            ...defaults,
            tldOnly: false,
            ignoreDev: true,
            selectedBomStructureType: 'HIERARCHICAL',
            selectedRebomType: 'DELIVERABLE',
            computedExcludeCoverageTypes: ['DEV', 'TEST'],
            exportMetadataArgsUnsupported: false,
            excludeFileComponents: true,
        })
        expect(v).toEqual({
            release: 'r-1',
            tldOnly: false,
            ignoreDev: true,
            structure: 'HIERARCHICAL',
            belongsTo: 'DELIVERABLE',
            excludeCoverageTypes: ['DEV', 'TEST'],
            includeSupportMetadata: null,
            includeInternalMetadata: null,
            excludeFileComponents: true,
            profiles: ['cisa-2026', 'fda-premarket'],
        })
        expect('mediaType' in v).toBe(false)
    })

    // T-14 (SCORE-21, SCORE-12 ADR-3): the score has no metadata switches and follows the
    // organization setting, so the modal's switches never reach it, whatever they and the org say.
    it('sends both metadata flags as null for every org setting and switch value, file flag or not', () => {
        for (const orgSupportInjectionEnabled of [false, true]) {
            for (const includeSupportMetadata of [false, true]) {
                for (const excludeFileComponents of [false, true]) {
                    const form = { ...defaults, exportMetadataArgsUnsupported: false, excludeFileComponents,
                        orgSupportInjectionEnabled, includeSupportMetadata, includeInternalMetadata: includeSupportMetadata }
                    const v = buildReleaseScoreVariables(form as ReleaseScoreForm)
                    const label = JSON.stringify(form)
                    expect('includeSupportMetadata' in v, label).toBe(true)
                    expect(v.includeSupportMetadata, label).toBeNull()
                    expect('includeInternalMetadata' in v, label).toBe(true)
                    expect(v.includeInternalMetadata, label).toBeNull()
                    expect(v.excludeFileComponents, label).toBe(excludeFileComponents ? true : null)
                }
            }
        }
    })

    it('sends neither metadata key when the server rejects the metadata arguments', () => {
        for (const includeSupportMetadata of [false, true]) {
            const form = { ...defaults, exportMetadataArgsUnsupported: true, orgSupportInjectionEnabled: true, includeSupportMetadata }
            const v = buildReleaseScoreVariables(form as ReleaseScoreForm)
            expect('includeSupportMetadata' in v).toBe(false)
            expect('includeInternalMetadata' in v).toBe(false)
        }
    })

    // FDAW-280 U4: the Dev switch adds its key only when on; the key picks the query.
    it('adds includeDevClassifiedComponents true only when the form asks, the key absent otherwise', () => {
        for (const exportMetadataArgsUnsupported of [false, true]) {
            for (const excludeFileComponents of [false, true]) {
                const off = buildReleaseScoreVariables({ ...defaults, exportMetadataArgsUnsupported, excludeFileComponents })
                const on = buildReleaseScoreVariables({ ...defaults, exportMetadataArgsUnsupported, excludeFileComponents, includeDevClassified: true })
                const label = `metadata unsupported ${exportMetadataArgsUnsupported}, files ${excludeFileComponents}`
                expect('includeDevClassifiedComponents' in off, label).toBe(false)
                expect(on.includeDevClassifiedComponents, label).toBe(true)
                const { includeDevClassifiedComponents: _dev, ...rest } = on
                expect(rest, label).toEqual(off)
            }
        }
    })

    it('releaseScoreUsesDevSwitch is true exactly when the key is present', () => {
        expect(releaseScoreUsesDevSwitch(buildReleaseScoreVariables(defaults))).toBe(false)
        expect(releaseScoreUsesDevSwitch(buildReleaseScoreVariables({ ...defaults, includeDevClassified: true }))).toBe(true)
        expect(releaseScoreUsesDevSwitch({ includeDevClassifiedComponents: null })).toBe(true)
        expect(releaseScoreUsesDevSwitch({})).toBe(false)
    })

    it('returns a fresh profiles array each time', () => {
        const a = buildReleaseScoreVariables(defaults)
        a.profiles.push('x')
        expect(buildReleaseScoreVariables(defaults).profiles).toEqual(['cisa-2026', 'fda-premarket'])
    })
})

// --- Apollo v4 error shapes, as graphqlDriftFallback.spec.ts builds them ---
function scoreError (reason: string, message = 'server says why'): any {
    const err: any = new Error(message)
    err.errors = [{ message, extensions: { code: 'SBOM_SCORE_ERROR', reason, classification: 'BAD_REQUEST' } }]
    return err
}
function notAuthorized (): any {
    const err: any = new Error('Not authorized')
    err.errors = [{ message: 'Not authorized', extensions: { classification: 'INTERNAL_ERROR' } }]
    return err
}
function driftError (): any {
    const err: any = new Error("Validation error of type FieldUndefined: Field 'releaseSbomScore' in type 'Query' is undefined")
    err.errors = [{ message: err.message, extensions: { classification: 'ValidationError' } }]
    return err
}
function httpError (status: number): any {
    const err: any = new Error(`Response not successful: Received status code ${status}`)
    err.statusCode = status
    return err
}
function abortError (): any {
    const err: any = new Error('The operation was aborted')
    err.name = 'AbortError'
    return err
}

describe('classifySbomScoreError', () => {
    // T-7: every row of design 3.6.
    it.each([
        ['UNKNOWN_PROFILE', 'The server does not know the profiles this UI asked for (cisa-2026, fda-premarket). Update the server. server says why', false],
        ['INPUT_TOO_LARGE', 'This SBOM is too large to score on this server. server says why', false],
        ['INPUT_REFUSED', 'The scoring engine cannot score this document: server says why', false],
        ['NOT_SCORABLE', 'This artifact is not a scorable SBOM: server says why', false],
        ['TIMEOUT', SBOM_SCORE_TIMEOUT_MESSAGE, true],
        ['SCORING_UNAVAILABLE', 'SBOM scoring is not available on this server right now (the scoring engine is missing on this server\'s platform, for example arm64, or the scoring service is down).', true],
        ['SCORING_FAILED', 'The scoring engine failed: server says why', true],
    ])('reason %s', (reason, message, retryable) => {
        expect(classifySbomScoreError(scoreError(reason))).toEqual({ kind: reason, reason, message, retryable })
    })

    it('does not append the server message where 3.6 does not say so', () => {
        expect(classifySbomScoreError(scoreError('TIMEOUT')).message).not.toContain('server says why')
        expect(classifySbomScoreError(scoreError('SCORING_UNAVAILABLE')).message).not.toContain('server says why')
    })

    it('Not authorized without a code', () => {
        expect(classifySbomScoreError(notAuthorized())).toEqual({
            kind: 'NOT_AUTHORIZED',
            message: 'You are not authorized to score this SBOM (it needs the permission to download it).',
            retryable: false,
        })
    })

    it('a server without the queries (schema drift)', () => {
        expect(classifySbomScoreError(driftError())).toEqual({
            kind: 'NOT_AVAILABLE', message: 'SBOM scoring is not available on this server.', retryable: false,
        })
    })

    it('an HTTP 504 and an aborted request read as the timeout', () => {
        for (const err of [httpError(504), abortError()]) {
            expect(classifySbomScoreError(err)).toMatchObject({ kind: 'TIMEOUT', message: SBOM_SCORE_TIMEOUT_MESSAGE, retryable: true })
        }
    })

    it('an HTTP 413 (request over the server body limit) reads as too large', () => {
        expect(classifySbomScoreError(httpError(413))).toEqual({
            kind: 'INPUT_TOO_LARGE', reason: 'INPUT_TOO_LARGE', message: 'This SBOM is too large to score on this server.', retryable: false,
        })
    })

    it('a report this UI cannot read', () => {
        expect(classifySbomScoreError(parseError(fixtureText('version-2')))).toEqual({
            kind: 'PARSE', message: 'unsupported report version 2; update ReARM UI', retryable: false,
        })
    })

    it('anything else, with an unknown reason too', () => {
        expect(classifySbomScoreError(httpError(500))).toEqual({
            kind: 'OTHER', message: 'Scoring failed: Response not successful: Received status code 500', retryable: true,
        })
        expect(classifySbomScoreError(scoreError('SOMETHING_NEW', 'odd'))).toMatchObject({ kind: 'OTHER', retryable: true })
        expect(classifySbomScoreError(scoreError('toString', 'odd'))).toMatchObject({ kind: 'OTHER', retryable: true })
    })
})

describe('rawReportFileName', () => {
    // T-8
    it('names the kind, the first 8 characters of the id and the date', () => {
        expect(rawReportFileName('release', '0123456789abcdef-0000', new Date('2026-10-07T12:00:00Z')))
            .toBe('sbom-score-release-01234567-2026-10-07.json')
        expect(rawReportFileName('artifact', 'abcdefgh-ijkl')).toMatch(/^sbom-score-artifact-abcdefgh-\d{4}-\d{2}-\d{2}\.json$/)
    })
})
