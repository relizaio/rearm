import gql from 'graphql-tag'
import { ref } from 'vue'
import graphqlClient from './graphql'
import { graphqlErrorsOf } from './graphqlDriftFallback'

// The pages that read the daily findings statistics of an organization or a perspective ask whether these are current,
// and say so where they are not. This module has the request and the texts.

export type StatisticsFreshness = 'CURRENT' | 'NOT_CURRENT' | 'NOT_COMPUTED'

export interface FindingsStatisticsStatus {
    freshness: StatisticsFreshness
    notCurrentSince: string | null
    nextTry: string | null
}

/** UNSUPPORTED: the backend does not have the query, the pages say nothing. UNCHECKED: the query failed. */
export type StatisticsCheck = FindingsStatisticsStatus | { freshness: 'UNSUPPORTED' | 'UNCHECKED' }

export interface StatisticsNotice {
    type: 'info' | 'warning'
    text: string
}

export const FINDINGS_STATISTICS_STATUS_QUERY = gql`
    query findingsStatisticsStatus($orgUuid: ID!, $perspectiveUuid: ID) {
        findingsStatisticsStatus(orgUuid: $orgUuid, perspectiveUuid: $perspectiveUuid) {
            freshness
            notCurrentSince
            nextTry
        }
    }`

export const HOME_CONSEQUENCE = 'The chart and the list may be out of date or incomplete.'
export const ANALYSIS_CONSEQUENCE = 'New findings may be missing in this list.'
export const NOT_COMPUTED_TEXT = 'Findings statistics have not been computed yet. They appear after the next scheduled update.'
export const NOT_COMPUTED_FOR_DAY_TEXT = 'No findings statistics were computed for this day.'
export const UNCHECKED_TEXT = 'It could not be checked whether the findings statistics are up to date.'

// hourCycle, because with hour12: false older browsers write midnight as 24:00:00
const dateAndTime = (iso: string) => new Date(iso).toLocaleString('en-CA', { hourCycle: 'h23' })

export function notCurrentText (status: Pick<FindingsStatisticsStatus, 'notCurrentSince' | 'nextTry'>, consequence: string): string {
    const since = status.notCurrentSince ? ` since ${dateAndTime(status.notCurrentSince)}` : ''
    const nextTry = status.nextTry ? ` Next attempt: ${dateAndTime(status.nextTry)}.` : ''
    return `Findings statistics have not been fully updated${since}. ${consequence}${nextTry}`
        + ' If this does not change, contact your ReARM administrator.'
}

/** The notice above a chart or a list; when that is empty, it replaces the sentence that nothing was found. */
export function homeNotice (check: StatisticsCheck | null, isEmpty: boolean): StatisticsNotice | null {
    if (check?.freshness === 'NOT_CURRENT') return { type: 'warning', text: notCurrentText(check, HOME_CONSEQUENCE) }
    if (!isEmpty) return null
    if (check?.freshness === 'NOT_COMPUTED') return { type: 'info', text: NOT_COMPUTED_TEXT }
    if (check?.freshness === 'UNCHECKED') return { type: 'warning', text: UNCHECKED_TEXT }
    return null
}

/** The notice in the view of one day. The present day can have numbers that are old, a day in the past cannot. */
export function dayNoticeText (check: StatisticsCheck | null, day: { hasRow: boolean, isPresentDay: boolean }): string {
    if (check?.freshness === 'CURRENT') return day.hasRow ? '' : NOT_COMPUTED_FOR_DAY_TEXT
    if (day.hasRow && !day.isPresentDay) return ''
    return homeNotice(check, !day.hasRow)?.text ?? ''
}

/** The notice above the list of Finding Analysis. That list also has findings that do not come from the statistics. */
export function analysisNotice (check: StatisticsCheck | null, hasFindingsOfToday: boolean): StatisticsNotice | null {
    if (check?.freshness === 'NOT_CURRENT') return { type: 'warning', text: notCurrentText(check, ANALYSIS_CONSEQUENCE) }
    return homeNotice(check, check?.freshness === 'NOT_COMPUTED' || !hasFindingsOfToday)
}

/** True when the backend answered that it does not have the query, and for no other error. */
export function isStatusQueryUnknown (err: unknown): boolean {
    return graphqlErrorsOf(err).some((e: any) =>
        /Field 'findingsStatisticsStatus'.* is undefined/.test(String(e?.message ?? '')))
}

export async function fetchStatisticsCheck (orgUuid: string, perspectiveUuid?: string): Promise<StatisticsCheck> {
    try {
        const response = await graphqlClient.query<{ findingsStatisticsStatus: FindingsStatisticsStatus }>({
            query: FINDINGS_STATISTICS_STATUS_QUERY,
            variables: { orgUuid, ...(perspectiveUuid ? { perspectiveUuid } : {}) },
            fetchPolicy: 'no-cache'
        })
        return response.data?.findingsStatisticsStatus ?? { freshness: 'UNCHECKED' }
    } catch (err: unknown) {
        if (isStatusQueryUnknown(err)) return { freshness: 'UNSUPPORTED' }
        console.error('Error fetching the status of the findings statistics:', err)
        return { freshness: 'UNCHECKED' }
    }
}

/** The status that belongs to one chart or list. `check` is null until the first answer for an organization or perspective. */
export function useStatisticsCheck () {
    const check = ref<StatisticsCheck | null>(null)
    let scope = ''
    let newestRead = 0

    async function load (orgUuid: string, perspectiveUuid?: string) {
        const read = ++newestRead
        const perspective = perspectiveUuid === 'default' ? undefined : perspectiveUuid
        const newScope = `${orgUuid}/${perspective ?? ''}`
        if (newScope !== scope) check.value = null
        scope = newScope
        const answer = await fetchStatisticsCheck(orgUuid, perspective)
        if (read === newestRead) check.value = answer
    }

    function clear () {
        newestRead++
        scope = ''
        check.value = null
    }

    return { check, load, clear }
}
