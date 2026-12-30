// SAFE-77 u1 (SAFE-73 architecture 3.5, 3.6; REQ-7313, REQ-7314, REQ-7315): the fixed texts of the Safety impact
// report page, its edition gate and the pure helpers it renders with. SAFE-78 u12 (REQ-7810, REQ-7313): the texts and
// helpers of sections 3 and 4.
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import * as M from './safetyImpactReport'
import * as S from './__fixtures__/safetyImpactReport/serverTexts'
import { INCOMPLETE_REASONS } from './safetyContextView'
import {
    ALL_TEXTS, BASELINE_NONE, BASELINE_NONE_CANCELLED, BASELINE_NOT_VISIBLE, ENTRIES_TRUNCATED_TEXT,
    DECIDED_AFTER_BASELINE_FLAG, INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER, INVENTORY_PENDING_BANNER,
    baselineSentence, baselineTimeLine, changeGroups, entriesTruncatedText, entryLine, fileName, notComparedText,
    packageLines, pictureBanners, safetyImpactReportAvailable, showComparison, showDecidedAfterFlag, truncatedText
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
            + ' changed since its baseline, the findings on parts with a declared level and the decisions recorded on them, with'
            + ' the names of the people who recorded them. It draws no conclusion: the decision of record is in your risk'
            + ' management file.')
        expect(S.SUPPLIER_DECLARED).toBe('Supplier-declared level (unverified)')
        expect(S.SELF_DECLARED).toBe('Self-declared level (imported, unverified)')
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
        expect(S.CHANGE_TEXTS).toEqual({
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
        const strings = [...ALL_TEXTS, ...S.SERVER_TEXTS, ...Object.values(M).filter(v => typeof v === 'string') as string[]]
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
            .toBe('Baseline time: when FDA package version 2 was finalized, 2026-10-02 08:00 UTC')
        expect(baselineTimeLine(visible())).toBe('Baseline time: when release 1.2.0 was created, 2026-11-01 10:00 UTC')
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
            .toBe('Class B, Supplier-declared level (unverified)')
        expect(truncatedText(2000, 2500, true)).toBe('Showing the first 2000 of 2500; download the JSON for the same list.')
        expect(truncatedText(3, 3, false)).toBeNull()
        expect(entriesTruncatedText({ entries: [{}, {}], entriesTotal: 3, entriesTruncated: true }))
            .toBe('Showing 2 of 3 entries on this side, those that differ from the other side first; the change is computed over all of them.')
        expect(entriesTruncatedText({ entries: [{}, {}], entriesTotal: 2, entriesTruncated: false })).toBeNull()
        expect(entriesTruncatedText(null)).toBeNull()
    })
})

// SAFE-77 round 2 (SAFE-77 architecture round 2, 3.5, 3.6; REQ-7700..7705): the answers to Q-1 and Q-2 and the
// review items F-1 to F-3.
const PRODUCT_PICTURE = {
    incompleteReasons: ['INVENTORY_NOT_ANALYSABLE', 'INVENTORY_PENDING', 'HIDDEN_RELEASES'],
    hiddenReleaseCount: 2, hiddenLevelCount: 5, evaluatedReleaseCount: 4, constituentReleaseCount: 6
}

