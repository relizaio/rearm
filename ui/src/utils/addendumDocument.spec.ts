import { describe, it, expect } from 'vitest'
import { addendumRow, addendumHeaderRows, ADDENDUM_COLUMNS, ADDENDUM_TITLE, NOT_ASSESSED,
    LEVEL_NOT_STATED, VENDORED_SUFFIX, addendumFileStem } from './addendumDocument'
import type { AddendumComponent, AddendumData } from './addendumData'
import { expectSwept, UUID_RE } from './__fixtures__/fdaSweep'

function comp (over: Partial<AddendumComponent> = {}): AddendumComponent {
    return {
        sbomComponentUuid: 'sc-1', name: 'log4j-core', group: 'org.apache', version: '2.14.1',
        purl: 'pkg:maven/org.apache/log4j-core@2.14.1', attestationState: 'ATTESTED',
        levelOfSupport: 'actively maintained', levelOfSupportEnum: 'ACTIVELY_MAINTAINED',
        endOfSupportDate: '2030-01-01',
        justification: null, assessedAt: '2026-09-01T00:00:00Z', source: null, bulk: false, ruleName: null, ruleVersion: null, endOfSupportUnknownCode: null, endOfSupportUnknownBulk: false,
        assertedByName: null, justifiedByName: null, ...over
    }
}

function data (over: Partial<AddendumData> = {}): AddendumData {
    return {
        releaseUuid: 'r-1', releaseVersion: '1.4.5', componentName: 'Pump', componentType: 'PRODUCT',
        deviceEos: '2030-06-30', deviceEol: '2033-01-01',
        narrative: 'org words', narrativeIsPerRelease: false, orgName: 'Acme',
        patchesMayCeaseStatement: null, riskTransferProcessRef: null, riskIncreasesNotice: null,
        totalComponents: 1, attestedComponents: 1, unassessedComponents: 0,
        components: [comp()], generatedAt: '2026-09-07T12:00:00Z', ...over
    }
}

describe('addendumRow', () => {
    it('states the FDA phrase verbatim for an attested component', () => {
        expect(addendumRow(comp())[3]).toBe('actively maintained')
    })

    it('qualifies the name with its group', () => {
        expect(addendumRow(comp())[0]).toBe('org.apache:log4j-core')
        expect(addendumRow(comp({ group: null }))[0]).toBe('log4j-core')
    })

    // L1021-1022: a level and a justification are ALTERNATIVES. Emitting both suggests the
    // justification qualifies the level, when it exists because there is no level to give.
    it('emits the level and no justification when a level is attested', () => {
        const row = addendumRow(comp({ justification: 'checked upstream' }))
        expect(row[3]).toBe('actively maintained')
        expect(row[5]).toBeNull()
    })

    it('emits the justification when there is no level', () => {
        const row = addendumRow(comp({ levelOfSupport: null, justification: 'no upstream date published' }))
        expect(row[5]).toBe('no upstream date published')
    })

    // REGRESSION: a level is OPTIONAL on an attestation, and a justification-only
    // attestation is exactly the L1021-1022 case. Printing "not assessed" for it made the
    // table contradict its own header -- "10 with a support attestation" above ten rows
    // each reading not assessed.
    it('distinguishes an attested component with no level from an unassessed one', () => {
        expect(addendumRow(comp({ levelOfSupport: null }))[3]).toBe(LEVEL_NOT_STATED)
        expect(addendumRow(comp({ attestationState: null, levelOfSupport: null }))[3]).toBe(NOT_ASSESSED)
        expect(LEVEL_NOT_STATED).not.toBe(NOT_ASSESSED)
    })

    // A retracted attestation is not injected into exports. Emitting its justification would
    // republish a claim the manufacturer formally withdrew.
    it('states nothing at all for a WITHDRAWN component, justification included', () => {
        const row = addendumRow(comp({ attestationState: 'WITHDRAWN', levelOfSupport: null,
            justification: 'retracted reasoning' }))
        expect(row[5]).toBeNull()
    })

    // Blank would read as an omission -- something the exporter forgot. The honest claim is
    // that nothing is recorded, and the row has to say which it is.
    it('says "not assessed" rather than leaving the cell blank', () => {
        const row = addendumRow(comp({ attestationState: null, levelOfSupport: null }))
        expect(row[3]).toBe(NOT_ASSESSED)
        expect(row[6]).toBe(NOT_ASSESSED)
    })

    // A WITHDRAWN attestation is not injected into exports, so treating it as live here
    // would make the addendum disagree with the BOM it accompanies.
    it('treats WITHDRAWN as not assessed and suppresses its stale dates', () => {
        const row = addendumRow(comp({ attestationState: 'WITHDRAWN' }))
        expect(row[3]).toBe(NOT_ASSESSED)
        expect(row[4]).toBeNull()
        expect(row[6]).toBe('withdrawn')
        expect(row[7]).toBeNull()
    })

    it('has exactly one cell per declared column', () => {
        expect(addendumRow(comp())).toHaveLength(ADDENDUM_COLUMNS.length)
        expect(addendumRow(comp({ attestationState: null }))).toHaveLength(ADDENDUM_COLUMNS.length)
    })
})

