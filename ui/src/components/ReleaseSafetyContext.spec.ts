// @vitest-environment happy-dom
//
// The release Safety Context tab: a row names the broader level it overrides, and a level
// carried from a previous package version is marked with that version. On a product release the
// tab is the device view: a "Release" column, the summary card and completeness banners.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { NCheckbox, NDataTable, NTooltip } from 'naive-ui'
import { acceptedDetail, columnsScrollX, issuerOverrideTooltip, rulesSentences } from '@/utils/safetyContextView'
import { HELP_CONTENT_STYLE } from './safetyHelpStyle'

const CARRIED_NOT_COUNTED = '; levels carried from a previous package version are not counted'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {} }), RouterLink: { props: ['to'], template: '<a :href="to"><slot/></a>' } }))
vi.mock('sweetalert2', () => ({ default: { fire: vi.fn() } }))
// No user record: the Safety impact report link (ReleaseSafetyContextImpactLink.spec.ts) stays hidden here.
vi.mock('vuex', () => ({ useStore: () => ({ getters: { myuser: null } }) }))
const { default: Swal } = await import('sweetalert2')
const { default: ReleaseSafetyContext } = await import('./ReleaseSafetyContext.vue')
const { helpShownByText, sampleShown, tap } = await import('./safetyHelpTapEvents')

function docName (doc: any): string {
    return doc?.definitions?.[0]?.name?.value ?? ''
}

const tooltip = { template: '<span><slot name="trigger"/><slot/></span>' }

function row (over: any) {
    return {
        uuid: 'r1', kind: 'RECORD', org: 'org-1', recordStatus: 'ACTIVE', releaseUuid: 'rel-1', scope: 'RELEASE',
        componentPurl: 'pkg:generic/acme/pump@1.1.0', schemeKey: 'IEC-62304', levelRaw: 'Class B',
        levelNormalized: 'Class B', sourceRedacted: false, appliesToRelease: 'rel-1', ...over
    }
}

function releaseView (rows: any[], over: any = {}) {
    return {
        release: 'rel-1', productView: false, rows, totalRows: rows.length, summary: [], constituentReleaseCount: 1,
        evaluatedReleaseCount: 1, hiddenReleaseCount: 0, hiddenLevelCount: 0, pendingInventoryReleaseCount: 0,
        complete: true, incompleteReasons: [], ...over
    }
}

function setWidth (px: number) {
    (window as any).happyDOM.setViewport({ width: px, height: 800 })
}

function restoreWidth () {
    (window as any).happyDOM.setViewport({ width: 1024, height: 768 })
}

async function mounted (rows: any[], over: any = {}) {
    // Routed by query document: the tab asks the release summary first, then the view.
    query.mockImplementation(({ query: doc }: any) => Promise.resolve(docName(doc) === 'GetSafetyContextReleaseSummary'
        ? { data: { getSafetyContextReleaseSummary: { canRead: true, pending: 0 } } }
        : { data: { getSafetyContextReleaseView: releaseView(rows, over) } }))
    const w = mount(ReleaseSafetyContext, {
        props: { orgUuid: 'org-1', releaseUuid: 'rel-1' },
        global: { stubs: { NTooltip: tooltip, Tooltip: tooltip, SafetyContextProposals: true, SafetyContextSourceModal: true } }
    })
    await flushPromises()
    return w
}

