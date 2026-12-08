// @vitest-environment happy-dom
//
// SafetyHelpTip (SAFE-82 k1-k12): the help tooltips of the Safety Context tab open on a tap and stay open
// whatever compatibility mouse events follow, close on a second tap, a press or focus outside, or Escape,
// and keep the mouse hover behaviour of naive-ui's hover trigger.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick } from 'vue'
import { NTooltip } from 'naive-ui'
import SafetyHelpTip from './SafetyHelpTip.vue'
import SAFETY_HELP_TIP_SOURCE from './SafetyHelpTip.vue?raw'
import {
    HELP_CONTENT_STYLE, HELP_HOVER_DELAY_MS, HELP_HOVER_HIDE_MS, HELP_TOOLTIP_STYLE, MOUSE_POINTER_TYPE
} from './safetyHelpStyle'
import { HELP_LEAVE_SETTLE_MS, helpShown, hoverIn, hoverOut, sampleShown, tap } from './safetyHelpTapEvents'

function tip (content = 'C', id = 'c') {
    return h(SafetyHelpTip, null, {
        trigger: () => h('span', { 'data-testid': `${id}-t` }, 'T'),
        default: () => h('span', { 'data-testid': id }, content)
    })
}

function mountTip (content = 'C') {
    return mount(defineComponent({ render: () => tip(content) }), { attachTo: document.body })
}

// Two helps side by side and a button outside both.
function mountPair () {
    return mount(defineComponent({
        render: () => h('div', [tip('C1', 'c1'), tip('C2', 'c2'), h('button', { 'data-testid': 'out' }, 'out')])
    }), { attachTo: document.body })
}

const advance = (ms: number) => vi.advanceTimersByTimeAsync(ms)
const el = (testid: string) => document.querySelector(`[data-testid="${testid}"]`) as HTMLElement
const triggers = () => Array.from(document.querySelectorAll('[data-testid="safety-help-trigger"]')) as HTMLElement[]
const box = () => document.querySelector('[data-safety-help-box]') as HTMLElement

function pointer (target: Element, type: string, pointerType: string) {
    const bubbles = type !== 'pointerenter' && type !== 'pointerleave'
    target.dispatchEvent(new window.PointerEvent(type, { pointerType, bubbles, cancelable: true }))
}

function key (target: EventTarget, k: string): KeyboardEvent {
    const e = new window.KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true })
    target.dispatchEvent(e)
    return e
}

function click (target: Element) {
    target.dispatchEvent(new window.MouseEvent('click', { bubbles: true, cancelable: true }))
}

// State read at once: aria-expanded on the wrapper and the NTooltip's show prop (index for a pair).
function stateOpen (w: any, i = 0): boolean {
    const expanded = triggers()[i].getAttribute('aria-expanded') === 'true'
    const show = w.findAllComponents(NTooltip)[i].props('show') === true
    expect(expanded).toBe(show)
    return expanded
}

function open (w: any, id = 'c', i = 0): boolean {
    return stateOpen(w, i) && helpShown(id)
}

// Closed now, and hidden once the leave has settled.
async function expectClosed (w: any, id = 'c', i = 0) {
    expect(stateOpen(w, i)).toBe(false)
    await advance(HELP_LEAVE_SETTLE_MS)
    expect(stateOpen(w, i)).toBe(false)
    expect(helpShown(id)).toBe(false)
}

function neverOpen (w: any): boolean {
    return !stateOpen(w) && !helpShown('c')
}