describe('addendumHeaderRows', () => {
    // Two questions, two facts: when patching stops, and when selling stops. One merged
    // "support window" cell forces the reader to guess which a lone date is.
    it('states device EOS and EOL as two separate labelled facts', () => {
        const flat = addendumHeaderRows(data()).map(r => r[0])
        expect(flat).toContain('Device end of support (last security update)')
        expect(flat).toContain('Device end of life (last sale date)')
        // FDAW-3, B11: the old wording is gone from the rendered header
        for (const label of flat) {
            expect(String(label ?? '')).not.toMatch(/end of sale/i)
            expect(String(label ?? '')).not.toContain('(EOL)')
        }
    })

    it('says "not declared" for an absent device date rather than leaving it blank', () => {
        const rows = addendumHeaderRows(data({ deviceEos: null }))
        expect(rows.find(r => r[0] === 'Device end of support (last security update)')![1]).toBe('not declared')
    })

    it('carries the assessed and unassessed counts', () => {
        const rows = addendumHeaderRows(data({ totalComponents: 10, attestedComponents: 4, unassessedComponents: 6 }))
        expect(rows.find(r => r[0] === 'Components with no support attestation')![1]).toBe(6)
        expect(rows.find(r => r[0] === 'Components with a support attestation')![1]).toBe(4)
    })

    // FDAW-154 3.4 (T-12a): the cover summary is its own document; the addendum prints no row of it, whatever the
    // narrative and its scope
    it('prints no assessment justification and no justification scope row, whatever the narrative', () => {
        for (const over of [{}, { narrativeIsPerRelease: true }, { narrative: null }]) {
            const labels = addendumHeaderRows(data(over)).map(r => r[0])
            expect(labels).not.toContain('Assessment justification')
            expect(labels).not.toContain('Justification scope')
        }
    })

    it('includes each labeling statement only when authored', () => {
        expect(addendumHeaderRows(data()).map(r => r[0]))
            .not.toContain('Patches may cease at end of support')
        expect(addendumHeaderRows(data({ patchesMayCeaseStatement: 'patches stop' })).map(r => r[0]))
            .toContain('Patches may cease at end of support')
    })
})

describe('addendumHeaderRows: the displayed version (FDAW-74 row 20 a)', () => {
    it('puts the row directly after Release, and only when set', () => {
        const withIt = addendumHeaderRows(data({ displayedVersion: 'GV-2.4.1 (Build 118)' }))
        const at = withIt.findIndex(r => r[0] === 'Release')
        expect(withIt[at]).toEqual(['Release', '1.4.5'])
        expect(withIt[at + 1]).toEqual(['Displayed version', 'GV-2.4.1 (Build 118)'])
        const without = [...withIt.slice(0, at + 1), ...withIt.slice(at + 2)]
        expect(without).toEqual(addendumHeaderRows(data()))
        expect(addendumHeaderRows(data({ displayedVersion: null })).map(r => r[0])).not.toContain('Displayed version')
    })
})

describe('addendumFileStem', () => {
    // Shared by both renderers so the CSV and the PDF for one release sort together. Each
    // used to own a copy of this rule with its own hardcoded expectations, so changing one
    // passed every test while breaking the stated contract.
    it('slugs the version', () => {
        expect(addendumFileStem(data())).toBe('fda-support-addendum-1.4.5')
    })

    it('falls back to the uuid, then to a fixed stem, rather than throwing', () => {
        expect(addendumFileStem(data({ releaseVersion: null }))).toBe('fda-support-addendum-r-1')
        expect(addendumFileStem(data({ releaseVersion: null, releaseUuid: null as any })))
            .toBe('fda-support-addendum-release')
    })

    it('strips anything path-unsafe', () => {
        expect(addendumFileStem(data({ releaseVersion: 'feature/x y' })))
            .toBe('fda-support-addendum-feature-x-y')
    })

    it('is the stem both file names are built from', () => {
        expect(ADDENDUM_TITLE).toBe('FDA software support addendum')
    })
})

