import { describe, expect, it, vi } from 'vitest'
import {
    GAP_EMPTY_LIST_TEXT, GAP_ORG_WRITE_SENTENCE, actionsOf, attestationOf,
    bulkPrefillOf, chipLabel, devClause, devLine, filterOf, headline, loadReleaseSupportGaps, missingLabel, rulePrefillFromQuery,
    rulePrefillOf, ruleRouteOf, sourceLabel, sourceRowText, sourcesTruncationLine, supportFixLanding, truncationLine,
    withdrawnLine, RELEASE_SUPPORT_GAPS_QUERY
} from './supportGaps'
import { ACT_UUID, RULE_UUID, bulkGroup, missing, ruleGroup, summary } from './supportGapsFixtures'

// FDAW-22 rows 12 and 13: every text of 3.7 and the action matrix of 3.6 item 4.

describe('headline', () => {
    it('SUPPORT_DATA names each source and the missing count, zero parts left out', () => {
        expect(headline(summary('SUPPORT_DATA'))).toBe('412 of 475 components have a support assessment: 380 by rule,'
            + ' 32 entered one by one. 63 have none.')
    })

    it('SUPPORT_DATA with nothing filled', () => {
        expect(headline(summary('SUPPORT_DATA', { filled: 0, missing: 475, sources: [] })))
            .toBe('None of the 475 components has a support assessment yet.')
    })

    it('SUPPORT_DATA appends the dev clause when the dev share is not zero', () => {
        expect(headline(summary('SUPPORT_DATA', { missingDev: 7 }))).toBe('412 of 475 components have a support'
            + ' assessment: 380 by rule, 32 entered one by one. 63 have none. 7 of them are classified Dev: out of the SBOM'
            + ' of TEA publications and FDA packages, and of the release SBOM export unless it includes components'
            + ' classified Dev; the VDR lists them.')
    })

    it('uses the singular for 1', () => {
        expect(headline(summary('SUPPORT_DATA', { total: 2, filled: 1, missing: 1, missingDev: 1,
            sources: [{ kind: 'MANUAL', count: 1 }] }))).toBe('1 of 2 components has a support assessment: 1 entered one'
            + ' by one. 1 has none. 1 of them is classified Dev: out of the SBOM of TEA publications and FDA packages, and'
            + ' of the release SBOM export unless it includes components classified Dev; the VDR lists them.')
    })

    it('END_OF_SUPPORT splits dated and justified unknowns', () => {
        const f = summary('END_OF_SUPPORT', { filled: 100, missing: 375, sources: [
            { kind: 'MANUAL', count: 10, basis: 'DATE' }, { kind: 'STATED', count: 20, basis: 'DATE' },
            bulkGroup({ count: 50, basis: 'UNKNOWN', reason: 'COMMUNITY_PROJECT' }),
            ruleGroup({ count: 20, basis: 'UNKNOWN', reason: 'NO_COMMITTED_END_OF_SUPPORT' })] })
        expect(headline(f)).toBe('100 of 475 components have an end of support: 30 dated, 70 justified unknowns'
            + ' (50 by bulk assessment, 20 by rule). 375 have neither.')
    })

    it('SUPPLIER carries the precedence sentences, also when nothing is filled', () => {
        expect(headline(summary('SUPPLIER', { sources: [bulkGroup({ count: 2 })], filled: 2, missing: 473 })))
            .toBe('2 of 475 components have a supplier held in ReARM: 2 by bulk. A supplier entered in ReARM (one by'
                + ' one or by bulk) replaces the SBOM\'s; a rule\'s supplier is used only where the SBOM names none. The'
                + ' check on the draft counts the suppliers the SBOM itself names.')
        expect(headline(summary('SUPPLIER', { filled: 0, missing: 475, sources: [] })))
            .toBe('None of the 475 components has a supplier held in ReARM. A supplier entered in ReARM (one by one or'
                + ' by bulk) replaces the SBOM\'s; a rule\'s supplier is used only where the SBOM names none. The check'
                + ' on the draft counts the suppliers the SBOM itself names.')
    })

    it('an empty release', () => {
        expect(headline(summary('SUPPLIER', { total: 0, filled: 0, missing: 0 })))
            .toBe('This release has no components to assess.')
    })

    // 3.7a (round 3, T-3): the constants' own values, as literals.
    it('the gap empty list text', () => {
        expect(GAP_EMPTY_LIST_TEXT).toBe('The group may have changed since the Gaps view loaded; reload the Gaps view'
            + ' for the current counts.')
    })
})

