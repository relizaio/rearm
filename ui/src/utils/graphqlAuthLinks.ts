// The GraphQL client's auth links (FDAW-176). Kept apart from graphql.ts so a spec can build a client
// from them with ./keycloak mocked; this module never imports ./graphql.
import { Observable } from '@apollo/client/core'
import { SetContextLink } from '@apollo/client/link/context'
import { ErrorLink } from '@apollo/client/link/error'
import { ServerError } from '@apollo/client/errors'
import { freshToken, sessionExpired } from './sessionExpiry'

// Helper function to read XSRF-TOKEN cookie
function getCsrfTokenFromCookie (): string | undefined {
    return document.cookie
        .split('; ')
        .find(row => row.startsWith('XSRF-TOKEN='))
        ?.split('=')[1]
}

/** Sends a token keycloak-js refreshed first; once the session is over the operation is held. */
export const authHeaderLink = new SetContextLink(async (prevContext) => {
    const token = await freshToken()
    return {
        headers: {
            ...prevContext.headers,
            'X-XSRF-TOKEN': getCsrfTokenFromCookie(),
            'AUTHORIZATION': `Bearer ${token}`,
            'Apollo-Require-Preflight': 'true'
        },
    }
})

/**
 * HTTP 401 (the backend's jwt filter refused the token, before any resolver ran) opens the session
 * dialog and holds the caller: a returned Observable replaces the error, and this one never emits.
 * 403, 5xx, transport failures, GraphQL errors (Not authorized) and seat refusals pass on unchanged.
 */
export const sessionExpiryLink = new ErrorLink(({ error }) => {
    if (ServerError.is(error) && error.statusCode === 401) {
        sessionExpired()
        return new Observable(() => {})
    }
})
