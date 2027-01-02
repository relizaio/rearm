import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { Kind, validate, visit, type DocumentNode } from 'graphql'
import { ceSchema, proSchema } from '@/utils/schemaDriftSupport'

// The Underlying Artifacts tab of a product release: the store sends a document that asks the pinned
// releases (and theirs) for their artifacts only. The full release document it replaced resolved every
// release's collection, commits and approvals, seconds per product. The GraphQL client and keycloak are
// mocked so the store module loads under node (the releaseScanStateStore.spec.ts rig).
const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))

const store = (await import('@/store')).default.store
const graphqlQueries = (await import('@/utils/graphqlQueries')).default

function drift (): any {
    const err: any = new Error("Validation error of type FieldUndefined: Field 'notScannable' is undefined")
    err.errors = [{ message: err.message, extensions: { classification: 'ValidationError' } }]
    return err
}
/** Every field name the document selects, at any depth. */
function fieldsOf (doc: DocumentNode): Set<string> {
    const names = new Set<string>()
    visit(doc, { Field: (node) => { names.add(node.name.value) } })
    return names
}
/** How deep artifactDetails sits under parentReleases.releaseDetails: one entry per nesting found. */
function artifactDepths (doc: DocumentNode): number[] {
    const depths: number[] = []
    let releaseDetails = 0
    visit(doc, {
        Field: {
            enter: (node) => {
                if (node.name.value === 'releaseDetails') releaseDetails++
                if (node.name.value === 'artifactDetails' && node.selectionSet?.selections.some((s) => s.kind === Kind.FIELD && s.name.value === 'metrics')) depths.push(releaseDetails)
            },
            leave: (node) => { if (node.name.value === 'releaseDetails') releaseDetails-- }
        }
    })
    return depths
}

const PARENTS = [{ release: 'p1', releaseDetails: { uuid: 'p1', version: '1.0.0', artifactDetails: [], parentReleases: [] } }]
let errorSpy: any
beforeEach(() => {
    query.mockReset()
    store.state.artifactScanStateSupported = true
    errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
})
afterEach(() => errorSpy.mockRestore())

describe('fetchUnderlyingArtifacts', () => {
    it('sends the underlying artifacts document and answers the release with its pinned releases', async () => {
        query.mockResolvedValue({ data: { release: { uuid: 'r1', parentReleases: PARENTS } } })
        const answer = await store.dispatch('fetchUnderlyingArtifacts', { release: 'r1', org: 'O' })
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0]).toEqual({
            query: graphqlQueries.UnderlyingArtifactsGql, variables: { releaseID: 'r1', orgID: 'O' }, fetchPolicy: 'no-cache'
        })
        expect(answer).toEqual({ uuid: 'r1', parentReleases: PARENTS })
        // It answers the tab only: the store's releases are left as they were.
        expect(store.state.releases.find((r: any) => r.uuid === 'r1')).toBeUndefined()
    })

    it('falls back to the core twin on a schema-drift refusal, as the release documents do', async () => {
        query.mockRejectedValueOnce(drift()).mockRejectedValueOnce(drift())
        query.mockResolvedValueOnce({ data: { release: { uuid: 'r1', parentReleases: [] } } })
        await store.dispatch('fetchUnderlyingArtifacts', { release: 'r1', org: 'O' })
        expect(query.mock.calls[2][0].query).toBe(graphqlQueries.UnderlyingArtifactsGqlCore)
        expect(validate(ceSchema, graphqlQueries.UnderlyingArtifactsGqlCore).map((e) => e.message)).toEqual([])
    })
})

describe('the underlying artifacts document', () => {
    it('asks two levels of pinned releases for their artifacts, with the artifact fields of the release page', () => {
        expect(artifactDepths(graphqlQueries.UnderlyingArtifactsGql)).toEqual(expect.arrayContaining([1, 2]))
        const fields = fieldsOf(graphqlQueries.UnderlyingArtifactsGql)
        for (const f of ['artifactDetails', 'sourceCodeEntryDetails', 'outboundDeliverableDetails', 'componentDetails', 'kind', 'notScannable']) {
            expect(fields.has(f), f).toBe(true)
        }
    })

    it('asks for none of the per-release work the full release document does', () => {
        const fields = fieldsOf(graphqlQueries.UnderlyingArtifactsGql)
        for (const f of ['releaseCollection', 'commitsDetails', 'pullRequests', 'approvalEvents', 'updateEvents', 'intermediateFailedReleases', 'previousRelease', 'nextRelease']) {
            expect(fields.has(f), f).toBe(false)
        }
    })

    it.skipIf(!proSchema)('is valid against the Pro schema', () => {
        expect(validate(proSchema!, graphqlQueries.UnderlyingArtifactsGql).map((e) => e.message)).toEqual([])
    })
})
