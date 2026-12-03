/**
 * FDAW-222 (S0-4): a residual risk conclusion is recorded on a release, branch or component analysis, not on an
 * organization-wide (or resource group) one; the server refuses a write that sends one there. Pure functions, no
 * text: the dialog texts are in utils/assessmentFields.ts.
 */

const BROAD_SCOPES = ['ORG', 'RESOURCE_GROUP']
const CONCLUSION_KEYS = ['residualRiskAcceptability', 'residualRiskRationale', 'riskFileReference', 'patchDisposition']
const CREATE_SCOPE_ORDER = ['COMPONENT', 'RELEASE', 'BRANCH', 'ORG']

/** False for ORG and RESOURCE_GROUP, true otherwise (no scope chosen yet is not a refusal). */
export function conclusionAllowedAtScope (scope: string | null | undefined): boolean {
    return !scope || !BROAD_SCOPES.includes(scope)
}

/** At a scope where no conclusion is recorded, a copy of the input without the four conclusion keys; else the input. */
export function withoutConclusionAt (scope: string | null | undefined, input: Record<string, unknown>): Record<string, unknown> {
    if (conclusionAllowedAtScope(scope)) return input
    const copy: Record<string, unknown> = { ...input }
    for (const key of CONCLUSION_KEYS) delete copy[key]
    return copy
}

/** The Create dialog's default scope: the first of COMPONENT, RELEASE, BRANCH, ORG offered; ORG when none is. */
export function defaultCreateScope (offered: string[]): string {
    return CREATE_SCOPE_ORDER.find(scope => offered.includes(scope)) || 'ORG'
}
