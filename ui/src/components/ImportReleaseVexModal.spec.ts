// @vitest-environment happy-dom
//
// FDAW-175 T-9 and T-10: the release VEX import dialog. The GraphQL client is mocked by operation name and the modal
// renders in place (the NModal stub), as in vulnAnalysisWithdrawConclusion.spec.ts. T-10: the component's source holds
// no raw-markup binding, and markup in a VEX value renders as text.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'

const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: (m: any) => mutate(m) } }))

const { default: Dialog } = await import('./ImportReleaseVexModal.vue')
const { NUpload, NSelect, NRadioGroup, NCheckbox } = await import('naive-ui')

const XSS = '<img src=x onerror="window.__x=1">'
const KEY = (i: number, k: string) => `${i}|${k}`

const row = (over: any) => ({
    statementIndex: 0, statementHash: 'h', findingKey: 'pkg:npm/a@1|CVE-2099-0001', findingId: 'CVE-2099-0001',
    findingPurl: 'pkg:npm/a@1', statementFindingId: 'CVE-2099-0001', productRef: 'pkg:npm/a@1', topProduct: null,
    findingSeverity: 'HIGH', knownExploited: false, current: null, state: 'NOT_AFFECTED', justification: 'CODE_NOT_REACHABLE',
    details: 'Line one\nLine two', detailsTruncated: false, detailsSuffixRemoved: false, severity: 'HIGH',
    severityFrom: 'FINDING', responses: [], recommendation: null, workaround: null, discoveryMethod: 'SUPPLIER_NOTIFICATION',
    discoveryMethodFrom: 'IMPORT', riskLevel: null, controls: null, targetScope: 'RELEASE', verdict: 'AUTO_ACCEPT',
    demotionReason: null, needsAttestation: false, refusal: null, supersededBy: null, shadowedBy: null, gaps: [],
    change: 'NEW', translationNotes: [], ...over
})

