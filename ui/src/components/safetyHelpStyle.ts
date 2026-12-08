// Widths of the help tooltips and rule popovers on the Safety Context tab (SAFE-69 F-1, F-2).
//
// naive-ui anchors a tooltip or popover at its trigger and never shifts it inside the window: when the
// centred box does not fit, it lines the box up with one edge of the trigger, on the side with more
// room. That side always has at least half the window, so a box no wider than half the window minus a
// margin stays on screen wherever its trigger sits. On a wide window the fixed cap applies instead.
// box-sizing keeps the padding inside the cap.
//
// The help tooltips (SafetyHelpTip.vue, SAFE-82) open on hover with a mouse and on a tap or click, stay open
// until closed (a second tap or click, a press elsewhere, Escape), and scroll inside a bounded height.

// Cap (px) of a help tooltip (Change, Status and Why help, the class detail).
export const HELP_TOOLTIP_MAX_WIDTH = 420
// Cap (px) of a rule popover (How levels apply, About this comparison) on a wide window.
export const RULES_POPOVER_MAX_WIDTH = 480
// Room (px) kept free inside half of the window, for a scroll bar and the box shadow.
export const HELP_VIEWPORT_MARGIN = 16

function boundedStyle (cap: number): string {
    return `max-width: min(${cap}px, calc(50vw - ${HELP_VIEWPORT_MARGIN}px)); box-sizing: border-box;`
}

export const HELP_TOOLTIP_STYLE = boundedStyle(HELP_TOOLTIP_MAX_WIDTH)
export const RULES_POPOVER_STYLE = boundedStyle(RULES_POPOVER_MAX_WIDTH)

// The largest box width (px) a style above allows in a window this wide.
export function boundedWidthAt (cap: number, windowWidth: number): number {
    return Math.min(cap, windowWidth / 2 - HELP_VIEWPORT_MARGIN)
}

// Header cells of the class table: naive-ui gives table headers white-space: nowrap, so a long header
// would be cut at phone width instead of wrapping (SAFE-69 F-3).
export const CLASS_TABLE_CELL_STYLE = 'overflow-wrap: anywhere;'
export const CLASS_TABLE_HEADER_STYLE = 'overflow-wrap: anywhere; white-space: normal;'

// Delay (ms) from a mouse entering a help trigger to the help showing (naive-ui's default tooltip delay).
export const HELP_HOVER_DELAY_MS = 100
// Delay (ms) from a mouse leaving a help trigger or box to the help hiding (naive-ui's default duration).
export const HELP_HOVER_HIDE_MS = 100
// The only pointer type that hovers; touch and pen act through click (a tap) instead.
export const MOUSE_POINTER_TYPE = 'mouse'
// Content of a help tooltip: a long text wraps (a purl too) and scrolls inside a bounded height.
export const HELP_CONTENT_STYLE = 'display: block; max-height: min(50vh, 320px); overflow-y: auto; overflow-wrap: anywhere;'
