import { describe, expect, it } from 'vitest'
import {
    COLLAPSED_RELEASES, LINK_SIDES, LinkSide, REFERENCE_TYPE_OPTIONS, TARGET_KIND_OPTIONS, TARGET_MODE_OPTIONS,
    archiveConfirmLines, canSubmit, clampPage, componentRoute, createInput, documentIdentifierTags, isDocumentRelease,
    pinCandidateOptions, plainText, rangeView, refusalOf, releaseRoute, replaceNotice, replacedLink, scopeLines,
    shownReleases, splitReferences, targetOptions, type ReferenceForm
} from './releaseReferences'
import {
    A, A_DERIVED_FROM, A_PIN, A_RANGE, DOC, LIB, ORG, P, P1, P2, P2_BY_PIN, P2_BY_RANGE, P3, Q, RANGE_Q, TM, TM_DETAILS,
    PLAIN_DETAILS, incoming, manyReleases, outgoing, uuidOf
} from './__fixtures__/releaseReferences/fixtures'

// TPF-333 (design TPF-308 4.2): the view model of the References tab, without mounting anything.

const RLO = '\u202E'

describe('splitReferences (T-2630)', () => {
    it('splits the outgoing links by type in served order and passes the incoming lists on', () => {
        const describedBy = [P2_BY_PIN, P2_BY_RANGE]
        const answer = { outgoing: [A_PIN, A_DERIVED_FROM, A_RANGE], describedBy, derivedBy: [A.derivedBy[0]] }
        const split = splitReferences(answer)
        expect(split.describes).toEqual([A_PIN, A_RANGE])
        expect(split.derivedFrom).toEqual([A_DERIVED_FROM])
        expect(split.describedBy).toBe(describedBy)
        expect(split.derivedBy).toEqual([A.derivedBy[0]])
    })
    it('gives empty lists for null and missing lists', () => {
        for (const data of [null, undefined, {}, { outgoing: null, describedBy: null, derivedBy: null }]) {
            expect(splitReferences(data)).toEqual({ describes: [], derivedFrom: [], derivedBy: [], describedBy: [] })
        }
    })
})

describe('isDocumentRelease', () => {
    it('reads the identifier, not the kind', () => {
        expect(isDocumentRelease(TM_DETAILS)).toBe(true)
        expect(isDocumentRelease({ kind: 'DOCUMENT', identifiers: [] })).toBe(false)
        expect(isDocumentRelease({ identifiers: [{ idType: 'COMPLIANCE_DOCUMENT', idValue: 'SOC_2_TYPE_I' }] })).toBe(true)
        expect(isDocumentRelease({ identifiers: [{ idType: 'PURL', idValue: 'pkg:x' }] })).toBe(false)
        expect(isDocumentRelease(PLAIN_DETAILS)).toBe(false)
        expect(isDocumentRelease(null)).toBe(false)
    })
})

