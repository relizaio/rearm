// @vitest-environment happy-dom
//
// FDAW-526 architecture test 8: the scan status panel names a stored Dependency-Track key refusal above the
// state line, and shows nothing for it when the answer carries none (null, or absent as a core answer).
import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

vi.mock('@/utils/commonFunctions', () => ({
    default: {
        extractGraphQLErrorMessage: (e: any) => e?.message || 'Unknown error',
        parseGraphQLError: (s: string) => s
    }
}))

import ArtifactScanStatusPanel from './ArtifactScanStatusPanel.vue'
import type { ArtifactScanStatus, ScanStatusLoadResult } from '@/utils/artifactScanStatus'

const UUID = '0d0e0f00-1111-4222-8333-444455556666'
const SCAN_MESSAGE = 'Dependency-Track refused this organization\'s API key (HTTP 401, during submit) at 2026-12-25T15:30:00Z, so ReARM cannot submit SBOMs or read scan results and scans stay pending. Fix: an organization admin deletes the Dependency-Track integration (Organization settings, Integrations) and adds it again with a valid key.'

const core: ArtifactScanStatus = {
    artifactUuid: UUID, type: 'BOM', state: 'WAITING_FOR_FAN_OUT', mapped: true,
    canonicalArtifactUuid: 'c0ffee00-aaaa-4bbb-8ccc-ddddeeeeffff', mappedAt: '2026-10-28T09:00:00Z',
    firstScanned: null, lastScanned: null, fanOutAt: null, fanOutRequeuedAt: null,
    newestIngestedBucketUpdate: '2026-10-29T09:00:00Z', ingestedBucketCount: 1, enrichmentGated: null,
    inCandidateSet: true, candidateRule: 'never fanned out', matchableComponentCount: 2, rootComponentCount: 0,
    terminalComponentCount: 0, unmatchableComponentCount: 0, noMatchableComponentsReason: null, blockerTotal: 0,
    blockersTruncated: false, blockers: []
}
const refused: ArtifactScanStatus = {
    ...core,
    dependencyTrackKey: {
        rejected: true, httpStatus: 401, rejectedAt: '2026-12-25T15:30:00Z', during: 'submit',
        message: 'card text', scanMessage: SCAN_MESSAGE
    }
}

const served = (status: ArtifactScanStatus | null) => vi.fn(async (): Promise<ScanStatusLoadResult> => ({ status, supported: true }))

async function mountPanel (status: ArtifactScanStatus) {
    const w = mount(ArtifactScanStatusPanel, { props: { artifactUuid: UUID, load: served(status), notify: vi.fn() }, attachTo: document.body })
    await flushPromises()
    return w
}

const tid = (id: string) => `[data-testid="artifact-scan-status-${id}"]`

afterEach(() => {
    vi.restoreAllMocks()
    document.body.innerHTML = ''
})

describe('ArtifactScanStatusPanel names a refused key (FDAW-526)', () => {
    it('renders the scanMessage before the state line', async () => {
        const w = await mountPanel(refused)
        const alert = w.find(tid('key-refused'))
        expect(alert.exists()).toBe(true)
        expect(alert.text()).toBe(SCAN_MESSAGE)
        const html = w.html()
        expect(html.indexOf('artifact-scan-status-key-refused')).toBeLessThan(html.indexOf('artifact-scan-status-state'))
        expect(w.find(tid('state')).exists()).toBe(true)
    })

    it('renders nothing for it when the key is null, not refused, or absent (a core answer)', async () => {
        for (const s of [{ ...core, dependencyTrackKey: null }, core,
            { ...core, dependencyTrackKey: { rejected: false, httpStatus: null, rejectedAt: null, during: null, message: null, scanMessage: null } }]) {
            const w = await mountPanel(s)
            expect(w.find(tid('state')).exists()).toBe(true)
            expect(w.find(tid('key-refused')).exists()).toBe(false)
            w.unmount()
        }
    })
})
