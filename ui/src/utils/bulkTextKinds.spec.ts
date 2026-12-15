import { describe, expect, it } from 'vitest'
import {
    BULK_TEXT_LEGEND, BULK_TEXT_TAG, EOS_UNKNOWN_TEXT_HELP, HASH_EXPLANATION_HELP, HASH_REASON_HELP,
    SUPPLIER_REASON_HELP, SUPPLIER_VALUE_HELP, SUPPORT_JUSTIFICATION_HELP, SUPPORT_PARTY_HELP, SUPPORT_PARTY_LABEL,
    SUPPORT_REASON_HELP, bulkTextTagType,
} from './bulkTextKinds'
import * as labels from './justifiedUnknownLabels'

// FDAW-171 T-11 (3.2): one pattern for the three kinds of free text; every help sentence pinned.
describe('bulkTextKinds', () => {
    it('every kind has a tag; only exported text is coloured', () => {
        expect(BULK_TEXT_TAG).toEqual({ EXPORTED: 'Exported', KEPT: 'Kept in ReARM', AUDIT: 'Audit log only' })
        expect(bulkTextTagType('EXPORTED')).toBe('warning')
        expect(bulkTextTagType('KEPT')).toBe('default')
        expect(bulkTextTagType('AUDIT')).toBe('default')
    })

    it('the legend', () => {
        expect(BULK_TEXT_LEGEND).toBe('Exported text goes out with the SBOM or the FDA package. Text kept in ReARM is'
            + ' shown here only. The audit note is written to the audit log and never leaves ReARM.')
    })

    it('the seven help constants equal the design table', () => {
        expect(SUPPORT_JUSTIFICATION_HELP).toBe('Written into the SBOM of every selected component, and printed in the'
            + ' FDA package\'s support addendum where no level is stated. It must be true of every one of them.')
        expect(EOS_UNKNOWN_TEXT_HELP).toBe('The package prints only the reason you chose, never this text.')
        expect(SUPPORT_REASON_HELP).toBe('Why this sweep is made; written to every audit row of it.')
        expect(HASH_EXPLANATION_HELP).toBe('Printed in the FDA package\'s missing-information document.')
        expect(HASH_REASON_HELP).toBe('Written to the audit log of this change.')
        expect(SUPPLIER_VALUE_HELP).toBe('Written into the SBOM of every matching component that has no supplier entered'
            + ' by a person or a rule, in every release and export that holds the component; it replaces the supplier the'
            + ' uploaded SBOM names. A component that already has a supplier in ReARM, entered or given by an overlay rule,'
            + ' is skipped.')
        expect(SUPPLIER_VALUE_HELP).not.toContain('names no supplier')
        expect(SUPPLIER_REASON_HELP).toBe('Written to the audit log of this sweep.')
    })

    it('the party label says whose component it is', () => {
        expect(SUPPORT_PARTY_LABEL).toBe('Whose component is it?')
        expect(SUPPORT_PARTY_HELP).toBe('First party: your organization\'s own component. Third party: someone'
            + ' else\'s project (open source or a supplier\'s) that you do not control. Exported in the SBOM.')
    })

    it('the removed hash box labels are gone (F-4)', () => {
        expect('HASH_EXPLANATION_LABEL' in labels).toBe(false)
        expect('HASH_REASON_LABEL' in labels).toBe(false)
    })
})
