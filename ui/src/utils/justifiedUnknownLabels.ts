// The FDA-facing words for the justified-unknown codes (FDAW-14 3.11). One map, used by the
// bulk dialog, the per-component editor and the list row. The addendum prints its own lower-case
// reason texts (fdaLabels.ts UNKNOWN_REASON_TEXT, the server's FdaDocumentText.unknownReasonText,
// FDAW-78), not these labels, so the document matches the server's line for line.

import { humanizeEnum } from './fdaLabels'

export type JustifiedUnknownReason = 'NO_COMMITTED_END_OF_SUPPORT' | 'COMMUNITY_PROJECT'
    | 'SUPPLIER_PUBLISHES_NO_DATE' | 'DISTRIBUTION_PUBLISHES_NO_HASH' | 'VENDORED_SOURCE_NO_HASH'
    | 'PUBLISHED_HASH_NOT_CAPTURED' | 'OTHER'

export const JUSTIFIED_UNKNOWN_LABELS: Record<JustifiedUnknownReason, string> = {
    NO_COMMITTED_END_OF_SUPPORT: 'No committed end of support',
    COMMUNITY_PROJECT: 'Community project, no support commitment',
    SUPPLIER_PUBLISHES_NO_DATE: 'Supplier publishes no end-of-support date',
    DISTRIBUTION_PUBLISHES_NO_HASH: 'Distribution publishes no per-package hash',
    VENDORED_SOURCE_NO_HASH: 'Vendored source, no distributed artifact to hash',
    PUBLISHED_HASH_NOT_CAPTURED: 'Registry publishes a hash; the build SBOM did not record it',
    OTHER: 'Other (explain)'
}

/** The codes the server accepts for an end-of-support unknown (JustifiedUnknownField.END_OF_SUPPORT). */
export const END_OF_SUPPORT_CODES: JustifiedUnknownReason[] =
    ['NO_COMMITTED_END_OF_SUPPORT', 'COMMUNITY_PROJECT', 'SUPPLIER_PUBLISHES_NO_DATE', 'OTHER']

/** The codes the server accepts for a hash justification (JustifiedUnknownField.HASH). */
export const HASH_CODES: JustifiedUnknownReason[] =
    ['DISTRIBUTION_PUBLISHES_NO_HASH', 'VENDORED_SOURCE_NO_HASH', 'PUBLISHED_HASH_NOT_CAPTURED', 'OTHER']

/** The hash panel's Explanation box: the text FDA reads in the missing-information document (FDAW-159 3.8). */
export const HASH_EXPLANATION_LABEL = 'Explanation (printed in the FDA package\'s missing-information document; required for Other)'

/** The hash panel's audit reason box: never printed (FDAW-159 3.8). */
export const HASH_REASON_LABEL = 'Reason for this change (audit only, never printed; required to clear)'

/** The hint under the hash reason select while a code a registry component rarely fits is chosen (FDAW-159 3.8). */
export const REGISTRY_HINT = 'npm, PyPI, Maven Central and most package registries publish a hash: if the component'
    + ' came from one, choose "Registry publishes a hash; the build SBOM did not record it".'

/** Whether the panel shows {@link REGISTRY_HINT} for the chosen code: OTHER and DISTRIBUTION_PUBLISHES_NO_HASH. */
export function showsRegistryHint (code: string | null | undefined): boolean {
    return code === 'OTHER' || code === 'DISTRIBUTION_PUBLISHES_NO_HASH'
}

/** The server's bound on an unknown's text. */
export const JUSTIFIED_UNKNOWN_TEXT_MAX = 512

/** The label of a code; a code this build does not know reads humanized (FDAW-78 3.1), never raw. */
export function justifiedUnknownLabel (code: string | null | undefined): string {
    if (!code) return ''
    return (JUSTIFIED_UNKNOWN_LABELS as Record<string, string>)[code] ?? humanizeEnum(code)
}

export function justifiedUnknownOptions (codes: JustifiedUnknownReason[]): Array<{ label: string, value: string }> {
    return codes.map(c => ({ label: JUSTIFIED_UNKNOWN_LABELS[c], value: c }))
}

/**
 * Problems with an unknown about to be sent, phrased for the operator: OTHER needs a text, and
 * the text is bounded as the server bounds it. Empty when it can be sent.
 */
export function validateJustifiedUnknown (code: string | null | undefined, text: string | null | undefined): string[] {
    const out: string[] = []
    const t = (text ?? '').trim()
    if (code === 'OTHER' && !t) out.push('The code Other needs a text explaining why the information cannot be given.')
    // eslint-disable-next-line no-control-regex
    if (t.length > JUSTIFIED_UNKNOWN_TEXT_MAX || /[\u0000-\u0008\u000b\u000c\u000e-\u001f]/.test(t)) {
        out.push(`The text is longer than ${JUSTIFIED_UNKNOWN_TEXT_MAX} characters or holds a control character.`)
    }
    return out
}
