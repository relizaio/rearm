import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { resolve } from 'path'

// FDAW-176 T-4: keycloak.ts cannot be imported in a spec (top-level await keycloak.init), so its
// wiring is read from the source, as the other wiring specs do.
const read = (f: string) => readFileSync(resolve(__dirname, f), 'utf8')
const keycloak = read('keycloak.ts')

describe('session expiry wiring (FDAW-176 T-4)', () => {
    it('keycloak.ts turns loginRequired off after init and the boot block', () => {
        const init = keycloak.indexOf('await keycloak.init(')
        const boot = keycloak.indexOf('if (!keycloak.authenticated)')
        const off = keycloak.indexOf('keycloak.loginRequired = false')
        expect(init).toBeGreaterThan(-1)
        expect(boot).toBeGreaterThan(init)
        expect(off).toBeGreaterThan(boot)
    })

    it('keycloak.login( appears only inside the boot block', () => {
        const calls = [...keycloak.matchAll(/keycloak\.login\(/g)].map(m => m.index!)
        const boot = keycloak.indexOf('if (!keycloak.authenticated) {')
        const bootEnd = keycloak.indexOf('}', boot)
        expect(calls.length).toBe(1)
        expect(calls[0]).toBeGreaterThan(boot)
        expect(calls[0]).toBeLessThan(bootEnd)
    })

    it('onTokenExpired asks sessionExpired when Keycloak cleared the refresh token', () => {
        const start = keycloak.indexOf('keycloak.onTokenExpired')
        const end = keycloak.indexOf('\n}\n', start)
        const body = keycloak.slice(start, end)
        expect(body).toContain('sessionExpired')
        expect(body).toContain('refreshToken')
    })

    it('idpHint is exported and a visibilitychange listener calls freshToken', () => {
        expect(keycloak).toMatch(/export const idpHint\b/)
        const at = keycloak.indexOf("addEventListener('visibilitychange'")
        expect(at).toBeGreaterThan(-1)
        expect(keycloak.slice(at)).toContain('freshToken')
    })

    it('graphql.ts and fetchClient.ts no longer ignore isTokenExpired, and the chain starts with the auth links', () => {
        const graphql = read('graphql.ts')
        expect(graphql).not.toContain('isTokenExpired')
        expect(graphql).toContain('authHeaderLink.concat(sessionExpiryLink)')
        expect(read('fetchClient.ts')).not.toContain('isTokenExpired')
    })
})
