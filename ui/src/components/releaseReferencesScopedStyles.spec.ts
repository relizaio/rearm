// TPF-333 F-1: a rule of a scoped style block reaches only the elements the component's own template
// draws. The References panel draws part of its content with h() inside n-data-table's column renders
// and n-popconfirm's slot, where Vue sets no scope attribute, so a scoped rule for such an element
// matches nothing in the browser (happy-dom applies no stylesheet, so no mounted spec can see it).
// These rows read the sources: every class of a scoped block is one the template writes, and no class
// given to h() is styled there.
import { readFileSync } from 'fs'
import { join } from 'path'
import { describe, expect, it } from 'vitest'

const FILES = ['ReleaseReferencesPanel.vue', 'ReleaseReferenceForm.vue']

function partsOf (file: string) {
    const src = readFileSync(join(process.cwd(), 'src/components', file), 'utf8')
    const scriptAt = src.indexOf('<script')
    const styleAt = src.indexOf('<style scoped>')
    expect(scriptAt).toBeGreaterThan(0)
    const template = src.slice(0, scriptAt)
    const script = src.slice(scriptAt, styleAt < 0 ? undefined : styleAt)
    const style = styleAt < 0 ? '' : src.slice(styleAt, src.indexOf('</style>', styleAt))
    const styled = new Set([...style.matchAll(/\.([A-Za-z][\w-]*)(?=[^{}]*\{)/g)].map(m => m[1]))
    const templateClasses = new Set([...template.matchAll(/\sclass="([^"]+)"/g)].flatMap(m => m[1].split(/\s+/)))
    const renderClasses = new Set([...script.matchAll(/\bclass:\s*'([^']+)'/g)].flatMap(m => m[1].split(/\s+/)))
    return { styled, templateClasses, renderClasses }
}

describe('scoped styles of the References tab reach what they style (F-1)', () => {
    for (const file of FILES) {
        it(`${file}: every class of the scoped block is written by the template`, () => {
            const { styled, templateClasses } = partsOf(file)
            expect(styled.size).toBeGreaterThan(0)
            for (const c of styled) expect(templateClasses.has(c), c).toBe(true)
        })

        it(`${file}: no class given to h() is styled by the scoped block`, () => {
            const { styled, renderClasses } = partsOf(file)
            for (const c of renderClasses) expect(styled.has(c), c).toBe(false)
        })
    }

    it('the panel gives classes to h(), so the second row has something to check', () => {
        const { renderClasses } = partsOf('ReleaseReferencesPanel.vue')
        expect([...renderClasses]).toEqual(expect.arrayContaining(['archive-confirm', 'reference-range', 'reference-scope-release']))
    })
})
