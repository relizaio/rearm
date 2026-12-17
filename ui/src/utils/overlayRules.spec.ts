import { describe, expect, it, vi } from 'vitest'
import { computed, ref } from 'vue'
import { coerceInputValue, print, type GraphQLInputObjectType, type GraphQLSchema } from 'graphql'
import { ceSchema, proSchema } from './schemaDriftSupport'
import { withoutAdditiveFields } from './graphqlDriftFallback'
import { orgWriteSentence } from './orgWrite'
import {
    CLASSIFICATION_LABELS, CREATE_SBOM_OVERLAY_RULE, OVERLAY_CLASSIFICATION_OPTIONS, OVERLAY_RULES_INTRO,
    RULE_CLASSIFICATION_OPTIONS, RULES_ORG_WRITE_SENTENCE, SBOM_OVERLAY_RULES, SET_SBOM_OVERLAY_RULE_STATUS,
    UPDATE_SBOM_OVERLAY_RULE, loadOverlayRules, matcherLabel, orgRulesWrite, ruleApplying, ruleFieldOptions,
    ruleFormOf, ruleFormProblems, ruleValueLine, ruleValueText, ruleVariables, saveRule, setRuleStatus,
    supportJustificationMissing, type RuleForm
} from './overlayRules'

/** FDAW-61 rows 23 and 24 (REQ-13): the rules tab's documents, variables, texts and write fact; the rule value line. */

function form (patch: Partial<RuleForm>): RuleForm {
    return { ...ruleFormOf(null), name: ' acme-npm ', matcherType: ' npm ', ...patch }
}

const SUPPLIER = form({ field: 'SUPPLIER', supplier: ' Acme Corp ' })
const CLASSIFICATION = form({ field: 'CLASSIFICATION', classification: 'DEV' })
const SUPPORT_BARE = form({ field: 'SUPPORT', levelOfSupport: 'ACTIVELY_MAINTAINED', justification: '   ' })
const SUPPORT_FULL = form({ field: 'SUPPORT', levelOfSupport: 'ABANDONED', justification: ' upstream archived ',
    endOfSupportCode: 'OTHER', endOfSupportText: ' vendor gone ' })
const SUPPORT_CODE = form({ field: 'SUPPORT', levelOfSupport: 'NO_LONGER_MAINTAINED', justification: 'no commits',
    endOfSupportCode: 'COMMUNITY_PROJECT', endOfSupportText: 'ignored' })

function coerceErrors (schema: GraphQLSchema, value: any): string[] {
    const type = schema.getType('SbomOverlayRuleInput') as GraphQLInputObjectType
    const errors: string[] = []
    coerceInputValue(value, type, (_path, _invalid, error) => { errors.push(error.message) })
    return errors
}

