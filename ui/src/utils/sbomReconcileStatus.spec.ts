import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { buildSchema, graphql, print, validate } from 'graphql'
import { formatInstant } from './artifactScanStatus'
import { proSchema } from './schemaDriftSupport'
import {
    RELEASE_SBOM_RECONCILE_QUERY, hasStoppedWaiting, msUntilNextTry, reconcileLeftOutText, sbomReconcileTag, withSbomReconcileStatus
} from './sbomReconcileStatus'

const NOW = Date.parse('2026-12-28T12:00:00Z')
const AHEAD = '2026-12-28T12:40:00Z'
const PAST = '2026-12-28T11:59:59Z'
const TODAY = 'SBOM components are scheduled for reconciliation; the every-minute scheduler will rebuild the inventory.'
const RECONCILE = 'Reconcile under SBOM Components tries again now.'

const failure = (o: any = {}) => ({ reason: 'NOT_STORED', holdsScan: true, artifacts: [], nextAttempt: AHEAD, ...o })
const release = (sbomReconcileState: string, sbomReconcileFailure: any) => ({ uuid: 'r', sbomReconcilePending: true, sbomReconcileState, sbomReconcileFailure })
const ARTIFACTS = [{ uuid: 'a', displayIdentifier: 'web.json' }, { uuid: 'b', displayIdentifier: 'db.json' }, { uuid: 'c', displayIdentifier: null }]
const tag = (r: any, canReconcile = false, artifacts = ARTIFACTS, now = NOW) => sbomReconcileTag(r, artifacts, canReconcile, now)

const SENTENCES: Record<string, string> = {
    NOT_STORED: 'ReARM could not store the components of an SBOM of this release.',
    NOT_READ: 'ReARM could not read an SBOM of this release from its document store.',
    OTHER: 'ReARM could not process the SBOMs of this release.'
}
const ADVICE: Record<string, string> = {
    NOT_STORED: 'The same file is likely to fail again. Upload a corrected SBOM as a new version of the artifact, or ask an administrator of this ReARM installation, who finds the cause in the server log.',
    NOT_READ: 'This can be a passing fault of the installation: ReARM tries again every hour. If other releases say the same, ask an administrator of this ReARM installation. If only this one does, upload the SBOM again.',
    OTHER: 'ReARM tries again every hour. If this stays, ask an administrator of this ReARM installation.'
}
const ADVICE_WHEN_DUE: Record<string, string> = {
    NOT_STORED: `A new try is due within the next minutes. ${ADVICE.NOT_STORED}`,
    NOT_READ: 'This can be a passing fault of the installation. A new try is due within the next minutes. If other releases say the same, ask an administrator of this ReARM installation. If only this one does, upload the SBOM again.',
    OTHER: 'A new try is due within the next minutes. If this stays, ask an administrator of this ReARM installation.'
}
const OUTSIDE = 'ReARM could not process an SBOM on an inbound deliverable of this release. The component list of this release can be incomplete. The vulnerability scan of this release does not read this SBOM.'

describe('the tag while the reconcile is pending', () => {
    it('is not there for a release that waits for nothing', () => {
        expect(tag({ uuid: 'r', sbomReconcilePending: false })).toBeNull()
        expect(tag(undefined)).toBeNull()
    })

    it.each([
        ['no failed pass', release('PENDING', null)],
        ['a backend without the fields', { uuid: 'r', sbomReconcilePending: true }],
        ['a mark that went away between the two requests', release('NONE', null)]
    ])('is the one of today with %s', (_name, r) => {
        expect(tag(r, true)).toEqual({ label: 'SBOM reconcile pending', type: 'warning', title: TODAY })
    })

    it('after failed passes says so, with the SBOMs and the next try', () => {
        expect(tag(release('PENDING', failure({ artifacts: ['a', 'b'] })), true)).toEqual({
            label: 'SBOM reconcile pending', type: 'warning',
            title: `ReARM could not process the SBOMs of this release yet and tries again by itself. SBOM: web.json, db.json. Next try: ${formatInstant(AHEAD)}.`
        })
    })

    it.each([[null], [PAST], ['not a time']])('after failed passes with the next try %s names no time', (nextAttempt) => {
        expect(tag(release('PENDING', failure({ nextAttempt })))!.title).toBe('ReARM could not process the SBOMs of this release yet and tries again by itself.')
    })

    it('a state this UI does not know reads as pending', () => {
        expect(tag(release('NEWER', failure()))).toMatchObject({ label: 'SBOM reconcile pending', title: expect.stringMatching(/tries again by itself/) })
    })
})

