// Release references on the release page (TPF-333, child B of TPF-308): the view model of the
// References tab and of its add form, as pure functions so that the rules are tested without
// mounting anything. No GraphQL client import here; the panel and the form send the documents.
//
// The server is the one judge of every rule: who may read or write a link, whether a range is
// valid, which releases it reaches. What is here decides only how a served answer is shown and
// what the form sends.
import constants from './constants'
import { graphqlErrorEntries, graphqlRefusalText } from './graphqlErrorText'

/** ReleaseReferenceType of the schema, in declaration order. */
export const ReferenceType = { DESCRIBES: 'DESCRIBES', DERIVED_FROM: 'DERIVED_FROM' } as const
export type ReferenceTypeName = typeof ReferenceType[keyof typeof ReferenceType]
export const REFERENCE_TYPES: ReferenceTypeName[] = Object.values(ReferenceType)

/** ReleaseReferenceTargetMode of the schema, in declaration order. */
export const TargetMode = { PIN: 'PIN', RANGE: 'RANGE' } as const
export type TargetModeName = typeof TargetMode[keyof typeof TargetMode]
export const TARGET_MODES: TargetModeName[] = Object.values(TargetMode)

/** ReleaseReferenceRangeExtent of the schema, in declaration order. */
export const RangeExtent = { BOUNDED: 'BOUNDED', STANDING: 'STANDING' } as const
export type RangeExtentName = typeof RangeExtent[keyof typeof RangeExtent]
export const RANGE_EXTENTS: RangeExtentName[] = Object.values(RangeExtent)

/** ReleaseReferenceScopeState of the schema, in declaration order. */
export const ScopeState = { RESOLVED: 'RESOLVED', PARTIAL: 'PARTIAL', SCHEME_CHANGED: 'SCHEME_CHANGED', UNREADABLE: 'UNREADABLE' } as const
export type ScopeStateName = typeof ScopeState[keyof typeof ScopeState]
export const SCOPE_STATES: ScopeStateName[] = Object.values(ScopeState)

/** ReleaseReferenceStatus of the schema, in declaration order. */
export const ReferenceStatus = { ACTIVE: 'ACTIVE', ARCHIVED: 'ARCHIVED' } as const
export type ReferenceStatusName = typeof ReferenceStatus[keyof typeof ReferenceStatus]
export const REFERENCE_STATUSES: ReferenceStatusName[] = Object.values(ReferenceStatus)

/** The value of the schema's Status (Component.status) that the target rules compare with. */
export const ComponentStatus = { ARCHIVED: 'ARCHIVED' } as const

/** Which end of a link the release on screen is. The UI's own; no schema twin. */
export const LinkSide = { SOURCE: 'SOURCE', TARGET: 'TARGET' } as const
export type LinkSideName = typeof LinkSide[keyof typeof LinkSide]
export const LINK_SIDES: LinkSideName[] = Object.values(LinkSide)

/** The identifier types that make a component a document for the server's DESCRIBES rule. */
export const DocumentIdentifierType = { SPECIFICATION: 'SPECIFICATION', COMPLIANCE_DOCUMENT: 'COMPLIANCE_DOCUMENT' } as const
export const DOCUMENT_IDENTIFIER_TYPES: string[] = Object.values(DocumentIdentifierType)

/** ComponentType values a link target can have, as the form's target kind. */
export const TargetKind = { COMPONENT: 'COMPONENT', PRODUCT: 'PRODUCT' } as const
export type TargetKindName = typeof TargetKind[keyof typeof TargetKind]

/** The refusal code the server puts on a refused rule of a link. */
export const RELEASE_REFERENCE_REFUSED = 'RELEASE_REFERENCE_REFUSED'
/** Reasons after which the form asks the panel to reload: another user changed the links in between. */
export const STALE_REASONS: string[] = ['DUPLICATE', 'REPLACES_MISMATCH']

/** Released rows shown under a range before "Show all". */
export const COLLAPSED_RELEASES = 10
/** Document identifier tags shown on a row before "+n more". */
export const IDENTIFIER_TAGS_SHOWN = 4
/** Rows per page of each of the four tables. */
export const REFERENCES_PAGE_SIZE = 50
/** The newest releases of a branch the pin picker offers. */
export const PIN_CANDIDATES_LIMIT = 500
export const RANGE_MAX_LENGTH = 1024
export const NOTE_MAX_LENGTH = 1000

