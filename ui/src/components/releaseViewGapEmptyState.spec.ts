// @vitest-environment happy-dom
//
// FDAW-22 row 15b, round 3 (3.7a text 4, T-3): the empty state of the release's component list, its own markup read
// from ReleaseView.vue and mounted. Under a gap it renders the gap empty list text, asserted as its literal bytes, and
// never the claim that every component is disclosed; under UNATTESTED with no gap it renders that claim.
import { describe, expect, it } from 'vitest'
import { defineComponent, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { findElements } from '@/utils/__fixtures__/bulkFooter'
import { GAP_EMPTY_LIST_TEXT } from '@/utils/supportGaps'

const DIRECTIVE = 7

/** The `<p v-if="sbomFilterIsActive">` of the list's empty state, as written in the file. Throws on a miss. */
function emptyStateMarkup (): string {
    const source = readFileSync(resolve(__dirname, 'ReleaseView.vue'), 'utf8')
    const ast: any = parseSfc(source).descriptor.template?.ast
    const found = findElements(ast, (n: any) => n.tag === 'p' && (n.props || []).some((p: any) =>
        p.type === DIRECTIVE && p.name === 'if' && p.exp?.content === 'sbomFilterIsActive'))
    if (found.length !== 1) throw new Error('expected one <p v-if="sbomFilterIsActive">, found ' + found.length)
    return found[0].loc.source
}

function render (gap: object | null, filter: string): string {
    const w = mount(defineComponent({
        template: '<div>' + emptyStateMarkup() + '</div>',
        setup: () => ({ sbomFilterIsActive: ref(true), sbomAppliedGap: ref(gap), sbomAppliedFilter: ref(filter),
            sbomPaging: { viewFiltersApplied: ref(false) }, GAP_EMPTY_LIST_TEXT }),
    }))
    const text = w.text().replace(/\s+/g, ' ').trim()
    w.unmount()
    return text
}

const DISCLOSED = 'Every component in this release has a support disclosure.'

describe('the component list empty state under a gap (FDAW-22 3.7a text 4)', () => {
    it('renders the gap empty list text, also under UNATTESTED, and never the disclosure claim', () => {
        const gap = { fact: 'SUPPORT_DATA', kind: 'MISSING', namespaceForm: 'TYPE', type: 'npm' }
        for (const filter of ['ALL', 'UNATTESTED']) {
            const text = render(gap, filter)
            expect(text).toBe('No components match this filter. The group may have changed since the Gaps view'
                + ' loaded; reload the Gaps view for the current counts.')
            expect(text).not.toContain(DISCLOSED)
        }
    })

    it('without a gap, UNATTESTED claims every component is disclosed and ALL says only that nothing matched', () => {
        expect(render(null, 'UNATTESTED')).toBe('No components match this filter. ' + DISCLOSED)
        expect(render(null, 'ALL')).toBe('No components match this filter.')
    })
})
