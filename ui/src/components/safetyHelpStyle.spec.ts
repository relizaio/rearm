// Widths of the Safety tab help tooltips and rule popovers (SAFE-69 F-1, F-2), checked against the
// placement code naive-ui uses (vueuc's binder): the box must stay inside the window wherever its
// trigger sits, at phone and desktop widths.
import { describe, expect, it } from 'vitest'
import { getPlacementAndOffsetOfFollower } from 'vueuc/es/binder/src/get-placement-style.js'
import {
    CLASS_TABLE_HEADER_STYLE, HELP_TOOLTIP_MAX_WIDTH, HELP_TOOLTIP_STYLE, HELP_VIEWPORT_MARGIN, RULES_POPOVER_MAX_WIDTH,
    RULES_POPOVER_STYLE, boundedWidthAt
} from './safetyHelpStyle'
import { WIDE_LAYOUT_MIN_WIDTH } from './safetyTableLayout'

// A classic scroll bar: the placement code measures the window without it, 50vw includes it.
const SCROLLBAR = 15
const PHONE = [360, 375, 414]
const DESKTOP = [768, 1024, 1280, 1366, 1440, 1536, 1920]

// The cap and the margin as the style string states them, so the check reads what the browser gets.
function parsed (style: string): { cap: number, margin: number } {
    const m = /^max-width: min\((\d+)px, calc\(50vw - (\d+)px\)\); box-sizing: border-box;$/.exec(style)
    expect(m).not.toBeNull()
    return { cap: Number(m![1]), margin: Number(m![2]) }
}

// Left and right edge (px) of a box of this width placed at a trigger, as vueuc places it (flip on,
// no shift: naive-ui's tooltip and popover never pass internalShift).
function boxAt (placement: string, windowWidth: number, triggerLeft: number, triggerWidth: number, boxWidth: number) {
    const view = windowWidth - SCROLLBAR
    const target = { left: triggerLeft, width: triggerWidth, right: view - triggerLeft - triggerWidth, top: 300, bottom: 300, height: 20 }
    const follower = { left: 0, top: 0, right: 0, bottom: 0, width: boxWidth, height: 120 }
    const { placement: proper, left: shift } = getPlacementAndOffsetOfFollower(placement, target, follower, false, true, false)
    const align = proper.split('-')[1] ?? 'center'
    const left = align === 'start' ? triggerLeft
        : align === 'end' ? triggerLeft + triggerWidth - boxWidth
            : triggerLeft + triggerWidth / 2 - boxWidth / 2
    return { left: left + shift, right: left + shift + boxWidth, view }
}

// Every trigger position across the window, for a help icon (14 px), a tag (90 px) and a text button (120 px).
function worstOverflow (placement: string, windowWidth: number, boxWidth: number): number {
    let worst = 0
    for (const tw of [14, 90, 120]) {
        for (let x = 0; x + tw <= windowWidth - SCROLLBAR; x++) {
            const b = boxAt(placement, windowWidth, x, tw, boxWidth)
            worst = Math.max(worst, -b.left, b.right - b.view)
        }
    }
    return worst
}

describe('SAFE-69 help widths (h1-h5)', () => {
    it('h1 the styles bound the box by a fixed cap and by half the window, padding included', () => {
        expect(HELP_TOOLTIP_STYLE).toBe('max-width: min(420px, calc(50vw - 16px)); box-sizing: border-box;')
        expect(RULES_POPOVER_STYLE).toBe('max-width: min(480px, calc(50vw - 16px)); box-sizing: border-box;')
        expect(parsed(HELP_TOOLTIP_STYLE)).toEqual({ cap: HELP_TOOLTIP_MAX_WIDTH, margin: HELP_VIEWPORT_MARGIN })
        expect(parsed(RULES_POPOVER_STYLE)).toEqual({ cap: RULES_POPOVER_MAX_WIDTH, margin: HELP_VIEWPORT_MARGIN })
        expect(boundedWidthAt(420, 375)).toBe(171.5)
        expect(boundedWidthAt(420, 1280)).toBe(420)
    })

    it('h2 a help tooltip at its widest stays inside the window wherever its trigger sits (F-1)', () => {
        const { cap, margin } = parsed(HELP_TOOLTIP_STYLE)
        for (const vw of [...PHONE, ...DESKTOP]) {
            const w = Math.min(cap, vw / 2 - margin)
            expect(worstOverflow('top', vw, w), `window ${vw}`).toBe(0)
        }
    })

    it('h3 a rule popover at its widest stays inside the window on the wide layout (F-2)', () => {
        const { cap, margin } = parsed(RULES_POPOVER_STYLE)
        for (const vw of DESKTOP.filter(v => v >= WIDE_LAYOUT_MIN_WIDTH)) {
            const w = Math.min(cap, vw / 2 - margin)
            expect(worstOverflow('bottom-start', vw, w), `window ${vw}`).toBe(0)
        }
    })

    it('h4 controls: the round-1 widths run off the window, so h2 and h3 can fail', () => {
        // The Why help on one line (the tester measured 1263 px) at 1280, 1366 and 1440.
        for (const vw of [1280, 1366, 1440]) expect(worstOverflow('top', vw, 1263)).toBeGreaterThan(0)
        // min(480px, 90vw) plus 2 x 14 px padding at phone width.
        for (const vw of PHONE) expect(worstOverflow('bottom-start', vw, Math.min(480, 0.9 * vw) + 28)).toBeGreaterThan(0)
        // A cap of the full window minus a margin is not enough either: the box lines up with its trigger.
        for (const vw of PHONE) expect(worstOverflow('top', vw, vw - 32)).toBeGreaterThan(0)
    })

    it('h5 the class table header style lets a header wrap (F-3)', () => {
        expect(CLASS_TABLE_HEADER_STYLE).toContain('white-space: normal;')
        expect(CLASS_TABLE_HEADER_STYLE).toContain('overflow-wrap: anywhere;')
    })
})
