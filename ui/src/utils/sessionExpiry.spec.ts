// @vitest-environment happy-dom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { readFileSync } from 'fs'
import { resolve } from 'path'
import { defineComponent, h, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { NInput, NModal } from 'naive-ui'

// FDAW-176 T-1: one session dialog however many 401s arrive, one sign-in redirect back to the same
// page, Stay on this page keeps the page and shows a bar, a loop guard after a fresh sign-in, the
// dialog hides the page (opaque backdrop), and Escape/Tab/focus cannot reach a modal under it.
const kc = vi.hoisted(() => ({
    login: vi.fn(),
    updateToken: vi.fn(),
    token: 'tok' as string | undefined,
    refreshToken: 'r' as string | undefined,
}))
const hint = vi.hoisted(() => ({ value: null as string | null }))
vi.mock('./keycloak', () => ({
    default: kc,
    get idpHint () { return hint.value },
}))

const se = await import('./sessionExpiry')

const URL_HERE = 'http://ui.test/release/show/r1?tab=vulns#x'
const q = (id: string) => document.querySelector(`[data-testid=${id}]`) as HTMLElement | null
const qa = (id: string) => document.querySelectorAll(`[data-testid=${id}]`)
const setUrl = (url: string) => (window as any).happyDOM.setURL(url)
const PENDING = Symbol('pending')
const pendingAfter50 = (p: Promise<any>) =>
    Promise.race([p.then(v => v, e => e), new Promise(r => setTimeout(() => r(PENDING), 50))])
const escape = () => new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true })
const tab = (shiftKey = false) => new KeyboardEvent('keydown', { key: 'Tab', code: 'Tab', shiftKey, bubbles: true, cancelable: true })

function expectOpaqueBackdrop (el: HTMLElement) {
    expect(el.style.backgroundColor).toBe(se.SESSION_BACKDROP_COLOR)
    expect(se.SESSION_BACKDROP_COLOR).toMatch(/^rgb\(\d+, \d+, \d+\)$/)
    expect(['', '1']).toContain(el.style.opacity)
    expect(el.style.position).toBe('fixed')
}

