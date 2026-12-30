import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * FDAW-78 row 17 (REQ-68): the Medical device tab's wording, wired (source level, comments stripped, as
 * componentViewLicenseWiring.spec.ts). ComponentView is never mounted in tests: the No help text of
 * question 1 and the status component are read from its template; the anchor the FDA texts link opens is
 * read from OrgSettings.vue. The status block's own texts are mounted in medicalDeviceSetupStatus.spec.ts.
 */
const read = (f: string) => readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8')
const strip = (s: string) => s
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const componentView = read('./ComponentView.vue')
const template = strip(parseSfc(componentView).descriptor.template?.content ?? '')
const orgSettings = strip(read('./OrgSettings.vue'))

describe('the Medical device tab in words (FDAW-78 row 17)', () => {
    it('question 1\'s No help says what Answering No removes, in device words', () => {
        expect(template.length).toBeGreaterThan(1000)
        expect(template.replace(/\s+/g, ' '))
            .toContain('Answering No <strong>removes the device support dates</strong> entered below: only a medical device has them.')
        expect(template).not.toContain('medical profile')
        expect(template).not.toContain('retracts any declared window')
    })

    it('renders the status block as its own component', () => {
        expect(template).toContain('<MedicalDeviceSetupStatus')
        expect(strip(componentView)).toMatch(/import MedicalDeviceSetupStatus from '\.\/MedicalDeviceSetupStatus\.vue'/)
    })

    it('the organization page carries the anchor and scrolls to it once, for that hash only', () => {
        const heading = orgSettings.match(/<h5[^>]*id="submission-labeling-text"[^>]*>\s*Submission and labeling text/)
        expect(heading).not.toBeNull()
        const guard = orgSettings.indexOf('route.hash === SUBMISSION_TEXTS_HASH')
        expect(guard).toBeGreaterThan(-1)
        // FDAW-240 U-3: the heading is followed until the page settles (anchorFollow.ts), not scrolled once on nextTick
        const after = orgSettings.slice(guard, guard + 400)
        expect(after).toContain('labelingTextScrolled = true')
        expect(after).toContain('followAnchor(LABELING_TEXT_ANCHOR_ID)')
        expect(after).not.toContain('nextTick(')
        // called once the settings have loaded
        const load = orgSettings.slice(orgSettings.indexOf('async function loadOrgSettings'))
        expect(load.slice(0, load.indexOf('\n}\n'))).toContain('scrollToLabelingTextOnce()')
        // and ended on unmount and on a tab change (a route-driven change has no pointer event)
        const body = (start: string) => {
            const at = orgSettings.indexOf(start)
            expect(at, start).toBeGreaterThan(-1)
            return orgSettings.slice(at, orgSettings.indexOf('\n', at))
        }
        expect(body('onBeforeUnmount(')).toContain('stopLabelingFollow')
        expect(body('watch([currentTab, adminSubTab]')).toContain('stopLabelingFollow')
    })
})

describe('Issuing agency help on the Medical device tab (FDAW-157)', () => {
    it('T-2: the help line sits in the UDI block after the Issuing agency select and before UDI-bearing', () => {
        const start = template.indexOf('data-testid="device-udi-fields"')
        expect(start).toBeGreaterThan(-1)
        const block = template.slice(start)
        const select = block.indexOf('v-model:value="deviceProfile.issuingAgency"')
        const help = block.search(/<div[^>]*data-testid="device-issuing-agency-help"[^>]*>\s*\{\{ ISSUING_AGENCY_HELP \}\}\s*<\/div>/)
        const udi = block.indexOf('deviceProfile.udiBearing')
        expect(select).toBeGreaterThan(-1)
        expect(help).toBeGreaterThan(select)
        expect(udi).toBeGreaterThan(help)
    })

    it('T-2: the script imports both constants from medicalDeviceSetup and keeps no local options', () => {
        const script = strip(parseSfc(componentView).descriptor.scriptSetup?.content
            ?? parseSfc(componentView).descriptor.script?.content ?? '')
        const imp = script.match(/import \{([^}]*)\} from '@\/utils\/medicalDeviceSetup'/)
        expect(imp).not.toBeNull()
        expect(imp![1]).toMatch(/\bISSUING_AGENCY_HELP\b/)
        expect(imp![1]).toMatch(/\bISSUING_AGENCY_OPTIONS\b/)
        expect(script).not.toContain('const ISSUING_AGENCY_OPTIONS')
    })
})

/** The template of one `<n-tab-pane name="...">` of OrgSettings (to its closing tag, panes do not nest). */
function orgPane (name: string): { start: number, end: number } {
    const start = orgSettings.search(new RegExp('<n-tab-pane name="' + name + '"'))
    expect(start).toBeGreaterThan(-1)
    const end = orgSettings.indexOf('</n-tab-pane>', start)
    expect(end).toBeGreaterThan(start)
    return { start, end }
}

