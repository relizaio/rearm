// Text of the release Safety Context tab's device view: summary lines, completeness banners,
// withheld-source cells, and the count behind the "most stringent" tag.
import { describe, expect, it } from 'vitest'
import {
    INCOMPLETE_REASONS, REDACTED_REVIEWER_TEXT, REDACTED_SOURCE_TEXT, acceptedDetail, acceptedWho, banners,
    columnsScrollX, distinctActiveLevels, emptySummaryText, issuerOverrideTooltip, purlNameVersion, releaseCellText, rowKey,
    rulesSentences, showingText, shownBanners, summaryLine
} from './safetyContextView'
import * as view from './safetyContextView'

const CARRIED = '; levels carried from a previous package version are not counted'

describe('summaryLine (v1)', () => {
    it('names the level and one release in the singular', () => {
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class C', levelRank: 3, releaseCount: 1, unrankedLevels: [] }))
            .toBe('IEC-62304: Class C (1 release)')
    })

    it('uses the plural for any other count', () => {
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class C', levelRank: 3, releaseCount: 2, unrankedLevels: [] }))
            .toBe('IEC-62304: Class C (2 releases)')
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class C', levelRank: 3, releaseCount: 0 }))
            .toBe('IEC-62304: Class C (0 releases)')
    })

    it('says when the top level comes only from carried rows', () => {
        expect(summaryLine({ schemeKey: 'ISO-26262', level: 'ASIL D', releaseCount: 1, fromCarriedOnly: true, unrankedLevels: [] }))
            .toBe('ISO-26262: ASIL D (1 release) - carried from a previous package version')
    })

    it('lists levels that cannot be ranked beside the ranked one', () => {
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 3, unrankedLevels: ['Class X', 'custom'] }))
            .toBe('IEC-62304: Class B (3 releases); also cannot be ranked: Class X, custom')
    })

    it('puts the carried note before the unranked levels', () => {
        expect(summaryLine({ schemeKey: 'IEC-62304', level: 'Class B', releaseCount: 1, fromCarriedOnly: true, unrankedLevels: ['Y'] }))
            .toBe('IEC-62304: Class B (1 release) - carried from a previous package version; also cannot be ranked: Y')
    })

    it('says "cannot be ranked" when no level is ranked', () => {
        expect(summaryLine({ schemeKey: 'acme-internal', level: null, levelRank: null, releaseCount: 0, unrankedLevels: ['Gold', 'Silver'] }))
            .toBe('acme-internal: cannot be ranked (Gold, Silver)')
    })
})

describe('emptySummaryText (v1)', () => {
    it('complete', () => {
        expect(emptySummaryText(true)).toBe('No safety integrity levels apply to this product release or its component releases.')
    })

    it('not complete', () => {
        expect(emptySummaryText(false)).toBe('No safety integrity levels are visible to you.')
    })
})

describe('banners (v1)', () => {
    const view = {
        hiddenReleaseCount: 2, hiddenLevelCount: 3, evaluatedReleaseCount: 200, constituentReleaseCount: 240,
        pendingInventoryReleaseCount: 1, notAnalysableInventoryReleaseCount: 2, productView: true
    }

    it('gives each reason its exact text', () => {
        const all = banners({ ...view, incompleteReasons: [...INCOMPLETE_REASONS] })
        expect(all.map(b => b.text)).toEqual([
            '2 component release(s) are not visible to you; 3 level(s) on them are not shown. The most stringent level of'
                + ' this product may be higher than shown.',
            'Only 200 of 240 releases were evaluated. The most stringent level of this product may be higher than shown.',
            'The SBOM of 1 release(s) is still being processed; levels for packages not yet indexed are missing.',
            'The SBOM of 2 release(s) includes a BOM document that could not be analysed; levels for packages listed only in'
                + ' such a document are not shown. The most stringent level of this product may be higher than shown.',
            'Some releases have more levels than can be listed; the rows and the summary may be incomplete.'
        ])
    })

    it('shows only the listed reasons, in enum order', () => {
        expect(banners({ ...view, incompleteReasons: ['READ_CAP', 'HIDDEN_RELEASES'] }).map(b => b.reason))
            .toEqual(['HIDDEN_RELEASES', 'READ_CAP'])
    })

    it('shows none for a complete view or no view', () => {
        expect(banners({ ...view, incompleteReasons: [] })).toEqual([])
        expect(banners(null)).toEqual([])
    })
})

