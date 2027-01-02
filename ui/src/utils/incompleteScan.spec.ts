import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { buildSchema, graphql, print, validate } from 'graphql'
import { proSchema } from './schemaDriftSupport'
import {
    BATCHES_AT_REST_QUERY, PRODUCT_INCOMPLETE_SCANS_QUERY, RELEASE_INCOMPLETE_SCANS_QUERY,
    batchGroups, batchText, forceReuploadQuestion, loadBatchesAtRest, scanIncompleteBadge, scanIncompleteTitle, scanPendingReason,
    withIncompleteScanReasons, type BatchAtRest
} from './incompleteScan'

const AT = '2026-12-26T14:00:00Z'
const marker = (reason: string, components = 12) => ({ reason, at: AT, components })
const incomplete = (uuid: string, scanIncomplete?: any) => ({ uuid, type: 'BOM', metrics: { scanState: 'SCAN_INCOMPLETE', ...(scanIncomplete && { scanIncomplete }) } })
const scanIncompleteReleaseTitle = (artifacts: any[]) => scanIncompleteBadge(artifacts)!.title
const scanned = { uuid: 'done', type: 'BOM', metrics: { scanState: 'SCANNED' } }
const batch = (o: Partial<BatchAtRest> = {}): BatchAtRest =>
    ({ bucketIndex: 7, reason: 'INGEST_ABORTED', since: AT, lastChecked: null, nextAttempt: null, components: 500, ...o })
const REFUSED = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })

beforeEach(() => { vi.spyOn(console, 'error').mockImplementation(() => undefined) })
afterEach(() => { vi.restoreAllMocks() })

describe('why a scan is incomplete', () => {
    it.each([
        ['INGEST_ABORTED', 'the scan results of 12 packages, because the backend stopped twice while it read them. They are read again when an administrator'],
        ['PASS_ABORTED', 'the scan results of 12 packages, because the backend stopped twice while it processed them. They are read again when an administrator'],
        ['INGEST_FAILED', 'the scan results of 12 packages, because reading them failed ten times in a row. It tries again once an hour.'],
        ['RUN_NOT_COMPLETED', 'the scan results of 12 packages, because Dependency-Track does not finish processing them. They are tried again every hour.'],
        ['RUN_NOT_ENDED', 'the scan results of 12 packages, because Dependency-Track has been processing them for more than a day. Nothing more is sent until it '
            + 'has finished. If it does not finish, ask the administrator of Dependency-Track; a restart ends it.']
    ])('%s', (reason, text) => {
        const title = scanIncompleteTitle(marker(reason))
        expect(title).toContain(text)
        expect(title).toMatch(/Findings may be missing; those found before are kept\. Noted 2026-12-26.*\.$/)
    })

    it('counts one package as one', () => {
        expect(scanIncompleteTitle(marker('INGEST_FAILED', 1))).toContain('of 1 package,')
        expect(scanIncompleteTitle(marker('RUN_NOT_COMPLETED', 1))).toContain('of 1 package, because Dependency-Track does not finish processing it. It is tried again every hour.')
    })

    it('too many vulnerabilities through source packages: what is not written and what to do, and nothing about batches', () => {
        const title = scanIncompleteTitle(marker('SOURCE_FINDINGS_OVER_MAXIMUM'))
        for (const part of ['at most 100,000 vulnerabilities through source packages', 'writes no new result for this SBOM',
            "also not for vulnerabilities found under a package's own name", 'those found before are kept',
            'Updating the packages of the image usually brings it below the number; otherwise upload separate SBOMs for its parts.']) {
            expect(title).toContain(part)
        }
        expect(title).not.toMatch(/batch|Integrations|[Ss]ynchroni/)
    })

    it('a reason this UI does not know: a neutral text that names it', () => {
        const title = scanIncompleteTitle(marker('A_LATER_REASON'))
        expect(title).toContain('for a reason this page does not describe (A_LATER_REASON). Findings may be missing')
        expect(title).not.toMatch(/batch|Integrations|[Ss]ynchroni/)
    })

    it('a release names the one reason, and of several SBOMs each reason once', () => {
        expect(scanIncompleteReleaseTitle([scanned, incomplete('a', marker('INGEST_FAILED'))])).toBe(scanIncompleteTitle(marker('INGEST_FAILED')))
        const title = scanIncompleteReleaseTitle([scanned, incomplete('a', marker('INGEST_FAILED')), incomplete('b', marker('INGEST_FAILED', 3)), incomplete('c', marker('A_LATER_REASON'))])
        expect(title).toMatch(/^Scan incomplete for 3 SBOMs\./)
        expect(title.match(/failed ten times/g)).toHaveLength(1)
        expect(title).toContain('(A_LATER_REASON)')
    })
})