describe('SAFE-77 r2 u1 section 1 banners (Q-1, REQ-7700)', () => {
    it('holds the two count-free banner texts exactly', () => {
        expect(INVENTORY_PENDING_BANNER).toBe('The SBOM of at least one release is still being processed; levels for'
            + ' packages not yet indexed are missing.')
        expect(INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER).toBe('The SBOM of at least one release includes a BOM document'
            + ' that could not be analysed; levels for packages listed only in such a document are not shown. The most'
            + ' stringent level of this product may be higher than shown.')
    })

    it('a product picture with no inventory counts gives the three banners in enum order, count-free', () => {
        const shown = pictureBanners(PRODUCT_PICTURE, true)
        expect(shown.map(b => b.reason)).toEqual(['HIDDEN_RELEASES', 'INVENTORY_PENDING', 'INVENTORY_NOT_ANALYSABLE'])
        expect(shown[0].text).toBe('2 component release(s) are not visible to you; 5 level(s) on them are not shown.'
            + ' The most stringent level of this product may be higher than shown.')
        expect(shown[1].text).toBe(INVENTORY_PENDING_BANNER)
        expect(shown[2].text).toBe(INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER)
        for (const b of shown) expect(b.text).not.toMatch(/undefined|null|NaN/)
    })

    it('replaces the texts even when a count field is present', () => {
        const shown = pictureBanners({ ...PRODUCT_PICTURE, pendingInventoryReleaseCount: 3, notAnalysableInventoryReleaseCount: 1 }, true)
        expect(shown[1].text).toBe(INVENTORY_PENDING_BANNER)
        expect(shown[2].text).toBe(INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER)
    })

    it('a release picture keeps only the not-analysable banner, with the Safety tab release text', () => {
        const shown = pictureBanners({ incompleteReasons: ['INVENTORY_PENDING', 'INVENTORY_NOT_ANALYSABLE'] }, false)
        expect(shown).toEqual([{
            reason: 'INVENTORY_NOT_ANALYSABLE',
            text: 'The SBOM of this release includes a BOM document that could not be analysed; levels for packages'
                + ' listed only in it are not shown. The most stringent level of this release may be higher than shown.'
        }])
        expect(pictureBanners(null, true)).toEqual([])
    })
})

describe('SAFE-77 r2 u1 not-compared line (Q-2, REQ-7701)', () => {
    it('all five reasons out of order give the five phrases in enum order joined by "; "', () => {
        const changes = visible({
            changesComplete: false,
            notComparedComponentCount: 7,
            notComparedReasons: ['READ_CAP', 'INVENTORY_NOT_ANALYSABLE', 'HIDDEN_RELEASES', 'INVENTORY_PENDING', 'CONSTITUENT_CAP']
        })
        expect(notComparedText(changes)).toBe('7 components were not compared, because on one side they are hidden from you,'
            + ' not evaluated or not fully read: a component release is not visible to you; a release was not evaluated'
            + ' (more releases than are evaluated per view); the SBOM of a release is still being processed; the SBOM of a'
            + ' release includes a BOM document that could not be analysed; a release has more levels than can be listed')
    })

    it('one reason gives one phrase; null when complete or not visible', () => {
        expect(notComparedText(visible({ changesComplete: false, notComparedComponentCount: 1, notComparedReasons: ['INVENTORY_PENDING'] })))
            .toBe('1 components were not compared, because on one side they are hidden from you, not evaluated or not fully'
                + ' read: the SBOM of a release is still being processed')
        expect(notComparedText(visible({ changesComplete: true, notComparedReasons: ['READ_CAP'] }))).toBeNull()
        expect(notComparedText({ ...NONE, changesComplete: false, notComparedReasons: ['READ_CAP'] })).toBeNull()
    })

    it('holds the five phrases exactly', () => {
        expect(M.NOT_COMPARED_REASON_TEXTS).toEqual({
            HIDDEN_RELEASES: 'a component release is not visible to you',
            CONSTITUENT_CAP: 'a release was not evaluated (more releases than are evaluated per view)',
            INVENTORY_PENDING: 'the SBOM of a release is still being processed',
            INVENTORY_NOT_ANALYSABLE: 'the SBOM of a release includes a BOM document that could not be analysed',
            READ_CAP: 'a release has more levels than can be listed'
        })
    })
})