describe('source and missing labels', () => {
    it('RULE with each state', () => {
        expect(sourceLabel(ruleGroup())).toBe('rule npm maintained v3')
        expect(sourceLabel(ruleGroup({ rule: { uuid: RULE_UUID, name: 'r', version: 1, currentVersion: 2, state: 'APPLYING' } })))
            .toBe('rule r v1 (applying)')
        expect(sourceLabel(ruleGroup({ rule: { uuid: RULE_UUID, name: 'r', version: 1, currentVersion: 2, state: 'OLDER_VERSION' } })))
            .toBe('rule r v1 (written by v1; the rule is now v2 and no longer updates these)')
        expect(sourceLabel(ruleGroup({ rule: { uuid: RULE_UUID, name: 'r', version: 2, currentVersion: 2, state: 'DISABLED' } })))
            .toBe('rule r v2 (rule disabled)')
        expect(sourceLabel(ruleGroup({ rule: { uuid: RULE_UUID, name: null, version: 2, currentVersion: null, state: 'DISABLED' } })))
            .toBe('a rule that no longer exists')
    })

    it('BULK with each selector form, MANUAL and STATED', () => {
        expect(sourceLabel(bulkGroup())).toBe('bulk assessment of ecosystem npm on 2026-11-30 by Dana')
        expect(sourceLabel(bulkGroup({ bulkAct: { uuid: ACT_UUID, kind: 'SUPPORT', form: 'NAMESPACE', type: 'npm',
            namespace: '@acme', assertedByName: null, assertedDate: '2026-12-01T00:00:00Z' } })))
            .toBe('bulk assessment of npm/@acme on 2026-12-01')
        expect(sourceLabel(bulkGroup({ bulkAct: { uuid: ACT_UUID, kind: 'SUPPORT', form: 'EXPLICIT', type: null,
            namespace: null, assertedByName: 'Dana', assertedDate: '2026-12-01T00:00:00Z' } })))
            .toBe('bulk assessment of selected components on 2026-12-01 by Dana')
        expect(sourceLabel({ kind: 'MANUAL', count: 1 })).toBe('entered one by one')
        expect(sourceLabel({ kind: 'STATED', count: 1, basis: 'DATE' }))
            .toBe('dated, from the supplier\'s SBOM or enrichment, not attested')
        expect(sourceRowText({ kind: 'MANUAL', count: 32 })).toBe('entered one by one: 32')
    })

    it('END_OF_SUPPORT basis prefix uses the justified-unknown label', () => {
        expect(sourceLabel(ruleGroup({ basis: 'UNKNOWN', reason: 'COMMUNITY_PROJECT' })))
            .toBe('Community project, no support commitment, rule npm maintained v3')
    })

    it('missing rows', () => {
        expect(missingLabel(missing('npm', 'TYPE', null, 40))).toBe('npm: 40')
        expect(missingLabel(missing(null, 'TYPE', null, 3))).toBe('not a package URL: 3')
        expect(missingLabel(missing('npm', 'NAMESPACE', '@acme', 30))).toBe('npm/@acme: 30')
        expect(missingLabel(missing('npm', 'NO_NAMESPACE', null, 10))).toBe('npm, no namespace: 10')
        expect(missingLabel({ kind: 'MISSING_DEV', count: 4 })).toBe('classified Dev (out of the SBOM of TEA publications'
            + ' and FDA packages, and by default of the release SBOM export): 4')
    })

    it('withdrawn and truncation lines', () => {
        expect(withdrawnLine(2)).toBe('2 components hold an end of support on a withdrawn assessment. A bulk assessment that records'
            + ' only a justified unknown skips them. Any other bulk assessment attests them again as a whole:'
            + ' what they held becomes current again, except what the assessment gives, and one that gives a'
            + ' justified unknown fails on each that holds a date. To change one alone, edit it.')
        expect(withdrawnLine(1)).toBe('1 component holds an end of support on a withdrawn assessment. A bulk assessment that records'
            + ' only a justified unknown skips it. Any other bulk assessment attests it again as a whole: what'
            + ' it held becomes current again, except what the assessment gives, and one that gives a justified'
            + ' unknown fails on it if it holds a date. To change it alone, edit it.')
        expect(truncationLine(summary('SUPPORT_DATA'))).toBeNull()
        expect(truncationLine(summary('SUPPORT_DATA', { missingByNamespaceTruncated: true, missingByNamespaceRest: 41,
            missingByNamespaceRestGroups: 9 }))).toBe('and 41 more components in 9 more namespaces; show an ecosystem'
            + ' to page through them')
        expect(sourcesTruncationLine(summary('SUPPORT_DATA', { sourcesTruncated: true, sourcesRest: 1 })))
            .toBe('and 1 more component filled in other ways')
    })
})

