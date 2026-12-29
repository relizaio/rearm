import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'
import ts from 'typescript'

/**
 * T-722: the property pattern wiring of BranchView. BranchView is never mounted in tests, so the template is parsed
 * and walked, and the script is parsed with the TypeScript compiler API (the branchViewAutoIntegrateWiring.spec.ts
 * idiom); the rules themselves run in utils/propertyPatterns.spec.ts and the drawer in PropertyPatternDrawer.spec.ts.
 */
const ELEMENT = 1
const ATTRIBUTE = 6
const DIRECTIVE = 7

const source = readFileSync(fileURLToPath(new URL('./BranchView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = descriptor.scriptSetup?.content ?? descriptor.script?.content ?? ''
const sf = ts.createSourceFile('BranchView.ts', script, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS)
const ast: any = descriptor.template?.ast

function findElements (pred: (n: any) => boolean, root: any = ast): any[] {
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
const attribute = (n: any, name: string): string | undefined => (n.props || []).find((p: any) =>
    p.type === ATTRIBUTE && p.name === name)?.value?.content

function nodes (root: ts.Node, pred: (n: ts.Node) => boolean): ts.Node[] {
    const out: ts.Node[] = []
    const walk = (n: ts.Node): void => {
        if (pred(n)) out.push(n)
        ts.forEachChild(n, walk)
    }
    walk(root)
    return out
}

/** The initializer of a top-level const, or the declaration of a top-level function, by name. */
function definition (name: string): ts.Node {
    for (const st of sf.statements) {
        if (ts.isFunctionDeclaration(st) && st.name?.text === name) return st
        if (ts.isVariableStatement(st)) {
            for (const d of st.declarationList.declarations) {
                if (ts.isIdentifier(d.name) && d.name.text === name && d.initializer) return d.initializer
            }
        }
    }
    throw new Error(`no top-level definition of ${name}`)
}
const textOf = (n: ts.Node): string => n.getText(sf)

const isCallTo = (n: ts.Node, callee: string): n is ts.CallExpression =>
    ts.isCallExpression(n) && textOf(n.expression) === callee
const propName = (p: ts.ObjectLiteralElementLike): string | undefined =>
    p.name && (ts.isIdentifier(p.name) || ts.isStringLiteral(p.name)) ? p.name.text : undefined

/** The keys of the object literal passed to each Swal.fire call inside `root`. */
function swalKeys (root: ts.Node): string[][] {
    return nodes(root, n => isCallTo(n, 'Swal.fire')).map(c => {
        const arg = (c as ts.CallExpression).arguments[0]
        expect(arg && ts.isObjectLiteralExpression(arg)).toBe(true)
        return (arg as ts.ObjectLiteralExpression).properties.map(p => propName(p) as string)
    })
}

/** The render function of the column with this key in a column array. */
function columnRender (arrayName: string, key: string): ts.Node {
    const arr = definition(arrayName)
    expect(ts.isArrayLiteralExpression(arr)).toBe(true)
    for (const el of (arr as ts.ArrayLiteralExpression).elements) {
        if (!ts.isObjectLiteralExpression(el)) continue
        const keyProp = el.properties.find(p => propName(p) === 'key') as ts.PropertyAssignment | undefined
        if (keyProp && ts.isStringLiteral(keyProp.initializer) && keyProp.initializer.text === key) {
            const render = el.properties.find(p => propName(p) === 'render') as ts.PropertyAssignment
            return render.initializer
        }
    }
    throw new Error(`no column ${key} in ${arrayName}`)
}

/** Every call `fn(row)` in the render is the children argument of h(): the third argument, or a slot function's return. */
function assertTextChild (render: ts.Node, fn: string): void {
    const calls = nodes(render, n => isCallTo(n, fn))
    expect(calls.length).toBeGreaterThan(0)
    for (const call of calls) {
        let child: ts.Node = call
        if (ts.isArrowFunction(call.parent) && call.parent.body === call) child = call.parent
        const parent = child.parent
        expect(isCallTo(parent, 'h')).toBe(true)
        expect((parent as ts.CallExpression).arguments.indexOf(child as ts.Expression)).toBe(2)
    }
}

/** No h() call in the render passes a props object with an HTML sink or a link. */
function assertNoSinkProps (render: ts.Node): void {
    const hs = nodes(render, n => isCallTo(n, 'h')) as ts.CallExpression[]
    expect(hs.length).toBeGreaterThan(0)
    for (const call of hs) {
        const props = call.arguments[1]
        if (!props || !ts.isObjectLiteralExpression(props)) continue
        for (const p of props.properties) {
            expect(['innerHTML', 'outerHTML', 'html', 'href']).not.toContain(propName(p))
        }
    }
}

describe('T-722 BranchView: property pattern wiring', () => {
    it('the pattern table starts with the Match by column', () => {
        const arr = definition('patternTableFields') as ts.ArrayLiteralExpression
        const first = arr.elements[0] as ts.ObjectLiteralExpression
        const title = first.properties.find(p => propName(p) === 'title') as ts.PropertyAssignment
        expect(ts.isStringLiteral(title.initializer) && title.initializer.text).toBe('Match by')
    })

    it('the save checks patterns through firstPatternError and shows server errors as they come', () => {
        const save = textOf(definition('saveModifiedBranch'))
        expect(save).toContain('firstPatternError(')
        expect(save).not.toContain("'Pattern cannot be empty'")
        expect(save).toContain('extractGraphQLErrorMessage(')
        expect(save).not.toContain('String(err)')
    })

    it('the drawer is in the template and gets the match-count dialog from BranchView', () => {
        const drawers = findElements(n => n.tag === 'PropertyPatternDrawer')
        expect(drawers).toHaveLength(1)
        expect(directive(drawers[0], 'bind', 'confirm-fn')).toBe('confirmMatchCount')
        const keys = swalKeys(definition('confirmMatchCount'))
        expect(keys).toHaveLength(1)
        expect(keys[0]).toContain('text')
        expect(keys[0]).toContain('titleText')
        for (const k of ['html', 'title', 'footer']) expect(keys[0]).not.toContain(k)
    })

    it('Add Property Pattern shows only for a writer for whom the key list answered', () => {
        const adds = findElements(n => attribute(n, 'title') === 'Add Property Pattern')
        expect(adds).toHaveLength(1)
        const guard = directive(adds[0], 'if') as string
        expect(guard).toContain('isWritable')
        expect(guard).toContain('propertyKeysAllowed')
    })

    // T-2808: the prompt text follows the change kind; the dialog stays text-only and Trigger stays a click.
    it('a pattern change offers auto-integrate, which runs only on confirm, through a text-only dialog', () => {
        const saveNode = definition('saveModifiedBranch')
        const save = textOf(saveNode)
        expect(save).toContain('autoIntegratePromptNeeded(')
        expect(save).toContain('patternChangeKind(')
        expect(save).not.toContain('promptAutoIntegrate()')
        const promptCalls = nodes(saveNode, n => isCallTo(n, 'promptAutoIntegrate')) as ts.CallExpression[]
        expect(promptCalls).toHaveLength(1)
        expect(promptCalls[0].arguments).toHaveLength(1)
        expect(textOf(promptCalls[0].arguments[0])).toContain('patternChangeKind(')
        const prompt = definition('promptAutoIntegrate')
        const confirmed = nodes(prompt, n => ts.isIfStatement(n) && textOf(n.expression).includes('isConfirmed'))
        expect(confirmed).toHaveLength(1)
        expect(textOf((confirmed[0] as ts.IfStatement).thenStatement)).toContain('triggerAutoIntegrate(')
        const keys = swalKeys(prompt)
        expect(keys).toHaveLength(1)
        expect([...keys[0]].sort()).toEqual(['cancelButtonText', 'confirmButtonText', 'icon', 'showCancelButton', 'text', 'titleText'])
        for (const k of ['html', 'title', 'footer']) expect(keys[0]).not.toContain(k)
        const fire = nodes(prompt, n => isCallTo(n, 'Swal.fire'))[0] as ts.CallExpression
        const textProp = (fire.arguments[0] as ts.ObjectLiteralExpression).properties
            .find(p => propName(p) === 'text') as ts.PropertyAssignment
        expect(textOf(textProp.initializer)).toContain('autoIntegratePromptText(')
    })

    it('the effective dependencies Source cell renders matchedByText', () => {
        expect(textOf(columnRender('effectiveDepTableFields', 'source'))).toContain('matchedByText(')
    })

    it('the chip and the matched-by text are h() children, never a prop, and no props object holds a sink', () => {
        const patternRender = columnRender('patternTableFields', 'pattern')
        const sourceRender = columnRender('effectiveDepTableFields', 'source')
        assertTextChild(patternRender, 'summaryText')
        assertTextChild(sourceRender, 'matchedByText')
        assertNoSinkProps(patternRender)
        assertNoSinkProps(sourceRender)
    })
})
