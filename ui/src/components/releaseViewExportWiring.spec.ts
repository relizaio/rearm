import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

// NodeTypes of @vue/compiler-core, which compiler-sfc does not re-export.
const ELEMENT = 1
const TEXT = 2
const INTERPOLATION = 5
const ATTRIBUTE = 6
const DIRECTIVE = 7

/**
 * The "Include support metadata" switch of the Export Release BOM dialog (SCORE-21, SCORE-12
 * ADR-2, tests T-15, T-19, T-20): shown whenever the server offers the option, disabled with a
 * hint unless the RELEASE organization's export state is ENABLED (round 2 ADR-11), absent with
 * the older-server hint when the server does not offer it. ReleaseView is never mounted in tests,
 * so the template is parsed and walked and the script read for its wiring; the gate, the hint
 * texts and the load on open are RUN in utils/useExportSupportSwitch.spec.ts, and what a
 * disabled switch sends is supportMetadataArg's, run in exportMetadataFallback.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const ast: any = parseSfc(source).descriptor.template?.ast

const OLDER_SERVER = 'This server does not offer the support-metadata disclosure yet'
/** TPF-219: the promise the older-server hint made before; none of it may come back. */
const OLD_PROMISE = ['next sync', 'gains it', 'CE installation']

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
const attribute = (n: any, name: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === ATTRIBUTE && p.name === name)?.value?.content
/** The expressions interpolated directly in the element ({{ x }}). */
const interpolations = (n: any): string[] => (n.children || []).filter((c: any) => c.type === INTERPOLATION)
    .map((c: any) => c.content?.content?.trim())
/** The element's own text, not its descendants'. */
const text = (n: any): string => (n.children || []).filter((c: any) => c.type === TEXT).map((c: any) => c.content)
    .join(' ').replace(/\s+/g, ' ').trim()
const ifs = (path: any[]): string[] => path.flatMap((n: any) => directive(n, 'if') ?? [])

const supportSwitch = find((n) => n.tag === 'n-switch' && directive(n, 'model', 'value') === 'includeSupportMetadata')
const hint = find((n) => n.tag === 'div' && attribute(n, 'data-testid') === 'export-support-hint')
/** The source of one top-level script statement, from its opening line to the next blank line. */
const definition = (opening: string): string => {
    const at = code.indexOf(opening)
    if (at < 0) return ''
    const end = code.indexOf('\n\n', at)
    return code.slice(at, end < 0 ? undefined : end)
}
const openExportModal = (): string => code.match(/function openExportModal \(\) \{[\s\S]*?\n\}/)?.[0] || ''
const olderServer = find((n) => n.tag === 'div' && text(n).includes(OLDER_SERVER))

