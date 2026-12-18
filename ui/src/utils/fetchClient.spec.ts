// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

// FDAW-176 T-3: fetchWithAuth sends a token keycloak-js refreshed first, and a 401 (the backend's
// jwt filter refusing the token) shows the session dialog once and holds the call instead of
// handing the raw status to the caller's own error modal. Every other status reaches the caller.
const kc = vi.hoisted(() => ({
    login: vi.fn(),
    updateToken: vi.fn(),
    token: 'old' as string | undefined,
    refreshToken: 'r' as string | undefined,
}))
vi.mock('./keycloak', () => ({ default: kc, idpHint: null }))

const { fetchWithAuth, fetchArrayBufferWithAuth } = await import('./fetchClient')
const sessionExpiry = await import('./sessionExpiry')

const PENDING = Symbol('pending')
const settleOrPending = (p: Promise<any>) =>
    Promise.race([p.then(v => v, e => e), new Promise(r => setTimeout(() => r(PENDING), 50))])
const dialogs = () => document.querySelectorAll('[data-testid=session-expired-dialog]')

const fetchStub = vi.fn()

describe('fetchWithAuth (FDAW-176 T-3)', () => {
    beforeEach(() => {
        sessionExpiry.resetSessionExpiryForTests()
        sessionStorage.clear()
        kc.login.mockReset()
        kc.updateToken.mockReset()
        kc.updateToken.mockImplementation(async () => { kc.token = 'new'; return true })
        kc.token = 'old'
        kc.refreshToken = 'r'
        fetchStub.mockReset()
        vi.stubGlobal('fetch', fetchStub)
        document.cookie = 'XSRF-TOKEN=csrf-1'
    })
    afterEach(() => {
        vi.unstubAllGlobals()
    })

    it('(a) a 401 holds the call and shows one session dialog', async () => {
        fetchStub.mockImplementation(async () => new Response('', { status: 401 }))
        const outcome = await settleOrPending(fetchWithAuth('/api/x'))
        expect(outcome).toBe(PENDING)
        expect(dialogs().length).toBe(1)
        expect(kc.login).not.toHaveBeenCalled()
    })

    it('(b) 403 and 404 resolve with the response unchanged and show no dialog', async () => {
        for (const status of [403, 404]) {
            const answer = new Response('nope', { status })
            fetchStub.mockImplementation(async () => answer)
            const r = await fetchWithAuth('/api/x')
            expect(r).toBe(answer)
            expect(r.status).toBe(status)
        }
        expect(dialogs().length).toBe(0)
    })

    it('(c) the request carries the token after updateToken(30) and the XSRF cookie', async () => {
        fetchStub.mockImplementation(async () => new Response('ok', { status: 200 }))
        await fetchWithAuth('/api/x', { method: 'POST' })
        expect(kc.updateToken).toHaveBeenCalledWith(30)
        const headers: Headers = fetchStub.mock.calls[0][1].headers
        expect(headers.get('Authorization')).toBe('Bearer new')
        expect(headers.get('X-XSRF-TOKEN')).toBe('csrf-1')
        expect(fetchStub.mock.calls[0][1].method).toBe('POST')
    })

    it('(d) fetchArrayBufferWithAuth on 401 stays pending and throws no HTTP 401 error', async () => {
        fetchStub.mockImplementation(async () => new Response('', { status: 401 }))
        const outcome = await settleOrPending(fetchArrayBufferWithAuth('/api/x'))
        expect(outcome).toBe(PENDING)
        expect(dialogs().length).toBe(1)
    })

    it('a refresh refused by Keycloak (tokens cleared) holds the call before any fetch', async () => {
        kc.updateToken.mockImplementation(async () => { kc.refreshToken = undefined; throw new Error('400') })
        const outcome = await settleOrPending(fetchWithAuth('/api/x'))
        expect(outcome).toBe(PENDING)
        expect(fetchStub).not.toHaveBeenCalled()
        expect(dialogs().length).toBe(1)
    })
})