describe('SAFE-37 layout', () => {
    beforeEach(() => { query.mockReset(); setWidth(1280) })
    afterEach(() => { restoreWidth() })

    const HOSTILE = 'pkg:generic/acme/<img src=x onerror=alert(1)>@1'

    function componentCells (w: any) {
        return w.findAll('[data-col-key="componentPurl"]')
    }

    it('t3 the Component cell shows name and version over the full purl, with no ellipsis', async () => {
        const w = await mounted([
            row({ uuid: 'o1', componentPurl: 'pkg:generic/acme/acme-pump-firmware@1.1.0' }),
            row({ uuid: 'o2', componentPurl: 'pkg:generic/acme/pump@1.0.0?os=linux#sub' }),
            row({ uuid: 'o8', componentPurl: '@1.0.0' }),
            row({ uuid: 'o9', componentPurl: null }),
            row({ uuid: 'o10', componentPurl: HOSTILE })
        ])
        const cells = componentCells(w)
        expect(cells[0].text()).toBe('Component')
        const expected: Array<[string, string | null]> = [
            ['acme-pump-firmware 1.1.0', 'pkg:generic/acme/acme-pump-firmware@1.1.0'],
            ['pump 1.0.0', 'pkg:generic/acme/pump@1.0.0?os=linux#sub'],
            ['@1.0.0', null],
            ['-', null],
            ['<img src=x onerror=alert(1)> 1', HOSTILE]
        ]
        expected.forEach(([name, purl], i) => {
            const cell = cells[i + 1]
            expect(cell.find('[data-testid="safety-component-name"]').text()).toBe(name)
            const line2 = cell.find('[data-testid="safety-component-purl"]')
            expect(line2.exists() ? line2.text() : null).toBe(purl)
            expect(cell.find('.n-ellipsis').exists()).toBe(false)
        })
        expect(cells[5].find('img').exists()).toBe(false)
        expect(cells[5].text()).toContain('<img src=x onerror=alert(1)>')
    })

    async function attached (productView: boolean) {
        query.mockImplementation(({ query: doc }: any) => Promise.resolve(docName(doc) === 'GetSafetyContextReleaseSummary'
            ? { data: { getSafetyContextReleaseSummary: { canRead: true, pending: 0 } } }
            : { data: { getSafetyContextReleaseView: releaseView([row({})], { productView }) } }))
        const w = mount(ReleaseSafetyContext, {
            props: { orgUuid: 'org-1', releaseUuid: 'rel-1' },
            attachTo: document.body,
            global: { stubs: { NTooltip: tooltip, Tooltip: tooltip, SafetyContextProposals: true, SafetyContextSourceModal: true } }
        })
        await flushPromises()
        return w
    }

    function rules (): Element | null {
        return document.querySelector('[data-testid="safety-context-rules"]')
    }

    function ruleTexts (): string[] {
        return Array.from(rules()?.querySelectorAll('p') ?? []).map(p => p.textContent ?? '')
    }

    // SAFE-69 w4 (was t4): the rules moved from an inline region to a click popover beside the one line.
    it('w4 the info box is one line; How levels apply opens the rules in a popover, closed on every mount', async () => {
        document.body.innerHTML = ''
        const w = await attached(false)
        try {
            const text = w.find('[data-testid="safety-context-not-verified-text"]')
            expect(text.text()).toBe('Declared by the issuer; not verified by ReARM.')
            const button = w.find('[data-testid="safety-context-rules-button"]')
            expect(button.element.tagName).toBe('BUTTON')
            expect(button.text()).toBe('How levels apply')
            expect(button.attributes('tabindex')).not.toBe('-1')
            expect(button.attributes('aria-expanded')).toBe('false')
            expect(button.attributes('aria-controls')).toBeTruthy()
            expect(w.findComponent({ name: 'Popover' }).exists()).toBe(true)
            expect(rules()).toBeNull()
            expect(w.find('[data-testid="safety-context-not-verified"]').text())
                .toBe('Declared by the issuer; not verified by ReARM.How levels apply')
            for (const s of rulesSentences(false)) expect(document.body.textContent).not.toContain(s)

            await button.trigger('click')
            await flushPromises()
            expect(button.attributes('aria-expanded')).toBe('true')
            expect(rules()).not.toBeNull()
            expect(rules()!.getAttribute('id')).toBe(button.attributes('aria-controls'))
            expect(ruleTexts()).toEqual(rulesSentences(false))
            expect(w.find('[data-testid="safety-context-not-verified"]').element.contains(rules())).toBe(false)

            await button.trigger('click')
            await flushPromises()
            expect(button.attributes('aria-expanded')).toBe('false')
        } finally {
            w.unmount()
        }
        document.body.innerHTML = ''
        const p = await attached(true)
        try {
            const again = p.find('[data-testid="safety-context-rules-button"]')
            expect(again.attributes('aria-expanded')).toBe('false')
            await again.trigger('click')
            await flushPromises()
            expect(ruleTexts()).toEqual(rulesSentences(true))
        } finally {
            p.unmount()
        }
    })

    // SAFE-69 F-2: on the wide layout the popover is bounded by half the window, padding included
    // (safetyHelpStyle.spec.ts h3); below WIDE_LAYOUT_MIN_WIDTH the rules open inline inside the info box,
    // so they wrap inside the page at phone width.
    it('w4b the rules popover is bounded on a wide window and opens inline in the box on a narrow one', async () => {
        document.body.innerHTML = ''
        const wide = await attached(false)
        try {
            await wide.find('[data-testid="safety-context-rules-button"]').trigger('click')
            await flushPromises()
            const body = rules()!.closest('.n-popover')
            expect(body).not.toBeNull()
            expect(body!.getAttribute('style')).toContain('max-width: min(480px, calc(50vw - 16px)); box-sizing: border-box;')
        } finally {
            wide.unmount()
        }
        for (const px of [360, 375, 414, 767]) {
            document.body.innerHTML = ''
            setWidth(px)
            const w = await attached(px === 375)
            try {
                const box = w.find('[data-testid="safety-context-not-verified"]')
                const button = w.find('[data-testid="safety-context-rules-button"]')
                expect(w.findComponent({ name: 'Popover' }).exists()).toBe(false)
                expect(button.attributes('aria-expanded')).toBe('false')
                expect(rules()).toBeNull()

                await button.trigger('click')
                await flushPromises()
                expect(button.attributes('aria-expanded')).toBe('true')
                expect(rules()).not.toBeNull()
                expect(rules()!.getAttribute('id')).toBe(button.attributes('aria-controls'))
                expect(box.element.contains(rules())).toBe(true)
                expect(rules()!.closest('.n-popover')).toBeNull()
                expect(ruleTexts()).toEqual(rulesSentences(px === 375))

                await button.trigger('click')
                await flushPromises()
                expect(button.attributes('aria-expanded')).toBe('false')
                expect(rules()).toBeNull()
            } finally {
                w.unmount()
            }
        }
    })

    it('t5 every levels column has its width, Source is pinned right and scroll-x is the sum', async () => {
        const w = await mounted([row({})])
        const table = w.findComponent(NDataTable)
        expect(table.attributes('data-testid')).toBe('safety-context-records')
        const cols: any[] = table.props('columns')
        expect(cols.map((c: any) => [c.key, c.width])).toEqual([
            ['componentPurl', 360], ['assetRefId', 110], ['schemeKey', 100], ['scope', 130], ['levelRaw', 150],
            ['recordStatus', 120], ['acceptedVia', 140], ['issuerClassEffective', 110], ['sourceArtifact', 130]
        ])
        for (const c of cols) {
            expect(typeof c.width).toBe('number')
            expect(c.width).toBeGreaterThan(0)
        }
        const component = cols.find((c: any) => c.key === 'componentPurl')
        expect(component.minWidth).toBeUndefined()
        expect(component.ellipsis).toBeUndefined()
        expect(cols[cols.length - 1].key).toBe('sourceArtifact')
        expect(cols[cols.length - 1].fixed).toBe('right')
        expect(cols.filter((c: any) => c.fixed).length).toBe(1)
        // SAFE-69 w5: Component 360 (was 260), so 1350 (was 1250) and 1470 on a product (was 1370).
        expect(table.props('scrollX')).toBe(1350)
        expect(table.props('scrollX')).toBe(columnsScrollX(cols))
        const sourceCells = w.findAll('td[data-col-key="sourceArtifact"]')
        expect(sourceCells.length).toBeGreaterThan(0)
        for (const c of sourceCells) expect(c.classes()).toContain('n-data-table-td--fixed-right')

        const p = await mounted([row({})], { productView: true })
        const pTable = p.findComponent(NDataTable)
        const pCols: any[] = pTable.props('columns')
        expect(pCols[0].key).toBe('appliesToRelease')
        expect(pCols[0].width).toBe(120)
        expect(pTable.props('scrollX')).toBe(1470)
    })
})

describe('SAFE-40 phone width', () => {
    beforeEach(() => { query.mockReset() })
    afterEach(() => { restoreWidth() })

    const NARROW_WIDTHS = [
        ['componentPurl', 180], ['assetRefId', 110], ['schemeKey', 100], ['scope', 130], ['levelRaw', 150],
        ['recordStatus', 120], ['acceptedVia', 140], ['issuerClassEffective', 110], ['sourceArtifact', 130]
    ]

    function table (w: any) {
        return w.findComponent(NDataTable)
    }

    function columns (w: any): any[] {
        return table(w).props('columns')
    }

    function fixedRightSourceCells (w: any) {
        return w.findAll('td[data-col-key="sourceArtifact"]').filter((c: any) => c.classes().includes('n-data-table-td--fixed-right'))
    }

    function expectNarrow (w: any, scrollX: number) {
        expect(columns(w).some((c: any) => 'fixed' in c)).toBe(false)
        expect(table(w).props('scrollX')).toBe(scrollX)
        expect(table(w).props('scrollX')).toBe(columnsScrollX(columns(w)))
        expect(w.findAll('td.n-data-table-td--fixed-right').length).toBe(0)
    }

    function expectWide (w: any) {
        const cols = columns(w)
        expect(table(w).props('scrollX')).toBe(1350)
        expect(cols.find((c: any) => c.key === 'componentPurl').width).toBe(360)
        expect(cols[cols.length - 1].key).toBe('sourceArtifact')
        expect(cols[cols.length - 1].fixed).toBe('right')
        const source = w.findAll('td[data-col-key="sourceArtifact"]')
        expect(source.length).toBeGreaterThan(0)
        expect(fixedRightSourceCells(w).length).toBe(source.length)
    }

    it('c1 below 768 px no column is pinned and Component is 180 wide; 768 px and up as SAFE-37', async () => {
        setWidth(375)
        const w = await mounted([row({})])
        expect(columns(w).map((c: any) => [c.key, c.width])).toEqual(NARROW_WIDTHS)
        expectNarrow(w, 1170)
        const cell = w.findAll('[data-col-key="componentPurl"]')[1]
        expect(cell.find('[data-testid="safety-component-name"]').text()).toBe('pump 1.1.0')
        expect(cell.find('[data-testid="safety-component-purl"]').text()).toBe('pkg:generic/acme/pump@1.1.0')

        const p = await mounted([row({})], { productView: true })
        expect(columns(p)[0].key).toBe('appliesToRelease')
        expect(columns(p)[0].width).toBe(120)
        expect(columns(p)[1].key).toBe('componentPurl')
        expect(columns(p)[1].width).toBe(180)
        expectNarrow(p, 1290)

        setWidth(767)
        const at767 = await mounted([row({})])
        expectNarrow(at767, 1170)

        setWidth(768)
        const at768 = await mounted([row({})])
        expectWide(at768)
    })

    it('c1 the levels table follows a window resize across 768 px without a reload', async () => {
        setWidth(1280)
        const w = await mounted([row({})])
        expectWide(w)
        setWidth(375)
        await nextTick()
        expect(columns(w).map((c: any) => [c.key, c.width])).toEqual(NARROW_WIDTHS)
        expectNarrow(w, 1170)
        setWidth(1280)
        await nextTick()
        expectWide(w)
    })
})

