import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * FDAW-164 U-3 (3.11): the FDA premarket (preview) switch, wired (source level, comments stripped, as
 * componentViewDeviceWiring.spec.ts). When not offered the FDA half of the Medical device tab, the product
 * Submissions tab, the component settings' Regulatory tab (and its entry in visibleSettingsTabs), the release
 * Regulatory tab and the organization and perspective package settings editors are absent; the device class and
 * UDI fields are not gated by it. ComponentView and ReleaseView take offered from the object they load
 * (its fdaPremarketSwitch child field), never the organization query.
 */
const read = (f: string) => readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8')
const strip = (s: string) => s
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const componentView = strip(read('./ComponentView.vue'))
const cvTemplate = strip(parseSfc(read('./ComponentView.vue')).descriptor.template?.content ?? '')
const releaseView = strip(read('./ReleaseView.vue'))
const orgSettings = strip(read('./OrgSettings.vue'))
const orgTemplate = strip(parseSfc(read('./OrgSettings.vue')).descriptor.template?.content ?? '')
const queries = read('../utils/submissionQueries.ts')

const openingTagOf = (src: string, marker: string) => {
    const at = src.indexOf(marker)
    expect(at, marker).toBeGreaterThan(-1)
    const start = src.lastIndexOf('<', at)
    return src.slice(start, src.indexOf('>', at) + 1)
}

describe('ComponentView (FDAW-164 U-3)', () => {
    it('takes the switch from the component read, all false until loaded and on an error', () => {
        expect(componentView).toContain('const fdaSwitch: Ref<FdaPremarketSwitchState> = ref({ ...FDA_PREMARKET_SWITCH_OFF })')
        const fn = componentView.slice(componentView.indexOf('async function loadFdaSwitch'))
        const body = fn.slice(0, fn.indexOf('\n}\n'))
        expect(body).toContain('submissionQueries.ComponentRegulatoryPackageKindsGql')
        expect(body).toContain('fdaPremarketSwitchOf(resp?.data?.component?.fdaPremarketSwitch)')
        expect(body.match(/fdaSwitch\.value = \{ \.\.\.FDA_PREMARKET_SWITCH_OFF \}/g)?.length).toBe(2)
        expect(componentView).not.toContain('useFdaPremarketSwitch')
        expect(componentView).not.toContain('FDA_PREMARKET_SWITCH_QUERY')
        const mounted = componentView.slice(componentView.indexOf('onMounted(async () => {'))
        expect(mounted.indexOf('await loadFdaSwitch()')).toBeGreaterThan(-1)
        expect(mounted.indexOf('await loadFdaSwitch()')).toBeLessThan(mounted.indexOf('openComponentSettings()'))
    })

    it('the FDA half, the Submissions tab and the settings Regulatory tab need offered', () => {
        expect(componentView).toMatch(/const fdaHalfShown: ComputedRef<boolean> = computed\(\(\): boolean =>\s*setupSupported\.value && regulatoryPackagesAvailable\(myUser\.installationType\) && fdaSwitch\.value\.offered\)/)
        expect(openingTagOf(cvTemplate, 'name="submissions" tab="Submissions"')).toContain('&& fdaSwitch.offered')
        expect(openingTagOf(cvTemplate, 'name="regulatory" tab="Regulatory"')).toContain('&& fdaSwitch.offered')
        const fn = componentView.slice(componentView.indexOf('function visibleSettingsTabs'), componentView.indexOf('const showCreateOutputTriggerModal'))
        expect(fn).toContain("...(regulatoryPackagesAvailable(myUser.installationType) && fdaSwitch.value.offered ? ['regulatory'] : [])")
    })

    it('the device class and UDI fields are not gated by the switch', () => {
        expect(openingTagOf(cvTemplate, 'data-testid="device-udi-fields"')).not.toContain('fdaSwitch')
        expect(openingTagOf(cvTemplate, 'data-testid="device-tracked-821"')).not.toContain('fdaSwitch')
        expect(cvTemplate).toContain('<div v-if="deviceWindowSupported" style="margin-top: 22px;">')
    })
})

