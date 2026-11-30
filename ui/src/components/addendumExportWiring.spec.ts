import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { ADDENDUM_COLUMNS } from '@/utils/addendumDocument'
import { escapeRegExp } from '@/utils/specText'

/**
 * Import and wiring assertions for the FDA addendum export.
 *
 * Same reason as releaseViewBulkWiring.spec.ts and fdaProseWiring.spec.ts: no vue-tsc, so
 * an undefined identifier in <script setup> is a RUNTIME error the build ignores. On the
 * previous PR that cost a working feature -- the build, 427 unit tests and eslint were all
 * green while every save threw in the browser.
 */
const source = readFileSync(
    fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')

/**
 * The handler's body, sliced to its own closing brace by BRACE DEPTH.
 *
 * An earlier version cut at the next `\nasync function`, which silently produced the wrong
 * text -- or an empty string -- the moment a helper was inserted between the two functions.
 * A spec that reads as protection and checks nothing is worse than no spec.
 */
function handlerBody (): string {
    const start = source.indexOf('async function exportFdaAddendum')
    if (start < 0) throw new Error('no exportFdaAddendum in ReleaseView.vue')
    let depth = 0
    let i = source.indexOf('{', start)
    const open = i
    for (; i < source.length; i++) {
        if (source[i] === '{') depth++
        else if (source[i] === '}' && --depth === 0) break
    }
    return source.slice(open, i + 1)
}

/**
 * One form's markup, from its own v-if to the next form's.
 *
 * ASSERTS THE SLICE IS NON-EMPTY, which is the whole reason it is a function. Every
 * `not.toContain` below is vacuously true against `''`, so a reordering that moved either
 * boundary would silently turn four "structural" guarantees into nothing. The sibling spec
 * found this the loud way -- an empty slice there broke a positive assertion -- and the
 * negative ones next to it would not have said a word.
 */
function formSlice (src: string, from: string, to: string): string {
    const a = src.indexOf(`<n-form v-if="exportBomType === '${from}'">`)
    const b = src.indexOf(`<n-form v-if="exportBomType === '${to}'">`)
    if (a < 0) throw new Error(`no ${from} form in ReleaseView.vue`)
    if (b <= a) throw new Error(`${to} form does not follow ${from} in ReleaseView.vue`)
    return src.slice(a, b)
}

describe('the FDA addendum export is wired into the export modal', () => {
    it.each([
        ['collectAddendumData', '@/utils/addendumData'],
        ['renderAddendumCsv', '@/utils/addendumCsv'],
        ['addendumFileName', '@/utils/addendumCsv'],
        ['renderAddendumPdfBlob', '@/utils/addendumPdf'],
        ['addendumPdfFileName', '@/utils/addendumPdf'],
        ['findUnrenderableText', '@/utils/addendumPdf']
    ])('imports %s from %s', (symbol, module) => {
        expect(source).toMatch(new RegExp(
            `import\\s+\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+'${escapeRegExp(module)}'`))
    })

    it('declares the handler the export button routes to', () => {
        expect(source).toMatch(/async function exportFdaAddendum \(/)
    })

    // Its own BOM TYPE since 2026-09-21, not a format of the SBOM: the addendum is a
    // different document that happens to share the modal, and the BOM-shaping options do not
    // apply to it.
    //
    // WHICH documents are offered, and their labels, are asserted by CALLING the rule in
    // utils/exportFormatSelection.spec.ts. What belongs here is only what is true of this
    // component: that the Support type and its form exist, and that the type button is gated
    // on the same list the radio group renders rather than on a separate predicate that could
    // drift from it.
    it('offers a Support bom type with its own form, gated on the format list', () => {
        expect(source).toContain('<n-radio-button v-if="supportExportFormats.length" value="SUPPORT">')
        expect(source).toContain('v-for="fmt in supportExportFormats"')
        expect(source).toMatch(/<n-form v-if="exportBomType === 'SUPPORT'">/)
        expect(source).not.toMatch(/n-switch[^>]*addendum/i)
    })

    // The label no longer says FDA anywhere a user reads it. The document is ordinary support
    // disclosure that an FDA submission happens to want, and every radio carrying the agency's
    // name made the whole modal look regulator-specific. The labels themselves are pinned in
    // exportFormatSelection.spec.ts; this pins that no copy of the old ones came back here.
    it('does not label the addendum with the agency name', () => {
        // The two literals that used to be radio-button text. Scoped to those rather than to
        // the phrase, because the handler's own javadoc still names the document by what it is
        // FOR -- an FDA submission -- and that is not a label anyone reads in the UI. The
        // positive form of this assertion (what the labels ARE) lives in
        // exportFormatSelection.spec.ts, next to the code that produces them.
        expect(source).not.toContain('FDA support addendum (CSV)')
        expect(source).not.toContain('FDA support addendum (PDF)')
    })

    // Declared, not just referenced: an undefined identifier in <script setup> is a runtime
    // error this build does not catch. It gates the addendum's explanatory alert, which is
    // now the only thing it does -- isFdaDocumentExport is gone, because the controls it used
    // to hide live in a different form entirely.
    it('declares isAddendumExport and uses it for the addendum-specific alert', () => {
        expect(source).toMatch(/const isAddendumExport\b/)
        expect(source).toMatch(/<n-alert v-if="isAddendumExport"/)
    })

    // One collection, one refusal path, branching only at the render step -- a partial
    // document must be impossible in BOTH encodings, not in whichever came first.
    it('routes both encodings through the same collector and refusal', () => {
        const body = handlerBody()
        expect((body.match(/collectAddendumData\(/g) || []).length).toBe(1)
        expect((body.match(/if \(!result\.ok\)/g) || []).length).toBe(1)
        expect(body.indexOf('if (!result.ok)')).toBeLessThan(body.indexOf('renderAddendumPdfBlob'))
    })

    // One handler, so the modal cannot end up with two spinners disagreeing about whether an
    // export is running. The format travels as a VALUE: a boolean here would be the same
    // two-value test that isAddendumExport exists to avoid in the template, and it would have
    // to grow a third state the moment a third encoding lands.
    //
    // The entry point is exportSupportDocument, not exportReleaseSbom. The redirect used to
    // sit at the top of the BOM export, which meant the addendum was reached by handing that
    // function four BOM-shaping arguments it then discarded.
    it('routes both addendum types through the Support export button, carrying the format', () => {
        expect(source).toMatch(/return exportFdaAddendum\(selectedSbomMediaType\.value\)/)
        expect(source).toMatch(/async function exportFdaAddendum \(mediaType: string\)/)
        expect(source).not.toMatch(/exportFdaAddendum\((true|false)\)/)
        expect(source).not.toMatch(/if \(mediaType === 'FDA_ADDENDUM'/)
    })

    // The refusal must reach the operator. A silent failure here means they believe they
    // hold a complete document.
    it('surfaces a refusal instead of downloading anything', () => {
        const body = handlerBody()
        expect(body).toMatch(/if \(!result\.ok\)/)
        expect(body.indexOf('if (!result.ok)')).toBeLessThan(body.indexOf('new Blob'))
    })

    it('refuses before querying when the release carries no org', () => {
        const body = handlerBody()
        expect(body.indexOf('if (!orgUuid)')).toBeLessThan(body.indexOf('collectAddendumData('))
    })

    // The BOM-shaping controls do not apply to the addendum, and since 2026-09-21 that is
    // STRUCTURAL rather than a count of v-ifs. They live in the SBOM form; the Support
    // documents live in their own form; nothing has to stay in step.
    //
    // The count this replaces was protecting a real defect -- the artifact-coverage-type
    // filter was once left ungated while its three siblings were gated, so it stayed
    // toggleable while exportFdaAddendum ignored it. What made that possible was five
    // separate places having to name the FDA documents. The assertion now pins the absence
    // of that mechanism, which is the only way the defect can come back.
    it('keeps the BOM-shaping controls structurally out of the support documents', () => {
        expect(source).not.toContain('isFdaDocumentExport')
        const sbomForm = formSlice(source, 'SBOM', 'OBOM')
        const supportForm = formSlice(source, 'SUPPORT', 'CLE')
        for (const control of ['tldOnly', 'ignoreDev', 'filterCoverageType', 'selectedRebomType']) {
            expect(sbomForm, `${control} belongs in the SBOM form`).toContain(control)
            expect(supportForm, `${control} must not reach the Support form`).not.toContain(control)
        }
    })

    // Switching type must leave a format the CURRENT type offers. The RULE is asserted by
    // running it, in utils/exportFormatSelection.spec.ts -- all this can honestly check is
    // that the component still delegates to it rather than growing a second copy.
    it('delegates the media-type reset to the tested helper', () => {
        expect(source).toMatch(/watch\(exportBomType/)
        expect(source).toMatch(/selectedSbomMediaType\.value = mediaTypeForBomType\(/)
        expect(source).not.toMatch(/selectedSbomMediaType\.value = 'JSON'/)
    })

    // watch() evaluates a bare-ref source EAGERLY, so this watch must be declared BELOW the
    // ref. It was not, for one commit, and the component threw during setup and rendered
    // nothing while every assertion in this file stayed green.
    it('declares the bom-type watch below the ref it watches', () => {
        // Matched WITHOUT pinning the type annotation. The previous version hardcoded
        // `Ref<string>` and failed the moment the ref was correctly narrowed to the
        // ExportBomType union -- a spec that guards declaration ORDER should not also freeze
        // the declaration's type, or every improvement to it reads as a regression.
        const decl = source.search(/const exportBomType(: Ref<[^>]+>)? = ref\('SBOM'\)/)
        const use = source.indexOf('watch(exportBomType')
        expect(decl, 'exportBomType declaration not found').toBeGreaterThan(-1)
        expect(use, 'watch(exportBomType) not found').toBeGreaterThan(-1)
        expect(decl).toBeLessThan(use)
    })

    // The refusal must come BEFORE any rendering, and must not download anything.
    it('refuses unrenderable text before building the PDF', () => {
        const body = handlerBody()
        expect(body.indexOf('findUnrenderableText')).toBeLessThan(body.indexOf('renderAddendumPdfBlob'))
        expect(body.indexOf('if (unrenderable)')).toBeLessThan(body.indexOf('new Blob'))
    })

    // The stuck-spinner class this feature has already hit once, in pdfmake's callback API.
    it('always clears the export spinner in a finally', () => {
        expect(handlerBody()).toMatch(/finally \{[\s\S]*?bomExportPending\.value = false/)
    })

    it('appends, clicks, removes, then revokes the object URL', () => {
        const body = handlerBody()
        expect(body).toContain('revokeObjectURL')
        expect(body.indexOf('appendChild')).toBeLessThan(body.indexOf('link.click()'))
        expect(body.indexOf('link.click()')).toBeLessThan(body.indexOf('revokeObjectURL'))
    })
})

describe('the export modal states the support gate once, and sends it through the helper', () => {
    // The gate is stated TWICE by necessity -- once to render the switch, once to shape the
    // argument -- and nothing in the framework ties them together. These two assertions are
    // what keep them saying the same thing. The three-case rule itself is asserted by RUNNING
    // it, in utils/exportMetadataFallback.spec.ts.
    // SCORE-21 (SCORE-12 ADR-2) superseded the 2026-09-22 "absent, not disabled" rule: the switch
    // shows whenever the server offers it and is disabled, with a hint, while the org setting is
    // off. The template structure is pinned in releaseViewExportWiring.spec.ts.
    it('renders the support switch when the server offers it, disabled while the organization setting is off', () => {
        expect(source).toContain('<n-form-item v-if="orgSupportInjectionSupported">')
        expect(source).toContain(':disabled="!orgSupportInjectionEnabled"')
        // The pre-2026-09-22 hint stays gone; the new one names where the setting is.
        expect(source).not.toContain('Enable support metadata in Organization Settings')
    })

    // A bare ternary here is how `false` reaches the server in place of `null`, which claims a
    // decision the operator never made and strips the marker that explains the document.
    it('shapes the argument in the tested helper, not inline', () => {
        expect(source).toMatch(
            /includeSupportMetadata: supportMetadataArg\(\s*orgSupportInjectionEnabled\.value, includeSupportMetadata\.value\)/)
        expect(source).toMatch(/import \{[^}]*\bsupportMetadataArg\b[^}]*\} from '@\/utils\/exportMetadataFallback'/)
        expect(source).not.toMatch(/includeSupportMetadata: orgSupportInjectionEnabled\.value/)
    })

    // Both switches open OFF (operator decision 2026-09-22). Seeding the support one from the
    // org setting is the behaviour this replaced, and it reads as an innocent one-liner.
    it('opens both switches off, neither seeded from the org setting', () => {
        const start = source.indexOf('function openExportModal (')
        expect(start).toBeGreaterThan(-1)
        const body = source.slice(start, source.indexOf('\n}', start))
        expect(body).toContain('includeSupportMetadata.value = false')
        expect(body).toContain('includeInternalMetadata.value = false')
        expect(body).not.toMatch(/includeSupportMetadata\.value = orgSupportInjection/)
    })

    // A backend that does not declare the setting has no switch at all, so that case keeps its
    // own hint (the org-disabled hint is in releaseViewExportWiring.spec.ts).
    it('explains an absent switch only in the case the operator cannot go and change', () => {
        expect(source).toContain('<div v-if="!orgSupportInjectionSupported"')
        // TPF-219: the hint says the server is older and updating it adds the option.
        expect(source).toContain('Updating the server adds it.')
        expect(source).not.toContain('gains it at its next sync')
    })

    // Wording that counts the switches goes wrong the moment one of them is conditional.
    it('does not tell the operator how many metadata options there are', () => {
        expect(source).not.toContain('These two options')
        expect(source).toContain('The metadata options above do not change a CSV or EXCEL export')
    })
})

describe('the addendum column set', () => {
    // Named here so a column added to the renderer without a matching header, or reordered
    // against the row builder, fails rather than shipping a shifted document.
    it('is the ten documented columns, in order (FDAW-14 appends Source and Asserted by)', () => {
        expect(ADDENDUM_COLUMNS).toEqual([
            'Component', 'Version', 'PURL', 'Level of support', 'End of support',
            'Justification', 'Attestation state', 'Last assessed', 'Source', 'Asserted by'
        ])
    })
})
