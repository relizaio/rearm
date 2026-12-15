import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * FDAW-256 T-4 (architecture round 2, 3.1 to 3.4): source-level wiring, comments stripped as in
 * fdaPremarketSwitchWiring.spec.ts. The product page shows an organization administrator the hint above its tabs while
 * the organization's switch hides Submissions; ReleaseView opens its Regulatory tab once on ?tab=regulatory; both
 * package entry points (the product Submissions tab and the release Regulatory tab) are kept.
 */
const read = (f: string) => readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8')
const strip = (s: string) => s
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const componentView = strip(read('./ComponentView.vue'))
const cvTemplate = strip(parseSfc(read('./ComponentView.vue')).descriptor.template?.content ?? '')
const releaseView = strip(read('./ReleaseView.vue'))
const rvTemplate = strip(parseSfc(read('./ReleaseView.vue')).descriptor.template?.content ?? '')

const openingTagOf = (src: string, marker: string) => {
    const at = src.indexOf(marker)
    expect(at, marker).toBeGreaterThan(-1)
    const start = src.lastIndexOf('<', at)
    return src.slice(start, src.indexOf('>', at) + 1)
}
const paneOf = (src: string, marker: string) => {
    const at = src.indexOf(marker)
    expect(at, marker).toBeGreaterThan(-1)
    return src.slice(at, src.indexOf('</n-tab-pane>', at))
}

describe('FDAW-256 T-4: Submissions package entry wiring', () => {
    it('ComponentView: the hint sits in componentDetails before its tabs, administrators only, linking to Admin Settings > Regulatory', () => {
        const details = cvTemplate.indexOf('<div class="componentDetails" v-if="!isDocument">')
        expect(details).toBeGreaterThan(-1)
        const hint = cvTemplate.indexOf('data-testid="submissions-switch-off-hint"')
        const tabs = cvTemplate.indexOf('<n-tabs', details)
        expect(hint).toBeGreaterThan(details)
        expect(hint).toBeLessThan(tabs)
        expect(openingTagOf(cvTemplate, 'data-testid="submissions-switch-off-hint"')).toContain('v-if="submissionsSwitchOffHint"')
        expect(cvTemplate.slice(hint, tabs)).toContain(':to="orgRegulatoryRoute"')
        expect(componentView).toMatch(/const submissionsSwitchOffHint: ComputedRef<boolean> = computed\(\(\) => submissionsSwitchOffHintShown\(fdaSwitch\.value,/)
        const def = componentView.slice(componentView.indexOf('const submissionsSwitchOffHint'))
        expect(def.slice(0, def.indexOf('\n\n'))).toContain('isOrgAdmin: isAdmin')
        expect(componentView).toMatch(/const orgRegulatoryRoute = computed\(\(\) => \(\{ name: 'OrgSettings', params: \{ orguuid: orguuid\.value \},\s*query: \{ tab: 'adminSettings', adminTab: 'regulatory' \} \}\)\)/)
    })

    it('ComponentView: the Submissions tab gate is unchanged and still renders ProductSubmissionsPanel (entry point 1 kept)', () => {
        expect(openingTagOf(cvTemplate, 'name="submissions" tab="Submissions"')).toMatch(/&& fdaSwitch\.offered"/)
        expect(paneOf(cvTemplate, 'name="submissions" tab="Submissions"')).toContain('<ProductSubmissionsPanel')
    })

    // FDAW-24 3.4: the opener moved into usePackageRoute (utils/packageRoute.ts, its own spec pins the behaviour);
    // ReleaseView wires it on the routed page and the fallback to Components stays.
    it('ReleaseView: ?tab=regulatory opens the Regulatory tab through usePackageRoute; a tab that goes away falls back', () => {
        expect(releaseView).toContain('const packageRoute = usePackageRoute({ route, router, uuidprop: props.uuidprop, regulatoryTabShown, activeTab,')
        expect(releaseView).toContain("open: () => { handleTabSwitch('regulatory') } })")
        expect(releaseView).toContain('@update:value="onTabPicked"')
        expect(releaseView).not.toContain('regulatoryTabRequested')
        const at = releaseView.indexOf('watch(regulatoryTabShown')
        expect(at).toBeGreaterThan(-1)
        const body = releaseView.slice(at, releaseView.indexOf('\n})', at))
        expect(body).toContain("if (!shown && activeTab.value === 'regulatory') activeTab.value = 'components'")
    })

    it('ReleaseView: the Regulatory pane still renders ReleaseSubmissionsPanel (entry point 2 kept)', () => {
        expect(paneOf(rvTemplate, 'name="regulatory" tab="Regulatory"')).toContain('<ReleaseSubmissionsPanel')
    })
})
