// @vitest-environment happy-dom
//
// The same-agent rule on the task page (task TPF-390, design 3.9, T-5365 to T-5368): the banner that says why a
// queued task is not being taken, in the server's words; the person's allowance from it, with a required reason;
// the line for an allowance that stands; the badge on a sign-off made under one; the status row's words.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { NAlert } from 'naive-ui'
import TaskNotTaken from './TaskNotTaken.vue'
import TaskHops from './TaskHops.vue'
import TaskHistory from './TaskHistory.vue'
import { richTask } from './taskFixtures'
import { allowanceBadge, allowSameAgentPayload, notTakenBanner, offersAllowSameAgent, standingAllowanceLine } from '@/utils/agentSameAgent'
import { statusRowWords, ts } from '@/utils/agentTaskFormat'

vi.mock('vuex', () => ({ useStore: () => ({ dispatch: vi.fn(), getters: {} }) }))

const signedAt = '2026-12-11T23:46:00Z'
const grantedAt = '2026-12-12T14:05:00Z'
const barredMessage = 'Not being taken: the only active tester seat belongs to the agent that made the last sign-off'
    + ` (tester, ${signedAt}), and tester requires a distinct agent. The coordinator seat or a person with write access`
    + ' to the board can allow it (rearm agent task allow-same-agent), or a seat of another agent can take it.'
const noSeatMessage = 'Not being taken: no tester seat has polled this board in the last 15 minutes.'
const seat = { kind: 'SESSION', uuid: 's-seat', name: 'coordinator-seat' }
const person = { kind: 'USER', uuid: 'u1', name: 'pavel@example.org' }

const notTaken = (over: Record<string, any> = {}) => ({ reason: 'SAME_AGENT_BARRED', role: 'tester', queuedSince: '2026-12-12T14:01:14Z',
    barStands: true, lastSignOffRole: 'tester', lastSignOffAt: signedAt, alertedAt: null, message: barredMessage, ...over })
const queued = (over: Record<string, any> = {}) => richTask({ key: 'TPF-361', status: 'QUEUED', role: 'tester', hold: null,
    notTaken: notTaken(), sameAgentAllowance: null, ...over })
const allowance = (over: Record<string, any> = {}) => ({ role: 'tester', roleUuid: 'r-tester', agent: 'a2', againstSignedOffAt: signedAt,
    grantedBy: seat, grantedAt, reason: 'the operator asked for more testing', ...over })

const mounted: any[] = []
afterEach(() => { while (mounted.length) mounted.pop().unmount() })
const keep = (w: any) => { mounted.push(w); return w }
const banner = (task: any, canOperate = true) => keep(mount(TaskNotTaken, { props: { task, canOperate } }))
const words = (el: any) => el.text().replace(/\s+/g, ' ').trim()

describe('T-5365 the banner says why a queued task is not being taken, in the server\'s words', () => {
    it('renders nothing when notTaken is null', () => {
        const w = banner(queued({ notTaken: null }))
        expect(w.find('[data-testid="task-not-taken"]').exists()).toBe(false)
        expect(w.find('[data-testid="allow-same-agent"]').exists()).toBe(false)
        expect(w.text()).toBe('')
        expect(notTakenBanner(queued({ notTaken: null }))).toBeNull()
        expect(notTakenBanner({})).toBeNull()
    })

    it('renders an info banner with the served message for SAME_AGENT_BARRED', () => {
        const w = banner(queued())
        const alert = w.find('[data-testid="task-not-taken"]')
        expect(alert.exists()).toBe(true)
        expect(w.findComponent(NAlert).props('type')).toBe('info')
        expect(w.find('[data-testid="not-taken-message"]').text()).toBe(barredMessage)
        expect(notTakenBanner(queued())).toEqual({ reason: 'SAME_AGENT_BARRED', message: barredMessage })
    })

    it('renders an info banner with the served message for NO_ACTIVE_SEAT', () => {
        const t = queued({ notTaken: notTaken({ reason: 'NO_ACTIVE_SEAT', barStands: false, message: noSeatMessage }) })
        const w = banner(t)
        expect(w.findComponent(NAlert).props('type')).toBe('info')
        expect(w.find('[data-testid="not-taken-message"]').text()).toBe(noSeatMessage)
    })
})

