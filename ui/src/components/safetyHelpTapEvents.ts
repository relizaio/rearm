// Test helper for the Safety help tooltips (SAFE-82), imported only by specs.
//
// tap() dispatches what a phone browser sends for one tap (measured in Chromium mobile emulation, SAFE-81
// report-2 F-1): touch pointer events, touchend, the compatibility mouse events and click, and then, after
// leaveAfterMs, the compatibility mouseout and mouseleave that closed naive-ui's hover tooltips at once.
// Every timer advance is async: Vue applies a state change in a microtask.
import { vi } from 'vitest'

// Time (ms) after a close until a naive-ui tooltip body is hidden. In a browser the leave transition ends on
// Vue's fallback timer about 335 ms after the close (two frames, then 300 ms for the slowest listed property);
// under test-utils' Transition stub it is at once. 400 holds in every case.
export const HELP_LEAVE_SETTLE_MS = 400

function pointer (el: Element, type: string, pointerType: string, bubbles: boolean) {
    el.dispatchEvent(new window.PointerEvent(type, { pointerType, bubbles, cancelable: true }))
}

function mouse (el: Element, type: string, bubbles: boolean) {
    el.dispatchEvent(new window.MouseEvent(type, { bubbles, cancelable: true }))
}

export async function tap (el: Element, leaveAfterMs: number) {
    pointer(el, 'pointerenter', 'touch', false)
    pointer(el, 'pointerdown', 'touch', true)
    pointer(el, 'pointerup', 'touch', true)
    pointer(el, 'pointerleave', 'touch', false)
    el.dispatchEvent(new window.TouchEvent('touchend', { bubbles: true, cancelable: true }))
    mouse(el, 'mouseover', true)
    mouse(el, 'mouseenter', false)
    mouse(el, 'mousedown', true)
    mouse(el, 'mouseup', true)
    mouse(el, 'click', true)
    await vi.advanceTimersByTimeAsync(leaveAfterMs)
    mouse(el, 'mouseout', true)
    mouse(el, 'mouseleave', false)
}

export function hoverIn (el: Element) {
    pointer(el, 'pointerenter', 'mouse', false)
    mouse(el, 'mouseenter', false)
}

export function hoverOut (el: Element) {
    pointer(el, 'pointerleave', 'mouse', false)
    mouse(el, 'mouseleave', false)
}

// Shown: the element is in the document and neither it nor an ancestor up to the body is display none
// (a closed naive-ui tooltip keeps its body node, hidden by v-show).
function shownFrom (el: Element | null): boolean {
    if (!el || !el.isConnected) return false
    for (let e: Element | null = el; e && e !== document.body; e = e.parentElement) {
        if (window.getComputedStyle(e).display === 'none') return false
    }
    return true
}

export function helpShown (contentTestId: string): boolean {
    return shownFrom(document.querySelector(`[data-testid="${contentTestId}"]`))
}

// The deepest element whose text contains the given text.
export function helpShownByText (text: string): boolean {
    const all = Array.from(document.body.querySelectorAll('*')).filter(e => (e.textContent ?? '').includes(text))
    const deepest = all.filter(e => !Array.from(e.children).some(c => (c.textContent ?? '').includes(text)))
    return deepest.length > 0 && deepest.some(e => shownFrom(e))
}

// Advances fake timers to fromMs after the call, then by stepMs up to toMs, and returns every check() result.
export async function sampleShown (check: () => boolean, fromMs: number, toMs: number, stepMs: number): Promise<boolean[]> {
    const out: boolean[] = []
    await vi.advanceTimersByTimeAsync(fromMs)
    out.push(check())
    for (let t = fromMs + stepMs; t <= toMs; t += stepMs) {
        await vi.advanceTimersByTimeAsync(stepMs)
        out.push(check())
    }
    return out
}
