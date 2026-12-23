// The Findings and Safety columns of the release SBOM Components list (SAFE-71): VNodes only. Every rule
// and fixed string is in utils/sbomComponentColumns.ts. Server values are text children of h(), never
// HTML; no n-tag, and every text wraps.
import { h } from 'vue'
import type { VNodeChild } from 'vue'
import type { DataTableColumn } from 'naive-ui'
import SafetyHelpTip from './SafetyHelpTip.vue'
import constants from '@/utils/constants'
import {
    FINDINGS_COLUMN_TITLE, FINDINGS_LINK_TITLE, FINDINGS_NONE_TEXT, KEV_TITLE, SAFETY_COLUMN_HELP,
    SAFETY_COLUMN_TITLE, SAFETY_PENDING_TEXT, findingsCellOf, findingsCountTitle, kevText, safetyCellOf,
    suppressedText
} from '@/utils/sbomComponentColumns'

const WRAP_STYLE = 'white-space: normal; overflow-wrap: anywhere;'
const MUTED_STYLE = `${WRAP_STYLE} color: #999;`
const ROW_STYLE = 'display: flex; flex-wrap: wrap; align-items: center; gap: 4px;'
const COUNT_STYLE = 'display: inline-block; color: #fff; border-radius: 10px; min-width: 20px; padding: 0 6px; '
    + 'text-align: center; font-size: 12px; line-height: 18px; box-sizing: border-box;'

function severityColor (severity: string): string {
    const colors = (constants as any).VulnerabilityColors as Record<string, string>
    return colors[severity] ?? colors.UNASSIGNED
}

export function renderFindingsCell (row: any, findingsHref: (row: any) => string | null): VNodeChild {
    const cell = findingsCellOf(row?.findings)
    if (!cell) return null
    let content: VNodeChild
    if (cell.kind === 'NONE') {
        content = h('span', { style: MUTED_STYLE }, FINDINGS_NONE_TEXT)
    } else {
        const parts: VNodeChild[] = cell.open.map(o => h('span', {
            'data-testid': 'sbom-findings-count',
            title: findingsCountTitle(o.count, o.severity),
            style: `${COUNT_STYLE} background: ${severityColor(o.severity)};`
        }, String(o.count)))
        if (cell.kev > 0) parts.push(h('span', { title: KEV_TITLE, style: WRAP_STYLE }, kevText(cell.kev)))
        if (cell.suppressed > 0) parts.push(h('span', { style: MUTED_STYLE }, suppressedText(cell.suppressed)))
        content = h('span', { 'data-testid': 'sbom-findings-row', style: ROW_STYLE }, parts)
    }
    const href = findingsHref(row)
    const inner = href
        ? h('a', {
            href, target: '_blank', rel: 'noopener noreferrer', title: FINDINGS_LINK_TITLE,
            'aria-label': FINDINGS_LINK_TITLE, 'data-testid': 'sbom-findings-link'
        }, [content])
        : content
    return h('div', { 'data-testid': 'sbom-findings-cell', style: WRAP_STYLE }, [inner])
}

export function renderSafetyCell (row: any): VNodeChild {
    const cell = safetyCellOf(row?.safety)
    const lines: VNodeChild[] = cell.lines.map((line, i) => {
        // The help explains the state, which the first line names; the levels under it stay plain lines.
        if (cell.help && i === 0) {
            return h('div', { style: WRAP_STYLE }, [h(SafetyHelpTip, null, {
                trigger: () => h('span', {
                    'data-testid': cell.kind === 'NOT_COUNTED' ? 'sbom-safety-not-counted' : 'sbom-safety-undeclared'
                }, line),
                default: () => cell.help
            })])
        }
        return h('div', { 'data-testid': 'sbom-safety-line', style: WRAP_STYLE }, line)
    })
    if (cell.pending) lines.push(h('div', { 'data-testid': 'sbom-safety-pending', style: MUTED_STYLE }, SAFETY_PENDING_TEXT))
    return h('div', { 'data-testid': 'sbom-safety-cell', style: WRAP_STYLE }, lines)
}

function safetyTitle (): VNodeChild {
    return h('span', { style: WRAP_STYLE }, [
        SAFETY_COLUMN_TITLE, ' ',
        h(SafetyHelpTip, null, {
            trigger: () => h('span', { 'data-testid': 'sbom-safety-help', style: 'font-size: 11px;' }, '?'),
            default: () => SAFETY_COLUMN_HELP
        })
    ])
}

export interface SbomExtraColumnsOptions {
    /** FULL was served: the rows carry findings and safety */
    extended: boolean
    /** the reader may read the release's safety data */
    safetyReadable: boolean
    /** the href of the row's component page, or null when the row has no component id */
    findingsHref: (row: any) => string | null
}

/**
 * The columns to splice in after Support. No ellipsis, fixed, width or minWidth: any of them would
 * switch the table to the fixed layout, and these cells wrap instead (SAFE-71 d15).
 */
export function sbomExtraColumns (opts: SbomExtraColumnsOptions): DataTableColumn<any>[] {
    if (!opts.extended) return []
    const columns: DataTableColumn<any>[] = [{
        key: 'findings',
        title: FINDINGS_COLUMN_TITLE,
        render: (row: any) => renderFindingsCell(row, opts.findingsHref)
    }]
    if (opts.safetyReadable) {
        columns.push({
            key: 'safety',
            title: safetyTitle,
            render: (row: any) => renderSafetyCell(row)
        })
    }
    return columns
}
