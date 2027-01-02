import gql from 'graphql-tag'
import { componentsText, formatInstant, notScannedCountText } from './artifactScanStatus'
import { isSchemaDriftError } from './graphqlDriftFallback'

// Components that Dependency-Track is not sent, or is sent without a part of their data: how many, which ones and why. What
// the texts say has to hold with an internal and with an external Dependency-Track.

/** DependencyTrackMetrics.componentsNotScanned of an artifact, a release or a product; null when there is none. */
export interface ComponentsNotScanned {
    /** null on a release */
    at?: string | null
    /** components that were not sent */
    notScanned: number
    /** components that were sent without one of their CPEs or without their license as stated */
    partlyLookedUp: number
}

export type NotSentPart = 'PACKAGE' | 'CPE' | 'LICENSE'
/** Why it is not sent. A newer backend can have more reasons: the texts have a default for them. */
export type NotScannedReason = 'RUN_NOT_COMPLETED' | 'SBOM_REFUSED' | 'RULES_NOT_EVALUATED' | 'CPE_WITHOUT_PRODUCT'
    | 'LICENSE_EXPRESSION_LIMIT' | 'LICENSE_TOO_LARGE'

export interface ComponentNotScanned {
    /** the package URL or CPE the component is known by */
    purl: string
    part: NotSentPart | string
    /** the CPE that is not sent; null for the other parts */
    cpe: string | null
    reason: NotScannedReason | string
    /** null when no run was needed to know it; nothing tries such an entry again */
    since: string | null
    /** when findings were last read that take it into account; null when there was no such read or it is not known */
    lastRead: string | null
    /** true: lastRead is from before the organization changed its Dependency-Track, and its date is not reliable */
    readFromFormerTarget: boolean
    serverVersion: string | null
    /** since when it is sent again; it counts as not scanned until a run with it completes */
    triedAgainSince: string | null
}

/** What artifactScanStatus says about them; nothing from a backend that does not know it. */
export interface ComponentsNotScannedOfStatus {
    componentsNotScannedCount?: number | null
    componentsPartlyLookedUpCount?: number | null
    componentsNotScannedTruncated?: boolean | null
    componentsNotScanned?: ComponentNotScanned[] | null
}

function partlyText (n: number): string {
    return `${componentsText(n)} ${n === 1 ? 'was' : 'were'} looked up without part of ${n === 1 ? 'its' : 'their'} data.`
}

/** What a pill says about them; '' without any. */
export function notScannedTitle (counts: ComponentsNotScanned | null | undefined): string {
    if (!counts) return ''
    const { notScanned, partlyLookedUp } = counts
    return [
        ...(notScanned ? [`${componentsText(notScanned)} of this SBOM ${notScanned === 1 ? 'is' : 'are'} not sent to Dependency-Track, `
            + `so findings of ${notScanned === 1 ? 'it' : 'them'} can be missing.`] : []),
        ...(partlyLookedUp ? [partlyText(partlyLookedUp)] : []),
        ...(notScanned || partlyLookedUp ? ['The scan status lists them.'] : [])
    ].join(' ')
}

export interface ReleaseNotScannedNote { label: string, title: string }

/** The note beside the counts of a release or product, whose scan is complete without these components; null without any. */
export function releaseNotScannedNote (release: any): ReleaseNotScannedNote | null {
    const counts: ComponentsNotScanned | null | undefined = release?.metrics?.componentsNotScanned
    if (!counts?.notScanned) return null
    const product = release.componentDetails?.type === 'PRODUCT'
    return {
        label: notScannedCountText(counts.notScanned),
        title: `Components that are not sent to Dependency-Track, added up over ${product ? 'the releases of this product' : 'the SBOMs of this release'}. `
            + 'Findings of them can be missing in these numbers. The scan status of each SBOM lists them.'
            + (counts.partlyLookedUp ? ` ${partlyText(counts.partlyLookedUp)}` : '')
    }
}

const REASON_TEXT: Record<NotScannedReason, (server: string) => string> = {
    RUN_NOT_COMPLETED: server => `${server} did not finish processing an SBOM with it, and finished one without it.`,
    SBOM_REFUSED: server => `${server} refused an SBOM with it, and took one without it.`,
    RULES_NOT_EVALUATED: server => `${server} could not evaluate the package rules with it.`,
    CPE_WITHOUT_PRODUCT: () => 'The CPE names no product.',
    LICENSE_EXPRESSION_LIMIT: () => 'The license expression is longer, or nested deeper, than what ReARM sends.',
    LICENSE_TOO_LARGE: () => 'The licenses take more room than what ReARM sends for one component.'
}

