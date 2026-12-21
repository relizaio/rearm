import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-22 rows 15 and 16 (3.6 item 3): the Gaps view, the list under a group and the bulk walk's pin, on the
 * ReleaseView source (no vue-tsc runs on <script setup>; the releaseViewBulkWiring.spec.ts precedent).
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .split('\n')
    .map(l => l.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

function functionBody (name: string): string {
    const start = code.search(new RegExp(`\\n(async )?function ${name} \\(`))
    if (start < 0) throw new Error(`no function ${name} in ReleaseView.vue`)
    const rest = code.slice(start + 1)
    const next = rest.search(/\n(async )?function /)
    return next < 0 ? rest : rest.slice(0, next)
}

describe('the Gaps view in ReleaseView (FDAW-22)', () => {
    it('is the third view mode, rendering SupportGapEditor at the readiness fact', () => {
        expect(code).toMatch(/const sbomViewMode: Ref<'list' \| 'tree' \| 'gaps'> = ref\('list'\)/)
        expect(code).toMatch(/async function handleSbomViewModeChange \(mode: 'list' \| 'tree' \| 'gaps'\)/)
        expect(code).toContain('<n-radio-button value="gaps" label="Gaps" />')
        expect(code).toMatch(/const sbomGapsFact: Ref<SupportGapFact> = ref\('SUPPORT_DATA'\)/)
        const tag = code.slice(code.indexOf('<SupportGapEditor'), code.indexOf('/>', code.indexOf('<SupportGapEditor')))
        expect(tag).toMatch(/:can-write-org="canWriteOrg"/)
        expect(tag).toMatch(/:initial-fact="sbomGapsFact"/)
        expect(tag).toMatch(/@show-components="onGapShowComponents"/)
        expect(tag).toMatch(/@open-bulk="onGapOpenBulk"/)
        expect(tag).toMatch(/@open-rule="onGapOpenRule"/)
    })

    it('Show components narrows the list in one step and switches to it', () => {
        const body = functionBody('onGapShowComponents')
        expect(body).toMatch(/sbomPaging\.showGap\(filter, attestationOf\(fact, group\), chipLabel\(fact, group\)\)/)
        expect(body).toMatch(/sbomViewMode\.value = 'list'/)
    })

    it('the Showing line names the applied group, with Clear, outside the view-mode chain', () => {
        const at = code.indexOf('data-testid="sbom-gap-showing"')
        expect(at).toBeGreaterThan(0)
        const block = code.slice(code.lastIndexOf('<div', at), code.indexOf('</div>', at))
        expect(block).toMatch(/v-if="sbomAppliedGapLabel"/)
        expect(block).toContain('Showing: {{ sbomAppliedGapLabel }}')
        expect(block).toMatch(/@click="clearSbomGap">Clear</)
        expect(functionBody('clearSbomGap')).toContain('sbomPaging.clearGap()')
    })

    it('a gap makes the filter active, and its empty page never claims every component is disclosed', () => {
        expect(code).toMatch(/sbomAppliedFilter\.value !== 'ALL' \|\| !!sbomAppliedSearch\.value \|\| sbomAppliedGap\.value !== null/)
        expect(code).toMatch(/<template v-if="sbomAppliedGap">\{\{ GAP_EMPTY_LIST_TEXT \}\}<\/template>\s*<template v-else-if="sbomAppliedFilter === 'UNATTESTED' && !sbomPaging\.viewFiltersApplied\.value">\s*Every component in this release has a support disclosure\./)
    })

    it('the bulk walk runs under the applied gap and pins it with its label', () => {
        const collect = functionBody('collectBulkTargets')
        expect(collect).toMatch(/bulk\.collect\(graphqlClient as any, updatedRelease\.value\.uuid,\s*sbomAppliedFilter\.value, sbomAppliedSearch\.value, sbomAppliedGap\.value\)/)
        expect(collect).toMatch(/gap: sbomAppliedGap\.value, gapLabel: sbomAppliedGapLabel\.value/)
        expect(code).toMatch(/const emptyBulkSelection = [\s\S]*?gap: null, gapLabel: null/)
        const from = code.indexOf('Filter <strong>{{ bulkAppliedLabel }}</strong>')
        const confirm = code.slice(from, code.indexOf('There is no bulk undo.', from))
        expect(confirm).toMatch(/v-if="bulkCollected\.gap"[^>]*>, group\s*<strong>\{\{ bulkCollected\.gapLabel \}\}<\/strong>/)
    })

    it('the Shown components needs note names the group', () => {
        expect(code).toContain('needsShownNote(filterLabel(sbomAppliedFilter.value), sbomAppliedGapLabel.value)')
    })

    it('Bulk assessment opens the dialog half with the group\'s selector; Make a rule opens SBOM Rules', () => {
        const bulk = functionBody('onGapOpenBulk')
        expect(bulk).toMatch(/openBulkAttest\(half\)/)
        expect(bulk).toMatch(/half === 'supplier' \? bulkSupplierSelector : bulkSelector/)
        expect(functionBody('onGapOpenRule')).toMatch(/router\.push\(ruleRouteOf\(org, prefill\)\)/)
    })
})
