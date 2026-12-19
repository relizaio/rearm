// The bulk dialog's selector forms (FDAW-14 3.4, 3.9): which components a sweep reaches when
// it is not the shown list. Pure helpers and the two selector documents, so the rules are
// tested here rather than in ReleaseView, which no spec mounts.

import gql from 'graphql-tag'
import type { MutationClient } from './setSbomComponentSupport'
import { bulkSupportVariables, newBulkOutcome, tallyBulkResponse, validateBulkInput } from './useBulkAttest'
import type { BulkAttestInput, BulkOutcome } from './useBulkAttest'

/** `EXPLICIT` is today's walk of the shown list; the other two are server-side selectors. */
export type BulkSelectorForm = 'EXPLICIT' | 'TYPE' | 'NAMESPACE'
/** Where a selector looks: the page's release, or every release of the organization. */
export type BulkSelectorScope = 'RELEASE' | 'ORGANIZATION'

export interface BulkSelectorChoice {
    form: BulkSelectorForm
    type: string
    namespace: string
    scope: BulkSelectorScope
}

/** The server's cap on one selector call; above it the call is refused, never truncated. */
export const BULK_SELECTOR_CAP = 1000

/** The purl type rule the server applies (3.11). */
export const SELECTOR_TYPE_PATTERN = /^[a-z0-9.+-]{1,64}$/

export const SELECTOR_NAMESPACE_MAX = 256

export const SELECTOR_FORM_OPTIONS: Array<{ label: string, value: BulkSelectorForm }> = [
    { label: 'Shown components', value: 'EXPLICIT' },
    { label: 'By ecosystem', value: 'TYPE' },
    { label: 'By namespace', value: 'NAMESPACE' }
]

export const SELECTOR_SCOPE_OPTIONS: Array<{ label: string, value: BulkSelectorScope }> = [
    { label: 'This release', value: 'RELEASE' },
    { label: 'Whole organization (across the organization, every product)', value: 'ORGANIZATION' }
]

/**
 * FDAW-278 (FDAW-266 O-2 = B): the supplier sweep selects its components in one release; the supplier it writes is
 * a person's value on each matched component for the whole organization (every release and export that holds it),
 * and it replaces the supplier the SBOM states. A standing organization-wide supplier is a SUPPLIER rule, which only
 * fills where the SBOM states none (FDAW-266 O-1 = C).
 */
export const SUPPLIER_SCOPE_OPTIONS: Array<{ label: string, value: BulkSelectorScope }> = [
    { label: 'This release', value: 'RELEASE' }
]
export const SUPPLIER_ORG_SCOPE_TEXT = 'For a supplier across the organization, use a rule: Make it a rule opens'
    + ' Organization Settings > SBOM Rules. A rule also covers components that arrive later, but its supplier is used'
    + ' only where the SBOM states none. To replace a supplier the SBOM states, run this sweep in a release that holds'
    + ' the component, or set it on the component.'
export const SUPPLIER_SWEEP_EFFECT_TEXT = 'This writes the same supplier to every matching component of this release'
    + ' that has no supplier entered by a person or a rule; a component that has one is skipped, never replaced. The'
    + ' supplier is set on the component for the whole organization: it replaces the supplier the SBOM states, in'
    + ' every release and export that holds the component.'

/** The over-cap line of the confirm stage; the confirm button is disabled beside it. */
export const SELECTOR_OVER_CAP_TEXT = `Matches more than ${BULK_SELECTOR_CAP} components; narrow the selector`
    + ' by namespace or to this release, or use Shown components'

/** Defaults: today's form, and This release for the two selector forms (r2, F-2). */
export function emptySelectorChoice (): BulkSelectorChoice {
    return { form: 'EXPLICIT', type: '', namespace: '', scope: 'RELEASE' }
}

export function isSelectorForm (choice: BulkSelectorChoice): boolean {
    return choice.form === 'TYPE' || choice.form === 'NAMESPACE'
}

