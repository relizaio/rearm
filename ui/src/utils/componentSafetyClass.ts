import { isSchemaDriftError, type DriftFallbackClient } from './graphqlDriftFallback'
import { documentInstantText } from './fdaLabels'
import { ALSO_CANNOT_BE_RANKED_TEXT, CANNOT_BE_RANKED_TEXT, CUSTOM_SCHEME_PREFIX, UNRANKED_SCHEME_TEXT } from './safetyContextView'
import { COMPONENT_SAFETY_CLASSES } from '../graphql/componentSafetyClass'

/**
 * The manufacturer-assigned safety class of a component or product: the settings pane's texts and
 * the advisory comparison on a release's Safety tab. The comparison draws no conclusion: it puts the
 * manufacturer's class and the most stringent accepted supplier level of each scheme side by side, one
 * row per scheme.
 */

export const PANE_TITLE = 'Safety class (manufacturer-assigned)'
export const PANE_HELP = 'The class you assign to this item under its safety standard. Every declaration is kept; the latest one per scheme is current.'
export const PANE_EMPTY = 'No safety class declared yet.'
export const HISTORY_TOGGLE = 'Show earlier declarations'
export const DECLARE_BUTTON = 'Declare safety class'
export const DECLARED_NOTICE = 'Safety class declared'
export const UNKNOWN_USER = 'unknown user'
export const DATE_UNKNOWN = 'date unknown'

export const LIVE_CLASS_TEXT = 'The current class of the component or product this release belongs to, read now: it was not recorded with this release. An FDA premarket package keeps the class current when it was built, in its internal/ folder.'
export const COMPARISON_NOTE = 'Shown side by side only: ReARM draws no conclusion from these values, and levels of different schemes are not comparable. Supplier levels still pending review are not counted.'

/** The comparison table's column titles, the line under it and its rules button. */
export const CLASS_COLUMN_SCHEME = 'Scheme'
export const CLASS_COLUMN_YOURS = 'Your class'
export const CLASS_COLUMN_PARTS = 'Parts declare (most stringent)'
export const GAP_LINE = 'ReARM shows the gap; your risk file decides.'
export const COMPARISON_BUTTON = 'About this comparison'

/** The comparison's cell texts. */
export const CLASS_NONE = 'none declared'
export const PARTS_NONE = 'none accepted; pending levels are not counted'
export const PARTS_INCOMPLETE_SUFFIX = ' (incomplete: may be higher)'
export const PARTS_NOT_LOADED = 'not loaded'
export const PARTS_CARRIED_SUFFIX = ', carried from a previous package version'
export const PARTS_CANNOT_BE_RANKED = CANNOT_BE_RANKED_TEXT
export const PARTS_ALSO_CANNOT_BE_RANKED = ALSO_CANNOT_BE_RANKED_TEXT
export const PARTS_OWN_ENTRY_SUFFIX = '; for this release itself, not a part'

/** The schemes a class can be declared in, as the select offers them (label, enum value). */
export const SCHEME_OPTIONS: { label: string, value: string }[] = [
    { label: 'IEC 62304', value: 'IEC_62304' },
    { label: 'IEC 61508', value: 'IEC_61508' },
    { label: 'ISO 26262', value: 'ISO_26262' }
]

const LEVELS: Record<string, string[]> = {
    IEC_62304: ['Class A', 'Class B', 'Class C'],
    IEC_61508: ['SIL 1', 'SIL 2', 'SIL 3', 'SIL 4'],
    ISO_26262: ['QM', 'ASIL A', 'ASIL B', 'ASIL C', 'ASIL D']
}

/** IEC 62304 is preselected for a medical device (any deviceClass other than NONE); otherwise nothing is. */
export function defaultScheme (deviceClass: string | null | undefined): string | null {
    return typeof deviceClass === 'string' && deviceClass !== '' && deviceClass !== 'NONE' ? 'IEC_62304' : null
}

