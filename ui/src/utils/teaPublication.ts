// TEA publications (task TEA-5): the pure logic of the release page's TEA actions and section --
// the confirmations before publish, re-publish and hide, the summary after one, the red banner,
// the collection and entry rows, the History text of a TEA_PUBLICATION event. Kept out of
// ReleaseView.vue, with no Vue import, so teaPublication.spec.ts runs it.

import { graphqlRefusalText } from './graphqlErrorText'
import { teaSourceLabel } from './teaProfile'
import { artifactDownloadRef, type ArtifactDownloadRef } from './artifactDownload'
import { isProEdition } from './editionCapabilities'

/** What the confirmation names: the release, and the perspective names a profile source may point at. */
export interface TeaPublishNames {
    component: string
    version: string
    perspectives?: Record<string, string>
}

/** The Swal options of a confirmation; showCancelButton is always set, so Cancel sends nothing. */
export interface TeaConfirm {
    title?: string
    titleText?: string
    text: string
    icon?: 'warning'
    showCancelButton: true
    confirmButtonText: string
    confirmButtonColor?: string
}

const RED = '#d33'
const ID_PLACEHOLDER = '<id assigned on publish>'

function kindPath (view: any): string {
    return view?.kind === 'PRODUCT_RELEASE' ? 'productRelease' : 'componentRelease'
}

function kindWord (view: any): string {
    return view?.kind === 'PRODUCT_RELEASE' ? 'product' : 'component'
}

const trimBase = (apiBase: string) => apiBase.replace(/\/+$/, '')

/**
 * The TEA URL of the release object: the publication's own once it exists, else the URL it will
 * have (`<apiBase>/v1.0.0/<productRelease|componentRelease>/<id assigned on publish>`; the id
 * does not exist until the publication row does), else a note that the organization has no TEA
 * id yet.
 */
export function teaPublicUrlText (view: any): string {
    const known = view?.publication?.publicUrl || view?.publicUrl
    if (known) return known
    if (view?.apiBase) return trimBase(view.apiBase) + '/v1.0.0/' + kindPath(view) + '/' + ID_PLACEHOLDER
    return 'no TEA URL yet: the organization has no TEA id'
}

function profileSourceText (view: any, perspectives: Record<string, string>): string {
    const source = view?.profileSource
    const label = !source || source === 'DEFAULT'
        ? 'built-in default'
        : teaSourceLabel(source, view?.profileSourceObject, perspectives)
    const revision = view?.profileRevision
    return 'the ' + label + ' TEA profile' + (revision != null ? ' (revision ' + revision + ')' : '')
}

/**
 * One row of TeaPublishPreview.withoutSbom (task TPF-257): a release the publish would publish that
 * has no SBOM for the SBOM profile names in profiles. The release itself comes first when it is listed,
 * then the component releases a product publishes with it, in cascade order.
 */
export interface TeaReleaseWithoutSbom {
    release: string
    componentName?: string | null
    version?: string | null
    profiles: string[]
}

/** The TeaNoSbomPolicy value that publishes a release without an SBOM with no aggregate for it. */
export type TeaNoSbomPolicy = 'PUBLISH_WITHOUT_AGGREGATE'

/** The variables of a publish or re-publish: the release, and the no-SBOM policy only when asked for. */
export interface TeaPublishVariables {
    release: string
    noSbom?: TeaNoSbomPolicy
}

/**
 * Whether the release page asks before a publish of releases without an SBOM (TPF-257): the read of
 * TeaPublishPreview.withoutSbom on the click and the publish documents that carry noSbom. The CE backend
 * does not serve them until a backend sync brings the resolver of that field and the noSbom argument; a
 * schema that only declares the field is not enough. So the page sends them on the licensed editions
 * only and keeps the earlier flow on CE, where a release without an SBOM stays refused with the
 * server's message. teaProfileSchemaDrift.spec.ts holds a canary that fails once the CE backend
 * resolves the field and the CE schema validates the three documents: then this gate is removed.
 */
export function teaNoSbomConfirmAvailable (installationType: string | undefined | null): boolean {
    return isProEdition(installationType)
}