describe('chipLabel', () => {
    it('names the tab and the group', () => {
        expect(chipLabel('SUPPORT_DATA', ruleGroup({ rule: { uuid: RULE_UUID, name: 'r', version: 1, currentVersion: 2, state: 'OLDER_VERSION' } })))
            .toBe('Support assessment: rule r v1')
        expect(chipLabel('END_OF_SUPPORT', { kind: 'WITHDRAWN', count: 1, basis: 'DATE' }))
            .toBe('End of support: dated, on a withdrawn assessment')
        expect(chipLabel('SUPPORT_DATA', { kind: 'MISSING_DEV', count: 1 })).toBe('Support assessment: none, classified Dev')
        expect(chipLabel('SUPPLIER', missing('npm'))).toBe('Supplier held in ReARM: none, npm')
        expect(chipLabel('SUPPLIER', missing(null))).toBe('Supplier held in ReARM: none, not a package URL')
        expect(chipLabel('SUPPLIER', missing('npm', 'NAMESPACE', '@acme'))).toBe('Supplier held in ReARM: none, npm/@acme')
        expect(chipLabel('END_OF_SUPPORT', missing('npm', 'NO_NAMESPACE'))).toBe('End of support: none, npm without a namespace')
     })

    // Round 3, T-2: an UNKNOWN basis with no reason (always so for WITHDRAWN) never leaves an empty reason.
    it('a withdrawn group reads dated or justified unknown, never a bare comma', () => {
        expect(sourceLabel({ kind: 'WITHDRAWN', count: 1, basis: 'DATE' })).toBe('dated, on a withdrawn assessment')
        expect(sourceLabel({ kind: 'WITHDRAWN', count: 3, basis: 'UNKNOWN' }))
            .toBe('justified unknown, on a withdrawn assessment')
        expect(chipLabel('END_OF_SUPPORT', { kind: 'WITHDRAWN', count: 3, basis: 'UNKNOWN' }))
            .toBe('End of support: justified unknown, on a withdrawn assessment')
        expect(chipLabel('END_OF_SUPPORT', ruleGroup({ basis: 'UNKNOWN', reason: null })))
            .toBe('End of support: justified unknown, rule npm maintained v3')
        expect(sourceLabel(ruleGroup({ basis: 'UNKNOWN', reason: null }))).toMatch(/^justified unknown, rule npm maintained v3/)
    })

    it('no label of any kind, basis and reason starts with a comma or holds an empty part', () => {
        const kinds = ['RULE', 'BULK', 'MANUAL', 'STATED', 'WITHDRAWN', 'MISSING_DEV', 'MISSING'] as const
        const bases = [null, 'DATE', 'UNKNOWN'] as const
        const reasons = [null, 'COMMUNITY_PROJECT', 'NO_COMMITTED_END_OF_SUPPORT', 'SUPPLIER_PUBLISHES_NO_DATE', 'OTHER']
        const facts = ['SUPPORT_DATA', 'END_OF_SUPPORT', 'SUPPLIER'] as const
        let checked = 0
        for (const kind of kinds) {
            for (const basis of bases) {
                for (const reason of reasons) {
                    const g: any = kind === 'RULE' ? ruleGroup({ basis, reason } as any)
                        : kind === 'BULK' ? bulkGroup({ basis, reason } as any)
                            : kind === 'MISSING' ? missing('npm') : { kind, count: 1, basis, reason }
                    if (kind !== 'MISSING_DEV' && kind !== 'MISSING') {
                        expect(sourceLabel(g).startsWith(', '), `${kind} ${basis} ${reason}`).toBe(false)
                    }
                    for (const fact of facts) {
                        const chip = chipLabel(fact, g)
                        expect(chip.includes(': ,'), `${fact} ${kind} ${basis} ${reason}: ${chip}`).toBe(false)
                        checked++
                    }
                }
            }
        }
        expect(checked).toBe(kinds.length * bases.length * reasons.length * facts.length)
    })
})

