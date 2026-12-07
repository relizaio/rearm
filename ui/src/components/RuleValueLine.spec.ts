// @vitest-environment happy-dom
//
// FDAW-61 row 24 (ARCHITECTURE r3 3.4, F-3): the overlay editor's rule value line renders a rule's supplier and name,
// written by any organization writer, as literal text. A binding through v-html or innerHTML fails these cells.
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { withoutHtmlComments } from '@/utils/specText'
import RuleValueLine from './RuleValueLine.vue'

const ruleOverlay = {
    supplier: '<img src=x onerror=alert(1) data-x="supplier">',
    classification: '<i data-x="cls">c</i>',
    rules: [
        { field: 'SUPPLIER', name: '<b data-x="rule">x</b>', version: 2 },
        { field: 'CLASSIFICATION', name: '<svg onload=alert(1) data-x="crule">', version: 1 }
    ]
}

describe('RuleValueLine', () => {
    it('shows the supplier line as literal text, creating no element from it', () => {
        const w = mount(RuleValueLine, { props: { ruleOverlay, field: 'SUPPLIER' } })
        const line = w.find('[data-testid="overlay-rule-value-supplier"]')
        expect(line.exists()).toBe(true)
        expect(line.element.textContent)
            .toBe('Rule value: <img src=x onerror=alert(1) data-x="supplier">, from rule <b data-x="rule">x</b> v2')
        for (const sel of ['img', 'b', 'svg', '[data-x]']) expect(w.find(sel).exists()).toBe(false)
        w.unmount()
    })

    it('shows the classification line as literal text, creating no element from it', () => {
        const w = mount(RuleValueLine, { props: { ruleOverlay, field: 'CLASSIFICATION' } })
        const line = w.find('[data-testid="overlay-rule-value-classification"]')
        expect(line.element.textContent)
            .toBe('Rule value: <i data-x="cls">c</i>, from rule <svg onload=alert(1) data-x="crule"> v1')
        for (const sel of ['i', 'svg', '[data-x]']) expect(w.find(sel).exists()).toBe(false)
        w.unmount()
    })

    it('renders nothing beside a manual value', () => {
        const w = mount(RuleValueLine, { props: { ruleOverlay, field: 'SUPPLIER', manual: 'Beta' } })
        expect(w.find('[data-testid="overlay-rule-value-supplier"]').exists()).toBe(false)
        expect(w.text()).toBe('')
        w.unmount()
    })
})

describe('RuleValueLine.vue source', () => {
    const source = withoutHtmlComments(readFileSync(resolve(__dirname, 'RuleValueLine.vue'), 'utf8'))
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .split('\n').map(l => l.replace(/(^|[^:])\/\/.*$/, '$1')).join('\n')

    it('binds the line by text interpolation only', () => {
        expect(source).toContain('{{ line }}')
        for (const re of [/\bv-html\b/, /\binnerHTML\b/, /\brender\s*[(:]/, /\bh\(/, /NTooltip/, /:title\b/]) {
            expect(source).not.toMatch(re)
        }
    })
})
