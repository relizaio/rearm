import { freshToken, holdForever, sessionExpired } from './sessionExpiry'

function getCsrfToken(): string | undefined {
    const row = document.cookie.split('; ').find(r => r.startsWith('XSRF-TOKEN='))
    return row ? row.split('=')[1] : undefined
}

export async function fetchWithAuth(url: string, options: RequestInit = {}): Promise<Response> {
    // FDAW-176: a token refreshed first; held (never settles) once the session is over.
    const token = await freshToken()

    const headers = new Headers(options.headers)
    headers.set('Authorization', `Bearer ${token}`)
    const csrfToken = getCsrfToken()
    if (csrfToken) {
        headers.set('X-XSRF-TOKEN', csrfToken)
    }

    const response = await fetch(url, { ...options, headers })
    if (response.status === 401) {
        // The backend refused the token: one session dialog, and the call is held instead of
        // reaching the caller's own error text. Every other status is the caller's, as before.
        sessionExpired()
        return holdForever()
    }
    return response
}

export async function fetchArrayBufferWithAuth(url: string): Promise<ArrayBuffer> {
    const response = await fetchWithAuth(url)
    if (!response.ok) {
        throw new Error(`HTTP ${response.status}: ${response.statusText}`)
    }
    return response.arrayBuffer()
}
