import { describe, it, expect } from 'vitest'
import { DeployedReleaseGroup } from '@/constants/deployedReleaseGroup'
import * as groups from './instanceDeployedGroups'
import * as namespaceFilter from './instanceNamespaceFilter'
import { deployedTabView, groupOfRow, noneText, OUTSIDE_GROUP_NOTE } from './instanceDeployedGroups'

/**
 * The three groups of the Deployed tab (TPF-327): membership comes from the server's mark on each
 * row and nothing else, each row lands in exactly one group, and every group follows the one
 * namespace selection while its total does not.
 */

const OUTSIDE = DeployedReleaseGroup.OUTSIDE_REQUESTED_PRODUCTS
const COMPONENT = DeployedReleaseGroup.COMPONENT_RELEASES
const SHARED_RELEASE = '6b1c9a6e-0000-4000-8000-000000000001'

function fixture () {
    const r1 = { id: 'r1', release: SHARED_RELEASE, namespace: 'a', group: COMPONENT as string | null }
    const r2 = { id: 'r2', release: 'rel-2', namespace: 'a', group: OUTSIDE as string | null }
    const r3 = { id: 'r3', release: SHARED_RELEASE, namespace: 'b', group: OUTSIDE as string | null }
    const r4 = { id: 'r4', release: 'rel-4', namespace: 'b', group: COMPONENT as string | null }
    const r5 = { id: 'r5', release: 'rel-5', namespace: 'c', group: COMPONENT as string | null }
    const u1 = { id: 'u1', namespace: 'a' }
    const u2 = { id: 'u2', namespace: 'b' }
    const u3 = { id: 'u3' }
    return { rows: [r1, r2, r3, r4, r5], unmatched: [u1, u2, u3], r1, r2, r3, r4, r5, u1, u2, u3 }
}

const ids = (rows: { id: string }[]) => rows.map((row) => row.id)

describe('the group of a deployed row (TPF-327)', () => {
    it('T-3112 only the outside mark gives the outside group; anything else is the first group', () => {
        expect(groupOfRow({ group: OUTSIDE })).toBe(OUTSIDE)
        for (const group of [COMPONENT, null, undefined, '', 'SOMETHING_NEW']) {
            expect(groupOfRow({ group }), String(group)).toBe(COMPONENT)
        }
        expect(groupOfRow({})).toBe(COMPONENT)
        expect(groupOfRow(null)).toBe(COMPONENT)
    })
})

describe('the Deployed tab view (TPF-327)', () => {
    it('T-3113 three groups, each row in exactly one, in input order, by row and not by release', () => {
        const f = fixture()
        const view = deployedTabView(f.rows, f.unmatched, '')
        expect(ids(view.componentReleases.rows)).toEqual(['r1', 'r4', 'r5'])
        expect(ids(view.outsideRequestedProducts.rows)).toEqual(['r2', 'r3'])
        expect(ids(view.unmatchedImages.rows)).toEqual(['u1', 'u2', 'u3'])
        expect([view.componentReleases.total, view.outsideRequestedProducts.total, view.unmatchedImages.total]).toEqual([3, 2, 3])
        expect(view.determined).toBe(true)

        const both = [...view.componentReleases.rows, ...view.outsideRequestedProducts.rows]
        expect(both.length).toBe(f.rows.length)
        for (const row of f.rows) {
            expect(both.filter((drawn) => drawn === row).length, row.id).toBe(1)
        }
        expect(view.unmatchedImages.rows[0]).toBe(f.u1)
    })

    it('T-3114 the selection filters every group and leaves the totals', () => {
        const f = fixture()
        const under = (selected: string) => {
            const view = deployedTabView(f.rows, f.unmatched, selected)
            expect([view.componentReleases.total, view.outsideRequestedProducts.total, view.unmatchedImages.total], selected).toEqual([3, 2, 3])
            return [ids(view.componentReleases.rows), ids(view.outsideRequestedProducts.rows), ids(view.unmatchedImages.rows)]
        }
        expect(under('a')).toEqual([['r1'], ['r2'], ['u1']])
        expect(under('b')).toEqual([['r4'], ['r3'], ['u2']])
        expect(under('zzz')).toEqual([[], [], []])
        expect(under('ALL')).toEqual(under(''))
        expect(under('')).toEqual([['r1', 'r4', 'r5'], ['r2', 'r3'], ['u1', 'u2', 'u3']])
    })

    it('T-3115 a row without a known mark stays in the first group and the outside group is not determined', () => {
        const oneNull = fixture()
        oneNull.r2.group = null
        const first = deployedTabView(oneNull.rows, oneNull.unmatched, '')
        expect(first.determined).toBe(false)
        expect(ids(first.componentReleases.rows)).toEqual(['r1', 'r2', 'r4', 'r5'])
        expect(first.componentReleases.total).toBe(4)
        expect(ids(first.outsideRequestedProducts.rows)).toEqual(['r3'])

        const allNull = fixture()
        for (const row of allNull.rows) row.group = null
        const second = deployedTabView(allNull.rows, allNull.unmatched, '')
        expect(second.determined).toBe(false)
        expect(ids(second.componentReleases.rows)).toEqual(['r1', 'r2', 'r3', 'r4', 'r5'])
        expect(second.outsideRequestedProducts.rows).toEqual([])
        expect(second.outsideRequestedProducts.total).toBe(0)

        const unknown = fixture()
        unknown.r4.group = 'SOMETHING_NEW'
        const third = deployedTabView(unknown.rows, unknown.unmatched, '')
        expect(third.determined).toBe(false)
        expect(ids(third.componentReleases.rows)).toEqual(['r1', 'r4', 'r5'])

        const missing = fixture()
        const { group: _dropped, ...withoutMark } = missing.r5
        const fourth = deployedTabView([missing.r1, withoutMark], [], '')
        expect(fourth.determined).toBe(false)

        const empty = deployedTabView([], [], '')
        expect(empty.determined).toBe(true)
        for (const group of [empty.componentReleases, empty.outsideRequestedProducts, empty.unmatchedImages]) {
            expect(group).toEqual({ rows: [], total: 0 })
        }
        const absent = deployedTabView(null, undefined, 'a')
        expect(absent.determined).toBe(true)
        expect(absent.unmatchedImages).toEqual({ rows: [], total: 0 })
    })

    it('T-3116 the texts: the none line, the note and plain ASCII', () => {
        expect(noneText('')).toBe('None.')
        expect(noneText('ALL')).toBe('None.')
        expect(noneText(null)).toBe('None.')
        expect(noneText('payments')).toBe('None in namespace payments.')
        expect(OUTSIDE_GROUP_NOTE).toContain('operational violation')

        const texts = [...Object.entries(groups), ...Object.entries(namespaceFilter)]
            .filter(([, value]) => typeof value === 'string') as [string, string][]
        const names = texts.map(([name]) => name)
        for (const expected of ['OUTSIDE_GROUP_NOTE', 'GROUP_NOT_DETERMINED_TEXT', 'NONE_TEXT', 'NAMESPACE_FILTER_LABEL', 'ALL_NAMESPACES_LABEL']) {
            expect(names).toContain(expected)
        }
        for (const [name, text] of texts) {
            expect(text, name).toMatch(/^[\x20-\x7E]+$/)
        }
    })
})