describe('SAFE-77 r2 u1 change row Package cell and flag (REQ-7702, REQ-7703)', () => {
    it('holds the asset and blueprint line texts exactly', () => {
        expect(M.ASSET_LINE).toBe('Asset: {ref}')
        expect(M.BLUEPRINT_LINE).toBe('Blueprint: {ref}')
    })

    it('packageLines gives the package, then asset, then blueprint, leaving out null or empty refs', () => {
        expect(packageLines({ packageKey: 'pkg:npm/a@1', assetRefId: 'A1', blueprintRefId: null })).toEqual(['pkg:npm/a@1', 'Asset: A1'])
        expect(packageLines({ packageKey: 'pkg:npm/a@1', assetRefId: 'A1', blueprintRefId: 'B1' }))
            .toEqual(['pkg:npm/a@1', 'Asset: A1', 'Blueprint: B1'])
        expect(packageLines({ packageKey: 'pkg:npm/a@1', assetRefId: '', blueprintRefId: 'B1' })).toEqual(['pkg:npm/a@1', 'Blueprint: B1'])
        expect(packageLines({ packageKey: 'pkg:npm/a@1', assetRefId: null, blueprintRefId: '' })).toEqual(['pkg:npm/a@1'])
    })

    it('showDecidedAfterFlag only on other change rows with decidedAfterBaseline true', () => {
        expect(showDecidedAfterFlag({ change: 'LOWERED', decidedAfterBaseline: true })).toBe(true)
        expect(showDecidedAfterFlag({ change: 'REMOVED', decidedAfterBaseline: true })).toBe(true)
        expect(showDecidedAfterFlag({ change: 'ADDED', decidedAfterBaseline: true })).toBe(false)
        expect(showDecidedAfterFlag({ change: 'DECIDED_AFTER_BASELINE', decidedAfterBaseline: true })).toBe(false)
        expect(showDecidedAfterFlag({ change: 'LOWERED', decidedAfterBaseline: false })).toBe(false)
    })

    it('the new texts are in the word check', () => {
        for (const t of [M.ASSET_LINE, M.BLUEPRINT_LINE, INVENTORY_PENDING_BANNER, INVENTORY_NOT_ANALYSABLE_PRODUCT_BANNER,
            ...Object.values(M.NOT_COMPARED_REASON_TEXTS)]) {
            expect(ALL_TEXTS).toContain(t)
        }
    })
})

describe('SAFE-77 r2 u1 docs section (F-1, REQ-7705)', () => {
    const DOC = fileURLToPath(new URL('../../../documentation_site/docs/workflows/safety-context.md', import.meta.url))
    const section = (): string => {
        const text = readFileSync(DOC, 'utf8')
        const start = text.indexOf('## Safety impact report {#safety-impact-report}')
        expect(start).toBeGreaterThanOrEqual(0)
        const end = text.indexOf('\n## ', start + 1)
        return end < 0 ? text.slice(start) : text.slice(start, end)
    }

    it('quotes the same-level change text and the flag exactly', () => {
        const s = section()
        expect(s).toContain(`"${S.CHANGE_TEXTS.DECIDED_AFTER_BASELINE}"`)
        expect(s).toContain(`"${DECIDED_AFTER_BASELINE_FLAG}"`)
    })

    it('no line holds both the flag text and the same-level kind', () => {
        const lines = section().split('\n')
        expect(lines.some(l => l.includes(DECIDED_AFTER_BASELINE_FLAG))).toBe(true)
        expect(lines.some(l => l.includes('Same level on both sides'))).toBe(true)
        for (const l of lines) {
            expect(l.includes(DECIDED_AFTER_BASELINE_FLAG) && l.includes('Same level on both sides')).toBe(false)
        }
    })
})

