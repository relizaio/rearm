import graphqlClient from './graphql'
import {
    PACKAGE_EXCLUSIONS_QUERY, PACKAGE_EXCLUSION_PREVIEW_QUERY, SET_PACKAGE_EXCLUSIONS, type PackageExclusionInput, type PackageExclusions
} from './packageExclusions'

export async function readPackageExclusions (org: string): Promise<PackageExclusions> {
    const resp = await graphqlClient.query<{ packageExclusions: PackageExclusions }>({
        query: PACKAGE_EXCLUSIONS_QUERY,
        variables: { org },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.packageExclusions
}

/** What a read would answer after a save of the list; nothing is saved. Its state is that of the list that is stored. */
export async function previewPackageExclusions (org: string, exclusions: PackageExclusionInput[]): Promise<PackageExclusions> {
    const resp = await graphqlClient.query<{ packageExclusionPreview: PackageExclusions }>({
        query: PACKAGE_EXCLUSION_PREVIEW_QUERY,
        variables: { org, exclusions },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.packageExclusionPreview
}

/** @param revision of the list the changes were made to; the server refuses to overwrite another one */
export async function savePackageExclusions (org: string, revision: string, exclusions: PackageExclusionInput[]): Promise<PackageExclusions> {
    const resp = await graphqlClient.mutate<{ setPackageExclusions: PackageExclusions }>({
        mutation: SET_PACKAGE_EXCLUSIONS,
        variables: { org, revision, exclusions },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.setPackageExclusions
}
