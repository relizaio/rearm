import { describe, expect, it } from 'vitest'
import {
    DEFAULT_MIN_LIFECYCLE, MIN_LIFECYCLE_OPTIONS, archiveConfirmLines, branchRoute, branchWord, createInput, followsText,
    replacedLink, supersessionText, supersessionTitle, viaText, type ReferenceForm, type RefLink
} from './releaseReferences'
import {
    A_PIN, A_RANGE, BRANCH_PIN, BRANCH_RANGE, DOC, FS, FS_BRANCH, ORG, P, P2, Q, Q1, TM, TM_BRANCH, incoming, outgoing, uuidOf
} from './__fixtures__/releaseReferences/fixtures'

// TPF-378 (TPF-352 child 3, tests T-4550 to T-4553): the view model of the links that start at a branch
// or feature set: the input the form sends, the link a new one replaces, and every text a user reads.

const RLO = '\u202E'
const NEW_RELEASE = { uuid: uuidOf(150), version: '1.1.0', lifecycle: 'ASSEMBLED', createdDate: '2026-11-20T10:00:00Z' }
const OLD_RELEASE = { uuid: uuidOf(151), version: '1.0.0', lifecycle: 'GENERAL_AVAILABILITY', createdDate: '2026-11-10T10:00:00Z' }
const scope = { state: 'RESOLVED', tested: 1, total: 1, noOrder: 0, releases: [] }

/** A branch link of feature set FS (a product) with the lifecycle given. */
const branchLink = (over: Record<string, any> = {}, component: any = FS): RefLink => outgoing({
    n: 4100, type: 'DESCRIBES', source: OLD_RELEASE, sourceComponent: component, sourceBranch: FS_BRANCH, targetComponent: P,
    targetRelease: P2, minLifecycle: 'ASSEMBLED', supersession: 'CURRENT', ...over
}, scope) as unknown as RefLink
const releaseLink = (over: Record<string, any> = {}): RefLink => outgoing({
    n: 4101, type: 'DESCRIBES', source: OLD_RELEASE, sourceComponent: FS, targetComponent: P, targetRelease: P2, ...over
}, scope) as unknown as RefLink

const releaseForm = (over: Partial<ReferenceForm> = {}): ReferenceForm => ({
    sourceRelease: DOC.uuid, type: 'DESCRIBES', targetComponent: P.uuid, mode: 'PIN', targetRelease: P2.uuid, targetRange: '', note: '', ...over
})
const branchForm = (over: Partial<ReferenceForm> = {}): ReferenceForm => ({
    ...releaseForm({ sourceRelease: '' }), sourceBranch: FS_BRANCH.uuid, minLifecycle: 'ASSEMBLED', ...over
})

describe('createInput of the two kinds (T-4550)', () => {
    it('a release form sends literally today\'s object, with no new key', () => {
        expect(createInput(releaseForm(), [])).toEqual({
            sourceRelease: DOC.uuid, type: 'DESCRIBES', targetComponent: P.uuid, targetRelease: P2.uuid
        })
        const range = createInput(releaseForm({ mode: 'RANGE', targetRange: ' vers:semver/>=1.0.0 ', note: ' n ' }), [])
        expect(Object.keys(range).sort()).toEqual(['note', 'sourceRelease', 'targetComponent', 'targetRange', 'type'])
    })
    it('a branch form sends sourceBranch and minLifecycle and no sourceRelease', () => {
        const pin = createInput(branchForm({ minLifecycle: 'READY_TO_SHIP' }), [])
        expect(pin).toEqual({
            sourceBranch: FS_BRANCH.uuid, minLifecycle: 'READY_TO_SHIP', type: 'DESCRIBES', targetComponent: P.uuid, targetRelease: P2.uuid
        })
        expect(Object.prototype.hasOwnProperty.call(pin, 'sourceRelease')).toBe(false)
        const range = createInput(branchForm({ mode: 'RANGE', targetRange: 'vers:semver/>=1.0.0', minLifecycle: null }), [])
        expect(range.minLifecycle).toBe(DEFAULT_MIN_LIFECYCLE)
        expect(range.targetRange).toBe('vers:semver/>=1.0.0')
        expect(Object.prototype.hasOwnProperty.call(range, 'targetRelease')).toBe(false)
    })
    it('offers the four lifecycles in schema order with Assembled as the default', () => {
        expect(MIN_LIFECYCLE_OPTIONS.map(o => o.value)).toEqual(['DRAFT', 'ASSEMBLED', 'READY_TO_SHIP', 'GENERAL_AVAILABILITY'])
        expect(MIN_LIFECYCLE_OPTIONS.map(o => o.label)).toEqual(['Draft', 'Assembled', 'Ready to ship', 'General availability'])
        expect(DEFAULT_MIN_LIFECYCLE).toBe('ASSEMBLED')
    })
})

