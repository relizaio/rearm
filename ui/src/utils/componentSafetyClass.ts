import { isSchemaDriftError, type DriftFallbackClient } from './graphqlDriftFallback'
import { summaryLine } from './safetyContextView'
import { COMPONENT_SAFETY_CLASSES } from '../graphql/componentSafetyClass'

/**
 * The manufacturer-assigned safety class of a component or product: the settings pane's texts and
 * the advisory comparison on a release's Safety tab. The comparison draws no conclusion: it puts the
 * manufacturer's class and the most stringent accepted supplier level of each scheme side by side.
 */

export const PANE_TITLE = 'Safety class (manufacturer-assigned)'
export const PANE_HELP = 'The class you assign to this item under its safety standard. Every declaration is kept; the latest one per scheme is current.'
export const PANE_EMPTY = 'No safety class declared yet.'
export const HISTORY_TOGGLE = 'Show earlier declarations'
export const DECLARE_BUTTON = 'Declare safety class'
export const DECLARED_NOTICE = 'Safety class declared'
export const UNKNOWN_USER = 'unknown user'
export const DATE_UNKNOWN = 'date unknown'

export const LIVE_CLASS_TEXT = 'The current class of the component or product this release belongs to, read now: it was not recorded with this release and is not part of finalized packages or exports.'
export const MANUFACTURER_PREFIX = 'Manufacturer-assigned: '
export const SUPPLIER_PREFIX = 'Most stringent accepted supplier-declared, '
export const NOT_COMPARABLE_SUFFIX = '; not comparable: no manufacturer-assigned class in this scheme'
export const INCOMPLETE_SUFFIX = '; incomplete: the most stringent level of this release may be higher than shown'
export const NO_SUPPLIER_LEVEL_TEXT = 'No accepted supplier-declared level applies to this release; levels still pending review are not counted.'
export const NO_SUPPLIER_LEVEL_INCOMPLETE_TEXT = 'No accepted supplier-declared level is shown, but the safety levels of this release are incomplete: some may not be shown. Levels still pending review are not counted.'
export const SUPPLIER_NOT_LOADED_TEXT = 'Supplier-declared levels are not shown here: the safety levels of this release are not loaded.'
export const SUPPLIER_PRODUCT_ONLY_TEXT = 'Supplier-declared levels are summarised on product releases only; the levels of this release are in the table on this tab.'
export const COMPARISON_NOTE = 'Shown side by side only: ReARM draws no conclusion from these values, and levels of different schemes are not comparable. Supplier levels still pending review are not counted.'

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

/** The day of a server instant (UTC, YYYY-MM-DD), or "date unknown". */
export function dateOf (s: string | null | undefined): string {
    const d = new Date(s as any)
    return s != null && !Number.isNaN(d.getTime()) ? d.toISOString().slice(0, 10) : DATE_UNKNOWN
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

function manufacturerLine (c: any): string {
    return `${MANUFACTURER_PREFIX}${c?.level} (${c?.scheme}), recorded by ${c?.declaredByName || UNKNOWN_USER} on ${dateOf(c?.declaredAt)}`
}

/**
 * The comparison's lines: one per manufacturer-assigned class, then the supplier part. No verdict:
 * the supplier lines repeat the tab's summary (`summaryLine`), marked not comparable when the
 * manufacturer has no class in that scheme and incomplete whenever the view is not known complete.
 */
export function comparisonLines (current: any[] | null | undefined, view: any): string[] {
    const classes = current || []
    const lines = classes.map(manufacturerLine)
    if (view == null) {
        lines.push(SUPPLIER_NOT_LOADED_TEXT)
        return lines
    }
    if (view.productView !== true) {
        lines.push(SUPPLIER_PRODUCT_ONLY_TEXT)
        return lines
    }
    const incomplete = view.complete !== true || (view.incompleteReasons || []).length > 0
    const summary: any[] = view.summary || []
    if (!summary.length) {
        lines.push(incomplete ? NO_SUPPLIER_LEVEL_INCOMPLETE_TEXT : NO_SUPPLIER_LEVEL_TEXT)
        return lines
    }
    for (const s of summary) {
        let line = `${SUPPLIER_PREFIX}${summaryLine(s)}`
        if (!classes.some((c: any) => c?.scheme === s?.schemeKey)) line += NOT_COMPARABLE_SUFFIX
        if (incomplete) line += INCOMPLETE_SUFFIX
        lines.push(line)
    }
    return lines
}