describe('filterOf', () => {
    it('sends exactly the members each kind requires', () => {
        expect(filterOf('SUPPORT_DATA', ruleGroup())).toEqual({ fact: 'SUPPORT_DATA', kind: 'RULE', rule: RULE_UUID, ruleVersion: 3 })
        expect(filterOf('SUPPLIER', bulkGroup())).toEqual({ fact: 'SUPPLIER', kind: 'BULK', bulkAct: ACT_UUID })
        expect(filterOf('SUPPORT_DATA', { kind: 'MANUAL', count: 1 })).toEqual({ fact: 'SUPPORT_DATA', kind: 'MANUAL' })
        expect(filterOf('SUPPORT_DATA', { kind: 'MISSING_DEV', count: 1 })).toEqual({ fact: 'SUPPORT_DATA', kind: 'MISSING_DEV' })
        expect(filterOf('SUPPORT_DATA', missing('npm'))).toEqual({ fact: 'SUPPORT_DATA', kind: 'MISSING', namespaceForm: 'TYPE', type: 'npm' })
        expect(filterOf('SUPPORT_DATA', missing(null))).toEqual({ fact: 'SUPPORT_DATA', kind: 'MISSING', namespaceForm: 'TYPE' })
        expect(filterOf('SUPPLIER', missing('npm', 'NAMESPACE', '@acme')))
            .toEqual({ fact: 'SUPPLIER', kind: 'MISSING', namespaceForm: 'NAMESPACE', type: 'npm', namespaceKey: '@acme' })
        expect(filterOf('SUPPLIER', missing('npm', 'NO_NAMESPACE')))
            .toEqual({ fact: 'SUPPLIER', kind: 'MISSING', namespaceForm: 'NO_NAMESPACE', type: 'npm' })
    })

    it('END_OF_SUPPORT carries basis, and reason for an unknown', () => {
        expect(filterOf('END_OF_SUPPORT', ruleGroup({ basis: 'UNKNOWN', reason: 'OTHER' })))
            .toEqual({ fact: 'END_OF_SUPPORT', kind: 'RULE', rule: RULE_UUID, ruleVersion: 3, basis: 'UNKNOWN', reason: 'OTHER' })
        expect(filterOf('END_OF_SUPPORT', { kind: 'STATED', count: 1, basis: 'DATE' }))
            .toEqual({ fact: 'END_OF_SUPPORT', kind: 'STATED', basis: 'DATE' })
        expect(filterOf('END_OF_SUPPORT', { kind: 'WITHDRAWN', count: 1, basis: 'UNKNOWN' }))
            .toEqual({ fact: 'END_OF_SUPPORT', kind: 'WITHDRAWN', basis: 'UNKNOWN' })
    })
})