function reasonText (e: ComponentNotScanned): string {
    return REASON_TEXT[e.reason as NotScannedReason]?.(e.serverVersion ? `Dependency-Track ${e.serverVersion}` : 'Dependency-Track')
        ?? `This page does not describe the reason (${e.reason}).`
}

/** What is not sent, for a component that is sent without a part of its data. */
function partText (e: ComponentNotScanned): string {
    switch (e.part) {
    // a component without a package URL is known by its CPE
    case 'CPE': return e.cpe === e.purl ? 'This CPE is not sent.' : e.cpe ? `CPE not sent: ${e.cpe}` : 'A CPE of it is not sent.'
    case 'LICENSE': return 'Its license is not sent as the SBOM states it.'
    default: return `A part of it is not sent (${e.part}).`
    }
}

function lastReadText (e: ComponentNotScanned): string {
    const whole = e.part === 'PACKAGE'
    if (e.readFromFormerTarget) {
        return whole ? 'Its findings are from before the organization changed its Dependency-Track and are not updated since.'
            : 'Last looked up with it before the organization changed its Dependency-Track.'
    }
    const read = formatInstant(e.lastRead)
    if (read) return whole ? `Findings as of ${read}, not updated since.` : `Last looked up with it on ${read}.`
    return whole ? 'No scan of it is known. If findings of it are shown, they are not updated.' : 'No scan with it is known.'
}

export interface NotScannedRow {
    key: number
    component: string
    /** what is not sent; '' when it is the component itself */
    what: string
    reason: string
    /** since when, the last read, and whether it is tried again at present */
    dates: string
}

function rowOf (e: ComponentNotScanned, key: number): NotScannedRow {
    const since = formatInstant(e.since)
    const again = formatInstant(e.triedAgainSince)
    return {
        key,
        component: e.purl,
        what: e.part === 'PACKAGE' ? '' : partText(e),
        reason: reasonText(e),
        dates: [
            ...(since ? [`Not sent since ${since}.`] : []),
            lastReadText(e),
            ...(again ? [`Sent again since ${again}; until a scan with it is complete it stays in this list.`] : [])
        ].join(' ')
    }
}

export interface NotScannedList {
    id: 'not-scanned' | 'partly-looked-up'
    title: string
    /** what it means for the findings */
    intro: string[]
    rows: NotScannedRow[]
    /** what ends it */
    outro: string[]
    /** for a list that is cut off */
    cutOff: string | null
}

/** When these entries are tried again. An entry without a date never is; a list that is cut off can have both kinds. */
function triedAgain (entries: ComponentNotScanned[], cut: boolean): string[] {
    if (!entries.length) return []
    const dated = cut || entries.some(e => e.since)
    const undated = cut || entries.some(e => !e.since)
    return [
        ...(dated ? [`ReARM tries ${undated ? 'each entry with a date' : 'each of these'} one more time by itself, on a later day. After that `
            + `${undated ? 'it is' : 'they are'} tried again only after an update of Dependency-Track, a move to another one, a change of the license `
            + 'policy or the package rules of an internal Dependency-Track, or when an administrator of the organization uses Synchronize.'] : []),
        ...(undated ? ['An entry without a date is not tried again.'] : [])
    ]
}
const CORRECTED_SBOM = 'For an SBOM an entry ends when a new version of the SBOM no longer has the component, or has it under a '
    + 'corrected package URL or CPE.'

function partlyIntro (entries: ComponentNotScanned[], countAlone: boolean): string[] {
    const some = (test: (e: ComponentNotScanned) => boolean) => countAlone || entries.some(test)
    return [
        'These components are sent to Dependency-Track, but not with everything the SBOM says about them.',
        ...(some(e => e.part === 'CPE') ? ['What only a CPE that is not sent would find is missing.'] : []),
        // a CPE that names no product was never part of what is expected, so findings are removed as usual
        ...(entries.some(e => e.part === 'CPE' && e.since) ? ['While a CPE with a date is not sent, vulnerabilities of its component are added and none is removed.'] : []),
        ...(some(e => e.part === 'LICENSE') ? ['License policies of Dependency-Track see a license that is not sent only as a text, or not at all.'] : [])
    ]
}