// FDAW-489 4.1 items 1-3 (the threat model's test): the Known limits bullet states who exports and downloads levels.
describe('FDAW-489 Known limits: export and API', () => {
    const DOC = fileURLToPath(new URL('../../../documentation_site/docs/workflows/safety-context.md', import.meta.url))
    const section = (): string => {
        const text = readFileSync(DOC, 'utf8')
        const start = text.indexOf('## Known limits {#known-limits}')
        expect(start).toBeGreaterThanOrEqual(0)
        const end = text.indexOf('\n## ', start + 1)
        return end < 0 ? text.slice(start) : text.slice(start, end)
    }

    it('names every path and credential kind, the permission and the exclusions', () => {
        const s = section()
        for (const t of ['**Export and API.**', 'safety-view.json', 'safety-impact-report.json', 'Artifact Download',
            '/api/programmatic/v1/artifact/', 'a FREEFORM API key, by its grants',
            'a personal (USER) API key, while its owner holds the function too',
            'a federated identity, a CI job that a federated trust rule admits',
            'After `rearm login`, the key the session is bound to counts', '**Scoped Keys**',
            'an external key reads only what TEA publishes', 'The package zips are for a signed-in user only',
            'No API key or federated identity can read levels through the API',
            'No API key or federated identity can accept or reject a staged level', '(#who-can-make-levels-take-effect)']) {
            expect(s, t).toContain(t)
        }
    })

    it('holds neither the old claim nor round 1 wording', () => {
        const s = section()
        for (const t of ['No export or API review', 'no API key can read or decide them',
            'FREEFORM and USER API keys with the Artifact Download function']) {
            expect(s, t).not.toContain(t)
        }
    })

    it('the bullet is one line of plain ASCII', () => {
        const bullet = section().split('\n').find(l => l.startsWith('- **Export and API.**')) as string
        expect(bullet).toBeDefined()
        expect(bullet).toMatch(/^[\x20-\x7e]*$/)
    })
})

// FDAW-489 4.6 item 17 (FDAW-453): the singular pending line.
describe('FDAW-453 the pending line for one level', () => {
    it('PENDING_TEXT_ONE is the exact singular text and is in ALL_TEXTS', () => {
        expect(M.PENDING_TEXT_ONE).toBe('1 level uploaded on this release is pending review and is not counted')
        expect(ALL_TEXTS).toContain(M.PENDING_TEXT_ONE)
        expect(M.PENDING_TEXT).toBe('{n} levels uploaded on this release are pending review and are not counted')
    })
})

