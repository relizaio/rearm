import gql from 'graphql-tag'

// The Safety impact report of a release (ReARM Pro): section 1, the levels the release declares, section 2,
// what changed since its baseline, section 3, the findings on parts with a declared level, and section 4, the
// decisions recorded on them. The page renders the record; the JSON form is the same record as text, for
// download.

const SIDE_FIELDS = `
    entries { purl level levelRank declarer declarerText }
    entriesTotal entriesTruncated
`

export const GET_SAFETY_IMPACT_REPORT = gql`
    query SafetyImpactReport($org: ID!, $release: ID!) {
        safetyImpactReport(org: $org, release: $release) {
            release { uuid version componentName productView createdAt }
            generatedAt
            recordNote
            devicePicture {
                manufacturerClassVisible
                manufacturerClasses { scheme level declaredAt }
                summary { schemeKey level levelRank releaseCount recordCount fromCarriedOnly fromOwnEntryOnly unrankedLevels }
                parts {
                    packageKey purl schemeKey blueprintRefId assetRefId level levelRank carried declarer declarerText
                    release { uuid version componentName }
                }
                partsTotal partsTruncated pendingLevelCount
                complete incompleteReasons constituentReleaseCount evaluatedReleaseCount hiddenReleaseCount
                hiddenLevelCount inventoryComponentCount undeclaredComponentCount
            }
            changes {
                baselineKind baselineVisibility noBaselineReason
                baselineRelease { uuid version createdAt }
                baselinePackageVersion baselineInstant baselineInstantSource
                baselineComplete baselineIncompleteReasons
                changesComplete comparedComponentCount notComparedComponentCount notComparedReasons
                rows {
                    componentName packageKey schemeKey blueprintRefId assetRefId change changeText decidedAfterBaseline
                    before { ${SIDE_FIELDS} }
                    after { ${SIDE_FIELDS} }
                }
                rowsTotal rowsTruncated unchangedCount
            }
            findings {
                status
                rows {
                    vulnId purl severity severityAssessed knownExploited analysisState sourceState justification
                    group groupText
                    levels { schemeKey level levelRank declarer declarerText }
                    levelsTotal levelsTruncated supplierDeclaredOnly
                }
                rowsTotal rowsTruncated hiddenFindingCount
            }
            decisions {
                status
                rows {
                    vulnId purl analysisState sourceState group status statusText
                    conclusion conclusionText updatePlan updatePlanText
                    concludedByKind concludedByName concludedByText concludedAt conclusionDerived reconfirmationNeeded
                    awarenessAt awarenessSource recordScope
                }
                rowsTotal rowsTruncated
                pendingLevels { purl schemeKey blueprintRefId assetRefId level levelRank declarer declarerText levelChange }
                pendingLevelsTotal pendingLevelsTruncated
            }
        }
    }
`

export const GET_SAFETY_IMPACT_REPORT_JSON = gql`
    query SafetyImpactReportJson($org: ID!, $release: ID!) {
        safetyImpactReportJson(org: $org, release: $release)
    }
`
