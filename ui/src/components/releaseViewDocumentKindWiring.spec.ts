import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for a release of a DOCUMENT component in ReleaseView (TPF-308, S9, S10, S17, S18): its own BOM
 * files are never submitted for a scan, so the artifact tables say "Not scanned" in place of the Dependency-Track
 * pill, offer neither the scan explainer nor Reconcile, and the status poll does not wait on such a file.
 * ReleaseView is never mounted in tests, so this reads the source (comments stripped, functions sliced by name),
 * the releaseViewScanStatusWiring.spec.ts idiom; the rule itself (ownFileNotScanned) runs in releaseScanStatus.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const ast: any = descriptor.template!.ast

// NodeTypes of @vue/compiler-core, which compiler-sfc does not re-export.
const ELEMENT = 1
const TEXT = 2

function elements (tag: string): any[] {
    const found: any[] = []
    const walk = (node: any): void => {
        if (node.type === ELEMENT && node.tag === tag) found.push(node)
        for (const child of node.children || []) walk(child)
    }
    walk(ast)
    return found
}

function textOf (node: any): string {
    if (node.type === TEXT) return node.content
    return (node.children || []).filter((c: any) => c.type === TEXT || (c.type === ELEMENT && c.tag !== 'template'))
        .map(textOf).join('')
}

function fn (name: string): string {
    return script.match(new RegExp(`(async )?function ${name} \\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

/** The script text from a start marker to the first end marker after it. */
function slice (from: string, to: string): string {
    const i = script.indexOf(from)
    expect(i, from).toBeGreaterThanOrEqual(0)
    const j = script.indexOf(to, i + from.length)
    expect(j, to).toBeGreaterThan(i)
    return script.slice(i, j + to.length)
}

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

function importLine (module: string): string {
    return script.split('\n').find((l) => l.includes(`from '${module}'`)) || ''
}

describe('ReleaseView for a release of a DOCUMENT component (TPF-308)', () => {
    // T-2616
    it('the Status column draws Not scanned in place of the Dependency-Track pill for a marked row, and the enrichment pill always', () => {
        const column = fn('renderArtifactStatusColumn')
        expect(column).not.toBe('')
        const branch = column.indexOf('if (row.fileNotScanned) {')
        expect(branch).toBeGreaterThan(-1)
        const elseAt = column.indexOf('} else {', branch)
        expect(elseAt).toBeGreaterThan(branch)
        const marked = column.slice(branch, elseAt)
        const other = column.slice(elseAt, column.indexOf('}', elseAt + '} else {'.length) + 1)
        expect(marked).toContain("'data-testid': 'artifact-not-scanned'")
        expect(marked).toContain("'Not scanned'")
        expect(marked).toContain("title: 'Files of a document component are not scanned'")
        expect(marked).not.toContain('renderDtrackPill')
        expect(other).toContain('renderDtrackPill(row)')
        expect(count(column, 'renderDtrackPill(')).toBe(1)
        // the enrichment pill is pushed before the branch, so both kinds of row get it
        const enrichment = column.indexOf('pills.push(renderEnrichmentPill(row))')
        expect(enrichment).toBeGreaterThan(-1)
        expect(enrichment).toBeLessThan(branch)
        expect(fn('renderDtrackPill')).not.toContain('fileNotScanned')
    })

    it('every artifact row is marked where it is built, by its own release component', () => {
        const own = slice('const artifacts: ComputedRef<any> = computed(', '\n})')
        expect(own).toContain('ownFileNotScanned(ad, updatedRelease.value.componentDetails)')
        expect(own).toMatch(/ad\.fileNotScanned = ownFileNotScanned\(ad, updatedRelease\.value\.componentDetails\)/)
        const child = slice('const collectArtifactsFromRelease = ', 'return artifacts')
        expect(child).toMatch(/ad\.fileNotScanned = ownFileNotScanned\(ad, release\.componentDetails\)/)
        expect(child.indexOf('ownFileNotScanned(')).toBeGreaterThan(child.lastIndexOf('artifacts.push'))
    })

    // T-2617
    it('Reconcile is not drawn for a release of a component that holds documents', () => {
        const reconcile = elements('n-button').filter((n: any) => textOf(n).trim() === 'Reconcile')
        expect(reconcile).toHaveLength(1)
        const attrs: string[] = (reconcile[0].props || []).map((p: any) => p.loc.source)
        expect(attrs).toContain('v-if="isWritable && !holdsDocuments(updatedRelease.componentDetails)"')
        expect(importLine('@/utils/agentDocumentsView')).toMatch(/\bholdsDocuments\b/)
    })

    // T-2620
    it('the scan explainer is not offered on a marked row; Score stays', () => {
        const helper = fn('renderArtifactActionIcons')
        expect(helper).not.toBe('')
        const condition = 'if (scanStatusSupported.value !== false && !row.fileNotScanned) {'
        const at = helper.indexOf(condition)
        expect(at).toBeGreaterThan(-1)
        const block = helper.slice(at, helper.indexOf('\n        }', at))
        expect(block).toContain("'data-testid': 'artifact-scan-status'")
        const score = helper.indexOf("'data-testid': 'artifact-sbom-score'")
        expect(score).toBeGreaterThan(-1)
        expect(score).toBeLessThan(at)
        expect(count(script, "'artifact-scan-status'")).toBe(1)
    })

    // T-2621
    it('the status poll does not wait on a marked file, and still waits on its enrichment', () => {
        const poll = fn('hasPendingStatuses')
        const dtrackArm = poll.split('\n').find((l) => l.includes("a.type === 'BOM' && dtrackConfigured.value")) || ''
        expect(dtrackArm).toContain('!ownFileNotScanned(a, release.value?.componentDetails)')
        expect(dtrackArm).toContain('!a.metrics?.notScannable')
        const enrichment = poll.indexOf("if (a.enrichmentStatus === 'PENDING') return true")
        expect(enrichment).toBeGreaterThan(-1)
        expect(enrichment).toBeLessThan(poll.indexOf("a.type === 'BOM' && dtrackConfigured.value"))
        expect(poll.split('\n').find((l) => l.includes("a.enrichmentStatus === 'PENDING'"))).not.toContain('ownFileNotScanned')
        expect(importLine('@/utils/releaseScanStatus')).toMatch(/\bownFileNotScanned\b/)
    })
})
