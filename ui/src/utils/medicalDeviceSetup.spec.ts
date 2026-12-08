// FDAW-18 (B5), architecture 4 row 17: the Medical device tab's answers, its one input and the lines it
// renders from the server's steps and status.
import { describe, expect, it, vi } from 'vitest'
import {
    COMPONENT_DEVICE_HINT, COMPONENT_FDA_PREMARKET_HINT, DEVICE_FIELD_HELP,
    EMPTY_DEVICE_PROFILE, ISSUING_AGENCY_HELP, ISSUING_AGENCY_OPTIONS, MEDICAL_DEVICE_SAVED, MEDICAL_DEVICE_SETUP_LINK_TEXT, QUESTION_FDA_PREMARKET,
    QUESTION_TRACKED_821, SUBMISSIONS_ADMIN_DOES_THIS, SUBMISSIONS_NOT_SET_UP_CELL_LINK, SUBMISSIONS_NOT_SET_UP_TAIL,
    answersFromDeviceClass, completeSetupOffered, deviceClassFromAnswers, deviceProfileDiffers, deviceProfileFormOf,
    deviceStepWritten, fdaCustomizedLine, fdaDefaultsLine, fdaPremarketBaseline, fdaStillOnLine, isCustomized,
    loadMedicalDeviceSetupStatus, medicalDeviceSetupInput, questionIsMedical, setupStatusLines, setupStepLines,
    DEVICE_SETUP_INTRO, SBOM_PROFILES_LINK_TEXT,
    submissionsNotSetUpCell, submissionsNotSetUpLead, type MedicalDeviceSetupDraft
} from './medicalDeviceSetup'
import { withExpectedRevision } from './componentRevision'

const STORED_PROFILE = { issuingAgency: 'GS1', udiBearing: true, gudidDefaults: { brandName: 'Acme', companyName: null, gmdnCode: null } }

function draft (over: Partial<MedicalDeviceSetupDraft> = {}): MedicalDeviceSetupDraft {
    const profile = deviceProfileFormOf(STORED_PROFILE)
    return {
        deviceClass: 'MEDICAL_UNTRACKED', deviceClassBaseline: 'MEDICAL_UNTRACKED',
        window: { eos: '2031-01-31', eol: null }, windowBaseline: { eos: '2031-01-31', eol: null },
        profile: { ...profile }, profileBaseline: { ...profile },
        fdaShown: true, fdaPremarket: 'ENABLED', productPackage: null, orgPackageProfile: 'default',
        ...over
    }
}

describe('question 1 and the device class', () => {
    it('maps the two answers to the class and back', () => {
        expect(deviceClassFromAnswers(false, false)).toBe('NONE')
        expect(deviceClassFromAnswers(false, true)).toBe('NONE')
        expect(deviceClassFromAnswers(true, false)).toBe('MEDICAL_UNTRACKED')
        expect(deviceClassFromAnswers(true, true)).toBe('MEDICAL_TRACKED')
        for (const c of ['NONE', 'MEDICAL_UNTRACKED', 'MEDICAL_TRACKED']) {
            const a = answersFromDeviceClass(c)
            expect(deviceClassFromAnswers(a.isDevice, a.tracked), c).toBe(c)
        }
        expect(answersFromDeviceClass(null)).toEqual({ isDevice: false, tracked: false })
    })
})

