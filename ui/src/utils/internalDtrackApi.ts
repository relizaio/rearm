import { ref } from 'vue'
import graphqlClient from './graphql'
import { isSchemaDriftError, sendOrWithoutAdditiveFields } from './graphqlDriftFallback'
import {
    DEPENDENCY_TRACK_ASSIGNMENT_QUERY, DEPENDENCY_TRACK_MOVE_CHECK_QUERY, INTERNAL_DTRACK_INSTANCES_QUERY, INTERNAL_DTRACK_UNASSIGNED_QUERY,
    type DependencyTrackInstance, type DependencyTrackMoveCheck, type InternalDtrackInstance, type InternalDtrackOrganization
} from './internalDtrack'

// The reads that tell whether an organization has chosen the internal Dependency-Track. Each is asked again without that by a
// backend that does not have it, and rejects when it cannot be read.

/** Counts the changes a page made to how its organization is scanned: the banner then asks again without a navigation. */
export const scanningChanges = ref(0)

/** What an organization is assigned to and whether it uses that, also from a backend without the last field. Rejects when it cannot be read. */
export async function readAssignment (org: string): Promise<DependencyTrackInstance | undefined> {
    const resp = await sendOrWithoutAdditiveFields(DEPENDENCY_TRACK_ASSIGNMENT_QUERY, query =>
        graphqlClient.query<{ dependencyTrackInstance: DependencyTrackInstance }>({ query, variables: { org }, fetchPolicy: 'no-cache' }))
    return resp.data?.dependencyTrackInstance
}

export async function readInternalInstances (): Promise<InternalDtrackInstance[]> {
    const resp = await sendOrWithoutAdditiveFields(INTERNAL_DTRACK_INSTANCES_QUERY, query =>
        graphqlClient.query<{ internalDependencyTrackInstances: InternalDtrackInstance[] }>({ query, fetchPolicy: 'no-cache' }))
    return resp.data!.internalDependencyTrackInstances
}

export async function readUnassignedOrganizations (): Promise<InternalDtrackOrganization[] | null> {
    const resp = await sendOrWithoutAdditiveFields(INTERNAL_DTRACK_UNASSIGNED_QUERY, query =>
        graphqlClient.query<{ internalDtrackUnassignedOrganizations: InternalDtrackOrganization[] }>({ query, fetchPolicy: 'no-cache' }))
    return resp.data?.internalDtrackUnassignedOrganizations ?? null
}

/**
 * The check, or UNSUPPORTED from a backend that does not have it: there the delete of an external integration still
 * takes the organization to the internal Dependency-Track. Rejects when it cannot be read.
 */
export async function readMoveCheck (org: string): Promise<DependencyTrackMoveCheck | 'UNSUPPORTED'> {
    try {
        const resp = await graphqlClient.query<{ dependencyTrackMoveCheck: DependencyTrackMoveCheck }>({
            query: DEPENDENCY_TRACK_MOVE_CHECK_QUERY,
            variables: { org },
            fetchPolicy: 'no-cache'
        })
        return resp.data!.dependencyTrackMoveCheck
    } catch (err: any) {
        if (isSchemaDriftError(err)) return 'UNSUPPORTED'
        throw err
    }
}
