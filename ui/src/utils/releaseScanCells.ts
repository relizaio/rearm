// Shared render functions for a release row's scan state: the pending /
// rejected badge and the vulnerability + violation count circles. Used by
// the branch release table and the component Latest tab so both draw the
// exact same markup (global `.circle` from App.vue) instead of each table
// keeping its own copy that drifts in size and font.
import { h } from 'vue'
import { NSpace } from 'naive-ui'
import constants from '@/utils/constants'
import { scanBadgeBackground, ownNotScannableNote, NOT_SCANNABLE_GREY, type ReleaseScanStatus, type ReleaseNotScannableNote } from '@/utils/releaseScanStatus'

export type OpenVulnDetails = (row: any, severityFilter: string, typeFilter: string | string[]) => void

export function renderPendingBadge (status: ReleaseScanStatus) {
    const bg = scanBadgeBackground(status)
    return h('span', {
        title: status.title,
        style: `display: inline-block; padding: 2px 10px; border-radius: 12px; background: ${bg}; color: white; font-size: 0.8em; white-space: nowrap;`
    }, status.label)
}

/** The grey note beside the circles (TPF-127): the row's own BOMs that carry the marker; a text node and a title. */
export function renderNotScannableNote (note: ReleaseNotScannableNote) {
    return h('span', { title: note.title, 'data-testid': 'release-not-scannable-note', style: `color: ${NOT_SCANNABLE_GREY}; font-size: 0.8em; white-space: nowrap; align-self: center; margin-left: 4px;` }, note.label)
}

function circle (title: string, color: string, value: any, onClick: () => void) {
    return h('div', { title, class: 'circle', style: `background: ${color}; cursor: pointer;`, onClick: (e: Event) => { e.stopPropagation(); onClick() } }, value)
}

/**
 * Vulnerabilities cell: nothing for a release that is never scanned (a board's document, RD4-11), a badge
 * when the scan is not ready, five severity circles otherwise, 'N/A' without metrics. Beside the circles,
 * the grey note when the row's own BOMs carry the not-scannable marker (TPF-127; one note per row, here).
 */
export function renderVulnerabilityCells (row: any, status: ReleaseScanStatus, open: OpenVulnDetails) {
    if (status.kind === 'not-applicable') return []
    if (status.kind !== 'ready') return [renderPendingBadge(status)]
    if (!(row.metrics && row.metrics.lastScanned)) return [h('div'), 'N/A']
    const m = row.metrics
    const note = ownNotScannableNote(row)
    return [h(NSpace, { size: 1 }, () => [
        circle('Critical Severity Vulnerabilities', constants.VulnerabilityColors.CRITICAL, m.critical, () => open(row, 'CRITICAL', ['Vulnerability', 'Weakness'])),
        circle('High Severity Vulnerabilities', constants.VulnerabilityColors.HIGH, m.high, () => open(row, 'HIGH', ['Vulnerability', 'Weakness'])),
        circle('Medium Severity Vulnerabilities', constants.VulnerabilityColors.MEDIUM, m.medium, () => open(row, 'MEDIUM', ['Vulnerability', 'Weakness'])),
        circle('Low Severity Vulnerabilities', constants.VulnerabilityColors.LOW, m.low, () => open(row, 'LOW', ['Vulnerability', 'Weakness'])),
        circle('Vulnerabilities with Unassigned Severity', constants.VulnerabilityColors.UNASSIGNED, m.unassigned, () => open(row, 'UNASSIGNED', ['Vulnerability', 'Weakness'])),
        ...(note ? [renderNotScannableNote(note)] : [])
    ])]
}

/** Violations cell: nothing for a release that is never scanned, badge when not ready, three policy circles otherwise, 'N/A' without metrics. */
export function renderViolationCells (row: any, status: ReleaseScanStatus, open: OpenVulnDetails) {
    if (status.kind === 'not-applicable') return []
    if (status.kind !== 'ready') return [renderPendingBadge(status)]
    if (!(row.metrics && row.metrics.lastScanned)) return [h('div'), 'N/A']
    const m = row.metrics
    return [h(NSpace, { size: 1 }, () => [
        circle('Licensing Policy Violations', constants.ViolationColors.LICENSE, m.policyViolationsLicenseTotal, () => open(row, '', 'Violation')),
        circle('Security Policy Violations', constants.ViolationColors.SECURITY, m.policyViolationsSecurityTotal, () => open(row, '', 'Violation')),
        circle('Operational Policy Violations', constants.ViolationColors.OPERATIONAL, m.policyViolationsOperationalTotal, () => open(row, '', 'Violation'))
    ])]
}

/**
 * Both cells on one line, for a table cell that holds the version above them (the instance Product
 * Releases table): the vulnerability cell, and beside it the violation circles only when circles are
 * drawn, so a badge, 'N/A' or nothing is said once and not once per cell. The two circle groups wrap
 * as wholes when the cell is narrow; in a cell narrower than one group, that group shrinks to the
 * cell and its circles wrap inside it, so nothing is painted outside the cell. Built only from the two
 * cells above, so the line shows exactly what the branch release table shows for the same row.
 */
export function renderPostureLine (row: any, status: ReleaseScanStatus, open: OpenVulnDetails) {
    const vulnerabilities = renderVulnerabilityCells(row, status, open)
    if (!(status.kind === 'ready' && row.metrics && row.metrics.lastScanned)) return vulnerabilities
    const group = (children: any) => h('div', { style: 'flex: 0 1 auto; min-width: 0;' }, children)
    return [h('div', {
        'data-testid': 'release-posture-line',
        style: 'display: flex; flex-wrap: wrap; align-items: center; gap: 2px 8px; min-width: 0;'
    }, [group(vulnerabilities), group(renderViolationCells(row, status, open))])]
}
