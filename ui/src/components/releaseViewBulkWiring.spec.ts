import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { escapeRegExp } from '@/utils/specText'
import { attributeOf, bulkFooter, findElements, textOf } from '@/utils/__fixtures__/bulkFooter'

/**
 * Import and wiring assertions for the bulk sweep, comment-aware.
 *
 * Same reason as its siblings: no vue-tsc, so an undefined identifier in <script setup> is a
 * runtime error the build ignores. Behaviour lives in useBulkAttest.spec.ts; this covers the
 * seam, and specifically the two things a sweep must not get wrong.
 */
const source = readFileSync(
    fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n')
    .map(l => l.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

/**
 * Throws rather than returning '' on a miss. The first version matched only `async
 * function`, so every assertion about the one plain function here passed against an empty
 * string -- a spec that reads as protection and checks nothing. A rename must fail loudly.
 */
function functionBody (name: string): string {
    const start = code.search(new RegExp(`\\n(async )?function ${name} \\(`))
    if (start < 0) throw new Error(`no function ${name} in ReleaseView.vue`)
    const rest = code.slice(start + 1)
    const next = rest.search(/\n(async )?function /)
    return next < 0 ? rest : rest.slice(0, next)
}

describe('the bulk sweep is wired into ReleaseView', () => {
    it.each([
        ['useBulkAttest', '@/utils/useBulkAttest'],
        ['validateBulkInput', '@/utils/useBulkAttest']
    ])('imports %s from %s', (symbol, module) => {
        expect(source).toMatch(new RegExp(
            `import\\s+\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+'${escapeRegExp(module)}'`))
    })

    it.each(['openBulkAttest', 'collectBulkTargets', 'runBulkAttest'])(
        'references %s in live code', (fn) => {
            const invoked = code.match(new RegExp(`(?<!function\\s{1,10})\\b${fn}\\s*\\(`, 'g')) || []
            const bound = code.match(new RegExp(`="\\s*${fn}\\s*"`, 'g')) || []
            expect(invoked.length + bound.length, `${fn} is dead`).toBeGreaterThan(0)
        })

    /**
     * THE one that matters. The sweep must walk the filter the LIST is showing, not the
     * live input boxes -- during the search debounce those differ, and sweeping what the box
     * says rather than what the operator can see is how the wrong set gets attested.
     */
    it('collects using the APPLIED filter and search, never the live inputs', () => {
        const body = functionBody('collectBulkTargets')
        expect(body).toContain('sbomAppliedFilter')
        expect(body).toContain('sbomAppliedSearch')
        expect(body, 'the live search input must not drive the sweep')
            .not.toContain('sbomSearchQueryInput')
    })

    /** One instant for the sweep, captured at confirmation rather than per write. */
    it('captures a single assessedAt before submitting', () => {
        const body = functionBody('runBulkAttest')
        expect(body).toMatch(/bulkAssessedAt\.value\s*=/)
        expect(body).toMatch(/assessedAt:\s*bulkAssessedAt\.value/)
    })

    /** The sweep moves the gauge; without this it reads as a failure. */
    it('refreshes the list and gauge after the sweep', () => {
        expect(functionBody('runBulkAttest')).toMatch(/loadSbomComponents\s*\(\s*true\s*\)/)
    })

    // A count alone cannot catch a filter that silently reset to All.
    it.each(['sbomAppliedFilter', 'sbomAppliedSearch', 'bulkCollected.sample', 'backlogTotal'])(
        'the confirmation shows %s', (token) => expect(source).toContain(token))

    /**
     * The walk is awaited while the modal stays closable, so a late collect can land on a
     * reopened form -- jumping to confirm with the previous search's ids while the screen
     * shows the current filter. The per-component modal in this same file already carries
     * this guard; it was not carried across.
     */
    it('fences the collect against a reopened modal', () => {
        expect(functionBody('collectBulkTargets')).toMatch(/gen\s*!==\s*bulkGen/)
    })

    /**
     * The confirmation must quote the filter the WALK used, in the operator's words --
     * "Not disclosed", not the wire value UNATTESTED. Read live instead, it can move
     * between collect and confirm: the search debounce reassigns the applied filter behind
     * the open modal.
     */
    it('pins the walked filter and search onto the selection itself', () => {
        const collect = functionBody('collectBulkTargets')
        expect(collect).toMatch(/filter:\s*sbomAppliedFilter\.value/)
        expect(collect).toMatch(/search:\s*sbomAppliedSearch\.value/)
        expect(source).toContain('bulkAppliedLabel')
        const confirm = source.slice(source.indexOf('components will be attested'), 600
            + source.indexOf('components will be attested'))
        expect(confirm, 'the raw enum must not reach operator-facing copy')
            .not.toContain('{{ sbomAppliedFilter }}')
    })

    /** FDAW-377: the element carrying a testid, from its opening tag to its first closing tag. */
    function elementWith (testid: string): string {
        const at = source.indexOf(`data-testid="${testid}"`)
        if (at < 0) throw new Error(`no ${testid} in ReleaseView.vue`)
        const open = source.lastIndexOf('<', at)
        const tag = /^<([\w-]+)/.exec(source.slice(open))![1]
        return source.slice(open, source.indexOf(`</${tag}>`, at) + tag.length + 3)
    }

    it('FDAW-377: the confirm shows the skip and withdrawn forecast lines', () => {
        const skips = elementWith('bulk-confirm-skips')
        expect(skips).toMatch(/v-if="bulkConfirmSkips"/)
        expect(skips).toContain('{{ bulkConfirmSkips }}')
        const withdrawn = elementWith('bulk-confirm-withdrawn')
        expect(withdrawn).toMatch(/v-if="bulkConfirmWithdrawn"/)
        expect(withdrawn).toContain('{{ bulkConfirmWithdrawn }}')
        expect(code).toMatch(/const bulkConfirmSkips = computed\(\(\) => bulkConfirmSkipLine\(/)
        expect(code).toMatch(/const bulkConfirmWithdrawn = computed\(\(\) => bulkConfirmWithdrawnLine\(/)
    })

    it('FDAW-377: the count line forecasts by sweep kind', () => {
        const count = elementWith('bulk-confirm-count')
        expect(count).toMatch(/<template v-if="bulkSupportKind === 'END_OF_SUPPORT'">\{\{ bulkEosCountLine \}\}<\/template>/)
        expect(count).toMatch(/<template v-else>\{\{ bulkForecast\.write \}\} of \{\{ bulkCollected\.backlogTotal \}\}/)
        expect(count).toContain('components will be attested.')
        expect(count, 'the count is the forecast, not the ids sent').not.toContain('bulkCollected.ids.length')
        expect(code).toMatch(/const bulkForecast: ComputedRef<SweepForecast> = computed\(\(\) => forecastSweep\(/)
    })

    it('FDAW-377: the result names attested skips and revived withdrawn rows', () => {
        const span = source.slice(source.lastIndexOf('<span', source.indexOf('data-testid="bulk-result-skipped-attested"')),
            source.indexOf('</span>', source.indexOf('data-testid="bulk-result-skipped-attested"')))
        expect(span).toContain('!bulkResult.concurrentWriteDetected')
        expect(span).toContain("{{ ' ' }}{{ bulkResult.skippedAttested }} skipped: already attested.")
        const act = source.indexOf('data-testid="bulk-result-act"')
        const withdrawn = source.indexOf('data-testid="bulk-result-withdrawn"')
        expect(act).toBeGreaterThan(0)
        expect(withdrawn, 'the withdrawn line follows the bulk-act line').toBeGreaterThan(act)
        expect(elementWith('bulk-result-withdrawn')).toContain('{{ bulkResultWithdrawn }}')
    })

    it('FDAW-377: the walked facts are pinned onto the selection', () => {
        expect(functionBody('collectBulkTargets')).toContain('walked: res.walked')
    })

    /**
     * concurrentWriteDetected is only sound when sweptFilter is the filter the walk ran
     * under. Passing the live ref instead can both suppress a genuine colleague race and
     * fire the "somebody else recorded them" accusation about a walk that was never
     * UNATTESTED.
     */
    it('submits under the filter the ids were collected with', () => {
        const body = functionBody('runBulkAttest')
        expect(body).toContain('bulkCollected.value.filter')
        expect(body, 'the live ref would be a different set').not.toContain('sbomAppliedFilter.value')
    })

    /**
     * The compose stage stays mounted for the whole walk, so the values validated before
     * "Review selection" are not necessarily the values sent. reason is a UI-only rule --
     * the server accepts a null reason -- so an unvalidated submit writes thousands of
     * attestations with no audit reason at all.
     */
    it('freezes the form during the walk and re-validates at the write', () => {
        const form = source.slice(source.indexOf('<n-form label-placement="top" '))
        // FDAW-14: and for a caller without organization write, whose support half is disabled
        expect(form.slice(0, 120)).toContain(':disabled="bulk.collecting.value || !canWriteOrg"')
        expect(functionBody('runBulkAttest')).toMatch(/bulkErrors\.value\.length/)
    })

    /**
     * naive-ui checks closeOnEsc independently of closable and maskClosable, so locking
     * those two does not stop Esc from dismissing the modal mid-sweep -- discarding the
     * only report of what a no-undo write did. SignUpFlow.vue already sets this.
     */
    it('cannot be dismissed with Esc while writing', () => {
        expect(source).toContain(':close-on-esc="!bulk.submitting.value"')
    })

    /**
     * A refresh failure is not a write failure. Unguarded, it pops a bare red "Error" over
     * "800 attested." and the operator cannot tell which half went wrong. The per-component
     * path in this same file already separates them.
     */
    it('reports a failed post-sweep refresh separately from the write', () => {
        const body = functionBody('runBulkAttest')
        expect(body).toMatch(/try\s*\{[\s\S]*loadSbomComponents\(true\)[\s\S]*\}\s*catch/)
    })

    /**
     * unknownOutcomes exists so the four counters cannot silently stop summing. If nothing
     * renders it, a server that renames an outcome reports "0 attested." over components
     * that were written -- the exact failure the counter was added to catch.
     */
    it('renders unknownOutcomes rather than computing it into a void', () => {
        const done = source.slice(source.indexOf('<!-- DONE:'))
        expect(done, 'it must be rendered, not merely mentioned')
            .toContain('v-if="bulkResult.unknownOutcomes"')
        expect(done).toContain('({{ bulkResult.unknownOutcomes }} of them)')
    })

    /**
     * An aborted sweep that wrote nothing must not render as a green success, and the
     * "re-running is safe" advice must not be attached to a drifted server, where re-running
     * can never work.
     */
    it('does not paint an aborted sweep green, or promise a retry that cannot work', () => {
        const done = source.slice(source.indexOf('<!-- DONE:'))
        expect(done.slice(0, 400), 'the banner type must consult aborted').toContain('bulkResult.aborted')
        const errAlert = done.slice(done.indexOf('{{ bulkResult.error }}'))
        expect(errAlert.slice(0, 300)).toContain('v-if="bulkResult.retryable"')
    })

    /**
     * The composable owns the refusal message ("more than the 5000 a browser sweep will
     * attempt") and clears it only inside collect/submit -- so reopening after narrowing
     * the filter would show a fresh empty form still carrying the old refusal.
     */
    it('clears the composable error when the modal reopens', () => {
        expect(functionBody('openBulkAttest')).toContain('bulk.error.value = null')
    })

    /** party is exported on the BOM; a mis-set attribution is invisible without this. */
    it('shows party and the audit reason at the last checkpoint', () => {
        const confirm = source.slice(source.indexOf('<!-- CONFIRM'), source.indexOf('<!-- DONE:'))
        expect(confirm).toContain('partyLabel(bulkForm.party)')
        expect(confirm).toContain('bulkForm.reason')
    })

    /**
     * "Stop after this batch" says re-running completes the remainder, but the only way back
     * in is openBulkAttest. Wiping the form there would make the operator retype the whole
     * attestation, so half of one sweep could carry a different justification than the other.
     */
    it('keeps the form when reopening after a deliberate stop', () => {
        const body = functionBody('openBulkAttest')
        expect(body).toMatch(/stoppedEarly/)
        expect(body).toMatch(/if \(!resuming\) Object\.assign\(bulkForm/)
    })

    it('surfaces SKIPPED_ATTESTED rather than hiding it', () => {
        expect(source).toContain('concurrentWriteDetected')
    })
})

/**
 * FDAW-150 W-1: the bulk dialog prints words, not the stored level or the bulk-act uuid. The
 * label rule is tested in supportAttestationInput.spec.ts (levelOfSupportLabel); this pins the seam.
 */
describe('the bulk dialog prints labels, not raw values', () => {
    it('both Review blocks print the level through levelOfSupportLabel', () => {
        expect(code.split('levelOfSupportLabel(bulkForm.levelOfSupport)').length - 1).toBe(2)
        expect(code).not.toContain("bulkForm.levelOfSupport || 'not stated'")
    })

    it('the done stage keeps the bulk-act uuids out of the text, in data-bulk-acts', () => {
        const element = code.match(/<div[^>]*data-testid="bulk-result-act"[\s\S]*?<\/div>/)?.[0]
        if (!element) throw new Error('no bulk-result-act element in ReleaseView.vue')
        const openTag = element.slice(0, element.indexOf('>') + 1)
        const text = element.slice(openTag.length)
        expect(openTag).toContain(':data-bulk-acts=')
        expect(text).not.toContain('bulkActs.join')
        expect(text).not.toContain('Bulk act')
        expect(text).toContain('Recorded as one bulk change.')
    })

    it('the editor and the bulk dialog bind the level table from supportAttestationInput', () => {
        expect(code).toMatch(/import\s*\{[^}]*\bLEVEL_OF_SUPPORT_OPTIONS\b[^}]*\}\s*from\s*'@\/utils\/supportAttestationInput'/)
        expect(code).toMatch(/import\s*\{[^}]*\blevelOfSupportLabel\b[^}]*\}\s*from\s*'@\/utils\/supportAttestationInput'/)
        expect(code.split(':options="LEVEL_OF_SUPPORT_OPTIONS"').length - 1).toBe(2)
        expect(code).not.toMatch(/const LEVEL_OPTIONS\s*[:=]/)
    })
})

/**
 * The done stage names every entry not written (SCORE-61). The rules are tested in
 * useBulkAttest.spec.ts (groupNotWritten); this pins the seam: the labels travel from the
 * walk onto the selection, the computed feeds the template, and the template only renders.
 */
describe('the done stage names every entry not written', () => {
    const doneStart = source.indexOf('<!-- DONE:')
    const done = source.slice(doneStart, source.indexOf('<template #footer>', doneStart))

    it.each([
        ['groupNotWritten', '@/utils/useBulkAttest'],
        ['NCollapse', 'naive-ui'],
        ['NCollapseItem', 'naive-ui']
    ])('imports %s from %s', (symbol, module) => {
        expect(source).toMatch(new RegExp(
            `import\\s+\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+'${escapeRegExp(module)}'`))
    })

    it('starts every selection with empty labels', () => {
        expect(code).toMatch(/const emptyBulkSelection = [\s\S]*?labels:\s*\{\}/)
    })

    it('pins the walk\'s labels onto the selection beside the ids', () => {
        expect(functionBody('collectBulkTargets')).toMatch(/labels:\s*res\.labels/)
    })

    it('computes the groups from the pinned ids, the outcome and the pinned labels', () => {
        const m = code.match(/const bulkNotWritten\b[\s\S]*?groupNotWritten\(([^)]*)\)/)
        expect(m, 'no bulkNotWritten computed calling groupNotWritten').not.toBeNull()
        const args = (m?.[1] ?? '').split(',').map(a => a.trim())
        expect(args).toEqual(['bulkCollected.value.ids', 'bulkResult.value', 'bulkCollected.value.labels'])
    })

    it('renders one collapsed item per group, each entry by name and detail, as text', () => {
        expect(done).toContain('Not written')
        expect(done).toContain('v-for="g in bulkNotWritten"')
        expect(done).toContain('n-collapse-item')
        expect(done).toContain(':title="g.title"')
        expect(done).toContain('g.explanation')
        expect(done).toContain('v-for="e in g.entries"')
        expect(done).toContain('e.label')
        expect(done).toContain('e.detail')
        // Names and messages come from the SBOM and the server.
        expect(done).not.toContain('v-html')
    })

    it('agrees the headline\'s noun with its count', () => {
        expect(done).toContain("bulkResult.skippedRoot === 1 ? 'component' : 'components'")
    })
})

// FDAW-170 (architecture round 2, 3.2, T-3): the footer is a plain flex div, not n-space. naive-ui 2.45.x NSpace wraps
// every child in a div with the same key, and Vue's keyed diff leaves dead Review selection buttons behind on Back.
describe('the bulk modal footer holds one primary action at a time (FDAW-170)', () => {
    const { roots, scopedStyle } = bulkFooter()

    it('has a single root, a div with class bulk-modal-footer', () => {
        expect(roots).toHaveLength(1)
        expect(roots[0].tag).toBe('div')
        expect((attributeOf(roots[0], 'class') || '').split(/\s+/)).toContain('bulk-modal-footer')
    })

    it('holds no n-space', () => {
        expect(findElements(roots[0], n => n.tag === 'n-space' || n.tag === 'NSpace')).toHaveLength(0)
    })

    it('has exactly two Review selection buttons, one per tab, each with its testid', () => {
        const review = findElements(roots[0], n => n.tag === 'n-button' && textOf(n) === 'Review selection')
        expect(review.map(n => attributeOf(n, 'data-testid')).sort()).toEqual(['bulk-supplier-review', 'bulk-support-review'])
    })

    it('keeps n-space medium spacing: .bulk-modal-footer has gap 8px 12px in the scoped style', () => {
        const css = scopedStyle.replace(/\s+/g, ' ')
        const rule = css.match(/\.bulk-modal-footer\s*\{([^}]*)\}/)
        expect(rule, 'no .bulk-modal-footer rule in the scoped style').not.toBeNull()
        expect(rule![1]).toMatch(/(^|[;\s])gap\s*:\s*8px\s+12px\s*(;|$)/)
    })
})

// FDAW-171 T-12: the needs lists, the ecosystem fields, errors after Review and the confirm stage's skip note.
describe('the bulk dialog says what to fill and for which components (FDAW-171)', () => {
    const template = source.slice(source.indexOf('<template>'), source.indexOf('<script lang="ts">'))
    const supportHalf = template.slice(template.indexOf("<div v-if=\"bulkStage === 'compose' && bulkTab === 'support'\">"),
        template.indexOf('<!-- CONFIRM of the Supplier half'))
    const supplierHalf = template.slice(template.indexOf("<div v-if=\"bulkStage === 'compose' && bulkTab === 'supplier'\">"),
        template.indexOf('<template #footer>'))

    it.each([
        ['BulkEcosystemFields', '@/components/BulkEcosystemFields.vue'],
        ['BulkNeedsList', '@/components/BulkNeedsList.vue']
    ])('imports %s', (symbol, module) => {
        expect(source).toMatch(new RegExp(`import\\s+${symbol}\\s+from\\s+'${escapeRegExp(module)}'`))
    })

    it('uses both components in the support and the supplier halves', () => {
        expect(supportHalf.length).toBeGreaterThan(100)
        expect(supplierHalf.length).toBeGreaterThan(100)
        for (const half of [supportHalf, supplierHalf]) {
            expect(half).toContain('<bulk-ecosystem-fields')
            expect(half).toContain('<bulk-needs-list')
        }
    })

    it.each(['placeholder="Ecosystem (purl type)', 'placeholder="Not stated"', 'placeholder="Unknown"',
        'Who the claim is about'])('no %s remains', (text) => {
        expect(source).not.toContain(text)
    })

    it.each([
        ['collectBulkTargets', 'bulkAttempted', 'bulkErrors'],
        ['collectSupplierCount', 'bulkSupplierAttempted', 'bulkSupplierErrors']
    ])('%s sets its attempted flag before the errors return', (fn, flag, errors) => {
        const body = functionBody(fn)
        const set = body.indexOf(`${flag}.value = true`)
        const stop = body.indexOf(`${errors}.value.length`)
        expect(set).toBeGreaterThan(0)
        expect(stop).toBeGreaterThan(set)
    })

    it('renders the error alerts only under the attempted flags', () => {
        expect(code).toMatch(/<template v-if="bulkAttempted">\s*<n-alert v-for="e in bulkErrors"/)
        expect(code).toMatch(/<template v-if="bulkSupplierAttempted">\s*<n-alert v-for="e in bulkSupplierErrors"/)
        expect(code.match(/<n-alert v-for="e in bulkErrors"/g)).toHaveLength(1)
        expect(code.match(/<n-alert v-for="e in bulkSupplierErrors"/g)).toHaveLength(1)
    })

    it('openBulkAttest resets both flags and calls refreshBulkNeeds()', () => {
        const body = functionBody('openBulkAttest')
        expect(body).toContain('bulkAttempted.value = false')
        expect(body).toContain('bulkSupplierAttempted.value = false')
        expect(body).toContain('refreshBulkNeeds()')
    })

    it('bulkNeedsGen occurs only in refreshBulkNeeds, besides its declaration (F-3)', () => {
        for (const fn of ['collectBulkTargets', 'collectSupplierCount', 'openBulkAttest', 'runBulkAttest',
            'runBulkSupplier']) {
            expect(functionBody(fn), fn).not.toContain('bulkNeedsGen')
        }
        const refresh = functionBody('refreshBulkNeeds')
        const all = code.match(/\bbulkNeedsGen\b/g) ?? []
        const inRefresh = refresh.match(/\bbulkNeedsGen\b/g) ?? []
        expect(code).toMatch(/let bulkNeedsGen = 0/)
        expect(all.length).toBe(inRefresh.length + 1)
    })

    it('refreshBulkNeeds clears bulkNeedsLoading in a finally guarded by its own generation', () => {
        const refresh = functionBody('refreshBulkNeeds')
        expect(refresh).toContain('const gen = ++bulkNeedsGen')
        expect(refresh).toMatch(/finally \{\s*if \(gen === bulkNeedsGen\) bulkNeedsLoading\.value = false/)
    })

    it('refreshes the needs when a support or supplier sweep ends', () => {
        expect(functionBody('runBulkAttest')).toMatch(/bulkStage\.value = 'done'\s*refreshBulkNeeds\(\)/)
        expect(functionBody('runBulkSupplier')).toMatch(/bulkStage\.value = 'done'\s*refreshBulkNeeds\(\)/)
    })

    it('the confirm summaries say whose component, never claim is about (round 3, T-12)', () => {
        expect(template.match(/whose component/g) ?? []).toHaveLength(2)
        expect(template).not.toContain('claim is about')
    })

    it('the confirm stage holds bulk-selector-skip-note fed by selectorSkipNote', () => {
        const notes = code.match(/data-testid="bulk-selector-skip-note">\s*\{\{ selectorSkipNote\(/g) ?? []
        expect(notes).toHaveLength(2)
        expect(code).toContain("selectorSkipNote('support', bulkSupportKind)")
        expect(code).toContain("selectorSkipNote('supplier')")
    })

    it('the Review buttons are not disabled by the errors; the confirm buttons are', () => {
        expect(code).toMatch(/:disabled="bulk\.collecting\.value \|\| !canWriteOrg"/)
        expect(code).toMatch(/:disabled="bulkSupplierCounting \|\| !canWriteOrg"/)
        expect(code).toMatch(/:disabled="bulk\.submitting\.value \|\| bulkSupplierErrors\.length > 0/)
        expect(code).toMatch(/:disabled="bulk\.submitting\.value \|\| bulkErrors\.length > 0/)
    })
})

// FDAW-396 (design 4 UI-4): the dialog title follows the half; the Missing hashes result screen turns the footer
// into Close until the dialog opens again or the half changes.
describe('the bulk dialog title and the Missing hashes result screen (FDAW-396)', () => {
    it('binds the modal title to bulkModalTitle, never the static support title', () => {
        expect(source).toContain(':title="bulkModalTitle"')
        expect(source).not.toContain('title="Bulk support assessment"')
        expect(code).toContain('bulkDialogTitle(bulkTab.value)')
    })

    it('listens to the panel\'s done event', () => {
        const tag = source.match(/<missing-hashes-panel\b[^>]*\/>/)?.[0] ?? ''
        expect(tag).toContain('@done="onHashesDone"')
    })

    it('openBulkAttest and the half watch reset bulkHashesDone', () => {
        expect(functionBody('openBulkAttest')).toContain('bulkHashesDone.value = false')
        const start = code.indexOf('watch(bulkTab')
        expect(start, 'no watch(bulkTab in ReleaseView.vue').toBeGreaterThan(-1)
        const body = code.slice(start, code.indexOf('\n})', start))
        expect(body).toContain('bulkHashesDone.value = false')
    })
})