export const REFERENCE_TYPE_OPTIONS = [
    { label: 'Describes', value: ReferenceType.DESCRIBES },
    { label: 'Derived from', value: ReferenceType.DERIVED_FROM }
]
export const TARGET_KIND_OPTIONS = [
    { label: 'Component', value: TargetKind.COMPONENT },
    { label: 'Product', value: TargetKind.PRODUCT }
]
export const TARGET_MODE_OPTIONS = [
    { label: 'One release', value: TargetMode.PIN },
    { label: 'A version range', value: TargetMode.RANGE }
]

export const RANGE_EXAMPLE_BOUNDED = 'vers:semver/>=1.0.0|<2.0.0'
export const RANGE_EXAMPLE_STANDING = 'vers:semver/>=1.0.0'
export const RANGE_HELP = 'A vers range over the release versions of the chosen component. '
    + '`vers:semver/>=1.0.0|<2.0.0` means from 1.0.0 up to, not including, 2.0.0. '
    + '`vers:semver/>=1.0.0` has no upper bound: it is a standing range, and every later release joins it by itself. '
    + 'Write `vers:generic/` in place of `vers:semver/` when the component is not versioned with semver. '
    + 'No spaces; constraints in ascending order, joined with `|`; no `!=`. '
    + 'The server checks the range and names the prefix it expects.'
export const STANDING_TITLE = 'No upper bound: later releases of this component join by themselves'

export const EMPTY_TEXTS = {
    describes: 'This release describes no release.',
    derivedFrom: 'This release is derived from no release.',
    derivedBy: 'No release is derived from this one.',
    describedBy: 'No document describes this release.'
}

export interface RefRelease { uuid: string, version?: string | null, lifecycle?: string | null, createdDate?: string | null }
export interface RefIdentifier { idType: string, idValue: string }
export interface RefComponent { uuid: string, name?: string | null, type?: string | null, status?: string | null, documentIdentifiers?: RefIdentifier[] | null }
export interface RefScope { state: string, tested: number, total: number, noOrder: number, releases: RefRelease[] }
export interface RefLink {
    uuid: string
    org?: string | null
    type: string
    status?: string | null
    note?: string | null
    createdDate?: string | null
    source: RefRelease
    sourceComponent: RefComponent
    targetComponent: RefComponent
    targetMode: string
    targetRelease?: RefRelease | null
    targetRange?: string | null
    rangeExtent?: string | null
    scope?: RefScope | null
}
export interface SplitReferences { describes: RefLink[], derivedFrom: RefLink[], derivedBy: RefLink[], describedBy: RefLink[] }

const asList = (x: any): RefLink[] => Array.isArray(x) ? x : []

/** The four lists of the tab from one answer; each keeps the served order (newest first). */
export function splitReferences (data: any): SplitReferences {
    const outgoing = asList(data?.outgoing)
    return {
        describes: outgoing.filter(l => l?.type === ReferenceType.DESCRIBES),
        derivedFrom: outgoing.filter(l => l?.type === ReferenceType.DERIVED_FROM),
        derivedBy: asList(data?.derivedBy),
        describedBy: asList(data?.describedBy)
    }
}

/** The server's rule for the source of a DESCRIBES link: the component carries a document identifier. */
export function isDocumentRelease (component: any): boolean {
    const ids = component?.identifiers
    return Array.isArray(ids) && ids.some((i: any) => DOCUMENT_IDENTIFIER_TYPES.includes(i?.idType))
}

export interface RangeView {
    text: string
    standing: boolean
    unreadable: boolean
    state: string | null
    tested: number
    total: number
    noOrder: number
    releases: RefRelease[]
    listedOf: { listed: number, total: number } | null
}

/** What a RANGE row shows: the range as written and what it reaches now (null for any other link). */
export function rangeView (link: RefLink): RangeView | null {
    if (!link || link.targetMode !== TargetMode.RANGE) return null
    const scope = link.scope
    const releases = Array.isArray(scope?.releases) ? scope!.releases : []
    const total = scope?.total ?? 0
    return {
        text: link.targetRange ?? '',
        standing: link.rangeExtent === RangeExtent.STANDING,
        unreadable: link.rangeExtent == null,
        state: scope?.state ?? null,
        tested: scope?.tested ?? 0,
        total,
        noOrder: scope?.noOrder ?? 0,
        releases,
        listedOf: total > releases.length ? { listed: releases.length, total } : null
    }
}

/** The releases a range row lists: the first COLLAPSED_RELEASES, or all when expanded. */
export function shownReleases<T> (releases: T[] | null | undefined, expanded: boolean): T[] {
    const list = Array.isArray(releases) ? releases : []
    return expanded ? list : list.slice(0, COLLAPSED_RELEASES)
}