describe('ReleaseView export dialog: the support metadata switch', () => {
    it('shows the switch whenever the server offers the option, not only when the org setting is on', () => {
        expect(supportSwitch).toHaveLength(1)
        expect(ifs(supportSwitch[0])).toContain('orgSupportInjectionSupported')
        expect(ifs(supportSwitch[0]).join(' ')).not.toMatch(/orgSupportInjectionEnabled/)
    })

    it('disables it when the org setting is off, and gives it a test id', () => {
        const node = supportSwitch[0][supportSwitch[0].length - 1]
        expect(directive(node, 'bind', 'disabled')).toBe('!orgSupportInjectionEnabled')
        expect(attribute(node, 'data-testid')).toBe('export-include-support-metadata')
    })

    it('renders one hint under it, whose text and presence are the export state\'s (T-19)', () => {
        expect(hint).toHaveLength(1)
        const node = hint[0][hint[0].length - 1]
        expect(directive(node, 'if')).toBe('exportSupportHint')
        expect(interpolations(node)).toEqual(['exportSupportHint'])
        expect(text(node)).toBe('')
        expect(definition('const exportSupportHint')).toMatch(/= exportSupportSwitch\.hint$/)
        // No second hint carries a state's text of its own beside the bound one.
        for (const literal of ['Support data is not included', 'Checking whether this organization', 'could not determine whether']) {
            expect(find((n) => text(n).includes(literal))).toHaveLength(0)
        }
    })

    // T-463 (TPF-219): the server is older than the option; no edition is named and no sync promised.
    it('keeps the older-server hint for a server that does not offer the option, exclusive with the org hint', () => {
        expect(olderServer).toHaveLength(1)
        const node = olderServer[0][olderServer[0].length - 1]
        expect(directive(node, 'if')).toBe('!orgSupportInjectionSupported')
        expect(text(node)).toBe(OLDER_SERVER + ', so that option is not shown.'
            + ' The server runs an older version of ReARM, from before this feature. Updating the server adds it.')
        for (const old of OLD_PROMISE) expect(text(node)).not.toContain(old)
        // Both hints and the switch share one parent and its other conditions, so the two v-if
        // expressions alone decide which shows: supported && !enabled vs !supported.
        expect(hint[0][hint[0].length - 2]).toBe(olderServer[0][olderServer[0].length - 2])
        expect(ifs(hint[0].slice(0, -1))).toEqual(ifs(olderServer[0].slice(0, -1)))
    })

    // supportMetadataArg(false, x) is null, so a disabled switch sends the organization default
    // whatever it shows (run in exportMetadataFallback.spec.ts, the support-metadata argument).
    it('sends the switch through supportMetadataArg, gated on the release organization\'s export state', () => {
        const call = code.match(/includeSupportMetadata: supportMetadataArg\(\s*orgSupportInjectionEnabled\.value, includeSupportMetadata\.value\)/)
        expect(call).not.toBeNull()
    })

    it('never reads the gate from the organization selected in the header (T-15, run 1 T-1)', () => {
        const gate = definition('const orgSupportInjectionEnabled')
        expect(gate).toMatch(/= exportSupportSwitch\.offered$/)
        expect(gate).not.toMatch(/myorg/)
        expect(code).not.toMatch(/supportInjectionFromSettings/)
        // The switch's source is the release-scoped coverage, loaded for the release's own org.
        const wiring = definition('const exportSupportSwitch = useExportSupportSwitch(')
        expect(wiring).not.toMatch(/myorg/)
        expect(wiring).toMatch(/supported: \(\): boolean => orgSupportInjectionSupported\.value,/)
        expect(wiring).toMatch(/coverage: \(\) => sbomCoverage\.value,/)
        expect(wiring).toMatch(/loading: \(\): boolean => sbomCoverageLoading\.value,/)
        expect(wiring).toMatch(/load: \(\): Promise<void> => loadSbomCoverage\(\)/)
        expect(definition('async function loadSbomCoverage')).toMatch(
            /sbomCoverageState\.load\(\s*updatedRelease\.value\?\.orgDetails\?\.uuid, updatedRelease\.value\?\.uuid\)/)
    })

    it('resets the switch to off when the dialog opens', () => {
        expect(openExportModal()).toMatch(/includeSupportMetadata\.value = false/)
    })

    it('asks for the release organization\'s export state before the dialog shows, without waiting (T-20)', () => {
        const open = openExportModal()
        const load = open.indexOf('\n    exportSupportSwitch.loadIfUnknown()\n')
        expect(load).toBeGreaterThan(-1)
        expect(load).toBeLessThan(open.indexOf('showExportSBOMModal.value = true'))
        expect(open).not.toMatch(/await/)
    })
})

/**
 * T-26 (SCORE-35, design 3.5): one status line under Export and Check this export, read from the document the
 * export just received. The texts and the per-fixture lines are run in utils/sbomSigning.spec.ts
 * (T-27); this pins where the line reads its status and where it renders.
 */
