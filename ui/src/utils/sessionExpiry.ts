// Session expiry (FDAW-176): when the Keycloak SSO session is over, the UI stops sending requests,
// shows one "Session expired" dialog over the whole page and sends the person through the Keycloak
// sign-in back to the page they were on, instead of every failing call showing its own raw
// "Received status code 401" modal and keycloak-js redirecting away without a warning.
//
// Plain DOM, not sweetalert2: sweetalert2 has one dialog at a time and a caller's own error modal
// would replace this one. Every text is a fixed constant set with textContent.

import kc, { idpHint } from './keycloak'

export const SESSION_EXPIRED_TITLE = 'Session expired'
export const SESSION_EXPIRED_TEXT = 'Your session expired - sign in again.'
export const SESSION_EXPIRED_UNSAVED = 'Anything you typed on this page and have not saved will be lost when you sign in. To keep it, choose Stay on this page, copy it, then sign in.'
export const SESSION_BANNER_TEXT = 'Your session expired. Nothing on this page can be saved until you sign in again.'
export const SIGN_IN_AGAIN = 'Sign in again'
export const STAY_ON_PAGE = 'Stay on this page'
export const SIGN_IN_LOOP_TITLE = 'Sign-in did not restore access'
export const SIGN_IN_LOOP_TEXT = 'ReARM refused this page right after you signed in again (HTTP 401). Reload the page; if it happens again, contact your ReARM administrator.'
export const SIGN_IN_UNREACHABLE = 'ReARM could not reach the sign-in service to renew your session. Check your connection, then try again.'
/** Solid colour, no alpha: the dialog hides the page under it, it does not just dim it (TM-7). */
export const SESSION_BACKDROP_COLOR = 'rgb(240, 242, 245)'
export const REDIRECT_MARK_KEY = 'rearm.sessionExpiry.redirectAt'
export const LOOP_WINDOW_MS = 120000
const RELOAD = 'Reload'
const Z_INDEX = '10000'

type Phase = 'live' | 'dialog' | 'banner' | 'redirecting' | 'loop'

let phase: Phase = 'live'
let dialogEl: HTMLElement | null = null
let bannerEl: HTMLElement | null = null
let removeGuard: (() => void) | null = null

/** A promise that never settles: a held call shows nothing; the page leaves on sign-in. */
export function holdForever<T> (): Promise<T> {
    return new Promise<T>(() => {})
}

export function sessionExpiryShowing (): boolean {
    return phase !== 'live'
}

/** The page the person is on. Never read from a parameter, fragment, storage or referrer. */
function returnUrl (): string {
    return window.location.href
}

function readMark (): number | null {
    try {
        const raw = window.sessionStorage.getItem(REDIRECT_MARK_KEY)
        if (raw === null) return null
        const mark = Number(raw)
        return Number.isFinite(mark) ? mark : null
    } catch {
        return null
    }
}

function writeMark (): void {
    try {
        window.sessionStorage.setItem(REDIRECT_MARK_KEY, String(Date.now()))
    } catch {
        // storage unavailable: the loop guard then cannot fire, the sign-in still goes ahead
    }
}

function signInAgain (): void {
    if (phase === 'redirecting') return
    phase = 'redirecting'
    writeMark()
    void kc.login({ redirectUri: returnUrl(), ...(idpHint ? { idpHint } : {}) })
}

function button (text: string, testId: string, onClick: () => void): HTMLButtonElement {
    const b = document.createElement('button')
    b.type = 'button'
    b.textContent = text
    b.setAttribute('data-testid', testId)
    b.style.cssText = 'margin: 0 8px 0 0; padding: 6px 16px; font-size: 14px; cursor: pointer;'
    b.addEventListener('click', onClick)
    return b
}

/**
 * Keeps keyboard focus in the dialog and stops Escape from reaching an open n-modal or n-drawer
 * under it (vueuc FocusTrap and evtd listen on document; a window capture listener runs first).
 */
function addGuard (dialog: HTMLElement): () => void {
    const buttons = () => Array.from(dialog.querySelectorAll('button')) as HTMLButtonElement[]
    const onKeydown = (e: KeyboardEvent) => {
        if (e.key === 'Escape' || e.code === 'Escape') {
            e.stopPropagation()
            return
        }
        if (e.key === 'Tab') {
            e.preventDefault()
            e.stopPropagation()
            const list = buttons()
            if (list.length === 0) return
            const at = list.indexOf(document.activeElement as HTMLButtonElement)
            const step = e.shiftKey ? -1 : 1
            const next = at < 0 ? 0 : (at + step + list.length) % list.length
            list[next].focus()
        }
    }
    const onFocus = (e: FocusEvent) => {
        if (e.target instanceof Node && dialog.contains(e.target)) e.stopPropagation()
    }
    window.addEventListener('keydown', onKeydown, true)
    window.addEventListener('focus', onFocus, true)
    return () => {
        window.removeEventListener('keydown', onKeydown, true)
        window.removeEventListener('focus', onFocus, true)
    }
}

