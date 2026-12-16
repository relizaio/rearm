import { describe, it, expect } from 'vitest'
import { validate, Kind, type FieldNode, type GraphQLSchema, type OperationDefinitionNode, type SelectionSetNode } from 'graphql'
import { INSTANCE_FINDINGS_QUERY } from './instanceFindingsQuery'
import { proSchema } from './schemaDriftSupport'

// TPF-325: the findings document of an instance or cluster, read when the list opens. The in-repo
// schema does not carry the query yet, so the document is validated only where the target schema
// is supplied (REARM_PRO_SCHEMA); its structure is checked here without a schema, so it is never
// left unchecked.

function fieldsOf (set: SelectionSetNode | undefined): FieldNode[] {
    return (set?.selections || []).filter((s): s is FieldNode => s.kind === Kind.FIELD)
}
function fieldNamed (set: SelectionSetNode | undefined, name: string): FieldNode {
    const field = fieldsOf(set).find((f) => f.name.value === name)
    if (!field) throw new Error(`no field ${name}`)
    return field
}
const namesOf = (set: SelectionSetNode | undefined) => fieldsOf(set).map((f) => f.name.value)

const operation = INSTANCE_FINDINGS_QUERY.definitions.find((d) => d.kind === Kind.OPERATION_DEFINITION) as OperationDefinitionNode
const documentField = fieldNamed(operation.selectionSet, 'instanceMetricsDocument')
const metrics = fieldNamed(documentField.selectionSet, 'metrics')
const LISTS = ['vulnerabilityDetails', 'violationDetails', 'weaknessDetails']

describe('the instance findings document (TPF-325)', () => {
    it('T-3020 calls instanceMetricsDocument with the instance and the kind, and selects state, revision and metrics', () => {
        expect(fieldsOf(operation.selectionSet).map((f) => f.name.value)).toEqual(['instanceMetricsDocument'])
        const args = Object.fromEntries((documentField.arguments || []).map((a) => [a.name.value, a.value.kind === Kind.VARIABLE ? a.value.name.value : null]))
        expect(args).toEqual({ instanceUuid: 'instanceUuid', kind: 'kind' })
        expect((operation.variableDefinitions || []).map((v) => v.variable.name.value).sort()).toEqual(['instanceUuid', 'kind'])
        expect(namesOf(documentField.selectionSet)).toEqual(['state', 'revision', 'metrics'])
    })

    it.each(LISTS)('T-3020 the sources of %s carry the instance, its analysis state and date, the release and the artifact', (list) => {
        const sources = namesOf(fieldNamed(fieldNamed(metrics.selectionSet, list).selectionSet, 'sources').selectionSet)
        for (const name of ['instance', 'analysisState', 'analysisDate', 'release', 'artifact']) expect(sources).toContain(name)
    })

    it('T-3020 a vulnerability carries its known exploited flag, scores and fix version; the document its totals and fix targets', () => {
        const vulnerability = namesOf(fieldNamed(metrics.selectionSet, 'vulnerabilityDetails').selectionSet)
        for (const name of ['knownExploited', 'scores', 'topScore', 'epss', 'fixedIn']) expect(vulnerability).toContain(name)
        const document = namesOf(metrics.selectionSet)
        for (const name of ['lastScanned', 'critical', 'high', 'medium', 'low', 'unassigned', 'kevCount',
            'policyViolationsSecurityTotal', 'policyViolationsLicenseTotal', 'policyViolationsOperationalTotal', 'fixTargets']) {
            expect(document).toContain(name)
        }
    })

    it.runIf(proSchema)('T-3021 validates against the target schema', () => {
        expect(validate(proSchema as GraphQLSchema, INSTANCE_FINDINGS_QUERY).map((e) => e.message)).toEqual([])
    })
})