describe('a scan that waits for the data of the scanner', () => {
    const WAITS = (packages: string, they = 'They are') => 'The scanner had not finished loading its vulnerability data, license policy or package '
        + `rules when it analysed ${packages}. ${they} analysed again when loading has ended, and what is found is shown then. If this lasts `
        + 'longer than a day, ask the administrator of this ReARM installation.'
    const waiting = (uuid: string, n = 12) => incomplete(uuid, marker('DATA_NOT_LOADED', n))

    it('is pending, and the title says what it waits for and until when', () => {
        const title = scanIncompleteTitle(marker('DATA_NOT_LOADED'))
        expect(title).toContain(`Scan pending: ${WAITS('12 packages')} Findings may be missing; those found before are kept. Noted 2026-12-26`)
        expect(title).not.toMatch(/batch|Integrations|[Ss]ynchroni|no action/)
        expect(scanPendingReason(marker('DATA_NOT_LOADED', 1))).toBe(WAITS('1 package', 'It is'))
    })

    it.each(['INGEST_ABORTED', 'PASS_ABORTED', 'INGEST_FAILED', 'SOURCE_FINDINGS_OVER_MAXIMUM', 'RUN_NOT_COMPLETED'])('%s keeps its word', (reason) => {
        expect(scanIncompleteTitle(marker(reason))).toMatch(/^Scan incomplete: /)
        expect(scanIncompleteBadge([incomplete('a', marker(reason))])!.label).toBe('Scan incomplete')
        expect(scanPendingReason(marker(reason))).toBeNull()
    })

    it('a release is pending when each of its incomplete SBOMs is', () => {
        expect(scanIncompleteBadge([scanned, waiting('a')])).toEqual({ label: 'Scan pending', title: scanIncompleteTitle(marker('DATA_NOT_LOADED')) })
        expect(scanIncompleteBadge([waiting('a'), waiting('b', 3)])).toEqual({ label: 'Scan pending',
            title: `Scan pending for 2 SBOMs. ${WAITS('some packages')} Findings may be missing; those found before are kept.` })
        expect(scanIncompleteBadge([scanned])).toBeNull()
    })

    it('a release with an SBOM that is incomplete for another reason, or for none that was served, is incomplete', () => {
        const both = scanIncompleteBadge([waiting('a'), incomplete('b', marker('INGEST_FAILED'))])!
        expect(both.label).toBe('Scan incomplete')
        expect(both.title).toMatch(/^Scan incomplete for 2 SBOMs\. .*had not finished loading.*failed ten times/)
        expect(scanIncompleteBadge([waiting('a'), incomplete('b')])!.label).toBe('Scan incomplete')
        expect(scanPendingReason(null)).toBeNull()
    })
})