/**
 * The variables of the publish the user confirmed: noSbom PUBLISH_WITHOUT_AGGREGATE only when the
 * confirmation named at least one release without an SBOM (withoutSbom is the list the dialog was
 * built from), else the release alone, which the server refuses for a release without an SBOM.
 */
export function teaPublishVariables (release: string,
    withoutSbom: readonly TeaReleaseWithoutSbom[] | null | undefined): TeaPublishVariables {
    return withoutSbom && withoutSbom.length
        ? { release, noSbom: 'PUBLISH_WITHOUT_AGGREGATE' }
        : { release }
}

/** How many component releases without an SBOM the confirmation names before "and <m> more". */
export const TEA_NO_SBOM_NAMED_CHILDREN = 20

function releaseName (r: any): string {
    return [r?.componentName, r?.version].filter(Boolean).join(' ') || r?.release || ''
}

function profileList (profiles: readonly string[] | null | undefined): string {
    return (profiles || []).join(', ')
}

/**
 * The sentences a confirmation adds for the releases without an SBOM: the release itself (and the
 * aggregate a re-publish removes from the latest collection), then the component releases.
 */
function noSbomParts (view: any, withoutSbom: readonly TeaReleaseWithoutSbom[]): string[] {
    const parts: string[] = []
    const own = withoutSbom.find(r => r?.release === view?.release)
    const children = withoutSbom.filter(r => r !== own)
    if (own) {
        const profiles = own.profiles || []
        parts.push(profiles.length === 1
            ? 'This release has no SBOM for the SBOM profile ' + profileList(profiles)
                + ': it is published with no aggregated SBOM for it.'
            : 'This release has no SBOM for the SBOM profiles ' + profileList(profiles)
                + ': it is published with no aggregated SBOM for them.')
        const published: any[] = view?.publication?.aggregateArtifacts || []
        const removed = profiles.filter(p => published.some(a => a?.profileName === p))
        if (removed.length) {
            parts.push('The aggregated SBOM published earlier (' + profileList(removed) + ') is removed from the '
                + 'latest collection; earlier collection versions keep it.')
        }
    }
    if (children.length) {
        const named = children.slice(0, TEA_NO_SBOM_NAMED_CHILDREN)
            .map(r => releaseName(r) + ' (' + profileList(r.profiles) + ')')
        const more = children.length - named.length
        parts.push((children.length === 1
            ? '1 component release has no SBOM and is published with no aggregated SBOM: '
            : children.length + ' component releases have no SBOM and are published with no aggregated SBOM: ')
            + named.join('; ') + (more > 0 ? '; and ' + more + ' more' : '') + '.')
    }
    return parts
}

/**
 * The confirmation before Publish (no publication yet) or Re-publish (a PUBLISHED or HIDDEN one).
 * PUBLIC asks with the warning icon and the red button and names the URL anyone can read; a
 * product whose profile publishes its component releases with it says how many.
 *
 * withoutSbom (TPF-257) is TeaPublishPreview.withoutSbom read on the click: when it names a release,
 * the text says which releases are published with no aggregated SBOM, the dialog asks with the
 * warning icon and the red button whatever the visibility, and the button reads "<verb> without SBOM".
 * Empty (the default) gives the confirmation of a release with every SBOM. Names stay in text, never html.
 */
export function teaPublishConfirm (view: any, names: TeaPublishNames,
    withoutSbom: readonly TeaReleaseWithoutSbom[] = []): TeaConfirm {
    const republish = !!view?.publication
    const verb = republish ? 'Re-publish' : 'Publish'
    const isPublic = view?.effectiveVisibility === 'PUBLIC'
    const parts: string[] = [
        'Published as a TEA ' + kindWord(view) + ' release under '
            + profileSourceText(view, names?.perspectives || {}) + '.',
    ]
    parts.push(isPublic
        ? 'Visibility is PUBLIC: anyone who knows the URL can read it without authentication: ' + teaPublicUrlText(view)
        : 'Visibility: PRIVATE: readable with an external key that covers this ' + kindWord(view) + '.')
    if (view?.kind === 'PRODUCT_RELEASE' && view?.cascades) {
        const n = view.cascadeChildren ?? 0
        parts.push(n === 1
            ? 'Its 1 component release is published with it unless its own TEA profile forbids it.'
            : 'Its ' + n + ' component releases are published with it unless their own TEA profile forbids it.')
    }
    const listed = withoutSbom || []
    const noSbom = listed.length > 0
    if (noSbom) parts.push(...noSbomParts(view, listed))
    const confirm: TeaConfirm = {
        titleText: verb + ' ' + (names?.component ?? '') + ' ' + (names?.version ?? '') + ' on TEA?',
        text: parts.join(' '),
        showCancelButton: true,
        confirmButtonText: noSbom ? verb + ' without SBOM' : verb,
    }
    if (isPublic || noSbom) {
        confirm.icon = 'warning'
        confirm.confirmButtonColor = RED
    }
    return confirm
}

