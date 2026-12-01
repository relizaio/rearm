// @vitest-environment happy-dom
//
// FDAW-164 U-1: the organization's FDA premarket (preview) switch. An admin toggles it and the mutation carries the
// organization and the value; a non-admin sees it disabled; on an installation that does not make it available it
// is disabled with the fixed line; a refusal shows the server's sentence as text; the label follows previewText.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NNotificationProvider } from 'naive-ui'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { default: Setting } = await import('./FdaPremarketSwitchSetting.vue')
const { SET_FDA_PREMARKET_SWITCH } = await import('@/utils/fdaPremarketSwitch')

const PREVIEW = 'PREVIEW - not validated for submission'
const STATE = (o: Record<string, any> = {}) => ({ available: true, on: false, offered: false, previewText: PREVIEW, ...o })
const NOT_AVAILABLE = 'Not available on this ReARM installation: the operator of the installation makes it available.'
const HOSTILE = '<img src=x onerror="window.__hit=1"><b>b</b>'

async function mountSetting (props: Record<string, any> = {}) {
    let changed: any[] = []
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Setting, { orgUuid: 'o1', isOrgAdmin: true, installationType: 'SAAS',
            onChanged: (s: any) => changed.push(s), ...props })),
    }), { attachTo: document.body })
    await flushPromises()
    return { w, changed }
}

const sw = (w: any) => w.find('[data-testid="fda-premarket-switch"]')
const isOn = (w: any) => sw(w).attributes('aria-checked') === 'true'
const isDisabled = (w: any) => sw(w).classes().some((c: string) => c.includes('disabled'))
const ofText = (w: any, id: string) => w.find('[data-testid="' + id + '"]').text()

describe('FdaPremarketSwitchSetting (FDAW-164 U-1)', () => {
    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
    })

    it('an admin toggles it on: the mutation carries the organization and true, and the page is told', async () => {
        query.mockResolvedValue({ data: { fdaPremarketSwitch: STATE() } })
        mutate.mockResolvedValue({ data: { setFdaPremarketSwitch: STATE({ on: true, offered: true }) } })
        const { w, changed } = await mountSetting()
        expect(w.find('[data-testid="org-fda-premarket-switch"]').exists()).toBe(true)
        expect(isOn(w)).toBe(false)
        expect(isDisabled(w)).toBe(false)
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([[{ mutation: SET_FDA_PREMARKET_SWITCH, variables: { org: 'o1', on: true },
            fetchPolicy: 'no-cache' }]])
        expect(isOn(w)).toBe(true)
        expect(changed).toEqual([STATE({ on: true, offered: true })])
        w.unmount()
    })

    it('a non-admin sees it disabled and cannot send', async () => {
        query.mockResolvedValue({ data: { fdaPremarketSwitch: STATE({ on: true, offered: true }) } })
        const { w } = await mountSetting({ isOrgAdmin: false })
        expect(isOn(w)).toBe(true)
        expect(isDisabled(w)).toBe(true)
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
        expect(ofText(w, 'fda-premarket-admin-note')).toBe('An organization administrator changes this.')
        w.unmount()
    })

    it('not available: disabled with the fixed line', async () => {
        query.mockResolvedValue({ data: { fdaPremarketSwitch: STATE({ available: false }) } })
        const { w } = await mountSetting()
        expect(isDisabled(w)).toBe(true)
        expect(ofText(w, 'fda-premarket-not-available')).toBe(NOT_AVAILABLE)
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
        w.unmount()
    })

    it('a refusal is shown as its text, never as markup, and the switch stays as read', async () => {
        query.mockResolvedValue({ data: { fdaPremarketSwitch: STATE() } })
        mutate.mockRejectedValue({ graphQLErrors: [{ message: HOSTILE }], message: HOSTILE })
        const err = vi.spyOn(console, 'error').mockImplementation(() => {})
        const { w, changed } = await mountSetting()
        await sw(w).trigger('click')
        await flushPromises()
        expect(ofText(w, 'fda-premarket-error')).toBe(HOSTILE)
        expect(w.find('[data-testid="fda-premarket-error"] img').exists()).toBe(false)
        expect(isOn(w)).toBe(false)
        expect(changed).toEqual([])
        err.mockRestore()
        w.unmount()
    })

    it('the label and the help follow previewText', async () => {
        query.mockResolvedValue({ data: { fdaPremarketSwitch: STATE() } })
        let { w } = await mountSetting()
        expect(ofText(w, 'fda-premarket-label')).toBe('FDA premarket (preview)')
        expect(ofText(w, 'fda-premarket-help')).toBe('Off by default. While on, every FDA premarket package of this organization says: ' + PREVIEW)
        w.unmount()

        query.mockResolvedValue({ data: { fdaPremarketSwitch: STATE({ previewText: null }) } })
        ;({ w } = await mountSetting())
        expect(ofText(w, 'fda-premarket-label')).toBe('FDA premarket')
        expect(ofText(w, 'fda-premarket-help')).toBe('Off by default.')
        w.unmount()
    })

    it('a failed read leaves it disabled and off', async () => {
        query.mockRejectedValue(new Error('down'))
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        const { w } = await mountSetting()
        expect(isOn(w)).toBe(false)
        expect(isDisabled(w)).toBe(true)
        expect(w.find('[data-testid="fda-premarket-load-error"]').exists()).toBe(true)
        warn.mockRestore()
        w.unmount()
    })
})
