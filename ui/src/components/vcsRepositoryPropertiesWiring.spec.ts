import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'
import ts from 'typescript'

/**
 * T-723: the repository properties on the VCS repository page (with Clear for org admins) and, read-only, from the
 * component page. Neither view is mounted; the template is walked and the script parsed with the TypeScript compiler
 * API. Every read of the properties passes fetchPolicy 'no-cache', so a clear or a CI write shows at the next read.
 */
const ELEMENT = 1
const ATTRIBUTE = 6
const DIRECTIVE = 7

function load (file: string): { ast: any, sf: ts.SourceFile } {
    const descriptor = parseSfc(readFileSync(fileURLToPath(new URL(file, import.meta.url)), 'utf8')).descriptor
    const script = descriptor.scriptSetup?.content ?? descriptor.script?.content ?? ''
    return { ast: descriptor.template?.ast, sf: ts.createSourceFile(file + '.ts', script, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS) }
}
function findElements (root: any, pred: (n: any) => boolean): any[] {
    const out: any[] = []
    const walk = (node: any): void => {
        if (node.type === ELEMENT && pred(node)) out.push(node)
        for (const child of node.children || []) walk(child)
    }
    walk(root)
    return out
}
const directive = (n: any, name: string, arg?: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === DIRECTIVE && p.name === name && (arg === undefined || p.arg?.content === arg))?.exp?.content
const hasAttribute = (n: any, name: string): boolean => (n.props || []).some((p: any) => p.type === ATTRIBUTE && p.name === name)

function nodes (root: ts.Node, pred: (n: ts.Node) => boolean): ts.Node[] {
    const out: ts.Node[] = []
    const walk = (n: ts.Node): void => {
        if (pred(n)) out.push(n)
        ts.forEachChild(n, walk)
    }
    walk(root)
    return out
}
function fn (sf: ts.SourceFile, name: string): ts.FunctionDeclaration {
    const found = sf.statements.find(s => ts.isFunctionDeclaration(s) && s.name?.text === name)
    if (!found) throw new Error(`no function ${name}`)
    return found as ts.FunctionDeclaration
}
const propName = (p: ts.ObjectLiteralElementLike): string | undefined =>
    p.name && (ts.isIdentifier(p.name) || ts.isStringLiteral(p.name)) ? p.name.text : undefined

/** Every use of the document outside imports sits in an object literal that also passes fetchPolicy 'no-cache'. */
function assertNoCacheAtEveryUse (sf: ts.SourceFile, documentName: string): number {
    const uses = nodes(sf, n => ts.isIdentifier(n) && n.text === documentName &&
        !ts.isImportSpecifier(n.parent))
    for (const use of uses) {
        const object = use.parent.parent
        expect(ts.isPropertyAssignment(use.parent) && ts.isObjectLiteralExpression(object)).toBe(true)
        const policy = (object as ts.ObjectLiteralExpression).properties.find(p => propName(p) === 'fetchPolicy') as ts.PropertyAssignment
        expect(policy && ts.isStringLiteral(policy.initializer) && policy.initializer.text).toBe('no-cache')
    }
    return uses.length
}

function swalKeys (root: ts.Node, sf: ts.SourceFile): string[][] {
    return nodes(root, n => ts.isCallExpression(n) && n.expression.getText(sf) === 'Swal.fire').map(c => {
        const arg = (c as ts.CallExpression).arguments[0] as ts.ObjectLiteralExpression
        expect(ts.isObjectLiteralExpression(arg)).toBe(true)
        return arg.properties.map(p => propName(p) as string)
    })
}

describe('T-723 VcsRepository: repository properties with Clear for org admins', () => {
    const { ast, sf } = load('./VcsRepository.vue')

    it('renders the table with canClear from canClearRepositoryProperties', () => {
        const tables = findElements(ast, n => n.tag === 'RepositoryPropertiesTable')
        expect(tables).toHaveLength(1)
        expect(directive(tables[0], 'bind', 'can-clear')).toContain('canClearRepositoryProperties(')
        expect(directive(tables[0], 'on', 'clear')).toBe('clearSource')
    })

    it('clears through the mutation after a text-only confirmation, then reads again', () => {
        const clear = fn(sf, 'clearSource')
        const text = clear.getText(sf)
        expect(text).toContain('CLEAR_REPOSITORY_PROPERTIES_MUTATION')
        expect(text).toContain('loadProperties()')
        const keys = swalKeys(clear, sf)
        expect(keys).toHaveLength(1)
        expect(keys[0]).toContain('text')
        for (const k of ['html', 'title', 'footer']) expect(keys[0]).not.toContain(k)
        expect(fn(sf, 'loadAll').getText(sf)).toContain('loadProperties()')
    })

    it('reads the properties with no-cache at every call site', () => {
        expect(assertNoCacheAtEveryUse(sf, 'VCS_REPOSITORY_PROPERTIES_QUERY')).toBe(1)
    })
})

describe('T-723 ComponentView: the repository properties, read-only', () => {
    const { ast, sf } = load('./ComponentView.vue')

    it('renders the table without Clear and reads with no-cache', () => {
        const tables = findElements(ast, n => n.tag === 'RepositoryPropertiesTable')
        expect(tables).toHaveLength(1)
        expect(directive(tables[0], 'bind', 'can-clear')).toBe('false')
        expect(hasAttribute(tables[0], 'can-clear')).toBe(false)
        expect(assertNoCacheAtEveryUse(sf, 'COMPONENT_REPOSITORY_PROPERTIES_QUERY')).toBe(1)
    })
})
