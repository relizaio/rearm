import gql from 'graphql-tag'

export const GET_VEX_PROPOSALS = gql`
    query GetVexStatementProposals($org: ID!, $status: ProposalStatus) {
        getVexStatementProposals(org: $org, status: $status) {
            uuid org sourceArtifact sourceFormat sourceStatementJson signatureStatus
            scope scopeUuid location rawLocation findingId findingType
            analysisState analysisJustification details severity
            responses recommendation workaround
            status statusReason targetVulnAnalysis mitigationAttestation
            actedAt actedBy
            translationNotes
            issuerClass userImportMode userIssuerClassOverride demotionReason
            scopeComponentUuid scopeComponentName scopeBranchUuid scopeBranchName scopeReleaseUuid scopeReleaseVersion
        }
    }
`

export const GET_VEX_PROPOSALS_BY_RELEASE = gql`
    query GetVexStatementProposalsByRelease($org: ID!, $release: ID!) {
        getVexStatementProposalsByRelease(org: $org, release: $release) {
            uuid org sourceArtifact sourceFormat
            scope scopeUuid location findingId findingType
            analysisState analysisJustification
            status actedAt
            issuerClass demotionReason
            scopeComponentUuid scopeComponentName scopeBranchUuid scopeBranchName scopeReleaseUuid scopeReleaseVersion
        }
    }
`

// The discovery method, risk level and controls (FDAW-175 3.3) are on the #additive-field line: the CE mirror has none of
// them until the ce-sync, so the review falls back to the document without that line (graphqlDriftFallback).
export const GET_VEX_PROPOSAL = gql`
    query GetVexStatementProposal($uuid: ID!) {
        getVexStatementProposal(uuid: $uuid) {
            uuid org sourceArtifact sourceFormat sourceStatementJson signatureStatus
            scope scopeUuid location rawLocation findingId findingType
            analysisState analysisJustification details severity
            responses recommendation workaround
            discoveryMethod riskLevel controls { type description } #additive-field
            status statusReason targetVulnAnalysis mitigationAttestation
            actedAt actedBy
            translationNotes
            issuerClass userImportMode userIssuerClassOverride demotionReason
            scopeComponentUuid scopeComponentName scopeBranchUuid scopeBranchName scopeReleaseUuid scopeReleaseVersion
        }
    }
`

export const UPDATE_VEX_PROPOSAL = gql`
    mutation UpdateVexStatementProposal($uuid: ID!, $updates: VexProposalUpdateInput!) {
        updateVexStatementProposal(uuid: $uuid, updates: $updates) {
            uuid status analysisState analysisJustification details severity
            responses recommendation workaround
        }
    }
`

export const GET_VULN_ANALYSIS_BY_LOCATION_AND_FINDING = gql`
    query GetVulnAnalysisByLocationAndFinding($org: ID!, $location: String!, $findingId: String!, $findingType: FindingType!) {
        getVulnAnalysisByLocationAndFinding(org: $org, location: $location, findingId: $findingId, findingType: $findingType) {
            uuid scope scopeUuid analysisState analysisJustification
        }
    }
`

export const ACCEPT_VEX_PROPOSAL = gql`
    mutation AcceptVexStatementProposal($uuid: ID!, $comment: String) {
        acceptVexStatementProposal(uuid: $uuid, comment: $comment) { uuid status mitigationAttestation targetVulnAnalysis statusReason }
    }
`

export const REJECT_VEX_PROPOSAL = gql`
    mutation RejectVexStatementProposal($uuid: ID!, $reason: String) {
        rejectVexStatementProposal(uuid: $uuid, reason: $reason) { uuid status statusReason }
    }
`

export const GET_MITIGATION_ATTESTATIONS = gql`
    query GetMitigationAttestations($org: ID!, $status: AttestationStatus) {
        getMitigationAttestations(org: $org, status: $status) {
            uuid org proposal claimType claimText scope scopeUuid
            assignedTo assignedAt deadline status evidence
            attestedAt attestedBy statusReason
        }
    }
`

export const GET_MITIGATION_ATTESTATION = gql`
    query GetMitigationAttestation($uuid: ID!) {
        getMitigationAttestation(uuid: $uuid) {
            uuid org proposal claimType claimText scope scopeUuid
            assignedTo assignedAt deadline status evidence
            attestedAt attestedBy statusReason
        }
    }
`

export const ATTEST_MITIGATION = gql`
    mutation AttestMitigation($uuid: ID!, $evidence: String!) {
        attestMitigation(uuid: $uuid, evidence: $evidence) {
            uuid status evidence attestedAt
        }
    }
`

export const WAIVE_MITIGATION = gql`
    mutation WaiveMitigation($uuid: ID!, $reason: String!) {
        waiveMitigation(uuid: $uuid, reason: $reason) {
            uuid status statusReason
        }
    }
`

// Org admins: accepted VEX statements whose accepting credential cannot be shown to hold Finding Analysis
// write at the statement's scope now (includeHeld adds those whose credential holds it).
export const GET_VEX_IMPORT_AUTHORITY_REPORT = gql`
    query VexImportAuthorityReport($org: ID!, $includeHeld: Boolean) {
        vexImportAuthorityReport(org: $org, includeHeld: $includeHeld) {
            truncated
            rows {
                proposal sourceArtifact scope scopeUuid location findingId analysisState
                targetVulnAnalysis mitigationAttestation acceptedAt acceptedVia acceptedBy acceptedByKind actedBy
                holdsFindingAnalysisWriteNow analysisStillAsAccepted
            }
        }
    }
`

// The release VEX import (FDAW-175 3.9): a preview that writes nothing, then an apply of the rows the person keeps.
// Both send the file as a multipart upload (the client's upload link sends a File variable as the artifact upload
// does); apply sends the same file again with the preview's documentDigest.
export const PREVIEW_RELEASE_VEX_IMPORT = gql`
    mutation PreviewReleaseVexImport($release: ID!, $file: Upload!, $scope: AnalysisScope, $issuerClass: IssuerClass,
        $discoveryMethod: DiscoveryMethod) {
        previewReleaseVexImport(release: $release, file: $file, scope: $scope, issuerClass: $issuerClass,
            discoveryMethod: $discoveryMethod) {
            documentDigest format statementsTotal boundExceeded errorMessages
            rows {
                statementIndex statementHash findingKey findingId findingPurl statementFindingId productRef topProduct
                findingSeverity knownExploited
                current { analysis scope state justification discoveryMethod }
                state justification details detailsTruncated detailsSuffixRemoved
                severity severityFrom responses recommendation workaround
                discoveryMethod discoveryMethodFrom riskLevel controls { type description }
                targetScope verdict demotionReason needsAttestation refusal supersededBy shadowedBy gaps change
                translationNotes
            }
            unmatched {
                statementIndex findingId reason message
                references { productRef topProduct reason packageHasOtherFindings }
            }
        }
    }
`

export const APPLY_RELEASE_VEX_IMPORT = gql`
    mutation ApplyReleaseVexImport($release: ID!, $file: Upload!, $scope: AnalysisScope!, $issuerClass: IssuerClass,
        $discoveryMethod: DiscoveryMethod!, $mode: ImportMode!, $documentDigest: String!,
        $rows: [ReleaseVexImportRowRef!]!) {
        applyReleaseVexImport(release: $release, file: $file, scope: $scope, issuerClass: $issuerClass,
            discoveryMethod: $discoveryMethod, mode: $mode, documentDigest: $documentDigest, rows: $rows) {
            artifact applied staged attestationsDeferred errored
            skipped { statementIndex findingKey reason message }
            errorMessages
        }
    }
`
