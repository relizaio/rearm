import { describe, it, expect, vi } from 'vitest'
import { BULK_SET_SUPPORT_BY_SELECTOR, SELECTOR_OVER_CAP_TEXT, SUPPORT_BULK_SELECTOR_COUNT, emptySelectorChoice,
    fetchSelectorCount, selectorCountText, selectorInput, selectorRelease, submitBySelector, validateSelector,
    BULK_SET_SUPPLIER_BY_SELECTOR, SUPPLIER_SELECTOR_FORM_OPTIONS, SUPPLIER_SELECTOR_OVER_CAP_TEXT, emptySupplierForm, emptySupplierSelectorChoice,
    SUPPLIER_SCOPE_OPTIONS, SUPPLIER_ORG_SCOPE_TEXT, SUPPLIER_SWEEP_EFFECT_TEXT,
    submitSupplierBySelector, validateSupplierSweep, selectorNoMatchText, selectorSkipNote, bulkConfirmLabel,
    BULK_DIALOG_TITLES, bulkDialogTitle }
    from './bulkSelectorForm'
import type { BulkSelectorChoice } from './bulkSelectorForm'
import { emptyBulkForm } from './useBulkAttest'
import { NO_IDENTITY_SENTENCE, SET_HASH_JUSTIFICATION, BULK_HASH_JUSTIFICATION_BY_SELECTOR, CLEAR_HASH_JUSTIFICATION,
    RELEASE_SBOM_HASHLESS_SELECTOR_COUNT, clearHashJustification, countHashlessBySelector, skippedKeysText,
    submitHashJustification, validateHashJustification } from './releaseSbomHashJustification'
import { attestationVariables, emptyAttestationForm, validateAttestation } from './supportAttestationInput'

const choice = (over: Partial<BulkSelectorChoice>): BulkSelectorChoice => ({ ...emptySelectorChoice(), ...over })
const DEB = choice({ form: 'NAMESPACE', type: 'deb', namespace: 'debian' })

function client (result: any) {
    const mutate = vi.fn(async () => ({ data: result }))
    const query = vi.fn(async (_opts: any) => ({ data: {
        supportBulkSelectorCount: { matched: 42, overCap: false },
        releaseSbomHashlessSelectorCount: 7 } }))
    return { c: { query, mutate } as any, mutate, query }
}

