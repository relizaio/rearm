import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * The Safety class settings pane, wired (source level, comments stripped, as
 * componentViewDeviceWiring.spec.ts): its own pane after Medical device and before TEA, opened by
 * ?componentSettingsTab=safetyClass, shown on its own capability only (v1-v3, REQ-5809).
 */
const read = (f: string) => readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8')
const strip = (s: string) => s
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const componentView = read('./ComponentView.vue')
const template = strip(parseSfc(componentView).descriptor.template?.content ?? '')
const script = strip(parseSfc(componentView).descriptor.scriptSetup?.content ?? '')

const PANE_OPEN = /<n-tab-pane\b[^>]*\bname="safetyClass"[^>]*>/

describe('the Safety class settings pane (REQ-5809)', () => {
    it('v1 its own pane, after Medical device and before TEA, on its own condition', () => {
        const m = template.match(PANE_OPEN)
        expect(m).not.toBeNull()
        const tag = m![0]
        expect(tag).toContain('tab="Safety class"')
        expect(tag).toMatch(/\bv-if="safetyClassSupported && !isDocument"/)
        const device = template.search(/<n-tab-pane\b[^>]*\bname="device"/)
        const pane = template.search(PANE_OPEN)
        const tea = template.search(/<n-tab-pane\b[^>]*\bname="tea"/)
        expect(device).toBeGreaterThan(-1)
        expect(pane).toBeGreaterThan(device)
        expect(tea).toBeGreaterThan(pane)
        // the Medical device pane closes before it: not nested inside
        expect(template.slice(device, pane)).toMatch(/<\/n-tab-pane>\s*$/)
        const body = template.slice(pane, template.indexOf('</n-tab-pane>', pane))
        expect(body).toContain('<ComponentSafetyClassPane')
        expect(body).toContain(':component-uuid="componentUuid"')
        expect(body).toContain(":device-class=\"componentData?.deviceClass || 'NONE'\"")
        expect(script).toMatch(/import ComponentSafetyClassPane from '\.\/ComponentSafetyClassPane\.vue'/)
    })

    it('v2 visibleSettingsTabs lists it right after device, under the same condition', () => {
        const fn = script.slice(script.indexOf('function visibleSettingsTabs'))
        const body = fn.slice(0, fn.indexOf('\n}\n'))
        const lines = body.split('\n').map(l => l.trim()).filter(Boolean)
        const device = lines.findIndex(l => l.includes("['device']"))
        expect(device).toBeGreaterThan(-1)
        expect(lines[device + 1]).toBe("...(safetyClassSupported.value && !isDocument.value ? ['safetyClass'] : []),")
    })

    it('v3 the condition names no FDA or device condition, and support is read on mount', () => {
        const tag = template.match(PANE_OPEN)![0]
        const fn = script.slice(script.indexOf('function visibleSettingsTabs'))
        const entry = fn.split('\n').find(l => l.includes("['safetyClass']"))!
        for (const banned of ['fdaSwitch', 'regulatoryPackagesAvailable', 'deviceWindowSupported', 'isDeviceComponent', 'fdaHalfShown']) {
            expect(tag).not.toContain(banned)
            expect(entry).not.toContain(banned)
        }
        const mount = script.slice(script.indexOf('onMounted(async'))
        const mountBody = mount.slice(0, mount.indexOf('\n})\n'))
        const license = mountBody.indexOf('await loadComponentLicense()')
        const support = mountBody.indexOf('await loadSafetyClassSupport()')
        const modal = mountBody.indexOf('openComponentSettings()')
        expect(license).toBeGreaterThan(-1)
        expect(support).toBeGreaterThan(license)
        expect(modal).toBeGreaterThan(support)
        const loader = script.slice(script.indexOf('async function loadSafetyClassSupport'))
        const loaderBody = loader.slice(0, loader.indexOf('\n}\n'))
        expect(loaderBody).toContain('loadComponentSafetyClasses(')
        expect(loaderBody).toMatch(/catch[\s\S]*safetyClassSupported\.value = false/)
    })
})
