// FDAW-411: at 420 px the top bar wraps instead of being cut at the right edge, and the release header (and its copy
// on the marketing release page) stacks its three cells instead of overlapping the title. A mount cannot measure
// layout, so the rules are pinned on the sources; from 640 px up all three are as before.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

const read = (f: string) => readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8').replace(/<!--[\s\S]*?-->/g, '')
const HEADERS = ['./ReleaseView.vue', './MarketingReleaseView.vue']
const nav = read('./TopNavBar.vue')
const navTemplate = nav.slice(0, nav.indexOf('<script'))
/** TopNavBar's style block without SCSS line comments, so a commented-out rule does not count. */
const navStyle = nav.slice(nav.indexOf('<style')).replace(/(^|[^:])\/\/.*$/gm, '$1')
const MEDIA = '@media (max-width: 639px) {'
const RULE = /([^{};]+)\{([^{}]*)\}/g

/** The header grid of a view, from its opening tag to its closing tag. */
function headerGrid (file: string): string {
    const src = read(file)
    const open = src.indexOf('<n-grid :cols="7"')
    if (open < 0) throw new Error('no header grid in ' + file)
    return src.slice(open, src.indexOf('</n-grid>', open))
}

/** Index of the brace that closes the one at i. */
function closing (s: string, i: number): number {
    let depth = 0
    for (; i < s.length; i++) {
        if (s[i] === '{') depth++
        else if (s[i] === '}' && --depth === 0) return i
    }
    throw new Error('unbalanced braces from ' + i)
}

/** The narrow media block's body, and the style block with that block cut out. */
function narrowSplit (): { at: number, inner: string, outside: string } {
    const at = navStyle.indexOf(MEDIA)
    if (at < 0) throw new Error('no ' + MEDIA + ' in TopNavBar.vue')
    const open = at + MEDIA.length - 1
    const end = closing(navStyle, open)
    return { at, inner: navStyle.slice(open + 1, end), outside: navStyle.slice(0, at) + navStyle.slice(end + 1) }
}

describe('release page header and top bar at narrow widths (FDAW-411)', () => {
    it.each(HEADERS)('%s has one header grid, and it switches on the screen breakpoints per item', (file) => {
        expect(read(file).match(/<n-grid :cols="7"/g)).toHaveLength(1)
        const g = headerGrid(file)
        expect(g.slice(0, g.indexOf('>') + 1)).toBe('<n-grid :cols="7" responsive="screen" item-responsive>')
    })

    // FDAW-433: the marketing dialog's lifecycle cell takes its own row from 640 px to 1279 px, so its tag cannot cover the circles
    const SPANS: Record<string, string[]> = {
        './ReleaseView.vue': ['7 s:4', '7 s:2', '7 s:1'],
        './MarketingReleaseView.vue': ['7 s:4', '7 s:2', '7 s:7 l:1'],
    }

    it.each(HEADERS)('%s: its three cells take the full row below 640 px, and the spans of SPANS from 640 px up', (file) => {
        const spans = [...headerGrid(file).matchAll(/<n-gi\b[^>]*\sspan="([^"]*)"/g)].map(m => m[1])
        expect(spans).toEqual(SPANS[file])
    })

    it('from 640 px up the top bar is the same grid, and nothing outside the narrow block makes it flex', () => {
        expect(navStyle.match(/@media/g)).toHaveLength(1)
        const baseAt = navStyle.indexOf('.topNavBar {')
        const base = navStyle.slice(baseAt, navStyle.indexOf('&.topNavBarBranded {'))
        expect(base).toContain('display: grid;')
        expect(base).toContain('grid-template-columns: 0.1fr 0.4fr 0.3fr 0.3fr 0.25fr 145px;')
        expect(navStyle).toContain('grid-template-columns: auto 0.4fr 0.3fr 0.3fr 0.25fr 145px;')
        const { at, outside } = narrowSplit()
        expect(at).toBeGreaterThan(closing(navStyle, baseAt + '.topNavBar '.length))
        expect(outside.split('.topNavBar {')).toHaveLength(2)
        expect(outside).not.toMatch(/flex/)
    })

    it('below 640 px the top bar container is a wrapping flex row, and the icon group keeps 145 px', () => {
        const { inner } = narrowSplit()
        const rules = Object.fromEntries([...inner.matchAll(RULE)].map(m =>
            [m[1].trim(), m[2].split(';').map(d => d.trim()).filter(d => d)]))
        expect(rules).toEqual({
            '.topNavBar': ['display: flex', 'flex-wrap: wrap', 'align-items: flex-start', 'column-gap: 16px', 'padding-bottom: 8px'],
            '.horizontalNavIcons': ['flex: 0 0 145px'],
        })
        expect(inner.replace(RULE, '').trim()).toBe('')
    })

    it('the profile, inbox and sign-out icons stay rendered and visible at every width', () => {
        const tag = '<div class="horizontalNavIcons" v-if="myorg && !isPlayground" >'
        expect(navTemplate.split(tag)).toHaveLength(2)
        const start = navTemplate.indexOf(tag)
        const icons = navTemplate.slice(start, navTemplate.indexOf('</div>', start))
        for (const part of ['title="Profile"', '<NotificationInbox :orguuid="myorg.uuid" />', 'title="Sign Out"']) {
            expect(icons).toContain(part)
        }
        expect([...icons.matchAll(/v-if="([^"]*)"/g)].map(m => m[1]))
            .toEqual(['myorg && !isPlayground', "myUser.isGlobalAdmin && myUser.installationType !== 'OSS'", 'myUser'])
        expect(navTemplate).not.toContain('v-show')
        expect(navStyle).not.toMatch(/display:\s*none|visibility:\s*hidden|overflow(-x)?:\s*hidden/)
    })
})
