// @vitest-environment happy-dom
//
// The SBOM score report view (SCORE-6, design 3.5): a tab per profile with its verdict, score,
// source and checks failed first; the structure checks collapsed below; SCORE-10's skipped file
// components in the header. Fixtures: src/utils/__fixtures__/sbomScore (goldens from rearm-cli 9ead33a).
import { describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

vi.mock('@/utils/commonFunctions', () => ({ default: { extractGraphQLErrorMessage: (e: any) => e?.message } }))

import { NTag } from 'naive-ui'
import SbomScoreReport from './SbomScoreReport.vue'
import { parseSbomScoreReport } from '@/utils/sbomScore'
import { fixtureText } from '@/utils/__fixtures__/sbomScore/fixtures'

function mountReport (name: string) {
    return mount(SbomScoreReport, { props: { report: parseSbomScoreReport(fixtureText(name)) }, attachTo: document.body })
}

// A fixture changed in place, for the cases the files do not carry.
function mountEdited (name: string, edit: (report: any) => void) {
    const report = JSON.parse(fixtureText(name))
    edit(report)
    return mount(SbomScoreReport, { props: { report: parseSbomScoreReport(JSON.stringify(report)) }, attachTo: document.body })
}

function verdictTagType (w: ReturnType<typeof mountReport>) {
    const tag = w.findAllComponents(NTag).find(t => t.attributes('data-testid') === 'sbom-score-verdict')!
    return tag.props('type')
}

function bodyRows (w: ReturnType<typeof mountReport>, testid = 'sbom-score-checks') {
    return w.find(`[data-testid="${testid}"]`).findAll('tbody tr').filter(r => !r.classes().includes('n-data-table-tr--expanded'))
}

describe('SbomScoreReport', () => {
    // T-9
    it('renders one profile: verdict, score, rows failed first, source link', () => {
        const w = mountReport('fda.spdx')
        expect(w.findAll('.n-tabs-tab[data-name]')).toHaveLength(1)
        expect(w.find('[data-testid="sbom-score-verdict"]').text()).toBe('Not ready')
        expect(w.find('[data-testid="sbom-score-score"]').text()).toBe('Score: 90 / 100')
        expect(w.find('[data-testid="sbom-score-summary"]').text()).toBe('9 passed, 1 failed, 1 not assessed')
        const rows = bodyRows(w)
        expect(rows).toHaveLength(11)
        expect(rows[0].text()).toContain('Fail')
        expect(rows[0].text()).toContain('fda.component.support-level')
        const link = w.find('a[data-testid="sbom-score-source"]')
        expect(link.attributes('href')).toBe('https://www.fda.gov/media/119933/download')
        expect(link.attributes('rel')).toBe('noopener')
        expect(link.attributes('target')).toBe('_blank')
        w.unmount()
    })

    // T-10
    it('renders two profiles, every status, and the structure block collapsed', async () => {
        const w = mountReport('two-profiles')
        const tabs = w.findAll('.n-tabs-tab[data-name]')
        expect(tabs.map(t => t.text())).toEqual(['CISA Minimum Elements for an SBOM (2026)', 'FDA Premarket SBOM (2026)'])

        // The first profile: score null, the ERROR row with the engine's message, NOT_ASSESSED greyed with its note.
        expect(w.find('[data-testid="sbom-score-score"]').text()).toBe('Score: —')
        expect(w.find('[data-testid="sbom-score-verdict"]').text()).toBe('Not ready')
        const rows = bodyRows(w)
        const byId = (id: string) => rows.find(r => r.text().includes(id))!
        expect(byId('cisa.component.supplier').text()).toContain('supplier field has an unexpected type')
        expect(byId('cisa.component.supplier').text()).toContain('—')
        const notAssessed = byId('cisa.document.generation-context')
        expect(notAssessed.classes()).toContain('sbom-score-not-assessed')
        expect(notAssessed.text()).toContain('the document does not say when it was generated')
        expect(rows.filter(r => r.classes().includes('sbom-score-not-assessed'))).toHaveLength(1)

        // FAIL: note and remedy shown; remedy only on FAIL rows.
        const hash = byId('cisa.component.hash')
        expect(hash.text()).toContain('a hash is required for every component')
        expect(hash.text()).toContain('To fix: regenerate the SBOM with hashes')
        expect(rows.filter(r => r.text().includes('To fix:')).map(r => r.text().includes('Fail'))).toEqual([true, true])
        // The fixture gives a remedy to a PASS, a NOT_ASSESSED and an ERROR check too; none is shown.
        for (const id of ['cisa.component.name', 'cisa.document.generation-context', 'cisa.component.supplier']) {
            expect(byId(id).text(), id).not.toContain('To fix:')
        }
        expect(w.text()).not.toContain('keep a name on every component')
        expect(w.text()).not.toContain('record when and how the SBOM was generated')
        expect(w.text()).not.toContain('name the supplier of every component')
        expect(w.text()).not.toContain('pkg:maven/org.beta/beta@2.0.0')

        // FAIL with a failing list expands to it, with the truncation line.
        await hash.find('.n-data-table-expand-trigger').trigger('click')
        await flushPromises()
        const failing = w.find('[data-testid="sbom-score-failing"]')
        expect(failing.text()).toContain('pkg:maven/org.beta/beta@2.0.0')
        expect(failing.text()).toContain('list truncated by the engine')
        // A PASS row has no expand trigger, and neither has the ERROR row although it carries a failing list.
        expect(byId('cisa.component.name').find('.n-data-table-expand-trigger').exists()).toBe(false)
        expect(byId('cisa.component.supplier').find('.n-data-table-expand-trigger').exists()).toBe(false)
        expect(rows.filter(r => r.find('.n-data-table-expand-trigger').exists())).toHaveLength(2)
        expect(w.text()).not.toContain('pkg:npm/epsilon@5.0.0')

        // The unmatched engine error is listed on its own.
        expect(w.find('[data-testid="sbom-score-engine-errors"]').text()).toContain('the dependency graph could not be read')
        expect(w.find('[data-testid="sbom-score-engine-errors"]').text()).not.toContain('supplier field')

        // Structure: present, collapsed, with its count.
        const structure = w.find('[data-testid="sbom-score-structure"]')
        expect(structure.text()).toContain('Structure checks (2)')
        expect(w.find('[data-testid="sbom-score-structure-checks"]').exists()).toBe(false)
        await structure.find('.n-collapse-item__header-main').trigger('click')
        await flushPromises()
        expect(bodyRows(w, 'sbom-score-structure-checks')[0].text()).toContain('structure.cdx.schema')

        // Switching tabs changes the table.
        await tabs[1].trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="sbom-score-score"]').text()).toBe('Score: 100 / 100')
        const fdaRows = bodyRows(w)
        expect(fdaRows).toHaveLength(3)
        expect(fdaRows[0].text()).toContain('fda.document.vulnerabilities')
        expect(w.text()).not.toContain('cisa.component.hash')
        w.unmount()
    })

    // T-27 (SCORE-35, design 3.6): the root signature as the engine read it, under the format line.
    it('showsTheSignatureLineOnlyWhenTheReportHasOne', () => {
        const w = mountReport('signature')
        const line = w.find('[data-testid="sbom-score-signature"]')
        expect(line.exists()).toBe(true)
        expect(line.text()).toBe('Signature: Ed25519, key 00000000-0000-4000-8000-000000000001, present, not verified (no key given)')
        // Under the header, not inside it.
        expect(w.find('[data-testid="sbom-score-header"]').element.nextElementSibling).toBe(line.element)
        w.unmount()
        const plain = mountReport('fda.cdx')
        expect(plain.find('[data-testid="sbom-score-signature"]').exists()).toBe(false)
        plain.unmount()
    })

    // T-11
    it('says how many file components were skipped (SCORE-10), and only then', () => {
        const skipped = mountReport('skip-files')
        expect(skipped.find('[data-testid="sbom-score-header"]').text()).toContain('3 file components skipped')
        skipped.unmount()
        const plain = mountReport('fda.cdx')
        expect(plain.find('[data-testid="sbom-score-header"]').text()).not.toContain('skipped')
        expect(plain.find('[data-testid="sbom-score-header"]').text()).toContain('CycloneDX 1.6 (json), 4 components')
        plain.unmount()
    })

    // Design 3.5: the skipped count shows when componentsSkipped > 0 or options.skipFiles, either alone.
    it.each([
        ['componentsSkipped alone', { componentsSkipped: 3 }, undefined, '(3 file components skipped, not counted)'],
        ['skipFiles alone, no count', {}, { skipFiles: true }, '(0 file components skipped, not counted)'],
        ['skipFiles with a zero count', { componentsSkipped: 0 }, { skipFiles: true }, '(0 file components skipped, not counted)'],
        ['a zero count, no options', { componentsSkipped: 0 }, undefined, null],
        ['a zero count, skipFiles false', { componentsSkipped: 0 }, { skipFiles: false }, null],
    ])('skipped-files text: %s', (_name, input, options, expected) => {
        const w = mountEdited('fda.cdx', r => {
            Object.assign(r.input, input)
            if (options === undefined) delete r.options
            else r.options = options
        })
        const header = w.find('[data-testid="sbom-score-header"]').text()
        if (expected === null) expect(header).not.toContain('skipped')
        else expect(header).toContain(expected)
        w.unmount()
    })

    // Design 3.5: Ready green, Not ready red, anything else grey (FDAW-214 C-5: words, not the enum).
    it.each([
        ['READY', 'Ready', 'success'],
        ['NOT_READY', 'Not ready', 'error'],
        ['UNKNOWN', 'Unknown', 'default'],
    ])('colours the %s verdict tag', (verdict, text, type) => {
        const w = mountEdited('fda.cdx', r => { r.profiles[0].verdict = verdict })
        expect(w.find('[data-testid="sbom-score-verdict"]').text()).toBe(text)
        expect(verdictTagType(w)).toBe(type)
        w.unmount()
    })

    it('shows remedies on FAIL rows only, on a golden whose PASS rows carry one', () => {
        const report = parseSbomScoreReport(fixtureText('fda.cdx'))
        const passWithRemedy = report.profiles[0].checks.filter(c => c.status === 'PASS' && c.remedy)
        expect(passWithRemedy.length).toBeGreaterThan(0)
        const w = mountReport('fda.cdx')
        const rows = bodyRows(w)
        for (const c of passWithRemedy) {
            const row = rows.find(r => r.text().includes(c.id))!
            expect(row.text(), c.id).not.toContain('To fix:')
        }
        w.unmount()
    })

    it('leaves the structure block out when the report has no structure checks', () => {
        // fda.cdx carries three structure checks; the SPDX golden has none.
        const w = mountReport('fda.spdx')
        expect(w.find('[data-testid="sbom-score-structure"]').exists()).toBe(false)
        expect(w.find('[data-testid="sbom-score-engine-errors"]').exists()).toBe(false)
        w.unmount()
    })
})

