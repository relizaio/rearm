/**
 * The rows of the match tooltip of a planned product on the instance view. The header shows the
 * verdict the server stored for the plan (matched release, not matching since); the rows compare,
 * per component, what is deployed in the plan's namespace with the parts of the target release, so
 * an operator can see what does not match. Everything that decides (texts, rows, marks, labels,
 * notes, names, the extra line) is here; the view only draws the result.
 *
 * What the server does, as the rows mirror it:
 * - a REQUIRED entry asks for exactly the target's part, or nothing on both sides;
 * - a TRANSIENT entry may be absent on the instance, and a deployed one must be the target's part;
 * - JOB and IGNORED entries are never counted by the match;
 * - a part of the target whose component is not on the dependency list is required (NOT_LISTED).
 *
 * Under a Matching header the rows are judged on the matched release's part of each component when
 * it is deployed in the namespace; every other release of that component in the namespace is a note,
 * never a mark, because the server matched a group of deployed releases that does not hold it.
 */

export enum MatchRowKind {
    REQUIRED = 'REQUIRED',
    TRANSIENT = 'TRANSIENT',
    JOB = 'JOB',
    IGNORED = 'IGNORED',
    NOT_LISTED = 'NOT_LISTED'
}

export enum MatchRowMark {
    TICK = 'TICK',
    CROSS = 'CROSS',
    WAITING = 'WAITING',
    NONE = 'NONE'
}

export const MATCHING_TEXT = 'Matching'
export const NOT_MATCHING_TEXT = 'Not matching'
export const NOT_MATCHING_SINCE_PREFIX = 'Not matching since '
export const EMPTY_LIST_TEXT = '(feature set has no dependencies)'
export const NO_VERSION = '—'
export const NOT_LISTED_LABEL = 'NOT LISTED'

/** The extra line under Not matching when no row has a cross. */
export const ROWS_DO_NOT_SHOW_CAUSE_TEXT = 'The rows do not show the cause: the server\'s verdict also depends on the parts of the newest release of this feature set.'
/** The extra line under Matching on another release than the target when no row has a cross. */
export const MATCHED_ANOTHER_RELEASE_TEXT = 'The server matched another release than the target: it keeps the newest release that fits, and no row shows a part that rules the target out.'

export const NOTE_REQUIRED_NOT_LISTED = 'required: not on the dependency list'
export const NOTE_IGNORED = 'ignored: not compared'
export const NOTE_RELEASES_DEPLOYED_SUFFIX = ' releases deployed'
export const NOTE_NOT_IN_TARGET_NOT_DEPLOYED = 'not in the target, not deployed'
export const NOTE_NOT_IN_TARGET = 'not in the target'
export const NOTE_IN_MATCHED_RELEASE_PREFIX = 'in the matched release: '
export const NOTE_NOT_IN_MATCHED_RELEASE = 'not in the matched release'
export const NOTE_OTHER_RELEASES_PREFIX = 'other releases in the namespace: '
export const NOTE_TRANSIENT_CROSS = 'if deployed, it must be the release of the target'
export const NOTE_JOB_WAITING = 'drift OK — schedule-driven, awaiting next run'

export interface MatchTooltipInput {
    matchedRelease?: string | null
    /** uuid of the plan's target release */
    targetRelease?: string | null
    notMatchingSince?: string | null
    namespace?: string | null
    /** featureSetDetails.dependencies: { uuid, status, componentDetails: { name } } */
    dependencies?: any[] | null
    /** targetReleaseDetails.parentReleases: { releaseDetails: { uuid, version, componentDetails: { uuid, name } } } */
    targetParts?: any[] | null
    /** matchedReleaseDetails.parentReleases, the same shape; not an array when the matched release did not resolve */
    matchedParts?: any[] | null
    /** the instance's deployed releases: { namespace, releaseDetails: { uuid, version, componentDetails: { uuid, name } } } */
    deployed?: any[] | null
}

export interface MatchTooltipRow {
    componentUuid: string
    name: string
    kind: MatchRowKind
    mark: MatchRowMark
    /** text of the pill, '' for none */
    label: string
    /** true for IGNORED only */
    greyed: boolean
    actual: string
    target: string
    /** '' or ' (...)' */
    note: string
}

export interface MatchTooltipView {
    matching: boolean
    headerText: string
    emptyListText: string | null
    rows: MatchTooltipRow[]
    extraLine: string | null
}

interface PartRelease {
    uuid: string
    version: string
    componentUuid: string
    componentName: string
}

function text (value: unknown): string {
    return typeof value === 'string' ? value : ''
}

function asRelease (details: any): PartRelease | null {
    const componentUuid = text(details?.componentDetails?.uuid)
    if (!details || !componentUuid) return null
    return {
        uuid: text(details.uuid),
        version: text(details.version),
        componentUuid,
        componentName: text(details.componentDetails?.name)
    }
}

