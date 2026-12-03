// Organization Settings tabs that moved under Programmatic Access. An old link (?tab=freeFormKeys, ?tab=apiKeyGroups)
// lands on Programmatic Access with that sub-tab selected.

/** The Programmatic Access sub-tabs, in the order they show. API Key Groups follows Free Form Keys: groups hold FREEFORM keys; Customers follows External Keys: customers hold EXTERNAL keys. */
export const PROGRAMMATIC_SUBTABS = ['freeFormKeys', 'apiKeyGroups', 'userKeys', 'scopedKeys', 'federatedIdentities', 'externalKeys', 'customers'] as const
export type ProgrammaticSubTab = typeof PROGRAMMATIC_SUBTABS[number]

/** The tab every former top-level key tab now lives under. */
export const PROGRAMMATIC_TAB = 'programmaticAccess'

const FORMER_TOP_LEVEL: readonly ProgrammaticSubTab[] = ['freeFormKeys', 'apiKeyGroups']

/** Where a requested top-level tab lands: a former key tab becomes Programmatic Access with its sub-tab; any other tab as is. */
export function resolveOrgSettingsTab (tab: string): { tab: string, programmaticSubTab: ProgrammaticSubTab | null } {
    const sub = FORMER_TOP_LEVEL.find((t) => t === tab) ?? null
    return sub ? { tab: PROGRAMMATIC_TAB, programmaticSubTab: sub } : { tab, programmaticSubTab: null }
}

/** FDAW-174: the texts moved from General to Regulatory; an old General link with their anchor asks for Regulatory. */
/** FDAW-240: the id of the Submission and labeling text heading on the Regulatory sub-tab. */
export const LABELING_TEXT_ANCHOR_ID = 'submission-labeling-text'
export const SUBMISSION_TEXTS_HASH = '#' + LABELING_TEXT_ANCHOR_ID
export function adminSubTabRequested (t: string | undefined | null, hash: string | undefined | null): string | undefined | null {
    return t === 'general' && hash === SUBMISSION_TEXTS_HASH ? 'regulatory' : t
}