describe('ReleaseView (FDAW-164 U-3)', () => {
    it('takes the switch from the release kinds read and gates the Regulatory tab with it last', () => {
        expect(releaseView).toContain('const fdaSwitch: Ref<FdaPremarketSwitchState> = ref({ ...FDA_PREMARKET_SWITCH_OFF })')
        const fn = releaseView.slice(releaseView.indexOf('async function loadRegulatoryPackageKinds'))
        const body = fn.slice(0, fn.indexOf('\n}\n'))
        expect(body).toContain('fdaSwitch.value = { ...FDA_PREMARKET_SWITCH_OFF }')
        expect(body).toContain('fdaSwitch.value = fdaPremarketSwitchOf(response.data?.release?.fdaPremarketSwitch)')
        expect(releaseView).toMatch(/regulatoryPackageKinds\.value\.length > 0 && fdaSwitch\.value\.offered\)/)
        expect(releaseView).not.toContain('useFdaPremarketSwitch')
    })
})

describe('the kinds queries carry the switch (FDAW-164 3.11)', () => {
    it('release and component', () => {
        expect(queries).toContain('release(releaseUuid: $releaseID, orgUuid: $orgID) { uuid regulatoryPackageKinds fdaPremarketSwitch { available on offered previewText } }')
        expect(queries).toContain('component(componentUuid: $componentUuid) { uuid regulatoryPackageKinds fdaPremarketSwitch { available on offered previewText } }')
    })
})

describe('OrgSettings (FDAW-164 U-3)', () => {
    it('the switch setting tops the Regulatory tab and the package settings editors need offered', () => {
        const tab = orgTemplate.slice(orgTemplate.indexOf('<n-tab-pane name="regulatory" tab="Regulatory"'))
        const pane = tab.slice(0, tab.indexOf('</n-tab-pane>'))
        expect(pane.indexOf('<FdaPremarketSwitchSetting')).toBeGreaterThan(-1)
        expect(pane.indexOf('<FdaPremarketSwitchSetting')).toBeLessThan(pane.indexOf('<PackageSettingsEditor'))
        expect(pane).toContain('@changed="applyFdaSwitch"')
        const guard = pane.slice(pane.indexOf('<template v-if="fdaSwitch.offered">'))
        expect(guard.indexOf('<PackageSettingsEditor')).toBeGreaterThan(-1)
        expect(guard.indexOf('<PackageSettingsEditor')).toBeLessThan(guard.indexOf('</template>'))
        // the second confirmer stays outside the gate
        expect(guard.indexOf('<SubmissionSecondConfirmerSetting')).toBeGreaterThan(guard.indexOf('</template>'))
        expect(orgTemplate).toContain('<n-collapse-item v-if="regulatoryPackagesAvailable(myUser.installationType) && fdaSwitch.offered"')
        expect(orgSettings).toMatch(/const \{ fdaSwitch, apply: applyFdaSwitch \} = useFdaPremarketSwitch\(orgResolved,/)
    })

    it('FDAW-535: inside the gate the editor sits in a collapsed item that keeps it mounted once opened', () => {
        const tab = orgTemplate.slice(orgTemplate.indexOf('<n-tab-pane name="regulatory" tab="Regulatory"'))
        const pane = tab.slice(0, tab.indexOf('</n-tab-pane>'))
        const guard = pane.slice(pane.indexOf('<template v-if="fdaSwitch.offered">'))
        const gate = guard.slice(0, guard.indexOf('</template>'))
        const item = gate.indexOf('<n-collapse-item title="Regulatory package settings"')
        expect(item).toBeGreaterThan(-1)
        const editor = gate.indexOf('<PackageSettingsEditor')
        expect(editor).toBeGreaterThan(item)
        expect(gate.indexOf('</n-collapse-item>', editor)).toBeGreaterThan(editor)
        const itemTag = gate.slice(item, gate.indexOf('>', item) + 1)
        expect(itemTag).toContain('display-directive="show"')
        const collapse = gate.lastIndexOf('<n-collapse ', item)
        expect(collapse).toBeGreaterThan(-1)
        const collapseTag = gate.slice(collapse, gate.indexOf('>', collapse) + 1)
        expect(collapseTag).not.toContain('default-expanded-names')
        expect(collapseTag).not.toContain('expanded-names')
        expect(gate).not.toContain('<h5>Regulatory package settings</h5>')
    })
})
