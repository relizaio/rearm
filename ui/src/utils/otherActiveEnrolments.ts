// The other active enrolments of a GPG key among the signing keys of one owner. The question at
// Revoke names them: the same key can be enrolled more than once, and it counts until every
// enrolment of it is revoked. SSH has one spelling for a fingerprint, so it is left out.

export interface EnrolledKey {
    uuid: string
    format?: string | null
    fingerprint?: string | null
    pubKey?: string | null
    revokedAt?: string | null
}

const normalized = (fingerprint?: string | null): string => (fingerprint || '').replace(/\s+/g, '').toUpperCase()

/** The key id (16 hex) in a key id or a full fingerprint. A fingerprint of 64 hex begins with it, a shorter one ends with it. */
function keyId (fingerprint?: string | null): string {
    const text = normalized(fingerprint)
    return text.length === 64 ? text.slice(0, 16) : text.slice(-16)
}

export function otherActiveEnrolments<K extends EnrolledKey> (key: K, keys: K[]): K[] {
    if (key.format !== 'GPG') return []
    const id = keyId(key.fingerprint)
    const text = (key.pubKey || '').trim()
    return keys.filter(k => k.uuid !== key.uuid && k.format === 'GPG' && !k.revokedAt
        && ((!!id && keyId(k.fingerprint) === id) || (!!text && (k.pubKey || '').trim() === text)))
}