describe('medicalDeviceSetupInput', () => {
    it('sends the class, no profile when no UDI field changed, and no window part when the dates did not change', () => {
        expect(medicalDeviceSetupInput(draft())).toEqual({ deviceClass: 'MEDICAL_UNTRACKED', medicalProfile: null,
            fdaPremarket: 'ENABLED', sbomRecipe: null })
    })

    it('sends the window part by deviceSaveInput rules: new dates, or the clear flag on blanked dates', () => {
        expect(medicalDeviceSetupInput(draft({ window: { eos: '2032-01-31', eol: '2030-01-01' } })).deviceSupportWindow)
            .toEqual({ eos: '2032-01-31', eol: '2030-01-01' })
        const cleared = medicalDeviceSetupInput(draft({ window: { eos: null, eol: null } }))
        expect(cleared.clearDeviceSupportWindow).toBe(true)
        expect(cleared).not.toHaveProperty('deviceSupportWindow')
    })

    it('under NONE: the class alone, no window part, no profile, no FDA answer (F-8)', () => {
        const none = medicalDeviceSetupInput(draft({ deviceClass: 'NONE', window: { eos: '2040-01-01', eol: null },
            profile: { ...EMPTY_DEVICE_PROFILE, brandName: 'x' } }))
        expect(none).toEqual({ deviceClass: 'NONE', medicalProfile: null, fdaPremarket: null, sbomRecipe: null })
    })

    it('sends the whole profile when one UDI field changed (F-6)', () => {
        const d = draft()
        d.profile.issuingAgency = 'HIBCC'
        expect(medicalDeviceSetupInput(d).medicalProfile).toEqual({ issuingAgency: 'HIBCC', udiBearing: true,
            gudidDefaults: { brandName: 'Acme', companyName: null, gmdnCode: null } })
        const g = draft()
        g.profile.gmdnCode = ' 12345 '
        expect(medicalDeviceSetupInput(g).medicalProfile).toEqual({ issuingAgency: 'GS1', udiBearing: true,
            gudidDefaults: { brandName: 'Acme', companyName: null, gmdnCode: '12345' } })
        const blank = draft({ profile: { ...EMPTY_DEVICE_PROFILE }, profileBaseline: { ...EMPTY_DEVICE_PROFILE, udiBearing: true } })
        expect(medicalDeviceSetupInput(blank).medicalProfile).toEqual({ issuingAgency: null, udiBearing: false, gudidDefaults: null })
    })

    it('sends no FDA answer when the FDA half is hidden, and the answer when shown', () => {
        expect(medicalDeviceSetupInput(draft({ fdaShown: false })).fdaPremarket).toBeNull()
        expect(medicalDeviceSetupInput(draft({ fdaPremarket: 'DISABLED' })).fdaPremarket).toBe('DISABLED')
    })

    it('names the profile only for a Customized row', () => {
        const custom = { mode: 'OVERRIDE', state: 'ENABLED', sbomProfile: 'mine', parts: [] }
        expect(medicalDeviceSetupInput(draft({ productPackage: custom })).sbomRecipe).toBe('mine')
        const defaults = { mode: 'OVERRIDE', state: 'ENABLED', sbomProfile: 'default', parts: [] }
        expect(medicalDeviceSetupInput(draft({ productPackage: defaults })).sbomRecipe).toBeNull()
        expect(medicalDeviceSetupInput(draft({ productPackage: custom, fdaShown: false })).sbomRecipe).toBeNull()
    })

    // FDAW-264 T-13: the save sends sbomRecipe, never the old fdaSbomProfile
    it('sends no fdaSbomProfile key, customised or not', () => {
        const custom = { mode: 'OVERRIDE', state: 'ENABLED', sbomProfile: 'mine', parts: [] }
        const customised = medicalDeviceSetupInput(draft({ productPackage: custom }))
        expect('fdaSbomProfile' in customised).toBe(false)
        expect(customised.sbomRecipe).toBe('mine')
        const byDefault = medicalDeviceSetupInput(draft())
        expect('fdaSbomProfile' in byDefault).toBe(false)
        expect(byDefault.sbomRecipe).toBeNull()
    })

    it('carries the expected revision through withExpectedRevision', () => {
        expect(withExpectedRevision(medicalDeviceSetupInput(draft()), 7)).toEqual({ deviceClass: 'MEDICAL_UNTRACKED',
            medicalProfile: null, fdaPremarket: 'ENABLED', sbomRecipe: null, expectedRevision: 7 })
    })
})

describe('the UDI form', () => {
    it('reads a stored profile, a null one as empty, and tells a change from none', () => {
        expect(deviceProfileFormOf(STORED_PROFILE)).toEqual({ issuingAgency: 'GS1', udiBearing: true, brandName: 'Acme',
            companyName: '', gmdnCode: '' })
        expect(deviceProfileFormOf(null)).toEqual(EMPTY_DEVICE_PROFILE)
        const a = deviceProfileFormOf(STORED_PROFILE)
        expect(deviceProfileDiffers(a, { ...a })).toBe(false)
        for (const k of Object.keys(a) as (keyof typeof a)[]) {
            const b: any = { ...a }
            b[k] = typeof b[k] === 'boolean' ? !b[k] : 'other'
            expect(deviceProfileDiffers(b, a), k).toBe(true)
        }
    })
})

