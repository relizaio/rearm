// The component overlay editor (FDAW-15 3.6): a third-party supplier and licence entered by
// hand on a component row. The server stores them as an overlay; since FDAW-266 D-2 (O-1
// answered C, FDAW-277) a stored value replaces the SBOM's in every document ReARM produces,
// and the editor shows the SBOM's own values beside each field (`documentValues`, an
// #additive-field). This module holds the documents and the variables rule so both are
// tested here rather than in ReleaseView.
//
// FDAW-61 (ARCHITECTURE r3 3.2): the classification (Dev, Runtime) and the rule overlay beside the manual
// one. `classification` lines carry #additive-field: a backend without C2b's schema (CE until the ce-sync)
// serves the core document, the read is `degraded`, and the editor neither shows nor sends a classification.

import gql from 'graphql-tag'
import type { DriftFallbackClient } from './graphqlDriftFallback'
import type { MutationClient } from './setSbomComponentSupport'
import { loadWithSchemaDriftFallback, withoutAdditiveFields } from './graphqlDriftFallback'
import { orgWriteSentence } from './orgWrite'
import type { RuleOverlayView } from './overlayRules'
import type { DocumentValues } from './documentValues'

/**
 * The overlay of one component, loaded when the editor opens, not with the list (the
 * sbomComponentSupportDetail.ts shape, the same single-component read).
 */
export const SBOM_COMPONENT_OVERLAY_DETAIL = gql`
    query sbomComponentOverlayDetail($releaseUuid: ID!, $sbomComponentUuid: ID!) {
        getReleaseSbomComponentGraph(
            releaseUuid: $releaseUuid
            sbomComponentUuid: $sbomComponentUuid
        ) {
            documentValues { licences suppliers descriptions } #additive-field
            component {
                uuid
                overlay {
                    supplier
                    licence
                    classification #additive-field
                    revision
                    assertedByName
                    assertedAt
                    supplierBulkAct
                }
                ruleOverlay {
                    supplier
                    classification #additive-field
                    rules { field name version }
                }
            }
        }
    }`

export const SET_SBOM_COMPONENT_OVERLAY = gql`
    mutation setSbomComponentOverlay(
        $sbomComponentUuid: ID!
        $overlay: SbomComponentOverlayInput!
        $reason: String
    ) {
        setSbomComponentOverlay(
            sbomComponentUuid: $sbomComponentUuid
            overlay: $overlay
            reason: $reason
        ) {
            uuid
            overlay {
                supplier
                licence
                classification #additive-field
                revision
                assertedByName
                assertedAt
                supplierBulkAct
            }
        }
    }`

/** The stored overlay of a component row, as SBOM_COMPONENT_OVERLAY_DETAIL answers it. */
export interface StoredOverlay {
    supplier?: string | null
    licence?: string | null
    revision?: number | null
    assertedByName?: string | null
    assertedAt?: string | null
    /** Set when a supplier sweep wrote the supplier; the editor shows a bulk tag beside it. */
    supplierBulkAct?: string | null
    /** DEV or RUNTIME on the MANUAL row; absent on a degraded read. */
    classification?: string | null
}

export type OverlayClassification = '' | 'DEV' | 'RUNTIME'

export interface OverlayForm {
    supplier: string
    licence: string
    reason: string
    /** '' is "Not set". */
    classification: OverlayClassification
}

/** The server's bounds (SupportTextBounds): one-line supplier and licence, multi-line reason. */
export const OVERLAY_SUPPLIER_MAX_LENGTH = 512
export const OVERLAY_LICENCE_MAX_LENGTH = 512
export const OVERLAY_REASON_MAX_LENGTH = 2048

/** The sentence at the top of the read-only editor of a caller without organization write. */
export const OVERLAY_ORG_WRITE_SENTENCE = orgWriteSentence('Editing the supplier and licence')

/** The form seeded from the stored overlay, or empty for a row that holds none. */
export function overlayFormOf (stored: StoredOverlay | null | undefined): OverlayForm {
    const c = stored?.classification
    return {
        supplier: stored?.supplier ?? '',
        licence: stored?.licence ?? '',
        reason: '',
        classification: c === 'DEV' || c === 'RUNTIME' ? c : ''
    }
}

/**
 * One field of the patch, the supportAttestationInput.ts clear rule: null when untouched
 * (the typed value, stripped, equals the stored one), `""` when erased, else the stripped
 * value. Null keeps the stored value on the server; `""` clears it.
 */
export function overlayFieldValue (typed: string | null | undefined, stored: string | null | undefined): string | null {
    const t = (typed ?? '').trim()
    if (t === (stored ?? '').trim()) return null
    return t
}

export interface OverlayPatch {
    supplier: string | null
    licence: string | null
    /** Present only when changed on a full read: DEV or RUNTIME, or "" to clear. */
    classification?: string
}

