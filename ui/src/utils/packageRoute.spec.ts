// @vitest-environment happy-dom
//
// FDAW-24 row 12: the package URL of the release page (3.4). The pure helpers, and usePackageRoute mounted in a small
// host on a memory router: the query opens Regulatory only on the routed page, a same-path query change opens it
// without a remount (F-4), a request waits for the tab to show, and the tab switches write the query back by replace.
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, ref } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter, RouterView, useRoute, useRouter } from 'vue-router'
import {
    isRoutedReleaseView, packageQueryAfterTabSwitch, packageQueryOfVersion, regulatoryTabFromQuery, selectedKindOf,
    selectedVersionOf, usePackageRoute,
} from './packageRoute'

const routed = (query: Record<string, any>, name = 'ReleaseView') => ({ name, query })

describe('the pure helpers', () => {
    it('only the routed ReleaseView, never one mounted with a uuidprop, reads the query; only tab=regulatory asks', () => {
        expect(isRoutedReleaseView(routed({}))).toBe(true)
        expect(isRoutedReleaseView(routed({}), 'r9')).toBe(false)
        expect(isRoutedReleaseView(routed({}, 'BranchView'))).toBe(false)
        expect(regulatoryTabFromQuery(routed({ tab: 'regulatory' }))).toBe(true)
        expect(regulatoryTabFromQuery(routed({ tab: 'regulatory' }), 'r9')).toBe(false)
        expect(regulatoryTabFromQuery(routed({ tab: 'vex' }))).toBe(false)
        expect(regulatoryTabFromQuery(routed({ tab: ['regulatory'] }))).toBe(false)
        expect(regulatoryTabFromQuery(routed({}))).toBe(false)
    })

    it('entering Regulatory sets tab and keeps the rest; leaving drops tab, kind and version and keeps other keys', () => {
        expect(packageQueryAfterTabSwitch({ componentSettingsView: 'x' }, 'regulatory')).toEqual({ componentSettingsView: 'x', tab: 'regulatory' })
        expect(packageQueryAfterTabSwitch({ tab: 'regulatory', kind: 'FDA_PREMARKET', version: '2', componentSettingsView: 'x' }, 'components'))
            .toEqual({ componentSettingsView: 'x' })
        // another page's tab key is not this composable's
        expect(packageQueryAfterTabSwitch({ tab: 'vex' }, 'components')).toEqual({ tab: 'vex' })
        expect(packageQueryAfterTabSwitch(null, 'components')).toEqual({})
    })

    it('the kind and the version the route names; a version that is not a positive integer is none', () => {
        expect(selectedKindOf(routed({ kind: 'FDA_PREMARKET' }))).toBe('FDA_PREMARKET')
        expect(selectedKindOf(routed({ kind: '' }))).toBeNull()
        expect(selectedKindOf(routed({}))).toBeNull()
        expect(selectedVersionOf(routed({ version: '2' }))).toBe(2)
        for (const v of ['0', '-1', '1.5', 'NaN', 'abc', '']) expect([v, selectedVersionOf(routed({ version: v }))]).toEqual([v, null])
        expect(packageQueryOfVersion({ a: '1' }, 'FDA_PREMARKET', 3)).toEqual({ a: '1', tab: 'regulatory', kind: 'FDA_PREMARKET', version: '3' })
    })
})