const ROWS = [
    // 0: new, KEV, matched by an alias, checked
    row({ knownExploited: true, statementFindingId: 'GHSA-aaaa-bbbb-cccc', topProduct: 'pkg:oci/app@sha256:1',
        detailsSuffixRemoved: true, translationNotes: ['note one'] }),
    // 1: SAME: unchecked, checkable
    row({ statementIndex: 1, findingKey: 'pkg:npm/b@1|CVE-2099-0002', findingId: 'CVE-2099-0002', change: 'SAME',
        severityFrom: 'STATEMENT', discoveryMethodFrom: 'STATEMENT',
        current: { analysis: 'va1', scope: 'ORG', state: 'NOT_AFFECTED', justification: 'CODE_NOT_PRESENT', discoveryMethod: null } }),
    // 2: shadowed by a release assessment: unchecked, checkable
    row({ statementIndex: 2, findingKey: 'pkg:npm/c@1|CVE-2099-0003', findingId: 'CVE-2099-0003', targetScope: 'BRANCH',
        shadowedBy: 'RELEASE', change: 'CHANGES', severityFrom: 'ANALYSIS' }),
    // 3: refused for its details, which the server left out
    row({ statementIndex: 3, findingKey: 'pkg:npm/d@1|CVE-2099-0004', findingId: 'CVE-2099-0004', details: null,
        refusal: 'The VEX details holds a control or invisible formatting character', severityFrom: 'RECORD' }),
    // 4: superseded by entry 6 (statementIndex 5)
    row({ statementIndex: 4, findingKey: 'pkg:npm/e@1|CVE-2099-0005', findingId: 'CVE-2099-0005', supersededBy: 5,
        severityFrom: 'NONE', severity: null, discoveryMethodFrom: 'NONE', discoveryMethod: null }),
    // 5: needs an attestation
    row({ statementIndex: 5, findingKey: 'pkg:npm/e@1|CVE-2099-0005', findingId: 'CVE-2099-0005', needsAttestation: true,
        justification: 'PROTECTED_AT_PERIMETER' }),
    // 6: staged by a demotion, sets a risk level and a control whose description holds markup
    row({ statementIndex: 6, findingKey: 'pkg:npm/f@1|CVE-2099-0006', findingId: 'CVE-2099-0006', state: 'EXPLOITABLE',
        justification: null, verdict: 'STAGE', demotionReason: 'SAME_SCOPE_CONFLICT', riskLevel: 'HIGH',
        controls: [{ type: 'DESIGN', description: XSS }], gaps: ['RISK_LEVEL', 'CONTROLS'], details: XSS, change: 'CHANGES' })
]
const UNMATCHED = [
    { statementIndex: 7, findingId: 'CVE-2099-0007', reason: 'INVALID_STATEMENT', message: 'status is required', references: [] },
    { statementIndex: 8, findingId: 'CVE-2099-0008', reason: 'NO_ANALYSIS', message: null, references: [] },
    {
        statementIndex: 9, findingId: 'CVE-2099-0009', reason: 'NO_REFERENCE_MATCHED', message: null,
        references: [
            { productRef: null, topProduct: null, reason: 'NO_REFERENCE', packageHasOtherFindings: false },
            { productRef: 'cpe:2.3:a:x:y:1', topProduct: null, reason: 'NO_PRODUCT_PURL', packageHasOtherFindings: false },
            { productRef: 'urn:cdx:1/1#a', topProduct: null, reason: 'BOM_LINK', packageHasOtherFindings: false },
            { productRef: 'pkg:npm/me@1', topProduct: null, reason: 'RELEASE_ITSELF', packageHasOtherFindings: false },
            { productRef: 'pkg:npm/me@0.9', topProduct: null, reason: 'OTHER_RELEASE', packageHasOtherFindings: false },
            { productRef: 'pkg:npm/minimist', topProduct: null, reason: 'PRODUCT_WITHOUT_VERSION', packageHasOtherFindings: false },
            { productRef: 'pkg:npm/zzz@1', topProduct: null, reason: 'NO_MATCHING_FINDING', packageHasOtherFindings: false },
            { productRef: 'pkg:npm/a@1', topProduct: 'pkg:oci/app@sha256:1', reason: 'NO_MATCHING_FINDING', packageHasOtherFindings: true },
            { productRef: XSS, topProduct: null, reason: 'NO_PRODUCT_PURL', packageHasOtherFindings: false }
        ]
    }
]
const PREVIEW = { documentDigest: 'd1g', format: 'CDX_VEX', statementsTotal: 10, boundExceeded: false, errorMessages: [],
    rows: ROWS, unmatched: UNMATCHED }
const RESULT = { artifact: 'art1', applied: 1, staged: 1, attestationsDeferred: 0, errored: 0, errorMessages: [],
    skipped: [{ statementIndex: 6, findingKey: 'pkg:npm/f@1|CVE-2099-0006', reason: 'REFUSED',
        message: 'Justification is required by organization settings for NOT_AFFECTED findings' },
    { statementIndex: 5, findingKey: 'pkg:npm/e@1|CVE-2099-0005', reason: 'CHANGED_SINCE_PREVIEW', message: null }] }

let previewAnswer: any = PREVIEW
function answer () {
    mutate.mockImplementation(async (opts: any) => {
        const op = opts.mutation.definitions[0].name.value
        if (op === 'PreviewReleaseVexImport') return { data: { previewReleaseVexImport: previewAnswer } }
        if (op === 'ApplyReleaseVexImport') return { data: { applyReleaseVexImport: RESULT } }
        throw new Error('unexpected ' + op)
    })
}

const global = { stubs: { Modal: { props: ['show', 'title'], template: '<div v-if="show"><div>{{ title }}</div><slot/></div>' } } }
const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const selectOf = (w: any, id: string) => w.findAllComponents(NSelect).find((s: any) => s.attributes('data-testid') === id)
const FILE = new File(['{"bomFormat":"CycloneDX"}'], 'vex.cdx.json', { type: 'application/json' })

