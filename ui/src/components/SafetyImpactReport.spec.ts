// @vitest-environment happy-dom
//
// SAFE-77 u2, u3 (SAFE-73 architecture 3.6; REQ-7310, REQ-7314, REQ-7315): the Safety impact report page. No
// request until the edition is known to be Pro and the org is a uuid; sections 1 and 2 from the record, values as
// text only; the comparison, "No changes" and the unchanged count only against a visible baseline; the JSON
// download. SAFE-78 u10, u11 (REQ-7810): sections 3 and 4, the parts' asset and blueprint lines, the download note.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { parse as parseSfc } from '@vue/compiler-sfc'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a) } }))

const getters: any = reactive({ myuser: null, myorg: null })
vi.mock('vuex', () => ({ useStore: () => ({ getters }) }))

enableAutoUnmount(afterEach)

const { default: Page } = await import('./SafetyImpactReport.vue')
const T = await import('@/utils/safetyImpactReport')
const S = await import('@/utils/__fixtures__/safetyImpactReport/serverTexts')

const ORG = '11111111-2222-4333-8444-555555555555'
const STORE_ORG = '99999999-2222-4333-8444-555555555555'
const REL = 'aaaaaaaa-0000-4000-8000-000000000001'
const HOSTILE = '<img src=x onerror=alert(1)>'

function docName (doc: any): string {
    return doc?.definitions?.[0]?.name?.value ?? ''
}

function entry (over: any = {}) {
    return { purl: 'pkg:generic/acme/pump@1.1.0', level: 'Class B', levelRank: 2, declarer: 'SUPPLIER_DECLARED', declarerText: S.SUPPLIER_DECLARED, ...over }
}

function side (entries: any[], over: any = {}) {
    return { entries, entriesTotal: entries.length, entriesTruncated: false, ...over }
}

function changeRow (over: any = {}) {
    return {
        componentName: 'pump', packageKey: 'pkg:generic/acme/pump', schemeKey: 'IEC-62304', blueprintRefId: null, assetRefId: null,
        change: 'LOWERED', changeText: S.CHANGE_TEXTS.LOWERED, decidedAfterBaseline: false,
        before: side([entry({ level: 'Class C', levelRank: 3 })]), after: side([entry()]), ...over
    }
}

function visibleChanges (over: any = {}) {
    return {
        baselineKind: 'PREVIOUS_RELEASE', baselineVisibility: 'VISIBLE', noBaselineReason: null,
        baselineRelease: { uuid: 'bbbbbbbb-0000-4000-8000-000000000001', version: '1.0.0', createdAt: '2026-11-01T10:00:00Z' },
        baselinePackageVersion: null, baselineInstant: '2026-11-01T10:00:00Z', baselineInstantSource: 'RELEASE_CREATED',
        baselineComplete: true, baselineIncompleteReasons: [], changesComplete: true, comparedComponentCount: 2,
        notComparedComponentCount: 0, notComparedReasons: [], rows: [changeRow()], rowsTotal: 1, rowsTruncated: false,
        unchangedCount: 4, ...over
    }
}

function nullCounts (over: any) {
    return {
        baselineKind: null, baselineVisibility: null, noBaselineReason: null, baselineRelease: null, baselinePackageVersion: null,
        baselineInstant: null, baselineInstantSource: null, baselineComplete: null, baselineIncompleteReasons: null,
        changesComplete: null, comparedComponentCount: null, notComparedComponentCount: null, notComparedReasons: null,
        rows: [], rowsTotal: null, rowsTruncated: null, unchangedCount: null, ...over
    }
}

function part (over: any = {}) {
    return {
        packageKey: 'pkg:generic/acme/pump', purl: 'pkg:generic/acme/pump@1.1.0', schemeKey: 'IEC-62304', level: 'Class B',
        levelRank: 2, carried: false, declarer: 'SUPPLIER_DECLARED', declarerText: S.SUPPLIER_DECLARED,
        release: { uuid: REL, version: '1.1.0', componentName: 'pump' }, ...over
    }
}

function report (over: any = {}, pictureOver: any = {}, changesOver: any = null) {
    const parts = pictureOver.parts ?? [part()]
    return {
        release: { uuid: REL, version: '1.1.0', componentName: 'acme-pump', productView: false, createdAt: '2026-11-20T10:00:00Z' },
        generatedAt: '2026-12-08T10:00:00Z',
        recordNote: T.RECORD_NOTE,
        devicePicture: {
            manufacturerClassVisible: true,
            manufacturerClasses: [{ scheme: 'IEC_62304', level: 'C', declaredAt: '2026-10-01T00:00:00Z' }],
            summary: [{ schemeKey: 'IEC-62304', level: 'Class B', levelRank: 2, releaseCount: 1, recordCount: 1, fromCarriedOnly: false, unrankedLevels: [] }],
            parts, partsTotal: parts.length, partsTruncated: false, pendingLevelCount: 0,
            complete: true, incompleteReasons: [], constituentReleaseCount: 1, evaluatedReleaseCount: 1, hiddenReleaseCount: 0,
            hiddenLevelCount: 0, inventoryComponentCount: 3, undeclaredComponentCount: 2, ...pictureOver
        },
        changes: changesOver ?? visibleChanges(),
        ...over
    }
}

function answer (data: any) {
    query.mockImplementation(({ query: doc }: any) => Promise.resolve(docName(doc) === 'SafetyImpactReport'
        ? { data: { safetyImpactReport: data } }
        : { data: { safetyImpactReportJson: '{"format":"rearm-safety-impact-report","formatVersion":1}' } }))
}

async function page (orgUuid: string = ORG) {
    const w = mount(Page, { props: { releaseUuid: REL, orgUuid } })
    await flushPromises()
    return w
}

/** Each entry of a side cell: its level line and its purl line. */
function entryTexts (cell: any): string[][] {
    return cell.findAll('[data-testid="impact-entry"]').map((e: any) =>
        [e.find('[data-testid="impact-entry-level"]').text(), e.find('[data-testid="impact-entry-purl"]').text()])
}