/** A TEA act the release page waits for: the server does it in the request, start to finish. */
export type TeaAct = 'publish' | 'republish' | 'hide'

/**
 * The modal shown while a TEA act runs (SweetAlert2 options): it cannot be dismissed, shows the
 * loader, and says why it takes time; the act's own result dialog replaces it when the server answers.
 * A publish generates every aggregated SBOM of the profile before it answers, which takes a while for
 * a large inventory.
 */
export function teaActProgress (act: TeaAct, view: any): Record<string, any> {
    const title = act === 'hide' ? 'Hiding from TEA…' : act === 'republish' ? 'Re-publishing on TEA…' : 'Publishing on TEA…'
    let text = act === 'hide'
        ? 'Concealing the release on TEA.'
        : 'Generating the aggregated SBOM and the collection. A large release can take a minute or more.'
    if (act !== 'hide' && view?.kind === 'PRODUCT_RELEASE' && view?.cascades) {
        text += ' Its component releases are published with it.'
    }
    return {
        title,
        text: text + ' Keep this page open until it finishes.',
        allowOutsideClick: false,
        allowEscapeKey: false,
        showConfirmButton: false,
    }
}

/** The label beside the header spinner while a TEA act runs. */
export function teaActLabel (act: TeaAct): string {
    return act === 'hide' ? 'Hiding from TEA…' : act === 'republish' ? 'Re-publishing on TEA…' : 'Publishing on TEA…'
}

/** The confirmation before Hide. A product's cascade children are concealed with it at request time. */
export function teaHideConfirm (view: any): TeaConfirm {
    let text = 'The release stops being served on TEA; its published collections are kept and re-publish '
        + 'continues their numbering.'
    if (view?.kind === 'PRODUCT_RELEASE') {
        text += ' Component releases published with this product are concealed with it.'
    }
    return {
        title: 'Hide from TEA?',
        text,
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Hide',
        confirmButtonColor: RED,
    }
}

/**
 * The Pro TeaRideAlongStatus values: one artifact (or signature) row of a publish, PUBLISHED or
 * the reason it stayed out. teaProfileSchemaDrift.spec.ts holds this list to the Pro enum.
 */
export const TEA_RIDE_ALONG_STATUSES = [
    'PUBLISHED', 'SKIPPED_NO_RAW_BYTES', 'SKIPPED_NO_CHECKSUM', 'SKIPPED_VERSION_NOT_INTEGER',
    'SKIPPED_SIGNATURE_TYPE', 'SKIPPED_NO_DOWNLOAD_LINK', 'SKIPPED_LINK_NOT_HTTP_URL',
] as const
export type TeaRideAlongStatus = typeof TEA_RIDE_ALONG_STATUSES[number]

/** The summary's text per skip status; a status added to the list above and left out here does not compile. */
export const TEA_RIDE_ALONG_SKIP_LABELS: Record<Exclude<TeaRideAlongStatus, 'PUBLISHED'>, string> = {
    SKIPPED_NO_RAW_BYTES: 'no retained raw bytes',
    SKIPPED_NO_CHECKSUM: 'no checksum',
    SKIPPED_VERSION_NOT_INTEGER: 'version is not an integer',
    SKIPPED_SIGNATURE_TYPE: 'signature, published with its artifact',
    SKIPPED_NO_DOWNLOAD_LINK: 'no download link',
    SKIPPED_LINK_NOT_HTTP_URL: 'download link is not an absolute http(s) URL',
}