describe('ReleaseSafetyContext', () => {
    beforeEach(() => { query.mockReset() })

    it('names the level a row overrides', async () => {
        const w = await mounted([row({ overridesScope: 'COMPONENT', overridesLevel: 'Class C' })])
        expect(w.text()).toContain('overrides Component: Class C')
    })

    it('marks a level carried from a previous package version', async () => {
        const w = await mounted([row({
            carried: true, componentPurl: 'pkg:generic/acme/pump@1.0.0', shownForPurl: 'pkg:generic/acme/pump@1.1.0'
        })])
        expect(w.text()).toContain('carried from 1.0.0')
        expect(w.text()).toContain('declared for pkg:generic/acme/pump@1.0.0; no level declared yet for pkg:generic/acme/pump@1.1.0')
    })

    it('shows neither for a plain row', async () => {
        const w = await mounted([row({})])
        expect(w.text()).not.toContain('overrides Component')
        expect(w.text()).not.toContain('carried from ')
    })

    it('does not wrap a plain scope cell with no override or cross-release link', async () => {
        const w = await mounted([row({})])
        const cell = w.findAll('[data-col-key="scope"]')[1]
        expect(cell.html()).not.toContain('<span')
    })

    it('marks most stringent only when several non-carried active levels share the component and scheme', async () => {
        const w = await mounted([
            row({ uuid: 'r1', componentMostConservative: true }),
            row({ uuid: 'r2', carried: true, shownForPurl: 'pkg:generic/acme/pump@1.1.0' })
        ])
        const cell = w.findAll('[data-col-key="levelRaw"]')[1]
        expect(cell.text()).not.toContain('most stringent')
    })

    it('does not mark most stringent for a lone active level even when componentMostConservative is set', async () => {
        const w = await mounted([row({ componentMostConservative: true })])
        const cell = w.findAll('[data-col-key="levelRaw"]')[1]
        expect(cell.text()).not.toContain('most stringent')
    })

    it('falls back to the raw scope value for a scope with no label', async () => {
        const w = await mounted([row({ scope: 'UNKNOWN_SCOPE' })])
        expect(w.text()).toContain('UNKNOWN_SCOPE')
    })

    it('strips only the version from the carried purl, not a leading empty host', async () => {
        const w = await mounted([row({ carried: true, componentPurl: '@1.0.0', shownForPurl: 'pkg:generic/acme/pump@1.1.0' })])
        expect(w.text()).toContain('carried from 1.0.0')
    })

    it('strips qualifiers and the subpath from the carried purl version', async () => {
        const w = await mounted([row({
            carried: true, componentPurl: 'pkg:generic/acme/pump@1.0.0?os=linux#sub', shownForPurl: 'pkg:generic/acme/pump@1.1.0'
        })])
        expect(w.text()).toContain('carried from 1.0.0')
        expect(w.text()).not.toContain('carried from 1.0.0?os=linux')
    })

    it('names the version of a level uploaded on another release', async () => {
        const w = await mounted([row({ releaseUuid: 'rel-2', sourceReleaseVersion: '2.0.0' })])
        expect(w.text()).toContain('uploaded on 2.0.0')
    })

    it('does not mark most stringent for several active levels unless componentMostConservative is set', async () => {
        const w = await mounted([row({ uuid: 'r1' }), row({ uuid: 'r2' })])
        const cells = w.findAll('[data-col-key="levelRaw"]')
        expect(cells[1].text()).not.toContain('most stringent')
        expect(cells[2].text()).not.toContain('most stringent')
    })

    it('asks for the release view with up to 500 rows', async () => {
        await mounted([row({})])
        const call = query.mock.calls.map((c: any) => c[0]).find((c: any) => docName(c.query) === 'GetSafetyContextReleaseView')
        expect(call.query.loc.source.body).toContain('getSafetyContextReleaseView')
        expect(call.variables).toMatchObject({ org: 'org-1', release: 'rel-1', includeSuperseded: false, limit: 500 })
    })

    it('says a level was uploaded on a release not visible to you, with no link, when the source is withheld', async () => {
        const w = await mounted([row({ releaseUuid: null, sourceRedacted: true, scope: 'ORG' })])
        const cell = w.findAll('[data-col-key="scope"]')[1]
        expect(cell.text()).toContain('Organization')
        expect(cell.text()).toContain('uploaded on a release not visible to you')
        expect(cell.find('a').exists()).toBe(false)
    })

    it('names no reviewer and shows no archived tag on a withheld row', async () => {
        const w = await mounted([row({
            releaseUuid: null, sourceRedacted: true, acceptedVia: 'MANUAL', sourceDeleted: null, gateRule: 'DOWNGRADE'
        })])
        expect(w.find('[data-col-key="acceptedVia"]:not(th)').text()).toBe('reviewer (not visible to you)Lower than the current level')
        expect(w.text()).not.toContain('source archived')
    })
})

