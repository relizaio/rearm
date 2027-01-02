import { ref, watch, type Ref } from 'vue'
import graphqlClient from './graphql'
import { isSchemaDriftError } from './graphqlDriftFallback'
import {
    PACKAGE_EXCLUSIONS_QUERY, PACKAGE_EXCLUSION_PREVIEW_QUERY, PACKAGE_EXCLUSION_PROPOSALS_QUERY, SET_PACKAGE_EXCLUSIONS,
    type PackageExclusionInput, type PackageExclusionProposals, type PackageExclusions
} from './packageExclusions'
import {
    PACKAGE_PATTERNS_QUERY, PACKAGE_PATTERN_PREVIEW_QUERY, SET_PACKAGE_PATTERNS, type PackagePatternInput, type PackagePatterns
} from './packagePatterns'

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

/** What the organization's own components name as packages of their own, to be accepted one by one; worked out when asked for. */
export async function readPackageExclusionProposals (org: string): Promise<PackageExclusionProposals> {
    const resp = await graphqlClient.query<{ packageExclusionProposals: PackageExclusionProposals }>({
        query: PACKAGE_EXCLUSION_PROPOSALS_QUERY,
        variables: { org },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.packageExclusionProposals
}

/** @param counted with the numbers, which a large organization waits some seconds for */
export async function readPackagePatterns (org: string, counted = false): Promise<PackagePatterns> {
    const resp = await graphqlClient.query<{ packagePatterns: PackagePatterns }>({
        query: PACKAGE_PATTERNS_QUERY,
        variables: { org, counted },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.packagePatterns
}

/** What a read would answer after a save of the list; nothing is saved. */
export async function previewPackagePatterns (org: string, patterns: PackagePatternInput[]): Promise<PackagePatterns> {
    const resp = await graphqlClient.query<{ packagePatternPreview: PackagePatterns }>({
        query: PACKAGE_PATTERN_PREVIEW_QUERY,
        variables: { org, patterns },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.packagePatternPreview
}

/** @param revision of the list the changes were made to; the server refuses to overwrite another one */
export async function savePackagePatterns (org: string, revision: string, patterns: PackagePatternInput[]): Promise<PackagePatterns> {
    const resp = await graphqlClient.mutate<{ setPackagePatterns: PackagePatterns }>({
        mutation: SET_PACKAGE_PATTERNS,
        variables: { org, revision, patterns },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.setPackagePatterns
}

/**
 * Whether the backend does not know the entries by package URL. Only then do the screens that held these patterns before keep
 * their fields; when the question fails for another reason they do not, or a list that was not read could be overwritten.
 */
export async function arePatternsUnknown (org: string): Promise<boolean> {
    try {
        await readPackagePatterns(org)
        return false
    } catch (err) {
        if (isSchemaDriftError(err)) return true
        console.error(err)
        return false
    }
}

/** {@link arePatternsUnknown} of the organization a screen shows; false until it is answered. */
export function useOlderPatternFields (org: () => string | null | undefined): Ref<boolean> {
    const hasOlderFields = ref(false)
    watch(org, async uuid => {
        hasOlderFields.value = false
        const unknown = !!uuid && await arePatternsUnknown(uuid)
        if (uuid === org()) hasOlderFields.value = unknown
    }, { immediate: true })
    return hasOlderFields
}