describe('the tag of a release whose SBOM was not processed', () => {
    describe.each(['NOT_STORED', 'NOT_READ', 'OTHER'])('%s', (reason) => {
        it.each([[true], [false]])('may write: %s', (write) => {
            const sentenceOnReconcile = write ? ` ${RECONCILE}` : ''
            expect(tag(release('NOT_PROCESSED', failure({ reason, artifacts: ['a'] })), write)).toEqual({
                label: 'SBOM not processed', type: 'error', title: `${SENTENCES[reason]} ${ADVICE[reason]}${sentenceOnReconcile} SBOM: web.json.`
            })
            expect(tag(release('NOT_PROCESSED_OUTSIDE_SCAN', failure({ reason, artifacts: ['a'], holdsScan: false })), write)).toEqual({
                label: 'SBOM not processed', type: 'warning', title: `${OUTSIDE} ${ADVICE[reason]}${sentenceOnReconcile} SBOM: web.json.`
            })
        })

        it.each([[null], [PAST], [new Date(NOW).toISOString()]])('a next try %s is due', (nextAttempt) => {
            expect(tag(release('NOT_PROCESSED', failure({ reason, nextAttempt })))!.title).toBe(`${SENTENCES[reason]} ${ADVICE_WHEN_DUE[reason]}`)
        })
    })

    it.each([['no reason', null], ['a reason this UI does not know', 'NEWER']])('%s reads as OTHER', (_name, reason) => {
        expect(tag(release('NOT_PROCESSED', failure({ reason })))!.title).toBe(`${SENTENCES.OTHER} ${ADVICE.OTHER}`)
    })

    it('without the failure still says that it was not processed', () => {
        expect(tag(release('NOT_PROCESSED', null))).toMatchObject({ label: 'SBOM not processed', title: `${SENTENCES.OTHER} ${ADVICE_WHEN_DUE.OTHER}` })
    })
})

describe('the names of the SBOMs', () => {
    const names = (uuids: string[], artifacts: any[] = ARTIFACTS) => tag(release('PENDING', failure({ artifacts: uuids, nextAttempt: null })), false, artifacts)!.title.split('itself.')[1]

    it('are at most 20, in the order of the server', () => {
        const many = Array.from({ length: 25 }, (_, i) => ({ uuid: `u${i}`, displayIdentifier: `n${i}` }))
        expect(names(many.map(a => a.uuid).reverse(), many)).toBe(` SBOM: ${many.map(a => a.displayIdentifier).reverse().slice(0, 20).join(', ')}.`)
    })

    it('leave out an artifact the page does not hold, and name one twice in the release once', () => {
        expect(names(['x', 'a', 'a'], [...ARTIFACTS, ARTIFACTS[0]])).toBe(' SBOM: web.json.')
        expect(names(['x'])).toBe('')
    })

    it('are the uuid for an artifact without a name', () => expect(names(['c'])).toBe(' SBOM: c.'))
})

describe('the next try', () => {
    it('is awaited until its time, then due', () => {
        const r = release('NOT_PROCESSED', failure())
        expect(msUntilNextTry(r, NOW)).toBe(40 * 60_000)
        expect(msUntilNextTry(r, Date.parse(AHEAD) - 1)).toBe(1)
        expect(msUntilNextTry(r, Date.parse(AHEAD))).toBe(0)
        expect(msUntilNextTry(release('NOT_PROCESSED', null), NOW)).toBe(0)
    })

    it.each([['NONE', false], ['PENDING', false], ['NEWER', false], [undefined, false], ['NOT_PROCESSED', true], ['NOT_PROCESSED_OUTSIDE_SCAN', true]])(
        'the state %s stops the wait: %s', (state, expected) => expect(hasStoppedWaiting(release(state as string, failure()))).toBe(expected))
})