describe('T-5366 the allowance from the banner', () => {
    it('offers the button only with board write and barStands', () => {
        const rows: [boolean, boolean, boolean][] = [[true, true, true], [true, false, false], [false, true, false], [false, false, false]]
        for (const [barStands, canOperate, shown] of rows) {
            const t = queued({ notTaken: notTaken({ barStands }) })
            expect(banner(t, canOperate).find('[data-testid="allow-same-agent"]').exists(), `${barStands} ${canOperate}`).toBe(shown)
            expect(offersAllowSameAgent(t, canOperate)).toBe(shown)
        }
        // NO_ACTIVE_SEAT with barStands: opening the usual seat would not help, so the allowance is offered there too.
        const noSeat = queued({ notTaken: notTaken({ reason: 'NO_ACTIVE_SEAT', barStands: true, message: noSeatMessage }) })
        expect(banner(noSeat).find('[data-testid="allow-same-agent"]').exists()).toBe(true)
        expect(offersAllowSameAgent(queued({ notTaken: null }), true)).toBe(false)
    })

    it('opens a form that cannot be sent with a blank reason', async () => {
        const w = banner(queued())
        await w.find('[data-testid="allow-same-agent"]').trigger('click')
        const send = w.find('[data-testid="allow-same-agent-send"]')
        expect(send.attributes('disabled')).toBeDefined()
        await w.find('[data-testid="allow-same-agent-reason"] textarea').setValue('   ')
        expect(w.find('[data-testid="allow-same-agent-send"]').attributes('disabled')).toBeDefined()
        await w.find('[data-testid="allow-same-agent-send"]').trigger('click')
        expect(w.emitted('allow-same-agent')).toBeUndefined()
        expect(allowSameAgentPayload(queued(), '  \n ')).toBeNull()
        expect(allowSameAgentPayload(queued(), null)).toBeNull()
    })

    it('sends the task and the trimmed reason', async () => {
        const t = queued()
        const w = banner(t)
        await w.find('[data-testid="allow-same-agent"]').trigger('click')
        await w.find('[data-testid="allow-same-agent-reason"] textarea').setValue('  the operator asked for more testing ')
        expect(w.find('[data-testid="allow-same-agent-send"]').attributes('disabled')).toBeUndefined()
        await w.find('[data-testid="allow-same-agent-send"]').trigger('click')
        const sent = w.emitted('allow-same-agent') as any[][]
        expect(sent).toHaveLength(1)
        expect(sent[0][0].task.uuid).toBe('t1')
        expect(sent[0][0].reason).toBe('the operator asked for more testing')
    })

    it('cancel closes the form and clears the reason; another task starts closed', async () => {
        const w = banner(queued())
        await w.find('[data-testid="allow-same-agent"]').trigger('click')
        await w.find('[data-testid="allow-same-agent-reason"] textarea').setValue('why')
        await w.find('[data-testid="allow-same-agent-cancel"]').trigger('click')
        expect(w.find('[data-testid="allow-same-agent-form"]').exists()).toBe(false)
        await w.find('[data-testid="allow-same-agent"]').trigger('click')
        expect((w.find('[data-testid="allow-same-agent-reason"] textarea').element as HTMLTextAreaElement).value).toBe('')
        await w.setProps({ task: queued({ uuid: 't2' }) })
        await nextTick()
        expect(w.find('[data-testid="allow-same-agent-form"]').exists()).toBe(false)
    })

    it('shows a standing allowance on a QUEUED task as one line, and none otherwise', () => {
        const t = queued({ notTaken: null, sameAgentAllowance: allowance() })
        const line = 'The agent of the last sign-off may take tester again: allowed by coordinator-seat, the operator asked for more testing'
        expect(standingAllowanceLine(t)).toBe(line)
        expect(banner(t).find('[data-testid="same-agent-standing"]').text()).toBe(line)
        expect(standingAllowanceLine(queued({ status: 'ASSIGNED', sameAgentAllowance: allowance() }))).toBeNull()
        expect(standingAllowanceLine(queued())).toBeNull()
        expect(banner(queued()).find('[data-testid="same-agent-standing"]').exists()).toBe(false)
    })
})