describe('INVENTORY_NOT_ANALYSABLE banner and shownBanners (w1, w2)', () => {
    const view = { notAnalysableInventoryReleaseCount: 2, pendingInventoryReleaseCount: 1, productView: true }
    const NOT_ANALYSABLE = 'INVENTORY_NOT_ANALYSABLE'

    it('gives a non-product view the non-product text', () => {
        const b = banners({ ...view, productView: false, incompleteReasons: [NOT_ANALYSABLE] })
        expect(b).toEqual([{ reason: NOT_ANALYSABLE, text: 'The SBOM of this release includes a BOM document that could'
            + ' not be analysed; levels for packages listed only in it are not shown. The most stringent level of this'
            + ' release may be higher than shown.' }])
    })

    it('lists the reason between INVENTORY_PENDING and READ_CAP', () => {
        expect(INCOMPLETE_REASONS).toEqual(['HIDDEN_RELEASES', 'CONSTITUENT_CAP', 'INVENTORY_PENDING', NOT_ANALYSABLE, 'READ_CAP'])
        const listed = ['READ_CAP', NOT_ANALYSABLE, 'INVENTORY_PENDING']
        expect(banners({ ...view, incompleteReasons: listed }).map(b => b.reason))
            .toEqual(['INVENTORY_PENDING', NOT_ANALYSABLE, 'READ_CAP'])
    })

    it('shownBanners returns every listed banner in a product view', () => {
        const listed = ['READ_CAP', NOT_ANALYSABLE, 'INVENTORY_PENDING']
        expect(shownBanners({ ...view, incompleteReasons: listed }).map(b => b.reason))
            .toEqual(['INVENTORY_PENDING', NOT_ANALYSABLE, 'READ_CAP'])
    })

    it('shownBanners returns only the not-analysable banner in a non-product view', () => {
        const b = shownBanners({ ...view, productView: false, incompleteReasons: ['READ_CAP', 'INVENTORY_PENDING', NOT_ANALYSABLE] })
        expect(b.map(x => x.reason)).toEqual([NOT_ANALYSABLE])
    })

    it('shownBanners returns none when a non-product view lists none of it, and for no view', () => {
        expect(shownBanners({ ...view, productView: false, incompleteReasons: ['READ_CAP', 'INVENTORY_PENDING'] })).toEqual([])
        expect(shownBanners(null)).toEqual([])
        expect(shownBanners(undefined)).toEqual([])
    })
})

describe('showingText, releaseCellText (v1)', () => {
    it('says how many rows were received when the server holds more', () => {
        expect(showingText(2, 5)).toBe('Showing the first 2 of 5 rows.')
        expect(showingText(5, 5)).toBeNull()
        expect(showingText(0, null)).toBeNull()
    })

    it('names the viewed release "This release" and others by component name and version', () => {
        expect(releaseCellText({ appliesToRelease: 'p1' }, 'p1')).toBe('This release')
        expect(releaseCellText({ appliesToRelease: 'c1', appliesToComponentName: 'pump-fw', appliesToReleaseVersion: '1.2.0' }, 'p1'))
            .toBe('pump-fw 1.2.0')
    })
})

describe('withheld source cells (v2)', () => {
    it('"Applies via" text for a redacted row', () => {
        expect(REDACTED_SOURCE_TEXT).toBe('uploaded on a release not visible to you')
    })

    it('"Accepted": a redacted manual accept names no reviewer', () => {
        expect(REDACTED_REVIEWER_TEXT).toBe('reviewer (not visible to you)')
        expect(acceptedWho({ acceptedVia: 'MANUAL', sourceRedacted: true, acceptedByName: null })).toBe('reviewer (not visible to you)')
        expect(acceptedWho({ acceptedVia: 'AUTO_SELF', sourceRedacted: true })).toBe('auto')
    })

    it('"Accepted": a non-redacted row keeps today\'s text', () => {
        expect(acceptedWho({ acceptedVia: 'MANUAL', sourceRedacted: false, acceptedByName: 'Ann' })).toBe('Ann')
        expect(acceptedWho({ acceptedVia: 'MANUAL', sourceRedacted: false })).toBe('reviewer')
        expect(acceptedWho({ acceptedVia: 'AUTO_VENDOR' })).toBe('auto')
    })

    it('"Accepted" tooltip: no comment on a redacted row, the comment otherwise', () => {
        const r = { gateRule: 'DOWNGRADE', acceptComment: 'checked', statusReason: null }
        expect(acceptedDetail({ ...r, sourceRedacted: true })).toBe('Lower than the current level')
        expect(acceptedDetail({ ...r, sourceRedacted: false })).toBe('Lower than the current level - checked')
    })

    it('"Issuer" tooltip of an elevated level', () => {
        expect(issuerOverrideTooltip({ issuerClassDerived: 'THIRD_PARTY', sourceRedacted: true }))
            .toBe('Raised from Third party by an override (not visible to you)')
        expect(issuerOverrideTooltip({ issuerClassDerived: 'THIRD_PARTY', sourceRedacted: false, overrideActorName: 'Bo' }))
            .toBe('Raised from Third party by Bo')
        expect(issuerOverrideTooltip({ issuerClassDerived: 'THIRD_PARTY', sourceRedacted: false }))
            .toBe('Raised from Third party by an override')
    })
})