describe('ReleaseSafetyContext device view (product release)', () => {
    beforeEach(() => { query.mockReset() })

    const product = (rows: any[], over: any = {}) => mounted(rows, { productView: true, ...over })

    // SAFE-69 w1 (was "no summary card"): a component view shows the card, in its own forms.
    it('w1 non-product view: the summary card without a release count, no "Release" column, no banner', async () => {
        const w = await mounted([row({})], { incompleteReasons: ['READ_CAP'], complete: false })
        expect(w.find('[data-col-key="appliesToRelease"]').exists()).toBe(false)
        expect(w.find('[data-testid="safety-context-summary"]').text()).toContain('Most stringent level per scheme')
        expect(w.find('[data-testid="safety-summary-empty"]').text())
            .toBe('No safety integrity levels are shown, but the levels of this release are incomplete: some may be missing.')
        expect(w.find('[data-testid^="safety-banner-"]').exists()).toBe(false)
        // The rule sentences are in the How levels apply popover now (w4), not inline.
        expect(w.text()).not.toContain('Levels come from SAFETY_CONTEXT')

        const ranked = await mounted([row({})], {
            summary: [{ schemeKey: 'IEC-62304', level: 'Class C', levelRank: 2, releaseCount: 1, recordCount: 1, unrankedLevels: [] }]
        })
        expect(ranked.find('[data-testid="safety-summary-line"]').text()).toBe('IEC-62304: Class C')
        expect(ranked.find('[data-col-key="appliesToRelease"]').exists()).toBe(false)

        const empty = await mounted([row({})])
        expect(empty.find('[data-testid="safety-summary-empty"]').text()).toBe('No safety integrity levels apply to this release.')
    })

    it('product view: the "Release" column, the summary card and a HIDDEN_RELEASES banner', async () => {
        const w = await product([
            row({ uuid: 'p', appliesToRelease: 'rel-1' }),
            row({ uuid: 'c', appliesToRelease: 'c1', appliesToComponentName: 'pump-fw', appliesToReleaseVersion: '1.2.0',
                appliesToReleaseArchived: true, levelNormalized: 'Class C' })
        ], {
            summary: [{ schemeKey: 'IEC-62304', level: 'Class C', levelRank: 3, releaseCount: 1, recordCount: 1, unrankedLevels: [] }],
            hiddenReleaseCount: 1, hiddenLevelCount: 2, complete: false, incompleteReasons: ['HIDDEN_RELEASES']
        })
        const cells = w.findAll('[data-col-key="appliesToRelease"]')
        // The ellipsis tooltip stub renders the text twice (trigger and tooltip).
        expect(cells[0].text()).toContain('Release')
        expect(cells[1].text()).toContain('This release')
        expect(cells[1].find('a').exists()).toBe(false)
        expect(cells[2].text()).toContain('pump-fw 1.2.0')
        expect(cells[2].find('a').attributes('href')).toBe('/release/show/c1')
        expect(cells[2].find('[data-testid="safety-release-archived"]').text()).toBe('archived')
        expect(w.find('[data-testid="safety-context-summary"]').text()).toContain('Most stringent level per scheme')
        expect(w.find('[data-testid="safety-summary-line"]').text()).toBe('IEC-62304: Class C (1 release)')
        expect(w.find('[data-testid="safety-banner-HIDDEN_RELEASES"]').text()).toBe('1 component release(s) are not visible to you;'
            + ' 2 level(s) on them are not shown. The most stringent level of this product may be higher than shown.')
        // The rule sentences are in the How levels apply popover now (w4), not inline.
        expect(w.text()).not.toContain('This is a product release.')
        expect(w.text()).not.toContain('Levels come from SAFETY_CONTEXT')
    })

    it('product view with an empty summary: complete and not complete', async () => {
        let w = await product([])
        expect(w.find('[data-testid="safety-summary-empty"]').text())
            .toBe('No safety integrity levels apply to this product release or its component releases.')
        w = await product([], { complete: false, incompleteReasons: ['HIDDEN_RELEASES'], hiddenReleaseCount: 1, hiddenLevelCount: 1 })
        expect(w.find('[data-testid="safety-summary-empty"]').text()).toBe('No safety integrity levels are visible to you.')
        expect(w.find('[data-testid="safety-banner-HIDDEN_RELEASES"]').exists()).toBe(true)
    })

    it('says how many rows it received when the server holds more', async () => {
        const w = await mounted([row({ uuid: 'a' }), row({ uuid: 'b' })], { totalRows: 5 })
        expect(w.find('[data-testid="safety-context-showing"]').text()).toBe('Showing the first 2 of 5 rows.')
        const all = await mounted([row({ uuid: 'a' }), row({ uuid: 'b' })])
        expect(all.find('[data-testid="safety-context-showing"]').exists()).toBe(false)
    })

    // v6: the "most stringent" tag counts distinct records per constituent, component and scheme.
    it('one ORG-scope record listed under two constituents gets no "most stringent" tag', async () => {
        const w = await product([
            row({ uuid: 'org-b', scope: 'ORG', appliesToRelease: 'c1', componentMostConservative: true }),
            row({ uuid: 'org-b', scope: 'ORG', appliesToRelease: 'a2', componentMostConservative: true })
        ])
        const cells = w.findAll('[data-col-key="levelRaw"]')
        expect(cells).toHaveLength(3)
        expect(cells[1].text()).not.toContain('most stringent')
        expect(cells[2].text()).not.toContain('most stringent')
    })

    it('two records of one constituent: the tag on the most stringent only, once per constituent', async () => {
        const c = { assetRefId: 'a-1', levelNormalized: 'Class C', componentMostConservative: true }
        const a = { assetRefId: 'a-2', levelNormalized: 'Class A' }
        const w = await product([
            row({ uuid: 'rc', appliesToRelease: 'c1', ...c }), row({ uuid: 'ra', appliesToRelease: 'c1', ...a }),
            row({ uuid: 'rc', appliesToRelease: 'c2', ...c }), row({ uuid: 'ra', appliesToRelease: 'c2', ...a })
        ])
        const tagged = w.findAll('[data-col-key="levelRaw"]').slice(1).map(x => x.text().includes('most stringent'))
        expect(tagged).toEqual([true, false, true, false])
    })

    // v4: server text is rendered as text, never as markup.
    it('renders hostile names and levels as literal text', async () => {
        const w = await product([row({
            appliesToRelease: 'c1', appliesToComponentName: '<b>x</b>\nline2', appliesToReleaseVersion: '1.0',
            levelNormalized: '<img src=x>'
        })], { summary: [{ schemeKey: '<b>s</b>', level: '<img src=x>', releaseCount: 1, unrankedLevels: [] }] })
        const table = w.find('[data-testid="safety-context-records"]')
        expect(table.find('b').exists()).toBe(false)
        expect(table.find('img').exists()).toBe(false)
        expect(w.find('[data-testid="safety-context-summary"] b').exists()).toBe(false)
        expect(w.find('[data-testid="safety-context-summary"] img').exists()).toBe(false)
        expect(w.text()).toContain('<b>x</b>')
        expect(w.text()).toContain('<img src=x>')
        expect(w.find('[data-testid="safety-summary-line"]').text()).toBe('<b>s</b>: <img src=x> (1 release)')
    })
})

// Readers without Finding Analysis read on the release: the summary answers canRead false and the
// tab shows one note and runs no other query. Load errors of the tab are inline, never a popup.
describe('ReleaseSafetyContext access and load errors', () => {
    // The safety class comparison runs its own query; SafetyClassComparison.spec.ts covers it.
    const stubs = { NTooltip: tooltip, Tooltip: tooltip, SafetyContextProposals: true, SafetyContextSourceModal: true,
        SafetyClassComparison: true }

    beforeEach(() => { query.mockReset(); vi.mocked(Swal.fire).mockClear() })

    async function mountWith (route: (name: string) => Promise<any>) {
        query.mockImplementation(({ query: doc }: any) => route(docName(doc)))
        const w = mount(ReleaseSafetyContext, { props: { orgUuid: 'org-1', releaseUuid: 'rel-1' }, global: { stubs } })
        await flushPromises()
        return w
    }

    it('canRead false: only the note, and no query but the summary (u12)', async () => {
        const w = await mountWith(() => Promise.resolve({ data: { getSafetyContextReleaseSummary: {
            canRead: false, pending: null, pendingDowngrade: null, pendingUncomparable: null, pendingAwaitingSbom: null } } }))
        expect(w.find('[data-testid="safety-tab-no-read"]').text()).toBe('You need Finding Analysis read on this release to see '
            + 'its safety levels and proposals. Ask an organization administrator to grant it.')
        expect(w.find('[data-testid="safety-context-records"]').exists()).toBe(false)
        expect(w.findComponent({ name: 'SafetyContextProposals' }).exists()).toBe(false)
        expect(query.mock.calls.map((c: any) => docName(c[0].query))).toEqual(['GetSafetyContextReleaseSummary'])
    })

    it('canRead true: the summary first, then the view; the proposals are listed (u12)', async () => {
        const w = await mountWith((name) => Promise.resolve(name === 'GetSafetyContextReleaseSummary'
            ? { data: { getSafetyContextReleaseSummary: { canRead: true, pending: 1 } } }
            : { data: { getSafetyContextReleaseView: releaseView([row({})]) } }))
        expect(query.mock.calls.map((c: any) => docName(c[0].query)))
            .toEqual(['GetSafetyContextReleaseSummary', 'GetSafetyContextReleaseView'])
        expect(w.find('[data-testid="safety-tab-no-read"]').exists()).toBe(false)
        expect(w.findComponent({ name: 'SafetyContextProposals' }).exists()).toBe(true)
    })

    it('a summary error is an inline alert, no popup, no other query (u12)', async () => {
        const w = await mountWith(() => Promise.reject(new Error('Internal server error (ref ab12cd34)')))
        expect(w.find('[data-testid="safety-tab-error"]').text())
            .toBe('Could not load the safety levels of this release: Internal server error (ref ab12cd34)')
        expect(Swal.fire).not.toHaveBeenCalled()
        expect(query).toHaveBeenCalledTimes(1)
    })

    it('a records error is an inline alert, no popup (u12)', async () => {
        const w = await mountWith((name) => name === 'GetSafetyContextReleaseSummary'
            ? Promise.resolve({ data: { getSafetyContextReleaseSummary: { canRead: true, pending: 0 } } })
            : Promise.reject(new Error('Database error (ref 0f0f0f0f)')))
        expect(w.find('[data-testid="safety-records-error"]').text())
            .toBe('Could not load the safety levels of this release: Database error (ref 0f0f0f0f)')
        expect(Swal.fire).not.toHaveBeenCalled()
    })

    it('passes a proposal change on as changed, for the tab badge', async () => {
        const w = await mountWith((name) => Promise.resolve(name === 'GetSafetyContextReleaseSummary'
            ? { data: { getSafetyContextReleaseSummary: { canRead: true, pending: 1 } } }
            : { data: { getSafetyContextReleaseView: releaseView([row({})]) } }))
        w.findComponent({ name: 'SafetyContextProposals' }).vm.$emit('changed')
        await flushPromises()
        expect(w.emitted('changed')).toHaveLength(1)
        expect(query.mock.calls.filter((c: any) => docName(c[0].query) === 'GetSafetyContextReleaseView')).toHaveLength(2)
    })
})

