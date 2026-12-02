// @vitest-environment happy-dom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApolloClient, InMemoryCache, gql } from '@apollo/client/core'
import { ErrorLink } from '@apollo/client/link/error'
import { CombinedGraphQLErrors, ServerError } from '@apollo/client/errors'
import UploadHttpLink from 'apollo-upload-client/UploadHttpLink.mjs'

// FDAW-176 T-2: the GraphQL client built as graphql.ts builds it. An HTTP 401 holds every caller and
// shows one session dialog, with no caller error modal; 403, 500, Not authorized and seat refusals
// reach the caller as before; the token is refreshed before the request goes out.
const fire = vi.fn()
vi.mock('sweetalert2', () => ({ default: { fire: (...a: any[]) => fire(...a) } }))
const kc = vi.hoisted(() => ({
    login: vi.fn(),
    logout: vi.fn(),
    updateToken: vi.fn(),
    token: 'old' as string | undefined,
    refreshToken: 'r' as string | undefined,
}))
vi.mock('./keycloak', () => ({ default: kc, idpHint: null }))

const { authHeaderLink, sessionExpiryLink } = await import('./graphqlAuthLinks')
const { onSeatRefusalError } = await import('./seatRefusalModal')
const { resetSessionExpiryForTests } = await import('./sessionExpiry')

interface Answer { status: number, body: string, headers?: Record<string, string> }
const PENDING = Symbol('pending')
const pendingAfter50 = (p: Promise<any>) =>
    Promise.race([p.then(v => v, e => e), new Promise(r => setTimeout(() => r(PENDING), 50))])
const dialogs = () => document.querySelectorAll('[data-testid=session-expired-dialog]')

function clientFor (answer: Answer | (() => Answer), seen: { auth: (string | null)[], refreshedFirst: boolean[] } = { auth: [], refreshedFirst: [] }) {
    const stub = vi.fn(async (_url: any, init: any) => {
        seen.auth.push(new Headers(init.headers).get('authorization'))
        seen.refreshedFirst.push(kc.updateToken.mock.results.length > 0 && kc.token === 'new')
        const a = typeof answer === 'function' ? answer() : answer
        return new Response(a.body, { status: a.status, headers: a.headers ?? { 'Content-Type': 'application/json' } })
    })
    const client = new ApolloClient({
        link: authHeaderLink.concat(sessionExpiryLink).concat(new ErrorLink(onSeatRefusalError))
            .concat(new UploadHttpLink({ uri: 'http://ui.test/graphql', fetch: stub as any })),
        cache: new InMemoryCache(),
    })
    return { client, stub, seen }
}
const query = (client: ApolloClient, n = 0) =>
    client.query({ query: gql`query q${n} { __typename }`, fetchPolicy: 'no-cache' })

describe('GraphQL auth links (FDAW-176 T-2)', () => {
    beforeEach(() => {
        resetSessionExpiryForTests()
        sessionStorage.clear()
        fire.mockReset()
        kc.login.mockReset()
        kc.updateToken.mockReset()
        kc.updateToken.mockImplementation(async () => { kc.token = 'new'; return true })
        kc.token = 'old'
        kc.refreshToken = 'r'
    })

    for (const headers of [undefined, { 'WWW-Authenticate': 'Bearer error="invalid_token"' }]) {
        it(`(a) 401 ${headers ? 'with WWW-Authenticate' : 'with an empty body'}: three queries held, one dialog, no Swal`, async () => {
            const { client } = clientFor({ status: 401, body: '', headers: headers ?? {} })
            const outcomes = await Promise.all([0, 1, 2].map(n => pendingAfter50(query(client, n))))
            expect(outcomes).toEqual([PENDING, PENDING, PENDING])
            expect(dialogs().length).toBe(1)
            expect(fire).not.toHaveBeenCalled()
            expect(kc.login).not.toHaveBeenCalled()
        })
    }

    it('(b) 403 with the nginx HTML page rejects with ServerError 403, no dialog', async () => {
        const { client } = clientFor({ status: 403, body: '<html><body>403 Forbidden</body></html>', headers: { 'Content-Type': 'text/html' } })
        const e: any = await query(client).catch(err => err)
        expect(ServerError.is(e)).toBe(true)
        expect(e.statusCode).toBe(403)
        expect(dialogs().length).toBe(0)
    })

    it('(c) 200 with Not authorized rejects with that GraphQL error, no dialog', async () => {
        const { client } = clientFor({ status: 200, body: JSON.stringify({ errors: [{ message: 'Not authorized' }] }) })
        const e: any = await query(client).catch(err => err)
        expect(CombinedGraphQLErrors.is(e)).toBe(true)
        expect(e.errors[0].message).toBe('Not authorized')
        expect(dialogs().length).toBe(0)
    })

    it('(d) 200 with a seat refusal opens the seat dialog, not the session dialog', async () => {
        fire.mockImplementation(() => new Promise(() => {}))
        const body = JSON.stringify({ errors: [{ message: 'No seat. Reference: SEAT-FULL.', extensions: { code: 'LICENSE_SEAT_REFUSED', reason: 'SEAT_FULL' } }] })
        const { client } = clientFor({ status: 200, body })
        await query(client).catch(() => {})
        expect(fire).toHaveBeenCalledTimes(1)
        expect(fire.mock.calls[0][0].titleText).toBe('Sign-in refused')
        expect(dialogs().length).toBe(0)
    })

    it('(e) 500 rejects with ServerError 500, no dialog', async () => {
        const { client } = clientFor({ status: 500, body: '{}' })
        const e: any = await query(client).catch(err => err)
        expect(ServerError.is(e)).toBe(true)
        expect(e.statusCode).toBe(500)
        expect(dialogs().length).toBe(0)
    })

    it('(f) the request carries the token refreshed by updateToken(30) before it went out', async () => {
        const { client, seen } = clientFor({ status: 200, body: JSON.stringify({ data: { __typename: 'Query' } }) })
        await query(client)
        expect(kc.updateToken).toHaveBeenCalledWith(30)
        expect(seen.auth).toEqual(['Bearer new'])
        expect(seen.refreshedFirst).toEqual([true])
    })

    it('(g) a refresh Keycloak refused holds the query before any request, one dialog', async () => {
        kc.updateToken.mockImplementation(async () => { kc.refreshToken = undefined; throw new Error('400') })
        const { client, stub } = clientFor({ status: 200, body: '{}' })
        expect(await pendingAfter50(query(client))).toBe(PENDING)
        expect(stub).not.toHaveBeenCalled()
        expect(dialogs().length).toBe(1)
    })
})
