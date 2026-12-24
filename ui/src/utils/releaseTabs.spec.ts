// @vitest-environment happy-dom
//
// SAFE-74 t1-t4: the release page's BOM sub-tab names, the ?tab=vex / ?tab=safety mapping and the sub-tab default.
import { describe, expect, it } from 'vitest'
import { BOM_COMPONENTS_TAB, BomSubTab, bomSubTabFromQuery, defaultBomSubTab } from './releaseTabs'

const routed = (query?: Record<string, any>) => ({ name: 'ReleaseView', query })

describe('bomSubTabFromQuery', () => {
    it('t1: maps tab=vex and tab=safety on the routed page', () => {
        expect(bomSubTabFromQuery(routed({ tab: 'vex' }))).toBe(BomSubTab.VEX)
        expect(bomSubTabFromQuery(routed({ tab: 'safety' }))).toBe(BomSubTab.SAFETY)
    })

    it('t2: gives null for any other value, an array, an empty or missing value, and no query', () => {
        for (const tab of ['regulatory', 'components', 'bomComponents', 'VEX', ['vex'], '']) {
            expect(bomSubTabFromQuery(routed({ tab })), JSON.stringify(tab)).toBeNull()
        }
        expect(bomSubTabFromQuery(routed({}))).toBeNull()
        expect(bomSubTabFromQuery(routed(undefined))).toBeNull()
        expect(bomSubTabFromQuery(routed({ tab: 'constructor' }))).toBeNull()
        expect(bomSubTabFromQuery(null)).toBeNull()
    })

    it('t3: gives null in an embedded release view and on another route', () => {
        expect(bomSubTabFromQuery(routed({ tab: 'safety' }), 'r1')).toBeNull()
        expect(bomSubTabFromQuery({ name: 'VulnerabilityAnalysis', query: { tab: 'safety' } })).toBeNull()
    })
})

describe('the sub-tab names and default', () => {
    it('t4: HBOM for a hardware release, else SBOM; the enum values are the pane names', () => {
        expect(defaultBomSubTab(true)).toBe('hbomSub')
        expect(defaultBomSubTab(false)).toBe('sbomSub')
        expect(Object.values(BomSubTab)).toEqual(['sbomSub', 'hbomSub', 'vexSub', 'safetySub'])
        expect(BOM_COMPONENTS_TAB).toBe('bomComponents')
    })
})
