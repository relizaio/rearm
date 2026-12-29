import { beforeEach, describe, expect, it, vi } from 'vitest'
import { validate } from 'graphql'
import { flushPromises } from '@vue/test-utils'
import { proSchema } from './schemaDriftSupport'
import {
    FIELD_UNKNOWN, NEXT_TRY, OTHER_ERROR, SINCE, answeringClient, status
} from '../components/findingsStatisticsTestSupport'

let answer: (name: string, variables: any) => any
const { client, requests } = answeringClient((name, variables) => answer(name, variables))
vi.mock('./graphql', () => ({ default: client }))
const { FINDINGS_STATISTICS_STATUS_QUERY, dayNoticeText, fetchStatisticsCheck, notCurrentText, useStatisticsCheck } = await import('./findingsStatistics')

beforeEach(() => {
    requests.length = 0
    vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe('the request for the status of the findings statistics', () => {
    it('asks for three fields and no other', async () => {
        answer = () => status('CURRENT')
        await fetchStatisticsCheck('o1', 'p1')
        expect(requests).toEqual([{ name: 'findingsStatisticsStatus', variables: { orgUuid: 'o1', perspectiveUuid: 'p1' },
            fields: ['freshness', 'notCurrentSince', 'nextTry'] }])
    })

    it.runIf(proSchema)('is valid on the Pro schema', () => {
        expect(validate(proSchema!, FINDINGS_STATISTICS_STATUS_QUERY).map(e => e.message)).toEqual([])
    })

    it('is not answered from the cache', async () => {
        answer = () => status('NOT_CURRENT', { notCurrentSince: SINCE })
        expect((await fetchStatisticsCheck('o1')).freshness).toBe('NOT_CURRENT')
        answer = () => status('CURRENT')
        expect((await fetchStatisticsCheck('o1')).freshness).toBe('CURRENT')
        expect(requests).toHaveLength(2)
    })

    it.each([
        ['a backend without the field', () => FIELD_UNKNOWN, 'UNSUPPORTED'],
        ['a server error', () => OTHER_ERROR, 'UNCHECKED'],
        ['a refusal', () => ({ errors: [{ message: 'Not authorized' }] }), 'UNCHECKED'],
        ['another field that is unknown', () => ({ errors: [{ message: "Field 'nextTry' in type 'FindingsStatisticsStatus' is undefined",
            extensions: { classification: 'ValidationError' } }] }), 'UNCHECKED'],
        ['HTTP 400 without a reason', () => Promise.reject(Object.assign(new Error('Bad Request'), { statusCode: 400 })), 'UNCHECKED'],
        ['no connection', () => Promise.reject(new TypeError('Failed to fetch')), 'UNCHECKED']
    ])('%s', async (_name, result, freshness) => {
        answer = result
        expect(await fetchStatisticsCheck('o1')).toEqual({ freshness })
    })
})

describe('the status of a chart or a list', () => {
    it('is the answer to the newest request, and is empty until a new organization or perspective is answered', async () => {
        const waiting: ((v: any) => void)[] = []
        answer = () => new Promise(resolve => waiting.push(resolve))
        const { check, load, clear } = useStatisticsCheck()
        load('o1', 'default')
        load('o1', 'p1')
        await flushPromises()
        expect(requests.map(r => r.variables)).toEqual([{ orgUuid: 'o1' }, { orgUuid: 'o1', perspectiveUuid: 'p1' }])
        waiting[1](status('CURRENT'))
        await flushPromises()
        waiting[0](status('NOT_COMPUTED'))
        await flushPromises()
        expect(check.value?.freshness).toBe('CURRENT')

        load('o1', 'p1')
        await flushPromises()
        expect(check.value?.freshness, 'asked again for the same perspective').toBe('CURRENT')
        load('o2')
        expect(check.value, 'asked for another organization').toBeNull()
        clear()
        waiting[2](status('NOT_COMPUTED'))
        waiting[3](status('NOT_COMPUTED'))
        await flushPromises()
        expect(check.value, 'cleared while a request was open').toBeNull()
    })
})

describe('the texts', () => {
    it('write midnight as 00:00:00', () => {
        expect(notCurrentText({ notCurrentSince: SINCE, nextTry: NEXT_TRY }, 'X.')).toContain('Next attempt: 2026-12-30, 00:00:00.')
    })

    it('say nothing about a day in the past that has numbers', () => {
        const check = { freshness: 'NOT_CURRENT' as const, notCurrentSince: SINCE, nextTry: null }
        expect(dayNoticeText(check, { hasRow: true, isPresentDay: false })).toBe('')
        expect(dayNoticeText(check, { hasRow: true, isPresentDay: true })).not.toBe('')
        expect(dayNoticeText(null, { hasRow: false, isPresentDay: true })).toBe('')
    })
})
