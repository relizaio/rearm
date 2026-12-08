// SAFE-77 u1 (SAFE-73 architecture 3.5, 3.6; REQ-7313, REQ-7314, REQ-7315): the fixed texts of the Safety impact
// report page, its edition gate and the pure helpers it renders with.
import { describe, expect, it } from 'vitest'
import * as M from './safetyImpactReport'
import {
    ALL_TEXTS, BASELINE_NONE, BASELINE_NONE_CANCELLED, BASELINE_NOT_VISIBLE, CHANGE_TEXTS, ENTRIES_TRUNCATED_TEXT,
    baselineSentence, baselineTimeLine, changeGroups, entriesTruncatedText, entryLine, fileName, notComparedText,
    safetyImpactReportAvailable, showComparison, truncatedText
} from './safetyImpactReport'

const visible = (over: any = {}) => ({
    baselineVisibility: 'VISIBLE', baselineKind: 'PREVIOUS_RELEASE', baselineRelease: { uuid: 'b', version: '1.2.0', createdAt: '2026-11-01T10:00:00Z' },
    baselinePackageVersion: null, baselineInstant: '2026-11-01T10:00:00Z', baselineInstantSource: 'RELEASE_CREATED',
    changesComplete: true, notComparedComponentCount: 0, notComparedReasons: [], rows: [], rowsTotal: 0, unchangedCount: 0, ...over
})
const NONE = { baselineVisibility: 'NONE', baselineKind: 'NONE', noBaselineReason: 'NO_EARLIER_RELEASE' }
const NOT_VISIBLE = { baselineVisibility: 'NOT_VISIBLE', baselineKind: null }

describe('SAFE-77 u1 texts', () => {
    it('holds the exact texts of 3.5', () => {
        expect(M.TITLE).toBe('Safety impact report')
        expect(M.RECORD_NOTE).toBe('Record of review prepared in ReARM. It lists the safety levels this release declares, what'
            + ' changed since its baseline and, later, the findings on parts with a declared level. It draws no conclusion: the'
            + ' decision of record is in your risk management file.')
        expect(M.SUPPLIER_DECLARED).toBe('Supplier-declared level (unverified)')
        expect(M.SELF_DECLARED).toBe('Self-declared level (imported, unverified)')
        expect(M.BASELINE_NOT_VISIBLE).toBe('The baseline release is not visible to you, so changes are not shown')
        expect(M.BASELINE_LIVE_TEXT).toBe('Both releases are resolved with the levels recorded today and their inventories as'
            + ' they are today, not as they stood at the baseline. A level the baseline release shows that was recorded after'
            + ' the baseline is listed, not counted as unchanged.')
        expect(M.DECIDED_AFTER_BASELINE_FLAG).toBe('Baseline level recorded after the baseline')
        expect(M.NO_CHANGES_TEXT).toBe('No changes')
        expect(M.UNCHANGED_TEXT).toBe('{n} levels unchanged')
        expect(M.NO_LEVELS_TEXT).toBe('No safety levels are shown for this release.')
        expect(M.NOT_AVAILABLE_TEXT).toBe('The safety impact report is not available in this edition.')
        expect(M.PENDING_TEXT).toBe('{n} levels uploaded on this release are pending review and are not counted')
        expect(M.TRUNCATED_TEXT).toBe('Showing the first {shown} of {total}; download the JSON for the same list.')
        expect(ENTRIES_TRUNCATED_TEXT).toBe('Showing {shown} of {total} entries on this side, those that differ from the'
            + ' other side first; the change is computed over all of them.')
        expect(M.MANUFACTURER_NOT_VISIBLE).toBe('Your manufacturer safety class is not shown: you need read access to the component.')
        expect(M.NOT_COMPARED_TEXT).toBe('{n} components were not compared, because on one side they are hidden from you, not'
            + ' evaluated or not fully read: {reasons}')
        expect(CHANGE_TEXTS).toEqual({
            ADDED: 'Level added',
            REMOVED: 'Level removed',
            RAISED: 'Level raised',
            LOWERED: 'Level lowered',
            LEVEL_CHANGED: 'Level changed (not comparable by rank)',
            DECLARER_CHANGED: 'Declared by a different issuer',
            PACKAGE_VERSION_CHANGED: 'Other package version, same level',
            DECIDED_AFTER_BASELINE: 'Same level on both sides, but the baseline release\'s level was recorded after the'
                + ' baseline: the level at the baseline is not known'
        })
    })

    it('no fixed string holds a banned word (REQ-7313)', () => {
        const banned = /\b(approved|signed|certified|critical)\b|safety[ -]relevant/i
        const strings = [...ALL_TEXTS, ...Object.values(M).filter(v => typeof v === 'string') as string[]]
        expect(strings.length).toBeGreaterThan(30)
        for (const s of strings) expect(s).not.toMatch(banned)
        // The check itself catches each word.
        for (const w of ['Approved', 'signed', 'CERTIFIED', 'critical', 'safety relevant', 'Safety-relevant']) {
            expect(`a ${w} b`).toMatch(banned)
        }
    })
})

