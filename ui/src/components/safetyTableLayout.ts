import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'

// The two layouts of the Safety Context tables (levels table and proposals table).
export const TABLE_LAYOUTS = ['WIDE', 'NARROW'] as const
export type TableLayout = typeof TABLE_LAYOUTS[number]

// Window width (px) from which the action column is pinned and the Component column is COMPONENT_WIDTH_WIDE wide.
export const WIDE_LAYOUT_MIN_WIDTH = 768
// The wide-screen width (px) of the Component column of the levels and proposals tables: a purl of about 48
// characters fits one line; a longer one wraps and is never cut.
export const COMPONENT_WIDTH_WIDE = 360
// Component column width below WIDE_LAYOUT_MIN_WIDTH.
export const COMPONENT_WIDTH_NARROW = 180

const COMPONENT_KEY = 'componentPurl'

// NARROW for a finite width above 0 and below the breakpoint; WIDE otherwise, so a width the
// browser could not report keeps the wide layout.
export function tableLayoutFor (windowWidth: number): TableLayout {
    return Number.isFinite(windowWidth) && windowWidth > 0 && windowWidth < WIDE_LAYOUT_MIN_WIDTH ? 'NARROW' : 'WIDE'
}

// WIDE: the same array. NARROW: a new array in the same order in which no column is fixed and the
// Component column is COMPONENT_WIDTH_NARROW wide; untouched columns are the same objects. The input
// array and its objects are never modified.
export function layoutColumns<T extends { key?: string, fixed?: string, width?: number }> (cols: T[], layout: TableLayout): T[] {
    if (layout === 'WIDE') return cols
    return cols.map((col) => {
        const isComponent = col.key === COMPONENT_KEY
        if (!('fixed' in col) && !isComponent) return col
        const copy = { ...col }
        delete copy.fixed
        if (isComponent) copy.width = COMPONENT_WIDTH_NARROW
        return copy
    })
}

// The layout for the current window width, following window resizes while the component is mounted.
export function useTableLayout (): Ref<TableLayout> {
    const layout = ref<TableLayout>(tableLayoutFor(window.innerWidth))
    const onResize = () => { layout.value = tableLayoutFor(window.innerWidth) }
    onMounted(() => {
        onResize()
        window.addEventListener('resize', onResize)
    })
    onBeforeUnmount(() => window.removeEventListener('resize', onResize))
    return layout
}