/**
 * The variables of setSbomComponentOverlay for this form against the stored overlay. The classification key
 * is present only when the read was not `degraded` and the select differs from the stored value (a present key
 * is refused by a backend whose input type has no such field, so unchanged or degraded leaves it out).
 */
export function overlayVariables (
    sbomComponentUuid: string,
    form: OverlayForm,
    stored: StoredOverlay | null | undefined,
    degraded = false
): { sbomComponentUuid: string, overlay: OverlayPatch, reason: string | null } {
    const overlay: OverlayPatch = {
        supplier: overlayFieldValue(form.supplier, stored?.supplier),
        licence: overlayFieldValue(form.licence, stored?.licence)
    }
    const chosen = form.classification ?? ''
    if (!degraded && chosen !== (stored?.classification ?? '')) overlay.classification = chosen
    return {
        sbomComponentUuid,
        overlay,
        reason: (form.reason ?? '').trim() || null
    }
}

/** False when the save would change nothing: the server would write no revision for it. */
export function overlaySendsAnything (form: OverlayForm, stored: StoredOverlay | null | undefined, degraded = false): boolean {
    const v = overlayVariables('', form, stored, degraded).overlay
    return v.supplier !== null || v.licence !== null || v.classification !== undefined
}

// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f]/
// eslint-disable-next-line no-control-regex
const CONTROL_BUT_TAB_LF = /[\u0000-\u0008\u000b-\u001f\u007f]/

/** The bounds, phrased as the server's refusals; the SPDX check stays the server's. */
export function validateOverlay (form: OverlayForm): string[] {
    const out: string[] = []
    const line = (field: string, value: string, max: number) => {
        const v = (value ?? '').trim()
        if (v.length > max) out.push(`${field} is longer than ${max} characters`)
        else if (CONTROL.test(v)) out.push(`${field} holds a control character`)
    }
    line('supplier', form.supplier, OVERLAY_SUPPLIER_MAX_LENGTH)
    line('licence', form.licence, OVERLAY_LICENCE_MAX_LENGTH)
    const reason = (form.reason ?? '').trim()
    if (reason.length > OVERLAY_REASON_MAX_LENGTH) out.push(`reason is longer than ${OVERLAY_REASON_MAX_LENGTH} characters`)
    else if (CONTROL_BUT_TAB_LF.test(reason)) out.push('reason holds a control character')
    return out
}

/** Read-only, with the sentence, for a caller without organization write (FDAW-15 3.6, REQ-13). */
export function overlayEditorAccess (canWriteOrg: boolean): { readOnly: boolean, sentence: string | null } {
    return canWriteOrg ? { readOnly: false, sentence: null } : { readOnly: true, sentence: OVERLAY_ORG_WRITE_SENTENCE }
}

export interface LoadedOverlay {
    /** The MANUAL row, or null for a row that holds none. */
    overlay: StoredOverlay | null
    /** The RULE row (the values rules gave this component and the rules they came from), or null. */
    ruleOverlay: RuleOverlayView | null
    /** True when only the core document was served: no classification on this backend. */
    degraded: boolean
    /** What the release's SBOM states for the component (FDAW-277); null on a degraded read or a failed server read. */
    documentValues: DocumentValues | null
}

/**
 * The stored overlay of one component, never cached: the editor seeds its patch from it. The full document
 * first; on a schema-validation refusal only, the core one (`degraded`). Any other error surfaces unchanged.
 */
export async function loadComponentOverlay (
    client: DriftFallbackClient,
    releaseUuid: string,
    sbomComponentUuid: string
): Promise<LoadedOverlay> {
    const r = await loadWithSchemaDriftFallback(client, {
        fullQuery: SBOM_COMPONENT_OVERLAY_DETAIL,
        coreQuery: withoutAdditiveFields(SBOM_COMPONENT_OVERLAY_DETAIL),
        variables: { releaseUuid, sbomComponentUuid },
        extractPath: (d: any) => d?.getReleaseSbomComponentGraph,
        fetchPolicy: 'network-only'
    })
    const component = r.data?.component
    // A vanished row is an error, never an empty baseline: an empty form compared with an
    // empty baseline could not clear a stored value and would tell the operator none exists.
    if (!component) throw new Error('sbom component not found')
    return {
        overlay: component.overlay ?? null,
        ruleOverlay: component.ruleOverlay ?? null,
        degraded: r.degraded,
        documentValues: r.data?.documentValues ?? null
    }
}

/**
 * One overlay write: the full document when the editor's read was not `degraded`, else the core one.
 * Throws on refusal (the server's `licence invalid: ...` text included).
 */
export async function saveComponentOverlay (
    client: MutationClient,
    variables: ReturnType<typeof overlayVariables>,
    degraded = false
): Promise<StoredOverlay | null> {
    const mutation = degraded ? withoutAdditiveFields(SET_SBOM_COMPONENT_OVERLAY) : SET_SBOM_COMPONENT_OVERLAY
    const resp = await client.mutate({ mutation, variables })
    return (resp.data as any)?.setSbomComponentOverlay?.overlay ?? null
}