/** FDAW-14 row 17: the selector forms of the bulk dialog. */
describe('the selector', () => {
    it('defaults to Shown components and, for the selector forms, to This release', () => {
        expect(emptySelectorChoice()).toEqual({ form: 'EXPLICIT', type: '', namespace: '', scope: 'RELEASE' })
    })

    it('This release sends the page release; Whole organization sends null and says so', () => {
        expect(selectorRelease(DEB, 'rel-1')).toBe('rel-1')
        expect(selectorRelease({ ...DEB, scope: 'ORGANIZATION' }, 'rel-1')).toBeNull()
        expect(selectorCountText(3, 'RELEASE')).toBe('Matches 3 components in this release')
        expect(selectorCountText(3, 'ORGANIZATION')).toBe('Matches 3 components across the organization')
    })

    it.each(['Deb', 'np%', ''])('refuses the type %j', (type) => {
        expect(validateSelector(choice({ form: 'TYPE', type }))).not.toEqual([])
    })

    it('accepts a valid type, needs a namespace for By namespace, and checks nothing for Shown', () => {
        expect(validateSelector(choice({ form: 'TYPE', type: 'deb' }))).toEqual([])
        expect(validateSelector(choice({ form: 'NAMESPACE', type: 'deb', namespace: ' ' }))).not.toEqual([])
        expect(validateSelector(choice({ form: 'EXPLICIT', type: 'Deb' }))).toEqual([])
        expect(selectorInput(choice({ form: 'TYPE', type: 'deb', namespace: 'x' })))
            .toEqual({ form: 'TYPE', type: 'deb', namespace: null })
        expect(selectorInput(choice({ form: 'EXPLICIT' }))).toBeNull()
    })

    it('the confirm stage sends one count with the same selector and scope', async () => {
        const { c, query } = client({})
        expect(await fetchSelectorCount(c, 'org-1', DEB, 'rel-1')).toEqual({ matched: 42, overCap: false })
        expect(query).toHaveBeenCalledTimes(1)
        expect((query.mock.calls[0] as any)[0].query).toBe(SUPPORT_BULK_SELECTOR_COUNT)
        expect((query.mock.calls[0] as any)[0].variables).toEqual({ orgUuid: 'org-1',
            selector: { form: 'NAMESPACE', type: 'deb', namespace: 'debian' }, releaseUuid: 'rel-1' })
    })

    it('names the narrowing line shown, with the confirm disabled, over the cap', () => {
        expect(SELECTOR_OVER_CAP_TEXT).toBe('Matches more than 1000 components; narrow the selector by namespace or to'
            + ' this release, or use Shown components')
    })

    it('sends one selector call with the typed selector, no walk, and an end-of-support-only sweep', async () => {
        const { c, mutate, query } = client({ bulkSetSbomComponentSupportBySelector: { bulkAct: 'act-9',
            matchedCount: 2, appliedCount: 2, skippedCount: 0, failedCount: 0,
            results: [{ sbomComponentUuid: 'a', outcome: 'APPLIED', message: null },
                { sbomComponentUuid: 'b', outcome: 'APPLIED', message: null }] } })
        const at = '2026-11-06T10:00:00Z'
        const out = await submitBySelector(c, 'org-1', { ...DEB, scope: 'ORGANIZATION' }, 'rel-1',
            { ...emptyBulkForm(), reason: 'deb backlog', endOfSupportMode: 'UNKNOWN',
                endOfSupportUnknownCode: 'NO_COMMITTED_END_OF_SUPPORT', assessedAt: at })
        expect(query).not.toHaveBeenCalled()
        expect(mutate).toHaveBeenCalledTimes(1)
        const opts = (mutate.mock.calls[0] as any)[0]
        expect(opts.mutation).toBe(BULK_SET_SUPPORT_BY_SELECTOR)
        expect(opts.variables.selector).toEqual({ form: 'NAMESPACE', type: 'deb', namespace: 'debian' })
        expect(opts.variables.releaseUuid).toBeNull()
        expect(opts.variables.endOfSupportUnknown).toEqual({ code: 'NO_COMMITTED_END_OF_SUPPORT', text: null })
        expect(opts.variables.assessedAt).toBe(at)
        expect(opts.variables.endOfSupportDate).toBeNull()
        expect(opts.variables.levelOfSupport).toBeNull()
        expect(out.matched).toBe(2)
        expect(out.applied).toBe(2)
        expect(out.bulkActs).toEqual(['act-9'])
    })

    it('blocks OTHER without a text before any call', async () => {
        const { c, mutate } = client({})
        const out = await submitBySelector(c, 'org-1', DEB, 'rel-1', { ...emptyBulkForm(), reason: 'r',
            endOfSupportMode: 'UNKNOWN', endOfSupportUnknownCode: 'OTHER' })
        expect(out.aborted).toBe(true)
        expect(mutate).not.toHaveBeenCalled()
    })
})

/** FDAW-14 row 17: the Missing hashes half. */
describe('the hash justification half', () => {
    const result = (skippedKeys: string[]) => ({ releaseSbom: 'h-1', revision: 2, hashes: [], skippedKeys })

    it('has the no-identity sentence', () => {
        expect(NO_IDENTITY_SENTENCE).toBe('No release SBOM identity exists for this release yet: publish it to TEA'
            + ' or build a package first')
    })

    it('Shown sends the checked keys to setReleaseSbomHashJustification', async () => {
        const { c, mutate } = client({ setReleaseSbomHashJustification: result([]) })
        const input = { code: 'DISTRIBUTION_PUBLISHES_NO_HASH', text: '', reason: 'r' }
        expect(validateHashJustification(choice({}), ['k1', 'k2'], input)).toEqual([])
        await submitHashJustification(c, 'h-1', choice({}), ['k1', 'k2'], input)
        const opts = (mutate.mock.calls[0] as any)[0]
        expect(opts.mutation).toBe(SET_HASH_JUSTIFICATION)
        expect(opts.variables).toEqual({ releaseSbom: 'h-1', keys: ['k1', 'k2'], code: 'DISTRIBUTION_PUBLISHES_NO_HASH',
            text: null, reason: 'r' })
    })

    it('By namespace previews the count, then sends the selector, and lists the skipped keys', async () => {
        const { c, mutate, query } = client({ bulkSetReleaseSbomHashJustificationBySelector: result(['k3']) })
        expect(await countHashlessBySelector(c, 'h-1', DEB)).toBe(7)
        expect((query.mock.calls[0] as any)[0].query).toBe(RELEASE_SBOM_HASHLESS_SELECTOR_COUNT)
        const r = await submitHashJustification(c, 'h-1', DEB, [], { code: 'OTHER', text: 'vendored', reason: '' })
        const opts = (mutate.mock.calls[0] as any)[0]
        expect(opts.mutation).toBe(BULK_HASH_JUSTIFICATION_BY_SELECTOR)
        expect(opts.variables.selector).toEqual({ form: 'NAMESPACE', type: 'deb', namespace: 'debian' })
        expect(skippedKeysText(r)).toEqual(['k3: left as justified'])
    })

    it('Shown with nothing checked, a missing code, and OTHER without a text are refused', () => {
        expect(validateHashJustification(choice({}), [], { code: 'OTHER', text: 'x', reason: '' })).not.toEqual([])
        expect(validateHashJustification(choice({}), ['k'], { code: null, text: '', reason: '' })).not.toEqual([])
        expect(validateHashJustification(choice({}), ['k'], { code: 'OTHER', text: '', reason: '' })).not.toEqual([])
    })

    it('Clear needs a reason', async () => {
        const { c, mutate } = client({ clearReleaseSbomHashJustification: result([]) })
        await expect(clearHashJustification(c, 'h-1', ['k1'], ' ')).rejects.toThrow('needs a reason')
        await clearHashJustification(c, 'h-1', ['k1'], 'wrong code')
        expect((mutate.mock.calls[0] as any)[0].mutation).toBe(CLEAR_HASH_JUSTIFICATION)
    })
})