describe('question 2, the defaults line and Complete setup', () => {
    it('isCustomized (F-2): another name or parts, never default or the organization name with no parts', () => {
        expect(isCustomized(null, 'fda')).toBe(false)
        expect(isCustomized({ sbomProfile: 'default', parts: [] }, 'fda')).toBe(false)
        expect(isCustomized({ sbomProfile: 'fda', parts: null }, 'fda')).toBe(false)
        expect(isCustomized({ sbomProfile: 'custom', parts: [] }, 'fda')).toBe(true)
        expect(isCustomized({ sbomProfile: 'fda', parts: [{ part: 'VEX' }] }, 'fda')).toBe(true)
        expect(isCustomized({ mode: 'FOLLOW_PERSPECTIVE', sbomProfile: null }, 'fda')).toBe(false)
    })

    it('fdaPremarketBaseline (F-1): the row state, Yes when there is no row', () => {
        expect(fdaPremarketBaseline({ productPackage: null })).toBe('ENABLED')
        expect(fdaPremarketBaseline(null)).toBe('ENABLED')
        expect(fdaPremarketBaseline({ productPackage: { mode: 'OVERRIDE', state: 'DISABLED' } })).toBe('DISABLED')
        expect(fdaPremarketBaseline({ productPackage: { mode: 'OVERRIDE', state: 'ENABLED' } })).toBe('ENABLED')
        expect(fdaPremarketBaseline({ productPackage: { mode: 'FOLLOW_PERSPECTIVE' }, productState: 'ENABLED' })).toBe('ENABLED')
    })

    it('completeSetupOffered: only a non-empty pendingForCaller with both questions yes', () => {
        const pending = { pending: ['ORG_SUPPORT_EXPORT'], pendingForCaller: ['PRODUCT_PACKAGE_SETTINGS'] }
        expect(completeSetupOffered(pending, { isDevice: true, fdaPremarket: 'ENABLED' })).toBe(true)
        expect(completeSetupOffered(pending, { isDevice: false, fdaPremarket: 'ENABLED' })).toBe(false)
        expect(completeSetupOffered(pending, { isDevice: true, fdaPremarket: 'DISABLED' })).toBe(false)
        // pending alone (another caller's steps) offers nothing (F-10)
        expect(completeSetupOffered({ pending: ['ORG_SUPPORT_EXPORT'], pendingForCaller: [] },
            { isDevice: true, fdaPremarket: 'ENABLED' })).toBe(false)
        expect(completeSetupOffered(null, { isDevice: true, fdaPremarket: 'ENABLED' })).toBe(false)
    })
})

describe('the save result', () => {
    const result = (device: string) => ({ steps: [
        { step: 'ORG_SUPPORT_EXPORT', outcome: 'NOT_AUTHORIZED', text: 'org sentence' },
        { step: 'ORG_PACKAGE_SETTINGS', outcome: 'NOT_AUTHORIZED', text: 'org sentence' },
        { step: 'PRODUCT_PACKAGE_SETTINGS', outcome: 'WRITTEN', text: 'written' },
        { step: 'DEVICE_ANSWERS', outcome: device, text: null }] })

    it('deviceStepWritten (F-4): true for WRITTEN, false for UNCHANGED or no steps', () => {
        expect(deviceStepWritten(result('WRITTEN'))).toBe(true)
        expect(deviceStepWritten(result('UNCHANGED'))).toBe(false)
        expect(deviceStepWritten(null)).toBe(false)
    })

    it('setupStepLines: one line per distinct NOT_AUTHORIZED sentence, none for the others (FDAW-78 X13)', () => {
        expect(setupStepLines(result('WRITTEN'))).toEqual([{ step: 'ORG_SUPPORT_EXPORT', text: 'org sentence' }])
        expect(setupStepLines({ steps: [
            { step: 'ORG_SUPPORT_EXPORT', outcome: 'NOT_AUTHORIZED', text: 'one' },
            { step: 'PRODUCT_PACKAGE_SETTINGS', outcome: 'NOT_AUTHORIZED', text: 'two' }] }))
            .toEqual([{ step: 'ORG_SUPPORT_EXPORT', text: 'one' }, { step: 'PRODUCT_PACKAGE_SETTINGS', text: 'two' }])
        expect(setupStepLines({ steps: [{ step: 'X', outcome: 'NOT_REQUESTED', text: null }] })).toEqual([])
        expect(setupStepLines(undefined)).toEqual([])
    })

    // FDAW-78 row 16 (REQ-68): each line says what is done, or what is still to do.
    it('setupStatusLines: the three organization steps, done or not, in words (FDAW-78 row 16)', () => {
        const notDone = setupStatusLines({ supportExport: 'DISABLED', recipeStatus: null, orgPackageProfile: null })
        expect(notDone.map(l => l.step)).toEqual(['ORG_SUPPORT_EXPORT', 'ORG_RECIPE', 'ORG_PACKAGE_SETTINGS'])
        expect(notDone.map(l => l.done)).toEqual([false, false, false])
        expect(notDone.map(l => l.todo)).toEqual([
            'include support information (level of support, end-of-support dates) in the SBOMs this organization exports',
            'add the FDA recipe for SBOMs (SBOM profile fda)',
            'point the organization\'s FDA premarket defaults at the FDA recipe'])
        const done = setupStatusLines({ supportExport: 'ENABLED', recipeStatus: 'INCLUDES_SUPPORT', orgPackageProfile: 'fda' })
        expect(done.map(l => l.done)).toEqual([true, true, true])
        expect(done.map(l => l.text)).toEqual([
            'Support information is included in the SBOMs this organization exports',
            'The FDA recipe for SBOMs is ready (SBOM profile fda)',
            'The organization\'s FDA premarket defaults use the FDA recipe'])
        const excludes = setupStatusLines({ recipeStatus: 'EXCLUDES_SUPPORT' })[1]
        expect(excludes.done).toBe(false)
        expect(excludes.todo).toBe('the FDA recipe for SBOMs (SBOM profile fda) leaves out support information')
        const custom = setupStatusLines({ orgPackageProfile: 'custom' })[2]
        expect(custom.done).toBe(true)
        expect(custom.text).toBe('The organization\'s FDA premarket defaults use the SBOM profile custom')
        expect(setupStatusLines({ orgPackageProfile: 'default' })[2].done).toBe(false)
        expect(setupStatusLines(null)).toEqual([])
    })
})