describe('Help under each device field (FDAW-174 T-2)', () => {
    const fields: Array<[string, string]> = [
        ['udi-bearing', 'udiBearing'], ['brand-name', 'brandName'], ['company-name', 'companyName'], ['gmdn-code', 'gmdnCode']
    ]
    const block = (): string => {
        const start = template.indexOf('data-testid="device-udi-fields"')
        expect(start).toBeGreaterThan(-1)
        const end = template.indexOf('Device support window', start)
        expect(end).toBeGreaterThan(start)
        return template.slice(start, end)
    }

    it.each(fields.map((f, i) => [f[0], f[1], i]))('%s: the help line follows its field and comes before the next one', (key, camel, i) => {
        const b = block()
        const model = b.indexOf('v-model:value="deviceProfile.' + camel + '"')
        const help = b.indexOf('data-testid="device-' + key + '-help"')
        expect(model).toBeGreaterThan(-1)
        expect(help).toBeGreaterThan(model)
        const next = (i as number) + 1 < fields.length
            ? b.indexOf('v-model:value="deviceProfile.' + fields[(i as number) + 1][1] + '"') : b.length
        expect(next).toBeGreaterThan(help)
        const line = b.slice(help, b.indexOf('</div>', help))
        expect(line).toContain('{{ DEVICE_FIELD_HELP.' + camel + '.text }}')
        const link = line.match(new RegExp('<a [^>]*data-testid="device-' + key + '-help-link"[^>]*>'))
        expect(link).not.toBeNull()
        expect(link![0]).toContain(':href="DEVICE_FIELD_HELP.' + camel + '.link.url"')
        expect(link![0]).toContain('target="_blank"')
        expect(link![0]).toContain('rel="noopener noreferrer"')
        expect(line).toContain('{{ DEVICE_FIELD_HELP.' + camel + '.link.text }}')
        expect(line).not.toContain('v-html')
    })

    it('the script imports DEVICE_FIELD_HELP and both component hints from medicalDeviceSetup', () => {
        const script = strip(parseSfc(componentView).descriptor.scriptSetup?.content
            ?? parseSfc(componentView).descriptor.script?.content ?? '')
        const imp = script.match(/import \{([^}]*)\} from '@\/utils\/medicalDeviceSetup'/)
        expect(imp).not.toBeNull()
        for (const name of ['DEVICE_FIELD_HELP', 'COMPONENT_DEVICE_HINT', 'COMPONENT_FDA_PREMARKET_HINT']) {
            expect(imp![1]).toMatch(new RegExp('\\b' + name + '\\b'))
        }
    })
})

