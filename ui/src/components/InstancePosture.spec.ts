// @vitest-environment happy-dom
//
// TPF-324: the Actual and Plan rows in the header of the instance page, mounted with their real
// circle builders. The graphql client is mocked because the shared scan helpers import it.
import { describe, expect, it, vi } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
const { default: InstancePosture } = await import('./InstancePosture.vue')

const totals = (values: number[], kevCount = 0, lastScanned = '2026-12-01T10:00:00Z') => ({
    lastScanned,
    critical: values[0], high: values[1], medium: values[2], low: values[3], unassigned: values[4], kevCount,
    policyViolationsLicenseTotal: values[5], policyViolationsSecurityTotal: values[6], policyViolationsOperationalTotal: values[7]
})
const range = (from: number) => Array.from({ length: 8 }, (_, i) => from + i)
const ZEROS = [0, 0, 0, 0, 0, 0, 0, 0]
const summary = (state: string, t: any, revision = 1) => ({ state, revision, totals: t })
const instance = (uuid: string, actual: any, plan: any, fields: any = {}) => ({
    uuid, uri: `${uuid}.example.com`, name: uuid, instanceType: 'STANDALONE_INSTANCE',
    productPlans: [{ featureSet: 'fs1' }], targetReleases: [], metricsActual: actual, metricsPlan: plan, ...fields
})

const rowOf = (w: VueWrapper, kind: 'actual' | 'plan') => w.get(`[data-testid="instance-posture-${kind}"]`)
const circleTexts = (w: VueWrapper, kind: 'actual' | 'plan') => rowOf(w, kind).findAll('.circle').map((c) => c.text())