describe('sessionExpiry (FDAW-176 T-1)', () => {
    beforeEach(() => {
        se.resetSessionExpiryForTests()
        sessionStorage.clear()
        vi.restoreAllMocks()
        kc.login.mockReset()
        kc.updateToken.mockReset()
        kc.token = 'tok'
        kc.refreshToken = 'r'
        hint.value = null
        setUrl(URL_HERE)
    })

    it('(a) three calls in one tick show exactly one opaque dialog and do not redirect', () => {
        se.sessionExpired()
        se.sessionExpired()
        se.sessionExpired()
        expect(qa('session-expired-dialog').length).toBe(1)
        const dialog = q('session-expired-dialog')!
        expect(dialog.textContent).toContain(se.SESSION_EXPIRED_TEXT)
        expect(dialog.textContent).toContain(se.SESSION_EXPIRED_UNSAVED)
        expect(dialog.getAttribute('role')).toBe('alertdialog')
        expect(dialog.getAttribute('aria-modal')).toBe('true')
        expect(q('session-expired-sign-in')!.textContent).toBe(se.SIGN_IN_AGAIN)
        expect(q('session-expired-stay')!.textContent).toBe(se.STAY_ON_PAGE)
        expect(kc.login).not.toHaveBeenCalled()
        expect(se.sessionExpiryShowing()).toBe(true)
        expectOpaqueBackdrop(dialog)
    })

    it('(b) Sign in again redirects once, back to the same URL, and writes the loop mark', () => {
        se.sessionExpired()
        q('session-expired-sign-in')!.click()
        q('session-expired-sign-in')!.click()
        expect(kc.login).toHaveBeenCalledTimes(1)
        expect(kc.login).toHaveBeenCalledWith({ redirectUri: URL_HERE })
        expect('idpHint' in kc.login.mock.calls[0][0]).toBe(false)
        const mark = Number(sessionStorage.getItem(se.REDIRECT_MARK_KEY))
        expect(Number.isFinite(mark)).toBe(true)
        expect(Math.abs(Date.now() - mark)).toBeLessThan(1000)
    })

    it('(b) the kc_idp_hint of the page goes along to the sign-in', () => {
        hint.value = 'local'
        se.sessionExpired()
        q('session-expired-sign-in')!.click()
        expect(kc.login).toHaveBeenCalledWith({ redirectUri: URL_HERE, idpHint: 'local' })
    })

    it('(c) Stay on this page removes the dialog and shows a bar whose button signs in once', () => {
        se.sessionExpired()
        q('session-expired-stay')!.click()
        expect(q('session-expired-dialog')).toBeNull()
        const bar = q('session-expired-banner')!
        expect(bar).not.toBeNull()
        expect(bar.textContent).toContain(se.SESSION_BANNER_TEXT)
        expect(bar.getAttribute('role')).toBe('alert')
        se.sessionExpired()
        expect(q('session-expired-dialog')).toBeNull()
        expect(qa('session-expired-banner').length).toBe(1)
        q('session-expired-banner-sign-in')!.click()
        q('session-expired-banner-sign-in')!.click()
        expect(kc.login).toHaveBeenCalledTimes(1)
        expect(kc.login).toHaveBeenCalledWith({ redirectUri: URL_HERE })
    })

    it('(d) within two minutes of a redirect a 401 shows the Reload-only loop dialog, never login', () => {
        sessionStorage.setItem(se.REDIRECT_MARK_KEY, String(Date.now() - 30000))
        se.sessionExpired()
        const dialog = q('session-expired-dialog')!
        expect(dialog.textContent).toContain(se.SIGN_IN_LOOP_TITLE)
        expect(dialog.textContent).toContain(se.SIGN_IN_LOOP_TEXT)
        expect(q('session-expired-reload')).not.toBeNull()
        expect(q('session-expired-sign-in')).toBeNull()
        expect(q('session-expired-stay')).toBeNull()
        expectOpaqueBackdrop(dialog)
        expect(kc.login).not.toHaveBeenCalled()
        expect(document.activeElement).toBe(q('session-expired-reload'))
    })

    it('(d) an old mark, a junk mark or a throwing storage show the normal dialog', () => {
        const normal = () => {
            se.sessionExpired()
            expect(q('session-expired-sign-in')).not.toBeNull()
            expect(q('session-expired-reload')).toBeNull()
            se.resetSessionExpiryForTests()
        }
        sessionStorage.setItem(se.REDIRECT_MARK_KEY, String(Date.now() - 200000))
        normal()
        sessionStorage.setItem(se.REDIRECT_MARK_KEY, 'junk')
        normal()
        vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('denied') })
        normal()
    })

    it('(e) crafted return parameters are ignored: redirectUri is the page URL, same origin', () => {
        const crafted = 'http://ui.test/x?redirect=https://evil.test/&returnTo=//evil.test'
        setUrl(crafted)
        se.sessionExpired()
        q('session-expired-sign-in')!.click()
        const { redirectUri } = kc.login.mock.calls[0][0]
        expect(redirectUri).toBe(window.location.href)
        expect(redirectUri).toBe(crafted)
        expect(new URL(redirectUri).origin).toBe('http://ui.test')
    })

    it('(f) freshToken returns the refreshed token; refused refresh holds; network failure rejects', async () => {
        kc.updateToken.mockResolvedValue(true)
        await expect(se.freshToken()).resolves.toBe('tok')
        expect(kc.updateToken).toHaveBeenCalledWith(30)

        kc.updateToken.mockReset()
        kc.updateToken.mockRejectedValue(new Error('network'))
        await expect(se.freshToken()).rejects.toThrow(se.SIGN_IN_UNREACHABLE)
        expect(q('session-expired-dialog')).toBeNull()

        kc.refreshToken = undefined
        expect(await pendingAfter50(se.freshToken())).toBe(PENDING)
        expect(qa('session-expired-dialog').length).toBe(1)
    })

    it('(f) after sessionExpired() freshToken stays pending without another refresh', async () => {
        se.sessionExpired()
        expect(await pendingAfter50(se.freshToken())).toBe(PENDING)
        expect(kc.updateToken).not.toHaveBeenCalled()
    })

    it('(g) the module has no HTML sink', () => {
        const src = readFileSync(resolve(__dirname, 'sessionExpiry.ts'), 'utf8')
        for (const sink of ['innerHTML', 'outerHTML', 'insertAdjacentHTML', 'v-html']) {
            expect(src).not.toContain(sink)
        }
    })

    it('(h) Escape, Tab and focus cannot reach an open n-modal under the dialog; Stay lifts the guard', async () => {
        const show = ref(true)
        const Host = defineComponent({
            setup: () => () => h(NModal, {
                show: show.value,
                'onUpdate:show': (v: boolean) => { show.value = v },
                preset: 'card',
                title: 'Assessment',
            }, { default: () => h(NInput, { type: 'textarea', value: 'typed text', 'data-testid': 'typed' }) }),
        })
        const settle = async () => { await nextTick(); await new Promise(r => setTimeout(r, 30)); await nextTick() }
        const wrapper = mount(Host, { attachTo: document.body })
        await settle()
        const textarea = () => document.querySelector('textarea') as HTMLTextAreaElement | null
        expect(textarea()).not.toBeNull()

        se.sessionExpired()
        await settle()
        const signIn = q('session-expired-sign-in')!
        const stay = q('session-expired-stay')!
        expect(document.activeElement).toBe(signIn)

        signIn.dispatchEvent(escape())
        await settle()
        expect(show.value).toBe(true)
        expect(textarea()).not.toBeNull()

        signIn.dispatchEvent(tab())
        expect(document.activeElement).toBe(stay)
        stay.dispatchEvent(tab())
        expect(document.activeElement).toBe(signIn)
        signIn.dispatchEvent(tab(true))
        expect(document.activeElement).toBe(stay)

        stay.click()
        await settle()
        expect(show.value).toBe(true)
        // positive control: with the guard gone the same Escape closes the modal
        textarea()!.dispatchEvent(escape())
        await settle()
        expect(show.value).toBe(false)
        wrapper.unmount()

        // after the reset no guard is left: a fresh modal closes on Escape
        se.resetSessionExpiryForTests()
        show.value = true
        const again = mount(Host, { attachTo: document.body })
        await settle()
        textarea()!.dispatchEvent(escape())
        await settle()
        expect(show.value).toBe(false)
        again.unmount()
    })

    it('(h) the guard is removed by resetSessionExpiryForTests while the dialog shows', async () => {
        const show = ref(true)
        const Host = defineComponent({
            setup: () => () => h(NModal, {
                show: show.value,
                'onUpdate:show': (v: boolean) => { show.value = v },
                preset: 'card',
            }, { default: () => h(NInput, { type: 'textarea', value: '' }) }),
        })
        const settle = async () => { await nextTick(); await new Promise(r => setTimeout(r, 30)); await nextTick() }
        se.sessionExpired()
        se.resetSessionExpiryForTests()
        const wrapper = mount(Host, { attachTo: document.body })
        await settle()
        ;(document.querySelector('textarea') as HTMLTextAreaElement).dispatchEvent(escape())
        await settle()
        expect(show.value).toBe(false)
        wrapper.unmount()
    })
})