describe('actionsOf (3.6 item 4)', () => {
    const labels = (a: ReturnType<typeof actionsOf>) => a.actions.map(x => x.label)

    it('Show components always, enabled without organization write', () => {
        for (const g of [ruleGroup(), bulkGroup(), { kind: 'MANUAL', count: 1 } as const, missing(null)]) {
            const a = actionsOf('SUPPORT_DATA', g, false)
            expect(a.actions[0]).toEqual({ action: 'SHOW', label: 'Show components', disabled: false, title: '' })
        }
    })

    it('the matrix', () => {
        expect(labels(actionsOf('SUPPLIER', ruleGroup(), true))).toEqual(['Show components', 'Open SBOM rules'])
        expect(labels(actionsOf('SUPPORT_DATA', bulkGroup(), true))).toEqual(['Show components'])
        expect(labels(actionsOf('SUPPORT_DATA', { kind: 'MISSING_DEV', count: 1 }, true))).toEqual(['Show components'])
        expect(labels(actionsOf('SUPPORT_DATA', missing('npm'), true))).toEqual(['Show components', 'Make a rule for all npm', 'Bulk assessment'])
        expect(labels(actionsOf('SUPPORT_DATA', missing('npm', 'NO_NAMESPACE', null, 10), true, summary('SUPPORT_DATA'))))
            .toEqual(['Show components', 'Make a rule for all npm (40 without a support assessment)', 'Bulk assessment'])
        expect(labels(actionsOf('SUPPORT_DATA', missing('npm', 'NAMESPACE', '@acme'), true))).toEqual(['Show components', 'Make a rule', 'Bulk assessment'])
        expect(labels(actionsOf('END_OF_SUPPORT', missing('npm', 'NAMESPACE', '@acme'), true))).toEqual(['Show components', 'Bulk assessment'])
        expect(labels(actionsOf('END_OF_SUPPORT', missing('npm'), true))).toEqual(['Show components', 'Bulk assessment'])
        expect(labels(actionsOf('SUPPLIER', missing('npm', 'NAMESPACE', '@acme'), true)))
            .toEqual(['Show components', 'Make a rule', 'Set supplier for this release'])
        expect(labels(actionsOf('SUPPORT_DATA', missing(null), true))).toEqual(['Show components'])
    })

    it('a supplier ecosystem row carries the note and no write', () => {
        const a = actionsOf('SUPPLIER', missing('npm', 'NO_NAMESPACE'), true)
        expect(labels(a)).toEqual(['Show components'])
        const each = 'Each component here needs its own supplier: open the components, or make a rule by name in SBOM'
            + ' Rules.'
        expect(a.note).toBe(each)
        expect(actionsOf('SUPPLIER', missing('npm'), true).note).toBe(each)
    })

    it('every write is disabled with the sentence without organization write', () => {
        const a = actionsOf('SUPPORT_DATA', missing('npm'), false)
        expect(a.actions.slice(1).every(x => x.disabled && x.title === GAP_ORG_WRITE_SENTENCE)).toBe(true)
        expect(GAP_ORG_WRITE_SENTENCE).toContain('needs organization write access')
    })
})