const CHILD_PUBLISHED = ['PUBLISHED', 'REPUBLISHED', 'UNCHANGED']
const CHILD_SKIPPED: Record<string, string> = {
    SKIPPED_DIRECT: 'skipped, published directly',
    SKIPPED_HIDDEN: 'skipped, hidden',
    SKIPPED_OTHER_PRODUCT: 'skipped, published with another product',
}

/** A skipped child's text; SKIPPED_OTHER_PRODUCT carries its owner in the detail ("published with product <label>"). */
function childSkipText (c: any): string {
    if (c?.outcome === 'SKIPPED_OTHER_PRODUCT' && c?.detail) return 'skipped, ' + c.detail
    return CHILD_SKIPPED[c?.outcome]
}

/**
 * The aggregate SBOM's revision when the publication names no aggregate list (a head written before
 * TEA-28, V101): the deprecated aggregateArtifact's entry, else the first generated entry.
 */
function aggregateRevision (result: any): number | null {
    const entries: any[] = result?.collection?.entries || []
    const agg = entries.find(e => e && e.artifact === result?.publication?.aggregateArtifact)
        ?? entries.find(e => e && e.origin === 'SYNTHETIC')
    return agg ? agg.revision : null
}

/** One aggregate per SBOM profile the publication names (TEA-28), in its order, with the entry revision. */
function aggregateSummary (result: any): string | null {
    const list: any[] = result?.publication?.aggregateArtifacts || []
    if (!list.length) return null
    const entries: any[] = result?.collection?.entries || []
    return 'aggregate SBOMs: ' + list.map(a => {
        const rev = entries.find(e => e && e.artifact === a?.artifact)?.revision
        return (a?.profileName ?? '') + (rev != null ? ' r' + rev : '')
    }).join(', ')
}

function childName (c: any): string {
    return [c?.componentName, c?.version].filter(Boolean).join(' ') || c?.release || ''
}

/** The summary's part for the release's names without an aggregate (TPF-257), or null. */
function withoutAggregatePart (result: any): string | null {
    const names: string[] = Array.isArray(result?.withoutAggregate) ? result.withoutAggregate : []
    return names.length ? 'no aggregated SBOM for: ' + names.join(', ') : null
}

/** One line per child published with no aggregated SBOM for some names (TPF-257). */
function childWithoutAggregateLines (children: any[]): string[] {
    return children
        .filter(c => Array.isArray(c?.withoutAggregate) && c.withoutAggregate.length)
        .map(c => childName(c) + ': published with no aggregated SBOM (' + c.withoutAggregate.join(', ') + ')')
}

/**
 * The text of the success dialog after a publish or re-publish: the collection version, the
 * aggregate SBOM revision, the ride-along counts with the skip reasons, and for a product the
 * component release counts with each skip and refusal named. A result that names SBOM profiles
 * without an aggregate (withoutAggregate, TPF-257), on the release or on a child, says so; a result
 * without the field reads as before.
 */