/** FDAW-14 row 17: the per-component editor. */
describe('the per-component editor', () => {
    it('sends clearEndOfSupportUnknown with a reason, and needs the reason', () => {
        const form = { ...emptyAttestationForm(), clearEndOfSupportUnknown: true, reason: 'wrong component' }
        const vars = attestationVariables('c-1', form, { endOfSupportUnknown: { code: 'OTHER', text: 'x' } })
        expect(vars).toEqual({ sbomComponentUuid: 'c-1', clearEndOfSupportUnknown: true, reason: 'wrong component' })
        expect(validateAttestation({ ...form, reason: '' }).join(' ')).toContain('Clearing the justified unknown')
    })

    it('on a row with a date sends clearMilestones END_OF_SUPPORT, the unknown and the reason in one call', () => {
        const form = { ...emptyAttestationForm(), endOfSupportDate: '2030-01-01', endOfSupportMode: 'UNKNOWN' as const,
            endOfSupportUnknownCode: 'SUPPLIER_PUBLISHES_NO_DATE', reason: 'the date was a guess' }
        const vars = attestationVariables('c-1', form, { endOfSupportDate: '2030-01-01' })
        expect(vars).toEqual({ sbomComponentUuid: 'c-1', reason: 'the date was a guess',
            endOfSupportUnknown: { code: 'SUPPLIER_PUBLISHES_NO_DATE', text: null }, clearMilestones: ['END_OF_SUPPORT'] })
    })

    it('a new choice replaces a stored unknown; the same one sends nothing', () => {
        const stored = { endOfSupportUnknown: { code: 'OTHER', text: 'old' } }
        const same = { ...emptyAttestationForm(), endOfSupportMode: 'UNKNOWN' as const, endOfSupportUnknownCode: 'OTHER',
            endOfSupportUnknownText: 'old' }
        expect(attestationVariables('c-1', same, stored)).toEqual({ sbomComponentUuid: 'c-1' })
        const changed = { ...same, endOfSupportUnknownCode: 'COMMUNITY_PROJECT' }
        expect(attestationVariables('c-1', changed, stored).endOfSupportUnknown)
            .toEqual({ code: 'COMMUNITY_PROJECT', text: 'old' })
    })
})

