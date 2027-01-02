import { describe, it, expect } from 'vitest'
import { validate, parse, print, DocumentNode, type FieldNode, type SelectionSetNode, type GraphQLSchema } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { ceSchema, enumValuesOf, proSchema } from './schemaDriftSupport'
import { DeployedReleaseGroup } from '@/constants/deployedReleaseGroup'

// The instance view is fetched in two halves: a core document without
// DeployedRelease.releaseDetails, plus one deferred document per release list
// that carries the details when its tab opens. All of them interpolate shared
// selection sets at module load, so scripts/validate-graphql skips them as
// dynamic. This spec is the guard that keeps each half valid on its own --
// a wrong field in the core fragment would blank the whole instance page,
// and a wrong field in a detail document would blank just that tab, which is
// the harder one to notice.
//
// Checked against the CE schema only, same reasoning as
// releaseFragmentsSchemaDrift.spec.ts: it ships in this repo, and the Pro
// schema is a superset of it for the Instance type.

function asInstanceQuery (fragment: string) {
    return parse(`query FragmentCheck($instanceUuid: ID!) {
        instance(instanceUuid: $instanceUuid, revision: -1) {
            ${fragment}
        }
    }`)
}

const INSTANCE_FRAGMENTS: Array<[string, string]> = [
    ['InstanceCoreGqlData', graphqlQueries.InstanceCoreGqlData],
    ['InstanceGqlData', graphqlQueries.InstanceGqlData]
]

const INSTANCE_DOCUMENTS: Array<[string, DocumentNode]> = [
    ['InstanceCoreGql', graphqlQueries.InstanceCoreGql],
    ['InstanceGql', graphqlQueries.InstanceGql],
    ['InstanceReleaseDetailsGql.releases', graphqlQueries.InstanceReleaseDetailsGql.releases],
    ['InstanceReleaseDetailsGql.targetReleases', graphqlQueries.InstanceReleaseDetailsGql.targetReleases],
    ['InstanceReleaseDetailsGql.productReleases', graphqlQueries.InstanceReleaseDetailsGql.productReleases]
]

