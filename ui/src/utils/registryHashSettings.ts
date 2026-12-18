// The organization's package registry hash setting (FDAW-168 3.7, 3.11): Organization Settings > Admin Settings >
// Regulatory. The installation makes the lookups available; an organization administrator turns them on and keeps
// the skip patterns that stop a private name being sent to a public registry.

import gql from 'graphql-tag'

export interface RegistryHashSettingsState {
    available: boolean
    enabled: boolean
    skipPatterns: string[]
}

export const REGISTRY_HASH_SETTINGS_QUERY = gql`
    query registryHashSettings($orgUuid: ID!) {
        registryHashSettings(orgUuid: $orgUuid) { available enabled skipPatterns }
    }`

export const SET_REGISTRY_HASH_SETTINGS = gql`
    mutation setRegistryHashSettings($orgUuid: ID!, $enabled: Boolean!, $skipPatterns: [String!]!) {
        setRegistryHashSettings(orgUuid: $orgUuid, enabled: $enabled, skipPatterns: $skipPatterns) {
            available enabled skipPatterns
        }
    }`

export const REGISTRY_HASH_LABEL = 'Package registry hashes'
export const REGISTRY_HASH_HELP = 'When on, ReARM sends the name and version of each component without a hash to npm,'
    + ' PyPI or Maven Central (or this installation\'s mirrors) to read its published hash. Add a pattern for every'
    + ' private package namespace, for example @acme/, so its name is never sent to a public registry.'
/** The server's refusal text (RegistryHashTexts.NOT_AVAILABLE), shown while the installation does not offer it. */
export const REGISTRY_HASH_NOT_AVAILABLE = 'Package registry lookups are not available on this installation'
export const REGISTRY_HASH_PATTERNS_LABEL = 'Skip patterns (one per line)'
export const REGISTRY_HASH_ADMIN_NOTE = 'An organization administrator changes this.'
export const REGISTRY_HASH_UNREAD = 'The setting could not be read.'

/** The answer read as the state, or null when it is not one (nothing is shown that was not read). */
export function registryHashSettingsOf (raw: any): RegistryHashSettingsState | null {
    if (!raw || typeof raw.available !== 'boolean' || typeof raw.enabled !== 'boolean'
        || !Array.isArray(raw.skipPatterns)) return null
    return { available: raw.available, enabled: raw.enabled,
        skipPatterns: raw.skipPatterns.filter((p: unknown) => typeof p === 'string') }
}

/** The pattern box as the list sent: one pattern per line, trimmed, empty lines dropped (the server de-duplicates). */
export function parseSkipPatterns (text: string): string[] {
    return text.split(/\r?\n/).map(l => l.trim()).filter(l => l !== '')
}

/** The stored patterns as the box's text. */
export function skipPatternsText (patterns: string[]): string {
    return patterns.join('\n')
}