describe('ReleaseSafetyContext not-analysable BOM banner (w3)', () => {
    beforeEach(() => { query.mockReset() })

    it('shows the non-product text and the component summary card in a non-product view', async () => {
        const w = await mounted([row({})], { incompleteReasons: ['INVENTORY_NOT_ANALYSABLE'], complete: false })
        expect(w.find('[data-testid="safety-banner-INVENTORY_NOT_ANALYSABLE"]').text()).toBe('The SBOM of this release'
            + ' includes a BOM document that could not be analysed; levels for packages listed only in it are not shown.'
            + ' The most stringent level of this release may be higher than shown.')
        expect(w.find('[data-testid="safety-summary-empty"]').text())
            .toBe('No safety integrity levels are shown, but the levels of this release are incomplete: some may be missing.')
    })

    it('still shows no banner for READ_CAP in a non-product view', async () => {
        const w = await mounted([row({})], { incompleteReasons: ['READ_CAP'], complete: false })
        expect(w.find('[data-testid^="safety-banner-"]').exists()).toBe(false)
    })

    it('shows the product text in a product view', async () => {
        const w = await mounted([row({})], {
            productView: true, notAnalysableInventoryReleaseCount: 1, incompleteReasons: ['INVENTORY_NOT_ANALYSABLE'],
            complete: false
        })
        expect(w.find('[data-testid="safety-banner-INVENTORY_NOT_ANALYSABLE"]').text()).toBe('The SBOM of 1 release(s)'
            + ' includes a BOM document that could not be analysed; levels for packages listed only in such a document'
            + ' are not shown. The most stringent level of this product may be higher than shown.')
    })

    it('asks the view query for notAnalysableInventoryReleaseCount', async () => {
        await mounted([row({})])
        const call = query.mock.calls.find((c: any) => docName(c[0].query) === 'GetSafetyContextReleaseView')!
        expect(call[0].query.loc.source.body).toContain('notAnalysableInventoryReleaseCount')
    })
})

// SAFE-69: the count line's own-entry label (w3) and the summary card's loading and failure states (w6, w7).
describe('SAFE-69 count label and summary card states', () => {
    const comparison = { name: 'SafetyClassComparison', props: ['releaseUuid', 'view'], template: '<div data-testid="safety-class-comparison-stub"></div>' }
    const stubs = { NTooltip: tooltip, Tooltip: tooltip, SafetyContextProposals: true, SafetyContextSourceModal: true,
        SafetyClassComparison: comparison }
    const S5 = 'No safety integrity levels apply to this release.'

    beforeEach(() => { query.mockReset() })

    async function mountWith (viewAnswer: () => Promise<any>) {
        query.mockImplementation(({ query: doc }: any) => docName(doc) === 'GetSafetyContextReleaseSummary'
            ? Promise.resolve({ data: { getSafetyContextReleaseSummary: { canRead: true, pending: 0 } } })
            : viewAnswer())
        const w = mount(ReleaseSafetyContext, { props: { orgUuid: 'org-1', releaseUuid: 'rel-1' }, global: { stubs } })
        await flushPromises()
        return w
    }

    const withView = (over: any) =>
        mountWith(() => Promise.resolve({ data: { getSafetyContextReleaseView: releaseView([row({})], over) } }))
    const countLine = (w: any) => w.find('[data-testid="safety-undeclared-count"]').text()

    it('w3 the count line names the release itself only when its own entry is among the undeclared', async () => {
        const own = await withView({ inventoryComponentCount: 4, undeclaredComponentCount: 3, selfComponentCount: 1,
            selfUndeclaredComponentCount: 1 })
        expect(countLine(own)).toBe('3 of 4 components declare no safety level of their own (incl. this release)' + CARRIED_NOT_COUNTED)
        const product = await withView({ productView: true, inventoryComponentCount: 4, undeclaredComponentCount: 3,
            selfComponentCount: 1, selfUndeclaredComponentCount: 1 })
        expect(countLine(product)).toBe('3 of 4 components declare no safety level of their own (incl. 1 entry for a component release)' + CARRIED_NOT_COUNTED)
        const declared = await withView({ inventoryComponentCount: 2, undeclaredComponentCount: 1, selfComponentCount: 1,
            selfUndeclaredComponentCount: 0 })
        expect(countLine(declared)).toBe('1 of 2 components declares no safety level of its own' + CARRIED_NOT_COUNTED)
    })

    it('w3b the view query asks for the self counts and the own-entry flag', async () => {
        await withView({})
        const call = query.mock.calls.find((c: any) => docName(c[0].query) === 'GetSafetyContextReleaseView')!
        const body = call[0].query.loc.source.body
        for (const f of ['selfComponentCount', 'selfUndeclaredComponentCount', 'fromOwnEntryOnly']) expect(body).toContain(f)
    })

    it('w6 no card while the first read is pending or after it failed, product and component view alike', async () => {
        const pending = await mountWith(() => new Promise(() => {}))
        expect(pending.find('[data-testid="safety-context-summary"]').exists()).toBe(false)
        expect(pending.text()).not.toContain(S5)

        const rejected = await mountWith(() => Promise.reject(new Error('Database error')))
        expect(rejected.find('[data-testid="safety-records-error"]').exists()).toBe(true)
        expect(rejected.find('[data-testid="safety-context-summary"]').exists()).toBe(false)
        expect(rejected.text()).not.toContain(S5)
        expect(rejected.text()).not.toContain('No safety integrity levels apply to this product release')

        for (const productView of [true, false]) {
            const loaded = await withView({ productView })
            expect(loaded.find('[data-testid="safety-context-summary"]').exists(), String(productView)).toBe(true)
        }
    })

    it('w7 a later failed read hides the card and gives the comparison no view; a good read brings it back', async () => {
        let views = 0
        const answers: Array<() => Promise<any>> = [
            () => Promise.resolve({ data: { getSafetyContextReleaseView: releaseView([row({})], {
                summary: [{ schemeKey: 'IEC-62304', level: 'Class C', releaseCount: 1, unrankedLevels: [] }] }) } }),
            () => Promise.reject(new Error('Database error')),
            () => Promise.resolve({ data: { getSafetyContextReleaseView: releaseView([row({})]) } })
        ]
        const w = await mountWith(() => answers[views++]())
        expect(w.find('[data-testid="safety-summary-line"]').text()).toBe('IEC-62304: Class C')
        const checkbox = w.findComponent(NCheckbox as any)
        await checkbox.vm.$emit('update:checked', true)
        await flushPromises()
        expect(w.find('[data-testid="safety-records-error"]').exists()).toBe(true)
        expect(w.find('[data-testid="safety-context-summary"]').exists()).toBe(false)
        expect(w.findComponent({ name: 'SafetyClassComparison' }).props('view')).toBeNull()
        await checkbox.vm.$emit('update:checked', false)
        await flushPromises()
        // NAlert leaves through its own transition, so the card and the comparison's view show the recovery.
        expect(w.findComponent({ name: 'SafetyClassComparison' }).props('view')).not.toBeNull()
        expect(w.find('[data-testid="safety-summary-empty"]').text()).toBe(S5)
    })
})

