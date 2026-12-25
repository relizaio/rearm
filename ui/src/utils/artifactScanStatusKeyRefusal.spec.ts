import { beforeEach, describe, expect, it } from 'vitest'
import { print } from 'graphql'
import {
    ARTIFACT_SCAN_STATUS_CORE_QUERY, ARTIFACT_SCAN_STATUS_QUERY, REQUEUE_ARTIFACT_SCAN_FAN_OUT_CORE_MUTATION,
    REQUEUE_ARTIFACT_SCAN_FAN_OUT_MUTATION, loadArtifactScanStatus, requeueArtifactScanFanOut,
    resetScanStatusSupportForTests, scanStatusKeyFieldLatch, scanStatusSupported
} from './artifactScanStatus'
import type { ArtifactScanStatus } from './artifactScanStatus'

// FDAW-526 architecture tests 7a, 7c and 7d: the dependencyTrackKey line is additive, the loader and the requeue
// fall back to the core documents on a backend without it, and decide on the failing document's own error.

const KEY_LINE = 'dependencyTrackKey { rejected httpStatus rejectedAt during scanMessage } #additive-field'

function validationError (field = 'dependencyTrackKey'): any {
    const err: any = new Error(`Validation error of type FieldUndefined: Field '${field}' is undefined`)
    err.errors = [{
        message: `Validation error of type FieldUndefined: Field '${field}' is undefined`,
        extensions: { classification: 'ValidationError' },
    }]
    return err
}

function networkError (): any {
    return new Error('Failed to fetch')
}

function unauthorized (): any {
    const e: any = new Error('Not authorized')
    e.errors = [{ message: 'Not authorized', extensions: { classification: 'DataFetchingException' } }]
    return e
}

const hasKey = (doc: any) => print(doc).includes('dependencyTrackKey')

const status: ArtifactScanStatus = {
    artifactUuid: 'a1', type: 'BOM', state: 'BLOCKED_ON_COVERAGE', mapped: true, canonicalArtifactUuid: 'c1',
    mappedAt: null, firstScanned: null, lastScanned: null, fanOutAt: null, fanOutRequeuedAt: null,
    newestIngestedBucketUpdate: null, ingestedBucketCount: 1, enrichmentGated: false, inCandidateSet: true,
    candidateRule: 'never fanned out', matchableComponentCount: 2, rootComponentCount: 0, terminalComponentCount: 0,
    unmatchableComponentCount: 0, noMatchableComponentsReason: null, blockerTotal: 1, blockersTruncated: false,
    blockers: [],
    dependencyTrackKey: {
        rejected: true, httpStatus: 401, rejectedAt: '2026-12-25T15:30:00Z', during: 'submit', message: 'card',
        scanMessage: 'release text'
    }
}
const { dependencyTrackKey: _omitted, ...coreStatus } = status

/** A query stub answering each call from the queue: a value is served, an Error thrown. */
function queryClient (...answers: any[]) {
    const calls: any[] = []
    return {
        calls,
        query: async (opts: any) => {
            calls.push(opts)
            const a = answers.shift()
            if (a instanceof Error) throw a
            return { data: { artifactScanStatus: a } }
        }
    }
}

function mutateClient (...answers: any[]) {
    const calls: any[] = []
    return {
        calls,
        mutate: async (opts: any) => {
            calls.push(opts)
            const a = answers.shift()
            if (a instanceof Error) throw a
            return { data: { requeueArtifactScanFanOut: a } }
        }
    }
}

beforeEach(resetScanStatusSupportForTests)

