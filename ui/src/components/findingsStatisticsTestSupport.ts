import { ApolloClient, ApolloLink, InMemoryCache, Observable } from '@apollo/client/core'

/**
 * TEST-ONLY: a real GraphQL client whose requests are answered by the test, so that the cache and the form of an error are
 * those of the application. `requests` has every request that reached the backend.
 */
export function answeringClient (answer: (name: string, variables: any) => any) {
    const requests: { name: string, variables: any, fields: string[] }[] = []
    const link = new ApolloLink(operation => new Observable(observer => {
        const root: any = (operation.query.definitions[0] as any).selectionSet.selections[0]
        const fields = (root.selectionSet?.selections ?? []).map((f: any) => f.name.value).filter((f: string) => f !== '__typename')
        const name = operation.operationName ?? ''
        requests.push({ name, variables: operation.variables, fields })
        Promise.resolve(answer(name, operation.variables)).then(result => {
            observer.next(result)
            observer.complete()
        }, err => observer.error(err))
    }))
    const client = new ApolloClient({ link, cache: new InMemoryCache({}) })
    return { client, requests, asked: (name: string) => requests.filter(r => r.name === name) }
}

export const SINCE = new Date(2026, 11, 28, 14, 5).toISOString()
export const NEXT_TRY = new Date(2026, 11, 30).toISOString()
export const status = (freshness: string, over: Record<string, unknown> = {}) =>
    ({ data: { findingsStatisticsStatus: { freshness, notCurrentSince: null, nextTry: null, ...over } } })

export const FIELD_UNKNOWN = { errors: [{
    message: "Validation error (FieldUndefined@[findingsStatisticsStatus]) : Field 'findingsStatisticsStatus' in type 'Query' is undefined",
    extensions: { classification: 'ValidationError' }
}] }
export const OTHER_ERROR = { errors: [{ message: 'Internal server error (ref 3f9a1c2e)', extensions: { classification: 'INTERNAL_ERROR' } }] }

export const HOME_TEXT = 'Findings statistics have not been fully updated since 2026-12-28, 14:05:00. '
    + 'The chart and the list may be out of date or incomplete. If this does not change, contact your ReARM administrator.'
export const HOME_TEXT_NEXT_TRY = 'Findings statistics have not been fully updated since 2026-12-28, 14:05:00. '
    + 'The chart and the list may be out of date or incomplete. Next attempt: 2026-12-30, 00:00:00. '
    + 'If this does not change, contact your ReARM administrator.'
export const ANALYSIS_TEXT = 'Findings statistics have not been fully updated since 2026-12-28, 14:05:00. '
    + 'New findings may be missing in this list. Next attempt: 2026-12-30, 00:00:00. '
    + 'If this does not change, contact your ReARM administrator.'
export const NOT_COMPUTED = 'Findings statistics have not been computed yet. They appear after the next scheduled update.'
export const NOT_COMPUTED_FOR_DAY = 'No findings statistics were computed for this day.'
export const UNCHECKED = 'It could not be checked whether the findings statistics are up to date.'