describe('ReleaseView export dialog: the signing status line', () => {
    const exportFn = (): string => code.match(/async function exportReleaseSbom \([\s\S]*?\n\}/)?.[0] || ''
    const line = find((n) => attribute(n, 'data-testid') === 'export-signing-status')

    it('reads the status from the exported content before any re-serialisation, and records the media type', () => {
        const fn = exportFn()
        const read = fn.indexOf("lastExportSigning.value = mediaType === 'JSON' ? signatureStatus(exportContent) : { kind: 'UNSTAMPED' }")
        expect(read).toBeGreaterThan(fn.indexOf('let exportContent = gqlResp.data.releaseSbomExport'))
        expect(read).toBeLessThan(fn.indexOf('JSON.stringify(exportContent'))
        expect(fn.indexOf('lastExportMediaType.value = mediaType as ExportMediaType')).toBeGreaterThan(-1)
        expect(fn.indexOf('lastExportMediaType.value = mediaType as ExportMediaType')).toBeLessThan(read)
        // A new export starts without the last file's line.
        expect(fn.indexOf('lastExportSigning.value = null')).toBeGreaterThan(-1)
        expect(fn.indexOf('lastExportSigning.value = null')).toBeLessThan(fn.indexOf('bomExportPending.value = true'))
    })

    it('clears the line when the dialog opens: before an export there is none', () => {
        expect(openExportModal()).toMatch(/\n    lastExportSigning\.value = null\n/)
        expect(definition('const lastExportSigning')).toMatch(/^const lastExportSigning: Ref<SignedStatus \| null> = ref\(null\)$/m)
    })

    it('derives the line from the status and the media type only', () => {
        expect(definition('const exportSigningLine')).toMatch(
            /lastExportSigning\.value \? signingLineFor\(lastExportSigning\.value, lastExportMediaType\.value\) : null\)$/)
        expect(code).toMatch(/import \{ exportSigningLine as signingLineFor, signatureStatus \} from '@\/utils\/sbomSigning'/)
    })

    it('renders one element, bound to the line alone, between the Export and Check this export buttons and the score block', () => {
        expect(line).toHaveLength(1)
        const node = line[0][line[0].length - 1]
        expect(directive(node, 'if')).toBe('exportSigningLine')
        expect(interpolations(node)).toEqual(['exportSigningLine'])
        expect(text(node)).toBe('')

        const order: any[] = []
        const walk = (n: any): void => { if (n.type === ELEMENT) order.push(n); for (const c of n.children || []) walk(c) }
        walk(ast)
        const buttons = find((n) => n.tag === 'n-space' && find((m) => attribute(m, 'data-testid') === 'release-sbom-score', n).length > 0)
        expect(buttons).toHaveLength(1)
        const space = buttons[0][buttons[0].length - 1]
        const siblings = (line[0][line[0].length - 2].children || []).filter((c: any) => c.type === ELEMENT)
        expect(siblings[siblings.indexOf(node) - 1]).toBe(space)
        const scoreBlock = find((n) => directive(n, 'if') === 'sbomScoreRequested')
        expect(scoreBlock).toHaveLength(1)
        expect(order.indexOf(node)).toBeLessThan(order.indexOf(scoreBlock[0][scoreBlock[0].length - 1]))
    })

    it('carries none of the signing texts in the template: they come from sbomSigning.ts', () => {
        const template = parseSfc(source).descriptor.template?.content || ''
        for (const literal of ['Signed with organization key', 'Not signed', 'Signing applies to CycloneDX JSON exports only']) {
            expect(template).not.toContain(literal)
        }
    })
})

/**
 * FDAW-280 U5: the "Include components classified Dev" switch. Its rules run in
 * utils/useDevClassifiedSwitch.spec.ts and utils/useFileComponentsSwitch.spec.ts; this pins the binding,
 * the reset on open, what the export passes, the latch order in the catch, and the texts of 3.8.
 */
