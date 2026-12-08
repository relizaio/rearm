import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { withoutComments } from '@/utils/specText'

/**
 * SAFE-71 u6: wiring of the SBOM list's Findings and Safety columns and filters in ReleaseView.vue
 * (REQ-7102, REQ-7111, REQ-7114). Imports and bindings only; the rules and cells are tested in
 * sbomComponentColumns.spec.ts and sbomComponentColumnsRender.spec.ts. There is no vue-tsc, so a
 * helper the page uses without importing is a ReferenceError only at runtime.
 */
const code = withoutComments(readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8'))

const importBlockOf = (text: string) => (text.match(/^import\s[^;]*?\sfrom\s+'[^']+'/gms) || []).join('\n')

function expectImportedAndUsed (name: string) {
    expect(code).toMatch(new RegExp(`\\b${name}\\b(?![^\\n]*from ')`))
    expect(importBlockOf(code)).toMatch(new RegExp(`\\b${name}\\b`))
}

/** The opening tag that carries the given attribute text. */
function tagWith (attr: string): string {
    const at = code.indexOf(attr)
    expect(at).toBeGreaterThan(-1)
    const start = code.lastIndexOf('<', at)
    const end = code.indexOf('>', at)
    return code.slice(start, end + 1)
}

describe('ReleaseView SBOM findings and safety wiring (SAFE-71)', () => {
    it.each(['sbomExtraColumns', 'sbomComponentGraphRoute', 'FINDINGS_FILTER_OPTIONS', 'SAFETY_FILTER_OPTIONS',
        'BULK_NEEDS_ALL_TEXT', 'safetyIncompleteText'])('imports %s, which it uses', (name) => {
        expectImportedAndUsed(name)
    })

    it('the findings select binds the findings control and reloads', () => {
        const t = tagWith('data-testid="sbom-findings-filter"')
        expect(t).toContain('v-model:value="sbomPaging.findingsFilter.value"')
        expect(t).toContain('@update:value="onSbomFilterChange"')
        expect(t).toContain('v-if="sbomViewMode === \'list\' && sbomPaging.extended.value"')
        expect(t).toContain(':options="FINDINGS_FILTER_OPTIONS"')
        expect(t).toContain('aria-label="Findings filter"')
    })

    it('the safety select binds the safety control and reloads, only when safety is readable', () => {
        const t = tagWith('data-testid="sbom-safety-filter"')
        expect(t).toContain('v-model:value="sbomPaging.safetyFilter.value"')
        expect(t).toContain('@update:value="onSbomFilterChange"')
        expect(t).toContain('v-if="sbomViewMode === \'list\' && sbomPaging.safetyReadable.value"')
        expect(t).toContain(':options="SAFETY_FILTER_OPTIONS"')
        expect(t).toContain('aria-label="Safety filter"')
    })

    it('the bulk buttons and the org-write sentence hide while a new filter is applied; the bulk line shows', () => {
        const attestAll = code.slice(code.lastIndexOf('<n-button', code.indexOf('Attest all shown')), code.indexOf('Attest all shown'))
        expect(attestAll).toContain('!sbomPaging.viewFiltersApplied.value')
        expect(tagWith('data-testid="bulk-assessment"')).toContain('!sbomPaging.viewFiltersApplied.value')
        expect(tagWith('data-testid="attest-all-org-write"')).toContain('!sbomPaging.viewFiltersApplied.value')
        const needsAll = tagWith('data-testid="sbom-bulk-needs-all"')
        expect(needsAll).toContain('isWritable && sbomPaging.viewFiltersApplied.value')
        expect(code).toMatch(/data-testid="sbom-bulk-needs-all"[^>]*>\s*\{\{ BULK_NEEDS_ALL_TEXT \}\}/)
    })

    it('the incomplete line shows when safety is readable and there is a text', () => {
        const t = tagWith('data-testid="sbom-safety-incomplete"')
        expect(t).toContain('sbomPaging.safetyReadable.value')
        expect(t).toContain('safetyIncompleteText(sbomPaging.safetyIncompleteReasons.value) !== null')
        expect(t).toContain('overflow-wrap: anywhere')
    })

    it('sbomFilterIsActive and the support-disclosure sentence follow the new filters', () => {
        const active = code.slice(code.indexOf('const sbomFilterIsActive'), code.indexOf('const sbomAttestationFilterOptions'))
        expect(active).toContain('sbomPaging.viewFiltersApplied.value')
        const sentence = code.indexOf('Every component in this release has a support disclosure.')
        const vIf = code.slice(code.lastIndexOf('<template', sentence), sentence)
        expect(vIf).toContain('!sbomPaging.viewFiltersApplied.value')
    })

    it('sbomComponentsTableFields is computed and splices the new columns between support and artifacts', () => {
        const start = code.indexOf('const sbomComponentsTableFields')
        expect(code.slice(start, start + 120)).toMatch(/= computed\(/)
        const block = code.slice(start)
        const support = block.indexOf('key: \'support\'')
        const extra = block.indexOf('sbomExtraColumns(')
        const artifacts = block.indexOf('key: \'artifacts\'')
        expect(support).toBeGreaterThan(-1)
        expect(extra).toBeGreaterThan(support)
        expect(artifacts).toBeGreaterThan(extra)
        expect(block.slice(extra, artifacts)).toContain(
            'sbomExtraColumns({ extended: sbomPaging.extended.value, safetyReadable: sbomPaging.safetyReadable.value, findingsHref })')
        expect(code).toMatch(/sbomComponentGraphRoute\(updatedRelease\.value\?\.uuid, row\)/)
        expect(code).toMatch(/router\.resolve\(loc\)\.href/)
    })
})
