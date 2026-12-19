// FDAW-403: the docs say Open for the readiness link, and what the draft zip and the product tab hold or show.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const doc = (f: string): string => readFileSync(resolve(__dirname, '../../../documentation_site/docs/workflows', f), 'utf8')

describe('the draft words in the docs (FDAW-403)', () => {
    it('regulatory-packages.md', () => {
        const page = doc('regulatory-packages.md')
        for (const t of ['Start or open a draft on the release page', 'No version written yet', 'an **Open** link', 'have no Open link',
            'internal/zip-index_DRAFT.json']) expect(page, t).toContain(t)
        for (const t of ['"Draft on the release page"', 'a **Review** link']) expect(page, t).not.toContain(t)
        // Design 3.7, the zip note's docs half (tester T-1, round 2): the contents list vs the draft zip
        expect(page).toContain('The contents list the files the draft built; the aggregate SBOM it pins and any attached document it references are in the draft zip, not in this list.')
    })
    it('sbom-support-attestation.md', () => {
        const page = doc('sbom-support-attestation.md')
        expect(page).toContain('**Assess support** (or **Open**)')
        expect(page).not.toContain('(or **Review**)')
    })
})
