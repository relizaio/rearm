import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

// NodeTypes of @vue/compiler-core, which compiler-sfc does not re-export.
const ELEMENT = 1
const DIRECTIVE = 7
const ATTRIBUTE = 6

/**
 * FDAW-540 architecture test 6 (source read; ReleaseView is never mounted in tests): the page reads once
 * whether the org's SBOMs wait for BEAR that is not set up, the artifact pill and the three release-badge calls
 * use it, and an alert above the Artifacts table says it, with a link to the integrations for org admins.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const ast: any = descriptor.template?.ast

function fn (name: string): string {
    return script.match(new RegExp(`(async )?function ${name} \\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

/** A top-level block, from its opening to the first line that closes it at column 0. */
function body (opening: string): string {
    const at = script.indexOf(opening)
    if (at < 0) return ''
    const end = script.slice(at).search(/\n\}\)?\n/)
    return end < 0 ? '' : script.slice(at, at + end + 3)
}

/** Every element the predicate accepts, with its ancestors (root first). */
function find (pred: (n: any) => boolean, root: any = ast): any[][] {
    const out: any[][] = []
    const walk = (node: any, ancestors: any[]): void => {
        if (node.type === ELEMENT && pred(node)) out.push([...ancestors, node])
        for (const child of node.children || []) walk(child, node.type === ELEMENT ? [...ancestors, node] : ancestors)
    }
    walk(root, [])
    return out
}
const directive = (n: any, name: string, arg?: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === DIRECTIVE && p.name === name && (arg === undefined || p.arg?.content === arg))?.exp?.content
const hasDirective = (n: any, name: string): boolean => (n.props || []).some((p: any) => p.type === DIRECTIVE && p.name === name)
const attribute = (n: any, name: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === ATTRIBUTE && p.name === name)?.value?.content

describe('ReleaseView says when a scan waits for BEAR that is not set up (FDAW-540)', () => {
    it('(a) loadBearHold reads the loader into bearHold, started unawaited after loadDtrackConfigured', () => {
        const load = fn('loadBearHold')
        expect(load).not.toBe('')
        expect(load).toContain('loadEnrichmentWaitsForBear(')
        expect(load).toContain('bearHold.value =')
        const mount = body('onMounted(async () => {')
        expect(mount).not.toBe('')
        const dtrack = mount.indexOf('await loadDtrackConfigured()')
        const bear = mount.indexOf('void loadBearHold()')
        const done = mount.indexOf('isLoading.value = false')
        expect(dtrack).toBeGreaterThan(-1)
        expect(bear).toBeGreaterThan(dtrack)
        expect(done).toBeGreaterThan(bear)
        expect(mount).not.toContain('await loadBearHold()')
    })

    it('(b) the artifact pill reads Waiting for BEAR when told so, and keeps its labels', () => {
        const pill = fn('renderEnrichmentPill')
        expect(pill).not.toBe('')
        // FDAW-583 (H-6): the one rule, waitsForBear, decides the pill too
        expect(pill).toContain('waitsForBear([row], bearHold.value)')
        expect(pill).not.toContain('bearHold.value === true')
        for (const s of ['BEAR_HOLD_LABEL', 'BEAR_HOLD_TITLE',
            "'data-testid': 'artifact-enrichment-waits-for-bear'", "'Enriching…'", "'Enriched'", "'Enrichment failed'", "'Enrichment skipped'"]) {
            expect(pill, s).toContain(s)
        }
    })

    it('(c) the three release-badge calls pass bearHold', () => {
        expect(count(script, 'getReleaseScanStatus(')).toBe(3)
        expect(count(script, 'getReleaseScanStatus(updatedRelease.value, dtrackConfigured.value, dtrackKeyState.value, bearHold.value)')).toBe(1)
        expect(count(script, 'getReleaseScanStatus(child, dtrackConfigured.value, dtrackKeyState.value, bearHold.value)')).toBe(2)
    })

    it('(d) one alert inside the Artifacts container, before its table, with the admin link and a v-else', () => {
        const alerts = find((n) => n.tag === 'n-alert' && attribute(n, 'data-testid') === 'release-waits-for-bear')
        expect(alerts).toHaveLength(1)
        const path = alerts[0]
        const alert = path[path.length - 1]
        expect(directive(alert, 'if')).toBe('showBearHold')
        const container = path[path.length - 2]
        expect(container.tag).toBe('div')
        expect(directive(container, 'if')).toBe('!isDocumentRound')
        const siblings = container.children.filter((c: any) => c.type === ELEMENT)
        const at = siblings.indexOf(alert)
        expect(siblings[at - 1].tag).toBe('h3')
        expect(siblings[at + 1].tag).toBe('n-data-table')
        expect(directive(siblings[at + 1], 'bind', 'data')).toBe('artifacts')
        const inner = alert.children.filter((c: any) => c.type === ELEMENT)
        const links = inner.filter((c: any) => c.tag === 'router-link')
        expect(links).toHaveLength(1)
        expect(directive(links[0], 'if')).toBe('isOrgAdmin')
        const to = directive(links[0], 'bind', 'to') || ''
        expect(to).toContain("name: 'OrgSettings'")
        expect(to).toContain("tab: 'integrations'")
        const after = inner[inner.indexOf(links[0]) + 1]
        expect(after && hasDirective(after, 'else')).toBe(true)
        expect(source).not.toMatch(/release-waits-for-bear[^>]*v-html/)
    })

    it('(e) showBearHold is computed over the badge artifact set', () => {
        expect(script.replace(/\s+/g, ' ')).toContain(
            'const showBearHold = computed(() => waitsForBear(collectArtifactsForStatus(updatedRelease.value), bearHold.value))')
    })
})
