import { describe, it, expect } from 'vitest'
import {
    postureRowOf, postureRowsOf, postureMarkOf, postureChangedTitle, PostureDisplay,
    adoptedSummary, findingsNoticeOf, findingsSubjectTitleOf, findingSourceContextOf
} from './instancePosture'
import { FINDINGS_TRIAGE_NOTICE, FINDINGS_STALE_NOTICE } from '@/constants/instanceMetrics'
import { FindingSubject } from './findingSources'
import {
    InstanceMetricsKind, InstanceMetricsState, POSTURE_NO_PLAN_NOTE, POSTURE_NO_CLUSTER_INSTANCES_NOTE,
    POSTURE_NOT_COMPUTED_LABEL, POSTURE_STALE_LABEL, POSTURE_UNAVAILABLE_LABEL, POSTURE_CHANGED_AT_PREFIX
} from '@/constants/instanceMetrics'

// TPF-324: what each header row draws, decided by the summary's state and not by its totals.
const totals = (base: number, lastScanned = '2026-12-01T10:00:00Z') => ({
    lastScanned, critical: base + 1, high: base + 2, medium: base + 3, low: base + 4, unassigned: base + 5, kevCount: 0,
    policyViolationsLicenseTotal: base + 6, policyViolationsSecurityTotal: base + 7, policyViolationsOperationalTotal: base + 8
})
const zeros = () => ({ ...totals(0), critical: 0, high: 0, medium: 0, low: 0, unassigned: 0,
    policyViolationsLicenseTotal: 0, policyViolationsSecurityTotal: 0, policyViolationsOperationalTotal: 0 })
const summary = (state: string, t: any, revision = 1) => ({ state, revision, totals: t })
const planned = { productPlans: [{ featureSet: 'fs1' }], targetReleases: [] }
const instanceWith = (actual: any, plan: any = summary(InstanceMetricsState.CURRENT, totals(10, '2026-12-02T10:00:00Z'), 7)) =>
    ({ uuid: 'i1', instanceType: 'STANDALONE_INSTANCE', ...planned, metricsActual: actual, metricsPlan: plan })
const actualOf = (s: any) => postureRowOf(InstanceMetricsKind.ACTUAL, instanceWith(s))

describe('postureRowOf display (TPF-324)', () => {
    it('T-3006 the state decides: a null summary is unavailable, NOT_COMPUTED is not computed with or without totals', () => {
        expect(actualOf(null).display).toBe(PostureDisplay.UNAVAILABLE)
        expect(actualOf(undefined).display).toBe(PostureDisplay.UNAVAILABLE)
        const nullTotals = actualOf(summary(InstanceMetricsState.NOT_COMPUTED, null, 0))
        expect(nullTotals.display).toBe(PostureDisplay.NOT_COMPUTED)
        expect(nullTotals.totals).toBeNull()
        // totals of zeros with NOT_COMPUTED: still not computed, never drawn as zeros
        const zeroTotals = actualOf(summary(InstanceMetricsState.NOT_COMPUTED, zeros(), 0))
        expect(zeroTotals.display).toBe(PostureDisplay.NOT_COMPUTED)
        expect(zeroTotals.totals).toBeNull()
        expect(zeroTotals.changedAt).toBeNull()
    })

    it('T-3006 CURRENT with zeros is current; CURRENT or STALE without totals is unavailable; STALE with totals is stale; an unknown state is unavailable', () => {
        const current = actualOf(summary(InstanceMetricsState.CURRENT, zeros(), 3))
        expect(current.display).toBe(PostureDisplay.CURRENT)
        expect(current.totals).toEqual(zeros())
        expect(current.revision).toBe(3)
        expect(actualOf(summary(InstanceMetricsState.CURRENT, null)).display).toBe(PostureDisplay.UNAVAILABLE)
        expect(actualOf(summary(InstanceMetricsState.STALE, null)).display).toBe(PostureDisplay.UNAVAILABLE)
        expect(actualOf(summary(InstanceMetricsState.CURRENT, null)).totals).toBeNull()
        const stale = actualOf(summary(InstanceMetricsState.STALE, totals(0), 4))
        expect(stale.display).toBe(PostureDisplay.STALE)
        expect(stale.totals).toEqual(totals(0))
        for (const state of ['FRESH', 'current', '', null]) {
            const row = actualOf(summary(state as any, totals(0)))
            expect(row.display).toBe(PostureDisplay.UNAVAILABLE)
            expect(row.totals).toBeNull()
        }
    })

    it('T-3006 changedAt is the drawn totals lastScanned and null without totals; each kind reads its own summary', () => {
        const instance = instanceWith(summary(InstanceMetricsState.STALE, totals(0, '2026-12-01T10:00:00Z'), 2))
        const actual = postureRowOf(InstanceMetricsKind.ACTUAL, instance)
        const plan = postureRowOf(InstanceMetricsKind.PLAN, instance)
        expect(actual.changedAt).toBe('2026-12-01T10:00:00Z')
        expect(plan.changedAt).toBe('2026-12-02T10:00:00Z')
        expect(actual.totals.critical).toBe(1)
        expect(plan.totals.critical).toBe(11)
        expect(actual.revision).toBe(2)
        expect(plan.revision).toBe(7)
        expect(actual.display).toBe(PostureDisplay.STALE)
        expect(plan.display).toBe(PostureDisplay.CURRENT)
        expect([actual.label, plan.label]).toEqual(['Actual', 'Plan'])
        expect(actualOf(null).changedAt).toBeNull()
        expect(actualOf(summary(InstanceMetricsState.CURRENT, null)).changedAt).toBeNull()
        expect(postureRowsOf(instance).map((r) => r.kind)).toEqual([InstanceMetricsKind.ACTUAL, InstanceMetricsKind.PLAN])
    })

    it('the data-state values are the four strings the header promises', () => {
        expect(Object.values(PostureDisplay).sort()).toEqual(['current', 'not-computed', 'stale', 'unavailable'])
    })
})