describe('distinctActiveLevels and rowKey (v6)', () => {
    const purl = 'pkg:generic/acme/pump@1.1.0'
    const rec = (over: any) => ({ recordStatus: 'ACTIVE', componentPurl: purl, schemeKey: 'IEC-62304', ...over })

    it('one record listed under two constituents is one level for each', () => {
        const rows = [rec({ uuid: 'org-b', appliesToRelease: 'c1' }), rec({ uuid: 'org-b', appliesToRelease: 'a2' })]
        expect(distinctActiveLevels(rows, rows[0])).toBe(1)
        expect(distinctActiveLevels(rows, rows[1])).toBe(1)
    })

    it('two records under one constituent are two levels, counted per constituent', () => {
        const rows = [
            rec({ uuid: 'c', appliesToRelease: 'c1' }), rec({ uuid: 'a', appliesToRelease: 'c1' }),
            rec({ uuid: 'c', appliesToRelease: 'c2' }), rec({ uuid: 'a', appliesToRelease: 'c2' })
        ]
        expect(distinctActiveLevels(rows, rows[0])).toBe(2)
        expect(distinctActiveLevels(rows, rows[2])).toBe(2)
        expect(distinctActiveLevels(rows.slice(0, 3), rows[2])).toBe(1)
    })

    it('ignores carried and SUPERSEDED rows, and rows of another purl or scheme', () => {
        const rows = [
            rec({ uuid: 'r1', appliesToRelease: 'c1' }),
            rec({ uuid: 'r2', appliesToRelease: 'c1', carried: true }),
            rec({ uuid: 'r3', appliesToRelease: 'c1', recordStatus: 'SUPERSEDED' }),
            rec({ uuid: 'r4', appliesToRelease: 'c1', componentPurl: 'pkg:generic/acme/other@1' }),
            rec({ uuid: 'r5', appliesToRelease: 'c1', schemeKey: 'ISO-26262' })
        ]
        expect(distinctActiveLevels(rows, rows[0])).toBe(1)
    })

    it('row key names the constituent, the record and the purl it is shown for', () => {
        expect(rowKey({ appliesToRelease: 'c1', uuid: 'r1', shownForPurl: purl })).toBe(`c1|r1|${purl}`)
        expect(rowKey({ appliesToRelease: 'c1', uuid: 'r1' })).not.toBe(rowKey({ appliesToRelease: 'a2', uuid: 'r1' }))
    })
})

