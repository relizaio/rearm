// @vitest-environment happy-dom
//
// FDAW-353 (4.1): the shared uncontrolled risk badge line renders the markup the two copies drew before (FDAW-250,
// FDAW-251), from one record and one clock, and returns null without an uncontrolled risk.
import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'
import { defineComponent, type VNode } from 'vue'
import { NTag } from 'naive-ui'
import {
    UNCONTROLLED_BADGE_HELP, UNCONTROLLED_ESTIMATED_HELP, UNCONTROLLED_NO_AWARENESS_HELP, UNCONTROLLED_NO_AWARENESS_TEXT,
    uncontrolledBadgeText, uncontrolledBadgeTone
} from '@/utils/assessmentFields'
import {
    UNCONTROLLED_BADGE_LINE_STYLE, UNCONTROLLED_BADGE_TAG_STYLE, UNCONTROLLED_BADGE_TEXT_STYLE, uncontrolledBadgeLine
} from '@/utils/uncontrolledBadge'

const now = Date.parse('2026-12-18T12:00:00Z')
const rec = (over: Record<string, any> = {}) => ({
    analysisState: 'EXPLOITABLE', residualRiskAcceptability: 'NOT_ACCEPTABLE',
    awareness: { at: '2026-11-28T10:00:00Z', derived: false }, ...over
})
const render = (r: any, at = now) => mount(defineComponent({ render: () => uncontrolledBadgeLine(r, at) }))
const help = (r: any): string => {
    const line = uncontrolledBadgeLine(r, now) as VNode
    return ((line.children as VNode[])[0].children as any).default()
}

describe('uncontrolledBadgeLine', () => {
    it('gives null for no record and for records that are not an uncontrolled risk', () => {
        expect(uncontrolledBadgeLine(null, now)).toBeNull()
        expect(uncontrolledBadgeLine(undefined, now)).toBeNull()
        expect(uncontrolledBadgeLine(rec({ residualRiskAcceptability: 'ACCEPTABLE' }), now)).toBeNull()
        expect(uncontrolledBadgeLine(rec({ analysisState: 'NOT_AFFECTED' }), now)).toBeNull()
    })

    it('renders the line, the tag with the text, the tone and the size', () => {
        const r = rec()
        const w = render(r)
        const root = w.element as HTMLElement
        expect(root.tagName).toBe('DIV')
        expect(root.getAttribute('data-testid')).toBe('uncontrolled-badge-line')
        expect(root.style.flexGrow).toBe('0')
        expect(root.style.flexShrink).toBe('0')
        expect(root.style.flexBasis).toBe('100%')
        expect(root.style.maxWidth).toBe('100%')
        expect(['0', '0px']).toContain(root.style.minWidth)
        expect(root.style.marginTop).toBe('4px')
        const tags = root.querySelectorAll('[data-testid="uncontrolled-badge"]')
        expect(tags).toHaveLength(1)
        expect(tags[0].textContent).toBe(uncontrolledBadgeText(r, now))
        expect(uncontrolledBadgeText(r, now)).toContain('day 20 since awareness')
        const tag = w.findComponent(NTag)
        expect(tag.props('type')).toBe(uncontrolledBadgeTone(r, now))
        expect(tag.props('type')).toBe('warning')
        expect(tag.props('size')).toBe('small')
    })

    it('styles the tag and the text span so the text wraps inside the cell', () => {
        const w = render(rec())
        const tag = w.find('[data-testid="uncontrolled-badge"]').element as HTMLElement
        expect(tag.style.maxWidth).toBe('100%')
        expect(tag.style.height).toBe('auto')
        expect(tag.style.whiteSpace).toBe('normal')
        expect(tag.style.lineHeight).toBe('16px')
        expect(tag.style.paddingTop).toBe('2px')
        expect(tag.style.paddingBottom).toBe('2px')
        const span = tag.querySelector('span[style*="overflow-wrap"]') as HTMLElement
        expect(span.style.whiteSpace).toBe('normal')
        expect(span.style.overflowWrap).toBe('anywhere')
    })

    it('reads a missing awareness date as the error tone with the no-date text and help', () => {
        const r = rec({ awareness: { at: null } })
        const w = render(r)
        expect(w.find('[data-testid="uncontrolled-badge"]').text()).toBe(UNCONTROLLED_NO_AWARENESS_TEXT)
        expect(w.findComponent(NTag).props('type')).toBe('error')
        expect(help(r)).toBe(UNCONTROLLED_NO_AWARENESS_HELP)
    })

    it('adds the estimated note to the help only when the awareness is derived', () => {
        expect(help(rec({ awareness: { at: '2026-11-28T10:00:00Z', derived: true } })))
            .toBe(`${UNCONTROLLED_BADGE_HELP} ${UNCONTROLLED_ESTIMATED_HELP}`)
        expect(help(rec())).toBe(UNCONTROLLED_BADGE_HELP)
    })

    it('pins the three style constants to the literals of the two old copies', () => {
        expect(UNCONTROLLED_BADGE_TAG_STYLE).toBe(
            'max-width: 100%; height: auto; white-space: normal; line-height: 16px; padding-top: 2px; padding-bottom: 2px;')
        expect(UNCONTROLLED_BADGE_TEXT_STYLE).toBe('white-space: normal; overflow-wrap: anywhere;')
        expect(UNCONTROLLED_BADGE_LINE_STYLE).toBe('flex: 0 0 100%; max-width: 100%; min-width: 0; margin-top: 4px;')
    })

    it('renders a correction reference with markup as text', () => {
        const w = render(rec({ correctionReference: '<b>CAPA-1</b>' }))
        const tag = w.find('[data-testid="uncontrolled-badge"]')
        expect(tag.text().endsWith(' - tracked in <b>CAPA-1</b>')).toBe(true)
        expect(tag.find('b').exists()).toBe(false)
    })

    it('passes the clock through to the text and the tone', () => {
        const r = rec()
        const early = render(r, now)
        const late = render(r, now + 11 * 86400000)
        expect(early.findComponent(NTag).props('type')).toBe('warning')
        expect(late.findComponent(NTag).props('type')).toBe('error')
        expect(early.text()).toContain('day 20 since')
        expect(late.text()).toContain('day 31 since')
    })
})