describe('FDAW-526 scan status documents (7a)', () => {
    it('both full documents carry the additive key line, written out', () => {
        for (const doc of [ARTIFACT_SCAN_STATUS_QUERY, REQUEUE_ARTIFACT_SCAN_FAN_OUT_MUTATION]) {
            expect(doc.loc?.source?.body).toContain(KEY_LINE)
            expect(hasKey(doc)).toBe(true)
        }
    })

    it('the core documents carry no dependencyTrackKey and keep everything else', () => {
        expect(hasKey(ARTIFACT_SCAN_STATUS_CORE_QUERY)).toBe(false)
        expect(hasKey(REQUEUE_ARTIFACT_SCAN_FAN_OUT_CORE_MUTATION)).toBe(false)
        const fieldsOf = (doc: any) => doc.definitions[0].selectionSet.selections[0].selectionSet.selections
            .map((f: any) => f.name.value)
        expect(fieldsOf(ARTIFACT_SCAN_STATUS_QUERY)).toEqual([...fieldsOf(ARTIFACT_SCAN_STATUS_CORE_QUERY), 'dependencyTrackKey'])
        expect(fieldsOf(REQUEUE_ARTIFACT_SCAN_FAN_OUT_MUTATION)).toEqual([...fieldsOf(REQUEUE_ARTIFACT_SCAN_FAN_OUT_CORE_MUTATION), 'dependencyTrackKey'])
    })
})

describe('FDAW-526 loadArtifactScanStatus with the key field (7c)', () => {
    it('the full document answers: supported, the key carried, one call, latch up', async () => {
        const c = queryClient(status)
        expect(await loadArtifactScanStatus(c, 'a1')).toEqual({ status, supported: true })
        expect(c.calls).toHaveLength(1)
        expect(c.calls[0].query).toBe(ARTIFACT_SCAN_STATUS_QUERY)
        expect(c.calls[0].variables).toEqual({ artifactUuid: 'a1' })
        expect(c.calls[0].fetchPolicy).toBe('no-cache')
        expect(scanStatusKeyFieldLatch.supported()).toBe(true)
        expect(scanStatusSupported.value).toBe(true)
    })

    it('full refused as drift, core answers: supported, two calls, latch down, the next load sends the core only', async () => {
        const c = queryClient(validationError(), coreStatus, coreStatus)
        expect(await loadArtifactScanStatus(c, 'a1')).toEqual({ status: coreStatus, supported: true })
        expect(c.calls).toHaveLength(2)
        expect(hasKey(c.calls[0].query)).toBe(true)
        expect(c.calls[1].query).toBe(ARTIFACT_SCAN_STATUS_CORE_QUERY)
        expect(hasKey(c.calls[1].query)).toBe(false)
        expect(c.calls[1].variables).toEqual({ artifactUuid: 'a1' })
        expect(c.calls[1].fetchPolicy).toBe('no-cache')
        expect(scanStatusKeyFieldLatch.supported()).toBe(false)
        expect(scanStatusSupported.value).toBe(true)

        expect(await loadArtifactScanStatus(c, 'a1')).toEqual({ status: coreStatus, supported: true })
        expect(c.calls).toHaveLength(3)
        expect(c.calls[2].query).toBe(ARTIFACT_SCAN_STATUS_CORE_QUERY)
    })

    it('both refused as drift: unsupported, two calls, key latch still up (nothing served)', async () => {
        const c = queryClient(validationError(), validationError('artifactScanStatus'))
        expect(await loadArtifactScanStatus(c, 'a1')).toEqual({ status: null, supported: false })
        expect(c.calls).toHaveLength(2)
        expect(scanStatusSupported.value).toBe(false)
        expect(scanStatusKeyFieldLatch.supported()).toBe(true)
    })

    for (const [name, make] of [['network', networkError], ['401', unauthorized]] as const) {
        for (const before of [null, true]) {
            it(`(F-1) full refused as drift, core fails with a ${name} error: the core's error, two calls, flags unchanged from ${before}`, async () => {
                scanStatusSupported.value = before
                const coreErr = make()
                const fullErr = validationError()
                const c = queryClient(fullErr, coreErr)
                const thrown = await loadArtifactScanStatus(c, 'a1').then(() => null, (e) => e)
                expect(thrown).toBe(coreErr)
                expect(thrown).not.toBe(fullErr)
                expect(c.calls).toHaveLength(2)
                expect(scanStatusSupported.value).toBe(before)
                expect(scanStatusKeyFieldLatch.supported()).toBe(true)
            })
        }
    }

    for (const [name, make] of [['network', networkError], ['401', unauthorized]] as const) {
        it(`the full document fails with a ${name} error: rethrown, one call, both flags unchanged`, async () => {
            const e = make()
            const c = queryClient(e)
            await expect(loadArtifactScanStatus(c, 'a1')).rejects.toBe(e)
            expect(c.calls).toHaveLength(1)
            expect(scanStatusSupported.value).toBeNull()
            expect(scanStatusKeyFieldLatch.supported()).toBe(true)
        })
    }

    it('key latch already down and the core fails with a non-drift error: rethrown, one call (core), flag unchanged', async () => {
        await loadArtifactScanStatus(queryClient(validationError(), coreStatus), 'a1')
        expect(scanStatusKeyFieldLatch.supported()).toBe(false)
        expect(scanStatusSupported.value).toBe(true)
        const e = networkError()
        const c = queryClient(e)
        await expect(loadArtifactScanStatus(c, 'a1')).rejects.toBe(e)
        expect(c.calls).toHaveLength(1)
        expect(c.calls[0].query).toBe(ARTIFACT_SCAN_STATUS_CORE_QUERY)
        expect(scanStatusSupported.value).toBe(true)
    })

    it('the reset raises the key latch again', async () => {
        await loadArtifactScanStatus(queryClient(validationError(), coreStatus), 'a1')
        expect(scanStatusKeyFieldLatch.supported()).toBe(false)
        resetScanStatusSupportForTests()
        expect(scanStatusKeyFieldLatch.supported()).toBe(true)
    })
})

