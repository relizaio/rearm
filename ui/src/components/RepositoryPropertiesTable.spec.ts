// @vitest-environment happy-dom
//
// T-720 and the table cell of T-719: a repository's properties, read-only, with the Clear buttons for org admins only
// and only for sources that have rows.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const { default: RepositoryPropertiesTable } = await import('./RepositoryPropertiesTable.vue')
const { default: commonFunctions } = await import('@/utils/commonFunctions')
const { NOT_READABLE, NO_PROPERTIES } = await import('@/utils/propertyPatterns')

const H1 = '<img src=x onerror=alert(1)>'
const H2 = 'https://evil.example/x'
const R1 = [
    { key: 'team', value: 'payments', source: 'ORG_SYNC', syncedAt: '2026-12-20T10:00:00Z' },
    { key: 'tier', value: '1', source: 'ORG_SYNC', syncedAt: '2026-12-20T10:00:00Z' },
    { key: 'team', value: 'payments', source: 'CI_KEY', syncedAt: '2026-12-21T08:30:00Z' }
]
// A fixed clock (Date only, F-5), so the 2026-12-20 / 2026-12-21 rows stay 6 and 5 days old and never age into Stale.
const NOW = Date.parse('2026-12-26T12:00:00Z')
beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(NOW)
})
afterEach(() => { vi.useRealTimers() })
const buttonTexts = (w: any): string[] => w.findAll('button').map((b: any) => b.text())

describe('RepositoryPropertiesTable', () => {
    it('T-720 rows in order, source labels, synced at, and the Clear buttons of sources with rows', async () => {
        const w = mount(RepositoryPropertiesTable, { props: { properties: R1, canClear: true } })
        const rows = w.findAll('[data-testid="property-row"]')
        expect(rows).toHaveLength(3)
        const cells = rows.map(r => r.findAll('td').map(td => td.text()))
        expect(cells.map(c => c[0])).toEqual(['team', 'tier', 'team'])
        expect(cells.map(c => c[2])).toEqual(['Org-wide sync', 'Org-wide sync', 'Repository CI key'])
        expect(cells.map(c => c[3])).toEqual(R1.map(p => commonFunctions.dateDisplay(p.syncedAt)))
        expect(rows[0].findAll('td')[2].attributes('title')).toBe('ORG_SYNC')
        expect(rows[0].findAll('td')[3].attributes('title')).toBe('2026-12-20T10:00:00Z')
        expect(buttonTexts(w)).toEqual(['Clear Org-wide sync', 'Clear Repository CI key'])
        expect(buttonTexts(w)).not.toContain('Clear Federated CI from the base branch')
        await w.find('[data-testid="clear-CI_KEY"]').trigger('click')
        expect(w.emitted('clear')).toEqual([['CI_KEY']])
    })

    it('T-720 no Clear button without canClear', () => {
        const w = mount(RepositoryPropertiesTable, { props: { properties: R1, canClear: false } })
        expect(w.findAll('[data-testid="property-row"]')).toHaveLength(3)
        expect(w.findAll('button')).toHaveLength(0)
    })

    it('T-720 null reads not readable and an empty list reads no properties, without buttons', () => {
        const none = mount(RepositoryPropertiesTable, { props: { properties: null, canClear: true } })
        expect(none.text()).toBe(NOT_READABLE)
        expect(none.findAll('button')).toHaveLength(0)
        const empty = mount(RepositoryPropertiesTable, { props: { properties: [], canClear: true } })
        expect(empty.text()).toBe(NO_PROPERTIES)
        expect(empty.findAll('button')).toHaveLength(0)
    })

    it('T-719 hostile values render as text, no image, no link', () => {
        const w = mount(RepositoryPropertiesTable, {
            props: {
                properties: [
                    { key: 'team', value: H1, source: 'CI_KEY', syncedAt: '2026-12-20T10:00:00Z' },
                    { key: 'url', value: H2, source: 'CI_KEY', syncedAt: '2026-12-20T10:00:00Z' }
                ],
                canClear: true
            }
        })
        expect(w.find('img').exists()).toBe(false)
        expect(w.find('a').exists()).toBe(false)
        expect(w.text()).toContain(H1)
        expect(w.text()).toContain(H2)
    })

    it('T-1411 rows synced more than 30 days ago carry the Stale tag with the age in its title', () => {
        const w = mount(RepositoryPropertiesTable, {
            props: {
                properties: [
                    { key: 'team', value: 'payments', source: 'ORG_SYNC', syncedAt: '2026-11-01T08:00:00Z' },
                    { key: 'tier', value: '1', source: 'ORG_SYNC', syncedAt: '2026-11-01T08:00:00Z' },
                    { key: 'team', value: 'payments', source: 'CI_KEY', syncedAt: '2026-12-20T08:00:00Z' }
                ],
                canClear: false
            }
        })
        const tags = w.findAll('[data-testid="property-row"]').map(r => r.findAll('td')[3].find('[data-testid="stale-tag"]'))
        expect(tags.map(t => t.exists())).toEqual([true, true, false])
        for (const t of tags.slice(0, 2)) {
            expect(t.text()).toBe('Stale')
            expect(t.attributes('title')).toBe('Not synced for 55 days. Property patterns still use these values.')
        }
    })

    it('T-1411 the T-720 rows (6 and 5 days old) show no tag', () => {
        const w = mount(RepositoryPropertiesTable, { props: { properties: R1, canClear: false } })
        expect(w.findAll('[data-testid="stale-tag"]')).toHaveLength(0)
    })
})