describe('SAFE-37 rulesSentences, purlNameVersion, columnsScrollX', () => {
    const SOURCES = 'Levels come from SAFETY_CONTEXT (CycloneDX 2.0) artifacts uploaded to this release, or to other'
        + ' releases of the same component, branch or organization, for packages this release contains.'
    const PRODUCT = 'This is a product release. The table lists the levels that apply to this release and to each'
        + ' component release it contains, resolved the way each component release\'s own Safety Context tab resolves'
        + ' them; each row names the release it applies to.'
    const OVERRIDE = 'A level set for this release overrides one set more broadly; the row names the level it overrides.'
    const CARRIED = 'A package version without a level shows the level of its previous version, marked carried, until'
        + ' one is declared.'
    const STRINGENT = 'Where assets declare different levels for one component and scheme, the most stringent is marked.'
    const OTHER = 'A level set for this release overrides one set more broadly; the row names the level it overrides.'
        + ' A package version without a level shows the level of its previous version, marked carried, until one is'
        + ' declared. Where assets declare different levels for one component and scheme, the most stringent is marked.'

    it('t2 rulesSentences keeps the old header sentences, one each, product sentence first on a product view', () => {
        expect(rulesSentences(false)).toEqual([SOURCES, OVERRIDE, CARRIED, STRINGENT])
        expect(rulesSentences(true)).toEqual([PRODUCT, OVERRIDE, CARRIED, STRINGENT])
        expect(rulesSentences(false).join(' ')).toBe(SOURCES + ' ' + OTHER)
        expect(rulesSentences(true).join(' ')).toBe(PRODUCT + ' ' + OTHER)
        expect('headerText' in view).toBe(false)
    })

    it('t1 purlNameVersion parses name and version', () => {
        const cases: Array<[string | null | undefined, { name: string, version: string | null }]> = [
            ['pkg:generic/acme/acme-pump-firmware@1.1.0', { name: 'acme-pump-firmware', version: '1.1.0' }],
            ['pkg:generic/acme/pump@1.0.0?os=linux#sub', { name: 'pump', version: '1.0.0' }],
            ['pkg:npm/%40scope/pkg@2.0.0', { name: 'pkg', version: '2.0.0' }],
            ['pkg:generic/acme/a%20b@1%2B2', { name: 'a b', version: '1+2' }],
            ['pkg:generic/acme/x%E0%A4%A@1', { name: 'x%E0%A4%A', version: '1' }],
            ['pkg:generic/acme/pump', { name: 'pump', version: null }],
            ['pkg:generic/acme/pump@', { name: 'pump', version: null }],
            ['@1.0.0', { name: '', version: '1.0.0' }],
            [null, { name: '', version: null }],
            ['', { name: '', version: null }]
        ]
        for (const [purl, expected] of cases) expect(purlNameVersion(purl)).toEqual(expected)
    })

    it('t8 columnsScrollX sums the widths, a selection column counts 40 unless it has a width', () => {
        expect(columnsScrollX([{ type: 'selection' }, { width: 100 }, { width: 50 }])).toBe(190)
        expect(columnsScrollX([{ type: 'selection', width: 60 }, { width: 10 }])).toBe(70)
        expect(columnsScrollX([{ width: 100 }, {}, { width: 0 }, { width: NaN }])).toBe(100)
        expect(columnsScrollX([])).toBe(0)
    })
})

// The count line, the live-view note and the unranked-scheme wording of the Safety tab.
describe('undeclaredCountText (v1)', () => {
    const c = (m: any, n: any, over: any = {}) => view.undeclaredCountText({ inventoryComponentCount: m, undeclaredComponentCount: n, ...over })

    it('singular and plural forms', () => {
        expect(c(12, 4)).toBe('4 of 12 components declare no safety level of their own' + CARRIED)
        expect(c(12, 1)).toBe('1 of 12 components declares no safety level of its own' + CARRIED)
        expect(c(12, 0)).toBe('0 of 12 components declare no safety level of their own')
        expect(c(1, 1)).toBe('1 of 1 component declares no safety level of its own' + CARRIED)
        expect(c(1, 0)).toBe('0 of 1 component declare no safety level of their own')
    })

    it('no line for 0 of 0, null counts or absent fields', () => {
        expect(c(0, 0)).toBeNull()
        expect(c(12, null)).toBeNull()
        expect(c(null, 4)).toBeNull()
        expect(view.undeclaredCountText({})).toBeNull()
        expect(view.undeclaredCountText(null)).toBeNull()
        expect(view.undeclaredCountText(undefined)).toBeNull()
    })

    it('adds the fixed qualifier only when INVENTORY_NOT_ANALYSABLE is listed', () => {
        const na = { incompleteReasons: ['INVENTORY_NOT_ANALYSABLE'] }
        expect(view.NOT_ANALYSABLE_COUNT_QUALIFIER)
            .toBe('packages listed only in a BOM document that could not be analysed are not counted')
        expect(c(12, 4, na)).toBe('4 of 12 components declare no safety level of their own' + CARRIED + '; packages listed only in a BOM document'
            + ' that could not be analysed are not counted')
        expect(c(1, 1, na)).toBe('1 of 1 component declares no safety level of its own' + CARRIED + '; packages listed only in a BOM document'
            + ' that could not be analysed are not counted')
        expect(c(12, 4, { incompleteReasons: ['HIDDEN_RELEASES', 'CONSTITUENT_CAP', 'INVENTORY_PENDING', 'READ_CAP'] }))
            .toBe('4 of 12 components declare no safety level of their own' + CARRIED)
        expect(c(0, 0, na)).toBeNull()
        expect(c(null, null, na)).toBeNull()
    })
})

