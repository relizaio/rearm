import { describe, it, expect, vi } from 'vitest'

// releaseScanStatus imports the graphql client, which boots keycloak at module load: mock it out.
vi.mock('./graphql', () => ({ default: { query: vi.fn() } }))

import { getReleaseScanStatus } from './releaseScanStatus'
import { SCAN_BLOCKED_LABEL, type DtrackKeyState } from './dtrackKeyState'

/** FDAW-526 architecture test 9: the release badge reads Scan blocked while a key refusal is stored. */
const OWN = 'aaaaaaaa-0000-0000-0000-000000000001'
const SCAN_MESSAGE = 'Dependency-Track refused this organization\'s API key (HTTP 403, during submit) at 2026-12-25T15:30:00Z: ...'
const refusedKey: DtrackKeyState = {
    rejected: true, httpStatus: 403, rejectedAt: '2026-12-25T15:30:00Z', during: 'SUBMIT', message: 'card', scanMessage: SCAN_MESSAGE
}
const notRefused: DtrackKeyState = { rejected: false, httpStatus: null, rejectedAt: null, during: null, message: null, scanMessage: null }

function release (arts: any[], extra: any = {}) {
    return {
        componentDetails: { uuid: OWN },
        metrics: {},
        sourceCodeEntryDetails: { artifactDetails: arts },
        variantDetails: [],
        ...extra
    }
}
const pendingBom = { type: 'BOM', componentUuid: OWN, metrics: {} }
const scannedBom = { type: 'BOM', componentUuid: OWN, metrics: { firstScanned: '2026-12-20T00:00:00Z' } }

describe('getReleaseScanStatus with a refused Dependency-Track key (FDAW-526)', () => {
    it('DTrack pending reads Scan blocked with the scanMessage, same kind', () => {
        const r = release([pendingBom])
        expect(getReleaseScanStatus(r, true).kind).toBe('dtrack-pending')
        expect(getReleaseScanStatus(r, true)).not.toHaveProperty('blocked')
        expect(getReleaseScanStatus(r, true, refusedKey)).toEqual({ kind: 'dtrack-pending', label: SCAN_BLOCKED_LABEL, title: SCAN_MESSAGE, blocked: true })
    })

    it('Scan pending reads Scan blocked with the scanMessage, same kind', () => {
        const r = release([scannedBom])
        expect(getReleaseScanStatus(r, true).kind).toBe('scan-pending')
        expect(getReleaseScanStatus(r, true)).not.toHaveProperty('blocked')
        expect(getReleaseScanStatus(r, true, refusedKey)).toEqual({ kind: 'scan-pending', label: SCAN_BLOCKED_LABEL, title: SCAN_MESSAGE, blocked: true })
    })

    it('a REJECTED release keeps its rejected status', () => {
        for (const arts of [[pendingBom], [scannedBom]]) {
            const r = release(arts, { lifecycle: 'REJECTED' })
            expect(getReleaseScanStatus(r, true, refusedKey)).toEqual(getReleaseScanStatus(r, true))
            expect(getReleaseScanStatus(r, true, refusedKey).label).not.toBe(SCAN_BLOCKED_LABEL)
            expect(getReleaseScanStatus(r, true, refusedKey)).not.toHaveProperty('blocked')
        }
    })

    it('a ready release stays ready', () => {
        const r = release([scannedBom], { metrics: { firstScanned: '2026-12-20T00:00:00Z' } })
        expect(getReleaseScanStatus(r, true, refusedKey)).toEqual({ kind: 'ready', label: '', title: '' })
    })

    it('a key not refused, a null key and no third argument answer exactly as today', () => {
        for (const r of [release([pendingBom]), release([scannedBom]), release([scannedBom], { lifecycle: 'REJECTED' }),
            release([scannedBom], { metrics: { firstScanned: '2026-12-20T00:00:00Z' } })]) {
            for (const configured of [true, false]) {
                const today = getReleaseScanStatus(r, configured)
                expect(today).not.toHaveProperty('blocked')
                expect(getReleaseScanStatus(r, configured, notRefused)).toEqual(today)
                expect(getReleaseScanStatus(r, configured, null)).toEqual(today)
                expect(getReleaseScanStatus(r, configured, undefined)).toEqual(today)
            }
        }
    })
})