export interface IdentifierTags { tags: Array<{ kind: string, label: string }>, more: number }

const labelOf = (list: Array<{ label: string, value: string }>, value: string): string =>
    list.find(o => o.value === value)?.label ?? value

/** One tag per document identifier, in served order, at most IDENTIFIER_TAGS_SHOWN and then a count of the rest. */
export function documentIdentifierTags (component: any): IdentifierTags {
    const ids: RefIdentifier[] = Array.isArray(component?.documentIdentifiers) ? component.documentIdentifiers : []
    const all = ids.map(i => ({
        kind: labelOf(constants.IdentifierTypes, i.idType),
        label: i.idType === DocumentIdentifierType.SPECIFICATION
            ? labelOf(constants.SpecificationTypes, i.idValue)
            : i.idType === DocumentIdentifierType.COMPLIANCE_DOCUMENT
                ? labelOf(constants.ComplianceDocumentTypes, i.idValue)
                : i.idValue
    }))
    return { tags: all.slice(0, IDENTIFIER_TAGS_SHOWN), more: Math.max(0, all.length - IDENTIFIER_TAGS_SHOWN) }
}

// C0 and C1 controls, DEL, and the bidirectional controls: each would hide or reorder the text around it.
const HIDDEN_CONTROLS = /[\u0000-\u001F\u007F-\u009F\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]/g

/** The value as text, with every control character replaced by a visible [U+XXXX] token. */
export function plainText (value: unknown): string {
    if (value === null || value === undefined) return ''
    return String(value).replace(HIDDEN_CONTROLS,
        c => '[U+' + c.charCodeAt(0).toString(16).toUpperCase().padStart(4, '0') + ']')
}

const CANONICAL_UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const isCanonicalUuid = (v: unknown): boolean => typeof v === 'string' && CANONICAL_UUID.test(v)

/** The named route of a release, or null when the value is not a canonical uuid. */
export function releaseRoute (uuid: unknown) {
    return isCanonicalUuid(uuid) ? { name: 'ReleaseView', params: { uuid: uuid as string } } : null
}

/** The named route of a component or product page, or null when either uuid is not canonical. */
export function componentRoute (component: any, org: unknown) {
    if (!isCanonicalUuid(component?.uuid) || !isCanonicalUuid(org)) return null
    return {
        name: component.type === TargetKind.PRODUCT ? 'ProductsOfOrg' : 'ComponentsOfOrg',
        params: { orguuid: org as string, compuuid: component.uuid as string }
    }
}

export interface ReferenceForm {
    sourceRelease: string
    type: string
    targetComponent: string | null
    mode: string
    targetRelease: string | null
    targetRange: string
    note: string
}

/** The live RANGE link of the same type to the same target component that a new range replaces, if any. */
export function replacedLink (form: Pick<ReferenceForm, 'type' | 'targetComponent' | 'mode'>, outgoing: RefLink[] | null | undefined): RefLink | null {
    if (form.type !== ReferenceType.DESCRIBES || form.mode !== TargetMode.RANGE || !form.targetComponent) return null
    const list = Array.isArray(outgoing) ? outgoing : []
    return list.find(l => l.type === form.type && l.targetMode === TargetMode.RANGE
        && (l.status == null || l.status === ReferenceStatus.ACTIVE) && l.targetComponent?.uuid === form.targetComponent) ?? null
}

/** The mode a form sends: DERIVED_FROM takes a pin only, whatever the form held. */
export const effectiveMode = (form: Pick<ReferenceForm, 'type' | 'mode'>): string =>
    form.type === ReferenceType.DERIVED_FROM ? TargetMode.PIN : form.mode

/** The ReleaseReferenceInput the form sends: exactly one of targetRelease and targetRange, the other key absent. */
export function createInput (form: ReferenceForm, outgoing: RefLink[] | null | undefined): Record<string, string> {
    const mode = effectiveMode(form)
    const input: Record<string, string> = {
        sourceRelease: form.sourceRelease,
        type: form.type,
        targetComponent: form.targetComponent as string
    }
    if (mode === TargetMode.PIN) input.targetRelease = form.targetRelease as string
    else input.targetRange = (form.targetRange ?? '').trim()
    const note = (form.note ?? '').trim()
    if (note) input.note = note
    const replaced = replacedLink({ ...form, mode }, outgoing)
    if (replaced) input.replaces = replaced.uuid
    return input
}