describe('replacedLink by kind (T-4551)', () => {
    const branchRange = BRANCH_RANGE as unknown as RefLink
    const releaseRange = A_RANGE as unknown as RefLink
    const branchPin = branchLink({ n: 4102, targetComponent: Q, targetRelease: Q1 })
    it('a release form ignores a branch range to the same target', () => {
        const sameTarget = { ...branchRange, targetComponent: A_RANGE.targetComponent }
        expect(replacedLink({ type: 'DESCRIBES', targetComponent: P.uuid, mode: 'RANGE' }, [sameTarget, releaseRange])).toBe(releaseRange)
        expect(replacedLink({ type: 'DESCRIBES', targetComponent: P.uuid, mode: 'RANGE' }, [sameTarget])).toBeNull()
    })
    it('a branch form finds the branch range, ignores a release range, and finds the branch pin to the same release', () => {
        const form = { type: 'DESCRIBES', targetComponent: P.uuid, mode: 'RANGE', sourceBranch: FS_BRANCH.uuid }
        expect(replacedLink(form, [releaseRange, branchRange])).toBe(branchRange)
        expect(replacedLink(form, [releaseRange])).toBeNull()
        expect(replacedLink({ ...form, sourceBranch: TM_BRANCH.uuid }, [branchRange])).toBeNull()
        const pinForm = { type: 'DESCRIBES', targetComponent: Q.uuid, mode: 'PIN', targetRelease: Q1.uuid, sourceBranch: FS_BRANCH.uuid }
        expect(replacedLink(pinForm, [A_PIN as unknown as RefLink, branchPin])).toBe(branchPin)
        expect(replacedLink({ ...pinForm, targetRelease: P2.uuid }, [branchPin])).toBeNull()
        expect(replacedLink({ ...pinForm, targetRelease: null }, [branchPin])).toBeNull()
    })
    it('createInput names the replaced link of its own kind only', () => {
        expect(createInput(branchForm({ mode: 'RANGE', targetRange: 'vers:semver/>=1.0.0' }), [A_RANGE as any, BRANCH_RANGE as any]).replaces)
            .toBe(BRANCH_RANGE.uuid)
        expect(createInput(releaseForm({ mode: 'RANGE', targetRange: 'vers:semver/>=1.0.0' }), [BRANCH_RANGE as any]).replaces).toBeUndefined()
    })
    it('an archived link is never replaced', () => {
        expect(replacedLink({ type: 'DESCRIBES', targetComponent: P.uuid, mode: 'RANGE', sourceBranch: FS_BRANCH.uuid },
            [{ ...branchRange, status: 'ARCHIVED' }])).toBeNull()
    })
})

describe('the texts of branch links and of the mark (T-4552)', () => {
    it('words a feature set and a branch', () => {
        expect(branchWord(FS)).toBe('feature set')
        expect(branchWord(TM)).toBe('branch')
        expect(branchWord(null)).toBe('branch')
        expect(viaText(branchLink())).toBe('via feature set Release 3')
        expect(viaText(branchLink({}, TM))).toBe('via branch Release 3')
    })
    it('supersessionText, the five cases, literally', () => {
        expect(supersessionText(branchLink({ supersession: 'SUPERSEDED', supersededBy: NEW_RELEASE })))
            .toBe('superseded by release 1.1.0')
        expect(supersessionText(releaseLink({ supersession: 'SUPERSEDED', supersededBy: NEW_RELEASE })))
            .toBe('superseded by release 1.1.0')
        expect(supersessionText(branchLink({ supersession: 'NOT_IN_EFFECT' })))
            .toBe('not in effect for this release: the feature set follows release 1.0.0')
        expect(supersessionText(branchLink({ supersession: 'NOT_IN_EFFECT', source: null, minLifecycle: 'READY_TO_SHIP' })))
            .toBe('no release has reached Ready to ship yet')
        expect(supersessionText(branchLink({ supersession: 'CURRENT' }))).toBe('')
        expect(supersessionText(releaseLink())).toBe('')
        expect(supersessionText(branchLink({ supersession: 'NOT_IN_EFFECT' }, TM)))
            .toBe('not in effect for this release: the branch follows release 1.0.0')
    })
    it('followsText names the link\'s own lifecycle, for each of the four', () => {
        const labels: Record<string, string> = {
            DRAFT: 'Draft', ASSEMBLED: 'Assembled', READY_TO_SHIP: 'Ready to ship', GENERAL_AVAILABILITY: 'General availability'
        }
        for (const [value, label] of Object.entries(labels)) {
            const link = branchLink({ minLifecycle: value, supersession: 'SUPERSEDED', supersededBy: NEW_RELEASE })
            expect(followsText(link)).toBe(`Follows the newest release of feature set Release 3 that has reached ${label}`)
            expect(supersessionTitle(link)).toBe(`Follows the newest release of feature set Release 3 that has reached ${label}: that is release 1.1.0 now.`)
            if (value !== 'ASSEMBLED') {
                expect(followsText(link)).not.toContain('Assembled')
                expect(supersessionTitle(link)).not.toContain('Assembled')
            }
        }
        expect(followsText(releaseLink())).toBe('')
    })
    it('supersessionTitle: a release link, and a branch link in each of its three marked cases', () => {
        expect(supersessionTitle(releaseLink({ supersession: 'SUPERSEDED', supersededBy: NEW_RELEASE })))
            .toBe('Release 1.1.0 is a newer release of the same feature set and has reached Assembled. This link stays with its own release.')
        expect(supersessionTitle(branchLink({ supersession: 'NOT_IN_EFFECT', minLifecycle: 'GENERAL_AVAILABILITY' })))
            .toBe('Follows the newest release of feature set Release 3 that has reached General availability: that is release 1.0.0 now.')
        expect(supersessionTitle(branchLink({ supersession: 'NOT_IN_EFFECT', source: null })))
            .toBe('Follows the newest release of feature set Release 3 that has reached Assembled: none has yet.')
        expect(supersessionTitle(branchLink({ supersession: 'CURRENT' }))).toBe('')
        expect(supersessionTitle(releaseLink())).toBe('')
    })
    it('shows a control character of a branch name as a visible token', () => {
        const hostile = branchLink({ sourceBranch: { ...FS_BRANCH, name: `a${RLO}b` } })
        expect(viaText(hostile)).toBe('via feature set a[U+202E]b')
        expect(followsText(hostile)).not.toContain(RLO)
    })
    it('routes to the page of the branch by named route, or to nothing', () => {
        expect(branchRoute(branchLink())).toEqual({
            name: 'ProductsOfOrg', params: { orguuid: ORG, compuuid: FS.uuid, branchuuid: FS_BRANCH.uuid } })
        expect(branchRoute(branchLink({}, TM))!.name).toBe('ComponentsOfOrg')
        expect(branchRoute(branchLink({ sourceBranch: { ...FS_BRANCH, uuid: 'javascript:1' } }))).toBeNull()
    })
})