describe('SAFE-78 u12 texts and helpers of sections 3 and 4', () => {
    it('holds the exact texts of 3.7, each in ALL_TEXTS', () => {
        const exact: Record<string, string> = {
            FINDINGS_TITLE: 'Findings on parts with a declared level',
            DECISIONS_TITLE: 'Open decisions',
            CONCLUDED_DECISIONS_TITLE: 'Conclusions recorded',
            NO_OPEN_DECISIONS_TEXT: 'No open decisions.',
            PENDING_LEVELS_TITLE: 'Safety levels waiting for review',
            SUPPLIER_DECLARED_ONLY_TEXT: 'Levels on this part are supplier-declared only (unverified)',
            CONCLUDED_LINE: 'Concluded by {who}, {at}',
            DERIVED_SUFFIX: ' (derived from history)',
            SOURCE_STATE_LINE: 'Source analysis: {state}',
            AWARENESS_LINE: 'Awareness date: {at}',
            RECORD_SCOPE_LINE: 'Recorded at {scope} level',
            HIDDEN_FINDINGS_TEXT: '{n} findings on these parts are not listed: their analysis is recorded on a release you cannot read',
            NO_FINDINGS_TEXT: 'No findings on parts with a declared level.',
            FINDINGS_NOT_READ_TEXT: 'The findings of this release could not be read, so none are listed.',
            NO_PENDING_LEVELS_TEXT: 'No safety levels are waiting for review.',
            DOWNLOAD_LOGGED_TEXT: 'Each download is recorded in the organization\'s download log.'
        }
        for (const [k, v] of Object.entries(exact)) {
            expect((M as any)[k], k).toBe(v)
            expect(ALL_TEXTS).toContain(v)
        }
        expect(S.GROUP_TEXTS).toEqual({
            NEEDS_SAFETY_IMPACT_REVIEW: 'Needs a safety impact review',
            INVESTIGATE_FIRST: 'Investigate first',
            CONTEXT: 'Context'
        })
        expect(S.STATUS_TEXTS).toEqual({
            NO_CONCLUSION: 'No residual risk conclusion recorded',
            RECONFIRMATION_NEEDED: 'Conclusion recorded before the finding last became exploitable: to be confirmed again',
            CONCLUDED: 'Conclusion recorded'
        })
        expect(S.CONCLUDER_TEXTS).toEqual({
            USER: 'a user (name not recorded)',
            API_KEY: 'an API key',
            AUTOMATED: 'automation',
            UNKNOWN: 'an unknown user'
        })
        for (const v of [...Object.values(S.GROUP_TEXTS), ...Object.values(S.STATUS_TEXTS), ...Object.values(S.CONCLUDER_TEXTS)]) {
            expect(S.SERVER_TEXTS).toContain(v)
        }
    })

    it('analysis labels come from the UI options, the enum name when unknown', () => {
        expect(M.analysisStateLabel('NOT_AFFECTED')).toBe('Not Affected')
        expect(M.analysisStateLabel('SOMETHING_NEW')).toBe('SOMETHING_NEW')
        expect(M.analysisStateLabel(null)).toBe('')
        expect(M.justificationLabel('PROTECTED_BY_COMPILER')).toBe('Protected by Compiler')
        expect(M.justificationLabel('NEW_ONE')).toBe('NEW_ONE')
        expect(M.analysisLines({ analysisState: 'IN_TRIAGE', justification: null, sourceState: 'EXPLOITABLE' }))
            .toEqual(['In Triage', 'Source analysis: Exploitable'])
        expect(M.sourceStateLine({ sourceState: null })).toBeNull()
    })

    it('finding groups follow the server order of the rows', () => {
        const g = M.findingGroups([{ groupText: 'A', id: 1 }, { groupText: 'A', id: 2 }, { groupText: 'B', id: 3 }])
        expect(g.map(x => [x.groupText, x.rows.map((r: any) => r.id)])).toEqual([['A', [1, 2]], ['B', [3]]])
        expect(M.findingGroups(null)).toEqual([])
    })

    it('level lines, the levels truncated line and the hidden findings line', () => {
        expect(M.levelLines({ levels: [{ schemeKey: 'IEC-62304', level: 'Class C', declarerText: 'x' }] })).toEqual(['IEC-62304: Class C, x'])
        expect(M.levelsTruncatedText({ levels: [{}], levelsTotal: 5, levelsTruncated: true }))
            .toBe('Showing the first 1 of 5; download the JSON for the same list.')
        expect(M.levelsTruncatedText({ levels: [{}], levelsTotal: 1, levelsTruncated: false })).toBeNull()
        expect(M.hiddenFindingsText({ hiddenFindingCount: 2 }))
            .toBe('2 findings on these parts are not listed: their analysis is recorded on a release you cannot read')
        expect(M.hiddenFindingsText({ hiddenFindingCount: 0 })).toBeNull()
        expect(M.hiddenFindingsText({ hiddenFindingCount: null })).toBeNull()
    })

    it('concluded, awareness and scope lines', () => {
        expect(M.concludedLine({ concludedByText: 'Dana', concludedAt: '2026-11-10T09:00:00.000000Z', conclusionDerived: false }))
            .toBe('Concluded by Dana, 2026-11-10 09:00 UTC')
        expect(M.concludedLine({ concludedByText: 'an API key', concludedAt: 't', conclusionDerived: true }))
            .toBe('Concluded by an API key, t (derived from history)')
        expect(M.concludedLine({ concludedByText: null })).toBeNull()
        expect(M.awarenessLine({ awarenessAt: 'a' })).toBe('Awareness date: a')
        expect(M.awarenessLine({ awarenessAt: null })).toBeNull()
        expect(M.recordScopeLine({ recordScope: 'ORG' })).toBe('Recorded at org level')
        expect(M.recordScopeLine({ recordScope: null })).toBeNull()
        expect(M.conclusionLines({ conclusionText: 'Acceptable (controlled risk)', updatePlanText: null })).toEqual(['Acceptable (controlled risk)'])
        expect(M.concludedLines({ concludedByText: null, awarenessAt: null, recordScope: 'RELEASE' })).toEqual(['Recorded at release level'])
    })

    it('partPackageLines starts with the purl, then asset and blueprint when set', () => {
        expect(M.partPackageLines({ purl: 'pkg:x/y@1', packageKey: 'pkg:x/y', assetRefId: 'a', blueprintRefId: 'b' }))
            .toEqual(['pkg:x/y@1', 'Asset: a', 'Blueprint: b'])
        expect(M.partPackageLines({ purl: 'pkg:x/y@1', assetRefId: '', blueprintRefId: null })).toEqual(['pkg:x/y@1'])
    })
})