describe('rangeView', () => {
    it('the expanded range list (T-2631): the range as stored, the releases in served order', () => {
        const link = { ...A_RANGE, rangeExtent: 'BOUNDED' }
        const v = rangeView(link)!
        expect(v.text).toBe(RANGE_Q)
        expect(v.releases).toEqual([P3, P2, P1])
        expect(v.listedOf).toBeNull()
        expect(v.standing).toBe(false)
        expect(v.unreadable).toBe(false)
        expect(v.total).toBe(3)
        expect(v.tested).toBe(12)
    })
    it('the standing mark (T-2632)', () => {
        expect(rangeView({ ...A_RANGE, rangeExtent: 'STANDING' })!.standing).toBe(true)
        expect(rangeView({ ...A_RANGE, rangeExtent: 'BOUNDED' })!.standing).toBe(false)
        const unknown = rangeView({ ...A_RANGE, rangeExtent: null })!
        expect(unknown.standing).toBe(false)
        expect(unknown.unreadable).toBe(true)
    })
    it('passes the scope states on (T-2633)', () => {
        const withScope = (scope: any) => rangeView({ ...A_RANGE, scope })!
        const partial = withScope({ state: 'PARTIAL', tested: 10000, total: 3, noOrder: 0, releases: [P3, P2, P1] })
        expect(partial.state).toBe('PARTIAL')
        expect(partial.tested).toBe(10000)
        for (const state of ['SCHEME_CHANGED', 'UNREADABLE']) {
            const v = withScope({ state, tested: 5, total: 0, noOrder: 0, releases: [] })
            expect(v.state).toBe(state)
            expect(v.releases).toEqual([])
        }
        expect(withScope({ state: 'RESOLVED', tested: 9, total: 3, noOrder: 2, releases: [P3, P2, P1] }).noOrder).toBe(2)
        const two = manyReleases(7000, 200)
        expect(withScope({ state: 'RESOLVED', tested: 5000, total: 1234, noOrder: 0, releases: two }).listedOf).toEqual({ listed: 200, total: 1234 })
        expect(withScope({ state: 'RESOLVED', tested: 5000, total: 200, noOrder: 0, releases: two }).listedOf).toBeNull()
    })
    it('is null for a pin', () => {
        expect(rangeView(A_PIN)).toBeNull()
    })
    it('words the scope lines by state', () => {
        const lines = (scope: any) => scopeLines(rangeView({ ...A_RANGE, scope })!)
        expect(lines({ state: 'RESOLVED', tested: 12, total: 3, noOrder: 0, releases: [P3, P2, P1] }))
            .toEqual({ count: '3 of 12 releases', listed: null, state: null, noOrder: null })
        expect(lines({ state: 'PARTIAL', tested: 10000, total: 3, noOrder: 0, releases: [] }).state)
            .toBe('This component has more releases than are tested: only its newest 10000 were. Older releases may be in scope too.')
        expect(lines({ state: 'SCHEME_CHANGED', tested: 1, total: 0, noOrder: 0, releases: [] }).state)
            .toBe('Written for another version scheme than the component has now; it reaches no release. Replace the range.')
        expect(lines({ state: 'UNREADABLE', tested: 1, total: 0, noOrder: 0, releases: [] }).state)
            .toBe('This range can no longer be read; it reaches no release.')
        expect(lines({ state: 'RESOLVED', tested: 9, total: 3, noOrder: 2, releases: [] }).noOrder)
            .toBe('2 release(s) of this component have a version without an order; a range never reaches them. Pin them if they belong.')
        expect(lines({ state: 'RESOLVED', tested: 5000, total: 1234, noOrder: 0, releases: manyReleases(7000, 200) }).listed)
            .toBe('The newest 200 of 1234 are listed.')
    })
})

describe('shownReleases (T-2634)', () => {
    it('shows ten collapsed and all expanded', () => {
        expect(COLLAPSED_RELEASES).toBe(10)
        const ten = manyReleases(100, 10)
        const eleven = manyReleases(200, 11)
        expect(shownReleases(ten, false)).toHaveLength(10)
        expect(shownReleases(eleven, false)).toEqual(eleven.slice(0, 10))
        expect(shownReleases(eleven, true)).toHaveLength(11)
        expect(shownReleases(null, false)).toEqual([])
    })
})

describe('documentIdentifierTags (T-2635)', () => {
    it('labels the values in served order', () => {
        expect(documentIdentifierTags(TM)).toEqual({ tags: [
            { kind: 'Specification', label: 'Threat model' },
            { kind: 'Compliance document', label: 'FedRAMP' }
        ], more: 0 })
    })
    it('shows a value outside the lists as stored', () => {
        expect(documentIdentifierTags({ documentIdentifiers: [{ idType: 'COMPLIANCE_DOCUMENT', idValue: 'FedRAMP' }] }).tags)
            .toEqual([{ kind: 'Compliance document', label: 'FedRAMP' }])
    })
    it('shows four and counts the rest', () => {
        const six = Array.from({ length: 6 }, () => ({ idType: 'SPECIFICATION', idValue: 'THREAT_MODEL' }))
        const t = documentIdentifierTags({ documentIdentifiers: six })
        expect(t.tags).toHaveLength(4)
        expect(t.more).toBe(2)
        expect(documentIdentifierTags({ documentIdentifiers: [] })).toEqual({ tags: [], more: 0 })
    })
})

