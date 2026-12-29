// @vitest-environment happy-dom
//
// The notice at the chart of findings over time and in the view of a day, with the status query answered by the test.
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import {
    FIELD_UNKNOWN, HOME_TEXT, HOME_TEXT_NEXT_TRY, NEXT_TRY, NOT_COMPUTED, NOT_COMPUTED_FOR_DAY, OTHER_ERROR, SINCE, UNCHECKED,
    answeringClient, status
} from './findingsStatisticsTestSupport'

const NOTHING = 'No findings reported for the last 60 days'
const TODAY = new Date().toISOString().split('T')[0]
const PAST = '2026-11-02'
const POINTS = [{ __typename: 'P', createdDate: '2026-11-02T00:00:00Z', num: 3, type: 'High Vulnerabilities' }]
const ROW = { __typename: 'M', vulnerabilityDetails: [{ __typename: 'V', purl: 'pkg:npm/a@1', vulnId: 'CVE-2099-0001', severity: 'HIGH',
    analysisState: null, analysisDate: null, attributedAt: null, knownExploited: false, aliases: [], sources: [], severities: [] }],
violationDetails: [], weaknessDetails: [] }

const TWO = { ...ROW, vulnerabilityDetails: [...ROW.vulnerabilityDetails, { ...ROW.vulnerabilityDetails[0], vulnId: 'CVE-2099-0002' }] }

const answers = { status: null as any, points: [] as any[], row: null as any }
const { client, requests, asked } = answeringClient(name => {
    if (name === 'findingsStatisticsStatus') return answers.status
    if (name.startsWith('findingsPerDay')) return answers.row instanceof Promise ? answers.row : { data: { [name]: answers.row } }
    if (name === 'computeAnalyticsMetricsForDate') return { data: { [name]: { __typename: 'M', lastScanned: null } } }
    return { data: { [name]: answers.points } }
})
const route = reactive({ query: {} as Record<string, string> })
vi.mock('@/utils/graphql', () => ({ default: client }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }) }))
vi.mock('vuex', () => ({ useStore: () => ({ getters: { myorg: { uuid: 'o1' }, myuser: { isGlobalAdmin: true } } }) }))
vi.mock('vue-router', () => ({ useRoute: () => route }))
vi.mock('vega-embed', () => ({ default: vi.fn(async () => ({ view: { addEventListener: vi.fn() } })) }))
vi.mock('./OrganizationChangelogView.vue', () => ({ default: { name: 'OrganizationChangelogView', render: () => null } }))
vi.mock('./VulnerabilityModal.vue', () => ({ default: { name: 'VulnerabilityModal',
    props: ['show', 'data', 'loading', 'notice', 'onRefreshAction'], render: () => null } }))

const { default: Chart } = await import('./FindingsOverTimeChart.vue')

const SCOPES = [
    ['the organization', { type: 'ORGANIZATION', orgUuid: 'o1' }, { orgUuid: 'o1' }],
    ['a perspective', { type: 'PERSPECTIVE', orgUuid: 'o1', perspectiveUuid: 'p1' }, { orgUuid: 'o1', perspectiveUuid: 'p1' }]
] as const

async function open (props: any) {
    const w: any = mount(Chart, { props, global: { stubs: { RouterLink: true } }, attachTo: document.body })
    await flushPromises()
    return w
}
const notice = (w: any) => w.find('[data-testid="chart-statistics-notice"]')
const day = (w: any) => w.findComponent({ name: 'VulnerabilityModal' }).props()

