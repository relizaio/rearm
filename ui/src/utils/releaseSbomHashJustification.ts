// The hash half of the bulk dialog (FDAW-14 3.3, 3.9): justify why components of a release
// SBOM carry no hash. It needs COMPONENT WRITE, not organization write, so it is offered to a
// product-scoped writer whose support half is disabled. A head is one release's document, so
// there is no release-scope radio here.

import gql from 'graphql-tag'
import type { MutationClient } from './setSbomComponentSupport'
import type { BulkSelectorChoice } from './bulkSelectorForm'
import { selectorInput, validateSelector } from './bulkSelectorForm'
import { validateJustifiedUnknown } from './justifiedUnknownLabels'
import type { RegistryHashLookup } from './registryHashLabels'

/** Shown, and nothing else, when the release has no release SBOM identity yet. */
export const NO_IDENTITY_SENTENCE = 'No release SBOM identity exists for this release yet: publish it to TEA'
    + ' or build a package first'

export interface ReleaseSbomHead { uuid: string, profileName: string, latestVersion: number, hashlessCount: number }

export interface HashlessComponent {
    key: string
    name: string | null
    version: string | null
    justification: { code: string, text: string | null, bulkAct: string | null } | null
    /** The package registry lookup (FDAW-168); absent when the backend does not serve it (the CE mirror lags). */
    registryHash?: RegistryHashLookup | null
}

export interface HashJustificationResult {
    releaseSbom: string
    revision: number
    hashes: Array<{ key: string, code: string, bulkAct: string | null }>
    skippedKeys: string[]
}

export const RELEASE_SBOMS_QUERY = gql`
    query releaseSboms($releaseUuid: ID!) {
        releaseSboms(releaseUuid: $releaseUuid) { uuid profileName latestVersion hashlessCount }
    }`

export const RELEASE_SBOM_HASHLESS_QUERY = gql`
    query releaseSbomHashlessComponents($releaseSbom: ID!) {
        releaseSbomHashlessComponents(releaseSbom: $releaseSbom) {
            key
            name
            version
            justification { code text bulkAct }
        }
    }`

const REGISTRY_HASH_SELECTION = `
            registryHash { state registry file fetchedAt detail }`

/** The hashless list with each row's package registry lookup (FDAW-168 3.7; Pro). */
export const RELEASE_SBOM_HASHLESS_REGISTRY_QUERY = gql`
    query releaseSbomHashlessComponentsWithRegistry($releaseSbom: ID!) {
        releaseSbomHashlessComponents(releaseSbom: $releaseSbom) {
            key
            name
            version
            justification { code text bulkAct }${REGISTRY_HASH_SELECTION}
        }
    }`

/** Queue the package registry lookups of a head's hashless components (FDAW-168 3.7); answers the list. */
export const LOOK_UP_REGISTRY_HASHES = gql`
    mutation lookUpRegistryHashes($releaseSbom: ID!) {
        lookUpRegistryHashes(releaseSbom: $releaseSbom) {
            key
            name
            version
            justification { code text bulkAct }${REGISTRY_HASH_SELECTION}
        }
    }`

export const RELEASE_SBOM_HASHLESS_SELECTOR_COUNT = gql`
    query releaseSbomHashlessSelectorCount($releaseSbom: ID!, $selector: SupportBulkSelectorInput!) {
        releaseSbomHashlessSelectorCount(releaseSbom: $releaseSbom, selector: $selector)
    }`

const RESULT_SELECTION = `
            releaseSbom
            revision
            hashes { key code bulkAct }
            skippedKeys`

export const SET_HASH_JUSTIFICATION = gql`
    mutation setReleaseSbomHashJustification($releaseSbom: ID!, $keys: [String!]!, $code: JustifiedUnknownReason!,
            $text: String, $reason: String) {
        setReleaseSbomHashJustification(releaseSbom: $releaseSbom, keys: $keys, code: $code, text: $text,
                reason: $reason) {${RESULT_SELECTION}
        }
    }`

export const CLEAR_HASH_JUSTIFICATION = gql`
    mutation clearReleaseSbomHashJustification($releaseSbom: ID!, $keys: [String!]!, $reason: String!) {
        clearReleaseSbomHashJustification(releaseSbom: $releaseSbom, keys: $keys, reason: $reason) {${RESULT_SELECTION}
        }
    }`

export const BULK_HASH_JUSTIFICATION_BY_SELECTOR = gql`
    mutation bulkSetReleaseSbomHashJustificationBySelector($releaseSbom: ID!, $selector: SupportBulkSelectorInput!,
            $code: JustifiedUnknownReason!, $text: String, $reason: String) {
        bulkSetReleaseSbomHashJustificationBySelector(releaseSbom: $releaseSbom, selector: $selector, code: $code,
                text: $text, reason: $reason) {${RESULT_SELECTION}
        }
    }`

type QueryClient = { query (opts: any): Promise<{ data?: any }> }

/** Appended to the label of the head the draft builds, only with two or more heads (FDAW-394 3.4). */
export const DRAFT_HEAD_SUFFIX = ' (the draft uses this one)'

/**
 * The select label of a head, shown only when there are two or more (FDAW-171 3.5, D-4): the profile name is
 * there only to tell two heads apart.
 */
export function headLabel (h: ReleaseSbomHead, preferred = false): string {
    return `SBOM profile ${h.profileName}: version ${h.latestVersion}, ${h.hashlessCount} without a hash` + (preferred ? DRAFT_HEAD_SUFFIX : '')
}