describe('ReleaseView export dialog: the Dev switch (FDAW-280)', () => {
    const exportFn = (): string => code.match(/async function exportReleaseSbom \([\s\S]*?\n\}/)?.[0] || ''
    const devSwitch = find((n) => n.tag === 'n-switch' && attribute(n, 'data-testid') === 'export-include-dev-classified')

    it('holds one switch, bound to includeDevClassified, disabled when not available', () => {
        expect(devSwitch).toHaveLength(1)
        const node = devSwitch[0][devSwitch[0].length - 1]
        expect(directive(node, 'model', 'value')).toBe('includeDevClassified')
        expect(directive(node, 'bind', 'disabled')).toBe('!exportDevSwitchAvailable')
        expect(code).toMatch(/const devClassifiedSwitch = useDevClassifiedSwitch\(exportMetadataArgsUnsupported\)\n/)
        expect(code).toMatch(/const \{ includeDevClassified, exportDevSwitchAvailable, includeDevClassifiedRequested \} = devClassifiedSwitch\n/)
        expect(code).toMatch(/import \{ useDevClassifiedSwitch \} from '@\/utils\/useDevClassifiedSwitch'/)
    })

    it('carries the label and both tooltip texts of 3.8 verbatim', () => {
        const item = devSwitch[0][devSwitch[0].length - 2]
        expect(item.tag).toBe('n-form-item')
        const label = find((n) => n.tag === 'span' && text(n).startsWith('Include components classified Dev:'), item)
        expect(label).toHaveLength(1)
        expect(text(label[0][label[0].length - 1])).toBe('Include components classified Dev:')
        const available = find((n) => n.tag === 'span' && directive(n, 'if') === 'exportDevSwitchAvailable', item)
        expect(available).toHaveLength(1)
        expect(text(available[0][available[0].length - 1])).toBe('Components your organization classified as Dev, on the'
            + ' component or by an SBOM rule, are left out of the export by default, in every format. Turn this on to list'
            + ' them. A JSON export records how many in reliza:export:devClassifiedExcluded or'
            + ' reliza:export:devClassifiedIncluded, an EXCEL export on its About sheet; a CSV export has no place for it.'
            + ' This is not Ignore Optional Dependencies, which reads what the SBOM generator marked.')
        const unavailable = find((n) => n.tag === 'span' && (n.props || []).some((p: any) => p.type === DIRECTIVE && p.name === 'else'), item)
        expect(unavailable).toHaveLength(1)
        expect(text(unavailable[0][unavailable[0].length - 1])).toBe('Not available on this server.')
    })

    it('resets the switch when the dialog opens', () => {
        expect(openExportModal()).toMatch(/\n    devClassifiedSwitch\.reset\(\)\n/)
    })

    it('passes includeDevClassifiedRequested to the export', () => {
        expect(exportFn()).toMatch(/fileComponentsSwitch\.exportReleaseSbom\(\{[\s\S]*?includeDevClassified: includeDevClassifiedRequested\.value\s*\}\)/)
    })

    it('tries the Dev latch before the file latch, and shows the latched error\'s message', () => {
        const fn = exportFn()
        const dev = fn.indexOf('if (devClassifiedSwitch.latchRefusal(err)) {')
        const file = fn.indexOf('if (fileComponentsSwitch.latchRefusal(err)) {')
        expect(dev).toBeGreaterThan(-1)
        expect(file).toBeGreaterThan(dev)
        expect(fn.slice(dev, file)).toMatch(/Swal\.fire\(\{ titleText: 'Error!', text: err\.message, icon: 'error' \}\)\s*return\s*\}/)
    })
})

/**
 * Task FDAW-4 (B5, T1): "Top Level Dependencies Only" starts off, as the server's default does, so an
 * export and the visible score cover the whole tree unless the user switches it on.
 */
describe('ReleaseView export dialog: Top Level Dependencies Only starts off', () => {
    it('declares tldOnly as ref(false) and assigns it nowhere else', () => {
        expect(code).toContain('const tldOnly: Ref<boolean> = ref(false)')
        expect(code).not.toContain('const tldOnly: Ref<boolean> = ref(true)')
        expect(code.match(/tldOnly\.value\s*=[^=]/g) ?? []).toEqual([])
    })
})
