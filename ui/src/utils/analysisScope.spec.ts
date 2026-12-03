import { describe, expect, it } from 'vitest'
import { conclusionAllowedAtScope, defaultCreateScope, withoutConclusionAt } from './analysisScope'

// FDAW-222 T-9: the scope helpers of the finding analysis dialogs.
describe('conclusionAllowedAtScope', () => {
    it.each([['ORG', false], ['RESOURCE_GROUP', false], ['RELEASE', true], ['BRANCH', true], ['COMPONENT', true],
        [null, true], [undefined, true]])('%s -> %s', (scope, allowed) => {
        expect(conclusionAllowedAtScope(scope as string | null | undefined)).toBe(allowed)
    })
})

describe('withoutConclusionAt', () => {
    const input = () => ({ riskLevel: 'HIGH', residualRiskAcceptability: 'ACCEPTABLE', residualRiskRationale: 'why',
        riskFileReference: 'RMF-1', patchDisposition: 'REGULAR_CYCLE' })

    it.each(['ORG', 'RESOURCE_GROUP'])('at %s keeps only the other keys and does not change its argument', (scope) => {
        const sent = input()
        expect(withoutConclusionAt(scope, sent)).toEqual({ riskLevel: 'HIGH' })
        expect(sent).toEqual(input())
    })

    it('at RELEASE returns the input unchanged', () => {
        const sent = input()
        expect(withoutConclusionAt('RELEASE', sent)).toBe(sent)
        expect(sent).toEqual(input())
    })
})

describe('defaultCreateScope', () => {
    it.each([
        [['ORG', 'COMPONENT', 'BRANCH', 'RELEASE'], 'COMPONENT'],
        [['ORG', 'BRANCH', 'RELEASE'], 'RELEASE'],
        [['ORG', 'BRANCH'], 'BRANCH'],
        [['ORG'], 'ORG'],
        [[], 'ORG']
    ])('%j -> %s', (offered, scope) => {
        expect(defaultCreateScope(offered)).toBe(scope)
    })
})
