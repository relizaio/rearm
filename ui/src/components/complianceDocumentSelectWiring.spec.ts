import { readdirSync, readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { parse as parseSfc } from '@vue/compiler-sfc'

// NodeTypes of @vue/compiler-core, which compiler-sfc does not re-export.
const ELEMENT = 1
const ATTRIBUTE = 6
const DIRECTIVE = 7

/**
 * T-2243: the four places that edit a COMPLIANCE_DOCUMENT identifier's value use the one picker.
 * ComponentView and ReleaseView are never mounted in specs, so each template is parsed and walked
 * (the componentViewLicenseWiring.spec.ts pattern); the picker itself is mounted in
 * ComplianceDocumentSelect.spec.ts.
 */
const dir = fileURLToPath(new URL('.', import.meta.url))
const read = (name: string): string => readFileSync(dir + name, 'utf8')
const astOf = (name: string): any => parseSfc(read(name)).descriptor.template?.ast

/** Every element the predicate accepts, with its parent. */
function find (pred: (n: any) => boolean, root: any): Array<{ node: any, parent: any }> {
    const out: Array<{ node: any, parent: any }> = []
    const walk = (node: any, parent: any): void => {
        if (node.type === ELEMENT && pred(node)) out.push({ node, parent })
        for (const child of node.children || []) walk(child, node)
    }
    walk(root, null)
    return out
}
const directive = (n: any, name: string, arg?: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === DIRECTIVE && p.name === name && (arg === undefined || p.arg?.content === arg))?.exp?.content
const has = (n: any, name: string): boolean => (n.props || []).some((p: any) =>
    (p.type === ATTRIBUTE || p.type === DIRECTIVE) && p.name === name)
const isPicker = (n: any): boolean => n.tag.toLowerCase().replace(/-/g, '') === 'compliancedocumentselect'
const condition = (n: any): string | undefined => directive(n, 'if') ?? directive(n, 'else-if')
const COMPLIANCE_TEST = "value.idType === 'COMPLIANCE_DOCUMENT'"

const PAGES: Array<[string, number]> = [
    ['CreateComponent.vue', 2],
    ['ComponentView.vue', 1],
    ['ReleaseView.vue', 1]
]

describe('the compliance document picker wiring', () => {
    for (const [file, expected] of PAGES) {
        it(`${file} edits the value of a compliance document identifier with the picker`, () => {
            const rows = find(n => condition(n) === COMPLIANCE_TEST, astOf(file))
            expect(rows).toHaveLength(expected)
            for (const { node } of rows) {
                expect(isPicker(node)).toBe(true)
                expect(directive(node, 'model', 'value')).toBe('value.idValue')
            }
        })
    }

    it('ReleaseView.vue keeps the text input for every other type, directly after the picker', () => {
        const [{ node, parent }] = find(n => condition(n) === COMPLIANCE_TEST, astOf('ReleaseView.vue'))
        const siblings = parent.children.filter((c: any) => c.type === ELEMENT)
        const next = siblings[siblings.indexOf(node) + 1]
        expect(next.tag.toLowerCase()).toBe('n-input')
        expect(has(next, 'else')).toBe(true)
        expect(directive(next, 'model', 'value')).toBe('value.idValue')
    })

    it('no other component mentions the option list, and none has a typeable select bound to options', () => {
        const files = readdirSync(dir, { recursive: true, encoding: 'utf8' })
            .filter(f => f.endsWith('.vue') && f !== 'ComplianceDocumentSelect.vue')
        expect(files.length).toBeGreaterThan(50)
        for (const f of files) {
            expect(read(f), f).not.toContain('ComplianceDocumentTypes')
            const typeable = find(n => has(n, 'tag') && (n.props || []).some((p: any) =>
                p.type === DIRECTIVE && p.name === 'bind' && p.arg?.content === 'options'
                && /ComplianceDocument/.test(p.exp?.content || '')), astOf(f) || { children: [] })
            expect(typeable, f).toEqual([])
        }
    })
})
