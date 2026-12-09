import { describe, it, expect } from 'vitest'
import { parse, type FieldNode } from 'graphql'
import graphqlQueries from './graphqlQueries'
import {
    LAST_REPORT_TOOLTIP, NO_DATE_TEXT, NO_REPORT_TEXT, SENDER_BASIS_LABELS, SENDER_TABLE_COLUMNS,
    lastReportText, localDate, relativeFromNow, senderRows, type InstanceSender
} from './instanceSenders'

const NOW = Date.parse('2026-12-05T12:00:00Z')

/** An instant `seconds` before NOW, as the server sends it. */
function ago (seconds: number): string {
    return new Date(NOW - seconds * 1000).toISOString()
}

/** The local date as the view shows its other dates; the zone of the runner does not matter. */
function shown (iso: string): string {
    return new Date(iso).toLocaleString('en-CA')
}

describe('lastReportText (TPF-301, T-1728)', () => {
    it('says there is no report when there is no date', () => {
        expect(lastReportText(null, NOW)).toBe('No report yet')
        expect(lastReportText(undefined, NOW)).toBe('No report yet')
        expect(lastReportText('', NOW)).toBe('No report yet')
        expect(NO_REPORT_TEXT).toBe('No report yet')
    })

    it('says no report for a date that cannot be read', () => {
        expect(lastReportText('not a date', NOW)).toBe('No report yet')
    })

    it('gives the local date with the relative part', () => {
        const iso = ago(5 * 60)
        expect(lastReportText(iso, NOW)).toBe(`Last report: ${shown(iso)} (5m ago)`)
    })

    it('counts the relative part from the given now, in seconds, minutes, hours and days', () => {
        expect(lastReportText(ago(30), NOW)).toContain('(30s ago)')
        expect(lastReportText(ago(3 * 3600), NOW)).toContain('(3h ago)')
        expect(lastReportText(ago(47 * 3600), NOW)).toContain('(47h ago)')
        expect(lastReportText(ago(72 * 3600), NOW)).toContain('(3d ago)')
    })

    it('does not show a future date as negative', () => {
        expect(lastReportText(new Date(NOW + 60000).toISOString(), NOW)).toContain('(0s ago)')
    })
})

describe('relativeFromNow and localDate', () => {
    it('is empty for a missing or unreadable instant', () => {
        expect(relativeFromNow(null, NOW)).toBe('')
        expect(relativeFromNow('', NOW)).toBe('')
        expect(relativeFromNow('x', NOW)).toBe('')
        expect(localDate(null)).toBe('')
        expect(localDate('x')).toBe('')
    })

    it('shows a date in the form the instance view uses', () => {
        const iso = '2026-12-05T10:15:30Z'
        expect(localDate(iso)).toBe(new Date(iso).toLocaleString('en-CA'))
    })
})

describe('senderRows (TPF-301, T-1728)', () => {
    const senders: InstanceSender[] = [
        { senderId: 'k8s-prod', lastSeen: ago(120), lastSeenSource: 'REPORT' },
        { senderId: 'helm-prod', lastSeen: ago(7200), lastSeenSource: 'AGENT_DATA' },
        { senderId: 'broken', lastSeen: null, lastSeenSource: 'AGENT_DATA' }
    ]

    it('keeps the order the server gave', () => {
        expect(senderRows(senders, NOW).map((r) => r.senderId)).toEqual(['k8s-prod', 'helm-prod', 'broken'])
        expect(senderRows([...senders].reverse(), NOW).map((r) => r.senderId)).toEqual(['broken', 'helm-prod', 'k8s-prod'])
    })

    it('labels REPORT as report received and AGENT_DATA as stored data', () => {
        expect(senderRows(senders, NOW).map((r) => r.basis)).toEqual(['report received', 'stored data', 'stored data'])
        expect(SENDER_BASIS_LABELS).toEqual({ REPORT: 'report received', AGENT_DATA: 'stored data' })
    })

    it('shows the date with its relative part, and a dash for a null date', () => {
        const rows = senderRows(senders, NOW)
        expect(rows[0].lastReport).toBe(`${shown(senders[0].lastSeen!)} (2m ago)`)
        expect(rows[1].lastReport).toBe(`${shown(senders[1].lastSeen!)} (2h ago)`)
        expect(rows[2].lastReport).toBe(NO_DATE_TEXT)
        expect(NO_DATE_TEXT).toBe('\u2014')
    })

    it('gives no rows for an empty or absent list', () => {
        expect(senderRows([], NOW)).toEqual([])
        expect(senderRows(null, NOW)).toEqual([])
        expect(senderRows(undefined, NOW)).toEqual([])
    })

    it('gives one row per sender, with no sender dropped or merged', () => {
        const twice = [senders[0], senders[0]]
        expect(senderRows(twice, NOW)).toHaveLength(2)
    })
})

describe('the sender table columns', () => {
    it('are Sender, Last report and Basis, each keyed by a field of a row', () => {
        expect(SENDER_TABLE_COLUMNS).toEqual([
            { key: 'senderId', title: 'Sender', className: 'senderIdCell' },
            { key: 'lastReport', title: 'Last report', className: 'senderFixedCell' },
            { key: 'basis', title: 'Basis', className: 'senderFixedCell' }
        ])
        const row = senderRows([{ senderId: 'a', lastSeen: null, lastSeenSource: 'REPORT' }], NOW)[0]
        for (const c of SENDER_TABLE_COLUMNS) expect(Object.keys(row)).toContain(c.key)
    })

    it('the tooltip says that an old date does not by itself mean the agent stopped', () => {
        expect(LAST_REPORT_TOOLTIP).toContain('Senders report when what runs in their namespace changes')
        expect(LAST_REPORT_TOOLTIP).toContain('does not by itself mean the agent stopped')
    })
})

describe('the instance documents select the new fields (TPF-301, T-1729)', () => {
    /** The top-level fields of a fragment, read from `{ x { <fragment> } }`. */
    function fieldsOf (fragment: string): Map<string, string[]> {
        const op = parse(`{ x { ${fragment} } }`).definitions[0] as any
        const fields = new Map<string, string[]>()
        for (const sel of op.selectionSet.selections[0].selectionSet.selections as FieldNode[]) {
            fields.set(sel.name.value, (sel.selectionSet?.selections || []).map((s) => (s as FieldNode).name.value))
        }
        return fields
    }

    it.each(['InstanceCoreGqlData', 'InstanceGqlData'])('%s selects lastSeen and the senders', (name) => {
        const fields = fieldsOf((graphqlQueries as any)[name])
        expect(fields.has('lastSeen')).toBe(true)
        expect(fields.get('lastSeen')).toEqual([])
        expect(fields.get('senders')).toEqual(['senderId', 'lastSeen', 'lastSeenSource'])
    })
})