describe('plainText (T-2636)', () => {
    it('makes control characters visible', () => {
        expect(plainText(`a${RLO}b`)).toBe('a[U+202E]b')
        expect(plainText('a\u0007b')).toBe('a[U+0007]b')
        expect(plainText('a\u2066b')).toBe('a[U+2066]b')
        expect(plainText('a\u0085b')).toBe('a[U+0085]b')
        expect(plainText('a\u200Fb\u061C')).toBe('a[U+200F]b[U+061C]')
    })
    it('leaves markup and punctuation as they are', () => {
        expect(plainText('<img src=x onerror=alert(1)>')).toBe('<img src=x onerror=alert(1)>')
        expect(plainText('"\'&()')).toBe('"\'&()')
        expect(plainText(RANGE_Q)).toBe(RANGE_Q)
        expect(plainText(null)).toBe('')
    })
})

describe('routes (T-2637)', () => {
    it('answers named routes for canonical uuids', () => {
        expect(releaseRoute(P2.uuid)).toEqual({ name: 'ReleaseView', params: { uuid: P2.uuid } })
        expect(componentRoute(P, ORG)).toEqual({ name: 'ProductsOfOrg', params: { orguuid: ORG, compuuid: P.uuid } })
        expect(componentRoute(TM, ORG)).toEqual({ name: 'ComponentsOfOrg', params: { orguuid: ORG, compuuid: TM.uuid } })
    })
    it('answers null for anything else', () => {
        for (const bad of ['javascript:alert(1)', '../x', '', null, undefined]) {
            expect(releaseRoute(bad)).toBeNull()
            expect(componentRoute({ uuid: bad, type: 'PRODUCT' }, ORG)).toBeNull()
            expect(componentRoute(P, bad)).toBeNull()
        }
    })
})

const form = (over: Partial<ReferenceForm>): ReferenceForm => ({
    sourceRelease: DOC.uuid, type: 'DESCRIBES', targetComponent: P.uuid, mode: 'PIN',
    targetRelease: P2.uuid, targetRange: '', note: '', ...over
})