describe('ruleVariables', () => {
    it('SUPPLIER sends supplier and no other member', () => {
        expect(ruleVariables(SUPPLIER)).toEqual({ name: 'acme-npm', field: 'SUPPLIER', priority: 0,
            matcher: { form: 'TYPE', type: 'npm' }, supplier: 'Acme Corp' })
    })

    it('CLASSIFICATION sends classification and no other member', () => {
        expect(ruleVariables(CLASSIFICATION)).toEqual({ name: 'acme-npm', field: 'CLASSIFICATION', priority: 0,
            matcher: { form: 'TYPE', type: 'npm' }, classification: 'DEV' })
    })

    it('SUPPORT leaves out a blank justification and an unchosen unknown', () => {
        const v = ruleVariables(SUPPORT_BARE)
        expect(v).toEqual({ name: 'acme-npm', field: 'SUPPORT', priority: 0, matcher: { form: 'TYPE', type: 'npm' },
            levelOfSupport: 'ACTIVELY_MAINTAINED' })
        expect('justification' in v).toBe(false)
        expect('endOfSupportUnknown' in v).toBe(false)
    })

    it('SUPPORT sends a stripped justification, and the unknown with its text only for OTHER', () => {
        expect(ruleVariables(SUPPORT_FULL)).toMatchObject({ levelOfSupport: 'ABANDONED', justification: 'upstream archived',
            endOfSupportUnknown: { code: 'OTHER', text: 'vendor gone' } })
        const coded = ruleVariables(SUPPORT_CODE)
        expect(coded.endOfSupportUnknown).toEqual({ code: 'COMMUNITY_PROJECT' })
        expect(Object.keys(coded).sort()).toEqual(
            ['endOfSupportUnknown', 'field', 'justification', 'levelOfSupport', 'matcher', 'name', 'priority'])
    })

    it('each matcher form sends only its members', () => {
        const base = { field: 'SUPPLIER' as const, supplier: 'x', matcherType: 'npm', matcherNamespace: ' @acme ',
            matcherName: ' left-pad ' }
        expect(ruleVariables(form({ ...base, matcherForm: 'TYPE' })).matcher).toEqual({ form: 'TYPE', type: 'npm' })
        expect(ruleVariables(form({ ...base, matcherForm: 'NAMESPACE' })).matcher)
            .toEqual({ form: 'NAMESPACE', type: 'npm', namespace: '@acme' })
        expect(ruleVariables(form({ ...base, matcherForm: 'NAME' })).matcher)
            .toEqual({ form: 'NAME', type: 'npm', namespace: '@acme', name: 'left-pad' })
        expect(ruleVariables(form({ ...base, matcherForm: 'NAME', matcherNamespace: '  ' })).matcher)
            .toEqual({ form: 'NAME', type: 'npm', name: 'left-pad' })
    })

    it('sends the priority as typed', () => {
        expect(ruleVariables(form({ ...SUPPLIER, priority: 7 })).priority).toBe(7)
    })

    it.runIf(proSchema).each([
        ['SUPPLIER', SUPPLIER], ['CLASSIFICATION', CLASSIFICATION], ['SUPPORT bare', SUPPORT_BARE],
        ['SUPPORT full', SUPPORT_FULL], ['SUPPORT coded', SUPPORT_CODE]
    ])('%s coerces against the Pro SbomOverlayRuleInput', (_n, f) => {
        expect(coerceErrors(proSchema as GraphQLSchema, ruleVariables(f as RuleForm))).toEqual([])
    })

    it.each([
        ['SUPPLIER', SUPPLIER], ['SUPPORT bare', SUPPORT_BARE], ['SUPPORT full', SUPPORT_FULL], ['SUPPORT coded', SUPPORT_CODE]
    ])('%s coerces against the CE SbomOverlayRuleInput', (_n, f) => {
        expect(coerceErrors(ceSchema, ruleVariables(f as RuleForm))).toEqual([])
    })
})

describe('the form', () => {
    it('the server\'s text for a SUPPORT level that needs a justification, before Save', () => {
        for (const level of ['NO_LONGER_MAINTAINED', 'ABANDONED'] as const) {
            const f = form({ field: 'SUPPORT', levelOfSupport: level, justification: ' ' })
            expect(supportJustificationMissing(f)).toBe(`a SUPPORT rule with levelOfSupport ${level} needs a justification`)
            expect(ruleFormProblems(f)).toContain(`a SUPPORT rule with levelOfSupport ${level} needs a justification`)
            expect(supportJustificationMissing({ ...f, justification: 'archived' })).toBeNull()
        }
        expect(supportJustificationMissing(form({ field: 'SUPPORT', levelOfSupport: 'ACTIVELY_MAINTAINED' }))).toBeNull()
        expect(ruleFormProblems(SUPPORT_BARE)).toEqual([])
    })

    it('OTHER needs a text', () => {
        expect(ruleFormProblems({ ...SUPPORT_FULL, endOfSupportText: '' }).length).toBe(1)
    })

    it('offers CLASSIFICATION only on a full read', () => {
        expect(ruleFieldOptions(false).map(o => o.value)).toEqual(['SUPPLIER', 'CLASSIFICATION', 'SUPPORT'])
        expect(ruleFieldOptions(true).map(o => o.value)).toEqual(['SUPPLIER', 'SUPPORT'])
    })

    it('seeds an edit from the rule', () => {
        const f = ruleFormOf({ uuid: 'r', name: 'n', field: 'SUPPORT', status: 'ACTIVE', version: 2, appliedVersion: 2,
            priority: 3, matcher: { form: 'NAME', type: 'pypi', namespace: null, name: 'pytest' },
            levelOfSupport: 'ABANDONED', justification: 'j', endOfSupportUnknown: { code: 'OTHER', text: 't' } })
        expect(f).toMatchObject({ name: 'n', field: 'SUPPORT', priority: 3, matcherForm: 'NAME', matcherType: 'pypi',
            matcherNamespace: '', matcherName: 'pytest', levelOfSupport: 'ABANDONED', justification: 'j',
            endOfSupportCode: 'OTHER', endOfSupportText: 't' })
    })
})