function reportCalls () {
    return query.mock.calls.filter(([a]) => docName(a.query) === 'SafetyImpactReport')
}

const SAAS = { installationType: 'SAAS' }

describe('SAFE-77 u2 edition gate and org', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = null; getters.myorg = null })

    it('OSS and an unset installationType render NOT_AVAILABLE_TEXT and send no request; SAAS afterwards sends one', async () => {
        answer(report())
        getters.myuser = { installationType: 'OSS' }
        const w = await page()
        expect(w.find('[data-testid="impact-not-available"]').text()).toBe(T.NOT_AVAILABLE_TEXT)
        getters.myuser = { installationType: undefined }
        await flushPromises()
        expect(w.find('[data-testid="impact-not-available"]').text()).toBe(T.NOT_AVAILABLE_TEXT)
        getters.myuser = null
        await flushPromises()
        expect(query).not.toHaveBeenCalled()
        getters.myuser = SAAS
        await flushPromises()
        expect(reportCalls()).toHaveLength(1)
        expect(w.find('[data-testid="impact-not-available"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-body"]').exists()).toBe(true)
    })

    it('a null report renders NOT_AVAILABLE_TEXT', async () => {
        answer(null)
        getters.myuser = SAAS
        const w = await page()
        expect(w.find('[data-testid="impact-not-available"]').text()).toBe(T.NOT_AVAILABLE_TEXT)
        expect(w.find('[data-testid="impact-body"]').exists()).toBe(false)
    })

    it('the query uses ?org= when it is a uuid, else the store org', async () => {
        answer(report())
        getters.myuser = SAAS
        getters.myorg = { uuid: STORE_ORG }
        await page(ORG)
        expect(reportCalls()[0][0].variables).toEqual({ org: ORG, release: REL })
        query.mockClear()
        await page('not-a-uuid')
        expect(reportCalls()[0][0].variables).toEqual({ org: STORE_ORG, release: REL })
        query.mockClear()
        await page('')
        expect(reportCalls()[0][0].variables).toEqual({ org: STORE_ORG, release: REL })
    })

    it('no request while neither ?org= nor the store gives a uuid', async () => {
        answer(report())
        getters.myuser = SAAS
        await page('')
        expect(query).not.toHaveBeenCalled()
    })

    it('a refusal renders verbatim', async () => {
        const err: any = new Error('Not authorized')
        err.graphQLErrors = [{ message: 'Not authorized' }]
        query.mockRejectedValue(err)
        getters.myuser = SAAS
        const w = await page()
        expect(w.find('[data-testid="impact-error"]').text()).toBe('Not authorized')
        expect(w.find('[data-testid="impact-body"]').exists()).toBe(false)
    })
})