describe('one time form (REQ-9801)', () => {
    it('every line with an instant prints it to the minute in UTC', () => {
        expect(M.manufacturerClassLine({ scheme: 'IEC_62304', level: 'C', declaredAt: '2026-11-28T18:34:18.383629Z' }))
            .toBe('IEC_62304: C, declared 2026-11-28 18:34 UTC')
        expect(M.awarenessLine({ awarenessAt: '2026-11-28T18:34:18.383629Z' })).toBe('Awareness date: 2026-11-28 18:34 UTC')
        expect(M.concludedLine({ concludedByText: 'Dana', concludedAt: '2026-11-28T18:34:18.383629Z', conclusionDerived: true }))
            .toBe('Concluded by Dana, 2026-11-28 18:34 UTC (derived from history)')
    })

    it('a value that is not an instant is printed as it is', () => {
        expect(M.manufacturerClassLine({ scheme: 'X', level: 'C', declaredAt: 'soon' })).toBe('X: C, declared soon')
        expect(M.concludedLine({ concludedByText: 'Dana', concludedAt: 'soon' })).toBe('Concluded by Dana, soon')
        expect(M.awarenessLine({ awarenessAt: 'soon' })).toBe('Awareness date: soon')
        expect(baselineTimeLine(visible({ baselineInstant: 'soon' }))).toBe('Baseline time: when release 1.2.0 was created, soon')
        expect(baselineTimeLine(visible({ baselineInstant: 'soon', baselineInstantSource: 'PACKAGE_FINALIZED', baselinePackageVersion: 2 })))
            .toBe('Baseline time: when FDA package version 2 was finalized, soon')
    })
})

describe('decision parts, reasons and the server texts (REQ-9804, REQ-9811, REQ-9813)', () => {
    it('decisionParts keeps the server order in each part', () => {
        const rows = [{ id: 1, status: 'NO_CONCLUSION' }, { id: 2, status: 'CONCLUDED' }, { id: 3, status: 'RECONFIRMATION_NEEDED' },
            { id: 4, status: 'CONCLUDED' }]
        expect(M.decisionParts(rows)).toEqual({ open: [rows[0], rows[2]], concluded: [rows[1], rows[3]] })
        expect(M.decisionParts(null)).toEqual({ open: [], concluded: [] })
    })

    it('one phrase per reason the tab knows', () => {
        expect(Object.keys(M.NOT_COMPARED_REASON_TEXTS)).toEqual([...INCOMPLETE_REASONS])
    })

    it('the page module holds none of the texts the server sends', () => {
        for (const name of ['SUPPLIER_DECLARED', 'SELF_DECLARED', 'CHANGE_TEXTS', 'GROUP_TEXTS', 'STATUS_TEXTS', 'CONCLUDER_TEXTS']) {
            expect(name in M, name).toBe(false)
            expect(name in S, name).toBe(true)
        }
    })

    it('the word check covers the labels of the device picture', () => {
        for (const t of ['Your class', 'Parts declare (most stringent)']) expect(ALL_TEXTS).toContain(t)
    })
})