/** The part of each component of a release, the last part winning; the components in the order of the parts. */
function partsByComponent (parts: any[] | null | undefined): { byComponent: Map<string, PartRelease>, order: string[] } {
    const byComponent = new Map<string, PartRelease>()
    const order: string[] = []
    for (const part of Array.isArray(parts) ? parts : []) {
        const release = asRelease(part?.releaseDetails)
        if (!release) continue
        if (!byComponent.has(release.componentUuid)) order.push(release.componentUuid)
        byComponent.set(release.componentUuid, release)
    }
    return { byComponent, order }
}

/** The distinct deployed releases of each component in the namespace, by release uuid, in the order of the rows. */
function deployedByComponent (deployed: any[] | null | undefined, namespace: string | null | undefined): Map<string, PartRelease[]> {
    const byComponent = new Map<string, PartRelease[]>()
    for (const row of Array.isArray(deployed) ? deployed : []) {
        if (row?.namespace !== namespace) continue
        const release = asRelease(row.releaseDetails)
        if (!release) continue
        const list = byComponent.get(release.componentUuid) || []
        if (!list.some((r) => r.uuid === release.uuid)) list.push(release)
        byComponent.set(release.componentUuid, list)
    }
    return byComponent
}

function kindOf (status: unknown): MatchRowKind {
    switch (status) {
    case MatchRowKind.TRANSIENT: return MatchRowKind.TRANSIENT
    case MatchRowKind.JOB: return MatchRowKind.JOB
    case MatchRowKind.IGNORED: return MatchRowKind.IGNORED
    default: return MatchRowKind.REQUIRED
    }
}

function versions (releases: PartRelease[]): string {
    return releases.length ? releases.map((r) => r.version).join(', ') : NO_VERSION
}

function firstName (...names: string[]): string {
    return names.find((n) => n.length > 0) || ''
}

interface Judgement {
    /** the matched parts are known: the rows are judged on J, else on the whole of D */
    matchedKnown: boolean
    /** Matching on another release than the target, with the matched parts known */
    onAnotherRelease: boolean
}

function buildRow (componentUuid: string, kind: MatchRowKind, label: string, entryName: string,
    t: PartRelease | undefined, m: PartRelease | undefined, d: PartRelease[], how: Judgement): MatchTooltipRow {
    const notes: string[] = []
    let mark: MatchRowMark
    let actual: string
    const judgedOnJ = kind === MatchRowKind.REQUIRED || kind === MatchRowKind.TRANSIENT || kind === MatchRowKind.NOT_LISTED
    // J, the judged release: M when it is deployed in the namespace; JOB and IGNORED rows judge nothing on J
    const j = judgedOnJ && how.matchedKnown && m ? d.find((r) => r.uuid === m.uuid) : undefined
    const others = d.filter((r) => r !== j)
    const sameOnD = !!t && d.length === 1 && d[0].uuid === t.uuid

    if (kind === MatchRowKind.NOT_LISTED) notes.push(NOTE_REQUIRED_NOT_LISTED)
    if (kind === MatchRowKind.IGNORED) notes.push(NOTE_IGNORED)

    if (kind === MatchRowKind.IGNORED) {
        mark = MatchRowMark.NONE
        actual = versions(d)
    } else if (kind === MatchRowKind.JOB) {
        // the server counts a JOB entry in no group: judged on the whole namespace in every state
        if (sameOnD) mark = MatchRowMark.TICK
        else if (!t && d.length === 0) mark = MatchRowMark.NONE
        else mark = MatchRowMark.WAITING
        actual = versions(d)
        if (d.length >= 2) notes.push(d.length + NOTE_RELEASES_DEPLOYED_SUFFIX)
    } else {
        const judged = how.matchedKnown ? (j ? [j] : []) : d
        const same = !!t && judged.length === 1 && judged[0].uuid === t.uuid
        if (same) mark = MatchRowMark.TICK
        else if (kind === MatchRowKind.TRANSIENT && t && judged.length === 0) mark = MatchRowMark.TICK
        else if (kind !== MatchRowKind.NOT_LISTED && !t && judged.length === 0) mark = MatchRowMark.NONE
        else mark = MatchRowMark.CROSS
        actual = versions(judged)
        if (!how.matchedKnown && d.length >= 2) notes.push(d.length + NOTE_RELEASES_DEPLOYED_SUFFIX)
    }

    if (mark === MatchRowMark.NONE && kind !== MatchRowKind.IGNORED && kind !== MatchRowKind.NOT_LISTED && d.length === 0) {
        notes.push(NOTE_NOT_IN_TARGET_NOT_DEPLOYED)
    }
    if (how.matchedKnown && (kind === MatchRowKind.REQUIRED || kind === MatchRowKind.TRANSIENT) && !t && !j && d.length > 0) {
        notes.push(NOTE_NOT_IN_TARGET)
    }
    if (how.onAnotherRelease) {
        if (m && (!t || m.uuid !== t.uuid) && !j) {
            notes.push(NOTE_IN_MATCHED_RELEASE_PREFIX + m.version)
        }
        if (t && !m) notes.push(NOTE_NOT_IN_MATCHED_RELEASE)
    }
    if (how.matchedKnown && judgedOnJ && others.length > 0) {
        notes.push(NOTE_OTHER_RELEASES_PREFIX + others.map((r) => r.version).join(', '))
    }
    if (kind === MatchRowKind.TRANSIENT && mark === MatchRowMark.CROSS) notes.push(NOTE_TRANSIENT_CROSS)
    if (kind === MatchRowKind.JOB && mark === MatchRowMark.WAITING) notes.push(NOTE_JOB_WAITING)

    const name = firstName(entryName, t?.componentName || '', how.matchedKnown ? (m?.componentName || '') : '',
        d[0]?.componentName || '', componentUuid)
    return {
        componentUuid,
        name,
        kind,
        mark,
        label,
        greyed: kind === MatchRowKind.IGNORED,
        actual,
        target: t ? t.version : NO_VERSION,
        note: notes.length ? ` (${notes.join('; ')})` : ''
    }
}