describe('postureRowOf notes (TPF-324)', () => {
    const current = summary(InstanceMetricsState.CURRENT, zeros())
    const instance = (fields: any) => ({ uuid: 'i1', metricsActual: current, metricsPlan: current, ...fields })
    const notes = (inst: any) => postureRowsOf(inst).map((r) => r.note)

    it('T-3007 the Plan row of an instance without product plans and target releases says no plan set; the Actual row never', () => {
        for (const type of ['STANDALONE_INSTANCE', 'CLUSTER_INSTANCE']) {
            expect(notes(instance({ instanceType: type, productPlans: [], targetReleases: [] }))).toEqual([null, POSTURE_NO_PLAN_NOTE])
            expect(notes(instance({ instanceType: type }))).toEqual([null, POSTURE_NO_PLAN_NOTE])
            expect(notes(instance({ instanceType: type, productPlans: [{ featureSet: 'fs1' }], targetReleases: [] }))).toEqual([null, null])
            expect(notes(instance({ instanceType: type, productPlans: [], targetReleases: [{ release: 'r1' }] }))).toEqual([null, null])
        }
    })

    it('T-3007 a cluster with no instances says so on both rows and never no plan set; a cluster with a child has no note', () => {
        const empty = { instanceType: 'CLUSTER', productPlans: [], targetReleases: [] }
        expect(notes(instance({ ...empty, instances: [] }))).toEqual([POSTURE_NO_CLUSTER_INSTANCES_NOTE, POSTURE_NO_CLUSTER_INSTANCES_NOTE])
        expect(notes(instance(empty))).toEqual([POSTURE_NO_CLUSTER_INSTANCES_NOTE, POSTURE_NO_CLUSTER_INSTANCES_NOTE])
        expect(notes(instance({ ...empty, instances: ['c1'] }))).toEqual([null, null])
    })
})

describe('postureMarkOf and postureChangedTitle (TPF-324)', () => {
    it('a pill for not computed (grey) and stale (amber), muted text for unavailable, nothing for current', () => {
        const notComputed = postureMarkOf(PostureDisplay.NOT_COMPUTED)!
        const stale = postureMarkOf(PostureDisplay.STALE)!
        const unavailable = postureMarkOf(PostureDisplay.UNAVAILABLE)!
        expect(notComputed.label).toBe(POSTURE_NOT_COMPUTED_LABEL)
        expect(notComputed.style).toContain('background: #909399')
        expect(notComputed.title).toContain('This is not an empty result')
        expect(stale.label).toBe(POSTURE_STALE_LABEL)
        expect(stale.style).toContain('background: #f0a020')
        expect(stale.title).toContain('last computed result')
        expect(unavailable.label).toBe(POSTURE_UNAVAILABLE_LABEL)
        expect(unavailable.style).not.toContain('background')
        expect(unavailable.title).toBe('The server returned no totals.')
        expect(postureMarkOf(PostureDisplay.CURRENT)).toBeNull()
    })

    it('the label title gives the local time of the drawn result, and nothing without drawn totals', () => {
        const row = postureRowOf(InstanceMetricsKind.ACTUAL, instanceWith(summary(InstanceMetricsState.CURRENT, totals(0, '2026-12-01T10:00:00Z'))))
        expect(postureChangedTitle(row)).toBe(POSTURE_CHANGED_AT_PREFIX + new Date('2026-12-01T10:00:00Z').toLocaleString())
        expect(postureChangedTitle(actualOf(summary(InstanceMetricsState.NOT_COMPUTED, zeros())))).toBe('')
    })
})

