import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { withoutComments, withoutHtmlComments } from '@/utils/specText'
import { BomSubTab } from '@/utils/releaseTabs'

/**
 * SAFE-74 w1-w8: VEX and Safety Context are sub-tabs of BOM Components, read from ReleaseView.vue as text (the view
 * cannot be mounted in the unit suite); the behaviour of the helpers is in releaseTabs.spec.ts.
 */
const read = (path: string) => readFileSync(fileURLToPath(new URL(path, import.meta.url)), 'utf8')
const source = read('./ReleaseView.vue')
const descriptor = parseSfc(source).descriptor
const template = withoutHtmlComments(descriptor.template!.content)
const script = withoutComments((descriptor.scriptSetup || descriptor.script)!.content)
const scopedStyle = descriptor.styles.filter(s => s.scoped).map(s => s.content).join('\n')

/** The end of the n-tabs element that opens at `start`, nested n-tabs included. */
function tabsEnd (text: string, start: number): number {
    const tag = /<n-tabs\b|<\/n-tabs>/g
    tag.lastIndex = start
    let depth = 0
    for (let m = tag.exec(text); m; m = tag.exec(text)) {
        depth += m[0] === '</n-tabs>' ? -1 : 1
        if (depth === 0) return m.index + m[0].length
    }
    throw new Error('unbalanced n-tabs')
}

const outerStart = template.indexOf('<n-tabs')
const outerEnd = tabsEnd(template, outerStart)
const innerStart = template.indexOf('<n-tabs type="line" v-model:value="bomSubTab"')
const innerEnd = tabsEnd(template, innerStart)
const innerSet = template.slice(innerStart, innerEnd)
const outerSet = template.slice(outerStart, innerStart) + template.slice(innerEnd, outerEnd)

/** A pane of `text` by name, from its opening tag to its own closing tag (nested panes included). */
function pane (text: string, name: string): string {
    const start = text.search(new RegExp(`<n-tab-pane[^>]*\\bname="${name}"`))
    if (start < 0) throw new Error(`no ${name} pane`)
    const tag = /<n-tab-pane\b|<\/n-tab-pane>/g
    tag.lastIndex = start
    let depth = 0
    for (let m = tag.exec(text); m; m = tag.exec(text)) {
        depth += m[0] === '</n-tab-pane>' ? -1 : 1
        if (depth === 0) return text.slice(start, m.index + m[0].length)
    }
    throw new Error(`unbalanced ${name} pane`)
}

/** The body of a script function, from its declaration to the next top-level declaration. */
function functionBody (name: string): string {
    const start = script.search(new RegExp(`(async )?function ${name} ?\\(`))
    if (start < 0) throw new Error(`no function ${name}`)
    const rest = script.slice(start + 1)
    const next = rest.search(/\n(async function|function|const|let|watch|onMounted|\/\*\*)\b/)
    return script.slice(start, next < 0 ? undefined : start + 1 + next)
}

