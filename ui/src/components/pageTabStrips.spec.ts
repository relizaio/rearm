// @vitest-environment happy-dom
//
// FDAW-409: the page tab sets that clipped at 800 and 420 px are line tab sets with scroll buttons, as the release
// page's is (FDAW-362, releaseViewTabStrip.spec.ts). Pinned on each view's source, then on naive's rendering of a line
// tab set at the two sizes these strips use. Round 2: the strips whose tab a link or the page's load can pick take
// FDAW-362 round 3's useTabsActiveInView, and the strips that open on their first tab do not. Round 4: so do the three
// strips whose labels or tabs arrive after the strip has its width (the composable re-derives naive's scroll buttons).
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { NTabPane, NTabs } from 'naive-ui'
import { readFileSync } from 'fs'
import { resolve } from 'path'

/** One row per strip: the view next to this spec, and text that is in the strip's opening tag once in the file. */
const STRIPS: Array<[string, string]> = [
    ['OrgSettings.vue', ':value="currentTab" @update:value="handleTabSwitch"'],
    ['OrgSettings.vue', ':value="policySubTab"'],
    ['OrgSettings.vue', 'v-model:value="programmaticSubTab"'],
    ['OrgSettings.vue', ':value="adminSubTab"'],
    ['ComponentView.vue', 'v-model:value="componentSettingsTab"'],
    ['ComponentView.vue', 'v-model:value="selectedTab"'],
    ['AppHome.vue', 'default-value="searchreleasesbytext"'],
    ['AiAgentSessionView.vue', 'v-model:value="tab"'],
    ['AiAgentView.vue', 'v-model:value="tab"'],
    ['AiAgentBoardsPanel.vue', ':value="boardView"'],
    ['ChangelogView.vue', 'v-model:value="activeTab"'],
    ['DeviceView.vue', 'v-if="device" type="line"'],
    ['DistributionOfOrg.vue', 'v-model:value="shipmentTab"'],
    ['FindingAnalysisPage.vue', '@update:value="onTabChange"'],
    ['SbomScoreReport.vue', 'data-testid="sbom-score-tabs"'],
]

const FILES = [...new Set(STRIPS.map(([file]) => file))]

/**
 * The strips whose tab a link or the page's load can pick before the strip has its final width (design 3.5): the
 * anchor from STRIPS, the template ref at the start of the tag, and the value source of the composable's call.
 */
const WIRED: Array<[string, string, string, string]> = [
    ['OrgSettings.vue', ':value="currentTab" @update:value="handleTabSwitch"', 'orgTabsRef', 'currentTab'],
    ['OrgSettings.vue', ':value="policySubTab"', 'policyTabsRef', '() => [currentTab.value, policySubTab.value]'],
    ['OrgSettings.vue', 'v-model:value="programmaticSubTab"', 'programmaticTabsRef', '() => [currentTab.value, programmaticSubTab.value]'],
    ['OrgSettings.vue', ':value="adminSubTab"', 'adminTabsRef', '() => [currentTab.value, adminSubTab.value]'],
    ['ComponentView.vue', 'v-model:value="componentSettingsTab"', 'settingsTabsRef', '() => [showComponentSettingsModal.value, componentSettingsTab.value]'],
    ['ComponentView.vue', 'v-model:value="selectedTab"', 'componentTabsRef', 'selectedTab'],
    ['AiAgentBoardsPanel.vue', ':value="boardView"', 'boardViewTabsRef', 'boardView'],
    ['DistributionOfOrg.vue', 'v-model:value="shipmentTab"', 'shipmentTabsRef', 'shipmentTab'],
    ['FindingAnalysisPage.vue', '@update:value="onTabChange"', 'findingTabsRef', 'activeTab'],
    // Round 4 (tester T-2): counts and tabs that arrive after the strip has its width; naive shows no buttons for them.
    ['AiAgentSessionView.vue', 'v-model:value="tab"', 'sessionTabsRef', 'tab'],
    ['AiAgentView.vue', 'v-model:value="tab"', 'agentTabsRef', 'tab'],
    ['DeviceView.vue', 'v-if="device" type="line"', 'deviceTabsRef', 'device'],
]