describe('after Reconcile answered false', () => {
    it('points at the tag', () => {
        expect(reconcileLeftOutText(release('PENDING', failure()))).toBe('ReARM could still not process an SBOM of this release. The tag on the release says more.')
    })
    it('does not point at a tag that says nothing about it', () => {
        expect(reconcileLeftOutText({ uuid: 'r', sbomReconcilePending: false })).toBe('ReARM could still not process an SBOM of this release.')
        expect(reconcileLeftOutText(release('PENDING', null))).toBe('ReARM could still not process an SBOM of this release.')
    })
})

describe('reading the state', () => {
    const pending = { uuid: 'r', version: '1', sbomReconcilePending: true }
    const answer = { uuid: 'r', sbomReconcileState: 'NOT_PROCESSED', sbomReconcileFailure: failure() }
    let error: any
    beforeEach(() => { error = vi.spyOn(console, 'error').mockImplementation(() => undefined) })
    afterEach(() => { vi.restoreAllMocks(); vi.useRealTimers() })

    it.runIf(proSchema)('the document is valid', () => {
        expect(validate(proSchema!, RELEASE_SBOM_RECONCILE_QUERY).map(e => e.message)).toEqual([])
    })

    it('puts both fields at the release and leaves the served answer alone', async () => {
        const query = vi.fn(async () => ({ data: { release: answer } }))
        const served = Object.freeze({ ...pending })
        expect(await withSbomReconcileStatus({ query }, served, 'o')).toEqual({ ...pending, sbomReconcileState: 'NOT_PROCESSED', sbomReconcileFailure: failure() })
        expect(query).toHaveBeenCalledWith({ query: RELEASE_SBOM_RECONCILE_QUERY, variables: { releaseID: 'r', orgID: 'o' }, fetchPolicy: 'no-cache' })
    })

    it('asks nothing for a release that waits for nothing', async () => {
        const query = vi.fn()
        const done = { uuid: 'r', sbomReconcilePending: false }
        expect(await withSbomReconcileStatus({ query }, done, 'o')).toBe(done)
        expect(await withSbomReconcileStatus({ query }, null, 'o')).toBeNull()
        expect(query).not.toHaveBeenCalled()
    })

    it('a failure leaves the release as it is, and the next read asks again', async () => {
        const query = vi.fn(async () => { throw new Error('Failed to fetch') })
        expect(await withSbomReconcileStatus({ query }, pending, 'o')).toBe(pending)
        expect(await withSbomReconcileStatus({ query }, pending, 'o')).toBe(pending)
        expect(query).toHaveBeenCalledTimes(2)
        expect(error).toHaveBeenCalled()
    })

    it('values this UI does not know are read', async () => {
        const schema = buildSchema(`
            enum State { NONE NEWER } enum Reason { NEWER_REASON }
            type Failure { reason: Reason holdsScan: Boolean! artifacts: [ID!]! nextAttempt: String }
            type Release { uuid: ID sbomReconcileState: State sbomReconcileFailure: Failure }
            type Query { release(releaseUuid: ID!, orgUuid: ID): Release }`)
        const rootValue = { release: { uuid: 'r', sbomReconcileState: 'NEWER', sbomReconcileFailure: failure({ reason: 'NEWER_REASON' }) } }
        const query = async (o: any) => graphql({ schema, source: print(o.query), rootValue, variableValues: o.variables })
        const read = await withSbomReconcileStatus({ query }, pending, 'o')
        expect(tag(read)).toMatchObject({ label: 'SBOM reconcile pending' })
    })

    // Last: the refusal is remembered.
    it('a backend without the fields: the tag of today, no error, and not asked again for a while', async () => {
        vi.useFakeTimers({ now: NOW })
        const refused = Object.assign(new Error('Validation error'), { errors: [{ message: 'Validation error', extensions: { classification: 'ValidationError' } }] })
        const query = vi.fn(async () => { throw refused })
        const read = await withSbomReconcileStatus({ query }, pending, 'o')
        expect(read).toBe(pending)
        expect(tag(read)!.title).toBe(TODAY)
        await withSbomReconcileStatus({ query }, pending, 'o')
        expect(query).toHaveBeenCalledTimes(1)
        expect(error).not.toHaveBeenCalled()
        vi.setSystemTime(NOW + 11 * 60_000)
        await withSbomReconcileStatus({ query }, pending, 'o')
        expect(query).toHaveBeenCalledTimes(2)
    })
})