/** The levels of a scheme, in the scheme's own spelling; the value sent is the label. */
export function levelOptions (scheme: string | null | undefined): string[] {
    const levels = scheme ? LEVELS[scheme] : undefined
    return levels ? [...levels] : []
}

/** A server instant as "yyyy-MM-dd HH:mm UTC", or "date unknown". */
export function dateOf (s: string | null | undefined): string {
    return documentInstantText(s) || DATE_UNKNOWN
}

/**
 * The class list of a component, or `supported: false` on a backend whose schema does not serve
 * the field (the pane and the comparison then stay hidden). Any other error is rethrown.
 */
export async function loadComponentSafetyClasses (
    client: DriftFallbackClient,
    componentUuid: string
): Promise<{ supported: boolean, data: any }> {
    try {
        const r = await client.query({
            query: COMPONENT_SAFETY_CLASSES,
            variables: { component: componentUuid },
            fetchPolicy: 'no-cache'
        })
        return { supported: true, data: r?.data?.componentSafetyClasses ?? null }
    } catch (e: any) {
        if (isSchemaDriftError(e)) return { supported: false, data: null }
        throw e
    }
}

/** The tooltip of a class cell: who recorded the class and when. */
function recordedText (c: any): string {
    return `recorded by ${c?.declaredByName || UNKNOWN_USER} on ${dateOf(c?.declaredAt)}`
}

/** The "Parts declare" cell of one summary entry, before the incomplete suffix; none when there is no entry. */
function partsText (s: any): string {
    if (!s) return PARTS_NONE
    const unranked: string[] = s.unrankedLevels || []
    let text: string
    if (s.level == null && String(s.schemeKey).startsWith(CUSTOM_SCHEME_PREFIX)) {
        text = unranked.length ? `${UNRANKED_SCHEME_TEXT} (${unranked.join(', ')})` : UNRANKED_SCHEME_TEXT
    } else if (s.level == null) {
        text = `${PARTS_CANNOT_BE_RANKED} (${unranked.join(', ')})`
    } else {
        text = String(s.level)
        if (s.fromCarriedOnly) text += PARTS_CARRIED_SUFFIX
        if (unranked.length) text += PARTS_ALSO_CANNOT_BE_RANKED + unranked.join(', ')
    }
    if (s.fromOwnEntryOnly === true) text += PARTS_OWN_ENTRY_SUFFIX
    return text
}

export interface ComparisonRow {
    scheme: string
    yours: string
    yoursDetail: string | null
    parts: string
}

/**
 * The comparison's rows, one per scheme: the manufacturer-assigned classes in the order given, then the summary's
 * schemes that no class names, in summary order. No verdict: "Your class" is the class or "none declared"; "Parts
 * declare" is the most stringent accepted supplier level of the scheme (the tab's summary), marked when it comes only
 * from the release's own SBOM entry and incomplete whenever the view is not known complete; "not loaded" when the
 * view is not loaded.
 */
export function comparisonRows (current: any[] | null | undefined, view: any): ComparisonRow[] {
    const classes = current || []
    const summary: any[] = view?.summary || []
    const incomplete = view != null && (view.complete !== true || (view.incompleteReasons || []).length > 0)
    const schemes: string[] = []
    for (const c of classes) if (!schemes.includes(c?.scheme)) schemes.push(c?.scheme)
    for (const s of summary) if (!schemes.includes(s?.schemeKey)) schemes.push(s?.schemeKey)
    return schemes.map((scheme) => {
        const c = classes.find((x: any) => x?.scheme === scheme)
        let parts: string
        if (view == null) {
            parts = PARTS_NOT_LOADED
        } else {
            parts = partsText(summary.find((s: any) => s?.schemeKey === scheme))
            if (incomplete) parts += PARTS_INCOMPLETE_SUFFIX
        }
        return {
            scheme: String(scheme),
            yours: c ? String(c.level) : CLASS_NONE,
            yoursDetail: c ? recordedText(c) : null,
            parts
        }
    })
}
