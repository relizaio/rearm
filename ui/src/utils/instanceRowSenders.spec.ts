import { describe, it, expect } from 'vitest'
import type { VNode } from 'vue'
import { NO_DATE_TEXT, localDate, relativeFromNow, senderRows, type InstanceSender } from './instanceSenders'
import { ROW_SENDER_LIMIT, ROW_SENDER_MAX_WIDTH_PX, moreSendersText, renderRowSenders, rowSenderCell } from './instanceRowSenders'

const NOW = Date.parse('2026-12-05T12:00:00Z')

/** An instant `seconds` before NOW, as the server sends it. */
function ago (seconds: number): string {
    return new Date(NOW - seconds * 1000).toISOString()
}

/** The date as the Agent Data dialog shows it: the local date, then the recency in brackets. */
function shown (iso: string, recency: string): string {
    return `${new Date(iso).toLocaleString('en-CA')} (${recency})`
}

const t1 = ago(5 * 60)
const t2 = ago(3 * 3600)
const t3 = ago(4 * 86400)

// Listed in another order than the rows name them, with three different dates, so a join by
// position instead of by id shows a wrong date.
const INSTANCE_SENDERS: InstanceSender[] = [
    { senderId: 'w2', lastSeen: t2, lastSeenSource: 'AGENT_DATA' },
    { senderId: 'w1', lastSeen: t1, lastSeenSource: 'REPORT' },
    { senderId: 'x', lastSeen: t3, lastSeenSource: 'REPORT' },
    { senderId: 'nodate', lastSeen: null, lastSeenSource: 'AGENT_DATA' }
]

describe('rowSenderCell (TPF-328, T-3121)', () => {
    it('joins each row sender with the instance list by id, in the order of the row', () => {
        const cell = rowSenderCell(['w1', 'w2'], INSTANCE_SENDERS, NOW)
        expect(cell.shown).toEqual([
            { senderId: 'w1', lastReport: shown(t1, '5m ago'), recency: '5m ago' },
            { senderId: 'w2', lastReport: shown(t2, '3h ago'), recency: '3h ago' }
        ])
        expect(cell.hidden).toEqual([])
        expect(rowSenderCell(['w2', 'w1'], INSTANCE_SENDERS, NOW).shown.map((s) => s.senderId)).toEqual(['w2', 'w1'])
    })

    it('shows the dash for a sender the instance list lacks and for one without a date', () => {
        expect(rowSenderCell(['gone', 'nodate'], INSTANCE_SENDERS, NOW).shown).toEqual([
            { senderId: 'gone', lastReport: NO_DATE_TEXT, recency: NO_DATE_TEXT },
            { senderId: 'nodate', lastReport: NO_DATE_TEXT, recency: NO_DATE_TEXT }
        ])
        expect(rowSenderCell(['w1'], null, NOW).shown).toEqual([{ senderId: 'w1', lastReport: NO_DATE_TEXT, recency: NO_DATE_TEXT }])
    })

    it('gives nothing to show for null, undefined and an empty list', () => {
        for (const senders of [null, undefined, []]) {
            expect(rowSenderCell(senders, INSTANCE_SENDERS, NOW)).toEqual({ shown: [], hidden: [] })
        }
    })

    it('draws a repeated id once', () => {
        expect(rowSenderCell(['w1', 'w1', 'w2', 'w1'], INSTANCE_SENDERS, NOW).shown.map((s) => s.senderId)).toEqual(['w1', 'w2'])
    })

    it('shows the first three of five and hides the other two', () => {
        expect(ROW_SENDER_LIMIT).toBe(3)
        const cell = rowSenderCell(['a', 'b', 'c', 'd', 'e'], INSTANCE_SENDERS, NOW)
        expect(cell.shown.map((s) => s.senderId)).toEqual(['a', 'b', 'c'])
        expect(cell.hidden).toEqual(['d', 'e'])
        expect(rowSenderCell(['a', 'b', 'c'], INSTANCE_SENDERS, NOW).hidden).toEqual([])
    })

    it('shows each date exactly as the Agent Data dialog shows it for that sender', () => {
        const dialog = senderRows(INSTANCE_SENDERS, NOW)
        for (const sender of rowSenderCell(['x', 'w1', 'w2'], INSTANCE_SENDERS, NOW).shown) {
            expect(sender.lastReport).toBe(dialog.find((row) => row.senderId === sender.senderId)?.lastReport)
        }
    })

    it('takes the date of the sender list, not the date of the row', () => {
        // the unmatched row has its own lastSeen; the cell knows only the sender ids of the row
        expect(rowSenderCell(['x'], INSTANCE_SENDERS, NOW).shown[0].lastReport).toBe(shown(t3, '4d ago'))
    })
})

function children (node: VNode): VNode[] {
    return node.children as VNode[]
}

function styleOf (node: VNode): string {
    return String(node.props?.style || '')
}

function everyNode (node: VNode): VNode[] {
    const kids = Array.isArray(node.children) ? (node.children as VNode[]) : []
    return [node, ...kids.flatMap(everyNode)]
}