describe('T-5367 the sign-off badge', () => {
    const hops = (t: any) => keep(mount(TaskHops, { props: { task: t, agentNames: {} } }))
    const withAllowance = () => richTask({
        signOffs: [
            { role: 'tester', agent: 'a2', session: 's2', assignedAt: '2026-12-11T22:00:00Z', signedOffAt: signedAt, outcome: 'PASSED',
                note: 'first pass', reviewedBy: null, outputs: [], sameAgentAllowance: null },
            { role: 'tester', agent: 'a2', session: 's2', assignedAt: '2026-12-12T14:10:00Z', signedOffAt: '2026-12-12T15:00:00Z',
                outcome: 'PASSED', note: 'more testing', reviewedBy: null, outputs: [], sameAgentAllowance: allowance({ grantedBy: person }) },
        ],
    })

    it('carries the badge with who, when and why on the sign-off made under an allowance only', () => {
        const w = hops(withAllowance())
        const tags = w.findAll('[data-testid="hop-same-agent"]')
        expect(tags).toHaveLength(1)
        expect(tags[0].text()).toBe('same agent allowed')
        const detail = `allowed by pavel@example.org, ${ts(grantedAt)}: the operator asked for more testing`
        expect(tags[0].attributes('title')).toBe(detail)
        const rows = w.findAll('.hist__row').filter((r: any) => r.text().includes('more testing') || r.text().includes('first pass'))
        expect(rows.find((r: any) => r.text().includes('first pass'))?.find('[data-testid="hop-same-agent"]').exists()).toBe(false)
        expect(allowanceBadge(withAllowance().signOffs[1])).toEqual({ label: 'same agent allowed', detail })
        expect(allowanceBadge(withAllowance().signOffs[0])).toBeNull()
        expect(allowanceBadge({})).toBeNull()
    })

    it('reads a blind copy without placeholders', () => {
        expect(allowanceBadge({ sameAgentAllowance: { role: 'tester' } })).toEqual({ label: 'same agent allowed', detail: 'allowed' })
    })
})

describe('T-5368 the status row of an allowance', () => {
    const row = { from: 'QUEUED', to: 'QUEUED', at: '2026-12-12T14:05:00Z', trigger: 'ALLOW_SAME_AGENT', actor: seat,
        note: `tester, same agent as the sign-off of ${signedAt}: the operator asked for more testing` }

    it('names the allowance, the actor and the note', () => {
        const words = statusRowWords(row)
        expect(words.arrow).toBe('queued → queued')
        expect(words.trigger).toBe('same agent allowed')
        expect(words.routing).toBeNull()
        expect(words.allowance).toBe(`same agent allowed by coordinator-seat: ${row.note}`)
        expect(statusRowWords({ ...row, actor: null, note: null }).allowance).toBe('same agent allowed')
    })

    it('renders an unknown trigger as today', () => {
        const unknown = statusRowWords({ from: 'QUEUED', to: 'QUEUED', trigger: 'SOME_NEW_TRIGGER', actor: person, note: 'n' })
        expect(unknown).toEqual({ arrow: 'queued → queued', routing: null, trigger: 'some new trigger', allowance: null })
        expect(statusRowWords({ from: 'QUEUED', to: 'ON_HOLD', trigger: 'HOLD' }).allowance).toBeNull()
    })

    it('shows the row in the status history with the actor and the note', () => {
        const t = richTask({ statusHistory: [...richTask().statusHistory, row] })
        const w = keep(mount(TaskHistory, { props: { task: t } }))
        const r = w.findAll('.shist__row').at(-1)!
        expect(r.find('.shist__trig').text()).toBe('same agent allowed')
        expect(r.find('.shist__trig').attributes('title')).toBe(`same agent allowed by coordinator-seat: ${row.note}`)
        expect(words(r)).toContain('coordinator-seat')
        expect(words(r)).toContain('the operator asked for more testing')
        const first = w.findAll('.shist__row')[1]
        expect(first.find('.shist__trig').text()).toBe('authorize')
        expect(first.find('.shist__trig').attributes('title')).toBeUndefined()
    })
})