describe('prefills and landings', () => {
    it('rulePrefillOf', () => {
        expect(rulePrefillOf('SUPPORT_DATA', missing('npm', 'NO_NAMESPACE'))).toEqual({ field: 'SUPPORT', form: 'TYPE', type: 'npm', namespace: '' })
        expect(rulePrefillOf('SUPPLIER', missing('npm', 'NAMESPACE', '@acme'))).toEqual({ field: 'SUPPLIER', form: 'NAMESPACE', type: 'npm', namespace: '@acme' })
        expect(rulePrefillOf('SUPPLIER', missing('npm'))).toBeNull()
        expect(rulePrefillOf('END_OF_SUPPORT', missing('npm'))).toBeNull()
    })

    it('bulkPrefillOf', () => {
        expect(bulkPrefillOf('END_OF_SUPPORT', missing('npm', 'NO_NAMESPACE')))
            .toEqual({ half: 'support', selector: { form: 'TYPE', type: 'npm', namespace: '' } })
        expect(bulkPrefillOf('SUPPLIER', missing('npm', 'NAMESPACE', '@acme')))
            .toEqual({ half: 'supplier', selector: { form: 'NAMESPACE', type: 'npm', namespace: '@acme' } })
        expect(bulkPrefillOf('SUPPLIER', missing('npm'))).toBeNull()
    })

    it('attestationOf: UNATTESTED only for a SUPPORT_DATA missing group', () => {
        expect(attestationOf('SUPPORT_DATA', missing('npm'))).toBe('UNATTESTED')
        expect(attestationOf('SUPPORT_DATA', { kind: 'MISSING_DEV', count: 1 })).toBe('UNATTESTED')
        expect(attestationOf('SUPPORT_DATA', ruleGroup())).toBe('ALL')
        expect(attestationOf('END_OF_SUPPORT', missing('npm'))).toBe('ALL')
    })

    it('supportFixLanding (3.6 item 3b)', () => {
        expect(supportFixLanding('SUPPORT_LEVEL')).toBe('SUPPORT_DATA')
        expect(supportFixLanding('SUPPORT_END_DATE')).toBe('END_OF_SUPPORT')
        expect(supportFixLanding('SUPPORT_CLAIM_CONFLICT')).toBe('DIALOG')
        expect(supportFixLanding('')).toBe('DIALOG')
        expect(supportFixLanding(undefined)).toBe('DIALOG')
    })

    it('rulePrefillFromQuery passes only a known field and form', () => {
        expect(rulePrefillFromQuery({ ruleField: 'SUPPORT', ruleForm: 'TYPE', ruleType: 'npm', ruleNamespace: 'x' }))
            .toEqual({ field: 'SUPPORT', form: 'TYPE', type: 'npm', namespace: '' })
        expect(rulePrefillFromQuery({ ruleField: 'SUPPLIER', ruleForm: 'NAMESPACE', ruleType: 'npm', ruleNamespace: '@a' }))
            .toEqual({ field: 'SUPPLIER', form: 'NAMESPACE', type: 'npm', namespace: '@a' })
        expect(rulePrefillFromQuery({ ruleField: 'OTHER', ruleForm: 'TYPE' })).toBeNull()
        expect(rulePrefillFromQuery({ ruleField: 'SUPPORT', ruleForm: 'NAME' })).toBeNull()
        expect(rulePrefillFromQuery({ tab: 'sbomRules' })).toBeNull()
    })

    it('ruleRouteOf', () => {
        expect(ruleRouteOf('o', { field: 'SUPPORT', form: 'TYPE', type: 'npm', namespace: '' })).toEqual({ name: 'OrgSettings',
            params: { orguuid: 'o' }, query: { tab: 'sbomRules', ruleField: 'SUPPORT', ruleForm: 'TYPE', ruleType: 'npm', ruleNamespace: '' } })
        expect(ruleRouteOf('o', null).query).toEqual({ tab: 'sbomRules' })
    })
})

describe('loadReleaseSupportGaps', () => {
    it('reads network-only and returns the answer', async () => {
        const data = { release: 'r', facts: [summary('SUPPORT_DATA')] }
        const query = vi.fn().mockResolvedValue({ data: { releaseSupportGaps: data } })
        await expect(loadReleaseSupportGaps({ query } as any, 'r')).resolves.toEqual(data)
        expect(query).toHaveBeenCalledWith({ query: RELEASE_SUPPORT_GAPS_QUERY, variables: { releaseUuid: 'r' }, fetchPolicy: 'network-only' })
    })

    it('throws on a missing answer, never zeros', async () => {
        const query = vi.fn().mockResolvedValue({ data: { releaseSupportGaps: null } })
        await expect(loadReleaseSupportGaps({ query } as any, 'r')).rejects.toThrow('no support gaps')
    })
})

// FDAW-379 (B2): the Dev line uses FDAW-334's phrasing; the replaced words cannot come back.
describe('Dev clause and line wording (FDAW-379)', () => {
    for (const d of [1, 7]) {
        it(`holds no replaced phrasing for ${d}`, () => {
            for (const t of [devClause(d), devLine(d)]) {
                expect(t).not.toContain('left out of the FDA package')
                expect(t).not.toContain('classified as dev')
            }
        })
    }
})