/** Problems with the selector, phrased as the server's own refusals (3.11). Empty for EXPLICIT. */
export function validateSelector (choice: BulkSelectorChoice): string[] {
    if (!isSelectorForm(choice)) return []
    const out: string[] = []
    if (!SELECTOR_TYPE_PATTERN.test(choice.type ?? '')) {
        out.push('The ecosystem (purl type) must match [a-z0-9.+-]{1,64}, for example deb or npm.')
    }
    if (choice.form === 'NAMESPACE') {
        const ns = (choice.namespace ?? '').trim()
        if (!ns) out.push('A namespace is required for By namespace, for example debian.')
        // eslint-disable-next-line no-control-regex
        else if (ns.length > SELECTOR_NAMESPACE_MAX || /[\u0000-\u001f]/.test(ns)) {
            out.push(`The namespace is longer than ${SELECTOR_NAMESPACE_MAX} characters or holds a control character.`)
        }
    }
    return out
}

/** The `SupportBulkSelectorInput` of a selector form; null for EXPLICIT. */
export function selectorInput (choice: BulkSelectorChoice): { form: string, type: string, namespace: string | null } | null {
    if (!isSelectorForm(choice)) return null
    return {
        form: choice.form,
        type: choice.type,
        namespace: choice.form === 'NAMESPACE' ? choice.namespace.trim() : null
    }
}

/** The release a selector call names: the page's release for This release, null across the organization. */
export function selectorRelease (choice: BulkSelectorChoice, pageReleaseUuid: string | null | undefined): string | null {
    return choice.scope === 'RELEASE' ? (pageReleaseUuid || null) : null
}

/** `deb` or `deb/debian`, for the confirm stage. */
export function selectorLabel (choice: BulkSelectorChoice): string {
    return choice.form === 'NAMESPACE' ? `${choice.type}/${choice.namespace.trim()}` : choice.type
}

/** The count line of the confirm stage (`bulk-selector-count`). */
export function selectorCountText (matched: number, scope: BulkSelectorScope): string {
    const where = scope === 'RELEASE' ? 'in this release' : 'across the organization'
    return `Matches ${matched} ${matched === 1 ? 'component' : 'components'} ${where}`
}

/** The count line at zero (FDAW-171 3.4): names the selector, never "Matches 0". */
export function selectorNoMatchText (choice: BulkSelectorChoice, scope: BulkSelectorScope): string {
    const what = choice.form === 'NAMESPACE' ? 'namespace' : 'ecosystem'
    const where = scope === 'RELEASE' ? 'in this release' : 'across the organization'
    return `No component matches ${what} ${selectorLabel(choice)} ${where}`
}

/**
 * A bulk confirm button's label (FDAW-319): no count at zero (the button is disabled then), "1 component" at one,
 * "<n> components" from two. `verb` is the label's fixed head, e.g. "Assign to", "Attest", "Apply to".
 */
export function bulkConfirmLabel (verb: string, count: number | null | undefined): string {
    const n = count ?? 0
    if (!(n > 0)) return `${verb} components`
    return `${verb} ${n} ${n === 1 ? 'component' : 'components'}`
}

/** The bulk dialog's title by its half (FDAW-396 walk item 10). */
export const BULK_DIALOG_TITLES = {
    support: 'Bulk support assessment',
    hashes: 'Justify missing hashes',
    supplier: 'Assign suppliers',
} as const
export function bulkDialogTitle (half: 'support' | 'hashes' | 'supplier'): string { return BULK_DIALOG_TITLES[half] }

/**
 * The grey line under a non-zero confirm count (FDAW-171 3.4, F-2): the server counts every non-root match,
 * so the line says what that number includes and what the sweep does with it.
 */
export function selectorSkipNote (half: 'support' | 'supplier', kind: 'LEVEL' | 'END_OF_SUPPORT' = 'LEVEL'): string {
    if (half === 'supplier') {
        return 'This count includes components that already have a supplier in ReARM, entered or given by an overlay'
            + ' rule; the sweep skips them and the result lists them as skipped.'
    }
    if (kind === 'END_OF_SUPPORT') {
        return 'This count includes components that already hold an end-of-support date or reason; the sweep skips'
            + ' them and the result lists them as skipped.'
    }
    return 'This count includes components that already hold a support attestation; the sweep skips them and the'
        + ' result lists them as skipped.'
}

export const SUPPORT_BULK_SELECTOR_COUNT = gql`
    query supportBulkSelectorCount($orgUuid: ID!, $selector: SupportBulkSelectorInput!, $releaseUuid: ID) {
        supportBulkSelectorCount(orgUuid: $orgUuid, selector: $selector, releaseUuid: $releaseUuid) {
            matched
            overCap
        }
    }`