async function open () {
    const w = mount(Dialog, { props: { show: false, org: 'o1', release: 'r1' }, global, attachTo: document.body })
    await w.setProps({ show: true })
    await flushPromises()
    return w
}
async function chooseFile (w: any) {
    w.findComponent(NUpload).vm.$emit('update:fileList', [{ id: 'f', name: 'vex.cdx.json', status: 'pending', file: FILE }])
    await flushPromises()
}
async function choose (w: any, id: string, value: string) {
    selectOf(w, id).vm.$emit('update:value', value)
    await flushPromises()
}
async function previewed (w: any) {
    await chooseFile(w)
    await tid(w, 'import-vex-preview').trigger('click')
    await flushPromises()
}
const rowEl = (w: any, i: number) => tid(w, `import-vex-row-${KEY(i, ROWS[i].findingKey)}`)
const checkOf = (w: any, i: number) => rowEl(w, i).findComponent(NCheckbox)
const whatOf = (w: any, i: number) => rowEl(w, i).find('[data-testid="import-vex-what"]').text()
const applyButton = (w: any) => tid(w, 'import-vex-apply')
const variablesOf = (op: string) => mutate.mock.calls.map(c => c[0]).find(o => o.mutation.definitions[0].name.value === op)?.variables

beforeEach(() => { mutate.mockReset(); previewAnswer = PREVIEW; answer(); delete (window as any).__x })

