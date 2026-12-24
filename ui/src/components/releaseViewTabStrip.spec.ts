// @vitest-environment happy-dom
//
// FDAW-362: the release page's own tab set is a line tab set with scroll buttons, so a strip wider than the pane
// scrolls instead of clipping. Pinned on ReleaseView.vue's source, then on naive's rendering of the two types.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { NTabPane, NTabs } from 'naive-ui'
import { readFileSync } from 'fs'
import { resolve } from 'path'

const source = readFileSync(resolve(__dirname, 'ReleaseView.vue'), 'utf8')
const code = source.replace(/<!--[\s\S]*?-->/g, '')

/** The opening tag of the page's own tab set: the first n-tabs in the comment-stripped template. */
function pageTabsTag (): string {
    const open = code.indexOf('<n-tabs')
    if (open < 0) throw new Error('no n-tabs in ReleaseView.vue')
    return code.slice(open, code.indexOf('>', open) + 1)
}

/** A component release's tabs on Pro, in page order, with the page's pane names. */
const TABS: Array<[string, string]> = [
    ['components', 'Components'], ['approvals', 'Approvals'], ['pullRequests', 'Pull Requests'],
    ['partOfProducts', 'Part of Products'], ['references', 'References'], ['map', 'Map'],
    ['bomComponents', 'BOM Components'], ['compare', 'Compare'], ['history', 'History'], ['vex', 'VEX'],
    ['fdaCheck', 'FDA check'], ['safety', 'Safety Context'], ['tea', 'TEA'], ['regulatory', 'Regulatory'],
    ['meta', 'Meta'],
]

function mountStrip (type: 'line' | 'segment', picked: (v: string) => void = () => {}) {
    const tab = ref('components')
    const Host = defineComponent({
        setup: () => () => h(NTabs, {
            type, value: tab.value, showScrollButton: true, animated: true,
            'onUpdate:value': (v: string) => { picked(v); tab.value = v },
        }, () => TABS.map(([name, label]) => h(NTabPane, { key: name, name, tab: label }, () => h('div', label)))),
    })
    return { w: mount(Host, { attachTo: document.body }), tab }
}

describe('the release page tab strip scrolls instead of clipping (FDAW-362)', () => {
    it('the release page\'s tab set is a line tab set with scroll buttons', () => {
        const tag = pageTabsTag()
        expect(tag).toContain('type="line"')
        expect(tag).not.toContain('type="segment"')
        expect(tag).toMatch(/\sshow-scroll-button[\s>]/)
        expect(tag).toContain('v-model:value="activeTab"')
        expect(tag).toContain('@update:value="onTabPicked"')
        expect(tag).toMatch(/\sanimated[\s>]/)
    })

    it('no segment tab set remains on the release page', () => {
        expect(code.match(/<n-tabs[^>]*type="segment"/g)).toBeNull()
    })

    it('the page does not restyle naive\'s tab internals', () => {
        const styles = code.slice(code.indexOf('<style'))
        expect(styles).not.toMatch(/\.n-tabs-(rail|tab-wrapper|nav|tab)\b/)
    })

    it('a line tab set renders naive\'s scroll container and reports a pick through its prop; a segment one has no scroll container', async () => {
        const picked = vi.fn()
        const line = mountStrip('line', picked)
        try {
            expect(line.w.find('.n-tabs-nav-scroll-wrapper').exists()).toBe(true)
            const tabs = line.w.findAll('.n-tabs-tab[data-name]')
            expect(tabs.map(t => t.text())).toEqual(TABS.map(([, label]) => label))
            await tabs[13].trigger('click')
            await nextTick()
            expect(picked).toHaveBeenCalledTimes(1)
            expect(picked).toHaveBeenCalledWith('regulatory')
            expect(line.tab.value).toBe('regulatory')
            expect(line.w.findAll('.n-tabs-tab[data-name]')[13].classes()).toContain('n-tabs-tab--active')
        } finally {
            line.w.unmount()
        }

        const segment = mountStrip('segment')
        try {
            expect(segment.w.find('.n-tabs-nav-scroll-wrapper').exists()).toBe(false)
            expect(segment.w.find('.n-tabs-rail').exists()).toBe(true)
        } finally {
            segment.w.unmount()
        }
    })

    it('the page strip keeps a deep-linked tab in view once it has its width (round 3)', () => {
        expect(pageTabsTag()).toMatch(/^<n-tabs ref="pageTabsRef"\s/)
        expect(pageTabsTag()).toMatch(/@update:value="onTabPicked" animated v-tabs-a11y>$/)
        expect(code).toContain("import { useTabsActiveInView } from '@/utils/useTabsActiveInView'")
        expect(code).toContain("import type { TabsScrollInst } from '@/utils/useTabsActiveInView'")
        expect(code).toContain('const pageTabsRef: Ref<TabsScrollInst | null> = ref(null)\nuseTabsActiveInView(pageTabsRef, activeTab)')
        expect(code.match(/useTabsActiveInView\(/g)).toHaveLength(1)
    })

    // FDAW-447: carried from main's SAFE-74 w7/w9 (d8), which went with the person's answer A to D-1.
    it('ReleaseView.vue itself never calls scrollIntoView: it would also move the page\'s layout container (SAFE-74 d8); only vTabsA11y\'s keyboard path scrolls a focused tab, with \'nearest\' (FDAW-445)', () => {
        expect(source).not.toContain('scrollIntoView')
    })
})
