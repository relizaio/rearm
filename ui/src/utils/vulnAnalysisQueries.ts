/**
 * The selection of a finding analysis record that the Finding Analysis page and the Finding
 * Analysis Records dialog read, for the record and each history entry. Both views hand a record
 * to the Update dialog, which fills its form from it and sends responses, recommendation and
 * workaround on every save: they are selected here so a save does not clear them.
 *
 * The Pro variant adds the typed assessment fields (with the residual risk conclusion of FDAW-162 and the update plan
 * of FDAW-218). The CE schema has the FDAW-162 ones since the CE catch-up (FDAW-194); a CE backend from before it
 * refuses a document that selects them, and none has patchDisposition until the CE sync. The Pro variant also selects
 * the withdrawal a history entry records (FDAW-219, conclusionWithdrawal), the record's conclusionRecord and each
 * entry's stored concludedBy / concludedAt (FDAW-220), and the VEX import an entry came from (FDAW-175 3.4,
 * importedFromArtifact and importedFromProposal), and the awareness date (FDAW-226: the record's awareness and each
 * entry's awarenessAt, awarenessSource, awarenessReason and awarenessEdit), and the correction/CAPA reference (FDAW-227:
 * the record's correctionReference and each entry's correctionReference and correctionReferenceEdit); the CE variant
 * does not.
 */
export function vulnAnalysisFieldsFragment (pro: boolean): string {
    const assessment = pro
        ? `
        discoveryMethod
        riskLevel
        controls {
            type
            description
        }
        residualRiskAcceptability
        residualRiskRationale
        riskFileReference
        patchDisposition`
        : ''
    const withdrawal = pro
        ? `
        conclusionWithdrawal {
            reason
            withdrawnBy
            withdrawnByName
        }
        concludedBy {
            user
            name
        }
        concludedAt
        importedFromArtifact
        importedFromProposal
        awarenessAt
        awarenessSource
        awarenessReason
        awarenessEdit {
            editedBy
            editedByName
        }
        correctionReference
        correctionReferenceEdit {
            editedBy
            editedByName
        }`
        : ''
    const conclusionRecord = pro
        ? `
    conclusionRecord {
        concludedBy {
            user
            name
        }
        concludedByKind
        concludedAt
        derived
        reconfirmationNeeded
    }
    awareness {
        at
        source
        reason
        derived
        firstSeenAt
        firstSeenSource
        laterThanFirstSeen
    }
    correctionReference {
        reference
        setByName
        setAt
    }`
        : ''
    return `
    uuid
    org
    location
    locationType
    findingId
    findingAliases
    findingType
    scope
    scopeUuid
    analysisState
    analysisJustification
    severity
    responses
    recommendation
    workaround${assessment}${conclusionRecord}
    analysisHistory {
        state
        justification
        severity
        details
        createdDate
        responses
        recommendation
        workaround${assessment}${withdrawal}
    }
    releaseDetails {
        uuid
        version
    }
    branchDetails {
        uuid
        name
    }
    componentDetails {
        uuid
        name
        type
    }
`
}

/**
 * FDAW-165 3.9: the organization-wide assessments the Confirm for this release dialog lists, and the confirmation it
 * sends with the orgAnalysis and entryAt values as loaded. Pro only: the CE schema has neither field.
 */
export const ORG_ASSESSMENTS_TO_CONFIRM_QUERY = `query orgAssessmentsToConfirm($release: ID!) {
    orgAssessmentsToConfirm(release: $release) {
        orgAnalysis
        entryAt
        vulnId
        purl
        state
        justification
        details
        analyst
        assessedAt
        complete
    }
}`

/**
 * FDAW-227 3.5: the findings of the release recorded as uncontrolled risks, as readiness row 21 reads them. Pro only:
 * the CE schema has no such field.
 */
export const UNCONTROLLED_RISKS_OF_RELEASE_QUERY = `query uncontrolledRisksOfRelease($release: ID!) {
    uncontrolledRisksOfRelease(release: $release) {
        analysis
        findingId
        location
        awarenessAt
        awarenessSource
        awarenessDerived
        correctionReference
    }
}`

export const CONFIRM_ORG_ASSESSMENTS_MUTATION = `mutation confirmOrgAssessmentsForRelease($release: ID!, $confirmations: [OrgAssessmentConfirmationInput!]!) {
    confirmOrgAssessmentsForRelease(release: $release, confirmations: $confirmations) {
        uuid
    }
}`

/** FDAW-219: withdraw the residual risk conclusion of one record with a reason; Pro only (the CE schema has no field). */
export function clearVulnAnalysisConclusionMutation (): string {
    return `mutation clearVulnAnalysisConclusion($analysisUuid: ID!, $reason: String!) {
    clearVulnAnalysisConclusion(analysisUuid: $analysisUuid, reason: $reason) {${vulnAnalysisFieldsFragment(true)}}
}`
}

/**
 * FDAW-227 3.6: set or clear (empty or null) the correction/CAPA reference of one record; Pro only (the CE schema has
 * no field).
 */
export function updateVulnAnalysisCorrectionReferenceMutation (): string {
    return `mutation updateVulnAnalysisCorrectionReference($analysisUuid: ID!, $reference: String) {
    updateVulnAnalysisCorrectionReference(analysisUuid: $analysisUuid, reference: $reference) {${vulnAnalysisFieldsFragment(true)}}
}`
}

/** FDAW-226: change the awareness date of one record with a reason; Pro only (the CE schema has no field). */
export function updateVulnAnalysisAwarenessMutation (): string {
    return `mutation updateVulnAnalysisAwareness($analysisUuid: ID!, $date: String!, $reason: String!) {
    updateVulnAnalysisAwareness(analysisUuid: $analysisUuid, date: $date, reason: $reason) {${vulnAnalysisFieldsFragment(true)}}
}`
}