describe('the FDAW-14 columns', () => {
    const at = (name: string) => ADDENDUM_COLUMNS.indexOf(name)
    const unknown = (bulk: boolean) => ({ endOfSupportDate: null, endOfSupportUnknownCode: 'NO_COMMITTED_END_OF_SUPPORT',
        endOfSupportUnknownBulk: bulk })

    it('has ten columns ending Source and Asserted by, and every row has ten cells', () => {
        expect(ADDENDUM_COLUMNS).toHaveLength(10)
        expect(ADDENDUM_COLUMNS.slice(-2)).toEqual(['Source', 'Asserted by'])
        expect(addendumRow(comp())).toHaveLength(10)
    })

    it('reads the Source grammar of 3.7, the same five cases as the server', () => {
        const source = (over: Partial<AddendumComponent>) => addendumRow(comp(over))[at('Source')]
        expect(source({ source: 'MANUAL' })).toBe('manual')
        expect(source({ source: 'MANUAL', bulk: true })).toBe('manual (bulk)')
        expect(source({ source: 'MANUAL', bulk: true, ...unknown(true) })).toBe('manual (bulk); bulk justification')
        expect(source({ source: 'MANUAL', ...unknown(false) })).toBe('manual; justification')
        expect(source({ source: 'SUPPLIER' })).toBe('supplier')
        expect(source({ source: 'MANUAL', attestationState: 'WITHDRAWN' })).toBeNull()
    })

    it('names the rule and its version for a rule-written level (FDAW-21 3.4), else rule', () => {
        const source = (over: Partial<AddendumComponent>) => addendumRow(comp(over))[at('Source')]
        expect(source({ source: 'RULE', ruleName: 'npm maintained', ruleVersion: 3 })).toBe('rule npm maintained v3')
        expect(source({ source: 'RULE', ruleName: 'npm maintained', ruleVersion: 3, bulk: true }))
            .toBe('rule npm maintained v3 (bulk)')
        expect(source({ source: 'RULE' })).toBe('rule')
        expect(source({ source: 'RULE', ruleName: 'npm maintained', ruleVersion: null })).toBe('rule')
        // only a RULE level names a rule: a manual or supplier level that still carries a rule ref prints its source alone
        expect(source({ source: 'MANUAL', ruleName: 'npm maintained', ruleVersion: 3 })).toBe('manual')
        expect(source({ source: 'SUPPLIER', ruleName: 'npm maintained', ruleVersion: 3 })).toBe('supplier')
    })

    it('reads the Asserted by grammar, the same five cases as the server', () => {
        const by = (over: Partial<AddendumComponent>) => addendumRow(comp({ source: 'MANUAL', ...over }))[at('Asserted by')]
        expect(by({ assertedByName: 'A', justifiedByName: 'B' })).toBe('A; justification: B')
        expect(by({ assertedByName: 'A', justifiedByName: null })).toBe('A')
        expect(by({ assertedByName: 'A' })).toBe('A')
        expect(by({ assertedByName: 'A', justifiedByName: '' })).toBe('A; justification: ')
        expect(by({ assertedByName: 'B', levelOfSupport: null })).toBe('B')
        expect(by({ assertedByName: null })).toBeNull()
        expect(by({ assertedByName: 'A', attestationState: 'WITHDRAWN' })).toBeNull()
    })

    it('prints not available with the reason\'s text for an end-of-support unknown (FDAW-78 3.8)', () => {
        expect(addendumRow(comp(unknown(false)))[at('End of support')]).toBe('not available: no committed end of support')
        expect(addendumRow(comp({ ...unknown(false), endOfSupportDate: '2030-01-01' }))[at('End of support')])
            .toBe('2030-01-01')
    })
})

/** FDAW-15 row 13 (REQ-12): the vendored label, the Pro addendum's FdaDocumentStrings.VENDORED_SUFFIX by text. */
describe('the vendored row', () => {
    const KEY = 'pkg:generic/org-1/libdosecalc@2.3'

    it('VENDORED_SUFFIX is the 3.10 string', () => {
        expect(VENDORED_SUFFIX).toBe(' (vendored, described in ReARM)')
    })

    it('labels the PURL cell of a vendored component and leaves every other cell as before', () => {
        const base = comp({ name: 'libdosecalc', group: null, version: '2.3', purl: KEY })
        const plain = addendumRow(base)
        const vendored = addendumRow({ ...base, vendored: true })
        expect(vendored[2]).toBe('pkg:generic/org-1/libdosecalc@2.3 (vendored, described in ReARM)')
        expect(vendored.filter((_c, i) => i !== 2)).toEqual(plain.filter((_c, i) => i !== 2))
        expect(plain[2]).toBe(KEY)
    })

    it('labels an unassessed vendored row the same way', () => {
        const row = addendumRow(comp({ purl: KEY, vendored: true, attestationState: null, levelOfSupport: null }))
        expect(row[2]).toBe(KEY + ' (vendored, described in ReARM)')
        expect(row[3]).toBe(NOT_ASSESSED)
    })

    it('a vendored row without a purl stays empty, never `null (vendored, ...)`', () => {
        expect(addendumRow(comp({ purl: null as any, vendored: true }))[2]).toBeNull()
    })

    it('a component without the flag is unlabelled', () => {
        expect(addendumRow(comp({ vendored: false }))[2]).toBe('pkg:maven/org.apache/log4j-core@2.14.1')
    })
})