export const BULK_SET_SUPPORT_BY_SELECTOR = gql`
    mutation bulkSetSbomComponentSupportBySelector(
        $orgUuid: ID!
        $selector: SupportBulkSelectorInput!
        $releaseUuid: ID
        $levelOfSupport: LevelOfSupport
        $justification: String
        $supportParty: SupportParty
        $endOfGuaranteedSupportDate: String
        $endOfSupportDate: String
        $endOfLifeDate: String
        $endOfSupportUnknown: JustifiedUnknownInput
        $reason: String
        $assessedAt: String
    ) {
        bulkSetSbomComponentSupportBySelector(
            orgUuid: $orgUuid
            selector: $selector
            releaseUuid: $releaseUuid
            levelOfSupport: $levelOfSupport
            justification: $justification
            supportParty: $supportParty
            endOfGuaranteedSupportDate: $endOfGuaranteedSupportDate
            endOfSupportDate: $endOfSupportDate
            endOfLifeDate: $endOfLifeDate
            endOfSupportUnknown: $endOfSupportUnknown
            reason: $reason
            assessedAt: $assessedAt
        ) {
            bulkAct
            matchedCount
            appliedCount
            skippedCount
            failedCount
            results { sbomComponentUuid outcome message }
        }
    }`

export interface SelectorCount { matched: number, overCap: boolean }

/** The confirm stage's preview, with the same selector and scope the write will send. */
export async function fetchSelectorCount (
    client: { query (opts: any): Promise<{ data?: any }> },
    orgUuid: string,
    choice: BulkSelectorChoice,
    pageReleaseUuid: string | null | undefined
): Promise<SelectorCount> {
    const resp = await client.query({
        query: SUPPORT_BULK_SELECTOR_COUNT,
        variables: { orgUuid, selector: selectorInput(choice), releaseUuid: selectorRelease(choice, pageReleaseUuid) },
        fetchPolicy: 'no-cache'
    })
    const c = (resp.data as any)?.supportBulkSelectorCount
    if (!c) throw new Error('the server returned no count for this selector')
    return { matched: c.matched, overCap: !!c.overCap }
}

/**
 * One selector call: no walk, no 200-id batching. The server refuses above the cap, so a
 * refusal comes back as an error and nothing is written.
 */
export async function submitBySelector (
    client: MutationClient,
    orgUuid: string,
    choice: BulkSelectorChoice,
    pageReleaseUuid: string | null | undefined,
    input: BulkAttestInput
): Promise<BulkOutcome> {
    const out = newBulkOutcome()
    const invalid = [...validateSelector(choice), ...validateBulkInput(input)]
    if (invalid.length) return { ...out, aborted: true, error: invalid.join(' ') }
    try {
        const resp = await client.mutate({
            mutation: BULK_SET_SUPPORT_BY_SELECTOR,
            variables: {
                orgUuid,
                selector: selectorInput(choice),
                releaseUuid: selectorRelease(choice, pageReleaseUuid),
                ...bulkSupportVariables(input)
            }
        })
        const r = (resp.data as any)?.bulkSetSbomComponentSupportBySelector
        if (!r) throw new Error('the server returned no result for this sweep')
        out.matched = r.matchedCount ?? 0
        tallyBulkResponse(out, r)
    } catch (err: any) {
        out.aborted = true
        out.error = err?.message || String(err)
        // One call, one transaction per item: re-running reports the written ones as skipped.
        out.retryable = true
    }
    return out
}

// The Supplier half of the bulk dialog (FDAW-15 3.6, FDAW-278): a supplier sweep over the same two selector forms
// in one release, recorded as one SUPPLIER act. It writes a person's (MANUAL) supplier, organization-wide and
// replacing the SBOM's, on the matched rows with no MANUAL or rule supplier, and never touches a support row.

/** The supplier sweep offers the two selector forms only; Shown components has no act kind here. */
export const SUPPLIER_SELECTOR_FORM_OPTIONS: Array<{ label: string, value: BulkSelectorForm }> =
    SELECTOR_FORM_OPTIONS.filter(o => o.value !== 'EXPLICIT')

