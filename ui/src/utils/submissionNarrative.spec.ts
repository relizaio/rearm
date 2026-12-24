// The assessment-narrative prompt before a submission's Create or Resubmit: which kinds ask for it,
// what its text starts from, when it can confirm (never on the organization default unchanged,
// FDAW-16 3.8), and the updateRelease write the text needs (null sends nothing).
import { describe, expect, it } from 'vitest'
import { FDA_PROSE_MAX_LENGTH } from './fdaProseInput'
import {
    NARRATIVE_IS_ORG_DEFAULT, NARRATIVE_RELEASE_SCOPE, NO_ORG_NARRATIVE, ORG_NARRATIVE_HEADING, ORG_NARRATIVE_WHERE_ADMIN,
    ORG_NARRATIVE_WHERE_LEAD, ORG_NARRATIVE_WHERE_LINK, orgNarrativeSettingsHref, UPDATE_RELEASE_NARRATIVE_GQL, kindNeedsNarrative, narrativeChoiceError,
    narrativeChoiceVariables, narrativeInitialText,
} from './submissionNarrative'

describe('the kinds that ask for the narrative', () => {
    it('asks only where the catalog entry has a REQUIRED NARRATIVE part', () => {
        expect(kindNeedsNarrative({ parts: [{ part: 'AGGREGATE_SBOM', requirement: 'REQUIRED' },
            { part: 'NARRATIVE', requirement: 'REQUIRED' }] })).toBe(true)
        expect(kindNeedsNarrative({ parts: [{ part: 'NARRATIVE', requirement: 'OPTIONAL' }] })).toBe(false)
        expect(kindNeedsNarrative({ parts: [{ part: 'AGGREGATE_SBOM', requirement: 'REQUIRED' }] })).toBe(false)
        expect(kindNeedsNarrative({ parts: null })).toBe(false)
        expect(kindNeedsNarrative(undefined)).toBe(false)
    })
})

describe('what the prompt opens on', () => {
    it('the text starts from the override, else from the organization default', () => {
        expect(narrativeInitialText('Mine', 'Org')).toBe('Mine')
        expect(narrativeInitialText(' ', 'Org')).toBe('Org')
        expect(narrativeInitialText(null, null)).toBe('')
    })
})

describe('when the prompt can confirm', () => {
    it('a written narrative is not blank, stays within the shared bound, and is not the organization default', () => {
        expect(NO_ORG_NARRATIVE).toBe('No organization default is set')
        expect(narrativeChoiceError('Text', null)).toBeNull()
        expect(narrativeChoiceError('   ', 'Org')).not.toBeNull()
        expect(narrativeChoiceError('x'.repeat(FDA_PROSE_MAX_LENGTH), null)).toBeNull()
        expect(narrativeChoiceError('x'.repeat(FDA_PROSE_MAX_LENGTH + 1), null)).not.toBeNull()
        // FDAW-16 row 21: the default, trimmed, answers text 14; a text of its own, or no default, confirms.
        expect(narrativeChoiceError(' Text ', 'Text')).toBe("Write this release's own cover summary; the organization default is only a starting point")
        expect(NARRATIVE_IS_ORG_DEFAULT).toBe("Write this release's own cover summary; the organization default is only a starting point")
        expect(narrativeChoiceError('Mine', 'Text')).toBeNull()
        expect(narrativeChoiceError('Mine', null)).toBeNull()
        expect(narrativeChoiceError('  ', 'Text')).toBe('Write the cover summary for this release')
        // The blank check answers before the organization-default check: a blank text with a blank
        // (or absent) default must not read as "equals the default" (FDAW-16 3.8 item 2: the cut
        // "and not blank" condition relies on the blank test always answering first).
        expect(narrativeChoiceError('', '')).toBe('Write the cover summary for this release')
        expect(narrativeChoiceError('   ', null)).toBe('Write the cover summary for this release')
        // The blank check also answers before the length check: an over-length text that is blank
        // once trimmed (all whitespace) is still "write one", not "too long".
        expect(narrativeChoiceError(' '.repeat(FDA_PROSE_MAX_LENGTH + 1), null))
            .toBe('Write the cover summary for this release')
    })
})

describe('the write the text needs', () => {
    it('a written narrative is sent trimmed when it differs, and omitted when it does not', () => {
        expect(narrativeChoiceVariables('r1', 'o1', '  New  ', 'Mine'))
            .toEqual({ uuid: 'r1', org: 'o1', fdaAssessmentNarrative: 'New' })
        expect(narrativeChoiceVariables('r1', 'o1', 'Org', null))
            .toEqual({ uuid: 'r1', org: 'o1', fdaAssessmentNarrative: 'Org' })
        expect(narrativeChoiceVariables('r1', 'o1', ' Mine ', 'Mine')).toBeNull()
    })

    it('goes through the one narrow updateRelease mutation', () => {
        const def: any = UPDATE_RELEASE_NARRATIVE_GQL.definitions[0]
        expect(def.name.value).toBe('updateReleaseNarrative')
        expect(def.selectionSet.selections[0].name.value).toBe('updateRelease')
        expect(def.selectionSet.selections[0].selectionSet.selections.map((f: any) => f.name.value))
            .toEqual(['uuid', 'fdaAssessmentNarrative'])
    })
})

// FDAW-403: the organization default as read-only text, and where it is changed
describe('the organization default notes (FDAW-403)', () => {
    const U = '3bef7cde-2edb-47cb-aa4e-94487c2cdced'
    const PATH = '?tab=adminSettings&adminTab=regulatory#submission-labeling-text'
    it('builds the settings path from a uuid of either case', () => {
        expect(orgNarrativeSettingsHref(U)).toBe('/orgSettings/' + U + PATH)
        expect(orgNarrativeSettingsHref(U.toUpperCase())).toBe('/orgSettings/' + U.toUpperCase() + PATH)
    })
    it('gives null for anything that is not a uuid', () => {
        for (const bad of [null, undefined, '', 'o1', '../x', U + '?a=b', 'javascript:alert(1)']) expect(orgNarrativeSettingsHref(bad as any), String(bad)).toBeNull()
    })
    it('the constants are the designed texts', () => {
        expect(ORG_NARRATIVE_HEADING).toBe('Organization default (read-only)')
        expect(ORG_NARRATIVE_WHERE_LEAD).toBe('Change it in ')
        expect(ORG_NARRATIVE_WHERE_LINK).toBe('Organization Settings > Admin Settings > Regulatory')
        expect(ORG_NARRATIVE_WHERE_ADMIN).toBe('An organization administrator changes it in Organization Settings > Admin Settings > Regulatory.')
        expect(NARRATIVE_RELEASE_SCOPE).toBe("Saving writes this release's cover summary only; the organization default does not change.")
    })
})
