// The fixed texts of the package rules: what each state says, when the page asks before a save and what it asks.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { formatTime } from './licensePolicy'
import {
    RULE_EXAMPLES, RULE_HELP, hasRefusedRule, isLongCheck, isRuleSetSettling, longCheckAdvice, missesFurtherCpes, ruleConfirmText, ruleErrorText,
    ruleNeedsConfirmation, ruleStateTagType, ruleStateText, stateRule, deleteRuleText, usedWorkText, workText,
    type DtrackComponentRule, type DtrackComponentRuleSet
} from './dtrackRules'

const AT = '2026-12-01T10:00:00Z'
const WAIT = 'Until it is applied, packages scanned for the first time stay on Scan pending.'
const rule = (over: any = {}): DtrackComponentRule => ({ id: 'r1', name: 'First', description: null, expression: 'vulns.exists(v, v.is_kev)',
    violationType: 'OPERATIONAL', status: 'ACTIVE', syncState: 'IN_EFFECT', refusal: null, followsCpe: true, work: 1200,
    workPerVulnerability: 30, workPart: null, ...over })
const set = (over: any = {}, rules = [rule(over.rule)]): DtrackComponentRuleSet => {
    const { rule: _rule, ...rest } = over
    return { revision: 3, rules, unreadable: false, maxRules: 50, lastError: null, appliedAt: AT, groups: 1200, groupsNotJudged: 0,
        groupsFailing: 0, groupsAtRest: 0, dataLoading: false, waitingSince: null, usedWork: 1200, maxWork: 1000000,
        usedWorkPerVulnerability: 30, maxWorkPerVulnerability: 5000, ...rest }
}
const textOf = (syncState: string, over: any = {}, isShared = false) => ruleStateText(rule({ syncState }), set({ ...over, rule: { syncState } }), isShared)

beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(new Date('2026-12-01T12:00:00Z')) })
afterEach(() => { vi.useRealTimers() })