/** Whether the active mode has what it sends. */
export function canSubmit (form: ReferenceForm): boolean {
    if (!form.targetComponent) return false
    return effectiveMode(form) === TargetMode.PIN
        ? !!form.targetRelease
        : (form.targetRange ?? '').trim() !== ''
}

/** The components a target select offers: of this organization, not archived, and for Describes not the source's own. */
export function targetOptions (rows: any[] | null | undefined, orgUuid: string, type: string, sourceComponentUuid: string | null | undefined) {
    const list = Array.isArray(rows) ? rows : []
    return list
        .filter(c => c && c.org === orgUuid && c.status !== ComponentStatus.ARCHIVED)
        .filter(c => !(type === ReferenceType.DESCRIBES && c.uuid === sourceComponentUuid))
        .map(c => ({ label: plainText(c.name), value: c.uuid }))
}

/** The pin candidates of a branch, newest first, each "version - date". */
export function pinCandidateOptions (releases: RefRelease[] | null | undefined) {
    const list = Array.isArray(releases) ? releases.slice() : []
    list.sort((a, b) => new Date(b.createdDate ?? 0).getTime() - new Date(a.createdDate ?? 0).getTime())
    return list.map(r => ({
        label: plainText(r.version) + ' - ' + (r.createdDate ? new Date(r.createdDate).toLocaleString('en-CA') : ''),
        value: r.uuid
    }))
}

/** The text and the reason of a refused call. The browser branches on the reason only, never on the text. */
export function refusalOf (err: unknown): { text: string, reason: string | null } {
    const entry = graphqlErrorEntries(err).find((x: any) => x?.extensions?.code === RELEASE_REFERENCE_REFUSED)
    const reason = entry?.extensions?.reason
    return { text: graphqlRefusalText(err), reason: typeof reason === 'string' ? reason : null }
}

/** The replace notice of the form. */
export function replaceNotice (link: RefLink): string {
    return `This release already describes ${plainText(link.targetComponent?.name)} by the range ${plainText(link.targetRange)}. `
        + 'Saving archives that range and writes the new one in one step. '
        + 'A release the new range does not hold is then no longer described by this release.'
}

/** The lines of the archive confirmation of one row; side is which end of the link the release on screen is. */
export function archiveConfirmLines (link: RefLink, side: LinkSideName): string[] {
    if (link.targetMode !== TargetMode.RANGE) {
        return ['Archive this link?', 'It stays stored as archived and is no longer listed on either release.']
    }
    const later = link.rangeExtent === RangeExtent.STANDING ? ', later ones included' : ''
    const target = plainText(link.targetComponent?.name)
    const range = plainText(link.targetRange)
    if (side === LinkSide.SOURCE) {
        return [
            'Archive this range?',
            `It is the one link by which this release describes the releases of ${target} in ${range}${later}. Archiving it ends that for all of them.`,
            'It stays stored as archived.'
        ]
    }
    const source = plainText(link.sourceComponent?.name)
    const version = plainText(link.source?.version)
    return [
        'Archive this range for every release it covers?',
        `${source} ${version} describes ${target} by the range ${range}: every release of ${target} in it${later}.`,
        'Archiving it removes the document from all of them, not only from this release. To change which releases it covers, use Change range on the document\'s release.',
        'It stays stored as archived.'
    ]
}

/** The scope lines of a range row, in the order they are shown. */
export function scopeLines (view: RangeView): { count: string, listed: string | null, state: string | null, noOrder: string | null } {
    let state: string | null = null
    if (view.state === ScopeState.PARTIAL) {
        state = `This component has more releases than are tested: only its newest ${view.tested} were. Older releases may be in scope too.`
    } else if (view.state === ScopeState.SCHEME_CHANGED) {
        state = 'Written for another version scheme than the component has now; it reaches no release. Replace the range.'
    } else if (view.state === ScopeState.UNREADABLE) {
        state = 'This range can no longer be read; it reaches no release.'
    }
    return {
        count: `${view.total} of ${view.tested} releases`,
        listed: view.listedOf ? `The newest ${view.listedOf.listed} of ${view.listedOf.total} are listed.` : null,
        state,
        noOrder: view.noOrder > 0
            ? `${view.noOrder} release(s) of this component have a version without an order; a range never reaches them. Pin them if they belong.`
            : null
    }
}

/** The page a table keeps after its rows changed: the same page, or the last one; 1 for anything else. */
export function clampPage (page: unknown, rowCount: number, pageSize: number): number {
    if (typeof page !== 'number' || !Number.isInteger(page) || page < 1) return 1
    const last = Math.max(1, Math.ceil(Math.max(0, rowCount) / pageSize))
    return Math.min(page, last)
}