describe('FDAW-526 requeueArtifactScanFanOut with the key field (7d)', () => {
    it('the full mutation answers: one call, the key carried', async () => {
        const c = mutateClient(status)
        expect(await requeueArtifactScanFanOut(c, 'a1')).toBe(status)
        expect(c.calls).toHaveLength(1)
        expect(c.calls[0].mutation).toBe(REQUEUE_ARTIFACT_SCAN_FAN_OUT_MUTATION)
    })

    it('refused as drift then the core answers: the core answer, two calls, key latch down', async () => {
        const c = mutateClient(validationError(), coreStatus)
        expect(await requeueArtifactScanFanOut(c, 'a1')).toBe(coreStatus)
        expect(c.calls).toHaveLength(2)
        expect(c.calls[1].mutation).toBe(REQUEUE_ARTIFACT_SCAN_FAN_OUT_CORE_MUTATION)
        expect(c.calls[1].variables).toEqual({ artifactUuid: 'a1' })
        expect(c.calls[1].fetchPolicy).toBe('no-cache')
        expect(scanStatusKeyFieldLatch.supported()).toBe(false)
        expect(scanStatusSupported.value).toBeNull()
    })

    for (const [name, make] of [['network', networkError], ['401', unauthorized]] as const) {
        it(`(F-1) refused as drift then the core fails with a ${name} error: the core's error, two calls, latches unchanged`, async () => {
            scanStatusSupported.value = true
            const coreErr = make()
            const c = mutateClient(validationError(), coreErr)
            await expect(requeueArtifactScanFanOut(c, 'a1')).rejects.toBe(coreErr)
            expect(c.calls).toHaveLength(2)
            expect(scanStatusKeyFieldLatch.supported()).toBe(true)
            expect(scanStatusSupported.value).toBe(true)
        })
    }

    it('a non-drift error of the full mutation: rethrown, one call', async () => {
        const e = unauthorized()
        const c = mutateClient(e)
        await expect(requeueArtifactScanFanOut(c, 'a1')).rejects.toBe(e)
        expect(c.calls).toHaveLength(1)
        expect(scanStatusKeyFieldLatch.supported()).toBe(true)
        expect(scanStatusSupported.value).toBeNull()
    })
})