describe('createInput', () => {
    it('the two target modes (T-2638)', () => {
        const pin = createInput(form({}), [])
        expect(pin).toEqual({ sourceRelease: DOC.uuid, type: 'DESCRIBES', targetComponent: P.uuid, targetRelease: P2.uuid })
        for (const k of ['targetRange', 'note', 'replaces']) expect(Object.prototype.hasOwnProperty.call(pin, k)).toBe(false)

        const range = createInput(form({ mode: 'RANGE', targetRange: '  vers:semver/>=1.0.0  ' }), [])
        expect(range.targetRange).toBe('vers:semver/>=1.0.0')
        expect(Object.prototype.hasOwnProperty.call(range, 'targetRelease')).toBe(false)

        const derived = createInput(form({ type: 'DERIVED_FROM', mode: 'RANGE', targetRange: 'vers:semver/>=1.0.0' }), [])
        expect(derived.targetRelease).toBe(P2.uuid)
        expect(Object.prototype.hasOwnProperty.call(derived, 'targetRange')).toBe(false)

        expect(Object.prototype.hasOwnProperty.call(createInput(form({ note: '   ' }), []), 'note')).toBe(false)
        expect(createInput(form({ note: '  scope of the audit  ' }), []).note).toBe('scope of the audit')
    })
    it('adds replaces only for a live range of the same type to the same target (T-2639)', () => {
        const toP = { ...A_RANGE, rangeExtent: 'BOUNDED' }
        const derivedPinToP = outgoing({ n: 1777, type: 'DERIVED_FROM', source: DOC, sourceComponent: TM, targetComponent: P, targetRelease: P2 }, null)
        const outgoingLinks = [A_PIN, toP, derivedPinToP]
        expect(createInput(form({ mode: 'RANGE', targetRange: 'vers:generic/>=3' }), outgoingLinks).replaces).toBe(toP.uuid)
        expect(createInput(form({ mode: 'RANGE', targetRange: 'vers:generic/>=3', targetComponent: Q.uuid }), outgoingLinks).replaces).toBeUndefined()
        expect(createInput(form({ mode: 'PIN' }), outgoingLinks).replaces).toBeUndefined()
        expect(createInput(form({ type: 'DERIVED_FROM', mode: 'PIN' }), [derivedPinToP]).replaces).toBeUndefined()
        expect(replacedLink({ type: 'DESCRIBES', targetComponent: P.uuid, mode: 'RANGE' }, [derivedPinToP])).toBeNull()
    })
    it('says what the replace notice says', () => {
        expect(replaceNotice(A_RANGE)).toBe(`This release already describes Payments by the range ${RANGE_Q}. `
            + 'Saving archives that range and writes the new one in one step. '
            + 'A release the new range does not hold is then no longer described by this release.')
    })
    it('is submittable only when the active mode has what it sends', () => {
        expect(canSubmit(form({}))).toBe(true)
        expect(canSubmit(form({ targetComponent: null }))).toBe(false)
        expect(canSubmit(form({ targetRelease: null }))).toBe(false)
        expect(canSubmit(form({ mode: 'RANGE', targetRange: '  ' }))).toBe(false)
        expect(canSubmit(form({ mode: 'RANGE', targetRange: 'vers:semver/>=1.0.0', targetRelease: null }))).toBe(true)
        expect(canSubmit(form({ type: 'DERIVED_FROM', mode: 'RANGE', targetRange: 'x', targetRelease: null }))).toBe(false)
    })
})

describe('the target and pin candidate options', () => {
    const otherOrg = { uuid: uuidOf(77), name: 'Elsewhere', org: uuidOf(78), type: 'PRODUCT', status: 'ACTIVE' }
    const rows = [
        { ...P, org: ORG }, { ...Q, org: ORG, status: 'ARCHIVED' }, otherOrg, { ...TM, org: ORG }, { ...LIB, org: ORG }
    ]
    it('offers this organization only, never an archived one, and for Describes not the source component', () => {
        expect(targetOptions(rows, ORG, 'DESCRIBES', TM.uuid)).toEqual([
            { label: 'Payments', value: P.uuid }, { label: 'Ledger library', value: LIB.uuid }
        ])
        expect(targetOptions(rows, ORG, 'DERIVED_FROM', TM.uuid).map(o => o.value)).toEqual([P.uuid, TM.uuid, LIB.uuid])
        expect(targetOptions(null, ORG, 'DESCRIBES', TM.uuid)).toEqual([])
    })
    it('lists the candidates newest first as version and date', () => {
        const opts = pinCandidateOptions([P1, P3, P2])
        expect(opts.map(o => o.value)).toEqual([P3.uuid, P2.uuid, P1.uuid])
        expect(opts[0].label.startsWith('1.3 - ')).toBe(true)
    })
    it('has the option lists the form renders', () => {
        expect(REFERENCE_TYPE_OPTIONS).toEqual([{ label: 'Describes', value: 'DESCRIBES' }, { label: 'Derived from', value: 'DERIVED_FROM' }])
        expect(TARGET_KIND_OPTIONS).toEqual([{ label: 'Component', value: 'COMPONENT' }, { label: 'Product', value: 'PRODUCT' }])
        expect(TARGET_MODE_OPTIONS).toEqual([{ label: 'One release', value: 'PIN' }, { label: 'A version range', value: 'RANGE' }])
        expect(LINK_SIDES).toEqual(['SOURCE', 'TARGET'])
    })
})

