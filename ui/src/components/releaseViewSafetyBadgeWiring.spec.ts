import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { withoutComments, withoutHtmlComments } from '@/utils/specText'

/**
 * The pending badge beside the release's "BOM Components" tab label, read from ReleaseView.vue as
 * text (u13, SAFE-74): the parent tab renders SafetyPendingBadge, and a change in the Safety Context
 * sub-tab bumps its refreshKey.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const template = withoutHtmlComments(source.slice(0, source.indexOf('<script')))
const script = withoutComments(source.slice(source.indexOf('<script')))

function paneOpening (name: string): number {
    const start = template.search(new RegExp(`<n-tab-pane[^>]*name="${name}"`))
    if (start < 0) throw new Error(`no ${name} tab pane in ReleaseView.vue`)
    return start
}

function safetyPane (): string {
    const start = paneOpening('safetySub')
    return template.slice(start, template.indexOf('</n-tab-pane>', start))
}

/** The #tab slot of the BOM Components pane, which opens before its inner n-tabs. */
function bomComponentsTabSlot (): string {
    const start = paneOpening('bomComponents')
    const inner = template.indexOf('<n-tabs', start)
    const tab = /<template #tab>([\s\S]*?)<\/template>/.exec(template.slice(start, inner))
    if (!tab) throw new Error('no #tab slot on the BOM Components pane')
    return tab[1]
}

describe('the BOM Components tab label carries the pending badge (u13, SAFE-74)', () => {
    it('imports SafetyPendingBadge', () => {
        expect(script).toMatch(/import\s+SafetyPendingBadge\s+from\s+'@\/components\/SafetyPendingBadge\.vue'/)
    })

    it('renders the badge in the BOM Components tab slot, after the label, with the release and a refreshKey', () => {
        const tab = bomComponentsTabSlot()
        expect(tab).toMatch(/BOM Components\s*<safety-pending-badge/)
        const badge = /<safety-pending-badge([^>]*)\/>/.exec(tab)![1]
        expect(badge).toContain(':org-uuid="release.org"')
        expect(badge).toContain(':release-uuid="releaseUuid"')
        expect(badge).toMatch(/:refresh-key="(\w+)"/)
    })

    it('the Safety Context sub-tab changes that same refreshKey on @changed', () => {
        const key = /<safety-pending-badge[^>]*:refresh-key="(\w+)"/.exec(bomComponentsTabSlot())![1]
        const tabContent = /<release-safety-context([^>]*)\/>/.exec(safetyPane())
        expect(tabContent).not.toBeNull()
        expect(tabContent![1]).toMatch(new RegExp(`@changed="${key}\\+\\+"`))
        expect(script).toMatch(new RegExp(`const ${key}(: Ref<number>)? = ref\\(0\\)`))
    })
})
