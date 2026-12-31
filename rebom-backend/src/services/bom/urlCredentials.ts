/**
 * The S10 rule in rebom (FDAW-6, widened by FDAW-472 3.1), byte for byte as it stood in bomProcessingService.ts,
 * which re-exports it. Moved here by FDAW-472 B (3.3.6) so that logger.ts can scrub its arguments with the same
 * functions without loading bomProcessingService and its dependencies (which import the logger). No imports.
 * MUST stay in sync with ReARM's UrlCredentials.java.
 */

/**
 * S10: a URL token, a scheme, `://` and the authority up to the first `/`, `?`, `#` or whitespace.
 * Bounded on the left by any character that cannot be part of a scheme, so it is found at the start
 * of a value, inside free text and after `=` (FDAW-6 departure: wider than ADDRESS_PATTERN's bound).
 * Group 1 is the scheme, group 2 the authority. Single character classes only: linear on any input.
 */
export const CREDENTIAL_URL_PATTERN = /(?<![A-Za-z0-9+.-])([A-Za-z][A-Za-z0-9+.-]*):\/\/([^\/?#\s]*)/

/**
 * FDAW-472 3.1: the schemes in which a user name alone (no `:`, no raw `@`) is kept, because SSH
 * authenticates by key and the name is a fixed account name. In every other scheme any userinfo is a
 * credential. MUST stay in sync with SSH_SCHEMES in ReARM's UrlCredentials.java.
 */
export const SSH_SCHEMES = new Set(['ssh', 'git+ssh', 'ssh+git', 'sftp', 'scp', 'svn+ssh'])

/** The three URL-valued purl qualifiers the purl specification defines. */
export const URL_PURL_QUALIFIERS = new Set(['repository_url', 'download_url', 'vcs_url'])

/**
 * The userinfo of an authority (everything before its last `@`, RFC 3986) when it is a credential:
 * a userinfo with a password (`user:pass`), any userinfo in a scheme outside SSH_SCHEMES (FDAW-472 3.1), or a userinfo that itself
 * carries a raw `@` in any scheme (malformed: RFC 3986 encodes it, so a hand-written `u:p@ss@host` or
 * `git@token@host` is read as hiding a secret). Undefined otherwise.
 */
export function credentialUserinfo(scheme: string, authority: string): string | undefined {
  const at = authority.lastIndexOf('@')
  if (at <= 0) return undefined
  const userinfo = authority.slice(0, at)
  if (userinfo.includes(':') || userinfo.includes('@') || !SSH_SCHEMES.has(scheme.toLowerCase())) return userinfo
  return undefined
}

/**
 * Every URL token of a string with its credential userinfo removed (S10). Returns the string itself
 * when no token carries a credential.
 */
export function stripUrlCredentials(value: string): string {
  if (typeof value !== 'string' || !value.includes('://')) return value
  const pattern = new RegExp(CREDENTIAL_URL_PATTERN.source, 'g')
  let changed = false
  const out = value.replace(pattern, (whole: string, scheme: string, authority: string) => {
    const userinfo = credentialUserinfo(scheme, authority)
    if (userinfo === undefined) return whole
    changed = true
    return `${scheme}://${authority.slice(userinfo.length + 1)}`
  })
  return changed ? out : value
}

/**
 * S10 on one purl-shaped string (FDAW-6 review F-12, widened by FDAW-512 3.1): the name is kept, but the
 * rule now covers every part of the value, in five steps: (1) split at the first `#` into the head and the
 * subpath (`#` included), and the head at its first `?` into the base and the query; (2) the base through
 * stripUrlCredentials; (3) the query split on `&`, each pair first, for a `repository_url`, `download_url`
 * or `vcs_url` key, by string surgery on its encoded value (decoded with decodeURIComponent, a `+` staying
 * a `+`, for the test; when it carries a credential userinfo, the userinfo's bytes, from after `://` (raw
 * or `%3A%2F%2F`) up to and including the last `@` (raw or `%40`) before the authority ends, are cut from
 * the encoded value), then every pair through stripUrlCredentials; (4) the subpath through
 * stripUrlCredentials; (5) the parts joined again. Each qualifier is read on its own, so a URL never runs
 * across the `&` between two qualifiers. Every other byte is kept; the string itself when nothing changed.
 * MUST stay in sync with stripPurl in ReARM's UrlCredentials.java.
 */
export function stripPurlQualifierCredentials(purl: string): string {
  if (typeof purl !== 'string') return purl
  const hashAt = purl.indexOf('#')
  const head = hashAt < 0 ? purl : purl.slice(0, hashAt)
  const subpath = hashAt < 0 ? '' : purl.slice(hashAt)
  const queryAt = head.indexOf('?')
  const base = queryAt < 0 ? head : head.slice(0, queryAt)
  const strippedBase = stripUrlCredentials(base)
  const strippedSubpath = stripUrlCredentials(subpath)
  let changed = strippedBase !== base || strippedSubpath !== subpath
  if (queryAt < 0) return changed ? `${strippedBase}${strippedSubpath}` : purl
  const pairs = head.slice(queryAt + 1).split('&')
  const edited = pairs.map((pair) => {
    const next = stripUrlCredentials(stripQualifierPair(pair))
    if (next !== pair) changed = true
    return next
  })
  if (!changed) return purl
  return `${strippedBase}?${edited.join('&')}${strippedSubpath}`
}

/**
 * One `key=value` pair of a purl with the credential of a `repository_url`, `download_url` or `vcs_url`
 * value cut (step 3 of stripPurlQualifierCredentials); the pair itself otherwise. MUST stay in sync with
 * stripQualifier in ReARM's UrlCredentials.java.
 */
function stripQualifierPair(pair: string): string {
  const eq = pair.indexOf('=')
  if (eq < 0) return pair
  const key = pair.slice(0, eq)
  if (!URL_PURL_QUALIFIERS.has(key.toLowerCase())) return pair
  const encoded = pair.slice(eq + 1)
  let decoded: string
  try { decoded = decodeURIComponent(encoded) } catch { decoded = encoded }
  const m = new RegExp(`^${CREDENTIAL_URL_PATTERN.source}`).exec(decoded)
  if (!m) return stripSchemelessQualifier(key, encoded, decoded, pair)
  if (credentialUserinfo(m[1], m[2]) === undefined) return pair
  const sep = /:\/\/|%3A%2F%2F/i.exec(encoded)
  if (!sep) return pair
  const authStart = sep.index + sep[0].length
  const endMatch = /\/|%2F|\?|%3F|#|%23/i.exec(encoded.slice(authStart))
  const authEnd = endMatch ? authStart + endMatch.index : encoded.length
  const authority = encoded.slice(authStart, authEnd)
  let cut = -1
  for (const m2 of authority.matchAll(/@|%40/gi)) cut = m2.index! + m2[0].length
  if (cut < 0) return pair
  return `${key}=${encoded.slice(0, authStart)}${encoded.slice(authStart + cut)}`
}

/**
 * FDAW-472 3.1 (FDAW-471): a qualifier value with no scheme, such as `user:pw@ghcr.io/ns` (the purl
 * specification writes an oci registry that way). Its authority is the decoded value up to the first
 * `/`, `?` or `#`; when that holds an `@` after a non-empty userinfo, the encoded value is cut from its
 * start up to and including the last `@` (raw or `%40`) inside the encoded authority. Kept: the scp form
 * of a `vcs_url` (`git@github.com:org/repo`: a user name with no `:` and no `@`, and a host part holding
 * a `:`). Only for qualifier values, never for free text, where a scheme-less `a:b@c` reads as an
 * e-mail address. MUST stay in sync with stripSchemelessQualifier in ReARM's UrlCredentials.java.
 */
function stripSchemelessQualifier(key: string, encoded: string, decoded: string, pair: string): string {
  const endAt = decoded.search(/[\/?#]/)
  const authority = endAt < 0 ? decoded : decoded.slice(0, endAt)
  const at = authority.lastIndexOf('@')
  if (at <= 0) return pair
  const user = authority.slice(0, at)
  const host = authority.slice(at + 1)
  if (key.toLowerCase() === 'vcs_url' && !user.includes(':') && !user.includes('@') && host.includes(':')) return pair
  const endMatch = /\/|%2F|\?|%3F|#|%23/i.exec(encoded)
  const encodedEnd = endMatch ? endMatch.index : encoded.length
  let cut = -1
  for (const m of encoded.slice(0, encodedEnd).matchAll(/@|%40/gi)) cut = m.index! + m[0].length
  if (cut < 0) return pair
  return `${key}=${encoded.slice(cut)}`
}

/**
 * The per-string S10 rule of a whole-document walk (FDAW-499 a, design 3.1): a value that starts with `pkg:`
 * through the package-URL rule (stripPurlQualifierCredentials), every other value through the scheme-URL rule
 * (stripUrlCredentials). The string itself when nothing changed. stripUrlCredentialsInEveryText is written over
 * stripCredentialsInEveryString, so there is one walk.
 */
export function stripCredentialText(value: string): string {
  return value.startsWith('pkg:') ? stripPurlQualifierCredentials(value) : stripUrlCredentials(value)
}

/**
 * FDAW-499 a (design 3.1): every string value of a document, at any depth, through stripCredentialText; object
 * keys are never edited. Copy on change: an unchanged subtree is the same instance, and a document with nothing
 * to strip is returned as the input itself with count 0. `count` is the number of string values edited. No
 * logging (this file imports nothing); the caller logs the count. Used on an SPDX document before it is
 * converted, so the fields the converter derives from its text (such as a component's group) carry no login the
 * S10 rule removes. `onEdited`, when given, is called once per edited string value with its new text.
 */
export function stripCredentialsInEveryString(doc: any, onEdited?: (next: string) => void): { value: any, count: number } {
  let count = 0
  const visit = (value: any): any => {
    if (typeof value === 'string') {
      const next = stripCredentialText(value)
      if (next !== value) {
        count++
        if (onEdited) onEdited(next)
      }
      return next
    }
    if (!value || typeof value !== 'object') return value
    if (Array.isArray(value)) {
      let copy: any[] | null = null
      for (let i = 0; i < value.length; i++) {
        const next = visit(value[i])
        if (next !== value[i]) {
          copy = copy ?? value.slice()
          copy[i] = next
        }
      }
      return copy ?? value
    }
    let copy: any = null
    for (const key of Object.keys(value)) {
      const child = value[key]
      const next = visit(child)
      if (next !== child) {
        copy = copy ?? { ...value }
        copy[key] = next
      }
    }
    return copy ?? value
  }
  const value = visit(doc)
  return count ? { value, count } : { value: doc, count: 0 }
}
