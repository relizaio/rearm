// @vitest-environment happy-dom
//
// The Safety Context tables drop the right pin and use a narrower Component column below a 768 px
// window, and follow the window width without a reload.
import { afterEach, describe, expect, it } from 'vitest'
import { defineComponent, h, nextTick, type Ref } from 'vue'
import { mount } from '@vue/test-utils'
import {
    COMPONENT_WIDTH_NARROW, COMPONENT_WIDTH_WIDE, WIDE_LAYOUT_MIN_WIDTH, layoutColumns, tableLayoutFor, useTableLayout, type TableLayout
} from './safetyTableLayout'

function setWidth (px: number) {
    (window as any).happyDOM.setViewport({ width: px, height: 800 })
}

describe('SAFE-40 safetyTableLayout', () => {
    afterEach(() => { (window as any).happyDOM.setViewport({ width: 1024, height: 768 }) })

    it('t1 (SAFE-69) the Component column is 360 px wide on wide screens and 180 px on narrow ones', () => {
        expect(COMPONENT_WIDTH_WIDE).toBe(360)
        expect(COMPONENT_WIDTH_NARROW).toBe(180)
        const cols = [{ key: 'componentPurl', width: COMPONENT_WIDTH_WIDE }, { key: 'x', width: 10, fixed: 'right' }]
        expect(layoutColumns(cols, 'WIDE')[0].width).toBe(360)
        expect(layoutColumns(cols, 'NARROW')[0].width).toBe(180)
    })

    it('u1 tableLayoutFor is NARROW exactly for a finite width above 0 and below 768', () => {
        expect(WIDE_LAYOUT_MIN_WIDTH).toBe(768)
        expect(COMPONENT_WIDTH_NARROW).toBe(180)
        const cases: Array<[number, TableLayout]> = [
            [320, 'NARROW'], [375, 'NARROW'], [767, 'NARROW'], [767.5, 'NARROW'],
            [768, 'WIDE'], [1024, 'WIDE'], [1280, 'WIDE'], [1440, 'WIDE'],
            [0, 'WIDE'], [-1, 'WIDE'], [NaN, 'WIDE'], [Infinity, 'WIDE']
        ]
        for (const [w, expected] of cases) expect([w, tableLayoutFor(w)]).toEqual([w, expected])
    })

    it('u2 layoutColumns keeps WIDE as is and derives NARROW without touching its input', () => {
        const selection: any = { type: 'selection' }
        const component: any = { key: 'componentPurl', width: 260 }
        const asset: any = { key: 'assetRefId', width: 110 }
        const actions: any = { key: 'actions', width: 170, fixed: 'right' }
        const cols: any[] = [selection, component, asset, actions]
        const copy = JSON.parse(JSON.stringify(cols))

        expect(layoutColumns(cols, 'WIDE')).toBe(cols)

        const narrow: any[] = layoutColumns(cols, 'NARROW')
        expect(narrow).not.toBe(cols)
        expect(narrow.map((c: any) => c.key)).toEqual([undefined, 'componentPurl', 'assetRefId', 'actions'])
        expect(narrow[0]).toBe(selection)
        expect(narrow[2]).toBe(asset)
        expect(narrow[1].width).toBe(180)
        expect('fixed' in narrow[1]).toBe(false)
        expect(narrow[3].width).toBe(170)
        expect('fixed' in narrow[3]).toBe(false)

        expect(cols).toEqual(copy)
        expect(cols[0]).toBe(selection)
        expect(cols[1]).toBe(component)
        expect(cols[3]).toBe(actions)
        expect(actions.fixed).toBe('right')
        expect(component.width).toBe(260)
    })

    it('u3 useTableLayout: first render, follows resize, listener removed on unmount', async () => {
        let exposed: Ref<TableLayout> | undefined
        const Host = defineComponent({
            setup () {
                const layout = useTableLayout()
                exposed = layout
                return () => h('span', layout.value)
            }
        })

        setWidth(375)
        const narrow = mount(Host)
        expect(narrow.text()).toBe('NARROW')
        narrow.unmount()

        setWidth(1280)
        const w = mount(Host)
        expect(w.text()).toBe('WIDE')
        setWidth(375)
        await nextTick()
        expect(w.text()).toBe('NARROW')
        setWidth(1280)
        await nextTick()
        expect(w.text()).toBe('WIDE')

        w.unmount()
        setWidth(375)
        await nextTick()
        expect(exposed!.value).toBe('WIDE')
    })
})
