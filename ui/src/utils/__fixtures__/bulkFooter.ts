// FDAW-170 (architecture round 2, 3.2, T-3 and T-4): the footer of the bulk support assessment modal, read from
// ReleaseView.vue itself, so the wiring spec checks the real template and the footer spec mounts the real markup.
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { parse as parseSfc } from '@vue/compiler-sfc'

const ELEMENT = 1
const ATTRIBUTE = 6
const DIRECTIVE = 7

/** Every element under root (root included) the predicate accepts, in document order. */
export function findElements (root: any, pred: (n: any) => boolean): any[] {
    const out: any[] = []
    const walk = (node: any): void => {
        if (node.type === ELEMENT && pred(node)) out.push(node)
        for (const child of node.children || []) walk(child)
    }
    walk(root)
    return out
}

export const attributeOf = (n: any, name: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === ATTRIBUTE && p.name === name)?.value?.content

/** The expression of a `:name` binding, or undefined. */
export const boundAttributeOf = (n: any, name: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === DIRECTIVE && p.name === 'bind' && p.arg?.content === name)?.exp?.content

/** The source text a node holds: plain text of its text children and those of its descendants, trimmed. */
export const textOf = (n: any): string => {
    const parts: string[] = []
    const walk = (node: any): void => {
        if (node.type === 2) parts.push(node.content)
        for (const child of node.children || []) walk(child)
    }
    walk(n)
    return parts.join(' ').replace(/\s+/g, ' ').trim()
}

/**
 * The bulk modal's `#footer` template: the template node, its element children, its inner markup (from the first
 * child to the last, as written in the file) and the file's scoped style block. Throws on a miss, so a rename
 * fails loudly instead of checking an empty string.
 */
export function bulkFooter () {
    const source = readFileSync(resolve(__dirname, '../../components/ReleaseView.vue'), 'utf8')
    const { descriptor } = parseSfc(source)
    const ast: any = descriptor.template?.ast
    if (!ast) throw new Error('ReleaseView.vue has no template')
    const modals = findElements(ast, n => n.tag === 'n-modal' && boundAttributeOf(n, 'title') === 'bulkModalTitle')
    if (modals.length !== 1) throw new Error('expected one bulk dialog modal, found ' + modals.length)
    const footer = (modals[0].children || []).find((c: any) => c.type === ELEMENT && c.tag === 'template'
        && (c.props || []).some((p: any) => p.type === DIRECTIVE && p.name === 'slot' && p.arg?.content === 'footer'))
    if (!footer) throw new Error('the bulk dialog modal has no #footer template')
    const roots = footer.children.filter((c: any) => c.type === ELEMENT)
    if (!roots.length) throw new Error('the bulk footer is empty')
    const inner = source.slice(roots[0].loc.start.offset, roots[roots.length - 1].loc.end.offset)
    const scoped = descriptor.styles.find((s: any) => s.scoped)
    return { footer, roots, inner, scopedStyle: scoped ? scoped.content : '' }
}