describe('the table helpers', () => {
    it('labels the matcher per form', () => {
        expect(matcherLabel({ form: 'TYPE', type: 'pypi' })).toBe('type pypi')
        expect(matcherLabel({ form: 'NAMESPACE', type: 'npm', namespace: '@acme' })).toBe('namespace npm/@acme')
        expect(matcherLabel({ form: 'NAME', type: 'pypi', name: 'pytest' })).toBe('name pypi/pytest')
        expect(matcherLabel({ form: 'NAME', type: 'npm', namespace: '@acme', name: 'x' })).toBe('name npm/@acme/x')
    })

    it('applying iff appliedVersion < version', () => {
        expect(ruleApplying({ appliedVersion: 1, version: 2 })).toBe(true)
        expect(ruleApplying({ appliedVersion: 2, version: 2 })).toBe(false)
    })

    it('shows a classification in its short form, an unknown one as sent', () => {
        const r = (classification: string) => ({ uuid: 'r', name: 'n', field: 'CLASSIFICATION', status: 'ACTIVE',
            version: 1, appliedVersion: 1, priority: 0, matcher: { form: 'TYPE', type: 'npm' }, classification })
        expect(ruleValueText(r('DEV'))).toBe('Dev')
        expect(ruleValueText(r('RUNTIME'))).toBe('Runtime')
        expect(ruleValueText(r('X'))).toBe('X')
    })
})

describe('the texts', () => {
    it('the intro is three paragraphs; the third names the exports the drop reaches and the ones it does not', () => {
        expect(OVERLAY_RULES_INTRO).toHaveLength(3)
        for (const s of ['CycloneDX JSON, CSV and EXCEL', 'unless the export asks to include', 'vulnerability report (VDR)', 'single uploaded SBOM']) {
            expect(OVERLAY_RULES_INTRO[2]).toContain(s)
        }
        expect(OVERLAY_RULES_INTRO[1]).toContain('"Components of the aggregate SBOM without a row of this release"')
    })

    // FDAW-280 U6: CSV and EXCEL leave the Dev components out too, unless the export asks to include them.
    it('the third paragraph is FDAW-280\'s, word for word, and no longer says the CSV and EXCEL exports list it', () => {
        expect(OVERLAY_RULES_INTRO[2]).toBe('A saved rule reaches matching components within about a minute; the list shows'
            + ' "applying" until then. A Dev classification leaves the component out of the release SBOM that ReARM merges:'
            + ' the SBOM export in CycloneDX JSON, CSV and EXCEL (unless the export asks to include such components), and'
            + ' the SBOM of TEA publications and FDA packages. The vulnerability report (VDR), also an FDA package\'s VDR part,'
            + ' and the download of a single uploaded SBOM still list it.')
        expect(OVERLAY_RULES_INTRO[2]).toContain("also an FDA package's VDR part")
        expect(OVERLAY_RULES_INTRO[2]).toContain('the SBOM of TEA publications and FDA packages')
        expect(OVERLAY_RULES_INTRO[2]).not.toContain('The CSV and EXCEL exports')
    })

    it('the classification labels', () => {
        expect(CLASSIFICATION_LABELS).toEqual({ DEV: 'Dev (left out of merged release SBOMs)', RUNTIME: 'Runtime' })
        expect(RULE_CLASSIFICATION_OPTIONS.map(o => o.label)).toEqual(['Dev (left out of merged release SBOMs)', 'Runtime'])
        expect(OVERLAY_CLASSIFICATION_OPTIONS.map(o => o.label)).toEqual(['Not set', 'Dev (left out of merged release SBOMs)', 'Runtime'])
        expect(OVERLAY_CLASSIFICATION_OPTIONS.map(o => o.value)).toEqual(['', 'DEV', 'RUNTIME'])
        expect(RULES_ORG_WRITE_SENTENCE).toBe(orgWriteSentence('Managing SBOM rules'))
    })

    it('holds none of round 1\'s over-claims', () => {
        const all = [...OVERLAY_RULES_INTRO, ...Object.values(CLASSIFICATION_LABELS)].join('\n')
        expect(all).not.toContain('every SBOM')
        expect(all).not.toContain('left out of exports')
    })
})