describe('the texts of 3.5 and 3.6', () => {
    it('reads byte for byte', () => {
        expect(questionIsMedical('Pump')).toBe('Is Pump a medical device?')
        expect(QUESTION_TRACKED_821).toBe('Subject to an FDA tracking order (21 CFR 821)')
        expect(QUESTION_FDA_PREMARKET).toBe('Prepare FDA premarket submissions (US)?')
        // FDAW-78 row 16: the FDA recipe by name (O-4), no settings words
        expect(fdaDefaultsLine('fda')).toBe('Using organization defaults (FDA recipe)')
        expect(fdaDefaultsLine('default')).toBe('Using organization defaults')
        expect(fdaDefaultsLine('')).toBe('Using organization defaults')
        expect(fdaDefaultsLine(null)).toBe('Using organization defaults')
        expect(fdaDefaultsLine('custom')).toBe('Using organization defaults (SBOM profile custom)')
        expect(fdaCustomizedLine('fda')).toBe('Customized for this product: FDA recipe')
        expect(fdaCustomizedLine('custom')).toBe('Customized for this product: SBOM profile custom')
        expect(DEVICE_SETUP_INTRO).toBe('Save completes the steps below that your role allows. The organization steps need an organization administrator.')
        expect(SBOM_PROFILES_LINK_TEXT).toBe('Organization Settings > Admin Settings > SBOM Profiles')
        expect(MEDICAL_DEVICE_SAVED).toBe('Medical device settings saved')
        expect(fdaStillOnLine('Pump')).toBe('FDA premarket submissions stay switched on for Pump: switch them off under Settings > Regulatory')
        expect(submissionsNotSetUpLead('Pump') + MEDICAL_DEVICE_SETUP_LINK_TEXT + SUBMISSIONS_NOT_SET_UP_TAIL)
            .toBe('No submission yet. Pump is not set up for FDA premarket submissions: set it up under Settings > Medical device (one save).')
        expect(submissionsNotSetUpCell('FDA premarket')).toBe('Not set up: FDA premarket is switched off for this product.')
        expect(SUBMISSIONS_NOT_SET_UP_CELL_LINK).toBe('Set it up under Settings > Medical device')
        expect(SUBMISSIONS_ADMIN_DOES_THIS).toBe('(the organization steps need an organization administrator)')
    })
})

describe('loadMedicalDeviceSetupStatus', () => {
    const drift = { graphQLErrors: [{ message: "Validation error (FieldUndefined@[medicalDeviceSetupStatus]) : Field 'medicalDeviceSetupStatus' in type 'Query' is undefined", extensions: { classification: 'ValidationError' } }] }

    it('answers the status from the full document', async () => {
        const status = { supportExport: 'ENABLED', pendingForCaller: [] }
        const client = { query: vi.fn(async () => ({ data: { component: { uuid: 'c1' }, medicalDeviceSetupStatus: status } })) }
        expect(await loadMedicalDeviceSetupStatus(client as any, 'c1')).toEqual({ supported: true, status })
        expect(client.query).toHaveBeenCalledTimes(1)
        expect((client.query.mock.calls[0] as any)[0].variables).toEqual({ componentUuid: 'c1' })
        expect((client.query.mock.calls[0] as any)[0].fetchPolicy).toBe('no-cache')
    })

    it('hides the FDA half on a backend without the field: the core document answers', async () => {
        const client = { query: vi.fn(async (o: any) => {
            if (o.query.loc.source.body.includes('medicalDeviceSetupStatus(component')) throw drift
            return { data: { component: { uuid: 'c1' } } }
        }) }
        expect(await loadMedicalDeviceSetupStatus(client as any, 'c1')).toEqual({ supported: false, status: null })
        expect(client.query).toHaveBeenCalledTimes(2)
    })

    it('throws a real failure', async () => {
        const boom = new Error('network down')
        const client = { query: vi.fn(async () => { throw boom }) }
        await expect(loadMedicalDeviceSetupStatus(client as any, 'c1')).rejects.toBe(boom)
    })
})

