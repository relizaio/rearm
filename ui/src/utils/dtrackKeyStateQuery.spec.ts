import { describe, it, expect, vi, afterEach } from 'vitest'
import { print } from 'graphql'

// dtrackKeyStateQuery imports the graphql client, which boots keycloak at module load; the tests pass their own client.
vi.mock('./graphql', () => ({ default: { query: vi.fn() } }))

import { DTRACK_KEY_STATE_QUERY, fetchDtrackKeyState } from './dtrackKeyStateQuery'

/** FDAW-583 (FDAW-541 R-4): the one Dependency-Track key-state loader of the org page and the release page. */
const ORG = '00000000-0000-0000-0000-000000000583'
const STATE = { rejected: true, httpStatus: 401, rejectedAt: '2026-12-31T00:00:00Z', during: 'SUBMIT', message: 'card', scanMessage: 'release' }

function client (answer: any) {
    return { query: vi.fn().mockResolvedValue(answer) }
}

describe('fetchDtrackKeyState (FDAW-583)', () => {
    afterEach(() => vi.restoreAllMocks())

    it('the document selects the six fields, scanMessage included', () => {
        const text = print(DTRACK_KEY_STATE_QUERY).replace(/\s+/g, ' ')
        expect(text).toContain('dependencyTrackKeyState(org: $org) { rejected httpStatus rejectedAt during message scanMessage }')
    })

    it('passes the org and the given fetch policy, and returns the answer', async () => {
        for (const policy of ['network-only', 'cache-first'] as const) {
            const c = client({ data: { dependencyTrackKeyState: STATE } })
            expect(await fetchDtrackKeyState(ORG, policy, c)).toEqual(STATE)
            expect(c.query).toHaveBeenCalledTimes(1)
            const arg = c.query.mock.calls[0][0]
            expect(arg.query).toBe(DTRACK_KEY_STATE_QUERY)
            expect(arg.variables).toEqual({ org: ORG })
            expect(arg.fetchPolicy).toBe(policy)
        }
    })

    it('a missing field reads null', async () => {
        expect(await fetchDtrackKeyState(ORG, 'network-only', client({ data: {} }))).toBeNull()
        expect(await fetchDtrackKeyState(ORG, 'network-only', client({ data: { dependencyTrackKeyState: null } }))).toBeNull()
        expect(await fetchDtrackKeyState(ORG, 'network-only', client(undefined))).toBeNull()
    })

    it('a rejected query reads null with one console.error, never rejects', async () => {
        const err = vi.spyOn(console, 'error').mockImplementation(() => undefined)
        const c = { query: vi.fn().mockRejectedValue(new Error('Cannot query field')) }
        await expect(fetchDtrackKeyState(ORG, 'network-only', c)).resolves.toBeNull()
        expect(err).toHaveBeenCalledTimes(1)
    })

    it('an empty org reads null with no query', async () => {
        const c = client({ data: { dependencyTrackKeyState: STATE } })
        expect(await fetchDtrackKeyState('', 'network-only', c)).toBeNull()
        expect(c.query).not.toHaveBeenCalled()
    })
})
