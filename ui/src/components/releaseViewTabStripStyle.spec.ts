// @vitest-environment happy-dom
//
// SAFE-74 F-1 (tester run-1): the outer release tab strip must not be wider than its nav when the tabs fit. happy-dom
// does not lay out, so this test compiles the real scoped style of ReleaseView.vue, applies it to a real naive segment
// n-tabs (naive injects its own rail CSS), and checks the rail's cascaded box: with min-width: 100% the rail's border
// box is the nav's width plus its side padding unless box-sizing is border-box.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { h } from 'vue'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { compileStyle, parse as parseSfc } from '@vue/compiler-sfc'
import { NTabPane, NTabs } from 'naive-ui'

const SCOPE_ID = 'data-v-release-view'

/** The scoped style block of ReleaseView.vue, compiled as Vite would (SCSS, :deep, scope attribute). */
function compiledScopedStyle (): string {
    const source = readFileSync(resolve(process.cwd(), 'src/components/ReleaseView.vue'), 'utf8')
    const block = parseSfc(source).descriptor.styles.find(s => s.scoped)!
    const out = compileStyle({ source: block.content, filename: 'ReleaseView.vue', id: SCOPE_ID, scoped: true, preprocessLang: 'scss' })
    expect(out.errors).toEqual([])
    return out.code
}

const px = (value: string) => Number.parseFloat(value || '0') || 0

afterEach(() => {
    vi.restoreAllMocks()
    document.body.innerHTML = ''
    document.head.querySelectorAll('style[data-safe74]').forEach(el => el.remove())
})

describe('ReleaseView outer tab strip style', () => {
    it('F-1: at rest the rail is no wider than its nav (naive rail padding inside min-width: 100%)', () => {
        if (typeof (globalThis as any).ResizeObserver === 'undefined') {
            vi.stubGlobal('ResizeObserver', class { observe () {} unobserve () {} disconnect () {} })
        }
        const panes = Array.from({ length: 3 }, (_, i) => h(NTabPane, { name: `p${i}`, tab: `Tab ${i}` }, () => `body ${i}`))
        const wrapper = mount(() => h(NTabs, { type: 'segment', class: 'release-tabs', value: 'p0' }, () => panes),
            { attachTo: document.body })
        const root = wrapper.element as HTMLElement
        root.setAttribute(SCOPE_ID, '')
        const style = document.createElement('style')
        style.setAttribute('data-safe74', '')
        style.textContent = compiledScopedStyle()
        document.head.appendChild(style)

        const nav = Array.from(root.children).find(child => child.classList.contains('n-tabs-nav')) as HTMLElement
        const rail = Array.from(nav.children).find(child => child.classList.contains('n-tabs-rail')) as HTMLElement
        expect(rail).toBeDefined()
        const rs = getComputedStyle(rail)
        // the d7 rule reaches the rail
        expect(rs.minWidth).toBe('100%')
        expect(rs.width).toBe('max-content')
        // naive's own rail padding is in the cascade; the test means something only while it is
        const sidePadding = px(rs.paddingLeft) + px(rs.paddingRight)
        expect(sidePadding).toBeGreaterThan(0)
        // a nav of any width: the rail's border box at min-width: 100% when the tabs fit
        const navWidth = 1196
        const railBorderBox = navWidth + (rs.boxSizing === 'border-box' ? 0 : sidePadding)
        expect(railBorderBox).toBe(navWidth)
        // the nav keeps its own sideways scroll for a strip that does not fit
        expect(getComputedStyle(nav).overflowX).toBe('auto')
        wrapper.unmount()
    })
})
