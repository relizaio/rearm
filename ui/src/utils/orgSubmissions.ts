// FDAW-24 3.5: the rows of the organization's Submissions page, from submissionsOfOrg's answer. Pure, so the spec
// pins the texts. Every text is data for an interpolation; no row text holds a uuid.

import { packageKindLabel } from './packageSettings'
import {
    DRAFT_STATE_LABELS, labelOf, packagePageRoute, submissionDateText, submissionDayText, submissionStateText,
    submissionVersionStateOf,
} from './submissions'

/** The page size of the organization's list, and of each request. */
export const ORG_SUBMISSIONS_PAGE_SIZE = 50
/** The page on CE, where no request is sent. */
export const ORG_SUBMISSIONS_PRO_ONLY = 'Regulatory submissions are a ReARM Pro feature'
/** The empty page. */
export const ORG_SUBMISSIONS_EMPTY = 'No package on a release you can read'

export interface OrgSubmissionRowView {
    key: string
    release: string
    releaseText: string
    releaseLink: ReturnType<typeof packagePageRoute>
    component: string
    productText: string
    productLink: { name: string, params: Record<string, string> } | null
    packageText: string
    versionText: string
    stateText: string
    sentText: string
    fdaNumber: string
    lastActivityText: string
}

/** The product's own page: ProductsOfOrg for a product, ComponentsOfOrg otherwise. */
function productRoute (org: string | null | undefined, component: string | null | undefined, componentType: string | null | undefined) {
    if (!org || !component) return null
    return { name: componentType === 'PRODUCT' ? 'ProductsOfOrg' : 'ComponentsOfOrg', params: { orguuid: org, compuuid: component } }
}

/** The discarded draft's state text: who discarded it and why, when the act says so. */
function discardedText (discarded: any): string {
    const acts: any[] = discarded?.acts ?? []
    const act = [...acts].reverse().find((a: any) => a?.kind === 'DISCARD_DRAFT') ?? null
    let text = 'Draft discarded'
    if (act?.actorName) text += ' by ' + act.actorName
    const reason = typeof act?.reasonText === 'string' ? act.reasonText : ''
    if (reason.trim()) text += ': ' + reason
    return text
}

// FDAW-317 D-3: the word after the version of an FDA number kept from a version no longer on file with FDA
const ENDED_VERSION_WORDS: Record<string, string> = { WITHDRAWN: 'withdrawn', SUPERSEDED: 'superseded' }

/**
 * FDAW-317: the versionStates entry the head's Sent day and FDA number belong to: the current Sent version's, else
 * the highest entry with a sent day (a withdrawn or superseded version keeps its sent day), else null.
 */
function sentEntryOf (head: any): any {
    const m = head?.currentSentVersion
    if (Number.isInteger(m)) return submissionVersionStateOf(head, m) ?? { version: m }
    let k: any = null
    for (const e of head?.versionStates ?? []) {
        if (Number.isInteger(e?.version) && submissionDayText(e?.sentDate) && (k == null || e.version > k.version)) k = e
    }
    return k
}

/**
 * One view row per served row (3.5's table): a head row shows its latest version and state (with the open draft of
 * the next version when there is one), a draft-only row its planned version and the draft's state, a discarded row
 * `Draft discarded` with who and why. The Sent day is the current Sent version's; the Sent day and the FDA number name their version, `(v<k>)`, when it is earlier than the one the row shows, and an FDA number kept from a withdrawn or superseded version says so, `(v<k>, withdrawn)` (FDAW-317).
 */
export function orgSubmissionRows (rows: any[] | null | undefined, org?: string | null): OrgSubmissionRowView[] {
    return (rows ?? []).map((r: any, i: number) => {
        const head = r?.head ?? null
        const draft = r?.draft ?? null
        const discarded = r?.discarded ?? null
        let versionText = ''
        let stateText = ''
        let linkVersion: number | null = null
        if (head) {
            versionText = 'v' + head.latestVersion
            linkVersion = Number.isInteger(head.latestVersion) ? head.latestVersion : null
            stateText = submissionStateText(head) + (draft ? ' · Draft of v' + draft.plannedVersion + ' open' : '')
        } else if (draft) {
            versionText = 'v' + draft.plannedVersion + ' (draft)'
            stateText = labelOf(DRAFT_STATE_LABELS, draft.state)
        } else if (discarded) {
            stateText = discardedText(discarded)
        }
        const m = head && Number.isInteger(head.currentSentVersion) ? head.currentSentVersion : null
        const k = head ? sentEntryOf(head) : null
        const earlier = k != null && k.version !== head.latestVersion
        const day = m != null ? submissionDayText(k?.sentDate) : ''
        const sentText = m == null ? '' : !earlier ? day : day ? day + ' (v' + m + ')' : 'v' + m
        const word = earlier ? ENDED_VERSION_WORDS[k.state] : undefined
        const fdaNumber = head?.fdaNumber ? head.fdaNumber + (earlier ? ' (v' + k.version + (word ? ', ' + word : '') + ')' : '') : ''
        return {
            key: (r?.release ?? '') + ':' + (r?.kind ?? '') + ':' + (discarded?.draft ?? 'package') + ':' + i,
            release: r?.release ?? '',
            releaseText: r?.releaseVersion || 'Release',
            releaseLink: packagePageRoute(r?.release ?? '', r?.kind ?? null, linkVersion),
            component: r?.component ?? '',
            productText: r?.componentName || 'Component',
            productLink: productRoute(org, r?.component, r?.componentType),
            packageText: r?.kind ? packageKindLabel(r.kind) : 'Package',
            versionText,
            stateText,
            sentText: sentText,
            fdaNumber: fdaNumber,
            lastActivityText: submissionDateText(r?.lastActivity),
        }
    })
}