describe('archiveConfirmLines of branch links (T-4553)', () => {
    it('words a branch range from the branch side and from the target side, with the link\'s own lifecycle', () => {
        const range = branchLink({ targetRange: 'vers:semver/>=1.0.0', rangeExtent: 'STANDING', targetRelease: undefined, minLifecycle: 'READY_TO_SHIP' })
        expect(archiveConfirmLines(range, 'SOURCE')).toEqual([
            'Archive this range?',
            'It is the link by which the newest release of feature set Release 3 that has reached Ready to ship describes the releases of Payments in vers:semver/>=1.0.0, later ones included. Archiving it ends that for every release of the feature set.',
            'It stays stored as archived.'
        ])
        expect(archiveConfirmLines(range, 'TARGET')).toEqual([
            'Archive this range for every release it covers?',
            'The newest release of feature set Release 3 that has reached Ready to ship describes Payments by the range vers:semver/>=1.0.0: every release of Payments in it, later ones included.',
            'Archiving it removes the document from all of them and ends it for every release of the feature set, not only for this one. To change which releases it covers, use Change on the page of the feature set.',
            'It stays stored as archived.'
        ])
    })
    it('words a branch pin on both sides', () => {
        const pin = branchLink({ minLifecycle: 'GENERAL_AVAILABILITY' })
        const lines = [
            'Archive this link?',
            'It is the link by which the newest release of feature set Release 3 that has reached General availability describes Payments 1.2. Archiving it ends that for every release of the feature set.',
            'It stays stored as archived and is no longer listed on either side.'
        ]
        expect(archiveConfirmLines(pin, 'SOURCE')).toEqual(lines)
        expect(archiveConfirmLines(pin, 'TARGET')).toEqual(lines)
    })
    it('holds no undefined or null when the link resolves to no release', () => {
        for (const link of [BRANCH_PIN, branchLink({ source: null, targetRange: 'vers:semver/>=1.0.0', targetRelease: undefined })]) {
            for (const side of ['SOURCE', 'TARGET'] as const) {
                for (const line of archiveConfirmLines(link as unknown as RefLink, side)) {
                    expect(line).not.toMatch(/undefined|null/)
                }
            }
        }
    })
    it('leaves the lines of a release link as they were', () => {
        expect(archiveConfirmLines(A_PIN as unknown as RefLink, 'SOURCE')).toEqual([
            'Archive this link?', 'It stays stored as archived and is no longer listed on either release.'])
    })
    it('an incoming release link keeps working with a fixture without the new fields', () => {
        const old = incoming({ n: 9, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRelease: P2 })
        expect(archiveConfirmLines({ ...old, sourceKind: undefined } as unknown as RefLink, 'TARGET')).toHaveLength(2)
    })
})
