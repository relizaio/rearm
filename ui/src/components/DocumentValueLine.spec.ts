// @vitest-environment happy-dom
//
// FDAW-277 (FDAW-266 3.2.1): the editors' "In this release's SBOM" line renders the uploaded SBOM's free text as
// literal text. A binding through v-html or innerHTML fails these cells.
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { withoutHtmlComments } from '@/utils/specText'
import DocumentValueLine from './DocumentValueLine.vue'

const values = {
    licences: ['<img src=x onerror=alert(1) data-x="licence">'],
    suppliers: ['<b data-x="supplier">Acme</b>', 'Beta'],
    descriptions: []
}

describe('DocumentValueLine', () => {
    it('shows the values as literal text, creating no element from them', () => {
        const w = mount(DocumentValueLine, { props: { values, field: 'suppliers' } })
        const line = w.find('[data-testid="overlay-document-value-suppliers"]')
        expect(line.element.textContent).toBe('In this release\'s SBOM: <b data-x="supplier">Acme</b>; Beta')
        for (const sel of ['img', 'b', '[data-x]']) expect(w.find(sel).exists()).toBe(false)
        w.unmount()
        const l = mount(DocumentValueLine, { props: { values, field: 'licences' } })
        expect(l.find('[data-testid="overlay-document-value-licences"]').element.textContent)
            .toBe('In this release\'s SBOM: <img src=x onerror=alert(1) data-x="licence">')
        expect(l.find('img').exists()).toBe(false)
        l.unmount()
    })

    it('says none for a field the SBOM leaves empty', () => {
        const w = mount(DocumentValueLine, { props: { values, field: 'descriptions' } })
        expect(w.find('[data-testid="overlay-document-value-descriptions"]').text()).toBe('In this release\'s SBOM: none')
        w.unmount()
    })

    it('renders nothing when no values were served', () => {
        const w = mount(DocumentValueLine, { props: { values: null, field: 'licences' } })
        expect(w.find('[data-testid="overlay-document-value-licences"]').exists()).toBe(false)
        expect(w.text()).toBe('')
        w.unmount()
    })
})

describe('DocumentValueLine.vue source', () => {
    const source = withoutHtmlComments(readFileSync(resolve(__dirname, 'DocumentValueLine.vue'), 'utf8'))
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .split('\n').map(l => l.replace(/(^|[^:])\/\/.*$/, '$1')).join('\n')

    it('binds the line by text interpolation only', () => {
        expect(source).toContain('{{ line }}')
        for (const re of [/\bv-html\b/, /\binnerHTML\b/, /\brender\s*[(:]/, /\bh\(/, /NTooltip/, /:title\b/]) {
            expect(source).not.toMatch(re)
        }
    })
})
