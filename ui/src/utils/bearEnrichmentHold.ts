import gql from 'graphql-tag'
import graphqlClient from './graphql'

export const BEAR_HOLD_LABEL = 'Waiting for BEAR'
export const BEAR_HOLD_MESSAGE = "Waiting for BEAR, which isn't set up in this organization"
export const BEAR_HOLD_DETAIL = 'This installation holds SBOMs for BEAR enrichment (ENRICHMENT_PENDING_IF_NOT_CONFIGURED), so they are not enriched or sent to Dependency-Track until BEAR is set up.'
export const BEAR_HOLD_TITLE = `${BEAR_HOLD_MESSAGE}. ${BEAR_HOLD_DETAIL}`
export const BEAR_HOLD_ADMIN_LINK = 'Set up BEAR'
export const BEAR_HOLD_NON_ADMIN = 'An organization admin can set it up in Organization settings, Integrations.'

export const ENRICHMENT_WAITS_FOR_BEAR_QUERY = gql`
    query enrichmentWaitsForBear($org: ID!) {
        enrichmentWaitsForBear(org: $org)
    }`

/** FDAW-540: true / false as the server answers; null when it gave neither or the read failed. Never rejects. */
export async function loadEnrichmentWaitsForBear (orgUuid: string, client: any = graphqlClient): Promise<boolean | null> {
    if (!orgUuid) return null
    try {
        const resp = await client.query({ query: ENRICHMENT_WAITS_FOR_BEAR_QUERY, variables: { org: orgUuid }, fetchPolicy: 'network-only' })
        const v = resp?.data?.enrichmentWaitsForBear
        return v === true ? true : v === false ? false : null
    } catch (err) {
        // A backend without the query (CE until the ce-sync, an older Pro), a reader without organization read: the page reads as before.
        console.error('Could not load whether enrichment waits for BEAR', err)
        return null
    }
}

/** Whether the page says the BEAR wait: the server said true and at least one of the artifacts is enrichment PENDING. */
export function waitsForBear (artifacts: any[] | null | undefined, hold: boolean | null | undefined): boolean {
    return hold === true && (artifacts || []).some((a) => a?.enrichmentStatus === 'PENDING')
}