// TPF-325: what the header takes over from a findings list answer, and the notice above the list.
describe('the findings list rules (TPF-325)', () => {
    const shown = summary(InstanceMetricsState.STALE, totals(0), 4)

    it('T-3041 adoptedSummary: a lower revision keeps the shown summary; an equal or higher one, or nothing shown, takes the answer', () => {
        const lower = summary(InstanceMetricsState.CURRENT, totals(20), 3)
        const equal = summary(InstanceMetricsState.CURRENT, totals(30), 4)
        const higher = summary(InstanceMetricsState.CURRENT, totals(40), 5)
        expect(adoptedSummary(shown, lower)).toBe(shown)
        expect(adoptedSummary(shown, equal)).toBe(equal)
        expect(adoptedSummary(shown, higher)).toBe(higher)
        expect(adoptedSummary(null, lower)).toBe(lower)
        expect(adoptedSummary(undefined, lower)).toBe(lower)
    })

    it('T-3041 findingsNoticeOf: the triage notice while the revision is not above the one at triage, then the stale notice for STALE, else none', () => {
        expect(findingsNoticeOf(summary(InstanceMetricsState.CURRENT, totals(0), 4), 4)).toBe(FINDINGS_TRIAGE_NOTICE)
        expect(findingsNoticeOf(summary(InstanceMetricsState.STALE, totals(0), 4), 4)).toBe(FINDINGS_TRIAGE_NOTICE)
        expect(findingsNoticeOf(summary(InstanceMetricsState.CURRENT, totals(0), 3), 4)).toBe(FINDINGS_TRIAGE_NOTICE)
        expect(findingsNoticeOf(summary(InstanceMetricsState.CURRENT, totals(0), 5), 4)).toBe('')
        expect(findingsNoticeOf(summary(InstanceMetricsState.STALE, totals(0), 5), 4)).toBe(FINDINGS_STALE_NOTICE)
        expect(findingsNoticeOf(summary(InstanceMetricsState.STALE, totals(0), 1), null)).toBe(FINDINGS_STALE_NOTICE)
        expect(findingsNoticeOf(summary(InstanceMetricsState.CURRENT, totals(0), 1), null)).toBe('')
        expect(findingsNoticeOf(summary(InstanceMetricsState.CURRENT, totals(0), 0), 0)).toBe(FINDINGS_TRIAGE_NOTICE)
    })

    it('the list title names a cluster by its name and anything else by its uri', () => {
        expect(findingsSubjectTitleOf({ uuid: 'cl1', name: 'prod', uri: 'prod.example.com', instanceType: 'CLUSTER' })).toBe('cluster prod')
        expect(findingsSubjectTitleOf({ uuid: 'i1', name: 'one', uri: 'one.example.com', instanceType: 'STANDALONE_INSTANCE' })).toBe('instance one.example.com')
        expect(findingsSubjectTitleOf({ uuid: 'c1', name: 'child', uri: 'child.example.com', instanceType: 'CLUSTER_INSTANCE' })).toBe('instance child.example.com')
        expect(findingsSubjectTitleOf({ uuid: 'i2', instanceType: 'STANDALONE_INSTANCE' })).toBe('instance i2')
    })

    it('the source context is a cluster only for a cluster, with the page children by uuid, namespace, uri and name', () => {
        const children = [{ uuid: 'c1', namespace: 'ns-a', uri: 'c1.example.com', name: 'one', metricsActual: {} }, null, { name: 'no uuid' }]
        expect(findingSourceContextOf({ uuid: 'cl1', instanceType: 'CLUSTER' }, children)).toEqual({
            subject: FindingSubject.CLUSTER, instanceUuid: 'cl1', children: [{ uuid: 'c1', namespace: 'ns-a', uri: 'c1.example.com', name: 'one' }]
        })
        expect(findingSourceContextOf({ uuid: 'i1', instanceType: 'STANDALONE_INSTANCE' }, undefined))
            .toEqual({ subject: FindingSubject.INSTANCE, instanceUuid: 'i1', children: [] })
        expect(findingSourceContextOf({ uuid: 'c1', instanceType: 'CLUSTER_INSTANCE' }, []).subject).toBe(FindingSubject.INSTANCE)
    })
})