// SCORE-61 (design ADR-4): the entries a check left out of its total, under the check, on every
// status, the type line before the self line, both before the status lines.
describe('SbomScoreReport skipped entries per check', () => {
    const TYPE_LINE = '2 components of type cryptographic-asset, file not counted (not software packages)'
    const SELF_LINE = "1 of the subject's own components not counted (reliza:support:selfComponent)"
    const SUPPORT = ['fda.component.support-level', 'fda.component.end-of-support']
    const rowOf = (w: ReturnType<typeof mountReport>, id: string) => bodyRows(w).find(r => r.text().includes(id))!

    it('shows both lines on the two PASS support checks of a real engine report', () => {
        const w = mountReport('self')
        for (const id of SUPPORT) {
            const text = rowOf(w, id).text()
            expect(text, id).toContain('Pass')
            expect(text, id).toContain('4/4')
            expect(text, id).toContain(TYPE_LINE)
            expect(text, id).toContain(SELF_LINE)
            expect(text.indexOf(TYPE_LINE), id).toBeLessThan(text.indexOf(SELF_LINE))
            expect(rowOf(w, id).findAll('.sbom-score-skipped')).toHaveLength(2)
        }
        const others = bodyRows(w).filter(r => !SUPPORT.some(id => r.text().includes(id)))
        expect(others.length).toBeGreaterThan(0)
        for (const r of others) expect(r.text()).not.toContain('not counted')
        const header = w.find('[data-testid="sbom-score-header"]').text()
        expect(header).toContain('7 components')
        expect(header).not.toContain('skipped')
        w.unmount()
    })

    // CBOM-29 (CBOM-6 4.4 test 2): an FDA checker rule set 4 report (rearm-cli 2026-12-cbom at 476f406).
    it('shows the cryptographic-asset line on every component check of a rule set 4 report', async () => {
        const CRYPTO_LINE = '1 component of type cryptographic-asset not counted (not software packages)'
        const CISA = ['cisa-2026.component-name', 'cisa-2026.component-version', 'cisa-2026.component-producer',
            'cisa-2026.component-identifiers', 'cisa-2026.component-hash-algorithm', 'cisa-2026.component-hash-value',
            'cisa-2026.component-license']
        const FDA = ['fda.baseline.supplier-name', 'fda.baseline.component-name', 'fda.baseline.version-string',
            'fda.baseline.component-hash', 'fda.baseline.unique-identifier']
        const expectOneLine = (w: ReturnType<typeof mountReport>, id: string) => {
            const lines = rowOf(w, id).findAll('.sbom-score-skipped')
            expect(lines, id).toHaveLength(1)
            expect(lines[0].text(), id).toBe(CRYPTO_LINE)
        }
        const w = mountReport('crypto-assets')
        const tabs = w.findAll('.n-tabs-tab[data-name]')
        expect(tabs.map(t => t.text())).toEqual(['CISA Minimum Elements for an SBOM (2026)', 'FDA Premarket SBOM (2026)'])
        for (const id of CISA) expectOneLine(w, id)

        await tabs[1].trigger('click')
        await flushPromises()
        for (const id of FDA) expectOneLine(w, id)

        await w.find('[data-testid="sbom-score-structure"]').find('.n-collapse-item__header-main').trigger('click')
        await flushPromises()
        const structureRows = bodyRows(w, 'sbom-score-structure-checks')
        expect(structureRows.length).toBeGreaterThan(0)
        for (const r of structureRows) expect(r.findAll('.sbom-score-skipped')).toHaveLength(0)
        expect(w.find('[data-testid="sbom-score-header"]').text()).not.toContain('skipped')
        w.unmount()
    })

    it('puts the skip lines before the note and the remedy of a FAIL', () => {
        const w = mountEdited('fda.cdx', r => {
            const c = r.profiles[0].checks.find((x: any) => x.id === 'fda.component.support-level')
            Object.assign(c, {
                status: 'FAIL', passed: 1, total: 2, failing: ['x'], componentsSkipped: 3,
                skippedTypes: ['data', 'file'], note: 'one component has no support level',
                remedy: 'attest the component'
            })
        })
        const text = rowOf(w, 'fda.component.support-level').text()
        const line = text.indexOf('3 components of type data, file not counted (not software packages)')
        expect(line).toBeGreaterThanOrEqual(0)
        expect(line).toBeLessThan(text.indexOf('one component has no support level'))
        expect(line).toBeLessThan(text.indexOf('To fix: attest the component'))
        w.unmount()
    })

    it.each(['NOT_ASSESSED', 'ERROR'])('shows the self line on a %s check', (status) => {
        const w = mountEdited('fda.cdx', r => {
            const c = r.profiles[0].checks.find((x: any) => x.id === 'fda.component.end-of-support')
            Object.assign(c, { status, selfComponentsSkipped: 1, note: 'a note' })
        })
        expect(rowOf(w, 'fda.component.end-of-support').text())
            .toContain("1 of the subject's own components not counted (reliza:support:selfComponent)")
        w.unmount()
    })

    it('says something true when the count comes without its types', () => {
        const w = mountEdited('fda.cdx', r => {
            const c = r.profiles[0].checks.find((x: any) => x.id === 'fda.component.support-level')
            c.componentsSkipped = 1
            delete c.skippedTypes
        })
        const text = rowOf(w, 'fda.component.support-level').text()
        expect(text).toContain('1 component not counted (not software packages)')
        expect(text).not.toContain(' of type')
        w.unmount()
    })

    it('shows nothing for zero counts or a report without the fields', () => {
        const zero = mountEdited('fda.cdx', r => {
            const c = r.profiles[0].checks.find((x: any) => x.id === 'fda.component.support-level')
            Object.assign(c, { componentsSkipped: 0, selfComponentsSkipped: 0, skippedTypes: [] })
        })
        expect(zero.text()).not.toContain('not counted')
        zero.unmount()
        const plain = mountReport('fda.cdx')
        expect(plain.text()).not.toContain('not counted')
        plain.unmount()
        const files = mountReport('skip-files')
        expect(files.find('[data-testid="sbom-score-header"]').text()).toContain('3 file components skipped')
        files.unmount()
    })
})

