import { describe, it, expect } from 'vitest'
import { renderAddendumCsv, addendumFileName } from './addendumCsv'
import { ADDENDUM_COLUMNS } from './addendumDocument'
import type { AddendumComponent, AddendumData } from './addendumData'

function comp (over: Partial<AddendumComponent> = {}): AddendumComponent {
    return {
        sbomComponentUuid: 'sc-1', name: 'log4j-core', group: 'org.apache', version: '2.14.1',
        purl: 'pkg:maven/org.apache/log4j-core@2.14.1', attestationState: 'ATTESTED',
        levelOfSupport: 'actively maintained', levelOfSupportEnum: 'ACTIVELY_MAINTAINED',
        endOfSupportDate: '2030-01-01',
        justification: null, assessedAt: '2026-09-01T00:00:00Z', source: null, bulk: false, ruleName: null, ruleVersion: null, endOfSupportUnknownCode: null, endOfSupportUnknownBulk: false,
        assertedByName: null, justifiedByName: null, ...over
    }
}

function data (over: Partial<AddendumData> = {}): AddendumData {
    return {
        releaseUuid: 'r-1', releaseVersion: '1.4.5', componentName: 'Pump', componentType: 'PRODUCT',
        deviceEos: '2030-06-30', deviceEol: '2033-01-01',
        narrative: 'org words', narrativeIsPerRelease: false, orgName: 'Acme',
        patchesMayCeaseStatement: null, riskTransferProcessRef: null, riskIncreasesNotice: null,
        totalComponents: 1, attestedComponents: 1, unassessedComponents: 0,
        components: [comp()], generatedAt: '2026-09-07T12:00:00Z', ...over
    }
}

describe('renderAddendumCsv', () => {
    it('emits the header block, the column row, then one row per component', () => {
        const csv = renderAddendumCsv(data({ components: [comp(), comp({ name: 'other' })] }))
        // slice(1) drops the UTF-8 BOM, which is part of the document, not of the first cell
        const lines = csv.slice(1).split('\r\n')
        // padded to the table width, so a strict reader (pandas) can parse the whole file
        expect(lines[0]).toBe('FDA software support addendum' + ','.repeat(ADDENDUM_COLUMNS.length - 1))
        expect(lines).toContain(ADDENDUM_COLUMNS.join(','))
        const idx = lines.indexOf(ADDENDUM_COLUMNS.join(','))
        expect(lines.slice(idx + 1).filter(l => l.length).length).toBe(2)
    })

    // FDAW-78 row 18 (REQ-69): the header block lines the server's CSV writes, in order, no Release UUID row.
    it('writes the header block of the server, no Release UUID, the instant in words (FDAW-78 row 18)', () => {
        const csv = renderAddendumCsv(data({ generatedAt: '2026-10-20T08:15:30.123Z', orgName: 'Acme', componentName: 'Pump',
            releaseVersion: '1.2.0' }))
        const pad = (n: number) => ','.repeat(ADDENDUM_COLUMNS.length - n)
        const lines = csv.slice(1).split('\r\n')
        expect(lines.slice(0, 6)).toEqual([
            'FDA software support addendum' + pad(1),
            'Organization,Acme' + pad(2),
            'Device,Pump' + pad(2),
            'Release,1.2.0' + pad(2),
            'Generated,2026-10-20 08:15 UTC' + pad(2),
            ','.repeat(ADDENDUM_COLUMNS.length - 1),
        ])
        expect(csv).not.toContain('Release UUID')
        expect(csv).toContain(',attested,2026-09-01 00:00 UTC,')
    })

    // THE probe assertion, asserted here too so it does not depend on a browser: the number
    // of data rows must equal the total the header states.
    it('emits exactly totalComponents data rows', () => {
        const comps = Array.from({ length: 7 }, (_, i) => comp({ sbomComponentUuid: `sc-${i}` }))
        const csv = renderAddendumCsv(data({ components: comps, totalComponents: 7, attestedComponents: 7, unassessedComponents: 0 }))
        const lines = csv.split('\r\n')
        const idx = lines.indexOf(ADDENDUM_COLUMNS.join(','))
        expect(lines.slice(idx + 1).filter(l => l.length).length).toBe(7)
    })

    // The prose fields are up to 8,000 characters of operator free text. A quoting failure
    // here shifts every column on the row.
    // FDAW-154: the addendum prints no cover summary, so a labeling statement carries the hostile text
    it('escapes a header text containing commas, quotes and newlines', () => {
        const csv = renderAddendumCsv(data({ riskIncreasesNotice: 'We checked, then\nsaid "no date".' }))
        expect(csv).toContain('"We checked, then\nsaid ""no date""."')
    })

    it('neutralises a formula planted in a justification', () => {
        const csv = renderAddendumCsv(data({
            components: [comp({ levelOfSupport: null, justification: '=HYPERLINK("http://x","ok")' })]
        }))
        expect(csv).toContain("'=HYPERLINK")
    })

    it('renders an empty release as a header block and a column row only', () => {
        const csv = renderAddendumCsv(data({ components: [], totalComponents: 0, attestedComponents: 0, unassessedComponents: 0 }))
        const lines = csv.split('\r\n')
        const idx = lines.indexOf(ADDENDUM_COLUMNS.join(','))
        expect(idx).toBeGreaterThan(-1)
        expect(lines.slice(idx + 1).filter(l => l.length).length).toBe(0)
    })
})

describe('renderAddendumCsv: the displayed version (FDAW-74 row 20 b)', () => {
    const lines = (d: AddendumData) => renderAddendumCsv(d).slice(1).split('\r\n')
    it('writes the row once, the formula guard on a leading =, and the server line for SP', () => {
        const l = lines(data({ displayedVersion: 'GV-2.4.1 (Build 118)' }))
        expect(l.filter(x => x === 'Displayed version,GV-2.4.1 (Build 118),,,,,,,,')).toHaveLength(1)
        expect(lines(data({ displayedVersion: '=1+1' }))).toContain("Displayed version,'=1+1,,,,,,,,")
        expect(lines(data({ displayedVersion: 'R&D <b>"5"</b> =1+1, \'x\'; \u00fc' })))
            .toContain('Displayed version,"R&D <b>""5""</b> =1+1, \'x\'; \u00fc",,,,,,,,')
        expect(renderAddendumCsv(data())).not.toContain('Displayed version')
    })
})

describe('addendumFileName', () => {
    it('identifies the release without the file being opened', () => {
        expect(addendumFileName(data())).toBe('fda-support-addendum-1.4.5.csv')
    })

    it('falls back to the uuid and strips anything path-unsafe', () => {
        expect(addendumFileName(data({ releaseVersion: null }))).toBe('fda-support-addendum-r-1.csv')
        expect(addendumFileName(data({ releaseVersion: 'feature/x y' }))).toBe('fda-support-addendum-feature-x-y.csv')
    })
})