describe('what a state says', () => {
    it('switched off, waiting for the instance, saved', () => {
        expect(textOf('DISABLED')).toBe('Switched off. Dependency-Track does not evaluate it.')
        expect(textOf('INSTANCE_NOT_READY')).toBe('The internal Dependency-Track is not ready. The rule is applied when it is. '
            + `Releases show the earlier result. ${WAIT}`)
        expect(textOf('PENDING')).toBe(`Saved. ReARM applies it at its next pass. Releases show the earlier result. ${WAIT}`)
    })

    it('on a shared instance new packages wait in all organizations', () => {
        for (const state of ['PENDING', 'FAILED', 'INSTANCE_NOT_READY']) {
            expect(textOf(state, {}, true), state).toContain('stay on Scan pending in all organizations on this instance.')
        }
    })

    it('a refused rule is not applied and holds no new packages', () => {
        const text = textOf('REFUSED', {}, true)
        expect(text).toContain('The rule is refused and not applied.')
        expect(text).not.toContain('Scan pending')
        expect(text).not.toContain('keeps trying')
    })

    it.each([
        ['UNREACHABLE', 'Dependency-Track did not answer. ReARM keeps trying.'],
        ['UNEXPECTED_RESPONSE', 'Dependency-Track gave an answer ReARM does not expect. ReARM keeps trying; the backend log has the request.'],
        ['POLICY_TOO_LARGE', 'because the license policy of this Dependency-Track cannot be applied:'],
        ['LICENSE_UNKNOWN_TO_DTRACK', 'because the license policy of this Dependency-Track cannot be applied:'],
        ['A_LATER_ERROR', 'A_LATER_ERROR'],
        [null, 'The rules are not applied yet. ReARM keeps trying.']
    ])('failed with %s', (lastError, part) => {
        const text = textOf('FAILED', { lastError })
        expect(text).toContain('The rules are not applied yet')
        expect(text).toContain(part)
        expect(text).toContain(WAIT)
        expect(text).not.toContain('refused')
    })

    it('checking counts the groups, with the one waiting longest when there is one', () => {
        expect(textOf('REEVALUATING', { groupsNotJudged: 1100 })).toBe(`Applied ${formatTime(AT)}. Dependency-Track has not yet checked `
            + '1,100 of 1,200 groups of packages. Releases show the earlier result for those.')
        expect(textOf('REEVALUATING', { groupsNotJudged: 1, waitingSince: AT })).toContain(`The one waiting longest was sent ${formatTime(AT)}.`)
        expect(textOf('REEVALUATING', { appliedAt: null })).toMatch(/^Applied\. /)
    })

    it('failing names the active rule that needs the most work, not a refused or disabled one', () => {
        const rules = [rule({ syncState: 'EVALUATION_FAILING', name: 'Cheap', work: 5 }),
            rule({ syncState: 'EVALUATION_FAILING', name: 'Same work', work: 900, workPerVulnerability: 1 }),
            rule({ syncState: 'EVALUATION_FAILING', name: 'Costly', work: 900, workPerVulnerability: 4000 }),
            rule({ syncState: 'EVALUATION_FAILING', name: 'No bound', work: null, workPerVulnerability: null }),
            rule({ syncState: 'REFUSED', name: 'Refused', work: 99999 }), rule({ syncState: 'DISABLED', name: 'Off', work: 99999 })]
        const text = ruleStateText(rules[0], set({ groupsFailing: 2, groupsNotJudged: 3 }, rules))
        expect(text).toContain('Dependency-Track gave no result for 2 of 1,200 groups of packages, twice or more in a row (3 are not checked')
        expect(text).toContain('The active rule that needs the most work is "Costly": 900 for one package, 4,000 for each of its vulnerabilities.')
        const unbound = [rule({ syncState: 'EVALUATION_FAILING', work: null, workPerVulnerability: null })]
        expect(ruleStateText(unbound[0], set({}, unbound))).not.toContain('needs the most work')
    })

    it('in effect, with every added sentence', () => {
        expect(textOf('IN_EFFECT')).toBe('In effect.')
        const text = textOf('IN_EFFECT', { dataLoading: true, lastError: 'UNREACHABLE', groupsAtRest: 1 })
        expect(text).toContain('still loading its vulnerability data')
        expect(text).toContain('1 group of packages is not read at present')
        expect(text.length).toBeGreaterThan(textOf('IN_EFFECT', { dataLoading: true, groupsAtRest: 1 }).length)
        expect(textOf('IN_EFFECT', { groupsAtRest: 1500 })).toContain('1,500 groups of packages are not read at present')
        for (const state of ['REEVALUATING', 'EVALUATION_FAILING']) expect(textOf(state, { dataLoading: true }), state).toContain('still loading')
        for (const state of ['PENDING', 'REFUSED', 'DISABLED']) expect(textOf(state, { dataLoading: true }), state).not.toContain('still loading')
    })

    it('says how many packages no rule is evaluated for', () => {
        expect(textOf('IN_EFFECT', { packagesNotSent: 0 })).toBe('In effect.')
        expect(textOf('IN_EFFECT', { packagesNotSent: 1 })).toBe('In effect, except for 1 package. 1 package is not sent to this Dependency-Track, so no rule is '
            + 'evaluated for it. The scan status of an SBOM names its own.')
        expect(textOf('IN_EFFECT', { packagesNotSent: 1200 })).toContain('In effect, except for 1,200 packages. 1,200 packages are not sent to this Dependency-Track, so no rule is evaluated for them.')
        expect(textOf('REEVALUATING', { packagesNotSent: 2 })).toContain('2 packages are not sent')
        expect(textOf('PENDING', { packagesNotSent: 2 })).not.toContain('not sent')
    })

    it('a check that keeps failing can come from what is tried again, also when no whole package is left out', () => {
        const ends = 'This state can come from that, and then it ends by itself. If it does not, and a rule was added or changed shortly before this began, switch it off'
        for (const packagesNotSent of [0, 2]) {
            const text = textOf('EVALUATION_FAILING', { packagesNotSent })
            expect(text).toContain('Packages that are not sent, or are sent without a CPE or their license, are tried again')
            expect(text).toContain(ends)
        }
        const older = textOf('EVALUATION_FAILING')
        expect(older).toContain('are not updated. If a rule was added or changed shortly before this began, switch it off')
        expect(older).not.toContain('ends by itself')
    })

    it('the advice on a long check makes an exception for what is tried again', () => {
        for (const packagesNotSent of [0, 2]) {
            const text = longCheckAdvice(set({ packagesNotSent }))
            expect(text).toContain('the number can stand still for an hour or more, and it ends by itself')
            expect(text).toContain('If that number has not gone down for 30 minutes, no vulnerability data is being loaded and no such '
                + 'packages are being tried again, disable the rule')
        }
        const older = longCheckAdvice(set())
        expect(older).toContain('If that number has not gone down for 30 minutes and no vulnerability data is being loaded, disable the rule')
        expect(older).not.toContain('tried again')
    })

    it('a state of a later backend by its name', () => expect(textOf('A_LATER_STATE')).toBe('A_LATER_STATE'))

    it('is green only when nothing is missing', () => {
        const type = (syncState: string, over: any = {}) => ruleStateTagType(rule({ syncState }), set(over))
        expect(type('IN_EFFECT')).toBe('success')
        expect(type('IN_EFFECT', { groupsAtRest: 1 })).toBe('warning')
        expect(type('IN_EFFECT', { packagesNotSent: 1 })).toBe('warning')
        expect(['REFUSED', 'FAILED', 'EVALUATION_FAILING'].map(s => type(s))).toEqual(['error', 'error', 'error'])
        expect(['PENDING', 'REEVALUATING', 'INSTANCE_NOT_READY', 'A_LATER_STATE'].map(s => type(s))).toEqual(Array(4).fill('warning'))
        expect(type('DISABLED')).toBe('default')
    })
})