/**
 * FDAW-78 row 18 (REQ-69): the UI's addendum prints the strings the server's prints (row 4 pins the same
 * literals on the server): no Release UUID row, the instant as `yyyy-MM-dd HH:mm UTC`, and the Attestation
 * state, End of support and Last assessed cells in lower-case words.
 */
describe('the header and cells in words (FDAW-78 row 18)', () => {
    const at = (name: string) => ADDENDUM_COLUMNS.indexOf(name)
    const d18 = data({ generatedAt: '2026-10-20T08:15:30.123Z', orgName: 'Acme', componentName: 'Pump', releaseVersion: '1.2.0',
        releaseUuid: '3bef7cde-2edb-47cb-aa4e-94487c2cdced' })

    it('the first six header rows, in order, and no Release UUID row', () => {
        const rows = addendumHeaderRows(d18)
        expect(rows.slice(0, 6)).toEqual([
            ['FDA software support addendum'],
            ['Organization', 'Acme'],
            ['Device', 'Pump'],
            ['Release', '1.2.0'],
            ['Generated', '2026-10-20 08:15 UTC'],
            [],
        ])
        expect(rows.some(r => r[0] === 'Release UUID')).toBe(false)
        expect(JSON.stringify(rows)).not.toMatch(UUID_RE)
        expect(d18.releaseUuid).toMatch(UUID_RE)
    })

    it('Attestation state: attested, withdrawn, not assessed; an unknown state humanized in lower case', () => {
        const state = (over: Partial<AddendumComponent>) => addendumRow(comp(over))[at('Attestation state')]
        expect(state({})).toBe('attested')
        expect(state({ attestationState: 'WITHDRAWN' })).toBe('withdrawn')
        expect(state({ attestationState: null })).toBe('not assessed')
        expect(state({ attestationState: 'SUSPENDED' })).toBe('suspended')
    })

    it('End of support: the four END_OF_SUPPORT codes in words, and an unknown code humanized', () => {
        const eos = (code: string) => addendumRow(comp({ endOfSupportDate: null, endOfSupportUnknownCode: code }))[at('End of support')]
        expect(eos('NO_COMMITTED_END_OF_SUPPORT')).toBe('not available: no committed end of support')
        expect(eos('COMMUNITY_PROJECT')).toBe('not available: community project, no support commitment')
        expect(eos('SUPPLIER_PUBLISHES_NO_DATE')).toBe('not available: supplier publishes no end-of-support date')
        expect(eos('OTHER')).toBe('not available: see the manufacturer\'s recorded justification')
        expect(eos('NEW_CODE')).toBe('not available: new code')
        expect(addendumRow(comp({ endOfSupportDate: '2030-01-01' }))[at('End of support')]).toBe('2030-01-01')
        expect(addendumRow(comp({ endOfSupportDate: null }))[at('End of support')]).toBeNull()
    })

    it('Last assessed: the document instant; empty for none; an unparsable text as it is', () => {
        const last = (over: Partial<AddendumComponent>) => addendumRow(comp(over))[at('Last assessed')]
        expect(last({ assessedAt: '2026-09-01T00:00:00Z' })).toBe('2026-09-01 00:00 UTC')
        expect(last({ assessedAt: null })).toBe('')
        expect(last({ assessedAt: 'last spring' })).toBe('last spring')
        expect(last({ attestationState: 'WITHDRAWN' })).toBeNull()
    })

    it('Source: the four values in lower case', () => {
        const source = (v: string) => addendumRow(comp({ source: v }))[at('Source')]
        expect(['MANUAL', 'SUPPLIER', 'ENRICHED', 'RULE'].map(source)).toEqual(['manual', 'supplier', 'enriched', 'rule'])
    })

    it('the header and the cells this task writes pass the sweep, with its control', () => {
        const rows = [
            comp({ source: 'MANUAL' }),
            comp({ attestationState: 'WITHDRAWN' }),
            comp({ attestationState: null, levelOfSupport: null }),
            comp({ endOfSupportDate: null, endOfSupportUnknownCode: 'OTHER', source: 'SUPPLIER' }),
            comp({ source: 'ENRICHED' }),
            comp({ source: 'RULE', assessedAt: '2026-09-01T02:30:00+02:00' }),
        ]
        const written = rows.map(c => {
            const r = addendumRow(c)
            return [r[at('End of support')], r[at('Attestation state')], r[at('Last assessed')], r[at('Source')]].join(' | ')
        })
        expectSwept(JSON.stringify(addendumHeaderRows(d18)) + '\n' + written.join('\n'))
        expect(written.join('\n')).toContain('2026-09-01 00:30 UTC')
    })
})