describe('usePackageRoute in a host on a memory router (3.4, F-4)', () => {
    async function host (path: string, opts: { shown?: boolean, uuidprop?: string | null } = {}) {
        const open = vi.fn()
        const shown = ref(opts.shown ?? true)
        const activeTab = ref('components')
        let api: any
        let mounts = 0
        const Host = defineComponent({
            setup () {
                mounts++
                api = usePackageRoute({ route: useRoute(), router: useRouter(), uuidprop: opts.uuidprop ?? null,
                    regulatoryTabShown: shown, activeTab, open })
                return () => h('div')
            },
        })
        const router = createRouter({ history: createMemoryHistory(), routes: [
            { path: '/release/show/:uuid', name: 'ReleaseView', component: Host },
        ] })
        await router.push(path)
        await router.isReady()
        const App = defineComponent({ render: () => h(RouterView) })
        const w = mount(App, { global: { plugins: [router] } })
        await flushPromises()
        return { w, router, open, shown, activeTab, api: () => api, mounts: () => mounts }
    }

    it('tab=regulatory opens Regulatory once on the routed page', async () => {
        const t = await host('/release/show/r1?tab=regulatory')
        expect(t.activeTab.value).toBe('regulatory')
        expect(t.open).toHaveBeenCalledTimes(1)
        t.w.unmount()
    })

    it('with a uuidprop, or another tab value, nothing opens', async () => {
        let t = await host('/release/show/r1?tab=regulatory', { uuidprop: 'r1' })
        expect(t.activeTab.value).toBe('components')
        expect(t.open).not.toHaveBeenCalled()
        t.w.unmount()
        t = await host('/release/show/r1?tab=vex')
        expect(t.activeTab.value).toBe('components')
        expect(t.open).not.toHaveBeenCalled()
        t.w.unmount()
    })

    it('F-4: a same-path push with the package query opens Regulatory without a remount', async () => {
        const t = await host('/release/show/r1')
        expect(t.open).not.toHaveBeenCalled()
        await t.router.push('/release/show/r1?tab=regulatory&kind=FDA_PREMARKET&version=1')
        await flushPromises()
        expect(t.mounts()).toBe(1)
        expect(t.activeTab.value).toBe('regulatory')
        expect(t.open).toHaveBeenCalledTimes(1)
        t.w.unmount()
    })

    it('F-4: the same push while the tab is not shown opens it when the tab shows', async () => {
        const t = await host('/release/show/r1', { shown: false })
        await t.router.push('/release/show/r1?tab=regulatory&kind=FDA_PREMARKET&version=1')
        await flushPromises()
        expect(t.open).not.toHaveBeenCalled()
        expect(t.activeTab.value).toBe('components')
        t.shown.value = true
        await nextTick()
        expect(t.activeTab.value).toBe('regulatory')
        expect(t.open).toHaveBeenCalledTimes(1)
        t.w.unmount()
    })

    it('a tab the user picks before the tab shows wins over the waiting request', async () => {
        const t = await host('/release/show/r1?tab=regulatory', { shown: false })
        t.activeTab.value = 'components'
        t.api().followTab('components')
        await flushPromises()
        t.shown.value = true
        await nextTick()
        expect(t.open).not.toHaveBeenCalled()
        expect(t.activeTab.value).toBe('components')
        t.w.unmount()
    })

    it('following: entering and leaving Regulatory replace the query; a version pick names the kind and version', async () => {
        const t = await host('/release/show/r1?componentSettingsView=x')
        const replace = vi.spyOn(t.router, 'replace')
        const push = vi.spyOn(t.router, 'push')
        t.api().followTab('regulatory')
        await flushPromises()
        expect(t.router.currentRoute.value.query).toEqual({ componentSettingsView: 'x', tab: 'regulatory' })
        t.api().selectVersion('FDA_PREMARKET', 2)
        await flushPromises()
        expect(t.router.currentRoute.value.query).toEqual({ componentSettingsView: 'x', tab: 'regulatory', kind: 'FDA_PREMARKET', version: '2' })
        t.api().followTab('components')
        await flushPromises()
        expect(t.router.currentRoute.value.query).toEqual({ componentSettingsView: 'x' })
        expect(replace).toHaveBeenCalledTimes(3)
        expect(push).not.toHaveBeenCalled()
        t.w.unmount()
    })

    it('not routed: following and picking leave the URL alone', async () => {
        const t = await host('/release/show/r1', { uuidprop: 'r1' })
        const replace = vi.spyOn(t.router, 'replace')
        t.api().followTab('regulatory')
        t.api().selectVersion('FDA_PREMARKET', 2)
        await flushPromises()
        expect(replace).not.toHaveBeenCalled()
        t.w.unmount()
    })
})
