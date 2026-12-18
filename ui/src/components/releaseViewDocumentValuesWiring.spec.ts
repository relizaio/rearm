import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-277 (FDAW-266 3.2.1, D-2 option C): the overlay editor shows the release SBOM's supplier and licence beside
 * the person's, the vendored editor its supplier, licence and description, each with the precedence sentence.
 * ReleaseView is not mounted by any spec, so its wiring is read from the source, as releaseViewAttestWiring does.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n')
    .map(l => l.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

function functionBody (name: string): string {
    const start = code.indexOf(`async function ${name} (`)
    if (start < 0) return ''
    const rest = code.slice(start + 1)
    const next = rest.search(/\n(async )?function /)
    return next < 0 ? rest : rest.slice(0, next)
}

function modal (testid: string): string {
    const start = code.indexOf(`data-testid="${testid}"`)
    return code.slice(start, code.indexOf('</n-modal>', start))
}

/** The form item whose label is `label`, up to its closing tag. */
function formItem (block: string, label: string): string {
    const start = block.indexOf(`<n-form-item label="${label}"`)
    expect(start, label).toBeGreaterThan(-1)
    return block.slice(start, block.indexOf('</n-form-item>', start))
}

describe('the document values are wired into ReleaseView', () => {
    it('imports the line component and the sentences', () => {
        expect(source).toMatch(/import DocumentValueLine from '@\/components\/DocumentValueLine\.vue'/)
        expect(source).toMatch(/import\s+\{[^}]*\bOVERLAY_PRECEDENCE_SENTENCE\b[^}]*\bVENDORED_PRECEDENCE_SENTENCE\b[^}]*\}\s+from\s+'@\/utils\/documentValues'/)
        expect(code.match(/<DocumentValueLine\b/g)).toHaveLength(5)
    })

    it('shows the SBOM supplier and licence under the overlay editor fields, from the editor read', () => {
        const b = modal('overlay-editor')
        expect(formItem(b, 'Third-party supplier'))
            .toContain('<DocumentValueLine :values="overlayDocumentValues" field="suppliers" />')
        expect(formItem(b, 'Third-party licence (SPDX expression)'))
            .toContain('<DocumentValueLine :values="overlayDocumentValues" field="licences" />')
        expect(b).toContain('{{ OVERLAY_PRECEDENCE_SENTENCE }}')
        expect(b.indexOf('data-testid="overlay-precedence"')).toBeLessThan(b.indexOf('Third-party supplier'))
        const open = functionBody('openOverlayEditor')
        expect(open).toMatch(/overlayDocumentValues\.value = null/)
        expect(open).toMatch(/overlayDocumentValues\.value = loaded\.documentValues/)
        expect(open.indexOf('overlayDocumentValues.value = null')).toBeLessThan(open.indexOf('await loadComponentOverlay'))
    })

    it('shows the SBOM supplier, licence and description under the vendored editor fields, from its seed', () => {
        const b = modal('vendored-editor')
        expect(formItem(b, 'Supplier'))
            .toContain('<DocumentValueLine :values="vendoredEditorSeed.documentValues" field="suppliers" />')
        expect(formItem(b, 'Licence (SPDX)'))
            .toContain('<DocumentValueLine :values="vendoredEditorSeed.documentValues" field="licences" />')
        expect(formItem(b, 'Description'))
            .toContain('<DocumentValueLine :values="vendoredEditorSeed.documentValues" field="descriptions" />')
        expect(b).toContain('{{ VENDORED_PRECEDENCE_SENTENCE }}')
        expect(formItem(b, 'Origin')).not.toContain('DocumentValueLine')
    })
})
