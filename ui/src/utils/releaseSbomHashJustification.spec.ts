import { describe, expect, it } from 'vitest'
import { DRAFT_HEAD_SUFFIX, HASH_DONE_REBUILD_LINE, HASH_SELECTOR_SKIP_NOTE, hashClearDoneText, hashNoMatchText,
    hashWriteDoneText, hashWriteSummary, headLabel, justifiedStateText, singleHeadLine } from './releaseSbomHashJustification'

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

// FDAW-396 (design 4 UI-1): the justified line, the result screen's summary and texts, and the Clear line.
describe('FDAW-396', () => {
    const J = { code: 'OTHER', text: 'x', bulkAct: null }
    const row = (key: string, justified = false) => ({ key, name: key, version: '1', justification: justified ? J : null })
    const rows = (n: number, j: number) => Array.from({ length: n }, (_v, i) => row(`k${i}`, i < j))
    const result = (revision: number, skippedKeys: string[] = []) => ({ releaseSbom: 'h1', revision, hashes: [], skippedKeys })

    it('justifiedStateText', () => {
        expect(justifiedStateText([])).toBeNull()
        expect(justifiedStateText(rows(4, 0))).toBeNull()
        expect(justifiedStateText(rows(4, 1))).toBe('1 of 4 components without a hash in this release SBOM is justified.')
        expect(justifiedStateText(rows(4, 3))).toBe('3 of 4 components without a hash in this release SBOM are justified.')
        expect(justifiedStateText(rows(1, 1))).toBe('Every component without a hash in this release SBOM is justified.')
        expect(justifiedStateText(rows(4, 4))).toBe('Every component without a hash in this release SBOM is justified.')
    })

    it('hashWriteSummary, explicit: a ticked key justified before is re-justified, duplicates count once', () => {
        const before = [row('a'), row('b', true), row('c')]
        expect(hashWriteSummary(true, ['a', 'b', 'a'], before, before, result(2) as any))
            .toEqual({ revision: 2, added: 1, replaced: 1, left: 0 })
    })

    it('hashWriteSummary, selector: added is newly justified, left is the server skippedKeys', () => {
        const before = [row('a'), row('d', true)]
        const after = [row('a', true), row('d', true)]
        expect(hashWriteSummary(false, [], before, after, result(4, ['d']) as any))
            .toEqual({ revision: 4, added: 1, replaced: 0, left: 1 })
    })

    it('hashWriteDoneText for each case', () => {
        expect(hashWriteDoneText({ revision: 2, added: 6, replaced: 0, left: 0 })).toBe('Saved as revision 2: 6 newly justified.')
        expect(hashWriteDoneText({ revision: 3, added: 0, replaced: 1, left: 0 }))
            .toBe('Saved as revision 3: 1 re-justified (the new reason replaces the earlier one).')
        expect(hashWriteDoneText({ revision: 4, added: 2, replaced: 0, left: 1 }))
            .toBe('Saved as revision 4: 2 newly justified; 1 already justified, left as they were.')
        expect(hashWriteDoneText({ revision: 4, added: 0, replaced: 0, left: 3 }))
            .toBe('Nothing was written: 3 already justified, left as they were.')
        expect(hashWriteDoneText({ revision: 4, added: 0, replaced: 0, left: 0 }))
            .toBe('Nothing was written: no component without a hash matched.')
        expect(HASH_DONE_REBUILD_LINE)
            .toBe('A package draft built before this write counts these justifications after its next Rebuild.')
    })

    it('hashClearDoneText names no count (round 2, F-3)', () => {
        expect(hashClearDoneText(4)).toBe('Saved as revision 4: justification cleared.')
    })
})