describe('ImportReleaseVexModal: choose and preview (T-9)', () => {
    it('offers the scopes, the issuers and the discovery methods, Release and This organization by default', async () => {
        const w = await open()
        expect(selectOf(w, 'import-vex-scope').props('value')).toBe('RELEASE')
        expect(selectOf(w, 'import-vex-scope').props('options').map((o: any) => o.label))
            .toEqual(['Release', 'Branch', 'Component', 'Organization'])
        expect(selectOf(w, 'import-vex-issuer').props('value')).toBe('SELF')
        expect(selectOf(w, 'import-vex-issuer').props('options').map((o: any) => [o.label, o.value])).toEqual([
            ['This organization', 'SELF'], ['The supplier of the component', 'VENDOR'], ['Someone else', 'THIRD_PARTY']])
        expect(selectOf(w, 'import-vex-method').props('options').map((o: any) => o.label)).toEqual([
            'SBOM analysis', 'Security testing', 'Supplier notification', 'External report', 'Internal review'])
        expect(tid(w, 'import-vex-org-help').exists()).toBe(false)
        await choose(w, 'import-vex-scope', 'ORG')
        expect(tid(w, 'import-vex-org-help').text()).toBe('An organization-wide assessment must be confirmed for each '
            + 'release before an FDA package can be finalized')
        expect(tid(w, 'import-vex-preview').attributes('disabled')).toBeDefined()
        w.unmount()
    })

    it('previews the file with the release, scope, issuer and method', async () => {
        const w = await open()
        await choose(w, 'import-vex-method', 'SUPPLIER_NOTIFICATION')
        await previewed(w)
        expect(variablesOf('PreviewReleaseVexImport')).toEqual({ release: 'r1', file: FILE, scope: 'RELEASE',
            issuerClass: 'SELF', discoveryMethod: 'SUPPLIER_NOTIFICATION' })
        expect(tid(w, 'import-vex-summary').text()).toContain('CycloneDX VEX: 10 entries, 7 rows')
        w.unmount()
    })

    it('renders each row: alias, product, KEV, current, new state, severity and method sources, risk, gaps', async () => {
        const w = await open()
        await previewed(w)
        const r0 = rowEl(w, 0)
        expect(r0.text()).toContain('CVE-2099-0001')
        expect(r0.find('[data-testid="import-vex-named-as"]').text()).toBe('named as GHSA-aaaa-bbbb-cccc')
        expect(r0.text()).toContain('in pkg:oci/app@sha256:1')
        expect(r0.find('[data-testid="import-vex-kev"]').exists()).toBe(true)
        expect(r0.text()).toContain('None')
        expect(r0.text()).toContain('Not Affected, Code Not Reachable')
        expect(r0.find('[data-testid="import-vex-severity"]').text()).toBe('High (from the finding)')
        expect(r0.find('[data-testid="import-vex-method-cell"]').text()).toBe('Supplier notification (chosen here)')
        expect(r0.find('[data-testid="import-vex-gaps"]').text()).toBe('none')
        expect(rowEl(w, 1).text()).toContain('Not Affected, Code Not Present (Organization)')
        expect(rowEl(w, 1).find('[data-testid="import-vex-severity"]').text()).toBe('High (from the VEX)')
        expect(rowEl(w, 1).find('[data-testid="import-vex-method-cell"]').text()).toBe('Supplier notification (from the VEX)')
        expect(rowEl(w, 2).find('[data-testid="import-vex-severity"]').text()).toBe('High (from the current assessment)')
        expect(rowEl(w, 3).find('[data-testid="import-vex-severity"]').text()).toBe('High (from the vulnerability record)')
        expect(rowEl(w, 4).find('[data-testid="import-vex-severity"]').text()).toBe('None (none)')
        expect(rowEl(w, 4).find('[data-testid="import-vex-method-cell"]').text()).toBe('None (none)')
        const r6 = rowEl(w, 6)
        expect(r6.findAll('[data-testid="import-vex-risk"]').map((e: any) => e.text()))
            .toEqual(['Risk level: High', `Risk control: Design: ${XSS}`])
        expect(r6.find('[data-testid="import-vex-gaps"]').text()).toBe('risk level, controls')
        w.unmount()
    })

    it('checks what changes by default; SAME and shadowed rows unchecked but checkable; refused and superseded not', async () => {
        const w = await open()
        await previewed(w)
        const state = ROWS.map((_r, i) => [checkOf(w, i).props('checked'), checkOf(w, i).props('disabled')])
        expect(state).toEqual([
            [true, false], [false, false], [false, false], [false, true], [false, true], [true, false], [true, false]])
        w.unmount()
    })

    it('says what happens: applied, attestation, demotion, refused, superseded and shadowed', async () => {
        const w = await open()
        await previewed(w)
        expect(whatOf(w, 0)).toBe('Applied')
        expect(whatOf(w, 2)).toBe('A release assessment keeps answering for this release; this writes a branch '
            + 'assessment that applies to other releases only')
        expect(whatOf(w, 3)).toBe('Would be refused: The VEX details holds a control or invisible formatting character')
        expect(whatOf(w, 4)).toBe('Superseded by entry 6')
        expect(whatOf(w, 5)).toBe('Needs a mitigation attestation first')
        expect(whatOf(w, 6)).toBe('Staged for review: an existing analysis at this scope says otherwise')
        w.unmount()
    })

    it('Stage everything for review stages every row (attestation note kept), and back (F-8)', async () => {
        const w = await open()
        await previewed(w)
        w.findComponent(NRadioGroup).vm.$emit('update:value', 'STAGE')
        await flushPromises()
        expect(whatOf(w, 0)).toBe('Staged for review')
        expect(whatOf(w, 5)).toBe('Staged for review (a mitigation attestation is asked at accept)')
        expect(whatOf(w, 6)).toBe('Staged for review')
        expect(whatOf(w, 3)).toContain('Would be refused: ')
        expect(whatOf(w, 4)).toBe('Superseded by entry 6')
        expect(mutate).toHaveBeenCalledTimes(1)
        w.findComponent(NRadioGroup).vm.$emit('update:value', 'AUTO_ACCEPT')
        await flushPromises()
        expect(whatOf(w, 0)).toBe('Applied')
        expect(whatOf(w, 5)).toBe('Needs a mitigation attestation first')
        w.unmount()
    })

    it('lists the unmatched entries with each statement and reference reason', async () => {
        const w = await open()
        await previewed(w)
        expect(tid(w, 'import-vex-unmatched').text()).toContain('Entries that match no finding of this release (3)')
        expect(tid(w, 'import-vex-unmatched-7').text()).toContain('not a valid statement: status is required')
        expect(tid(w, 'import-vex-unmatched-8').text()).toContain('has no analysis')
        const refs = tid(w, 'import-vex-unmatched-9').findAll('[data-testid="import-vex-ref"]').map((e: any) => e.text())
        expect(refs).toEqual([
            '(no product): names no product',
            'cpe:2.3:a:x:y:1: not a package URL',
            'urn:cdx:1/1#a: a CycloneDX BOM-Link (not matched)',
            'pkg:npm/me@1: names this release, not a package',
            'pkg:npm/me@0.9: names another release of this component (or a release this one is built from), not a package',
            'pkg:npm/minimist: no version',
            'pkg:npm/zzz@1: not reported for this package',
            'pkg:npm/a@1 in pkg:oci/app@sha256:1: The package is in this release; this vulnerability is not reported for it',
            `${XSS}: not a package URL`
        ])
        expect(tid(w, 'import-vex-unmatched-9').text()).toContain('matches no finding of this release')
        w.unmount()
    })

    it('expanding a row shows details, the suffix note and translation notes; a refused row has no details block', async () => {
        const w = await open()
        await previewed(w)
        await rowEl(w, 0).find('[data-testid="import-vex-expand"]').trigger('click')
        const d0 = tid(w, `import-vex-detail-${KEY(0, ROWS[0].findingKey)}`)
        expect(d0.find('[data-testid="import-vex-details"]').text()).toContain('Line one\nLine two')
        expect(d0.find('[data-testid="import-vex-suffix-removed"]').text())
            .toBe('ReARM\'s assessment summary was taken off the details')
        expect(d0.find('[data-testid="import-vex-notes"]').text()).toContain('note one')
        await rowEl(w, 3).find('[data-testid="import-vex-expand"]').trigger('click')
        const d3 = tid(w, `import-vex-detail-${KEY(3, ROWS[3].findingKey)}`)
        expect(d3.exists()).toBe(true)
        expect(d3.find('[data-testid="import-vex-details"]').exists()).toBe(false)
        expect(whatOf(w, 3)).toBe('Would be refused: The VEX details holds a control or invisible formatting character')
        w.unmount()
    })

    it('boundExceeded shows the alert and disables Apply', async () => {
        previewAnswer = { ...PREVIEW, boundExceeded: true, rows: [], errorMessages: ['The import is over its limits'] }
        const w = await open()
        await choose(w, 'import-vex-method', 'SBOM_ANALYSIS')
        await previewed(w)
        expect(tid(w, 'import-vex-bound').exists()).toBe(true)
        expect(tid(w, 'import-vex-messages').text()).toContain('The import is over its limits')
        expect(applyButton(w).attributes('disabled')).toBeDefined()
        w.unmount()
    })

    it('a refused preview shows the server text', async () => {
        mutate.mockRejectedValueOnce({ message: 'x', graphQLErrors: [{ message: 'Release not found' }] })
        const w = await open()
        await previewed(w)
        expect(tid(w, 'import-vex-error').text()).toBe('Release not found')
        w.unmount()
    })
})