function showDialog (title: string, texts: string[], buttons: HTMLButtonElement[]): void {
    const dialog = document.createElement('div')
    dialog.setAttribute('data-testid', 'session-expired-dialog')
    dialog.setAttribute('role', 'alertdialog')
    dialog.setAttribute('aria-modal', 'true')
    dialog.setAttribute('aria-labelledby', 'session-expired-title')
    dialog.style.position = 'fixed'
    dialog.style.inset = '0'
    dialog.style.zIndex = Z_INDEX
    dialog.style.backgroundColor = SESSION_BACKDROP_COLOR
    dialog.style.display = 'flex'
    dialog.style.alignItems = 'center'
    dialog.style.justifyContent = 'center'

    const card = document.createElement('div')
    card.style.cssText = 'background: #fff; color: #333; max-width: 480px; margin: 16px; padding: 24px; ' +
        'border-radius: 6px; box-shadow: 0 4px 16px rgba(0, 0, 0, 0.15); font-family: inherit;'
    const h2 = document.createElement('h2')
    h2.id = 'session-expired-title'
    h2.textContent = title
    h2.style.cssText = 'margin: 0 0 12px 0; font-size: 20px;'
    card.appendChild(h2)
    for (const text of texts) {
        const p = document.createElement('p')
        p.textContent = text
        p.style.cssText = 'margin: 0 0 12px 0;'
        card.appendChild(p)
    }
    const row = document.createElement('div')
    row.style.cssText = 'margin-top: 16px;'
    for (const b of buttons) row.appendChild(b)
    card.appendChild(row)
    dialog.appendChild(card)

    document.body.appendChild(dialog)
    dialogEl = dialog
    removeGuard = addGuard(dialog)
    buttons[0]?.focus()
}

function removeDialog (): void {
    removeGuard?.()
    removeGuard = null
    dialogEl?.remove()
    dialogEl = null
}

function stayOnPage (): void {
    if (phase !== 'dialog') return
    removeDialog()
    phase = 'banner'
    const bar = document.createElement('div')
    bar.setAttribute('data-testid', 'session-expired-banner')
    bar.setAttribute('role', 'alert')
    bar.style.cssText = 'position: fixed; top: 0; left: 0; right: 0; z-index: ' + Z_INDEX + '; ' +
        'background: #fff4e5; color: #333; border-bottom: 1px solid #f0a020; padding: 8px 16px; ' +
        'display: flex; align-items: center; gap: 12px; flex-wrap: wrap;'
    const text = document.createElement('span')
    text.textContent = SESSION_BANNER_TEXT
    bar.appendChild(text)
    bar.appendChild(button(SIGN_IN_AGAIN, 'session-expired-banner-sign-in', signInAgain))
    document.body.appendChild(bar)
    bannerEl = bar
}

/**
 * The session is over (HTTP 401 from the backend, or a refresh Keycloak refused). Idempotent: many
 * concurrent 401s show one dialog and redirect once. Within LOOP_WINDOW_MS of the last redirect it
 * shows a Reload-only dialog instead, so a token the backend keeps refusing cannot loop the tab.
 */
export function sessionExpired (): void {
    if (phase !== 'live') return
    const mark = readMark()
    if (mark !== null && Date.now() - mark < LOOP_WINDOW_MS) {
        phase = 'loop'
        showDialog(SIGN_IN_LOOP_TITLE, [SIGN_IN_LOOP_TEXT],
            [button(RELOAD, 'session-expired-reload', () => window.location.reload())])
        return
    }
    phase = 'dialog'
    showDialog(SESSION_EXPIRED_TITLE, [SESSION_EXPIRED_TEXT, SESSION_EXPIRED_UNSAVED], [
        button(SIGN_IN_AGAIN, 'session-expired-sign-in', signInAgain),
        button(STAY_ON_PAGE, 'session-expired-stay', stayOnPage),
    ])
}

/**
 * The access token to send, refreshed first when it has under 30 s left. Once the session is over
 * the call is held (never settles) rather than rejected, so no caller shows its own error modal.
 * A refresh that fails on the network keeps the tokens and rejects with SIGN_IN_UNREACHABLE.
 */
export async function freshToken (): Promise<string> {
    if (phase !== 'live') return holdForever()
    try {
        await kc.updateToken(30)
    } catch {
        if (!kc.refreshToken) {
            sessionExpired()
            return holdForever()
        }
        throw new Error(SIGN_IN_UNREACHABLE)
    }
    return kc.token as string
}

export function resetSessionExpiryForTests (): void {
    removeDialog()
    bannerEl?.remove()
    bannerEl = null
    phase = 'live'
}
