import { describe, expect, it } from 'vitest'
import { existsSync, readFileSync, readdirSync } from 'fs'
import { join, relative } from 'path'
import { fileURLToPath } from 'url'

/**
 * FDAW-353 (4.2): the guard against new inline copies of the uncontrolled risk badge. A textual sweep over the
 * non-spec sources of ui/src: the tag and line test ids live in the helper only (the Update dialog's template badge
 * is the one named exception), and only the helper and that dialog call the render-only tone and help rules.
 */
const SRC = fileURLToPath(new URL('..', import.meta.url))
const HELPER = 'utils/uncontrolledBadge.ts'
const DIALOG = 'components/UpdateVulnAnalysisModal.vue'
const RULES = 'utils/assessmentFields.ts'
const ANALYSIS = 'components/VulnerabilityAnalysis.vue'
const MODAL = 'components/VulnerabilityModal.vue'
const HINT = 'a new uncontrolled badge copy: render it with uncontrolledBadgeLine (utils/uncontrolledBadge.ts),'
    + ' or add the file here with the reason (FDAW-353)'

function sources (dir = SRC): string[] {
    return readdirSync(dir, { withFileTypes: true }).flatMap(e => {
        const p = join(dir, e.name)
        if (e.isDirectory()) return e.name === '__fixtures__' ? [] : sources(p)
        return /\.(ts|vue)$/.test(e.name) && !/\.spec\.ts$/.test(e.name)
            ? [relative(SRC, p).split('\\').join('/')] : []
    })
}
const FILES = sources()
const text = new Map(FILES.map(f => [f, readFileSync(join(SRC, f), 'utf8')]))
/** The files with a match of `re` (global), with the match count of each. */
function counts (re: RegExp): Record<string, number> {
    const out: Record<string, number> = {}
    for (const [f, t] of text) {
        const n = (t.match(re) || []).length
        if (n) out[f] = n
    }
    return out
}

describe('uncontrolled badge sweep (FDAW-353)', () => {
    it('draws the tag test id in the helper and the dialog template only', () => {
        expect(counts(/['"]uncontrolled-badge['"]/g), HINT).toEqual({ [HELPER]: 1, [DIALOG]: 1 })
    })
    it('draws the line test id in the helper only', () => {
        expect(counts(/['"]uncontrolled-badge-line['"]/g), HINT).toEqual({ [HELPER]: 1 })
    })
    it('calls the render-only tone and help rules from the helper and the dialog only', () => {
        const all = counts(/\buncontrolledBadge(Tone|Help)\s*\(/g)
        delete all[RULES]
        expect(all, HINT).toEqual({ [HELPER]: 2, [DIALOG]: 2 })
    })
    it('calls the helper once from each of the two views and from no other file', () => {
        // The helper's own definition has a space before the parenthesis, so it is not counted.
        expect(counts(/\buncontrolledBadgeLine\(/g), HINT).toEqual({ [ANALYSIS]: 1, [MODAL]: 1 })
    })
    it('sweeps the sources and every named path exists', () => {
        expect(FILES.length).toBeGreaterThan(100)
        for (const f of [HELPER, DIALOG, RULES, ANALYSIS, MODAL]) expect(existsSync(join(SRC, f)), f).toBe(true)
    })
})