describe('ImportReleaseVexModal: apply (T-9)', () => {
    it('Apply is disabled without a discovery method, and without a checked row', async () => {
        const w = await open()
        await previewed(w)
        expect(applyButton(w).attributes('disabled')).toBeDefined()
        await choose(w, 'import-vex-method', 'SUPPLIER_NOTIFICATION')
        expect(applyButton(w).attributes('disabled')).toBeUndefined()
        for (const i of [0, 5, 6]) {
            checkOf(w, i).vm.$emit('update:checked', false)
            await flushPromises()
        }
        expect(applyButton(w).attributes('disabled')).toBeDefined()
        w.unmount()
    })

    it('sends the file, digest, scope, issuer, method, mode and exactly the checked pairs', async () => {
        const w = await open()
        await choose(w, 'import-vex-method', 'SUPPLIER_NOTIFICATION')
        await choose(w, 'import-vex-issuer', 'VENDOR')
        await previewed(w)
        checkOf(w, 1).vm.$emit('update:checked', true)
        checkOf(w, 0).vm.$emit('update:checked', false)
        checkOf(w, 3).vm.$emit('update:checked', true)
        await flushPromises()
        w.findComponent(NRadioGroup).vm.$emit('update:value', 'STAGE')
        await flushPromises()
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(variablesOf('ApplyReleaseVexImport')).toEqual({
            release: 'r1', file: FILE, scope: 'RELEASE', issuerClass: 'VENDOR', discoveryMethod: 'SUPPLIER_NOTIFICATION',
            mode: 'STAGE', documentDigest: 'd1g',
            rows: [
                { statementIndex: 1, findingKey: 'pkg:npm/b@1|CVE-2099-0002' },
                { statementIndex: 5, findingKey: 'pkg:npm/e@1|CVE-2099-0005' },
                { statementIndex: 6, findingKey: 'pkg:npm/f@1|CVE-2099-0006' }
            ]
        })
        w.unmount()
    })

    it('shows the counts and each skipped row with its reason, and emits applied', async () => {
        const w = await open()
        await choose(w, 'import-vex-method', 'SUPPLIER_NOTIFICATION')
        await previewed(w)
        await applyButton(w).trigger('click')
        await flushPromises()
        const text = tid(w, 'import-vex-result').text()
        expect(text).toContain('Applied: 1')
        expect(text).toContain('Staged for review: 1')
        expect(text).toContain('Waiting for a mitigation attestation: 0')
        expect(text).toContain('Errors: 0')
        expect(tid(w, 'import-vex-skipped').text()).toContain('Entry 7, CVE-2099-0006: refused: Justification is required '
            + 'by organization settings for NOT_AFFECTED findings')
        expect(tid(w, 'import-vex-skipped').text()).toContain('Entry 6, CVE-2099-0005: changed since the preview')
        expect(w.emitted('applied')?.[0]?.[0]).toMatchObject({ artifact: 'art1', applied: 1 })
        expect(tid(w, 'import-vex-apply').exists()).toBe(false)
        w.unmount()
    })

    it('a new file, scope or issuer clears the preview', async () => {
        const w = await open()
        await previewed(w)
        expect(tid(w, 'import-vex-rows').exists()).toBe(true)
        await choose(w, 'import-vex-scope', 'COMPONENT')
        expect(tid(w, 'import-vex-rows').exists()).toBe(false)
        w.unmount()
    })

    it('a refused apply shows the server text and emits nothing', async () => {
        const w = await open()
        await choose(w, 'import-vex-method', 'SUPPLIER_NOTIFICATION')
        await previewed(w)
        mutate.mockRejectedValueOnce({ message: 'x', graphQLErrors: [{ message: 'The file differs from the one previewed; preview it again' }] })
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(tid(w, 'import-vex-error').text()).toBe('The file differs from the one previewed; preview it again')
        expect(w.emitted('applied')).toBeUndefined()
        w.unmount()
    })
})

