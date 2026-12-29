import { describe, it, expect, vi } from 'vitest'

// The rules the UI applies to feature-set property patterns (T-701 to T-714). Expected values follow the server's
// rules: its limits and messages, its pattern identity and its multiset rule for new or changed patterns.
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))
vi.mock('./graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('./keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const pp = await import('./propertyPatterns')
const {
    isPropertyPattern, newPropertyPatternDraft, validatePropertyDraft, toPatternInput, propertyPatternIdentity,
    identityAmongStored, newOrChangedPropertyIndexes, needsMatchCountConfirmation, matchCountQuestion,
    requiredWithCiSource, keyOptions, sourceCounts, summaryText, firstPatternError, patternsChanged,
    autoIntegratePromptNeeded, matchedByText, canClearRepositoryProperties
} = pp

const P1: any = {
    __typename: 'DependencyPattern', uuid: 'u1', pattern: null, targetBranchName: null, defaultStatus: 'TRANSIENT',
    fallbackToBase: 'ENABLED', matchTarget: 'PROPERTY',
    propertyConditions: [
        { __typename: 'PropertyCondition', key: 'team', values: [' payments ', 'search'] },
        { __typename: 'PropertyCondition', key: 'tier', values: ['2', '1'] }
    ],
    acceptedSources: ['CI_KEY', 'ORG_SYNC']
}
const N1: any = {
    __typename: 'DependencyPattern', uuid: 'u2', pattern: '^api-.*', targetBranchName: 'main', defaultStatus: 'REQUIRED',
    fallbackToBase: 'DISABLED', matchTarget: 'NAME', propertyConditions: null, acceptedSources: null
}
const clone = (x: any): any => JSON.parse(JSON.stringify(x))
const withP1 = (change: (p: any) => void): any => { const p = clone(P1); change(p); return p }

const KEY_MESSAGE = (n: number): string =>
    `Condition ${n}: the key is not a valid property key (1 to 75 characters of A-Z, a-z, 0-9 and _ . $ # -)`
const VALUE_MESSAGE = 'Condition 1 value 1: not a valid property value (1 to 256 printable ASCII characters)'

function draft (conditions: any[], sources: string[] = ['ORG_SYNC']): any {
    return { matchTarget: 'PROPERTY', pattern: null, propertyConditions: conditions, acceptedSources: sources }
}
const ok = { key: 'team', values: ['payments'] }

describe('T-701 isPropertyPattern', () => {
    it('is true only for matchTarget PROPERTY', () => {
        expect(isPropertyPattern({ matchTarget: 'PROPERTY' })).toBe(true)
        expect(isPropertyPattern({ matchTarget: 'NAME' })).toBe(false)
        expect(isPropertyPattern({ matchTarget: null })).toBe(false)
        expect(isPropertyPattern({})).toBe(false)
        expect(isPropertyPattern(null)).toBe(false)
    })
})

describe('T-702 newPropertyPatternDraft', () => {
    it('starts TRANSIENT with no source and one empty condition, with a fresh uuid', () => {
        const a = newPropertyPatternDraft()
        const b = newPropertyPatternDraft()
        expect(a.uuid).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
        expect(a.uuid).not.toBe(b.uuid)
        const { uuid, ...rest } = a
        expect(uuid).toBeTruthy()
        expect(rest).toStrictEqual({
            matchTarget: 'PROPERTY', pattern: null, propertyConditions: [{ key: '', values: [''] }], acceptedSources: [],
            defaultStatus: 'TRANSIENT', fallbackToBase: 'ENABLED', targetBranchName: null
        })
    })
})

describe('T-703 validatePropertyDraft', () => {
    it('conditions: 1 to 8', () => {
        expect(validatePropertyDraft(draft([]))).toBe('A property pattern needs 1 to 8 conditions')
        expect(validatePropertyDraft(draft(Array.from({ length: 9 }, () => ok)))).toBe('A property pattern needs 1 to 8 conditions')
        expect(validatePropertyDraft(draft(Array.from({ length: 8 }, () => ok)))).toBeNull()
    })

    it('key: 1 to 75 characters of the key alphabet', () => {
        for (const key of ['', 'a'.repeat(76), 'te am', 't/m']) {
            expect(validatePropertyDraft(draft([{ key, values: ['payments'] }]))).toBe(KEY_MESSAGE(1))
        }
        for (const key of ['a'.repeat(75), 'Team_1.$#-']) {
            expect(validatePropertyDraft(draft([{ key, values: ['payments'] }]))).toBeNull()
        }
    })

    it('values: 1 to 200 per condition', () => {
        expect(validatePropertyDraft(draft([{ key: 'team', values: [] }]))).toBe('Condition 1: a condition needs 1 to 200 values')
        const many = Array.from({ length: 201 }, (_, i) => `v${i}`)
        expect(validatePropertyDraft(draft([{ key: 'team', values: many }]))).toBe('Condition 1: a condition needs 1 to 200 values')
        expect(validatePropertyDraft(draft([{ key: 'team', values: many.slice(0, 200) }]))).toBeNull()
    })

    it('value: 1 to 256 printable ASCII characters, never trimmed', () => {
        const bad = ['', 'x'.repeat(257), 'a\tb', 'caf' + String.fromCharCode(0xE9), 'a' + String.fromCharCode(0x7F)]
        for (const v of bad) {
            expect(validatePropertyDraft(draft([{ key: 'team', values: [v] }]))).toBe(VALUE_MESSAGE)
        }
        for (const v of ['x'.repeat(256), ' payments ', '<img src=x onerror=alert(1)>']) {
            expect(validatePropertyDraft(draft([{ key: 'team', values: [v] }]))).toBeNull()
        }
    })

    it('a value may not repeat an earlier value of its condition (exact compare)', () => {
        expect(validatePropertyDraft(draft([{ key: 'team', values: ['a', 'b', 'a'] }]))).toBe('Condition 1 value 3 repeats an earlier value')
        expect(validatePropertyDraft(draft([{ key: 'team', values: ['A', 'a'] }]))).toBeNull()
        expect(validatePropertyDraft(draft([{ key: 'team', values: ['a', 'a '] }]))).toBeNull()
    })

    it('positions are 1-based per condition', () => {
        expect(validatePropertyDraft(draft([ok, { key: 't m', values: ['x'] }]))).toMatch(/^Condition 2:/)
    })

    it('at least one accepted source', () => {
        expect(validatePropertyDraft(draft([ok], []))).toBe('A property pattern needs at least one accepted source')
    })

    it('reports the conditions rule before the sources rule', () => {
        expect(validatePropertyDraft(draft(Array.from({ length: 9 }, () => ok), []))).toBe('A property pattern needs 1 to 8 conditions')
    })
})

describe('T-704 toPatternInput', () => {
    it('maps a property pattern to exactly the input fields, without __typename', () => {
        expect(toPatternInput(P1)).toStrictEqual({
            uuid: 'u1', pattern: null, targetBranchName: null, defaultStatus: 'TRANSIENT', fallbackToBase: 'ENABLED',
            matchTarget: 'PROPERTY',
            propertyConditions: [{ key: 'team', values: [' payments ', 'search'] }, { key: 'tier', values: ['2', '1'] }],
            acceptedSources: ['CI_KEY', 'ORG_SYNC']
        })
    })

    it('sends pattern null for a property pattern holding an empty text', () => {
        expect(toPatternInput({ ...P1, pattern: '' }).pattern).toBeNull()
    })

    it('returns new arrays', () => {
        const before = clone(P1)
        const out = toPatternInput(P1)
        out.propertyConditions[0].values.push('x')
        out.propertyConditions.push({ key: 'k', values: ['v'] })
        out.acceptedSources.push('CI_FEDERATED')
        expect(clone(P1)).toStrictEqual(before)
    })

    it('maps a name pattern to exactly the five fields', () => {
        expect(toPatternInput(N1)).toStrictEqual({
            uuid: 'u2', pattern: '^api-.*', targetBranchName: 'main', defaultStatus: 'REQUIRED', fallbackToBase: 'DISABLED'
        })
    })
})

describe('T-705 propertyPatternIdentity', () => {
    const id = propertyPatternIdentity(P1)
    it('ignores value order, repeated sources, status, target branch and fallback', () => {
        expect(propertyPatternIdentity(withP1(p => p.propertyConditions[0].values.reverse()))).toBe(id)
        expect(propertyPatternIdentity(withP1(p => { p.acceptedSources = ['ORG_SYNC', 'CI_KEY', 'CI_KEY'] }))).toBe(id)
        expect(propertyPatternIdentity(withP1(p => { p.defaultStatus = 'REQUIRED'; p.targetBranchName = 'main'; p.fallbackToBase = 'DISABLED' }))).toBe(id)
    })
    it('changes with condition order, any value or key, and the sources', () => {
        expect(propertyPatternIdentity(withP1(p => p.propertyConditions.reverse()))).not.toBe(id)
        expect(propertyPatternIdentity(withP1(p => { p.propertyConditions[0].values[0] = 'payments' }))).not.toBe(id)
        expect(propertyPatternIdentity(withP1(p => { p.propertyConditions[0].values[1] = 'Search' }))).not.toBe(id)
        expect(propertyPatternIdentity(withP1(p => { p.propertyConditions[0].key = 'Team' }))).not.toBe(id)
        expect(propertyPatternIdentity(withP1(p => { p.acceptedSources = ['ORG_SYNC'] }))).not.toBe(id)
    })
})

describe('T-706 identityAmongStored and newOrChangedPropertyIndexes', () => {
    const P1x3 = withP1(p => p.propertyConditions[0].values.push('third'))
    const P1copy = withP1(p => { p.uuid = 'u9' })
    it('identityAmongStored', () => {
        expect(identityAmongStored(P1, [P1])).toBe(true)
        expect(identityAmongStored(withP1(p => p.propertyConditions[0].values.reverse()), [P1])).toBe(true)
        expect(identityAmongStored(withP1(p => { p.defaultStatus = 'REQUIRED' }), [P1])).toBe(true)
        expect(identityAmongStored(P1x3, [P1])).toBe(false)
        expect(identityAmongStored(P1, [])).toBe(false)
    })
    it('newOrChangedPropertyIndexes follows the multiset rule', () => {
        expect(newOrChangedPropertyIndexes([P1], [P1])).toEqual([])
        expect(newOrChangedPropertyIndexes([P1, P1copy], [P1])).toEqual([1])
        expect(newOrChangedPropertyIndexes([N1, P1x3], [P1])).toEqual([1])
        expect(newOrChangedPropertyIndexes([N1, P1], [])).toEqual([1])
        expect(newOrChangedPropertyIndexes([P1copy], [P1, P1copy])).toEqual([])
    })
})

describe('T-707 match-count confirmation', () => {
    it('asks above 25 matches or above 20% of the components in scope', () => {
        expect(needsMatchCountConfirmation(25, 1000)).toBe(false)
        expect(needsMatchCountConfirmation(26, 1000)).toBe(true)
        expect(needsMatchCountConfirmation(20, 100)).toBe(false)
        expect(needsMatchCountConfirmation(21, 100)).toBe(true)
        expect(needsMatchCountConfirmation(2, 10)).toBe(false)
        expect(needsMatchCountConfirmation(3, 10)).toBe(true)
        expect(needsMatchCountConfirmation(0, 0)).toBe(false)
        expect(matchCountQuestion(26, 1000)).toBe('This pattern places 26 of the 1000 components you can read. Apply it?')
    })
})

describe('T-708 requiredWithCiSource', () => {
    it('is true for REQUIRED with CI_KEY or CI_FEDERATED only', () => {
        expect(requiredWithCiSource({ defaultStatus: 'REQUIRED', acceptedSources: ['CI_KEY'] })).toBe(true)
        expect(requiredWithCiSource({ defaultStatus: 'REQUIRED', acceptedSources: ['ORG_SYNC', 'CI_FEDERATED'] })).toBe(true)
        expect(requiredWithCiSource({ defaultStatus: 'REQUIRED', acceptedSources: ['ORG_SYNC'] })).toBe(false)
        expect(requiredWithCiSource({ defaultStatus: 'TRANSIENT', acceptedSources: ['CI_KEY'] })).toBe(false)
        expect(requiredWithCiSource({ defaultStatus: null, acceptedSources: ['CI_KEY'] })).toBe(false)
    })
})

describe('T-709 keyOptions and sourceCounts', () => {
    const K1 = {
        keys: [
            { key: 'team', source: 'ORG_SYNC', repositories: 41 },
            { key: 'team', source: 'CI_KEY', repositories: 3 },
            { key: 'tier', source: 'ORG_SYNC', repositories: 12 }
        ],
        truncated: false
    }
    it('lists distinct keys in the server order and counts per source', () => {
        expect(keyOptions(K1.keys)).toEqual(['team', 'tier'])
        expect(sourceCounts(K1.keys, ['team', 'tier', 'team', ''])).toEqual({
            ORG_SYNC: [{ key: 'team', repositories: 41 }, { key: 'tier', repositories: 12 }],
            CI_KEY: [{ key: 'team', repositories: 3 }, { key: 'tier', repositories: 0 }],
            CI_FEDERATED: [{ key: 'team', repositories: 0 }, { key: 'tier', repositories: 0 }]
        })
    })
})

describe('T-710 summaryText', () => {
    it('writes every value with JSON.stringify and names the sources', () => {
        expect(summaryText(withP1(p => { p.acceptedSources = ['ORG_SYNC'] })))
            .toBe('team: " payments " | "search" AND tier: "2" | "1" -- accepts Org-wide sync')
        expect(summaryText({ propertyConditions: [{ key: 'k', values: ['a', 'b', 'c', 'd', 'e'] }], acceptedSources: [] }))
            .toMatch(/^k: "a" \| "b" \| "c" \| \+2 more/)
        expect(summaryText({ propertyConditions: [{ key: 'k', values: ['say "hi"'] }], acceptedSources: [] }))
            .toContain('"say \\"hi\\""')
    })
})

describe('T-711 firstPatternError', () => {
    it('accepts an unchanged property pattern with pattern null (the save regression)', () => {
        expect(firstPatternError([P1, N1], [P1, N1])).toBeNull()
    })
    it('keeps the name pattern checks', () => {
        expect(firstPatternError([P1, N1, { ...N1, uuid: 'n2', pattern: '  ' }], [P1, N1])).toBe('Pattern cannot be empty')
        expect(firstPatternError([P1, N1, { ...N1, uuid: 'n2', pattern: '(' }], [P1, N1])).toMatch(/^Invalid regex pattern: \( - /)
    })
    it('checks a new property pattern with its position', () => {
        const P2 = withP1(p => { p.uuid = 'u3'; p.propertyConditions[0].key = 't m' })
        expect(firstPatternError([P1, N1, P2], [P1, N1])).toBe(`Property pattern 3: ${KEY_MESSAGE(1)}`)
    })
    it('never re-checks an unchanged stored property pattern', () => {
        const P1x = withP1(p => { p.propertyConditions[0].values = Array.from({ length: 201 }, (_, i) => `v${i}`) })
        expect(firstPatternError([P1x], [P1x])).toBeNull()
    })
})

describe('T-712 patternsChanged and autoIntegratePromptNeeded', () => {
    it('prompts only for a pattern change on a feature set with auto-integrate ENABLED', () => {
        expect(autoIntegratePromptNeeded([P1, N1], [P1, N1], 'ENABLED')).toBe(false)
        expect(autoIntegratePromptNeeded([P1, N1], [withP1(p => { p.defaultStatus = 'REQUIRED' }), N1], 'ENABLED')).toBe(true)
        expect(autoIntegratePromptNeeded([P1, N1], [P1], 'ENABLED')).toBe(true)
        expect(autoIntegratePromptNeeded([P1, N1], [withP1(p => { p.defaultStatus = 'REQUIRED' }), N1], 'DISABLED')).toBe(false)
        const bare = withP1(p => { delete p.__typename; p.propertyConditions.forEach((c: any) => delete c.__typename) })
        expect(patternsChanged([P1], [bare])).toBe(false)
        expect(autoIntegratePromptNeeded([{ ...N1, fallbackToBase: null }], [{ ...N1, fallbackToBase: 'ENABLED' }], 'ENABLED')).toBe(false)
    })
})

describe('T-2806 patternChangeKind', () => {
    const withN1 = (change: (p: any) => void): any => { const p = clone(N1); change(p); return p }
    const K = pp.PatternChangeKind
    const bare = withP1(p => { delete p.__typename; p.propertyConditions.forEach((c: any) => delete c.__typename) })
    const cases: [string, any, any, string][] = [
        ['unchanged', [P1, N1], [P1, N1], K.NONE],
        ['N1 removed', [P1, N1], [P1], K.REMOVED_ONLY],
        ['P1 removed', [P1, N1], [N1], K.REMOVED_ONLY],
        ['the last pattern removed', [N1], [], K.REMOVED_ONLY],
        ['the last pattern removed, null after', [N1], null, K.REMOVED_ONLY],
        ['P1 status to REQUIRED', [P1, N1], [withP1(p => { p.defaultStatus = 'REQUIRED' }), N1], K.STATUS_ONLY],
        ['N1 status to IGNORED', [P1, N1], [P1, withN1(p => { p.defaultStatus = 'IGNORED' })], K.STATUS_ONLY],
        ['N1 added', [P1], [P1, N1], K.CHANGED],
        ['reordered', [P1, N1], [N1, P1], K.CHANGED],
        ['P1 target branch edited', [P1, N1], [withP1(p => { p.targetBranchName = 'develop' }), N1], K.CHANGED],
        ['removal and status', [P1, N1], [withP1(p => { p.defaultStatus = 'REQUIRED' })], K.CHANGED],
        ['a new uuid', [N1], [withN1(p => { p.uuid = 'u9' })], K.CHANGED],
        ['fallback null reads as ENABLED', [{ ...N1, fallbackToBase: null }], [{ ...N1, fallbackToBase: 'ENABLED' }], K.NONE],
        ['__typename ignored', [P1], [bare], K.NONE]
    ]
    for (const [name, before, after, kind] of cases) {
        it(`${name}: ${kind}, and NONE exactly when patternsChanged is false`, () => {
            const got = pp.patternChangeKind(before, after)
            expect(got).toBe(kind)
            expect(got === K.NONE).toBe(!patternsChanged(before, after || []))
        })
    }
})

describe('T-2807 auto-integrate prompt texts', () => {
    const K = pp.PatternChangeKind
    it('the three texts are the fixed literals', () => {
        expect(pp.AUTO_INTEGRATE_PROMPT).toBe('Dependency patterns changed. At the next auto-integrate of this feature set, ' +
            'components that now match join and components that no longer match leave. Trigger auto-integrate now?')
        expect(pp.AUTO_INTEGRATE_PROMPT_REMOVED).toBe('Dependency patterns were removed, so no new component matches. At the ' +
            'next auto-integrate of this feature set, components that only the removed patterns placed leave, and the others ' +
            'follow the remaining patterns. Trigger auto-integrate now?')
        expect(pp.AUTO_INTEGRATE_PROMPT_STATUS).toBe('Only the requirement type of dependency patterns changed: the same ' +
            'components match. The next auto-integrate of this feature set uses the new requirement types; components set to ' +
            'Ignored are left out. Trigger auto-integrate now?')
    })
    it('autoIntegratePromptText picks the text by kind', () => {
        expect(pp.autoIntegratePromptText(K.REMOVED_ONLY)).toBe(pp.AUTO_INTEGRATE_PROMPT_REMOVED)
        expect(pp.autoIntegratePromptText(K.STATUS_ONLY)).toBe(pp.AUTO_INTEGRATE_PROMPT_STATUS)
        expect(pp.autoIntegratePromptText(K.CHANGED)).toBe(pp.AUTO_INTEGRATE_PROMPT)
        expect(pp.autoIntegratePromptText(K.NONE)).toBe(pp.AUTO_INTEGRATE_PROMPT)
    })
    it('only the general text says components join; none claims nobody joins or leaves', () => {
        for (const text of [pp.AUTO_INTEGRATE_PROMPT_REMOVED, pp.AUTO_INTEGRATE_PROMPT_STATUS]) {
            for (const phrase of ['now match', 'no component joins', 'joins or leaves']) expect(text).not.toContain(phrase)
        }
        expect(pp.AUTO_INTEGRATE_PROMPT_STATUS).toContain('Ignored are left out')
        for (const text of [pp.AUTO_INTEGRATE_PROMPT, pp.AUTO_INTEGRATE_PROMPT_REMOVED, pp.AUTO_INTEGRATE_PROMPT_STATUS]) {
            expect(text.endsWith('Trigger auto-integrate now?')).toBe(true)
        }
    })
})

describe('T-713 matchedByText', () => {
    it('renders the matched-by facts, or says the values are not shown', () => {
        expect(matchedByText({
            source: 'PATTERN',
            matchedBy: [{ key: 'team', value: 'payments', source: 'ORG_SYNC' }, { key: 'tier', value: '1', source: 'CI_KEY' }]
        })).toBe('team = payments (Org-wide sync); tier = 1 (Repository CI key)')
        expect(matchedByText({ matchedBy: null, sourcePattern: { matchTarget: 'PROPERTY' } })).toBe('property pattern (values not shown)')
        expect(matchedByText({ matchedBy: null, sourcePattern: { matchTarget: null } })).toBe('')
        expect(matchedByText({ source: 'MANUAL', matchedBy: null, sourcePattern: null })).toBe('')
    })
})

describe('T-714 canClearRepositoryProperties', () => {
    const user = (type: string, org: string, extra: any = {}): any => ({
        permissions: { permissions: { p1: { org, object: org, scope: 'ORGANIZATION', type } } }, ...extra
    })
    it('is for org admins and global admins only', () => {
        expect(canClearRepositoryProperties('o1', user('ADMIN', 'o1'))).toBe(true)
        expect(canClearRepositoryProperties('o1', user('READ_WRITE', 'o1'))).toBe(false)
        expect(canClearRepositoryProperties('o1', user('ADMIN', 'o2'))).toBe(false)
        expect(canClearRepositoryProperties('o1', { permissions: { permissions: {} }, isGlobalAdmin: true })).toBe(true)
        expect(canClearRepositoryProperties('o1', null)).toBe(false)
    })
})