/** The view of the match tooltip of one planned product: header, rows in drawing order and the extra line. */
export function matchTooltipView (input: MatchTooltipInput): MatchTooltipView {
    const matchedRelease = text(input.matchedRelease)
    const targetRelease = text(input.targetRelease)
    const notMatchingSince = text(input.notMatchingSince)
    const matching = !!matchedRelease && !notMatchingSince
    const headerText = matching
        ? MATCHING_TEXT
        : notMatchingSince
            ? NOT_MATCHING_SINCE_PREFIX + (new Date(notMatchingSince)).toLocaleString('en-CA')
            : NOT_MATCHING_TEXT

    const targetMatched = matching && !!targetRelease && matchedRelease === targetRelease
    const matchingOnAnother = matching && !targetMatched
    const matchedPartsGiven = Array.isArray(input.matchedParts)
    const how: Judgement = {
        matchedKnown: targetMatched || (matchingOnAnother && matchedPartsGiven),
        onAnotherRelease: matchingOnAnother && matchedPartsGiven
    }

    const target = partsByComponent(input.targetParts)
    const matched = targetMatched ? target : partsByComponent(how.matchedKnown ? input.matchedParts : [])
    const deployed = deployedByComponent(input.deployed, input.namespace)
    const deps = Array.isArray(input.dependencies) ? input.dependencies : []
    const listed = new Set(deps.map((dep: any) => text(dep?.uuid)))

    const row = (componentUuid: string, kind: MatchRowKind, label: string, entryName: string) => buildRow(componentUuid, kind, label,
        entryName, target.byComponent.get(componentUuid), matched.byComponent.get(componentUuid),
        deployed.get(componentUuid) || [], how)

    const rows: MatchTooltipRow[] = []
    const ignored: MatchTooltipRow[] = []
    for (const dep of deps) {
        const componentUuid = text(dep?.uuid)
        const kind = kindOf(dep?.status)
        const status = text(dep?.status)
        const label = kind === MatchRowKind.REQUIRED ? (status && status !== MatchRowKind.REQUIRED ? status : '') : kind
        const built = row(componentUuid, kind, label, text(dep?.componentDetails?.name))
        if (kind === MatchRowKind.IGNORED) ignored.push(built)
        else rows.push(built)
    }
    for (const componentUuid of target.order) {
        if (!listed.has(componentUuid)) rows.push(row(componentUuid, MatchRowKind.NOT_LISTED, NOT_LISTED_LABEL, ''))
    }
    if (how.onAnotherRelease) {
        for (const componentUuid of matched.order) {
            if (!listed.has(componentUuid) && !target.byComponent.has(componentUuid)) {
                rows.push(row(componentUuid, MatchRowKind.NOT_LISTED, NOT_LISTED_LABEL, ''))
            }
        }
    }
    rows.push(...ignored)

    const anyCross = rows.some((r) => r.mark === MatchRowMark.CROSS)
    let extraLine: string | null = null
    if (!matching && !anyCross) extraLine = ROWS_DO_NOT_SHOW_CAUSE_TEXT
    else if (how.onAnotherRelease && !!targetRelease && !anyCross) extraLine = MATCHED_ANOTHER_RELEASE_TEXT

    return {
        matching,
        headerText,
        emptyListText: deps.length === 0 ? EMPTY_LIST_TEXT : null,
        rows,
        extraLine
    }
}