function partlyOutro (entries: ComponentNotScanned[], cut: boolean): string[] {
    return [
        ...triedAgain(entries, cut),
        ...(entries.some(e => e.part === 'CPE') ? ['A corrected SBOM does not end an entry about a CPE: ReARM keeps the CPEs it knows for a component.'] : [])
    ]
}

/** The two lists of an SBOM, each only when its count is not 0. */
export function notScannedLists (status: ComponentsNotScannedOfStatus): NotScannedList[] {
    const entries = status.componentsNotScanned ?? []
    const whole = entries.filter(e => e.part === 'PACKAGE')
    const parts = entries.filter(e => e.part !== 'PACKAGE')
    const cut = !!status.componentsNotScannedTruncated
    const notScanned = status.componentsNotScannedCount ?? 0
    const partly = status.componentsPartlyLookedUpCount ?? 0
    const lists: NotScannedList[] = []
    if (notScanned) {
        lists.push({
            id: 'not-scanned',
            title: `Components not scanned by Dependency-Track: ${notScanned}`,
            intro: ['These components are not sent to Dependency-Track, so their vulnerabilities and policy violations can be missing.'],
            rows: whole.map(rowOf),
            outro: [...triedAgain(whole, cut && whole.length < notScanned), CORRECTED_SBOM],
            cutOff: cut && whole.length < notScanned ? `Showing ${whole.length} of ${notScanned}.` : null
        })
    }
    if (partly) {
        lists.push({
            id: 'partly-looked-up',
            title: `Components looked up without part of their data: ${partly}`,
            intro: partlyIntro(parts, !parts.length),
            rows: parts.map(rowOf),
            outro: partlyOutro(parts, cut),
            // a component can have several entries, so the number of entries says nothing about what is left out
            cutOff: !cut ? null : parts.length ? 'This list is not complete.' : 'They are not listed, because the list above is long.'
        })
    }
    return lists
}

/** How many components of an organization its Dependency-Track is not sent, or not in full. */
export interface OrgComponentsNotScanned {
    notScanned: number
    partlyLookedUp: number
    /** null when there is none */
    oldest: string | null
}

export const ORG_COMPONENTS_NOT_SCANNED_QUERY = gql`
    query dependencyTrackComponentsNotScanned($org: ID!) {
        dependencyTrackComponentsNotScanned(org: $org) { notScanned partlyLookedUp oldest }
    }`

/** The numbers of the organization; undefined from a backend that does not have them. */
export async function loadOrgComponentsNotScanned (client: { query: Function }, org: string): Promise<OrgComponentsNotScanned | undefined> {
    try {
        const resp = await client.query({ query: ORG_COMPONENTS_NOT_SCANNED_QUERY, variables: { org }, fetchPolicy: 'no-cache' })
        return resp.data.dependencyTrackComponentsNotScanned
    } catch (err) {
        if (isSchemaDriftError(err)) return undefined
        throw err
    }
}

export const ORG_NOT_SCANNED_LOAD_ERROR = 'It could not be read how many components Dependency-Track is not sent.'

/** The numbers in words, for the administrators of the organization; '' when there is nothing to say. */
export function orgNotScannedText (counts: OrgComponentsNotScanned | undefined): string {
    if (!counts) return ''
    const { notScanned, partlyLookedUp } = counts
    if (!notScanned && !partlyLookedUp) return ''
    const oldest = formatInstant(counts.oldest)
    return [
        ...(notScanned ? [`${componentsText(notScanned)} of this organization ${notScanned === 1 ? 'is' : 'are'} not scanned by Dependency-Track.`] : []),
        ...(partlyLookedUp ? [`${componentsText(partlyLookedUp)}${notScanned ? '' : ' of this organization'} `
            + `${partlyLookedUp === 1 ? 'is looked up without part of its' : 'are looked up without part of their'} data.`] : []),
        ...(oldest ? [`The first of them since ${oldest}.`] : []),
        'The scan status of an SBOM names its own. "Synchronize D-Track Projects" tries them again. CPEs that name no product and '
            + 'licenses above the limits are not counted here.'
    ].join(' ')
}