function driftError (): any {
    const err: any = new Error('Validation error (FieldUndefined@[sbomOverlayRules/classification]) : Field \'classification\' in type \'SbomOverlayRule\' is undefined')
    err.errors = [{ message: err.message, extensions: { classification: 'ValidationError' } }]
    return err
}

describe('loadOverlayRules', () => {
    const rules = [{ uuid: 'r1' }]

    it('sends the full document first, network-only', async () => {
        const query = vi.fn(async (_o: any) => ({ data: { sbomOverlayRules: rules } }))
        expect(await loadOverlayRules({ query } as any, 'org-1')).toEqual({ rules, degraded: false })
        expect(query).toHaveBeenCalledOnce()
        expect(query.mock.calls[0][0]).toEqual({ query: SBOM_OVERLAY_RULES, variables: { orgUuid: 'org-1' }, fetchPolicy: 'network-only' })
    })

    it('retries the core document on a validation refusal and answers degraded', async () => {
        const query = vi.fn()
            .mockRejectedValueOnce(driftError())
            .mockResolvedValueOnce({ data: { sbomOverlayRules: rules } })
        expect(await loadOverlayRules({ query } as any, 'org-1')).toEqual({ rules, degraded: true })
        const core = print(query.mock.calls[1][0].query)
        expect(core).not.toContain('classification')
        expect(core).toBe(print(withoutAdditiveFields(SBOM_OVERLAY_RULES)))
    })

    it('throws a network error, never retries it', async () => {
        const query = vi.fn().mockRejectedValueOnce(new Error('Failed to fetch'))
        await expect(loadOverlayRules({ query } as any, 'org-1')).rejects.toThrow('Failed to fetch')
        expect(query).toHaveBeenCalledOnce()
    })
})

describe('saveRule and setRuleStatus', () => {
    const rule = ruleVariables(SUPPLIER)
    const mutateWith = (key: string) => vi.fn(async (_o: any) => ({ data: { [key]: { uuid: 'r1' } } }))

    it('a create sends the full document when the read was full', async () => {
        const mutate = mutateWith('createSbomOverlayRule')
        expect(await saveRule({ query: vi.fn(), mutate } as any, 'create', false, { orgUuid: 'o' }, rule)).toEqual({ uuid: 'r1' })
        expect(mutate.mock.calls[0][0]).toEqual({ mutation: CREATE_SBOM_OVERLAY_RULE, variables: { orgUuid: 'o', rule } })
    })

    it('an update sends the stripped document when the read was degraded', async () => {
        const mutate = mutateWith('updateSbomOverlayRule')
        await saveRule({ query: vi.fn(), mutate } as any, 'update', true, { ruleUuid: 'r1', version: 3 }, rule)
        const sent = mutate.mock.calls[0][0]
        expect(sent.variables).toEqual({ ruleUuid: 'r1', version: 3, rule })
        expect(print(sent.mutation)).toBe(print(withoutAdditiveFields(UPDATE_SBOM_OVERLAY_RULE)))
        expect(print(sent.mutation)).not.toContain('classification')
    })

    it('an update sends the full document when the read was full', async () => {
        const mutate = mutateWith('updateSbomOverlayRule')
        await saveRule({ query: vi.fn(), mutate } as any, 'update', false, { ruleUuid: 'r1', version: 3 }, rule)
        expect(mutate.mock.calls[0][0].mutation).toBe(UPDATE_SBOM_OVERLAY_RULE)
    })

    it('a create sends the stripped document when the read was degraded', async () => {
        const mutate = mutateWith('createSbomOverlayRule')
        await saveRule({ query: vi.fn(), mutate } as any, 'create', true, { orgUuid: 'o' }, rule)
        expect(print(mutate.mock.calls[0][0].mutation)).toBe(print(withoutAdditiveFields(CREATE_SBOM_OVERLAY_RULE)))
    })

    it('a status change sends the row\'s version, full or stripped by the read', async () => {
        const mutate = mutateWith('setSbomOverlayRuleStatus')
        await setRuleStatus({ query: vi.fn(), mutate } as any, false, 'r1', 4, 'DISABLED')
        expect(mutate.mock.calls[0][0]).toEqual({ mutation: SET_SBOM_OVERLAY_RULE_STATUS,
            variables: { ruleUuid: 'r1', version: 4, status: 'DISABLED' } })
        await setRuleStatus({ query: vi.fn(), mutate } as any, true, 'r1', 4, 'ACTIVE')
        expect(print(mutate.mock.calls[1][0].mutation)).toBe(print(withoutAdditiveFields(SET_SBOM_OVERLAY_RULE_STATUS)))
    })
})