describe('SAFE-77 u2 sections', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    it('renders both sections from a fixture', async () => {
        answer(report({}, { pendingLevelCount: 2 }))
        const w = await page()
        expect(w.find('h2').text()).toBe(T.TITLE)
        expect(w.find('[data-testid="impact-release-line"]').text()).toBe('Release acme-pump 1.1.0')
        expect(w.find('[data-testid="impact-record-note"]').text()).toBe(T.RECORD_NOTE)
        expect(w.find('[data-testid="impact-manufacturer-class"]').text()).toBe('IEC_62304: C, declared 2026-10-01 00:00 UTC')
        expect(w.find('[data-testid="impact-manufacturer-not-visible"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-summary-line"]').text()).toBe('IEC-62304: Class B')
        expect(w.find('[data-testid="impact-pending"]').text()).toBe('2 levels uploaded on this release are pending review and are not counted')
        const partRow = w.find('[data-testid="impact-part-row"]')
        expect(partRow.findAll('td').map(td => td.text())).toEqual(['pkg:generic/acme/pump@1.1.0', 'IEC-62304', 'Class B', S.SUPPLIER_DECLARED])
        expect(w.find('[data-testid="impact-parts"]').findAll('th').map(th => th.text())).toEqual(['Package', 'Scheme', 'Level', 'Declared by'])
        expect(w.find('[data-testid="impact-no-levels"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-baseline-sentence"]').text()).toBe('Compared with release 1.0.0, the previous release on this branch')
        expect(w.find('[data-testid="impact-baseline-time"]').text()).toBe('Baseline time: when release 1.0.0 was created, 2026-11-01 10:00 UTC')
        expect(w.find('[data-testid="impact-baseline-live"]').text()).toBe(T.BASELINE_LIVE_TEXT)
        expect(w.find('[data-testid="impact-change-group-title"]').text()).toBe('Level lowered')
        const row = w.find('[data-testid="impact-change-row"]')
        expect(entryTexts(row.find('[data-testid="impact-side-before"]'))).toEqual([[`Class C, ${S.SUPPLIER_DECLARED}`, 'pkg:generic/acme/pump@1.1.0']])
        expect(entryTexts(row.find('[data-testid="impact-side-after"]'))).toEqual([[`Class B, ${S.SUPPLIER_DECLARED}`, 'pkg:generic/acme/pump@1.1.0']])
        // REQ-9803: the declarer text has its own parentheses, so the entry adds none around it.
        for (const id of ['impact-side-before', 'impact-side-after']) {
            expect(row.find(`[data-testid="${id}"]`).text()).not.toMatch(/\(\(|\)\)/)
        }
        expect(w.find('[data-testid="impact-unchanged"]').text()).toBe('4 levels unchanged')
        expect(w.find('[data-testid="impact-no-changes"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-not-compared"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-decided-after-flag"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-parts-truncated"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-rows-truncated"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-entries-truncated"]').exists()).toBe(false)
    })

    it('a product release has a Release column; a hidden manufacturer class shows its sentence', async () => {
        answer(report({ release: { uuid: REL, version: '2.0.0', componentName: 'pump-system', productView: true } },
            { manufacturerClassVisible: false, manufacturerClasses: [] }))
        const w = await page()
        expect(w.find('[data-testid="impact-parts"]').findAll('th').map(th => th.text())).toEqual(['Release', 'Package', 'Scheme', 'Level', 'Declared by'])
        expect(w.find('[data-testid="impact-part-row"]').find('td').text()).toBe('pump 1.1.0')
        expect(w.find('[data-testid="impact-manufacturer-not-visible"]').text()).toBe(T.MANUFACTURER_NOT_VISIBLE)
        expect(w.find('[data-testid="impact-manufacturer-class"]').exists()).toBe(false)
    })

    for (const [name, changes] of [
        ['NONE', nullCounts({ baselineKind: 'NONE', baselineVisibility: 'NONE', noBaselineReason: 'NO_EARLIER_RELEASE' })],
        ['NONE cancelled', nullCounts({ baselineKind: 'NONE', baselineVisibility: 'NONE', noBaselineReason: 'RELEASE_CANCELLED' })],
        ['NOT_VISIBLE', nullCounts({ baselineVisibility: 'NOT_VISIBLE' })]
    ] as Array<[string, any]>) {
        it(`${name}: the baseline sentence only, no table, no "No changes", no unchanged count`, async () => {
            answer(report({}, {}, changes))
            const w = await page()
            const s2 = w.find('[data-testid="impact-section-2"]')
            expect(s2.find('[data-testid="impact-baseline-sentence"]').text()).toBe(T.baselineSentence(changes))
            expect(s2.findAll('div').length).toBe(1)
            expect(s2.find('table').exists()).toBe(false)
            expect(s2.text()).not.toContain(T.NO_CHANGES_TEXT)
            expect(s2.text()).not.toContain('levels unchanged')
            expect(s2.text()).not.toContain('Baseline time')
        })
    }

    it('VISIBLE with rowsTotal 0 renders "No changes"', async () => {
        answer(report({}, {}, visibleChanges({ rows: [], rowsTotal: 0, unchangedCount: 0 })))
        const w = await page()
        expect(w.find('[data-testid="impact-no-changes"]').text()).toBe('No changes')
        expect(w.find('[data-testid="impact-changes"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-unchanged"]').text()).toBe('0 levels unchanged')
    })

    it('NOT_COMPARED_TEXT when changesComplete is false', async () => {
        answer(report({}, {}, visibleChanges({ changesComplete: false, notComparedComponentCount: 1, notComparedReasons: ['HIDDEN_RELEASES'] })))
        const w = await page()
        expect(w.find('[data-testid="impact-not-compared"]').text())
            .toBe('1 components were not compared, because on one side they are hidden from you, not evaluated or not fully read:'
                + ' a component release is not visible to you')
    })

    it('the flag on a decidedAfterBaseline row', async () => {
        answer(report({}, {}, visibleChanges({ rows: [changeRow({ decidedAfterBaseline: true }), changeRow({ packageKey: 'pkg:generic/x' })], rowsTotal: 2 })))
        const w = await page()
        const rows = w.findAll('[data-testid="impact-change-row"]')
        expect(rows[0].find('[data-testid="impact-decided-after-flag"]').text()).toBe(T.DECIDED_AFTER_BASELINE_FLAG)
        expect(rows[1].find('[data-testid="impact-decided-after-flag"]').exists()).toBe(false)
    })

    it('NO_LEVELS_TEXT with no parts', async () => {
        answer(report({}, { parts: [], partsTotal: 0, summary: [] }))
        const w = await page()
        expect(w.find('[data-testid="impact-no-levels"]').text()).toBe(T.NO_LEVELS_TEXT)
        expect(w.find('[data-testid="impact-parts"]').exists()).toBe(false)
    })

    it('markup in a purl and a component name renders as literal text', async () => {
        const purl = `pkg:generic/acme/${HOSTILE}@1`
        answer(report({}, { parts: [part({ purl })] }, visibleChanges({
            rows: [changeRow({ componentName: HOSTILE, after: side([entry({ purl })]) })]
        })))
        const w = await page()
        expect(w.find('img').exists()).toBe(false)
        expect(w.find('[data-testid="impact-part-row"]').text()).toContain(purl)
        const row = w.find('[data-testid="impact-change-row"]')
        expect(row.find('td').text()).toBe(HOSTILE)
        expect(row.find('[data-testid="impact-side-after"]').text()).toContain(purl)
        expect(w.html()).not.toContain('<img')
    })

    it('TRUNCATED_TEXT under each truncated table', async () => {
        answer(report({}, { partsTotal: 2500, partsTruncated: true }, visibleChanges({ rowsTotal: 3000, rowsTruncated: true })))
        const w = await page()
        expect(w.find('[data-testid="impact-parts-truncated"]').text()).toBe('Showing the first 1 of 2500; download the JSON for the same list.')
        expect(w.find('[data-testid="impact-rows-truncated"]').text()).toBe('Showing the first 1 of 3000; download the JSON for the same list.')
    })

    it('ENTRIES_TRUNCATED_TEXT with "2 of 3" under a truncated side only; entries in server order', async () => {
        const after = side([entry({ purl: 'pkg:generic/z@2', level: 'Class A' }), entry({ purl: 'pkg:generic/a@1', level: 'Class C' })],
            { entriesTotal: 3, entriesTruncated: true })
        answer(report({}, {}, visibleChanges({ rows: [changeRow({ after })] })))
        const w = await page()
        const row = w.find('[data-testid="impact-change-row"]')
        const afterCell = row.find('[data-testid="impact-side-after"]')
        expect(afterCell.find('[data-testid="impact-entries-truncated"]').text())
            .toBe('Showing 2 of 3 entries on this side, those that differ from the other side first; the change is computed over all of them.')
        expect(row.find('[data-testid="impact-side-before"]').find('[data-testid="impact-entries-truncated"]').exists()).toBe(false)
        expect(entryTexts(afterCell)).toEqual([
            [`Class A, ${S.SUPPLIER_DECLARED}`, 'pkg:generic/z@2'],
            [`Class C, ${S.SUPPLIER_DECLARED}`, 'pkg:generic/a@1']
        ])
    })

    it('groups follow the server order of the rows', async () => {
        answer(report({}, {}, visibleChanges({
            rows: [
                changeRow({ change: 'REMOVED', changeText: S.CHANGE_TEXTS.REMOVED, after: null }),
                changeRow({ change: 'LOWERED', changeText: S.CHANGE_TEXTS.LOWERED }),
                changeRow({ change: 'ADDED', changeText: S.CHANGE_TEXTS.ADDED, before: null, decidedAfterBaseline: false })
            ],
            rowsTotal: 3
        })))
        const w = await page()
        expect(w.findAll('[data-testid="impact-change-group-title"]').map(t => t.text()))
            .toEqual(['Level removed', 'Level lowered', 'Level added'])
        const removed = w.findAll('[data-testid="impact-change-row"]')[0]
        expect(removed.find('[data-testid="impact-side-after"]').text()).toBe('')
    })
})