describe('liveViewText (v2)', () => {
    // FDAW-228: a Final FDA premarket package keeps the view of its build
    const FALLBACK = 'Live view, recomputed on every read, not a snapshot: levels accepted after this release was created'
        + ' are included. A Final FDA premarket package keeps the view of its build in the file ending safety-view.json under internal/.'

    it('names the creation instant in UTC, to the minute', () => {
        expect(view.liveViewText('2026-12-21T08:49:08.123Z')).toBe('Live view, recomputed on every read, not a snapshot: levels'
            + ' accepted after this release was created (2026-12-21 08:49 UTC) are included. A Final FDA premarket package keeps'
            + ' the view of its build in the file ending safety-view.json under internal/.')
        expect(view.liveViewText(null)).not.toContain('internal/safety-view.json') // FDAW-486
        expect(view.liveViewText('2026-03-04T23:30:00-05:00')).toContain(' was created (2026-03-05 04:30 UTC) are included.')
    })

    it('falls back to a fixed text when the instant is absent or does not parse', () => {
        expect(view.liveViewText(null)).toBe(FALLBACK)
        expect(view.liveViewText(undefined)).toBe(FALLBACK)
        expect(view.liveViewText('')).toBe(FALLBACK)
        expect(view.liveViewText('not a date')).toBe(FALLBACK)
    })
})

describe('summaryLine of a custom scheme (v3)', () => {
    it('says "unranked scheme" with the labels, or alone without them', () => {
        expect(view.UNRANKED_SCHEME_TEXT).toBe('unranked scheme')
        expect(summaryLine({ schemeKey: 'CUSTOM:acme', level: null, levelRank: null, releaseCount: 0, unrankedLevels: ['Gold', 'Silver'] }))
            .toBe('CUSTOM:acme: unranked scheme (Gold, Silver)')
        expect(summaryLine({ schemeKey: 'CUSTOM:acme', level: null, levelRank: null, releaseCount: 0, unrankedLevels: [] }))
            .toBe('CUSTOM:acme: unranked scheme')
    })

    it('leaves a ranked custom-scheme line and a predefined scheme with no ranked level as they were', () => {
        expect(summaryLine({ schemeKey: 'acme-internal', level: null, levelRank: null, releaseCount: 0, unrankedLevels: ['Gold'] }))
            .toBe('acme-internal: cannot be ranked (Gold)')
        expect(summaryLine({ schemeKey: 'CUSTOM:acme', level: 'Gold', releaseCount: 1, unrankedLevels: [] }))
            .toBe('CUSTOM:acme: Gold (1 release)')
    })
})

describe('issuer labels and count wording (REQ-9806, REQ-9807, REQ-9813)', () => {
    it('issuerClassLabel maps the three classes and keeps an unknown value', () => {
        expect(Object.keys(view.ISSUER_CLASS_LABELS)).toEqual(['SELF', 'VENDOR', 'THIRD_PARTY'])
        expect(['SELF', 'VENDOR', 'THIRD_PARTY'].map(view.issuerClassLabel)).toEqual(['Self', 'Vendor', 'Third party'])
        for (const v of ['MANUFACTURER', 'toString']) expect(view.issuerClassLabel(v)).toBe(v)
        for (const v of [null, undefined]) expect(view.issuerClassLabel(v)).toBe('')
    })

    it('the count line says whose levels and what is not counted', () => {
        const line = (over: any) => view.undeclaredCountText({ inventoryComponentCount: 3, undeclaredComponentCount: 2,
            selfComponentCount: 1, selfUndeclaredComponentCount: 1, productView: false, ...over })
        expect(line({})).toBe('2 of 3 components declare no safety level of their own (incl. this release); levels carried from a'
            + ' previous package version are not counted')
        expect(line({ undeclaredComponentCount: 0, incompleteReasons: ['INVENTORY_NOT_ANALYSABLE'] }))
            .toBe('0 of 3 components declare no safety level of their own; ' + view.NOT_ANALYSABLE_COUNT_QUALIFIER)
    })

    it('no new text holds a banned word', () => {
        const banned = /\b(approved|signed|certified|critical|authorized)\b|safety[ -]relevant/i
        for (const t of [view.CARRIED_COUNT_QUALIFIER, view.liveViewText(null), view.liveViewText('2026-12-21T08:49:08Z'),
            view.CANNOT_BE_RANKED_TEXT, view.ALSO_CANNOT_BE_RANKED_TEXT, ...Object.values(view.ISSUER_CLASS_LABELS)]) {
            expect(t).not.toMatch(banned)
        }
    })
})