describe('SafetyHelpTip (SAFE-82 k1-k12)', () => {
    beforeEach(() => {
        document.body.innerHTML = ''
        vi.useFakeTimers()
    })
    afterEach(() => {
        vi.useRealTimers()
        vi.restoreAllMocks()
        document.body.innerHTML = ''
    })

    it('k1 a tap opens the help and it stays open whatever mouseleave follows, 20 or 139 ms later', async () => {
        for (const leaveAfter of [20, 139]) {
            document.body.innerHTML = ''
            const w = mountTip()
            await tap(triggers()[0], leaveAfter)
            const samples = await sampleShown(() => open(w), 300, 3000, 100)
            expect(samples.length).toBe(28)
            expect(samples.every(s => s)).toBe(true)
            w.unmount()
        }
    })

    it('k2 a second tap closes it, and no compatibility event reopens it', async () => {
        const w = mountTip()
        await tap(triggers()[0], 20)
        expect((await sampleShown(() => open(w), 300, 1000, 100)).every(s => s)).toBe(true)
        const clickedAt = Date.now()
        await tap(triggers()[0], 20)
        const samples = await sampleShown(() => {
            const elapsed = Date.now() - clickedAt
            return !stateOpen(w) && (elapsed < HELP_LEAVE_SETTLE_MS || !helpShown('c'))
        }, 30, 980, 50)
        expect(samples.length).toBe(20)
        expect(samples.every(s => s)).toBe(true)
        w.unmount()
    })

    it('k3 presses and focus inside the trigger or the box keep it open; a press outside closes it', async () => {
        const w = mountTip()
        const outside = document.createElement('div')
        document.body.appendChild(outside)
        const trigger = triggers()[0]
        await tap(trigger, 20)
        trigger.focus()
        await advance(500)
        expect(open(w)).toBe(true)

        pointer(el('c-t'), 'pointerdown', 'touch')
        await advance(500)
        expect(open(w)).toBe(true)

        pointer(el('c'), 'pointerdown', 'touch')
        await advance(500)
        expect(open(w)).toBe(true)

        pointer(box(), 'pointerdown', 'touch')
        await advance(500)
        expect(open(w)).toBe(true)

        // What a tap on the box does in a browser: the box has no tabindex, so focus goes to the body.
        pointer(el('c'), 'pointerdown', 'touch')
        trigger.dispatchEvent(new window.FocusEvent('blur', { relatedTarget: null }))
        trigger.dispatchEvent(new window.FocusEvent('focusout', { relatedTarget: null, bubbles: true }))
        document.body.focus()
        await advance(500)
        expect(open(w)).toBe(true)

        el('c').setAttribute('tabindex', '-1')
        el('c').focus()
        await advance(500)
        expect(open(w)).toBe(true)

        pointer(outside, 'pointerdown', 'touch')
        await nextTick()
        await expectClosed(w)
        w.unmount()
    })

    it('k4 opening a second help closes the first', async () => {
        const w = mountPair()
        const [first, second] = triggers()
        await tap(first, 20)
        first.focus()
        await advance(100)
        expect(open(w, 'c1', 0)).toBe(true)

        pointer(second, 'pointerdown', 'touch')
        await tap(second, 20)
        second.focus()
        expect(stateOpen(w, 0)).toBe(false)
        expect(open(w, 'c2', 1)).toBe(true)
        await advance(HELP_LEAVE_SETTLE_MS)
        expect(stateOpen(w, 0)).toBe(false)
        expect(helpShown('c1')).toBe(false)
        expect(open(w, 'c2', 1)).toBe(true)
        w.unmount()
    })

    it('k5 Escape closes a pinned or a hovered help; focus moving to another element closes a pinned one', async () => {
        // (a) opened by Enter, closed by Escape on the document.
        let w = mountTip()
        let trigger = triggers()[0]
        trigger.focus()
        key(trigger, 'Enter')
        await advance(0)
        expect(open(w)).toBe(true)
        key(document, 'Escape')
        await advance(0)
        await expectClosed(w)
        w.unmount()

        // (b) opened by hover, never focused: Escape closes it and it stays closed while the pointer rests.
        document.body.innerHTML = ''
        w = mountTip()
        trigger = triggers()[0]
        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        expect(open(w)).toBe(true)
        key(document, 'Escape')
        await advance(0)
        await expectClosed(w)
        expect((await sampleShown(() => neverOpen(w), 50, 500, 50)).every(s => s)).toBe(true)
        w.unmount()

        // (c) Tab away: focus lands on a button outside.
        document.body.innerHTML = ''
        w = mountPair()
        trigger = triggers()[0]
        await tap(trigger, 20)
        trigger.focus()
        await advance(100)
        expect(open(w, 'c1', 0)).toBe(true)
        el('out').focus()
        await advance(0)
        await expectClosed(w, 'c1', 0)
        w.unmount()

        // (d) hovered and pinned: focus away unpins, the hover keeps it until the mouse leaves.
        document.body.innerHTML = ''
        w = mountPair()
        trigger = triggers()[0]
        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        trigger.focus()
        key(trigger, 'Enter')
        await advance(0)
        expect(open(w, 'c1', 0)).toBe(true)
        el('out').focus()
        await advance(500)
        expect(triggers()[0].getAttribute('aria-expanded')).toBe('true')
        hoverOut(trigger)
        await advance(HELP_HOVER_HIDE_MS)
        await expectClosed(w, 'c1', 0)
        w.unmount()
    })

    it('k6 a mouse hovers it with naive-ui timing, and the box keeps it alive', async () => {
        const w = mountTip()
        const trigger = triggers()[0]
        hoverIn(trigger)
        await advance(50)
        expect(neverOpen(w)).toBe(true)
        await advance(HELP_HOVER_DELAY_MS - 50)
        expect(open(w)).toBe(true)
        hoverOut(trigger)
        await advance(50)
        expect(open(w)).toBe(true)
        await advance(HELP_HOVER_HIDE_MS - 50)
        await expectClosed(w)

        // Leave the trigger for the popover body (its padding, not the content span).
        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        expect(open(w)).toBe(true)
        hoverOut(trigger)
        await advance(30)
        pointer(box(), 'pointerenter', MOUSE_POINTER_TYPE)
        await advance(500)
        expect(open(w)).toBe(true)
        pointer(box(), 'pointerleave', MOUSE_POINTER_TYPE)
        await advance(HELP_HOVER_HIDE_MS)
        await expectClosed(w)

        // Leave and come back within the hide time: never a closed sample.
        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        expect(open(w)).toBe(true)
        hoverOut(trigger)
        const samples: boolean[] = []
        for (let t = 10; t <= 300; t += 10) {
            await advance(10)
            if (t === 50) hoverIn(trigger)
            samples.push(open(w))
        }
        expect(samples.every(s => s)).toBe(true)
        w.unmount()
    })

    it('k7 a mouse click pins it after the pointer leaves; a second click unpins it', async () => {
        const w = mountTip()
        const trigger = triggers()[0]
        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        click(trigger)
        hoverOut(trigger)
        await advance(1000)
        expect(open(w)).toBe(true)

        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        click(trigger)
        await advance(0)
        expect(open(w)).toBe(true)
        hoverOut(trigger)
        await advance(HELP_HOVER_HIDE_MS - 50)
        expect(open(w)).toBe(true)
        await advance(50)
        await expectClosed(w)
        w.unmount()
    })

    it('k8 touch and pen pointer events and a bare mouseenter never open it', async () => {
        const w = mountTip()
        const trigger = triggers()[0]
        for (const pointerType of ['touch', 'pen']) {
            pointer(trigger, 'pointerenter', pointerType)
            expect((await sampleShown(() => neverOpen(w), 50, 500, 50)).every(s => s)).toBe(true)
            pointer(trigger, 'pointerleave', pointerType)
            expect((await sampleShown(() => neverOpen(w), 50, 500, 50)).every(s => s)).toBe(true)
        }
        trigger.dispatchEvent(new window.MouseEvent('mouseenter'))
        expect((await sampleShown(() => neverOpen(w), 50, 500, 50)).every(s => s)).toBe(true)
        w.unmount()
    })

    it('k9 the trigger is a button: Enter and Space toggle it, focus alone does not open it', async () => {
        let w = mountTip()
        let trigger = triggers()[0]
        expect(trigger.getAttribute('tabindex')).toBe('0')
        expect(trigger.getAttribute('role')).toBe('button')
        expect(trigger.getAttribute('aria-expanded')).toBe('false')
        expect(trigger.hasAttribute('aria-describedby')).toBe(false)

        key(trigger, 'Enter')
        await advance(0)
        expect(open(w)).toBe(true)
        const contentWrapper = el('c').parentElement!
        expect(trigger.getAttribute('aria-describedby')).toBe(contentWrapper.id)
        expect(contentWrapper.id).not.toBe('')

        key(trigger, 'Enter')
        await advance(0)
        expect(trigger.getAttribute('aria-expanded')).toBe('false')
        expect(trigger.hasAttribute('aria-describedby')).toBe(false)

        const space = key(trigger, ' ')
        await advance(0)
        expect(space.defaultPrevented).toBe(true)
        expect(open(w)).toBe(true)
        w.unmount()

        document.body.innerHTML = ''
        w = mountTip()
        trigger = triggers()[0]
        trigger.focus()
        expect(document.activeElement).toBe(trigger)
        expect((await sampleShown(() => neverOpen(w), 50, 500, 50)).every(s => s)).toBe(true)
        w.unmount()
    })

    it('k10 manual NTooltip with the bounded width; the content scrolls in a bounded height', async () => {
        for (const content of ['C', 'x'.repeat(2000)]) {
            document.body.innerHTML = ''
            const w = mountTip(content)
            const tooltip = w.findComponent(NTooltip)
            expect(tooltip.props('trigger')).toBe('manual')
            expect(tooltip.vm.$attrs.style).toBe(HELP_TOOLTIP_STYLE)
            key(triggers()[0], 'Enter')
            await advance(0)
            const contentWrapper = el('c').parentElement!
            expect(contentWrapper.tagName).toBe('DIV')
            expect(contentWrapper.getAttribute('style')).toBe(HELP_CONTENT_STYLE)
            expect(contentWrapper.getAttribute('style')).toContain('max-height: min(50vh, 320px)')
            expect(contentWrapper.getAttribute('style')).toContain('overflow-y: auto')
            expect(contentWrapper.getAttribute('style')).toContain('overflow-wrap: anywhere')
            expect(tooltip.vm.$attrs['data-safety-help-box']).toBe(contentWrapper.id)
            expect(box().getAttribute('data-safety-help-box')).toBe(contentWrapper.id)
            expect(box().contains(contentWrapper)).toBe(true)
            w.unmount()
        }
    })

    it('k11 the document listeners live only while needed, and nothing is left after unmount', async () => {
        const add = vi.spyOn(document, 'addEventListener')
        const remove = vi.spyOn(document, 'removeEventListener')
        const TYPES = ['pointerdown', 'focusin', 'keydown']
        const calls = (spy: any) => spy.mock.calls.filter((c: any[]) => TYPES.includes(c[0]))
            .map((c: any[]) => [c[0], c[1], c[2] === true])
        const reset = () => { add.mockClear(); remove.mockClear() }

        const w = mountTip()
        const trigger = triggers()[0]
        hoverIn(trigger)
        await advance(HELP_HOVER_DELAY_MS)
        expect(calls(add).map((c: any[]) => c[0])).toEqual(['keydown'])
        const keydown = calls(add)[0][1]
        hoverOut(trigger)
        await advance(HELP_HOVER_HIDE_MS)
        expect(calls(remove)).toEqual([['keydown', keydown, false]])
        reset()

        await tap(trigger, 20)
        const added = calls(add)
        expect(added.map((c: any[]) => c[0]).sort()).toEqual(['focusin', 'keydown', 'pointerdown'])
        expect(added.filter((c: any[]) => c[0] !== 'keydown').every((c: any[]) => c[2])).toBe(true)
        await tap(trigger, 20)
        expect(calls(remove).map((c: any[]) => c[1]).sort()).toEqual(added.map((c: any[]) => c[1]).sort())
        reset()

        await tap(trigger, 20)
        const again = calls(add)
        expect(again.length).toBe(3)
        // No blur handler of SafetyHelpTip on the trigger wrapper: its template binds none, and a blur while
        // pinned changes nothing. (naive-ui appends its own trigger handlers, onBlur among them, to the
        // trigger vnode; in manual mode they return at once.)
        expect(SAFETY_HELP_TIP_SOURCE).not.toMatch(/blur/i)
        trigger.dispatchEvent(new window.FocusEvent('blur', { relatedTarget: null }))
        trigger.dispatchEvent(new window.FocusEvent('focusout', { relatedTarget: null, bubbles: true }))
        await advance(500)
        expect(open(w)).toBe(true)
        w.unmount()
        expect(calls(remove).map((c: any[]) => c[1]).sort()).toEqual(again.map((c: any[]) => c[1]).sort())
        expect(vi.getTimerCount()).toBe(0)
    })

    it('k12 a mouse press and click inside the box keep a pinned help; a hovered one still closes on leaving', async () => {
        for (const pinFirst of [true, false]) {
            document.body.innerHTML = ''
            const w = mountTip()
            const trigger = triggers()[0]
            hoverIn(trigger)
            await advance(HELP_HOVER_DELAY_MS)
            if (pinFirst) click(trigger)
            hoverOut(trigger)
            await advance(30)
            pointer(box(), 'pointerenter', MOUSE_POINTER_TYPE)
            pointer(el('c'), 'pointerdown', MOUSE_POINTER_TYPE)
            document.body.focus()
            click(el('c'))
            await advance(0)
            expect(open(w)).toBe(true)
            pointer(box(), 'pointerleave', MOUSE_POINTER_TYPE)
            if (pinFirst) {
                await advance(1000)
                expect(open(w)).toBe(true)
            } else {
                await advance(HELP_HOVER_HIDE_MS)
                await expectClosed(w)
            }
            w.unmount()
        }
    })
})
