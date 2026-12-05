/**
 * Display helpers for the senders of an instance's agent data: the "Last report" line of the
 * instance view and the sender table of its Agent Data dialog. Pure functions of the values the
 * server sends and of `now`, so the view needs no mounting to test them.
 */

/** Where the date of a sender comes from (the server's InstanceSenderLastSeenSource). */
export type InstanceSenderSource = 'REPORT' | 'AGENT_DATA'

/** One sender as the instance documents select it. */
export interface InstanceSender {
    senderId: string
    lastSeen: string | null
    lastSeenSource: InstanceSenderSource
}

/** One row of the sender table, as shown. */
export interface InstanceSenderRow {
    senderId: string
    lastReport: string
    basis: string
}

export const NO_REPORT_TEXT = 'No report yet'

export const LAST_REPORT_TOOLTIP = 'The last time a sender reported agent data for this instance. '
    + 'Senders report when what runs in their namespace changes, so an old date does not by itself mean the agent stopped.'

/** The basis label of each source, as the dialog shows it. */
export const SENDER_BASIS_LABELS: Record<InstanceSenderSource, string> = {
    REPORT: 'report received',
    AGENT_DATA: 'stored data'
}

/** Shown where a sender has no readable date. */
export const NO_DATE_TEXT = '\u2014'

/**
 * The columns of the sender table: the row key, the title shown and the class of its cells. A sender
 * id can be 256 characters or, when it is served from the stored data, any length, so the view lets
 * the Sender cells wrap anywhere and keeps the other two on one line (see the styles of the view).
 */
export const SENDER_TABLE_COLUMNS: ReadonlyArray<{ key: keyof InstanceSenderRow, title: string, className: string }> = [
    { key: 'senderId', title: 'Sender', className: 'senderIdCell' },
    { key: 'lastReport', title: 'Last report', className: 'senderFixedCell' },
    { key: 'basis', title: 'Basis', className: 'senderFixedCell' }
]

/** "3m ago" style recency of an instant; empty when it is missing or unreadable. */
export function relativeFromNow (iso: string | null | undefined, now: number = Date.now()): string {
    if (!iso) return ''
    const then = new Date(iso).getTime()
    if (Number.isNaN(then)) return ''
    const secs = Math.max(0, Math.round((now - then) / 1000))
    if (secs < 60) return `${secs}s ago`
    const mins = Math.round(secs / 60)
    if (mins < 60) return `${mins}m ago`
    const hours = Math.round(mins / 60)
    if (hours < 48) return `${hours}h ago`
    return `${Math.round(hours / 24)}d ago`
}

/** The local date of an instant, as the instance view shows its other dates; empty when unreadable. */
export function localDate (iso: string | null | undefined): string {
    if (!iso) return ''
    const date = new Date(iso)
    return Number.isNaN(date.getTime()) ? '' : date.toLocaleString('en-CA')
}

/** The local date followed by its recency in brackets; empty when the instant is missing or unreadable. */
function dateWithRelative (iso: string | null | undefined, now: number): string {
    const date = localDate(iso)
    return date ? `${date} (${relativeFromNow(iso, now)})` : ''
}

/** The text of the header line: the latest report of any sender, or that there is none. */
export function lastReportText (lastSeen: string | null | undefined, now: number = Date.now()): string {
    const shown = dateWithRelative(lastSeen, now)
    return shown ? `Last report: ${shown}` : NO_REPORT_TEXT
}

/** The rows of the sender table, in the order the server gave the senders. */
export function senderRows (senders: ReadonlyArray<InstanceSender> | null | undefined, now: number = Date.now()): InstanceSenderRow[] {
    return (senders || []).map((s) => ({
        senderId: s.senderId,
        lastReport: dateWithRelative(s.lastSeen, now) || NO_DATE_TEXT,
        basis: SENDER_BASIS_LABELS[s.lastSeenSource]
    }))
}
