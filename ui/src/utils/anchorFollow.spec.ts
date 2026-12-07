// @vitest-environment happy-dom
//
// FDAW-240 U-1 (FDAW-239 Finding 2): followAnchor scrolls the heading in the next frame and again after DOM changes,
// one scroll per frame, until the user acts, the window ends or the caller stops. happy-dom lays nothing out, so the
// cases count scrollIntoView calls and the element they were made on.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { ANCHOR_FOLLOW_MS, ANCHOR_FOLLOW_STOP_EVENTS, followAnchor } from './anchorFollow'

let queue: Array<() => void> = []
function frame (fn: () => void): () => void {
    queue.push(fn)
    return () => { queue = queue.filter((f) => f !== fn) }
}
function flush () {
    const run = queue
    queue = []
    for (const fn of run) fn()
}
const microtask = () => Promise.resolve()

let scroll: any
let stops: Array<() => void> = []
const follow = (id: string, root?: Node) => {
    const stop = followAnchor(id, { frame, root })
    stops.push(stop)
    return stop
}
const scrolledIds = () => scroll.mock.contexts.map((el: HTMLElement) => el.id)

beforeEach(() => {
    queue = []
    document.body.innerHTML = ''
    vi.useFakeTimers()
    scroll = vi.spyOn(HTMLElement.prototype, 'scrollIntoView').mockImplementation(() => {})
})
afterEach(() => {
    for (const stop of stops) stop()
    stops = []
    scroll.mockRestore()
    vi.restoreAllMocks()
    vi.useRealTimers()
})

function addTarget () {
    const t = document.createElement('h5')
    t.id = 't'
    document.body.appendChild(t)
    return t
}

describe('followAnchor (FDAW-240 U-1)', () => {
    it('(a) target present: nothing before the frame, then one scroll on #t with no argument', () => {
        addTarget()
        follow('t')
        expect(scroll).not.toHaveBeenCalled()
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        expect(scrolledIds()).toEqual(['t'])
        expect(scroll.mock.calls[0]).toEqual([])
    })

    it('(b) target absent at start: no scroll and no throw; appended later, it is scrolled to', async () => {
        follow('t')
        expect(() => flush()).not.toThrow()
        expect(scroll).not.toHaveBeenCalled()
        addTarget()
        await microtask()
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        expect(scrolledIds()).toEqual(['t'])
    })

    it('(c) a pane that renders late above the heading: the heading is scrolled to again', async () => {
        const late = ref(false)
        const Page = defineComponent({
            setup () {
                return () => h('div', [
                    late.value ? h('div', { 'data-testid': 'late', style: 'height:1300px' }, 'package settings') : null,
                    h('h5', { id: 't' }, 'Heading'),
                ])
            },
        })
        const w = mount(Page, { attachTo: document.body })
        follow('t')
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        await Promise.resolve()
        late.value = true
        await nextTick()
        await microtask()
        flush()
        expect(w.find('[data-testid="late"]').exists()).toBe(true)
        expect(scroll).toHaveBeenCalledTimes(2)
        expect(scrolledIds()).toEqual(['t', 't'])
        w.unmount()
    })

    it('(d) a burst of mutations before one frame gives one scroll', async () => {
        addTarget()
        follow('t')
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        for (let i = 0; i < 20; i++) document.body.appendChild(document.createElement('div'))
        await microtask()
        flush()
        expect(scroll).toHaveBeenCalledTimes(2)
    })

    it.each(ANCHOR_FOLLOW_STOP_EVENTS.map((e) => [e]))('(e) the user acts (%s): no further scroll, every listener removed', async (type) => {
        const removed = vi.spyOn(window, 'removeEventListener')
        addTarget()
        follow('t')
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        window.dispatchEvent(new Event(type))
        document.body.appendChild(document.createElement('div'))
        await microtask()
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        expect(removed.mock.calls.map((c) => c[0]).sort()).toEqual([...ANCHOR_FOLLOW_STOP_EVENTS].sort())
    })

    it('(f) the window ends: a mutation at ANCHOR_FOLLOW_MS - 1 still scrolls, after ANCHOR_FOLLOW_MS none does', async () => {
        addTarget()
        follow('t')
        flush()
        vi.advanceTimersByTime(ANCHOR_FOLLOW_MS - 1)
        document.body.appendChild(document.createElement('div'))
        await microtask()
        flush()
        expect(scroll).toHaveBeenCalledTimes(2)
        vi.advanceTimersByTime(1)
        document.body.appendChild(document.createElement('div'))
        await microtask()
        flush()
        expect(scroll).toHaveBeenCalledTimes(2)
    })

    it('(g) the caller stops: a pending frame is cancelled, and a second stop does not throw', async () => {
        addTarget()
        const stop = follow('t')
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        document.body.appendChild(document.createElement('div'))
        await microtask()
        expect(queue).toHaveLength(1)
        stop()
        flush()
        expect(scroll).toHaveBeenCalledTimes(1)
        expect(() => stop()).not.toThrow()
    })
})
