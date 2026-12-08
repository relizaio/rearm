import { describe, it, expect, vi } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

// commonFunctions pulls in the GraphQL client and Keycloak, which need a browser; the text helper uses neither.
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))
vi.mock('./graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('./keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

import { inviteFailureText, INVITE_FAILURE_FALLBACK } from '@/utils/inviteUser'

/** FDAW-259 architecture 4.3: the invite toast shows the server's text (3.5). */
const REFUSAL = 'Valid email address required, such as name@example.com; '
    + 'the domain must end in a public top-level domain (.local and .test are not accepted)'

describe('inviteFailureText (FDAW-259)', () => {
    it('gives the named refusal the server sent', () => {
        expect(inviteFailureText({ graphQLErrors: [{ message: REFUSAL }] })).toBe(REFUSAL)
    })

    it('gives an internal error with its ref, without the GraphQL error prefix', () => {
        expect(inviteFailureText({ message: 'GraphQL error: Internal server error (ref 1a2b3c4d)' }))
            .toBe('Internal server error (ref 1a2b3c4d)')
    })

    it('falls back to the fixed text when the error carries none', () => {
        expect(inviteFailureText({})).toBe(INVITE_FAILURE_FALLBACK)
        expect(inviteFailureText(null)).toBe(INVITE_FAILURE_FALLBACK)
        expect(INVITE_FAILURE_FALLBACK).toBe('There was an error sending the invitation')
    })
})

/** OrgSettings is never mounted in tests: the wiring is read from the source, as other OrgSettings specs do. */
describe('OrgSettings inviteUser wiring (FDAW-259)', () => {
    const source = readFileSync(fileURLToPath(new URL('../components/OrgSettings.vue', import.meta.url)), 'utf8')
    const start = source.indexOf('async function inviteUser()')
    const end = source.indexOf('\n}\n', start)
    const body = source.slice(start, end)
    const catchPath = body.slice(body.indexOf('} catch ('))

    it('finds the function', () => {
        expect(start).toBeGreaterThan(0)
        expect(end).toBeGreaterThan(start)
    })

    it('computes the toast text from the caught error', () => {
        expect(body).toContain('inviteFailureText(')
        expect(catchPath).toContain('failureText = inviteFailureText(error)')
        expect(catchPath).not.toContain("'There was an error inviting ' + invitee.value.email")
    })

    it('shows the computed text in the failure toast', () => {
        expect(body).toContain("notify('error', 'Failed to Invite', failureText)")
        expect(body).not.toMatch(/notify\('error', 'Failed to Invite', 'There was an error inviting/)
    })
})
