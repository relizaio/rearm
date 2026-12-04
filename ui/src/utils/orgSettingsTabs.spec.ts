import { describe, expect, it } from 'vitest'
import { LABELING_TEXT_ANCHOR_ID, PROGRAMMATIC_SUBTABS, PROGRAMMATIC_TAB, SUBMISSION_TEXTS_HASH, adminSubTabRequested, resolveOrgSettingsTab } from './orgSettingsTabs'

// API Key Groups moved under Programmatic Access, as Free Form Keys did before it: an old link lands on the sub-tab.
describe('the Organization Settings tab a link lands on', () => {
    it('sends ?tab=apiKeyGroups to Programmatic Access with API Key Groups selected', () => {
        expect(resolveOrgSettingsTab('apiKeyGroups')).toEqual({ tab: 'programmaticAccess', programmaticSubTab: 'apiKeyGroups' })
    })

    it('still sends ?tab=freeFormKeys to Programmatic Access with Free Form Keys selected', () => {
        expect(resolveOrgSettingsTab('freeFormKeys')).toEqual({ tab: PROGRAMMATIC_TAB, programmaticSubTab: 'freeFormKeys' })
    })

    it('leaves every other tab, Programmatic Access itself included, as asked and its sub-tab alone', () => {
        for (const t of ['programmaticAccess', 'integrations', 'users', 'userGroups', 'teams', 'adminSettings', 'userKeys', '']) {
            expect(resolveOrgSettingsTab(t), t).toEqual({ tab: t, programmaticSubTab: null })
        }
    })

    it('lists API Key Groups right after Free Form Keys', () => {
        expect([...PROGRAMMATIC_SUBTABS]).toEqual(['freeFormKeys', 'apiKeyGroups', 'userKeys', 'scopedKeys', 'federatedIdentities', 'externalKeys', 'customers'])
    })
})

// FDAW-174 T-8: the submission and labeling texts moved from General to Regulatory; an old link asks for Regulatory.
describe('an old General link to the submission and labeling texts (FDAW-174 T-8)', () => {
    it('general with the texts anchor asks for regulatory', () => {
        expect(SUBMISSION_TEXTS_HASH).toBe('#submission-labeling-text')
        // FDAW-240 U-2: the heading's id is one constant, and the hash is built from it
        expect(LABELING_TEXT_ANCHOR_ID).toBe('submission-labeling-text')
        expect(SUBMISSION_TEXTS_HASH).toBe('#' + LABELING_TEXT_ANCHOR_ID)
        expect(adminSubTabRequested('general', '#submission-labeling-text')).toBe('regulatory')
    })
    it('general without that anchor stays general', () => {
        expect(adminSubTabRequested('general', '')).toBe('general')
        expect(adminSubTabRequested('general', undefined)).toBe('general')
        expect(adminSubTabRequested('general', null)).toBe('general')
        expect(adminSubTabRequested('general', '#other')).toBe('general')
    })
    it('another sub-tab, or none, is left as asked', () => {
        expect(adminSubTabRequested('tea', '#submission-labeling-text')).toBe('tea')
        expect(adminSubTabRequested(undefined, '#submission-labeling-text')).toBeUndefined()
        expect(adminSubTabRequested(null, '#submission-labeling-text')).toBeNull()
    })
})