describe('ImportReleaseVexModal: VEX text is text (T-10, FDAW-165 F-6)', () => {
    it('the component source binds no raw markup', () => {
        const code = readFileSync(resolve(__dirname, 'ImportReleaseVexModal.vue'), 'utf8')
        expect(code).not.toContain('v-html')
        expect(code).not.toContain('innerHTML')
    })

    it('markup in details, a control description and an unmatched reference renders literally', async () => {
        const w = await open()
        await previewed(w)
        await rowEl(w, 6).find('[data-testid="import-vex-expand"]').trigger('click')
        const d6 = tid(w, `import-vex-detail-${KEY(6, ROWS[6].findingKey)}`)
        expect(d6.find('[data-testid="import-vex-details"]').text()).toContain(XSS)
        expect(rowEl(w, 6).find('[data-testid="import-vex-risk"]:last-child').text()).toContain(XSS)
        expect(tid(w, 'import-vex-unmatched-9').text()).toContain(XSS)
        expect(w.find('img').exists()).toBe(false)
        expect(document.querySelector('img')).toBeNull()
        expect((window as any).__x).toBeUndefined()
        w.unmount()
    })

    it('multi-line text keeps its line breaks through CSS', () => {
        const code = readFileSync(resolve(__dirname, 'ImportReleaseVexModal.vue'), 'utf8')
        expect(code).toMatch(/\.vex-text \{\s*white-space: pre-wrap;/)
    })
})

// FDAW-212 T-1: naive-ui 2.45's n-space gives every item wrapper the same key, so a v-if child that comes or goes among
// other items made Vue log "Duplicate keys found during update" after each preview. Each walk below goes through the
// states the tester saw warn (preview, method change, stage, expand, refused and successful apply, errors, bound
// exceeded) with Vue's warnHandler collecting, and fails on any duplicate-key warning.
describe('ImportReleaseVexModal: no duplicate-key warnings (FDAW-212 T-1)', () => {
    async function watched () {
        const warnings: string[] = []
        const config = { warnHandler: (msg: string) => { warnings.push(msg) } }
        const w = mount(Dialog, { props: { show: false, org: 'o1', release: 'r1' }, global: { ...global, config },
            attachTo: document.body })
        await w.setProps({ show: true })
        await flushPromises()
        return { w, duplicateKeys: () => warnings.filter(m => m.includes('Duplicate keys')) }
    }

    it('preview, method change, stage everything, expand and apply', async () => {
        const { w, duplicateKeys } = await watched()
        await previewed(w)
        expect(duplicateKeys()).toEqual([])
        await choose(w, 'import-vex-method', 'SBOM_ANALYSIS')
        await tid(w, 'import-vex-mode').findComponent(NRadioGroup).vm.$emit('update:value', 'STAGE')
        await flushPromises()
        await rowEl(w, 0).find('[data-testid="import-vex-expand"]').trigger('click')
        await flushPromises()
        expect(duplicateKeys()).toEqual([])
        await tid(w, 'import-vex-mode').findComponent(NRadioGroup).vm.$emit('update:value', 'AUTO_ACCEPT')
        await flushPromises()
        mutate.mockRejectedValueOnce(new Error('The file differs from the one previewed; preview it again'))
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(tid(w, 'import-vex-error').exists()).toBe(true)
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(tid(w, 'import-vex-result').exists()).toBe(true)
        expect(duplicateKeys()).toEqual([])
        w.unmount()
    })

    it('an error, then a preview over the limits with messages, then an error again', async () => {
        const { w, duplicateKeys } = await watched()
        mutate.mockRejectedValueOnce(new Error('Only CycloneDX JSON VEX and OpenVEX JSON can be imported here'))
        await previewed(w)
        expect(tid(w, 'import-vex-error').exists()).toBe(true)
        previewAnswer = { ...PREVIEW, boundExceeded: true, errorMessages: ['too many entries', 'too many rows'] }
        await tid(w, 'import-vex-preview').trigger('click')
        await flushPromises()
        expect(tid(w, 'import-vex-messages').exists()).toBe(true)
        mutate.mockRejectedValueOnce(new Error('Not authorized'))
        await tid(w, 'import-vex-preview').trigger('click')
        await flushPromises()
        expect(duplicateKeys()).toEqual([])
        w.unmount()
    })
})