describe('Issuing agency help and options (FDAW-157)', () => {
    it('T-1: the help line is the pinned sentence, names GS1 and carries no raw enum', () => {
        expect(ISSUING_AGENCY_HELP).toBe(
            'The FDA-accredited UDI issuing agency that assigned the device identifier; GS1 (GTIN) is the usual one.')
        expect(ISSUING_AGENCY_HELP).toContain('GS1')
        expect(ISSUING_AGENCY_HELP).not.toMatch(/\b[A-Z0-9]+_[A-Z0-9_]+\b/)
    })

    it('T-1: the three agencies, in order, each shown by its own name', () => {
        expect(ISSUING_AGENCY_OPTIONS.map(o => o.value)).toEqual(['GS1', 'HIBCC', 'ICCBBA'])
        for (const o of ISSUING_AGENCY_OPTIONS) expect(o.label).toBe(o.value)
    })
})

describe('help under the device fields and the component hints (FDAW-174 T-1)', () => {
    const FDA_UDI = 'https://www.fda.gov/medical-devices/unique-device-identification-system-udi-system/'
    it('DEVICE_FIELD_HELP has exactly the four field keys', () => {
        expect(Object.keys(DEVICE_FIELD_HELP).sort()).toEqual(['brandName', 'companyName', 'gmdnCode', 'udiBearing'])
    })

    it('each text is the design\'s wording exactly', () => {
        expect(DEVICE_FIELD_HELP.udiBearing.text).toBe("On for the one component whose releases carry the device's UDI device "
            + 'identifier (UDI-DI); ReARM reads the device identifier from that release.')
        expect(DEVICE_FIELD_HELP.brandName.text).toBe('The Brand Name as you record it in GUDID, kept here as the default for '
            + 'this device; ReARM does not send it to GUDID.')
        expect(DEVICE_FIELD_HELP.companyName.text).toBe('The Company Name as you record it in GUDID, kept here as the default '
            + 'for this device; ReARM does not send it to GUDID.')
        expect(DEVICE_FIELD_HELP.gmdnCode.text).toBe('The GMDN code as you record it in GUDID, kept here as the default for '
            + 'this device; ReARM does not send it to GUDID.')
    })

    it.each(Object.entries(DEVICE_FIELD_HELP))('%s: one line, no raw enum, an FDA UDI page link', (_k, h) => {
        expect(h.text).not.toMatch(/\n/)
        expect(h.text).not.toMatch(/\b[A-Z0-9]+_[A-Z0-9_]+\b/)
        expect(h.link.url.startsWith(FDA_UDI)).toBe(true)
        expect(h.link.text).toMatch(/^FDA's page on /)
    })

    it('the two links: UDI basics for UDI-bearing, GUDID for the three GUDID defaults', () => {
        expect(DEVICE_FIELD_HELP.udiBearing.link).toEqual({ text: "FDA's page on UDI basics", url: FDA_UDI + 'udi-basics' })
        for (const k of ['brandName', 'companyName', 'gmdnCode'] as const) {
            expect(DEVICE_FIELD_HELP[k].link).toEqual({ text: "FDA's page on GUDID",
                url: FDA_UDI + 'global-unique-device-identification-database-gudid' })
        }
    })

    it('the component hints are the round 2 wording, and question 1\'s hint has no Yes (F-4)', () => {
        expect(COMPONENT_DEVICE_HINT).toBe('A medical device is usually set up on its product. Make a component a medical '
            + "device when it is the device's UDI-bearing component or has its own device support dates.")
        expect(COMPONENT_FDA_PREMARKET_HINT).toBe('FDA premarket submissions are usually prepared on the product, '
            + "from its Submissions tab. Yes here switches them on for this component's own releases only.")
        expect(COMPONENT_DEVICE_HINT).not.toContain('Yes')
    })
})
