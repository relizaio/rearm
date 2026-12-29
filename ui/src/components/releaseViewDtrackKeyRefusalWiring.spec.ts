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
    it('queries dependencyTrackKeyState selecting scanMessage, network-only, after the integration list says DEPENDENCYTRACK', () => {
        const load = fn('loadDtrackKeyState')
        expect(load).not.toBe('')
        expect(load).toMatch(/dependencyTrackKeyState\(org: \$org\) \{ rejected httpStatus rejectedAt during message scanMessage \}/)
        expect(load).toContain("fetchPolicy: 'network-only'")
        expect(load).toContain('dtrackKeyState.value = resp.data?.dependencyTrackKeyState ?? null')
        expect(load).toContain('dtrackKeyState.value = null')
        expect(load).toContain('console.error(')
        const configured = fn('loadDtrackConfigured')
        expect(configured.indexOf('if (dtrackConfigured.value) await loadDtrackKeyState(orgUuid)'))
            .toBeGreaterThan(configured.indexOf("dtrackConfigured.value = list.includes('DEPENDENCYTRACK')"))
    })

    it('the pill reads Scan blocked in the Scanning and the Scan pending branches only, and keeps its labels', () => {
        const pill = fn('renderDtrackPill')
        expect(pill).not.toBe('')
        expect(pill).toContain('const blocked = scanBlockedText(dtrackKeyState.value)')
        expect(count(pill, "'Scan blocked'")).toBe(2)
        expect(count(pill, "'data-testid': 'artifact-dtrack-key-refused'")).toBe(2)
        for (const label of ["'Scan pending'", "'Scanning", "'Scan done'", "'Scan failed'", "'Release rejected'", "'DTrack: not configured'", "'No scannable components'"]) {
            expect(pill, label).toContain(label)
        }
        // both blocked returns sit after Scan done and the not-scannable marker, and the second after Release rejected
        const firstBlocked = pill.indexOf("'Scan blocked'")
        const lastBlocked = pill.lastIndexOf("'Scan blocked'")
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

    it('imports the helper and the type from dtrackKeyState', () => {
        expect(script).toContain("import { scanBlockedText, type DtrackKeyState } from '@/utils/dtrackKeyState'")
    })
})