describe('renderRowSenders (TPF-328, T-3122)', () => {
    it('draws the dash for an empty cell', () => {
        const node = renderRowSenders({ shown: [], hidden: [] })
        expect(node.children).toBe(NO_DATE_TEXT)
    })

    it('draws one line per shown sender: the id breaks anywhere, one space, the recency never wraps and carries the dialog text as its title', () => {
        const node = renderRowSenders(rowSenderCell(['w1', 'w2'], INSTANCE_SENDERS, NOW))
        const lines = children(node)
        expect(lines).toHaveLength(2)
        lines.forEach((line, i) => {
            const parts = line.children as unknown[]
            expect(parts).toHaveLength(3)
            const [id, space, date] = parts as [VNode, string, VNode]
            expect(id.children).toBe(['w1', 'w2'][i])
            expect(styleOf(id)).toContain('word-break: break-all')
            expect(space).toBe(' ')
            expect(styleOf(date)).toContain('white-space: nowrap')
            expect(date.children).toBe(['5m ago', '3h ago'][i])
            expect(date.props?.title).toBe([shown(t1, '5m ago'), shown(t2, '3h ago')][i])
        })
    })

    it('draws the dash and no title for a sender without a date', () => {
        const node = renderRowSenders(rowSenderCell(['nodate', 'gone'], INSTANCE_SENDERS, NOW))
        for (const line of children(node)) {
            const date = (line.children as unknown[])[2] as VNode
            expect(date.children).toBe(NO_DATE_TEXT)
            expect(Object.keys(date.props || {})).not.toContain('title')
        }
    })

    it('keeps an id with markup as the text child of its node', () => {
        const markup = '<img src=x onerror=alert(1)>'
        const node = renderRowSenders(rowSenderCell([markup], INSTANCE_SENDERS, NOW))
        const [id] = children(children(node)[0])
        expect(id.children).toBe(markup)
        for (const each of everyNode(node)) {
            expect(Object.keys(each.props || {})).not.toContain('innerHTML')
        }
    })

    it('counts the hidden senders in a last line whose title lists their ids', () => {
        const node = renderRowSenders(rowSenderCell(['a', 'b', 'c', 'd', 'e'], INSTANCE_SENDERS, NOW))
        const lines = children(node)
        expect(lines).toHaveLength(4)
        const more = lines[3]
        expect(more.children).toBe('+2 more')
        expect(more.children).toBe(moreSendersText(2))
        expect(more.props?.title).toBe('d, e')
        // the count line never wraps at its space in a narrow column (F-4)
        expect(styleOf(more)).toContain('white-space: nowrap')
    })
})

describe('the bound of a Sender cell and its agreement with the Agent Data dialog (TPF-328, T-3124)', () => {
    it('holds the content of every cell to 200 px, whatever the id and however many senders', () => {
        expect(ROW_SENDER_MAX_WIDTH_PX).toBe(200)
        const longId = 'a'.repeat(256)
        for (const ids of [['w1'], [longId], ['a', 'b', 'c', 'd', 'e']]) {
            const node = renderRowSenders(rowSenderCell(ids, INSTANCE_SENDERS, NOW))
            expect(styleOf(node), ids[0]).toContain('max-width: 200px')
        }
        const five = renderRowSenders(rowSenderCell(['a', 'b', 'c', 'd', 'e'], INSTANCE_SENDERS, NOW))
        // the +N more line is a child of the bounded root
        expect(children(five)[3].children).toBe('+2 more')
    })

    it('shows the recency of the dialog text, from the same date and the same now', () => {
        const list: InstanceSender[] = [
            { senderId: 's10', lastSeen: ago(10), lastSeenSource: 'REPORT' },
            { senderId: 'm5', lastSeen: ago(5 * 60), lastSeenSource: 'REPORT' },
            { senderId: 'h3', lastSeen: ago(3 * 3600), lastSeenSource: 'AGENT_DATA' },
            { senderId: 'h26', lastSeen: ago(26 * 3600), lastSeenSource: 'REPORT' },
            { senderId: 'd40', lastSeen: ago(40 * 86400), lastSeenSource: 'AGENT_DATA' },
            { senderId: 'future', lastSeen: ago(-5 * 60), lastSeenSource: 'REPORT' }
        ]
        const expected: Record<string, string> = {
            s10: '10s ago', m5: '5m ago', h3: '3h ago', h26: '26h ago', d40: '40d ago', future: '0s ago'
        }
        const dialog = senderRows(list, NOW)
        for (const each of list) {
            const [entry] = rowSenderCell([each.senderId], list, NOW).shown
            expect(entry.recency, each.senderId).toBe(relativeFromNow(each.lastSeen, NOW))
            expect(entry.recency, each.senderId).toBe(expected[each.senderId])
            expect(entry.lastReport, each.senderId).toBe(dialog.find((row) => row.senderId === each.senderId)?.lastReport)
            expect(entry.lastReport, each.senderId).toBe(`${localDate(each.lastSeen)} (${entry.recency})`)
        }
    })
})