describe('Component vs product hints on the Medical device tab (FDAW-174 T-2, T-4)', () => {
    const hintTag = (id: string): string => {
        const m = template.match(new RegExp('<div[^>]*data-testid="' + id + '"[^>]*>([\\s\\S]*?)</div>'))
        expect(m).not.toBeNull()
        return m![0]
    }

    it('device-component-hint is shown only on a COMPONENT and sits after the question 1 radio group', () => {
        const tag = hintTag('device-component-hint')
        expect(tag).toContain('v-if="componentData?.type === \'COMPONENT\'"')
        expect(tag).toContain('{{ COMPONENT_DEVICE_HINT }}')
        const q1 = template.indexOf('data-testid="device-is-medical"')
        const hint = template.indexOf('data-testid="device-component-hint"')
        expect(q1).toBeGreaterThan(-1)
        expect(hint).toBeGreaterThan(template.indexOf('</n-radio-group>', q1))
        // before the 821 checkbox block, read whatever the answer: not under isDeviceComponent
        expect(hint).toBeLessThan(template.indexOf('data-testid="device-tracked-821"'))
        expect(tag).not.toContain('isDeviceComponent')
    })

    it('device-component-fda-hint is shown only on a COMPONENT, after the question 2 radio group, inside the fdaHalfShown block', () => {
        const tag = hintTag('device-component-fda-hint')
        expect(tag).toContain('v-if="componentData?.type === \'COMPONENT\'"')
        expect(tag).toContain('{{ COMPONENT_FDA_PREMARKET_HINT }}')
        const q2 = template.indexOf('data-testid="device-fda-premarket"')
        const hint = template.indexOf('data-testid="device-component-fda-hint"')
        expect(q2).toBeGreaterThan(-1)
        expect(hint).toBeGreaterThan(template.indexOf('</n-radio-group>', q2))
        const block = template.lastIndexOf('<div v-if="fdaHalfShown && isDeviceComponent"', q2)
        expect(block).toBeGreaterThan(-1)
        expect(block).toBeLessThan(q2)
    })

    it('a PRODUCT shows neither hint: no other condition shows them and nothing else renders their text', () => {
        expect(template.match(/data-testid="device-component-hint"/g)).toHaveLength(1)
        expect(template.match(/data-testid="device-component-fda-hint"/g)).toHaveLength(1)
        expect(template.match(/\{\{ COMPONENT_DEVICE_HINT \}\}/g)).toHaveLength(1)
        expect(template.match(/\{\{ COMPONENT_FDA_PREMARKET_HINT \}\}/g)).toHaveLength(1)
        expect(template).not.toMatch(/type === 'PRODUCT'[^"]*"[^>]*data-testid="device-component/)
    })
})

describe('The FDA organization texts in their own section (FDAW-174 T-5)', () => {
    it('the heading is inside the Regulatory admin pane and the texts block, not inside General', () => {
        const reg = orgPane('regulatory')
        const gen = orgPane('general')
        const heading = orgSettings.indexOf('id="submission-labeling-text"')
        const block = orgSettings.indexOf('data-testid="org-submission-texts-block"')
        expect(block).toBeGreaterThan(reg.start)
        expect(block).toBeLessThan(reg.end)
        expect(heading).toBeGreaterThan(block)
        expect(heading).toBeLessThan(reg.end)
        expect(heading < gen.start || heading > gen.end).toBe(true)
        expect(orgSettings.match(/id="submission-labeling-text"/g)).toHaveLength(1)
    })

    it('the four texts and the TEA note sit inside the block, which is not under fdaSwitch.offered', () => {
        const reg = orgPane('regulatory')
        const start = orgSettings.indexOf('data-testid="org-submission-texts-block"')
        const save = orgSettings.indexOf('data-testid="org-submission-texts-save"', start)
        expect(save).toBeGreaterThan(start)
        expect(save).toBeLessThan(reg.end)
        const block = orgSettings.slice(start, save)
        for (const f of ['fdaAssessmentNarrative', 'fdaPatchesMayCeaseStatement', 'fdaRiskTransferProcessRef', 'fdaRiskIncreasesNotice']) {
            expect(block).toContain('v-model:value="orgSettings.' + f + '"')
            expect(orgSettings.match(new RegExp('v-model:value="orgSettings\\.' + f + '"', 'g'))).toHaveLength(1)
        }
        expect(block).toContain('data-testid="fda-prose-tea-note"')
        // the block's own opening tag has no condition, and the fdaSwitch.offered template closed before it
        const open = orgSettings.lastIndexOf('<div', start)
        expect(orgSettings.slice(open, orgSettings.indexOf('>', start))).not.toContain('v-if')
        // FDAW-535: the texts come first, right after the switch and before the regulatory block,
        // and no fdaSwitch.offered template opens between the pane start and the texts block
        const sw = orgSettings.indexOf('<FdaPremarketSwitchSetting', reg.start)
        const regBlock = orgSettings.indexOf('data-testid="org-regulatory-block"', reg.start)
        expect(sw).toBeGreaterThan(reg.start)
        expect(start).toBeGreaterThan(sw)
        expect(regBlock).toBeGreaterThan(start)
        expect(regBlock).toBeLessThan(reg.end)
        expect(orgSettings.slice(reg.start, start)).not.toContain('fdaSwitch.offered')
        expect(orgSettings.slice(reg.start, start)).not.toContain('data-testid="org-regulatory-block"')
    })

    it('FDAW-535: the scroll target heading is not inside any n-collapse', () => {
        const heading = orgSettings.indexOf('id="submission-labeling-text"')
        expect(heading).toBeGreaterThan(-1)
        const lastOpen = orgSettings.lastIndexOf('<n-collapse', heading)
        if (lastOpen > -1) {
            const close = orgSettings.indexOf('</n-collapse>', lastOpen)
            expect(close).toBeGreaterThan(-1)
            expect(close).toBeLessThan(heading)
        }
    })

    it('the Save texts button calls saveSubmissionTexts and is disabled while nothing changed', () => {
        const m = orgSettings.match(/<n-button[^>]*data-testid="org-submission-texts-save"[^>]*>\s*Save texts\s*<\/n-button>/)
        expect(m).not.toBeNull()
        expect(m![0]).toContain('@click="saveSubmissionTexts"')
        expect(m![0]).toContain(':disabled="!submissionTextsDirty"')
        expect(m![0]).toContain(':loading="savingOrgSettings"')
    })

    it('General keeps the Support disclosure export and has no FDA texts', () => {
        const gen = orgPane('general')
        const general = orgSettings.slice(gen.start, gen.end)
        expect(general).toContain('Support disclosure export')
        expect(general).not.toContain('orgSettings.fda')
        expect(general).not.toContain('Submission and labeling text')
    })
})
