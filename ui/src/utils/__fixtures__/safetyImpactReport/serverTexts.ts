// The texts the server sends in the rows of the Safety impact report (declarerText, changeText, groupText, statusText,
// concludedByText). The page prints what it receives and holds none of them; the specs build report data with these.

/** Who declared a level, as the server sends it in declarerText. */
export const SUPPLIER_DECLARED = 'Supplier-declared level (unverified)'
export const SELF_DECLARED = 'Self-declared level (imported, unverified)'

/** The fixed text of each change, as the server sends it in changeText. */
export const CHANGE_TEXTS: Record<string, string> = {
    ADDED: 'Level added',
    REMOVED: 'Level removed',
    RAISED: 'Level raised',
    LOWERED: 'Level lowered',
    LEVEL_CHANGED: 'Level changed (not comparable by rank)',
    DECLARER_CHANGED: 'Declared by a different issuer',
    PACKAGE_VERSION_CHANGED: 'Other package version, same level',
    DECIDED_AFTER_BASELINE: 'Same level on both sides, but the baseline release\'s level was recorded after the'
        + ' baseline: the level at the baseline is not known'
}

/** The fixed text of each finding group, as the server sends it in groupText. A sort, never a conclusion. */
export const GROUP_TEXTS: Record<string, string> = {
    NEEDS_SAFETY_IMPACT_REVIEW: 'Needs a safety impact review',
    INVESTIGATE_FIRST: 'Investigate first',
    CONTEXT: 'Context'
}

/** The fixed text of each decision status, as the server sends it in statusText. */
export const STATUS_TEXTS: Record<string, string> = {
    NO_CONCLUSION: 'No residual risk conclusion recorded',
    RECONFIRMATION_NEEDED: 'Conclusion recorded before the finding last became exploitable: to be confirmed again',
    CONCLUDED: 'Conclusion recorded'
}

/** Who concluded, when no name is stored, as the server sends it in concludedByText. */
export const CONCLUDER_TEXTS: Record<string, string> = {
    USER: 'a user (name not recorded)',
    API_KEY: 'an API key',
    AUTOMATED: 'automation',
    UNKNOWN: 'an unknown user'
}

/** Every text above, for the word check. */
export const SERVER_TEXTS: string[] = [
    SUPPLIER_DECLARED, SELF_DECLARED, ...Object.values(CHANGE_TEXTS), ...Object.values(GROUP_TEXTS),
    ...Object.values(STATUS_TEXTS), ...Object.values(CONCLUDER_TEXTS)
]