describe('ReleaseSafetyContext safety class comparison (REQ-5811)', () => {
    const comparison = { name: 'SafetyClassComparison', props: ['releaseUuid', 'view'], template: '<div data-testid="safety-class-comparison-stub"></div>' }
    const stubs = { NTooltip: tooltip, Tooltip: tooltip, SafetyContextProposals: true, SafetyContextSourceModal: true,
        SafetyClassComparison: comparison }

    beforeEach(() => { query.mockReset() })

    async function mountWith (route: (name: string, vars: any) => Promise<any>) {
        query.mockImplementation(({ query: doc, variables }: any) => route(docName(doc), variables))
        const w = mount(ReleaseSafetyContext, { props: { orgUuid: 'org-1', releaseUuid: 'rel-1' }, global: { stubs } })
        await flushPromises()
        return w
    }

    const canRead = (v: boolean) => Promise.resolve({ data: { getSafetyContextReleaseSummary: { canRead: v, pending: 0 } } })

    it('mounted with the view and the release uuid, after the summary card and the banners', async () => {
        const view = releaseView([row({})], {
            productView: true, summary: [{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1 }],
            hiddenReleaseCount: 1, hiddenLevelCount: 1, complete: false, incompleteReasons: ['HIDDEN_RELEASES']
        })
        const w = await mountWith((name) => name === 'GetSafetyContextReleaseSummary'
            ? canRead(true) : Promise.resolve({ data: { getSafetyContextReleaseView: view } }))
        const c = w.findComponent({ name: 'SafetyClassComparison' })
        expect(c.exists()).toBe(true)
        expect(c.props('releaseUuid')).toBe('rel-1')
        expect(c.props('view')).toEqual(view)
        const ids = w.findAll('[data-testid]').map((n: any) => n.attributes('data-testid'))
        const at = (id: string) => ids.indexOf(id)
        expect(at('safety-context-summary')).toBeGreaterThan(-1)
        expect(at('safety-context-banners')).toBeGreaterThan(-1)
        expect(at('safety-class-comparison-stub')).toBeGreaterThan(at('safety-context-summary'))
        expect(at('safety-class-comparison-stub')).toBeGreaterThan(at('safety-context-banners'))
        expect(at('safety-class-comparison-stub')).toBeLessThan(at('safety-context-records'))
    })

    it('a records error after a successful read gives the comparison no view', async () => {
        let views = 0
        const w = await mountWith((name) => {
            if (name === 'GetSafetyContextReleaseSummary') return canRead(true)
            views++
            return views === 1
                ? Promise.resolve({ data: { getSafetyContextReleaseView: releaseView([row({})], { productView: true }) } })
                : Promise.reject(new Error('Database error'))
        })
        expect(w.findComponent({ name: 'SafetyClassComparison' }).props('view')).not.toBeNull()
        await w.findComponent(NCheckbox as any).vm.$emit('update:checked', true)
        await flushPromises()
        expect(w.find('[data-testid="safety-records-error"]').exists()).toBe(true)
        expect(w.findComponent({ name: 'SafetyClassComparison' }).props('view')).toBeNull()
    })

    it('not mounted without Finding Analysis read', async () => {
        const w = await mountWith(() => canRead(false))
        expect(w.findComponent({ name: 'SafetyClassComparison' }).exists()).toBe(false)
    })
})

