// FDAW-240 3.1 (FDAW-239 Finding 2): a deep link to a heading on a page whose blocks render after mount. The heading is
// scrolled into view in the next frame and again after every DOM change, so content that renders above it later does
// not push it out of view, until the user acts (wheel, touch, key, pointer), the window ends, or the caller stops.
// No position is compared: re-scrolling a heading already at the top changes nothing on screen.

export const ANCHOR_FOLLOW_MS = 10000
export const ANCHOR_FOLLOW_STOP_EVENTS = ['wheel', 'touchstart', 'keydown', 'pointerdown'] as const

export interface AnchorFollowOptions {
    /** the observed subtree; default document.body */
    root?: Node
    /** default ANCHOR_FOLLOW_MS */
    windowMs?: number
    /** schedules fn once and returns its cancel; default requestAnimationFrame, else setTimeout(fn, 0) */
    frame?: (fn: () => void) => () => void
}

function defaultFrame (fn: () => void): () => void {
    if (typeof requestAnimationFrame === 'function') {
        const handle = requestAnimationFrame(() => fn())
        return () => cancelAnimationFrame(handle)
    }
    const handle = setTimeout(fn, 0)
    return () => clearTimeout(handle)
}

/** Scrolls #id into view (block start) now, and again after each DOM change, until stop. Returns stop (idempotent). */
export function followAnchor (id: string, opts: AnchorFollowOptions = {}): () => void {
    const root = opts.root ?? document.body
    const windowMs = opts.windowMs ?? ANCHOR_FOLLOW_MS
    const frame = opts.frame ?? defaultFrame
    let stopped = false
    let cancelPending: (() => void) | null = null

    function scrollNow () {
        document.getElementById(id)?.scrollIntoView()
    }
    function schedule () {
        if (stopped || cancelPending) return
        cancelPending = frame(() => {
            cancelPending = null
            if (!stopped) scrollNow()
        })
    }

    const observer = new MutationObserver(() => schedule())
    const listenerOptions: AddEventListenerOptions = { capture: true, passive: true }
    const onUser = () => stop()
    const timer = setTimeout(() => stop(), windowMs)

    function stop () {
        if (stopped) return
        stopped = true
        observer.disconnect()
        for (const type of ANCHOR_FOLLOW_STOP_EVENTS) window.removeEventListener(type, onUser, listenerOptions)
        clearTimeout(timer)
        if (cancelPending) {
            cancelPending()
            cancelPending = null
        }
    }

    for (const type of ANCHOR_FOLLOW_STOP_EVENTS) window.addEventListener(type, onUser, listenerOptions)
    observer.observe(root, { childList: true, subtree: true, attributes: true, characterData: true })
    schedule()
    return stop
}