describe('the whole list', () => {
    it('its state is that of a rule that is neither switched off nor refused', () => {
        const rules = [rule({ syncState: 'DISABLED' }), rule({ syncState: 'REFUSED' }), rule({ syncState: 'PENDING' })]
        expect(stateRule(set({}, rules))).toBe(rules[2])
        expect(stateRule(set({}, rules.slice(0, 2)))).toBeUndefined()
    })

    it('is read again while something is under way', () => {
        for (const s of ['PENDING', 'FAILED', 'REEVALUATING', 'EVALUATION_FAILING']) expect(isRuleSetSettling(set({ rule: { syncState: s } })), s).toBe(true)
        for (const s of ['IN_EFFECT', 'REFUSED', 'DISABLED', 'INSTANCE_NOT_READY']) expect(isRuleSetSettling(set({ rule: { syncState: s } })), s).toBe(false)
    })

    it('gives the advice after half an hour of waiting, or when the check keeps failing', () => {
        const long = (syncState: string, waitingSince: string | null) => isLongCheck(rule({ syncState }), set({ waitingSince }))
        expect(long('REEVALUATING', '2026-12-01T11:29:00Z')).toBe(true)
        expect(long('REEVALUATING', '2026-12-01T11:31:00Z')).toBe(false)
        expect(long('REEVALUATING', null)).toBe(false)
        expect(long('EVALUATION_FAILING', null)).toBe(true)
        expect(long('IN_EFFECT', AT)).toBe(false)
    })

    it('says what is used, and when refused rules are not in it', () => {
        expect(usedWorkText(set())).toBe('1 of at most 50 rules. Work of the active rules: 1,200 of 1,000,000 for one package, 30 of 5,000 for '
            + 'each of its vulnerabilities.')
        expect(workText(rule({ work: null }))).toBe('')
        expect(hasRefusedRule(set({ rule: { syncState: 'REFUSED' } }))).toBe(true)
        expect(hasRefusedRule(set())).toBe(false)
    })

    it('says that further CPEs are not seen only for a rule that reads vulnerabilities and more', () => {
        expect(missesFurtherCpes(rule())).toBe(false)
        expect(missesFurtherCpes(rule({ followsCpe: false }))).toBe(true)
        expect(missesFurtherCpes(rule({ followsCpe: false, expression: 'component.name == "a"' }))).toBe(false)
    })

    it('places an error in the expression when it has a place', () => {
        const e = { ruleIndex: 0, field: 'expression', message: 'bad' }
        expect(ruleErrorText({ ...e, line: 2, column: 5 })).toBe('Line 2, column 5: bad')
        expect(ruleErrorText({ ...e, line: 2, column: null })).toBe('Line 2: bad')
        expect(ruleErrorText({ ...e, line: null, column: null })).toBe('bad')
    })
})

