// @vitest-environment happy-dom
//
// T-718 and the preview cell of T-719: the preview of a property pattern renders what the server returned and nothing
// derived; a value the caller may not read is "values not shown"; truncation is said in words without a count; hostile
// values stay text.
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const { default: PropertyPatternPreview } = await import('./PropertyPatternPreview.vue')
const { NEAR_MISSES_TRUNCATED, ENTRIES_TRUNCATED } = await import('@/utils/propertyPatterns')

const H1 = '<img src=x onerror=alert(1)>'
const H2 = 'https://evil.example/x'

function v1 (over: any = {}): any {
    return {
        matches: [
            { component: { uuid: 'c1', name: 'api' }, branch: { uuid: 'b1', name: 'main' }, status: 'TRANSIENT', matchedBy: [{ key: 'team', value: 'payments', source: 'ORG_SYNC' }] },
            { component: { uuid: 'c2', name: 'web' }, branch: { uuid: 'b2', name: 'main' }, status: 'TRANSIENT', matchedBy: null }
        ],
        componentsInScope: 40,
        nearMisses: [{ component: { uuid: 'c3', name: 'search' }, entries: [{ key: 'team', value: 'search', source: 'ORG_SYNC' }], entriesTruncated: true }],
        nearMissesTruncated: true,
        ...over
    }
}

describe('PropertyPatternPreview', () => {
    it('T-718 renders matches, values not shown, near misses and truncation words', () => {
        const w = mount(PropertyPatternPreview, { props: { preview: v1() } })
        expect(w.find('[data-testid="preview-summary"]').text()).toBe('2 of 40 components you can read match.')
        const rows = w.findAll('[data-testid="preview-match"]')
        expect(rows).toHaveLength(2)
        expect(rows[0].text()).toContain('team = payments (Org-wide sync)')
        expect(rows[1].text()).toContain('values not shown')
        expect(rows[1].text()).not.toContain('payments')
        const near = w.find('[data-testid="preview-near-miss"]')
        expect(near.text()).toContain('team = search (Org-wide sync)')
        expect(near.text()).toContain(ENTRIES_TRUNCATED)
        expect(w.text()).toContain(NEAR_MISSES_TRUNCATED)
        const numbers = (w.text().match(/\d+/g) || []).sort()
        expect([...new Set(numbers)].sort()).toEqual(['2', '25', '40'].sort())
    })

    it('T-718 without truncation neither truncation text shows', () => {
        const preview = v1({ nearMissesTruncated: false })
        preview.nearMisses[0].entriesTruncated = false
        const w = mount(PropertyPatternPreview, { props: { preview } })
        expect(w.text()).not.toContain(NEAR_MISSES_TRUNCATED)
        expect(w.text()).not.toContain(ENTRIES_TRUNCATED)
    })

    it('T-719 hostile values render as text, no image, no link', () => {
        const preview = v1()
        preview.matches[0].matchedBy[0].value = H1
        preview.nearMisses[0].entries[0].value = H2
        const w = mount(PropertyPatternPreview, { props: { preview } })
        expect(w.find('img').exists()).toBe(false)
        expect(w.find('a').exists()).toBe(false)
        expect(w.text()).toContain(H1)
        expect(w.text()).toContain(H2)
    })
})