// The count of packages without a level, the live-view note and the unranked-scheme tag.
describe('ReleaseSafetyContext count line, live-view note, unranked scheme', () => {
    const comparison = { name: 'SafetyClassComparison', props: ['releaseUuid', 'view'], template: '<div data-testid="safety-class-comparison-stub"></div>' }
    const stubs = { NTooltip: tooltip, Tooltip: tooltip, SafetyContextProposals: true, SafetyContextSourceModal: true,
        SafetyClassComparison: comparison }
    const LIVE = 'Live view, recomputed on every read, not a snapshot: levels accepted after this release was created'
    const SUFFIX = ' are included. A Final FDA premarket package keeps the view of its build in the file ending safety-view.json under internal/.' // FDAW-228, FDAW-486
    const FALLBACK = LIVE + SUFFIX
    const COUNT = '4 of 12 components declare no safety level of their own' + CARRIED_NOT_COUNTED
    const QUALIFIED = `${COUNT}; packages listed only in a BOM document that could not be analysed are not counted`

    beforeEach(() => { query.mockReset() })
    afterEach(() => { restoreWidth() })

    async function mountWith (viewAnswer: () => Promise<any>) {
        query.mockImplementation(({ query: doc }: any) => docName(doc) === 'GetSafetyContextReleaseSummary'
            ? Promise.resolve({ data: { getSafetyContextReleaseSummary: { canRead: true, pending: 0 } } })
            : viewAnswer())
        const w = mount(ReleaseSafetyContext, { props: { orgUuid: 'org-1', releaseUuid: 'rel-1' }, global: { stubs } })
        await flushPromises()
        return w
    }

    const withView = (rows: any[], over: any = {}) =>
        mountWith(() => Promise.resolve({ data: { getSafetyContextReleaseView: releaseView(rows, over) } }))

    function el (w: any, id: string): Element {
        const e = w.element.querySelector(`[data-testid="${id}"]`)
        expect(e, id).not.toBeNull()
        return e
    }

    function before (w: any, a: string, b: string): boolean {
        return (el(w, a).compareDocumentPosition(el(w, b)) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0
    }

    // The [data-testid] nodes in document order, without those inside the not-verified box and the live-view note.
    function testidsAfterNotVerified (w: any): string[] {
        const all: Element[] = Array.from(w.element.querySelectorAll('[data-testid]'))
        const box = el(w, 'safety-context-not-verified')
        const live = w.element.querySelector('[data-testid="safety-live-view"]')
        const kept = all.filter(n => !((box !== n && box.contains(n)) || (live && live !== n && live.contains(n))))
        const ids = kept.map(n => n.getAttribute('data-testid') as string)
        return ids.slice(ids.indexOf('safety-context-not-verified') + 1)
    }

    it('c1 the count line is plain text after the banners, before the comparison and the table', async () => {
        const w = await withView([row({})], { inventoryComponentCount: 12, undeclaredComponentCount: 4 })
        const line = w.find('[data-testid="safety-undeclared-count"]')
        expect(line.text()).toBe(COUNT)
        expect(line.element.closest('.n-alert')).toBeNull()
        expect(before(w, 'safety-context-not-verified', 'safety-undeclared-count')).toBe(true)
        expect(before(w, 'safety-undeclared-count', 'safety-context-records')).toBe(true)
        expect(before(w, 'safety-undeclared-count', 'safety-class-comparison-stub')).toBe(true)

        const p = await withView([row({})], {
            productView: true, inventoryComponentCount: 12, undeclaredComponentCount: 4,
            summary: [{ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, unrankedLevels: [] }],
            hiddenReleaseCount: 1, hiddenLevelCount: 1, complete: false, incompleteReasons: ['HIDDEN_RELEASES']
        })
        expect(p.find('[data-testid="safety-undeclared-count"]').text()).toBe(COUNT)
        expect(p.find('[data-testid="safety-undeclared-count"]').element.closest('.n-alert')).toBeNull()
        expect(before(p, 'safety-context-banners', 'safety-undeclared-count')).toBe(true)
        expect(before(p, 'safety-context-summary', 'safety-undeclared-count')).toBe(true)
        expect(before(p, 'safety-undeclared-count', 'safety-class-comparison-stub')).toBe(true)
        expect(before(p, 'safety-undeclared-count', 'safety-context-records')).toBe(true)
    })

    it('c2 no count line for 0 of 0, for null counts or without the fields', async () => {
        const zero = await withView([], { inventoryComponentCount: 0, undeclaredComponentCount: 0 })
        expect(zero.find('[data-testid="safety-undeclared-count"]').exists()).toBe(false)
        const nulls = await withView([row({})], { inventoryComponentCount: null, undeclaredComponentCount: null })
        expect(nulls.find('[data-testid="safety-undeclared-count"]').exists()).toBe(false)
        const absent = await withView([row({})])
        expect(absent.find('[data-testid="safety-undeclared-count"]').exists()).toBe(false)
    })

    it('c3 the live-view note comes right after the not-verified box, once the view has loaded', async () => {
        const w = await withView([row({})], { releaseCreatedAt: '2026-03-04T10:00:00Z' })
        expect(w.find('[data-testid="safety-live-view"]').text()).toBe(`${LIVE} (2026-03-04 10:00 UTC)${SUFFIX}`)
        expect(testidsAfterNotVerified(w)[0]).toBe('safety-live-view')

        const p = await withView([row({})], { productView: true, releaseCreatedAt: '2026-03-04T10:00:00Z' })
        const after = testidsAfterNotVerified(p)
        expect(after[0]).toBe('safety-live-view')
        expect(after[1]).toBe('safety-context-summary')

        const plain = await withView([row({})])
        expect(plain.find('[data-testid="safety-live-view"]').text()).toBe(FALLBACK)

        const pending = await mountWith(() => new Promise(() => {}))
        expect(pending.find('[data-testid="safety-context-not-verified"]').exists()).toBe(true)
        expect(pending.find('[data-testid="safety-live-view"]').exists()).toBe(false)

        const rejected = await mountWith(() => Promise.reject(new Error('Database error')))
        expect(rejected.find('[data-testid="safety-records-error"]').exists()).toBe(true)
        expect(rejected.find('[data-testid="safety-live-view"]').exists()).toBe(false)
    })

    it('c4 a custom-scheme level shows the unranked scheme tag, before the carried tag', async () => {
        const custom = { levelNote: 'CUSTOM_SCHEME', schemeKey: 'CUSTOM:acme', levelNormalized: null, levelRaw: 'Gold' }
        const w = await withView([row(custom)])
        const cell = w.findAll('[data-col-key="levelRaw"]')[1]
        expect(cell.find('[data-testid="safety-unranked-scheme"]').text()).toBe('unranked scheme')
        expect(cell.text().startsWith('Gold')).toBe(true)

        const plain = await withView([row({}), row({ uuid: 'r2', levelNote: 'UNMAPPED' })])
        expect(plain.find('[data-testid="safety-unranked-scheme"]').exists()).toBe(false)

        const carried = await withView([row({
            ...custom, carried: true, componentPurl: 'pkg:generic/acme/pump@1.0.0', shownForPurl: 'pkg:generic/acme/pump@1.1.0'
        })])
        const both = carried.findAll('[data-col-key="levelRaw"]')[1]
        expect(both.find('[data-testid="safety-unranked-scheme"]').exists()).toBe(true)
        expect(both.find('[data-testid="safety-carried"]').exists()).toBe(true)
        const unrankedTag = both.find('[data-testid="safety-unranked-scheme"]').element
        const carriedTag = both.find('[data-testid="safety-carried"]').element
        expect(unrankedTag.compareDocumentPosition(carriedTag) & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(0)
    })

    it('c5 the summary line of a custom scheme with no ranked level says unranked scheme', async () => {
        const w = await withView([row({})], {
            productView: true, summary: [{ schemeKey: 'CUSTOM:acme', level: null, releaseCount: 0, unrankedLevels: ['Gold'] }]
        })
        expect(w.find('[data-testid="safety-summary-line"]').text()).toBe('CUSTOM:acme: unranked scheme (Gold)')
    })

    it('c6 hostile scheme keys, labels and creation values render as literal text', async () => {
        const w = await withView([row({ levelNote: 'CUSTOM_SCHEME', schemeKey: 'CUSTOM:<b>s</b>', levelNormalized: null,
            levelRaw: '<img src=x>' })], {
            productView: true, releaseCreatedAt: '<b>x</b>',
            summary: [{ schemeKey: 'CUSTOM:<b>s</b>', level: null, releaseCount: 0, unrankedLevels: ['<img src=x>'] }]
        })
        for (const id of ['safety-context-summary', 'safety-context-records', 'safety-live-view']) {
            const n = w.find(`[data-testid="${id}"]`)
            expect(n.exists(), id).toBe(true)
            expect(n.find('b').exists(), id).toBe(false)
            expect(n.find('img').exists(), id).toBe(false)
        }
        expect(w.find('[data-testid="safety-live-view"]').text()).toBe(FALLBACK)
        expect(w.find('[data-testid="safety-summary-line"]').text()).toBe('CUSTOM:<b>s</b>: unranked scheme (<img src=x>)')
        expect(w.find('[data-testid="safety-context-records"]').text()).toContain('<img src=x>')
    })

    it('c7 the view query asks for the three new fields', async () => {
        await withView([row({})])
        const call = query.mock.calls.find((c: any) => docName(c[0].query) === 'GetSafetyContextReleaseView')!
        const body = call[0].query.loc.source.body
        for (const f of ['inventoryComponentCount', 'undeclaredComponentCount', 'releaseCreatedAt']) expect(body).toContain(f)
    })

    it('c8 the SAFE-40 table layout holds with the count line, the note and a custom-scheme row', async () => {
        const NARROW = [
            ['componentPurl', 180], ['assetRefId', 110], ['schemeKey', 100], ['scope', 130], ['levelRaw', 150],
            ['recordStatus', 120], ['acceptedVia', 140], ['issuerClassEffective', 110], ['sourceArtifact', 130]
        ]
        const WIDE = NARROW.map(([k, px]) => [k, k === 'componentPurl' ? 360 : px])
        const over = { inventoryComponentCount: 12, undeclaredComponentCount: 4, releaseCreatedAt: '2026-03-04T10:00:00Z' }
        const rows = [row({ levelNote: 'CUSTOM_SCHEME', schemeKey: 'CUSTOM:acme', levelNormalized: null, levelRaw: 'Gold' })]
        for (const [px, scrollX, widths] of [[375, 1170, NARROW], [1280, 1350, WIDE]] as const) {
            setWidth(px)
            const w = await withView(rows, over)
            expect(w.find('[data-testid="safety-undeclared-count"]').exists()).toBe(true)
            expect(w.find('[data-testid="safety-live-view"]').exists()).toBe(true)
            expect(w.find('[data-testid="safety-unranked-scheme"]').exists()).toBe(true)
            const table = w.findComponent(NDataTable)
            expect(table.props('scrollX')).toBe(scrollX)
            expect(table.props('columns').map((c: any) => [c.key, c.width])).toEqual(widths)
        }
    })

    it('c9 the count line beside the incomplete reasons', async () => {
        const na = await withView([row({})], {
            inventoryComponentCount: 12, undeclaredComponentCount: 4, complete: false, incompleteReasons: ['INVENTORY_NOT_ANALYSABLE']
        })
        expect(na.find('[data-testid="safety-undeclared-count"]').text()).toBe(QUALIFIED)
        expect(before(na, 'safety-banner-INVENTORY_NOT_ANALYSABLE', 'safety-undeclared-count')).toBe(true)

        const pending = { inventoryComponentCount: null, undeclaredComponentCount: null, complete: false,
            incompleteReasons: ['INVENTORY_PENDING'], pendingInventoryReleaseCount: 1 }
        const own = await withView([row({})], pending)
        expect(own.find('[data-testid="safety-undeclared-count"]').exists()).toBe(false)
        expect(own.find('[data-testid^="safety-banner-"]').exists()).toBe(false)

        const product = await withView([row({})], { ...pending, productView: true })
        expect(product.find('[data-testid="safety-undeclared-count"]').exists()).toBe(false)
        expect(product.find('[data-testid="safety-banner-INVENTORY_PENDING"]').exists()).toBe(true)
    })
})

// SAFE-82 (F-1 of SAFE-81 report-2): the carried, Accepted and Issuer help of the levels table stay open on a
// tap at phone width. These mount the real NTooltip and tap the same inner element before and after the fix.
describe('ReleaseSafetyContext help on a tap (SAFE-82 p4, p5, p6)', () => {
    beforeEach(() => {
        query.mockReset()
        document.body.innerHTML = ''
        setWidth(375)
    })
    afterEach(() => {
        vi.useRealTimers()
        restoreWidth()
        document.body.innerHTML = ''
    })

    const CARRIED = row({ uuid: 'r-carried', carried: true, componentPurl: 'pkg:generic/acme/pump@1.0.0',
        shownForPurl: 'pkg:generic/acme/pump@1.1.0' })
    const ACCEPTED = row({ uuid: 'r-accepted', acceptedVia: 'MANUAL', acceptedByName: 'Jane Roe', gateRule: 'THIRD_PARTY_STAGE',
        acceptComment: 'checked against the supplier letter' })
    const OVERRIDE = row({ uuid: 'r-override', elevatedByOverride: true, issuerClassEffective: 'MANUFACTURER',
        issuerClassDerived: 'THIRD_PARTY', overrideActorName: 'Sam Poe' })
    const LONG = row({ uuid: 'r-long', acceptedVia: 'MANUAL', acceptedByName: 'Jane Roe', gateRule: 'THIRD_PARTY_STAGE',
        acceptComment: 'x'.repeat(1990) + ' end-check' })

    // As mounted() above, but with the real NTooltip, attached to the document.
    async function mountedReal (rows: any[]) {
        query.mockImplementation(({ query: doc }: any) => Promise.resolve(docName(doc) === 'GetSafetyContextReleaseSummary'
            ? { data: { getSafetyContextReleaseSummary: { canRead: true, pending: 0 } } }
            : { data: { getSafetyContextReleaseView: releaseView(rows) } }))
        const w = mount(ReleaseSafetyContext, {
            props: { orgUuid: 'org-1', releaseUuid: 'rel-1' },
            attachTo: document.body,
            global: { stubs: { SafetyContextProposals: true, SafetyContextSourceModal: true } }
        })
        await flushPromises()
        return w
    }

    // The innermost span of a cell: the trigger element before and after the fix.
    const innerSpan = (colKey: string) => Array.from(document.querySelectorAll(`td[data-col-key="${colKey}"] span`))
        .find(e => !e.querySelector('span'))!
    const carriedTag = () => document.querySelector('[data-testid="safety-carried"]')!

    async function expectOpenAfterTap (rows: any[], trigger: () => Element, text: string) {
        for (const leaveAfter of [20, 139]) {
            document.body.innerHTML = ''
            const w = await mountedReal(rows)
            vi.useFakeTimers()
            await tap(trigger(), leaveAfter)
            expect(await sampleShown(() => helpShownByText(text), 300, 3000, 100)).toEqual(Array(28).fill(true))
            w.unmount()
            vi.useRealTimers()
        }
    }

    it('p4 a tap on the carried tag, the Accepted cell and a raised Issuer keeps their help open', async () => {
        await expectOpenAfterTap([CARRIED], carriedTag,
            'declared for pkg:generic/acme/pump@1.0.0; no level declared yet for pkg:generic/acme/pump@1.1.0')
        expect(acceptedDetail(ACCEPTED)).toContain('checked against the supplier letter')
        await expectOpenAfterTap([ACCEPTED], () => innerSpan('acceptedVia'), acceptedDetail(ACCEPTED))
        expect(issuerOverrideTooltip(OVERRIDE)).toBe('Raised from Third party by Sam Poe')
        await expectOpenAfterTap([OVERRIDE], () => innerSpan('issuerClassEffective'), issuerOverrideTooltip(OVERRIDE))
    })

    it('p5 every help trigger of the levels table sits in a help wrapper with a manual tooltip', async () => {
        const w = await mountedReal([CARRIED, ACCEPTED, OVERRIDE])
        const inner = [carriedTag(), innerSpan('acceptedVia'), innerSpan('issuerClassEffective')]
        for (const e of inner) expect(e.closest('[data-testid="safety-help-trigger"]')).not.toBeNull()
        const tooltips = w.findAllComponents(NTooltip).filter((t: any) => t.vm.$parent?.$options?.name !== 'Ellipsis')
        expect(tooltips.length).toBe(document.querySelectorAll('[data-testid="safety-help-trigger"]').length)
        expect(tooltips.length).toBeGreaterThanOrEqual(3)
        expect(tooltips.map((t: any) => t.props('trigger'))).toEqual(tooltips.map(() => 'manual'))
        w.unmount()
    })

    it('p6 a 2000-character accept comment opens on a tap and scrolls inside a bounded height', async () => {
        const w = await mountedReal([LONG])
        vi.useFakeTimers()
        await tap(innerSpan('acceptedVia'), 20)
        await vi.advanceTimersByTimeAsync(300)
        expect(helpShownByText('end-check')).toBe(true)
        const holder = Array.from(document.querySelectorAll('div')).filter(e => (e.textContent ?? '').includes('end-check'))
            .find(e => !Array.from(e.children).some(c => (c.textContent ?? '').includes('end-check')))!
        const content = holder.closest('div[style]')!
        expect(content.getAttribute('style')).toBe(HELP_CONTENT_STYLE)
        expect(content.getAttribute('style')).toContain('max-height: min(50vh, 320px)')
        expect(content.getAttribute('style')).toContain('overflow-y: auto')
        w.unmount()
    })
})

describe('issuer labels, times and button names (REQ-9806, REQ-9809, REQ-9810)', () => {
    beforeEach(() => { query.mockReset(); setWidth(1280) })
    afterEach(() => { restoreWidth() })

    // [0] is the header cell.
    const cells = (w: any, key: string) => w.findAll(`[data-col-key="${key}"]`).slice(1)

    it('the Issuer cell reads the label; a raised one is starred and says from what', async () => {
        const w = await mounted([row({ uuid: 'a', issuerClassEffective: 'SELF' }), row({ uuid: 'b', issuerClassEffective: 'VENDOR',
            elevatedByOverride: true, issuerClassDerived: 'SELF', overrideActorName: 'Sam Poe' })])
        const issuer = cells(w, 'issuerClassEffective')
        expect(issuer[0].text()).toBe('Self')
        expect(issuer[1].text()).toContain('Vendor *')
        expect(issuer[1].text()).toContain('Raised from Self by Sam Poe')
        w.unmount()
    })

    it('the Accepted cell prints the time in UTC, to the minute', async () => {
        const w = await mounted([row({ acceptedVia: 'MANUAL', acceptedByName: 'Jane Roe', acceptedAt: '2026-12-21T08:49:08Z' })])
        expect(cells(w, 'acceptedVia')[0].text()).toContain('Jane Roe, 2026-12-21 08:49 UTC')
        w.unmount()
    })

    it('the Source button has an accessible name', async () => {
        const w = await mounted([row({})])
        expect(cells(w, 'sourceArtifact')[0].find('button').attributes('aria-label')).toBe('View the imported asset')
        w.unmount()
    })
})