export function teaPublishSummary (result: any): string {
    const version = result?.collection?.version ?? result?.publication?.latestVersion
    const noAggregate = withoutAggregatePart(result)
    const childNoAggregate = childWithoutAggregateLines(result?.children || [])
    if (result?.outcome === 'UNCHANGED') {
        let unchanged = 'Nothing changed since collection version ' + version
        if (noAggregate) unchanged += '; ' + noAggregate
        if (childNoAggregate.length) unchanged += '. ' + childNoAggregate.join('; ')
        return unchanged
    }
    const lead = result?.outcome === 'REPUBLISHED' ? 'Re-published' : 'Published'
    const parts: string[] = [lead + ': collection version ' + version]
    if (noAggregate) parts.push(noAggregate)
    const aggregates = aggregateSummary(result)
    const revision = aggregates ? null : aggregateRevision(result)
    if (aggregates) parts.push(aggregates)
    else if (revision != null) parts.push('aggregate SBOM revision ' + revision)

    const artifacts: any[] = result?.artifacts || []
    const published = artifacts.filter(a => a?.status === 'PUBLISHED').length
    const skipped = artifacts.filter(a => a?.status !== 'PUBLISHED')
    let artifactPart = published + ' artifacts published, ' + skipped.length + ' skipped'
    if (skipped.length) {
        const counts = new Map<string, number>()
        for (const a of skipped) {
            const label = TEA_RIDE_ALONG_SKIP_LABELS[a.status as keyof typeof TEA_RIDE_ALONG_SKIP_LABELS] ?? a.status
            counts.set(label, (counts.get(label) ?? 0) + 1)
        }
        artifactPart += ' (' + [...counts].map(([label, n]) => n + ' ' + label).join(', ') + ')'
    }
    parts.push(artifactPart)

    const children: any[] = result?.children || []
    let text: string
    if (children.length) {
        const ok = children.filter(c => CHILD_PUBLISHED.includes(c?.outcome)).length
        const skippedChildren = children.filter(c => CHILD_SKIPPED[c?.outcome])
        const refused = children.filter(c => c?.outcome === 'REFUSED')
        parts.push(ok + ' component releases published, ' + skippedChildren.length + ' skipped, '
            + refused.length + ' refused')
        text = parts.join('; ')
        const reasons = [
            ...childNoAggregate,
            ...skippedChildren.map(c => childName(c) + ': ' + childSkipText(c)),
            ...refused.map(c => childName(c) + ': refused' + (c.refusal ? ' (' + c.refusal + ')' : '')
                + (c.detail ? ': ' + c.detail : '')),
        ]
        if (reasons.length) text += '. ' + reasons.join('; ')
    } else {
        text = parts.join('; ')
    }
    return text
}

/**
 * The section's state line when the exposure is CONCEALED: why, per TeaConcealReason, or null
 * while the publication is served. LIFECYCLE_BELOW_ASSEMBLED names the release's lifecycle when
 * the page knows it; PRODUCT_CONCEALED names the product through cascadeOfLabel.
 */
export function teaConcealedText (publication: any, lifecycle?: string | null): string | null {
    if (!publication || publication.exposure !== 'CONCEALED') return null
    const product = publication.cascadeOfLabel
    switch (publication.concealedBecause) {
    case 'HIDDEN': return 'Concealed: hidden'
    case 'RELEASE_MISSING': return 'Concealed: the release is missing'
    case 'RELEASE_ARCHIVED': return 'Concealed: the release is archived'
    case 'LIFECYCLE_BELOW_ASSEMBLED': return 'Concealed: the release is ' + (lifecycle || 'below ASSEMBLED')
    case 'COMPONENT_MISSING': return 'Concealed: the component is missing'
    case 'PROFILE_CONFLICT': return 'Concealed: the component\'s TEA profiles conflict'
    case 'PUBLISHING_DISABLED': return 'Concealed: publishing is disabled by the component\'s own TEA profile'
    case 'PRODUCT_MISSING': return 'Concealed: the product it was published with is missing'
    case 'PRODUCT_CONCEALED': return 'Concealed: with its product' + (product ? ' ' + product : '')
    default: return 'Concealed'
    }
}

/**
 * The section's state line when the latest collection of a served publication lists no aggregated
 * SBOM (a release published without an SBOM, TPF-257), else null. It reads the view the page already
 * loads, so it holds on every edition and for a release published through the API: the publication
 * is PUBLISHED and the collection of its latest version (the highest the view carries when the
 * publication names none) has no entry of origin SYNTHETIC. A hidden publication, none, or a latest
 * version the view does not carry answers null.
 */
export function teaNoAggregateText (view: any): string | null {
    const p = view?.publication
    if (!p || p.state !== 'PUBLISHED') return null
    const collections: any[] = Array.isArray(view?.collections) ? view.collections : []
    const latest = p.latestVersion != null
        ? collections.find(c => c?.version === p.latestVersion)
        : [...collections].sort((a, b) => (b?.version ?? 0) - (a?.version ?? 0))[0]
    if (!latest) return null
    const entries: any[] = latest.entries || []
    return entries.some(e => e?.origin === 'SYNTHETIC') ? null : 'The latest collection has no aggregated SBOM.'
}

/** Where the section says a publication's profile came from: its product for a cascade child, else the source. */
export function teaPublishedWithText (publication: any): string | null {
    if (!publication?.cascadeOf) return null
    return 'Published with product ' + (publication.cascadeOfLabel || publication.cascadeOf)
}

