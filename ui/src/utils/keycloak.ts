import Keycloak from "keycloak-js"

const keycloak = new Keycloak({
    url: "/kauth",
    realm: 'Reliza',
    clientId: 'login-app'
})

keycloak.onAuthSuccess = () => {console.log('keycloak ready')}
keycloak.onTokenExpired = async () => {
    try {
        await keycloak.updateToken(30)
    } catch (e) {
        if (!keycloak.refreshToken) {
            // Keycloak refused the refresh (the SSO session ended, or the rotated refresh token
            // was revoked): keycloak-js cleared the tokens. Ask the person to sign in again
            // instead of redirecting away and losing what they typed (FDAW-176).
            const { sessionExpired } = await import('./sessionExpiry')
            sessionExpired()
        } else {
            // A network failure: the tokens are kept; the next call retries the refresh.
            console.warn('token refresh failed', e)
        }
    }
}

// Break-glass / SSO routing: ?kc_idp_hint=<alias> on the app URL is passed
// through to Keycloak's IdP redirector. With an org IdP enforced as the
// default login path, a bookmarked https://<host>/?kc_idp_hint=local skips
// the IdP redirect and reaches the local-account form even when the IdP is
// down. Routing the hint through keycloak-js (instead of a hand-built /auth
// URL) keeps the flow on Authorization Code + PKCE.
export const idpHint = new URLSearchParams(window.location.search).get('kc_idp_hint')

await keycloak.init({
    onLoad: idpHint ? 'check-sso' : 'login-required',
    checkLoginIframe: false,
    // Authorization Code Flow with PKCE (S256). login-app is a public client, so
    // PKCE protects the code->token exchange against authorization-code interception.
    pkceMethod: 'S256'
})
if (!keycloak.authenticated) {
    await keycloak.login(idpHint ? { idpHint } : {})
}
// FDAW-176: keycloak-js's clearToken() would otherwise redirect to the sign-in on its own when a
// refresh is refused, without a warning; sessionExpiry.ts shows the session dialog instead.
keycloak.loginRequired = false

// A laptop that wakes after the SSO session ended shows the session dialog when the person comes
// back to the tab, before they start typing. The refresh is shared with any request in flight.
document.addEventListener('visibilitychange', async () => {
    if (document.visibilityState === 'visible') {
        const { freshToken } = await import('./sessionExpiry')
        freshToken().catch(() => {})
    }
})

export default keycloak
