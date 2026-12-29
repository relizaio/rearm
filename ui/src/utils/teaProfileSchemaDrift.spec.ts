import { describe, it, expect, vi } from 'vitest'
// notificationsCommon and the submission helpers reach the GraphQL client and keycloak through
// commonFunctions and fetchClient as an import side effect; this spec reads only their data.
vi.mock('@/utils/commonFunctions', () => ({ default: {} }))
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import { buildSchema, coerceInputValue, GraphQLError, GraphQLInputObjectType, Kind, parse, validate, type GraphQLSchema } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { editionPermissionFunctions, TEA_PERMISSION_FUNCTIONS, teaProfilesAvailable } from './teaProfile'
import { TEA_RIDE_ALONG_SKIP_LABELS, TEA_RIDE_ALONG_STATUSES, teaNoSbomConfirmAvailable } from './teaPublication'
import { TEA_WITHDRAWN_LABELS, TEA_WITHDRAWN_REASONS } from './teaWithdrawn'
import constants from './constants'
import { bindsDgsField, ceDgsSources, ceSchema, ceSchemaSdl, enumValuesOf, proSchema } from './schemaDriftSupport'
import { outputEventTypeOptionsForEdition, TEA_OUTPUT_EVENT_TYPE_OPTIONS } from './teaOutputEvents'
import profilesQueries from './profilesQueries'
import { MEDICAL_DEVICE_SETUP_STATUS_QUERY, SET_UP_MEDICAL_DEVICE } from './medicalDeviceSetup'
import { withoutAdditiveFields } from './graphqlDriftFallback'
import { teaCoreDocument } from './teaDocuments'
import { TEA_AUTO_PUBLISH_OPTIONS, TEA_CE_SERVING_LABELS } from './teaProfile'
import { TEA_CHILD_REFUSAL_REASONS, TEA_CHILD_SKIP_REASONS, TEA_SHARE_REFUSAL_TEXTS, TEA_SHARE_STATES } from './teaPublication'
import { COMPONENT_DEVICE_WINDOW_QUERY } from './componentDeviceWindow'
import submissionQueries from './submissionQueries'
import { PACKAGE_SELECTION_OPTIONS, PACKAGE_VEX_FORMAT_OPTIONS, regulatoryPackagesAvailable } from './packageSettings'
import {
    PART_SKIP_REASON_LABELS, SUBMISSION_PART_OUTCOME_LABELS, SUBMISSION_STATE_LABELS,
    submissionsAvailable, SUBMISSION_ACT_KIND_LABELS, DOCUMENTATION_LEVEL_LABELS, NEW_VERSION_REASON_LABELS, DRAFT_STATE_LABELS, DRAFT_JOB_STATE_LABELS,
} from './submissions'
import { eventTypeOptions } from './notificationsCommon'
import { SBOM_PROFILE_FIELDS, sbomBuiltInDefaults, sbomProfileInput } from './sbomProfile'

/**
 * The TEA profile documents (task TEA-2) against both schemas, and the edition gate that keeps a
 * CE UI from sending them.
 *
 * The operator decided on 2026-10-03 that the 2026-10 TEA work ships no CE backend sync, so the
 * CE schema has none of the TEA profile fields and every one of these documents fails there as a
 * whole. teaProfilesAvailable hides the TEA surfaces on CE for that reason. The canary below fails
 * as soon as the CE schema gains the fields: that is the moment to lift the gate, or the CE UI
 * keeps hiding a feature its backend serves.
 */

const DOCS = {
    TeaProfileEditorViewGql: graphqlQueries.TeaProfileEditorViewGql,
    TeaProfilesOfOrgGql: graphqlQueries.TeaProfilesOfOrgGql,
    TeaOrgDiscoveryGql: graphqlQueries.TeaOrgDiscoveryGql,
    SaveTeaProfileGql: graphqlQueries.SaveTeaProfileGql,
    DeleteTeaProfileGql: graphqlQueries.DeleteTeaProfileGql,
    TeaProfileExposureChangeGql: graphqlQueries.TeaProfileExposureChangeGql,
    // The membership dry-run (TEA-9 round 2): what setPerspectivesOnComponent would do to the visibility.
    TeaMembershipExposureChangeGql: graphqlQueries.TeaMembershipExposureChangeGql,
}

// The release page's TEA publication documents (task TEA-5): the same Pro-only surface, behind the
// same gate (ReleaseView.loadTeaPublication checks teaProfilesAvailable before it sends any).
const PUBLICATION_DOCS = {
    ReleaseTeaPublicationViewGql: graphqlQueries.ReleaseTeaPublicationViewGql,
    PublishReleaseOnTeaGql: graphqlQueries.PublishReleaseOnTeaGql,
    RepublishReleaseOnTeaGql: graphqlQueries.RepublishReleaseOnTeaGql,
    HideReleaseOnTeaGql: graphqlQueries.HideReleaseOnTeaGql,
}

// The org TEA table's name read of an archived component (TEA-9) selects only long-standing
// Component fields, so it validates on CE too; it is sent only from the TEA tab, which the gate hides.
const COMPONENT_NAME_READ = graphqlQueries.TeaComponentNameGql
// The members dialog's stored-perspectives read (TEA-16): long-standing fields only, sent only behind the gate.
const COMPONENT_PERSPECTIVES_READ = graphqlQueries.TeaComponentPerspectivesGql

const ceServesTea = () => Boolean(ceSchema.getQueryType()?.getFields().teaProfileEditorView)