/** The persistent red banner of a release served on TEA to anyone, or null. */
export function teaPublicationBanner (view: any): string | null {
    const p = view?.publication
    if (!p || p.state !== 'PUBLISHED' || p.exposure !== 'PUBLIC') return null
    const url = p.publicUrl || view?.publicUrl
    return 'Public on TEA: this release is readable by anyone who knows its TEA URL'
        + (url ? ': ' + url : '.')
}

export const TEA_UPDATE_REASON_LABELS: Record<string, string> = {
    INITIAL_RELEASE: 'Initial release',
    VEX_UPDATED: 'VEX updated',
    ARTIFACT_UPDATED: 'Artifact updated',
    ARTIFACT_ADDED: 'Artifact added',
    ARTIFACT_REMOVED: 'Artifact removed',
}

/** sha256 shortened for a table cell; the full value is copied. */
export function teaShortSha (sha: string | null | undefined): string {
    return sha ? sha.slice(0, 12) : ''
}

/** Rows of the collection versions table, in version order. */
export function teaCollectionRows (collections: any[] | null | undefined): any[] {
    if (!Array.isArray(collections)) return []
    return [...collections]
        .sort((a, b) => (a?.version ?? 0) - (b?.version ?? 0))
        .map(c => ({
            key: c.version,
            version: c.version,
            createdDate: c.createdDate ?? null,
            createdBy: c.createdBy ?? null,
            reason: TEA_UPDATE_REASON_LABELS[c.updateReasonType] ?? c.updateReasonType ?? '',
            comment: c.updateReasonComment ?? '',
            sha256: c.documentSha256 ?? '',
            sha256Short: teaShortSha(c.documentSha256),
            artifactCount: (c.entries || []).length,
            collection: c,
        }))
}

/** The TEA URL of one artifact revision, served by the TEA surface. */
export function teaArtifactUrl (apiBase: string | null | undefined, teaUuid: string, revision: number): string {
    return apiBase ? trimBase(apiBase) + '/v1.0.0/artifact/' + teaUuid + '/' + revision : ''
}

/** Rows of one collection version's entries, in document order. */
export function teaEntryRows (collection: any, apiBase: string | null | undefined): any[] {
    const entries: any[] = collection?.entries || []
    return entries.map(e => ({
        key: e.teaUuid + ':' + e.revision,
        teaUuid: e.teaUuid,
        revision: e.revision,
        origin: e.origin === 'SYNTHETIC' ? 'Generated' : 'Uploaded',
        type: e.type ?? '',
        name: e.name ?? '',
        profile: e.sbomProfileName ?? '',
        mediaType: e.mediaType ?? '',
        checksum: (e.checksums || []).map((c: any) => c.algType + ':' + c.algValue).join(', '),
        checksums: teaEntryChecksums(e),
        teaUrl: teaArtifactUrl(apiBase, e.teaUuid, e.revision),
        externalUrl: e.url ?? '',
        download: teaEntryDownloadRef(e),
    }))
}

/** An entry's checksums, one per algorithm as frozen; an entry may carry several, or none. */
export function teaEntryChecksums (entry: any): Array<{ alg: string, value: string }> {
    const checksums: any[] = Array.isArray(entry?.checksums) ? entry.checksums : []
    return checksums
        .filter(c => typeof c?.algValue === 'string' && c.algValue !== '')
        .map(c => ({ alg: String(c.algType ?? ''), value: c.algValue }))
}

/**
 * Extensions by media type (type/subtype, lowercase, no parameters). The backend's TEA file name rule
 * (io.reliza.service.tea.TeaFileNames) holds the same table; change both together.
 */
const TEA_MEDIA_TYPE_EXTENSIONS: Record<string, string> = {
    'application/vnd.cyclonedx+json': '.cdx.json',
    'application/vnd.cyclonedx+xml': '.cdx.xml',
    'application/spdx+json': '.spdx.json',
    'application/spdx+xml': '.spdx.xml',
    'application/spdx+yaml': '.spdx.yaml',
    'text/spdx': '.spdx',
    'application/vnd.in-toto+json': '.intoto.json',
    'application/json': '.json',
    'application/xml': '.xml',
    'text/xml': '.xml',
    'application/yaml': '.yaml',
    'text/yaml': '.yaml',
    'application/pdf': '.pdf',
    'text/plain': '.txt',
    'text/markdown': '.md',
    'text/html': '.html',
    'text/csv': '.csv',
    'application/zip': '.zip',
    'application/gzip': '.gz',
    'application/x-tar': '.tar',
    'application/pgp-signature': '.asc',
}

