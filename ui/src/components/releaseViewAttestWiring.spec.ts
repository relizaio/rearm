import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { escapeRegExp } from '@/utils/specText'

/**
 * Import and call-site assertions for the attestation form, comment-aware.
 *
 * Same rationale as the coverage wiring spec: this repo has no vue-tsc, so an undefined
 * identifier in <script setup> is a runtime ReferenceError that `vite build` and the whole
 * vitest suite will happily pass -- which is exactly how the coverage gauge shipped a blank
 * tab. Behaviour lives in useAttestationForm.spec.ts; this covers the seam.
 *
 * Honest about the limit: this catches "removed or commented out", not "made conditional".
 */
const source = readFileSync(
    fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n')
    .map(l => l.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

/**
 * The whole body of a top-level function, rather than a fixed number of characters.
 *
 * The first version sliced 1400 chars from the declaration, and two assertions started
 * failing the moment saveAttestation grew -- reporting missing wiring that was present a few
 * lines further down. A guard that fails as the code it guards gets longer is a guard that
 * will be deleted.
 */
function functionBody (name: string): string {
    const start = code.indexOf(`async function ${name} (`)
    if (start < 0) return ''
    const rest = code.slice(start + 1)
    const next = rest.search(/\n(async )?function /)
    return next < 0 ? rest : rest.slice(0, next)
}

describe('the attestation form is wired into ReleaseView', () => {
    it.each([
        ['useAttestationForm', '@/utils/useAttestationForm'],
        ['loadSbomComponentSupportDetail', '@/utils/sbomComponentSupportDetail'],
        ['setSbomComponentSupportVars', '@/utils/setSbomComponentSupport']
    ])('imports %s from %s', (symbol, module) => {
        expect(source, `${symbol} is used but not imported -- the build will not catch this`)
            .toMatch(new RegExp(
                `import\\s+(type\\s+)?\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+'${escapeRegExp(module)}'`))
    })

    /**
     * "Used" means invoked OR bound as a template handler. Vue binds handlers by name --
     * `@click="saveAttestation"` with no parentheses -- so a call-site regex alone reports
     * a correctly-wired handler as dead. The first version of this test did exactly that
     * and failed on two working handlers.
     */
    it.each(['openAttestForm', 'saveAttestation', 'applyNothingPublished'])(
        'references %s in live code, not only declaring it', (fn) => {
            const invoked = code.match(new RegExp(`(?<!function\\s{1,10})\\b${fn}\\s*\\(`, 'g')) || []
            const bound = code.match(new RegExp(`="\\s*${fn}\\s*"`, 'g')) || []
            expect(invoked.length + bound.length,
                `${fn} is neither called nor bound to a handler -- it is dead`)
                .toBeGreaterThan(0)
        })

    /**
     * The write must refresh the gauge. The gauge only re-reads with the list, and an
     * attestation is precisely what moves it -- so a save that skipped this would succeed
     * while the number above the table stayed stale, which reads to an operator as a failure.
     */
    it('refreshes the list AND gauge after a successful save', () => {
        const save = functionBody('saveAttestation')
        expect(save, 'saveAttestation must force a reload so the gauge re-reads')
            .toMatch(/loadSbomComponents\s*\(\s*true\s*\)/)
    })

    /**
     * Notes must be rendered per milestone, not as one component-level box. The server
     * stores them against the staged milestone, so a single box discarded a notes-only edit
     * and mislabelled notes saved alongside one date.
     */
    it('renders notes per milestone rather than one component-level box', () => {
        expect(code).toContain('milestoneNotes[m.type]')
        expect(code).not.toContain('form.supportNotes')
    })

    // One supportNotes argument per call means two milestones must be serialised.
    it('serialises the writes rather than issuing one', () => {
        expect(functionBody('saveAttestation'))
            .toMatch(/for\s*\(\s*const\s+vars\s+of\s+sets/)
    })

    // A double-click on OK is the classic way a modal writes twice; under an audit trail
    // that shows up as two revisions for one intended edit.
    it('guards the save against a double submit', () => {
        expect(functionBody('saveAttestation')).toMatch(/attestSaving\.value/)
    })

    /**
     * A serialised save can land call 1 and fail call 2. Reporting that as a plain failure
     * makes the operator resubmit both, re-stamping the milestone that already landed.
     */
    it('folds completed writes into the baseline on a partial failure', () => {
        const save = functionBody('saveAttestation')
        expect(save, 'a partial save must not leave landed writes pending')
            .toMatch(/markSaved\s*\(\s*done\s*\)/)
    })

    // Root components are never attested: the server skips them and the gauge excludes them.
    it('does not offer the action on root components', () => {
        expect(code).toMatch(/isRoot[\s\S]{0,200}openAttestForm|openAttestForm[\s\S]{0,200}isRoot/)
    })
})

/** FDAW-14 row 16: organization write gates the support half, not the hash half. By source. */
describe('organization write gates the bulk support controls', () => {
    it('imports hasOrgWrite and orgWriteSentence and computes canWriteOrg with it', () => {
        expect(source).toMatch(/import\s+\{[^}]*\bhasOrgWrite\b[^}]*\}\s+from\s+'@\/utils\/orgWrite'/)
        expect(code).toMatch(/const canWriteOrg[^=]*= computed\(\(\)[^=]*=>\s*hasOrgWrite\(/)
        expect(code).toMatch(/orgWriteSentence\('Attest all shown'\)/)
    })

    it('renders Attest all shown disabled with the sentence for a caller without it', () => {
        const at = source.indexOf('Attest all shown\n')
        const button = source.slice(source.lastIndexOf('<n-button', at), at)
        expect(button).toContain(':disabled="!canWriteOrg"')
        expect(button).toContain('ATTEST_ALL_ORG_WRITE_SENTENCE')
        const line = source.slice(source.indexOf('data-testid="attest-all-org-write"') - 200,
            source.indexOf('data-testid="attest-all-org-write"') + 200)
        expect(line).toContain('!canWriteOrg')
        expect(line).toContain('{{ ATTEST_ALL_ORG_WRITE_SENTENCE }}')
    })

    it('offers Bulk assessment under isWritable, so a reader sees neither control', () => {
        const at = source.indexOf('data-testid="bulk-assessment"')
        const button = source.slice(source.lastIndexOf('<n-button', at), at)
        expect(button).toMatch(/v-if="[^"]*isWritable[^"]*"/)
        expect(button).not.toContain('canWriteOrg')
    })

    it('disables the support half with the sentence at its top, and leaves Missing hashes enabled', () => {
        const support = source.slice(source.indexOf("bulkStage === 'compose' && bulkTab === 'support'"))
        expect(support.slice(0, 400)).toContain('v-if="!canWriteOrg"')
        expect(support.slice(0, 400)).toContain('BULK_ASSESSMENT_ORG_WRITE_SENTENCE')
        expect(support).toContain(':disabled="bulk.collecting.value || !canWriteOrg"')
        const hashes = source.slice(source.indexOf("bulkStage === 'compose' && bulkTab === 'hashes'"))
        const block = hashes.slice(0, hashes.indexOf('</div>'))
        expect(block).toContain('<missing-hashes-panel')
        expect(block).not.toContain('canWriteOrg')
    })

    /**
     * The form inside the support half is disabled for a caller without organization write,
     * but "Review selection" is a separate footer button with its own :disabled -- disabling
     * the inputs does not stop a click on a button outside the form. Without !canWriteOrg
     * here too, that caller could still advance to the confirm stage with the form's defaults.
     */
    it('also disables Review selection for a caller without organization write', () => {
        const at = source.indexOf('Review selection</n-button>')
        const button = source.slice(source.lastIndexOf('<n-button', at), at)
        expect(button).toContain('!canWriteOrg')
    })
})

/** The body of a top-level function, sync or async. */
function anyFunctionBody (name: string): string {
    const at = code.search(new RegExp(`\\n(async )?function ${name} \\(`))
    if (at < 0) return ''
    const rest = code.slice(at + 1)
    const next = rest.slice(1).search(/\n(async )?function /)
    return next < 0 ? rest : rest.slice(0, next + 1)
}

/** The source of the element carrying data-testid `id`, from its opening tag's start. */
function elementAt (id: string, length = 600): string {
    const at = source.indexOf(`data-testid="${id}"`)
    if (at < 0) return ''
    return source.slice(source.lastIndexOf('<', at), at + length)
}

/** FDAW-15 row 14 (REQ-13) and FDAW-51 3.3.1, 3.3.2: the overlay editor, the panel and the vendored target. */
describe('the overlay UI is wired into ReleaseView', () => {
    it.each([
        ['loadComponentOverlay', '@/utils/overlayInput'],
        ['overlayEditorAccess', '@/utils/overlayInput'],
        ['saveComponentOverlay', '@/utils/overlayInput'],
        ['loadUnidentifiedComponents', '@/utils/vendoredComponents'],
        ['loadVendoredSupportDetail', '@/utils/vendoredComponents'],
        ['vendoredRowActions', '@/utils/vendoredComponents'],
        ['vendoredStateTag', '@/utils/vendoredComponents'],
        ['setVendoredComponentSupportVars', '@/utils/setSbomComponentSupport'],
        ['submitSupplierBySelector', '@/utils/bulkSelectorForm']
    ])('imports %s from %s', (symbol, module) => {
        expect(source).toMatch(new RegExp(
            `import\\s+(type\\s+)?\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+'${escapeRegExp(module)}'`))
    })

    it('pushes overlay-edit under the same isWritable and isRoot guard as Attest, so a root and a reader have none', () => {
        const at = code.indexOf("'data-testid': 'overlay-edit'")
        expect(at).toBeGreaterThan(0)
        expect(code.slice(at - 200, at)).toMatch(/if \(isWritable\.value && !row\.component\?\.isRoot\) \{/)
        expect(code.slice(at, at + 200)).toContain('openOverlayEditor(row)')
        // After Attest, in the same els.
        expect(code.indexOf('openAttestForm(row)')).toBeLessThan(at)
    })

    it('opens the editor read-only with the sentence for a caller without organization write', () => {
        expect(code).toMatch(/const overlayAccess = computed\(\(\) => overlayEditorAccess\(canWriteOrg\.value\)\)/)
        const alert = elementAt('overlay-org-write', 120)
        expect(alert).toMatch(/^<n-alert v-if="overlayAccess\.readOnly"/)
        expect(alert).toContain('{{ overlayAccess.sentence }}')
        const editor = source.slice(source.indexOf('data-testid="overlay-editor"'), source.indexOf('data-testid="overlay-save"'))
        expect(editor).toContain('<n-form label-placement="top" :disabled="overlayAccess.readOnly">')
        expect(editor).toContain('<n-button v-if="!overlayAccess.readOnly"')
        expect(anyFunctionBody('saveOverlay')).toMatch(/overlayAccess\.value\.readOnly/)
    })

    it('renders the panel under the SBOM list, fed on the SBOM tab, with the server\'s values as text', () => {
        expect(source.indexOf('data-testid="unidentified-components"'))
            .toBeGreaterThan(source.indexOf(':columns="sbomComponentsTableFields"'))
        expect(anyFunctionBody('handleBomSubTabSwitch')).toMatch(/loadVendoredPanel\(\)/)
        expect(anyFunctionBody('loadVendoredPanel')).toMatch(/loadUnidentifiedComponents\(/)
        expect(source).toMatch(/:title="vendoredPanelTitle\(vendoredRows\)"/)
        expect(source).toContain('{{ vendoredStateTag(v) }}')
        expect(source.match(/v-html/g)?.length ?? 0).toBe(1)
    })

    it('the panel\'s empty text and its no-SBOM note come from vendoredComponents (FDAW-98 row 13)', () => {
        const panel = source.slice(source.indexOf('data-testid="unidentified-components"'),
            source.indexOf('<n-tab-pane name="hbomSub"'))
        expect(panel.match(/<p v-if="[^"]*"/g)).toEqual([
            '<p v-if="!vendoredError && !vendoredRows.length"',
            '<p v-if="vendoredNoSbomNote(vendoredRows, updatedRelease.componentDetails?.type)"'])
        expect(panel.match(/\{\{ VENDORED_[A-Z_]+ \}\}/g))
            .toEqual(['{{ VENDORED_ORG_WRITE_SENTENCE }}', '{{ VENDORED_EMPTY_TEXT }}', '{{ VENDORED_NO_SBOM_NOTE }}'])
        expect(panel.indexOf('{{ VENDORED_NO_SBOM_NOTE }}')).toBeGreaterThan(panel.indexOf('</table>'))
        expect(source).not.toContain('carries an identifier')
        for (const symbol of ['VENDORED_EMPTY_TEXT', 'VENDORED_NO_SBOM_NOTE', 'vendoredNoSbomNote']) {
            expect(source).toMatch(new RegExp(
                `import\\s+\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+'@/utils/vendoredComponents'`))
        }
    })

    it.each(['describe', 'attest', 'remove'])('the panel\'s %s goes through vendoredRowActions with isWritable and canWriteOrg', (a) => {
        expect(code).toMatch(/actions: vendoredRowActions\(v, isWritable\.value, canWriteOrg\.value\)/)
        expect(source).toContain('<tr v-for="{ v, actions } in vendoredRowsView"')
        const button = source.slice(source.lastIndexOf('<n-button', source.indexOf(`data-testid="vendored-${a}"`)),
            source.indexOf(`data-testid="vendored-${a}"`) + 200)
        expect(button).toContain(`v-if="actions.${a}.shown"`)
        expect(button).toContain(`:disabled="actions.${a}.disabled"`)
    })

    it('seeds Describe from the re-read description and saves only a change', () => {
        const open = anyFunctionBody('openVendoredDescribe')
        expect(open).toMatch(/vendoredDescribeFormOf\(seed\.stored\)/)
        expect(open).not.toMatch(/vrow\.overlay/)
        const save = anyFunctionBody('saveVendoredDescription')
        expect(save).toMatch(/!vendoredFormSends\.value/)
        expect(save).toMatch(/vendoredEditorSeed\.value\?\.stored/)
        expect(save).toMatch(/if \(gen === vendoredEditorGen\) vendoredEditorOpen\.value = false/)
        expect(anyFunctionBody('saveOverlay')).toMatch(/if \(gen === overlayGen\) overlayModalOpen\.value = false/)
    })

    it('refetches the panel after every mutation', () => {
        expect(anyFunctionBody('saveVendoredDescription')).toMatch(/loadVendoredPanel\(\)/)
        expect(anyFunctionBody('confirmVendoredRemove')).toMatch(/loadVendoredPanel\(\)/)
        expect(functionBody('saveAttestation')).toMatch(/kind === 'vendored'\) await loadVendoredPanel\(\)/)
    })

    it('openVendoredAttestForm seeds through loadVendoredSupportDetail under the shared attestGen', () => {
        const open = anyFunctionBody('openVendoredAttestForm')
        expect(open).toContain('loadVendoredSupportDetail(')
        expect(open).not.toContain('loadSbomComponentSupportDetail')
        expect(open).not.toContain('getReleaseSbomComponentGraph')
        expect(open).toMatch(/const gen = \+\+attestGen/)
        const afterAwait = open.slice(open.indexOf('await loadVendoredSupportDetail'))
        expect(afterAwait).toMatch(/^[\s\S]{0,200}if \(gen !== attestGen\) return/)
        expect(anyFunctionBody('cancelAttest')).toMatch(/attestGen \+= 1/)
    })

    it('saves the vendored target through setVendoredComponentSupportVars, and titles the modal by target', () => {
        const save = functionBody('saveAttestation')
        expect(save).toMatch(/if \(target\.kind === 'vendored'\) await setVendoredComponentSupportVars\(/)
        expect(save).toMatch(/else await setSbomComponentSupportVars\(/)
        expect(source).toContain("'Record support attestation (vendored component)'")
    })
})

/** FDAW-61 row 24 (REQ-13, ARCHITECTURE r3 3.4, 3.4.1, F-3): the classification and the rule value lines. */
describe('the overlay editor\'s classification and rule value lines are wired into ReleaseView', () => {
    const block = (): string => {
        const start = code.indexOf('data-testid="overlay-editor"')
        return code.slice(start, code.indexOf('</n-modal>', start))
    }

    it('imports RuleValueLine and the classification options', () => {
        expect(source).toMatch(/import RuleValueLine from '@\/components\/RuleValueLine\.vue'/)
        expect(source).toMatch(/import\s+\{[^}]*\bOVERLAY_CLASSIFICATION_OPTIONS\b[^}]*\}\s+from\s+'@\/utils\/overlayRules'/)
        expect(code).toMatch(/const OVERLAY_CLASSIFICATION_SELECT_OPTIONS = OVERLAY_CLASSIFICATION_OPTIONS\.map\(/)
    })

    it('renders exactly two rule value lines in the overlay modal, one per field, beside the stored MANUAL value', () => {
        const b = block()
        const tags = b.match(/<RuleValueLine[^>]*\/>/g) ?? []
        expect(tags).toHaveLength(2)
        expect(tags[0]).toContain('field="SUPPLIER"')
        expect(tags[0]).toContain(':manual="overlayStored?.supplier"')
        expect(tags[0]).toContain(':rule-overlay="overlayRuleOverlay"')
        expect(tags[1]).toContain('field="CLASSIFICATION"')
        expect(tags[1]).toContain(':manual="overlayStored?.classification"')
        expect(tags[1]).toContain(':rule-overlay="overlayRuleOverlay"')
        const outside = tags.reduce((rest, t) => rest.replace(t, ''), b)
        expect(outside).not.toMatch(/ruleOverlay|overlayRuleOverlay/i)
        expect(code.match(/<RuleValueLine\b/g)).toHaveLength(2)
    })

    it('shows the Classification form item in the modal only when the read was not degraded', () => {
        const b = block()
        const item = b.slice(b.lastIndexOf('<n-form-item', b.indexOf('data-testid="overlay-classification"')))
        expect(item).toMatch(/^<n-form-item v-if="!overlayDegraded" label="Classification"/)
        const select = item.slice(item.indexOf('<n-select'), item.indexOf('/>', item.indexOf('<n-select')))
        expect(select).toContain('v-model:value="overlayForm.classification"')
        expect(select).toContain(':options="OVERLAY_CLASSIFICATION_SELECT_OPTIONS"')
        expect(select).not.toMatch(/render-label|render-option|renderLabel|renderOption/)
        expect(b.indexOf('data-testid="overlay-classification"')).toBeGreaterThan(b.indexOf('Third-party licence'))
    })

    it('keeps the read\'s degraded flag and rule overlay, and sends by it', () => {
        const open = anyFunctionBody('openOverlayEditor')
        expect(open).toMatch(/overlayRuleOverlay\.value = null/)
        expect(open).toMatch(/overlayDegraded\.value = false/)
        expect(open).toMatch(/overlayStored\.value = loaded\.overlay/)
        expect(open).toMatch(/overlayRuleOverlay\.value = loaded\.ruleOverlay/)
        expect(open).toMatch(/overlayDegraded\.value = loaded\.degraded/)
        const save = anyFunctionBody('saveOverlay')
        expect(save).toMatch(/overlayVariables\(uuid, overlayForm, overlayStored\.value, overlayDegraded\.value\), overlayDegraded\.value\)/)
        expect(save).toMatch(/overlaySendsAnything\(overlayForm, overlayStored\.value, overlayDegraded\.value\)/)
    })

    it('holds no markup binding, and a refused save reaches notify as a string', () => {
        expect(code).not.toMatch(/\bv-html\b/)
        expect(code).not.toMatch(/\binnerHTML\b/)
        const start = code.indexOf('const notify = async function')
        const notifyBody = code.slice(start, code.indexOf('\n}', start))
        expect(notifyBody).toMatch(/content: content/)
        expect(notifyBody).not.toMatch(/\bh\(/)
        expect(anyFunctionBody('saveOverlay'))
            .toContain("notify('error', 'Not saved', commonFunctions.parseGraphQLError(err.message))")
    })
})

/** FDAW-15 row 16 (REQ-15) and FDAW-51 3.3.3: the Supplier half of the bulk dialog. */
describe('the Supplier half is wired into ReleaseView', () => {
    it('is the third button of the bulk-half group', () => {
        const group = source.slice(source.indexOf('data-testid="bulk-half"'), source.indexOf('</n-radio-group>',
            source.indexOf('data-testid="bulk-half"')))
        const values = [...group.matchAll(/<n-radio-button value="([a-z]+)"/g)].map(m => m[1])
        expect(values).toEqual(['support', 'hashes', 'supplier'])
        expect(group).toContain('data-testid="bulk-supplier-tab"')
    })

    it('offers the two selector forms only, disabled with its sentence without organization write', () => {
        const half = source.slice(source.indexOf("bulkStage === 'compose' && bulkTab === 'supplier'"))
        expect(half.slice(0, 400)).toContain('v-if="!canWriteOrg"')
        expect(half.slice(0, 400)).toContain('BULK_SUPPLIER_ORG_WRITE_SENTENCE')
        expect(half).toContain('<n-form label-placement="top" :disabled="bulkSupplierCounting || !canWriteOrg">')
        expect(anyFunctionBody('collectSupplierCount')).toMatch(/bulkSupplierCounting\.value = true/)
        expect(code).toMatch(/overCap \? SUPPLIER_SELECTOR_OVER_CAP_TEXT/)
        expect(half).toContain('v-for="o in SUPPLIER_SELECTOR_FORM_OPTIONS"')
        expect(code).toMatch(/orgWriteSentence\('A bulk supplier assignment'\)/)
    })

    it('shows the count, and disables confirm over the cap, on a blank supplier or without organization write', () => {
        const button = source.slice(source.lastIndexOf('<n-button', source.indexOf('data-testid="bulk-supplier-confirm"')),
            source.indexOf('data-testid="bulk-supplier-confirm"'))
        expect(button).toContain('bulkSupplierErrors.length > 0')
        expect(button).toContain('bulkSelectorCount.overCap')
        expect(button).toContain('!canWriteOrg')
        const stage = source.slice(source.indexOf("bulkStage === 'confirm' && bulkTab === 'supplier'"))
        expect(stage.slice(0, 500)).toContain('data-testid="bulk-selector-count"')
        expect(anyFunctionBody('collectSupplierCount')).toMatch(/fetchSelectorCount\(/)
        expect(anyFunctionBody('runBulkSupplier')).toMatch(/submitSupplierBySelector\(/)
        expect(anyFunctionBody('runBulkSupplier')).not.toMatch(/bulk\.submit\(|bulk\.collect\(/)
    })

    it('offers This release only, and points to a SUPPLIER rule with the effect text (FDAW-278)', () => {
        const start = source.indexOf("bulkStage === 'compose' && bulkTab === 'supplier'")
        const half = source.slice(start, start + 6000)
        expect(half).toContain('v-for="o in SUPPLIER_SCOPE_OPTIONS"')
        expect(half).not.toContain('SELECTOR_SCOPE_OPTIONS"')
        const rule = half.slice(half.indexOf('data-testid="bulk-supplier-make-rule"'))
        expect(rule.slice(0, 200)).toContain('SUPPLIER_ORG_SCOPE_TEXT')
        expect(rule).toMatch(/<router-link\s+:to="\{ name: 'OrgSettings'[^"]*tab: 'sbomRules'/)
        expect(rule).toContain('data-testid="bulk-supplier-make-rule-link"')
        const effect = half.slice(half.indexOf('data-testid="bulk-supplier-effect"'))
        expect(effect.slice(0, 120)).toContain('SUPPLIER_SWEEP_EFFECT_TEXT')
        expect(half).not.toContain('that holds none.')
    })

    it('the confirm Writing box and the Supplier field help say what the sweep writes (FDAW-278 T-1, U-11, U-12)', () => {
        const stage = source.slice(source.indexOf("bulkStage === 'confirm' && bulkTab === 'supplier'"))
        const box = stage.slice(stage.indexOf('data-testid="bulk-supplier-writing"'), stage.indexOf('data-testid="bulk-supplier-writing"') + 600)
            .replace(/\s+/g, ' ')
        expect(box).toContain('on each matching component that has no supplier entered by a person or a rule;'
            + ' it replaces the supplier the SBOM states.')
        const start = source.indexOf("bulkStage === 'compose' && bulkTab === 'supplier'")
        expect(source.slice(start, start + 6000)).toContain(':feedback="SUPPLIER_VALUE_HELP"')
    })

    it('no Supplier-half source keeps the retired hold-none wording (FDAW-278 T-1)', () => {
        const dir = fileURLToPath(new URL('..', import.meta.url))
        const files = [
            fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)),
            dir + 'utils/bulkTextKinds.ts',
            dir + 'utils/bulkSelectorForm.ts',
            dir + 'utils/useBulkAttest.ts'
        ]
        for (const f of files) {
            const text = readFileSync(f, 'utf8')
            for (const phrase of ['hold none', 'holds none', 'names no supplier', 'hold a supplier', 'holds a supplier']) {
                expect(text, f + ' contains "' + phrase + '"').not.toContain(phrase)
            }
        }
    })

    it('the confirm sentence says where the write lands, and the note no longer has an organization branch', () => {
        const stage = source.slice(source.indexOf("bulkStage === 'confirm' && bulkTab === 'supplier'"))
        const sentence = stage.slice(0, 1500)
        expect(sentence).not.toContain('across the organization, every product')
        expect(sentence).toContain('in every release')
        expect(sentence).toContain('that holds them')
        const note = code.slice(code.indexOf('const bulkSupplierNeedsNote'), code.indexOf('const bulkSupplierNeedsNote') + 200)
        expect(note).toContain('NEEDS_SUPPLIER_NOTE')
        expect(note).not.toContain('NEEDS_ORG_SCOPE_NOTE')
    })

    it('the result stage renders skippedHasSupplier and says assigned a supplier for the supplier half', () => {
        const counts = elementAt('bulk-result-counts', 300)
        expect(counts).toContain("bulkResultHalf === 'supplier' ? 'assigned a supplier' : 'attested'")
        expect(source).toContain('<span v-if="bulkResult.skippedHasSupplier">{{ \' \' }}{{ bulkResult.skippedHasSupplier }}'
            + ' skipped: already have a supplier entered by a person or a rule.</span>')
        expect(anyFunctionBody('runBulkSupplier')).toMatch(/bulkResultHalf\.value = 'supplier'/)
        expect(anyFunctionBody('runBulkAttest')).toMatch(/bulkResultHalf\.value = 'support'/)
    })
})