describe('SAFE-77 u1 baseline sentence, time line and comparison', () => {
    it('baselineSentence names each kind and reason', () => {
        expect(baselineSentence(visible({ baselineKind: 'FDA_PACKAGE', baselinePackageVersion: 3 })))
            .toBe('Compared with release 1.2.0, the latest earlier release with a finalized FDA package (version 3)')
        expect(baselineSentence(visible())).toBe('Compared with release 1.2.0, the previous release on this branch')
        expect(baselineSentence(NONE)).toBe(BASELINE_NONE)
        expect(baselineSentence({ ...NONE, noBaselineReason: 'RELEASE_CANCELLED' })).toBe(BASELINE_NONE_CANCELLED)
        expect(baselineSentence(NOT_VISIBLE)).toBe(BASELINE_NOT_VISIBLE)
        expect(BASELINE_NONE).toBe('No baseline: there is no earlier release on this branch to compare with (cancelled'
            + ' releases are not counted), and no earlier release has a finalized FDA package')
        expect(BASELINE_NONE_CANCELLED).toBe('No baseline: this release is cancelled, so it has no previous release on its'
            + ' branch, and no earlier release has a finalized FDA package')
    })

    it('showComparison is true only for a visible baseline', () => {
        expect(showComparison(visible())).toBe(true)
        expect(showComparison(NONE)).toBe(false)
        expect(showComparison(NOT_VISIBLE)).toBe(false)
        expect(showComparison(null)).toBe(false)
    })

    it('baselineTimeLine for both sources and the unknown case', () => {
        expect(baselineTimeLine(visible({ baselineKind: 'FDA_PACKAGE', baselinePackageVersion: 2, baselineInstant: '2026-10-02T08:00:00Z',
            baselineInstantSource: 'PACKAGE_FINALIZED' })))
            .toBe('Baseline time: when FDA package version 2 was finalized, 2026-10-02T08:00:00Z')
        expect(baselineTimeLine(visible())).toBe('Baseline time: when release 1.2.0 was created, 2026-11-01T10:00:00Z')
        expect(baselineTimeLine(visible({ baselineInstant: null, baselineInstantSource: null })))
            .toBe('Baseline time unknown: every compared level is listed')
    })

    it('notComparedText only when compared and incomplete, reasons in enum order', () => {
        expect(notComparedText(visible())).toBeNull()
        expect(notComparedText({ ...NOT_VISIBLE, changesComplete: false })).toBeNull()
        expect(notComparedText(visible({ changesComplete: false, notComparedComponentCount: 2, notComparedReasons: ['READ_CAP', 'HIDDEN_RELEASES'] })))
            .toBe('2 components were not compared, because on one side they are hidden from you, not evaluated or not fully'
                + ' read: a component release is not visible to you; a release has more levels than can be listed')
    })
})

describe('SAFE-77 u1 edition gate, file name, groups and lines', () => {
    it('safetyImpactReportAvailable', () => {
        expect(safetyImpactReportAvailable(undefined)).toBe(false)
        expect(safetyImpactReportAvailable(null)).toBe(false)
        expect(safetyImpactReportAvailable('')).toBe(false)
        expect(safetyImpactReportAvailable('OSS')).toBe(false)
        expect(safetyImpactReportAvailable('SAAS')).toBe(true)
    })

    it('fileName uses the release uuid only', () => {
        expect(fileName('0b6f8c1e-1111-4222-8333-444455556666')).toBe('safety-impact-report-0b6f8c1e-1111-4222-8333-444455556666.json')
    })

    it('changeGroups keeps the server order of groups and rows', () => {
        const rows = [
            { changeText: 'Level removed', packageKey: 'z' },
            { changeText: 'Level removed', packageKey: 'a' },
            { changeText: 'Level lowered', packageKey: 'm' },
            { changeText: 'Level added', packageKey: 'b' }
        ]
        expect(changeGroups(rows)).toEqual([
            { changeText: 'Level removed', rows: [rows[0], rows[1]] },
            { changeText: 'Level lowered', rows: [rows[2]] },
            { changeText: 'Level added', rows: [rows[3]] }
        ])
        expect(changeGroups(null)).toEqual([])
    })

    it('entry, truncation lines', () => {
        expect(entryLine({ purl: 'pkg:generic/a@1', level: 'Class B', declarerText: 'Supplier-declared level (unverified)' }))
            .toBe('Class B (Supplier-declared level (unverified)) pkg:generic/a@1')
        expect(truncatedText(2000, 2500, true)).toBe('Showing the first 2000 of 2500; download the JSON for the same list.')
        expect(truncatedText(3, 3, false)).toBeNull()
        expect(entriesTruncatedText({ entries: [{}, {}], entriesTotal: 3, entriesTruncated: true }))
            .toBe('Showing 2 of 3 entries on this side, those that differ from the other side first; the change is computed over all of them.')
        expect(entriesTruncatedText({ entries: [{}, {}], entriesTotal: 2, entriesTruncated: false })).toBeNull()
        expect(entriesTruncatedText(null)).toBeNull()
    })
})