/** Round 2, F-2: built with the ref kinds OrgSettings declares (myUser a ComputedRef, orgResolved a Ref). */
describe('orgRulesWrite', () => {
    const O = 'org-1'
    const userWith = (...rows: any[]) => ({ permissions: { permissions: Object.fromEntries(rows.map((r, i) => [`k${i}`, r])) } })
    const row = (type: string, scope = 'ORGANIZATION', org = O) => ({ org, object: org, scope, type })
    const write = (u: any, o = O) => orgRulesWrite(computed(() => u), ref(o)).value

    it('ADMIN and READ_WRITE on the organisation are write', () => {
        expect(write(userWith(row('ADMIN')))).toBe(true)
        expect(write(userWith(row('READ_WRITE')))).toBe(true)
    })

    it('READ_ONLY, a COMPONENT row, or another organisation\'s ADMIN are not', () => {
        expect(write(userWith(row('READ_ONLY')))).toBe(false)
        expect(write(userWith(row('READ_WRITE', 'COMPONENT')))).toBe(false)
        expect(write(userWith(row('ADMIN', 'ORGANIZATION', 'org-2')))).toBe(false)
    })

    it('an unresolved organisation, or a user with no permissions, is not', () => {
        expect(write(userWith(row('ADMIN')), '')).toBe(false)
        expect(write({})).toBe(false)
        expect(write(undefined)).toBe(false)
    })

    it('recomputes when the organisation resolves', () => {
        const org = ref('')
        const fact = orgRulesWrite(computed(() => userWith(row('ADMIN'))), org)
        expect(fact.value).toBe(false)
        org.value = O
        expect(fact.value).toBe(true)
    })
})

/** Round 3, F-3: the rule value line's text. */
describe('ruleValueLine', () => {
    const ro = { supplier: 'Acme', classification: 'DEV', rules: [
        { field: 'SUPPLIER', name: 'acme-npm', version: 3 }, { field: 'CLASSIFICATION', name: 'dev-tools', version: 1 }] }

    it('names the rule of the matching field', () => {
        expect(ruleValueLine(ro, 'SUPPLIER', null)).toBe('Rule value: Acme, from rule acme-npm v3')
        expect(ruleValueLine(ro, 'CLASSIFICATION', null)).toBe('Rule value: Dev, from rule dev-tools v1')
        expect(ruleValueLine({ ...ro, classification: 'RUNTIME' }, 'CLASSIFICATION', undefined))
            .toBe('Rule value: Runtime, from rule dev-tools v1')
    })

    it('prints a classification the UI does not know as sent', () => {
        expect(ruleValueLine({ ...ro, classification: 'X' }, 'CLASSIFICATION', null)).toBe('Rule value: X, from rule dev-tools v1')
    })

    it('a manual value hides it; a blank one does not', () => {
        expect(ruleValueLine(ro, 'SUPPLIER', 'Beta')).toBeNull()
        expect(ruleValueLine(ro, 'SUPPLIER', '  ')).not.toBeNull()
        expect(ruleValueLine(ro, 'CLASSIFICATION', 'RUNTIME')).toBeNull()
    })

    it('null without a value or without a rule of the field', () => {
        expect(ruleValueLine({ ...ro, supplier: null }, 'SUPPLIER', null)).toBeNull()
        expect(ruleValueLine({ ...ro, supplier: '' }, 'SUPPLIER', null)).toBeNull()
        expect(ruleValueLine({ ...ro, rules: [ro.rules[1]] }, 'SUPPLIER', null)).toBeNull()
        expect(ruleValueLine({ ...ro, rules: null }, 'CLASSIFICATION', null)).toBeNull()
        expect(ruleValueLine(null, 'SUPPLIER', null)).toBeNull()
    })

    it('returns markup unchanged: no escaping, no markup built', () => {
        const s = '<img src=x onerror=alert(1)>'
        expect(ruleValueLine({ ...ro, supplier: s }, 'SUPPLIER', null)).toBe(`Rule value: ${s}, from rule acme-npm v3`)
    })
})