// FDAW-489 4.6 item 18 (FDAW-453): the pending line is singular for one level, plural above, absent at zero.
describe('FDAW-453 the pending line', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    it.each([
        [1, '1 level uploaded on this release is pending review and is not counted'],
        [2, '2 levels uploaded on this release are pending review and are not counted'],
        [0, null],
    ] as const)('pendingLevelCount %s', async (count, expected) => {
        answer(report({}, { pendingLevelCount: count }))
        const w = await page()
        const line = w.find('[data-testid="impact-pending"]')
        if (expected === null) expect(line.exists()).toBe(false)
        else expect(line.text()).toBe(expected)
    })
})

describe('SAFE-77 u3 download', () => {
    const created: Blob[] = []
    let clicked: string[] = []
    const origCreate = window.URL.createObjectURL
    const origRevoke = window.URL.revokeObjectURL
    let clickSpy: any

    beforeEach(() => {
        query.mockReset()
        getters.myuser = SAAS
        created.length = 0
        clicked = []
        window.URL.createObjectURL = vi.fn((b: Blob) => { created.push(b); return 'blob:x' }) as any
        window.URL.revokeObjectURL = vi.fn() as any
        clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
            clicked.push(this.download)
        })
    })

    afterEach(() => {
        window.URL.createObjectURL = origCreate
        window.URL.revokeObjectURL = origRevoke
        clickSpy.mockRestore()
    })

    it('Download JSON calls the JSON query and saves a Blob of type application/json named by fileName', async () => {
        answer(report())
        const w = await page()
        await w.find('[data-testid="impact-download"]').trigger('click')
        await flushPromises()
        const jsonCalls = query.mock.calls.filter(([a]) => docName(a.query) === 'SafetyImpactReportJson')
        expect(jsonCalls).toHaveLength(1)
        expect(jsonCalls[0][0].variables).toEqual({ org: ORG, release: REL })
        expect(created).toHaveLength(1)
        expect(created[0].type).toBe('application/json')
        expect(await created[0].text()).toBe('{"format":"rearm-safety-impact-report","formatVersion":1}')
        expect(clicked).toEqual([T.fileName(REL)])
        expect(clicked[0]).toBe(`safety-impact-report-${REL}.json`)
    })

    it('a refused download shows the refusal and saves nothing', async () => {
        answer(report())
        const w = await page()
        query.mockImplementation(() => Promise.reject(Object.assign(new Error('Not authorized'), { graphQLErrors: [{ message: 'Not authorized' }] })))
        await w.find('[data-testid="impact-download"]').trigger('click')
        await flushPromises()
        await nextTick()
        expect(w.find('[data-testid="impact-download-error"]').text()).toBe('Not authorized')
        expect(created).toHaveLength(0)
    })
})

// SAFE-77 round 2 (SAFE-77 architecture round 2, 3.5, 3.6, 4.3 u2; REQ-7700, REQ-7702..7704; THREAT_MODEL round 2 T6).
describe('SAFE-77 r2 u2 section 1 banners (Q-1, REQ-7700)', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    it('a product fixture with INVENTORY_PENDING and INVENTORY_NOT_ANALYSABLE renders both count-free texts', async () => {
        answer(report({ release: { uuid: REL, version: '2.0.0', componentName: 'pump-system', productView: true } },
            { complete: false, incompleteReasons: ['INVENTORY_NOT_ANALYSABLE', 'INVENTORY_PENDING'] }))
        const w = await page()
        const s1 = w.find('[data-testid="impact-section-1"]')
        expect(s1.find('[data-testid="impact-banner-INVENTORY_PENDING"]').text()).toBe(T.INVENTORY_PENDING_BANNER)
        expect(s1.find('[data-testid="impact-banner-INVENTORY_NOT_ANALYSABLE"]').text()).toBe(T.INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER)
        expect(T.INVENTORY_PENDING_BANNER).toBe('The SBOM of at least one release is still being processed; levels for packages'
            + ' not yet indexed are missing.')
        expect(s1.text()).not.toMatch(/undefined|NaN/)
    })
})

