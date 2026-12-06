import constants from './constants'

/**
 * Helpers of the compliance document picker (components/ComplianceDocumentSelect.vue). The value
 * of a COMPLIANCE_DOCUMENT identifier is one of TEA 1.0.0's compliance-document-type values; the
 * list is constants.ComplianceDocumentTypes. A value stored before the list was closed (for
 * example the old spelling FedRAMP) is shown with a marker and can only be replaced or removed.
 */

/** Marker appended to the text of a stored value that is not in the list. */
export const NOT_A_COMPLIANCE_DOCUMENT_MARKER = ' (not a TEA compliance document type)'

/** Whether the value is exactly one of the list's values: no trimming and no case folding. */
export function isComplianceDocumentType (value: string | null | undefined): boolean {
    return typeof value === 'string' && constants.ComplianceDocumentTypes.some(o => o.value === value)
}

/** 'error' for a non-empty value outside the list; undefined otherwise (an empty new row is not an error). */
export function complianceDocumentStatus (value: string | null | undefined): 'error' | undefined {
    return value && !isComplianceDocumentType(value) ? 'error' : undefined
}

/** The option the select shows for a stored value that is not in its list. */
export function complianceDocumentFallbackOption (value: string): { label: string, value: string } {
    return { label: value + NOT_A_COMPLIANCE_DOCUMENT_MARKER, value }
}