/** The one line that replaces the select when the release has one head; no profile name. */
export function singleHeadLine (h: ReleaseSbomHead): string {
    return `Release SBOM version ${h.latestVersion}: ${h.hashlessCount} ${h.hashlessCount === 1 ? 'component' : 'components'}`
        + ' without a hash'
}

/** The grey line under a non-zero Count matches (FDAW-171 3.5, F-2). */
export const HASH_SELECTOR_SKIP_NOTE = 'This count includes components that already have a justification; Justify'
    + ' keeps theirs and writes the others.'

/** Count matches at zero (FDAW-171 3.5). */
export function hashNoMatchText (label: string): string {
    return `No component without a hash matches ${label} in this release SBOM.`
}

/** `left as justified` entries of a result: the keys a sweep did not replace. */
export function skippedKeysText (r: HashJustificationResult | null): string[] {
    return (r?.skippedKeys ?? []).map(k => `${k}: left as justified`)
}

export async function loadReleaseSbomHeads (client: QueryClient, releaseUuid: string): Promise<ReleaseSbomHead[]> {
    const resp = await client.query({ query: RELEASE_SBOMS_QUERY, variables: { releaseUuid }, fetchPolicy: 'no-cache' })
    return (resp.data as any)?.releaseSboms ?? []
}

/**
 * The hashless list, with each row's registry lookup where the backend serves it. A backend without the field (the
 * CE mirror until its sync) refuses the whole document, so the list is then read without it and no row has a lookup.
 */
export async function loadHashlessComponents (client: QueryClient, releaseSbom: string): Promise<HashlessComponent[]> {
    try {
        const resp = await client.query({ query: RELEASE_SBOM_HASHLESS_REGISTRY_QUERY, variables: { releaseSbom },
            fetchPolicy: 'no-cache' })
        const rows = (resp.data as any)?.releaseSbomHashlessComponents
        if (Array.isArray(rows)) return rows
    } catch {
        // fall through to the list without the lookup
    }
    const resp = await client.query({ query: RELEASE_SBOM_HASHLESS_QUERY, variables: { releaseSbom },
        fetchPolicy: 'no-cache' })
    return (resp.data as any)?.releaseSbomHashlessComponents ?? []
}

/** Ask for the package registry lookups of a head (COMPONENT WRITE); waits for no fetch. */
export async function lookUpRegistryHashes (client: MutationClient, releaseSbom: string): Promise<HashlessComponent[]> {
    const resp = await client.mutate({ mutation: LOOK_UP_REGISTRY_HASHES, variables: { releaseSbom },
        fetchPolicy: 'no-cache' })
    return (resp.data as any)?.lookUpRegistryHashes ?? []
}

export async function countHashlessBySelector (client: QueryClient, releaseSbom: string,
    choice: BulkSelectorChoice): Promise<number> {
    const resp = await client.query({ query: RELEASE_SBOM_HASHLESS_SELECTOR_COUNT,
        variables: { releaseSbom, selector: selectorInput(choice) }, fetchPolicy: 'no-cache' })
    return (resp.data as any)?.releaseSbomHashlessSelectorCount ?? 0
}

/** The input of one hash write: a code, its text, and the audit reason. */
export interface HashJustificationInput { code: string | null, text: string, reason: string }

/** Problems before the round trip; the server stays the authority. */
export function validateHashJustification (choice: BulkSelectorChoice, keys: string[],
    input: HashJustificationInput): string[] {
    const out: string[] = []
    if (choice.form === 'EXPLICIT' && !keys.length) out.push('Select at least one component.')
    out.push(...validateSelector(choice))
    if (!input.code) out.push('Choose why the hash cannot be given.')
    else out.push(...validateJustifiedUnknown(input.code, input.text))
    return out
}

/**
 * Shown (the checked keys) goes to setReleaseSbomHashJustification; By ecosystem or By
 * namespace goes to the selector mutation. Exactly one call either way.
 */
export async function submitHashJustification (client: MutationClient, releaseSbom: string,
    choice: BulkSelectorChoice, keys: string[], input: HashJustificationInput): Promise<HashJustificationResult> {
    const common = { releaseSbom, code: input.code, text: input.text.trim() || null, reason: input.reason.trim() || null }
    if (choice.form === 'EXPLICIT') {
        const resp = await client.mutate({ mutation: SET_HASH_JUSTIFICATION, variables: { ...common, keys } })
        return (resp.data as any)?.setReleaseSbomHashJustification
    }
    const resp = await client.mutate({ mutation: BULK_HASH_JUSTIFICATION_BY_SELECTOR,
        variables: { ...common, selector: selectorInput(choice) } })
    return (resp.data as any)?.bulkSetReleaseSbomHashJustificationBySelector
}

/** Clearing needs a reason: the audit row is the only record that it happened. */
export async function clearHashJustification (client: MutationClient, releaseSbom: string, keys: string[],
    reason: string): Promise<HashJustificationResult> {
    if (!reason.trim()) throw new Error('Clearing a hash justification needs a reason.')
    const resp = await client.mutate({ mutation: CLEAR_HASH_JUSTIFICATION,
        variables: { releaseSbom, keys, reason: reason.trim() } })
    return (resp.data as any)?.clearReleaseSbomHashJustification
}