describe('SAFE-77 r2 u2 change table (REQ-7702, REQ-7703, REQ-7704)', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    function packageCellLines (row: any): string[] {
        return row.find('[data-testid="impact-package-cell"]').findAll('[data-testid="impact-package-line"]').map((l: any) => l.text())
    }

    it('the header cells are exactly Component, Package, Scheme, Baseline, This release', async () => {
        answer(report())
        const w = await page()
        expect(w.find('[data-testid="impact-changes"]').find('thead').findAll('th').map(th => th.text()))
            .toEqual(['Component', 'Package', 'Scheme', 'Baseline', 'This release'])
    })

    it('two rows differing only in assetRefId render their own refs; blueprint and none', async () => {
        answer(report({}, {}, visibleChanges({
            rows: [
                changeRow({ assetRefId: 'A1' }),
                changeRow({ assetRefId: 'A2' }),
                changeRow({ blueprintRefId: 'B1' }),
                changeRow({ assetRefId: 'A3', blueprintRefId: 'B3' }),
                changeRow({ assetRefId: '', blueprintRefId: '' })
            ],
            rowsTotal: 5
        })))
        const w = await page()
        const rows = w.findAll('[data-testid="impact-change-row"]')
        expect(packageCellLines(rows[0])).toEqual(['pkg:generic/acme/pump', 'Asset: A1'])
        expect(packageCellLines(rows[1])).toEqual(['pkg:generic/acme/pump', 'Asset: A2'])
        expect(packageCellLines(rows[2])).toEqual(['pkg:generic/acme/pump', 'Blueprint: B1'])
        expect(packageCellLines(rows[3])).toEqual(['pkg:generic/acme/pump', 'Asset: A3', 'Blueprint: B3'])
        expect(packageCellLines(rows[4])).toEqual(['pkg:generic/acme/pump'])
        expect(rows[4].text()).not.toContain('Asset:')
        expect(rows[4].text()).not.toContain('Blueprint:')
    })

    it('a row with both refs null renders neither "Asset:" nor "Blueprint:"', async () => {
        answer(report())
        const w = await page()
        const row = w.find('[data-testid="impact-change-row"]')
        expect(packageCellLines(row)).toEqual(['pkg:generic/acme/pump'])
        expect(row.text()).not.toContain('Asset:')
        expect(row.text()).not.toContain('Blueprint:')
    })

    it('the flag only on other change rows with decidedAfterBaseline, as plain text in the Package cell, no tag', async () => {
        answer(report({}, {}, visibleChanges({
            rows: [
                changeRow({ change: 'DECIDED_AFTER_BASELINE', changeText: S.CHANGE_TEXTS.DECIDED_AFTER_BASELINE, decidedAfterBaseline: true }),
                changeRow({ change: 'ADDED', changeText: S.CHANGE_TEXTS.ADDED, before: null, decidedAfterBaseline: true }),
                changeRow({ change: 'LOWERED', changeText: S.CHANGE_TEXTS.LOWERED, decidedAfterBaseline: true, assetRefId: 'A1' })
            ],
            rowsTotal: 3
        })))
        const w = await page()
        const rows = w.findAll('[data-testid="impact-change-row"]')
        expect(rows[0].find('[data-testid="impact-decided-after-flag"]').exists()).toBe(false)
        expect(rows[1].find('[data-testid="impact-decided-after-flag"]').exists()).toBe(false)
        const flag = rows[2].find('[data-testid="impact-package-cell"]').find('[data-testid="impact-decided-after-flag"]')
        expect(flag.exists()).toBe(true)
        expect(flag.text()).toBe(T.DECIDED_AFTER_BASELINE_FLAG)
        expect(flag.element.tagName).toBe('DIV')
        expect(flag.element.children.length).toBe(0)
        expect(flag.attributes('style') ?? '').not.toContain('nowrap')
        // Package cell order: package, asset, then the flag.
        const cellLines = rows[2].find('[data-testid="impact-package-cell"]').findAll('div').map(d => d.text())
        expect(cellLines).toEqual(['pkg:generic/acme/pump', 'Asset: A1', T.DECIDED_AFTER_BASELINE_FLAG])
        const table = w.find('[data-testid="impact-changes"]')
        expect(table.find('.n-tag').exists()).toBe(false)
        expect(table.html()).not.toContain('nowrap')
    })

    it('markup in an assetRefId renders as literal text (T6)', async () => {
        answer(report({}, {}, visibleChanges({ rows: [changeRow({ assetRefId: HOSTILE, blueprintRefId: HOSTILE })] })))
        const w = await page()
        const row = w.find('[data-testid="impact-change-row"]')
        expect(packageCellLines(row)).toEqual(['pkg:generic/acme/pump', `Asset: ${HOSTILE}`, `Blueprint: ${HOSTILE}`])
        expect(w.find('img').exists()).toBe(false)
        expect(w.html()).not.toContain('<img')
    })
})

function finding (over: any = {}) {
    return {
        vulnId: 'CVE-2026-0001', purl: 'pkg:generic/acme/pump@1.1.0', severity: 'HIGH', severityAssessed: false,
        knownExploited: false, analysisState: 'EXPLOITABLE', sourceState: null, justification: null,
        group: 'NEEDS_SAFETY_IMPACT_REVIEW', groupText: S.GROUP_TEXTS.NEEDS_SAFETY_IMPACT_REVIEW,
        levels: [{ schemeKey: 'IEC-62304', level: 'Class B', levelRank: 2, declarer: 'SUPPLIER_DECLARED', declarerText: S.SUPPLIER_DECLARED }],
        levelsTotal: 1, levelsTruncated: false, supplierDeclaredOnly: false, ...over
    }
}

function decision (over: any = {}) {
    return {
        vulnId: 'CVE-2026-0001', purl: 'pkg:generic/acme/pump@1.1.0', analysisState: 'EXPLOITABLE', sourceState: null,
        group: 'NEEDS_SAFETY_IMPACT_REVIEW', status: 'CONCLUDED', statusText: S.STATUS_TEXTS.CONCLUDED,
        conclusion: 'ACCEPTABLE', conclusionText: 'Acceptable (controlled risk)', updatePlan: 'REGULAR_CYCLE',
        updatePlanText: 'Regular update cycle', concludedByKind: 'USER', concludedByName: 'Dana Analyst',
        concludedByText: 'Dana Analyst', concludedAt: '2026-11-10T09:00:00.000000Z', conclusionDerived: false,
        reconfirmationNeeded: false, awarenessAt: '2026-11-01T08:00:00.000000Z', awarenessSource: 'FIRST_ATTRIBUTED',
        recordScope: 'COMPONENT', ...over
    }
}

function pendingLevel (over: any = {}) {
    return {
        purl: 'pkg:generic/acme/pump@1.1.0', schemeKey: 'IEC-62304', blueprintRefId: 'bp-p', assetRefId: 'pump-p',
        level: 'Class A', levelRank: 0, declarer: 'SUPPLIER_DECLARED', declarerText: S.SUPPLIER_DECLARED,
        levelChange: 'DOWNGRADE', ...over
    }
}