describe('instance selection fragments vs the CE schema', () => {
    it.each(INSTANCE_FRAGMENTS)('%s is valid against the CE schema', (_name, fragment) => {
        expect(validate(ceSchema, asInstanceQuery(fragment)).map(e => e.message)).toEqual([])
    })

    it.each(INSTANCE_DOCUMENTS)('%s is valid against the CE schema', (_name, doc) => {
        expect(validate(ceSchema, doc).map(e => e.message)).toEqual([])
    })

    it('the core document does not ask for releaseDetails -- that is the deferred half', () => {
        const core = graphqlQueries.InstanceCoreGqlData as string
        expect(core).not.toMatch(/releaseDetails\s*\{[\s\S]*?\bartifacts\b/)
        // The product-plan target summary legitimately nests a small
        // releaseDetails under parentReleases; the deferred halves are the
        // DeployedRelease ones, which carry artifacts / sourceCodeEntryDetails.
        expect(core).not.toMatch(/sourceCodeEntryDetails/)
    })

    it('the core document embeds the shared shallow row fragments', () => {
        // updateInstance maps these row fields back into DeployedReleaseInput,
        // so the core document must carry them; the fragments are shared
        // constants, and this pins the core document to them.
        const core = graphqlQueries.InstanceCoreGqlData as string
        expect(core).toContain(graphqlQueries.DeployedReleaseShallowGqlData)
        expect(core).toContain(graphqlQueries.TargetReleaseShallowGqlData)
        for (const field of ['timeSent', 'release', 'namespace', 'properties']) {
            expect(graphqlQueries.DeployedReleaseShallowGqlData).toMatch(new RegExp(`\\b${field}\\b`))
            expect(graphqlQueries.TargetReleaseShallowGqlData).toMatch(new RegExp(`\\b${field}\\b`))
        }
    })

    it('each deferred document selects the row key its details are merged by', () => {
        // InstanceView caches details by the row's release uuid and merges
        // them onto the shallow rows, so `release` must be selected next to
        // `releaseDetails` on the list the document resolves. Walk the AST
        // rather than grepping the source: `release` also appears elsewhere.
        for (const [part, doc] of [['releases', graphqlQueries.InstanceReleaseDetailsGql.releases],
            ['targetReleases', graphqlQueries.InstanceReleaseDetailsGql.targetReleases]] as const) {
            const op = doc.definitions[0]
            if (op.kind !== 'OperationDefinition') throw new Error('expected an operation')
            const instanceField = op.selectionSet.selections.find((sel) => sel.kind === 'Field' && sel.name.value === 'instance')
            if (!instanceField || instanceField.kind !== 'Field' || !instanceField.selectionSet) throw new Error('expected instance field')
            const listField = instanceField.selectionSet.selections.find((sel) => sel.kind === 'Field' && sel.name.value === part)
            if (!listField || listField.kind !== 'Field' || !listField.selectionSet) throw new Error(`expected ${part} field`)
            const names = listField.selectionSet.selections.map((sel) => sel.kind === 'Field' ? sel.name.value : '')
            expect(names).toContain('release')
            expect(names).toContain('releaseDetails')
        }
    })
})

// TPF-297: the posture circles of the instance release tables. Every release the tables show is read
// with one fragment, which carries the scan-state inputs as totals only.
const DEFERRED_DOCUMENTS: Array<[string, DocumentNode]> = [
    ['releases', graphqlQueries.InstanceReleaseDetailsGql.releases],
    ['targetReleases', graphqlQueries.InstanceReleaseDetailsGql.targetReleases],
    ['productReleases', graphqlQueries.InstanceReleaseDetailsGql.productReleases]
]

function fieldsOf (selection: SelectionSetNode | undefined): FieldNode[] {
    return (selection?.selections || []).filter((sel): sel is FieldNode => sel.kind === 'Field')
}

function namesOf (selection: SelectionSetNode | undefined): string[] {
    return fieldsOf(selection).map((f) => f.name.value)
}

function fieldNamed (selection: SelectionSetNode | undefined, name: string): FieldNode {
    const field = fieldsOf(selection).find((f) => f.name.value === name)
    if (!field) throw new Error(`expected field ${name}`)
    return field
}

function instanceSelection (doc: DocumentNode): SelectionSetNode {
    const op = doc.definitions[0]
    if (op.kind !== 'OperationDefinition') throw new Error('expected an operation')
    return fieldNamed(op.selectionSet, 'instance').selectionSet as SelectionSetNode
}

function fragmentSelection (fragment: string): SelectionSetNode {
    const op = parse(`{ x { ${fragment} } }`).definitions[0]
    if (op.kind !== 'OperationDefinition') throw new Error('expected an operation')
    return fieldNamed(op.selectionSet, 'x').selectionSet as SelectionSetNode
}

/** Every field name anywhere under a selection. */
function allNames (selection: SelectionSetNode | undefined): string[] {
    return fieldsOf(selection).flatMap((f) => [f.name.value, ...allNames(f.selectionSet)])
}

describe('instance release row fragment (TPF-297)', () => {
    const fragment: string = graphqlQueries.InstanceRowReleaseGqlData

    it.runIf(proSchema)('T-1910 the three deferred documents validate against the Pro schema', () => {
        for (const [, doc] of DEFERRED_DOCUMENTS) {
            expect(validate(proSchema as GraphQLSchema, doc).map(e => e.message)).toEqual([])
        }
    })

    it('T-1910 the three deferred documents carry the one row fragment', () => {
        for (const [, doc] of DEFERRED_DOCUMENTS) {
            expect(doc.loc?.source.body).toContain(fragment)
        }
    })

    it('T-1911 the fragment selects the scan-state inputs as totals only', () => {
        const selection = fragmentSelection(fragment)
        const metrics = fieldNamed(selection, 'metrics').selectionSet
        expect(namesOf(metrics)).toEqual(['dtrackFetchStatus', 'lastScanned', 'firstScanned', 'critical', 'high', 'medium', 'low',
            'unassigned', 'policyViolationsSecurityTotal', 'policyViolationsLicenseTotal', 'policyViolationsOperationalTotal', 'bomScan', 'componentsNotScanned'])
        expect(namesOf(fieldNamed(metrics, 'bomScan').selectionSet)).toEqual(['state', 'scannableBoms', 'notScannableBoms', 'reasons'])
        const everything = allNames(selection)
        for (const details of ['vulnerabilityDetails', 'violationDetails', 'weaknessDetails']) {
            expect(everything).not.toContain(details)
        }
        const artifact = fieldNamed(selection, 'artifactDetails').selectionSet
        expect(namesOf(artifact)).toEqual(['enrichmentStatus', 'metrics'])
        expect(namesOf(fieldNamed(artifact, 'metrics').selectionSet)).toEqual(['scanState', 'scanIncomplete'])
        expect(namesOf(selection)).toEqual(expect.arrayContaining(['lifecycle', 'branch']))
        expect(fieldNamed(selection, 'branch').selectionSet).toBeUndefined()
        expect(namesOf(fieldNamed(selection, 'componentDetails').selectionSet)).toEqual(['uuid', 'name', 'type'])
        // the scan state with its reason and the components that were not scanned are the lines that a server without them is not asked for
        expect(fragment.split('\n').filter(l => l.includes('#additive-field')).map(l => l.trim())).toEqual([
            'componentsNotScanned { notScanned partlyLookedUp } #additive-field:componentsNotScanned',
            'metrics { scanState scanIncomplete { reason at components } } #additive-field'])
    })

    it('T-1912 the product document selects the release keys and the fragment, and the core document stays without scan inputs', () => {
        const instance = instanceSelection(graphqlQueries.InstanceReleaseDetailsGql.productReleases)
        expect(namesOf(fieldNamed(instance, 'productPlans').selectionSet)).toEqual(['targetRelease', 'targetReleaseDetails'])
        expect(namesOf(fieldNamed(instance, 'productActuals').selectionSet)).toEqual(['matchedRelease', 'matchedReleaseDetails'])

        const core = instanceSelection(graphqlQueries.InstanceCoreGql)
        const planTarget = fieldNamed(fieldNamed(core, 'productPlans').selectionSet, 'targetReleaseDetails')
        const actualMatched = fieldNamed(fieldNamed(core, 'productActuals').selectionSet, 'matchedReleaseDetails')
        for (const field of [planTarget, actualMatched]) {
            const names = namesOf(field.selectionSet)
            expect(names).not.toContain('metrics')
            expect(names).not.toContain('artifactDetails')
        }
        expect(print(graphqlQueries.InstanceCoreGql)).not.toContain('bomScan')
    })
})

// TPF-328: the senders of each deployed row and unmatched image, read with the rows of the core document only.
/** The selections of every field named `name` anywhere under a selection, at any depth. */
function rowListSelections (selection: SelectionSetNode | undefined, name: string): SelectionSetNode[] {
    return fieldsOf(selection).flatMap((f) => [
        ...(f.name.value === name && f.selectionSet ? [f.selectionSet] : []),
        ...rowListSelections(f.selectionSet, name)
    ])
}

describe('the senders of deployed rows and unmatched images (TPF-328)', () => {
    it('T-3120 the core document selects senders on the deployed and unmatched rows only, and the full document does not', () => {
        const core = instanceSelection(graphqlQueries.InstanceCoreGql)
        const releases = namesOf(fieldNamed(core, 'releases').selectionSet)
        expect(releases).toContain('senders')
        expect(releases).toContain('namespace')
        // unmatchedReleases is selected twice (the shared tail and the senders); GraphQL merges the two
        const unmatched = fieldsOf(core).filter((f) => f.name.value === 'unmatchedReleases')
        expect(unmatched.length).toBeGreaterThanOrEqual(1)
        const unmatchedNames = unmatched.flatMap((f) => namesOf(f.selectionSet))
        expect(unmatchedNames).toContain('senders')
        expect(unmatchedNames).toContain('image')
        const targets = namesOf(fieldNamed(core, 'targetReleases').selectionSet)
        expect(targets).not.toContain('senders')
        expect(targets).toContain('namespace')

        let rowLists = 0
        for (const [name, doc] of [['InstanceGql', graphqlQueries.InstanceGql], ['InstancesGql', graphqlQueries.InstancesGql],
            ['InstanceStatusGql', graphqlQueries.InstanceStatusGql],
            ['InstanceReleaseDetailsGql.releases', graphqlQueries.InstanceReleaseDetailsGql.releases]] as const) {
            const op = doc.definitions[0]
            if (op.kind !== 'OperationDefinition') throw new Error('expected an operation')
            for (const list of ['releases', 'unmatchedReleases']) {
                for (const selection of rowListSelections(op.selectionSet, list)) {
                    rowLists++
                    expect(namesOf(selection), `${name} ${list}`).not.toContain('senders')
                }
            }
        }
        // InstanceGql selects both lists, InstancesGql and the deferred document a releases list
        expect(rowLists).toBeGreaterThanOrEqual(4)
        expect(graphqlQueries.DeployedReleaseShallowGqlData).not.toMatch(/\bsenders\b/)
    })
})

// TPF-324: the Actual and Plan totals of the instance header ride in the core document only.
const SUMMARY_FIELDS = ['metricsActual', 'metricsPlan']
const TOTALS_FIELDS = ['lastScanned', 'critical', 'high', 'medium', 'low', 'unassigned', 'kevCount',
    'policyViolationsSecurityTotal', 'policyViolationsLicenseTotal', 'policyViolationsOperationalTotal']

describe('instance header totals (TPF-324)', () => {
    it('T-3000 the core document selects metricsActual and metricsPlan under instance, each with state, revision and totals', () => {
        const instance = instanceSelection(graphqlQueries.InstanceCoreGql)
        for (const name of SUMMARY_FIELDS) {
            expect(namesOf(fieldNamed(instance, name).selectionSet)).toEqual(['state', 'revision', 'totals'])
        }
        // the existing CE case above still validates the core document with the summaries in it
        expect(validate(ceSchema, graphqlQueries.InstanceCoreGql).map(e => e.message)).toEqual([])
    })

    it('T-3001 each totals selects exactly the ten totals fields and no detail list', () => {
        const instance = instanceSelection(graphqlQueries.InstanceCoreGql)
        for (const name of SUMMARY_FIELDS) {
            const totals = fieldNamed(fieldNamed(instance, name).selectionSet, 'totals').selectionSet
            expect([...namesOf(totals)].sort()).toEqual([...TOTALS_FIELDS].sort())
            const everything = allNames(totals)
            for (const absent of ['vulnerabilityDetails', 'violationDetails', 'weaknessDetails', 'bomScan', 'riskSummary', 'fixTargets']) {
                expect(everything).not.toContain(absent)
            }
        }
    })

    it('T-3002 only the core document carries the summaries: not the full, list or status documents', () => {
        const core = print(graphqlQueries.InstanceCoreGql)
        for (const name of SUMMARY_FIELDS) expect(core).toContain(name)
        for (const doc of [graphqlQueries.InstancesGql, graphqlQueries.InstanceGql, graphqlQueries.InstanceStatusGql]) {
            const printed = print(doc)
            for (const name of SUMMARY_FIELDS) expect(printed).not.toContain(name)
        }
    })
})

// TPF-327: the server's group mark of each deployed row, read with the rows of the core document only.
/** The selection of every field named `name` anywhere in the document, at any depth. */
function selectionsNamed (selection: SelectionSetNode | undefined, name: string): SelectionSetNode[] {
    return fieldsOf(selection).flatMap((f) => [
        ...(f.name.value === name && f.selectionSet ? [f.selectionSet] : []),
        ...selectionsNamed(f.selectionSet, name)
    ])
}

function operationSelection (doc: DocumentNode): SelectionSetNode {
    const op = doc.definitions[0]
    if (op.kind !== 'OperationDefinition') throw new Error('expected an operation')
    return op.selectionSet
}

describe('the group mark of deployed rows (TPF-327)', () => {
    it('T-3110 the core document selects group on the deployed rows only, and no other instance document does', () => {
        const core = instanceSelection(graphqlQueries.InstanceCoreGql)
        expect(namesOf(fieldNamed(core, 'releases').selectionSet)).toContain('group')
        expect(namesOf(fieldNamed(core, 'releases').selectionSet)).toContain('namespace')
        expect(namesOf(fieldNamed(core, 'targetReleases').selectionSet)).not.toContain('group')
        expect(namesOf(fieldNamed(core, 'targetReleases').selectionSet)).toContain('namespace')

        const others: Array<[string, DocumentNode]> = [
            ['InstanceGql', graphqlQueries.InstanceGql],
            ['InstancesGql', graphqlQueries.InstancesGql],
            ['InstanceStatusGql', graphqlQueries.InstanceStatusGql],
            ['InstanceReleaseDetailsGql.releases', graphqlQueries.InstanceReleaseDetailsGql.releases]
        ]
        let releaseLists = 0
        for (const [name, doc] of others) {
            for (const releases of selectionsNamed(operationSelection(doc), 'releases')) {
                releaseLists++
                expect(namesOf(releases), name).not.toContain('group')
            }
        }
        // InstanceGql, InstancesGql and the deferred document each select a releases list
        expect(releaseLists).toBeGreaterThanOrEqual(3)
        expect(graphqlQueries.DeployedReleaseShallowGqlData).not.toMatch(/\bgroup\b/)
    })

    it('T-3111 the schema of this repository declares DeployedReleaseGroup with the values of the UI enum', () => {
        expect([...enumValuesOf(ceSchema, 'DeployedReleaseGroup')].sort()).toEqual([...Object.values(DeployedReleaseGroup)].sort())
    })

    it.runIf(proSchema)('T-3111 the supplied schema declares the same enum and the core document validates on it', () => {
        const schema = proSchema as GraphQLSchema
        expect([...enumValuesOf(schema, 'DeployedReleaseGroup')].sort()).toEqual([...Object.values(DeployedReleaseGroup)].sort())
        expect(validate(schema, graphqlQueries.InstanceCoreGql).map(e => e.message)).toEqual([])
    })
})

// TPF-402: the match tooltip names each dependency entry and judges the rows on the parts of the
// matched release; both selections are in the shared tail of the core and the full document only.
/** The selection under `path`, read from the one root field of the operation (instance or instancesOfOrganization). */
function selectionAt (doc: DocumentNode, path: string[]): SelectionSetNode | undefined {
    let selection: SelectionSetNode | undefined = fieldsOf(operationSelection(doc))[0]?.selectionSet
    for (const name of path) {
        const field = fieldsOf(selection).find((f) => f.name.value === name)
        if (!field) return undefined
        selection = field.selectionSet
    }
    return selection
}

describe('the match tooltip selections (TPF-402)', () => {
    const tail: Array<[string, DocumentNode]> = [
        ['InstanceCoreGql', graphqlQueries.InstanceCoreGql],
        ['InstanceGql', graphqlQueries.InstanceGql]
    ]

    it('T-5991 the dependency entries carry the component name in the core and the full document, not in the list document', () => {
        for (const [name, doc] of tail) {
            const entries = selectionAt(doc, ['productPlans', 'featureSetDetails', 'dependencies'])
            expect(namesOf(entries), name).toContain('componentDetails')
            expect(namesOf(fieldNamed(entries, 'componentDetails').selectionSet), name).toContain('name')
        }
        const listEntries = selectionAt(graphqlQueries.InstancesGql, ['productPlans', 'featureSetDetails', 'dependencies'])
        expect(namesOf(listEntries)).toContain('uuid')
        expect(namesOf(listEntries)).not.toContain('componentDetails')
    })

    it('T-6001 the matched release carries its parts in the core and the full document only', () => {
        for (const [name, doc] of tail) {
            const matched = selectionAt(doc, ['productActuals', 'matchedReleaseDetails'])
            expect(namesOf(matched), name).toEqual(expect.arrayContaining(['version', 'parentReleases']))
            const parts = fieldNamed(matched, 'parentReleases').selectionSet
            expect(namesOf(parts), name).toEqual(expect.arrayContaining(['release', 'releaseDetails']))
            const details = fieldNamed(parts, 'releaseDetails').selectionSet
            expect(namesOf(details), name).toEqual(expect.arrayContaining(['uuid', 'version', 'componentDetails']))
            expect(namesOf(fieldNamed(details, 'componentDetails').selectionSet), name).toEqual(expect.arrayContaining(['uuid', 'name']))
        }
        for (const [name, doc] of [['InstancesGql', graphqlQueries.InstancesGql],
            ['InstanceReleaseDetailsGql.productReleases', graphqlQueries.InstanceReleaseDetailsGql.productReleases]] as const) {
            const matched = selectionAt(doc, ['productActuals', 'matchedReleaseDetails'])
            expect(matched, name).toBeDefined()
            expect(namesOf(matched), name).not.toContain('parentReleases')
        }
    })
})