/** The supplier half's over-cap line: it has no Shown components to point to. */
export const SUPPLIER_SELECTOR_OVER_CAP_TEXT = `Matches more than ${BULK_SELECTOR_CAP} components; narrow the`
    + ' selector by namespace'

/** By ecosystem, This release: the supplier half has no explicit form to default to. */
export function emptySupplierSelectorChoice (): BulkSelectorChoice {
    return { form: 'TYPE', type: '', namespace: '', scope: 'RELEASE' }
}

export interface BulkSupplierInput {
    supplier: string
    reason: string
}

export function emptySupplierForm (): BulkSupplierInput {
    return { supplier: '', reason: '' }
}

/** The server's bounds (SupportTextBounds): one-line supplier, multi-line reason. */
export const SUPPLIER_MAX_LENGTH = 512
export const SUPPLIER_REASON_MAX_LENGTH = 2048

/** Problems with the sweep, phrased as the server's own refusals; a blank supplier blocks confirm. */
export function validateSupplierSweep (choice: BulkSelectorChoice, input: BulkSupplierInput): string[] {
    const out: string[] = []
    if (!isSelectorForm(choice)) out.push('A supplier sweep runs By ecosystem or By namespace.')
    out.push(...validateSelector(choice))
    if (choice.scope !== 'RELEASE') out.push(SUPPLIER_ORG_SCOPE_TEXT)
    const supplier = (input.supplier ?? '').trim()
    if (!supplier) out.push('supplier is required')
    else if (supplier.length > SUPPLIER_MAX_LENGTH) out.push(`supplier is longer than ${SUPPLIER_MAX_LENGTH} characters`)
    // eslint-disable-next-line no-control-regex
    else if (/[\u0000-\u001f\u007f]/.test(supplier)) out.push('supplier holds a control character')
    if ((input.reason ?? '').trim().length > SUPPLIER_REASON_MAX_LENGTH) {
        out.push(`reason is longer than ${SUPPLIER_REASON_MAX_LENGTH} characters`)
    }
    return out
}

export const BULK_SET_SUPPLIER_BY_SELECTOR = gql`
    mutation bulkSetSbomComponentSupplierBySelector(
        $orgUuid: ID!
        $selector: SupportBulkSelectorInput!
        $releaseUuid: ID
        $supplier: String!
        $reason: String
    ) {
        bulkSetSbomComponentSupplierBySelector(
            orgUuid: $orgUuid
            selector: $selector
            releaseUuid: $releaseUuid
            supplier: $supplier
            reason: $reason
        ) {
            bulkAct
            matchedCount
            appliedCount
            skippedCount
            failedCount
            results { sbomComponentUuid outcome message }
        }
    }`

/**
 * One supplier sweep: one call, no walk, no batching, the same tally as the support sweeps
 * (SKIPPED_HAS_SUPPLIER for a row with a supplier entered by a person or given by an overlay rule).
 */
export async function submitSupplierBySelector (
    client: MutationClient,
    orgUuid: string,
    choice: BulkSelectorChoice,
    pageReleaseUuid: string | null | undefined,
    input: BulkSupplierInput
): Promise<BulkOutcome> {
    const out = newBulkOutcome()
    const invalid = validateSupplierSweep(choice, input)
    if (invalid.length) return { ...out, aborted: true, error: invalid.join(' ') }
    const releaseUuid = selectorRelease(choice, pageReleaseUuid)
    // FDAW-278: the server refuses a supplier sweep without a release; never send one.
    if (!releaseUuid) return { ...out, aborted: true, error: SUPPLIER_ORG_SCOPE_TEXT }
    try {
        const resp = await client.mutate({
            mutation: BULK_SET_SUPPLIER_BY_SELECTOR,
            variables: {
                orgUuid,
                selector: selectorInput(choice),
                releaseUuid,
                supplier: input.supplier.trim(),
                reason: (input.reason ?? '').trim() || null
            }
        })
        const r = (resp.data as any)?.bulkSetSbomComponentSupplierBySelector
        if (!r) throw new Error('the server returned no result for this sweep')
        out.matched = r.matchedCount ?? 0
        tallyBulkResponse(out, r)
    } catch (err: any) {
        out.aborted = true
        out.error = err?.message || String(err)
        // A re-run skips the rows this one wrote, as SKIPPED_HAS_SUPPLIER.
        out.retryable = true
    }
    return out
}
