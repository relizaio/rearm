import { describe, expect, it } from 'vitest'
import { DRAFT_HEAD_SUFFIX, HASH_SELECTOR_SKIP_NOTE, hashNoMatchText, headLabel, singleHeadLine } from './releaseSbomHashJustification'

// FDAW-171 T-7 (3.5): the head's select label, the one-head line, and the Count matches lines.
describe('releaseSbomHashJustification texts', () => {
    const head = { uuid: 'h1', profileName: 'fda', latestVersion: 2, hashlessCount: 6 }

    it('headLabel names the profile only to tell heads apart', () => {
        expect(headLabel(head)).toBe('SBOM profile fda: version 2, 6 without a hash')
    })

    it('headLabel marks the head the draft uses (FDAW-394)', () => {
        expect(headLabel(head, true)).toBe('SBOM profile fda: version 2, 6 without a hash (the draft uses this one)')
        expect(DRAFT_HEAD_SUFFIX).toBe(' (the draft uses this one)')
    })

    it('the one-head line carries no profile name', () => {
        expect(singleHeadLine(head)).toBe('Release SBOM version 2: 6 components without a hash')
        expect(singleHeadLine({ ...head, hashlessCount: 1 })).toBe('Release SBOM version 2: 1 component without a hash')
        expect(singleHeadLine(head)).not.toContain('fda')
    })

    it('Count matches at zero and the skip note above zero', () => {
        expect(hashNoMatchText('npm')).toBe('No component without a hash matches npm in this release SBOM.')
        expect(HASH_SELECTOR_SKIP_NOTE).toBe('This count includes components that already have a justification;'
            + ' Justify keeps theirs and writes the others.')
    })
})
