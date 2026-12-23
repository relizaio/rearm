// @vitest-environment happy-dom
// FDAW-433: in the marketing release dialog the lifecycle tag no longer covers the severity circles from 640 px to
// 1279 px, and the Integration form fits the dialog at 420 px. A mount cannot measure layout, so the header's own spans
// are given to naive's NGrid at three window widths, and the form rules are pinned on the source.
import { afterEach, describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { h, nextTick } from 'vue'
import { NGi, NGrid } from 'naive-ui'
import { readFileSync } from 'fs'
import { resolve } from 'path'

const src = readFileSync(resolve(__dirname, 'MarketingReleaseView.vue'), 'utf8')
const template = src.slice(0, src.indexOf('<script'))
const style = src.slice(src.lastIndexOf('<style'))

function headerSpans (): string[] {
    const open = template.indexOf('<n-grid :cols="7" responsive="screen" item-responsive>')
    if (open < 0) throw new Error('no header grid')
    const grid = template.slice(open, template.indexOf('</n-grid>', open))
    return [...grid.matchAll(/<n-gi\b[^>]*\sspan="([^"]*)"/g)].map(m => m[1])
}

/** The body of the first SCSS rule that opens with sel, nested rules included. */
function ruleBody (css: string, sel: string): string {
    const at = css.indexOf(sel + ' {')
    if (at < 0) throw new Error('no rule ' + sel)
    let depth = 0
    for (let i = css.indexOf('{', at); i < css.length; i++) {
        if (css[i] === '{') depth++
        else if (css[i] === '}' && --depth === 0) return css.slice(css.indexOf('{', at) + 1, i)
    }
    throw new Error('unbalanced ' + sel)
}

async function columnsAt (width: number): Promise<string[]> {
    ;(window as any).happyDOM.setViewport({ width, height: 900 })
    window.dispatchEvent(new Event('resize'))
    const w = mount({ render: () => h(NGrid, { cols: 7, responsive: 'screen', itemResponsive: true },
        () => headerSpans().map(span => h(NGi, { span }, () => 'x'))) }, { attachTo: document.body })
    await nextTick(); await nextTick()
    const cols = [...w.element.children].map(c => (c as HTMLElement).style.gridColumn)
    w.unmount()
    return cols
}

afterEach(() => { (window as any).happyDOM.setViewport({ width: 1024, height: 768 }) })

describe('marketing release dialog layout (FDAW-433)', () => {
    it('the header has three cells: title, circles and the lifecycle cell, which takes its own row below 1280 px', () => {
        expect(headerSpans()).toEqual(['7 s:4', '7 s:2', '7 s:7 l:1'])
    })

    it.each([
        [420, ['span 7 / span 7', 'span 7 / span 7', 'span 7 / span 7']],
        [800, ['span 4 / span 4', 'span 2 / span 2', 'span 7 / span 7']],
        [1279, ['span 4 / span 4', 'span 2 / span 2', 'span 7 / span 7']],
        [1280, ['span 4 / span 4', 'span 2 / span 2', 'span 1 / span 1']],
    ])('at a %i px window naive gives the three cells %j', async (width, expected) => {
        expect(await columnsAt(width)).toEqual(expected)
    })

    it('the lifecycle tag floats right and keeps 40 px clear of the close button, not 80', () => {
        expect(template.split('<span class="lifecycle" style="float: right; margin-right: 40px;">')).toHaveLength(2)
        expect(template).not.toContain('margin-right: 80px')
    })

    it('a form row wraps its control under the label when both do not fit, and the labels keep their width', () => {
        const block = ruleBody(style, '.versionSchemaBlock')
        expect(block).toMatch(/\n\s*flex-wrap: wrap;/)
        expect(block).not.toContain('nowrap')
        expect(ruleBody(block, 'label')).toMatch(/min-width: 250px;[\s\S]*flex-shrink: 0;/)
        expect(ruleBody(block, 'span')).toMatch(/^\s*flex: 1 1 auto;\s*$/)
        for (const sel of ['.n-input', '.n-select']) expect(ruleBody(block, sel)).toContain('min-width: 200px;')
    })
})