describe('InstancePosture (TPF-324)', () => {
    it('T-3008 both rows render their own totals: Actual first with eight circles, Plan with nine including the known exploited circle', () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            summary('CURRENT', totals(range(1), 0)), summary('CURRENT', totals(range(11), 2))) } })
        expect(circleTexts(w, 'actual')).toEqual(['1', '2', '3', '4', '5', '6', '7', '8'])
        expect(circleTexts(w, 'plan')).toEqual(['11', '12', '13', '14', '15', '2', '16', '17', '18'])
        expect(rowOf(w, 'actual').get('.postureLabel').text()).toBe('Actual')
        expect(rowOf(w, 'plan').get('.postureLabel').text()).toBe('Plan')
        const rows = w.findAll('[data-testid^="instance-posture-"][data-state]')
        expect(rows.map((r) => r.attributes('data-testid'))).toEqual(['instance-posture-actual', 'instance-posture-plan'])
        // circles of this child open nothing: no pointer cursor
        for (const c of w.findAll('.circle')) expect(c.attributes('style') || '').not.toContain('cursor')
        expect(rowOf(w, 'actual').get('.postureLabel').attributes('title')).toBe('Result last changed: ' + new Date('2026-12-01T10:00:00Z').toLocaleString())
    })

    it('T-3009 not computed draws no circle and the grey pill; a computed zero row in the same mount draws eight zeros', () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            { state: 'NOT_COMPUTED', revision: 0, totals: null }, summary('CURRENT', totals(ZEROS))) } })
        const actual = rowOf(w, 'actual')
        expect(actual.attributes('data-state')).toBe('not-computed')
        expect(actual.findAll('.circle')).toHaveLength(0)
        expect(actual.text()).toContain('not computed yet')
        expect(actual.get('[data-testid="instance-posture-mark"]').attributes('title')).toContain('This is not an empty result')
        expect(actual.get('.postureLabel').attributes('title')).toBeUndefined()
        const plan = rowOf(w, 'plan')
        expect(plan.attributes('data-state')).toBe('current')
        expect(circleTexts(w, 'plan')).toEqual(['0', '0', '0', '0', '0', '0', '0', '0'])
        expect(plan.text()).not.toContain('not computed yet')
        expect(plan.find('[data-testid="instance-posture-mark"]').exists()).toBe(false)
    })

    it('T-3010 stale draws the last computed circles and the recompute pending pill; a current row has no pill', () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            summary('STALE', totals(range(1))), summary('CURRENT', totals(range(11)))) } })
        const actual = rowOf(w, 'actual')
        expect(actual.attributes('data-state')).toBe('stale')
        expect(circleTexts(w, 'actual')).toEqual(['1', '2', '3', '4', '5', '6', '7', '8'])
        const pill = actual.get('[data-testid="instance-posture-mark"]')
        expect(pill.text()).toBe('recompute pending')
        expect(pill.attributes('style')).toContain('#f0a020')
        expect(rowOf(w, 'plan').text()).not.toContain('recompute pending')
        expect(rowOf(w, 'plan').find('[data-testid="instance-posture-mark"]').exists()).toBe(false)
    })

    it('T-3011 a null summary is not available: no circle, and not the not computed text', () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1', null, summary('CURRENT', totals(range(11)))) } })
        const actual = rowOf(w, 'actual')
        expect(actual.attributes('data-state')).toBe('unavailable')
        expect(actual.findAll('.circle')).toHaveLength(0)
        expect(actual.text()).toContain('not available')
        expect(actual.text()).not.toContain('not computed yet')
        expect(actual.get('[data-testid="instance-posture-mark"]').attributes('title')).toBe('The server returned no totals.')
    })

    it('T-3012 a cluster header shows the cluster summaries, not its children', () => {
        const cluster = instance('cl1', summary('CURRENT', totals(range(21))), summary('CURRENT', totals(range(31))),
            { instanceType: 'CLUSTER', instances: ['c1', 'c2'] })
        const childInstances = [
            instance('c1', summary('CURRENT', totals(range(2))), summary('CURRENT', totals(range(3))), { instanceType: 'CLUSTER_INSTANCE' }),
            instance('c2', summary('CURRENT', totals(range(4))), summary('CURRENT', totals(range(5))), { instanceType: 'CLUSTER_INSTANCE' })
        ]
        const w = mount(InstancePosture, { props: { instance: cluster, childInstances } })
        expect(circleTexts(w, 'actual')).toEqual(range(21).map(String))
        expect(circleTexts(w, 'plan')).toEqual(range(31).map(String))
        expect(w.find('[data-testid="instance-posture-note"]').exists()).toBe(false)
    })

    it('T-3012 a cluster without instances shows its zeros with the note on both rows', () => {
        const cluster = instance('cl1', summary('CURRENT', totals(ZEROS)), summary('CURRENT', totals(ZEROS)),
            { instanceType: 'CLUSTER', instances: [], productPlans: [] })
        const w = mount(InstancePosture, { props: { instance: cluster } })
        for (const kind of ['actual', 'plan'] as const) {
            expect(circleTexts(w, kind)).toHaveLength(8)
            expect(rowOf(w, kind).get('[data-testid="instance-posture-note"]').text()).toBe('no instances in this cluster')
        }
        expect(w.text()).not.toContain('no plan set')
    })

    it('T-3013 a new instance prop redraws both rows with its own counts and states', async () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            summary('CURRENT', totals(range(1))), summary('STALE', totals(range(11)))) } })
        expect(rowOf(w, 'plan').attributes('data-state')).toBe('stale')
        await w.setProps({ instance: instance('i2',
            summary('STALE', totals(range(41))), { state: 'NOT_COMPUTED', revision: 0, totals: null }, { productPlans: [] }) })
        expect(rowOf(w, 'actual').attributes('data-state')).toBe('stale')
        expect(circleTexts(w, 'actual')).toEqual(range(41).map(String))
        expect(rowOf(w, 'plan').attributes('data-state')).toBe('not-computed')
        expect(circleTexts(w, 'plan')).toEqual([])
        expect(rowOf(w, 'plan').get('[data-testid="instance-posture-note"]').text()).toBe('no plan set')
    })

    it('draws nothing while the instance has no uuid', () => {
        const w = mount(InstancePosture, { props: { instance: {} } })
        expect(w.find('[data-testid="instance-posture"]').exists()).toBe(false)
    })
})
