import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the posture circles of the instance view's release tables (TPF-297). InstanceView
 * is never mounted in tests, so this reads its source (comments stripped), the releaseViewScanState.spec.ts
 * idiom; the behaviour runs in the util specs (releaseScanCells, instanceReleasePosture) and in
 * ReleaseFindingsModal.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const template = descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

function importLine (module: string): string {
    return script.split('\n').find((l) => l.includes(`from '${module}'`)) || ''
}

function fn (name: string): string {
    return script.match(new RegExp(`(async )?function ${name}\\s*\\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

/** The text of a top-level array literal `const <name>: any[] = [ ... ]`. */
function arrayLiteral (name: string): string {
    return script.match(new RegExp(`const ${name}: any\\[\\] = \\[[\\s\\S]*?\\n\\]`))?.[0] || ''
}

/** The column keys of an array of column objects, in order (top-level objects only). */
function columnKeys (array: string): string[] {
    return [...array.matchAll(/^ {8}key: '([^']+)'/gm)].map((m) => m[1])
}

/** The text of one column object, from its key to the next column's key. */
function column (array: string, key: string): string {
    const start = array.indexOf(`key: '${key}'`)
    if (start < 0) return ''
    const next = array.slice(start + 1).search(/\n {8}key: '/)
    return next < 0 ? array.slice(start) : array.slice(start, start + 1 + next)
}

describe('InstanceView draws the posture circles with the shared helpers (TPF-297)', () => {
    it('T-1918 imports the shared helpers and keeps no copy of the scan logic', () => {
        expect(importLine('@/utils/releaseScanStatus')).toMatch(/\bgetReleaseScanStatus\b/)
        expect(importLine('@/utils/releaseScanStatus')).toMatch(/\bisDtrackConfiguredForOrg\b/)
        expect(importLine('@/utils/releaseScanCells')).toMatch(/\brenderVulnerabilityCells\b/)
        expect(importLine('@/utils/releaseScanCells')).toMatch(/\brenderViolationCells\b/)
        const posture = importLine('@/utils/instanceReleasePosture')
        for (const helper of ['matchedReleaseUuid', 'shownTargetReleaseUuid', 'productReleaseRefs', 'renderProductReleasePosture', 'renderVersionWithPosture']) {
            expect(posture).toMatch(new RegExp(`\\b${helper}\\b`))
        }
        expect(importLine('@/components/ReleaseFindingsModal.vue')).toMatch(/^import ReleaseFindingsModal /)
        for (const token of ['firstScanned', 'lastScanned', 'enrichmentStatus', 'policyViolations', 'ReleaseVulnerabilityService', "class: 'circle'"]) {
            expect(script).not.toContain(token)
        }
    })

    it('T-1919 one findings dialog, opened by the one click handler', () => {
        expect(count(template, '<release-findings-modal')).toBe(1)
        const tag = template.slice(template.indexOf('<release-findings-modal'))
        const element = tag.slice(0, tag.indexOf('>') + 1)
        expect(element).toContain('ref="findingsModal"')
        expect(element).toMatch(/:org-uuid="[^"]+"/)
        expect(fn('openReleaseFindings')).toContain('findingsModal.value?.open(')
    })

    it('T-1920 the posture columns sit after Namespace and State; the unmatched images table has none', () => {
        expect(columnKeys(arrayLiteral('deployedReleaseFeilds'))).toEqual(['component', 'version', 'namespace', 'state', 'vulnerabilities', 'violations', 'deliverable'])
        expect(columnKeys(arrayLiteral('targetReleaseFeilds'))).toEqual(['component', 'version', 'namespace', 'vulnerabilities', 'violations', 'deliverable', 'controls'])
        const unmatched = columnKeys(arrayLiteral('unmatchedImageFields'))
        expect(unmatched.length).toBeGreaterThan(0)
        expect(unmatched).not.toContain('vulnerabilities')
        expect(unmatched).not.toContain('violations')
        expect(script).toContain('targetReleaseFeilds.splice(2,1)')
        expect(script).toContain('deployedReleaseFeilds.splice(2,1)')
    })

    it('T-1921 the cells pass the row release, the Dependency-Track flag and the one click handler', () => {
        for (const array of ['targetReleaseFeilds', 'deployedReleaseFeilds']) {
            const text = arrayLiteral(array)
            const vulnerabilities = column(text, 'vulnerabilities')
            const violations = column(text, 'violations')
            expect(vulnerabilities).toContain('renderVulnerabilityCells(row.release, getReleaseScanStatus(row.release, dtrackConfigured.value), openReleaseFindings)')
            expect(violations).toContain('renderViolationCells(row.release, getReleaseScanStatus(row.release, dtrackConfigured.value), openReleaseFindings)')
        }
        const products = arrayLiteral('matchedProductFields')
        const actual = column(products, 'actual')
        expect(actual).toContain('matchedReleaseUuid(row)')
        expect(count(actual, 'renderVersionWithPosture(')).toBe(1)
        expect(actual).toContain('dtrackConfigured.value, openReleaseFindings')
        const targetStart = script.indexOf("matchedProductFields.push({\n    key: 'target'")
        expect(targetStart).toBeGreaterThan(-1)
        const target = script.slice(targetStart, script.indexOf('\n})', targetStart))
        expect(target).toContain('shownTargetReleaseUuid(row)')
        expect(count(target, 'renderVersionWithPosture(')).toBe(1)
        expect(target).toContain('dtrackConfigured.value, openReleaseFindings')
    })

    it('T-1922 the product releases load with the Instance tab, never on a cluster; the row lists stay two', () => {
        const lazy = fn('lazyLoadTab')
        expect(lazy).toMatch(/t === 'instance' && !isCluster\.value/)
        expect(lazy).toContain("ensureReleaseDetails('productReleases')")
        expect(script).toMatch(/const RELEASE_LIST_PARTS: ReleaseListPart\[\] = \['releases', 'targetReleases'\]/)
    })
})
