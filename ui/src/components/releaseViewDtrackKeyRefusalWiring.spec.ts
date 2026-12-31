import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * FDAW-526 architecture test 10 (source read; ReleaseView is never mounted in tests): the page reads the org's
 * stored Dependency-Track key state once with the integration list, the artifact pill's Scanning and Scan
 * pending branches read Scan blocked while it reports a refusal, and the three release-badge calls pass it.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')

function fn (name: string): string {
    return script.match(new RegExp(`(async )?function ${name} \\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

describe('ReleaseView names a refused Dependency-Track key (FDAW-526)', () => {
    it('reads the key state through the shared loader, network-only, after the integration list says DEPENDENCYTRACK', () => {
        const load = fn('loadDtrackKeyState')
        expect(load).not.toBe('')
        // FDAW-583 (R-4): fetchDtrackKeyState selects scanMessage and answers null on a failed read
        expect(load).toContain("dtrackKeyState.value = await fetchDtrackKeyState(orgUuid, 'network-only')")
        expect(script).not.toContain('query dependencyTrackKeyState')
        const configured = fn('loadDtrackConfigured')
        expect(configured.indexOf('if (dtrackConfigured.value) await loadDtrackKeyState(orgUuid)'))
            .toBeGreaterThan(configured.indexOf("dtrackConfigured.value = list.includes('DEPENDENCYTRACK')"))
    })

    it('the pill reads Scan blocked in the Scanning and the Scan pending branches only, and keeps its labels', () => {
        const pill = fn('renderDtrackPill')
        expect(pill).not.toBe('')
        expect(pill).toContain('const blocked = scanBlockedText(dtrackKeyState.value)')
        expect(count(pill, 'SCAN_BLOCKED_LABEL')).toBe(2)
        expect(source).not.toContain("'Scan blocked'")
        expect(count(pill, "'data-testid': 'artifact-dtrack-key-refused'")).toBe(2)
        for (const label of ["'Scan pending'", "'Scanning", "'Scan done'", "'Scan failed'", "'Release rejected'", "'DTrack: not configured'", "'No scannable components'"]) {
            expect(pill, label).toContain(label)
        }
        // both blocked returns sit after Scan done and the not-scannable marker, and the second after Release rejected
        const firstBlocked = pill.indexOf('SCAN_BLOCKED_LABEL')
        const lastBlocked = pill.lastIndexOf('SCAN_BLOCKED_LABEL')
        expect(firstBlocked).toBeGreaterThan(pill.indexOf("'Scan done'"))
        expect(firstBlocked).toBeGreaterThan(pill.indexOf('if (m.dependencyTrackFullUri)'))
        expect(firstBlocked).toBeLessThan(pill.indexOf("'Scanning"))
        expect(lastBlocked).toBeGreaterThan(pill.indexOf("'Release rejected'"))
        expect(lastBlocked).toBeLessThan(pill.indexOf("'Scan pending'"))
    })

    it('the three release-badge calls pass the key state', () => {
        expect(count(script, 'getReleaseScanStatus(')).toBe(3)
        expect(count(script, 'getReleaseScanStatus(updatedRelease.value, dtrackConfigured.value, dtrackKeyState.value, bearHold.value)')).toBe(1)
        expect(count(script, 'getReleaseScanStatus(child, dtrackConfigured.value, dtrackKeyState.value, bearHold.value)')).toBe(2)
    })

    it('imports the helper, the label and the type from dtrackKeyState, and the loader', () => {
        expect(script).toContain("import { scanBlockedText, SCAN_BLOCKED_LABEL, type DtrackKeyState } from '@/utils/dtrackKeyState'")
        expect(script).toContain("import { fetchDtrackKeyState } from '@/utils/dtrackKeyStateQuery'")
    })
})
