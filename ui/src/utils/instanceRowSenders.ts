/**
 * The Sender cell of the deployed release rows and the unmatched image rows of the instance view:
 * each sender whose stored agent data holds the row's image, with the recency of that sender's last
 * report (for example `40d ago`). The full text the Agent Data dialog shows for that sender (the
 * local date, then the same recency in brackets) is the title of the recency. Pure functions of the
 * values the server sends and of `now`, so the view needs no mounting to test them.
 */
import { h, type VNode } from 'vue'
import { NO_DATE_TEXT, relativeFromNow, senderRows, type InstanceSender } from './instanceSenders'

/** At most this many senders are drawn in one cell; the rest are counted in a last line. */
export const ROW_SENDER_LIMIT = 3

/**
 * The widest the content of one Sender cell may be, in px. A longer id wraps inside it, so the
 * column never takes the width of the other columns of its table.
 */
export const ROW_SENDER_MAX_WIDTH_PX = 200

/**
 * One sender as a row cell shows it: its id, the recency of its last report, and the Agent Data
 * dialog's text of that report (the title of the recency). Both are the dash when the instance's
 * sender list lacks the sender or holds no readable date for it.
 */
export interface RowSender {
    senderId: string
    lastReport: string
    recency: string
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
 * sender list for the date (the first element with that id). The recency and the dialog's text are
 * taken from the same element and the same `now`, so the recency is the part of the text in
 * brackets. A sender the list does not hold, or one without a readable date, gets the dash for both.
 * The first ROW_SENDER_LIMIT are shown; the ids of the others are returned as hidden.
 */
export function rowSenderCell (
    rowSenders: ReadonlyArray<string> | null | undefined,
    instanceSenders: ReadonlyArray<InstanceSender> | null | undefined,
    now: number = Date.now()
): RowSenderCell {
    const list = instanceSenders || []
    const dialogRows = senderRows(list, now)
    const reportById = new Map<string, { lastReport: string, recency: string }>()
    list.forEach((sender, i) => {
        if (reportById.has(sender.senderId)) return
        reportById.set(sender.senderId, {
            lastReport: dialogRows[i].lastReport,
            recency: relativeFromNow(sender.lastSeen, now) || NO_DATE_TEXT
        })
    })
    const ids = [...new Set(rowSenders || [])]
    return {
        shown: ids.slice(0, ROW_SENDER_LIMIT).map((senderId) => ({
            senderId,
            lastReport: reportById.get(senderId)?.lastReport || NO_DATE_TEXT,
            recency: reportById.get(senderId)?.recency || NO_DATE_TEXT
        })),
        hidden: ids.slice(ROW_SENDER_LIMIT)
    }
}

/**
 * The cell as nodes: one line per shown sender, the id (which may break anywhere: an id can be of
 * any length when served from stored data), one space, and the recency (never wrapped) with the
 * dialog's text as its title; then the count of the hidden senders with their ids as its title,
 * a line that never wraps either, so that a narrow column cannot break it at its space.
 * The space lets the recency move under a long id as a whole. A sender without a date shows the
 * dash and no title. The content of the cell is at most ROW_SENDER_MAX_WIDTH_PX wide. A cell
 * without senders is the dash. Every id is a text child, never markup.
 */
export function renderRowSenders (cell: RowSenderCell): VNode {
    if (!cell.shown.length && !cell.hidden.length) return h('span', {}, NO_DATE_TEXT)
    const lines: VNode[] = cell.shown.map((sender) => h('div', { class: 'rowSender' }, [
        h('span', { style: 'word-break: break-all;' }, sender.senderId),
        ' ',
        h('span', {
            style: 'white-space: nowrap;',
            ...(sender.lastReport !== NO_DATE_TEXT ? { title: sender.lastReport } : {})
        }, sender.recency)
    ]))
    if (cell.hidden.length) {
        lines.push(h('div', {
            class: 'rowSendersMore',
            style: 'white-space: nowrap;',
            title: cell.hidden.join(', ')
        }, moreSendersText(cell.hidden.length)))
    }
    return h('div', { class: 'rowSenders', style: `max-width: ${ROW_SENDER_MAX_WIDTH_PX}px;` }, lines)
}