/** FDAW-15 row 16 (REQ-15): the Supplier half of the bulk dialog. */
describe('the supplier sweep', () => {
    const SUP = { ...emptySupplierSelectorChoice(), form: 'NAMESPACE' as const, type: 'deb', namespace: 'debian' }
    const form = { supplier: '  Debian Project  ', reason: ' upstream is Debian ' }

    it('offers the two selector forms and no Shown components', () => {
        expect(SUPPLIER_SELECTOR_FORM_OPTIONS.map(o => o.label)).toEqual(['By ecosystem', 'By namespace'])
        expect(SUPPLIER_SELECTOR_FORM_OPTIONS.map(o => o.value)).not.toContain('EXPLICIT')
        expect(emptySupplierSelectorChoice()).toEqual({ form: 'TYPE', type: '', namespace: '', scope: 'RELEASE' })
    })

    it('the confirm stage sends one supportBulkSelectorCount for the same selector and scope', async () => {
        const { c, query, mutate } = client({})
        const count = await fetchSelectorCount(c, 'org-1', SUP, 'rel-1')
        expect(count).toEqual({ matched: 42, overCap: false })
        expect(query).toHaveBeenCalledTimes(1)
        const opts = (query.mock.calls[0] as any)[0]
        expect(opts.query).toBe(SUPPORT_BULK_SELECTOR_COUNT)
        expect(opts.variables).toEqual({ orgUuid: 'org-1', releaseUuid: 'rel-1',
            selector: { form: 'NAMESPACE', type: 'deb', namespace: 'debian' } })
        expect(mutate).not.toHaveBeenCalled()
    })

    it('confirm sends one bulkSetSbomComponentSupplierBySelector with the selector, scope, supplier and reason, and no walk', async () => {
        const { c, mutate, query } = client({ bulkSetSbomComponentSupplierBySelector: { bulkAct: 'act-s',
            matchedCount: 3, appliedCount: 2, skippedCount: 1, failedCount: 0,
            results: [{ sbomComponentUuid: 'a', outcome: 'APPLIED', message: null },
                { sbomComponentUuid: 'b', outcome: 'APPLIED', message: null },
                { sbomComponentUuid: 'c', outcome: 'SKIPPED_HAS_SUPPLIER', message: null }] } })
        const out = await submitSupplierBySelector(c, 'org-1', SUP, 'rel-1', form)
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(query).not.toHaveBeenCalled()
        const opts = (mutate.mock.calls[0] as any)[0]
        expect(opts.mutation).toBe(BULK_SET_SUPPLIER_BY_SELECTOR)
        expect(opts.variables).toEqual({ orgUuid: 'org-1', releaseUuid: 'rel-1',
            selector: { form: 'NAMESPACE', type: 'deb', namespace: 'debian' },
            supplier: 'Debian Project', reason: 'upstream is Debian' })
        expect(out.matched).toBe(3)
        expect(out.applied).toBe(2)
        expect(out.skippedHasSupplier).toBe(1)
        expect(out.unknownOutcomes).toBe(0)
        expect(out.applied + out.skippedHasSupplier + out.failed).toBe(out.matched)
        expect(out.bulkActs).toEqual(['act-s'])
    })

    it('Whole organization is refused before any call with the rule text', async () => {
        const { c, mutate } = client({})
        const org = { ...SUP, scope: 'ORGANIZATION' as const }
        const out = await submitSupplierBySelector(c, 'org-1', org, 'rel-1', form)
        expect(out.aborted).toBe(true)
        expect(out.error).toBe(SUPPLIER_ORG_SCOPE_TEXT)
        expect(mutate).not.toHaveBeenCalled()
        expect(validateSupplierSweep(org, form)).toContain(SUPPLIER_ORG_SCOPE_TEXT)
    })

    it('This release without a page release uuid aborts with the rule text and sends nothing', async () => {
        const { c, mutate } = client({})
        for (const page of [null, undefined]) {
            const out = await submitSupplierBySelector(c, 'org-1', SUP, page, form)
            expect(out.aborted).toBe(true)
            expect(out.error).toBe(SUPPLIER_ORG_SCOPE_TEXT)
        }
        expect(mutate).not.toHaveBeenCalled()
    })

    it('the supplier half offers This release only, and its texts are the designed ones (F-1, F-2)', () => {
        expect(SUPPLIER_SCOPE_OPTIONS).toEqual([{ label: 'This release', value: 'RELEASE' }])
        expect(SUPPLIER_ORG_SCOPE_TEXT).toBe('For a supplier across the organization, use a rule: Make it a rule opens'
            + ' Organization Settings > SBOM Rules. A rule also covers components that arrive later, but its supplier is used'
            + ' only where the SBOM states none. To replace a supplier the SBOM states, run this sweep in a release that holds'
            + ' the component, or set it on the component.')
        expect(SUPPLIER_SWEEP_EFFECT_TEXT).toBe('This writes the same supplier to every matching component of this release'
            + ' that has no supplier entered by a person or a rule; a component that has one is skipped, never replaced. The'
            + ' supplier is set on the component for the whole organization: it replaces the supplier the SBOM states, in'
            + ' every release and export that holds the component.')
    })

    it.each(['', '   '])('a blank supplier %j blocks confirm and sends nothing', async (supplier) => {
        expect(validateSupplierSweep(SUP, { ...emptySupplierForm(), supplier })).toContain('supplier is required')
        const { c, mutate } = client({})
        const out = await submitSupplierBySelector(c, 'org-1', SUP, 'rel-1', { supplier, reason: '' })
        expect(out.aborted).toBe(true)
        expect(mutate).not.toHaveBeenCalled()
    })

    it('the over-cap line points to no Shown components, which this half does not offer', () => {
        expect(SUPPLIER_SELECTOR_OVER_CAP_TEXT).toBe('Matches more than 1000 components; narrow the selector by'
            + ' namespace')
        expect(SUPPLIER_SELECTOR_OVER_CAP_TEXT).not.toContain('Shown components')
    })

    it('refuses the explicit form and an over-long supplier', () => {
        expect(validateSupplierSweep({ ...SUP, form: 'EXPLICIT' }, form)).not.toEqual([])
        expect(validateSupplierSweep(SUP, { supplier: 'x'.repeat(513), reason: '' }))
            .toContain('supplier is longer than 512 characters')
        expect(validateSupplierSweep(SUP, form)).toEqual([])
    })
})