function sections34 (rows: any[], decisionRows: any[], pending: any[] = [], findingsOver: any = {}, decisionsOver: any = {}) {
    return {
        findings: { status: 'READ', rows, rowsTotal: rows.length, rowsTruncated: false, hiddenFindingCount: 0, ...findingsOver },
        decisions: {
            status: 'READ', rows: decisionRows, rowsTotal: decisionRows.length, rowsTruncated: false, pendingLevels: pending,
            pendingLevelsTotal: pending.length, pendingLevelsTruncated: false, ...decisionsOver
        }
    }
}

describe('SAFE-78 u10 section 3', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    it('groups in server order with their texts; KEV mark; analysis labels; the source state line', async () => {
        const rows = [
            finding({ knownExploited: true }),
            finding({ vulnId: 'CVE-2026-0002', analysisState: 'NOT_AFFECTED', justification: 'PROTECTED_AT_PERIMETER', sourceState: 'IN_TRIAGE' }),
            finding({ vulnId: 'CVE-2026-0003', analysisState: 'IN_TRIAGE', group: 'INVESTIGATE_FIRST', groupText: S.GROUP_TEXTS.INVESTIGATE_FIRST }),
            finding({ vulnId: 'CVE-2026-0004', analysisState: 'RESOLVED', group: 'CONTEXT', groupText: S.GROUP_TEXTS.CONTEXT, severity: 'LOW' })
        ]
        answer(report(sections34(rows, [])))
        const w = await page()
        const s3 = w.find('[data-testid="impact-section-3"]')
        expect(w.findAll('h3').map(h => h.text())).toContain(T.FINDINGS_TITLE)
        expect(s3.findAll('[data-testid="impact-finding-group-title"]').map(t => t.text()))
            .toEqual(['Needs a safety impact review', 'Investigate first', 'Context'])
        expect(s3.find('[data-testid="impact-findings"]').findAll('thead th').map(th => th.text()))
            .toEqual(['Finding', 'Package', 'Severity', 'Analysis', 'Levels'])
        const r = s3.findAll('[data-testid="impact-finding-row"]')
        expect(r.map(x => x.find('td').text())).toEqual(['CVE-2026-0001 KEV', 'CVE-2026-0002', 'CVE-2026-0003', 'CVE-2026-0004'])
        expect(r[0].find('[data-testid="impact-kev"]').exists()).toBe(true)
        expect(r[1].find('[data-testid="impact-kev"]').exists()).toBe(false)
        expect(r[0].findAll('[data-testid="impact-analysis-line"]').map(x => x.text())).toEqual(['Exploitable'])
        expect(r[1].findAll('[data-testid="impact-analysis-line"]').map(x => x.text()))
            .toEqual(['Not Affected', 'Protected at Perimeter', 'Source analysis: In Triage'])
        expect(r[3].findAll('td')[2].text()).toBe('LOW')
        expect(r[0].findAll('[data-testid="impact-level-line"]').map(x => x.text())).toEqual([`IEC-62304: Class B, ${S.SUPPLIER_DECLARED}`])
        expect(s3.find('[data-testid="impact-no-findings"]').exists()).toBe(false)
        expect(s3.find('[data-testid="impact-hidden-findings"]').exists()).toBe(false)
        expect(s3.find('[data-testid="impact-findings-not-read"]').exists()).toBe(false)
    })

    it('the supplier-only text and the levels truncated line', async () => {
        answer(report(sections34([finding({ supplierDeclaredOnly: true, levelsTotal: 21, levelsTruncated: true })], [])))
        const w = await page()
        const row = w.find('[data-testid="impact-finding-row"]')
        expect(row.find('[data-testid="impact-supplier-only"]').text()).toBe(T.SUPPLIER_DECLARED_ONLY_TEXT)
        expect(row.find('[data-testid="impact-levels-truncated"]').text()).toBe('Showing the first 1 of 21; download the JSON for the same list.')
    })

    it('hidden findings text, and NO_FINDINGS_TEXT when nothing is listed', async () => {
        answer(report(sections34([], [], [], { hiddenFindingCount: 3 })))
        const w = await page()
        const s3 = w.find('[data-testid="impact-section-3"]')
        expect(s3.find('[data-testid="impact-hidden-findings"]').text())
            .toBe('3 findings on these parts are not listed: their analysis is recorded on a release you cannot read')
        expect(s3.find('[data-testid="impact-no-findings"]').text()).toBe(T.NO_FINDINGS_TEXT)
        expect(s3.find('[data-testid="impact-findings"]').exists()).toBe(false)
    })

    it('NOT_READ shows FINDINGS_NOT_READ_TEXT and never "No findings"; the pending levels are still listed', async () => {
        answer(report({
            findings: { status: 'NOT_READ', rows: [], rowsTotal: null, rowsTruncated: null, hiddenFindingCount: null },
            decisions: { status: 'NOT_READ', rows: [], rowsTotal: null, rowsTruncated: null, pendingLevels: [pendingLevel()], pendingLevelsTotal: 1, pendingLevelsTruncated: false }
        }))
        const w = await page()
        const s3 = w.find('[data-testid="impact-section-3"]')
        expect(s3.find('[data-testid="impact-findings-not-read"]').text()).toBe(T.FINDINGS_NOT_READ_TEXT)
        expect(s3.text()).not.toContain(T.NO_FINDINGS_TEXT)
        const s4 = w.find('[data-testid="impact-section-4"]')
        expect(s4.find('[data-testid="impact-decisions-not-read"]').text()).toBe(T.FINDINGS_NOT_READ_TEXT)
        expect(s4.findAll('[data-testid="impact-pending-level-row"]')).toHaveLength(1)
    })

    it('the findings truncated line', async () => {
        answer(report(sections34([finding()], [], [], { rowsTotal: 2001, rowsTruncated: true })))
        const w = await page()
        expect(w.find('[data-testid="impact-findings-truncated"]').text()).toBe('Showing the first 1 of 2001; download the JSON for the same list.')
    })
})

