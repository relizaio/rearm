import { describe, expect, it, vi } from 'vitest'
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import { draftZipExtrasText } from './submissionDrafts'

const HEAD = 'The draft zip also holds files this table does not list: '
const TAIL = 'any attached document the package references, and internal/README_DRAFT.txt and internal/zip-index_DRAFT.json, which describe the zip and are not package parts.'

describe('draftZipExtrasText (FDAW-403)', () => {
    it('names the aggregate SBOM with its release SBOM version', () => {
        expect(draftZipExtrasText({ build: { releaseSbom: { version: 3 } } }))
            .toBe(HEAD + 'the aggregate SBOM (release SBOM version 3, which the build pins and does not store as a draft file), ' + TAIL)
    })
    it('leaves the aggregate SBOM out without a version', () => {
        for (const d of [{ build: { releaseSbom: null } }, { build: { releaseSbom: { version: 'x' } } }, { build: null }, null]) {
            expect(draftZipExtrasText(d)).toBe(HEAD + TAIL)
        }
    })
})
