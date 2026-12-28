// The names of package rules in the detail of a violation: the findings row, the PDF line, and the ids of the
// Vulnerability Analysis page, which stay what they are without rule names.
import { h } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

let printed: any
vi.mock('@/utils/graphql', () => ({ default: {} }))
vi.mock('pdfmake/build/pdfmake', () => ({ default: { createPdf: (doc: any) => { printed = doc; return { download: () => undefined } } } }))
vi.mock('pdfmake/build/vfs_fonts', () => ({ default: { vfs: {} } }))

const { buildVulnerabilityColumns, processMetricsData } = await import('./metrics')
const { exportFindingsToPdf } = await import('./pdfExport')
const { detailsWithoutRules, ruleDetailOf, violationIdOf } = await import('./violationDetail')

const violation = (type: string, violationDetails: any, license: any = null) =>
    ({ type, license, violationDetails, purl: 'pkg:npm/a@1', sources: [], analysisState: null })
const rowOf = (v: any): any => processMetricsData({ violationDetails: [v] })[0]
const cellOf = (row: any): any => (buildVulnerabilityColumns(h, 'i', 'i', 'i', 'a', { data: [] }) as any[]).find(c => c.key === 'details').render(row)
const issueIdOf = (row: any) => {
    exportFindingsToPdf({ data: [row], title: 't', orgName: 'o' })
    const table = JSON.parse(JSON.stringify(printed)).content.map((c: any) => c.table?.body).find((b: any) => b?.[0]?.some((c: any) => c.text === 'Issue ID'))
    return table[1][table[0].findIndex((c: any) => c.text === 'Issue ID')].text
}
/** As the Vulnerability Analysis page rebuilds a violation from a row of a release. */
const idFromRow = (row: any) => {
    const details = detailsWithoutRules(row)
    return violationIdOf({ type: row.id, license: details.includes('License:') ? details.split('License: ')[1] : null, violationDetails: details })
}

beforeEach(() => { printed = undefined })

describe('a violation that names package rules', () => {
    it.each([
        ['OPERATIONAL', null, 'OPERATIONAL: Package rules: No left-pad; Too old'],
        ['SECURITY', null, 'SECURITY: Package rules: No left-pad; Too old'],
        ['LICENSE', 'GPL-3.0-only', 'License: GPL-3.0-only (Package rules: No left-pad; Too old)']
    ])('%s: the row and the PDF line name them', (type, license, text) => {
        const row = rowOf(violation(type, 'Package rules: No left-pad; Too old', license))
        expect(row.details).toBe(text)
        expect(issueIdOf(row)).toBe(text)
        // whole, where the cell of another finding is cut to one line
        expect(cellOf(row).props.style).toContain('white-space: normal')
        expect(cellOf(row).children[0].children).toBe(text)
    })

    it.each([
        ['OPERATIONAL', null, 'OPERATIONAL-null', 'OPERATIONAL-OPERATIONAL: '],
        ['SECURITY', null, 'SECURITY-null', 'SECURITY-SECURITY: '],
        ['SECURITY', 'MIT', 'SECURITY-MIT', 'SECURITY-SECURITY: '],
        ['LICENSE', 'GPL-3.0-only', 'LICENSE-GPL-3.0-only', 'LICENSE-GPL-3.0-only'],
        ['LICENSE', null, 'LICENSE-null', 'LICENSE-null']
    ])('%s, license %s: the ids are those of a violation without a detail, whatever the rules are called', (type, license, id, idOfRow) => {
        for (const detail of [null, 'Package rules: A', 'Package rules: License: B (x)); C', 'Package rules: Package rules: D']) {
            expect(violationIdOf(violation(type, detail, license)), String(detail)).toBe(id)
            expect(idFromRow(rowOf(violation(type, detail, license))), String(detail)).toBe(idOfRow)
        }
    })
})

describe('every other violation is shown as before', () => {
    it.each([
        ['OPERATIONAL', 'component too old', null, 'OPERATIONAL: component too old', 'OPERATIONAL', 'OPERATIONAL-component too old'],
        ['OPERATIONAL', null, null, 'OPERATIONAL: ', 'OPERATIONAL', 'OPERATIONAL-null'],
        ['SECURITY', '', null, 'SECURITY: ', 'SECURITY', 'SECURITY-'],
        ['SECURITY', 'about Package rules: x', null, 'SECURITY: about Package rules: x', 'SECURITY', 'SECURITY-about Package rules: x'],
        ['LICENSE', 'a policy text', 'MIT', 'License: MIT', 'License: MIT', 'LICENSE-MIT'],
        ['LICENSE', undefined, null, 'License: null', 'License: null', 'LICENSE-undefined']
    ])('%s with detail %j and license %j', (type, detail, license, text, pdf, id) => {
        const row = rowOf(violation(type, detail, license))
        expect(ruleDetailOf(violation(type, detail))).toBe('')
        expect(row.details).toBe(text)
        expect(cellOf(row).props?.style).toBeUndefined()
        expect(detailsWithoutRules(row)).toBe(text)
        expect(issueIdOf(row)).toBe(pdf)
        expect(violationIdOf(violation(type, detail, license))).toBe(id)
    })
})
