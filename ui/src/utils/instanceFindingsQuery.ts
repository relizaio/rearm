// The findings document of an instance or cluster, one kind at a time (Actual or Plan): its state,
// revision, totals and the three finding lists, read when the user opens the list from a header
// circle. Kept apart from the service (which pulls in the Apollo client) so the schema-drift spec
// can import it without a browser environment, as findingsQuery.ts is.
//
// One document, no tiers: the UI targets the current server schema. Each source of a row also
// carries the instance it was observed on and its analysis state on that instance (a cluster row
// names its children that way), and each vulnerability its inline known-exploited flag.

import gql from 'graphql-tag'
import { VULN_SCORE_FRAGMENT } from './vulnerabilityRecordQuery'
import { FINDING_FIX_FIELDS, FINDING_SCORE_FIELDS, FIX_TARGET_FIELDS, findingsMetrics } from './findingsQuery'
import { INSTANCE_METRICS_TOTALS_GQL_DATA } from './graphqlQueries'

const INSTANCE_FINDING_FIELDS = `${FINDING_SCORE_FIELDS}${FINDING_FIX_FIELDS}
            knownExploited`

const INSTANCE_SOURCE_FIELDS = `
                instance
                analysisState
                analysisDate`

export const INSTANCE_FINDINGS_QUERY = gql`
    query instanceMetricsDocument($instanceUuid: ID!, $kind: InstanceMetricsKind!) {
        instanceMetricsDocument(instanceUuid: $instanceUuid, kind: $kind) {
            state
            revision
            ${findingsMetrics(INSTANCE_FINDING_FIELDS, INSTANCE_METRICS_TOTALS_GQL_DATA + FIX_TARGET_FIELDS, INSTANCE_SOURCE_FIELDS)}
        }
    }
    ${VULN_SCORE_FRAGMENT}
`