describe('SAFE-78 u10 section 4', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    it('status, conclusion, concluded line, awareness and scope lines; the source state line', async () => {
        const rows = [
            decision({ vulnId: 'CVE-2026-0006', status: 'NO_CONCLUSION', statusText: S.STATUS_TEXTS.NO_CONCLUSION, conclusion: null, conclusionText: null, updatePlan: null, updatePlanText: null, concludedByKind: null, concludedByName: null, concludedByText: null, concludedAt: null, conclusionDerived: null, awarenessAt: null, awarenessSource: null, recordScope: null }),
            decision(),
            decision({ vulnId: 'CVE-2026-0005', concludedByName: null, concludedByText: S.CONCLUDER_TEXTS.USER, conclusionDerived: true, sourceState: 'NOT_AFFECTED' })
        ]
        answer(report(sections34([], rows)))
        const w = await page()
        const s4 = w.find('[data-testid="impact-section-4"]')
        expect(w.findAll('h3').map(h => h.text())).toContain(T.DECISIONS_TITLE)
        expect(s4.find('[data-testid="impact-decisions"]').findAll('thead th').map(th => th.text()))
            .toEqual(['Finding', 'Package', 'Status', 'Conclusion', 'Concluded'])
        const r = s4.findAll('[data-testid="impact-decision-row"]')
        expect(r.map(x => x.find('[data-testid="impact-decision-status"]').text()))
            .toEqual([S.STATUS_TEXTS.NO_CONCLUSION, S.STATUS_TEXTS.CONCLUDED, S.STATUS_TEXTS.CONCLUDED])
        expect(r[0].findAll('[data-testid="impact-concluded-line"]')).toHaveLength(0)
        expect(r[1].find('[data-testid="impact-decision-conclusion"]').findAll('div').map(x => x.text()))
            .toEqual(['Acceptable (controlled risk)', 'Regular update cycle'])
        expect(r[1].findAll('[data-testid="impact-concluded-line"]').map(x => x.text())).toEqual([
            'Concluded by Dana Analyst, 2026-11-10 09:00 UTC',
            'Awareness date: 2026-11-01 08:00 UTC',
            'Recorded at component level'
        ])
        expect(r[2].findAll('[data-testid="impact-concluded-line"]')[0].text())
            .toBe('Concluded by a user (name not recorded), 2026-11-10 09:00 UTC (derived from history)')
        expect(r[2].find('[data-testid="impact-decision-source-state"]').text()).toBe('Source analysis: Not Affected')
        expect(r[1].find('[data-testid="impact-decision-source-state"]').exists()).toBe(false)
    })

    it('pending levels with their asset and blueprint lines; NO_PENDING_LEVELS_TEXT when none', async () => {
        answer(report(sections34([], [], [pendingLevel()], {}, { pendingLevelsTotal: 3, pendingLevelsTruncated: true })))
        const w = await page()
        const s4 = w.find('[data-testid="impact-section-4"]')
        expect(s4.find('h4').text()).toBe(T.PENDING_LEVELS_TITLE)
        const row = s4.find('[data-testid="impact-pending-level-row"]')
        expect(row.findAll('[data-testid="impact-pending-package-line"]').map(x => x.text()))
            .toEqual(['pkg:generic/acme/pump@1.1.0', 'Asset: pump-p', 'Blueprint: bp-p'])
        expect(row.findAll('td').slice(1).map(td => td.text())).toEqual(['IEC-62304', 'Class A', S.SUPPLIER_DECLARED])
        expect(s4.find('[data-testid="impact-pending-truncated"]').text()).toBe('Showing the first 1 of 3; download the JSON for the same list.')
        answer(report(sections34([], [], [])))
        const w2 = await page()
        expect(w2.find('[data-testid="impact-no-pending-levels"]').text()).toBe(T.NO_PENDING_LEVELS_TEXT)
    })

    it('markup in a concluder name and a purl renders as literal text (T6)', async () => {
        const purl = `pkg:generic/acme/${HOSTILE}@1`
        answer(report(sections34([finding({ purl })], [decision({ purl, concludedByName: HOSTILE, concludedByText: HOSTILE })])))
        const w = await page()
        expect(w.find('img').exists()).toBe(false)
        expect(w.find('[data-testid="impact-finding-row"]').text()).toContain(purl)
        const row = w.find('[data-testid="impact-decision-row"]')
        expect(row.text()).toContain(purl)
        expect(row.find('[data-testid="impact-concluded-line"]').text()).toContain(HOSTILE)
        expect(w.html()).not.toContain('<img src=x')
    })
})

describe('SAFE-78 u11 parts and the download note', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    it('the Package cell shows the purl, then the asset and blueprint lines', async () => {
        answer(report({}, { parts: [part({ assetRefId: 'asset-a', blueprintRefId: 'bp-1' }), part({ assetRefId: null, blueprintRefId: null })] }))
        const w = await page()
        const rows = w.findAll('[data-testid="impact-part-row"]')
        expect(rows[0].findAll('[data-testid="impact-part-package-line"]').map(x => x.text()))
            .toEqual(['pkg:generic/acme/pump@1.1.0', 'Asset: asset-a', 'Blueprint: bp-1'])
        expect(rows[1].findAll('[data-testid="impact-part-package-line"]').map(x => x.text())).toEqual(['pkg:generic/acme/pump@1.1.0'])
    })

    it('DOWNLOAD_LOGGED_TEXT under the Download JSON button', async () => {
        answer(report())
        const w = await page()
        expect(w.find('[data-testid="impact-download-logged"]').text()).toBe(T.DOWNLOAD_LOGGED_TEXT)
    })
})