enableAutoUnmount(afterEach)
beforeEach(async () => {
    document.body.innerHTML = ''
    requests.length = 0
    await client.clearStore()
    route.query = {}
    Object.assign(answers, { status: status('CURRENT'), points: [], row: null })
    vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe.each(SCOPES)('the chart of %s', (_name, props, variables) => {
    it('asks for its status once, with the three fields', async () => {
        const w = await open(props)
        expect(asked('findingsStatisticsStatus')).toEqual([{ name: 'findingsStatisticsStatus', variables,
            fields: ['freshness', 'notCurrentSince', 'nextTry'] }])
    })

    it.each([
        ['CURRENT', status('CURRENT'), '', ''],
        ['NOT_CURRENT', status('NOT_CURRENT', { notCurrentSince: SINCE }), HOME_TEXT, HOME_TEXT],
        ['NOT_CURRENT with a next attempt', status('NOT_CURRENT', { notCurrentSince: SINCE, nextTry: NEXT_TRY }), HOME_TEXT_NEXT_TRY, HOME_TEXT_NEXT_TRY],
        ['NOT_COMPUTED', status('NOT_COMPUTED'), NOT_COMPUTED, ''],
        ['a backend without the query', FIELD_UNKNOWN, '', ''],
        ['another error', OTHER_ERROR, UNCHECKED, '']
    ])('%s', async (_state, answer, whenEmpty, withPoints) => {
        answers.status = answer
        const empty = await open(props)
        expect(notice(empty).exists() ? notice(empty).text() : '').toBe(whenEmpty)
        expect(empty.text().includes(NOTHING)).toBe(whenEmpty === '')

        await client.clearStore()
        answers.points = POINTS
        const filled = await open(props)
        expect(notice(filled).exists() ? notice(filled).text() : '').toBe(withPoints)
        expect(filled.find('#findingsOverTimeVis').exists()).toBe(true)
        expect(filled.text()).not.toContain(NOTHING)
    })
})

describe('the chart', () => {
    it('does not say that nothing was found before the status is known', async () => {
        let resolve: (v: any) => void = () => {}
        answers.status = new Promise(r => { resolve = r })
        const w = await open(SCOPES[0][1])
        expect(w.text()).not.toContain(NOTHING)
        expect(w.find('.n-skeleton').exists()).toBe(true)
        resolve(status('CURRENT'))
        await flushPromises()
        expect(w.text()).toContain(NOTHING)
    })

    it('reads its numbers again with its status, for the same dates too', async () => {
        const dates = { dateFrom: new Date('2026-11-01T00:00:00Z'), dateTo: new Date('2026-12-29T00:00:00Z') }
        const w = await open({ ...SCOPES[0][1], ...dates })
        expect(w.text()).toContain(NOTHING)
        await w.setProps({ ...SCOPES[1][1] })
        await flushPromises()
        answers.points = POINTS
        await w.setProps({ ...SCOPES[0][1], perspectiveUuid: '' })
        await flushPromises()
        expect(w.text()).not.toContain(NOTHING)
        await w.setProps({ ...SCOPES[1][1] })
        await flushPromises()
        expect(w.text()).not.toContain(NOTHING)
        expect(asked('findingsStatisticsStatus')).toHaveLength(4)
    })

    it('asks again for another perspective', async () => {
        const w = await open(SCOPES[1][1])
        await w.setProps({ perspectiveUuid: 'p2' })
        await flushPromises()
        expect(asked('findingsStatisticsStatus').map(r => r.variables.perspectiveUuid)).toEqual(['p1', 'p2'])
    })

    it.each([
        ['COMPONENT', { type: 'COMPONENT', orgUuid: 'o1', componentUuid: 'c1' }],
        ['BRANCH', { type: 'BRANCH', orgUuid: 'o1', branchUuid: 'b1' }]
    ])('of a %s does not ask, neither does its day', async (_type, props) => {
        answers.status = status('NOT_CURRENT', { notCurrentSince: SINCE })
        route.query = { display: 'findingsPerDay', date: TODAY }
        const w = await open(props)
        expect(asked('findingsStatisticsStatus')).toEqual([])
        expect(w.text()).toContain(NOTHING)
        expect(day(w)).toMatchObject({ show: true, notice: '', loading: false, data: [] })
    })
})

describe.each(SCOPES)('the view of a day of %s', (_name, props) => {
    const old = status('NOT_CURRENT', { notCurrentSince: SINCE })
    it.each([
        ['today, NOT_CURRENT, no row', TODAY, old, null, HOME_TEXT],
        ['today, NOT_CURRENT, a row', TODAY, old, ROW, HOME_TEXT],
        ['a past day, NOT_CURRENT, no row', PAST, old, null, HOME_TEXT],
        ['a past day, NOT_CURRENT, a row', PAST, old, ROW, ''],
        ['a past day, NOT_COMPUTED, no row', PAST, status('NOT_COMPUTED'), null, NOT_COMPUTED],
        ['a past day, NOT_COMPUTED, a row', PAST, status('NOT_COMPUTED'), ROW, ''],
        ['a past day, CURRENT, no row', PAST, status('CURRENT'), null, NOT_COMPUTED_FOR_DAY],
        ['today, CURRENT, a row', TODAY, status('CURRENT'), ROW, ''],
        ['a past day, a backend without the query, no row', PAST, FIELD_UNKNOWN, null, ''],
        ['a past day, another error, no row', PAST, OTHER_ERROR, null, UNCHECKED],
        ['today, another error, a row', TODAY, OTHER_ERROR, ROW, '']
    ])('%s', async (_case, date, answer, row, text) => {
        Object.assign(answers, { status: answer, row })
        route.query = { display: 'findingsPerDay', date }
        const w = await open(props)
        expect(day(w)).toMatchObject({ show: true, notice: text, loading: false })
        expect(day(w).data).toHaveLength(row ? 1 : 0)
    })

    it('does not keep that a day has no numbers, nor the findings of another day', async () => {
        const w = await open(props)
        const openDay = async (date: string) => {
            route.query = {}
            await flushPromises()
            route.query = { display: 'findingsPerDay', date }
            await flushPromises()
        }
        await openDay(PAST)
        expect(day(w).notice).toBe(NOT_COMPUTED_FOR_DAY)
        answers.row = ROW
        await openDay(PAST)
        expect(day(w)).toMatchObject({ notice: '' })
        expect(day(w).data).toHaveLength(1)
        answers.row = null
        await openDay('2026-11-03')
        expect(day(w).notice).toBe(NOT_COMPUTED_FOR_DAY)
        expect(day(w).data).toEqual([])
    })

    it('shows the present day as it is now, and an earlier day from the cache', async () => {
        const field = props.type === 'PERSPECTIVE' ? 'findingsPerDayByPerspective' : 'findingsPerDay'
        const w = await open(props)
        const openDay = async (date: string) => {
            route.query = {}
            await flushPromises()
            route.query = { display: 'findingsPerDay', date }
            await flushPromises()
        }
        Object.assign(answers, { status: old, row: ROW })
        await openDay(PAST)
        await openDay(TODAY)
        expect(day(w).notice).toBe(HOME_TEXT)
        expect(day(w).data).toHaveLength(1)
        Object.assign(answers, { status: status('CURRENT'), row: TWO })
        await openDay(TODAY)
        expect(day(w).notice).toBe('')
        expect(day(w).data).toHaveLength(2)
        await openDay(PAST)
        expect(day(w).data).toHaveLength(1)
        expect(asked(field).map(r => r.variables.date)).toEqual([PAST, TODAY, TODAY])
    })

    it('does not show the last answer of the present day as the finished day', async () => {
        vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-12-29T23:50:00Z') })
        try {
            answers.row = ROW
            route.query = { display: 'findingsPerDay', date: '2026-12-29' }
            const before = await open(props)
            expect(day(before).data).toHaveLength(1)
            vi.setSystemTime(new Date('2026-12-30T00:10:00Z'))
            answers.row = TWO
            const after = await open(props)
            expect(day(after).data).toHaveLength(2)
        } finally {
            vi.useRealTimers()
        }
    })
})

describe('the view of a day', () => {
    const timeZone = process.env.TZ
    afterEach(() => {
        vi.useRealTimers()
        if (timeZone === undefined) delete process.env.TZ
        else process.env.TZ = timeZone
    })

    it('takes the present day in UTC, as the statistics do', async () => {
        process.env.TZ = 'America/New_York'
        vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-12-29T02:00:00Z') })
        expect(new Date().getDate()).toBe(28)
        Object.assign(answers, { status: status('NOT_CURRENT', { notCurrentSince: SINCE }), row: ROW })
        route.query = { display: 'findingsPerDay', date: '2026-12-29' }
        const today = await open(SCOPES[0][1])
        expect(day(today).notice).not.toBe('')
        route.query = { display: 'findingsPerDay', date: '2026-12-28' }
        const yesterday = await open(SCOPES[0][1])
        expect(day(yesterday).notice).toBe('')
    })

    it('is loading until both the day and the status are known', async () => {
        let answerStatus: (v: any) => void = () => {}
        let answerDay: (v: any) => void = () => {}
        answers.status = new Promise(r => { answerStatus = r })
        route.query = { display: 'findingsPerDay', date: PAST }
        const statusLast = await open(SCOPES[0][1])
        expect(day(statusLast)).toMatchObject({ notice: '', loading: true })
        answerStatus(status('CURRENT'))
        await flushPromises()
        expect(day(statusLast)).toMatchObject({ notice: NOT_COMPUTED_FOR_DAY, loading: false })

        await client.clearStore()
        answers.status = status('NOT_CURRENT', { notCurrentSince: SINCE })
        answers.row = new Promise(r => { answerDay = r })
        route.query = { display: 'findingsPerDay', date: TODAY }
        const dayLast = await open(SCOPES[0][1])
        expect(day(dayLast)).toMatchObject({ notice: '', loading: true })
        answerDay({ data: { findingsPerDay: ROW } })
        await flushPromises()
        expect(day(dayLast)).toMatchObject({ notice: HOME_TEXT, loading: false })
    })

    it('says nothing about the day when it could not be read', async () => {
        answers.row = Promise.reject(new TypeError('Failed to fetch'))
        route.query = { display: 'findingsPerDay', date: PAST }
        const w = await open(SCOPES[0][1])
        expect(day(w)).toMatchObject({ notice: '', loading: false, data: [] })
    })

    it('is read again after an administrator refreshed it', async () => {
        Object.assign(answers, { status: status('NOT_CURRENT', { notCurrentSince: SINCE }), row: ROW })
        route.query = { display: 'findingsPerDay', date: TODAY }
        const w = await open(SCOPES[0][1])
        expect(day(w).notice).toBe(HOME_TEXT)
        answers.status = status('CURRENT')
        answers.row = TWO
        day(w).onRefreshAction()
        await flushPromises()
        await flushPromises()
        expect(day(w).notice).toBe('')
        expect(day(w).data).toHaveLength(2)
    })
})