describe('refusalOf (T-2641)', () => {
    it('reads the text and the reason of a refused rule', () => {
        const err = { errors: [{ message: 'A live link of this source release, type and target already exists.',
            extensions: { code: 'RELEASE_REFERENCE_REFUSED', reason: 'DUPLICATE' } }] }
        expect(refusalOf(err)).toEqual({ text: 'A live link of this source release, type and target already exists.', reason: 'DUPLICATE' })
    })
    it('has no reason for anything else', () => {
        expect(refusalOf({ errors: [{ message: 'Not authorized' }] })).toEqual({ text: 'Not authorized', reason: null })
        expect(refusalOf({ errors: [{ message: 'x', extensions: { code: 'BAD_REQUEST', reason: 'DUPLICATE' } }] }).reason).toBeNull()
    })
})

describe('archiveConfirmLines (T-2657)', () => {
    it('gives a pin two lines from either side', () => {
        const lines = ['Archive this link?', 'It stays stored as archived and is no longer listed on either release.']
        expect(archiveConfirmLines(A_PIN, LinkSide.SOURCE)).toEqual(lines)
        expect(archiveConfirmLines(P2_BY_PIN, LinkSide.TARGET)).toEqual(lines)
    })
    it('gives a range three lines from the document side', () => {
        for (const [extent, later] of [['STANDING', true], ['BOUNDED', false], [null, false]] as const) {
            const lines = archiveConfirmLines({ ...A_RANGE, rangeExtent: extent }, LinkSide.SOURCE)
            expect(lines).toHaveLength(3)
            expect(lines[0]).toBe('Archive this range?')
            expect(lines[1]).toContain('Payments')
            expect(lines[1]).toContain(RANGE_Q)
            expect(lines[1]).toContain('Archiving it ends that for all of them.')
            expect(lines[1].includes(', later ones included')).toBe(later)
            expect(lines.join(' ')).not.toContain('not only from this release')
        }
    })
    it('gives a range four lines from the product side', () => {
        const lines = archiveConfirmLines(P2_BY_RANGE, LinkSide.TARGET)
        expect(lines).toHaveLength(4)
        expect(lines[0]).toBe('Archive this range for every release it covers?')
        expect(lines[1]).toBe(`Threat model 1.0 describes Payments by the range ${RANGE_Q}: every release of Payments in it, later ones included.`)
        expect(lines[2]).toContain('not only from this release')
        expect(lines[3]).toBe('It stays stored as archived.')
        expect(archiveConfirmLines({ ...P2_BY_RANGE, rangeExtent: 'BOUNDED' }, LinkSide.TARGET)[1]).not.toContain('later ones included')
    })
    it('makes control characters visible and keeps the range as written', () => {
        const hostile = { ...P2_BY_RANGE, sourceComponent: { ...TM, name: `Threat${RLO}model` } }
        const lines = archiveConfirmLines(hostile, LinkSide.TARGET)
        expect(lines[1]).toContain('Threat[U+202E]model')
        expect(lines[1]).not.toContain(RLO)
        expect(lines[1]).toContain(RANGE_Q)
    })
    it('names no number of releases', () => {
        for (const side of LINK_SIDES) {
            for (const l of [A_PIN, A_RANGE, incoming({ n: 1, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: 'vers:semver/>=1.0.0' })]) {
                expect(archiveConfirmLines(l, side).join(' ')).not.toMatch(/\d+ releases?/)
            }
        }
    })
})

describe('clampPage (T-2660)', () => {
    it('keeps the page or moves to the last one', () => {
        expect(clampPage(2, 51, 50)).toBe(2)
        expect(clampPage(2, 50, 50)).toBe(1)
        expect(clampPage(3, 0, 50)).toBe(1)
        expect(clampPage(1, 0, 50)).toBe(1)
        expect(clampPage(0, 10, 50)).toBe(1)
        expect(clampPage(NaN, 10, 50)).toBe(1)
        expect(clampPage('2', 200, 50)).toBe(1)
    })
})
