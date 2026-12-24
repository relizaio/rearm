// FDAW-398 test 6: every time on the regulatory pages goes through submissionDateText (UTC, to the minute); no local
// formatter in the regulatory sources, and no private dateText copy in the two panels.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const src = (f: string): string => readFileSync(resolve(__dirname, '..', f), 'utf8')
const FILES = [
    'utils/submissions.ts', 'utils/submissionDrafts.ts', 'utils/orgSubmissions.ts',
    'components/SubmissionDraftCard.vue', 'components/ReleaseSubmissionsPanel.vue', 'components/ProductSubmissionsPanel.vue',
]

describe('FDAW-398: one time format on the regulatory pages', () => {
    it.each(FILES)('%s calls no local time formatter', (f) => {
        const text = src(f)
        for (const word of ['toLocaleString', 'toLocaleDateString', 'toLocaleTimeString']) expect(text, word).not.toContain(word)
    })

    it.each(['components/ReleaseSubmissionsPanel.vue', 'components/ProductSubmissionsPanel.vue'])('%s defines no function dateText', (f) => {
        expect(src(f)).not.toMatch(/function dateText\b/)
    })

    it('the package page documentation says the times are UTC', () => {
        const page = readFileSync(resolve(__dirname, '../../../documentation_site/docs/workflows/regulatory-packages.md'), 'utf8')
        expect(page).toContain('show times in UTC, to the minute, as the generated documents print them (for example 2026-12-18 10:46 UTC)')
        expect(page).toContain('"2026-12-18 (entered 2026-12-18 10:48 UTC)"')
    })
})
