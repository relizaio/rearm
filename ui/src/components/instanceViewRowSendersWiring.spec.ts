import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the Sender column of the deployed release rows and the unmatched images of the
 * instance view (TPF-328). InstanceView is never mounted in tests, so this reads its source (comments
 * stripped), the instanceViewPostureWiring.spec.ts idiom; the behaviour runs in
 * utils/instanceRowSenders.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

/** A top-level function, `function <name>(...)` or `const <name> = function (...)`, up to its closing brace. */
function fn (name: string): string {
    return script.match(new RegExp(`(function ${name}|const ${name} = (async )?function)\\s*\\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

/** The text of a top-level array literal `const <name>: any[] = [ ... ]`. */
function arrayLiteral (name: string): string {
    return script.match(new RegExp(`const ${name}: any\\[\\] = \\[[\\s\\S]*?\\n\\]`))?.[0] || ''
}

describe('InstanceView names the sender of each deployed row and unmatched image (TPF-328)', () => {
    it('T-3123 one Sender column, pushed to the deployed releases and the unmatched images only', () => {
        const start = script.indexOf('const rowSendersColumn = {')
        expect(start).toBeGreaterThan(-1)
        const definition = script.slice(start, script.indexOf('\n}', start) + 2)
        expect(definition).toContain("key: 'senders'")
        expect(definition).toContain("title: 'Sender'")
        expect(definition).toContain('renderRowSenders(rowSenderCell(row.senders, updatedInstance.value?.senders')

        expect(count(script, 'deployedReleaseFeilds.push(rowSendersColumn)')).toBe(1)
        expect(count(script, 'unmatchedImageFields.push(rowSendersColumn)')).toBe(1)
        // one definition and two pushes: no other table carries the column
        expect(count(script, 'rowSendersColumn')).toBe(3)
        for (const array of ['targetReleaseFeilds', 'matchedProductFields', 'deploymentFailureFields', 'deployedReleaseFeilds', 'unmatchedImageFields']) {
            const text = arrayLiteral(array)
            expect(text, array).toContain('key: ')
            expect(text, array).not.toContain('rowSendersColumn')
            expect(text, array).not.toContain('renderRowSenders')
        }

        const imports = script.split('\n').find((l) => l.includes("from '@/utils/instanceRowSenders'")) || ''
        expect(imports).toMatch(/\brenderRowSenders\b/)
        expect(imports).toMatch(/\browSenderCell\b/)
    })

    it('T-3123 the deployed rows carry their senders, and the view keeps no copy of the formatting', () => {
        const parse = fn('parseDeployedReleases')
        expect(parse).toContain('namespace: rl.namespace')
        expect(parse).toContain('senders: rl.senders')
        expect(script).not.toContain("'report received'")
        expect(script).not.toContain("'stored data'")
    })
})