const WIRED_FILES = [...new Set(WIRED.map(([file]) => file))]

/** The strips that open on their first tab and that nothing picks during load (design 3.6): no ref, no composable. */
const NOT_WIRED = ['AppHome.vue', 'ChangelogView.vue', 'SbomScoreReport.vue']

const IMPORTS = "import { useTabsActiveInView } from '@/utils/useTabsActiveInView'\n"
    + "import type { TabsScrollInst } from '@/utils/useTabsActiveInView'"

function code (file: string): string {
    return readFileSync(resolve(__dirname, file), 'utf8').replace(/<!--[\s\S]*?-->/g, '')
}

/** The whole opening tag of the n-tabs that holds the anchor. */
function stripTag (file: string, anchor: string): string {
    const src = code(file)
    const at = src.indexOf(anchor)
    if (at < 0) throw new Error(`${file}: no ${anchor}`)
    if (src.indexOf(anchor, at + 1) >= 0) throw new Error(`${file}: ${anchor} more than once`)
    const open = anchor.startsWith('<n-tabs') ? at : src.lastIndexOf('<n-tabs', at)
    const tag = open < 0 ? null : src.slice(open).match(/^<n-tabs\b(?:[^>"]|"[^"]*")*>/)
    if (!tag || open + tag[0].length < at + anchor.length) throw new Error(`${file}: ${anchor} is not in an n-tabs opening tag`)
    return tag[0]
}

const LABELS: Array<[string, string]> = [
    ['integrations', 'Integrations'], ['policies', 'Policies'], ['committers', 'Committers'], ['users', 'Users'],
    ['userGroups', 'User Groups'], ['teams', 'Teams'], ['programmaticAccess', 'Programmatic Access'],
    ['perspectives', 'Perspectives'], ['sbomRules', 'SBOM Rules'], ['adminSettings', 'Admin Settings'],
    ['audit', 'Audit'], ['upstreamSources', 'Upstream Sources'],
]

function mountStrip (size: 'small' | 'medium', picked: (v: string) => void) {
    const tab = ref('integrations')
    const Host = defineComponent({
        setup: () => () => h(NTabs, {
            type: 'line', size, value: tab.value, showScrollButton: true, animated: true,
            'onUpdate:value': (v: string) => { picked(v); tab.value = v },
        }, () => LABELS.map(([name, label]) => h(NTabPane, { key: name, name, tab: label }, () => h('div', label)))),
    })
    return { w: mount(Host, { attachTo: document.body }), tab }
}

describe('page tab strips scroll instead of clipping (FDAW-409)', () => {
    it.each(STRIPS)('%s: the strip at %s is a line tab set with scroll buttons', (file, anchor) => {
        const tag = stripTag(file, anchor)
        expect(tag).toMatch(/\stype="line"[\s>]/)
        expect(tag).not.toContain('type="segment"')
        expect(tag).toMatch(/\sshow-scroll-button[\s>]/)
    })

    it.each(FILES)('%s does not restyle naive\'s tab internals', (file) => {
        const src = code(file)
        const at = src.indexOf('<style')
        expect(at < 0 ? '' : src.slice(at)).not.toMatch(/\.n-tabs-(rail|tab-wrapper|nav|tab)\b/)
    })

    it.each(['small', 'medium'] as const)('a %s line tab set renders naive\'s scroll container and reports a pick through its prop', async (size) => {
        const picked = vi.fn()
        const strip = mountStrip(size, picked)
        try {
            expect(strip.w.find('.n-tabs-nav-scroll-wrapper').exists()).toBe(true)
            const tabs = strip.w.findAll('.n-tabs-tab[data-name]')
            expect(tabs.map(t => t.text())).toEqual(LABELS.map(([, label]) => label))
            await tabs[10].trigger('click')
            await nextTick()
            expect(picked).toHaveBeenCalledTimes(1)
            expect(picked).toHaveBeenCalledWith('audit')
            expect(strip.tab.value).toBe('audit')
            expect(strip.w.findAll('.n-tabs-tab[data-name]')[10].classes()).toContain('n-tabs-tab--active')
        } finally {
            strip.w.unmount()
        }
    })

    it.each(WIRED)('%s: the strip at %s keeps a deep-linked tab in view (ref %s, value %s)', (file, anchor, name, value) => {
        expect(stripTag(file, anchor)).toMatch(new RegExp(`^<n-tabs ref="${name}"\\s`))
        expect(code(file)).toContain(`const ${name} = ref<TabsScrollInst | null>(null)\nuseTabsActiveInView(${name}, ${value})`)
    })

    it.each(WIRED_FILES)('%s imports the composable once and calls it once per wired strip', (file) => {
        const src = code(file)
        expect(src.split(IMPORTS)).toHaveLength(2)
        expect(src.match(/useTabsActiveInView\(/g)).toHaveLength(WIRED.filter(([f]) => f === file).length)
    })

    it.each(NOT_WIRED)('%s: its strip opens on its first tab and takes no composable', (file) => {
        const src = code(file)
        expect(src).not.toContain('useTabsActiveInView')
        expect(src.match(/<n-tabs\s+ref=/g)).toBeNull()
    })

    it('the composable these views call is FDAW-362 round 3\'s, with the signature they use', () => {
        const util = readFileSync(resolve(__dirname, '../utils/useTabsActiveInView.ts'), 'utf8')
        expect(util).toContain('export interface TabsScrollInst {')
        expect(util).toContain('export function useTabsActiveInView (tabs: Ref<TabsScrollInst | null>, value?: WatchSource<unknown>)')
    })

    // Round 3 (tester T-1): the scroll box is the strip less its two 34 px scroll buttons, so a tab wider than that can
    // never be fully in view. These four containers are changed so every tab fits its box at 800 and 420 px (design 3.1).
    it.each([
        ['AppHome.vue', '<n-grid x-gap="24" cols="2 1:1 560:2" :data-view="dashView" data-testid="dashboard-grid">'],
        ['ComponentView.vue', '<n-grid x-gap="8" cols="10 1:1 560:10">'],
    ])('%s: the grid around the strip drops to one column below 560 px of its own width', (file, tag) => {
        expect(code(file).split(tag)).toHaveLength(2)
    })

    it('DistributionOfOrg.vue lets its third column shrink and stacks the three columns below 900 px', () => {
        const src = code('DistributionOfOrg.vue')
        const style = src.slice(src.indexOf('<style'))
        expect(style).toContain('.distWrapper { display: grid; grid-template-columns: 270px 300px minmax(0, 1fr); grid-gap: 8px; }')
        expect(style).toMatch(/@media \(max-width: 899px\) \{\s*\.distWrapper \{ grid-template-columns: minmax\(0, 1fr\); \}/)
    })

    // Round 4 (tester T-4): a linked site is loaded by onMounted, not by the site watch, so it must pick the tab too.
    it('DistributionOfOrg.vue picks the shipments tab with content after a linked site\'s shipments load on mount', () => {
        const src = code('DistributionOfOrg.vue')
        const mounted = src.slice(src.lastIndexOf('onMounted(async () => {'))
        expect(mounted).toContain('if (selectedSiteUuid.value) { await loadShipments(selectedSiteUuid.value); pickShipmentTab() }')
    })

    it('SbomScoreReport.vue wraps a profile title that is wider than the scroll box', () => {
        const src = code('SbomScoreReport.vue')
        expect(src).toContain('<template #tab><span class="sbom-score-tab-label">{{ profile.title }}</span></template>')
        const style = src.slice(src.indexOf('<style'))
        expect(style).toMatch(/\.sbom-score-report \{\s*container-type: inline-size;\s*\}/)
        expect(style).toMatch(/\.sbom-score-tab-label \{\s*display: inline-block;\s*white-space: normal;\s*max-width: calc\(100cqw - 72px\);\s*\}/)
    })
})
