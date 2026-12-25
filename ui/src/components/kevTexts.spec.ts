// The texts around the KEV tag name no catalog: a finding can be marked without being in CISA's. The dialog names the
// catalog that lists it. And every place that shows the tag hands the whole finding, aliases included, to the dialog.
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it, vi } from 'vitest'
import { h } from 'vue'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn() } }))
const { buildVulnerabilityColumns } = await import('@/utils/metrics')

const read = (path: string) => readFileSync(fileURLToPath(new URL(`../${path}`, import.meta.url)), 'utf8')

const PLACES = [
    'components/ReleaseSbomComponentGraph.vue', 'components/ReleaseView.vue', 'components/VulnerabilityAnalysis.vue',
    'components/changelog/FindingListSection.vue', 'components/changelog/FindingChangesDisplayWithAttribution.vue',
    'components/changelog/OverTimeFindingChanges.vue', 'types/changelog-attribution.ts', 'utils/metrics.ts',
    'utils/releaseScanCells.ts'
]

describe('texts around the KEV tag', () => {
    it.each(PLACES)('%s does not say that the mark is CISA\'s', (place) => {
        const source = read(place)
        expect(source).toMatch(/known exploited vulnerabilit(y|ies)/i)
        expect(source).not.toMatch(/CISA (KEV|Known Exploited)/i)
    })

    it.each([
        ['components/VulnerabilityAnalysis.vue', '{ id: row.findingId, aliases: row.findingAliases }'],
        ['components/VulnerabilityModal.vue', '{ id: row.id, aliases: row.aliases }'],
        ['components/changelog/FindingChangesDisplay.vue', '{ id: finding.findingId, aliases: finding.aliases }'],
        ['components/changelog/FindingChangesDisplayWithAttribution.vue', '{ id: finding.findingId, aliases: finding.aliases }'],
        ['components/changelog/OverTimeFindingChanges.vue', '{ id: finding.findingId, aliases: finding.aliases }']
    ])('%s opens the dialog with the id and the aliases', (place, value) => {
        const source = read(place)
        expect(source).toContain(`kevFinding.value = ${value}`)
        expect(source).toMatch(/<kev-details-modal[^>]*:finding="kevFinding"/)
    })

    it('the KEV tag of the findings table hands its row to the dialog', () => {
        const clicked = vi.fn()
        const columns: any[] = buildVulnerabilityColumns(h, 'n-tag' as any, 'n-tooltip' as any, 'n-icon' as any, 'a' as any,
            { onKevClick: clicked, data: [] } as any)
        const row = { id: 'GHSA-aaaa-bbbb-cccc', type: 'Vulnerability', knownExploited: true, aliases: [{ aliasId: 'CVE-2024-0001' }] }
        const tag = columns.find(c => c.key === 'id').render(row).children[1]
        expect(tag.props.title).toBe('Known exploited vulnerability (KEV) — click for details')
        tag.props.onClick()
        expect(clicked).toHaveBeenCalledWith(row)
    })
})