describe('the release tab regroup (SAFE-74)', () => {
    it('w1: VEX and Safety Context are BOM Components sub-tabs; the other tabs stay top-level', () => {
        expect(outerSet).not.toMatch(/<n-tab-pane[^>]*\bname="vex"/)
        expect(outerSet).not.toMatch(/<n-tab-pane[^>]*\bname="safety"/)
        const names = [...innerSet.matchAll(/<n-tab-pane[^>]*\bname="(\w+)"/g)].map(m => m[1])
        expect(names).toEqual(['sbomSub', 'hbomSub', 'vexSub', 'safetySub'])
        expect(names).toEqual([BomSubTab.SBOM, BomSubTab.HBOM, BomSubTab.VEX, BomSubTab.SAFETY])
        for (const name of ['fdaCheck', 'support', 'tea', 'regulatory']) {
            expect(outerSet, name).toMatch(new RegExp(`<n-tab-pane[^>]*\\bname="${name}"`))
        }
        expect(template).not.toMatch(/name="compliance"/i)
    })

    it('w2: the VEX and Safety Context bodies moved as they were', () => {
        const vex = pane(innerSet, 'vexSub')
        expect(vex).toContain('<n-tab-pane name="vexSub" tab="VEX">')
        expect(vex).toContain('data-testid="release-import-vex"')
        expect(vex).toContain(':columns="releaseVexColumns"')
        const safety = pane(innerSet, 'safetySub')
        expect(safety).toContain('<n-tab-pane name="safetySub" tab="Safety Context" data-testid="release-safety-context-tab">')
        expect(safety).toMatch(/<release-safety-context[^>]*@changed="safetyRefreshKey\+\+"/)
    })

    it('w3: one pending badge, in the BOM Components tab slot after its label', () => {
        expect(template.match(/<safety-pending-badge/g)).toHaveLength(1)
        const opening = '<n-tab-pane v-if="!isDocumentRound" name="bomComponents" tab="BOM Components">'
        expect(template.split(opening)).toHaveLength(2)
        const slot = /^\s*<template #tab>([\s\S]*?)<\/template>/.exec(template.slice(template.indexOf(opening) + opening.length))
        expect(slot).not.toBeNull()
        expect(slot![1]).toMatch(/^\s*BOM Components\s*<safety-pending-badge/)
        const badge = /<safety-pending-badge([^>]*)\/>/.exec(slot![1])![1]
        expect(badge).toContain(':org-uuid="release.org"')
        expect(badge).toContain(':release-uuid="releaseUuid"')
        expect(badge).toContain(':refresh-key="safetyRefreshKey"')
        expect(pane(innerSet, 'safetySub')).not.toContain('#tab')
    })

    it('w4: the VEX sub-tab loads its proposals; handleTabSwitch has no vex branch', () => {
        expect(functionBody('handleBomSubTabSwitch')).toMatch(/else if \(subTab === BomSubTab\.VEX\) fetchReleaseVexProposals\(\)/)
        const tabSwitch = functionBody('handleTabSwitch')
        expect(tabSwitch).toContain('handleBomSubTabSwitch(bomSubTab.value)')
        expect(tabSwitch).not.toContain('"vex"')
        expect(tabSwitch).not.toContain("'vex'")
    })

    it('w5: ?tab=vex and ?tab=safety open their sub-tab after the load and on a same-path query change', () => {
        expect(functionBody('openLinkedSubTab')).toMatch(new RegExp([
            'const linkedSubTab = bomSubTabFromQuery\\(route, props\\.uuidprop\\)',
            'if \\(!linkedSubTab \\|\\| isDocumentRound\\.value\\) return',
            'bomSubTab\\.value = linkedSubTab',
            'activeTab\\.value = BOM_COMPONENTS_TAB',
            'await handleTabSwitch\\(BOM_COMPONENTS_TAB\\)'].join('\\s*')))
        const mounted = script.slice(script.indexOf('onMounted(async () => {'))
        const fetchAt = mounted.indexOf('await fetchRelease()')
        const linkAt = mounted.indexOf('await openLinkedSubTab()')
        expect(fetchAt).toBeGreaterThanOrEqual(0)
        expect(linkAt).toBeGreaterThan(fetchAt)
        expect(mounted.slice(linkAt)).toMatch(/^await openLinkedSubTab\(\)\s*\}\)/)
        expect(script).toContain('watch(() => route.query?.tab, () => { if (!isLoading.value) openLinkedSubTab() })')
        expect(script).not.toContain("activeTab.value = 'vex'")
    })

    it('w6: a refetch of the same release keeps the open sub-tab', () => {
        const fetchRelease = functionBody('fetchRelease')
        expect(fetchRelease).toMatch(/if \(bomSubTabReleaseUuid !== updatedRelease\.value\.uuid\) \{\s*bomSubTab\.value = defaultBomSubTab\(isHardware\.value\)\s*bomSubTabReleaseUuid = updatedRelease\.value\.uuid\s*\}/)
        expect(fetchRelease.match(/bomSubTab\.value =/g)).toHaveLength(1)
        expect(script).toMatch(/let bomSubTabReleaseUuid: string \| null = null/)
    })

    it('w7: the outer strip scrolls in its own nav and reveals the active tab without scrollIntoView', () => {
        const outerTag = /<n-tabs\b[^>]*>/.exec(template.slice(outerStart))![0]
        expect(outerTag).toContain('ref="releaseTabsRef"')
        expect(outerTag).toContain('class="release-tabs"')
        expect(outerTag).toContain('type="segment"')
        const css = scopedStyle.replace(/\s+/g, ' ')
        expect(css).toContain('.release-tabs > :deep(.n-tabs-nav) { overflow-x: auto; overflow-y: hidden; overscroll-behavior-x: contain; }')
        expect(css).toContain('.release-tabs > :deep(.n-tabs-nav > .n-tabs-rail) { flex: 0 0 auto; width: max-content; min-width: 100%; box-sizing: border-box; }')
        expect(script).toContain("watch(activeTab, (tab) => revealTabInStrip(releaseTabsRef.value?.$el, tab), { flush: 'post' })")
        expect(source).not.toContain('scrollIntoView')
    })

    it('w9: a reveal waiting for the strip layout is dropped before unmount (SAFE-93)', () => {
        expect(script).toContain('onBeforeUnmount(() => cancelStripReveal(releaseTabsRef.value?.$el))')
        const rtImport = /import \{([^}]*)\} from '@\/utils\/releaseTabs'/.exec(script)
        expect(rtImport).not.toBeNull()
        expect(rtImport![1].split(',').map(n => n.trim())).toContain('cancelStripReveal')
        expect(script).toMatch(/import \{[^}]*\bonBeforeUnmount\b[^}]*\} from 'vue'/)
        expect(script).toContain("watch(activeTab, (tab) => revealTabInStrip(releaseTabsRef.value?.$el, tab), { flush: 'post' })")
        expect(source).not.toContain('scrollIntoView')
    })

    it('w8: the upload results and the docs name the moved tabs', () => {
        const ca = read('./CreateArtifact.vue')
        expect(ca).toContain('Open BOM Components > Safety Context on this release to review.')
        expect(ca).toContain('Open BOM Components > VEX on this release (or the org-wide VEX Proposals inbox) to review proposals.')
        expect(ca).toContain('Open BOM Components > VEX to review.')
        expect(ca).not.toContain('Open the Safety Context tab')
        expect(ca).not.toContain('Open the VEX tab')
        const scd = read('../../../documentation_site/docs/workflows/safety-context.md')
        expect(scd).toContain('Levels show on the release page, tab **BOM Components**, sub-tab **Safety Context**.')
        expect(scd).toContain('beside the **BOM Components** tab label, the tab that holds the **Safety Context** sub-tab')
        expect(scd).not.toContain('beside the **Safety Context** tab label')
        const ivd = read('../../../documentation_site/docs/workflows/importing-vex.md')
        expect(ivd).toContain("It is on the release page's **VEX** tab (under **BOM Components**)")
        expect(ivd).toContain('appear in the **VEX** sub-tab of **BOM Components** on the release page')
        const added = ['Open BOM Components > Safety Context on this release to review.',
            'Open BOM Components > VEX on this release (or the org-wide VEX Proposals inbox) to review proposals.',
            'Open BOM Components > VEX to review.', 'Levels show on the release page, tab **BOM Components**, sub-tab **Safety Context**.',
            'the tab that holds the **Safety Context** sub-tab', '(under **BOM Components**)',
            'appear in the **VEX** sub-tab of **BOM Components** on the release page']
        // plain ASCII; the board's word list is checked by the diff sweep, so those words are not repeated here
        for (const text of added) {
            expect(text).toMatch(/^[\x20-\x7e]*$/)
        }
    })
})
