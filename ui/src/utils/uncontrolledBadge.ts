// The uncontrolled risk badge line, shared by the finding analysis view (FDAW-250) and the release findings modal
// (FDAW-251) so the two draw the same markup (FDAW-353, FDAW-326 Finding 6). The text, tone and help rules are
// assessmentFields.ts's; this file only renders them. The Update dialog's template badge
// (UpdateVulnAnalysisModal.vue, FDAW-252) keeps its own wrapper.
import { h, type VNode } from 'vue'
import { NTag, NTooltip } from 'naive-ui'
import { uncontrolledBadgeHelp, uncontrolledBadgeText, uncontrolledBadgeTone } from '@/utils/assessmentFields'

/** The tag: capped at the cell width, its height free so the text can wrap (an n-tag is nowrap at a fixed height). */
export const UNCONTROLLED_BADGE_TAG_STYLE = 'max-width: 100%; height: auto; white-space: normal; line-height: 16px;'
    + ' padding-top: 2px; padding-bottom: 2px;'
/** The text inside the tag: wraps anywhere, so a long correction/CAPA reference never runs over the next columns. */
export const UNCONTROLLED_BADGE_TEXT_STYLE = 'white-space: normal; overflow-wrap: anywhere;'
/** The line: a full-width row of its own inside a flex-wrap cell (FDAW-250 / FDAW-251 round 1, T-1). */
export const UNCONTROLLED_BADGE_LINE_STYLE = 'flex: 0 0 100%; max-width: 100%; min-width: 0; margin-top: 4px;'

/**
 * The badge line of an uncontrolled risk: a full-width div (`uncontrolled-badge-line`) holding the tag
 * (`uncontrolled-badge`) with its hover help; null when the record is not an uncontrolled risk (or is null).
 * The caller keeps its own gate (Pro, answered risk) and passes the record it already has.
 */
export function uncontrolledBadgeLine (rec: any, nowMs: number = Date.now()): VNode | null {
    const text = uncontrolledBadgeText(rec, nowMs)
    if (!text) return null
    const tooltip = h(NTooltip, { trigger: 'hover' }, {
        trigger: () => h(NTag, {
            type: uncontrolledBadgeTone(rec, nowMs),
            size: 'small',
            style: UNCONTROLLED_BADGE_TAG_STYLE,
            'data-testid': 'uncontrolled-badge'
        }, { default: () => h('span', { style: UNCONTROLLED_BADGE_TEXT_STYLE }, text) }),
        default: () => uncontrolledBadgeHelp(rec)
    })
    return h('div', { 'data-testid': 'uncontrolled-badge-line', style: UNCONTROLLED_BADGE_LINE_STYLE }, [tooltip])
}