// FDAW-171 T-7: the confirm stage at zero names the selector; above zero a skip note says what the count includes.
describe('the confirm stage count lines (FDAW-171)', () => {
    it('bulkConfirmLabel: no count at zero, singular at one (FDAW-319)', () => {
        expect(bulkConfirmLabel('Assign to', 0)).toBe('Assign to components')
        expect(bulkConfirmLabel('Assign to', null)).toBe('Assign to components')
        expect(bulkConfirmLabel('Apply to', undefined)).toBe('Apply to components')
        expect(bulkConfirmLabel('Attest', 1)).toBe('Attest 1 component')
        expect(bulkConfirmLabel('Apply to', 1)).toBe('Apply to 1 component')
        expect(bulkConfirmLabel('Assign to', 2)).toBe('Assign to 2 components')
        expect(bulkConfirmLabel('Apply to', 1200)).toBe('Apply to 1200 components')
        for (const l of [bulkConfirmLabel('Assign to', 0), bulkConfirmLabel('Assign to', null), bulkConfirmLabel('Apply to', undefined)]) {
            expect(l).not.toMatch(/\d/)
        }
    })

    const type: BulkSelectorChoice = { form: 'TYPE', type: 'deb', namespace: '', scope: 'RELEASE' }
    const ns: BulkSelectorChoice = { form: 'NAMESPACE', type: 'deb', namespace: ' debian ', scope: 'RELEASE' }

    it('selectorNoMatchText for TYPE and NAMESPACE in both scopes', () => {
        expect(selectorNoMatchText(type, 'RELEASE')).toBe('No component matches ecosystem deb in this release')
        expect(selectorNoMatchText(type, 'ORGANIZATION')).toBe('No component matches ecosystem deb across the organization')
        expect(selectorNoMatchText(ns, 'RELEASE')).toBe('No component matches namespace deb/debian in this release')
        expect(selectorNoMatchText(ns, 'ORGANIZATION'))
            .toBe('No component matches namespace deb/debian across the organization')
    })

    it('selectorCountText is unchanged above zero', () => {
        expect(selectorCountText(1, 'RELEASE')).toBe('Matches 1 component in this release')
        expect(selectorCountText(3, 'ORGANIZATION')).toBe('Matches 3 components across the organization')
    })

    it('selectorSkipNote: the three exact sentences', () => {
        expect(selectorSkipNote('support', 'LEVEL')).toBe('This count includes components that already hold a support'
            + ' attestation; the sweep skips them and the result lists them as skipped.')
        expect(selectorSkipNote('support', 'END_OF_SUPPORT')).toBe('This count includes components that already hold'
            + ' an end-of-support date or reason; the sweep skips them and the result lists them as skipped.')
        expect(selectorSkipNote('supplier')).toBe('This count includes components that already have a supplier'
            + ' in ReARM, entered or given by an overlay rule; the sweep skips them and the result lists them as'
            + ' skipped.')
    })
})

// FDAW-396 (design 4 UI-3, walk item 10): the bulk dialog's title follows its half.
describe('bulk dialog title (FDAW-396)', () => {
    it('BULK_DIALOG_TITLES is the 3.4 table and bulkDialogTitle returns each', () => {
        expect(BULK_DIALOG_TITLES).toEqual({
            support: 'Bulk support assessment',
            hashes: 'Justify missing hashes',
            supplier: 'Assign suppliers',
        })
        expect(bulkDialogTitle('support')).toBe('Bulk support assessment')
        expect(bulkDialogTitle('hashes')).toBe('Justify missing hashes')
        expect(bulkDialogTitle('supplier')).toBe('Assign suppliers')
    })
})