describe('reading the reasons of a release', () => {
    const release = {
        uuid: 'r', metrics: { firstScanned: null }, artifactDetails: [scanned, incomplete('own')],
        sourceCodeEntryDetails: { uuid: 's', artifactDetails: [incomplete('source')] },
        variantDetails: [{ uuid: 'v', outboundDeliverableDetails: [{ uuid: 'd', artifactDetails: [incomplete('deliverable')] }] }],
        parentReleases: [{ releaseDetails: { uuid: 'child', artifactDetails: [incomplete('child-own')] } }]
    }
    const reasonOf = (a: any) => a.metrics.scanIncomplete?.reason

    it('puts each marker at its artifact, at any depth, and leaves the served answer alone', async () => {
        const served = structuredClone(release)
        const answered = structuredClone(release) as any
        answered.artifactDetails[1].metrics.scanIncomplete = marker('INGEST_FAILED')
        answered.sourceCodeEntryDetails.artifactDetails[0].metrics.scanIncomplete = marker('PASS_ABORTED')
        answered.variantDetails[0].outboundDeliverableDetails[0].artifactDetails[0].metrics.scanIncomplete = marker('INGEST_ABORTED')
        answered.parentReleases[0].releaseDetails.artifactDetails[0].metrics.scanIncomplete = marker('NEWER')
        const query = vi.fn(async () => ({ data: { release: answered } }))
        const result: any = await withIncompleteScanReasons({ query }, release, 'o', true)
        expect(query).toHaveBeenCalledWith({ query: PRODUCT_INCOMPLETE_SCANS_QUERY, variables: { releaseID: 'r', orgID: 'o' }, fetchPolicy: 'no-cache' })
        expect(result.artifactDetails.map(reasonOf)).toEqual([undefined, 'INGEST_FAILED'])
        expect(reasonOf(result.sourceCodeEntryDetails.artifactDetails[0])).toBe('PASS_ABORTED')
        expect(reasonOf(result.variantDetails[0].outboundDeliverableDetails[0].artifactDetails[0])).toBe('INGEST_ABORTED')
        expect(reasonOf(result.parentReleases[0].releaseDetails.artifactDetails[0])).toBe('NEWER')
        expect(release).toEqual(served)
    })

    it('asks nothing when no scan is incomplete, as with an older backend', async () => {
        const query = vi.fn()
        const done = { uuid: 'r', metrics: null, artifactDetails: [scanned, { uuid: 'x', metrics: null }] }
        expect(await withIncompleteScanReasons({ query }, done, 'o', false)).toBe(done)
        expect(await withIncompleteScanReasons({ query }, null, 'o', false)).toBeNull()
        expect(query).not.toHaveBeenCalled()
    })

    it.each([['refused', REFUSED], ['failed', new Error('Failed to fetch')]])('a %s request leaves the release as it is', async (_name, error) => {
        const query = vi.fn().mockRejectedValue(error)
        expect(await withIncompleteScanReasons({ query }, release, 'o', false)).toBe(release)
        expect(query).toHaveBeenCalledTimes(1)
    })
})

describe('the documents', () => {
    const DOCUMENTS = [RELEASE_INCOMPLETE_SCANS_QUERY, PRODUCT_INCOMPLETE_SCANS_QUERY, BATCHES_AT_REST_QUERY]
    it.runIf(proSchema)('validate against Pro', () => {
        for (const d of DOCUMENTS) expect(validate(proSchema!, d).map(e => e.message)).toEqual([])
    })

    it('are answered by a backend whose reasons are more than this UI knows', async () => {
        const schema = buildSchema(`
            scalar DateTime
            enum BucketRestReason { INGEST_ABORTED PASS_ABORTED INGEST_FAILED SOURCE_FINDINGS_OVER_MAXIMUM RUN_NOT_COMPLETED }
            type Marker { reason: BucketRestReason! at: DateTime! components: Int! }
            type Metrics { scanIncomplete: Marker }
            type Artifact { uuid: ID metrics: Metrics }
            type Deliverable { uuid: ID artifactDetails: [Artifact] }
            type Variant { uuid: ID outboundDeliverableDetails: [Deliverable] }
            type Source { uuid: ID artifactDetails: [Artifact] }
            type Release { uuid: ID artifactDetails: [Artifact] sourceCodeEntryDetails: Source variantDetails: [Variant] }
            type Batch { bucketIndex: Int! reason: BucketRestReason! since: DateTime! lastChecked: DateTime nextAttempt: DateTime components: Int! }
            type Query { release(releaseUuid: ID!, orgUuid: ID): Release dependencyTrackBucketsAtRest(org: ID!): [Batch!]! }`)
        const rootValue = {
            release: { uuid: 'r', artifactDetails: [{ uuid: 'a', metrics: { scanIncomplete: marker('SOURCE_FINDINGS_OVER_MAXIMUM') } }] },
            dependencyTrackBucketsAtRest: [batch({ reason: 'RUN_NOT_COMPLETED' })]
        }
        const client = { query: async (o: any) => {
            const answer = await graphql({ schema, source: print(o.query), rootValue, variableValues: o.variables })
            if (answer.errors) throw answer.errors[0]
            return answer
        } }
        const release: any = await withIncompleteScanReasons(client, { uuid: 'r', artifactDetails: [incomplete('a')] }, 'o', false)
        expect(scanIncompleteReleaseTitle(release.artifactDetails)).toContain('100,000')
        expect(await loadBatchesAtRest(client, 'o')).toMatchObject([{ reason: 'RUN_NOT_COMPLETED' }])
    })
})

