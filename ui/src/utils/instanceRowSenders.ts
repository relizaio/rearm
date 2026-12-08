/**
 * The Sender cell of the deployed release rows and the unmatched image rows of the instance view:
 * each sender whose stored agent data holds the row's image, with the date of that sender's last
 * report in the form the Agent Data dialog shows. Pure functions of the values the server sends
 * and of `now`, so the view needs no mounting to test them.
 */
import { h, type VNode } from 'vue'
import { NO_DATE_TEXT, senderRows, type InstanceSender } from './instanceSenders'

/** At most this many senders are drawn in one cell; the rest are counted in a last line. */
export const ROW_SENDER_LIMIT = 3

/** One sender as a row cell shows it: its id and the date of its last report, or the dash. */
export interface RowSender {
    senderId: string
    lastReport: string
}

/** The senders a row cell shows, and the ids of the senders past the limit. */
export interface RowSenderCell {
    shown: RowSender[]
    hidden: string[]
}

/** The text of the last line of a cell with senders past the limit. */
export function moreSendersText (hidden: number): string {
    return `+${hidden} more`
}

/**
 * The cell of one row: its senders in the row's order, each once, joined by id with the instance's
 * sender list for the date. A sender the list does not hold, or one without a readable date, gets
 * the dash. The first ROW_SENDER_LIMIT are shown; the ids of the others are returned as hidden.
 */
export function rowSenderCell (
    rowSenders: ReadonlyArray<string> | null | undefined,
    instanceSenders: ReadonlyArray<InstanceSender> | null | undefined,
    now: number = Date.now()
): RowSenderCell {
    const lastReportById = new Map<string, string>()
    for (const row of senderRows(instanceSenders, now)) {
        if (!lastReportById.has(row.senderId)) lastReportById.set(row.senderId, row.lastReport)
    }
    const ids = [...new Set(rowSenders || [])]
    return {
        shown: ids.slice(0, ROW_SENDER_LIMIT).map((senderId) => ({
            senderId,
            lastReport: lastReportById.get(senderId) || NO_DATE_TEXT
        })),
        hidden: ids.slice(ROW_SENDER_LIMIT)
    }
}

/**
 * The cell as nodes: one line per shown sender, the id (which may break anywhere: an id can be of
 * any length when served from stored data) and the date (never wrapped), then the count of the
 * hidden senders with their ids as its title. A cell without senders is the dash. Every id is a
 * text child, never markup.
 */
export function renderRowSenders (cell: RowSenderCell): VNode {
    if (!cell.shown.length && !cell.hidden.length) return h('span', {}, NO_DATE_TEXT)
    const lines: VNode[] = cell.shown.map((sender) => h('div', { class: 'rowSender' }, [
        h('span', { style: 'word-break: break-all;' }, sender.senderId),
        h('span', { style: 'white-space: nowrap; margin-left: 6px;' }, sender.lastReport)
    ]))
    if (cell.hidden.length) {
        lines.push(h('div', { class: 'rowSendersMore', title: cell.hidden.join(', ') }, moreSendersText(cell.hidden.length)))
    }
    return h('div', { class: 'rowSenders' }, lines)
}
