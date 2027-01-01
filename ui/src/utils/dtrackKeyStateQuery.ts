import gql from 'graphql-tag'
import type { FetchPolicy } from '@apollo/client'
import graphqlClient from './graphql'
import type { DtrackKeyState } from './dtrackKeyState'

/**
 * FDAW-583 (FDAW-541 R-4): the one read of the organization's Dependency-Track key state, shared by the
 * organization integrations page and the release page. Kept apart from dtrackKeyState.ts, which imports
 * nothing, so its specs need no graphql mock.
 */
export const DTRACK_KEY_STATE_QUERY = gql`
    query dependencyTrackKeyState($org: ID!) {
        dependencyTrackKeyState(org: $org) { rejected httpStatus rejectedAt during message scanMessage }
    }`

/**
 * The key state as the server answers it; null for an empty org, a missing field, or a failed read (a backend
 * without the query, a reader without organization read). Never rejects.
 */
export async function fetchDtrackKeyState (orgUuid: string, fetchPolicy: FetchPolicy, client: any = graphqlClient): Promise<DtrackKeyState | null> {
    if (!orgUuid) return null
    try {
        const resp = await client.query({ query: DTRACK_KEY_STATE_QUERY, variables: { org: orgUuid }, fetchPolicy })
        return resp?.data?.dependencyTrackKeyState ?? null
    } catch (err) {
        console.error('Could not load the Dependency-Track key state', err)
        return null
    }
}
