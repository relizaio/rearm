// Reads one findings document of an instance or cluster for the findings list. A document that is
// not computed yet comes back as NOT_COMPUTED with no rows; a failed read rejects and is never
// turned into an empty list, which would read as nothing found.
import graphqlClient from './graphql'
import { processMetricsData } from './metrics'
import type { DetailedMetric } from './metrics'
import { INSTANCE_FINDINGS_QUERY } from './instanceFindingsQuery'
import { InstanceMetricsKind, InstanceMetricsState } from '@/constants/instanceMetrics'

export interface InstanceFindings {
    state: InstanceMetricsState
    revision: number
    /** The counts of the document (the ten header totals and the rest of its metrics, without the lists); null while not computed. */
    totals: any | null
    rows: DetailedMetric[]
}

/** The lists of a document, left out of its totals: the header draws counts only. */
const LIST_FIELDS = new Set(['vulnerabilityDetails', 'violationDetails', 'weaknessDetails', 'fixTargets'])

const NOT_COMPUTED: Readonly<InstanceFindings> = Object.freeze({ state: InstanceMetricsState.NOT_COMPUTED, revision: 0, totals: null, rows: [] })

export async function fetchInstanceFindings (instanceUuid: string, kind: InstanceMetricsKind): Promise<InstanceFindings> {
    const response = await graphqlClient.query({
        query: INSTANCE_FINDINGS_QUERY,
        variables: { instanceUuid, kind },
        fetchPolicy: 'no-cache'
    })
    const document = response?.data?.instanceMetricsDocument
    if (!document || !document.metrics) return { ...NOT_COMPUTED, rows: [] }
    return {
        state: document.state,
        revision: document.revision,
        totals: Object.fromEntries(Object.entries(document.metrics).filter(([field]) => !LIST_FIELDS.has(field))),
        rows: processMetricsData(document.metrics)
    }
}