describe('batches at rest', () => {
    it('a backend without the query lists none; another failure is one', async () => {
        expect(await loadBatchesAtRest({ query: vi.fn().mockRejectedValue(REFUSED) }, 'o')).toBeUndefined()
        await expect(loadBatchesAtRest({ query: vi.fn().mockRejectedValue(new Error('down')) }, 'o')).rejects.toThrow('down')
    })

    it('are grouped in the order of the reasons, an unknown one last with a neutral text', () => {
        const groups = batchGroups([batch({ reason: 'A_LATER_REASON' }), batch({ reason: 'RUN_NOT_ENDED' }), batch({ reason: 'RUN_NOT_COMPLETED' }), batch({ reason: 'INGEST_FAILED' }), batch({ bucketIndex: 1 }), batch({ bucketIndex: 2 })])
        expect(groups.map(g => [g.reason, g.batches.length])).toEqual([['INGEST_ABORTED', 2], ['INGEST_FAILED', 1], ['RUN_NOT_COMPLETED', 1], ['RUN_NOT_ENDED', 1], ['A_LATER_REASON', 1]])
        expect(groups[2].title).toBe('Dependency-Track does not finish processing these batches')
        expect(groups[2].action).toMatch(/^ReARM sends each of them again every hour; "Synchronize D-Track Projects" does it now\./)
        expect(groups[3].title).toBe('Dependency-Track has been processing these batches for more than a day')
        expect(groups[3].action).toBe('Nothing more of them is sent until it has finished. ReARM asks once an hour whether it has; "Synchronize D-Track Projects" asks now. '
            + 'If it does not finish, ask the administrator of Dependency-Track; a restart ends it.')
        expect(groups[4].title).toBe('At rest for a reason this page does not describe (A_LATER_REASON)')
        expect(groups[4].action).toBe('The backend log names these batches and says more.')
    })

    it('a backend that does not say how many packages are not sent still lists them', async () => {
        const query = vi.fn().mockRejectedValueOnce(REFUSED).mockResolvedValueOnce({ data: { dependencyTrackBucketsAtRest: [batch()] } })
        expect(await loadBatchesAtRest({ query }, 'o')).toEqual([batch()])
        expect(query.mock.calls.map(c => print(c[0].query).includes('componentsNotSent'))).toEqual([true, false])
    })

    it('say how many of their packages are not sent, and that the one without an end is only asked about', () => {
        expect(batchText(batch({ componentsNotSent: 0 }))).not.toContain('not sent')
        expect(batchText(batch({ componentsNotSent: 1 }))).toMatch(/; 1 of them is not sent, or not in full$/)
        expect(batchText(batch({ componentsNotSent: 3, lastChecked: AT }))).toMatch(/, last tried .*; 3 of them are not sent, or not in full$/)
        const unended = batchText(batch({ reason: 'RUN_NOT_ENDED', lastChecked: AT, nextAttempt: AT }))
        expect(unended).toMatch(/, last asked .*, asked again /)
        expect(unended).not.toMatch(/tried|try/)
    })

    it('are described with the dates that are known', () => {
        expect(batchText(batch({ components: 1 }))).toMatch(/^Batch 7: 1 package, at rest since 2026-12-2\S+ \S+$/)
        expect(batchText(batch({ lastChecked: AT, nextAttempt: AT }))).toMatch(/500 packages, at rest since .*, last tried .*, next try /)
    })
})

describe('the question before a forced re-upload', () => {
    const PLAIN = 'Force re-upload ALL synthetic data to Dependency-Track? This re-submits every project and triggers a full re-analysis — heavier than a sync. Use for recovery only.'
    it('is as before when nothing rests after a stop, or it is not known', () => {
        for (const b of [undefined, [], [batch({ reason: 'INGEST_FAILED' }), batch({ reason: 'RUN_NOT_COMPLETED' })]]) expect(forceReuploadQuestion(b)).toBe(PLAIN)
    })

    it('says how many batches it tries again and what that can cost', () => {
        expect(forceReuploadQuestion([batch(), batch({ reason: 'PASS_ABORTED' }), batch({ reason: 'INGEST_FAILED' })])).toBe(PLAIN
            + '\n\n2 batches are at rest because the backend stopped while it processed them. A forced re-upload tries each of them again, and each can stop the backend once more. Use Synchronize first.')
        expect(forceReuploadQuestion([batch()])).toContain('1 batch is at rest because the backend stopped while it processed it.')
    })
})
