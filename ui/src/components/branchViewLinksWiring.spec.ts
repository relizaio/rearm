import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

// NodeTypes of @vue/compiler-core, which compiler-sfc does not re-export.
const ELEMENT = 1
const DIRECTIVE = 7

/**
 * TPF-378 (TPF-352 child 3, T-4560): the links icon and the panel it opens on the page of a branch or
 * feature set. BranchView is never mounted in tests, so the template is parsed and walked and the script
 * read for its wiring (the branchViewAutoIntegrateWiring.spec.ts idiom); the panel itself is run in
 * ReleaseReferencesPanelBranch.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./BranchView.vue', import.meta.url)), 'utf8')
const queries = readFileSync(fileURLToPath(new URL('../utils/graphqlQueries.ts', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = descriptor.scriptSetup?.content ?? descriptor.script?.content ?? ''
const ast: any = descriptor.template?.ast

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
const last = (path: any[]): any => path[path.length - 1]
const hasClass = (n: any, cls: string): boolean => (n.props || []).some((p: any) => p.name === 'class' && p.value?.content?.split(/\s+/).includes(cls))

describe('the links of a branch or feature set on its page (T-4560)', () => {
    it('puts the Link icon in mainControls, bound to the document rule and opening the modal', () => {
        const icons = find(n => n.tag === 'n-icon' && n.children?.some((c: any) => c.type === ELEMENT && c.tag === 'Link'))
        expect(icons).toHaveLength(1)
        const icon = last(icons[0])
        expect(icons[0].some((a: any) => hasClass(a, 'mainControls'))).toBe(true)
        expect(directive(icon, 'if')).toBe('isDocumentRelease(branchData.componentDetails)')
        expect(directive(icon, 'on', 'click')).toBe('showReleaseReferencesModal = true')
        const title = directive(icon, 'bind', 'title')
        expect(title).toBe("'Links Of This ' + words.branchFirstUpper")
    })

    it('imports the Link icon and the document rule, and holds the modal flag', () => {
        expect(script).toMatch(/import \{[^}]*\bLink\b[^}]*\} from '@vicons\/tabler'/)
        expect(script).toContain("import ReleaseReferencesPanel from './ReleaseReferencesPanel.vue'")
        expect(script).toMatch(/import \{ isDocumentRelease \} from '@\/utils\/releaseReferences'/)
        expect(script).toContain('const showReleaseReferencesModal: Ref<boolean> = ref(false)')
    })

    it('holds the panel in a dialog modal shaped as the one beside it, bound to the branch', () => {
        const modals = find(n => n.tag === 'n-modal' && directive(n, 'model', 'show') === 'showReleaseReferencesModal')
        expect(modals).toHaveLength(1)
        const modal = last(modals[0])
        const attrs = Object.fromEntries((modal.props || []).filter((p: any) => p.type === 6).map((p: any) => [p.name, p.value?.content ?? true]))
        expect(attrs.preset).toBe('dialog')
        expect(attrs.style).toBe('width: 90%')
        expect((modal.props || []).some((p: any) => p.type === DIRECTIVE && p.arg?.content === 'show-icon')).toBe(true)
        const panels = find(n => n.tag === 'release-references-panel', modal)
        expect(panels).toHaveLength(1)
        const panel = last(panels[0])
        expect(directive(panel, 'bind', 'branch-uuid')).toBe('branchData.uuid')
        expect(directive(panel, 'bind', 'org-uuid')).toBe('branchData.org')
        expect(directive(panel, 'bind', 'component')).toBe('branchData.componentDetails')
        expect(directive(panel, 'bind', 'writable')).toBe('isWritable')
        expect((panel.props || []).some((p: any) => p.name === 'release-uuid' || p.arg?.content === 'release-uuid')).toBe(false)
    })

    it('has BRANCH_GQL_DATA select the identifiers of the component, which the document rule reads', () => {
        const start = queries.indexOf('const BRANCH_GQL_DATA = `')
        const doc = queries.slice(start, queries.indexOf('\n`', start))
        const details = doc.slice(doc.indexOf('componentDetails {'))
        expect(details.slice(0, details.indexOf('}\n') + 1)).toContain('identifiers { idType idValue }')
    })
})