/**
 * The extension of a media type: a known type's, else .json or .xml for a +json or +xml structured
 * suffix, else none (octet-stream, unknown or absent).
 */
export function teaMediaTypeExtension (mediaType: string | null | undefined): string {
    if (typeof mediaType !== 'string' || !mediaType.trim()) return ''
    const base = mediaType.split(';')[0].trim().toLowerCase()
    const known = TEA_MEDIA_TYPE_EXTENSIONS[base]
    if (known) return known
    if (base.endsWith('+json')) return '.json'
    if (base.endsWith('+xml')) return '.xml'
    return ''
}

/**
 * The file name TEA serves an entry's bytes under (TeaFileNames.artifactFileName):
 * {@code <teaUuid>-r<revision>} and the extension of its media type, never the artifact's own name.
 */
export function teaEntryFileName (entry: any): string {
    return entry?.teaUuid + '-r' + entry?.revision + teaMediaTypeExtension(entry?.mediaType)
}

/**
 * The manual download of an entry: the artifact row at the frozen revision, the same row and version
 * TEA serves, fetched through the manual raw download and so under the caller's own artifact download
 * permission, whatever the publication's TEA visibility. Null for an entry stored outside ReARM (its
 * bytes are at its url) and, fail closed, for an entry naming no artifact uuid or integer revision.
 */
export function teaEntryDownloadRef (entry: any): ArtifactDownloadRef | null {
    if (typeof entry?.url === 'string' && entry.url !== '') return null
    return artifactDownloadRef(entry?.artifact, entry?.revision, teaEntryFileName(entry))
}

/**
 * The History text of a TEA_PUBLICATION release event: ADDED is the first publish ("v1"),
 * CHANGED a re-publish ("v1" -> "v2", or "HIDDEN" -> "PUBLISHED v3") or a cascade child handed
 * to another product ("with <product>" -> "with <product>"), REMOVED a hide. The
 * view is accepted for the signature the other helpers share; the row carries everything.
 */
export function teaPublicationHistoryText (row: any, view?: any): string {
    switch (row?.rua) {
    case 'ADDED': return 'Published on TEA' + (row.newValue ? ': ' + row.newValue : '')
    case 'CHANGED':
        if (typeof row.oldValue === 'string' && row.oldValue.startsWith('with ')) {
            return 'Published on TEA with another product: ' + row.oldValue + ' -> ' + (row.newValue ?? '')
        }
        return 'Re-published on TEA' + (row.oldValue || row.newValue
            ? ': ' + (row.oldValue ?? '') + ' -> ' + (row.newValue ?? '') : '')
    case 'REMOVED': return 'Hidden from TEA'
    default: return [row?.rua, row?.newValue].filter(Boolean).join(' ')
    }
}

/** What the error dialog says when a TEA act's answer never arrived (round 4, T-9 point 6). */
export const TEA_ACT_GATEWAY_TEXT = 'The server is still working on this act and will finish it on its own. '
    + 'Reload the release page in a minute to see the result; repeating the act is safe.'

/**
 * The error dialog's text for a failed publish, re-publish or hide. A proxy that gave up (502,
 * 503 or 504) or a fetch that failed outright carries no GraphQL error: the act may still be
 * running on the server, so the text says so and that repeating it is safe. Anything else is
 * the server's message (PUBLISH_IN_PROGRESS among them), cleaned as every other dialog cleans it.
 * Part 6's UI (TEA-13) reuses this rather than a second string.
 */
export function teaActErrorText (err: any): string {
    const status = err?.networkError?.statusCode ?? err?.networkError?.status
    if (status === 502 || status === 503 || status === 504) return TEA_ACT_GATEWAY_TEXT
    const message = String(err?.message ?? '')
    if (/status code 50[234]\b/.test(message) || /Failed to fetch/.test(message)) return TEA_ACT_GATEWAY_TEXT
    return graphqlRefusalText(err)
}