// FDAW-214 C-5 (T-3): the verdict, the status column and the Level column read words, not the engine's enums. The
// engine's own titles, notes, remedies, ids and references keep their acronyms and are not checked here.
describe('SbomScoreReport words (FDAW-214 C-5)', () => {
    const RAW_ENUM = /\b[A-Z]{2,}(?:[_ ][A-Z]{2,})*\b/
    const statusTags = (w: ReturnType<typeof mountReport>) => w.findAllComponents(NTag)
        .filter(t => t.attributes('data-testid') !== 'sbom-score-verdict')
    const levelCells = (w: ReturnType<typeof mountReport>) => w.findAll('td[data-col-key="level"]')

    it.each([
        ['PASS', 'Pass', 'success'],
        ['FAIL', 'Fail', 'error'],
        ['NOT_ASSESSED', 'Not assessed', 'default'],
        ['ERROR', 'Error', 'warning'],
    ])('renders the %s status as %s with its tag colour', (status, text, type) => {
        const w = mountEdited('fda.cdx', r => {
            const c = r.profiles[0].checks.find((x: any) => x.id === 'fda.component.support-level')
            c.status = status
        })
        const row = bodyRows(w).find(r => r.text().includes('fda.component.support-level'))!
        const tag = row.findAllComponents(NTag)[0]
        expect(tag.text()).toBe(text)
        expect(tag.props('type')).toBe(type)
        w.unmount()
    })

    it('renders the REQUIRED and INFO levels as Required and Info', () => {
        const w = mountReport('fda.cdx')
        const cells = levelCells(w).map(c => c.text())
        expect(cells).toContain('Required')
        expect(cells).toContain('Info')
        expect(cells.filter(t => t === 'REQUIRED' || t === 'INFO')).toEqual([])
        w.unmount()
    })

    it('prefixes a failing remedy with To fix: and never with Remedy:', () => {
        const w = mountReport('two-profiles')
        expect(w.text()).toContain('To fix: regenerate the SBOM with hashes')
        expect(w.text()).not.toContain('Remedy:')
        w.unmount()
    })

    it('shows no raw enum in the verdict tag, the status tags or the Level cells of the fda.cdx report', () => {
        const w = mountReport('fda.cdx')
        const verdict = w.find('[data-testid="sbom-score-verdict"]').text()
        expect(verdict).not.toMatch(RAW_ENUM)
        const tags = statusTags(w).map(t => t.text())
        const levels = levelCells(w).map(c => c.text())
        expect(tags.length).toBeGreaterThan(0)
        expect(levels.length).toBeGreaterThan(0)
        for (const t of [...tags, ...levels]) expect(t).not.toMatch(RAW_ENUM)
        w.unmount()
    })
})

describe('SbomScoreReport tab labels (FDAW-409 round 3, tester T-1)', () => {
    // A title wider than the strip's scroll box wraps: it sits in its own label, not as the tab's bare text.
    it('puts each profile title in its tab as the wrapping label', () => {
        const w = mountReport('two-profiles')
        const labels = w.findAll('.n-tabs-tab[data-name] .sbom-score-tab-label')
        expect(labels.map(l => l.text())).toEqual(['CISA Minimum Elements for an SBOM (2026)', 'FDA Premarket SBOM (2026)'])
        w.unmount()
    })
})