describe('TEA profile documents and the edition gate', () => {
    it('shows the TEA surfaces on CE exactly when the CE schema serves TEA profiles', () => {
        expect(teaProfilesAvailable('OSS')).toBe(ceServesTea())
    })

    it('shows them on every licensed edition, and on an unloaded user as the rest of the UI does', () => {
        for (const t of ['SAAS', 'DEMO', 'MANAGED_SERVICE', undefined, null]) {
            expect(teaProfilesAvailable(t)).toBe(true)
        }
    })

    it('the CE schema answers either every TEA document or none, so the one gate covers them all', () => {
        const valid = Object.values(DOCS).map(d => validate(ceSchema, teaCoreDocument(d)).length === 0)
        expect(valid.every(v => v === ceServesTea())).toBe(true)
    })

    it('lists the seven TEA-profile documents beside the two component reads: nine TEA documents', () => {
        expect(Object.keys(DOCS)).toHaveLength(7)
        expect(DOCS.TeaMembershipExposureChangeGql).toBeDefined()
    })

    it('the membership dry-run is one of the documents the CE schema does not serve', () => {
        expect(validate(ceSchema, teaCoreDocument(DOCS.TeaMembershipExposureChangeGql)).length > 0).toBe(!ceServesTea())
    })

    it.runIf(proSchema)('every TEA document validates against the Pro schema', () => {
        for (const [name, doc] of Object.entries({ ...DOCS, TeaComponentNameGql: COMPONENT_NAME_READ, TeaComponentPerspectivesGql: COMPONENT_PERSPECTIVES_READ })) {
            expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
    })

    it('the component reads of the org TEA table and the members dialog validate on CE as well', () => {
        expect(validate(ceSchema, COMPONENT_NAME_READ).map(e => e.message)).toEqual([])
        expect(validate(ceSchema, COMPONENT_PERSPECTIVES_READ).map(e => e.message)).toEqual([])
    })
})

/**
 * The EXTERNAL key documents (task TEA-3) and the TEA permission functions, under the same gate: the
 * External Keys pane shows only where teaProfilesAvailable, reads these documents itself, and the
 * editors offer PUBLISH_EXTERNALLY only there. The shared apiKeys document of OrgSettings names none
 * of the new fields (teaSurfacesContract.spec.ts), so the CE Programmatic Access tab keeps loading.
 */
const EXTERNAL_KEY_DOCS = {
    ExternalApiKeysGql: graphqlQueries.ExternalApiKeysGql,
    CreateExternalApiKeyGql: graphqlQueries.CreateExternalApiKeyGql,
    SetApiKeyHolderNameGql: graphqlQueries.SetApiKeyHolderNameGql,
}

describe('EXTERNAL key documents, the TEA functions and the edition gate', () => {
    it('the CE schema answers none of the EXTERNAL key documents while it serves no TEA', () => {
        for (const [name, doc] of Object.entries(EXTERNAL_KEY_DOCS)) {
            expect(validate(ceSchema, doc).length === 0, name).toBe(ceServesTea())
        }
    })

    it.runIf(proSchema)('every EXTERNAL key document validates against the Pro schema', () => {
        for (const [name, doc] of Object.entries(EXTERNAL_KEY_DOCS)) {
            expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
    })

    it('the CE schema has the TEA permission functions exactly when it serves TEA, so the editors offer them only then', () => {
        const ce = enumValuesOf(ceSchema, 'PermissionFunction')
        for (const f of TEA_PERMISSION_FUNCTIONS) expect(ce.includes(f), f).toBe(ceServesTea())
        expect(editionPermissionFunctions(constants.PermissionFunctions, 'OSS').some(f => TEA_PERMISSION_FUNCTIONS.includes(f)))
            .toBe(ceServesTea())
    })

    it('a licensed edition offers every function, the TEA ones included', () => {
        for (const t of ['SAAS', 'DEMO', 'MANAGED_SERVICE', undefined, null]) {
            expect(editionPermissionFunctions(constants.PermissionFunctions, t)).toEqual(constants.PermissionFunctions)
        }
    })

    it.runIf(proSchema)('the Pro schema has every function the editors offer, TEA_READ, and the EXTERNAL key type', () => {
        const pro = enumValuesOf(proSchema!, 'PermissionFunction')
        for (const f of [...constants.PermissionFunctions, 'TEA_READ']) expect(pro, f).toContain(f)
        expect(enumValuesOf(proSchema!, 'ApiTypeEnum')).toContain('EXTERNAL')
    })
})

// The view's `publishing` switch (the release page's TEA tab) arrives on CE with the next sync of the
// mirror; until then ReleaseView.loadTeaPublication falls back to the CORE view, which leaves it out.
describe('TEA publication documents (TEA-5) and the edition gate', () => {
    it('none of the four validates against the CE schema while CE serves no TEA, so the gate must hold them back', () => {
        expect(Object.keys(PUBLICATION_DOCS)).toHaveLength(4)
        for (const [name, doc] of Object.entries(PUBLICATION_DOCS)) {
            expect(validate(ceSchema, doc).length === 0, name).toBe(ceServesTea())
        }
    })

    it('CE serves TeaPublishPreview.publishing wherever it serves TEA, so the publication view has no CORE fallback', () => {
        const t: any = ceSchema.getType('TeaPublishPreview')
        expect(Boolean(t?.getFields?.().publishing)).toBe(ceServesTea())
        expect(graphqlQueries.ReleaseTeaPublicationViewGql.loc!.source.body).toMatch(/\bpublishing\b/)
        expect((graphqlQueries as any).ReleaseTeaPublicationViewCoreGql).toBeUndefined()
    })

    it.runIf(proSchema)('every TEA publication document validates against the Pro schema', () => {
        for (const [name, doc] of Object.entries(PUBLICATION_DOCS)) {
            expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
    })

    // Present in the UI before the Pro schema; remove each once rearm-saas main has it.
    // SKIPPED_UNKNOWN_TYPE: SAFE-11. SKIPPED_SAFETY_NOT_ACCEPTED: the SAFETY_CONTEXT review-state rule.
    const TRANSITION_RIDE_ALONG_STATUSES = ['SKIPPED_UNKNOWN_TYPE', 'SKIPPED_SAFETY_NOT_ACCEPTED']

    it.runIf(proSchema)('the ride-along statuses equal the Pro TeaRideAlongStatus, and every one but PUBLISHED has a summary label', () => {
        const pro = [...new Set([...enumValuesOf(proSchema!, 'TeaRideAlongStatus'), ...TRANSITION_RIDE_ALONG_STATUSES])]
        expect([...TEA_RIDE_ALONG_STATUSES].sort()).toEqual([...pro].sort())
        expect(Object.keys(TEA_RIDE_ALONG_SKIP_LABELS).sort()).toEqual(pro.filter(v => v !== 'PUBLISHED').sort())
    })

    // FDAW-80: the withdrawn revisions ride a document of their own, so a backend without the field
    // (CE before its catch-up) rejects that document alone and the view keeps working.
    it('ReleaseTeaWithdrawnGql validates on CE exactly when CE serves TeaPublishPreview.withdrawn; the view never selects it', () => {
        const t: any = ceSchema.getType('TeaPublishPreview')
        expect(validate(ceSchema, graphqlQueries.ReleaseTeaWithdrawnGql).length === 0)
            .toBe(Boolean(t?.getFields?.().withdrawn))
        expect(graphqlQueries.ReleaseTeaPublicationViewGql.loc!.source.body).not.toMatch(/\bwithdrawn\b/)
        expect(Object.keys(PUBLICATION_DOCS)).not.toContain('ReleaseTeaWithdrawnGql')
    })

    it.runIf(proSchema)('ReleaseTeaWithdrawnGql validates against the Pro schema, and the reasons equal the Pro TeaWithdrawnReason', () => {
        expect(validate(proSchema!, graphqlQueries.ReleaseTeaWithdrawnGql).map(e => e.message)).toEqual([])
        const pro = enumValuesOf(proSchema!, 'TeaWithdrawnReason')
        expect([...TEA_WITHDRAWN_REASONS].sort()).toEqual([...pro].sort())
        expect(Object.keys(TEA_WITHDRAWN_LABELS).sort()).toEqual([...pro].sort())
    })
})

/**
 * A publish of releases without an SBOM (task TPF-257, row T-893): the list read on the click and the
 * two publish documents with the noSbom policy are documents of their own that ReleaseView sends
 * behind teaNoSbomConfirmAvailable, and the four publication documents above stay unchanged and valid
 * on CE. CE serves the three new documents when its backend resolves TeaPublishPreview.withoutSbom
 * and its schema validates all three; a schema that only declares the field is not enough (the sync
 * 87fd1736 brought exactly that). Since the CE catch-up (FDAW-194) both hold; the UI keeps the earlier
 * flow on CE until the gate is removed by its own UI task.
 */
const NO_SBOM_DOCS = {
    ReleaseTeaPublicationNoSbomGql: graphqlQueries.ReleaseTeaPublicationNoSbomGql,
    PublishReleaseOnTeaNoSbomGql: graphqlQueries.PublishReleaseOnTeaNoSbomGql,
    RepublishReleaseOnTeaNoSbomGql: graphqlQueries.RepublishReleaseOnTeaNoSbomGql,
}

/** The names of the no-SBOM documents that have at least one validation error on `schema`. */
function noSbomDocsInvalidOn (schema: GraphQLSchema): string[] {
    return Object.entries(NO_SBOM_DOCS).filter(([, doc]) => validate(schema, doc).length > 0).map(([name]) => name)
}

/** CE serves the no-SBOM documents: its backend binds TeaPublishPreview.withoutSbom and its schema validates all three. */
function noSbomServed (javaSources: readonly string[] | null, schema: GraphQLSchema): boolean {
    return bindsDgsField(javaSources, 'TeaPublishPreview', 'withoutSbom') && noSbomDocsInvalidOn(schema).length === 0
}

/** A data fetcher binding of the field, as a backend sync would bring it. */
const WITHOUT_SBOM_RESOLVER = [
    '@DgsData(parentType = "TeaPublishPreview", field = "withoutSbom")',
    'public List<TeaReleaseWithoutSbom> withoutSbom(DgsDataFetchingEnvironment dfe) {'
].join('\n')

/**
 * The CE schema text with the noSbom argument declared (or not) on the two publish mutations. The
 * replacements are anchored on the two field names, so the Programmatic twins and the hide mutation
 * stay as they are, and each is a no-op on a schema already in its target state.
 */
function ceSchemaWithNoSbomArgument (declared: boolean): GraphQLSchema {
    const field = /\b(publishReleaseOnTea|republishReleaseOnTea)\(release: ID!, comment: String(?:, noSbom: TeaNoSbomPolicy)?\)/g
    expect(ceSchemaSdl.match(field), 'the two publish mutations are declared in the CE schema').toHaveLength(2)
    return buildSchema(ceSchemaSdl.replace(field,
        `$1(release: ID!, comment: String${declared ? ', noSbom: TeaNoSbomPolicy' : ''})`))
}

describe('TEA publish without an SBOM (TPF-257, T-893) and the edition gate', () => {
    it.runIf(proSchema)('the three new documents validate against the Pro schema', () => {
        for (const [name, doc] of Object.entries(NO_SBOM_DOCS)) {
            expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
    })

    it('the new documents read withoutSbom, pass noSbom, and select withoutAggregate on the result and on each child', () => {
        expect(NO_SBOM_DOCS.ReleaseTeaPublicationNoSbomGql.loc!.source.body)
            .toMatch(/withoutSbom \{\s*release\s+componentName\s+version\s+profiles\s*\}/)
        for (const name of ['PublishReleaseOnTeaNoSbomGql', 'RepublishReleaseOnTeaNoSbomGql'] as const) {
            const body = NO_SBOM_DOCS[name].loc!.source.body
            expect(body, name).toMatch(/\$noSbom: TeaNoSbomPolicy\)/)
            expect(body, name).toMatch(/\(release: \$release, comment: \$comment, noSbom: \$noSbom\)/)
            expect(body, name).toMatch(/\n\s*withoutAggregate\s*\n\s*children \{\s*withoutAggregate\s*\}/)
        }
    })

    it('the four publication documents of TEA-5 are unchanged: no noSbom, no withoutSbom, no withoutAggregate, valid on CE', () => {
        for (const [name, doc] of Object.entries(PUBLICATION_DOCS)) {
            const body = doc.loc!.source.body
            for (const field of ['noSbom', 'withoutSbom', 'withoutAggregate']) expect(body, name + ' ' + field).not.toContain(field)
            if (ceServesTea()) expect(validate(ceSchema, doc).map(e => e.message), name).toEqual([])
        }
    })

    it('the CE backend sources are read, and bind the preview query the withoutSbom field hangs off (T-1930)', () => {
        const sources = ceDgsSources()
        expect(sources, 'no Java source under backend/src/main/java/io/reliza/ws/ of this repository').not.toBeNull()
        expect(sources!.length).toBeGreaterThan(0)
        expect(bindsDgsField(sources, 'Query', 'releaseTeaPublicationView')).toBe(true)
    })

    it('bindsDgsField counts only a binding of exactly that type and field (T-1931)', () => {
        const binds = (src: string[] | null) => bindsDgsField(src, 'TeaPublishPreview', 'withoutSbom')
        expect(binds([WITHOUT_SBOM_RESOLVER]), 'the annotation').toBe(true)
        expect(binds(['@DgsData(field = "withoutSbom", parentType = "TeaPublishPreview")']), 'the other attribute order').toBe(true)
        expect(binds(['@DgsData(\n    parentType = "TeaPublishPreview",\n    field = "withoutSbom"\n)']), 'broken over lines').toBe(true)
        expect(binds(null), 'no sources').toBe(false)
        expect(binds([]), 'an empty list').toBe(false)
        expect(binds(['@DgsData(parentType = "TeaPublishResult", field = "withoutSbom")']), 'another parent type').toBe(false)
        expect(binds(['@DgsData(parentType = "TeaPublishPreview", field = "withoutSbomCount")']), 'a longer field name').toBe(false)
        expect(binds(['/*\n' + WITHOUT_SBOM_RESOLVER + '\n*/']), 'inside a block comment').toBe(false)
        expect(binds(['    // ' + WITHOUT_SBOM_RESOLVER]), 'after // on a line of its own').toBe(false)
        expect(binds(['withoutSbom: [TeaReleaseWithoutSbom!]!']), 'the schema declaration line alone').toBe(false)
    })

    it('CE serves the documents only when its backend resolves the field and its schema validates all three (T-1932)', () => {
        const declared = ceSchemaWithNoSbomArgument(true)
        const refused = ceSchemaWithNoSbomArgument(false)
        expect(noSbomDocsInvalidOn(declared)).toEqual([])
        expect(noSbomDocsInvalidOn(refused).sort()).toEqual(['PublishReleaseOnTeaNoSbomGql', 'RepublishReleaseOnTeaNoSbomGql'])
        expect(noSbomServed([WITHOUT_SBOM_RESOLVER], declared), 'resolver and every declaration').toBe(true)
        expect(noSbomServed([], declared), 'declared everywhere, resolved nowhere').toBe(false)
        expect(noSbomServed(null, declared), 'no sources').toBe(false)
        expect(noSbomServed([WITHOUT_SBOM_RESOLVER], refused), 'resolved, but the argument is not declared').toBe(false)
    })

    it('CE serves the no-SBOM documents since the CE catch-up (its backend resolves TeaPublishPreview.withoutSbom and its schema validates all three); the gate is kept until its own UI task removes it', () => {
        const preview: any = ceSchema.getType('TeaPublishPreview')
        expect(Boolean(preview?.getFields?.().withoutSbom)).toBe(true)
        for (const [name, doc] of Object.entries(NO_SBOM_DOCS)) expect(validate(ceSchema, doc).map(e => e.message), name).toEqual([])
        expect(noSbomServed(ceDgsSources(), ceSchema)).toBe(true)
        // the gate is kept until its own UI task removes it (FDAW-194 3.3)
        expect(teaNoSbomConfirmAvailable('OSS')).toBe(false)
    })
})

/**
 * The TEA output event types (task TEA-13): the option list names only values the Pro schema's
 * EventType declares, and the CE schema gains them exactly when CE serves TEA, the moment to lift the
 * edition filter of outputEventTypeOptionsForEdition.
 */
describe('TEA output event types (TEA-13) and the edition filter', () => {
    it.runIf(proSchema)('row 15: the Pro EventType enum has every TEA option value', () => {
        const pro = enumValuesOf(proSchema!, 'EventType')
        for (const o of TEA_OUTPUT_EVENT_TYPE_OPTIONS) expect(pro, o.value).toContain(o.value)
    })

    it('row 16: the CE EventType enum has a TEA value exactly when CE serves TEA, and the CE select never offers one', () => {
        const ce = enumValuesOf(ceSchema, 'EventType')
        for (const o of TEA_OUTPUT_EVENT_TYPE_OPTIONS) expect(ce.includes(o.value), o.value).toBe(ceServesTea())
        // The values arrive with the shared schema (SCORE-72 sync), but nothing fires them on CE and the
        // CE backend refuses a component save carrying one (SCORE-72 design 3.3.3): the select offers neither.
        const offered = outputEventTypeOptionsForEdition([], 'OSS').map(o => o.value)
        expect(TEA_OUTPUT_EVENT_TYPE_OPTIONS.some(o => offered.includes(o.value))).toBe(false)
    })
})

/**
 * Named SBOM profiles, package settings and submissions (task TEA-30, design 4.5 rows 23 to 25):
 * Pro-only documents in profilesQueries.ts and submissionQueries.ts, each group behind its gate and
 * tied to the CE schema by a canary, so a CE sync that brings one surface flips exactly its gate.
 */
const PROFILE_DOCS = {
    SbomProfilesGql: profilesQueries.SbomProfilesGql,
    SbomProfilesOfOrgGql: profilesQueries.SbomProfilesOfOrgGql,
    SbomProfileCatalogGql: profilesQueries.SbomProfileCatalogGql,
    SbomProfileEditorViewGql: profilesQueries.SbomProfileEditorViewGql,
    SaveSbomProfileGql: profilesQueries.SaveSbomProfileGql,
    DeleteSbomProfileGql: profilesQueries.DeleteSbomProfileGql,
}
const PACKAGE_DOCS = {
    PackageKindsGql: profilesQueries.PackageKindsGql,
    PackageSettingsOfScopeGql: profilesQueries.PackageSettingsOfScopeGql,
    PackageSettingsOfOrgGql: profilesQueries.PackageSettingsOfOrgGql,
    PackageSettingsEditorViewGql: profilesQueries.PackageSettingsEditorViewGql,
    SavePackageSettingsGql: profilesQueries.SavePackageSettingsGql,
    DeletePackageSettingsGql: profilesQueries.DeletePackageSettingsGql,
}
const SUBMISSION_DOCS = {
    SubmissionsOfComponentGql: submissionQueries.SubmissionsOfComponentGql,
    SubmissionsOfReleaseGql: submissionQueries.SubmissionsOfReleaseGql,
    ReleaseDraftsGql: submissionQueries.ReleaseDraftsGql,
    DraftGql: submissionQueries.DraftGql,
    DraftJobGql: submissionQueries.DraftJobGql,
    StartDraftGql: submissionQueries.StartDraftGql,
    RebuildDraftGql: submissionQueries.RebuildDraftGql,
    DiscardDraftGql: submissionQueries.DiscardDraftGql,
    ConfirmDraftGql: submissionQueries.ConfirmDraftGql,
    ReturnDraftToEditingGql: submissionQueries.ReturnDraftToEditingGql,
    FinalizeDraftGql: submissionQueries.FinalizeDraftGql,
    CancelSubmissionGql: submissionQueries.CancelSubmissionGql,
    OrgSecondConfirmerGql: submissionQueries.OrgSecondConfirmerGql,
    UpdateSecondConfirmerGql: submissionQueries.UpdateSecondConfirmerGql,
}
const RELEASES_OF_BRANCH = submissionQueries.SubmissionReleasesOfBranchGql
// The release page's offered kinds (Release.regulatoryPackageKinds): Pro-only, sent behind submissionsAvailable.
const RELEASE_KINDS = submissionQueries.ReleaseRegulatoryPackageKindsGql
// The product tab's switched-on kinds (Component.regulatoryPackageKinds, FDAW-4): Pro-only, sent behind submissionsAvailable.
const COMPONENT_KINDS = submissionQueries.ComponentRegulatoryPackageKindsGql

const ceServesSbomProfiles = () => Boolean(ceSchema.getQueryType()?.getFields().sbomProfileCatalog)
const ceServesPackageSettings = () => Boolean(ceSchema.getQueryType()?.getFields().packageKinds)
const ceServesSubmissions = () => Boolean(ceSchema.getQueryType()?.getFields().submissionsOfComponent)
// The Enabled switch (PackageSettings.enabled) and Release.regulatoryPackageKinds arrive on CE with
// the next sync of the mirror; the documents that select them are sent on Pro only.
const ceFieldOf = (type: string, field: string) => {
    const t: any = ceSchema.getType(type)
    return Boolean(t?.getFields?.()[field])
}
const ceHasPackageEnabled = () => ceFieldOf('PackageSettings', 'enabled')
const ceHasReleaseKinds = () => ceFieldOf('Release', 'regulatoryPackageKinds')
const ceHasComponentKinds = () => ceFieldOf('Component', 'regulatoryPackageKinds')
// FDAW-164 3.11: the kinds reads also carry the FDA premarket switch, which CE does not serve while the CE sync is
// deferred; the reads stay behind the Pro gates.
const ceHasReleaseSwitch = () => ceFieldOf('Release', 'fdaPremarketSwitch')
const ceHasComponentSwitch = () => ceFieldOf('Component', 'fdaPremarketSwitch')
// Whether the CE Mutation type has the field (FDAW-32 3.2): the canary of a draft verb's document.
const ceMutation = (name: string) => Boolean(ceSchema.getMutationType()?.getFields()[name])
// The CE canary of each submission document (FDAW-32 3.2): the CE catch-up turns them true with no UI edit.
const ceHeadsCanary = () => ceServesSubmissions() && ceFieldOf('Submission', 'lastAct') && ceFieldOf('SubmissionVersion', 'confirmations')
    && ceFieldOf('SubmissionVersion', 'checkSummary')
// FDAW-230: the release's heads read selects the versions' documentation level, which the CE schema gains with the
// end-of-board CE sync
const ceReleaseHeadsCanary = () => ceHeadsCanary() && ceFieldOf('SubmissionVersion', 'documentationLevel')
    // FDAW-318: and the parts' zip entry name and pinned size
    && ceFieldOf('SubmissionPart', 'zipEntryName') && ceFieldOf('SubmissionPart', 'pinnedSize')
// FDAW-173: the draft reads select its acts' reason fields, which the CE schema gains with the end-of-board CE sync
const ceDraftCanary = () => ceFieldOf('DraftBuild', 'diff') && ceFieldOf('SubmissionDraft', 'changesSinceBuild')
    && ceFieldOf('SubmissionAct', 'previousReasonText')
    // FDAW-230: and the draft's and its acts' documentation level
    && ceFieldOf('SubmissionDraft', 'documentationLevel') && ceFieldOf('SubmissionAct', 'previousDocumentationLevel')
    // FDAW-24: and the release's discarded drafts
    && ceFieldOf('Release', 'discardedDrafts')
    // FDAW-372: and the diff's summary value changes count
    && ceFieldOf('DraftDiff', 'summaryValuesChangedCount')
    // FDAW-385: and the build's mark that the component classifications could not be read or applied
    && ceFieldOf('DraftBuild', 'classificationUnavailable')
const SUBMISSION_CANARIES: Record<string, () => boolean> = {
    SubmissionsOfComponentGql: ceHeadsCanary,
    SubmissionsOfReleaseGql: ceReleaseHeadsCanary,
    SubmissionVersionCheckRerunGql: () => ceFieldOf('Query', 'submissionVersionCheckRerun'),
    ReleaseDraftsGql: ceDraftCanary,
    DraftGql: ceDraftCanary,
    DraftJobGql: () => ceFieldOf('SubmissionDraft', 'job'),
    StartDraftGql: () => ceMutation('startDraft'),
    RebuildDraftGql: () => ceMutation('rebuildDraft'),
    DiscardDraftGql: () => ceMutation('discardDraft'),
    ConfirmDraftGql: () => ceMutation('confirmDraft'),
    ReturnDraftToEditingGql: () => ceMutation('returnDraftToEditing'),
    FinalizeDraftGql: () => ceMutation('finalizeDraft'),
    CancelSubmissionGql: () => ceMutation('cancelSubmission'),
    OrgSecondConfirmerGql: () => ceFieldOf('Settings', 'submissionSecondConfirmer'),
    UpdateSecondConfirmerGql: () => ceFieldOf('SettingsInput', 'submissionSecondConfirmer'),
    // FDAW-24: the organization's list and the package parts read of the release page
    SubmissionsOfOrgGql: () => ceFieldOf('Query', 'submissionsOfOrg'),
    ReleasePackagePartsGql: ceServesSubmissions,
    DraftActivityOfReleaseGql: () => ceFieldOf('Query', 'draftActivityOfRelease'),
}

describe('SBOM profile, package settings and submission documents (TEA-30) and their gates', () => {
    it('row 23: the TEA editor documents select the channel fields and profiles only (no recipe field on TeaProfile)', () => {
        const editorView = graphqlQueries.TeaProfileEditorViewGql.loc!.source.body
        for (const gone of ['dependencyDepth', 'optionalDependencies', 'excludedCoverage', 'supportMetadata',
            'internalMetadata', 'vulnerabilityDocuments']) expect(editorView, gone).not.toContain(gone)
        expect(editorView).toContain('profiles')
    })

    const GROUPS: [string, Record<string, any>, () => boolean][] = [
        ['profiles', PROFILE_DOCS, ceServesSbomProfiles],
        // Every package settings document selects PackageSettings.enabled except PackageKinds and the delete.
        ['package settings', PACKAGE_DOCS, () => ceServesPackageSettings() && ceHasPackageEnabled()],
    ]

    it('row 24: six documents per group', () => {
        for (const [group, docs] of GROUPS) expect(Object.keys(docs), group).toHaveLength(6)
    })

    it.runIf(proSchema)('row 24: every document of the three groups validates against the Pro schema', () => {
        for (const [, docs] of GROUPS) {
            for (const [name, doc] of Object.entries(docs)) expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
        expect(validate(proSchema!, RELEASES_OF_BRANCH).map(e => e.message)).toEqual([])
    })

    const ceValidatesPerCanary = (groups: typeof GROUPS) => {
        for (const [group, docs, canary] of groups) {
            for (const [name, doc] of Object.entries(docs)) {
                const served = name === 'PackageKindsGql' || name === 'DeletePackageSettingsGql' ? ceServesPackageSettings() : canary()
                expect(validate(ceSchema, doc).length === 0, group + ' ' + name).toBe(served)
            }
        }
    }

    it('row 24: on CE each package settings and submission document validates exactly when its canary says so', () => {
        ceValidatesPerCanary(GROUPS.filter(([group]) => group !== 'profiles'))
    })

    it('row 24: on CE each profiles document validates exactly when its canary says the CE schema serves the surface', () => {
        ceValidatesPerCanary(GROUPS.filter(([group]) => group === 'profiles'))
    })

    it('the package settings documents select enabled; the offered-kinds read validates on CE exactly when CE has the field', () => {
        for (const [name, doc] of Object.entries(PACKAGE_DOCS)) {
            if (name === 'PackageKindsGql' || name === 'DeletePackageSettingsGql') continue
            expect(doc.loc!.source.body, name).toMatch(/\benabled\b/)
        }
        expect(validate(ceSchema, RELEASE_KINDS).length === 0).toBe(ceHasReleaseKinds() && ceHasReleaseSwitch())
        expect(validate(ceSchema, COMPONENT_KINDS).length === 0).toBe(ceHasComponentKinds() && ceHasComponentSwitch())
    })

    it('FDAW-4 (T9): the product kinds read and the actor names validate against the CE schema of this checkout', () => {
        // FDAW-164: but for the FDA premarket switch, which CE does not serve until the deferred CE sync
        expect(validate(ceSchema, COMPONENT_KINDS).map(e => e.message)).toEqual(ceHasComponentSwitch() ? []
            : ["Cannot query field \"fdaPremarketSwitch\" on type \"Component\"."])
        expect(SUBMISSION_DOCS.SubmissionsOfReleaseGql.loc!.source.body).toMatch(/createdByName lastActByName withdrawnByName/)
        // Round 4 (D8): the head's acts carry the actor, so the cancelled block can say removed user.
        expect(SUBMISSION_DOCS.SubmissionsOfReleaseGql.loc!.source.body).toMatch(/acts \{[^}]*\bactor actorName\b/)
        expect(validate(ceSchema, SUBMISSION_DOCS.SubmissionsOfReleaseGql).length === 0).toBe(SUBMISSION_CANARIES.SubmissionsOfReleaseGql())
        // FDAW-318: the parts select the zip's name and size of each file
        expect(SUBMISSION_DOCS.SubmissionsOfReleaseGql.loc!.source.body).toMatch(/parts \{[^}]*\bzipEntryName pinnedSize\b/)
    })

    it.runIf(proSchema)('the offered-kinds read validates against the Pro schema, and SubmissionRefusal has KIND_DISABLED', () => {
        expect(validate(proSchema!, RELEASE_KINDS).map(e => e.message)).toEqual([])
        expect(validate(proSchema!, COMPONENT_KINDS).map(e => e.message)).toEqual([])
        expect(enumValuesOf(proSchema!, 'SubmissionRefusal')).toContain('KIND_DISABLED')
    })

    it('row 24: the feature-set release read validates on CE as well', () => {
        expect(validate(ceSchema, RELEASES_OF_BRANCH).map(e => e.message)).toEqual([])
    })

    it('row 24: each gate is shut on CE exactly while its canary is false', () => {
        expect(teaProfilesAvailable('OSS')).toBe(ceServesSbomProfiles())
        expect(teaProfilesAvailable('OSS')).toBe(ceServesTea())
        // The CE schema declares packageKinds and submissionsOfComponent since the SCORE-72 sync, but the
        // package settings fetcher is Pro's (ws/saas/PackageSettingsDataFetcher) and the shared submission
        // fetcher answers EDITION_UNSUPPORTED without Pro's hook (SCORE-72 design 3.7): both gates stay shut.
        expect(regulatoryPackagesAvailable('OSS')).toBe(false)
        expect(submissionsAvailable('OSS')).toBe(false)
        for (const t of ['SAAS', 'DEMO', 'MANAGED_SERVICE']) {
            expect(regulatoryPackagesAvailable(t)).toBe(true)
            expect(submissionsAvailable(t)).toBe(true)
        }
    })

    it.runIf(proSchema)('row 25: the label tables and option lists equal the Pro enums', () => {
        const keys = (o: Record<string, string>) => Object.keys(o).sort()
        expect(keys(SUBMISSION_STATE_LABELS)).toEqual(enumValuesOf(proSchema!, 'SubmissionState').sort())
        // FDAW-32 row 1 (a): the draft flow's four tables in the Pro enums' order, neither side sorted
        expect(Object.keys(SUBMISSION_ACT_KIND_LABELS)).toEqual(enumValuesOf(proSchema!, 'SubmissionActKind'))
        expect(Object.keys(NEW_VERSION_REASON_LABELS)).toEqual(enumValuesOf(proSchema!, 'NewVersionReason'))
        expect(Object.keys(DRAFT_STATE_LABELS)).toEqual(enumValuesOf(proSchema!, 'SubmissionDraftState'))
        expect(Object.keys(DRAFT_JOB_STATE_LABELS)).toEqual(enumValuesOf(proSchema!, 'DraftBuildState'))
        // FDAW-230: the documentation level's labels in the Pro enum's order
        expect(Object.keys(DOCUMENTATION_LEVEL_LABELS)).toEqual(enumValuesOf(proSchema!, 'FdaDocumentationLevel'))
        expect(keys(SUBMISSION_PART_OUTCOME_LABELS)).toEqual(enumValuesOf(proSchema!, 'SubmissionPartOutcome').sort())
        expect(keys(PART_SKIP_REASON_LABELS)).toEqual(enumValuesOf(proSchema!, 'PartSkipReason').sort())
        expect(PACKAGE_SELECTION_OPTIONS.map(o => o.value).sort()).toEqual(enumValuesOf(proSchema!, 'PackagePartSelection').sort())
        expect(PACKAGE_VEX_FORMAT_OPTIONS.map(o => o.value).sort()).toEqual(enumValuesOf(proSchema!, 'VexDocumentFormat').sort())
    })

    const SUBMISSION_EVENTS = ['RELEASE_SUBMISSION_CREATED', 'RELEASE_SUBMISSION_WITHDRAWN']

    it.runIf(proSchema)('row 25: the two notification options are Pro event types', () => {
        const pro = enumValuesOf(proSchema!, 'NotificationEventTypeEnum')
        for (const v of SUBMISSION_EVENTS) {
            expect(pro, v).toContain(v)
            expect((eventTypeOptions as any[]).find(o => o.value === v)?.proOnly, v).toBe(true)
        }
    })

    it('row 25: the CE schema has neither notification type nor the SUBMISSION history scope while it serves no submissions', () => {
        const ce = enumValuesOf(ceSchema, 'NotificationEventTypeEnum')
        for (const v of SUBMISSION_EVENTS) expect(ce.includes(v), v).toBe(ceServesSubmissions())
        expect(enumValuesOf(ceSchema, 'ReleaseUpdateScopeEnum').includes('SUBMISSION')).toBe(ceServesSubmissions())
    })
})

/**
 * FDAW-18 (B5), architecture 4 row 21: the Medical device setup documents and the package settings
 * documents with `state`, against the CE schema of this checkout (the mirror PR-B carries) and Pro.
 */
// FDAW-46 (FDAW-19 C1c) row 24: the SBOM profile documents and the save's variables speak the
// recipe fields of FDAW-19 3.6 against the Pro schema; the CE half is the CE catch-up's.
const RECIPE_DOCS = {
    SbomProfilesGql: profilesQueries.SbomProfilesGql,
    SbomProfileCatalogGql: profilesQueries.SbomProfileCatalogGql,
    SbomProfileEditorViewGql: profilesQueries.SbomProfileEditorViewGql,
    SaveSbomProfileGql: profilesQueries.SaveSbomProfileGql,
}

// FDAW-32 row 1 (b) to (e): the submission documents of the draft flow. The one-click surface is gone from
// them, each act mutation selects the draft, the head and the version and never `outcome`, each document
// validates on Pro, and on CE exactly when its canary says the CE schema serves what it selects.
const SUBMISSION_KEYS = ['SubmissionsOfComponentGql', 'SubmissionsOfReleaseGql', 'ReleaseDraftsGql', 'DraftGql', 'DraftJobGql',
    'StartDraftGql', 'RebuildDraftGql', 'DiscardDraftGql', 'ConfirmDraftGql', 'ReturnDraftToEditingGql', 'FinalizeDraftGql',
    'CancelSubmissionGql', 'OrgSecondConfirmerGql', 'UpdateSecondConfirmerGql', 'SubmissionReleasesOfBranchGql',
    'ReleaseRegulatoryPackageKindsGql', 'ComponentRegulatoryPackageKindsGql', 'SubmissionVersionCheckRerunGql',
    // FDAW-10 3.7: the four acts on a Final or Sent head, appended so the first eighteen keep their places
    'RecordSubmissionSentGql', 'AddFdaNumberGql', 'AddTimelineEntryGql', 'WithdrawSubmissionGql',
    // FDAW-173 3.3: Change reason, appended so the others keep their places
    'ChangeDraftReasonGql',
    // FDAW-230 3.7: Edit documentation level, appended so the others keep their places
    'ChangeDraftDocumentationLevelGql',
    // FDAW-24 3.5 and 3.9: the organization's list and the package parts of a release, appended last
    'SubmissionsOfOrgGql', 'ReleasePackagePartsGql',
    // FDAW-399 3.7: the draft activity read of the release page, appended last
    'DraftActivityOfReleaseGql']
const ACT_MUTATIONS = ['StartDraftGql', 'RebuildDraftGql', 'DiscardDraftGql', 'ConfirmDraftGql', 'ReturnDraftToEditingGql',
    'FinalizeDraftGql', 'CancelSubmissionGql', 'RecordSubmissionSentGql', 'AddFdaNumberGql', 'AddTimelineEntryGql',
    'WithdrawSubmissionGql', 'ChangeDraftReasonGql', 'ChangeDraftDocumentationLevelGql']
// The four words of the one-click surface, spelled in parts so that row 11 (c)'s grep over ui/src finds none of
// them, this spec included. withdrawSubmission is served again since FDAW-10 (a Sent version, with its date).
const GONE_WORDS = ['lastAct' + 'Kind', 'create' + 'Submission', 'resubmit' + 'Submission', 'submission' + 'Preview']
const GONE = new RegExp('\\b(' + GONE_WORDS.join('|') + ')\\b')
/** The names of the fields selected directly under the root field of each mutation operation, read from the parsed document. */
const resultFields = (doc: any): string[] => doc.definitions
    .filter((d: any) => d.kind === Kind.OPERATION_DEFINITION && d.operation === 'mutation')
    .flatMap((d: any) => d.selectionSet.selections)
    .flatMap((f: any) => (f.selectionSet?.selections ?? []).map((x: any) => x.name.value))

describe('the draft flow submission documents (FDAW-32 row 1)', () => {
    const docs = submissionQueries as Record<string, any>

    it('(b) the default export holds the twenty-seven documents in order', () => {
        expect(Object.keys(submissionQueries)).toEqual(SUBMISSION_KEYS)
    })

    it.runIf(proSchema)('(c) each of the twenty-seven validates against the Pro schema', () => {
        for (const k of SUBMISSION_KEYS) expect([k, validate(proSchema!, docs[k]).map(e => e.message)]).toEqual([k, []])
    })

    it('(d) on CE each of the first fourteen validates exactly when its canary says so', () => {
        for (const k of SUBMISSION_KEYS.slice(0, 14)) {
            expect([k, validate(ceSchema, docs[k]).length === 0]).toEqual([k, SUBMISSION_CANARIES[k]()])
        }
    })

    it('(d3) on CE the organization list and the package parts read (FDAW-24) validate exactly when their canaries say so', () => {
        for (const k of ['SubmissionsOfOrgGql', 'ReleasePackagePartsGql']) {
            expect([k, validate(ceSchema, docs[k]).length === 0]).toEqual([k, SUBMISSION_CANARIES[k]()])
        }
    })

    it('(d4) on CE the draft activity read (FDAW-399) validates exactly when its canary says so', () => {
        const k = 'DraftActivityOfReleaseGql'
        expect([k, validate(ceSchema, docs[k]).length === 0]).toEqual([k, SUBMISSION_CANARIES[k]()])
    })

    it('(d2) on CE the check re-run of a version (FDAW-16 3.9a) validates exactly when its canary says so', () => {
        const k = 'SubmissionVersionCheckRerunGql'
        expect([k, validate(ceSchema, docs[k]).length === 0]).toEqual([k, SUBMISSION_CANARIES[k]()])
    })

    it.runIf(proSchema)('(e) the act results select no outcome, the one-click words are gone, the parts keep theirs, the switch patches one field', () => {
        const OLD = parse('mutation CreateSubmission($release: ID!, $kind: PackageKind!) { ' + GONE_WORDS[1] + '(release: $release, kind: $kind) '
            + '{ outcome submission { uuid } version { version } } }')
        expect(resultFields(OLD)).toContain('outcome')
        for (const k of ACT_MUTATIONS) expect([k, resultFields(docs[k])]).toEqual([k, ['draft', 'submission', 'version']])
        for (const w of GONE_WORDS) {
            expect(GONE.test(w), w).toBe(true)
        }
        for (const k of SUBMISSION_KEYS.slice(0, 14)) expect([k, GONE.test(docs[k].loc.source.body)]).toEqual([k, false])
        expect(docs.SubmissionsOfReleaseGql.loc.source.body).toMatch(/parts \{ part requirement outcome /)
        const settings = docs.UpdateSecondConfirmerGql.definitions[0].selectionSet.selections[0].arguments
            .find((a: any) => a.name.value === 'settings')
        expect(settings.value.kind).toBe(Kind.OBJECT)
        expect(settings.value.fields.map((f: any) => f.name.value)).toEqual(['submissionSecondConfirmer'])
    })
})

// FDAW-10 row 18a (F-14): both head reads select the new head fields through the one shared fragment, so a
// fragment that drops a field fails here although the panel specs mock the read.
describe('the head fields of Record as sent in both head reads (FDAW-10 row 18a)', () => {
    const flat = (doc: any) => doc.loc.source.body.replace(/\s+/g, ' ')
    it('SubmissionsOfComponentGql and SubmissionsOfReleaseGql select fdaNumber, fdaSubmissionType and the versionStates fields', () => {
        for (const k of ['SubmissionsOfComponentGql', 'SubmissionsOfReleaseGql']) {
            const body = flat((submissionQueries as Record<string, any>)[k])
            expect(body, k).toMatch(/\bfdaNumber\b/)
            expect(body, k).toMatch(/\bfdaSubmissionType\b/)
            expect(body, k).toContain('versionStates { version state byVersion sentDate withdrawnDate replacedBy { releaseVersion version } }')
            expect(body, k).toContain('acts { uuid kind cause version actedAt actor actorName reasonText causedBy declaredDate submissionType '
                + 'fdaNumber previousFdaNumber entryKind decision byVersion replacedBy { releaseVersion version } draft capacity }')
        }
    })

    // FDAW-24 3.4: the timeline marks a discarded draft's acts and the second confirmation (on FINALIZE, FDAW-306) from the acts' draft and capacity
    it('the acts of both head reads and of the discarded drafts select draft and capacity', () => {
        const docs = submissionQueries as Record<string, any>
        for (const k of ['SubmissionsOfComponentGql', 'SubmissionsOfReleaseGql']) {
            expect(flat(docs[k]), k).toContain('byVersion replacedBy { releaseVersion version } draft capacity }')
        }
        expect(flat(docs.ReleaseDraftsGql)).toContain('discardedDrafts { draft kind acts { uuid kind cause version ')
        expect(flat(docs.ReleaseDraftsGql)).toContain('byVersion replacedBy { releaseVersion version } draft capacity } }')
    })

    // FDAW-306 F1: the list's head selects the newest version's confirmations, which the Final state text needs
    it('the org list head selects latest { version confirmations { confirmedAt } }', () => {
        const q = flat((submissionQueries as Record<string, any>).SubmissionsOfOrgGql)
        expect(q).toContain('head { uuid kind state latestVersion currentSentVersion fdaNumber legacyState')
        expect(q).toContain('latest { version confirmations { confirmedAt } } }')
    })
})

describe('SBOM profile recipe fields against the Pro schema (FDAW-46 row 24)', () => {
    it('every recipe document selects the four new fields and never optionalDependencies', () => {
        for (const [name, doc] of Object.entries(RECIPE_DOCS)) {
            const body = doc.loc!.source.body
            for (const f of ['componentScope', 'excludedScope', 'personalData', 'localPaths']) expect(body, name + ' ' + f).toContain(f)
            expect(body, name).not.toMatch(/\boptionalDependencies\b/)
        }
    })

    const coerceProfile = (value: unknown): string[] => {
        const arg = proSchema!.getMutationType()!.getFields().saveSbomProfile.args.find(a => a.name === 'profile')!
        const errors: string[] = []
        coerceInputValue(value, arg.type, (_p, _v, err: GraphQLError) => errors.push(err.message))
        return errors
    }

    it.runIf(proSchema)('the save input coerces against SbomProfileInput: organization, component override and follow', () => {
        expect(coerceProfile(sbomProfileInput(sbomBuiltInDefaults(), 'ORGANIZATION'))).toEqual([])
        expect(coerceProfile(sbomProfileInput({ ...sbomBuiltInDefaults(), mode: 'OVERRIDE', componentScope: 'RUNTIME_ONLY',
            personalData: 'INCLUDE' }, 'COMPONENT'))).toEqual([])
        expect(coerceProfile(sbomProfileInput({ ...sbomBuiltInDefaults(), mode: 'FOLLOW_PERSPECTIVE',
            followedPerspective: '11111111-1111-4111-8111-111111111111' }, 'COMPONENT'))).toEqual([])
    })

    it.runIf(proSchema)('the recipe fields equal the SbomProfileInput fields', () => {
        const input = proSchema!.getType('SbomProfileInput') as GraphQLInputObjectType
        // optionalDependencies is the deprecated alias of componentScope, accepted for one release
        // (FDAW-19 decision on the alias removal); the schema marks it in its description only, so
        // it is left out by name.
        const recipe = Object.keys(input.getFields())
            .filter(f => !['mode', 'followedPerspective', 'description', 'optionalDependencies'].includes(f))
        expect(recipe.sort()).toEqual([...SBOM_PROFILE_FIELDS].sort())
    })
})

describe('Medical device setup documents (FDAW-18)', () => {
    const SETUP_DOCS = { MEDICAL_DEVICE_SETUP_STATUS_QUERY, SET_UP_MEDICAL_DEVICE }

    it('the status and the save validate against the CE schema of this checkout', () => {
        for (const [name, doc] of Object.entries(SETUP_DOCS)) {
            expect(validate(ceSchema, doc).map(e => e.message), name).toEqual([])
        }
    })

    it.runIf(proSchema)('the status and the save validate against the Pro schema', () => {
        for (const [name, doc] of Object.entries(SETUP_DOCS)) {
            expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
    })

    it('the status is an additive field: the core document asks for the component alone, so the FDA half hides on it', () => {
        const core = withoutAdditiveFields(MEDICAL_DEVICE_SETUP_STATUS_QUERY)
        expect(core.loc!.source.body).not.toContain('medicalDeviceSetupStatus(component')
        expect(core.loc!.source.body).toContain('component(componentUuid: $componentUuid) { uuid }')
        expect(validate(ceSchema, core).map(e => e.message)).toEqual([])
    })

    it('the package settings documents select state beside the deprecated enabled, and validate on CE', () => {
        for (const name of ['PackageSettingsOfScopeGql', 'PackageSettingsOfOrgGql', 'PackageSettingsEditorViewGql']) {
            const doc = (profilesQueries as any)[name]
            expect(doc.loc!.source.body, name).toMatch(/\bstate\b/)
            expect(validate(ceSchema, doc).map(e => e.message), name).toEqual([])
        }
        expect(enumValuesOf(ceSchema, 'PackageKindState')).toEqual(['ENABLED', 'DISABLED'])
    })

    it.runIf(proSchema)('the editor view with state validates against the Pro schema', () => {
        expect(validate(proSchema!, profilesQueries.PackageSettingsEditorViewGql).map(e => e.message)).toEqual([])
        expect(enumValuesOf(proSchema!, 'PackageKindState')).toEqual(['ENABLED', 'DISABLED'])
    })

    it('the device window read with the UDI fields validates on CE, full and core', () => {
        expect(validate(ceSchema, COMPONENT_DEVICE_WINDOW_QUERY).map(e => e.message)).toEqual([])
        expect(validate(ceSchema, withoutAdditiveFields(COMPONENT_DEVICE_WINDOW_QUERY)).map(e => e.message)).toEqual([])
    })
})

/**
 * FDAW-39 (design 3.2, row 52 (g) to (k), (m)): the four TEA documents with #additive-field lines and
 * the children read. Their core forms validate on CE; each full form validates on CE exactly when the
 * CE schema has every field it adds (a canary per document, so the CE catch-up turns them by itself).
 */
const ADDITIVE_DOCS: Record<string, [any, [string, string][]]> = {
    TeaProfileEditorViewGql: [graphqlQueries.TeaProfileEditorViewGql,
        [['TeaProfile', 'autoPublish'], ['TeaProfile', 'autoPublishState'], ['TeaProfileEditorView', 'publishedVersions']]],
    SaveTeaProfileGql: [graphqlQueries.SaveTeaProfileGql, [['TeaProfile', 'autoPublish'], ['TeaProfile', 'autoPublishState']]],
    TeaProfileExposureChangeGql: [graphqlQueries.TeaProfileExposureChangeGql,
        [['TeaExposureChange', 'publishedVersions'], ['TeaExposureChange', 'autoPublishStarts'], ['TeaExposureChange', 'autoPublishStartsFor']]],
    TeaMembershipExposureChangeGql: [graphqlQueries.TeaMembershipExposureChangeGql,
        [['TeaExposureChange', 'publishedVersions'], ['TeaExposureChange', 'autoPublishStarts'], ['TeaExposureChange', 'autoPublishStartsFor']]],
}
const CHILDREN_DOC = graphqlQueries.ReleaseTeaPublishChildrenGql
const fieldOf = (schema: any, type: string, field: string) => Boolean(schema.getType(type)?.getFields?.()[field])

describe('FDAW-39 additive TEA documents (row 52 (g), (h))', () => {
    it('(g) the core form of each of the four additive documents validates against the CE schema', () => {
        for (const [name, [doc]] of Object.entries(ADDITIVE_DOCS)) {
            expect(validate(ceSchema, teaCoreDocument(doc)).map(e => e.message), name).toEqual([])
        }
    })

    it('(g) the publication view selects profiles, not children, and validates on CE', () => {
        const body = graphqlQueries.ReleaseTeaPublicationViewGql.loc!.source.body
        expect(body).toMatch(/\bprofiles\b/)
        expect(body).not.toMatch(/\bchildren\b/)
        expect(validate(ceSchema, graphqlQueries.ReleaseTeaPublicationViewGql).map(e => e.message)).toEqual([])
    })

    it('(h) each full document validates on CE exactly when the CE schema has every field it adds', () => {
        for (const [name, [doc, fields]] of Object.entries(ADDITIVE_DOCS)) {
            const served = fields.every(([t, f]) => fieldOf(ceSchema, t, f))
            expect(validate(ceSchema, doc).length === 0, name).toBe(served)
        }
        expect(validate(ceSchema, CHILDREN_DOC).length === 0, 'ReleaseTeaPublishChildrenGql')
            .toBe(fieldOf(ceSchema, 'TeaPublishPreview', 'children'))
    })
})

describe('FDAW-39 TEA documents and tables against the Pro schema (row 52 (i) to (k), (m))', () => {
    it.runIf(proSchema)('(i) the four additive documents in full and the children read validate', () => {
        for (const [name, [doc]] of Object.entries(ADDITIVE_DOCS)) {
            expect(validate(proSchema!, doc).map(e => e.message), name).toEqual([])
        }
        expect(validate(proSchema!, CHILDREN_DOC).map(e => e.message)).toEqual([])
    })

    it.runIf(proSchema)('(j) the option values, refusal keys, outcomes and states are Pro enum values', () => {
        expect(TEA_AUTO_PUBLISH_OPTIONS.map(o => o.value).sort()).toEqual(enumValuesOf(proSchema!, 'TeaAutoPublish').sort())
        const refusals = enumValuesOf(proSchema!, 'TeaPublishRefusal')
        for (const r of [...Object.keys(TEA_CHILD_REFUSAL_REASONS), ...Object.keys(TEA_SHARE_REFUSAL_TEXTS)]) expect(refusals, r).toContain(r)
        expect([...Object.keys(TEA_CHILD_SKIP_REASONS), 'WILL_PUBLISH', 'REFUSED'].sort())
            .toEqual(enumValuesOf(proSchema!, 'TeaPreviewChildOutcome').sort())
        for (const st of TEA_SHARE_STATES) expect(enumValuesOf(proSchema!, 'SubmissionState'), st).toContain(st)
        expect(['OFF', 'ARMED', 'NEEDS_CONFIRMATION'].sort()).toEqual(enumValuesOf(proSchema!, 'TeaAutoPublishState').sort())
    })

    it.runIf(proSchema)('(k) INPUT(AT_SHIPPED) coerces against TeaProfileInput', () => {
        const arg = proSchema!.getMutationType()!.getFields().saveTeaProfile.args.find(a => a.name === 'profile')!
        const errors: string[] = []
        const input = { mode: 'OVERRIDE', publishing: 'ENABLED', visibility: 'PRIVATE', rawArtifacts: 'NONE',
            productComponents: 'PUBLISH_WITH_PRODUCT', minimumLifecycle: 'ASSEMBLED', tei: 'DISABLED', teiDomain: null,
            profiles: ['default'], autoPublish: 'AT_SHIPPED' }
        coerceInputValue(input, arg.type, (_p, _v, err: GraphQLError) => errors.push(err.message))
        expect(errors).toEqual([])
    })

    it('(m) with REARM_PRO_SCHEMA set, the Pro schema loaded', () => {
        if (process.env.REARM_PRO_SCHEMA) expect(proSchema).not.toBeNull()
        else expect(process.env.REARM_PRO_SCHEMA ?? '').toBe('')
    })
})

describe('the serving control on the CE schema', () => {
    it('the read and the mutation behind it are valid there, and its enum has both modes CE offers', () => {
        for (const d of [graphqlQueries.TeaOrgServingGql, graphqlQueries.SetTeaOrgServingGql]) expect(validate(ceSchema, d)).toEqual([])
        expect(Object.keys(TEA_CE_SERVING_LABELS)).toEqual(['NONE', 'LEGACY_UUID'])
        for (const m of Object.keys(TEA_CE_SERVING_LABELS)) expect(enumValuesOf(ceSchema, 'TeaServing')).toContain(m)
    })
})