describe('labels, section 4 grouping and scrolling (REQ-9802, REQ-9804, REQ-9805)', () => {
    beforeEach(() => { query.mockReset(); getters.myuser = SAAS; getters.myorg = null })

    const OPEN = decision({ vulnId: 'CVE-2026-0010', status: 'NO_CONCLUSION', statusText: S.STATUS_TEXTS.NO_CONCLUSION })
    const RECONFIRM = decision({ vulnId: 'CVE-2026-0011', status: 'RECONFIRMATION_NEEDED', statusText: S.STATUS_TEXTS.RECONFIRMATION_NEEDED })
    const DONE = decision({ vulnId: 'CVE-2026-0012' })

    /** The test ids of section n's elements, in document order. */
    const order = (w: any, n: number): string[] => w.find(`[data-testid="impact-section-${n}"]`).findAll('[data-testid]')
        .map((e: any) => e.attributes('data-testid'))
    const vulns = (w: any, table: string): string[] => w.find(`[data-testid="${table}"]`)
        .findAll('[data-testid="impact-decision-finding"]').map((e: any) => e.text())

    it('each group of the device picture has its label above its first line', async () => {
        answer(report())
        const w = await page()
        expect(w.find('[data-testid="impact-label-yours"]').text()).toBe('Your class')
        expect(w.find('[data-testid="impact-label-parts"]').text()).toBe('Parts declare (most stringent)')
        expect(order(w, 1).slice(0, 4)).toEqual(['impact-label-yours', 'impact-manufacturer-class', 'impact-label-parts', 'impact-summary-line'])
    })

    it('a class that is not visible keeps its label; an empty group has none', async () => {
        answer(report({}, { manufacturerClassVisible: false, manufacturerClasses: null, summary: [] }))
        const w = await page()
        expect(order(w, 1).slice(0, 2)).toEqual(['impact-label-yours', 'impact-manufacturer-not-visible'])
        expect(w.find('[data-testid="impact-label-parts"]').exists()).toBe(false)
        answer(report({}, { manufacturerClasses: [] }))
        expect((await page()).find('[data-testid="impact-label-yours"]').exists()).toBe(false)
    })

    it('open rows under "Open decisions", concluded ones under their own heading', async () => {
        answer(report(sections34([], [OPEN, RECONFIRM, DONE])))
        const w = await page()
        expect(vulns(w, 'impact-decisions')).toEqual(['CVE-2026-0010', 'CVE-2026-0011'])
        expect(vulns(w, 'impact-decisions-concluded')).toEqual(['CVE-2026-0012'])
        expect(w.findAll('[data-testid="impact-section-4"] h4').map(h => h.text())).toEqual(['Conclusions recorded', T.PENDING_LEVELS_TITLE])
        const ids = order(w, 4)
        expect(ids.indexOf('impact-decisions')).toBeLessThan(ids.indexOf('impact-concluded-title'))
        expect(ids.indexOf('impact-concluded-title')).toBeLessThan(ids.indexOf('impact-decisions-concluded'))
        expect(w.find('[data-testid="impact-no-open-decisions"]').exists()).toBe(false)
    })

    it('only concluded rows: "No open decisions." and the concluded table', async () => {
        answer(report(sections34([], [DONE])))
        const w = await page()
        expect(w.find('[data-testid="impact-no-open-decisions"]').text()).toBe('No open decisions.')
        expect(w.find('[data-testid="impact-decisions"]').exists()).toBe(false)
        expect(vulns(w, 'impact-decisions-concluded')).toEqual(['CVE-2026-0012'])
    })

    it('no concluded rows: no heading and no concluded table', async () => {
        answer(report(sections34([], [OPEN])))
        const w = await page()
        expect(vulns(w, 'impact-decisions')).toEqual(['CVE-2026-0010'])
        expect(w.find('[data-testid="impact-concluded-title"]').exists()).toBe(false)
        expect(w.find('[data-testid="impact-decisions-concluded"]').exists()).toBe(false)
    })

    it('a cut list has one line, after the last decision table; NOT_READ shows neither table nor "No open decisions."', async () => {
        answer(report(sections34([], [OPEN, DONE], [], {}, { rowsTotal: 2500, rowsTruncated: true })))
        const w = await page()
        const ids = order(w, 4)
        expect(ids.filter(i => i === 'impact-decisions-truncated')).toHaveLength(1)
        expect(ids.indexOf('impact-decisions-truncated')).toBeGreaterThan(ids.indexOf('impact-decisions-concluded'))
        expect(w.find('[data-testid="impact-decisions-truncated"]').text()).toBe('Showing the first 2 of 2500; download the JSON for the same list.')
        answer(report(sections34([], [], [], {}, { status: 'NOT_READ' })))
        const w2 = await page()
        expect(w2.find('[data-testid="impact-decisions-not-read"]').exists()).toBe(true)
        expect(w2.find('[data-testid="impact-no-open-decisions"]').exists()).toBe(false)
    })

    it('every table sits in a scrolling wrapper', async () => {
        answer(report(sections34([finding()], [OPEN, DONE], [pendingLevel()])))
        const w = await page()
        for (const id of ['impact-parts', 'impact-changes', 'impact-findings', 'impact-decisions', 'impact-decisions-concluded',
            'impact-pending-levels']) {
            expect(w.find(`[data-testid="${id}"]`).element.parentElement!.classList.contains('impact-scroll'), id).toBe(true)
        }
        expect(w.findAll('table')).toHaveLength(6)
    })

    it('the wrapper scrolls and the table keeps a readable width', () => {
        const sfc = parseSfc(readFileSync(resolve(process.cwd(), 'src/components/SafetyImpactReport.vue'), 'utf8'))
        const style = document.createElement('style')
        style.textContent = sfc.descriptor.styles[0].content
        const box = document.createElement('div')
        box.innerHTML = '<div class="impact-scroll"><table class="impact-table"></table></div>'
        document.head.append(style)
        document.body.append(box)
        expect(getComputedStyle(box.firstElementChild!).overflowX).toBe('auto')
        expect(getComputedStyle(box.querySelector('table')!).minWidth).toBe('560px')
        style.remove()
        box.remove()
    })
})
