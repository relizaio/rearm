import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the match tooltip of the Product Releases table (TPF-402). InstanceView is never
 * mounted in tests, so this reads its source (comments stripped), the instanceViewRowSendersWiring.spec.ts
 * idiom; the behaviour runs in utils/instanceMatchTooltip.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

/** A top-level function `function <name>(...)`, up to its closing brace. */
function fn (name: string): string {
    return script.match(new RegExp(`function ${name}\\s*\\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

describe('InstanceView draws the match tooltip from matchTooltipView (TPF-402)', () => {
    it('T-5990 the tooltip body calls the helper once, with the plan row and the deployed releases, and keeps no rule of its own', () => {
        const imports = script.split('\n').find((l) => l.includes("from '@/utils/instanceMatchTooltip'")) || ''
        expect(imports).toMatch(/\bmatchTooltipView\b/)

        const body = fn('buildMatchTooltipBody')
        expect(body).not.toBe('')
        expect(count(body, 'matchTooltipView(')).toBe(1)
        for (const passed of ['row.matchedRelease', 'row.targetRelease', 'row.matchedReleaseDetails', 'row.notMatchingSince',
            'row.namespace', 'updatedInstance.value', 'row.featureSetDetails', 'row.targetReleaseDetails']) {
            expect(body, passed).toContain(passed)
        }
        const loadedCheck = body.indexOf('deployedDetailsLoaded.value')
        expect(loadedCheck).toBeGreaterThan(-1)
        expect(loadedCheck).toBeLessThan(body.indexOf('view.rows'))
        expect(body).toContain('view.extraLine')
        expect(body).not.toContain('actualByComponent')
        expect(body).not.toContain('dep.status')
        expect(body).not.toContain('v-html')
        expect(body).not.toContain('innerHTML')
    })
})
