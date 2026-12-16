// @vitest-environment happy-dom
//
// TPF-324: the Actual and Plan rows in the header of the instance page, mounted with their real
// circle builders. The graphql client is mocked because the shared scan helpers import it.
// TPF-325: the findings list the circles open is stubbed by a component that records its props
// and exposes a spy as its open.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { mount, type VueWrapper } from '@vue/test-utils'

const { openFindings } = vi.hoisted(() => ({ openFindings: vi.fn() }))
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('./InstanceFindingsModal.vue', () => ({
    default: defineComponent({
        name: 'InstanceFindingsModal',
        props: ['instanceUuid', 'orgUuid', 'subjectTitle', 'sourceContext'],
        emits: ['loaded'],
        setup (_props, { expose }) {
            expose({ open: openFindings })
            return () => h('div')
        }
    })
}))
const { default: InstancePosture } = await import('./InstancePosture.vue')

beforeEach(() => openFindings.mockReset())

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
        // TPF-325: every circle of a computed row opens the findings list, so each has the pointer cursor
        for (const c of w.findAll('.circle')) expect(c.attributes('style') || '').toContain('cursor: pointer')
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

const list = (w: VueWrapper) => w.findComponent({ name: 'InstanceFindingsModal' })
const circles = (w: VueWrapper, kind: 'actual' | 'plan', group: 'vulnerabilities' | 'violations') =>
    rowOf(w, kind).findAll(`[data-testid="instance-posture-${group}"] .circle`)

describe('InstancePosture opens the findings list (TPF-325)', () => {
    it('T-3039 each circle opens the list of its own row with the filter of the same circle of a release row', async () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            summary('CURRENT', totals(range(1), 0)), summary('STALE', totals(range(11), 2))) } })
        await circles(w, 'plan', 'vulnerabilities')[1].trigger('click')
        expect(openFindings).toHaveBeenLastCalledWith('PLAN', 'HIGH', ['Vulnerability', 'Weakness'])
        await circles(w, 'actual', 'violations')[2].trigger('click')
        expect(openFindings).toHaveBeenLastCalledWith('ACTUAL', '', 'Violation')
        const kev = circles(w, 'plan', 'vulnerabilities')[5]
        expect(kev.text()).toBe('2')
        await kev.trigger('click')
        expect(openFindings).toHaveBeenLastCalledWith('PLAN', '', '', { kevOnly: true })
        await circles(w, 'actual', 'vulnerabilities')[0].trigger('click')
        expect(openFindings).toHaveBeenLastCalledWith('ACTUAL', 'CRITICAL', ['Vulnerability', 'Weakness'])
        expect(openFindings).toHaveBeenCalledTimes(4)
    })

    it('T-3039 a row that is not computed or not available offers nothing to click', async () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            { state: 'NOT_COMPUTED', revision: 0, totals: null }, null) } })
        for (const kind of ['actual', 'plan'] as const) {
            expect(rowOf(w, kind).findAll('.circle')).toHaveLength(0)
            for (const el of rowOf(w, kind).findAll('*')) await el.trigger('click')
            expect(rowOf(w, kind).html()).not.toContain('cursor')
        }
        expect(openFindings).not.toHaveBeenCalled()
    })

    it('T-3039 the list gets the instance, its organisation, an instance title and an instance source context', () => {
        const w = mount(InstancePosture, { props: { instance: { ...instance('i1', summary('CURRENT', totals(range(1))), null), org: 'o1' } } })
        const props = list(w).props()
        expect(props.instanceUuid).toBe('i1')
        expect(props.orgUuid).toBe('o1')
        expect(props.subjectTitle).toBe('instance i1.example.com')
        expect(props.sourceContext).toEqual({ subject: 'INSTANCE', instanceUuid: 'i1', children: [] })
    })

    it('T-3039 on a cluster the list gets a cluster title and the page children as the source context', () => {
        const cluster = { ...instance('cl1', summary('CURRENT', totals(range(21))), summary('CURRENT', totals(range(31))),
            { instanceType: 'CLUSTER', instances: ['c1', 'c2'], name: 'prod-cluster' }), org: 'o1' }
        const childInstances = [
            { uuid: 'c1', namespace: 'ns-a', uri: 'c1.example.com', name: 'one', instanceType: 'CLUSTER_INSTANCE', metricsActual: null },
            { uuid: 'c2', namespace: 'ns-b', uri: 'c2.example.com', name: 'two', instanceType: 'CLUSTER_INSTANCE' }
        ]
        const w = mount(InstancePosture, { props: { instance: cluster, childInstances } })
        const props = list(w).props()
        expect(props.subjectTitle).toBe('cluster prod-cluster')
        expect(props.sourceContext).toEqual({ subject: 'CLUSTER', instanceUuid: 'cl1', children: [
            { uuid: 'c1', namespace: 'ns-a', uri: 'c1.example.com', name: 'one' },
            { uuid: 'c2', namespace: 'ns-b', uri: 'c2.example.com', name: 'two' }
        ] })
    })

    it('T-3040 the header takes over a list answer of the same kind unless its revision is lower; a new summary in the prop wins', async () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            summary('STALE', totals([1, 2, 3, 4, 5, 6, 7, 8]), 3), summary('CURRENT', totals(range(11)), 9)) } })
        expect(rowOf(w, 'actual').attributes('data-state')).toBe('stale')
        list(w).vm.$emit('loaded', { kind: 'ACTUAL', state: 'CURRENT', revision: 4, totals: totals([0, 2, 3, 4, 5, 6, 7, 8]) })
        await w.vm.$nextTick()
        expect(rowOf(w, 'actual').attributes('data-state')).toBe('current')
        expect(circleTexts(w, 'actual')[0]).toBe('0')
        expect(rowOf(w, 'actual').find('[data-testid="instance-posture-mark"]').exists()).toBe(false)
        expect(rowOf(w, 'plan').attributes('data-state')).toBe('current')
        expect(circleTexts(w, 'plan')).toEqual(range(11).map(String))
        list(w).vm.$emit('loaded', { kind: 'ACTUAL', state: 'STALE', revision: 2, totals: totals([9, 9, 9, 9, 9, 9, 9, 9]) })
        await w.vm.$nextTick()
        expect(rowOf(w, 'actual').attributes('data-state')).toBe('current')
        expect(circleTexts(w, 'actual')[0]).toBe('0')
        await w.setProps({ instance: instance('i1',
            summary('CURRENT', totals([5, 0, 0, 0, 0, 0, 0, 0]), 5), summary('CURRENT', totals(range(11)), 9)) })
        expect(circleTexts(w, 'actual')[0]).toBe('5')
        expect(rowOf(w, 'actual').attributes('data-state')).toBe('current')
    })

    it('T-3040 a list answer of one kind leaves the other row as it is', async () => {
        const w = mount(InstancePosture, { props: { instance: instance('i1',
            summary('CURRENT', totals(range(1)), 3), summary('STALE', totals(range(11)), 3)) } })
        list(w).vm.$emit('loaded', { kind: 'PLAN', state: 'CURRENT', revision: 3, totals: totals(range(41)) })
        await w.vm.$nextTick()
        expect(circleTexts(w, 'plan')).toEqual(range(41).map(String))
        expect(rowOf(w, 'plan').attributes('data-state')).toBe('current')
        expect(circleTexts(w, 'actual')).toEqual(range(1).map(String))
    })
})
