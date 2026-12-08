// FDAW-277 (FDAW-266 3.2.1): what the release's own merged SBOM states for a component, before ReARM's overlays
// apply, shown in the overlay and vendored editors beside each field as "In this release's SBOM". Since FDAW-266
// D-2 (O-1 answered C) a person's supplier, licence or description replaces the SBOM's in every document ReARM
// produces, so the editor shows what the person's value replaces. The values are the SBOM's own free text: the
// line is built here as a plain string and bound by text interpolation only (DocumentValueLine.vue).

/** ComponentDocumentValues as the server answers it: distinct values in document order, empty when none. */
export interface DocumentValues {
    licences: string[]
    suppliers: string[]
    descriptions: string[]
}

export type DocumentValueField = 'licences' | 'suppliers' | 'descriptions'

export const DOCUMENT_VALUES_LABEL = 'In this release\'s SBOM'

/** The component editor's sentence on which value a document states (FDAW-266 D-2, O-1 answered C). */
export const OVERLAY_PRECEDENCE_SENTENCE = 'A supplier or licence saved here replaces the SBOM\'s in every document'
    + ' ReARM produces. A supplier from a rule is used only where the SBOM states none.'

/** The vendored editor's sentence: the same rule for the three fields of a vendored node. */
export const VENDORED_PRECEDENCE_SENTENCE = 'A supplier, licence or description saved here replaces the SBOM\'s in'
    + ' every document ReARM produces.'

/**
 * The line beside one field: the label and the values joined by `; `, or `none` when the SBOM states none. Null when
 * no values were served (a backend without the field, or a failed read), so the editor shows no line at all rather
 * than a wrong "none".
 */
export function documentValueLine (values: DocumentValues | null | undefined, field: DocumentValueField): string | null {
    if (!values) return null
    const list = (values[field] ?? []).filter(v => typeof v === 'string' && v.trim() !== '')
    return `${DOCUMENT_VALUES_LABEL}: ${list.length ? list.join('; ') : 'none'}`
}
