import { describe, it, expect, vi, beforeEach } from 'vitest'

// TPF-325: the read behind the findings list of an instance or cluster. The client is mocked.
const { query } = vi.hoisted(() => ({ query: vi.fn() }))
vi.mock('./graphql', () => ({ default: { query } }))

const { fetchInstanceFindings } = await import('./instanceFindingsService')
const { INSTANCE_FINDINGS_QUERY } = await import('./instanceFindingsQuery')
const { InstanceMetricsKind, InstanceMetricsState } = await import('@/constants/instanceMetrics')

const OPERATIONAL_TEXT = 'Unmatched deployed image. Digest: sha256:abc. Image: no name reported. Namespaces: ns-a.'
const METRICS = {
    lastScanned: '2026-12-01T10:00:00Z', critical: 1, high: 0, medium: 0, low: 0, unassigned: 0, kevCount: 0,
    policyViolationsSecurityTotal: 0, policyViolationsLicenseTotal: 0, policyViolationsOperationalTotal: 1,
    fixTargets: [],
    vulnerabilityDetails: [{ purl: 'pkg:npm/a@1', vulnId: 'CVE-2026-1', severity: 'CRITICAL', knownExploited: true, sources: [{ release: 'r1' }] }],
    violationDetails: [{ purl: 'pkg:oci/unknown@sha256:abc', type: 'OPERATIONAL', violationDetails: OPERATIONAL_TEXT, sources: [{ instance: 'i1' }] }],
    weaknessDetails: [{ cweId: 'CWE-79', ruleId: 'rule-1', location: 'src/a.js', fingerprint: 'fp', severity: 'LOW', sources: [] }]
}

beforeEach(() => query.mockReset())

describe('fetchInstanceFindings (TPF-325)', () => {
    it('T-3023 reads the document of the kind once, uncached, and returns its state, revision, totals and rows', async () => {
        query.mockResolvedValueOnce({ data: { instanceMetricsDocument: { state: 'STALE', revision: 7, metrics: METRICS } } })
        const result = await fetchInstanceFindings('i1', InstanceMetricsKind.PLAN)
        expect(query).toHaveBeenCalledTimes(1)
        expect(query).toHaveBeenCalledWith({ query: INSTANCE_FINDINGS_QUERY, variables: { instanceUuid: 'i1', kind: 'PLAN' }, fetchPolicy: 'no-cache' })
        expect(result.state).toBe('STALE')
        expect(result.revision).toBe(7)
        expect(result.totals.critical).toBe(1)
        expect(result.totals.policyViolationsOperationalTotal).toBe(1)
        expect(result.totals.vulnerabilityDetails).toBeUndefined()
        expect(result.totals.fixTargets).toBeUndefined()
        expect(result.rows.map((r) => r.type)).toEqual(['Vulnerability', 'Violation', 'Weakness'])
        const violation = result.rows[1]
        expect(violation.id).toBe('OPERATIONAL')
        expect(violation.details).toBe(`OPERATIONAL: ${OPERATIONAL_TEXT}`)
        expect(violation.sources).toEqual([{ instance: 'i1' }])
        expect(result.rows[0].knownExploited).toBe(true)
    })

    it('T-3024 a null document and a document without metrics are not computed with no rows', async () => {
        const empty = { state: InstanceMetricsState.NOT_COMPUTED, revision: 0, totals: null, rows: [] }
        query.mockResolvedValueOnce({ data: { instanceMetricsDocument: null } })
        expect(await fetchInstanceFindings('i1', InstanceMetricsKind.ACTUAL)).toEqual(empty)
        query.mockResolvedValueOnce({ data: { instanceMetricsDocument: { state: 'NOT_COMPUTED', revision: 0, metrics: null } } })
        expect(await fetchInstanceFindings('i1', InstanceMetricsKind.ACTUAL)).toEqual(empty)
    })

    it('T-3024 a failed read rejects instead of giving an empty list', async () => {
        query.mockRejectedValueOnce(new Error('boom'))
        await expect(fetchInstanceFindings('i1', InstanceMetricsKind.ACTUAL)).rejects.toThrow('boom')
    })
})
