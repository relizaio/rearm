// The package registry hash lookup of a hashless component (FDAW-168 3.7, 3.11): the state labels and the panel's
// fixed texts. The state's `detail` sentence comes from the server (RegistryHashTexts), never from a registry; the
// label here is the short word shown before it.

export type RegistryHashState = 'NOT_APPLICABLE' | 'OFF' | 'NOT_REQUESTED' | 'PENDING' | 'FOUND' | 'NOT_FOUND'
    | 'AMBIGUOUS' | 'TOO_LARGE' | 'MISMATCH' | 'FAILED'

export interface RegistryHashLookup {
    state: RegistryHashState
    registry: string | null
    file: string | null
    fetchedAt: string | null
    detail: string
}

/** One label per value of the GraphQL enum RegistryHashState (T-13 checks it against the schema). */
export const REGISTRY_HASH_STATE_LABELS: Record<RegistryHashState, string> = {
    NOT_APPLICABLE: 'Not looked up',
    OFF: 'Off',
    NOT_REQUESTED: 'Not requested',
    PENDING: 'Pending',
    FOUND: 'Found',
    NOT_FOUND: 'Not found',
    AMBIGUOUS: 'Several files',
    TOO_LARGE: 'Too large',
    MISMATCH: 'Digest mismatch',
    FAILED: 'Failed'
}

/** The label of a state; a state this UI does not know yet is shown by its name rather than hidden. */
export function registryHashStateLabel (state: string | null | undefined): string {
    if (!state) return ''
    return (REGISTRY_HASH_STATE_LABELS as Record<string, string>)[state] ?? state
}

/** The "Package registry" text after a component in the panel: the label, then the server's sentence. */
export function registryHashText (lookup: RegistryHashLookup | null | undefined): string | null {
    if (!lookup?.state) return null
    const label = registryHashStateLabel(lookup.state)
    return lookup.detail ? `Package registry: ${label} \u2014 ${lookup.detail}` : `Package registry: ${label}`
}

export const REGISTRY_LOOKUP_BUTTON = 'Look up in package registries'
export const REGISTRY_REBUILD_LINE = 'Rebuild the draft to add the hashes found'
/** The server's OFF detail, used as the disabled button's tooltip when no row carries it. */
export const REGISTRY_OFF_DETAIL = 'Package registry lookups are off for this organization or not available on this'
    + ' installation'

export interface RegistryLookupView {
    /** The rows carry a lookup at all (a backend without the feature answers none: no button, no line). */
    shown: boolean
    /** The lookups are off (instance or organization): the button is disabled with {@link offDetail}. */
    off: boolean
    offDetail: string
    /** At least one row is FOUND: the rebuild line shows. */
    anyFound: boolean
}

/** What the panel shows for its rows' lookups. OFF is a property of the organization, so one OFF row decides. */
export function registryLookupView (rows: Array<{ registryHash?: RegistryHashLookup | null }>): RegistryLookupView {
    const lookups = rows.map(r => r.registryHash).filter((l): l is RegistryHashLookup => !!l?.state)
    const offRow = lookups.find(l => l.state === 'OFF')
    return {
        shown: lookups.length > 0,
        off: !!offRow,
        offDetail: offRow?.detail || REGISTRY_OFF_DETAIL,
        anyFound: lookups.some(l => l.state === 'FOUND')
    }
}