describe('the question before a save', () => {
    it.each([
        ['a new rule', undefined, {}, true],
        ['a new rule that is off', undefined, { status: 'DISABLED' }, false],
        ['switched on', { status: 'DISABLED' }, {}, true],
        ['switched off', {}, { status: 'DISABLED' }, false],
        ['another expression', {}, { expression: 'true' }, true],
        ['another expression of a rule that is off', { status: 'DISABLED' }, { status: 'DISABLED', expression: 'true' }, false],
        ['another type', {}, { violationType: 'SECURITY' }, true],
        ['renamed', {}, { name: 'Other' }, false],
        ['described', {}, { description: 'Other' }, false]
    ])('%s', (_name, stored: any, next: any, asks) => {
        expect(ruleNeedsConfirmation(stored && rule(stored), rule(next))).toBe(asks)
    })

    it('says how many organizations it reaches, and who sees the name', () => {
        expect(ruleConfirmText('OPERATIONAL', 1)).toContain('every package of the 1 organization that uses this Dependency-Track. ')
        expect(ruleConfirmText('OPERATIONAL', 1)).toContain('Every match is an operational violation on each release')
        expect(ruleConfirmText('OPERATIONAL', 1)).not.toContain('Members')
        expect(ruleConfirmText('LICENSE', 3)).toContain('every package of the 3 organizations that use this Dependency-Track. ')
        expect(ruleConfirmText('LICENSE', 3)).toContain('Every match is a license violation')
        expect(ruleConfirmText('LICENSE', 3)).toContain('Members of all these organizations can see the name of the rule.')
        expect(ruleConfirmText('SECURITY', 0)).toContain('No organization uses this Dependency-Track yet')
    })

    it('a delete says what goes, and that violations go only for a rule that is on', () => {
        expect(deleteRuleText(rule())).toContain('Its violations are removed from releases as the packages')
        expect(deleteRuleText(rule(), true)).toContain('Its violations are removed from releases of all organizations that use this Dependency-Track as the')
        expect(deleteRuleText(rule({ syncState: 'DISABLED' }))).not.toContain('violations')
    })
})

describe('the help', () => {
    it('says what a rule on publication dates can miss, and how often the license expression can be checked', () => {
        const help = RULE_HELP.join('\n')
        expect(help).toContain('for a new package often only after its first check, so a rule on them can miss it until the package is checked again')
        expect(help).toContain('A rule can check the license expression once')
        expect(help).toContain('the Finding Analysis page does not show the names.')
        expect(help).not.toContain('Vulnerability Analysis')
    })

    it('has texts that differ, and examples that do not read what Dependency-Track does not get', () => {
        expect(new Set(RULE_HELP).size).toBe(RULE_HELP.length)
        expect(RULE_EXAMPLES).toHaveLength(4)
        for (const e of RULE_EXAMPLES) expect(e.expression, e.text).not.toMatch(/\bproject\b|depends_on|dependency_of|version_distance/)
    })
})
